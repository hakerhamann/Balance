package ru.balance

import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ReceiptLong
import androidx.compose.material.icons.automirrored.rounded.Sort
import androidx.compose.material.icons.automirrored.rounded.TrendingDown
import androidx.compose.material.icons.rounded.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import ru.balance.domain.*
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.*
import java.time.format.DateTimeFormatter
import java.util.Locale

private val ru = Locale.forLanguageTag("ru-RU")
internal val positive @Composable get() = if (MaterialTheme.colorScheme.surface == Color.White) Positive else Color(0xFF62D6A4)
internal val negative @Composable get() = MaterialTheme.colorScheme.error
internal val primary @Composable get() = MaterialTheme.colorScheme.primary

private fun Long.rub() = money(this)
internal fun Long.input() = BigDecimal.valueOf(this, 2).stripTrailingZeros().toPlainString().replace('.', ',')
private fun String.amount() = parseMoney(this)
private fun String.date() = runCatching { LocalDate.parse(this) }.getOrNull()
private fun String.pretty() = date()?.format(DateTimeFormatter.ofPattern("d MMM yyyy", ru)) ?: this

internal fun percent(a: Long, b: Long): String =
    if (b <= 0) "—" else a.toBigDecimal().movePointRight(2).divide(b.toBigDecimal(), 1, RoundingMode.HALF_UP).toPlainString().replace('.', ',') + " %"

private val groupedMoney = VisualTransformation { source ->
    val raw = source.text
    val whole = raw.takeWhile { it.isDigit() }
    val suffix = raw.drop(whole.length)
    val grouped = whole.reversed().chunked(3).joinToString(" ").reversed() + suffix
    val offsets = grouped.indices.filter { grouped[it] != ' ' || it >= grouped.length - suffix.length } + grouped.length
    TransformedText(AnnotatedString(grouped), object : OffsetMapping {
        override fun originalToTransformed(offset: Int) = offsets[offset]
        override fun transformedToOriginal(offset: Int) = offsets.count { it < offset }
    })
}

internal val LocalEdited = staticCompositionLocalOf<() -> Unit> { {} }

@Composable
internal fun field(label: String, initial: String = "", numeric: Boolean = false): String {
    var value by rememberSaveable { mutableStateOf(initial) }
    val changed = LocalEdited.current
    val context = androidx.compose.ui.platform.LocalContext.current
    val calendar = !numeric && (initial.date() != null || label.startsWith("Дата") || label.startsWith("Льготный период"))
    OutlinedTextField(
        value, { value = it.take(100); changed() }, Modifier.fillMaxWidth(),
        visualTransformation = if (numeric && "₽" in label) groupedMoney else VisualTransformation.None,
        trailingIcon = if (!calendar) null else ({
            IconButton({
                val day = value.date() ?: LocalDate.now()
                android.app.DatePickerDialog(context, { _, y, m, d ->
                    value = LocalDate.of(y, m + 1, d).toString()
                    changed()
                }, day.year, day.monthValue - 1, day.dayOfMonth).show()
            }) { Icon(Icons.Rounded.CalendarMonth, "Выбрать дату") }
        }),
        singleLine = true, label = { Text(label) },
        keyboardOptions = KeyboardOptions(keyboardType = if (numeric) KeyboardType.Decimal else KeyboardType.Text),
        shape = MaterialTheme.shapes.medium
    )
    return value.trim()
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun chips(options: List<String>, initial: Int = 0, columns: Int = Int.MAX_VALUE): Int {
    var selected by rememberSaveable { mutableIntStateOf(initial) }
    val edited = LocalEdited.current
    val valid = selected.takeIf { it in options.indices } ?: 0
    val compact = options.size == 4 && columns >= 4
    val scale = androidx.compose.ui.platform.LocalDensity.current.fontScale
    FlowRow(Modifier.fillMaxWidth(), maxItemsInEachRow = columns,
        horizontalArrangement = Arrangement.spacedBy(if (compact) 4.dp else 8.dp)) {
        options.forEachIndexed { index, label ->
            FilterChip(selected = valid == index, onClick = { if (index != valid) edited(); selected = index },
                shape = MaterialTheme.shapes.medium,
                border = FilterChipDefaults.filterChipBorder(enabled = true, selected = valid == index,
                    borderColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = .65f)),
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = primary,
                    selectedLabelColor = MaterialTheme.colorScheme.onPrimary),
                label = { Text(label, fontSize = if (compact && scale <= 0.9f) 14.sp else if (compact) 12.sp else TextUnit.Unspecified) })
        }
    }
    return valid
}

@Composable
private fun toggle(label: String, initial: Boolean = false): Boolean {
    var enabled by rememberSaveable { mutableStateOf(initial) }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f))
        Switch(enabled, { enabled = it })
    }
    return enabled
}

