package ru.balance

import android.app.Application
import android.os.Bundle
import androidx.activity.*
import androidx.activity.compose.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.*
import androidx.compose.material.icons.filled.*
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
import ru.balance.domain.dashboardData
import ru.balance.domain.reportData
import ru.balance.domain.ReportFilter
import ru.balance.domain.Strategy
import ru.balance.domain.plan
import ru.balance.storage.*

class BalanceApp : Application(), SyncProvider {
    val local by lazy { Local(this) }
    override val cloud by lazy { Cloud(this, local, BuildConfig.SUPABASE_URL, BuildConfig.SUPABASE_PUBLISHABLE_KEY, BuildConfig.DEVICE_LOGIN) }
}

class MainActivity : androidx.fragment.app.FragmentActivity() {
    internal var updateStatus by mutableStateOf<UpdateStatus?>(null)
    private var avatarSpace: String? = null
    private val avatarPicker=registerForActivityResult(androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()) { result ->
        val space=avatarSpace
        avatarSpace=null
        val uri=result.data?.data
        if(result.resultCode==RESULT_OK && space!=null && uri!=null) {
            lifecycleScope.launch {
                checkJob?.join()
                if(vm.cloud.document.value?.space==space) vm.network {
                    vm.cloud.avatar(readAvatar(uri),space)
                }
            }
        }
    }

    internal fun pickAvatar(space:String) {
        avatarSpace=space
        runCatching { avatarPicker.launch(android.content.Intent(android.content.Intent.ACTION_GET_CONTENT).setType("image/*")) }
            .recoverCatching { avatarPicker.launch(android.content.Intent(android.content.Intent.ACTION_OPEN_DOCUMENT).setType("image/*")) }
            .onFailure { avatarSpace=null; vm.notice("Не удалось открыть галерею") }
    }

    private val gate by viewModels<AppLock>()
    private val files by viewModels<BookFiles>()
    private lateinit var prompt: DevicePrompt

    private var checking by mutableStateOf(BuildConfig.DEVICE_LOGIN)
    private var checkJob: Job? = null

    override fun onStart() {
        gate.start()
        super.onStart()
        if (BuildConfig.DEVICE_LOGIN) {
            checking = true
            checkJob = lifecycleScope.launch {
                try { vm.cloud.resume() }
                catch (e: CancellationException) { throw e }
                catch (_: Exception) { vm.notice("Не удалось восстановить доступ. Повторите подключение.") }
                if (isActive) checking = false
            }
        }
    }

    override fun onStop() {
        if (BuildConfig.DEVICE_LOGIN) {
            checking = true
            checkJob?.cancel()
        }
        if (!isChangingConfigurations) gate.stop()
        super.onStop()
    }

