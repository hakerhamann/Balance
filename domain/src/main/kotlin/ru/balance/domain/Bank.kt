package ru.balance.domain

import java.time.LocalDate
import java.time.YearMonth
import java.util.UUID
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
    val fingerprint get() = digest(listOf(bank,product,values.toSortedMap().mapValues { (field,value) ->
        if (field.unit in listOf(UnitType.DATE,UnitType.TIME)) value else value.replace(',','.').toBigDecimalOrNull()?.stripTrailingZeros()?.toPlainString() ?: value
    },tokens.toSortedMap(),masks.sorted(),
        windows,points,rules.sorted()).joinToString("|"))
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
        if (principal != null && amount(TOTAL) != null && amount(INTEREST) != null &&
            Math.addExact(principal!!,charges) != total) add("Тело и начисления не совпадают с итогом")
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
data class Proposal(val data: BankData, val owner: String, val link: String? = null,
    val verified: Boolean = false, val warnings: List<String> = emptyList(), val group: String? = null)
data class Applied(val book: Book, val created: Int, val updated: Int, val skipped: Int)

fun Book.observations(id: String) = bankHistory[id].orEmpty()
// Combine compatible fragments for display and calculations, keeping original evidence intact.
fun Book.snapshot(id: String, through: String = "9999-12-31"): Observation? {
    val rows = observations(id)
    val latest = rows.lastOrNull { it.data.total != null && it.data.day!! <= through } ?: return null
    if (rows.size == 1) return latest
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
fun Book.points(id: String) = observations(id).flatMap { it.data.points }.associateBy { it.date }.values.sortedBy { it.date }
fun Book.rateKnown(debt: Debt) = debt.rate >= 0
fun Book.canForecast(debt: Debt): Boolean {
    val data = snapshot(debt.id)?.data ?: return true
    return data.principal != null && rateKnown(debt) && debt.payment > 0 && debt.due != UNKNOWN_DATE &&
        data.charges == 0L && data.total == data.principal &&
        (!debt.card || (data.amount(PURCHASES)!=null && (data.amount(CASH) ?: 0L)+data.amount(PURCHASES)!! == data.principal &&
            (data.amount(CASH)==null || debt.cashRate!=null) && data[GRACED]==null && data.windows.isEmpty() && data.amount(MINIMUM)!=null)) &&
        observations(debt.id).none { Rule.DEFERRED in it.data.rules || Rule.DIFFERENTIATED in it.data.rules }
}
const val UNKNOWN_DATE = "2500-12-31"

fun Book.matches(data: BankData, owner: String) = debts.filter { d ->
    d.bank == data.bank.title && d.type == data.product.title && d.owner == owner &&
        observations(d.id).any { row -> data.tokens.any { (key,v) -> row.data.tokens[key] == v } }
}

class ImportConflict(message: String) : IllegalArgumentException(message)
private inline fun checkImport(ok: Boolean, reason: () -> String) {
    if (!ok) throw ImportConflict(reason())
}

fun Book.applyBank(batch: List<Proposal>, revision: Long, now: Long = System.currentTimeMillis()): Applied {
    require(batch.size in 1..60)
    var result = this
    val batchId = UUID.randomUUID().toString()
    var created = 0
    var updated = 0
    var skipped = 0
    val groups=mutableMapOf<String,String>()
    for (p in batch.sortedByDescending { it.data.total!=null }) {
        val x = p.data
        checkImport(p.owner in members && x.bank != Bank.OTHER) { "Уточните банк и владельца" }
        checkImport(x.errors().isEmpty()) { x.errors().joinToString() }
        checkImport(p.warnings.isEmpty() || p.verified) { "Подтвердите замечания" }
        val existing = result.matches(x,p.owner)
        checkImport(existing.size <= 1) { "Несколько договоров совпали" }
        val grouped = p.group?.let(groups::get)
        require(grouped==null || p.link==null || p.link==grouped)
        val target = (grouped ?: p.link)?.let { id -> result.debts.single { it.id == id } } ?: existing.singleOrNull()
        checkImport(existing.isEmpty() || existing.single() == target) { "Договор уже связан с другим долгом" }
        val id = target?.id ?: UUID.randomUUID().toString()
        p.group?.let { groups[it]=id }
        val rows = result.observations(id)
        val previous = result.snapshot(id)?.data
        if (target != null) {
            checkImport(target.type==x.product.title && target.owner in listOf("",p.owner) &&
                (target.bank.isBlank() || target.bank == x.bank.title || rows.isEmpty() && p.verified)) { "Проверьте владельца, тип и банк" }
            checkImport(rows.none { r -> x.tokens.any { (k,v) -> r.data.tokens[k]?.let { it != v } == true } }) { "Разные договоры" }
        }
        if (rows.any { it.data.fingerprint == x.fingerprint } ||
            x.tokens.isEmpty() && result.debts.any { d -> d.owner == p.owner && result.observations(d.id).any { it.data.fingerprint == x.fingerprint } }) {
            skipped++
            continue
        }
        if (target == null && (x.tokens.isEmpty() || result.debts.any { it.bank == x.bank.title && it.owner == p.owner && it.card == (x.product==Product.CARD) }))
            checkImport(p.verified) { "Уточните, новый ли это договор" }
        require(x.values.isNotEmpty() || x.points.isNotEmpty() || x.windows.isNotEmpty() || x.rules.isNotEmpty())
        val day = x.day
        val cutoff = day ?: x[EFFECTIVE] ?: x[SIGNED]
        if (x.total != null) {
            checkImport(day != null && day <= LocalDate.now().toString()) { "Укажите дату состояния не позже сегодня" }
            if (previous != null && requireNotNull(day) < previous.day!!) { skipped++; continue }
        }
        val prior = if (target != null && day != null && x.total != null)
            result.at(LocalDate.parse(day)).liability(target) else null
        val changedSplit = previous != null && previous.day == day &&
            listOf(PRINCIPAL,GRACED,OUTSIDE,CASH,PURCHASES,INTEREST,FEES,PENALTY).any {
                x[it]!=null && previous[it]!=null && x.amount(it)!=previous.amount(it)
            }
        if (prior != null && (changedSplit || prior != x.total || result.active.any { it.debtId == id && it.date == day }))
            checkImport(p.verified) { "Подтвердите сверку на конец дня" }
        val termsDate=rows.filter { it.data[RATE]!=null || it.data[LIMIT]!=null }.maxOfOrNull {
            it.data[EFFECTIVE] ?: it.data.day ?: it.data[SIGNED].orEmpty()
        }.orEmpty()
        val historical = target != null && (cutoff != null && cutoff < maxOf(termsDate,previous?.day.orEmpty()) ||
            x.source == Source.CONTRACT && x[EFFECTIVE] == null)
        fun value(key: Field) = x.amount(key)?.takeUnless {
            (historical && (result.fact(id,key)!=null || target!=null && rows.isEmpty())) ||
            (x[EFFECTIVE]?.let { it>LocalDate.now().toString() } == true)
        }
        if (target!=null && !historical && listOf(RATE,LIMIT,CASH_RATE,PAYMENT).any {
            x[it]!=null && result.fact(id,it)!=null && result.fact(id,it)!=x[it]
        }) checkImport(p.verified) { "Подтвердите изменение условий" }
        val card = x.product == Product.CARD
        val initial = target?.initial?.takeIf { it>0 } ?: value(INITIAL) ?: value(ORIGINAL_LIMIT) ?: 0L
        val limit = value(LIMIT) ?: target?.limit ?: 0L
        if (target == null) checkImport(x.total != null) { "Добавьте экран с остатком на дату" }
        val rate = value(RATE)?.toInt() ?: target?.rate ?: -1
        val due = x[DUE]?.takeUnless { historical && target?.due!=UNKNOWN_DATE }
            ?: target?.due?.takeIf { it!=UNKNOWN_DATE }
            ?: x.points.filter { !it.paid && it.date >= (day ?: previous?.day.orEmpty()) }.minOfOrNull { it.date }
            ?: UNKNOWN_DATE
        val payment = if (card) x.amount(MINIMUM) ?: if (Rule.NOT_BILLED in x.rules) 0L else target?.payment ?: 0L
            else value(PAYMENT) ?: target?.payment ?: 0L
        val debt = Debt(target?.name ?: x.bank.title+" · "+x.product.title,initial,target?.opening ?: 0L,
            rate,payment,due,x.product.title,x.bank.title,p.owner,limit,id=id,
            cashRate=value(CASH_RATE)?.toInt() ?: target?.cashRate)
        val next = if (target == null) debt else target.copy(bank=debt.bank,owner=p.owner,rate=rate,initial=initial,
            cashRate=debt.cashRate,limit=limit,payment=payment,due=due)
        val row = Observation(x,batchId,revision,now,prior,target==null)
        val history = result.bankHistory + (id to (rows + row))
        result = result.copy(bankHistory=history,
            debts=if (target == null) result.debts + next else result.debts.map { if(it.id==id) next else it },
            priorTerms=if (target!=null && target!=next) result.priorTerms+target else result.priorTerms,
            debtStarts=if (target==null) result.debtStarts + (id to day!!) else result.debtStarts)
        if (target == null) created++ else updated++
    }
    return Applied(result.checked(),created,updated,skipped)
}

internal fun Book.validateBank() {
    bankHistory.forEach { (id,rows) ->
        val debt = debts.single { it.id == id }
        require(rows.size in 1..256 && debt.owner in members)
        rows.forEach { row ->
            val x = row.data
            require(x.errors().isEmpty() && x.tokens.all { it.key in listOf("contract","uid","account") && it.value.matches(Regex("[0-9a-f]{64}")) })
            require(x.masks.all { it.matches(Regex("[0-9]{4}")) } && x.masks.size<=30)
            require(x.total == null || x.day != null)
            require(x.product.title==debt.type && x.bank.title==debt.bank && x.bank!=Bank.OTHER)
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
