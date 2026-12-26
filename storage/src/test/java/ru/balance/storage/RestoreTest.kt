package ru.balance.storage

import javax.crypto.KeyGenerator
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import ru.balance.domain.*

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RestoreTest {
    @Test fun replacementAndRollbackRespectRevisionAndSpace() = runBlocking {
        val vault = Vault { KeyGenerator.getInstance("AES").generateKey() }
        val local = Local(RuntimeEnvironment.getApplication(), vault)
        try {
            val loaded = local.open("demo")
            val day = java.time.LocalDate.parse(loaded.book.plans.first().start)
            val card = loaded.book.debts.last()
            val updated = loaded.book.withBudget(java.time.YearMonth.from(day), BudgetSettings(123, emptyMap()))
                .changeOccurrence(loaded.book.plans.first().id, day, 451)
                .moveOccurrence(loaded.book.plans.first().id, day, day.plusDays(3))
                .withGoal(loaded.book.goals.first(), loaded.book.accounts.last().id)
                .withDebt(card.copy(cashRate = 3500), "", day)
                .copy(statements = listOf(Statement(card.id, day.toString(), day.plusDays(42).toString(), 400)))
                .withContract(card, Contract(true, 200, 30, listOf(RateStep(day.toString(), 2700, 3300))))
                .withBilling(card, Billing(true, 5000, 800))
                .withdraw(Entry(Kind.WITHDRAWAL, 220, loaded.book.accounts.first().id, day.toString(), debtId = card.id), 40, true)
            val initial = local.save(loaded, updated)
            assertEquals(updated, local.open("demo").book)
            val replaced = local.restore(initial, Book())
            assertEquals(replaced, local.open("demo"))
            assertNull(local.previousBook("personal"))
            assertTrue(runCatching { local.restore(initial, Book()) }.exceptionOrNull() is IllegalStateException)
            assertEquals(replaced, local.open("demo"))
            val previous = checkNotNull(local.previousBook("demo"))
            assertEquals(initial.book, previous)
            val reverted = local.restore(replaced, previous)
            assertEquals(initial.book, local.open("demo").book)
            assertEquals(initial.revision + 2, reverted.revision)
            assertEquals(Book(), local.previousBook("demo"))
        } finally {
            local.close()
        }
    }
}
