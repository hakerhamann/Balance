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
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import ru.balance.domain.*
import java.time.LocalDate

/** Каждый тест работает с отдельной демонстрационной книгой в памяти. */
class DailyUseTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()
    private var book by mutableStateOf(demo())
    private var page by mutableStateOf("home")
    private var generation by mutableIntStateOf(0)

    private fun start(dark: Boolean = false) {
        ui.setContent {
            BalanceTheme(if (dark) "Тёмная" else "Светлая") {
                val density = LocalDensity.current
                CompositionLocalProvider(LocalDensity provides Density(density.density, if (dark) 1.4f else 1f)) {
                    key(page, generation) {
                        Column(Modifier.verticalScroll(rememberScrollState())) {
                            Finance(page, book, { book = it }, { page = it }, { page = "home" })
                        }
                    }
                }
            }
        }
    }

    private fun open(path: String) {
        ui.runOnIdle { page = path; generation++ }
        ui.waitForIdle()
    }
    private fun tap(text: String) = ui.onNodeWithText(text).performScrollTo().performClick()
    private fun fill(name: String, value: String) =
        ui.onNodeWithText(name).performScrollTo().performTextReplacement(value)
    private fun save() {
        tap("Сохранить")
        ui.waitForIdle()
        assertEquals("home", page)
    }

    @Test fun accountsIncomeTransferExpenseAndGoal() {
        start()
        val cash = book.cash
        open("account")
        fill("Название", "Тестовый")
        fill("Начальный остаток, ₽", "100")
        save()
        assertEquals(cash + 10000, book.cash)
        open("entry")
        tap("Доход")
        fill("Сумма, ₽", "150.12")
        save()
        open("entry")
        tap("Перевод")
        fill("Сумма, ₽", "50")
        save()
        assertEquals(cash + 25012, book.cash)
        open("entry")
        fill("Сумма, ₽", "12,34")
        save()
        assertEquals(cash + 23778, book.cash)
        open("expenses")
        tap("−" + money(1234))
        ui.onNodeWithText("Отменить операцию").performClick()
        ui.waitForIdle()
        assertEquals(cash + 25012, book.cash)
        open("goal")
        fill("Название", "Поездка")
        fill("Нужно, ₽", "25000")
        save()
        assertEquals("Поездка", book.goals.last().name)
    }

    @Test fun loanPaymentEarlyRateMethodAndOrder() {
        start()
        open("addDebt")
        tap("Кредит")
        fill("Название", "Синтетический")
        fill("Первоначальная сумма, ₽", "100000")
        fill("Текущая задолженность, ₽", "80000")
        fill("Годовая ставка, %", "12")
        fill("Ежемесячный платёж, ₽", "10000")
        fill("Ближайший платёж", LocalDate.now().toString())
        save()
        val debt = book.debts.last()
        open("pay:" + debt.id)
        fill("Сумма, ₽", "10000")
        fill("В том числе проценты, ₽", "500")
        save()
        assertEquals(7050000L, book.remaining(debt))
        assertEquals(LocalDate.now().plusMonths(1), book.nextPayment(debt)?.date)
        open("early:" + debt.id)
        fill("Сумма, ₽", "5000")
        save()
        assertEquals(6550000L, book.remaining(debt))
        open("newRate:" + debt.id)
        fill("Годовая ставка, %", "14")
        tap("Сохранить ставку")
        ui.waitForIdle()
        assertEquals(1400, book.contract(debt).steps.single().rate)
        open("method:" + debt.id)
        tap("По дням")
        tap("360")
        tap("Каждый день")
        tap("Сохранить метод")
        ui.waitForIdle()
        assertEquals(Accrual(360, true), book.accrual(debt))
        open("plan")
        tap("Вручную")
        tap("Синтетический")
        ui.onNodeWithText("Прогноз погашения").performScrollTo().assertIsDisplayed()
    }

    @Test fun cardPurchaseCashCommissionStatements() {
        start()
        open("addDebt")
        tap("Кредитная карта")
        fill("Название", "Тестовая")
        fill("Кредитный лимит, ₽", "50000")
        fill("Текущая задолженность, ₽", "0")
        fill("Покупки, % годовых", "19")
        fill("Минимальный платёж, ₽", "2000")
        save()
        val card = book.debts.last()
        open("entry")
        fill("Сумма, ₽", "3000")
        tap("Тестовая · кредит")
        save()
        assertEquals(300000L, book.remaining(card))
        open("rules:" + card.id)
        fill("Доля суммы, %", "2")
        fill("Минимальная комиссия, ₽", "100")
        tap("Сохранить тариф")
        open("entry")
        tap("Снятие наличных")
        tap("Тестовая")
        fill("Сумма, ₽", "1000")
        save()
        assertEquals(410000L, book.remaining(card))
        assertEquals(100000L, book.cardBalance(card).cash)
        for (day in listOf(10L, 20L)) {
            open("statements:" + card.id)
            tap("Добавить выписку")
            fill("Срок погашения", LocalDate.now().plusDays(day).toString())
            fill("Новые покупки, ₽", "1500")
            tap("Сохранить выписку")
            ui.waitForIdle()
        }
        assertEquals(2, book.statements.count { it.cardId == card.id })
        assertEquals(300000L, book.graceLines(card, LocalDate.now()).sumOf { it.required })
    }

    @Test fun darkLargeFontAndEmptyBook() {
        book = Book()
        start(true)
        ui.onNodeWithText("Общий баланс").assertExists()
        open("debts")
        ui.onNodeWithText("В этой группе нет долгов").performScrollTo().assertIsDisplayed()
        open("expenses")
        ui.onNodeWithText("Добавить расход").performScrollTo().assertIsDisplayed()
        open("analytics")
        ui.onNodeWithText("В среднем за 6 мес.").performScrollTo().assertIsDisplayed()
        open("calendar")
        ui.onNodeWithText("События месяца").assertExists()
    }
}
