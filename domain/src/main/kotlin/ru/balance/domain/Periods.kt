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
    require(!posted(id, day)) { "Сначала отмените операцию в журнале" }
    val rest = exceptions.filterNot { it.planId == id && it.date == day }
    return copy(moves = moves.filterNot { amount == null && it.planId == id && it.original == day },
        exceptions = if (amount == plan.amount) rest else rest + Occurrence(id, day, amount)).checked()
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
    require(moves.distinctBy { it.planId to it.original }.size == moves.size)
    require(moves.distinctBy { it.planId to it.target }.size == moves.size) { "На выбранную дату уже перенесена операция этой серии" }
    val skipped = exceptions.filter { it.amount == null }.map { it.planId to it.date }.toSet()
    moves.forEach {
        val plan = requireNotNull(templates[it.planId])
        require(it.original.length == 10 && plan.occurs(LocalDate.parse(it.original))) { "Сначала верните перенесённые даты" }
        require((it.planId to it.original) !in skipped)
        val target = LocalDate.parse(it.target)
        require(it.target.length == 10 && target.year in 1..9999)
        require(!plan.occurs(target)) { "На эту дату уже запланирована операция этой серии" }
    }
    debtStarts.forEach { (id, day) ->
        val debt = requireNotNull(debts.find { it.id == id })
        require(day.length == 10 && LocalDate.parse(day).year in 1..9999 && day <= debt.due)
        require(entries.none { it.debtId == id && it.date < day }) { "Есть операции до даты открытия" }
    }
}

fun Book.copyBudget(from: YearMonth, to: YearMonth): Book {
    require(from != to)
    val source = settings(from)
    return withBudget(to, source.copy(limits = source.limits.toMap()))
}

@Serializable
data class PlanMove(val planId: String, val original: String, val target: String)

internal val Entry.originalDay get() = id.substringAfter('|').substringAfter('|').substringBefore('|')

fun Book.posted(id: String, original: String) =
    active.any { it.plannedId == id && it.originalDay == original }

fun Book.moveOccurrence(id: String, original: LocalDate, target: LocalDate): Book {
    val day = original.toString()
    require(!posted(id, day)) { "Сначала отмените проведённую операцию" }
    val rest = moves.filterNot { it.planId == id && it.original == day }
    return copy(moves = if (original == target) rest else rest + PlanMove(id, day, target.toString())).checked()
}
