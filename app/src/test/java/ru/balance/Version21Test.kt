package ru.balance

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.inspector.WindowInspector
import androidx.activity.ComponentActivity
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.Density
import androidx.lifecycle.SavedStateHandle
import java.io.File
import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import ru.balance.domain.*
import ru.balance.storage.BookRepository
import ru.balance.storage.Document

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34],qualifiers="ru-rRU-w390dp-h805dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class Version21Test {
    @get:Rule val ui=createAndroidComposeRule<ComponentActivity>()
    private val today=LocalDate.now()
    private val wallet=Account("Север",9_500_000,"Дебетовая карта")
    private val loan=Debt("Автокредит",95000000,45000000,1290,1150000,today.toString(),bank="Север",owner="Иван")
    private val card=Debt("Карта",7000000,1500000,2400,80000,today.plusDays(3).toString(),
        "Кредитная карта","Озеро","Анна",7000000,today.plusDays(12).toString(),1400000,graceSince=today.toString())
    private val income=Planned("Аванс",Kind.INCOME,3500000,wallet.id,"Доход",today.plusDays(18).toString())
    private val seed=Book(accounts=listOf(wallet),debts=listOf(loan,card),members=listOf("Иван","Анна"),
        plans=listOf(income,income.copy(id="rent",kind=Kind.EXPENSE,title="Связь",amount=95000,start=today.toString())),
        entries=listOf("Продукты","Транспорт","Дом","Отдых").mapIndexed { i,name ->
            Entry(Kind.EXPENSE,550000L/(i+1),wallet.id,today.toString(),name,if(i%2==0) "Иван" else "Анна",spontaneous=i==2)
        })
    private var doc=Document("personal",1,seed)
    private var reject=false
    private val repo=object:BookRepository {
        override suspend fun open(space:String)=doc
        override suspend fun save(previous:Document,next:Book):Document {
            check(!reject && previous==doc)
            doc=previous.copy(revision=previous.revision+1,book=next.checked())
            return doc
        }
    }
    private lateinit var model:BalanceModel
    private fun start(theme:String="Светлая",font:Float=1f):StateRestorationTester {
        val restore=StateRestorationTester(ui)
        model=BalanceModel(RuntimeEnvironment.getApplication(),SavedStateHandle(mapOf("space" to "personal")),repo)
        restore.setContent {
            val state by model.state.collectAsState()
            CompositionLocalProvider(LocalDensity provides Density(1f,font)) {
                BalanceTheme(theme) { state.doc?.let { Workspace(it,model,theme) } }
            }
        }
        waitFor("Свободно до зарплаты")
        return restore
    }
    private fun waitFor(label:String) {
        ui.waitUntil(20000) { ui.onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty() }
    }
    private fun tap(label:String) {
        waitFor(label)
        ui.onAllNodesWithText(label)[0].performScrollTo().performClick()
    }
    private fun tab(label:String)=ui.onAllNodesWithText(label).filterToOne(hasClickAction()).performClick()
    private fun back()=ui.runOnIdle { ui.activity.onBackPressedDispatcher.onBackPressed() }
    private fun shot(folder:String,id:String) {
        ui.waitForIdle()
        val bmp=ui.runOnIdle {
            val view=ui.activity.window.decorView
            Bitmap.createBitmap(view.width,view.height,Bitmap.Config.ARGB_8888).also {
                val canvas=Canvas(it)
                view.draw(canvas)
                if(id=="02") WindowInspector.getGlobalWindowViews().filter { root-> root!==view }.forEach { root ->
                    root.draw(canvas)
                }
            }
        }
        val file=File("build/v21/$folder/$id.png")
        file.parentFile!!.mkdirs()
        file.outputStream().use { check(bmp.compress(Bitmap.CompressFormat.PNG,100,it)) }
        bmp.recycle()
    }
    @Test fun screens()=journey("light","Светлая",1f)
    @Test @Config(sdk=[34],qualifiers="ru-rRU-w360dp-h760dp-mdpi")
    fun narrow()=journey("dark","Тёмная",1.3f)
    @Test @Config(sdk=[34],qualifiers="ru-rRU-w412dp-h850dp-mdpi")
    fun large()=journey("system","Системная",2f)
    private fun journey(folder:String,theme:String,font:Float) {
        start(theme,font)
        fun capture(id:String)=shot(folder,id)
        capture("01")
        ui.onNodeWithContentDescription("Добавить").performClick()
        waitFor("Досрочное погашение")
        capture("02")
        ui.onAllNodesWithText("Расход").filterToOne(hasAnyAncestor(isDialog())).performClick()
        waitFor("Сумма, ₽")
        ui.onNode(hasSetTextAction()).performTextReplacement("123,45")
        capture("03")
        tap("Сохранить")
        waitFor("Свободно до зарплаты")
        assertEquals(12345L,doc.book.entries.last().amount)
        assertEquals(2L,doc.revision)
        tap("Свободно до зарплаты")
        waitFor("Как изменится остаток")
        capture("09")
        tab("Кредиты")
        waitFor("Все договоры · 2")
        capture("04")
        tap("Север")
        capture("05")
        back()
        tap("Календарь")
        waitFor("Осталось внести")
        capture("06")
        tap("Досрочно")
        tap("10 000 ₽")
        ui.onNodeWithContentDescription("Назад").performScrollTo()
        capture("07")
        tap("Рассчитать")
        waitFor("Перейти к погашению")
        capture("08")
        tap("Почему так?")
        waitFor("Комиссии")
        tap("Перейти к погашению")
        tap("Сохранить план на "+today.ruDay())
        ui.waitForIdle()
        assertEquals(1,doc.book.savedPlans.size)
        assertTrue(doc.book.active.none { it.kind==Kind.PAYMENT })
        tab("Аналитика")
        capture("10")
        ui.onNodeWithContentDescription("Расходы по категориям").performScrollTo().performTouchInput {
            click(androidx.compose.ui.geometry.Offset(width*.8f,height*.3f))
        }
        waitFor("История операций")
        tap("Продукты")
        waitFor("Отменить операцию")
        ui.onNodeWithText("Закрыть").performClick()
        tab("Семья")
        waitFor("Сегодня")
        capture("11")
        tap("Планы")
        waitFor("Регулярные расходы")
        capture("12")
        tap("Добавить в план")
        ui.onNodeWithText("Название").performScrollTo().performTextReplacement("Сеть")
        ui.onNodeWithText("Сумма, ₽").performScrollTo().performTextReplacement("150")
        tap("Сохранить")
        waitFor("Сеть")
        tap("Финансовый прогноз")
        waitFor("Как изменится остаток")
        ui.onNodeWithText("Сеть",substring=true).assertExists()
    }

    @Test fun partialAndUndo() {
        start()
        tab("Кредиты")
        tap("Календарь")
        tap("Отметить оплату")
        ui.onNodeWithText("Сумма, ₽").performScrollTo().performTextReplacement("1200")
        tap("Подтвердить оплату")
        waitFor("Оплачено")
        ui.onNodeWithText("частично",substring=true).assertExists()
        val payment=doc.book.entries.last()
        assertEquals(120000L,payment.amount)
        tap("Оплачено")
        ui.onNodeWithText("Отменить операцию").performClick()
        ui.waitForIdle()
        assertTrue(doc.book.entries.last().cancelled)
        assertEquals(seed.cash,doc.book.cash)
        assertEquals(seed.totalDebt,doc.book.totalDebt)
    }

    @Test fun restorePrivacyAndRetry() {
        val restore=start()
        ui.onNodeWithContentDescription("Скрыть суммы").performClick()
        restore.emulateSavedInstanceStateRestore()
        waitFor("Свободно до зарплаты")
        ui.onNodeWithText(money(seed.cash)).assertDoesNotExist()
        ui.onNodeWithContentDescription("Показать суммы").performClick()
        tap("Расход")
        ui.onNode(hasSetTextAction()).performTextReplacement("9,01")
        reject=true
        tap("Сохранить")
        assertEquals(1L,doc.revision)
        ui.onNode(hasSetTextAction()).assertTextContains("9,01")
        reject=false
        ui.onNodeWithText("Сохранить").performTouchInput { doubleClick() }
        waitFor("Свободно до зарплаты")
        assertEquals(2L,doc.revision)
    }

    @Test fun noAccounts() {
        doc=doc.copy(book=Book())
        start()
        tap("Расход")
        ui.onNodeWithText("Добавьте действующий счёт").assertExists()
        back()
        waitFor("Настроить пространство")
    }

    @Test fun removedContractCannotBecomeAnUnrelatedPayment() {
        start()
        tab("Кредиты")
        tap("Север")
        tap("Внести платёж")
        ui.runOnIdle { model.save(doc,doc.book.copy(debts=listOf(card))) }
        waitFor("Договор больше недоступен")
        ui.onNodeWithText("Сохранить").assertDoesNotExist()
    }
}
