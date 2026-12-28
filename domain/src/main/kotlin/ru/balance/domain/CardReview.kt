package ru.balance.domain

import java.time.LocalDate
import kotlinx.serialization.Serializable

@Serializable
data class Tariff(val date: String, val percent: Int, val fixed: Long, val free: Long, val minimum: Long) {
    init {
        require(LocalDate.parse(date).year in 1..9999 && date.length == 10)
        require(percent in 0..10000 && listOf(fixed, free, minimum).all { it in 0..999999999999999L })
    }
    fun fee(amount: Long, available: Long) = Billing(free = free, minimum = minimum)
        .fee(Contract(percent = percent, fixed = fixed), amount, available)
}

private fun Book.original(card: Debt) = Tariff("0001-01-01", contract(card).percent,
    contract(card).fixed, billing(card).free, billing(card).minimum)

fun Book.tariff(card: Debt, day: LocalDate): Tariff =
    tariffs[card.id]?.lastOrNull { it.date <= day.toString() } ?: original(card)

fun Book.setTariff(card: Debt, value: Tariff, cashFirst: Boolean): Book {
    require(card.card && value.date > "0001-01-01")
    val old = tariffs[card.id] ?: listOf(original(card))
    val history = (old + value).sortedBy { it.date }
    return copy(contracts = contracts + (card.id to contract(card).copy(cashFirst = cashFirst, percent = value.percent, fixed = value.fixed)),
        billingRules = billingRules + (card.id to billing(card).copy(free = value.free, minimum = value.minimum)),
        tariffs = tariffs + (card.id to history)).checked()
}

fun Book.correctWithdrawal(old: Entry, fee: Entry, amount: Long, commission: Long, date: String, note: String): Book {
    require(old.kind == Kind.WITHDRAWAL && feeLinks[old.id] == fee.id && !old.cancelled && !fee.cancelled)
    require(amount > 0 && commission > 0 && LocalDate.parse(date).year in 1..9999)
    val pair = mapOf(old.id to old.copy(amount = amount, date = date, comment = note),
        fee.id to fee.copy(amount = commission, date = date))
    val current = entries.filter { it.id in pair }.associateBy { it.id }
    if (current == pair) return this
    require(current[old.id] == old && current[fee.id] == fee) { "Операция уже изменилась" }
    return copy(entries = entries.map { pair[it.id] ?: it }, revisions = revisions + listOf(old, fee)).checked()
}

data class ReviewLine(val entry: Entry, val credit: Long, val reason: String)
data class Review(val lines: List<ReviewLine>, val amount: Long)

/** Предлагаем только новые заёмные покупки после последней известной выписки. */
fun Book.review(card: Debt, period: CardPeriod, excluded: Set<String> = graceExcluded): Review {
    require(card.card)
    val end = period.statement.toString()
    val cutoff = (statements.filter { it.cardId == card.id }.map { it.since } + card.graceSince)
        .filter { it <= end }.maxOrNull().orEmpty()
    val fees = feeLinks.values.toSet()
    val state = snapshot(card.id,end)?.data
    var balance = (state?.principal ?: state?.total ?: card.opening)
    val rows = mutableListOf<ReviewLine>()
    val start = period.start.toString()
    active.filter { it.debtId == card.id && it.date > state?.day.orEmpty() && it.date <= end }.sortedBy { it.date }.forEach { e ->
        val before = balance.coerceAtLeast(0)
        balance = Math.addExact(balance, e.debtDelta)
        if (e.date < start || e.kind == Kind.PAYMENT) return@forEach
        val delta = balance.coerceAtLeast(0) - before
        val (amount, reason) = when {
            e.date <= cutoff -> 0L to "Уже в периоде выписки"
            e.kind == Kind.WITHDRAWAL -> 0L to "Снятие"
            e.id in fees -> 0L to "Комиссия"
            e.id in excluded -> 0L to "Вне льготы"
            e.kind == Kind.REFUND -> delta to "Возврат"
            delta == 0L -> 0L to "Свои средства"
            else -> delta to "Заёмная часть"
        }
        rows += ReviewLine(e, amount, reason)
    }
    return Review(rows, rows.map { it.credit }.total().coerceIn(0L, cardBalance(card,end).purchases))
}
