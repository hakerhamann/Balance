package ru.balance.domain

import java.math.BigDecimal
import java.math.MathContext
import java.time.LocalDate
import java.time.YearMonth

private val divisor = BigDecimal(120_000)
private val precision = MathContext.DECIMAL128
internal const val MONTHS = 600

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
    val remaining: Long,
    val extra: Long = 0L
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

private fun partialInterest(left: Long, rate: Int, days: Long, period: Long) =
    (left.toBigDecimal() * rate.toBigDecimal() * days.toBigDecimal())
        .divide(divisor * period.toBigDecimal(), 0, rounding).longValueExact()

/** Внеочередной взнос между плановыми датами включает проценты за прошедшую часть месяца. */
fun schedule(
    debt: Debt,
    balance: Long,
    extra: Long = 0,
    reducePayment: Boolean = false,
    extraDate: String = debt.due,
    policy: InterestPolicy = MonthlyInterest,
    cash: Long = 0,
    rule: Contract = Contract(),
    daily: Boolean = false,
    accrual: Accrual = Accrual(),
    periods: Dues? = null
): List<Installment> {
    if (balance <= 0 || debt.rate < 0 || debt.payment <= 0 || extra < 0) return emptyList()
    val due = runCatching { LocalDate.parse(debt.due) }.getOrNull() ?: return emptyList()
    val from = runCatching { LocalDate.parse(extraDate) }.getOrNull() ?: return emptyList()
    val dates = periods ?: Dues(debt, emptyList())
    if (extra > 0 && from < dates.date(-1)) return emptyList()
    val recalculate = reducePayment && extra > 0
    val term = if (recalculate) schedule(debt, balance, policy = policy, cash = cash, rule = rule, daily = daily, accrual = accrual, periods = dates).size else 0
    if (recalculate && term == 0) return emptyList()
    val rows = mutableListOf<Installment>()
    var left = balance
    fun accrued(days: Long, period: Long, date: LocalDate): Long {
        val withdrawal = rule.cashLeft(left, balance, cash)
        if (daily) return rule.charge(debt, left, withdrawal, 0, date.minusDays(days), date, true, accrual)
        val current = rule.terms(debt, date)
        return Math.addExact(partialInterest(left - withdrawal, current.rate, days, period),
            partialInterest(withdrawal, current.cashRate ?: current.rate, days, period))
    }
    fun paymentFor(months: Int): Long {
        if (!daily && cash == 0L && rule.steps.isEmpty())
            return annuity(left, debt.rate, months)
        // Подбираем минимальный целый взнос, погашающий обе части в пределах срока.
        var low = 1L
        var high = debt.payment
        while (low < high) {
            val candidate = low + (high - low) / 2
            var rest = left
            for (step in 0 until months) {
                val on = dates.date((term - months + step).toLong())
                val previous = dates.date((term - months + step - 1).toLong())
                val start = if (daily && step == 0) maxOf(previous, from) else previous
                val principal = candidate - rule.charge(debt, rest,
                    rule.cashLeft(rest, balance, cash), 0, start, on, daily, accrual)
                if (principal <= 0L) break
                rest -= minOf(rest, principal)
                if (rest == 0L) break
            }
            if (rest == 0L) high = candidate else low = candidate + 1
        }
        return low
    }
    var once = extra
    var payment = debt.payment
    repeat(MONTHS) { i ->
        val date = dates.date(i.toLong())
        if (dates.unpaid(i.toLong()) == 0L) return@repeat
        val interest = if (once > 0 && from < date) {
            // Дробление периода поддерживается только для стандартной месячной модели.
            if (policy !== MonthlyInterest) return emptyList()
            val start = dates.date(i - 1L)
            val days = date.toEpochDay() - start.toEpochDay()
            val elapsed = from.toEpochDay() - start.toEpochDay()
            val charged = accrued(elapsed, days, from)
            if (once <= charged) return emptyList()
            val paid = minOf(left, once - charged)
            left -= paid
            rows += Installment(from.toString(), paid, charged, left, paid + charged)
            if (left == 0L) return rows
            once = 0
            if (recalculate) {
                val newPayment = paymentFor(term - i)
                payment = minOf(payment, newPayment.coerceAtLeast(1L))
            }
            accrued(days - elapsed, days, date)
        } else if (policy === MonthlyInterest) dates.charge(i.toLong(), left,
            rule.cashLeft(left, balance, cash), 0, rule, daily, accrual)
        else policy.charge(left, rule.terms(debt, date).rate, date)
        val last = term == i + 1
        val installment = dates.unpaid(i.toLong(), payment)
        if (installment <= interest && !last) return emptyList()
        val principal = if (last) left else minOf(left, installment - interest)
        left -= principal
        val added = if (date == from) minOf(once, left) else 0L
        if (added > 0) {
            once = 0
            left -= added
            if (term > i + 1) {
                payment = minOf(payment, paymentFor(term - i - 1).coerceAtLeast(1L))
            }
        }
        rows += Installment(date.toString(), principal + added, interest, left, added)
        if (left == 0L) return rows
    }
    return emptyList()
}

data class EarlyComparison(
    val before: List<Installment>,
    val after: List<Installment>,
    val applied: Long,
    val savings: Long,
    val nextPayment: Long,
    val monthsSaved: Int
)

