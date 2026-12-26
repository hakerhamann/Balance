package ru.balance

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import ru.balance.domain.*
import java.math.BigDecimal
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

private fun String.dayLabel() = LocalDate.parse(this).format(
    DateTimeFormatter.ofPattern("d MMM yyyy", Locale.forLanguageTag("ru-RU")))
private fun Int?.rateText() = this?.let {
    BigDecimal.valueOf(toLong(), 2).stripTrailingZeros().toPlainString().replace('.', ',') + " %"
} ?: "Не указана"

@Composable
internal fun Book.RateHistory(debt: Debt, go: (String) -> Unit) {
    Panel {
        Title(debt.name)
        Highlight("Текущая ставка", debt.rate.rateText(), primary)
        if (debt.card) metric("На снятие наличных", debt.cashRate.rateText())
        Link("Изменить условия") { go("editDebt:" + debt.id) }
    }
    Title("История изменений")
    val log = rates.filter { it.debtId == debt.id }.asReversed()
    if (log.isEmpty()) Caption("Здесь появятся изменения ставок после сохранения новых условий.")
    log.forEach {
        Panel {
            Title(it.date.dayLabel())
            if (it.before != it.after) metric(if (debt.card) "Покупки" else "Ставка",
                it.before.rateText() + " → " + it.after.rateText())
            if (it.cashBefore != it.cashAfter) metric("Наличные", it.cashBefore.rateText() + " → " + it.cashAfter.rateText())
        }
    }
    Caption("Указана дата сохранения условий в приложении. Прогноз использует текущие ставки.")
}

@Composable
internal fun Book.Archive(go: (String) -> Unit) {
    val closed = archivedLoans()
    if (closed.isEmpty()) Panel {
        Title("Архив пока пуст")
        Caption("После полного погашения кредит или заём появится здесь автоматически. Карты остаются в списке долгов.")
    }
    closed.forEach { debt ->
        Panel {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Icon(Icons.Rounded.CheckCircle, null, tint = positive)
                Column(Modifier.weight(1f)) {
                    Title(debt.name)
                    Caption(debt.type + " · погашен")
                }
                Title(money(debt.initial))
            }
            progress(debt.initial, debt.initial, positive)
            active.filter { it.debtId == debt.id && it.kind == Kind.PAYMENT }.maxOfOrNull { it.date }
                ?.let { metric("Последний платёж", it.dayLabel()) }
            Link("Открыть историю") { go("debt:" + debt.id) }
        }
    }
}

@Composable
internal fun Book.Statements(card: Debt, save: (Book) -> Unit, go: (String) -> Unit) {
    val today = LocalDate.now()
    val lines = graceLines(card, today)
    val split = cardBalance(card)
    Panel {
        Title(card.name)
        MetricPair("Долг за покупки", money(split.purchases), "Долг за снятия", money(split.cash))
        Caption("Укажите только новые покупки каждой выписки. Повторно включённый остаток предыдущей выписки нужно вычесть.")
    }
    if (lines.isEmpty()) Link("Настроить основную выписку") { go("editDebt:" + card.id) }
    lines.forEach { line ->
        val term = line.statement
        val past = term.deadline < today.toString()
        key(term) {
            Panel {
                metric("До " + term.deadline.dayLabel(), money(line.required),
                    if (line.required == 0L) positive else if (past) negative else primary)
                Caption(if (term.since.isEmpty()) "Ручной остаток" else "Выписка от " + term.since.dayLabel())
                metric("Сумма выписки", money(term.amount))
                progress(term.amount - line.required, term.amount, positive)
                Caption(when {
                    past && line.required > 0L -> "Остаток на дату окончания. Уточните проценты в банке."
                    line.required == 0L -> "Нет остатка в пределах долга по покупкам"
                    else -> "Осталось в пределах долга по покупкам"
                })
                if (term in statements) {
                    var deleting by remember { mutableStateOf(false) }
                    if (!deleting) Link("Удалить выписку") { deleting = true }
                    else {
                        Caption("Срок исчезнет из прогноза. Долг и журнал сохранятся.")
                        Link("Подтвердить удаление") { save(copy(statements = statements - term).checked()) }
                        Link("Отмена") { deleting = false }
                    }
                } else Link("Изменить основную выписку") { go("editDebt:" + card.id) }
            }
        }
    }
    var adding by rememberSaveable { mutableStateOf(false) }
    if (!adding) Action("Добавить выписку") { adding = true }
    else Panel {
        Title("Новая выписка")
        val since = field("Дата выписки", today.toString())
        val end = field("Срок погашения", today.plusMonths(1).toString())
        val amount = parseMoney(field("Новые покупки, ₽", numeric = true))
        val dates = runCatching { LocalDate.parse(since) <= today && LocalDate.parse(end) >= LocalDate.parse(since) }.getOrDefault(false)
        val duplicate = lines.any { it.statement.deadline == end }
        if (duplicate) Text("Этот срок уже есть в списке", color = negative)
        submit("Сохранить выписку", dates && !duplicate && amount != null && amount in 1..card.limit) {
            save(copy(statements = statements + Statement(card.id, since, end, amount!!)).checked())
            adding = false
        }
        Link("Отмена") { adding = false }
    }
    Caption("Основной долг распределяется от ближайшего срока к дальнему. Сверяйте суммы и порядок зачёта с банком.")
}
