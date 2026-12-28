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
private fun Int?.rateText() = this?.takeIf { it>=0 }?.let {
    BigDecimal.valueOf(toLong(), 2).stripTrailingZeros().toPlainString().replace('.', ',') + " %"
} ?: "Не указана"

@Composable
internal fun Book.RateHistory(debt: Debt, save: (Book) -> Unit, go: (String) -> Unit) {
    Panel {
        Title(debt.name)
        Highlight("Текущая ставка", effective(debt).rate.rateText(), primary)
        if (debt.card) metric("На снятие наличных", (effective(debt).cashRate ?: effective(debt).rate).rateText())
        Link("Изменить условия") { go("editDebt:" + debt.id) }
    }
    val rule = contract(debt)
    Title("Ставки по договору")
    Caption("До первой даты действует базовая ставка " + debt.rate.rateText() + ".")
    var removing by rememberSaveable { mutableStateOf("") }
    rule.steps.forEach { step ->
        Panel {
            metric("С " + step.date.dayLabel(), step.rate.rateText(), primary)
            if (debt.card) metric("На снятия", (step.cashRate ?: step.rate).rateText())
            if (removing == step.date) {
                Link("Подтвердить удаление") { save(withContract(debt, rule.copy(steps = rule.steps - step))) ; removing = "" }
                Link("Отмена") { removing = "" }
            } else Link("Удалить ставку") { removing = step.date }
        }
    }
    Action("Добавить ставку") { go("newRate:" + debt.id) }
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
    Caption("Здесь указаны даты изменения базовых условий в приложении.")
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
    Link("Расчётный период") { go("cycle:" + card.id) }
    val cycle = cycles[card.id]
    val offset = cycle?.let {
        java.time.temporal.ChronoUnit.MONTHS.between(java.time.YearMonth.from(LocalDate.parse(it.statement)),
            java.time.YearMonth.from(today)).coerceAtLeast(0)
    } ?: 0L
    val current = cycle?.period(offset)
    val latest = if (current != null && current.statement > today) {
        if (offset > 0) cycle.period(offset - 1) else null
    } else current
    if (current != null) {
        val next = if (current.statement < today) cycle.period(offset + 1) else current
        Caption("Следующая выписка · " + next.statement.shortRu() + " · платёж " + next.due.shortRu())
    }
    if (latest != null && latest.deadline >= latest.statement &&
        lines.none { it.statement.deadline == latest.deadline.toString() }) {
        var expanded by rememberSaveable { mutableStateOf(false) }
        Link(if (expanded) "Свернуть покупки" else "Проверить покупки к выписке") { expanded = !expanded }
        if (expanded) Panel {
            val review = remember(this@Statements, latest) { review(card, latest) }
            Title("Покупки к " + latest.statement.shortRu())
            Caption("Сверьте с банком. Возвраты уменьшают сумму, снятия и комиссии исключены.")
            androidx.compose.foundation.lazy.LazyColumn(Modifier.heightIn(max = 360.dp)) {
                items(review.lines.size, key = { review.lines[it].entry.id }) { index ->
                    val line = review.lines[index]
                    val entry = line.entry
                    Column {
                        metric(entry.date.dayLabel() + " · " + entry.category, money(line.credit))
                        Caption(line.reason + " · операция " + money(entry.amount))
                        if (entry.kind == Kind.EXPENSE && entry.id !in feeLinks.values) {
                            val excluded = entry.id in graceExcluded
                            Link(if (excluded) "Вернуть в льготу" else "Исключить из льготы") {
                                save(copy(graceExcluded = if (excluded) graceExcluded - entry.id
                                    else graceExcluded + entry.id).checked())
                            }
                        }
                    }
                }
            }
            Highlight("До " + latest.deadline.toString().dayLabel(), money(review.amount), primary)
            if (review.amount in 1..card.limit) submit("Подтвердить выписку", true) {
                val statement = Statement(card.id, latest.statement.toString(), latest.deadline.toString(), review.amount)
                save(copy(statements = statements + statement).checked())
                expanded = false
            }
        }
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
        val since = field("Дата выписки", (latest?.statement ?: today).toString())
        val end = field("Срок погашения", (latest?.deadline ?: today.plusMonths(1)).toString())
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

@Composable
internal fun Book.CardRules(card: Debt, finish: (Book) -> Unit) {
    val rule = contract(card)
    Panel {
        Title("Что погашать сначала")
        val first = chips(listOf("Покупки", "Снятия"), if (rule.cashFirst) 1 else 0)
        Caption("Порядок применяется ко всей истории карты и прогнозу. " +
            if (first == 1) "До конца льготы нужно покрыть и снятия." else "Сначала закрываются ближайшие выписки.")
        HorizontalDivider()
        Title("Комиссия за снятие")
        val terms = tariff(card, LocalDate.now())
        val since = field("Тариф действует с", LocalDate.now().toString())
        val percent = parseMoney(field("Доля суммы, %", terms.percent.toLong().input(), true))
        val fixed = parseMoney(field("Плюс фиксированная сумма, ₽", terms.fixed.input(), true))
        val free = parseMoney(field("Без комиссии в месяц, ₽", terms.free.input(), true))
        val minimum = parseMoney(field("Минимальная комиссия, ₽", terms.minimum.input(), true))
        Caption("В пределах лимита комиссия равна нулю. С превышения берём процент и фиксированную часть, но не меньше минимума.")
        val valid = since.length == 10 && runCatching { LocalDate.parse(since).year in 1..9999 && since > "0001-01-01" }.getOrDefault(false) &&
            percent != null && percent in 0..10000 && fixed != null && fixed >= 0 &&
            free != null && free >= 0 && minimum != null && minimum >= 0
        if (valid) {
            val value = rule.copy(percent = percent!!.toInt(), fixed = fixed!!)
            val tariff = Billing(free = free!!, minimum = minimum!!)
            Highlight("Первые 10 000 ₽ за месяц", money(tariff.fee(value, 1000000)), primary)
        }
        Caption("Тариф действует на новые операции. Перед сохранением снятия можно уточнить комиссию по чеку.")
        submit("Сохранить тариф", valid) {
            finish(setTariff(card, Tariff(since, percent!!.toInt(), fixed!!, free!!, minimum!!), first == 1))
        }
        tariffs[card.id].orEmpty().drop(1).asReversed().forEach {
            metric(it.date.dayLabel(), it.percent.rateText() + " + " + money(it.fixed))
            Caption("Лимит " + money(it.free) + " · минимум " + money(it.minimum))
        }
    }
}

@Composable
internal fun Book.NewRate(debt: Debt, finish: (Book) -> Unit) {
    val rule = contract(debt)
    Panel {
        Title(debt.name)
        val date = field("Действует с", LocalDate.now().plusMonths(1).toString())
        val rate = parseMoney(field("Годовая ставка, %", numeric = true))
        val cash = if (debt.card) field("На снятия, %", numeric = true) else ""
        val cashRate = parseMoney(cash)
        if (debt.card) Caption("Пустое поле для снятий означает ставку покупок.")
        Caption("Ставка действует с указанной даты до следующего изменения. Способ начисления выбирается в карточке долга.")
        val duplicate = rule.steps.any { it.date == date }
        if (duplicate) Text("На эту дату уже задана ставка", color = negative)
        submit("Сохранить ставку", !duplicate && date.length == 10 &&
            runCatching { LocalDate.parse(date).year in 1..9999 }.getOrDefault(false) &&
            rate != null && rate in 0..100000 && (cash.isEmpty() || cashRate != null && cashRate in 0..100000)) {
            val step = RateStep(date, rate!!.toInt(), cashRate?.toInt())
            finish(withContract(debt, rule.copy(steps = (rule.steps + step).sortedBy { it.date })))
        }
    }
}

@Composable
internal fun Book.InterestMethod(debt: Debt, finish: (Book) -> Unit) {
    val value = billing(debt)
    val anchor = LocalDate.parse(debt.due)
    val due = nextPayment(debt)?.date ?: anchor
    val previous = due.minusMonths(1).let { it.withDayOfMonth(minOf(it.lengthOfMonth(), anchor.dayOfMonth)) }
    Panel {
        Title(debt.name)
        val daily = chips(listOf("По месяцам", "По дням"), if (value.daily) 1 else 0) == 1
        val selected = if (daily) {
            val old = accrual(debt)
            Title("Дней в году")
            val bases = listOf(0, 365, 360)
            val index = chips(listOf("По календарю", "365", "360"), bases.indexOf(old.basis))
            Title("Округлять до копеек")
            Accrual(bases[index], chips(listOf("В конце периода", "Каждый день"), if (old.roundDaily) 1 else 0) == 1)
        } else accrual(debt)
        Caption(if (daily) "Смена ставки учитывается со дня её вступления в силу."
            else "Ставку на дату платежа делим на 12. Длина месяца не влияет на проценты.")
        HorizontalDivider()
        Title("Проценты за период")
        Caption(previous.plusDays(1).toString().dayLabel() + " — " + due.toString().dayLabel())
        val monthly = remember(this@InterestMethod, debt) { periodEstimate(debt, false) }
        val byDay = remember(this@InterestMethod, debt, selected) { periodEstimate(debt, true, selected) }
        MetricPair("По месяцам, ₽", monthly.input(), "По дням, ₽", byDay.input())
        Highlight("Выбранный расчёт", money(if (daily) byDay else monthly), primary)
        Caption("Оценка на текущий остаток без льгот и новых операций. Проведённые платежи останутся без изменений.")
        Action("Сохранить метод") { finish(copy(accruals = accruals + (debt.id to selected)).withBilling(debt, value.copy(daily = daily))) }
    }
}

@Composable
internal fun Book.CycleForm(card: Debt, finish: (Book) -> Unit) {
    val old = cycles[card.id]
    val start = field("Дата начала периода", old?.start.orEmpty())
    val end = field("Дата первой выписки", old?.statement.orEmpty())
    val due = field("Дата обязательного платежа", old?.due ?: card.due)
    val days = field("Дней льготы с начала периода", old?.graceDays?.toString().orEmpty(), true).toIntOrNull()
    val last = chips(listOf("В число выписки", "В конце месяца"), if (old?.monthEnd == true) 1 else 0) == 1
    val cycle = runCatching { CardCycle(start, end, due, days ?: 0, last) }.getOrNull()
    if (cycle != null) Panel {
        repeat(3) {
            val term = cycle.period(it.toLong())
            Title(term.start.shortRu() + " — " + term.statement.shortRu())
            metric("Платёж", term.due.toString().dayLabel())
            metric("Льгота до", term.deadline.toString().dayLabel())
        }
    }
    Caption("Сверьте с банком. Даты подставляются при добавлении выписки. Суммы и договорный график не меняются.")
    submit("Сохранить период", cycle != null) {
        finish(copy(cycles = cycles + (card.id to requireNotNull(cycle))).checked())
    }
    if (old != null) Link("Отключить автоподстановку") { finish(copy(cycles = cycles - card.id)) }
}
