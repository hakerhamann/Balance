package ru.balance

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.Density
import androidx.lifecycle.SavedStateHandle
import java.io.File
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import ru.balance.domain.demo
import ru.balance.storage.Document

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LayoutTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()

    @Test @Config(sdk=[34], qualifiers="ru-rRU-w320dp-h844dp-mdpi") fun compact() = checkLayout(320)
    @Test @Config(sdk=[34], qualifiers="ru-rRU-w390dp-h844dp-mdpi") fun medium() = checkLayout(390)
    @Test @Config(sdk=[34], qualifiers="ru-rRU-w430dp-h844dp-mdpi") fun wide() = checkLayout(430)

    @Test @Config(sdk=[34], qualifiers="ru-rRU-w390dp-h844dp-mdpi")
    fun draftRingFiltersAndRestoration() {
        val app = RuntimeEnvironment.getApplication()
        val vm = BalanceModel(app,SavedStateHandle())
        val gate = AppLock(app)
        val doc = Document("demo",1,demo())
        val restore = androidx.compose.ui.test.junit4.StateRestorationTester(ui)
        restore.setContent {
            CompositionLocalProvider(LocalGate provides (gate to {}), LocalPick provides { _, _ -> }) {
                BalanceTheme("Светлая") { Workspace(doc,vm,"Светлая") }
            }
        }
        ui.waitUntil(15000) { ui.onAllNodesWithText("Расход").fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithText("Расход").performScrollTo().performClick()
        ui.onNodeWithText("Сумма, ₽").performTextReplacement("12,34")
        ui.onAllNodesWithText("Аналитика").filterToOne(hasClickAction()).performClick()
        ui.onNodeWithText("Журнал операций").performScrollTo().performClick()
        ui.onNodeWithContentDescription("Диаграмма по категориям").performScrollTo().performTouchInput {
            click(androidx.compose.ui.geometry.Offset(width * 0.9f,height / 2f))
        }
        ui.onNodeWithText("Все категории").performScrollTo().performClick()
        ui.onNodeWithContentDescription("Поиск и фильтры").performScrollTo().performClick()
        ui.onNodeWithText("Поиск").performScrollTo().performTextReplacement("нет-совпадений")
        ui.onNodeWithText("Нет операций за этот период").assertExists()
        ui.onNodeWithText("Главная").performClick()
        ui.onNodeWithText("12,34").assertExists()
        restore.emulateSavedInstanceStateRestore()
        ui.onNodeWithText("12,34").assertExists()
        ui.onNodeWithText("Сумма, ₽").performTextReplacement("12.34")
        ui.onNodeWithText("Сохранить").performScrollTo().assertIsDisplayed()
        ui.onNodeWithContentDescription("Назад").performScrollTo().performClick()
        ui.onNodeWithText("Выйти").performClick()
        ui.waitUntil(15000) { ui.onAllNodesWithText("Свободно до зарплаты").fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithText("Свободно до зарплаты").assertExists()
    }

    private fun checkLayout(width: Int) {
        val vm = BalanceModel(RuntimeEnvironment.getApplication(), SavedStateHandle())
        val doc = Document("demo",1,demo(java.time.LocalDate.of(2026,12,26)))
        val gate = AppLock(RuntimeEnvironment.getApplication())
        var mode by mutableIntStateOf(0)
        ui.setContent {
            val theme = if (mode < 2) "Светлая" else "Тёмная"
            key(mode) {
                CompositionLocalProvider(LocalGate provides (gate to {}), LocalPick provides { _, _ -> },
                    LocalDensity provides Density(1f, if (mode % 2 == 0) 1f else 1.4f)) {
                    BalanceTheme(theme) { Workspace(doc,vm,theme) }
                }
            }
        }
        fun tap(name: String) = ui.onNodeWithText(name).performScrollTo().performClick()
        fun back() = ui.onNodeWithContentDescription("Назад").performScrollTo().performClick()
        fun shot(name: String) {
            ui.waitForIdle()
            val out = File("build/layouts/$width-$mode/$name.png")
            out.parentFile?.mkdirs()
            val bmp = ui.runOnIdle {
                val v = ui.activity.window.decorView
                check(v.width == width)
                Bitmap.createBitmap(v.width,v.height,Bitmap.Config.ARGB_8888).also { v.draw(Canvas(it)) }
            }
            out.outputStream().use { check(bmp.compress(Bitmap.CompressFormat.PNG,100,it)) }
            bmp.recycle()
        }
        repeat(4) { n ->
            ui.runOnIdle { mode = n }
            ui.waitUntil(15000) { ui.onAllNodesWithText("Свободно до зарплаты").fetchSemanticsNodes().isNotEmpty() }
            ui.onNodeWithText("Свободно до зарплаты").assertExists()
            shot("home")
            ui.onAllNodesWithText("Кредиты").filterToOne(hasClickAction()).performClick()
            ui.waitUntil(15000) { ui.onAllNodesWithText("Все договоры · 2").fetchSemanticsNodes().isNotEmpty() }
            tap("Все договоры · 2")
            shot("debts")
            tap("Автомобиль")
            shot("loan")
            back()
            tap("Покупки")
            shot("card")
            back()
            tap("План погашения")
            shot("plan")
            ui.onAllNodesWithText("Аналитика").filterToOne(hasClickAction()).performClick()
            ui.onNodeWithText("Журнал операций").performScrollTo().performClick()
            shot("expenses")
            back()
            shot("analytics")
            ui.onNodeWithText("Семья").performClick()
            ui.onNodeWithContentDescription("Настройки семьи").performClick()
            shot("more")
            tap("Мы вместе")
            shot("family")
            back()
            tap("Настройки")
            shot("settings")
        }
    }
}
