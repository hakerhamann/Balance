package ru.balance.domain

import java.time.LocalDate
import java.time.YearMonth
import kotlinx.serialization.Serializable

@Serializable
data class Accrual(val basis: Int = 0, val roundDaily: Boolean = false) {
    init { require(basis in setOf(0, 360, 365, 366)) }
}

fun Book.accrual(debt: Debt) = accruals[debt.id] ?: Accrual()

@Serializable
data class CardCycle(val start: String, val statement: String, val due: String,
                     val graceDays: Int, val monthEnd: Boolean = false) {
    init {
        val first = LocalDate.parse(start)
        val close = LocalDate.parse(statement)
        require(first <= close && close <= LocalDate.parse(due) && graceDays in 1..730)
        require(!monthEnd || close.dayOfMonth == close.lengthOfMonth())
    }

    fun period(offset: Long): CardPeriod {
        require(offset >= 0)
        fun close(n: Long) = LocalDate.parse(statement).plusMonths(n).let {
            if (monthEnd) it.withDayOfMonth(it.lengthOfMonth()) else it
        }
        val from = if (offset == 0L) LocalDate.parse(start) else close(offset - 1).plusDays(1)
        val end = close(offset)
        val payment = maxOf(end, LocalDate.parse(due).plusMonths(offset))
        return CardPeriod(from, end, payment, from.plusDays(graceDays - 1L))
    }
}

data class CardPeriod(val start: LocalDate, val statement: LocalDate, val due: LocalDate, val deadline: LocalDate)

internal fun Book.validateUpdates() {
    accountStarts.forEach { (id, day) ->
        require(accounts.any { it.id == id } && day.length == 10 && LocalDate.parse(day).year in 1..9999)
    }
    if (accountStarts.isNotEmpty()) entries.forEach {
        require(it.date >= accountStarts[it.accountId].orEmpty() && it.date >= accountStarts[it.toId].orEmpty()) {
            "Операция раньше начального остатка счёта"
        }
    }
    require(accruals.keys.all { id -> debts.any { it.id == id } })
    require(cycles.keys.all { id -> debts.any { it.id == id && it.card } })
    require(priorTerms.all { old -> debts.any { it.id == old.id } })
    if (revisions.isNotEmpty()) {
        val journal = entries.associateBy { it.id }
        require(revisions.all { journal[it.id]?.kind == it.kind && !it.cancelled })
    }
}

fun Book.revise(previous: Entry, updated: Entry): Book {
    require(previous.id == updated.id && previous.kind == updated.kind && !previous.cancelled)
    val current = entries.single { it.id == previous.id }
    if (current == updated) return this
    require(current == previous && !previous.id.startsWith("plan|") &&
        previous.id !in feeLinks && previous.id !in feeLinks.values && previous.kind != Kind.WITHDRAWAL)
    // Проверяем новую запись по правилам проведения, оставляем исходный порядок внутри дня.
    copy(entries = entries - previous).post(updated)
    return copy(entries = entries.map { if (it.id == previous.id) updated else it },
        revisions = revisions + previous).checked()
}

data class PaymentDue(val date: LocalDate, val amount: Long)

/** Остаток первого непокрытого взноса, без изменения договорной даты. */
fun Book.nextPayment(debt: Debt, today: LocalDate = LocalDate.now()): PaymentDue? {
    val first = LocalDate.parse(debt.due)
    val event = at(today).paymentEvents(debt, first, first.plusMonths(MONTHS.toLong())).firstOrNull() ?: return null
    return PaymentDue(event.date, event.amount)
}

fun List<Entry>.averageExpenses(end: YearMonth, months: Int): Long {
    require(months in 1..120)
    val first = end.minusMonths(months - 1L).atDay(1).toString()
    val last = end.atEndOfMonth().toString()
    return filter { it.date in first..last }.expenses().toBigDecimal()
        .divide(months.toBigDecimal(), 0, rounding).longValueExact()
}

fun Book.netWorth(month: YearMonth): Long =
    Math.subtractExact(balanceSeries(month, month.atEndOfMonth()).last(), closingDebt(month, month) ?: 0L)
