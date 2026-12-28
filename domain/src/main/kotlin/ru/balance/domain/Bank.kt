package ru.balance.domain

import java.time.LocalDate
import java.security.MessageDigest
import kotlinx.serialization.Serializable
import ru.balance.domain.Field.*

enum class Bank(val title: String) {
    SBER("Сбербанк"), ALFA("Альфа-Банк"), OZON("Ozon Банк"), LOKO("Локо-Банк"), OTHER("Другой банк")
}
enum class Product(val title: String) { LOAN("Кредит"), AUTO("Автокредит"), CARD("Кредитная карта") }
enum class Source(val title: String) {
    CONTRACT("Договор"), CERTIFICATE("Справка"), SCREEN("Состояние"), SCHEDULE("График"),
    TERMS("Тариф"), SIGNAL("Уведомление"), STATEMENT("Выписка"), REPORT("Кредитная история"), API("API")
}
enum class UnitType { MONEY, DATE, RATE, DECIMAL, COUNT, TIME }
enum class Field(val label: String, val unit: UnitType = UnitType.MONEY) {
    AS_OF("На дату",UnitType.DATE), DOCUMENT("Дата документа",UnitType.DATE),
    SIGNED("Дата договора",UnitType.DATE), ISSUED("Дата выдачи",UnitType.DATE),
    EFFECTIVE("Условия с",UnitType.DATE), END("Окончание по банку",UnitType.DATE),
    ORIGINAL_END("Окончание по договору",UnitType.DATE), FIRST("Первый платёж",UnitType.DATE),
    DUE("Срок платежа",UnitType.DATE), TIME("Крайнее время МСК",UnitType.TIME),
    MONTHS_COUNT("Срок, мес.",UnitType.COUNT), DAY("День платежа",UnitType.COUNT),
    INITIAL("Первоначальная сумма"), ORIGINAL_LIMIT("Исходный лимит"), LIMIT("Кредитный лимит"),
    AVAILABLE("Доступно"), OWN("Свои средства"), PRINCIPAL("Основной долг"), TOTAL("Вся задолженность"),
    INTEREST("Начисленные проценты"), FEES("Комиссии"), PENALTY("Неустойка"),
    CURRENT("Срочная задолженность"), OVERDUE("Просроченная задолженность"), OVERDRAFT("Технический овердрафт"),
    PURCHASES("Покупки"), CASH("Наличные"), TRANSFERS("Переводы"), REFINANCE("Погашение другой карты"),
    GRACED("В льготе"), OUTSIDE("Вне льготы"), RATE("Ставка, %",UnitType.RATE),
    CASH_RATE("На снятие, %",UnitType.RATE), TRANSFER_RATE("На переводы, %",UnitType.RATE),
    APR("ПСК, %",UnitType.DECIMAL), APR_MAX("ПСК до, %",UnitType.DECIMAL), APR_MONEY("ПСК в рублях"),
    PAYMENT("Ежемесячный платёж"), MINIMUM("Обязательный минимум"), PAID("Уже оплачено"),
    MIN_BODY("Тело в минимуме"), MIN_INTEREST("Проценты в минимуме"),
    STOP("Чтобы не начислялись проценты"), GRACE("Для сохранения льготы"), FULL("Погасить всё"),
    FREE("Бесплатно за месяц"), FEE_RATE("Комиссия за снятие, %",UnitType.RATE), FIXED("Фиксированная комиссия"),
    FEE_MIN("Минимальная комиссия"), MIN_RATE("Доля на конец периода, %",UnitType.RATE),
    FLOOR("Порог минимума"), PERIOD_BODY("Тело на конец периода"), PERIOD_INTEREST("Проценты к оплате"),
    GRACE_DAYS("До дней льготы",UnitType.COUNT), POSTPONED("Количество переносов",UnitType.COUNT),
    HOLIDAY_START("Каникулы с",UnitType.DATE), HOLIDAY_END("Каникулы по",UnitType.DATE)
}
enum class Rule { NOT_BILLED, ON_EXCESS, ON_ALL, FLOATING, ANNUITY, DIFFERENTIATED, ON_DEMAND, DEFERRED }
enum class WindowType { PURCHASES, REFINANCE, OTHER }
@Serializable data class Window(val type: WindowType, val end: String, val amount: Long?, val start: String? = null)
@Serializable data class Point(val date: String, val amount: Long, val principal: Long? = null,
    val interest: Long? = null, val fee: Long? = null, val balance: Long? = null, val paid: Boolean = false)
