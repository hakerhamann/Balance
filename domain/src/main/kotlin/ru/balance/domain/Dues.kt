package ru.balance.domain

import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.ChronoUnit

/** Даты всегда отсчитываются от договора, в том числе после короткого февраля. */
class Dues internal constructor(private val debt: Debt, payments: List<Entry>,
                                private val cashPaid: Map<String, Long> = emptyMap(),
                                points: List<Point> = emptyList(), private val since: String? = null,
                                private val holiday: ClosedRange<String>? = null) {
    private val anchor = LocalDate.parse(debt.due)
    private val overrides = points.associateBy { YearMonth.from(LocalDate.parse(it.date)) }
    private fun point(month: Long) = overrides[YearMonth.from(anchor.plusMonths(month))]
    private fun planned(month: Long) = point(month)?.let { LocalDate.parse(it.date) } ?: anchor.plusMonths(month)
    private val posted = payments.groupBy {
        val day = LocalDate.parse(it.date)
        val month = ChronoUnit.MONTHS.between(YearMonth.from(anchor), YearMonth.from(day))
        if (since != null && day < anchor) 0L else if (planned(month) > day) month - 1 else month
    }
    private fun skipped(i: Long) = point(i)?.paid == true || holiday?.contains(planned(i).toString()) == true
    private val offset = (0L until MONTHS.toLong()).firstOrNull {
        !skipped(it) && (paid(it) < (point(it)?.amount ?: debt.payment) || debt.payment <= 0)
    } ?: MONTHS.toLong()
    private fun paid(month: Long) = posted[month].orEmpty().map { it.amount }.total()
    internal fun partiallyPaid(index: Long) = paid(offset + index) > 0L
    fun date(index: Long) = planned(offset + index)
    fun unpaid(index: Long, payment: Long = debt.payment) = if (skipped(offset+index)) 0L else ((point(offset+index)?.amount ?: payment) - paid(offset + index)).coerceAtLeast(0)
    internal fun charge(index: Long, balance: Long, cash: Long, deferred: Long, rule: Contract,
                        daily: Boolean, accrual: Accrual, start: LocalDate = date(index - 1)): Long {
        val actual = posted[offset + index].orEmpty()
        val principal = actual.map { it.amount - it.interest }.total()
        val before = Math.addExact(balance, principal)
        val drawn = actual.map { cashPaid[it.id] ?: 0L }.total()
        val split = Math.addExact(cash, drawn)
        val protected = if (deferred == 0L) 0L else minOf(before - split, Math.addExact(deferred, principal - drawn))
        val first = if (since!=null) maxOf(start,LocalDate.parse(since)) else start
        val cost = point(offset+index)?.interest
        val interest = cost ?: rule.charge(debt, before, split, protected, first, date(index), daily, accrual)
        return (interest - actual.map { it.interest }.total()).coerceAtLeast(0)
    }
}

internal fun Book.dues(debt: Debt): Dues {
    val state = snapshot(debt.id)?.data
    val payments = regularPayments[debt.id].orEmpty().filter { afterCutoff(it,state?.day) }
    val start = fact(debt.id,Field.HOLIDAY_START)
    val end = fact(debt.id,Field.HOLIDAY_END)
    val holiday = if (start!=null && end!=null) start..end else null
    if (!debt.card || payments.isEmpty()) return Dues(debt, payments,points=activePoints(debt),since=state?.day,holiday=holiday)
    val cash = mutableMapOf<String, Long>()
    splitBalance(debt, "9999-12-31", { entry, amount -> cash[entry.id] = amount }) { _, _ -> }
    return Dues(debt, payments, cash,activePoints(debt),state?.day,holiday)
}

/** Будущие проводки не меняют расчёт на выбранный день. */
internal fun Book.at(day: LocalDate): Book {
    val end = day.toString()
    val history = bankHistory.mapValues { (_,v) -> v.filter { it.data.day.orEmpty() <= end } }
    return if (lastEntryDate <= end && history == bankHistory) this
        else copy(entries = entries.filter { it.date <= end }, bankHistory=history, imports=imports.filter { it.product.str("asOf")!!<=end })
}

fun Book.withOrder(ids: List<String>): Book {
    require(ids.distinct().size == ids.size && ids.all { id -> debts.any { it.id == id } })
    val remaining = ids.iterator()
    val slots = (customOrder + debts.map { it.id }).distinct()
    return copy(customOrder = slots.map { if (it in ids) remaining.next() else it }).checked()
}
