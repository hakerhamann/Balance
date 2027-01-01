package ru.balance

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import java.io.ByteArrayOutputStream
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import ru.balance.domain.*
import ru.balance.storage.Backup

class DemoPersistenceTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()

    @Test fun demoThroughRecreationAndBackup() {
        val app = ui.activity.application as BalanceApp
        assumeTrue(app.packageName == "ru.balance.dev")
        ui.waitUntil(20000) { ui.onAllNodesWithText("Открыть демо").fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithText("Открыть демо").performScrollTo().performClick()
        ui.waitUntil(20000) { ui.onAllNodesWithText("Свободно до зарплаты").fetchSemanticsNodes().isNotEmpty() }
        val original = runBlocking { app.local.open("demo") }
        ui.onNodeWithText("Расход").performScrollTo().performClick()
        ui.onNodeWithText("Сумма, ₽").performScrollTo().performTextReplacement("1,11")
        ui.onNodeWithText("Сохранить").performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
        ui.waitUntil(20000) { runBlocking { app.local.open("demo").revision > original.revision } }
        ui.activityRule.scenario.recreate()
        ui.waitUntil(20000) { ui.onAllNodesWithText("Свободно до зарплаты").fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithText(money(original.book.cash - 111L)).assertExists()
        val key = UUID.randomUUID().toString().toCharArray()
        val bytes = ByteArrayOutputStream()
        Backup.encrypt("demo", original.book, key, bytes)
        val restored = Backup.decrypt("demo", key, bytes.toByteArray().inputStream())
        runBlocking {
            val current = app.local.open("demo")
            assertEquals(original.book.cash - 111L, current.book.cash)
            assertTrue(runCatching { app.local.restore(original, restored) }.isFailure)
            assertEquals(current, app.local.open("demo"))
            val result = app.local.restore(current, restored)
            assertEquals(original.book, result.book)
            assertEquals(current.book, app.local.previousBook("demo"))
            assertEquals(result, app.local.open("demo"))
        }
    }
}
