package ru.balance

import android.content.Intent
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.Assume.assumeTrue

class BankFlowTest {
    @get:Rule val ui=createAndroidComposeRule<MainActivity>()

    @Test fun sharePreviewRotateApplyUndo() {
        assumeTrue(BuildConfig.APPLICATION_ID=="ru.balance.lab14" && !BuildConfig.DEVICE_LOGIN)
        val app=ui.activity.application as BalanceApp
        fun wait(label: String) = ui.waitUntil(90000) {
            ui.onAllNodesWithText(label,substring=true).fetchSemanticsNodes().isNotEmpty()
        }
        fun tap(label: String) {
            wait(label)
            ui.onNodeWithText(label).performScrollTo().performClick()
        }
        val original=runBlocking { app.local.open("personal") }
        val input=Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT,
            "Сбербанк Потребительский кредит;Номер договора TESTFLOW1234;Основной долг 12500;На дату 10.02.2025;Ставка 12%")
        ui.runOnIdle { ViewModelProvider(ui.activity)[BalanceModel::class.java].imports.receive(input) }
        ui.onNodeWithText("Подтвердить импорт",substring=true).assertDoesNotExist()
        tap("Открыть локально")
        tap("Сбербанк")
        tap("Распознать продукт")
        wait("Подтвердить импорт")
        ui.activityRule.scenario.recreate()
        wait("Подтвердить импорт")
        check(runBlocking { app.local.open("personal") }==original)
        tap("Подтвердить импорт")
        wait("Создано · 1")
        check(runBlocking { app.local.open("personal") }.book.totalDebt==original.book.totalDebt+1250000L)
        tap("Отменить последнее применение")
        wait("Импорт отменён")
        check(runBlocking { app.local.open("personal") }.book==original.book)
    }
}
