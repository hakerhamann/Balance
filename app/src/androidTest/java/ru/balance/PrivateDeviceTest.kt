package ru.balance

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import ru.balance.domain.Account

/** Только для одноразового эмулятора и локального стенда с синтетическими данными. */
class PrivateDeviceTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()

    @Test fun gateAndRevocation() {
        assumeTrue(BuildConfig.DEVICE_LOGIN && BuildConfig.APPLICATION_ID == "ru.balance.lab132" &&
            BuildConfig.SUPABASE_URL == "https://127.0.0.1:48632")
        val cloud = (ui.activity.application as BalanceApp).cloud
        fun gate() {
            ui.waitUntil(90000) { ui.onAllNodesWithText("Жена").fetchSemanticsNodes().isNotEmpty() }
            listOf("Открыть демо","Свободно до зарплаты","Настройки","Семья","Вход","Создать семью")
                .forEach { ui.onNodeWithText(it).assertDoesNotExist() }
        }
        gate()
        ui.activityRule.scenario.recreate()
        gate()
        ui.waitUntil(90000) { ui.onAllNodes(hasText("Жена") and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithText("Жена").performClick()
        ui.waitUntil(90000) { cloud.document.value != null }
        val doc = checkNotNull(cloud.document.value)
        check(doc.book.members == listOf("Муж","Жена") && cloud.slot == 2)
        runBlocking {
            cloud.save(doc,doc.book.copy(accounts=listOf(Account("Проба",12345))))
            check(cloud.flush(doc.space))
        }
        ui.activityRule.scenario.recreate()
        ui.waitUntil(90000) { ui.onAllNodesWithText("Свободно до зарплаты").fetchSemanticsNodes().isNotEmpty() }
        check(cloud.document.value?.book?.accounts?.single()?.opening == 12345L)
        runBlocking { cloud.changeTheme("Тёмная"); cloud.flush(doc.space) }
        // Стенд отзывает телефон после сохранения темы.
        ui.waitUntil(90000) { !cloud.signedIn.value && cloud.document.value == null }
        gate()
        ui.activityRule.scenario.recreate()
        gate()
        check(!cloud.signedIn.value)
    }
}
