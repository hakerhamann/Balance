package ru.balance.domain

import java.time.YearMonth

data class Overview(
    val balance: Long, val change: Long, val income: Long, val expenses: Long,
    val debt: Long, val repaid: Long, val principal: Long
)

/** На графике и в заголовке показываем один и тот же срез на конец выбранного месяца. */
fun Book.overview(month: YearMonth): Overview {
    val first = month.atDay(1).toString()
    val last = month.atEndOfMonth().toString()
    val rows = active.filter { it.date in first..last }
    val series = balanceSeries(month, month.atEndOfMonth())
    val loans = debts.filter { !it.card && it.initial>0 }
    val principal = loans.map { it.initial }.total()
    return Overview(series.last(), Math.subtractExact(series.last(), series.first()), rows.income(), rows.expenses(),
        totalDebt, principal - loans.map(::remaining).total(), principal)
}

/** Остаток перед началом месяца и на конец каждого дня. Один проход по журналу. */
fun Book.balanceSeries(month: YearMonth, through: java.time.LocalDate): List<Long> {
    val first = month.atDay(1)
    val count = (minOf(through, month.atEndOfMonth()).toEpochDay() - first.toEpochDay() + 1).coerceAtLeast(0).toInt()
    val changes = LongArray(count + 1)
    val byCard = debts.filter { it.card }.associate { it.id to LongArray(count + 1) }
    val start = first.toString()
    val end = first.plusDays(count - 1L).toString()
    for (e in entries) {
        if (e.cancelled || e.date > end) continue
        val index = if (e.date < start) 0 else java.time.LocalDate.parse(e.date).dayOfMonth
        if (e.accountId.isNotEmpty() && e.kind != Kind.TRANSFER)
            changes[index] = Math.addExact(changes[index], e.accountDelta)
        byCard[e.debtId]?.let { it[index] = Math.addExact(it[index], e.debtDelta) }
    }
    for (card in debts.filter { it.card }) {
        var outstanding = card.opening
        var own = 0L
        byCard.getValue(card.id).forEachIndexed { index, delta ->
            outstanding = if (card.id in bankHistory) outstanding(card,first.plusDays(index-1L).toString())
                else Math.addExact(outstanding, delta)
            val next = Math.addExact(Math.negateExact(minOf(0L, outstanding)),
                snapshot(card.id,first.plusDays(index-1L).toString())?.data?.amount(Field.OWN) ?: 0L)
            changes[index] = Math.addExact(changes[index], next - own)
            own = next
        }
    }
    for (account in accounts) {
        val opened = accountStarts[account.id].orEmpty()
        if (opened > end) continue
        val index = if (opened < start) 0 else java.time.LocalDate.parse(opened).dayOfMonth
        changes[index] = Math.addExact(changes[index], account.opening)
    }
    var balance = 0L
    return changes.map { balance = Math.addExact(balance, it); balance }
}

data class DashboardData(val snapshot: Overview, val status: Health?, val upcoming: List<PlannedEvent>, val series: List<Long>)

fun Book.dashboardData(month: YearMonth, day: java.time.LocalDate): DashboardData {
    val current = at(day)
    return DashboardData(current.overview(month),
        try { current.health(day) } catch (_: ArithmeticException) { null },
        (current.overdue(day) + current.calendar(day, day.plusDays(90), day)).filter { it.kind != Kind.INCOME }.take(3),
        current.balanceSeries(month, day))
}
