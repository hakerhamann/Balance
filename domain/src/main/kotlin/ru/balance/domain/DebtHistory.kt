package ru.balance.domain

import java.time.YearMonth

/**
 * Оценка по текущим начальным остаткам и журналу до конца месяца.
 * Дата появления самого долга в книге неизвестна. Будущие платежи без факта не моделируются.
 */
fun Book.closingDebt(period: YearMonth, current: YearMonth): Long? {
    if (period > current || debts.isEmpty()) return null
    val through = period.atEndOfMonth().toString()
    return copy(entries = active.filter { it.debtId.isNotEmpty() && it.date <= through }).totalDebt
}
