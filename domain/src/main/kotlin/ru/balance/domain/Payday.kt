package ru.balance.domain

import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.ChronoUnit

data class BalanceStep(val event: PlannedEvent, val balance: Long)
data class Payday(
    val liquid: Long, val reserve: Long, val choices: List<PlannedEvent>, val until: LocalDate?,
    val upcoming: List<PlannedEvent>, val steps: List<BalanceStep>, val complete: Boolean,
    val obligations: Long, val free: Long?, val daily: Long?, val gap: Pair<LocalDate, Long>?
) {
    val wholeRubles get() = daily?.let { it / 100 * 100 }
}

/** Зарплата не входит в остаток. Расходы в день зачисления считаем первыми. */
fun Book.payday(today: LocalDate, plan: String = "", once: LocalDate? = null, reserve: Long = 0): Payday {
    require(reserve >= 0)
    val book = at(today)
    if (book !== this) return book.payday(today, plan, once, reserve)
    val own = accounts.filterNot { it.archived }.map(::balance).total()
    val liquid = Math.addExact(own, debts.map(::ownOnCard).total())
    val year = today.plusYears(1)
    val planned = planEvents(today,year)
    val choices = planned.filter { it.kind == Kind.INCOME }.distinctBy { it.planId }
    val until = when {
        once != null -> once.takeIf { it in today..year }
        plan.isNotEmpty() -> choices.find { it.planId == plan }?.date
        else -> choices.singleOrNull()?.date
    }
    val end = until ?: today
    val dues = debts.flatMap { debt ->
        paymentEvents(debt, LocalDate.MIN, year).toList()
    }.sortedBy { it.date }
    val upcoming = dues.take(2)
    val past = plans.filter { it.kind==Kind.EXPENSE }
        .minOfOrNull { LocalDate.parse(it.start) }?.let { first ->
            val start=moves.minOfOrNull { LocalDate.parse(it.target) }?.let { minOf(it,first) } ?: first
            if(start<today) planEvents(start,today.minusDays(1)).filter { it.kind==Kind.EXPENSE } else emptyList()
        }.orEmpty()
    val events = (dues + past + planned).filter { it.kind != Kind.INCOME && it.date <= end }
        .sortedBy { it.date }
    val complete = until != null && (accounts.any { !it.archived } || liquid > 0) &&
        debts.none { liability(it) > 0 && (!canForecast(it) || it.due == UNKNOWN_DATE || it.payment <= 0 ||
            dues.none { row -> row.debtId == it.id } && it.due <= end.toString()) }
    var balance = Math.subtractExact(liquid, reserve)
    var gap = if (balance < 0) today to Math.negateExact(balance) else null
    val steps = events.map {
        balance = Math.subtractExact(balance, it.amount)
        if (gap == null && balance < 0) gap = maxOf(today, it.date) to Math.negateExact(balance)
        BalanceStep(it, balance)
    }
    val days = ChronoUnit.DAYS.between(today, end)
    return Payday(liquid, reserve, choices, until, upcoming, steps, complete, events.map { it.amount }.total(),
        balance.takeIf { until != null }, if (days > 0) balance.coerceAtLeast(0) / days else null, gap)
}

data class PaymentMonth(val due: List<PlannedEvent>, val paid: List<Entry>, val left: Long, val load: Long)
fun Book.paymentMonth(month: YearMonth, today: LocalDate): PaymentMonth {
    val current = at(today)
    val due = current.debts.flatMap { current.paymentEvents(it, month.atDay(1), month.atEndOfMonth()).toList() }
        .sortedBy { it.date }
    val paid = current.regularPayments.values.flatten().filter { it.date.startsWith(month.toString()) }
    val left = due.map { it.amount }.total()
    return PaymentMonth(due, paid, left, Math.addExact(left, paid.map { it.amount }.total()))
}

/** Проверяем зачисление именно в выбранный период по прежним правилам договора. */
fun Book.markPayment(event: PlannedEvent, entry: Entry, today: LocalDate): Book {
    require(entry.kind == Kind.PAYMENT && entry.debtId == event.debtId && entry.date <= today.toString())
    if (entries.any { it.id == entry.id }) return post(entry)
    fun Book.left() = calendar(event.date, event.date, today).singleOrNull { it.debtId == entry.debtId }?.amount ?: 0L
    require(left() == event.amount && entry.amount in 1..event.amount) { "Остаток изменился. Сверьте платёж" }
    val updated = post(entry)
    require(updated.left() == event.amount - entry.amount) {
        "Дата не соответствует периоду платежа. Сверьте график и дату зачисления"
    }
    return updated
}

data class Slice(val label: String, val categories: List<String>, val amount: Long)
fun List<Entry>.expenseSlices(): List<Slice> {
    val rows = filter { !it.cancelled && it.kind in setOf(Kind.EXPENSE, Kind.REFUND) }
        .groupBy { it.category }.map { Slice(it.key, listOf(it.key), it.value.expenses()) }
        .sortedByDescending { it.amount }
    if (rows.size <= 4 || rows.any { it.amount < 0 }) return rows
    val largest = rows.filterNot { it.label=="Прочее" }.take(3)
    val other = rows.filterNot { it in largest }
    return largest + Slice("Прочее", other.flatMap { it.categories }, other.map { it.amount }.total())
}


data class MonthAnalysis(
    val spending:SpendingPeriod, val slices:List<Slice>, val payments:List<Entry>,
    val interest:Long, val principal:Long
)

fun Book.monthAnalysis(month:YearMonth):MonthAnalysis {
    val prefix=month.toString()
    val rows=active.filter { it.date.startsWith(prefix) }
    val payments=rows.filter { it.kind==Kind.PAYMENT }
    val expenses=rows.filter { it.kind==Kind.EXPENSE || it.kind==Kind.REFUND }
    return MonthAnalysis(SpendingPeriod(month.atDay(1),month.atEndOfMonth(),expenses),
        expenses.expenseSlices(),payments,payments.map { it.interest }.total(),
        payments.map { Math.subtractExact(it.amount,it.interest) }.total())
}
