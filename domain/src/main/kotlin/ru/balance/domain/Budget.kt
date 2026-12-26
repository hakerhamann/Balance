package ru.balance.domain

import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.ChronoUnit

data class Allowance(val category: String, val limit: Long, val used: Long, val reserved: Long) {
    val free get() = Math.subtractExact(Math.subtractExact(limit, used), reserved)
}

data class MonthlyBudget(
    val income: Long,
    val received: Long,
    val expenses: Long,
    val cashExpenses: Long,
    val paid: Long,
    val outstanding: Long,
    val reserved: Long,
    val allowances: List<Allowance>
) {
    val free get() = listOf(cashExpenses, paid, outstanding, reserved).fold(income, Math::subtractExact)
}

/** Ручной план — сумма на весь месяц. Без него берём факт и неподтверждённые доходы. */
fun Book.budget(today: LocalDate): MonthlyBudget {
    val month = YearMonth.from(today)
    val journal = active.filter { it.date.startsWith(month.toString()) }
    val pending = calendar(month.atDay(1), month.atEndOfMonth(), today)
    val expenses = pending.filter { it.kind == Kind.EXPENSE }
    val byId = plans.associateBy { it.id }
    val received = journal.income()
    val settings = settings(month)
    val income = if (settings.income > 0) settings.income else
        Math.addExact(received, pending.filter { it.kind == Kind.INCOME }.map { it.amount }.total())
    // Покупки в кредит входят в лимиты. В свободном бюджете учитывается погашение,
    // а для покупок за собственные средства на карте — изменение их остатка.
    val before = copy(entries = active.filter { it.date < month.atDay(1).toString() })
    val after = copy(entries = before.entries + journal)
    val cardCash = debts.filter { it.card }.map { before.ownOnCard(it) - after.ownOnCard(it) - (after.cardBalance(it).ownWithdrawn - before.cardBalance(it).ownWithdrawn) }.total()
    val cashExpenses = Math.addExact(journal.filter { it.debtId.isEmpty() }.expenses(), cardCash)
    return MonthlyBudget(
        income, received, journal.expenses(), cashExpenses,
        journal.filter { it.kind == Kind.PAYMENT }.map { it.amount }.total(),
        pending.filter { it.kind == Kind.PAYMENT }.map { it.amount }.total(),
        expenses.map { it.amount }.total(),
        settings.limits.map { (name, cap) ->
            val impulse = name == "Спонтанные"
            val used = journal.filter { if (impulse) it.spontaneous else it.category == name }.expenses()
            val reserved = expenses.filter { !impulse && byId[it.planId]?.category == name }.map { it.amount }.total()
            Allowance(name, cap, used, reserved)
        }
    )
}

fun Goal.monthlySaving(today: LocalDate): Long {
    val end = LocalDate.parse(date)
    val months = (ChronoUnit.MONTHS.between(YearMonth.from(today), YearMonth.from(end)) + 1).coerceAtLeast(1)
    val left = (target - saved).coerceAtLeast(0)
    return left / months + if (left % months == 0L) 0 else 1
}

fun Book.contribute(goalId: String, amount: Long): Book {
    require(goalId !in goalAccounts) { "Для связанной цели пополните счёт" }
    val goal = goals.single { it.id == goalId }
    require(amount > 0 && amount <= goal.target - goal.saved)
    return copy(goals = goals.map { if (it.id == goalId) it.copy(saved = it.saved + amount) else it })
}