@Serializable data class Evidence(val page: Int, val line: Int, val ocr: Boolean, val corrected: Boolean = false)
@Serializable data class BankData(
    val bank: Bank, val product: Product, val source: Source, val values: Map<Field,String>,
    val tokens: Map<String,String> = emptyMap(), val masks: Set<String> = emptySet(),
    val windows: List<Window> = emptyList(), val points: List<Point> = emptyList(),
    val rules: Set<Rule> = emptySet(), val evidence: Map<Field,Evidence> = emptyMap()
) {
    operator fun get(field: Field) = values[field]
    fun amount(field: Field) = values[field]?.let(::parseMoney)
    val day get() = get(AS_OF)
    val principal: Long? get() = amount(PRINCIPAL) ?: amount(GRACED)?.let { x -> amount(OUTSIDE)?.let { Math.addExact(x,it) } }
    val charges: Long get() = listOf(INTEREST,FEES,PENALTY).mapNotNull(::amount).total()
    val total: Long? get() = amount(TOTAL) ?: principal?.let { Math.addExact(it,charges) }
    fun errors(): List<String> = buildList {
        values.forEach { (key,value) ->
            val ok = when (key.unit) {
                UnitType.DATE -> runCatching { LocalDate.parse(value).year in 1900..2500 }.getOrDefault(false)
                UnitType.TIME -> Regex("([01][0-9]|2[0-3]):[0-5][0-9]").matches(value)
                UnitType.MONEY -> parseMoney(value)?.let { it in 0..999999999999999L } == true
                UnitType.RATE -> parseMoney(value)?.let { it in 0..100000L } == true
                UnitType.DECIMAL -> value.matches(Regex("[0-9]{1,4}([.,][0-9]{1,8})?"))
                UnitType.COUNT -> value.toIntOrNull()?.let { it in 1..(if (key == DAY) 31 else 1200) } == true
            }
            if (!ok) add("Проверьте поле «${key.label}»")
        }
        if (isNotEmpty()) return@buildList
        if (principal != null && amount(TOTAL) != null &&
            (Math.addExact(principal!!,charges) > total!! ||
                listOf(INTEREST,FEES,PENALTY).all { it in values } && Math.addExact(principal!!,charges) != total)) add("Тело и начисления не совпадают с итогом")
        if (principal != null && total!! < principal!!) add("Итог меньше основного долга")
        fun sum(first: Field,second: Field,target: Field) {
            val x = amount(first) ?: return
            val y = amount(second) ?: return
            if (amount(target)?.let { it != Math.addExact(x,y) } == true) add("Проверьте разбивку · ${target.label}")
        }
        sum(MIN_BODY,MIN_INTEREST,MINIMUM)
        sum(GRACED,OUTSIDE,PRINCIPAL)
        if (listOf(PURCHASES,CASH,TRANSFERS,REFINANCE).mapNotNull(::amount).total() > (principal ?: Long.MAX_VALUE))
            add("Категории превышают тело долга")
        if (points.any { it.amount <= 0 || it.principal != null && it.interest != null &&
                listOfNotNull(it.principal,it.interest,it.fee).total() != it.amount } ||
            points.distinctBy { it.date }.size != points.size) add("Проверьте график")
        if (amount(MINIMUM) != null && Rule.NOT_BILLED in rules) add("Статус минимума противоречит сумме")
    }
    fun estimatedMinimum(): Long? {
        amount(MINIMUM)?.let { return it }
        if (Rule.FLOATING in rules) return null
        val base = (amount(PERIOD_BODY) ?: return null) - (amount(OVERDRAFT) ?: 0L)
        val rate = amount(MIN_RATE) ?: return null
        val portion = maxOf((base.coerceAtLeast(0).toBigDecimal()*rate.toBigDecimal()).movePointLeft(4).kopecks(),
            amount(FLOOR) ?: return null)
        return minOf(total ?: return null, listOf(portion,amount(PERIOD_INTEREST) ?: return null,
            amount(FEES) ?: 0L,amount(PENALTY) ?: 0L).total())
    }
    fun withdrawalFee(amount: Long, available: Long): Long? {
        if (amount <= available && get(FREE) != null) return 0
        val base = when {
            Rule.ON_EXCESS in rules -> amount - available
            Rule.ON_ALL in rules -> amount
            else -> return null
        }
        val rate = amount(FEE_RATE) ?: return null
        return maxOf(amount(FEE_MIN) ?: 0L, Math.addExact(amount(FIXED) ?: 0L,
            (base.toBigDecimal()*rate.toBigDecimal()).movePointLeft(4).kopecks()))
    }
}

internal fun digest(value: String) = MessageDigest.getInstance("SHA-256").digest(value.toByteArray())
    .joinToString("") { "%02x".format(it) }

@Serializable data class Observation(val data: BankData, val batch: String, val revision: Long,
    val importedAt: Long, val calculated: Long?, val original: Boolean = false)
data class Applied(val book: Book, val created: Int, val updated: Int, val skipped: Int)

