package ru.balance

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import ru.balance.domain.*
import java.text.NumberFormat
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.*

private val russian = Locale.forLanguageTag("ru-RU")
private val abbreviated = DateTimeFormatter.ofPattern("LLL", russian)
private val full = DateTimeFormatter.ofPattern("LLLL yyyy", russian)

private data class Point(val month: YearMonth, val amounts: List<Long>) {
    val label get() = month.format(full).replaceFirstChar { it.uppercase() }
}

/** Вещественные числа используются только для разметки оси и координат. */
private class ChartAxis(amounts: List<Long>) {
    private val peak = (amounts.maxOfOrNull { abs(it.toDouble()) } ?: 0.0).coerceAtLeast(1.0)
    private val power = 10.0.pow(floor(log10(peak)))
    private val edge = listOf(1.0, 2.0, 3.0, 4.0, 5.0, 6.0, 8.0, 10.0).first { it * power >= peak } * power
    private val signed = amounts.any { it < 0 }
    val zero = if (signed) .5f else 1f
    fun position(amount: Long) = zero * (1f - (amount / edge).toFloat())

    private val scale = when {
        edge < 100.0 -> 1.0 to "коп."
        edge < 100_000.0 -> 100.0 to "₽"
        edge < 100_000_000.0 -> 100_000.0 to "тыс. ₽"
        edge < 100_000_000_000.0 -> 100_000_000.0 to "млн ₽"
        edge < 100_000_000_000_000.0 -> 100_000_000_000.0 to "млрд ₽"
        else -> 100_000_000_000_000.0 to "трлн ₽"
    }
    val unit = scale.second
    val labels = (if (signed) listOf(edge, 0.0, -edge) else listOf(edge, edge / 2, 0.0))
        .map { NumberFormat.getNumberInstance(russian).format(it / scale.first) }
}

