package ru.balance.domain

import java.math.BigDecimal
import java.math.RoundingMode
import java.text.NumberFormat
import java.time.LocalDate
import java.util.Locale
import java.util.UUID
import kotlinx.serialization.Serializable

internal val rounding = RoundingMode.HALF_UP
internal fun BigDecimal.kopecks() = setScale(0, rounding).longValueExact()
internal fun Iterable<Long>.total() = fold(0L) { a, b -> Math.addExact(a, b) }
private fun uuid() = UUID.randomUUID().toString()

fun money(amount: Long): String =
    NumberFormat.getCurrencyInstance(Locale.forLanguageTag("ru-RU")).apply {
        if (amount % 100 == 0L) minimumFractionDigits = 0
    }.format(BigDecimal.valueOf(amount, 2))

fun parseMoney(text: String): Long? {
    val raw = text.trim().replace(',', '.')
    if (!raw.matches(Regex("""-?[0-9]{1,13}(\.[0-9]{1,2})?"""))) return null
    return raw.toBigDecimal().movePointRight(2).longValueExact()
}

@Serializable
data class Account(
    val name: String,
    val opening: Long = 0,
    val type: String = "Наличные",
    val archived: Boolean = false,
    val id: String = uuid()
)

@Serializable
data class Debt(
    val name: String,
    val initial: Long,
    val opening: Long,
    val rate: Int,
    val payment: Long,
    val due: String,
    val type: String = "Кредит",
    val bank: String = "",
    val owner: String = "",
    val limit: Long = 0,
    val grace: String = "",
    val graceAmount: Long = 0,
    val id: String = uuid(),
    val cashRate: Int? = null,
    val graceSince: String = ""
) {
    val card: Boolean get() = type == "Кредитная карта"
}

@Serializable
data class Goal(
    val name: String,
    val target: Long,
    val saved: Long,
    val date: String,
    val id: String = uuid()
)

@Serializable
enum class Kind { EXPENSE, INCOME, TRANSFER, PAYMENT, REFUND, ADJUSTMENT, WITHDRAWAL }

@Serializable
data class Entry(
    val kind: Kind,
    val amount: Long,
    val accountId: String,
    val date: String = LocalDate.now().toString(),
    val category: String = "Прочее",
    val member: String = "",
    val comment: String = "",
    val spontaneous: Boolean = false,
    val debtId: String = "",
    val toId: String = "",
    val interest: Long = 0,
    val id: String = uuid(),
    val cancelled: Boolean = false
) {
    internal val accountDelta: Long get() = when (kind) {
        Kind.EXPENSE, Kind.PAYMENT, Kind.TRANSFER -> Math.negateExact(amount)
        else -> amount
    }

    internal val debtDelta: Long get() = when (kind) {
        Kind.EXPENSE, Kind.WITHDRAWAL -> amount
        Kind.PAYMENT -> interest - amount
        Kind.REFUND -> -amount
        else -> 0
    }
}

fun List<Entry>.expenses(): Long = filterNot { it.cancelled }.map {
    when (it.kind) {
        Kind.EXPENSE -> it.amount
        Kind.REFUND -> -it.amount
        else -> 0L
    }
}.total()

fun List<Entry>.income(): Long = filter { !it.cancelled && it.kind == Kind.INCOME }.map { it.amount }.total()

