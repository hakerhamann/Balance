package ru.balance.domain

import java.time.LocalDate
import java.time.YearMonth

enum class PriorityReason { OVERDUE, GRACE, DUE, RATE }

data class DebtPriority(
    val debt: Debt,
    val reason: PriorityReason,
    val date: LocalDate?,
    val amount: Long
)

data class Health(
    val daily: Long?,
    val days: Int,
    val available: Long,
    val reserve: Long,
    val income: Long,
    val payments: Long,
    val planned: Long,
    val graceExtra: Long,
    val deficit: Long,
    val deficitDate: LocalDate?,
    val limitingDate: LocalDate?,
    val debtLoadPercent: Int?,
    val priority: DebtPriority?,
    val liquid: Long,
    val budgetFree: Long?
)

private data class Due(val date: LocalDate, val minimum: Long, val extra: Long = 0)

/** Сценарий сохранения льготы заменяет обычный график карты, не дублируя погашение. */
private fun Book.dueWithGrace(
    card: Debt,
    today: LocalDate,
    end: LocalDate,
    regular: List<Due>
): List<Due> {
    val first = LocalDate.parse(card.due)
    if (first >= today && active.none { it.debtId == card.id && it.kind == Kind.PAYMENT && it.date >= card.due }) {
        val rows = forecast(card, today)
        if (rows.isNotEmpty()) return rows.map {
            Due(LocalDate.parse(it.date), it.payment - it.extra, it.extra)
        }
    }
    // Для уже начавшегося периода календарь знает о частичных платежах.
    val rows = mutableListOf<Due>()
    var pending = regular
    var left = remaining(card)
    val priority = if (contract(card).cashFirst) cardBalance(card).cash else 0L
    var credit = -priority
    left -= priority
    for (line in graceLines(card, today)) {
        val deadline = LocalDate.parse(line.statement.deadline)
        if (deadline !in today..end || line.required == 0L) continue
        val minimums = pending.takeWhile { it.date <= deadline }
        pending = pending.drop(minimums.size)
        rows += minimums
        credit = Math.addExact(credit, minimums.map { it.minimum }.total())
        val extra = (line.required - credit).coerceAtLeast(0)
        credit = (credit - line.required).coerceAtLeast(0)
        rows += Due(deadline, 0, extra)
        left -= line.required
    }
    if (left > 0L) rows += pending
    return rows
}

/** Равный дополнительный расход в каждый оставшийся день с учётом порядка денежных потоков. */
fun Book.health(today: LocalDate = LocalDate.now(), reserve: Long = 0): Health {
    require(reserve >= 0)
    val month = YearMonth.from(today)
    val end = month.atEndOfMonth()
    val days = month.lengthOfMonth() - today.dayOfMonth + 1
    val liquid = Math.addExact(accounts.filterNot { it.archived }.map(::balance).total(), debts.map(::ownOnCard).total())
    val budget = budget(today)
    val events = calendar(month.atDay(1), end)
    val income = events.filter { it.kind == Kind.INCOME && it.date >= today }
    val expenses = events.filter { it.kind == Kind.EXPENSE }
    val soon = today.plusDays(7)
    val calendar = copy(plans = emptyList()).calendar(today.minusDays(330), maxOf(end, soon))
        .groupBy { it.debtId }
    val obligations = mutableListOf<Due>()
    val urgent = mutableListOf<DebtPriority>()
    val open = debts.filter { remaining(it) > 0L }
    for (debt in open) {
        val regular = calendar[debt.id].orEmpty().map { Due(it.date, it.amount) }
        val grace = if (debt.card) graceStatus(debt, today)?.takeIf { !it.expired && !it.covered } else null
        val rows = if (grace != null) {
            val deadline = LocalDate.parse(grace.deadline)
            if (deadline <= maxOf(soon, end))
                urgent += DebtPriority(debt, PriorityReason.GRACE, deadline, grace.required)
            if (deadline <= end) dueWithGrace(debt, today, end, regular) else regular
        } else regular
        obligations += rows.filter { it.date <= end }
        rows.firstOrNull { it.date <= soon && it.minimum > 0 }?.let {
            val reason = if (it.date < today) PriorityReason.OVERDUE else PriorityReason.DUE
            urgent += DebtPriority(debt, reason, it.date, it.minimum)
        }
    }
    val payments = obligations.map { it.minimum }.total()
    val graceExtra = obligations.map { it.extra }.total()
    val planned = expenses.map { it.amount }.total()
    val budgetFree = if (budget.income > 0) {
        val incomePlan = settings(month).income
        val base = if (incomePlan == 0L) Math.addExact(budget.received, income.map { it.amount }.total()) else incomePlan
        listOf(budget.cashExpenses, budget.paid, planned, payments, graceExtra).fold(base, Math::subtractExact)
    } else null
    val load = debtLoad(Math.addExact(budget.paid, budget.outstanding), budget.income)
    var balance = Math.subtractExact(liquid, reserve)
    var daily = budgetFree?.coerceAtLeast(0)?.div(days) ?: Long.MAX_VALUE
    var limitingDate: LocalDate? = null
    var deficit = 0L
    var firstGap: LocalDate? = null
    for (day in 1..days) {
        val date = today.plusDays(day - 1L)
        // Расходы до зачисления ожидаемой зарплаты. Пропущенные платежи резервируем сразу.
        for (row in obligations) if (maxOf(row.date, today) == date) {
            balance = Math.subtractExact(balance, row.minimum)
            balance = Math.subtractExact(balance, row.extra)
        }
        for (row in expenses) if (maxOf(row.date, today) == date)
            balance = Math.subtractExact(balance, row.amount)
        if (balance < 0) {
            if (firstGap == null) firstGap = date
            deficit = maxOf(deficit, Math.negateExact(balance))
        }
        val cap = balance.coerceAtLeast(0) / day
        if (cap < daily) {
            daily = cap
            limitingDate = date
        }
        for (row in income) if (row.date == date) balance = Math.addExact(balance, row.amount)
    }
    val known = accounts.any { !it.archived } || liquid > 0
    val priority = urgent.minWithOrNull(compareBy<DebtPriority> { it.date }
        .thenBy { it.reason }.thenByDescending { effective(it.debt, today).rate })
        ?: if (known && daily > 0) open.filter { effective(it, today).rate > 0 }.maxByOrNull { effective(it, today).rate }?.let {
            DebtPriority(it, PriorityReason.RATE, null, remaining(it))
        } else null
    return Health(daily.takeIf { known }, days, balance, reserve, income.map { it.amount }.total(), payments,
        planned, graceExtra, deficit, firstGap, limitingDate.takeIf { known }, load, priority, liquid, budgetFree)
}
