package ru.balance.domain

import java.time.LocalDate
import kotlinx.serialization.Serializable

@Serializable
data class RateStep(val date: String, val rate: Int, val cashRate: Int? = null)

@Serializable
data class Contract(
    val cashFirst: Boolean = false,
    val percent: Int = 0,
    val fixed: Long = 0,
    val steps: List<RateStep> = emptyList()
) {
    fun fee(amount: Long): Long = Math.addExact(fixed,
        (amount.toBigDecimal() * percent.toBigDecimal()).movePointLeft(4).kopecks())

    fun terms(debt: Debt, date: LocalDate): Debt {
        val key = date.toString()
        val step = steps.lastOrNull { it.date <= key } ?: return debt
        return debt.copy(rate = step.rate, cashRate = step.cashRate)
    }

    // В прогнозе нет новых покупок и снятий, поэтому достаточно начальных долей.
    fun cashLeft(left: Long, opening: Long, cash: Long): Long =
        if (cashFirst) (left - (opening - cash)).coerceAtLeast(0) else minOf(left, cash)
}

fun Book.contract(debt: Debt) = contracts[debt.id] ?: Contract()
fun Book.effective(debt: Debt, day: LocalDate = LocalDate.now()) = contract(debt).terms(debt, day)

fun Book.withContract(debt: Debt, value: Contract) =
    copy(contracts = contracts + (debt.id to value)).checked()

internal fun Book.validateContracts() {
    contracts.forEach { (id, value) ->
        val debt = requireNotNull(debts.singleOrNull { it.id == id })
        require(value.percent in 0..10000 && value.fixed in 0..999999999999999L)
        require(debt.card || (!value.cashFirst && value.percent == 0 && value.fixed == 0L))
        require(value.steps.zipWithNext().all { (a,b) -> a.date < b.date }) { "Повтор даты ставки" }
        value.steps.forEach {
            require(it.date.length == 10 && LocalDate.parse(it.date).year in 1..9999)
            require(it.rate in 0..100000 && (it.cashRate == null || debt.card && it.cashRate in 0..100000))
        }
    }
    if (feeLinks.isEmpty()) return
    val journal = entries.associateBy { it.id }
    require(feeLinks.values.distinct().size == feeLinks.size)
    feeLinks.forEach { (key, id) ->
        val withdrawal = requireNotNull(journal[key]) { "Не найдено снятие для комиссии" }
        val fee = requireNotNull(journal[id]) { "Не найдена комиссия за снятие" }
        require(withdrawal.kind == Kind.WITHDRAWAL && fee.kind == Kind.EXPENSE && fee.amount > 0)
        require(fee.cancelled == withdrawal.cancelled && fee.date == withdrawal.date && fee.member == withdrawal.member)
        require(if (fee.accountId.isEmpty()) fee.debtId == withdrawal.debtId
            else fee.accountId == withdrawal.accountId && fee.debtId.isEmpty())
    }
}

fun Book.withdraw(entry: Entry, fee: Long, onCard: Boolean): Book {
    require(entry.kind == Kind.WITHDRAWAL && fee >= 0)
    val posted = post(entry)
    val linked = feeLinks[entry.id]
    if (fee == 0L) {
        require(linked == null) { "Конфликт комиссии" }
        return posted
    }
    val expense = Entry(Kind.EXPENSE, fee, if (onCard) "" else entry.accountId, entry.date,
        "Комиссии", entry.member, "Комиссия за снятие", debtId = if (onCard) entry.debtId else "",
        id = "fee-" + entry.id)
    if (posted === this) {
        require(linked == expense.id) { "Конфликт комиссии" }
        return post(expense)
    }
    require(entries.none { it.id == expense.id })
    return posted.post(expense).copy(feeLinks = feeLinks + (entry.id to expense.id)).checked()
}
