package ru.balance

import android.app.Notification
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LifecycleResumeEffect
import kotlinx.coroutines.*
import ru.balance.domain.*
import ru.balance.storage.Document
import ru.balance.storage.Inbox
import java.time.Instant
import java.time.ZoneId

class BankNotifications : NotificationListenerService() {
    private val worker=CoroutineScope(SupervisorJob()+Dispatchers.IO)
    override fun onNotificationPosted(event: StatusBarNotification) {
        if (event.packageName==packageName || event.notification.flags and Notification.FLAG_GROUP_SUMMARY!=0) return
        worker.launch {
            runCatching {
                val n=event.notification
                val at=n.`when`.takeIf { it>0 } ?: event.postTime
                (applicationContext as BalanceApp).local.signals.receive(event.packageName,event.key,at) {
                    val extras=n.extras
                    val text=extras.getCharSequence(Notification.EXTRA_BIG_TEXT) ?: extras.getCharSequence(Notification.EXTRA_TEXT)
                    val title=extras.getCharSequence(Notification.EXTRA_TITLE)
                    if (text==null || text.length>650 || (title?.length ?: 0)>140) "" else "${title ?: ""} $text"
                }
            }
        }
    }
    override fun onDestroy() { worker.cancel(); super.onDestroy() }
}

@Composable
internal fun NotificationPage(doc: Document,vm: BalanceModel) {
    val context=LocalContext.current
    val pm=context.packageManager
    val component=ComponentName(context,BankNotifications::class.java)
    val storage=(context.applicationContext as BalanceApp).local.signals
    val scope=rememberCoroutineScope()
    var inbox by remember(doc.space) { mutableStateOf(Inbox()) }
    var packages by remember { mutableStateOf<List<String>>(emptyList()) }
    var granted by remember { mutableStateOf(false) }
    fun refresh() {
        scope.launch {
            granted=if (android.os.Build.VERSION.SDK_INT < 27) androidx.core.app.NotificationManagerCompat.getEnabledListenerPackages(context).contains(context.packageName) else context.getSystemService(NotificationManager::class.java).isNotificationListenerAccessGranted(component)
            inbox=withContext(Dispatchers.IO) { storage.view(doc.space) }
        }
    }
    fun configure(next: Map<String,Bank>) {
        scope.launch {
            val ok=withContext(Dispatchers.IO) { runCatching { storage.configure(doc.space,next) }.isSuccess }
            if (!ok) { vm.notice("Проверьте доступ и отключите сбор в предыдущей книге"); return@launch }
            pm.setComponentEnabledSetting(component,if (next.isEmpty()) PackageManager.COMPONENT_ENABLED_STATE_DISABLED
                else PackageManager.COMPONENT_ENABLED_STATE_ENABLED,PackageManager.DONT_KILL_APP)
            refresh()
        }
    }
    LifecycleResumeEffect(doc.space) { refresh(); onPauseOrDispose {} }
    Panel {
        Title("Банковские уведомления")
        Caption("Android разрешает видеть уведомления всех приложений. Обрабатываются только выбранные пакеты. Текст и коды не сохраняются. Сигналы шифруются на телефоне. Без подтверждения проводок нет.")
        Caption("Не выбирайте браузер или мессенджер. Проверьте идентификатор приложения банка у издателя.")
        if (doc.space=="demo") { Text("В демо сбор отключён"); return@Panel }
        if (inbox.packages.isEmpty()) Text("Выключено")
        else {
            Text(if (granted) "Доступ разрешён" else "Нужно разрешение Android")
            inbox.packages.forEach { (pkg,bank) -> Link("Убрать · ${bank.title} · $pkg") { configure(inbox.packages-pkg) } }
            Link("Отключить сбор") { configure(emptyMap()) }
        }
        Link("Системный доступ к уведомлениям") { context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
        Link("Выбрать установленный банк") {
            scope.launch {
                packages=withContext(Dispatchers.IO) {
                    pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER),0)
                        .map { it.activityInfo.packageName }.distinct().filter {
                            it!=context.packageName && !Regex("browser|chrome|firefox|telegram|whatsapp").containsMatchIn(it)
                        }.sorted()
                }
            }
        }
        if (packages.isNotEmpty()) {
            val bank=Bank.entries[chips(Bank.entries.dropLast(1).map { it.title })]
            var search by remember { mutableStateOf("") }
            OutlinedTextField(search,{search=it},label={Text("Поиск по идентификатору")})
            var selected by remember { mutableStateOf("") }
            packages.filter { it.contains(search,true) }.take(12).forEach { pkg ->
                FilterChip(pkg==selected,{selected=pkg},{Text(pkg)})
            }
            if (selected.isNotEmpty()) Action("Разрешить · "+bank.title+" · "+selected) {
                configure(inbox.packages+(selected to bank))
                packages=emptyList()
            }
        }
    }
    if (doc.space=="demo") return
    Panel {
        Title("На проверке · ${inbox.items.size} из 200")
        Link("Обновить очередь") { refresh() }
        Link("Удалить очередь и отключить") {
            scope.launch {
                withContext(Dispatchers.IO) { storage.forget(doc.space) }
                pm.setComponentEnabledSetting(component,PackageManager.COMPONENT_ENABLED_STATE_DISABLED,PackageManager.DONT_KILL_APP)
                refresh()
            }
        }
    }
    inbox.items.asReversed().take(30).forEach { item -> key(item.id) {
        Panel {
            Title(item.bank.title+" · "+item.type.label)
            val date=Instant.ofEpochMilli(item.time).atZone(ZoneId.systemDefault()).toLocalDate()
            Caption(date.toString()+" · "+(item.mask?.let { "•• $it" } ?: "карта не указана"))
            Text(if (item.type==SignalType.RATE) item.amount.input()+" %" else money(item.amount))
            val kind=item.type.kind
            val debts=doc.book.debts.filter { it.bank==item.bank.title && (it.card || kind==Kind.PAYMENT) }
            val accounts=doc.book.accounts.filterNot { it.archived }
            if (doc.book.entries.any { it.id=="push|"+item.id }) Text("Уже внесено")
            else if (kind!=null && debts.isNotEmpty()) {
                val debt=debts.getOrNull(chips(listOf("Выберите долг")+debts.map { it.name })-1)
                val fromAccount=kind==Kind.PAYMENT || kind==Kind.WITHDRAWAL
                val account=if (fromAccount) accounts.getOrNull(chips(listOf("Выберите счёт")+accounts.map { it.name })-1)?.id else ""
                val interest=if (kind==Kind.PAYMENT) parseMoney(field("Проценты по чеку, ₽",numeric=true)) else 0L
                if (debt!=null && account!=null && interest!=null) {
                    val entry=item.entry(debt,account,doc.book.members[if(doc.shared) vm.cloud.slot-1 else 0],interest)
                    val duplicate=doc.book.entries.any { it.date==entry.date && it.amount==entry.amount && it.debtId==entry.debtId && it.kind==entry.kind }
                    if (duplicate) Text("Есть похожая запись. Сверьте с журналом.")
                    Action(if (duplicate) "Подтвердить вторую операцию" else "Подтвердить операцию") {
                        runCatching { doc.book.post(entry) }.onSuccess { vm.save(doc,it) }
                            .onFailure { vm.notice("Проверьте сумму, остаток, дату и проценты") }
                    }
                }
            } else Caption("Сверьте с выпиской или обновите сведения из банка")
            Link("Убрать из очереди") {
                scope.launch { withContext(Dispatchers.IO) { storage.dismiss(doc.space,item.id) }; refresh() }
            }
        }
    } }
}