    private val vm by viewModels<BalanceModel>()
    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        vm.imports.receive(intent)
        if (intent.getBooleanExtra("showReminders", false)) vm.showReminders = true
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        if (savedInstanceState==null) vm.imports.receive(intent)
        if (intent.action in listOf(android.content.Intent.ACTION_SEND,android.content.Intent.ACTION_VIEW))
            setIntent(android.content.Intent(this,MainActivity::class.java))
        if (savedInstanceState == null && intent.getBooleanExtra("showReminders", false)) vm.showReminders = true
        enableEdgeToEdge()
        prompt = DevicePrompt(this, gate)
        setContent {
            val picker = rememberFilePicker(files)
            val bankPicker = rememberBankPicker(vm.imports)
            val screens = rememberSaveableStateHolder()
            val family by vm.cloud.document.collectAsState()
            LaunchedEffect(family?.space,checking) {
                if (!checking && family!=null && BuildConfig.DEVICE_LOGIN) {
                    try { vm.cloud.refreshDevices() } catch (_: java.io.IOException) { }
                }
            }
            if (BuildConfig.DEVICE_LOGIN && (checking || family == null)) {
                val state by vm.state.collectAsStateWithLifecycle()
                BalanceTheme("Системная") {
                    Surface(Modifier.fillMaxSize()) {
                        if (checking) Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator()
                        } else DeviceLogin(vm, state.busy)
                    }
                }
            } else if (gate.locked) {
                BalanceTheme("Системная") {
                    Surface(Modifier.fillMaxSize()) { LockedScreen(gate, prompt::request) }
                }
            } else {
                CompositionLocalProvider(LocalGate provides (gate to prompt::request), LocalPick provides picker, LocalBankPicker provides bankPicker) {
                    screens.SaveableStateProvider(if (BuildConfig.DEVICE_LOGIN) family?.space ?: "locked" else "unlocked") { Contents() }
                }
            }
        }
    }

    @Composable
    private fun Contents() {
        val state by vm.state.collectAsStateWithLifecycle()
        val theme by vm.theme.collectAsStateWithLifecycle("Системная")
        BalanceTheme(theme) {
            val light = MaterialTheme.colorScheme.surface == androidx.compose.ui.graphics.Color.White
            SideEffect {
                androidx.core.view.WindowCompat.getInsetsController(window, window.decorView).apply {
                    isAppearanceLightStatusBars = light
                    isAppearanceLightNavigationBars = light
                }
            }
            Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.fillMaxSize()) {
                val family by vm.cloud.document.collectAsState()
                val doc = if (BuildConfig.DEVICE_LOGIN) family else state.doc ?: family
                val transferring = !BuildConfig.DEVICE_LOGIN && files.mode != null
                LaunchedEffect(doc?.space) {
                    if (doc?.shared == true) vm.cloud.listen(doc.space)
                }
                if (state.notice.isNotEmpty()) AlertDialog(onDismissRequest = vm::dismiss,
                    text = { Text(state.notice) }, confirmButton = { TextButton(vm::dismiss) { Text("Понятно") } })
                val navigation = key(doc?.space, vm.generation) { rememberSaveableStateHolder() }
                if (transferring) TransferScreen(files, doc, vm)
                else if (doc == null) { if (!BuildConfig.DEVICE_LOGIN) Welcome(vm, state.busy) }
                else navigation.SaveableStateProvider("workspace") { Workspace(doc, vm, theme) }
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

data class ScreenState(val doc: Document? = null, val busy: Boolean = false, val failed: Boolean = false, val notice: String = "")
val Document.shared get() = space.startsWith("cloud:")

class BalanceModel(app: Application, private val handle: SavedStateHandle) : AndroidViewModel(app) {
    internal suspend fun plans(book: Book, strategy: Strategy, order: List<String>, extra: Long?, day: java.time.LocalDate) =
        withContext(Dispatchers.Default) {
            val base = book.plan(strategy, 0, order, today = day)
            ensureActive()
            base to if (extra == 0L) base else extra?.let { book.plan(strategy, it, order, today = day) }
        }

    internal suspend fun report(book: Book, request: ReportFilter) =
        withContext(Dispatchers.Default) { book.reportData(request) { ensureActive() } }

    internal suspend fun dashboard(book: Book, month: java.time.YearMonth, day: java.time.LocalDate) =
        withContext(Dispatchers.Default) { book.dashboardData(month, day) }

    private val local = (app as BalanceApp).local
    val cloud = (app as BalanceApp).cloud
    private val repository: BookRepository = local
    private val mutable = MutableStateFlow(ScreenState())
    val state = mutable.asStateFlow()
    internal val imports = Imports(app,viewModelScope)
    private suspend fun saveChecked(doc: Document, book: Book, bothUpdated: Boolean = false): Document {
        if (doc.shared) {
            cloud.save(doc, book, bothUpdated)
            return doc.copy(revision=doc.revision+1,book=book)
        }
        check(!cloud.privateMode && state.value.doc==doc)
        val next=repository.save(doc,book)
        mutable.update { it.copy(doc=next) }
        return next
    }
    internal fun saveContribution(doc: Document, book: Book, bothUpdated: Boolean, done: () -> Unit) = network {
        saveChecked(doc, book, bothUpdated)
        done()
    }
    internal fun confirmImport(doc: Document, plan: ru.balance.domain.Applied) = network {
        check(imports.base==doc && imports.preview?.result===plan)
        if (plan.book!=doc.book) {
            val after=saveChecked(doc,plan.book)
            imports.undo=doc to after
        }
        imports.clear()
        imports.message="Создано · ${plan.created}   Обновлено · ${plan.updated}   Пропущено · ${plan.skipped}"
    }
    internal suspend fun restoreUndo(doc: Document) {
        if (imports.undo!=null || doc.book.bankHistory.isEmpty()) return
        val before=if (doc.shared) cloud.importUndo(doc) else local.personalUndo(doc)
        if (before!=null && (if (doc.shared) cloud.document.value else state.value.doc)==doc)
            imports.undo=before to doc
    }

    internal fun undoImport(before: Document, after: Document) = network {
        check(imports.undo==(before to after))
        saveChecked(after,before.book)
        imports.undo=null
        imports.message="Импорт отменён"
    }
    val theme = local.theme
    init {
        viewModelScope.launch {
            cloud.signedIn.collect { signed ->
                if (!signed && (imports.base?.shared==true || imports.undo?.first?.shared==true)) imports.clear(true)
            }
        }
        val space = handle.get<String>("space")
        if (!cloud.privateMode) { if (space != null) open(space) else network { cloud.resume() } }
        else handle.remove<String>("space")
    }

    var showReminders by mutableStateOf(false)
    var generation by mutableIntStateOf(0)
        private set

    suspend fun previous(space: String) = local.previousBook(space)

    fun fileOperation(action: suspend () -> Unit) {
        if (cloud.privateMode || mutable.value.busy) return
        mutable.update { it.copy(busy = true) }
        viewModelScope.launch {
            try { action() }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) {
                notice("Не удалось выполнить операцию. Проверьте файл, режим книги, доступ к папке и пароль.")
            } finally { mutable.update { it.copy(busy = false) } }
        }
    }

    fun restore(original: Document, book: Book) = fileOperation {
        check(original == mutable.value.doc)
        val restored = local.restore(original, book)
        generation++
        mutable.value = ScreenState(doc = restored, notice = "Книга восстановлена. В настройках доступна предыдущая версия.")
    }

    fun dismiss() { mutable.update { it.copy(notice = "") } }
    fun network(action: suspend () -> Unit) {
        if (mutable.value.busy) return
        mutable.update { it.copy(busy = true) }
        viewModelScope.launch {
            try { action() }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                val reason = when (e) {
                    is ru.balance.storage.FamilyLimit -> e.message.orEmpty()
                    is SupabaseException -> if (cloud.privateMode) {
                        if (e.code == "occupied" || e.code.startsWith("transfer_")) "Роль занята. На прежнем телефоне откройте «Ещё» → «Мы вместе» → «Отвязать этот телефон»."
                        else "Проверьте подключение и повторите попытку."
                    } else "Проверьте данные для входа, приглашение и права доступа."
                    is java.io.IOException -> "Нет сети или сервер временно недоступен. Повторите попытку."
                    is IllegalStateException -> "Версия изменилась или остались неотправленные записи. Проверьте синхронизацию."
                    else -> "Проверьте введённые данные и доступ к серверу."
                }
                mutable.update { it.copy(notice = reason) }
            } finally { mutable.update { it.copy(busy = false) } }
        }
    }
    fun notice(message: String) { mutable.update { it.copy(notice = message) } }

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
    fun open(space: String) { if (!cloud.privateMode) runChange { repository.open(space) } }
    fun save(doc: Document, book: Book) {
        if (doc.shared) network { cloud.save(doc, book) }
        else if (!cloud.privateMode) runChange { repository.save(doc, book) }
    }
    fun changeTheme(value: String) {
        if (cloud.privateMode) network { cloud.changeTheme(value) }
        else runChange { local.setTheme(value); mutable.value.doc }
    }
    fun leave() {
        imports.clear(true)
        if (!mutable.value.busy) {
            handle.remove<String>("space")
            mutable.value = ScreenState()
        }
    }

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
    "signals" to "Банковские уведомления", "import" to "Импорт из JSON", "cycle" to "Расчётный период", "method" to "Начисление процентов", "newRate" to "Новая ставка", "rules" to "Тариф карты",
    "statements" to "Выписки и льготы", "rates" to "Ставки", "archive" to "Архив кредитов",
    "health" to "Здоровье семьи", "spending" to "Анализ расходов", "forecast" to "Календарь платежей",
    "home" to "Наши финансы", "accounts" to "Счета и банки", "budget" to "Семейный бюджет",
    "goals" to "Финансовые цели", "calendar" to "Календарь платежей",
    "planned" to "Плановые операции", "addPlan" to "Плановая операция", "plan" to "План погашения",
    "calculator" to "Досрочное погашение", "spontaneous" to "Спонтанные покупки",
    "alerts" to "Уведомления", "entry" to "Новая операция", "account" to "Счёт", "goal" to "Цель", "contribution" to "Взнос на цель",
    "debt" to "Обязательство", "addDebt" to "Новый долг", "editDebt" to "Условия долга",
    "pay" to "Внести платёж", "early" to "Досрочное погашение", "categories" to "Категории расходов",
    "family" to "Мы вместе", "settings" to "Настройки", "appearance" to "Оформление",
    "security" to "Безопасность", "export" to "Экспорт и резервная копия", "about" to "О приложении",
    "profile" to "Профиль и доступ", "start" to "Первые шаги"
)