@Composable
internal fun metric(label: String, value: String, color: Color = MaterialTheme.colorScheme.onSurface) {
    val scale = androidx.compose.ui.platform.LocalDensity.current.fontScale
    if (value.length > 17 || (label.length + value.length) * scale > 31) {
        Column {
            Text(label, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(value, fontWeight = FontWeight.SemiBold, color = color)
        }
        return
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(label, Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, fontWeight = FontWeight.SemiBold, color = color)
    }
}

@Composable
private fun total(label: String, amount: Long) {
    Text(label, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Text(amount.rub(), style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold)
}

@Composable
internal fun progress(amount: Long, limit: Long, color: Color = primary) {
    val fraction = if (limit > 0) (amount.toFloat() / limit).coerceIn(0f, 1f) else 0f
    Box(Modifier.fillMaxWidth().height(9.dp).clip(CircleShape).background(color.copy(alpha = .13f))) {
        Box(Modifier.fillMaxHeight().fillMaxWidth(fraction).background(color))
    }
}

@Composable
internal fun monthPicker(future: Int = 0): YearMonth {
    var delta by rememberSaveable { mutableIntStateOf(0) }
    val month = YearMonth.now().plusMonths(delta.toLong())
    val swipe = Modifier.pointerInput(future) {
        var dx = 0f
        detectHorizontalDragGestures(onDragStart = { dx = 0f }, onDragEnd = {
            if (dx > 48.dp.toPx()) delta--
            if (dx < -48.dp.toPx() && delta < future) delta++
        }) { _, distance -> dx += distance }
    }
    Row(swipe.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant, CircleShape), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        IconButton({ delta-- }) { Icon(Icons.Rounded.ChevronLeft, "Предыдущий месяц") }
        Text(month.format(DateTimeFormatter.ofPattern("LLLL yyyy", ru)).replaceFirstChar { it.uppercase() },
            Modifier.clickable(enabled = delta != 0, onClickLabel = "Вернуться к текущему месяцу") { delta = 0 },
            fontWeight = FontWeight.SemiBold)
        IconButton({ delta++ }, enabled = delta < future) { Icon(Icons.Rounded.ChevronRight, "Следующий месяц") }
    }
    return month
}

@Composable
internal fun submit(label: String, valid: Boolean, action: () -> Unit) {
    var error by rememberSaveable { mutableStateOf(false) }
    if (error) Text("Проверьте поля, суммы и даты. Дата вводится как ГГГГ-ММ-ДД.", color = negative)
    Action(label) {
        error = !valid
        if (valid) try { action() }
        catch (_: IllegalArgumentException) { error = true }
        catch (_: ArithmeticException) { error = true }
    }
}

private val kinds = mapOf(Kind.EXPENSE to "Расход", Kind.INCOME to "Доход", Kind.TRANSFER to "Перевод",
    Kind.PAYMENT to "Погашение", Kind.REFUND to "Возврат", Kind.ADJUSTMENT to "Корректировка", Kind.WITHDRAWAL to "Снятие наличных")
private val Book.people get() = members.ifEmpty { listOf("Я") }
private val Book.openDebts get() = debts.filter { remaining(it) > 0 }
private fun List<Entry>.during(m: YearMonth) = filter { it.date.startsWith(m.toString()) }
private fun List<Entry>.impulse() = filter { it.spontaneous && it.kind == Kind.EXPENSE }

@Composable
fun ColumnScope.Finance(route:String, book:Book, save:(Book)->Unit, go:(String)->Unit, back:()->Unit, slot:Int = 1, space:String = "demo", model: BalanceModel? = null) = with(book) {
    val page = route.substringBefore(':')
    val id = route.substringAfter(':', "")
    val debt = debts.find { it.id == id }
    val today = LocalDate.now().toString()
    val now = YearMonth.now()

    val finish: (Book) -> Unit = { save(it); back() }
    when(page) {
        "home" -> Dashboard(go, model)
        "health" -> HealthScreen(go)
        "spending" -> Spending(go)
        "accounts" -> {
            Action("Добавить счёт") { go("account") }
            accounts.forEach {
                Panel {
                    metric(it.name, balance(it).rub())
                    Text(it.type + if(it.archived) " · В архиве" else "")
                    Link("Управление") { go("account:"+it.id) }
                }
            }
            debts.filter { it.card }.forEach { Link("Кредитная карта · "+it.name) { go("debt:"+it.id) } }
        }
        "account" -> {
            val old = accounts.find { it.id == id }
            val name = field("Название", old?.name.orEmpty())
            val types = listOf("Наличные","Дебетовая карта","Накопительный счёт","Вклад","Другое")
            val type = types[chips(types, types.indexOf(old?.type))]
            val amount = old?.opening ?: field("Начальный остаток, ₽", "0", true).amount()
            val start = field("Дата начального остатка", if (old == null) today else accountStarts[id].orEmpty())
            val first = old?.let { account ->
                entries.filter { it.accountId == account.id || it.toId == account.id }.minOfOrNull { it.date }
            }
            val validStart = start.isBlank() || (start.date()?.year in 1..9999 && start <= today && (first == null || start <= first))
            if (!validStart) Text("Выберите дату не позже первой операции и сегодняшнего дня", color = negative)
            val archive = toggle("В архиве", old?.archived ?: false)
            val linked = archive && old != null && plans.any { it.accountId == old.id }
            if (linked) Caption("Плановые операции этого счёта приостановятся в архиве.")
            val linkedGoal = archive && old != null && old.id in goalAccounts.values
            if (linkedGoal) Caption("Перед архивированием отвяжите счёт в финансовых целях.")
            submit("Сохранить", validStart && !linkedGoal && name.isNotEmpty() && amount != null && amount >= 0) {
                val item = old?.copy(name=name,type=type,archived=archive) ?: Account(name,amount!!,type,archive)
                val dates = if (start.isEmpty()) accountStarts - item.id else accountStarts + (item.id to start)
                finish(copy(accounts=accounts.filterNot { it.id == id } + item, accountStarts = dates).checked())
            }
            Link("Добавить кредитную карту в долгах") { go("addDebt") }
        }
        "goals" -> {
            Action("Новая цель") { go("goal") }
            Caption("Свяжите цель со счётом для автоматического расчёта или отмечайте взносы вручную.")
            if (goals.isEmpty()) Panel { Title("На что вы хотите накопить?"); Text("Задайте сумму и срок, чтобы узнать ежемесячный взнос.") }
            goals.map { goalProgress(it) }.forEach {
                Panel {
                    Title(it.name)
                    metric("До "+it.date.pretty(), percent(it.saved,it.target))
                    progress(it.saved,it.target, positive)
                    Text(it.saved.rub()+" из "+it.target.rub())
                    val left = it.target - it.saved
                    when {
                        left <= 0 -> Text("Цель достигнута", color = positive)
                        it.date < today -> Text("Срок прошёл · осталось " + left.rub(), color = negative)
                        else -> {
                            metric("Осталось", left.rub())
                            metric("В месяц с текущего", it.monthlySaving(LocalDate.now()).rub(), positive)
                        }
                    }
                    val linked = accounts.find { account -> account.id == goalAccounts[it.id] }
                    if (linked != null) {
                        Caption("Автоматически · " + linked.name)
                        if (left > 0) Link("Добавить операцию") { go("entry") }
                    } else if (left > 0) Action("Отметить взнос") { go("contribution:"+it.id) }
                    Link("Изменить цель") { go("goal:"+it.id) }
                }
            }
        }
        "contribution" -> {
            goals.find { it.id == id }?.let { goal ->
                Panel {
                    Title(goal.name)
                    metric("Накоплено", goal.saved.rub())
                    metric("Осталось", (goal.target - goal.saved).rub())
                    val amount = field("Сумма взноса, ₽", numeric = true).amount()
                    Caption("Взнос меняет прогресс цели без списания со счёта.")
                    submit("Отметить взнос", amount != null && amount in 1..(goal.target - goal.saved)) {
                        finish(contribute(id, amount!!))
                    }
                }
            }
        }
        "goal" -> {
            val old = goals.find { it.id == id }
            val name = field("Название",old?.name.orEmpty())
            val target = field("Нужно, ₽",old?.target?.input().orEmpty(),true).amount()
            val available = accounts.filter { account ->
                !account.archived && (account.id !in goalAccounts.values || account.id == goalAccounts[id])
            }
            Title("Как считать накопления")
            val mode = listOf("Вручную") + available.map { it.name }
            val index = chips(mode, available.indexOfFirst { it.id == goalAccounts[id] } + 1)
            val linked = available.getOrNull(index - 1)
            val saved = if (linked == null) field("Накоплено, ₽",old?.let { goalProgress(it).saved.input() } ?: "0",true).amount()
                else {
                    metric("На счёте", money(balance(linked)))
                    Caption("Весь остаток счёта учитывается до суммы цели. Списания уменьшают прогресс. Деньги не блокируются.")
                    0L
                }
            val date = field("Целевая дата",old?.date ?: LocalDate.now().plusYears(1).toString())
            submit("Сохранить",name.isNotBlank() && date.date()!=null && target!=null && target>0 && saved!=null && saved>=0) {
                val item = Goal(name,target!!,saved!!,date)
                finish(withGoal(if (old == null) item else item.copy(id = id), linked?.id))
            }
        }
        "categories" -> {
            categories.forEach { Text(it) }
            val name = field("Новая категория")
            submit("Добавить",name.isNotBlank() && name !in categories && name!="Спонтанные") {
                finish(copy(categories=categories+name))
            }
        }
        "budget" -> {
            val month = monthPicker(future = 120)
            val chosen = settings(month)
            val custom = month.toString() in budgets
            val summary = remember(book, month) { budget(month.atDay(1)) }
            Caption(if (custom) "Отдельный бюджет на этот месяц" else "Действуют общие настройки бюджета")
            Panel {
                Highlight(if (summary.free < 0) "Дефицит на месяц" else "Свободно на месяц",
                    summary.free.rub(), if (summary.free < 0) negative else positive)
                metric("Доход по плану", summary.income.rub())
                metric("Получено", summary.received.rub())
                HorizontalDivider()
                metric("Из своих средств", summary.cashExpenses.rub())
                if (summary.cashExpenses != summary.expenses)
                    Caption("Все покупки с учётом возвратов — " + summary.expenses.rub() + ". Заёмные средства учитываются при погашении.")
                metric("Внесено по долгам", summary.paid.rub())
                metric("Платежи по долгам", summary.outstanding.rub())
                metric("Плановые расходы", summary.reserved.rub())
                Caption("Из плана доходов вычтены фактические и ожидаемые расходы и платежи за выбранный месяц.")
                Link("Календарь платежей") { go("calendar:" + month) }
            }
            CopyBudget(month, save)
            Title("Лимиты на месяц")
            if (summary.allowances.isEmpty()) Caption("Выберите категорию и задайте первый лимит ниже.")
            summary.allowances.forEach { line ->
                Panel {
                    metric(line.category, line.used.rub() + " / " + line.limit.rub())
                    progress(line.used, line.limit, if (line.free < 0) negative else primary)
                    if (line.reserved > 0) Caption("Запланировано ещё " + line.reserved.rub())
                    when {
                        line.used > line.limit -> Text("Лимит превышен на " + (line.used-line.limit).rub(), color = negative)
                        line.free < 0 -> Text("С учётом плана не хватает " + (-line.free).rub(), color = negative)
                        else -> Caption("Можно потратить " + line.free.rub())
                    }
                }
            }
            key(month.toString(), chosen, custom) {
                Title("Настроить бюджет")
                Caption("Изменения действуют только в выбранном месяце. Нулевой план доходов включает автоматический расчёт по поступлениям.")
                val plan = field("Доход по плану, ₽", chosen.income.input(), true).amount()
                val options = categories + "Спонтанные"
                val category = options[chips(options)]
                val limit = key(category) {
                    field("Лимит, ₽ · 0 снимает лимит", chosen.limits[category]?.input() ?: "0", true).amount()
                }
                submit("Сохранить на месяц", plan != null && plan >= 0 && limit != null && limit >= 0) {
                    val caps = if (limit == 0L) chosen.limits - category else chosen.limits + (category to limit!!)
                    save(withBudget(month, BudgetSettings(plan!!, caps)))
                }
                if (custom) {
                    var choice by rememberSaveable { mutableStateOf("") }
                    when (choice) {
                        "reset" -> {
                            Caption("Сбросить доход и все лимиты выбранного месяца?")
                            Link("Сбросить настройки месяца") { save(withBudget(month, null)) }
                        }
                        "default" -> {
                            Caption("Сохранённые доход и лимиты этого месяца станут общими для всех месяцев без отдельного бюджета, включая прошедшие.")
                            Link("Применить как общие") {
                                save(copy(incomePlan = chosen.income, limits = chosen.limits).checked())
                                choice = ""
                            }
                        }
                        else -> {
                            Link("Вернуть общие настройки") { choice = "reset" }
                            if (chosen != BudgetSettings(incomePlan, limits))
                                Link("Сделать сохранённый план общим") { choice = "default" }
                        }
                    }
                    if (choice.isNotEmpty()) Link("Отмена") { choice = "" }
                }
            }
        }
        "entry","pay","early" -> operation(debt,finish,go,slot,page == "early")
        "expenses","analytics","spontaneous" -> report(page,save,go,model)
        "debts" -> debtList(go)
        "archive" -> Archive(go)
        "rates" -> if (debt != null) RateHistory(debt, save, go)
        "newRate" -> if (debt != null) NewRate(debt, finish)
        "method" -> if (debt != null) InterestMethod(debt, finish)
        "rules" -> if (debt?.card == true) CardRules(debt, finish)
        "cycle" -> if (debt?.card == true) CycleForm(debt, finish)
        "statements" -> if (debt?.card == true) Statements(debt, save, go)
        "addDebt","editDebt" -> {
            if (page=="addDebt") {
                JsonButton("Импортировать JSON")
                Title("Добавить вручную")
            }
            debtForm(debt,finish)
        }
        "debt" -> if(debt!=null) detail(debt,go,save,finish)
        "plan", "calculator" -> {
            if (openDebts.isEmpty()) {
                Text("Нет долгов для расчёта")
                Link("Добавить долг") { go("addDebt") }
            } else if (page == "plan") repaymentPlan(go, save, model)
            else calculator(id)
        }
        "calendar", "forecast", "planned", "addPlan" -> Planning(route, save, go, back, BuildConfig.DEVICE_LOGIN || space in listOf("personal", "demo"))
        "alerts" -> {
            val current = active.during(now)
            val list = remember(this) {
                openDebts.mapNotNull { d -> nextPayment(d)?.let { d to it } }.sortedBy { it.second.date }
            }
            if (space == "personal" || BuildConfig.DEVICE_LOGIN && space.startsWith("cloud:")) ReminderOptions()
            else Caption("В этом режиме системные напоминания недоступны.")
            Panel {
                Title("Сводка за месяц")
                Link("Календарь платежей") { go("calendar") }
                val configured = settings(now)
                val incomePlan = configured.income
                configured.limits.forEach { (name,limit) ->
                    val used = if(name=="Спонтанные") current.impulse() else current.filter { it.category==name }
                    if(used.expenses()>limit) Link("Превышен лимит · $name") { go("budget") }
                }
                if(incomePlan>0) current.filter { it.kind==Kind.EXPENSE && it.amount>incomePlan/10 }.forEach {
                    Text("Более 10 % плана доходов · "+it.amount.rub())
                }
            }
            if(list.isEmpty()) Text("Нет активных обязательств")
            list.forEach { (it, next) ->
                Panel {
                    metric(it.name,next.amount.rub())
                    if(next.date.toString()<today) Text("Прошла дата платежа",color=negative)
                    Link(next.date.toString().pretty()) { go("debt:"+it.id) }
                    if (it.card) graceLines(it, LocalDate.now()).filter { line ->
                        line.required > 0 && line.statement.deadline >= today
                    }.forEach { line -> metric("Льгота до " + line.statement.deadline.pretty(), money(line.required)) }
                }
            }
        }
        else -> Text("Раздел недоступен")
    }
    Unit
}

@Composable
private fun Book.operation(target: Debt?, finish:(Book)->Unit, go:(String)->Unit, slot:Int, early:Boolean) {
    val kind = if(target==null) kinds.keys.elementAt(chips(kinds.values.toList())) else Kind.PAYMENT
    if (early) Caption("Досрочный взнос уменьшит долг. Очередной платёж останется в календаре.")
    val amount = field(if(kind==Kind.ADJUSTMENT) "Изменение (+/−), ₽" else "Сумма, ₽", numeric=kind!=Kind.ADJUSTMENT).amount()
    val purchase = kind==Kind.EXPENSE || kind==Kind.REFUND
    val category = if(purchase) categories[chips(categories)] else kinds.getValue(kind)
    val sources = accounts.filterNot { it.archived }
    val cards = debts.filter { it.card && purchase }
    if(sources.isEmpty() && cards.isEmpty()) {
        Link("Добавьте действующий счёт") { go("account") }
        return
    }
    val withdrawal = kind == Kind.WITHDRAWAL
    Text(if (withdrawal) "Куда зачислить наличные" else "Счёт")
    val index = chips(sources.map { it.name } + cards.map { it.name+" · кредит" })
    val source = sources.getOrNull(index)?.id.orEmpty()
    val card = cards.getOrNull(index-sources.size)
    val to = if(kind==Kind.TRANSFER) {
        Text("Куда перевести")
        val available = sources.filterNot { it.id==source }
        if(available.isEmpty()) {
            Link("Добавьте второй счёт") { go("account") }
            return
        }
        available[chips(available.map { it.name })].id
    } else ""
    val debt = if (withdrawal) {
        val options = debts.filter { it.card }
        if (options.isEmpty()) {
            Link("Добавить кредитную карту") { go("addDebt") }
            return
        }
        Title("Откуда снять")
        Caption("Снятие увеличит остаток счёта. Заёмная часть не входит в льготный период.")
        options[chips(options.map { it.name })]
    } else if(kind==Kind.PAYMENT) {
        if(debts.none { it.card || remaining(it) > 0L }) {
            Link("Добавьте долг") { go("addDebt") }
            return
        }
        val available = debts.filter { it.card || remaining(it) > 0L }
        target ?: available[chips(available.map { it.name })]
    } else card
    if(debt!=null) metric(debt.name, remaining(debt).rub())
    val date = field("Дата", LocalDate.now().toString())
    var fee: Long? = 0L
    var onCard = false
    if (withdrawal && debt != null) key(debt.id) {
        val tariff = tariff(debt, date.date() ?: LocalDate.now())
        val available = remember(this@operation, debt, date) { date.date()?.let { freeCash(debt, it) } ?: 0L }
        val source=observations(debt.id).lastOrNull { it.data[Field.FREE]!=null || it.data[Field.FEE_RATE]!=null }?.data
        val calculated = if (source!=null) source.withdrawalFee(amount?.coerceAtLeast(0) ?: 0L,available)
            else if (debt.id in bankHistory && debt.id !in tariffs) null
            else tariff.fee(amount?.coerceAtLeast(0) ?: 0L, available)
        if (tariff.free > 0 && date.date() != null) {
            Highlight("Без комиссии на дату", money(available), positive)
            progress(available, tariff.free, positive)
            Caption("После снятия останется " + money((available - (amount ?: 0L).coerceAtLeast(0)).coerceAtLeast(0)))
        }
        val manual = field("Комиссия по чеку, ₽", numeric = true)
        fee = if (manual.isBlank()) calculated else manual.amount()
        if (calculated==null) Caption("База комиссии неизвестна. Укажите сумму по чеку, включая явный ноль.")
        else Caption("По тарифу " + money(calculated) + ". Оставьте поле пустым для расчёта по тарифу.")
        if ((fee ?: 0) > 0) {
            Text("Откуда списать комиссию")
            onCard = chips(listOf("С карты", "Со счёта")) == 0
            if (onCard) Caption("Комиссия учитывается как расход по ставке покупок.")
            if (amount != null && amount > 0) {
                metric("На счёт", money(if (onCard) amount else amount - fee!!))
                metric("К списанию с карты", money(if (onCard) amount + fee!! else amount))
            }
        }
    }
    if (kind == Kind.PAYMENT && debt != null) {
        val next = remember(this, debt) { nextPayment(debt) }
        if (next != null) Caption("По графику к " + next.date.shortRu() + " · " + money(next.amount) +
            ". Остаток взноса обновится после оплаты. Сверьте дату с банком.")
    }
    val interest = if(kind==Kind.PAYMENT) field("В том числе проценты, ₽","0",true).amount() else 0L
    val spontaneous = kind==Kind.EXPENSE && toggle("Незапланированная покупка")
    val who = people[chips(people, slot - 1)]
    val comment = field("Комментарий")
    val uuid = rememberSaveable { (if (early) "early|" else "") + java.util.UUID.randomUUID().toString() }
    var error by rememberSaveable { mutableStateOf("") }
    if(error.isNotBlank()) Text(error,color=negative)
    Action("Сохранить") {
        error = when {
            fee == null || fee!! < 0L -> "Проверьте комиссию"
            amount==null || interest==null -> "Введите сумму с точностью до копеек"
            date.date()==null || date>LocalDate.now().toString() -> "Укажите прошедшую дату или сегодня в формате ГГГГ-ММ-ДД"
            else -> try {
                val entry = Entry(kind,amount,source,date,category,who,comment,spontaneous,debt?.id.orEmpty(),to,interest,uuid)
                finish(if (withdrawal) withdraw(entry, fee!!, onCard) else post(entry))
                ""
            } catch(e: IllegalArgumentException) { e.message ?: "Проверьте данные" }
              catch (_: ArithmeticException) { "Сумма слишком велика" }
        }
    }
}

@Composable
private fun Book.history(list: List<Entry>, save: (Book)->Unit, heading: String = "История операций") {
    Title(heading)
    if(list.isEmpty()) Text("Нет операций за этот период")
    var selected by rememberSaveable { mutableStateOf("") }
    var error by rememberSaveable { mutableStateOf(false) }
    val ordered = remember(list) { list.asReversed().sortedByDescending { it.date } }
    val row: @Composable (Entry) -> Unit = { e ->
        Row(Modifier.fillMaxWidth().clickable { selected=e.id; error=false }.padding(vertical=6.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            val credit = e.kind == Kind.INCOME || e.kind == Kind.REFUND
            val icon = when {
                credit -> Icons.Rounded.ArrowDownward to positive
                e.kind == Kind.PAYMENT -> Icons.Rounded.CreditCard to primary
                e.category == "Дом" -> Icons.Rounded.Home to negative
                e.category == "Продукты" -> Icons.Rounded.ShoppingCart to primary
                e.category == "Здоровье" -> Icons.Rounded.Favorite to negative
                e.category == "Транспорт" -> Icons.Rounded.DirectionsCar to Color(0xFFCA8208)
                e.category == "Отдых" -> Icons.Rounded.Restaurant to Color(0xFF8962D9)
                else -> Icons.AutoMirrored.Rounded.ReceiptLong to primary
            }
            Icon(icon.first, null, Modifier.background(icon.second.copy(alpha=.1f), MaterialTheme.shapes.small)
                .padding(7.dp).size(20.dp), tint = icon.second)
            Column(Modifier.weight(1f)) {
                val sign = if (credit) "+" else if (e.kind == Kind.EXPENSE || e.kind == Kind.PAYMENT) "−" else ""
                metric(e.category, sign + e.amount.rub(), if(credit) positive else MaterialTheme.colorScheme.onSurface)
                Caption(listOf(e.date.pretty(),e.member,kinds.getValue(e.kind)).filter { it.isNotBlank() }.joinToString(" · "))
            }
        }
    }
    if (ordered.size > 30) {
        androidx.compose.foundation.lazy.LazyColumn(Modifier.heightIn(max = 480.dp)) {
            items(ordered.size, key = { ordered[it].id }) { row(ordered[it]) }
        }
    } else ordered.forEach { key(it.id) { row(it) } }
    val e = list.find { it.id==selected } ?: return
    var edit by rememberSaveable(e.id) { mutableStateOf(false) }
    val cashId = feeLinks.entries.firstOrNull { it.value == e.id }?.key ?: e.id
    val linked = feeLinks[cashId]
    if (edit && linked != null) {
        val cash = entries.first { it.id == cashId }
        val fee = entries.first { it.id == linked }
        AlertDialog(onDismissRequest = { edit = false }, title = { Title("Снятие и комиссия") },
            text = { Column(Modifier.verticalScroll(rememberScrollState())) {
                val amount = field("Сумма, ₽", cash.amount.input(), true).amount()
                val charge = field("Комиссия по чеку, ₽", fee.amount.input(), true).amount()
                val date = field("Дата", cash.date)
                val note = field("Комментарий", cash.comment)
                submit("Сохранить обе записи", amount != null && charge != null && date.date() != null &&
                    date <= LocalDate.now().toString()) {
                    save(correctWithdrawal(cash, fee, amount!!, charge!!, date, note))
                    selected = ""
                }
            } }, confirmButton = { Link("Назад") { edit = false } })
        return
    }
    if (edit) {
        AlertDialog(onDismissRequest = { edit = false }, title = { Title("Изменить операцию") },
            text = { Column(Modifier.verticalScroll(rememberScrollState())) {
                val amount = field("Сумма, ₽", e.amount.input(), true).amount()
                val date = field("Дата", e.date)
                val note = field("Комментарий", e.comment)
                val category = if (e.kind in listOf(Kind.EXPENSE, Kind.REFUND))
                    categories[chips(categories, categories.indexOf(e.category))] else e.category
                val interest = if (e.kind == Kind.PAYMENT) field("Проценты, ₽", e.interest.input(), true).amount() else 0L
                submit("Сохранить изменения", amount != null && interest != null && date.date() != null &&
                    date <= LocalDate.now().toString()) {
                    save(revise(e, e.copy(amount = amount!!, date = date, comment = note, category = category, interest = interest!!)))
                    selected = ""
                }
            } }, confirmButton = { Link("Назад") { edit = false } })
        return
    }
    AlertDialog(
        onDismissRequest={selected=""},title={Text(e.category+" · "+e.amount.rub())},
        text={ Column(Modifier.verticalScroll(rememberScrollState())) {
            if (e.id !in feeLinks && e.id !in feeLinks.values && e.kind != Kind.WITHDRAWAL && !e.id.startsWith("plan|"))
                Link("Изменить операцию") { edit = true }
            revisions.filter { it.id == e.id }.asReversed().forEach {
                Caption("Было · " + it.date.pretty() + " · " + it.category + " · " + money(it.amount) + " " + it.comment)
            }
            Text(e.comment)
            accounts.find { it.id==e.accountId }?.let { Text(it.name) }
            debts.find { it.id==e.debtId }?.let { Text(it.name) }
            if(e.kind==Kind.PAYMENT) Text("Основной долг "+(e.amount-e.interest).rub()+" · проценты "+e.interest.rub())
            if (e.id in feeLinks || e.id in feeLinks.values) {
                Link("Изменить снятие и комиссию") { edit = true }
                Text("Снятие и комиссия будут отменены вместе.")
            } else if(e.kind == Kind.EXPENSE) {
                Text(if(e.spontaneous) "Незапланированная покупка" else "Плановая покупка")
                Link("Изменить отметку") {
                    save(copy(entries = entries.map {
                        if (it.id == e.id) it.copy(spontaneous = !e.spontaneous) else it
                    }, revisions = revisions + e).checked())
                    selected = ""
                }
            }
            if(error) Text("Отмена нарушит ограничения долга",color=negative)
        } },
        dismissButton={TextButton({selected=""}) { Text("Закрыть") }},
        confirmButton={TextButton({
            try { save(cancel(e.id)); selected="" } catch (_: IllegalArgumentException) { error=true }
        }) { Text("Отменить операцию",color=negative) }}
    )
}

@Composable
private fun breakdown(rows: List<Entry>, centerTotal: Boolean = false, select: ((List<String>) -> Unit)? = null) {
    val totals = rows.groupBy { it.category }.mapValues { it.value.expenses() }
        .filterValues { it > 0 }.toList().sortedByDescending { it.second }
    val sum = totals.sumOf { it.second }
    val net = rows.expenses()
    if(sum <= 0) {
        if(centerTotal) total("Расходы", net)
        return
    }
    val colors = listOf(primary, positive, Color(0xFFFFB540), Color(0xFF9372E8), Color(0xFFEA767D), Color(0xFF74CBDE))
    val segments = if (totals.size <= colors.size) totals else
        totals.take(5) + ("Остальные" to totals.drop(5).sumOf { it.second })
    fun choose(index: Int) {
        select?.invoke(if (index == 5 && totals.size > 6) totals.drop(5).map { it.first }
            else listOf(segments[index].first))
    }
    val label = net.rub()
    val fontScale = androidx.compose.ui.platform.LocalDensity.current.fontScale
    val inRing = centerTotal && label.length * fontScale <= 11
    if(centerTotal && !inRing) total("Расходы", net)
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val compact = maxWidth < 275.dp || fontScale > 1.25f
        val ring: @Composable () -> Unit = {
            Box(Modifier.size(if (compact) 158.dp else 134.dp), contentAlignment = Alignment.Center) {
                Canvas(Modifier.fillMaxSize().semantics { contentDescription = "Диаграмма по категориям" }.padding(9.dp).pointerInput(segments, select) {
                    if (select != null) detectTapGestures { point ->
                        val x = point.x - size.width / 2f
                        val y = point.y - size.height / 2f
                        if (kotlin.math.abs(kotlin.math.hypot(x, y) - size.width / 2f) <= 14.dp.toPx()) {
                            var angle = (Math.toDegrees(kotlin.math.atan2(y, x).toDouble()) + 450) % 360
                            for ((i, part) in segments.withIndex()) {
                                angle -= 360.0 * part.second / sum
                                if (angle <= 0) { choose(i); break }
                            }
                        }
                    }
                }) {
                    var start = -90f
                    segments.forEachIndexed { index, (_,amount) ->
                        val degrees = 360f * amount / sum
                        val gap = if (segments.size == 1) 0f else minOf(1.5f, degrees / 5)
                        drawArc(colors[index], start, degrees-gap, false, style = Stroke(16.dp.toPx()))
                        start += degrees
                    }
                }
                if(inRing) Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Caption("Расходы")
                    Text(label, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
        val legend: @Composable () -> Unit = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                segments.forEachIndexed { index,(name,value) ->
                    Row(Modifier.clickable(enabled = select != null) { choose(index) }.heightIn(min = 32.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Box(Modifier.size(9.dp).clip(CircleShape).background(colors[index]))
                        Text(name, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                        Text(percent(value,sum), style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
        }
        if(compact) Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            ring()
            legend()
        } else Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            ring()
            Box(Modifier.weight(1f)) { legend() }
        }
    }
    if (sum != net) Caption("Доли рассчитаны по категориям с положительными расходами. Итог учитывает все возвраты.")
}

@Composable
private fun Book.report(page:String, save:(Book)->Unit, go:(String)->Unit, model: BalanceModel?) {
    val tab = if(page=="analytics") chips(listOf("Расходы","Доходы","Долги","Баланс")) else 0
    val m = monthPicker()
    val impulse = page=="spontaneous"
    var filters by rememberSaveable { mutableStateOf(false) }
    val who = if(page != "expenses" || filters) chips(listOf("Вместе")+people) else 0
    val filter = if(page=="expenses" && filters) chips(listOf("Все категории")+categories) else 0
    val query = if(page=="expenses" && filters) field("Поиск") else ""
    var selection by rememberSaveable(m.toString(), who, filter, query) { mutableStateOf<List<String>>(emptyList()) }
    val request = ReportFilter(m, tab, people.getOrNull(who - 1), categories.getOrNull(filter - 1),
        query, impulse, page != "expenses", YearMonth.now())
    val data = if (model == null || entries.size < 1000) {
        remember(this, request) { reportData(request) }
    } else key(this, request) {
        produceState<ReportData?>(null) { value = model.report(this@report, request) }.value
    }
    if (data == null) {
        LinearProgressIndicator(Modifier.fillMaxWidth())
        return
    }
    val list = data.rows
    fun value(period: YearMonth) = data.values.getValue(period)
    Panel {
        if (page != "expenses") total(if(impulse) "Незапланированные покупки" else listOf("Расходы","Доходы","Платежи по долгам",if (who == 0) "Собственный капитал" else "Изменение собственных средств")[tab],value(m))
        if(impulse) metric("Доля покупок",percent(value(m),data.purchases))
        if(page!="expenses") metric("Предыдущий месяц",value(m.minusMonths(1)).rub())
        if (page == "expenses") breakdown(list, true) { selection = it }
        else if (impulse) breakdown(list)
        if (page == "analytics" && tab == 0) {
            val average = data.average
            metric("В среднем за 6 мес.", money(average))
        }
        if(tab==2) {
            metric("Долговая нагрузка по платежам",percent(value(m),list.income()))
            if(who==0) {
                val before = data.before
                val after = data.after
                metric("Долги на начало периода",before.rub())
                metric("К концу периода",after.rub())
                metric("Изменение",(after-before).rub(),if(after>before) negative else positive)
            }
        }
        if (tab == 3 && who == 0) {
            metric("Изменение баланса", money(data.change))
            Link("Прогноз по дням") { go("forecast") }
        }
    }
    if(page=="expenses") {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(Modifier.weight(1f)) { Action("Добавить расход") { go("entry") } }
            IconButton({ filters = !filters }, Modifier.background(MaterialTheme.colorScheme.surface, CircleShape)) {
                Icon(if(filters) Icons.Rounded.Close else Icons.Rounded.Tune,
                    if(filters) "Сбросить фильтры" else "Поиск и фильтры", tint = primary)
            }
        }
        var showAll by rememberSaveable { mutableStateOf(false) }
        Panel {
            val recent = list.filter { it.kind == Kind.EXPENSE || it.kind == Kind.REFUND }
                .asReversed().sortedByDescending { it.date }.take(5).asReversed()
            if (selection.isNotEmpty()) {
                Link("Все категории") { selection = emptyList() }
                history(list.filter { it.category in selection && it.kind in listOf(Kind.EXPENSE, Kind.REFUND) },
                    save, selection.joinToString())
            } else {
                if(showAll) history(list, save) else history(recent, save, "Последние траты")
                Link(if(showAll) "Только последние траты" else "Все операции за месяц") { showAll = !showAll }
            }
        }
        Link("Спонтанные покупки") { go("spontaneous") }
        return
    } else {
        Trends(m, tab, impulse, data.chart, who == 0)
        if (page == "analytics") {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                Link("Здоровье семьи") { go("health") }
                Link("Анализ расходов") { go("spending") }
            }
        }
        if (page == "analytics" && tab == 0) {
            Panel {
                Title("Структура расходов")
                breakdown(list)
            }
        }
        if(impulse) Link("Изменить лимит в бюджете") { go("budget") }
    }
    history(if(page!="analytics") list else list.filter { when(tab) {
        0 -> it.kind==Kind.EXPENSE || it.kind==Kind.REFUND
        1 -> it.kind==Kind.INCOME
        2 -> it.kind==Kind.PAYMENT
        else -> true
    } },save)
}

@Composable
private fun Book.debtForm(old:Debt?, finish:(Book)->Unit) {
    val types = listOf("Кредит","Ипотека","Автокредит","Кредитная карта","Рассрочка","Заём","Прочее")
    var type by rememberSaveable { mutableStateOf(old?.type.orEmpty()) }
    if(type.isEmpty()) {
        Title("1 из 2 · Вид обязательства")
        types.forEach { option -> Link(option) { type=option } }
        return
    }
    val card = type=="Кредитная карта"
    if(old==null) Link("2 из 2 · $type · изменить") { type="" } else Title(type)
    val name = field("Название",old?.name.orEmpty())
    val bank = field("Банк или кредитор",old?.bank.orEmpty())
    Text("Владелец")
    val owner = people[chips(people,people.indexOf(old?.owner))]
    val initial = field(if(card) "Кредитный лимит, ₽" else "Первоначальная сумма, ₽",
        old?.let { if(card) it.limit.input() else it.initial.input() }.orEmpty(),true).amount()
    val opening = old?.opening ?: field("Текущая задолженность, ₽",numeric=true).amount()
    if (old != null && contract(old).steps.isNotEmpty()) Caption("Базовые ставки действуют до первой даты из раздела «История ставок».")
    val rate = field(if(card) "Покупки, % годовых" else "Годовая ставка, %",old?.rate?.takeIf { it>=0 }?.toLong()?.input().orEmpty(),true).amount()
    val cashRate = if(card) field("Снятие наличных, % (если известно)",old?.cashRate?.toLong()?.input().orEmpty(),true) else ""
    val payment = field(if(card) "Минимальный платёж, ₽" else "Ежемесячный платёж, ₽",old?.payment?.input().orEmpty(),true).amount()
    val due = field("Ближайший платёж",old?.due?.takeIf { it!=UNKNOWN_DATE } ?: LocalDate.now().plusMonths(1).toString())
    val opened = field("Дата открытия (ГГГГ-ММ-ДД)", debtStarts[old?.id].orEmpty())
    val firstRecord = old?.let { debt -> entries.filter { it.debtId == debt.id }.minOfOrNull { it.date } }
    val validDate = opened.isEmpty() || (opened.length == 10 && opened.date()?.year in 1..9999 &&
        opened <= due && opened <= LocalDate.now().toString() && (firstRecord == null || opened <= firstRecord))
    if (validDate) Caption("Необязательно. До открытия долг не учитывается на графике.")
    else Text("Проверьте дату. Она не может быть позже сегодня, первого платежа или операции.", color = negative)
    val grace = if(card) field("Льготный период до (ГГГГ-ММ-ДД)",old?.grace.orEmpty()) else ""
    val graceSince = if (card) field("Дата выписки (необязательно)", old?.graceSince.orEmpty()) else ""
    if (card) Caption("Укажите дату выписки, чтобы учесть последующие погашения. Без даты вводите оставшуюся сумму вручную.")
    val graceAmount = if (card) field(
        if (graceSince.isBlank()) "Осталось для льготы, ₽" else "Для льготы по выписке, ₽",
        old?.graceAmount?.input() ?: "0", true
    ).amount() else 0L
    val current = old?.let { remaining(it) } ?: opening
    val valid = validDate && name.isNotEmpty() && initial!=null && initial>0 && opening!=null && opening>=0 &&
        current!=null && current in 0..initial && (card || opening<=initial) &&
        rate!=null && rate in 0L..100000L && (cashRate.isBlank() || (cashRate.amount() ?: -1L) in 0L..100000L) &&
        payment!=null && payment>0 && due.date()!=null && due.length==10 &&
        (grace.isBlank() || (grace.length == 10 && grace.date() != null)) &&
        (graceSince.isBlank() || (graceSince.length == 10 && graceSince.date()!=null &&
            graceSince <= LocalDate.now().toString() && graceSince <= grace)) &&
        graceAmount != null && graceAmount >= 0 && (grace.isNotBlank() || graceAmount == 0L)
    submit("Сохранить",valid) {
        val item=Debt(name,initial!!,opening!!,rate!!.toInt(),payment!!,due,type,bank,owner,
            if(card) initial else 0L,grace,graceAmount!!,cashRate=cashRate.amount()?.toInt(),graceSince=graceSince)
        val updated = if (old == null) item else item.copy(id = old.id)
        finish(withDebt(updated, opened))
    }
}

@Composable
private fun Debt.icon(color: Color) {
    val symbol = when {
        card -> Icons.Rounded.CreditCard
        type == "Автокредит" -> Icons.Rounded.DirectionsCar
        type == "Ипотека" -> Icons.Rounded.Home
        else -> Icons.Rounded.AccountBalance
    }
    Icon(symbol, type, Modifier.background(color.copy(alpha=.12f), MaterialTheme.shapes.small).padding(8.dp), tint=color)
}

@Composable
private fun Book.detail(d: Debt, go: (String) -> Unit, save: (Book) -> Unit, finish: (Book) -> Unit) {
    val balance = remaining(d)
    val color = if (d.card) Color(0xFF9363D8) else primary
    val today = LocalDate.now()
    BankSummary(d)
    val grace = remember(this, d, today) { if (d.card) graceStatus(d, today) else null }
    Panel {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            d.icon(color)
            Column(Modifier.weight(1f)) {
                Title(d.name)
                Caption(listOf(d.type, d.bank, d.owner).filter { it.isNotBlank() }.joinToString(" · "))
            }
            IconButton({ go("editDebt:"+d.id) }) {
                Icon(Icons.Rounded.Edit, "Изменить параметры и дату", tint = primary)
            }
        }
        debtStarts[d.id]?.let { Caption("Дата открытия · " + it.pretty()) }
        total("Текущая задолженность", liability(d))
        if (snapshot(d.id)?.data?.principal==null && d.id in bankHistory) {
            Caption("Разбивка остатка не подтверждена")
        } else if (d.card && d.limit>0) {
            progress(availableCredit(d), d.limit, color)
            metric("Доступно из " + d.limit.rub(), percent(availableCredit(d), d.limit))
            val split = cardBalance(d)
            if (d.id !in bankHistory) MetricPair("Долг за покупки", money(split.purchases), "Долг за снятия", money(split.cash))
            if (split.cash > 0) Caption((if (contract(d).cashFirst) "Сначала погашаются снятия. " else "Сначала погашаются покупки. ") +
                if (effective(d).cashRate == null) "Для снятий применена ставка покупок." else "Снятия рассчитаны по отдельной ставке.")
            MetricPair("Доступный кредит", availableCredit(d).rub(), "Свои средства", ownOnCard(d).rub())
        } else if (!d.card && d.initial>0) {
            progress(d.initial-balance, d.initial, positive)
            metric("Погашено из " + d.initial.rub(), percent(d.initial-balance, d.initial), positive)
        }
        HorizontalDivider()
        if (balance > 0) {
            val next = remember(this@detail, d, today) { nextPayment(d, today) }
            if (next != null) {
                MetricPair(if (d.card) "Минимум" else "К оплате", next.amount.rub(), "Ближайшая дата", next.date.toString().pretty())
                if (next.date < today) Text("Срок прошёл · сверьте оплату", color = negative)
                val schedule=imports.lastOrNull { it.debtId==d.id && it.estimated(next.date.toString()) }
                if (schedule!=null) Caption("Расчётный платёж. Сверьте его с графиком банка.")
                else if (next.date.toString() != d.due) Caption("Следующая дата с учётом графика и оплат.")
            }
        }
        if (!rateKnown(d)) Caption("Ставка не указана") else if (d.card) MetricPair("Ставка по покупкам", effective(d).rate.toLong().input()+" %",
            "Снятие наличных", effective(d).cashRate?.let { it.toLong().input()+" %" } ?: "Не указана")
        else metric("Годовая ставка", effective(d).rate.toLong().input()+" %")
        if (d.card && (d.id !in bankHistory || fact(d.id,Field.FREE)!=null)) metric("Снятие без комиссии", money(freeCash(d, today)))
    }
    if (balance > 0) Action("Внести платёж") { go("pay:"+d.id) }
    if (d.card) Panel {
        Title("Льготный период")
        Link("Все выписки") { go("statements:" + d.id) }
        if (grace == null) {
            if (d.grace.isNotBlank()) metric("Дата окончания", d.grace.pretty())
            Link("Указать условия из выписки") { go("editDebt:"+d.id) }
        }
        else {
            val state = when {
                grace.covered -> "Сумма покрыта"
                grace.expired -> "Срок прошёл"
                grace.daysLeft == 0L -> "Сегодня"
                else -> "Осталось дней · " + grace.daysLeft
            }
            if (grace.expired && !grace.covered) Caption("Прогноз предварительный. Уточните начисления после потери льготы в банке.")
            if (!grace.covered && !grace.expired && statements.any { it.cardId == d.id }) Caption("Ближайшая выписка с остатком")
            metric("До " + grace.deadline.pretty(), state, if (grace.expired && !grace.covered) negative else positive)
            if (!grace.expired && !grace.covered) {
                MetricPair("По выписке", grace.required.rub(), "Сверх минимумов", grace.additional.rub())
            }
            if (!grace.expired && !grace.covered) {
                val options = remember(this@detail, d, today) { cardOptions(d, today) }
                if (options != null) options.CardBreakdown()
                else Caption("Для сравнения обновите ближайшую дату и сумму минимального платежа.")
            }
            val since = graceLines(d, today).first { it.statement.deadline == grace.deadline }.statement.since
            Caption(if (since.isEmpty()) "Сумма обновляется вручную. Сверьте её с банком."
                else "Учтены погашения основного долга с " + since.pretty() + ". Сверьте сумму с банком.")
        }
    }
    Panel {
        if (d.card) Link("Тариф и порядок погашения") { go("rules:" + d.id) }
        Link("Начисление · " + if (billing(d).daily) "по дням" else "по месяцам") { go("method:" + d.id) }
        Link("История ставок") { go("rates:" + d.id) }
    }
    if (balance > 0) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            Link("Досрочное погашение") { go("early:"+d.id) }
            Link("Калькулятор") { go("calculator:"+d.id) }
        }
        Panel {
            Title("Предварительный график")
            val preserve = grace != null && !grace.expired && !grace.covered && chips(listOf("Со льготой", "Без льготы")) == 0
            val rows = remember(this@detail, d, preserve, today) {
                forecast(d, today, preserve)
            }
            if (rows.isEmpty()) Caption("Уточните дату, ставку и платёж для расчёта")
            else {
                MetricPair("Дата закрытия", rows.last().date.pretty(), "Будущие проценты", rows.sumOf { it.interest }.rub())
                if (preserve) Caption("При внесении сумм по всем действующим выпискам в срок.")
                Caption("Оценка без новых покупок и комиссий.")
                if (toggle("Показать платежи")) installmentList(rows)
            }
        }
    }
    val prior = priorTerms.filter { it.id == d.id }
    if (prior.isNotEmpty() && toggle("Предыдущие условия")) prior.asReversed().forEach {
        metric(if(it.due==UNKNOWN_DATE) "Срок неизвестен" else it.due.pretty(), (if(it.payment>0) it.payment.rub() else "Платёж неизвестен") + if(it.rate>=0) " · " + it.rate.toLong().input() + " %" else "")
    }
    Panel { history(active.filter { it.debtId == d.id }, save) }
    var deleting by remember(this,d.id) { mutableStateOf(false) }
    val label=if (d.card) "Удалить кредитную карту" else "Удалить кредит"
    TextButton(onClick={ deleting=true }) { Text(label,color=negative) }
    if (deleting) AlertDialog(
        onDismissRequest={ deleting=false },
        title={ Text("$label?") },
        text={
            Column {
                Text("«"+d.name+"» · "+money(liability(d)))
                Text("Договор, график и условия исчезнут из книги на всех устройствах. Проведённые операции останутся в журнале. Отменить удаление нельзя.")
                if (d.card && ownOnCard(d)>0) Text("Собственные средства карты исключатся из сводки · "+money(ownOnCard(d)))
            }
        },
        dismissButton={ Link("Отмена") { deleting=false } },
        confirmButton={ TextButton(onClick={ deleting=false; finish(removeDebt(d)) }) { Text("Удалить",color=negative) } }
    )
}

@Composable
private fun installmentList(rows: List<Installment>) {
    var count by rememberSaveable { mutableIntStateOf(12) }
    rows.take(count).forEach {
        metric(it.date.pretty(), it.payment.rub())
        if (it.extra > 0) Caption("В том числе доплата " + it.extra.rub())
        Caption("Проценты " + it.interest.rub() + " · остаток " + it.remaining.rub())
    }
    if (rows.size > count) Link("Показать ещё") { count += 12 }
}

@Composable
private fun Book.repaymentPlan(go: (String) -> Unit, save: (Book) -> Unit, model: BalanceModel?) {
    val day = LocalDate.now()
    val strategy = Strategy.entries[chips(listOf("Лавина","Снежный ком","Вручную","Комбинация"), columns = 2)]
    val open = openDebts.map { it.id }
    var order by rememberSaveable(open, customOrder) {
        mutableStateOf((customOrder + open).distinct().filter { it in open })
    }
    Panel {
        Row(Modifier.fillMaxWidth().background(positive.copy(alpha = .08f), MaterialTheme.shapes.medium)
            .padding(12.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Icon(Icons.Rounded.RocketLaunch, null, tint = positive)
            Column {
                Title("Порядок досрочных взносов")
                Caption(when (strategy) {
                    Strategy.AVALANCHE -> "Сначала долги с высокой ставкой."
                    Strategy.SNOWBALL -> "Сначала долги с небольшим остатком."
                    Strategy.HYBRID -> "Приоритет учитывает ставку и остаток."
                    Strategy.CUSTOM -> "Нажмите на долг, чтобы поднять его на первое место."
                })
            }
        }
        val presets = listOf(100000L, 500000L, 1000000L, 2000000L)
        val choice = chips(listOf("Своя сумма") + presets.map(::money))
        val extra = if (choice == 0) field("Дополнительно в месяц, ₽", "0", true).amount() else presets[choice - 1]
        val plans = if (model == null || entries.size < 1000) {
            remember(this@repaymentPlan, strategy, order, extra, day) {
                val base = plan(strategy, 0, order, today = day)
                base to if (extra == 0L) base else extra?.let { plan(strategy, it, order, today = day) }
            }
        } else key(this@repaymentPlan, strategy, order, extra, day) {
            produceState<Pair<Plan?,Plan?>?>(null) {
                value = model.plans(this@repaymentPlan, strategy, order, extra, day)
            }.value
        }
        if (plans == null) {
            LinearProgressIndicator(Modifier.fillMaxWidth())
            return@Panel
        }
        val (baseline, result) = plans
        if (baseline == null || result == null) Text("Уточните платежи и сумму взноса", color = negative)
        else {
            Title("Прогноз погашения")
            MetricPair("Без доплат", baseline.end.pretty(), "С доплатами", result.end.pretty())
            metric("Итого процентов", result.interest.rub())
            metric("Первый месяц", result.timeline.first().payment.rub())
            metric("Сокращение срока", (baseline.timeline.size - result.timeline.size).toString() + " мес.")
            result.order.forEachIndexed { index, d ->
                if (index > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = .5f))
                Row(Modifier.fillMaxWidth().clickable {
                    if (strategy == Strategy.CUSTOM) {
                        val updated = listOf(d.id) + order.filterNot { it == d.id }
                        order = updated
                        save(withOrder(updated))
                    }
                    else go("debt:"+d.id)
                }.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    InfoBadge(index + 1)
                    d.icon(if (d.card) Color(0xFF9363D8) else primary)
                    Column(Modifier.weight(1f)) {
                        metric(d.name, remaining(d).rub())
                        Caption(d.type + " · " + effective(d).rate.toLong().input() + " %")
                    }
                }
            }
            HorizontalDivider()
            val line = listOf(totalDebt) + result.timeline.map { it.remaining }
            val ink = primary
            Canvas(Modifier.fillMaxWidth().height(78.dp).semantics { contentDescription = "Остаток долга по месяцам" }) {
                fun point(i: Int) = Offset(size.width * i / line.lastIndex, size.height * (1f - line[i].toFloat() / line.first()))
                for (i in 1..line.lastIndex) drawLine(ink, point(i-1), point(i), 2.dp.toPx())
            }
            if (toggle("Сравнить доплаты")) {
                var variants by remember(this@repaymentPlan, strategy, order) {
                    mutableStateOf<List<Pair<Long, Plan?>>>(emptyList())
                }
                LaunchedEffect(this@repaymentPlan, strategy, order) {
                    variants = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                        presets.map { it to plan(strategy, it, order, today = day) }
                    }
                }
                variants.forEach { (add, plan) ->
                    if (plan != null) {
                        metric("+ " + money(add), plan.end.pretty())
                        Caption("Проценты · " + money(plan.interest))
                    }
                }
            }
            if (extra != 0L) savings(baseline.interest - result.interest)
            else Caption("Укажите ежемесячную доплату, чтобы увидеть экономию.")
            if (toggle("График по месяцам")) {
                var count by rememberSaveable { mutableIntStateOf(12) }
                result.timeline.take(count).forEach {
                    metric(it.date.pretty(), it.payment.rub())
                    Caption("Проценты " + it.interest.rub() + " · остаток " + it.remaining.rub())
                }
                if (result.timeline.size > count) Link("Показать ещё") { count += 12 }
            }
        }
        Caption("Оценка по ставкам договора без льгот, будущих комиссий и страховок.")
    }
    Link("Калькулятор досрочного погашения") { go("calculator") }
}