fun Book.observations(id: String) = bankHistory[id].orEmpty()
// Combine compatible fragments for display and calculations, keeping original evidence intact.
fun Book.snapshot(id: String, through: String = "9999-12-31"): Observation? {
    val rows = observations(id)
    val latest = rows.lastOrNull { it.data.total != null && it.data.day!! <= through } ?: return null
    if (rows.size == 1 || imports.any { it.debtId == id && it.batch == latest.batch }) return latest
    var data = latest.data
    for (row in rows.asReversed()) {
        val old = row.data
        if (old === latest.data || old.day != data.day) continue
        if (old.total != null && old.total != data.total && old[TOTAL] != null && data[TOTAL] != null) break
        if (old.principal != null && data.principal != null && old.principal != data.principal) break
        val merged = data.copy(values = old.values + data.values, evidence = old.evidence + data.evidence,
            windows = (old.windows + data.windows).distinct())
        if (merged.errors().isNotEmpty()) break
        data = merged
    }
    return latest.copy(data=data)
}
fun Book.fact(id: String, field: Field) = observations(id).asReversed().firstNotNullOfOrNull { it.data[field] }
fun Book.points(id: String): List<Point> {
    val versions = imports.filter { it.debtId==id }
    val latest = versions.lastOrNull { "schedule" in it.product }
    val legacy = observations(id).flatMap { it.data.points }.associateBy { it.date }.values
    val plan = (latest?.schedule ?: legacy).associateBy { it.date }.toMutableMap()
    val state = snapshot(id)?.data ?: return plan.values.sortedBy { it.date }
    val due = state[DUE]
    val last = versions.asReversed().firstOrNull { it.product.str("asOf")==state.day &&
        it.product.num("nextAmount")!=null }?.product
    if (due!=null) last?.num("nextAmount")?.takeIf { it>0 }?.let { plan.putIfAbsent(due,Point(due,it)) }
    val end = state[END]
    if (end!=null) versions.asReversed().firstNotNullOfOrNull { it.product.num("lastAmount") }?.takeIf { it>0 }?.let { plan.putIfAbsent(end,Point(end,it)) }
    return plan.values.sortedBy { it.date }
}

internal fun Book.activePoints(debt: Debt): List<Point> {
    val day = snapshot(debt.id)?.data?.day
    val early = active.any { it.debtId==debt.id && it.id.startsWith("early|") && afterCutoff(it,day) }
    return if (early && debt.id in bankHistory) emptyList() else points(debt.id)
}

fun Book.rateKnown(debt: Debt) = debt.rate >= 0
fun Book.canForecast(debt: Debt): Boolean {
    val data = snapshot(debt.id)?.data ?: return true
    return data.principal != null && rateKnown(debt) && debt.payment > 0 && debt.due != UNKNOWN_DATE &&
        data.charges == 0L && data.total == data.principal &&
        (!debt.card || (data.amount(PURCHASES)!=null && (data.amount(CASH) ?: 0L)+data.amount(PURCHASES)!! == data.principal &&
            (data.amount(CASH)==null || debt.cashRate!=null) && data[GRACED]==null && data.windows.isEmpty() && data.amount(MINIMUM)!=null)) &&
        Rule.DEFERRED !in data.rules && Rule.DIFFERENTIATED !in data.rules
}
const val UNKNOWN_DATE = "2500-12-31"

class ImportConflict(message: String) : IllegalArgumentException(message)

internal fun Book.validateBank() {
    bankHistory.forEach { (id,rows) ->
        val debt = debts.single { it.id == id }
        require(rows.size in 1..256 && debt.owner in members)
        rows.forEach { row ->
            val x = row.data
            require(x.errors().isEmpty() && x.tokens.all { it.key in listOf("contract","uid","account") && it.value.matches(Regex("[0-9a-f]{64}")) })
            require(x.masks.all { it.matches(Regex("[0-9]{4}")) } && x.masks.size<=30)
            require(x.total == null || x.day != null)
            require((x.product.title==debt.type || x.product==Product.LOAN && debt.type in listOf("Ипотека","Рассрочка")) && x.bank.title==debt.bank && x.bank!=Bank.OTHER)
            require(x.evidence.keys.all { it in x.values || x.evidence[it]?.corrected==true })
            require(x[HOLIDAY_START]==null || x[HOLIDAY_END]==null || x[HOLIDAY_START]!!<=x[HOLIDAY_END]!!)
            require(x.points.all { point -> listOfNotNull(point.amount,point.principal,point.interest,point.fee,point.balance).all { it in 0..999999999999999L } })
            require(x.windows.all { it.amount==null || it.amount in 0..999999999999999L })
            require(x.points.size<=600 && x.windows.size<=50)
            x.points.forEach { LocalDate.parse(it.date) }
            x.windows.forEach { LocalDate.parse(it.end); it.start?.let(LocalDate::parse) }
        }
    }
}
