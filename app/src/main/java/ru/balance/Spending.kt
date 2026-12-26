package ru.balance

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import ru.balance.domain.*
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

private val shortDay = DateTimeFormatter.ofPattern("d MMM", Locale.forLanguageTag("ru-RU"))
private fun SpendingPeriod.label() =
    (if (from == through) "" else "1–") + through.format(shortDay)

@Composable
internal fun Book.Spending(go: (String) -> Unit) {
    val tab = chips(listOf("По категориям", "Спонтанные", "Лимиты"))
    val today = LocalDate.now()
    if (tab == 2) {
        SpendingLimits(today, go)
        return
    }
    val who = if (members.size > 1) chips(listOf("Вместе") + members) else 0
    val member = members.getOrNull(who - 1)
    val review = remember(this, today, member) {
        try { reviewSpending(today, member) } catch (_: ArithmeticException) { null }
    }
    when {
        review == null -> Caption("Проверьте суммы операций. Не удалось сравнить периоды.")
        tab == 0 -> Changes(review)
        else -> Spontaneous(review.month, go)
    }
}

@Composable
private fun Bar(value: Long, ceiling: Long, color: Color) {
    val fraction = if (ceiling <= 0) 0f else (value.toFloat() / ceiling).coerceIn(0f, 1f)
    Box(Modifier.fillMaxWidth().height(7.dp).background(color.copy(alpha = .09f), CircleShape)) {
        Box(Modifier.fillMaxHeight().fillMaxWidth(fraction).background(color, CircleShape))
    }
}

@Composable
private fun Changes(review: SpendingReview) {
    val now = review.current
    val then = review.previous
    Panel {
        Title("Расходы с учётом возвратов")
        MetricPair(now.label(), money(now.net), then.label(), money(then.net))
        val delta = review.change
        when {
            delta == null -> Caption("Для сравнения нужны расходы или возвраты за оба периода.")
            delta == 0L -> Caption("Расходы за оба периода одинаковы.")
            delta > 0 -> Highlight("Рост за равные периоды", "+" + money(delta), negative)
            else -> Highlight("Снижение за равные периоды", money(delta), positive)
        }
        if (now.through < review.month.through)
            Caption("Для сравнения взято одинаковое число дней. За весь текущий месяц по сегодня — " +
                money(review.month.net) + ".")
    }
    if (review.categories.isEmpty()) return
    Panel {
        Title("Изменения по категориям")
        Caption("Нажмите на категорию для детализации. Длина полосы показывает траты за текущий период.")
        val highest = review.categories.maxOf { it.current }
        var expanded by rememberSaveable { mutableStateOf("") }
        review.categories.forEach { row ->
            val selected = expanded == row.category
            val change = row.change
            Column(Modifier.fillMaxWidth()
                .clickable(role = Role.Button) { expanded = if (selected) "" else row.category }
                .semantics { stateDescription = if (selected) "Развёрнуто" else "Свёрнуто" }
                .heightIn(min = 48.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                metric(row.category, money(row.current))
                Bar(row.current, highest, primary)
                if (change != null) {
                    val text = when {
                        change > 0 -> "+" + money(change)
                        change < 0 -> money(change)
                        else -> "без изменений"
                    }
                    Caption("Было " + money(row.previous) + " · " + text)
                }
                if (selected) {
                    val items = now.rows.filter { it.category == row.category }.sortedByDescending { it.amount }
                    if (items.isEmpty()) Caption("За этот период записей нет.")
                    items.take(3).forEach { entry ->
                        val label = listOf(LocalDate.parse(entry.date).format(shortDay), entry.member,
                            if (entry.kind == Kind.REFUND) "Возврат" else entry.comment)
                            .filter { it.isNotBlank() }.joinToString(" · ")
                        metric(label, money(entry.amount))
                    }
                    if (items.size > 3) Caption("Показаны три самые крупные операции.")
                }
            }
        }
        Caption("Рост расходов сам по себе не означает превышения лимита. Проверьте полноту записей.")
    }
}

@Composable
private fun Spontaneous(period: SpendingPeriod, go: (String) -> Unit) {
    Panel {
        Title("Отмеченные покупки")
        Caption(period.label() + " · по отметке в журнале")
        val share = period.unplannedPercent?.toPlainString()?.replace('.', ',')?.plus(" %") ?: "—"
        MetricPair("Вне плана", money(period.unplanned), "Доля покупок", share)
        Caption("Доля рассчитана по покупкам до возвратов. Возвраты не связаны с конкретным чеком.")
    }
    if (period.marked.isEmpty()) Panel { Text("В этом месяце нет отмеченных покупок.") }
    else Panel {
        Title("Распределение трат")
        period.marked.groupBy { it.category }.mapValues { it.value.expenses() }
            .toList().sortedByDescending { it.second }.forEach { (name, amount) ->
                metric(name, money(amount))
                Bar(amount, period.unplanned, primary)
            }
        HorizontalDivider()
        Title("Крупнейшая покупка")
        val top = period.marked.first()
        metric(top.comment.ifBlank { top.category }, money(top.amount))
        Caption(listOf(LocalDate.parse(top.date).format(shortDay), top.member, top.category)
            .filter { it.isNotBlank() }.joinToString(" · "))
    }
    Link("Динамика и журнал семьи") { go("spontaneous") }
}

@Composable
private fun Book.SpendingLimits(today: LocalDate, go: (String) -> Unit) {
    val lines = remember(this, today) {
        try { budget(today).allowances.sortedBy { it.free } } catch (_: ArithmeticException) { null }
    }
    Panel {
        Title("Семейные лимиты")
        Caption("За текущий месяц для всех участников. Спонтанные траты входят и в свои категории.")
        if (lines == null) Caption("Не удалось рассчитать остатки. Проверьте суммы.")
        else if (lines.isEmpty()) Caption("Задайте лимит для категории или спонтанных покупок.")
        else lines.forEach { line ->
            HorizontalDivider()
            metric(line.category, money(line.used) + " / " + money(line.limit))
            Bar(line.used, line.limit, if (line.used > line.limit) negative else primary)
            if (line.reserved > 0) Caption("Ожидается ещё " + money(line.reserved))
            when {
                line.used > line.limit -> Text("Лимит превышен на " + money(line.used - line.limit), color = negative)
                line.free < 0 -> Text("По плану не хватит " + money(-line.free), color = negative)
                else -> Caption("Остаётся " + money(line.free))
            }
        }
        Action("Настроить лимиты") { go("budget") }
    }
}
