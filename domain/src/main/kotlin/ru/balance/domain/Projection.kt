package ru.balance.domain

import java.math.BigDecimal
import java.math.MathContext
import java.time.LocalDate

private val divisor = BigDecimal(120_000)
private val precision = MathContext.DECIMAL128
private const val MONTHS = 600

fun interface InterestPolicy {
    fun charge(principal: Long, rate: Int, date: LocalDate): Long
}

object MonthlyInterest : InterestPolicy {
    override fun charge(principal: Long, rate: Int, date: LocalDate): Long =
        (principal.toBigDecimal() * rate.toBigDecimal()).divide(divisor, 0, rounding).longValueExact()
}

fun annuity(balance: Long, rate: Int, months: Int): Long {
    require(balance >= 0 && rate >= 0 && months in 1..MONTHS)
    if (rate == 0) return balance.toBigDecimal().divide(months.toBigDecimal(), 0, rounding).longValueExact()
    val monthly = rate.toBigDecimal().divide(divisor, precision)
    val power = (BigDecimal.ONE + monthly).pow(months, precision)
    return (balance.toBigDecimal() * monthly * power).divide(power - BigDecimal.ONE, 0, rounding)
        .longValueExact()
}

data class Installment(
    val date: String,
    val principal: Long,
    val interest: Long,
    val remaining: Long
) {
    val payment get() = Math.addExact(principal, interest)
}

fun differentiated(balance: Long, rate: Int, months: Int, due: LocalDate): List<Installment> {
    require(balance > 0 && rate >= 0 && months in 1..MONTHS)
    var left = balance
    return List(months) { i ->
        val date = due.plusMonths(i.toLong())
        val interest = MonthlyInterest.charge(left, rate, date)
        val principal = balance / months + if (i < balance % months) 1L else 0L
        left -= principal
        Installment(date.toString(), principal, interest, left)
    }
}

/** Предварительный график. Разовый взнос зачитывается в первую платёжную дату не ранее extraDate. */
fun schedule(
    debt: Debt,
    balance: Long,
    extra: Long = 0,
    reducePayment: Boolean = false,
    extraDate: String = debt.due,
    policy: InterestPolicy = MonthlyInterest
): List<Installment> {
    if (balance <= 0 || debt.rate < 0 || debt.payment <= 0 || extra < 0) return emptyList()
    val due = runCatching { LocalDate.parse(debt.due) }.getOrNull() ?: return emptyList()
    val from = runCatching { LocalDate.parse(extraDate) }.getOrNull() ?: return emptyList()
    val term = if (reducePayment && extra > 0) schedule(debt, balance, policy = policy).size else 0
    val rows = mutableListOf<Installment>()
    var left = balance
    var once = extra
    var payment = debt.payment
    repeat(MONTHS) { i ->
        val date = due.plusMonths(i.toLong())
        val interest = policy.charge(left, debt.rate, date)
        val last = term == i + 1
        if (payment <= interest && !last) return emptyList()
        var principal = if (last) left else minOf(left, payment - interest)
        if (once > 0 && date >= from) {
            principal += minOf(once, left - principal)
            once = 0
            if (term > i + 1) payment = annuity(left - principal, debt.rate, term - i - 1).coerceAtLeast(1L)
        }
        left -= principal
        rows += Installment(date.toString(), principal, interest, left)
        if (left == 0L) return rows
    }
    return emptyList()
}

enum class Strategy { AVALANCHE, SNOWBALL, CUSTOM, HYBRID }
data class Plan(val order: List<Debt>, val end: String, val interest: Long)

/** Ежемесячный бюджет сохраняется после закрытия долга. */
fun Book.plan(
    strategy: Strategy,
    extra: Long = 0,
    order: List<String> = emptyList(),
    policy: InterestPolicy = MonthlyInterest
): Plan? {
    val open = debts.filter { remaining(it) > 0 }
    if (extra < 0 || open.isEmpty() || open.any { it.rate < 0 || it.payment <= 0 }) return null
    val high = open.sortedByDescending { it.rate }
    val small = open.sortedBy(::remaining)
    val sorted = when (strategy) {
        Strategy.AVALANCHE -> high
        Strategy.SNOWBALL -> small
        Strategy.CUSTOM -> open.sortedBy { order.indexOf(it.id).takeIf { n -> n >= 0 } ?: Int.MAX_VALUE }
        Strategy.HYBRID -> high.sortedBy { high.indexOf(it) + small.indexOf(it) }
    }
    val dates = sorted.map { runCatching { LocalDate.parse(it.due) }.getOrNull() ?: return null }
    val balances = sorted.map(::remaining).toMutableList()
    val budget = Math.addExact(extra, sorted.map { it.payment }.total())
    var cost = 0L
    var end = dates.minOrNull()!!
    repeat(MONTHS) { month ->
        var available = budget
        sorted.forEachIndexed { index, debt ->
            val left = balances[index]
            if (left > 0) {
                val date = dates[index].plusMonths(month.toLong())
                end = maxOf(end, date)
                val interest = policy.charge(left, debt.rate, date)
                if (interest >= debt.payment) return null
                val paid = minOf(left, debt.payment - interest)
                cost = Math.addExact(cost, interest)
                balances[index] -= paid
                available -= paid + interest
            }
        }
        for (index in balances.indices) {
            val paid = minOf(balances[index], available)
            balances[index] -= paid
            available -= paid
        }
        if (balances.all { it == 0L }) return Plan(sorted, end.toString(), cost)
    }
    return null
}

fun debtLoad(payments: Long, income: Long): Int? =
    if (income <= 0) null else payments.toBigDecimal().movePointRight(2)
        .divide(income.toBigDecimal(), 0, rounding).intValueExact()

fun cashForecast(opening: Long, income: Long, expenses: Long, payments: Long): Long =
    Math.subtractExact(Math.subtractExact(Math.addExact(opening, income), expenses), payments)
