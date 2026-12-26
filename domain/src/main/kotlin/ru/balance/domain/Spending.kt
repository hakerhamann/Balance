package ru.balance.domain

import java.time.LocalDate

/** Фактические суммы с учётом возвратов, обе границы периода включены. */
data class SpendingPeriod(val from: LocalDate, val through: LocalDate, val rows: List<Entry>) {
    val net = rows.expenses()
    val purchases = rows.filter { it.kind == Kind.EXPENSE }
    val marked = purchases.filter { it.spontaneous }.sortedByDescending { it.amount }
    val unplanned = marked.expenses()
    // Доля среди покупок до возвратов. Возврат не связан с конкретным чеком.
    val unplannedPercent = purchases.expenses().takeIf { it > 0 }?.let {
        unplanned.toBigDecimal().movePointRight(2).divide(it.toBigDecimal(), 1, rounding)
    }
}

data class CategoryChange(
    val category: String,
    val current: Long,
    val previous: Long,
    val change: Long?
)

data class SpendingReview(
    val current: SpendingPeriod,
    val previous: SpendingPeriod,
    val month: SpendingPeriod,
    val categories: List<CategoryChange>,
    val change: Long?
)

/** Не сравниваем неполный текущий месяц с полным предыдущим. */
fun Book.reviewSpending(today: LocalDate, member: String? = null): SpendingReview {
    require(member == null || member in members)
    val first = today.withDayOfMonth(1)
    val last = first.minusMonths(1)
    val commonDays = minOf(today.dayOfMonth, last.lengthOfMonth())
    val entries = active.filter {
        (member == null || member == it.member) && (it.kind == Kind.EXPENSE || it.kind == Kind.REFUND)
    }
    fun period(from: LocalDate, through: LocalDate): SpendingPeriod {
        val range = from.toString()..through.toString()
        return SpendingPeriod(from, through, entries.filter { it.date in range })
    }
    val current = period(first, first.withDayOfMonth(commonDays))
    val previous = period(last, last.withDayOfMonth(commonDays))
    val month = if (current.through == today) current else period(first, today)
    val comparable = current.rows.isNotEmpty() && previous.rows.isNotEmpty()
    val now = current.rows.groupBy { it.category }
    val then = previous.rows.groupBy { it.category }
    val categories = (now.keys + then.keys).map { category ->
        val a = now[category].orEmpty().expenses()
        val b = then[category].orEmpty().expenses()
        CategoryChange(category, a, b, if (comparable) Math.subtractExact(a, b) else null)
    }.sortedWith(compareByDescending<CategoryChange> { it.change }.thenByDescending { it.current }.thenBy { it.category })
    return SpendingReview(current, previous, month, categories,
        if (comparable) Math.subtractExact(current.net, previous.net) else null)
}