@Composable
internal fun Workspace(doc: Document, vm: BalanceModel, theme: String) {
    var selected by rememberSaveable { mutableIntStateOf(0) }
    val holder = rememberSaveableStateHolder()
    Scaffold(bottomBar = { BalanceBar(selected) { selected=it } }) { insets ->
        holder.SaveableStateProvider(selected) {
            val nav = rememberNavController()
            val root = tabs[selected].path
            val go: (String) -> Unit = { nav.navigate("page/$it") }
            val back: () -> Unit = { nav.popBackStack() }
            LaunchedEffect(vm.imports.incoming,doc.space) {
                val inputs=vm.imports.incoming
                if (inputs.isNotEmpty()) {
                    vm.imports.incoming=emptyList()
                    go("import")
                    vm.imports.load(doc,inputs.single())
                }
            }
            LaunchedEffect(vm.showReminders, doc.space) {
                if (vm.showReminders && (doc.space == "personal" || BuildConfig.DEVICE_LOGIN && doc.shared)) {
                    vm.showReminders = false
                    go("alerts")
                }
            }
            BackHandler(selected != 0) { selected = 0 }
            NavHost(nav, "page/$root", modifier = Modifier.padding(insets).imePadding()) {
                composable("page/{route}") { stack ->
                    val route = stack.arguments!!.getString("route")!!
                    val page = route.substringBefore(':')
                    if (page=="calculator") {
                        val status = if (doc.shared) vm.cloud.message.collectAsStateWithLifecycle().value
                            else if (doc.space=="demo") "Демо · без синхронизации" else "Только на устройстве"
                        var pendingSave by remember(doc) { mutableStateOf<(() -> Unit)?>(null) }
                        pendingSave?.let { submit ->
                            AlertDialog(
                                onDismissRequest = { pendingSave = null },
                                title = { Title("Оба телефона обновлены?") },
                                text = { Text("После сохранения версия 1.5.1 не откроет общую книгу. Убедитесь, что на обоих телефонах установлена версия 2.0 или новее и обе очереди пусты.") },
                                confirmButton = { Link("Да, сохранить") { pendingSave = null; submit() } },
                                dismissButton = { Link("Отмена") { pendingSave = null } }
                            )
                        }
                        AdvisorScreen(doc, route.substringAfter(':', ""), status, if(doc.shared) vm.cloud.slot else 1,
                            back, { go("plan") }) { updated, done ->
                                if (doc.shared && doc.book.requiresUpgradeConfirmation(updated)) {
                                    pendingSave = { vm.saveContribution(doc, updated, true, done) }
                                } else vm.saveContribution(doc, updated, false, done)
                            }
                        return@composable
                    }
                    var dirty by rememberSaveable { mutableStateOf(false) }
                    var confirm by remember { mutableStateOf(false) }
                    val form = page in setOf("rules","method","newRate","editDebt","addDebt","entry","account","pay","early","goal","contribution","categories","addPlan","cycle")
                    val leave = { if (page=="import") vm.imports.clear()
                        if (dirty && form) confirm = true else back() }
                    BackHandler(dirty && form) { confirm = true }
                    if (confirm) AlertDialog(onDismissRequest = { confirm = false },
                        title = { Title("Выйти без сохранения?") },
                        confirmButton = { Link("Выйти") { confirm = false; back() } },
                        dismissButton = { Link("Продолжить ввод") { confirm = false } })
                    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(Gutter),
                        verticalArrangement = Arrangement.spacedBy(if (page == "home") 8.dp else 10.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (route != root) IconButton(leave) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Назад") }
                            if (page == "home") {
                                Avatar(doc.book.members.joinToString("") { it.take(1) },vm.cloud.avatars.collectAsStateWithLifecycle().value[vm.cloud.role]) { go("family") }
                                Spacer(Modifier.width(10.dp))
                            }
                            Column(Modifier.weight(1f)) {
                                Text(titles[page] ?: "Баланс", style = MaterialTheme.typography.headlineSmall)
                                if (doc.shared) {
                                    val status by vm.cloud.message.collectAsStateWithLifecycle()
                                    Text(status, style = MaterialTheme.typography.labelMedium,
                                        color = if (status == "Синхронизировано") Positive else MaterialTheme.colorScheme.onSurfaceVariant)
                                } else if (page == "home" || doc.space == "demo") {
                                    Text(if (doc.space == "demo") "Демо · без синхронизации" else "Только на устройстве",
                                        style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                            if (page == "home") IconButton({ go("alerts") }) { Icon(Icons.Outlined.Notifications, "Уведомления") }
                        }
                        if (page == "home" && doc.book.accounts.isEmpty()) Action("Настроить пространство") { go("start") }
                        when (page) {
                            "signals" -> NotificationPage(doc,vm)
                            "import" -> ImportPage(doc,vm,back)
                            "more","family","settings","appearance","security","export","about","profile","start" ->
                                Options(page, doc, vm, theme, go)
                            else -> {
                                val initial = remember { doc }
                                val editing = form || page == "budget"
                                if (editing && doc.shared && initial != doc) {
                                    Text("Семейные данные изменились. Откройте форму заново.", color = Negative)
                                    Link("Назад", back)
                                } else CompositionLocalProvider(LocalEdited provides { dirty = true }) {
                                    Finance(route, doc.book, { vm.save(doc, it) }, go, back, if (doc.shared) vm.cloud.slot else 1, doc.space, vm)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun BalanceBar(selected:Int,select:(Int)->Unit) {
    val scale = androidx.compose.ui.platform.LocalDensity.current.fontScale
    val largeLabels = scale > 1.15f
    val labelSize = minOf(12f, androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp / (28f * scale))
    NavigationBar(modifier = Modifier.navigationBarsPadding().height(if (largeLabels) 94.dp else 68.dp), windowInsets = WindowInsets(0), containerColor = MaterialTheme.colorScheme.surface, tonalElevation = 0.dp) {
        tabs.forEachIndexed { index, tab ->
            NavigationBarItem(selected == index, { select(index) },
                icon = {
                    val image = if (selected != index) tab.image else when (tab.path) {
                        "home" -> Icons.Filled.Home
                        "debts" -> Icons.Filled.CreditCard
                        "expenses" -> Icons.Filled.ShoppingBag
                        "analytics" -> Icons.Filled.BarChart
                        else -> tab.image
                    }
                    Icon(image, null)
                },
                label = { Text(tab.label, Modifier.wrapContentWidth(unbounded = true), fontSize = labelSize.sp, maxLines = 1) },
                colors = NavigationBarItemDefaults.colors(selectedIconColor = MaterialTheme.colorScheme.primary,
                    indicatorColor = MaterialTheme.colorScheme.surface, selectedTextColor = MaterialTheme.colorScheme.primary))
        }
    }
}
