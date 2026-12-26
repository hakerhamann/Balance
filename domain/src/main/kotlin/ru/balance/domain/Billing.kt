package ru.balance.domain

import java.time.LocalDate
import kotlinx.serialization.Serializable

@Serializable
data class Billing(val daily: Boolean = false, val free: Long = 0, val minimum: Long = 0) {
    fun fee(rule: Contract, amount: Long, available: Long = free): Long {
        require(amount >= 0 && available in 0..free)
        return if (amount <= available) 0 else maxOf(minimum, rule.fee(amount - available))
    }
}

fun Book.billing(debt: Debt) = billingRules[debt.id] ?: Billing()
fun Book.withBilling(debt: Debt, value: Billing) =
    copy(billingRules = billingRules + (debt.id to value)).checked()

fun Book.freeCash(card: Debt, day: LocalDate): Long {
    var available = billing(card).free
    if (available == 0L) return 0
    val start = day.withDayOfMonth(1).toString()
    val end = day.toString()
    for (entry in entries) {
        if (!entry.cancelled && entry.kind == Kind.WITHDRAWAL && entry.debtId == card.id &&
            entry.date in start..end) {
            available -= minOf(available, entry.amount)
            if (available == 0L) break
        }
    }
    return available
}

// Общий знаменатель для обычного и високосного года. Округление только на дату взноса.
private val annual = (365L * 366 * 10000).toBigDecimal()

internal fun Contract.charge(debt: Debt, left: Long, cash: Long, deferred: Long,
                             start: LocalDate, end: LocalDate, daily: Boolean): Long {
    if (!daily) return terms(debt, end).monthlyCharge(left, cash, deferred, end)
    if (end <= start) return 0
    val withdrawn = minOf(left, cash)
    val purchases = left - withdrawn - deferred
    require(purchases >= 0)
    var day = start.plusDays(1)
    var buyWeight = 0L
    var cashWeight = 0L
    var next = steps.indexOfFirst { it.date > day.toString() }.let { if (it < 0) steps.size else it }
    while (day <= end) {
        val step = steps.getOrNull(next - 1)
        val rate = step?.rate ?: debt.rate
        val cashRate = if (step == null) debt.cashRate ?: rate else step.cashRate ?: rate
        val change = steps.getOrNull(next)?.let { LocalDate.parse(it.date) }
        val until = minOf(end, day.withDayOfYear(day.lengthOfYear()), change?.minusDays(1) ?: end)
        val weight = (until.toEpochDay() - day.toEpochDay() + 1) * (if (day.isLeapYear) 365L else 366L)
        buyWeight += weight * rate
        cashWeight += weight * cashRate
        if (until == end) break
        day = until.plusDays(1)
        if (day == change) next++
    }
    fun part(amount: Long, weight: Long) = if (amount == 0L) 0L else
        (amount.toBigDecimal() * weight.toBigDecimal()).divide(annual, 0, rounding).longValueExact()
    return Math.addExact(part(purchases, buyWeight), part(withdrawn, cashWeight))
}

fun Book.periodEstimate(debt: Debt, daily: Boolean): Long {
    val end = LocalDate.parse(debt.due)
    val cash = if (debt.card) cardBalance(debt).cash else 0L
    return contract(debt).charge(debt, remaining(debt), cash, 0, end.minusMonths(1), end, daily)
}
