package ru.balance.domain

import java.time.LocalDate
import java.time.temporal.ChronoUnit

data class GraceStatus(val required: Long, val daysLeft: Long, val additional: Long, val deadline: String) {
    val expired get() = daysLeft < 0
    val covered get() = required == 0L
}

data class GraceLine(val statement: Statement, val required: Long)

/** Суммы выписок независимы. Каждая копейка основного долга учитывается один раз. */
fun Book.graceLines(card: Debt, today: LocalDate): List<GraceLine> {
    if (!card.card) return emptyList()
    val snapshot = snapshot(card.id,today.toString())?.data
    val imported = observations(card.id).lastOrNull { it.data.windows.isNotEmpty() && it.data.day.orEmpty() <= today.toString() }?.data
    if (imported != null) {
        val terms=imported.windows.filter { it.amount!=null }.sortedBy { it.end }.map {
            Statement(card.id,it.start ?: imported.day.orEmpty(),it.end,it.amount!!)
        }
        val left=terms.map { it.amount }.toMutableList()
        splitBalance(card,today.toString()) { payment,principal ->
            var credit=principal
            for((i,term) in terms.withIndex()) {
                if(payment.date !in term.since..term.deadline) continue
                val used=minOf(credit,left[i])
                left[i]-=used
                credit-=used
                if(credit==0L) break
            }
        }
        return terms.mapIndexed { i,term -> GraceLine(term,left[i]) }
    }
    val base = if (card.graceAmount > 0 && card.grace.isNotEmpty())
        listOf(Statement(card.id, card.graceSince, card.grace, card.graceAmount)) else emptyList()
    val terms = (base + statements.filter { it.cardId == card.id })
        .filter { it.since <= today.toString() }.sortedBy { it.deadline }
    if (terms.isEmpty()) return emptyList()
    val left = terms.map { it.amount }.toMutableList()
    val availableBalance = splitBalance(card, today.toString()) { payment, principal ->
        var credit = principal
        for ((i, term) in terms.withIndex()) {
            if (term.since.isEmpty() || payment.date !in term.since..term.deadline) continue
            val used = minOf(credit, left[i])
            left[i] -= used
            credit -= used
            if (credit == 0L) break
        }
    }
    var available = availableBalance.purchases
    return terms.mapIndexed { i, term ->
        if (term.deadline < today.toString()) {
            GraceLine(term, minOf(left[i], cardBalance(card, term.deadline).purchases))
        } else {
            val required = minOf(left[i], available)
            available -= required
            GraceLine(term, required)
        }
    }
}

fun Book.graceStatus(debt: Debt, today: LocalDate = LocalDate.now()): GraceStatus? {
    val lines = graceLines(debt, today)
    val line = lines.firstOrNull { it.required > 0 && it.statement.deadline >= today.toString() }
        ?: lines.lastOrNull() ?: return null
    val deadline = line.statement.deadline
    val days = ChronoUnit.DAYS.between(today, LocalDate.parse(deadline))
    val required=lines.filter { it.statement.deadline==deadline }.map { it.required }.total()
    val additional = if (days < 0 || required == 0L) 0L else {
        val rows = forecast(debt, today)
        if (rows.isEmpty()) {
            val priority = if (contract(debt).cashFirst) cardBalance(debt).cash else 0L
            Math.addExact(required, priority)
        } else rows.filter { it.date==deadline }.map { it.extra }.total()
    }
    return GraceStatus(required, days, additional, deadline)
}

/** При приоритете снятий для сохранения льготы нужно покрыть и остаток снятий. */
fun Book.forecast(debt: Debt, today: LocalDate = LocalDate.now(), preserve: Boolean = true): List<Installment> {
    if (!canForecast(debt)) return emptyList()
    val snapshot = at(today)
    if (snapshot !== this) return snapshot.forecast(debt, today, preserve)
    val periods = dues(debt)
    val rule = contract(debt)
    val daily = billing(debt).daily
    var left = remaining(debt)
    if (!debt.card) return schedule(debt, left, rule = rule, daily = daily, accrual = accrual(debt), periods = periods)
    var cash = cardBalance(debt).cash
    val terms = if (!preserve) emptyList() else graceLines(debt, today)
        .filter { it.required > 0 && it.statement.deadline >= today.toString() }
    if (terms.isEmpty()) return schedule(debt, left, cash = cash, rule = rule, daily = daily, accrual = accrual(debt), periods = periods)
    val due = periods.date(0)
    if (due < today || debt.rate < 0 || debt.payment <= 0 || left == 0L) return emptyList()
    val rows = mutableListOf<Installment>()
    var index = 0
    val required = terms.map { it.required }.toMutableList()
    var deferred = required.total()
    fun deadline() = terms.getOrNull(index)?.statement?.deadline
    fun settle(): Long {
        val priority = if (rule.cashFirst) cash else 0L
        cash -= priority
        val amount = required[index++]
        deferred -= amount
        left -= amount + priority
        return amount + priority
    }
    var previous = periods.date(-1)
    repeat(MONTHS) { i ->
        val date = periods.date(i.toLong())
        val key = date.toString()
        while (index < terms.size && terms[index].statement.deadline < key) {
            val day = terms[index].statement.deadline
            val on = LocalDate.parse(day)
            val charge = if (daily) rule.charge(debt, left, cash, deferred, previous, on, true, accrual(debt)) else 0L
            previous = maxOf(previous, on)
            val extra = settle()
            if (extra > 0) rows += Installment(day, extra, charge, left, Math.addExact(extra, charge))
            if (left == 0L) return rows
        }
        val minimum = periods.unpaid(i.toLong())
        if (minimum == 0L) { previous = date; return@repeat }
        val interest = periods.charge(i.toLong(), left, cash, deferred, rule, daily, accrual(debt), previous)
        previous = date
        if (interest >= minimum) return emptyList()
        val principal = minOf(minimum - interest, left)
        val toCash = if (rule.cashFirst) minOf(principal, cash) else 0L
        cash = minOf(cash - toCash, left - principal)
        var paid = principal - toCash
        while (paid > 0 && index < terms.size) {
            val used = minOf(paid, required[index])
            required[index] -= used
            deferred -= used
            paid -= used
            if (required[index] == 0L) index++
        }
        left -= principal
        val extra = if (deadline() == key) settle() else 0L
        rows += Installment(key, principal + extra, interest, left, extra)
        if (left == 0L) return rows
    }
    return emptyList()
}