@Composable
private fun savings(amount: Long) {
    if (amount > 0) Highlight("Экономия на процентах", amount.rub(), positive)
    else if (amount == 0L) Caption("Проценты не изменятся")
    else Highlight("Дополнительные проценты", money(-amount), negative)
}

@Composable
private fun Book.calculator(id: String) {
    val options = openDebts
    val d = options[chips(options.map { it.name }, options.indexOfFirst { it.id == id }.coerceAtLeast(0))]
    key(d.id) {
        Panel {
            metric("Остаток", remaining(d).rub())
            val amount = field("Разовый взнос, ₽", numeric = true)
            val date = field("Дата внесения", maxOf(nextPayment(d)?.date?.toString() ?: d.due, LocalDate.now().toString()))
            val reduce = chips(listOf("Сократить срок", "Снизить платёж")) == 1
            Caption("Предварительный расчёт по ставкам договора без льгот, будущих комиссий и страховок.")
            val scenarios = remember(this@calculator, d, amount, date) {
                amount.amount()?.let { earlyOptions(d, it, date) }
            }
            val comparison = if (reduce) scenarios?.lower else scenarios?.shorter
            if (amount.isBlank()) Caption("Укажите сумму досрочного платежа для сравнения.")
            else if (comparison == null) Text(
                "Дата в формате ГГГГ-ММ-ДД должна быть не раньше сегодняшнего дня и начала расчётного периода, до последнего платежа. Проверьте сумму с учётом начисленных процентов.",
                color = negative
            ) else {
                HorizontalDivider()
                Title("Прогноз погашения")
                MetricPair("Было", comparison.before.last().date.pretty(), "Стало", comparison.after.last().date.pretty())
                metric("Учтено из взноса", comparison.applied.rub())
                metric("Следующий платёж", comparison.nextPayment.rub())
                metric("Сокращение срока", comparison.monthsSaved.toString()+" мес.")
                savings(comparison.savings)
                scenarios?.SideBySide()
                if (toggle("Сравнить графики")) {
                    val original = chips(listOf("Исходный", "С доплатой")) == 0
                    key(original) { installmentList(if (original) comparison.before else comparison.after) }
                }
            }
        }
    }
}

