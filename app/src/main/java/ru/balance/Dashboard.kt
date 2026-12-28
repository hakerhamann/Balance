package ru.balance

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import ru.balance.domain.*
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale

internal fun LocalDate.shortRu(): String = format(DateTimeFormatter.ofPattern("d MMM", Locale.forLanguageTag("ru-RU")))

@Composable
private fun CompactPanel(content: @Composable ColumnScope.() -> Unit) {
    Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium, shadowElevation = 1.dp,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = .24f))) {
        Column(Modifier.padding(horizontal = 13.dp, vertical = 9.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp), content = content)
    }
}

@Composable
internal fun Book.Dashboard(go: (String) -> Unit, model: BalanceModel?) {
    var hidden by rememberSaveable { mutableStateOf(false) }
    val today = LocalDate.now()
    val month = monthPicker()
    val current = month == YearMonth.from(today)
    fun display(value: Long) = if (hidden) "••• ₽" else money(value)
    val data = if (model == null || entries.size < 1000) {
        remember(this, month, today) { dashboardData(month, today) }
    } else key(this, month, today) {
        produceState<DashboardData?>(null) { value = model.dashboard(this@Dashboard, month, today) }.value
    }
    if (data == null) {
        LinearProgressIndicator(Modifier.fillMaxWidth())
        Action("＋  Добавить операцию") { go("entry") }
        return
    }
    val (snapshot, status, upcoming, series) = data
    CompactPanel {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f).clickable(
                onClickLabel = if (hidden) "Показать баланс" else "Скрыть баланс"
            ) { hidden = !hidden }.heightIn(min = 34.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(if (current) "Общий баланс" else "На конец месяца", style = MaterialTheme.typography.bodyMedium)
                Icon(if (hidden) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                    if (hidden) "Показать баланс" else "Скрыть баланс", Modifier.size(16.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            val delta = snapshot.change
            val ink = if (delta >= 0) positive else negative
            if (!hidden) Text((if (delta > 0) "↗ +" else if (delta < 0) "↘ " else "") + money(delta),
                Modifier.background(ink.copy(alpha = .09f), MaterialTheme.shapes.small)
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                fontWeight = FontWeight.Bold, color = ink)
        }
        Text(if (hidden) "•••••• ₽" else money(snapshot.balance), Modifier.clickable { go("accounts") }, style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold)
        if (!hidden) balanceLine(series)
    }
    CompactPanel {
        Row(verticalAlignment = Alignment.CenterVertically) {
            listOf("Доходы" to snapshot.income, "Расходы" to snapshot.expenses).forEachIndexed { index, pair ->
                if (index == 1) VerticalDivider(Modifier.height(36.dp).padding(horizontal = 8.dp))
                val ink = if (index == 0) positive else negative
                Icon(if (index == 0) Icons.Rounded.ArrowDownward else Icons.Rounded.ArrowUpward,
                    null, Modifier.background(ink.copy(alpha=.1f), CircleShape).padding(5.dp).size(20.dp), tint = ink)
                Spacer(Modifier.width(6.dp))
                Column(Modifier.weight(1f).clickable { go(if (index == 0) "analytics" else "expenses") }.heightIn(min = 44.dp)) {
                    Caption(pair.first)
                    Title(display(pair.second))
                }
            }
        }
    }
    if (!current) Caption("Долги, платежи и рекомендации ниже актуальны на сегодня.")
    CompactPanel {
        Row(Modifier.fillMaxWidth().clickable { go("debts") }, verticalAlignment = Alignment.CenterVertically) {
            Text("Остаток долгов", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            Title(display(snapshot.debt))
            Icon(Icons.Rounded.ChevronRight, null, tint = primary)
        }
        if (hidden) Spacer(Modifier.height(4.dp)) else if (snapshot.principal > 0) {
            progress(snapshot.repaid, snapshot.principal, positive)
            Caption("Погашено по кредитам и займам · " + percent(snapshot.repaid, snapshot.principal))
        } else Caption(if (snapshot.debt == 0L) "Нет задолженности" else "Долг по кредитным картам")
        if (!hidden) debts.filter { it.card && it.limit>0 }.forEach { card ->
            val left = availableCredit(card)
            Caption(card.name + " · доступно " + money(left) + " из " + money(card.limit))
            progress(left, card.limit)
        }
    }
    CompactPanel {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Ближайшие платежи", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            Text("Смотреть все", Modifier.clickable { go("calendar") }.padding(vertical = 6.dp),
                style = MaterialTheme.typography.labelLarge, color = primary)
        }
        if (upcoming.isEmpty()) Caption("В ближайшие 90 дней платежей нет")
        upcoming.forEach { event ->
            Row(Modifier.fillMaxWidth().clickable {
                go(if (event.debtId.isEmpty()) "calendar:" + event.date else "debt:" + event.debtId)
            }.heightIn(min = 32.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Rounded.CalendarToday, null, Modifier.size(16.dp))
                Text(event.date.shortRu(), style = MaterialTheme.typography.bodyMedium, color = if (event.date < today) negative else MaterialTheme.colorScheme.onSurface)
                Text(event.title, Modifier.weight(1f), maxLines = 3, overflow = TextOverflow.Ellipsis)
                Text(display(event.amount), fontWeight = FontWeight.Bold)
            }
        }
    }
    Action("＋  Добавить операцию") { go("entry") }
    CompactPanel {
        Row(Modifier.fillMaxWidth().clickable { go("health") }.heightIn(min = 44.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val ink = if ((status?.deficit ?: 0) > 0) negative else primary
            Icon(Icons.Rounded.MonitorHeart, null, tint = ink)
            Column(Modifier.weight(1f)) {
                Title("Здоровье семьи")
                Caption(when {
                    status == null -> "Проверьте суммы в книге"
                    status.daily == null -> "Добавьте данные для расчёта"
                    status.deficit > 0 -> "Возможна нехватка средств"
                    else -> "Ориентир на день"
                })
            }
            status?.daily?.let { Text(display(it), fontWeight = FontWeight.Bold, color = ink) }
            Icon(Icons.Rounded.ChevronRight, null, tint = ink)
        }
    }
}
