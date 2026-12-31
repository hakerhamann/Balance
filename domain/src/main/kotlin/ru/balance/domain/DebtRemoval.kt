package ru.balance.domain

import java.util.UUID
import kotlinx.serialization.Serializable

/** Для сверки между устройствами остаётся только тип источника и случайный ключ. */
@Serializable
data class DebtRemoval(val id: String, val card: Boolean, val bank: Bank?, val product: Product?, val source: Source?) {
    init {
        require(UUID.fromString(id).toString()==id)
        require((bank==null)==(product==null) && (bank==null)==(source==null))
    }
}

fun Book.removedCard(id: String) = removals.any { it.id==id && it.card }

fun Book.removeDebt(debt: Debt): Book {
    val id=debt.id
    val current=debts.singleOrNull { it.id==id } ?: return this
    require(current==debt) { "Условия изменились. Проверьте долг ещё раз." }
    val origin=observations(id).lastOrNull()?.data
    val marker=DebtRemoval(UUID.randomUUID().toString(),debt.card,origin?.bank,origin?.product,origin?.source)
    fun detach(entry: Entry) = if (entry.debtId==id) entry.copy(debtId=marker.id) else entry
    return copy(
        answers=answers.filterNot { it.debtId==id },
        savedPlans=savedPlans.map { it.copy(amounts=it.amounts-id) }.filter { it.amounts.isNotEmpty() },
        debts=debts-debt, removals=removals+marker,
        entries=entries.map(::detach), revisions=revisions.map(::detach),
        debtStarts=debtStarts-id, contracts=contracts-id, billingRules=billingRules-id,
        accruals=accruals-id, cycles=cycles-id, tariffs=tariffs-id,
        customOrder=customOrder-id, priorTerms=priorTerms.filterNot { it.id==id },
        statements=statements.filterNot { it.cardId==id }, rates=rates.filterNot { it.debtId==id },
        bankHistory=bankHistory-id, imports=imports.filterNot { it.debtId==id }
    ).checked()
}
