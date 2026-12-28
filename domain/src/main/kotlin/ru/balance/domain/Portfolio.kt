package ru.balance.domain

import java.time.LocalDate
import kotlinx.serialization.Serializable

@Serializable
data class Statement(val cardId: String, val since: String, val deadline: String, val amount: Long)

@Serializable
data class RateChange(val debtId: String, val date: String, val before: Int, val after: Int,
                      val cashBefore: Int?, val cashAfter: Int?)

fun Book.withDebt(item: Debt, opened: String, today: LocalDate = LocalDate.now()): Book {
    val old = debts.find { it.id == item.id }
    val history = if (old != null && rateKnown(old) && (old.rate != item.rate || old.cashRate != item.cashRate)) {
        rates + RateChange(item.id, today.toString(), old.rate, item.rate, old.cashRate, item.cashRate)
    } else rates
    val starts = if (opened.isEmpty()) debtStarts - item.id else debtStarts + (item.id to opened)
    return copy(debts = if (old == null) debts + item else debts.map { if (it.id == item.id) item else it },
        debtStarts = starts, rates = history,
        priorTerms = if (old != null && item != old) priorTerms + old else priorTerms).checked()
}

fun Book.archivedLoans() = debts.filter { !it.card && liability(it) == 0L }

fun Book.goalProgress(goal: Goal): Goal {
    val id = goalAccounts[goal.id] ?: return goal
    return goal.copy(saved = balance(accounts.single { it.id == id }).coerceIn(0, goal.target))
}

fun Book.withGoal(goal: Goal, accountId: String?): Book {
    val links = if (accountId == null) goalAccounts - goal.id else goalAccounts + (goal.id to accountId)
    return copy(goals = goals.filterNot { it.id == goal.id } + goal, goalAccounts = links).checked()
}

internal fun Book.validatePortfolio() {
    val byId = debts.associateBy { it.id }
    entries.filter { it.kind == Kind.WITHDRAWAL }.forEach { e ->
        require((byId[e.debtId]?.card == true || removedCard(e.debtId)) && accounts.any { it.id == e.accountId }) { "Для снятия нужна кредитная карта и счёт" }
    }
    require(goalAccounts.values.distinct().size == goalAccounts.size) { "Счёт уже связан с другой целью" }
    goalAccounts.forEach { (goal, account) ->
        require(goals.any { it.id == goal } && accounts.any { it.id == account && !it.archived }) {
            "Сначала отвяжите счёт от цели"
        }
    }
    rates.forEach {
        require(it.debtId in byId && LocalDate.parse(it.date).year in 1..9999)
        require(listOfNotNull(it.before, it.after, it.cashBefore, it.cashAfter).all { rate -> rate in 0..100000 })
    }
    require(statements.distinctBy { it.cardId to it.deadline }.size == statements.size) { "Срок уже указан" }
    statements.forEach {
        val card = requireNotNull(byId[it.cardId])
        require(card.card && it.amount in 1..card.limit && it.since.length == 10 && it.deadline.length == 10)
        require(LocalDate.parse(it.since) <= LocalDate.parse(it.deadline))
        require(it.deadline != card.grace || card.graceAmount == 0L) { "Срок совпадает с основной выпиской" }
    }
}

data class CardBalance(val purchases: Long, val cash: Long, val ownWithdrawn: Long)


fun Book.cardBalance(card: Debt, through: String = "9999-12-31"): CardBalance =
    splitBalance(card, through) { _, _ -> }

internal fun Book.splitBalance(card: Debt, through: String, onCash: (Entry, Long) -> Unit = { _, _ -> },
                               onPayment: (Entry, Long) -> Unit): CardBalance {
    require(card.card)
    val cashFirst = contract(card).cashFirst
    val state = snapshot(card.id,through)?.data
    var balance = (state?.principal ?: state?.total ?: card.opening)
    var cash = minOf(state?.amount(Field.CASH) ?: 0L,balance.coerceAtLeast(0L))
    var ownWithdrawn = 0L
    active.filter { it.debtId == card.id && afterCutoff(it,state?.day) && it.date <= through }.sortedBy { it.date }.forEach { e ->
        if (e.kind == Kind.WITHDRAWAL) {
            val own = minOf(e.amount, Math.negateExact(balance.coerceAtMost(0L)))
            ownWithdrawn = Math.addExact(ownWithdrawn, own)
            cash = Math.addExact(cash, e.amount - own)
        }
        if (e.kind == Kind.PAYMENT) {
            val principal = e.amount - e.interest
            val purchases = (balance - cash).coerceAtLeast(0)
            val toCash = minOf(cash, if (cashFirst) principal else (principal - purchases).coerceAtLeast(0))
            onCash(e, toCash)
            cash -= toCash
            onPayment(e, principal - toCash)
        }
        balance = Math.addExact(balance, e.debtDelta)
        cash = minOf(cash, balance.coerceAtLeast(0L))
    }
    return CardBalance(balance.coerceAtLeast(0L) - cash, cash, ownWithdrawn)
}

internal fun Debt.monthlyCharge(balance: Long, cash: Long, deferred: Long, day: LocalDate): Long {
    val withdrawal = minOf(cash, balance)
    return Math.addExact(
        MonthlyInterest.charge(balance - withdrawal - deferred, rate, day),
        MonthlyInterest.charge(withdrawal, cashRate ?: rate, day)
    )
}
