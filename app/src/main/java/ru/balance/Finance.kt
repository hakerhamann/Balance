package ru.balance

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.material.icons.Icons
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
import ru.balance.domain.*
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.*
import java.time.format.DateTimeFormatter
import java.util.Locale

private val ru = Locale.forLanguageTag("ru-RU")
private val positive @Composable get() = if (MaterialTheme.colorScheme.surface == Color.White) Positive else Color(0xFF62D6A4)
private val negative @Composable get() = MaterialTheme.colorScheme.error
private val primary @Composable get() = MaterialTheme.colorScheme.primary

private fun Long.rub() = money(this)
private fun Long.input() = BigDecimal.valueOf(this, 2).stripTrailingZeros().toPlainString()
private fun String.amount() = parseMoney(this)
private fun String.date() = runCatching { LocalDate.parse(this) }.getOrNull()
private fun String.pretty() = date()?.format(DateTimeFormatter.ofPattern("d MMM yyyy", ru)) ?: this

private fun percent(a: Long, b: Long): String =
    if (b <= 0) "—" else a.toBigDecimal().movePointRight(2).divide(b.toBigDecimal(), 1, RoundingMode.HALF_UP).toPlainString() + " %"

@Composable
private fun field(label: String, initial: String = "", numeric: Boolean = false): String {
    var value by rememberSaveable { mutableStateOf(initial) }
    OutlinedTextField(
        value, { value = it.take(100) }, Modifier.fillMaxWidth(),
        singleLine = true, label = { Text(label) },
        keyboardOptions = KeyboardOptions(keyboardType = if (numeric) KeyboardType.Decimal else KeyboardType.Text),
        shape = MaterialTheme.shapes.medium
    )
    return value.trim()
}

@Composable
private fun chips(options: List<String>, initial: Int = 0): Int {
    var selected by rememberSaveable { mutableIntStateOf(initial) }
    val valid = selected.takeIf { it in options.indices } ?: 0
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEachIndexed { index, label ->
            FilterChip(selected = valid == index, onClick = { selected = index },
                shape = CircleShape,
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = primary,
                    selectedLabelColor = MaterialTheme.colorScheme.onPrimary),
                label = { Text(label) })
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
private fun metric(label: String, value: String, color: Color = MaterialTheme.colorScheme.onSurface) {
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
private fun progress(amount: Long, limit: Long, color: Color = primary) {
    val fraction = if (limit > 0) (amount.toFloat() / limit).coerceIn(0f, 1f) else 0f
    Box(Modifier.fillMaxWidth().height(9.dp).clip(CircleShape).background(color.copy(alpha = .13f))) {
        Box(Modifier.fillMaxHeight().fillMaxWidth(fraction).background(color))
    }
}

@Composable
private fun monthPicker(): YearMonth {
    var delta by rememberSaveable { mutableIntStateOf(0) }
    val month = YearMonth.now().plusMonths(delta.toLong())
    Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant, CircleShape), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        TextButton({ delta-- }) { Text("←") }
        Text(month.format(DateTimeFormatter.ofPattern("LLLL yyyy", ru)).replaceFirstChar { it.uppercase() }, fontWeight = FontWeight.SemiBold)
        TextButton({ delta++ }) { Text("→") }
    }
    return month
}

@Composable
private fun submit(label: String, valid: Boolean, action: () -> Unit) {
    var error by rememberSaveable { mutableStateOf(false) }
    if (error) Text("Проверьте поля, суммы и даты. Дата вводится как ГГГГ-ММ-ДД.", color = negative)
    Action(label) {
        error = !valid
        if (valid) try { action() } catch (_: IllegalArgumentException) { error = true }
    }
}

private val kinds = mapOf(Kind.EXPENSE to "Расход", Kind.INCOME to "Доход", Kind.TRANSFER to "Перевод",
    Kind.PAYMENT to "Погашение", Kind.REFUND to "Возврат", Kind.ADJUSTMENT to "Корректировка")
