package ru.balance

import androidx.activity.ComponentActivity
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.Density
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34], qualifiers="ru-rRU-w320dp-h844dp-mdpi")
class PrivateGateTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()

    @Test fun offlineAndRetry() {
        var loading by mutableStateOf(false)
        var restoring by mutableStateOf(false)
        val clicks = mutableListOf<String?>()
        val restore = StateRestorationTester(ui)
        restore.setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f, 1.5f)) {
                BalanceTheme(if (restoring) "Тёмная" else "Светлая") {
                    RoleSelection(loading, restoring, "Нет сети") { clicks.add(it); loading = true }
                }
            }
        }
        restore.emulateSavedInstanceStateRestore()
        listOf("Баланс","Выберите, кто вы","Нет сети").forEach { ui.onNodeWithText(it).assertIsDisplayed() }
        ui.onAllNodes(hasClickAction()).assertCountEquals(2)
        ui.onNodeWithText("Жена").performClick()
        ui.onNodeWithText("Муж").assertIsNotEnabled()
        ui.onNodeWithText("Жена").assertIsNotEnabled()
        ui.runOnIdle { restoring = true; loading = false }
        restore.emulateSavedInstanceStateRestore()
        ui.onNodeWithText("Муж").assertIsNotEnabled()
        ui.onNodeWithText("Повторить подключение").performScrollTo().performClick()
        ui.runOnIdle { assertEquals(listOf("wife",null), clicks) }
    }
}
