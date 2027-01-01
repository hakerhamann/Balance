package ru.balance

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import ru.balance.domain.*
import org.junit.Assert.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.SavedStateHandle
import java.io.File
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import ru.balance.storage.Document

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "ru-rRU-w390dp-h844dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WorkspaceTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()

    private fun capture(name: String) {
        val bitmap = ui.runOnIdle {
            val view = ui.activity.window.decorView
            Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888).also { view.draw(Canvas(it)) }
        }
        val out = File("build/screenshots/$name.png")
        out.parentFile!!.mkdirs()
        out.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
    }

    @Test fun jsonViewAndShareKeepOnlyTheUri() {
        val state=Imports(RuntimeEnvironment.getApplication(),kotlinx.coroutines.MainScope())
        val uri=android.net.Uri.parse("content://downloads/public_downloads/7")
        state.receive(android.content.Intent(android.content.Intent.ACTION_VIEW,uri))
        assertEquals(listOf(uri),state.incoming)
        assertNull(state.base)
        state.clear(true)
        state.receive(android.content.Intent(android.content.Intent.ACTION_SEND)
            .putExtra(android.content.Intent.EXTRA_STREAM,uri))
        assertEquals(listOf(uri),state.incoming)
        assertNull(state.preview)
    }

    @Test fun avatarStillDecodesAfterImportChanges() {
        val output=java.io.ByteArrayOutputStream()
        val image=Bitmap.createBitmap(192,192,Bitmap.Config.ARGB_8888)
        check(image.compress(Bitmap.CompressFormat.JPEG,85,output))
        val encoded=android.util.Base64.encodeToString(output.toByteArray(),android.util.Base64.NO_WRAP)
        assertEquals(192,decodeAvatar(encoded)?.width)
        assertNull(decodeAvatar("invalid"))
    }

    @Test fun jsonPreviewAndCancel() {
        val vm=BalanceModel(RuntimeEnvironment.getApplication(),SavedStateHandle())
        val doc=Document("demo",7,Book(members=listOf("Муж","Жена")))
        val file=BalanceImport.read(File("../examples/import/credit-card.json").readBytes(),doc.book)
        vm.imports.base=doc
        vm.imports.file=file
        vm.imports.preview=file.preview(doc.revision)
        var closed=false
        ui.setContent {
            BalanceTheme("Тёмная") {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    ImportPage(doc,vm) { closed=true }
                }
            }
        }
        ui.onNodeWithText("СберКарта",substring=true).assertExists()
        ui.onNodeWithText("Подтвердить импорт").performScrollTo().assertIsDisplayed()
        ui.onNodeWithText("Отмена").performScrollTo().performClick()
        ui.runOnIdle {
            assertTrue(closed)
            assertNull(vm.imports.base)
            assertTrue(doc.book.debts.isEmpty())
        }
    }

    @Test fun expenseValidationAndPosting() {
        val original = demo()
        var saved: Book? = null
        ui.setContent {
            BalanceTheme("Светлая") {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Finance("entry", original, { saved = it }, {}, {})
                }
            }
        }
        ui.onNodeWithText("Сохранить").performScrollTo().performClick()
        ui.onNodeWithText("Введите сумму с точностью до копеек").assertExists()
        assertNull(saved)
        ui.onAllNodes(hasSetTextAction())[0].performScrollTo().performTextInput("123,45")
        ui.onNodeWithText("Сохранить").performScrollTo().performClick()
        ui.runOnIdle {
            assertEquals(original.cash - 12345L, saved!!.cash)
            assertEquals(original.entries.size + 1, saved!!.entries.size)
        }
    }

    @Test fun offlineProfileDoesNotAskForCredentials() {
        org.junit.Assume.assumeTrue(BuildConfig.SUPABASE_URL.isEmpty())
        val vm = BalanceModel(RuntimeEnvironment.getApplication(), SavedStateHandle())
        ui.setContent { BalanceTheme("Тёмная") { Welcome(vm, false) } }
        ui.onNodeWithText("Профиль и доступ").performScrollTo().performClick()
        ui.onNodeWithText("Автономная версия").assertExists()
        ui.onAllNodes(hasSetTextAction()).assertCountEquals(0)
        ui.onNodeWithText("К выбору режима").performClick()
        ui.onNodeWithText("Открыть локально").assertExists()
    }

    @Test fun backupSelectionRejectsUnexpectedUrisAndClearsPreview() {
        val files = BookFiles()
        val doc = Document("demo", 7, demo())
        files.source = doc
        files.receive(Transfer.OPEN, android.net.Uri.parse("file:///book"))
        assertNull(files.source)
        assertNull(files.mode)
        files.source = doc
        files.receive(Transfer.OPEN, android.net.Uri.parse("content://test/book"))
        assertEquals(doc, files.source)
        assertEquals(Transfer.OPEN, files.mode)
        files.preview = Book()
        files.clear()
        assertNull(files.preview)
        assertNull(files.uri)
        assertNull(files.source)
    }

    private fun waitForSettings(ready: () -> Boolean) {
        ui.waitUntil(10000) {
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            ready()
        }
    }

    @Test fun lockRequiresAnExplicitChallengeAndRelocksAfterStop() {
        val gate = AppLock(RuntimeEnvironment.getApplication())
        waitForSettings { gate.ready }
        ui.runOnIdle {
            gate.start()
            gate.authenticated()
            assertFalse(gate.enabled)
            assertTrue(gate.begin())
            assertEquals(Challenge.ENABLE, gate.pending)
            gate.authenticated()
        }
        waitForSettings { gate.enabled }
        ui.runOnIdle {
            gate.stop()
            assertTrue(gate.locked)
            gate.start()
            gate.begin()
            gate.cancel("Отменено")
            assertTrue(gate.locked)
            gate.begin()
            gate.authenticated()
            assertFalse(gate.locked)
            gate.begin()
            assertEquals(Challenge.DISABLE, gate.pending)
            gate.authenticated()
        }
        waitForSettings { !gate.enabled }
    }

    @Test fun creditCardPortfolioAndWithdrawal() {
        val today = java.time.LocalDate.now()
        val sample = demo()
        val card = sample.debts.last()
        val changed = sample.withDebt(card.copy(rate = 2650, cashRate = 3450), "", today)
            .post(Entry(Kind.EXPENSE, 345000, "", today.toString(), debtId = card.id))
        val state = androidx.compose.runtime.mutableStateOf(changed)
        val route = androidx.compose.runtime.mutableStateOf("entry")
        ui.setContent {
            BalanceTheme("Светлая") {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    androidx.compose.runtime.key(route.value) {
                        Finance(route.value, state.value, { state.value = it }, { route.value = it }, { route.value = "debt:" + card.id })
                    }
                }
            }
        }
        fun tap(name: String) = ui.onNodeWithText(name).performScrollTo().performClick()
        tap("Снятие наличных")
        ui.onNodeWithText("Сумма, ₽").performScrollTo().performTextReplacement("2000")
        capture("withdrawal")
        tap("Сохранить")
        ui.runOnIdle { assertEquals(200000L, state.value.cardBalance(card).cash) }
        capture("splitCard")
        tap("Все выписки")
        tap("Добавить выписку")
        ui.onNodeWithText("Новые покупки, ₽").performScrollTo().performTextReplacement("3450")
        ui.onNodeWithText("Сохранить выписку").performScrollTo()
        capture("statementForm")
        tap("Сохранить выписку")
        ui.runOnIdle { assertEquals(345000L, state.value.statements.single().amount) }
        ui.onNodeWithText("Долг за покупки").performScrollTo()
        capture("statements")
        ui.runOnIdle { route.value = "debt:" + card.id }
        tap("История ставок")
        ui.onNodeWithText("История изменений").assertExists()
        capture("rates")
    }

    @Test fun configureCardAndRecordCommission() {
        val sample = demo()
        val card = sample.debts.last()
        val state = androidx.compose.runtime.mutableStateOf(sample)
        val route = androidx.compose.runtime.mutableStateOf("debt:" + card.id)
        ui.setContent {
            BalanceTheme("Светлая") {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    androidx.compose.runtime.key(route.value) {
                        Finance(route.value, state.value, { state.value = it }, { route.value = it },
                            { route.value = "debt:" + card.id })
                    }
                }
            }
        }
        fun tap(name: String) = ui.onNodeWithText(name).performScrollTo().performClick()
        fun write(name: String, value: String) = ui.onNodeWithText(name).performScrollTo().performTextReplacement(value)
        tap("Тариф и порядок погашения")
        tap("Снятия")
        write("Доля суммы, %", "2,9")
        write("Плюс фиксированная сумма, ₽", "290")
        write("Без комиссии в месяц, ₽", "3000")
        write("Минимальная комиссия, ₽", "500")
        ui.onNodeWithText(money(50000)).assertExists()
        capture("tariff")
        tap("Сохранить тариф")
        ui.runOnIdle { assertTrue(state.value.contract(card).cashFirst) }
        tap("Начисление · по месяцам")
        tap("По дням")
        capture("method")
        tap("Сохранить метод")
        ui.runOnIdle { assertEquals(Billing(true, 300000, 50000), state.value.billing(card)) }
        ui.onNodeWithText("Начисление · по дням").assertExists()
        tap("История ставок")
        tap("Добавить ставку")
        write("Годовая ставка, %", "19,5")
        write("На снятия, %", "31")
        capture("newRate")
        tap("Сохранить ставку")
        tap("История ставок")
        ui.runOnIdle { assertEquals(1950, state.value.contract(card).steps.single().rate) }
        capture("scheduleRates")
        ui.runOnIdle { route.value = "entry" }
        tap("Снятие наличных")
        write("Сумма, ₽", "10000")
        ui.onNodeWithText("Со счёта").assertExists()
        ui.onNodeWithText("Откуда списать комиссию").performScrollTo()
        capture("commission")
        tap("Сохранить")
        ui.runOnIdle {
            assertEquals(50000L, state.value.entries.last().amount)
            assertEquals(1, state.value.feeLinks.size)
        }
    }

    @Test fun linkedGoalAndRepaidLoan() {
        val sample = demo()
        val loan = sample.debts.first()
        val paid = sample.post(Entry(Kind.PAYMENT, sample.remaining(loan), sample.accounts.first().id, debtId = loan.id))
        val state = androidx.compose.runtime.mutableStateOf(paid)
        val route = androidx.compose.runtime.mutableStateOf("debts")
        ui.setContent {
            BalanceTheme("Светлая") {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    androidx.compose.runtime.key(route.value) {
                        Finance(route.value, state.value, { state.value = it }, { route.value = it }, { route.value = "goals" })
                    }
                }
            }
        }
        fun tap(name: String) = ui.onNodeWithText(name).performScrollTo().performClick()
        ui.onNodeWithText("Автомобиль").assertDoesNotExist()
        tap("Архив кредитов · 1")
        ui.onNodeWithText("Автомобиль").assertExists()
        capture("archive")
        tap("Открыть историю")
        ui.onNodeWithText("Текущая задолженность").assertExists()
        ui.runOnIdle { route.value = "goals" }
        tap("Изменить цель")
        tap("Резерв")
        capture("linkedForm")
        tap("Сохранить")
        ui.onNodeWithText("Автоматически · Резерв").assertExists()
        ui.onNodeWithText("Отметить взнос").assertDoesNotExist()
        capture("linked")
    }

    @Test fun debtDateChangesHistoryWithoutChangingBalance() {
        val sample = demo()
        val loan = sample.debts.first()
        val state = androidx.compose.runtime.mutableStateOf(sample)
        val route = androidx.compose.runtime.mutableStateOf("editDebt:" + loan.id)
        ui.setContent {
            BalanceTheme("Светлая") {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Finance(route.value, state.value, { state.value = it }, {}, { route.value = "debt:" + loan.id })
                }
            }
        }
        val day = java.time.LocalDate.now().withDayOfMonth(1).toString()
        ui.onNodeWithText("Дата открытия (ГГГГ-ММ-ДД)").performScrollTo().performTextReplacement(day)
        capture("opening")
        ui.onNodeWithText("Сохранить").performScrollTo().performClick()
        ui.runOnIdle {
            assertEquals(day, state.value.debtStarts[loan.id])
            assertEquals(sample.totalDebt, state.value.totalDebt)
        }
        ui.onNodeWithText("Дата открытия · ", substring = true).performScrollTo()
        capture("datedLoan")
        ui.runOnIdle { route.value = "analytics" }
        ui.onNodeWithText("Долги").performScrollTo().performClick()
        ui.onNodeWithText("Долги на начало периода").assertExists()
        ui.onNodeWithText("Остаток долгов").performScrollTo()
        capture("datedHistory")
    }

    @Test fun monthlyBudgetIsScopedAndResettable() {
        val state = androidx.compose.runtime.mutableStateOf(demo())
        ui.setContent {
            BalanceTheme("Светлая") {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Finance("budget", state.value, { state.value = it }, {}, {})
                }
            }
        }
        fun tap(label: String) = ui.onNodeWithText(label).performScrollTo().performClick()
        ui.onNodeWithContentDescription("Следующий месяц").performClick()
        ui.onAllNodes(hasSetTextAction())[0].performScrollTo().performTextReplacement("210000")
        ui.onAllNodes(hasSetTextAction())[1].performScrollTo().performTextReplacement("32000")
        tap("Сохранить на месяц")
        ui.onNodeWithText("Отдельный бюджет на этот месяц").assertExists()
        ui.onNodeWithContentDescription("Предыдущий месяц").performScrollTo()
        capture("monthly")
        ui.onNodeWithContentDescription("Предыдущий месяц").performScrollTo().performClick()
        ui.onNodeWithText("Действуют общие настройки бюджета").assertExists()
        ui.onNodeWithContentDescription("Следующий месяц").performScrollTo().performClick()
        ui.onNodeWithText("Вернуть общие настройки").performScrollTo()
        capture("budgetForm")
        tap("Вернуть общие настройки")
        tap("Сбросить настройки месяца")
        ui.runOnIdle { assertTrue(state.value.budgets.isEmpty()) }
        tap("Скопировать из другого месяца")
        val apply = ui.onNodeWithText("Скопировать на ", substring = true)
        apply.performScrollTo()
        capture("copyBudget")
        apply.performClick()
        ui.onNodeWithContentDescription("Предыдущий месяц").performScrollTo()
        capture("copied")
        ui.runOnIdle {
            assertEquals(state.value.incomePlan, state.value.budgets.values.single().income)
            assertEquals(state.value.limits, state.value.budgets.values.single().limits)
        }
    }

    @Test fun calendarChangesOnlySelectedDate() {
        val sample = demo()
        val state = androidx.compose.runtime.mutableStateOf(sample.copy(plans = sample.plans.take(1)))
        ui.setContent {
            BalanceTheme("Светлая") {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    state.value.Planning("calendar", { state.value = it }, {}, {})
                }
            }
        }
        fun tap(label: String) = ui.onNodeWithText(label).performScrollTo().performClick()
        tap("Связь")
        ui.onNode(hasSetTextAction()).performScrollTo().performTextReplacement("920")
        ui.onNodeWithText("Изменить всю серию").performScrollTo()
        capture("occurrence")
        tap("Изменить сумму")
        ui.runOnIdle { assertEquals(92000L, state.value.exceptions.single().amount) }
        tap("Связь")
        tap("Пропустить эту дату")
        ui.onNodeWithText("Вернуть в календарь").performScrollTo()
        capture("skipped")
        tap("Вернуть в календарь")
        ui.runOnIdle { assertTrue(state.value.exceptions.isEmpty()) }
        tap("Связь")
        tap("Перенести на другую дату")
        val today = java.time.LocalDate.now()
        val target = if (today.dayOfMonth == 1) today.plusDays(2) else today.minusDays(1)
        ui.onNodeWithText("Новая дата (ГГГГ-ММ-ДД)").performScrollTo().performTextReplacement(target.toString())
        ui.onNodeWithText("Подтвердить перенос").performScrollTo()
        capture("move")
        tap("Подтвердить перенос")
        ui.onNodeWithText("Перенос с ", substring = true).performScrollTo()
        capture("moved")
        tap("Связь")
        tap("Вернуть на исходную дату")
        ui.runOnIdle { assertTrue(state.value.moves.isEmpty()) }
    }

    @Test fun planningScreensAndMonthlyBudget() {
        val vm = BalanceModel(RuntimeEnvironment.getApplication(), SavedStateHandle())
        val doc = Document("demo", 1, demo())
        ui.setContent { BalanceTheme("Светлая") { Workspace(doc, vm, "Светлая") } }
        fun tap(label: String) = ui.onNodeWithText(label).performScrollTo().performClick()
        fun back() = ui.onNodeWithContentDescription("Назад").performScrollTo().performClick()
        ui.onNodeWithText("Семья").performClick()
        ui.onNodeWithContentDescription("Настройки семьи").performClick()
        tap("Календарь платежей")
        ui.onNodeWithText("События месяца").assertExists()
        capture("calendar")
        tap("Прогноз по дням")
        ui.onNodeWithText("Остаток к концу дня").assertExists()
        capture("forecast")
        tap("Плановые операции")
        capture("planned")
        tap("Добавить в план")
        capture("editor")
        back()
        back()
        back()
        tap("Семейный бюджет")
        ui.onNodeWithText("Лимиты на месяц").assertExists()
        capture("budget")
        back()
        tap("Финансовые цели")
        capture("goals")
        tap("Отметить взнос")
        capture("saving")
    }

    @Test fun newPlanRequiresExplicitConfirmation() {
        val sample = demo().copy(plans = emptyList())
        val book = androidx.compose.runtime.mutableStateOf(sample)
        val route = androidx.compose.runtime.mutableStateOf("addPlan")
        ui.setContent {
            BalanceTheme("Светлая") {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    book.value.Planning(route.value, { book.value = it }, { route.value = it }, { route.value = "calendar" })
                }
            }
        }
        ui.onAllNodes(hasSetTextAction())[0].performScrollTo().performTextInput("Интернет")
        ui.onAllNodes(hasSetTextAction())[1].performScrollTo().performTextInput("760,75")
        ui.onNodeWithText("Сохранить").performScrollTo().performClick()
        ui.onNodeWithText("Интернет").performScrollTo().performClick()
        ui.runOnIdle {
            assertEquals(1, book.value.plans.size)
            assertEquals(sample.cash, book.value.cash)
        }
        ui.onNodeWithText("Провести").performScrollTo().performClick()
        ui.runOnIdle {
            assertEquals(sample.cash - 76075L, book.value.cash)
            assertEquals(sample.entries.size + 1, book.value.entries.size)
        }
    }

    @Test fun remindersAreOptionalInPersonalMode() {
        val vm = BalanceModel(RuntimeEnvironment.getApplication(), SavedStateHandle())
        val personal = Document("personal", 1, Book())
        ui.setContent { BalanceTheme("Светлая") { Workspace(personal, vm, "Светлая") } }
        ui.onNodeWithContentDescription("Уведомления").performClick()
        ui.onNodeWithText("Включить напоминания").assertExists()
        capture("reminders")
    }

    @Test fun dailyInterestAtLargeFontInDarkMode() {
        val sample = demo()
        var saved: Book? = null
        ui.setContent {
            CompositionLocalProvider(androidx.compose.ui.platform.LocalDensity provides
                androidx.compose.ui.unit.Density(1f, 1.5f)) {
                BalanceTheme("Тёмная") {
                    Column(Modifier.verticalScroll(rememberScrollState())) {
                        sample.InterestMethod(sample.debts.first()) { saved = it }
                    }
                }
            }
        }
        ui.onNodeWithText("По дням").performScrollTo().performClick()
        ui.onNodeWithText("Сохранить метод").performScrollTo().performClick()
        ui.runOnIdle { assertTrue(saved!!.billing(sample.debts.first()).daily) }
        capture("methodDark")
    }

    @Test fun emptyPersonalPlanningAtLargeFontInDarkMode() {
        val vm = BalanceModel(RuntimeEnvironment.getApplication(), SavedStateHandle())
        val personal = Document("personal", 1, Book())
        ui.setContent {
            CompositionLocalProvider(androidx.compose.ui.platform.LocalDensity provides
                androidx.compose.ui.unit.Density(1f, 1.4f)) {
                BalanceTheme("Тёмная") { Workspace(personal, vm, "Тёмная") }
            }
        }
        ui.onNodeWithText("Семья").performClick()
        ui.onNodeWithContentDescription("Настройки семьи").performClick()
        ui.onNodeWithText("Плановые операции").performScrollTo().performClick()
        ui.onNodeWithText("Пока нет планов").assertExists()
        ui.onNodeWithText("Добавить в план").performScrollTo().performClick()
        ui.onNodeWithText("Для плана нужен счёт").assertExists()
        ui.onNodeWithText("Добавить счёт").performScrollTo().assertIsDisplayed()
    }

    @Test fun homeOpensCorrectMonthOfNextPlannedExpense() {
        val vm = BalanceModel(RuntimeEnvironment.getApplication(), SavedStateHandle())
        val sample = demo()
        val date = java.time.LocalDate.now().plusMonths(1)
        val expense = sample.plans.first().copy(title = "Интернет", start = date.toString())
        val doc = Document("demo", 1, sample.copy(plans = listOf(expense)))
        ui.setContent { BalanceTheme("Светлая") { Workspace(doc, vm, "Светлая") } }
        ui.onNodeWithText("Семья").performClick()
        ui.onNodeWithText("Планы").performScrollTo().performClick()
        ui.onNodeWithContentDescription("Следующий месяц").performScrollTo().performClick()
        ui.waitUntil(15000) { ui.onAllNodesWithText("Интернет").fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithText("Интернет").performScrollTo().performClick()
        ui.onNodeWithText("Весь месяц").assertExists()
        ui.onNodeWithText("Интернет").assertExists()
    }

    @Test fun householdInsightsAndReserveScenario() {
        val vm = BalanceModel(RuntimeEnvironment.getApplication(), SavedStateHandle())
        val doc = Document("demo", 1, demo())
        ui.setContent { BalanceTheme("Светлая") { Workspace(doc, vm, "Светлая") } }
        fun tap(text: String) = ui.onNodeWithText(text).performScrollTo().performClick()
        ui.onNodeWithText("Аналитика").performClick()
        tap("История месяцев")
        ui.onNodeWithContentDescription("Предыдущий месяц").performClick()
        ui.onNodeWithText("На конец месяца").assertExists()
        ui.onNodeWithContentDescription("Следующий месяц").performClick()
        tap("Здоровье семьи")
        ui.onNodeWithText("До конца месяца").assertExists()
        capture("health")
        val input = ui.onNode(hasSetTextAction())
        input.performTextInput("290000")
        ui.onNodeWithText("Максимальная нехватка", substring = true).assertExists()
        capture("reserve")
        input.performTextClearance()
        tap("Анализ расходов")
        ui.onNodeWithText("Расходы с учётом возвратов").assertExists()
        capture("spending")
        tap("Транспорт")
        ui.onNodeWithText("Бензин", substring = true).assertExists()
        tap("Спонтанные")
        ui.onNodeWithText("Отмеченные покупки").assertExists()
        capture("impulse")
        tap("Иван")
        ui.onNodeWithText("Крупнейшая покупка").assertExists()
        tap("Лимиты")
        ui.onNodeWithText("Семейные лимиты").assertExists()
        capture("limits")
        tap("Настроить лимиты")
        ui.onNodeWithText("Лимиты на месяц").assertExists()
    }

    @Test fun interactiveTrendsAndProfileSelection() {
        val vm = BalanceModel(RuntimeEnvironment.getApplication(), SavedStateHandle())
        val doc = Document("demo", 1, demo())
        ui.setContent { BalanceTheme("Светлая") { Workspace(doc, vm, "Светлая") } }
        ui.onNodeWithText("Аналитика").performClick()
        ui.onNodeWithText("Доходы, долги и баланс").performScrollTo().performClick()
        ui.onNodeWithText("12 мес.").performScrollTo().performClick()
        ui.onNodeWithTag("trend-1").performScrollTo().performClick().assertIsSelected()
        val previous = java.time.YearMonth.now().minusMonths(1)
        val format = java.time.format.DateTimeFormatter.ofPattern("LLLL yyyy", java.util.Locale.forLanguageTag("ru-RU"))
        ui.onNodeWithText("За " + previous.format(format)).assertExists()
        capture("trend")
        ui.onNodeWithText("3 мес.").performScrollTo().performClick()
        ui.onNodeWithTag("trend-3").assertDoesNotExist()
        ui.onAllNodesWithText("Долги")[0].performScrollTo().performClick()
        ui.onNodeWithText("Остаток долгов").assertExists()
        capture("debtHistory")
        ui.onNodeWithText("Иван").performScrollTo().performClick()
        ui.onNodeWithText("Остаток долгов").assertDoesNotExist()
        ui.onNodeWithText("Вместе").performScrollTo().performClick()
        ui.onNodeWithText("Баланс").performScrollTo().performClick()
        ui.onNodeWithText("Изменение баланса").assertExists()
        capture("balanceTrend")
        ui.onNodeWithText("Прогноз по дням").performScrollTo().performClick()
        ui.onNodeWithText("Остаток к концу дня").assertExists()
    }

    @Test fun emptyHealthAtLargeFont() {
        val vm = BalanceModel(RuntimeEnvironment.getApplication(), SavedStateHandle())
        val doc = Document("personal", 1, Book())
        ui.setContent {
            CompositionLocalProvider(androidx.compose.ui.platform.LocalDensity provides
                androidx.compose.ui.unit.Density(1f, 1.4f)) {
                BalanceTheme("Тёмная") { Workspace(doc, vm, "Тёмная") }
            }
        }
        ui.onNodeWithText("Семья").performClick()
        ui.onNodeWithContentDescription("Настройки семьи").performClick()
        ui.onNodeWithText("Здоровье семьи").performScrollTo().performClick()
        ui.onNodeWithText("Добавить счёт").performScrollTo().assertIsDisplayed()
        ui.onNodeWithText("Анализ расходов").performScrollTo().performClick()
        ui.onNodeWithText("Для сравнения нужны", substring = true).assertExists()
    }

    @Test fun demoTabsAndBackStack() {
        val vm = BalanceModel(RuntimeEnvironment.getApplication(), SavedStateHandle())
        val doc = Document("demo", 1, demo())
        val lock = AppLock(RuntimeEnvironment.getApplication())
        val files = BookFiles()
        ui.setContent {
            CompositionLocalProvider(LocalGate provides (lock to {}), LocalPick provides { action, source ->
                files.source = source
                files.receive(action, android.net.Uri.parse("content://test/book"))
            }) {
                BalanceTheme("Светлая") {
                    val navigation = androidx.compose.runtime.saveable.rememberSaveableStateHolder()
                    if (files.mode != null) TransferScreen(files, doc, vm)
                    else navigation.SaveableStateProvider("workspace") { Workspace(doc, vm, "Светлая") }
                }
            }
        }
        ui.waitUntil(15000) { ui.onAllNodesWithText("Свободно до зарплаты").fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithText("Свободно до зарплаты").assertIsDisplayed()
        capture("home")
        ui.onNodeWithContentDescription("Скрыть суммы").performClick()
        ui.onAllNodesWithText("•••• ₽")[0].assertExists()
        ui.onNodeWithContentDescription("Показать суммы").performClick()
        ui.onNodeWithText("•••• ₽").assertDoesNotExist()
        ui.onAllNodesWithText("Кредиты").filterToOne(hasClickAction()).performClick()
        ui.waitUntil(15000) { ui.onAllNodesWithText("Все договоры · 2").fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithText("Все договоры · 2").performScrollTo().performClick()
        capture("debts")
        ui.onNodeWithText("Автомобиль").performScrollTo().performClick()
        ui.onNodeWithText("Условия договора").performScrollTo().performClick()
        ui.onNodeWithText("Текущая задолженность").assertExists()
        capture("loan")
        ui.onNodeWithText("Калькулятор").performScrollTo().performClick()
        ui.onAllNodes(hasSetTextAction())[0].performTextInput("50000")
        ui.waitUntil(10000) { ui.onAllNodesWithText("Прогноз погашения").fetchSemanticsNodes().isNotEmpty() }
        capture("calculator")
        ui.onNodeWithText("График платежей").performScrollTo().performClick()
        capture("both")
        ui.onNodeWithText("Снизить платёж").performScrollTo().performClick()
        ui.onNodeWithText("Следующий платёж").assertExists()
        ui.onNodeWithContentDescription("Назад").performScrollTo().performClick()
        ui.onNodeWithContentDescription("Назад").performScrollTo().performClick()
        ui.onNodeWithContentDescription("Назад").performScrollTo().performClick()
        ui.onNodeWithText("Покупки").performScrollTo().performClick()
        ui.onNodeWithText("Условия договора").performScrollTo().performClick()
        ui.onNodeWithText("Льготный период").assertExists()
        capture("card")
        ui.onNodeWithText("Проценты до закрытия").performScrollTo()
        ui.onNodeWithText("Внести платёж").performScrollTo()
        capture("cardOptions")
        ui.onNode(hasText("Без льготы") and hasClickAction()).performScrollTo().performClick()
        ui.onNodeWithText("Будущие проценты").assertExists()
        ui.onNodeWithContentDescription("Назад").performScrollTo().performClick()
        ui.onNodeWithContentDescription("Назад").performScrollTo().performClick()
        ui.onNodeWithText("План погашения").performScrollTo().performClick()
        ui.onNodeWithText("Лавина").assertExists()
        capture("plan")
        ui.onAllNodesWithText("Аналитика").filterToOne(hasClickAction()).performClick()
        ui.onNodeWithText("Журнал операций").performScrollTo().performClick()
        capture("expenses")
        ui.onNodeWithContentDescription("Назад").performScrollTo().performClick()
        capture("analytics")
        ui.onNodeWithText("Семья").performClick()
        ui.onNodeWithContentDescription("Настройки семьи").performClick()
        ui.onNodeWithText("Мы вместе").performClick()
        capture("family")
        ui.onNodeWithContentDescription("Назад").performScrollTo().performClick()
        ui.onNodeWithText("Настройки").performScrollTo().performClick()
        capture("settings")
        ui.onNodeWithText("Экспорт и резервная копия").performScrollTo().performClick()
        ui.onNodeWithText("Создать копию").assertIsDisplayed()
        capture("backup")
        ui.onNodeWithText("Создать копию").performClick()
        ui.onAllNodesWithText("Зашифровать").filterToOne(hasClickAction()).assertIsNotEnabled()
        ui.onNodeWithText("Отмена").performScrollTo().performClick()
        ui.onNodeWithText("Восстановить из файла").performScrollTo().performClick()
        ui.runOnIdle { files.preview = Book() }
        ui.onNodeWithText("Заменить книгу").assertExists()
        ui.onNodeWithText("Отмена").performScrollTo().performClick()
        ui.onNodeWithText("Создать копию").assertExists()
        ui.runOnIdle { assertNull(files.preview) }
        ui.onNodeWithContentDescription("Назад").performScrollTo().performClick()
        ui.onNodeWithText("Безопасность").performScrollTo().performClick()
        ui.onNodeWithText("Включить блокировку").assertIsDisplayed()
        capture("security")
        ui.onAllNodesWithText("Кредиты").filterToOne(hasClickAction()).performClick()
        ui.onNodeWithText("Лавина").assertExists()
    }

    @Test fun confirmNewPurchasesOnlyOnce() {
        val today = java.time.LocalDate.now()
        val card = Debt("Карта",100000,0,1200,1000,today.toString(),"Кредитная карта",limit=100000)
        val period = CardCycle(today.withDayOfMonth(1).toString(),today.toString(),today.plusDays(5).toString(),50)
        val purchase = Entry(Kind.EXPENSE,10000,"",today.toString(),"Дом",debtId=card.id)
        val book = Book(debts=listOf(card),cycles=mapOf(card.id to period)).post(purchase)
        val state = androidx.compose.runtime.mutableStateOf(book)
        ui.setContent {
            BalanceTheme("Светлая") {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    state.value.Statements(card,{ state.value = it },{})
                }
            }
        }
        fun tap(name: String) = ui.onNodeWithText(name).performScrollTo().performClick()
        tap("Проверить покупки к выписке")
        tap("Исключить из льготы")
        ui.onNodeWithText("Подтвердить выписку").assertDoesNotExist()
        tap("Вернуть в льготу")
        tap("Подтвердить выписку")
        ui.onNodeWithText("Проверить покупки к выписке").assertDoesNotExist()
        ui.runOnIdle {
            assertEquals(10000L,state.value.statements.single().amount)
            assertEquals(book.entries,state.value.entries)
            assertEquals(book.totalDebt,state.value.totalDebt)
        }
    }
}
