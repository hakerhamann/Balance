package ru.balance.domain

import java.time.YearMonth

data class ReportFilter(
    val month: YearMonth, val tab: Int, val member: String?, val category: String?,
    val query: String, val spontaneous: Boolean, val chart: Boolean, val current: YearMonth
)

data class ReportData(
    val rows: List<Entry>, val values: Map<YearMonth, Long>, val chart: Map<YearMonth, List<Long>>,
    val average: Long, val purchases: Long, val change: Long, val before: Long, val after: Long
)

/** Ключ включает все фильтры. Разбиваем журнал по месяцам один раз на запрос. */
fun Book.reportData(filter: ReportFilter, checkpoint: () -> Unit = {}): ReportData = with(filter) {
    val end = month.atEndOfMonth().toString()
    val start = month.minusMonths(11).atDay(1).toString()
    val selected = active.filter {
        it.date in start..end && (member == null || it.member == member) &&
            (category == null || it.category == category) &&
            (query.isBlank() || (it.comment + " " + it.category + " " + it.member).contains(query,true))
    }
    val source = if (spontaneous) selected.filter { it.spontaneous && it.kind == Kind.EXPENSE } else selected
    val groups = source.groupBy { it.date.take(7) }
    val values = mutableMapOf<YearMonth,Long>()
    val series = mutableMapOf<YearMonth,List<Long>>()
    val family = member == null
    val pair = !spontaneous && tab in 0..1
    for (offset in 0L..(if (chart) 11L else 0L)) {
        checkpoint()
        val period = month.minusMonths(offset)
        val rows = groups[period.toString()].orEmpty()
        val amount = when(tab) {
            1 -> rows.income()
            2 -> rows.filter { it.kind == Kind.PAYMENT }.map { it.amount }.total()
            3 -> if (family) netWorth(period) else {
                val first = period.atDay(1).toString()
                val prior = copy(entries = active.filter { it.date < first })
                Math.subtractExact(prior.copy(entries = prior.entries + rows).cash, prior.cash)
            }
            else -> rows.expenses()
        }
        values[period] = amount
        if (chart) series[period] = when {
            period > current -> emptyList()
            family && tab == 2 -> listOfNotNull(closingDebt(period,current))
            family && tab == 3 -> listOf(amount)
            rows.isEmpty() -> emptyList()
            pair && rows.none { it.kind in setOf(Kind.INCOME, Kind.EXPENSE, Kind.REFUND) } -> emptyList()
            pair -> listOf(rows.income(),rows.expenses())
            tab == 2 && rows.none { it.kind == Kind.PAYMENT } -> emptyList()
            else -> listOf(amount)
        }
    }
    ReportData(groups[month.toString()].orEmpty(), values, series,
        if (chart && tab == 0) source.averageExpenses(month,6) else 0,
        if (spontaneous) selected.filter { it.date.startsWith(month.toString()) && it.kind == Kind.EXPENSE }.expenses() else 0,
        if (tab == 3 && family) overview(month).change else 0,
        if (tab == 2 && family) closingDebt(month.minusMonths(1),current) ?: 0 else 0,
        if (tab == 2 && family) closingDebt(month,current) ?: 0 else 0)
}
