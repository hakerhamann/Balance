package ru.balance

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.runtime.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Scaffold
import androidx.compose.ui.unit.Density
import androidx.compose.ui.platform.LocalDensity
import java.time.LocalDate
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import ru.balance.domain.*
import org.junit.Assert.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.junit4.StateRestorationTester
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
@Config(sdk = [34], qualifiers = "ru-rRU-w390dp-h805dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AdvisorLayoutTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()

    private fun capture(name: String) {
        val bitmap = ui.runOnIdle {
            val view = ui.activity.window.decorView
            Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888).also { view.draw(Canvas(it)) }
        }
        val out = File("build/advisor/$folder/$name.png")
        out.parentFile!!.mkdirs()
        out.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
    }

    private var folder="light"

    @Test fun draftAndSystemBack() {
        val restore=StateRestorationTester(ui)
        val debt=Debt("Договор",100000,100000,1000,10000,LocalDate.now().plusMonths(1).toString())
        val doc=Document("demo",1,Book(debts=listOf(debt)))
        restore.setContent { BalanceTheme("Светлая") { AdvisorScreen(doc,"","Демо",1,{},{}) { _,_-> } } }
        ui.onNode(hasSetTextAction()).performScrollTo().performClick().performTextReplacement("123")
        ui.onNode(hasSetTextAction()).performImeAction()
        restore.emulateSavedInstanceStateRestore()
        ui.onNode(hasSetTextAction()).assertTextContains("123")
        ui.onNodeWithText("План").performScrollTo().performClick()
        ui.runOnIdle { ui.activity.onBackPressedDispatcher.onBackPressed() }
        ui.onNodeWithText("Рассчитать").assertExists()
        ui.onNode(hasSetTextAction()).assertTextContains("123")
    }

    @Test fun allScreens()=journey()
    @Test @Config(sdk=[34],qualifiers="ru-rRU-w360dp-h800dp-mdpi")
    fun narrow() { folder="dark"; journey() }
    @Test @Config(sdk=[34],qualifiers="ru-rRU-w412dp-h915dp-mdpi")
    fun tall() { folder="tall"; journey() }

    private fun journey() {
        val today=LocalDate.now()
        val due=today.plusDays(15).toString()
        val loan=Debt("Север",39000000,28000000,1690,1250000,due,bank="Север",owner="Жена",id="loan")
        val card=Debt("Озеро",15000000,1850000,2990,90000,due,"Кредитная карта","Озеро","Муж",15000000,
            today.plusDays(9).toString(),1500000,"card",graceSince=today.toString())
        val small=Debt("Река",2000000,1650000,2490,200000,due,bank="Река",owner="Муж",id="small")
        var doc by mutableStateOf(Document("demo",1,Book(listOf(Account("Семейный счёт",20000000)),
            listOf(loan,card,small),members=listOf("Муж","Жена"))))
        ui.setContent {
            val dark=folder=="dark"
            CompositionLocalProvider(LocalDensity provides Density(1f,if(dark) 1.4f else 1f)) {
                BalanceTheme(if(dark) "Тёмная" else "Светлая") {
                    Scaffold(bottomBar={BalanceBar(1) {}}) { pad ->
                        Box(Modifier.padding(pad)) {
                            AdvisorScreen(doc,"","Демо · без синхронизации",1,{},{}) { book,done ->
                                doc=doc.copy(revision=doc.revision+1,book=book)
                                done()
                            }
                        }
                    }
                }
            }
        }
        fun waitText(label:String) {
            ui.waitUntil(15000) { ui.onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty() }
        }
        fun tap(label:String) {
            waitText(label)
            ui.onAllNodesWithText(label)[0].performScrollTo().performClick()
        }
        fun back()=ui.onNodeWithContentDescription("Назад").performScrollTo().performClick()
        fun shot(n:String) {
            ui.waitForIdle()
            ui.onNodeWithContentDescription("Назад").performScrollTo()
            ui.waitForIdle()
            capture(n)
        }
        tap("50 000 ₽")
        shot("01")
        tap("Рассчитать")
        waitText("К выполнению")
        shot("02")
        tap("Изменить суммы")
        waitText("Применить")
        shot("03")
        tap("Применить")
        tap("Север")
        waitText("График платежей")
        shot("04")
        back()
        tap("Озеро")
        waitText("Как зачтётся взнос")
        shot("05")
        tap("Уточнить условия")
        shot("06")
        tap("Уточнить позже")
        back()
        tap("Сравнить стратегии")
        ui.waitUntil(15000) { ui.onAllNodesWithText("Расчёт…").fetchSemanticsNodes().isEmpty() }
        shot("08")
        tap("Выбрать стратегию")
        tap("К выполнению")
        tap("Сохранить план на "+today.ruDay())
        assertEquals(1,doc.book.savedPlans.size)
        assertTrue(doc.book.entries.isEmpty())
        tap("Отметить внесённым")
        shot("11")
        tap("Записать платёж")
        waitText("✓  Платёж записан")
        shot("12")
        assertEquals(1,doc.book.entries.size)
        back()
        back()
        tap("План")
        waitText("По месяцам")
        shot("07")
        tap("Расчёт от цели")
        ui.onAllNodes(hasSetTextAction())[0].performTextReplacement("3000")
        waitText("Показать план")
        shot("09")
        back()
        tap("По месяцам")
        waitText("Ежемесячно сверх графика")
        shot("10")
    }
}