fun Book.compareEarly(
    debt: Debt,
    amount: Long,
    date: String,
    reducePayment: Boolean,
    today: LocalDate = LocalDate.now()
): EarlyComparison? {
    if (!canForecast(debt)) return null
    val whenPaid = runCatching { LocalDate.parse(date) }.getOrNull() ?: return null
    val snapshot = at(today)
    if (snapshot !== this) return snapshot.compareEarly(debt, amount, date, reducePayment, today)
    val periods = dues(debt)
    if (whenPaid < today || amount <= 0 || periods.date(0) < today) return null
    val left = remaining(debt)
    val cash = if (debt.card) cardBalance(debt).cash else 0L
    val before = schedule(debt, left, cash = cash, rule = contract(debt), daily = billing(debt).daily, accrual = accrual(debt), periods = periods)
    if (before.isEmpty() || date >= before.last().date) return null
    val after = schedule(debt, left, amount, reducePayment, date, cash = cash, rule = contract(debt), daily = billing(debt).daily, accrual = accrual(debt), periods = periods)
    val applied = after.firstOrNull { it.extra > 0 }?.extra ?: return null
    val saved = before.map { it.interest }.total() - after.map { it.interest }.total()
    return EarlyComparison(
        before, after, applied, saved, after.firstOrNull { it.date > date }?.payment ?: 0L,
        before.size - after.count { it.extra != it.payment }
    )
}

enum class Strategy { AVALANCHE, SNOWBALL, CUSTOM, HYBRID }
data class PlanMonth(val date: String, val payment: Long, val interest: Long, val remaining: Long)
data class Plan(
    val order: List<Debt>,
    val end: String,
    val interest: Long,
    val timeline: List<PlanMonth> = emptyList()
)

/** Ежемесячный бюджет сохраняется после закрытия долга. */
fun Book.plan(
    strategy: Strategy,
    extra: Long = 0,
    order: List<String> = customOrder,
    policy: InterestPolicy = MonthlyInterest,
    today: LocalDate = LocalDate.now()
): Plan? {
    val snapshot = at(today)
    if (snapshot !== this) return snapshot.plan(strategy, extra, order, policy, today)
    val open = debts.filter { remaining(it) > 0 }
    if (extra < 0 || open.isEmpty() || open.any { !canForecast(it) || it.rate < 0 || it.payment <= 0 }) return null
    val high = open.sortedByDescending { effective(it, today).rate }
    val small = open.sortedBy(::remaining)
    val sorted = when (strategy) {
        Strategy.AVALANCHE -> high
        Strategy.SNOWBALL -> small
        Strategy.CUSTOM -> open.sortedBy { order.indexOf(it.id).takeIf { n -> n >= 0 } ?: Int.MAX_VALUE }
        Strategy.HYBRID -> high.sortedBy { high.indexOf(it) + small.indexOf(it) }
    }
    val periods = runCatching { sorted.map(::dues) }.getOrNull() ?: return null
    val dates = periods.map { it.date(0) }
    val withdrawals = sorted.map { if (it.card) cardBalance(it).cash else 0L }
    val opening = sorted.map(::remaining)
    val balances = opening.toMutableList()
    val timeline = mutableListOf<PlanMonth>()
    val start = YearMonth.from(dates.minOrNull()!!)
    val first = dates.map { java.time.temporal.ChronoUnit.MONTHS.between(start, YearMonth.from(it)) }
    var cost = 0L
    var end = dates.minOrNull()!!
    repeat(MONTHS) { month ->
        val costBefore = cost
        val budget = Math.addExact(extra, sorted.indices.filter { first[it] <= month }.map { periods[it].unpaid(month - first[it]) }.total())
        var available = budget
        sorted.forEachIndexed { index, debt ->
            val left = balances[index]
            if (left > 0 && month >= first[index]) {
                val i = month - first[index]
                val minimum = periods[index].unpaid(i)
                if (minimum == 0L) return@forEachIndexed
                val date = periods[index].date(i)
                end = maxOf(end, date)
                val rule = contract(debt)
                val cash = rule.cashLeft(left, opening[index], withdrawals[index])
                val interest = if (policy === MonthlyInterest)
                    periods[index].charge(i, left, cash, 0, rule, billing(debt).daily, accrual(debt))
                    else policy.charge(left, rule.terms(debt, date).rate, date)
                if (interest >= minimum) return null
                val paid = minOf(left, minimum - interest)
                cost = Math.addExact(cost, interest)
                balances[index] -= paid
                available -= paid + interest
            }
        }
        for (index in balances.indices) {
            if (month < first[index]) continue
            val paid = minOf(balances[index], available)
            balances[index] -= paid
            available -= paid
        }
        if (available < budget) timeline += PlanMonth(
            end.toString(), budget - available, cost - costBefore, balances.total()
        )
        if (balances.all { it == 0L }) return Plan(sorted, end.toString(), cost, timeline)
    }
    return null
}

fun debtLoad(payments: Long, income: Long): Int? =
    if (income <= 0) null else payments.toBigDecimal().movePointRight(2)
        .divide(income.toBigDecimal(), 0, rounding).intValueExact()

fun cashForecast(opening: Long, income: Long, expenses: Long, payments: Long): Long =
    Math.subtractExact(Math.subtractExact(Math.addExact(opening, income), expenses), payments)