private val Book.people get() = members.ifEmpty { listOf("Я") }
private val Book.openDebts get() = debts.filter { remaining(it) > 0 }
private fun List<Entry>.during(m: YearMonth) = filter { it.date.startsWith(m.toString()) }
private fun List<Entry>.impulse() = filter { it.spontaneous && it.kind == Kind.EXPENSE }

@Composable
fun ColumnScope.Finance(route:String, book:Book, save:(Book)->Unit, go:(String)->Unit, back:()->Unit) = with(book) {
    val page = route.substringBefore(':')
    val id = route.substringAfter(':', "")
    val debt = debts.find { it.id == id }
    val today = LocalDate.now().toString()
    val now = YearMonth.now()
    val current = active.during(now)
    val mandatory = openDebts.sumOf { minOf(it.payment, remaining(it)) }
    val finish: (Book) -> Unit = { save(it); back() }
    when(page) {
        "home" -> {
            val m = monthPicker()
            val list = active.during(m)
            Panel {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) { total("Общий баланс", cash) }
                    balanceLine(book)
                }
                HorizontalDivider()
                Row {
                    Column(Modifier.weight(1f)) {
                        Text("↗  Доходы", color = positive, style = MaterialTheme.typography.bodyMedium)
                        Text(list.income().rub(), fontWeight = FontWeight.Bold)
                    }
                    Column(Modifier.weight(1f)) {
                        Text("↘  Расходы", color = negative, style = MaterialTheme.typography.bodyMedium)
                        Text(list.expenses().rub(), fontWeight = FontWeight.Bold)
                    }
                }
            }
            Action("＋  Добавить операцию") { go("entry") }
            Panel {
                val initial = debts.sumOf { if (it.card) remaining(it) else it.initial }
                metric("Остаток долгов", totalDebt.rub())
                progress(initial-totalDebt, initial, positive)
                metric("Погашено", percent((initial-totalDebt).coerceAtLeast(0), initial))
                Link("Календарь платежей") { go("calendar") }
                openDebts.sortedBy { it.due }.take(3).forEach {
                    metric(it.name + " · " + it.due.pretty(), it.payment.rub(), if(it.due < today) negative else primary)
                }
            }
            Panel {
                Title("Совет")
                Text(when {
                    accounts.isEmpty() -> "Начните с добавления счёта."
                    openDebts.any { it.due < today } -> "Проверьте прошедшие даты платежей."
                    mandatory > cash -> "Запланируйте пополнение счетов к ближайшим платежам."
                    openDebts.isNotEmpty() -> "Сравните экономию при разных стратегиях погашения."
                    else -> "Откладывайте часть дохода на финансовую подушку."
                })
                val next = if(accounts.isEmpty()) "account" else if(openDebts.isNotEmpty()) "plan" else "goals"
                Link(if(next=="account") "Добавить счёт" else if(next=="plan") "План погашения" else "Цели") { go(next) }
            }
        }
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
            val archive = toggle("В архиве", old?.archived ?: false)
            submit("Сохранить", name.isNotEmpty() && amount != null && amount >= 0) {
                val item = old?.copy(name=name,type=type,archived=archive) ?: Account(name,amount!!,type,archive)
                finish(copy(accounts=accounts.filterNot { it.id == id } + item))
            }
            Link("Добавить кредитную карту в долгах") { go("addDebt") }
        }
        "goals" -> {
            Action("Новая цель") { go("goal") }
            goals.forEach {
                Panel {
                    Title(it.name)
                    metric("До "+it.date.pretty(), percent(it.saved,it.target))
                    progress(it.saved,it.target, positive)
                    Text(it.saved.rub()+" из "+it.target.rub())
                    Link("Обновить") { go("goal:"+it.id) }
                }
            }
        }
        "goal" -> {
            val old = goals.find { it.id == id }
            val name = field("Название",old?.name.orEmpty())
            val target = field("Нужно, ₽",old?.target?.input().orEmpty(),true).amount()
            val saved = field("Накоплено, ₽",old?.saved?.input() ?: "0",true).amount()
            val date = field("Целевая дата",old?.date ?: LocalDate.now().plusYears(1).toString())
            submit("Сохранить",name.isNotBlank() && date.date()!=null && target!=null && target>0 && saved!=null && saved>=0) {
                val item = Goal(name,target!!,saved!!,date)
                finish(copy(goals=goals.filterNot { it.id==id } + if(old==null) item else item.copy(id=id)))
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
            Panel {
                total("Доступно по плану на месяц",incomePlan - mandatory - current.expenses())
                metric("Доход по плану",incomePlan.rub())
                metric("Обязательства",mandatory.rub())
                metric("Потрачено",current.expenses().rub())
            }
            limits.forEach { (category,limit) ->
                val used = if(category=="Спонтанные") current.impulse().expenses() else current.filter { it.category==category }.expenses()
                Panel {
                    metric(category,used.rub()+" / "+limit.rub())
                    progress(used,limit,if(used>limit) negative else primary)
                    if(used>limit) Text("Лимит превышен",color=negative)
                }
            }
            val plan = field("Доход по плану, ₽",incomePlan.input(),true).amount()
            val options = categories+"Спонтанные"
            val category = options[chips(options)]
            val limit = key(category) { field("Лимит, ₽ · 0 снимает лимит",limits[category]?.input() ?: "0",true).amount() }
            submit("Сохранить",plan!=null && plan>=0 && limit!=null && limit>=0) {
                finish(copy(incomePlan=plan!!,limits=if(limit==0L) limits-category else limits+(category to limit!!)))
            }
        }
        "entry","pay","early" -> operation(debt,finish,go)
        "expenses","analytics","spontaneous" -> report(page,save,go)
        "debts" -> {
            Panel {
                total("Общая задолженность",totalDebt)
                metric("Средневзвешенная ставка",weightedRate.toLong().input()+" %")
                Link("План погашения") { go("plan") }
                Link("Календарь") { go("calendar") }
            }
            Action("Добавить долг") { go("addDebt") }
            val filter = chips(listOf("Все","Кредиты","Карты","Займы"))
            Text("Сортировка")
            val list = when(chips(listOf("По дате","По ставке","По остатку","По приоритету"))) {
                1 -> debts.sortedByDescending { it.rate }
                2 -> debts.sortedByDescending { remaining(it) }
                3 -> (plan(Strategy.AVALANCHE)?.order.orEmpty()+debts).distinct()
                else -> debts.sortedBy { it.due }
            }
            list.filter { when(filter) {
                1 -> !it.card && it.type!="Заём"
                2 -> it.card
                3 -> it.type=="Заём"
                else -> true
            } }.forEach {
                Panel {
                    Row(verticalAlignment=Alignment.CenterVertically, horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                        val symbol = when {
                            it.card -> Icons.Rounded.CreditCard
                            it.type=="Автокредит" -> Icons.Rounded.DirectionsCar
                            it.type=="Ипотека" -> Icons.Rounded.Home
                            else -> Icons.Rounded.AccountBalance
                        }
                        Icon(symbol, null, Modifier.background(primary.copy(alpha=.1f),CircleShape).padding(10.dp), tint=primary)
                        Column(Modifier.weight(1f)) { metric(it.name,remaining(it).rub()) }
                    }
                    if(it.card) {
                        progress(remaining(it),it.limit)
                        metric("Использовано",percent(remaining(it),it.limit))
                    } else progress(it.initial-remaining(it),it.initial)
                    metric(it.type,it.rate.toLong().input()+" %")
                    Link("Платёж · "+it.due.pretty()) { go("debt:"+it.id) }
                }
            }
        }
        "addDebt","editDebt" -> debtForm(debt,finish)
        "debt" -> if(debt!=null) detail(debt,go,save)
        "plan","calculator" -> forecast(page,go)
        "calendar","alerts" -> {
            val m = if(page=="calendar") monthPicker() else now
            val list = openDebts.sortedBy { it.due }
            if(page=="calendar") {
                val due = list.filter { it.due.startsWith(m.toString()) }
                Panel {
                    total("Ближайшие платежи в месяце",due.sumOf { it.payment })
                    val offset = m.atDay(1).dayOfWeek.value-1
                    Row { "ПВСЧПСВ".forEach { Text(it.toString(), Modifier.weight(1f)) } }
                    repeat((offset+m.lengthOfMonth()+6)/7) { week ->
                        Row {
                            repeat(7) { day ->
                                val n = week*7+day-offset+1
                                val marked = due.any { it.due.date()?.dayOfMonth == n }
                                Text(if(n in 1..m.lengthOfMonth()) "$n" else "", Modifier.weight(1f),
                                    color=if(marked) primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                    fontWeight=if(marked) FontWeight.Bold else FontWeight.Normal)
                            }
                        }
                    }
                }
                active.during(m).filter { it.kind==Kind.PAYMENT }.forEach { e ->
                    Link("Оплачено · "+e.date.pretty()+" · "+e.amount.rub()) { go("debt:"+e.debtId) }
                }
            } else {
                Text("Сводка на устройстве · без push-уведомлений")
                limits.forEach { (name,limit) ->
                    val used = if(name=="Спонтанные") current.impulse() else current.filter { it.category==name }
                    if(used.expenses()>limit) Link("Превышен лимит · $name") { go("budget") }
                }
                if(incomePlan>0) current.filter { it.kind==Kind.EXPENSE && it.amount>incomePlan/10 }.forEach {
                    Text("Более 10 % плана доходов · "+it.amount.rub())
                }
            }
            if(list.isEmpty()) Text("Нет активных обязательств")
            list.forEach {
                Panel {
                    metric(it.name,it.payment.rub())
                    if(it.due<today) Text("Прошла дата платежа",color=negative)
                    Link(it.due.pretty()) { go("debt:"+it.id) }
                    if(it.card && it.grace.isNotBlank()) Text("Льготный период до "+it.grace.pretty())
                }
            }
        }
        else -> Text("Раздел недоступен")
    }
    Unit
}

