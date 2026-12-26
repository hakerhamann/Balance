package ru.balance.domain

import java.time.YearMonth

data class Overview(
    val balance: Long, val change: Long, val income: Long, val expenses: Long,
    val debt: Long, val repaid: Long, val principal: Long
)

/** На графике и в заголовке показываем один и тот же срез на конец выбранного месяца. */
fun Book.overview(month: YearMonth): Overview {
    val first = month.atDay(1).toString()
    val last = month.atEndOfMonth().toString()
    val rows = active.filter { it.date in first..last }
    val before = copy(entries = active.filter { it.date < first })
    val after = copy(entries = before.entries + rows)
    // На начало учёта есть остатки, но нет дат выдачи. Исторический долг не реконструируем.
    val loans = debts.filterNot { it.card }
    val principal = loans.map { it.initial }.total()
    return Overview(after.cash, Math.subtractExact(after.cash, before.cash), rows.income(), rows.expenses(),
        totalDebt, principal - loans.map(::remaining).total(), principal)
}
