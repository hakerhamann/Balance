package ru.balance.domain

import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.ChronoUnit

/** Даты всегда отсчитываются от договора, в том числе после короткого февраля. */
class Dues internal constructor(private val debt: Debt, payments: List<Entry>,
                                private val cashPaid: Map<String, Long> = emptyMap()) {
    private val anchor = LocalDate.parse(debt.due)
    private val posted = payments.groupBy {
        val day = LocalDate.parse(it.date)
        val month = ChronoUnit.MONTHS.between(YearMonth.from(anchor), YearMonth.from(day))
        if (anchor.plusMonths(month) > day) month - 1 else month
    }
    private val offset = generateSequence(0L) { it + 1 }.first { paid(it) < debt.payment || debt.payment <= 0 }
    private fun paid(month: Long) = posted[month].orEmpty().map { it.amount }.total()
    fun date(index: Long) = anchor.plusMonths(offset + index)
    fun unpaid(index: Long, payment: Long = debt.payment) = (payment - paid(offset + index)).coerceAtLeast(0)
    internal fun charge(index: Long, balance: Long, cash: Long, deferred: Long, rule: Contract,
                        daily: Boolean, accrual: Accrual, start: LocalDate = date(index - 1)): Long {
        val actual = posted[offset + index].orEmpty()
        val principal = actual.map { it.amount - it.interest }.total()
        val before = Math.addExact(balance, principal)
        val drawn = actual.map { cashPaid[it.id] ?: 0L }.total()
        val split = Math.addExact(cash, drawn)
        val protected = if (deferred == 0L) 0L else minOf(before - split, Math.addExact(deferred, principal - drawn))
        val interest = rule.charge(debt, before, split, protected, start, date(index), daily, accrual)
        return (interest - actual.map { it.interest }.total()).coerceAtLeast(0)
    }
}

internal fun Book.dues(debt: Debt): Dues {
    val payments = regularPayments[debt.id].orEmpty()
    if (!debt.card || payments.isEmpty()) return Dues(debt, payments)
    val cash = mutableMapOf<String, Long>()
    splitBalance(debt, "9999-12-31", { entry, amount -> cash[entry.id] = amount }) { _, _ -> }
    return Dues(debt, payments, cash)
}

/** Будущие проводки не меняют расчёт на выбранный день. */
internal fun Book.at(day: LocalDate): Book {
    val end = day.toString()
    return if (lastEntryDate <= end) this else copy(entries = entries.filter { it.date <= end })
}

fun Book.withOrder(ids: List<String>): Book {
    require(ids.distinct().size == ids.size && ids.all { id -> debts.any { it.id == id } })
    val remaining = ids.iterator()
    val slots = (customOrder + debts.map { it.id }).distinct()
    return copy(customOrder = slots.map { if (it in ids) remaining.next() else it }).checked()
}
