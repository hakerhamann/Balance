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
fun Avatar(initials: String, click: () -> Unit) {
    Surface(onClick = click, shape = CircleShape, color = MaterialTheme.colorScheme.secondaryContainer) {
        Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) { Title(initials.take(2)) }
    }
}

@Composable
fun Welcome(vm: BalanceModel, busy: Boolean) {
    var page by rememberSaveable { mutableStateOf("Баланс") }
    val signed by vm.cloud.signedIn.collectAsStateWithLifecycle()
    val start = page == "Баланс" && !signed
    BackHandler(!start && !signed) { page = "Баланс" }
    Column(Modifier.safeDrawingPadding().verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Spacer(Modifier.height(44.dp))
        Icon(Icons.Outlined.AccountBalanceWallet, null, Modifier.size(56.dp), tint = MaterialTheme.colorScheme.primary)
        Text(if (signed) "Мы вместе" else page, style = MaterialTheme.typography.headlineLarge)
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
            var mode by remember { mutableStateOf("Вход") }
            val recovery = mode == "Восстановление"
            Panel {
                Title(mode)
                OutlinedTextField(email, { email = it.trim() }, singleLine = true, label = { Text("Электронная почта") })
                if (!recovery) OutlinedTextField(password, { password = it }, singleLine = true,
                    visualTransformation = PasswordVisualTransformation(), label = { Text("Пароль") })
                val valid = android.util.Patterns.EMAIL_ADDRESS.matcher(email).matches() && (recovery || password.length >= 6)
                Button({
                    val secret = password
                    password = ""
                    vm.network { vm.notice(vm.cloud.authenticate(email, secret, mode)) }
                }, enabled = valid && !busy) { Text(if (recovery) "Запросить письмо" else mode) }
                listOf("Вход","Регистрация","Восстановление").filterNot { it == mode }.forEach { label ->
                    Link(label) { mode = label }
                }
            }
            Link("К выбору режима") { page = "Баланс" }
        }
    }
}

@Composable
private fun SharedFamily(vm: BalanceModel) {
    val conflict by vm.cloud.conflicting.collectAsStateWithLifecycle()
    var invitation by remember { mutableStateOf("") }
    var backup by remember { mutableStateOf<Book?>(null) }
    Panel {
        Title("Семейное пространство")
        Text("Код действует 24 часа и подходит для одного подключения. Повторный выпуск отменяет старый код.")
        if (vm.cloud.slot == 1) Link("Пригласить участника") { vm.network { invitation = vm.cloud.invite() } }
        if (invitation.isNotEmpty()) SelectionContainer { Text(invitation) }
        Link("Проверить обновления") { vm.network { vm.cloud.document.value?.let { vm.cloud.flush(it.space) } } }
    }
    Panel {
        if (conflict) {
            Title("Одновременное изменение")
            Text("Отправка остановлена. Можно сохранить локальную копию и открыть серверную версию. Перенесите недостающие записи вручную.")
            Action("Архивировать и открыть серверную книгу") { vm.network { vm.cloud.archiveConflict() } }
        }
        Link("Посмотреть архив конфликта") { vm.network {
            backup = vm.cloud.backup()
            if (backup == null) vm.notice("Архив пуст")
        } }
        backup?.let { b ->
            Title("Архив · только чтение")
            b.accounts.forEach { Text(it.name + " · " + money(b.balance(it))) }
            b.debts.forEach { Text(it.name + " · " + money(b.remaining(it))) }
            b.entries.forEach { Text(it.date + " · " + it.category + " · " + money(it.amount) + if (it.cancelled) " · отменено" else "") }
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
                if (!doc.shared) Item(Icons.Outlined.Repeat,"Плановые операции") { go("planned") }
                Item(Icons.AutoMirrored.Outlined.TrendingDown,"План погашения") { go("plan") }
                Item(Icons.Outlined.Calculate,"Калькулятор") { go("calculator") }
                Item(Icons.Outlined.Notifications,"Уведомления") { go("alerts") }

            }
            if (doc.shared) Link("Выйти из аккаунта") { vm.network { vm.cloud.logout() } } else Link("Сменить режим") { vm.leave() }
        }
        "settings" -> Panel {
            Item(Icons.Outlined.Person,"Профиль и доступ") { go("profile") }
            Item(Icons.Outlined.AccountBalance,"Счета и банки") { go("accounts") }
            Item(Icons.Outlined.Category,"Категории расходов") { go("categories") }
            Item(Icons.Outlined.Flag,"Финансовые цели") { go("goals") }
            Item(Icons.Outlined.Tune,"Параметры планирования") { go("budget") }
            Item(Icons.Outlined.Notifications,"Уведомления") { go("alerts") }
            Item(Icons.Outlined.Save,"Экспорт и резервная копия") { go("export") }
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
            Title("Настройка локального бюджета")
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
                        Avatar(name.take(1)) { go("profile") }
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
            Text("Перед выходом дождитесь отправки всех операций.")
            Action("Выйти из аккаунта") { vm.network { vm.cloud.logout() } }
        } else Panel {
            Title(if (demo) "Демонстрационное пространство" else "Локальное пространство")
            Text("Версия данных · ${doc.revision}")
            Text("Смена режима сохраняет записи на этом устройстве.")
            Action("К выбору режима и входу") { vm.leave() }
        }
        "security" -> SecurityOptions()
        "export" -> ExportOptions(doc)
        "about" -> Panel { Title("Баланс · 1.1"); Text("Предварительные расчёты могут отличаться от графика банка. Проверяйте условия договора.") }
    }
}
