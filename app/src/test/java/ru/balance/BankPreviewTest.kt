package ru.balance

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.Density
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import ru.balance.domain.*

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34],qualifiers="ru-rRU-w320dp-h844dp-mdpi")
class BankPreviewTest {
    @get:Rule val ui=createAndroidComposeRule<ComponentActivity>()

    @Test fun correctSingleProduct() {
        val x=BankParser.parse(listOf(Page("СберКарта;Основной долг 1250;На дату 10.02.2025")),"test").single()
        val book=Book(members=listOf("Муж","Жена"))
        var item by mutableStateOf(ReviewItem(Proposal(x.data,"")))
        ui.setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f,1.5f)) {
                BalanceTheme("Тёмная") {
                    Column(Modifier.verticalScroll(rememberScrollState())) {
                        ReviewCard(book,item) { item=it }
                    }
                }
            }
        }
        fun tap(label:String)=ui.onNodeWithText(label).performScrollTo().performClick()
        tap("Жена")
        tap("Все поля и исправления")
        ui.onNodeWithText("1250").performScrollTo().performTextReplacement("1350")
        ui.runOnIdle {
            check(item.proposal.data.principal==135000L && item.proposal.owner=="Жена")
            check(book.debts.isEmpty())
        }
        tap("Свернуть")
        ui.onNodeWithText("Все поля и исправления").assertExists()
        ui.onNodeWithText("Исключить из пакета").assertDoesNotExist()
    }
}
