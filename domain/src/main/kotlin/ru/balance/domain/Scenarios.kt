package ru.balance.domain

import java.time.LocalDate

data class EarlyOptions(val shorter: EarlyComparison, val lower: EarlyComparison) {
    val interestDifference = Math.subtractExact(shorter.savings, lower.savings)
}

fun Book.earlyOptions(debt: Debt, amount: Long, date: String, today: LocalDate = LocalDate.now()): EarlyOptions? {
    val shorter = compareEarly(debt, amount, date, false, today) ?: return null
    val lower = compareEarly(debt, amount, date, true, today) ?: return null
    return EarlyOptions(shorter, lower)
}

data class CardOptions(
    val outsideGrace: Long,
    val minimums: Long,
    val principalCovered: Long,
    val extra: Long,
    val dailyReserve: Long,
    val protectedInterest: Long,
    val standardInterest: Long?,
    val protectedEnd: String,
    val standardEnd: String?
) {
    val savings get() = standardInterest?.let { Math.subtractExact(it, protectedInterest) }
}

/** Минимумы включают проценты. Льготную сумму уменьшает только погашенный основной долг. */
fun Book.cardOptions(card: Debt, today: LocalDate = LocalDate.now()): CardOptions? {
    val status = graceStatus(card, today) ?: return null
    if (status.covered || status.expired || card.due < today.toString()) return null
    // При частичном платеже за текущий период банк должен обновить оставшийся минимум.
    if (active.any { it.debtId == card.id && it.kind == Kind.PAYMENT && it.date >= card.due }) return null
    val protectedRows = forecast(card, today)
    if (protectedRows.isEmpty()) return null
    val balance = remaining(card)
    val regular = forecast(card, today, false)
    val byDeadline = protectedRows.takeWhile { it.date <= status.deadline }
    val minimums = byDeadline.map { it.payment - it.extra }.total()
    val principal = byDeadline.map { it.principal - minOf(it.principal, it.extra) }.total()
    val priority = if (contract(card).cashFirst) cardBalance(card).cash else 0L
    val days = status.daysLeft + 1
    val extra = status.additional
    return CardOptions(
        balance - graceLines(card, today).filter { it.statement.deadline >= today.toString() }.map { it.required }.total(), minimums, (principal - priority).coerceIn(0, status.required), extra,
        extra / days + if (extra % days == 0L) 0 else 1,
        protectedRows.map { it.interest }.total(),
        regular.takeIf { it.isNotEmpty() }?.map { it.interest }?.total(),
        protectedRows.last().date, regular.lastOrNull()?.date
    )
}
