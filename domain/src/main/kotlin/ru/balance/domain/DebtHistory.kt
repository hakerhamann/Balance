package ru.balance.domain

import java.time.YearMonth

/**
 * Оценка по текущим начальным остаткам и журналу до конца месяца.
 * Без даты открытия начальный остаток действует на всём интервале. Будущие платежи без факта не моделируются.
 */
fun Book.closingDebt(period: YearMonth, current: YearMonth): Long? {
    if (period > current || debts.isEmpty()) return null
    val through = period.atEndOfMonth().toString()
    return at(period.atEndOfMonth()).copy(debts = debts.filter { debtStarts[it.id].orEmpty() <= through }, entries = active.filter { it.debtId.isNotEmpty() && it.date <= through }).totalDebt
}
