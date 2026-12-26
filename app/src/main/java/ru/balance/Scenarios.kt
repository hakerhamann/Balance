package ru.balance

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import ru.balance.domain.*
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale

private val locale = Locale.forLanguageTag("ru-RU")
private fun YearMonth.label() = format(DateTimeFormatter.ofPattern("LLLL yyyy", locale))
private fun String.shortDay() = LocalDate.parse(this).format(DateTimeFormatter.ofPattern("d MMM yyyy", locale))

@Composable
internal fun Book.CopyBudget(month: YearMonth, save: (Book) -> Unit) {
    var expanded by rememberSaveable(month.toString()) { mutableStateOf(false) }
    if (!expanded) {
        OutlinedButton({ expanded = true }, Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium) {
            Icon(Icons.Rounded.ContentCopy, null, Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text("Скопировать из другого месяца")
        }
        return
    }
    Panel {
        Title("Откуда скопировать")
        var offset by rememberSaveable(month.toString()) { mutableIntStateOf(-1) }
        val from = month.plusMonths(offset.toLong())
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            IconButton({ offset -= if (offset == 1) 2 else 1 }, enabled = from.year > 1) {
                Icon(Icons.Rounded.ChevronLeft, "Источник раньше")
            }
            Text(from.label().replaceFirstChar { it.uppercase() }, Modifier.weight(1f), fontWeight = FontWeight.Bold)
            IconButton({ offset += if (offset == -1) 2 else 1 }, enabled = from.year < 9999) {
                Icon(Icons.Rounded.ChevronRight, "Источник позже")
            }
        }
        val source = settings(from)
        metric("План доходов", if (source.income == 0L) "Автоматически" else money(source.income))
        if (source.limits.isEmpty()) Caption("Без лимитов")
        source.limits.forEach { (name, cap) -> metric(name, money(cap)) }
        Caption("План доходов и все лимиты за ${month.label()} будут заменены. Операции и расписание останутся прежними.")
        Action("Скопировать на ${month.label()}") {
            save(copyBudget(from, month))
            expanded = false
        }
        Link("Отмена") { expanded = false }
    }
}

@Composable
internal fun CardOptions.CardBreakdown() {
    HorizontalDivider()
    Title("До конца льготы")
    metric("Долг вне льготы", money(outsideGrace))
    metric("Минимальные платежи", money(minimums))
    metric("Из них в счёт льготы", money(principalCovered))
    if (extra > 0) {
        Highlight("Откладывать в день на доплату", money(dailyReserve), primary)
        Caption("С сегодняшнего дня включительно, отдельно от минимальных платежей.")
    }
    Title("Проценты до закрытия")
    MetricPair("Со льготой", money(protectedInterest), "Без льготы", standardInterest?.let(::money) ?: "Нет расчёта")
    savings?.let { metric("Разница", money(it), if (it >= 0) positive else negative) }
    Caption("Закрытие со льготой — " + protectedEnd.shortDay() +
        (standardEnd?.let { ", без неё — " + it.shortDay() } ?: "") + ".")
    Caption("Оценка по ставке покупок без новых операций, комиссий и пересчёта прошлых процентов.")
}

@Composable
internal fun EarlyOptions.SideBySide() {
    HorizontalDivider()
    Title("Один взнос · два варианта")
    listOf("Сократить срок" to shorter, "Снизить платёж" to lower).forEach { (name, scenario) ->
        Surface(color = MaterialTheme.colorScheme.surfaceVariant, shape = MaterialTheme.shapes.medium) {
            Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(name + " · до " + scenario.after.last().date.shortDay(), fontWeight = FontWeight.Bold)
                metric("Следующий взнос", money(scenario.nextPayment))
                metric("Экономия", money(scenario.savings), if (scenario.savings >= 0) positive else negative)
            }
        }
    }
    Caption(when {
        interestDifference > 0 -> "При сокращении срока проценты ниже на " + money(interestDifference)
        interestDifference < 0 -> "При снижении платежа проценты ниже на " + money(-interestDifference)
        else -> "Оба варианта дают одинаковую сумму процентов."
    })
}