@Composable
private fun Book.operation(target: Debt?, finish:(Book)->Unit, go:(String)->Unit) {
    val kind = if(target==null) kinds.keys.elementAt(chips(kinds.values.toList())) else Kind.PAYMENT
    val amount = field(if(kind==Kind.ADJUSTMENT) "Изменение (+/−), ₽" else "Сумма, ₽", numeric=kind!=Kind.ADJUSTMENT).amount()
    val purchase = kind==Kind.EXPENSE || kind==Kind.REFUND
    val category = if(purchase) categories[chips(categories)] else kinds.getValue(kind)
    val sources = accounts.filterNot { it.archived }
    val cards = debts.filter { it.card && purchase }
    if(sources.isEmpty() && cards.isEmpty()) {
        Link("Добавьте действующий счёт") { go("account") }
        return
    }
    Text("Счёт")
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
    val debt = if(kind==Kind.PAYMENT) {
        if(debts.isEmpty()) {
            Link("Добавьте долг") { go("addDebt") }
            return
        }
        target ?: debts[chips(debts.map { it.name })]
    } else card
    if(debt!=null) metric(debt.name, remaining(debt).rub())
    if(kind==Kind.PAYMENT) Text("После платежа обновите ближайшую дату в карточке долга по данным банка.")
    val interest = if(kind==Kind.PAYMENT) field("В том числе проценты, ₽","0",true).amount() else 0L
    val spontaneous = kind==Kind.EXPENSE && toggle("Незапланированная покупка")
    val who = people[chips(people)]
    val date = field("Дата", LocalDate.now().toString())
    val comment = field("Комментарий")
    val uuid = rememberSaveable { java.util.UUID.randomUUID().toString() }
    var error by rememberSaveable { mutableStateOf("") }
    if(error.isNotBlank()) Text(error,color=negative)
    Action("Сохранить") {
        error = when {
            amount==null || interest==null -> "Введите сумму с точностью до копеек"
            date.date()==null || date>LocalDate.now().toString() -> "Укажите прошедшую дату или сегодня в формате ГГГГ-ММ-ДД"
            else -> try {
                finish(post(Entry(kind,amount,source,date,category,who,comment,spontaneous,debt?.id.orEmpty(),to,interest,uuid)))
                ""
            } catch(e: IllegalArgumentException) { e.message ?: "Проверьте данные" }
        }
    }
}

