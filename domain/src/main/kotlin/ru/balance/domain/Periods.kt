package ru.balance.domain

import java.time.LocalDate
import java.time.YearMonth
import kotlinx.serialization.Serializable

@Serializable
data class BudgetSettings(val income: Long, val limits: Map<String, Long>)

fun Book.settings(month: YearMonth) = budgets[month.toString()] ?: BudgetSettings(incomePlan, limits)

fun Book.withBudget(month: YearMonth, value: BudgetSettings?) = copy(
    budgets = if (value == null) budgets - month.toString() else budgets + (month.toString() to value)
).checked()

@Serializable
data class Occurrence(val planId: String, val date: String, val amount: Long?) // null — пропуск

fun Book.changeOccurrence(id: String, date: LocalDate, amount: Long?): Book {
    val plan = plans.single { it.id == id }
    val day = date.toString()
    require(active.none { it.plannedId == id && it.date == day }) { "Сначала отмените операцию в журнале" }
    val rest = exceptions.filterNot { it.planId == id && it.date == day }
    return copy(exceptions = if (amount == plan.amount) rest else rest + Occurrence(id, day, amount)).checked()
}

internal fun Book.validatePeriods() {
    val max = 999_999_999_999_999L
    budgets.forEach { (key, value) ->
        require(key.length == 7 && YearMonth.parse(key).year in 1..9999)
        require(value.income in 0..max && value.limits.all { it.key.isNotBlank() && it.value in 1..max })
    }
    val templates = plans.associateBy { it.id }
    require(exceptions.distinctBy { it.planId to it.date }.size == exceptions.size)
    exceptions.forEach {
        val plan = requireNotNull(templates[it.planId])
        require(plan.frequency != Frequency.ONCE && it.date.length == 10 && plan.occurs(LocalDate.parse(it.date)))
        require(it.amount == null || it.amount in 1..max)
    }
    debtStarts.forEach { (id, day) ->
        val debt = requireNotNull(debts.find { it.id == id })
        require(day.length == 10 && LocalDate.parse(day).year in 1..9999 && day <= debt.due)
        require(entries.none { it.debtId == id && it.date < day }) { "Есть операции до даты открытия" }
    }
}
