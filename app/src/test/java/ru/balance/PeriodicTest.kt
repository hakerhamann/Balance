package ru.balance

import android.Manifest
import android.app.NotificationManager
import android.content.Context
import androidx.work.*
import androidx.work.testing.*
import java.time.*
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
class PeriodicTest {
    @Test fun periodicJobRespectsLocalDayPermissionAndPayment() {
        val app = RuntimeEnvironment.getApplication()
        val manager = app.getSystemService(NotificationManager::class.java)
        val instant = Instant.parse("2028-02-29T19:00:00Z")
        var clock = java.time.Clock.fixed(instant,ZoneOffset.UTC)
        val loan = Debt("Кредит",10000,10000,0,10000,"2028-03-01")
        var book = Book(listOf(Account("Счёт",50000,id="a")),listOf(loan))
        val factory = object : WorkerFactory() {
            override fun createWorker(context: Context, name: String, params: WorkerParameters) =
                if (name == ReminderWorker::class.java.name)
                    ReminderWorker(context,params,{ LocalDateTime.now(clock) },{ book }) else null
        }
        val executor = SynchronousExecutor()
        WorkManagerTestInitHelper.initializeTestWorkManager(app,Configuration.Builder()
            .setWorkerFactory(factory).setExecutor(executor).setTaskExecutor(executor).build())
        val scheduler = WorkManager.getInstance(app)
        val driver = WorkManagerTestInitHelper.getTestDriver(app)!!
        fun runPeriod() {
            val info = scheduler.getWorkInfosForUniqueWork("personal-planning").get().single { !it.state.isFinished }
            driver.setPeriodDelayMet(info.id)
            shadowOf(android.os.Looper.getMainLooper()).idle()
        }
        app.prepareChannel()
        shadowOf(app).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        app.setReminders(true)
        runPeriod()
        assertTrue(manager.activeNotifications.isEmpty())
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        runPeriod()
        assertEquals(1, manager.activeNotifications.size)
        manager.cancelAll()
        app.setReminders(false)
        app.setReminders(true)
        runPeriod()
        assertTrue(manager.activeNotifications.isEmpty())
        clock = clock.withZone(ZoneOffset.ofHours(14))
        val unpaid = book
        book = book.post(Entry(Kind.PAYMENT,10000,"a","2028-03-01",debtId=loan.id))
        runPeriod()
        assertTrue(manager.activeNotifications.isEmpty())
        book = unpaid
        runPeriod()
        assertEquals(1, manager.activeNotifications.size)
        manager.cancelAll()
        clock = clock.withZone(ZoneOffset.UTC)
        runPeriod()
        assertTrue(manager.activeNotifications.isEmpty())
        app.setReminders(false)
    }
}