@Composable
private fun Book.history(list: List<Entry>, save: (Book)->Unit) {
    Title("История операций")
    if(list.isEmpty()) Text("Нет операций за этот период")
    var selected by rememberSaveable { mutableStateOf("") }
    var error by rememberSaveable { mutableStateOf(false) }
    list.sortedByDescending { it.date }.forEach { e ->
        Column(Modifier.fillMaxWidth().clickable { selected=e.id; error=false }.padding(vertical=6.dp)) {
            metric(e.category, e.amount.rub(), if(e.kind==Kind.INCOME || e.kind==Kind.REFUND) positive else MaterialTheme.colorScheme.onSurface)
            Text(listOf(e.date.pretty(),e.member,kinds.getValue(e.kind)).joinToString(" · "),style=MaterialTheme.typography.bodySmall)
        }
    }
    val e = list.find { it.id==selected } ?: return
    AlertDialog(
        onDismissRequest={selected=""},title={Text(e.category+" · "+e.amount.rub())},
        text={ Column {
            Text(e.comment)
            accounts.find { it.id==e.accountId }?.let { Text(it.name) }
            debts.find { it.id==e.debtId }?.let { Text(it.name) }
            if(e.kind==Kind.PAYMENT) Text("Основной долг "+(e.amount-e.interest).rub()+" · проценты "+e.interest.rub())
            if(e.kind == Kind.EXPENSE) {
                Text(if(e.spontaneous) "Незапланированная покупка" else "Плановая покупка")
                Link("Изменить отметку") {
                    save(copy(entries = entries.map {
                        if (it.id == e.id) it.copy(spontaneous = !e.spontaneous) else it
                    }))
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
private fun breakdown(rows: List<Entry>) {
    val totals = rows.groupBy { it.category }.mapValues { it.value.expenses() }.filterValues { it>0 }
        .toList().sortedByDescending { it.second }
    val sum = totals.sumOf { it.second }
    if(sum<=0) return
    val colors = listOf(primary,positive,Color(0xFFFFB540),Color(0xFF9372E8),Color(0xFFEA767D),Color(0xFF74CBDE))
    Row(Modifier.fillMaxWidth(), verticalAlignment=Alignment.CenterVertically, horizontalArrangement=Arrangement.spacedBy(18.dp)) {
        Canvas(Modifier.size(96.dp).padding(8.dp)) {
            var start = -90f
            totals.forEachIndexed { index, (_,amount) ->
                val degrees = 360f*amount/sum
                drawArc(colors[index%colors.size],start,degrees,false,style=androidx.compose.ui.graphics.drawscope.Stroke(15.dp.toPx()))
                start+=degrees
            }
        }
        Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(6.dp)) {
            totals.forEachIndexed { index,(name,value) ->
                Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                    Box(Modifier.size(9.dp).clip(CircleShape).background(colors[index%colors.size]))
                    Text(name,Modifier.weight(1f),style=MaterialTheme.typography.bodySmall)
                    Text(percent(value,sum),style=MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}

@Composable
private fun Book.report(page:String, save:(Book)->Unit, go:(String)->Unit) {
    val m = monthPicker()
    val impulse = page=="spontaneous"
    val tab = if(page=="analytics") chips(listOf("Расходы","Доходы","Долги","Баланс")) else 0
    val who = chips(listOf("Вместе")+people)
    val filter = if(page=="expenses") chips(listOf("Все категории")+categories) else 0
    val query = if(page=="expenses") field("Поиск") else ""
    val all = active.filter {
        (who==0 || it.member==people[who-1]) && (filter==0 || it.category==categories[filter-1]) &&
            (it.comment+" "+it.category+" "+it.member).contains(query,true)
    }
    val source = if(impulse) all.impulse() else all
    val list = source.during(m)
    fun value(period:YearMonth):Long {
        val rows=source.during(period)
        return when(tab) {
            1 -> rows.income()
            2 -> rows.filter { it.kind==Kind.PAYMENT }.sumOf { it.amount }
            3 -> {
                // Учитываем кредитные покупки через изменение долга, без повторного списания денег.
                val before = copy(entries = active.filter { it.date < period.atDay(1).toString() })
                before.copy(entries = before.entries + rows).cash - before.cash
            }
            else -> rows.expenses()
        }
    }
    Panel {
        total(if(impulse) "Незапланированные покупки" else listOf("Расходы","Доходы","Платежи по долгам","Изменение собственных средств")[tab],value(m))
        if(impulse) metric("Доля расходов",percent(value(m),all.during(m).expenses()))
        if(page!="expenses") metric("Предыдущий месяц",value(m.minusMonths(1)).rub())
        if(tab==0) breakdown(list)
        if(tab==2) {
            metric("Долговая нагрузка по платежам",percent(value(m),list.income()))
            if(who==0) {
                val before = copy(entries=active.filter { it.date<m.atDay(1).toString() }).totalDebt
                val after = copy(entries=active.filter { it.date<=m.atEndOfMonth().toString() }).totalDebt
                metric("Долги на начало периода",before.rub())
                metric("К концу периода",after.rub())
                metric("Изменение",(after-before).rub(),if(after>before) negative else positive)
            }
        }
        if(tab==3 && who==0) Text("При повторении месяца через 30 дней на счетах семьи будет ориентировочно "+(cash+value(m)).rub())
    }
    if(page=="expenses") {
        Action("Добавить расход") { go("entry") }
        Link("Спонтанные покупки") { go("spontaneous") }
    } else {
        Panel {
            Title(if(impulse) "По месяцам" else "Доходы и расходы")
            val series = (5 downTo 0).map { m.minusMonths(it.toLong()) }
            val scale = series.maxOf { maxOf(source.during(it).income(),source.during(it).expenses(),1L) }
            Row(Modifier.fillMaxWidth().height(126.dp),horizontalArrangement=Arrangement.SpaceBetween,verticalAlignment=Alignment.Bottom) {
                series.forEach {
                    val rows=source.during(it)
                    Column(horizontalAlignment=Alignment.CenterHorizontally) {
                        Row(horizontalArrangement=Arrangement.spacedBy(3.dp),verticalAlignment=Alignment.Bottom) {
                            if(!impulse) Box(Modifier.width(10.dp).height((96f*rows.income()/scale).dp).background(positive,MaterialTheme.shapes.small))
                            Box(Modifier.width(10.dp).height((96f*rows.expenses().coerceAtLeast(0L)/scale).dp).background(primary,MaterialTheme.shapes.small))
                        }
                        Text(it.format(DateTimeFormatter.ofPattern("LLL",ru)),style=MaterialTheme.typography.labelSmall)
                    }
                }
            }
            if(!impulse) metric("Доходы · зелёный","Расходы · синий")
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
    val rate = field(if(card) "Покупки, % годовых" else "Годовая ставка, %",old?.rate?.toLong()?.input().orEmpty(),true).amount()
    val cashRate = if(card) field("Снятие наличных, % (если известно)",old?.cashRate?.toLong()?.input().orEmpty(),true) else ""
    val payment = field(if(card) "Минимальный платёж, ₽" else "Ежемесячный платёж, ₽",old?.payment?.input().orEmpty(),true).amount()
    val due = field("Ближайший платёж",old?.due ?: LocalDate.now().plusMonths(1).toString())
    val grace = if(card) field("Льготный период до (ГГГГ-ММ-ДД)",old?.grace.orEmpty()) else ""
    val graceAmount = if(card) field("Взнос для льготного периода, ₽",old?.graceAmount?.input() ?: "0",true).amount() else 0L
    val current = old?.let { remaining(it) } ?: opening
    val valid = name.isNotEmpty() && initial!=null && initial>0 && opening!=null && opening>=0 &&
        current!=null && current in 0..initial && (card || opening<=initial) &&
        rate!=null && rate in 0L..100000L && (cashRate.isBlank() || (cashRate.amount() ?: -1L) in 0L..100000L) &&
        payment!=null && payment>0 && due.date()!=null && due.length==10 &&
        (grace.isBlank() || grace.date()!=null) && graceAmount!=null && graceAmount>=0
    submit("Сохранить",valid) {
        val item=Debt(name,initial!!,opening!!,rate!!.toInt(),payment!!,due,type,bank,owner,
            if(card) initial else 0L,grace,graceAmount!!,cashRate=cashRate.amount()?.toInt())
        finish(copy(debts=debts.filterNot { it.id==old?.id } + if(old==null) item else item.copy(id=old.id)))
    }
}

@Composable
private fun Book.detail(d:Debt,go:(String)->Unit,save:(Book)->Unit) {
    val balance = remaining(d)
    val rows = remember(d,balance) { schedule(d,balance) }
    Panel {
        Title(d.name)
        Text(listOf(d.type,d.bank,d.owner).filter { it.isNotBlank() }.joinToString(" · "))
        total("Текущая задолженность",balance)
        if(d.card) {
            metric("Лимит",d.limit.rub())
            progress(balance,d.limit)
            metric("Доступный кредит",(d.limit-balance).rub())
            metric("Собственные средства",ownOnCard(d).rub())
            d.cashRate?.let { metric("Наличные",it.toLong().input()+" %") }
            if(d.grace.isNotBlank()) metric("Для льготы до "+d.grace.pretty(),d.graceAmount.rub())
        } else {
            metric("Изначально",d.initial.rub())
            progress(d.initial-balance,d.initial,positive)
            metric("Погашено",percent(d.initial-balance,d.initial))
        }
        metric(if(d.card) "Покупки" else "Ставка",d.rate.toLong().input()+" %")
        metric(if(d.card) "Минимум" else "Платёж в месяц",d.payment.rub())
        metric("Дата платежа",d.due.pretty())
        Link("Изменить параметры и дату") { go("editDebt:"+d.id) }
    }
    if(balance>0) {
        Action("Внести платёж") { go("pay:"+d.id) }
        Link("Досрочное погашение") { go("early:"+d.id) }
        Panel {
            Title("Предварительный график")
            if(rows.isEmpty()) Text("Уточните ставку и платёж для расчёта")
            else {
                metric("Дата закрытия",rows.last().date.pretty())
                metric("Будущие проценты",rows.sumOf { it.interest }.rub())
                if(toggle("Показать платежи")) {
                    Text("Ежемесячный расчёт без льгот и комиссий")
                    rows.forEach { metric(it.date.pretty(),it.payment.rub()) }
                }
            }
        }
    }
    history(active.filter { it.debtId==d.id },save)
}

@Composable
private fun Book.forecast(page:String,go:(String)->Unit) {
    if(openDebts.isEmpty()) {
        Text("Нет долгов для расчёта")
        Link("Добавить долг") { go("addDebt") }
        return
    }
    Text("Предварительная оценка без комиссий, страховок и льгот. Проценты начисляются ежемесячно.")
    if(page=="plan") {
        Link("Калькулятор досрочного погашения") { go("calculator") }
        val strategy = Strategy.entries[chips(listOf("Лавина","Снежный ком","Вручную","Комбинация"))]
        val extra = field("Дополнительно в месяц, ₽","0",true).amount()
        var ids by rememberSaveable { mutableStateOf(openDebts.joinToString(",") { it.id }) }
        val order = ids.split(",")
        if(strategy==Strategy.CUSTOM) {
            Text("Нажмите на долг, чтобы поднять его на первое место")
            openDebts.sortedBy { order.indexOf(it.id) }.forEach { d ->
                Link(d.name) { ids=(listOf(d.id)+order.filterNot { it==d.id }).joinToString(",") }
            }
        }
        val baseline = remember(this,strategy,ids) { plan(strategy,0,order) }
        val result = remember(this,strategy,extra,ids) { extra?.let { plan(strategy,it,order) } }
        if(baseline==null || result==null) Text("Уточните платежи и сумму взноса",color=negative)
        else Panel {
            Title("Порядок досрочных взносов")
            result.order.forEachIndexed { index,d -> metric("${index+1}. ${d.name}",remaining(d).rub()) }
            HorizontalDivider()
            metric("Без доплат",baseline.end.pretty())
            metric("С доплатами",result.end.pretty())
            metric("Итого процентов",result.interest.rub())
            metric("Экономия",(baseline.interest-result.interest).rub(),positive)
        }
    } else {
        val d = openDebts[chips(openDebts.map { it.name })]
        val amount = field("Разовый взнос, ₽",numeric=true).amount()
        val date = key(d.id) { field("Дата внесения",d.due) }
        val reduce = chips(listOf("Сократить срок","Снизить платёж"))==1
        Text("Взнос учитывается в ближайшую платёжную дату начиная с указанной.")
        if(amount==null || amount<=0 || amount>remaining(d) || date.date()==null) {
            Text("Укажите сумму в пределах остатка и дату ГГГГ-ММ-ДД")
            return
        }
        val before = remember(this,d) { schedule(d,remaining(d)) }
        val after = remember(this,d,amount,reduce,date) { schedule(d,remaining(d),amount,reduce,date) }
        if(before.isEmpty() || after.isEmpty() || date>before.last().date) Text("Уточните дату или параметры кредита",color=negative)
        else Panel {
            metric("Было",before.last().date.pretty())
            metric("Стало",after.last().date.pretty())
            metric("Экономия",(before.sumOf { it.interest }-after.sumOf { it.interest }).rub(),positive)
            if(toggle("Сравнить графики")) {
                before.forEachIndexed { index,row ->
                    metric(row.date.pretty(),row.payment.rub()+" → "+(after.getOrNull(index)?.payment ?: 0L).rub())
                }
            }
        }
    }
}

/** Собственные средства на конец последних семи дней, включая сегодня. */
@Composable
private fun balanceLine(book: Book) {
    val today = LocalDate.now()
    val values = remember(book,today) {
        (6 downTo 0).map { day ->
            val cutoff = today.minusDays(day.toLong()).toString()
            book.copy(entries=book.active.filter { it.date <= cutoff }).cash
        }
    }
    val color = if(values.last() >= values.first()) positive else negative
    Canvas(Modifier.width(90.dp).height(44.dp)) {
        val low = values.min()
        val range = values.max()-low
        val path = Path()
        val points = values.mapIndexed { i, amount ->
            val x = size.width*i/values.lastIndex
            val y = if(range==0L) size.height/2 else size.height*(1f-(amount-low).toFloat()/range)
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
