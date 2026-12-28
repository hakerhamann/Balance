package ru.balance

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.outlined.TrendingDown
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ru.balance.domain.money
import ru.balance.domain.Book
import ru.balance.storage.Document

@Composable
fun Avatar(initials: String, image: String? = null, click: () -> Unit) {
    Surface(onClick = click, shape = CircleShape, color = MaterialTheme.colorScheme.secondaryContainer) {
        Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
            val bitmap = remember(image) { image?.let(::decodeAvatar) }
            if (bitmap == null) Title(initials.take(2))
            else Image(bitmap,"Аватар",Modifier.fillMaxSize())
        }
    }
}

@Composable
fun Welcome(vm: BalanceModel, busy: Boolean) {
    if (vm.cloud.privateMode) { DeviceLogin(vm,busy); return }
    var page by rememberSaveable { mutableStateOf("Баланс") }
    val signed by vm.cloud.signedIn.collectAsStateWithLifecycle()
    val status by vm.cloud.message.collectAsStateWithLifecycle()
    val start = page == "Баланс" && !signed
    BackHandler(!start && !signed) { page = "Баланс" }
    Column(Modifier.safeDrawingPadding().verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Spacer(Modifier.height(44.dp))
        Icon(Icons.Outlined.AccountBalanceWallet, null, Modifier.size(56.dp), tint = MaterialTheme.colorScheme.primary)
        Text(if (signed) "Мы вместе" else page, style = MaterialTheme.typography.headlineLarge)
        if (status in listOf("Нужен вход", "Доступ отозван", "Телефон отвязан") || signed) Text(status)
        if (start) {
            Text("Семейный бюджет, счета и план погашения долгов")
            Panel {
                Title("Знакомство с приложением")
                Text("Попробуйте вести бюджет на примере семьи. Все изменения останутся в отдельной демоверсии.")
                Action("Открыть демо") { if (!busy) vm.open("demo") }
            }
            Panel {
                Title("Мои финансы")
                Text("Записи хранятся на этом устройстве. Для переноса заранее создайте копию с паролем.")
                Action("Открыть локально") { if (!busy) vm.open("personal") }
            }
            Link("Профиль и доступ") { page = "Профиль и доступ" }
        } else if (signed) {
            var name by remember { mutableStateOf("") }
            var code by remember { mutableStateOf("") }
            Panel {
                Title("Создать семью")
                OutlinedTextField(name, { name = it.take(60) }, label = { Text("Название семьи") })
                Button({ vm.network { vm.cloud.connect(name.trim(), false) } }, enabled = name.isNotBlank()) { Text("Создать") }
            }
            Panel {
                Title("Присоединиться к семье")
                OutlinedTextField(code, { code = it.trim() }, label = { Text("Код приглашения") })
                Button({ vm.network { vm.cloud.connect(code, true) } }, enabled = code.length == 36) { Text("Присоединиться") }
            }
            Link("Проверить подключение") { vm.network { vm.cloud.resume() } }
            Link("Выйти") { vm.network { vm.cloud.logout() } }
        } else if (BuildConfig.SUPABASE_URL.isEmpty()) {
            Panel {
                Title("Автономная версия")
                Text("Семейный сервер не подключён. Ведите бюджет на этом устройстве или откройте демо.")
                Link("К выбору режима") { page = "Баланс" }
            }
        } else {
            var email by remember { mutableStateOf("") }
            var password by remember { mutableStateOf("") }
            Panel {
                Title("Вход в семейную книгу")
                Text("Доступ только для двух заранее созданных аккаунтов.")
                OutlinedTextField(email, { email = it.trim() }, singleLine = true, label = { Text("Электронная почта") })
                OutlinedTextField(password, { password = it }, singleLine = true,
                    visualTransformation = PasswordVisualTransformation(), label = { Text("Пароль") })
                val valid = android.util.Patterns.EMAIL_ADDRESS.matcher(email).matches() && password.length >= 6
                Button({
                    val secret = password
                    password = ""
                    vm.network { vm.notice(vm.cloud.authenticate(email, secret, "Вход")) }
                }, enabled = valid && !busy) { Text("Вход") }
            }
            Link("К выбору режима") { page = "Баланс" }
        }
    }
}

@Composable
internal fun DeviceLogin(vm: BalanceModel, busy: Boolean) {
    val signed by vm.cloud.signedIn.collectAsStateWithLifecycle()
    val status by vm.cloud.message.collectAsStateWithLifecycle()
    val state by vm.state.collectAsStateWithLifecycle()
    val message = if (status == "Телефон отвязан" || status == "Доступ отозван") status
        else state.notice.ifEmpty { status }
    RoleSelection(busy, signed, message) { role ->
        vm.dismiss()
        vm.network {
            if (role == null) vm.cloud.resume() else vm.cloud.signInDevice(role)
        }
    }
}