/** Собственные средства на начало месяца и конец каждого прошедшего дня. */
@Composable
internal fun balanceLine(values: List<Long>) {
    if (values.size < 2) return
    val color = if(values.last() >= values.first()) positive else negative
    Canvas(Modifier.fillMaxWidth().height(32.dp)) {
        val low = values.min()
        val range = values.max().toDouble() - low
        val path = Path()
        val points = values.mapIndexed { i, amount ->
            val x = size.width*i/values.lastIndex
            val y = if(range==0.0) size.height/2 else size.height*(1f-((amount.toDouble()-low)/range).toFloat())
            Offset(x,y)
        }
        path.moveTo(0f,points.first().y)
        points.zipWithNext { a,b ->
            val mid = (a.x+b.x)/2
            path.cubicTo(mid,a.y,mid,b.y,b.x,b.y)
        }
        drawPath(path,color,style=Stroke(2.dp.toPx()))
        path.lineTo(size.width,size.height)
        path.lineTo(0f,size.height)
        path.close()
        drawPath(path,Brush.verticalGradient(listOf(color.copy(alpha=.2f),Color.Transparent)))
    }
}

@Composable
private fun Book.debtList(go: (String) -> Unit) {
    val filter = chips(listOf("Все", "Кредиты", "Карты", "Займы"))
    var sorting by rememberSaveable { mutableIntStateOf(0) }
    var expanded by remember { mutableStateOf(false) }
    val stacked = androidx.compose.ui.platform.LocalDensity.current.fontScale > 1.15f ||
        androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp < 360 || totalDebt.rub().length > 13
    Panel {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (stacked) Column(Modifier.weight(1f)) {
                Caption("Общая задолженность")
                Title(totalDebt.rub())
                Caption("Ср. ставка · " + (if (debts.any { !rateKnown(it) }) "нет данных" else weightedRate.toLong().input()+" %"))
            } else Row(Modifier.weight(1f)) {
                Column(Modifier.weight(1.7f)) {
                    Caption("Общая задолженность")
                    Text(totalDebt.rub(), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                }
                Column(Modifier.weight(1f).background(positive.copy(alpha=.09f), MaterialTheme.shapes.small).padding(7.dp)) {
                    Caption("Ср. ставка")
                    Text((if (debts.any { !rateKnown(it) }) "нет данных" else weightedRate.toLong().input()+" %"), color = positive, fontWeight = FontWeight.Bold)
                }
            }
            Box {
                IconButton({ expanded = true }) { Icon(Icons.AutoMirrored.Rounded.Sort, "Сортировка", tint = primary) }
                DropdownMenu(expanded, { expanded = false }) {
                    listOf("По дате", "По ставке", "По остатку", "По приоритету").forEachIndexed { index, text ->
                        DropdownMenuItem(
                            text = { Text(text, color = if(sorting == index) primary else MaterialTheme.colorScheme.onSurface) },
                            onClick = { sorting = index; expanded = false }
                        )
                    }
                }
            }
        }
    }
    val day = LocalDate.now()
    val due = remember(this, day) { debts.associateWith { nextPayment(it, day) } }
    val visible = remember(this, day, filter, sorting) {
        val sorted = when(sorting) {
            1 -> debts.sortedByDescending { effective(it).rate }
            2 -> debts.sortedByDescending { remaining(it) }
            3 -> (plan(Strategy.AVALANCHE)?.order.orEmpty() + debts).distinct()
            else -> debts.sortedBy { due[it]?.date ?: LocalDate.MAX }
        }
        sorted.filter { it.card || liability(it) > 0 }.filter { when(filter) {
            1 -> !it.card && it.type != "Заём"
            2 -> it.card
            3 -> it.type == "Заём"
            else -> true
        } }
    }
    if (visible.isEmpty()) Caption("В этой группе нет долгов")
    else Panel {
        visible.forEachIndexed { index, d ->
            if(index > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = .45f))
            val balance = remaining(d)
            val color = if (d.card) Color(0xFF9363D8) else primary
            Row(Modifier.fillMaxWidth().clickable { go("debt:"+d.id) }.padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                d.icon(color)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    if (stacked || d.name.length > 14 || balance.rub().length > 13) {
                        Title(d.name)
                        Text(liability(d).rub(), fontWeight = FontWeight.Bold)
                    } else Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(d.name, Modifier.weight(1f), fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(liability(d).rub(), fontWeight = FontWeight.Bold)
                    }
                    val amount = if(d.card) availableCredit(d) else d.initial - balance
                    val limit = if(d.card) d.limit else d.initial
                    val label = if(d.card) "Доступно" else "Погашено"
                    Caption((if (limit>0) limit.rub()+"  ·  " else "") + if (rateKnown(d)) effective(d).rate.toLong().input()+" %" else "Ставка неизвестна")
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (limit>0) Box(Modifier.weight(1f).semantics { contentDescription = label + " " + percent(amount, limit) }) {
                            progress(amount, limit, if (d.card) primary else positive)
                        }
                        if (limit>0) Caption(label + " " + percent(amount, limit))
                    }
                    val next = due[d]
                    if (balance == 0L) Text("Нет долга", color = positive)
                    else if (next != null) {
                        val late = next.date < LocalDate.now()
                        Text((if (late) "Срок прошёл · " else "К ") + next.date.shortRu() + " · " + money(next.amount),
                            style = MaterialTheme.typography.bodyMedium, color = if (late) negative else primary)
                    }
                    if (d.card) {
                        val grace = remember(this@debtList, d) { graceStatus(d) }
                        if(d.limit>0 && (d.id !in bankHistory || snapshot(d.id)?.data?.principal!=null)) Caption("Доступно " + money(availableCredit(d)) +
                            if (grace == null || grace.expired) "" else " · Для льготы " + money(grace.required))
                    }
                }
            }
        }
    }
    Action("Добавить долг") { go("addDebt") }
    JsonButton()
    Link("История и отмена импорта") { go("import") }
    OutlinedButton({ go("plan") }, Modifier.fillMaxWidth().heightIn(min = 48.dp), shape = MaterialTheme.shapes.medium) {
        Icon(Icons.AutoMirrored.Rounded.TrendingDown, null)
        Spacer(Modifier.width(8.dp))
        Text("План погашения")
    }
    Link("Архив кредитов · " + archivedLoans().size) { go("archive") }
    Link("Календарь платежей") { go("calendar") }
}
