package ru.balance

import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.time.LocalDateTime

class DeviceReminderTest {
    @Test fun privateDeliveryOnceInIsolatedPackage() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        assumeTrue(app.packageName == "ru.balance.dev")
        val manager = app.getSystemService(NotificationManager::class.java)
        assumeTrue(manager.areNotificationsEnabled())
        val prefs = app.getSharedPreferences("personal-planning", Context.MODE_PRIVATE)
        assumeTrue(!prefs.contains("enabled") && !prefs.contains("lastDay"))
        app.prepareChannel()
        val now = LocalDateTime.now().withHour(19)
        try {
            prefs.edit().putBoolean("enabled", true).commit()
            app.deliverReminder(now)
            Thread.sleep(800)
            val note = manager.activeNotifications.single { it.id == 4001 }
            assertEquals(Notification.VISIBILITY_SECRET, note.notification.visibility)
            assertEquals("Проверьте календарь в приложении.", note.notification.extras.getCharSequence(Notification.EXTRA_TEXT).toString())
            manager.cancel(4001)
            app.deliverReminder(now.plusMinutes(1))
            Thread.sleep(800)
            assertFalse(manager.activeNotifications.any { it.id == 4001 })
        } finally {
            manager.cancel(4001)
            prefs.edit().remove("enabled").remove("lastDay").commit()
        }
    }
}
