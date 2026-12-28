package ru.balance

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.time.LocalDate
import java.time.LocalDateTime
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import ru.balance.domain.Book
import ru.balance.domain.Kind
import ru.balance.domain.budget
import ru.balance.domain.health
import ru.balance.domain.calendar
import ru.balance.domain.overdue
import ru.balance.domain.graceStatus

private const val CHANNEL = "personal-planning"
private const val NOTIFICATION_ID = 4001

internal fun Book.needsReminder(today: LocalDate): Boolean =
    overdue(today).isNotEmpty() || calendar(today, today.plusDays(1), today).any { it.kind == Kind.PAYMENT || it.kind == Kind.EXPENSE } ||
        budget(today).allowances.any { it.used > it.limit } ||
        (accounts.any { !it.archived } && health(today).deficit > 0) ||
        debts.any { debt ->
            debt.card && graceStatus(debt, today)?.let { !it.covered && it.daysLeft in 0L..1L } == true
        }

private val Context.reminders get() = getSharedPreferences(CHANNEL, Context.MODE_PRIVATE)
private val Context.manager get() = getSystemService(NotificationManager::class.java)
private val Context.enabled get() = reminders.getBoolean("enabled", false)

private fun Context.canNotify() =
    (Build.VERSION.SDK_INT < 33 || checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) ==
        PackageManager.PERMISSION_GRANTED) && manager.areNotificationsEnabled() &&
        manager.getNotificationChannel(CHANNEL)?.importance != NotificationManager.IMPORTANCE_NONE

internal fun Context.prepareChannel() {
    manager.createNotificationChannel(
        NotificationChannel(CHANNEL, "Напоминания", NotificationManager.IMPORTANCE_DEFAULT).apply {
            lockscreenVisibility = Notification.VISIBILITY_SECRET
        }
    )
}

private val deliveryLock = Any()

internal fun Context.setReminders(value: Boolean) = synchronized(deliveryLock) {
    val scheduler = WorkManager.getInstance(applicationContext)
    reminders.edit().putBoolean("enabled", value).apply()
    if (value) {
        scheduler.enqueueUniquePeriodicWork(CHANNEL, ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<ReminderWorker>(1, TimeUnit.HOURS).build())
    } else {
        manager.cancel(NOTIFICATION_ID)
        scheduler.cancelUniqueWork(CHANNEL)
    }
    Unit
}

internal fun reminderWindow(now: LocalDateTime, lastDay: String?, start: Int = 8): Boolean =
    now.hour in start..20 && (lastDay == null || now.toLocalDate().toString() > lastDay)

private fun Context.ready(now: LocalDateTime): Boolean =
    enabled && reminderWindow(now, reminders.getString("lastDay", null), reminders.getInt("hour", 8)) && canNotify()

internal fun Context.deliverReminder(now: LocalDateTime) {
    // Отключение могло произойти во время чтения книги.
    synchronized(deliveryLock) {
        if (!ready(now)) return
        val open = Intent(this, MainActivity::class.java)
            .putExtra("showReminders", true)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val notification = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.icon_mark)
            .setContentTitle("Баланс")
            .setContentText("Проверьте календарь в приложении.")
            .setContentIntent(PendingIntent.getActivity(this, 0, open, PendingIntent.FLAG_IMMUTABLE))
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .setVisibility(Notification.VISIBILITY_SECRET)
            .build()
        manager.notify(NOTIFICATION_ID, notification)
        reminders.edit().putString("lastDay", now.toLocalDate().toString()).apply()
    }
}

class ReminderWorker internal constructor(
    context: Context, params: WorkerParameters,
    private val now: () -> LocalDateTime,
    private val load: suspend () -> Book?
) : CoroutineWorker(context, params) {
    constructor(context: Context, params: WorkerParameters) : this(context, params,
        { LocalDateTime.now() }, {
            val app = context.applicationContext as BalanceApp
            if (BuildConfig.DEVICE_LOGIN) app.cloud.reminderBook() else app.local.open("personal").book
        })

    override suspend fun doWork(): Result {
        val app = applicationContext as BalanceApp
        return try {
            val started = now()
            if (app.ready(started) && load()?.needsReminder(started.toLocalDate()) == true) {
                val finished = now()
                if (finished.toLocalDate() == started.toLocalDate()) app.deliverReminder(finished)
            }
            Result.success()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Следующая плановая проверка повторит чтение без записи данных книги в журнал.
            if (runAttemptCount == 0) Result.retry() else Result.success()
        }
    }
}

@Composable
internal fun ReminderOptions() {
    val context = LocalContext.current
    var active by remember { mutableStateOf(context.enabled) }
    var allowed by remember { mutableStateOf(context.canNotify()) }
    var denied by remember { mutableStateOf(false) }
    LifecycleResumeEffect(context) {
        active = context.enabled
        allowed = context.canNotify()
        onPauseOrDispose { }
    }
    fun enable() {
        context.prepareChannel()
        allowed = context.canNotify()
        denied = !allowed
        if (allowed) {
            context.setReminders(true)
            active = true
        }
    }
    val request = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) enable() else denied = true
    }
    Panel {
        Title("Напоминания на телефоне")
        Text("Платежи, плановые расходы и окончание льготы сегодня или завтра.")
        Caption("Также предупредим о перерасходе и риске нехватки денег. Не чаще раза в день до 21:00. Android может задержать доставку.")
        val hours = listOf(8, 10, 12, 15, 18)
        val hour = hours[chips(hours.map { "С $it:00" }, hours.indexOf(context.reminders.getInt("hour", 8)))]
        LaunchedEffect(hour) { context.reminders.edit().putInt("hour", hour).apply() }
        if (!allowed && (denied || active || Build.VERSION.SDK_INT < 33)) {
            Text("Уведомления запрещены в Android. Проверьте разрешение и канал «Напоминания».")
            Link("Настройки Android") {
                context.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName))
            }
        }
        if (active) {
            Link("Отключить напоминания") {
                context.setReminders(false)
                active = false
            }
        } else {
            Action("Включить напоминания") {
                if (Build.VERSION.SDK_INT >= 33 && context.checkSelfPermission(
                        Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                    request.launch(Manifest.permission.POST_NOTIFICATIONS)
                } else enable()
            }
        }
    }
}
