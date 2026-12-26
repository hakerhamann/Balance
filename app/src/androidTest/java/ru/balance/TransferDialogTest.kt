package ru.balance

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.SavedStateHandle
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import ru.balance.domain.Book
import ru.balance.domain.demo
import ru.balance.storage.Document

class TransferDialogTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()

    @Test fun backupActionsKeepTheirSourceAndRequireConfirmation() {
        val files = BookFiles()
        val vm = BalanceModel(ui.activity.application, SavedStateHandle())
        val doc = Document("demo", 7, demo())
        ui.setContent {
            BalanceTheme("Светлая") {
                CompositionLocalProvider(LocalPick provides { action, source ->
                    files.source = source
                    files.receive(action, android.net.Uri.parse("content://test/book"))
                }) {
                    if (files.mode == null) Column { ExportOptions(doc) }
                    else TransferScreen(files, doc, vm)
                }
            }
        }
        ui.onNodeWithText("Создать копию").performClick()
        ui.onAllNodesWithText("Зашифровать").filterToOne(hasClickAction()).assertIsNotEnabled()
        ui.onNodeWithText("Отмена").performClick()
        ui.runOnIdle { assertNull(files.source) }
        ui.onNodeWithText("Восстановить из файла").performClick()
        ui.runOnIdle {
            assertEquals(doc, files.source)
            assertEquals(Transfer.OPEN, files.mode)
            files.preview = Book()
        }
        ui.onNodeWithText("Заменить книгу").assertExists()
        ui.onNodeWithText("Отмена").performClick()
        ui.runOnIdle { assertNull(files.preview) }
        ui.onNodeWithText("Создать копию").assertExists()
    }
}
