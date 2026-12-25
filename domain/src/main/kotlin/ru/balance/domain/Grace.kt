package ru.balance.domain

import java.time.LocalDate
import java.time.temporal.ChronoUnit

data class GraceStatus(
    val required: Long,
    val daysLeft: Long,
    val additional: Long
) {
    val expired get() = daysLeft < 0
    val covered get() = required == 0L
}

private fun Book.graceRequirement(card: Debt, today: LocalDate): Pair<LocalDate, Long>? {
    if (!card.card || card.graceAmount <= 0L) return null
    val until = runCatching { LocalDate.parse(card.grace) }.getOrNull() ?: return null
    val cutoff = minOf(until, today).toString()
    val onTime = active.filter { it.debtId == card.id && it.date <= cutoff }
    val balanceAtCutoff = Math.addExact(card.opening, onTime.map { it.debtDelta }.total()).coerceAtLeast(0)
    // Without a statement date, the manually entered amount is already a net amount.
    val paid = if (card.graceSince.isEmpty()) 0L else {
        val since = runCatching { LocalDate.parse(card.graceSince) }.getOrNull() ?: return null
        if (since > until || since > today) return null
        onTime.filter { it.kind == Kind.PAYMENT && it.date >= card.graceSince }
            .map { it.amount - it.interest }.total()
    }
    return until to minOf(balanceAtCutoff, (card.graceAmount - paid).coerceAtLeast(0))
}

fun Book.graceStatus(debt: Debt, today: LocalDate = LocalDate.now()): GraceStatus? {
    val (until, required) = graceRequirement(debt, today) ?: return null
    val additional = when {
        until < today || required == 0L -> 0L
        else -> {
            val rows = forecast(debt, today)
            if (rows.isEmpty()) required else rows.map { it.extra }.total()
        }
    }
    return GraceStatus(required, ChronoUnit.DAYS.between(today, until), additional)
}

/** Сценарий сохранения льготы. Проценты взимаются только с суммы вне льготного остатка. */
fun Book.forecast(debt: Debt, today: LocalDate = LocalDate.now()): List<Installment> {
    var left = remaining(debt)
    val terms = graceRequirement(debt, today)
    if (terms == null || terms.first < today || terms.second == 0L) return schedule(debt, left)
    val due = runCatching { LocalDate.parse(debt.due) }.getOrNull() ?: return emptyList()
    if (due < today || debt.rate < 0 || debt.payment <= 0 || left == 0L) return emptyList()
    val deadline = terms.first
    var deferred = minOf(left, terms.second)
    val rows = mutableListOf<Installment>()
    repeat(MONTHS) { i ->
        val date = due.plusMonths(i.toLong())
        if (date > deadline && deferred > 0) {
            left -= deferred
            rows += Installment(deadline.toString(), deferred, 0, left, deferred)
            deferred = 0
            if (left == 0L) return rows
        }
        val interest = MonthlyInterest.charge(left - deferred, debt.rate, date)
        if (interest >= debt.payment) return emptyList()
        val principal = minOf(debt.payment - interest, left)
        deferred = (deferred - principal).coerceAtLeast(0L)
        val additional = if (date == deadline) deferred else 0L
        deferred -= additional
        left -= principal + additional
        rows += Installment(date.toString(), principal + additional, interest, left, additional)
        if (left == 0L) return rows
    }
    return emptyList()
}
