package ru.balance.storage

import org.junit.Assert.*
import org.junit.Test
import ru.balance.domain.*

class FamilyUpgradeTest {
    private val book = Book()
    private val plan = SavedPlan("p", "2026-12-01", mapOf("d" to 1L), 1)

    @Test fun firstPlanAndAllRepliesRequireConfirmation() {
        assertFalse(book.requiresUpgradeConfirmation(book.copy(incomePlan = 1001L)))
        val planned = book.copy(savedPlans = listOf(plan))
        assertTrue(book.requiresUpgradeConfirmation(planned))
        for (reply in Reply.entries) {
            val answer = ClarificationRecord("d", "2026-12-01", "2026-12", reply, 1, null, null, "minimum")
            val answered = book.copy(answers = listOf(answer))
            assertTrue(book.requiresUpgradeConfirmation(answered))
            assertFalse(answered.requiresUpgradeConfirmation(answered.copy(savedPlans = listOf(plan))))
        }
    }

    @Test fun confirmationDoesNotBypassOldQueue() {
        assertThrows(FamilyLimit::class.java) { checkUpgradeReady(false, 0) }
        assertThrows(FamilyLimit::class.java) { checkUpgradeReady(true, 1) }
        checkUpgradeReady(true, 0)
    }
}
