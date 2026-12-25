package ru.balance

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.Rule
import org.junit.Test

class NavigationTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()

    private fun demo() {
        ui.onNodeWithText("Открыть демо").performScrollTo().performClick()
        ui.waitUntil(15000) { ui.onAllNodesWithText("Общий баланс").fetchSemanticsNodes().isNotEmpty() }
    }

    @Test fun tabsAndNestedRoutes() {
        demo()
        ui.onNodeWithText("Долги").performClick()
        ui.onNodeWithText("План погашения").performClick()
        ui.onNodeWithText("Лавина").assertExists()
        ui.onNodeWithText("Ещё").performClick()
        ui.onNodeWithText("Мы вместе").performClick()
        ui.onNodeWithText("Анна").assertExists()
        ui.onNodeWithText("Долги").performClick()
        ui.onNodeWithText("Лавина").assertExists()
        ui.onNodeWithContentDescription("Назад").performClick()
        ui.onNodeWithText("Общая задолженность").assertExists()
    }

    @Test fun invalidExpenseIsNotSaved() {
        demo()
        ui.onNodeWithText("＋  Добавить операцию").performScrollTo().performClick()
        ui.onNodeWithText("Сохранить").performScrollTo().performClick()
        ui.onNodeWithText("Введите сумму с точностью до копеек").assertExists()
    }
}
