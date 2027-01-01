package ru.balance

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import ru.balance.domain.*
import java.math.BigDecimal
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID

private val locale = Locale.forLanguageTag("ru-RU")
private val shortDate = DateTimeFormatter.ofPattern("d MMM", locale)
private val monthLabel = DateTimeFormatter.ofPattern("LLLL yyyy", locale)
private val frequencies = linkedMapOf(
    Frequency.MONTHLY to "Каждый месяц",
    Frequency.WEEKLY to "Каждую неделю",
    Frequency.ONCE to "Один раз",
    Frequency.YEARLY to "Каждый год"
)

@Composable
internal fun Book.Planning(
    route: String,
    save: (Book) -> Unit,
    go: (String) -> Unit,
    back: () -> Unit,
    local: Boolean = true,
    finish: ((Book)->Unit)? = null
) {
    val today = LocalDate.now()
    when {
        route.substringBefore(':') == "calendar" || route == "forecast" -> {
            val focus = route.substringAfter(':', "").takeIf { it.isNotEmpty() }?.let {
                if (it.length == 7) YearMonth.parse(it).atDay(1) else LocalDate.parse(it)
            }
            val mode = chips(listOf("Календарь", "Прогноз по дням"), if (route == "forecast") 1 else 0)
            if (local) {
                OutlinedButton({ go("planned") }, Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium) {
                    Icon(Icons.Rounded.Repeat, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Плановые операции")
                }
            }
            if (mode == 0) calendarMonth(today, go, save, local, focus, route.substringAfter(':', "").length == 7) else projection(today)
        }
        !local -> Caption("Планы доступны в личной книге и демоверсии.")
        route == "planned" -> planList(save, go)
        else -> {
            val id = route.substringAfter(':', "")
            val old = plans.find { it.id == id }
            if (id.isNotEmpty() && old == null) Caption("Запись удалена")
            else planEditor(old, go, finish ?: { save(it); back() })
        }
    }
}

@Composable
private fun Book.calendarMonth(today: LocalDate, go: (String) -> Unit, save: (Book) -> Unit, local: Boolean, focus: LocalDate?, wholeMonth: Boolean) {
    var offset by rememberSaveable { mutableIntStateOf(java.time.temporal.ChronoUnit.MONTHS.between(YearMonth.from(today), YearMonth.from(focus ?: today)).toInt()) }
    val month = YearMonth.from(today).plusMonths(offset.toLong())
    var selected by rememberSaveable { mutableIntStateOf(if (wholeMonth) 0 else focus?.dayOfMonth ?: 0) }
    val events = remember(this, month) { calendar(month.atDay(1), month.atEndOfMonth()) }
    val posted = remember(this, month) {
        active.filter { it.date.startsWith(month.toString()) &&
            (it.kind == Kind.PAYMENT || it.plannedId != null) }.sortedBy { it.date }
    }
    val due = events.filter { it.kind == Kind.PAYMENT }
    val paid = posted.filter { it.kind == Kind.PAYMENT }
    Panel {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween) {
            IconButton({ offset--; selected = 0 }) { Icon(Icons.Rounded.ChevronLeft, "Предыдущий месяц") }
            Title(month.format(monthLabel).replaceFirstChar { it.uppercase() })
            IconButton({ offset++; selected = 0 }) { Icon(Icons.Rounded.ChevronRight, "Следующий месяц") }
        }
        MetricPair("Внести по долгам", money(due.sumOf { it.amount }), "Уже оплачено", money(paid.sumOf { it.amount }))
        HorizontalDivider()
        val marked = events.map { it.date.dayOfMonth }.toSet()
        val done = posted.map { LocalDate.parse(it.date).dayOfMonth }.toSet()
        val late = events.filter { it.date < today }.map { it.date.dayOfMonth }.toSet()
        val start = month.atDay(1).dayOfWeek.value - 1
        Row {
            listOf("Пн","Вт","Ср","Чт","Пт","Сб","Вс").forEach {
                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) { Caption(it) }
            }
        }
        Column {
            repeat((start + month.lengthOfMonth() + 6) / 7) { week ->
                Row {
                    repeat(7) { index ->
                        val d = week * 7 + index - start + 1
                        if (d !in 1..month.lengthOfMonth()) Spacer(Modifier.weight(1f))
                        else {
                            val date = month.atDay(d)
                            val chosen = selected == d
                            val tint = when (d) {
                                in late -> negative
                                in marked -> primary
                                in done -> positive
                                else -> MaterialTheme.colorScheme.onSurface
                            }
                            val state = when (d) {
                                in late -> "Дата прошла"
                                in marked -> "По плану"
                                in done -> "Проведено"
                                else -> "Нет платежей"
                            }
                            Column(
                                Modifier.weight(1f).clip(MaterialTheme.shapes.small)
                                    .background(when {
                                        chosen -> primary
                                        date == today -> primary.copy(alpha = .11f)
                                        else -> Color.Transparent
                                    }).clickable { selected = if (chosen) 0 else d }
                                    .semantics {
                                        contentDescription = date.format(shortDate) + ". " + state
                                        this.selected = chosen
                                    }.heightIn(min = 40.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.Center
                            ) {
                                val ink = if (chosen) MaterialTheme.colorScheme.onPrimary else tint
                                Text(d.toString(), color = ink, style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = if (d in marked || date == today) FontWeight.Bold else FontWeight.Normal)
                                Box(Modifier.size(5.dp).background(if (d in marked || d in done) ink else Color.Transparent, CircleShape))
                            }
                        }
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            listOf("По плану" to primary, "Проведено" to positive, "Дата прошла" to negative).forEach { (text, ink) ->
                Text("● $text", style = MaterialTheme.typography.bodySmall, color = ink)
            }
        }
    }
    val skipped = exceptions.filter { local && it.amount == null && it.date.startsWith(month.toString()) &&
        (selected == 0 || it.date == month.atDay(selected).toString()) }.sortedBy { it.date }
    val upcoming = events.filter { selected == 0 || it.date.dayOfMonth == selected }
    val history = posted.filter { selected == 0 || LocalDate.parse(it.date).dayOfMonth == selected }
    Panel {
        if (selected == 0) Title("События месяца")
        else {
            Title(month.atDay(selected).format(shortDate))
            Link("Весь месяц") { selected = 0 }
        }
        if (upcoming.isEmpty() && history.isEmpty() && skipped.isEmpty()) Caption("На эти даты нет операций по плану и платежей.")
        var count by rememberSaveable(month.toString(), selected) { mutableIntStateOf(10) }
        upcoming.take(count).forEach { item ->
            key(item.date, item.planId, item.debtId) {
                eventRow(item, today, go, save, local)
            }
        }
        skipped.forEach { change ->
            val template = plans.first { it.id == change.planId }
            Caption("Пропуск · " + template.title + " · " + LocalDate.parse(change.date).format(shortDate))
            Link("Вернуть в календарь") {
                save(changeOccurrence(template.id, LocalDate.parse(change.date), template.amount))
            }
        }
        if (count < upcoming.size) Link("Ещё события") { count += 10 }
        if (history.isNotEmpty()) {
            HorizontalDivider()
            Title("Проведено")
            history.forEach { entry ->
                val debt = debts.find { it.id == entry.debtId }
                val name = debt?.name ?: entry.comment.ifBlank { entry.category }
                val label = LocalDate.parse(entry.date).format(shortDate) + " · " + name
                if (debt != null) Link(label + " · " + money(entry.amount)) { go("debt:" + debt.id) }
                else metric(label, money(entry.amount), if (entry.kind == Kind.INCOME) positive else negative)
            }
        }
    }
}

@Composable
private fun Book.eventRow(
    item: PlannedEvent, today: LocalDate, go: (String) -> Unit, save: (Book) -> Unit, local: Boolean
) {
    val income = item.kind == Kind.INCOME
    val debt = item.kind == Kind.PAYMENT
    val accent = if (income) positive else if (debt) primary else negative
    val plan = plans.find { it.id == item.planId }
    val recurring = plan != null && plan.frequency != Frequency.ONCE
    var confirm by remember(item) { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable {
        when {
            debt -> go("debt:" + item.debtId)
            local -> confirm = !confirm
        }
    }, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Icon(when {
            income -> Icons.Rounded.ArrowDownward
            debt -> Icons.Rounded.CalendarToday
            else -> Icons.Rounded.ArrowUpward
        }, null, Modifier.background(accent.copy(alpha = .09f), CircleShape).padding(7.dp).size(18.dp), tint = accent)
        Column(Modifier.weight(1f)) {
            Text(item.title, fontWeight = FontWeight.SemiBold)
            if (item.original != item.date) Caption("Перенос с " + item.original.format(shortDate))
            val date = item.date.format(shortDate)
            when {
                item.date < today -> Text("$date · дата прошла", style = MaterialTheme.typography.bodySmall, color = negative)
                item.date == today && !debt -> Caption("Сегодня · провести")
                else -> Caption(date)
            }
        }
        Text((if (income) "+" else "−") + money(item.amount), color = accent, fontWeight = FontWeight.SemiBold)
    }
    if (confirm) {
        val account = accounts.find { it.id == plan?.accountId }
        if (item.date <= today) {
            Caption("Записать в журнал за ${item.date.format(shortDate)}? Счёт — ${account?.name.orEmpty()}.")
            if (failed) Text("Проверьте счёт и данные плана.", color = negative)
            Link("Провести") {
                val next = runCatching { confirmPlan(item, today) }.getOrNull()
                if (next != null) save(next) else failed = true
            }
        }
        if (recurring) {
            HorizontalDivider()
            Title("Только на " + item.date.format(shortDate))
            val amount = key(item.amount) {
                parseMoney(field("Сумма на эту дату, ₽", BigDecimal.valueOf(item.amount, 2).toPlainString().replace('.', ','), true))
            }
            submit("Изменить сумму", amount != null && amount > 0) {
                save(changeOccurrence(item.planId, item.original, amount))
                confirm = false
            }
            Link("Пропустить эту дату") { save(changeOccurrence(item.planId, item.original, null)) }
        }
        var moving by rememberSaveable { mutableStateOf(false) }
        if (moving) {
            val text = field("Новая дата (ГГГГ-ММ-ДД)", item.date.toString())
            val target = runCatching { LocalDate.parse(text) }.getOrNull()
            val candidate = remember(this, item, target) {
                if (target == null || target == item.date) null
                else runCatching { moveOccurrence(item.planId, item.original, target) }.getOrNull()
            }
            if (candidate == null) Caption("Выберите другой день без повторения этой серии.")
            Button({
                candidate?.let {
                    save(it)
                    if (YearMonth.from(target) != YearMonth.from(item.date)) go("calendar:" + target)
                }
            }, enabled = candidate != null, modifier = Modifier.fillMaxWidth()) { Text("Подтвердить перенос") }
        } else Link("Перенести на другую дату") { moving = true }
        if (item.date != item.original) Link("Вернуть на исходную дату") {
            save(moveOccurrence(item.planId, item.original, item.original))
        }
        Link(if (recurring) "Изменить всю серию" else "Изменить план") { go("addPlan:" + item.planId) }
        Link("Отмена") { confirm = false }
    }
}

@Composable
private fun Book.projection(today: LocalDate) {
    val window = listOf(7, 30, 90)[chips(listOf("7 дней", "30 дней", "90 дней"), 1)]
    val days = remember(this, window, today) {
        try {
            dailyForecast(today, today.plusDays(window - 1L))
        } catch (_: ArithmeticException) {
            emptyList()
        }
    }
    if (days.isEmpty()) {
        Panel { Text("Не удалось построить прогноз. Проверьте суммы и даты.", color = negative) }
        return
    }
    val last = days.last()
    val lowest = days.minBy { it.balance }
    val deficit = days.firstOrNull { it.balance < 0 }
    Panel {
        Caption("Прогноз остатка на " + last.date.format(shortDate))
        Text(money(last.balance), style = MaterialTheme.typography.headlineSmall,
            color = if (last.balance < 0) negative else MaterialTheme.colorScheme.onSurface)
        val ink = if (deficit == null) primary else negative
        val pathValues = listOf(cash) + days.map { it.balance }
        Canvas(Modifier.fillMaxWidth().height(80.dp)) {
            val low = pathValues.min().toDouble()
            val range = pathValues.max().toDouble() - low
            fun point(index: Int, value: Long) = Offset(
                size.width * index / pathValues.lastIndex,
                5f + (size.height - 10f) * if (range == 0.0) .5f else 1f - ((value - low) / range).toFloat()
            )
            if (low < 0 && low + range > 0) drawLine(ink.copy(alpha = .4f), point(0,0), point(pathValues.lastIndex,0))
            val path = Path()
            pathValues.forEachIndexed { index, value ->
                val p = point(index, value)
                if (index == 0) path.moveTo(p.x, p.y) else path.lineTo(p.x, p.y)
            }
            drawPath(path, ink, style = Stroke(2.dp.toPx()))
            path.lineTo(size.width, size.height)
            path.lineTo(0f, size.height)
            path.close()
            drawPath(path, ink.copy(alpha = .1f))
        }
        MetricPair("Сейчас", money(cash), "Минимум · " + lowest.date.format(shortDate), money(lowest.balance))
        if (deficit != null) Text("Возможен дефицит с " + deficit.date.format(shortDate), color = negative)
        Caption("Расчёт по плану и графикам долгов. Прошедшие даты не переносятся. Сверьте платежи с банком.")
    }
    Panel {
        Title("Остаток к концу дня")
        var count by rememberSaveable(window) { mutableIntStateOf(7) }
        days.take(count).forEach { day ->
            metric(day.date.format(shortDate), money(day.balance),
                if (day.balance < 0) negative else MaterialTheme.colorScheme.onSurface)
            day.events.forEach {
                Caption(it.title + " · " + (if (it.kind == Kind.INCOME) "+" else "−") + money(it.amount))
            }
            if (day.events.isNotEmpty()) HorizontalDivider()
        }
        if (days.size > count) Link("Ещё 7 дней") { count += 7 }
    }
}

@Composable
private fun Book.planList(save: (Book) -> Unit, go: (String) -> Unit) {
    Action("Добавить в план") { go("addPlan") }
    Caption("План меняет только прогноз. Чтобы записать операцию в журнал, выберите её в календаре в день операции или позже.")
    if (plans.isEmpty()) Panel {
        Title("Пока нет планов")
        Text("Добавьте зарплату, аренду или подписку. Платежи по долгам уже есть в календаре.")
    }
    plans.sortedBy { it.start }.forEach { item ->
        key(item.id) {
            var deleting by remember { mutableStateOf(false) }
            val account = accounts.find { it.id == item.accountId }
            val income = item.kind == Kind.INCOME
            Panel {
                metric(item.title, (if (income) "+" else "−") + money(item.amount), if (income) positive else negative)
                Caption(frequencies.getValue(item.frequency) + " · " + item.start)
                Caption(listOf(item.category, account?.name.orEmpty(), item.member).filter { it.isNotBlank() }.joinToString(" · "))
                if (account == null || account.archived) {
                    Text("Вне прогноза. Выберите действующий счёт.", color = negative)
                }
                moves.filter { it.planId == item.id && !posted(item.id, it.original) }.forEach { move ->
                    Caption("Перенос · " + move.original + " → " + move.target)
                    Link("Отменить перенос") {
                        val original = LocalDate.parse(move.original)
                        save(moveOccurrence(item.id, original, original))
                    }
                }
                exceptions.filter { it.planId == item.id && !posted(item.id, it.date) }.sortedBy { it.date }.forEach { change ->
                    Caption(change.date + " · " + (change.amount?.let(::money) ?: "Пропуск"))
                    Link("Сбросить исключение") { save(copy(exceptions = exceptions - change)) }
                }
                if (deleting) Caption("Удалить план? Проведённые операции останутся в журнале.")
                Row {
                    if (deleting) {
                        Link("Удалить план") { save(removePlan(item.id)) }
                        Link("Отмена") { deleting = false }
                    } else {
                        Link("Изменить") { go("addPlan:" + item.id) }
                        Link("Удалить") { deleting = true }
                    }
                }
            }
        }
    }
}

@Composable
private fun Book.planEditor(old: Planned?, go: (String) -> Unit, finish: (Book) -> Unit) {
    val available = accounts.filterNot { it.archived }
    if (available.isEmpty()) {
        Panel {
            Title("Для плана нужен счёт")
            Action("Добавить счёт") { go("account") }
        }
        return
    }
    val id = rememberSaveable { old?.id ?: UUID.randomUUID().toString() }
    val income = chips(listOf("Расход", "Доход"), if (old?.kind == Kind.INCOME) 1 else 0) == 1
    val title = field("Название", old?.title.orEmpty())
    val amount = parseMoney(field("Сумма, ₽",
        old?.let { BigDecimal.valueOf(it.amount, 2).stripTrailingZeros().toPlainString().replace('.', ',') }.orEmpty(), true))
    val date = field("Первая дата (ГГГГ-ММ-ДД)", old?.start ?: LocalDate.now().toString())
    val start = runCatching { LocalDate.parse(date) }.getOrNull()
    val options = frequencies.keys.toList()
    val frequency = options[chips(frequencies.values.toList(), options.indexOf(old?.frequency ?: Frequency.MONTHLY), 2)]
    Title("Счёт")
    val account = available[chips(available.map { it.name }, available.indexOfFirst { it.id == old?.accountId })]
    val member = if (members.size > 1) {
        Title("Участник")
        members[chips(members, members.indexOf(old?.member))]
    } else members.firstOrNull().orEmpty()
    val category = if (income) old?.takeIf { it.kind == Kind.INCOME }?.category ?: "Доход" else {
        Title("Категория")
        categories[chips(categories, categories.indexOf(old?.category))]
    }
    if (old != null) {
        val changes = exceptions.filter { it.planId == old.id }
        if (changes.isNotEmpty()) Caption("Исключений в серии — ${changes.size}. Перед сменой расписания верните изменённые даты к исходным значениям в списке планов.")
    }
    Caption("План начнётся с выбранной даты. Записи в журнале не изменятся.")
    submit("Сохранить", title.isNotBlank() && amount != null && amount > 0 &&
        start != null && start.year in 1..9999 && date.length == 10) {
        val item = Planned(title, if (income) Kind.INCOME else Kind.EXPENSE,
            amount!!, account.id, category, date, frequency, id, member)
        finish(withPlan(item))
    }
}
