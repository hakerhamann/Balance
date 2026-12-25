package ru.balance

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import ru.balance.domain.Book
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
import ru.balance.domain.demo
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

    @Test fun demoTabsAndBackStack() {
        val vm = BalanceModel(RuntimeEnvironment.getApplication(), SavedStateHandle())
        val doc = Document("demo", 1, demo())
        ui.setContent { BalanceTheme("Светлая") { Workspace(doc, vm, "Светлая") } }
        ui.onNodeWithText("Общий баланс").assertIsDisplayed()
        capture("home")
        ui.onNodeWithText("Долги").performClick()
        capture("debts")
        ui.onNodeWithText("Автомобиль").performClick()
        ui.onNodeWithText("Текущая задолженность").assertExists()
        capture("loan")
        ui.onNodeWithContentDescription("Назад").performClick()
        ui.onNodeWithText("План погашения").performScrollTo().performClick()
        ui.onNodeWithText("Лавина").assertExists()
        capture("plan")
        ui.onNodeWithText("Расходы").performClick()
        capture("expenses")
        ui.onNodeWithText("Аналитика").performClick()
        capture("analytics")
        ui.onNodeWithText("Ещё").performClick()
        ui.onNodeWithText("Мы вместе").performClick()
        capture("family")
        ui.onNodeWithContentDescription("Назад").performClick()
        ui.onNodeWithText("Настройки").performScrollTo().performClick()
        capture("settings")
        ui.onNodeWithText("Долги").performClick()
        ui.onNodeWithText("Лавина").assertExists()
    }
}
