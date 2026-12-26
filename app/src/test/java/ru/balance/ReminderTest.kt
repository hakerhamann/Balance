package ru.balance

import android.Manifest
import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import ru.balance.domain.*

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ReminderTest {
    private val today = LocalDate.of(2028, 2, 29)

    @Test fun paymentsAndGraceOnlyTriggerInsideTwoDayWindow() {
        val loan = Debt("Кредит", 100_000, 10_000, 0, 10_000, "2028-03-01")
        val later = loan.copy(due = "2028-03-02")
        val card = later.copy(type = "Кредитная карта", limit = 100_000, grace = today.toString(),
            graceAmount = 10_000)
        assertFalse(Book().needsReminder(today))
        assertTrue(Book(debts = listOf(loan)).needsReminder(today))
        assertFalse(Book(debts = listOf(later)).needsReminder(today))
        assertTrue(Book(debts = listOf(card)).needsReminder(today))
        assertFalse(Book(debts = listOf(card.copy(opening = 0))).needsReminder(today))
    }

    @Test fun pendingExpensesTriggerButIncomeAndConfirmedExpensesDoNot() {
        val account = Account("Кошелёк", 100_000)
        val empty = Book(accounts = listOf(account))
        val expense = Planned("Связь", Kind.EXPENSE, 1_000, account.id, "Прочее", today.toString())
        assertFalse(empty.withPlan(expense.copy(kind = Kind.INCOME)).needsReminder(today))
        val pending = empty.withPlan(expense)
        assertTrue(pending.needsReminder(today))
        val paid = pending.confirmPlan(pending.calendar(today, today).single(), today)
        assertFalse(paid.needsReminder(today))
        assertTrue(paid.cancel(paid.entries.single().id).needsReminder(today))
    }

    @Test fun dailyWindowExcludesNightAndSurvivesMidnight() {
        assertFalse(reminderWindow(today.atTime(7, 59), null))
        assertTrue(reminderWindow(today.atTime(8, 0), null))
        assertTrue(reminderWindow(today.atTime(20, 59), today.minusDays(1).toString()))
        assertFalse(reminderWindow(today.atTime(21, 0), null))
        assertFalse(reminderWindow(today.atTime(20, 59), today.toString()))
    }

    @Test fun phoneNotificationIsOptInPrivateAndNotRepeatedAfterDismissal() {
        val app = RuntimeEnvironment.getApplication()
        val manager = app.getSystemService(NotificationManager::class.java)
        val prefs = app.getSharedPreferences("personal-planning", Context.MODE_PRIVATE)
        val now = today.atTime(10, 0)
        app.prepareChannel()
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        app.deliverReminder(now)
        assertTrue(manager.activeNotifications.isEmpty())
        prefs.edit().putBoolean("enabled", true).apply()
        shadowOf(manager).setNotificationsEnabled(false)
        app.deliverReminder(now)
        assertTrue(manager.activeNotifications.isEmpty())
        shadowOf(manager).setNotificationsEnabled(true)
        app.deliverReminder(now)
        val note = manager.activeNotifications.single().notification
        assertEquals(Notification.VISIBILITY_SECRET, note.visibility)
        assertEquals("Проверьте календарь в приложении.", note.extras.getCharSequence(Notification.EXTRA_TEXT).toString())
        manager.cancelAll()
        app.deliverReminder(now.plusHours(1))
        assertTrue(manager.activeNotifications.isEmpty())
        app.deliverReminder(now.plusDays(1))
        assertEquals(1, manager.activeNotifications.size)
        manager.cancelAll()
        prefs.edit().clear().apply()
    }

    @Test fun overspendAndLaterCashGapTriggerSeparately() {
        val day = today.withDayOfMonth(5)
        val wallet = Account("Кошелёк",10000)
        val purchase = Entry(Kind.EXPENSE,2000,wallet.id,day.toString(),"Дом")
        val base = Book(accounts=listOf(wallet)).post(purchase)
        assertFalse(base.needsReminder(day))
        val limited = base.withBudget(java.time.YearMonth.from(day),BudgetSettings(12000,mapOf("Дом" to 1999L)))
        assertEquals(0L,limited.health(day).deficit)
        assertTrue(limited.needsReminder(day))
        assertFalse(limited.cancel(purchase.id).needsReminder(day))
        val expense = Planned("Связь", Kind.EXPENSE,8001,wallet.id,"Прочее",day.plusDays(5).toString())
        val gap = base.withPlan(expense)
        assertTrue(gap.calendar(day,day.plusDays(1),day).isEmpty())
        assertEquals(1L,gap.health(day).deficit)
        assertTrue(gap.needsReminder(day))
    }
}
