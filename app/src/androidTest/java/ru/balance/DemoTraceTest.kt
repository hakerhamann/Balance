package ru.balance

import android.graphics.Bitmap
import android.os.SystemClock
import android.os.Trace
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.SavedStateHandle
import java.io.File
import java.time.LocalDate
import org.junit.Rule
import org.junit.Test
import ru.balance.domain.demo
import ru.balance.storage.Document

/** Только синтетическая книга. Изображения остаются в приватном каталоге DEV. */
class DemoTraceTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()

    @Test fun demoFrames() {
        org.junit.Assume.assumeTrue(ui.activity.packageName == "ru.balance.dev")
        val app = ui.activity.application
        val vm = ui.runOnIdle { BalanceModel(app,SavedStateHandle()) }
        val doc = Document("demo",1,demo(LocalDate.of(2026,12,26)))
        val gate = AppLock(app)
        ui.setContent {
            CompositionLocalProvider(LocalGate provides (gate to {}), LocalPick provides { _, _ -> }) {
                BalanceTheme("Светлая") { Workspace(doc,vm,"Светлая") }
            }
        }
        val dir = File(app.filesDir,"trace").apply { mkdirs() }
        val times = File(dir,"results.txt")
        times.writeText(app.resources.displayMetrics.toString())
        fun shot(name: String) {
            val bitmap = ui.onRoot().captureToImage().asAndroidBitmap()
            File(dir,"$name.png").outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG,100,it)) }
        }
        fun trace(name: String, action: () -> Unit) {
            ui.waitForIdle()
            Trace.beginSection(name)
            val start = SystemClock.elapsedRealtime()
            try {
                action()
                ui.waitForIdle()
                times.appendText("\n$name " + (SystemClock.elapsedRealtime() - start))
            } finally { Trace.endSection() }
        }
        fun tab(name: String) = ui.onNodeWithText(name).performClick()
        fun tap(name: String) = ui.onNodeWithText(name).performScrollTo().performClick()
        fun back() = ui.onNodeWithContentDescription("Назад").performScrollTo().performClick()
        shot("home")
        repeat(3) { n ->
            trace("debts") { tab("Кредиты") }
            if (n==0) {
                ui.waitUntil(20000) { ui.onAllNodesWithText("Все договоры · 2").fetchSemanticsNodes().isNotEmpty() }
                tap("Все договоры · 2")
            }
            if (n == 0) shot("debts")
            tap("Покупки")
            tap("Условия договора")
            if (n == 0) shot("card")
            trace("scroll") { ui.onNodeWithText("История ставок").performScrollTo() }
            back()
            back()
            if (n < 2) tab("Главная")
        }
        tap("Автомобиль")
        shot("loan")
        back()
        tap("План погашения")
        shot("plan")
        tab("Аналитика")
        tap("Журнал операций")
        shot("expenses")
        back()
        shot("analytics")
        tab("Семья")
        ui.onNodeWithContentDescription("Настройки семьи").performClick()
        shot("more")
        tap("Мы вместе")
        shot("family")
        back()
        tap("Настройки")
        shot("settings")
    }
}