@Serializable
data class Book(
    val accounts: List<Account> = emptyList(),
    val debts: List<Debt> = emptyList(),
    val entries: List<Entry> = emptyList(),
    val goals: List<Goal> = emptyList(),
    val limits: Map<String, Long> = emptyMap(),
    val incomePlan: Long = 0,
    val members: List<String> = listOf("Я"),
    val categories: List<String> = listOf("Продукты", "Транспорт", "Дом", "Здоровье", "Отдых", "Прочее"),
    val plans: List<Planned> = emptyList(),
    val budgets: Map<String, BudgetSettings> = emptyMap(),
    val exceptions: List<Occurrence> = emptyList(),
    val debtStarts: Map<String, String> = emptyMap(),
    val moves: List<PlanMove> = emptyList(),
    val statements: List<Statement> = emptyList(),
    val rates: List<RateChange> = emptyList(),
    val goalAccounts: Map<String, String> = emptyMap(),
    val contracts: Map<String, Contract> = emptyMap(),
    val feeLinks: Map<String, String> = emptyMap(),
    val billingRules: Map<String, Billing> = emptyMap(),
    val accountStarts: Map<String, String> = emptyMap(),
    val accruals: Map<String, Accrual> = emptyMap(),
    val cycles: Map<String, CardCycle> = emptyMap(),
    val revisions: List<Entry> = emptyList(),
    val priorTerms: List<Debt> = emptyList(),
    val customOrder: List<String> = emptyList(),
    val tariffs: Map<String, List<Tariff>> = emptyMap(),
    val graceExcluded: Set<String> = emptySet(),
    @OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
    @kotlinx.serialization.EncodeDefault(kotlinx.serialization.EncodeDefault.Mode.NEVER)
    val bankHistory: Map<String,List<Observation>> = emptyMap(),
    @OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
    @kotlinx.serialization.EncodeDefault(kotlinx.serialization.EncodeDefault.Mode.NEVER)
    val imports: List<ImportRecord> = emptyList(),
    @OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
    @kotlinx.serialization.EncodeDefault(kotlinx.serialization.EncodeDefault.Mode.NEVER)
    val removals: List<DebtRemoval> = emptyList(),
    @OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
    @kotlinx.serialization.EncodeDefault(kotlinx.serialization.EncodeDefault.Mode.NEVER)
    val answers: List<ClarificationRecord> = emptyList(),
    @OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
    @kotlinx.serialization.EncodeDefault(kotlinx.serialization.EncodeDefault.Mode.NEVER)
    val savedPlans: List<SavedPlan> = emptyList()
) {
    init {
        require(removals.distinctBy { it.id }.size==removals.size && removals.none { row -> debts.any { it.id==row.id } })
        require(entries.distinctBy { it.id }.size == entries.size) { "Повтор операции" }
        require(accounts.distinctBy { it.id }.size == accounts.size)
        require(debts.distinctBy { it.id }.size == debts.size)
    }

    internal val lastEntryDate by lazy { entries.maxOfOrNull { it.date }.orEmpty() }
    val active: List<Entry> by lazy { entries.filterNot { it.cancelled } }

    // Индексы принадлежат неизменяемому снимку. При copy строятся заново.
    internal val regularPayments by lazy {
        active.filter { it.kind == Kind.PAYMENT && !it.id.startsWith("early|") }.groupBy { it.debtId }
    }

    private val movements by lazy {
        val accounts = mutableMapOf<String, Long>()
        val debts = mutableMapOf<String, Long>()
        fun MutableMap<String, Long>.add(id: String, delta: Long) {
            if (id.isNotEmpty()) put(id, Math.addExact(get(id) ?: 0L, delta))
        }
        active.forEach {
            accounts.add(it.accountId, it.accountDelta)
            accounts.add(it.toId, it.amount)
            debts.add(it.debtId, it.debtDelta)
        }
        accounts to debts
    }

    fun balance(account: Account) = Math.addExact(account.opening, movements.first[account.id] ?: 0L)
    internal fun outstanding(debt: Debt, through: String = "9999-12-31"): Long {
        if (debt.id !in bankHistory && through == "9999-12-31")
            return Math.addExact(debt.opening, movements.second[debt.id] ?: 0L)
        val state = snapshot(debt.id,through)?.data
        val base = (state?.principal ?: state?.total ?: debt.opening)
        return active.filter { it.debtId == debt.id && afterCutoff(it,state?.day) && it.date <= through }
            .fold(base) { sum,e -> Math.addExact(sum,e.debtDelta) }
    }
    fun liability(debt: Debt): Long {
        val x = snapshot(debt.id)?.data ?: return remaining(debt)
        val interest = x.total!! - (x.principal ?: x.total!!)
        val paid = active.filter { it.debtId == debt.id && afterCutoff(it,x.day) }.map { it.interest }.total()
        return Math.addExact(remaining(debt),(interest-paid).coerceAtLeast(0))
    }

    fun remaining(debt: Debt) = outstanding(debt).coerceAtLeast(0L)
    fun availableCredit(debt: Debt): Long {
        val x = snapshot(debt.id)?.data
        val available = x?.amount(Field.AVAILABLE)
        return if (available != null && x.principal != null)
            (available + x.principal!! - remaining(debt)).coerceAtLeast(0L)
        else (debt.limit - remaining(debt)).coerceAtLeast(0L)
    }
    fun ownOnCard(debt: Debt) = if (debt.card) Math.addExact(snapshot(debt.id)?.data?.amount(Field.OWN) ?: 0L,
        Math.negateExact(outstanding(debt).coerceAtMost(0L))) else 0L
    val cash get() = Math.addExact(accounts.map(::balance).total(), debts.map(::ownOnCard).total())
    val totalDebt get() = debts.map(::liability).total()
    val weightedRate: Int get() {
        val sum = debts.filter { rateKnown(it) && (snapshot(it.id)?.data?.principal != null || snapshot(it.id)==null) }.map(::remaining).total()
        if (sum == 0L) return 0
        return debts.sumOf { debt ->
            if (!rateKnown(debt) || snapshot(debt.id)?.data?.let { it.principal == null } == true) return@sumOf java.math.BigDecimal.ZERO
            val terms = effective(debt)
            val withdrawn = if (debt.card) cardBalance(debt).cash else 0L
            (remaining(debt) - withdrawn).toBigDecimal() * terms.rate.toBigDecimal() +
                withdrawn.toBigDecimal() * (terms.cashRate ?: terms.rate).toBigDecimal()
        }
            .divide(sum.toBigDecimal(), 0, rounding).intValueExact()
    }

    fun post(entry: Entry): Book = with(entry) {
        entries.firstOrNull { it.id == id }?.let {
            require(it.copy(cancelled = false) == entry) { "Конфликт версий операции" }
            return this@Book
        }
        require(!cancelled && id.isNotBlank())
        require(amount != 0L && (kind == Kind.ADJUSTMENT || amount > 0L)) { "Проверьте сумму" }
        require(if (kind == Kind.PAYMENT) interest in 0..amount else interest == 0L) { "Проверьте проценты" }
        require(runCatching { LocalDate.parse(date) }.isSuccess) { "Проверьте дату" }
        require(member.isBlank() || member in members) { "Неизвестный участник" }
        val cardPurchase = debtId.isNotEmpty() && kind in listOf(Kind.EXPENSE, Kind.REFUND)
        if (kind in listOf(Kind.EXPENSE,Kind.WITHDRAWAL) && debtId in bankHistory) {
            val card = debts.single { it.id==debtId }
            val state = snapshot(debtId)?.data
            if (state!=null && afterCutoff(entry,state.day)) require(state.principal!=null && amount <= availableCredit(card)) { "Недостаточно подтверждённого лимита" }
        }
        if (cardPurchase) {
            require(accountId.isEmpty() && debts.any { it.id == debtId && it.card }) { "Выберите кредитную карту" }
        } else {
            require(accounts.any { it.id == accountId && !it.archived }) { "Выберите действующий счёт" }
            if (kind == Kind.PAYMENT || kind == Kind.WITHDRAWAL) {
                require(debts.any { it.id == debtId }) { "Выберите долг" }
            } else require(debtId.isEmpty()) { "Лишняя привязка долга" }
        }
        if (kind == Kind.TRANSFER) {
            require(toId != accountId && accounts.any { it.id == toId && !it.archived }) { "Выберите другой счёт" }
        } else require(toId.isEmpty())
        copy(entries = entries + entry).checked()
    }

    fun cancel(id: String): Book {
        require(entries.any { it.id == id }) { "Операция не найдена" }
        val pair = feeLinks[id] ?: feeLinks.entries.find { it.value == id }?.key
        return copy(entries = entries.map { if (it.id == id || it.id == pair) it.copy(cancelled = true) else it }).checked()
    }

    fun checked(): Book {
        require(customOrder.distinct() == customOrder && customOrder.all { id -> debts.any { it.id == id } })
        tariffs.forEach { (id, rows) ->
            require(debts.any { it.id == id && it.card } && rows.firstOrNull()?.date == "0001-01-01")
            require(rows.zipWithNext().all { (a,b) -> a.date <= b.date })
        }
        if (graceExcluded.isNotEmpty()) require(entries.filter { it.kind == Kind.EXPENSE && it.debtId.isNotBlank() }
            .map { it.id }.toSet().containsAll(graceExcluded))
        require(imports.all { record ->
            observations(record.debtId).any { it.batch==record.batch }
        }) { "Нарушена связь истории импорта" }
        validateAdvisor()
        validateBank()
        validateUpdates()
        validatePlans()
        validatePeriods()
        validatePortfolio()
        validateContracts()
        billingRules.forEach { (id, value) ->
            val debt = requireNotNull(debts.find { it.id == id })
            require(value.free in 0..999999999999999L && value.minimum in 0..999999999999999L)
            require(debt.card || value.free == 0L && value.minimum == 0L)
        }
        for (debt in debts) {
            val value = outstanding(debt)
            if (debt.card) {
                val x = snapshot(debt.id)?.data
                val initial = x?.principal ?: x?.total ?: 0L
                val cap = if (x != null && (debt.limit == 0L || x.principal == null)) initial
                    else Math.addExact(debt.limit,x?.amount(Field.OVERDRAFT) ?: 0L)
                val reported = x?.amount(Field.AVAILABLE)
                val ceiling = if (reported != null) Math.addExact(initial,reported) else maxOf(cap,initial)
                require(value <= ceiling) { "Превышен кредитный лимит" }
            } else require(value >= 0L) { "Платёж больше остатка долга" }
        }
        cash // проверка переполнения до сохранения
        totalDebt
        return this
    }
}
