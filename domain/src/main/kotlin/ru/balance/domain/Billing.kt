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
    var available = observations(card.id).lastOrNull {
        (it.data[Field.EFFECTIVE] ?: it.data.day.orEmpty()) <= day.toString() && it.data[Field.FREE]!=null
    }?.data?.amount(Field.FREE) ?: tariff(card, day).free
    val start = day.withDayOfMonth(1).toString()
    val reported = imports.lastOrNull { it.debtId==card.id && it.product.str("asOf")!! in start..day.toString() &&
        it.product.num("freeRemaining")!=null }?.product
    if (reported!=null) available=reported.num("freeRemaining")!!
    if (available == 0L) return 0
    val end = day.toString()
    for (entry in entries) {
        if (!entry.cancelled && entry.kind == Kind.WITHDRAWAL && entry.debtId == card.id &&
            entry.date in start..end && afterCutoff(entry,reported?.str("asOf"))) {
            available -= minOf(available, entry.amount)
            if (available == 0L) break
        }
    }
    return available
}

// Единый знаменатель позволяет суммировать интервалы без промежуточного округления.
private const val common = 365L * 366 * 360
private val annual = (common * 10000).toBigDecimal()

internal fun Contract.charge(debt: Debt, left: Long, cash: Long, deferred: Long,
                             start: LocalDate, end: LocalDate, daily: Boolean, accrual: Accrual = Accrual()): Long {
    if (!daily) return terms(debt, end).monthlyCharge(left, cash, deferred, end)
    if (end <= start) return 0
    val withdrawn = minOf(left, cash)
    val purchases = left - withdrawn - deferred
    require(purchases >= 0)
    var day = start.plusDays(1)
    var buyWeight = 0L
    var cashWeight = 0L
    var rounded = 0L
    fun part(amount: Long, weight: Long) = if (amount == 0L) 0L else
        (amount.toBigDecimal() * weight.toBigDecimal()).divide(annual, 0, rounding).longValueExact()
    var next = steps.indexOfFirst { it.date > day.toString() }.let { if (it < 0) steps.size else it }
    while (day <= end) {
        val step = steps.getOrNull(next - 1)
        val rate = step?.rate ?: debt.rate
        val cashRate = if (step == null) debt.cashRate ?: rate else step.cashRate ?: rate
        val change = steps.getOrNull(next)?.let { LocalDate.parse(it.date) }
        val until = minOf(end, day.withDayOfYear(day.lengthOfYear()), change?.minusDays(1) ?: end)
        val days = until.toEpochDay() - day.toEpochDay() + 1
        val factor = common / (if (accrual.basis == 0) day.lengthOfYear() else accrual.basis)
        if (accrual.roundDaily) {
            val perDay = Math.addExact(part(purchases, factor * rate), part(withdrawn, factor * cashRate))
            rounded = Math.addExact(rounded, Math.multiplyExact(days, perDay))
        } else {
            buyWeight = Math.addExact(buyWeight, Math.multiplyExact(days, factor * rate))
            cashWeight = Math.addExact(cashWeight, Math.multiplyExact(days, factor * cashRate))
        }
        if (until == end) break
        day = until.plusDays(1)
        if (day == change) next++
    }
    if (accrual.roundDaily) return rounded
    return Math.addExact(part(purchases, buyWeight), part(withdrawn, cashWeight))
}

fun Book.periodEstimate(debt: Debt, daily: Boolean, rule: Accrual = accrual(debt),
                        today: LocalDate = LocalDate.now()): Long {
    val current = at(today)
    if (current !== this) return current.periodEstimate(debt,daily,rule,today)
    val periods = dues(debt)
    val cash = if (debt.card) cardBalance(debt).cash else 0L
    return periods.charge(0, remaining(debt), cash, 0, contract(debt), daily, rule)
}