@Composable
internal fun RoleSelection(busy: Boolean, restoring: Boolean, message: String, choose: (String?) -> Unit) {
    Column(Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(28.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally) {
        Text("Баланс", style = MaterialTheme.typography.headlineLarge)
        Title("Выберите, кто вы")
        listOf("husband" to "Муж","wife" to "Жена").forEach { (role,label) ->
            Button(onClick = { choose(role) }, enabled = !busy && !restoring,
                modifier = Modifier.fillMaxWidth().heightIn(min = 54.dp)) { Text(label) }
        }
        Text(if (busy) "Подключение…" else message)
        if (!busy && restoring) Link("Повторить подключение") { choose(null) }
    }
}

@Composable
private fun UnlinkPhone(vm: BalanceModel) {
    var confirm by remember { mutableStateOf(false) }
    Link("Отвязать этот телефон") { confirm = true }
    if (confirm) AlertDialog(
        onDismissRequest = { confirm = false },
        title = { Title("Отвязать этот телефон?") },
        text = { Text("Доступ к книге на этом телефоне закроется. Семейные данные сохранятся. Свободную роль сможет занять первый, кто нажмёт её в приложении.") },
        confirmButton = { TextButton(onClick = {
            confirm = false
            vm.network { vm.cloud.unlinkPhone() }
        }) { Text("Отвязать") } },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text("Отмена") } }
    )
}

@Composable
private fun SharedFamily(vm: BalanceModel) {
    val conflict by vm.cloud.conflicting.collectAsStateWithLifecycle()
    val other by vm.cloud.alternative.collectAsStateWithLifecycle()
    val current by vm.cloud.document.collectAsStateWithLifecycle()
    val count by vm.cloud.pending.collectAsStateWithLifecycle()
    val time by vm.cloud.lastSync.collectAsStateWithLifecycle()
    val status by vm.cloud.message.collectAsStateWithLifecycle()
    var confirm by remember { mutableStateOf(false) }
    var invitation by remember { mutableStateOf("") }
    var backup by remember { mutableStateOf<Book?>(null) }
    Panel {
        Title(if (vm.cloud.privateMode) current?.book?.members?.getOrNull(vm.cloud.slot-1).orEmpty() else if (vm.cloud.slot == 1) "Владелец" else "Участник")
        Text(status)
        Text("Ожидают отправки · $count")
        Text(if (time == 0L) "Подтверждений ещё нет" else
            "Последняя синхронизация · " + java.text.DateFormat.getDateTimeInstance().format(java.util.Date(time)))
        if (!vm.cloud.privateMode) {
            if (vm.cloud.slot == 1) {
                Link("Отозвать доступ второго участника") { confirm = true }
                if (confirm) AlertDialog(onDismissRequest = { confirm = false },
                    text = { Text("Отозвать доступ и отменить приглашение? На отключённом устройстве книга останется доступна до проверки связи.") },
                    confirmButton = { TextButton({
                        confirm = false
                        vm.network { vm.cloud.revoke(); invitation = ""; vm.notice("Доступ отозван") }
                    }) { Text("Отозвать") } },
                    dismissButton = { TextButton({ confirm = false }) { Text("Назад") } })
            }
            Text("Код действует 24 часа и подходит для одного подключения. Повторный выпуск отменяет старый код.")
            if (vm.cloud.slot == 1) Link("Пригласить участника") { vm.network { invitation = vm.cloud.invite() } }
            if (invitation.isNotEmpty()) SelectionContainer { Text(invitation) }
        } else {
            Caption("Перед отвязкой телефона дождитесь отправки всех изменений.")
        }
        if (vm.cloud.privateMode) { PartnerControl(vm); UnlinkPhone(vm) }
        Link("Синхронизировать книгу") { vm.network { vm.cloud.document.value?.let { vm.cloud.flush(it.space) } } }
    }
    Panel {
        if (conflict) {
            Title("Одновременное изменение")
            val local = current?.book
            val remote = other
            if (local != null && remote != null) {
                val server = remote.book
                Text("Выберите книгу целиком. Вторая версия останется в зашифрованном архиве.")
                Text("На устройстве · ${local.entries.size} операций · ${money(local.cash)}")
                Text("Сервер · версия ${remote.revision} · ${server.entries.size} операций · ${money(server.cash)}")
                val a = remember(local) { local.entries.associateBy { it.id } }
                val b = remember(server) { server.entries.associateBy { it.id } }
                val changes = remember(a,b) { (a.keys + b.keys).filter { a[it] != b[it] } }
                Text("Различающихся операций · ${changes.size}")
                changes.take(20).forEach { id ->
                    fun line(entry: ru.balance.domain.Entry?) = entry?.let {
                        it.date + " · " + it.category + " · " + money(it.amount) + if (it.cancelled) " · отменено" else ""
                    } ?: "нет записи"
                    Text("Устройство · " + line(a[id]) + "\nСервер · " + line(b[id]))
                }
                if (local.accounts != server.accounts) Text("Есть различия в счетах")
                if (local.debts != server.debts) Text("Есть различия в долгах")
                if (local.copy(entries = server.entries, accounts = server.accounts, debts = server.debts) != server)
                    Text("Различаются другие настройки или данные книги")
                Action("Оставить серверную книгу") { vm.network { vm.cloud.resolve(remote, false) } }
                Action("Заменить серверную книгу локальной") { vm.network { vm.cloud.resolve(remote, true) } }
            }
        }
        Link("Посмотреть архив конфликта") { vm.network {
            backup = vm.cloud.backup()
            if (backup == null) vm.notice("Архив пуст")
        } }
        if (vm.cloud.privateMode) Link("Проверить архив прежней привязки") { vm.network {
            backup = vm.cloud.detachedBackup()
            if (backup == null) vm.notice("Архив пуст")
        } }
        backup?.let { b ->
            Title("Архив · только просмотр")
            b.accounts.forEach { Text(it.name + " · " + money(b.balance(it))) }
            b.debts.forEach { Text(it.name + " · " + money(b.remaining(it))) }
            var page by remember(b) { mutableIntStateOf(0) }
            val live = remember(current) { current?.book?.entries?.associateBy { it.id }.orEmpty() }
            b.entries.asReversed().asSequence().drop(page * 50).take(50).forEach { e ->
                Text(e.date + " · " + e.category + " · " + money(e.amount) + if (e.cancelled) " · отменено" else "")
                val match = when (live[e.id]) {
                    null -> "Нет в текущей книге"
                    e -> "Уже в книге"
                    else -> "Есть отличия"
                }
                Caption("$match · ${e.id}")
            }
            if (page > 0) Link("К более новым") { page-- }
            if ((page + 1) * 50 < b.entries.size) Link("К более ранним") { page++ }
        }
    }
}

