package ru.balance

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.Rule
import org.junit.Test

class NavigationTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()

    private fun demo() {
        ui.waitUntil(15000) { ui.onAllNodesWithText("Открыть демо").fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithText("Открыть демо").performScrollTo().performClick()
        ui.waitUntil(15000) { ui.onAllNodesWithText("Общий баланс").fetchSemanticsNodes().isNotEmpty() }
    }

    @Test fun tabsAndNestedRoutes() {
        demo()
        ui.onNodeWithText("Долги").performClick()
        ui.onNodeWithText("План погашения").performScrollTo().performClick()
        ui.onNodeWithText("Лавина").assertExists()
        ui.onNodeWithText("Ещё").performClick()
        ui.onNodeWithText("Мы вместе").performScrollTo().performClick()
        ui.onNodeWithText("Анна").assertExists()
        ui.onNodeWithText("Долги").performClick()
        ui.onNodeWithText("Лавина").assertExists()
        ui.onNodeWithContentDescription("Назад").performScrollTo().performClick()
        ui.onNodeWithText("Общая задолженность").assertExists()
    }

    @Test fun cardTariffAndRatePreview() {
        demo()
        fun tap(name: String) = ui.onNodeWithText(name).performScrollTo().performClick()
        fun back() = ui.onNodeWithContentDescription("Назад").performScrollTo().performClick()
        ui.onNodeWithText("Долги").performClick()
        tap("Покупки")
        tap("Тариф и порядок погашения")
        tap("Снятия")
        ui.onNodeWithText("Доля суммы, %").performScrollTo().performTextReplacement("2,9")
        ui.onNodeWithText("Плюс фиксированная сумма, ₽").performScrollTo().performTextReplacement("290")
        ui.onNodeWithText(ru.balance.domain.money(58000)).assertExists()
        back()
        ui.onNodeWithText("Выйти").performClick()
        tap("История ставок")
        tap("Добавить ставку")
        ui.onNodeWithText("Сохранить ставку").performScrollTo().assertIsDisplayed()
    }

    @Test fun invalidExpenseIsNotSaved() {
        demo()
        ui.onNodeWithText("＋  Добавить операцию").performScrollTo().performClick()
        ui.onNodeWithText("Сохранить").performScrollTo().performClick()
        ui.onNodeWithText("Введите сумму с точностью до копеек").assertExists()
    }
}
