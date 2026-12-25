package ru.balance

import android.app.Application
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.*
import androidx.activity.compose.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.*
import androidx.lifecycle.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.compose.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import ru.balance.domain.Book
import ru.balance.storage.*

class MainActivity : ComponentActivity() {
    private val vm by viewModels<BalanceModel>()
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        enableEdgeToEdge()
        setContent {
            val state by vm.state.collectAsStateWithLifecycle()
            val theme by vm.theme.collectAsStateWithLifecycle("Системная")
            BalanceTheme(theme) {
                Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.fillMaxSize()) {
                    val doc = state.doc
                    if (doc == null) Welcome(vm, state.busy)
                    else key(doc.space) { Workspace(doc, vm, theme) }
                    if (state.busy) Box(Modifier.fillMaxSize().clickable(enabled = true) {}, Alignment.Center) {
                        CircularProgressIndicator()
                    }
                    if (state.failed) AlertDialog(
                        onDismissRequest = {}, title = { Title("Ошибка хранилища") },
                        text = { Text("Не удалось прочитать или сохранить данные. Откройте пространство заново.") },
                        confirmButton = { TextButton({ vm.leave() }) { Text("К выбору режима") } }
                    )
                }
            }
        }
    }
}

data class ScreenState(val doc: Document? = null, val busy: Boolean = false, val failed: Boolean = false)

class BalanceModel(app: Application, private val handle: SavedStateHandle) : AndroidViewModel(app) {
    private val local = Local(app)
    private val repository: BookRepository = local
    private val mutable = MutableStateFlow(ScreenState())
    val state = mutable.asStateFlow()
    val theme = local.theme
    init { handle.get<String>("space")?.let { open(it) } }

    private fun runChange(action: suspend () -> Document?) {
        if (mutable.value.busy) return
        mutable.value = mutable.value.copy(busy = true)
        viewModelScope.launch {
            try {
                val result = action()
                handle["space"] = result?.space
                mutable.value = ScreenState(result)
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { mutable.value = ScreenState(failed = true) }
        }
    }
    fun open(space: String) = runChange { repository.open(space) }
    fun save(doc: Document, book: Book) = runChange { repository.save(doc, book) }
    fun changeTheme(value: String) = runChange { local.setTheme(value); mutable.value.doc }
    fun leave() {
        if (!mutable.value.busy) {
            handle.remove<String>("space")
            mutable.value = ScreenState()
        }
    }
    override fun onCleared() = local.close()
}

private data class Tab(val path: String, val label: String, val image: ImageVector)
private val tabs = listOf(
    Tab("home","Главная",Icons.Outlined.Home),
    Tab("debts","Долги",Icons.Outlined.CreditCard),
    Tab("expenses","Расходы",Icons.Outlined.ShoppingBag),
    Tab("analytics","Аналитика",Icons.Outlined.BarChart),
    Tab("more","Ещё",Icons.Outlined.MoreHoriz)
)
private val titles = tabs.associate { it.path to it.label } + mapOf(
    "home" to "Наши финансы", "accounts" to "Счета и банки", "budget" to "Семейный бюджет",
    "goals" to "Финансовые цели", "calendar" to "Календарь платежей", "plan" to "План погашения",
    "calculator" to "Досрочное погашение", "spontaneous" to "Спонтанные покупки",
    "alerts" to "Уведомления", "entry" to "Новая операция", "account" to "Счёт", "goal" to "Цель",
    "debt" to "Обязательство", "addDebt" to "Новый долг", "editDebt" to "Условия долга",
    "pay" to "Внести платёж", "early" to "Досрочное погашение", "categories" to "Категории расходов",
    "family" to "Мы вместе", "settings" to "Настройки", "appearance" to "Оформление",
    "security" to "Безопасность", "export" to "Экспорт и резервная копия", "about" to "О приложении",
    "profile" to "Профиль и доступ", "start" to "Первые шаги"
)

@Composable
private fun Workspace(doc: Document, vm: BalanceModel, theme: String) {
    var selected by rememberSaveable { mutableIntStateOf(0) }
    val holder = rememberSaveableStateHolder()
    Scaffold(bottomBar = {
        NavigationBar(containerColor = MaterialTheme.colorScheme.surface, tonalElevation = 0.dp) {
            tabs.forEachIndexed { index, tab ->
                NavigationBarItem(selected == index, { selected = index },
                    icon = { Icon(tab.image, null) },
                    label = { Text(tab.label, fontSize = 10.sp, maxLines = 1) },
                    colors = NavigationBarItemDefaults.colors(selectedIconColor = MaterialTheme.colorScheme.primary,
                        selectedTextColor = MaterialTheme.colorScheme.primary))
            }
        }
    }) { insets ->
        holder.SaveableStateProvider(selected) {
            val nav = rememberNavController()
            val root = tabs[selected].path
            val go: (String) -> Unit = { nav.navigate("page/$it") }
            val back: () -> Unit = { nav.popBackStack() }
            BackHandler(selected != 0) { selected = 0 }
            NavHost(nav, "page/$root", modifier = Modifier.padding(insets).imePadding()) {
                composable("page/{route}") { stack ->
                    val route = stack.arguments!!.getString("route")!!
                    val page = route.substringBefore(':')
                    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(Gutter),
                        verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (route != root) IconButton(back) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Назад") }
                            if (page == "home") {
                                Avatar(doc.book.members.joinToString("") { it.take(1) }) { go("family") }
                                Spacer(Modifier.width(10.dp))
                            }
                            Column(Modifier.weight(1f)) {
                                Text(titles[page] ?: "Баланс", style = MaterialTheme.typography.headlineSmall)
                                if (page == "home" || doc.space == "demo") {
                                    Text(if (doc.space == "demo") "Демо · без синхронизации" else "Только на устройстве",
                                        style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                            if (page == "home") IconButton({ go("alerts") }) { Icon(Icons.Outlined.Notifications, "Уведомления") }
                        }
                        if (page == "home" && doc.book.accounts.isEmpty()) Action("Настроить пространство") { go("start") }
                        when (page) {
                            "more","family","settings","appearance","security","export","about","profile","start" ->
                                Options(page, doc, vm, theme, go)
                            else -> Finance(route, doc.book, { vm.save(doc, it) }, go, back)
                        }
                    }
                }
            }
        }
    }
}