@Composable
private fun Item(icon: ImageVector, label: String, click: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = click).heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Icon(icon, null, tint = MaterialTheme.colorScheme.primary)
        Text(label, Modifier.weight(1f))
        Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
fun Options(page: String, doc: Document, vm: BalanceModel, theme: String, go: (String) -> Unit) {
    val book = doc.book
    val demo = doc.space == "demo"
    when (page) {
        "more" -> {
            Panel {
                Item(Icons.Outlined.People,"Мы вместе") { go("family") }
                Item(Icons.Outlined.AccountBalanceWallet,"Счета и банки") { go("accounts") }
                Item(Icons.Outlined.FavoriteBorder,"Здоровье семьи") { go("health") }
                Item(Icons.Outlined.PieChart,"Семейный бюджет") { go("budget") }
                Item(Icons.Outlined.Flag,"Финансовые цели") { go("goals") }
                Item(Icons.Outlined.ShoppingBag,"Спонтанные покупки") { go("spontaneous") }
            }
            Panel {
                Item(Icons.Outlined.Settings,"Настройки") { go("settings") }
                Item(Icons.Outlined.CalendarMonth,"Календарь платежей") { go("calendar") }
                if (!doc.shared || vm.cloud.privateMode) Item(Icons.Outlined.Repeat,"Плановые операции") { go("planned") }
                Item(Icons.AutoMirrored.Outlined.TrendingDown,"План погашения") { go("plan") }
                Item(Icons.Outlined.Calculate,"Калькулятор") { go("calculator") }
                Item(Icons.Outlined.Notifications,"Уведомления") { go("alerts") }

            }
            if (!vm.cloud.privateMode) if (doc.shared) Link("Выйти из аккаунта") { vm.network { vm.cloud.logout() } } else Link("Сменить режим") { vm.leave() }
        }
        "settings" -> Panel {
            val activity = androidx.activity.compose.LocalActivity.current as? MainActivity
            Title("Обновление приложения")
            Caption("Установлена версия "+BuildConfig.VERSION_NAME)
            val status = activity?.updateStatus
            if (status == null) {
                Link("Проверить обновление приложения") { activity?.checkRelease() }
            } else {
                val percent = status.percent
                Text(status.label + (percent?.let { " · $it%" } ?: ""))
                if (percent == null) LinearProgressIndicator(Modifier.fillMaxWidth())
                else LinearProgressIndicator(progress = { percent / 100f }, modifier = Modifier.fillMaxWidth())
            }
            HorizontalDivider()
            if (!demo) Item(Icons.Outlined.Notifications,"Банковские уведомления") { go("signals") }
            Item(Icons.Outlined.Person,"Профиль и доступ") { go("profile") }
            Item(Icons.Outlined.AccountBalance,"Счета и банки") { go("accounts") }
            Item(Icons.Outlined.Category,"Категории расходов") { go("categories") }
            Item(Icons.Outlined.Flag,"Финансовые цели") { go("goals") }
            Item(Icons.Outlined.Tune,"Параметры планирования") { go("budget") }
            Item(Icons.Outlined.Notifications,"Уведомления") { go("alerts") }
            if (!doc.shared) Item(Icons.Outlined.Save,"Экспорт и резервная копия") { go("export") }
            Item(Icons.Outlined.Palette,"Оформление") { go("appearance") }
            Item(Icons.Outlined.Lock,"Безопасность") { go("security") }
            Item(Icons.Outlined.Info,"О приложении") { go("about") }
        }
        "appearance" -> Panel {
            listOf("Светлая","Тёмная","Системная").forEach { label ->
                Row(Modifier.fillMaxWidth().clickable { vm.changeTheme(label) }, verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(theme == label, { vm.changeTheme(label) })
                    Text(label)
                }
            }
        }
        "start" -> Panel {
            Title(if (doc.shared) "Семейный бюджет" else "Настройка локального бюджета")
            Text("Сначала укажите остатки собственных денег, затем добавьте долги отдельно.")
            Action("Добавить счёт") { go("account") }
            Link("Добавить долг") { go("addDebt") }
            Link("Задать бюджет") { go("budget") }
        }
        "family" -> {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                book.members.forEachIndexed { index, name ->
                    if (index == 1) Icon(Icons.Outlined.Link, null, Modifier.align(Alignment.CenterVertically), tint = primary)
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Avatar(name.take(1),vm.cloud.avatars.collectAsStateWithLifecycle().value[if (index+1==vm.cloud.slot) vm.cloud.role else vm.cloud.otherRole()]) { go("profile") }
                        Title(name)
                        Text(if (doc.shared) (if (index + 1 == vm.cloud.slot) "Мой профиль" else "Второй профиль") else if (index == 0) "Владелец" else "Участник")
                    }
                }
            }
            Panel {
                Item(Icons.Outlined.People,"Общий бюджет") { go("budget") }
                Item(Icons.Outlined.Notifications,"Уведомления") { go("alerts") }
                Item(Icons.Outlined.Person,"Профиль и доступ") { go("profile") }
                if (!doc.shared) Text("Синхронизация, приглашения и согласование покупок требуют подключения сервера.")
            }
            if (doc.shared) SharedFamily(vm)
            Panel {
                Title("Последние операции")
                if (book.entries.isEmpty()) Text("Здесь появятся записи участников")
                book.entries.takeLast(10).reversed().forEach {
                    Text("${java.time.LocalDate.parse(it.date).shortRu()} · ${it.member} · ${it.category}" + if (it.cancelled) " · отменено" else "")
                }
            }
        }
        "profile" -> if (doc.shared) Panel {
            Title("Семейная книга · версия ${doc.revision}")
            if (vm.cloud.privateMode) {
                Title(book.members[vm.cloud.slot-1])
                AvatarSettings(vm,doc.space)
                PartnerControl(vm)
                Caption("Перед сменой телефона дождитесь синхронизации и отвяжите это устройство.")
                UnlinkPhone(vm)
            } else {
                Text("Неотправленные изменения останутся на этом устройстве до повторного входа в ту же семью.")
                Action("Выйти из аккаунта") { vm.network { vm.cloud.logout() } }
            }
        } else Panel {
            Title(if (demo) "Демонстрационное пространство" else "Локальное пространство")
            Text("Версия данных · ${doc.revision}")
            Text("Смена режима сохраняет записи на этом устройстве.")
            Action("К выбору режима и входу") { vm.leave() }
        }
        "security" -> SecurityOptions()
        "export" -> if (!doc.shared) ExportOptions(doc)
        "about" -> Panel { Title("Баланс · ${BuildConfig.VERSION_NAME}"); Text("Предварительные расчёты могут отличаться от графика банка. Проверяйте условия договора.") }
    }
}
