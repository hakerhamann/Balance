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
    val start = page == "Баланс"
    BackHandler(!start) { page = "Баланс" }
    Column(Modifier.safeDrawingPadding().verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Spacer(Modifier.height(44.dp))
        Icon(Icons.Outlined.AccountBalanceWallet, null, Modifier.size(56.dp), tint = MaterialTheme.colorScheme.primary)
        Text(page, style = MaterialTheme.typography.headlineLarge)
        if (start) {
            Text("Семейный бюджет, счета и план погашения долгов")
            Panel {
                Title("Знакомство с приложением")
                Text("Попробуйте вести бюджет на примере семьи. Все изменения останутся в отдельной демоверсии.")
                Action("Открыть демо") { if (!busy) vm.open("demo") }
            }
            Panel {
                Title("Мои финансы")
                Text("Записи хранятся на этом устройстве. После удаления приложения восстановить их нельзя.")
                Action("Открыть локально") { if (!busy) vm.open("personal") }
            }
            Link("Профиль и доступ") { page = "Профиль и доступ" }
        } else {
            Panel {
                Text("Облачный сервер не подключён. В этой версии доступны только локальные записи.")
                if (page == "Профиль и доступ") {
                    listOf("Вход","Регистрация","Восстановление доступа","Создать семью","Присоединиться к семье").forEach {
                        label -> Link(label) { page = label }
                    }
                } else {
                    val join = page == "Присоединиться к семье"
                    val create = page == "Создать семью"
                    var value by remember { mutableStateOf("") }
                    val valid = when {
                        join -> value.length >= 6
                        create -> value.length >= 2
                        else -> android.util.Patterns.EMAIL_ADDRESS.matcher(value).matches()
                    }
                    OutlinedTextField(value, { value = it.take(128) }, isError = value.isNotEmpty() && !valid,
                        label = { Text(if (join) "Код приглашения" else if (create) "Название семьи" else "Электронная почта") })
                    Text("Проверка формата на устройстве. Отправка недоступна.")
                    Button({}, enabled = false) { Text(page) }
                }
            }
            Link("К выбору режима") { page = "Баланс" }
        }
    }
}

@Composable
private fun Item(icon: ImageVector, label: String, click: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = click).heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Icon(icon, null)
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
                Item(Icons.Outlined.PieChart,"Семейный бюджет") { go("budget") }
                Item(Icons.Outlined.Flag,"Финансовые цели") { go("goals") }
                Item(Icons.Outlined.ShoppingBag,"Спонтанные покупки") { go("spontaneous") }
            }
            Panel {
                Item(Icons.Outlined.CalendarMonth,"Календарь платежей") { go("calendar") }
                Item(Icons.AutoMirrored.Outlined.TrendingDown,"План погашения") { go("plan") }
                Item(Icons.Outlined.Calculate,"Калькулятор") { go("calculator") }
                Item(Icons.Outlined.Notifications,"Уведомления") { go("alerts") }
                Item(Icons.Outlined.Settings,"Настройки") { go("settings") }
            }
            Link("Сменить режим") { vm.leave() }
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
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Avatar(name.take(1)) { go("profile") }
                        Title(name)
                        Text(if (index == 0) "Владелец" else "Участник")
                    }
                }
            }
            Panel {
                Item(Icons.Outlined.People,"Общий бюджет") { go("budget") }
                Item(Icons.Outlined.Notifications,"Уведомления") { go("alerts") }
                Item(Icons.Outlined.Person,"Профиль и доступ") { go("profile") }
                Text("Синхронизация, приглашения и согласование покупок требуют подключения сервера.")
            }
            Panel {
                Title("Последние операции")
                if (book.entries.isEmpty()) Text("Здесь появятся записи участников")
                book.entries.takeLast(10).reversed().forEach {
                    Text("${it.date} · ${it.member} · ${it.category}" + if (it.cancelled) " · отменено" else "")
                }
            }
        }
        "profile" -> Panel {
            Title(if (demo) "Демонстрационное пространство" else "Локальное пространство")
            Text("Версия данных · ${doc.revision}")
            Text("Смена режима сохраняет записи на этом устройстве.")
            Action("К выбору режима и входу") { vm.leave() }
        }
        "security" -> Panel { Text("Локальная книга защищена ключом Android Keystore. Биометрическая блокировка пока недоступна. Настройте блокировку устройства.") }
        "export" -> Panel { Text("Экспорт и восстановление пока недоступны. Удаление приложения приведёт к потере локальных записей.") }
        "about" -> Panel { Title("Баланс · 0.1"); Text("Предварительные расчёты могут отличаться от графика банка. Проверяйте условия договора.") }
    }
}