@Composable
internal fun Trends(
    end: YearMonth,
    tab: Int,
    impulse: Boolean,
    source: List<Entry>,
    value: (YearMonth) -> Long,
    debtBook: Book? = null
) {
    val debtHistory = tab == 2 && debtBook != null
    val pair = !impulse && tab in 0..1
    val title = when {
        impulse -> "Спонтанные траты"
        pair -> "Доходы и расходы"
        debtHistory -> "Остаток долгов"
        tab == 2 -> "Платежи по долгам"
        debtBook != null -> "Собственный капитал"
        else -> "Изменение баланса"
    }
    Panel {
        Title(title)
        val count = listOf(3, 6, 12)[chips(listOf("3 мес.", "6 мес.", "12 мес."), 1)]
        val current = YearMonth.now()
        val months = (count - 1 downTo 0).map { back ->
            val month = end.minusMonths(back.toLong())
            val rows = source.filter { it.date.startsWith(month.toString()) }
            val values = when {
                month > current -> emptyList()
                debtHistory -> listOfNotNull(debtBook?.closingDebt(month, current))
                tab == 3 && debtBook != null -> listOf(value(month))
                rows.isEmpty() -> emptyList()
                pair && rows.none { it.kind in setOf(Kind.INCOME, Kind.EXPENSE, Kind.REFUND) } -> emptyList()
                pair -> listOf(rows.income(), rows.expenses())
                tab == 2 && rows.none { it.kind == Kind.PAYMENT } -> emptyList()
                else -> listOf(value(month))
            }
            Point(month, values)
        }
        if (months.all { it.amounts.isEmpty() }) {
            Caption("За этот период данных нет. Выберите другой месяц или увеличьте период.")
            return@Panel
        }
        var back by rememberSaveable(end.toString(), count, title) { mutableIntStateOf(0) }
        val index = months.lastIndex - back.coerceIn(0, months.lastIndex)
        val selected = months[index]
        val axis = ChartAxis(months.flatMap { it.amounts })
        val names = if (pair) listOf("Доходы", "Расходы") else listOf(title)
        val palette = if (pair) listOf(positive, primary) else listOf(primary)
        val loss = negative
        fun color(i: Int, amount: Long) = if (tab == 3) {
            if (amount < 0) loss else palette[i]
        } else palette[i]
        val scale = LocalDensity.current.fontScale.coerceAtLeast(1f)
        val type = MaterialTheme.typography.labelSmall
        val muted = MaterialTheme.colorScheme.onSurfaceVariant
        val grid = muted.copy(alpha = .17f)
        val height = 128.dp
        val line = (16 * scale).dp
        val gap = (8 * scale).dp
        Row(Modifier.fillMaxWidth()) {
            Column(
                Modifier.width((42 * scale).dp),
                horizontalAlignment = Alignment.End
            ) {
                Column(Modifier.height(height + line), verticalArrangement = Arrangement.SpaceBetween,
                    horizontalAlignment = Alignment.End) {
                    axis.labels.forEach { Text(it, color = muted, style = type, maxLines = 1) }
                }
                Text(axis.unit, color = muted, style = type)
            }
            Spacer(Modifier.width(6.dp))
            BoxWithConstraints(Modifier.weight(1f)) {
                val width = maxOf((46 * scale).dp, maxWidth / count)
                val scroll = key(count, end) { rememberScrollState() }
                Row(Modifier.horizontalScroll(scroll, reverseScrolling = true).selectableGroup()) {
                    months.forEachIndexed { column, point ->
                        val active = index == column
                        val description = if (point.amounts.isEmpty()) "Нет данных" else
                            point.amounts.mapIndexed { i, amount -> names[i] + " " + money(amount) }.joinToString(". ")
                        Column(
                            Modifier.width(width)
                                .testTag("trend-" + (months.lastIndex - column))
                                .background(if (active) primary.copy(alpha = .09f) else Color.Transparent, MaterialTheme.shapes.small)
                                .selectable(active, role = Role.RadioButton) { back = months.lastIndex - column }
                                .semantics { contentDescription = point.label + ". " + description },
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Spacer(Modifier.height(gap))
                            Canvas(Modifier.height(height).fillMaxWidth()) {
                                val bottom = size.height
                                val base = bottom * axis.zero
                                for (y in listOf(0f, bottom / 2, bottom)) {
                                    drawLine(if (y == base) muted.copy(alpha = .45f) else grid,
                                        Offset(0f, y), Offset(size.width, y), 1.dp.toPx())
                                }
                                val w = min(size.width * .32f, if (pair) 16.dp.toPx() else 24.dp.toPx())
                                val step = w + 3.dp.toPx()
                                point.amounts.forEachIndexed bar@ { i, amount ->
                                    if (amount == 0L) return@bar
                                    val h = abs(axis.position(amount) * bottom - base).coerceAtLeast(1.dp.toPx())
                                    val x = center.x - w / 2 + (i - point.amounts.lastIndex / 2f) * step
                                    val ink = color(i, amount)
                                    drawRoundRect(
                                        Brush.verticalGradient(listOf(ink, ink.copy(alpha = .73f))),
                                        Offset(x, if (amount < 0) base else base - h),
                                        Size(w, h), CornerRadius(3.dp.toPx())
                                    )
                                }
                                if (point.amounts.isEmpty()) drawCircle(muted.copy(alpha = .45f), 2.dp.toPx(), Offset(center.x, base))
                            }
                            Spacer(Modifier.height(gap))
                            Text(point.month.format(abbreviated).trimEnd('.'), Modifier.clearAndSetSemantics {},
                                color = if (active) primary else muted, style = type, maxLines = 1,
                                fontWeight = if (active) FontWeight.Bold else FontWeight.Normal)
                        }
                    }
                }
            }
        }
        HorizontalDivider()
        Text("За " + selected.month.format(full), style = MaterialTheme.typography.labelLarge)
        if (selected.amounts.isEmpty()) Caption("За выбранный месяц нет данных.")
        else selected.amounts.forEachIndexed { i, amount ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                Box(Modifier.size(10.dp).background(color(i, amount), CircleShape))
                Text(if (pair) names[i] + " за месяц" else "Сумма", Modifier.weight(1f),
                    style = MaterialTheme.typography.bodyMedium, color = muted)
                Text(money(amount), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold)
            }
        }
        if (debtHistory) Caption("Оценка по начальным остаткам и журналу. До даты открытия долг исключён. Без даты он учитывается за весь период. За текущий месяц показан остаток на сегодня.")
    }
}
