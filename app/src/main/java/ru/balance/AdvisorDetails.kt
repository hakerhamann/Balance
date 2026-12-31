package ru.balance

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import ru.balance.domain.*
import ru.balance.storage.Document
import java.time.LocalDate
import java.util.UUID

@Composable internal fun EditShares(book:Book,open:List<Debt>,amount:Long,date:LocalDate,today:LocalDate,
    aim:Aim,initial:Map<String,Long>,excluded:Set<String>,methods:Map<String,Boolean>,
    apply:(Map<String,Long>,Set<String>)->Unit) {
    var values by rememberSaveable { mutableStateOf(initial.mapValues { it.value.input() }) }
    var off by rememberSaveable { mutableStateOf(excluded) }
    val fixed=values.mapValues { parseMoney(it.value) ?: -1L }
    val valid=fixed.values.all { it>=0 } && fixed.values.sum()<=amount
    val plan=if(valid) calculation(book,amount,date,today,aim,fixed,off,methods) {
        book.advise(amount,date,today,aim,fixed,off,methods)
    } else null
    val auto=plan?.shares.orEmpty().associate { it.debt.id to it.quote.applied }
    Panel {
        Big(money(amount))
        Shares(open.map { auto[it.id] ?: 0L })
    }
    open.forEach { item ->
        val id=item.id
        val enabled=id !in off
        val locked=id in values
        Panel {
            Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                BankMark(item)
                Text(item.caption+" · "+item.owner,Modifier.weight(1f),fontWeight=FontWeight.Bold,
                    color=if(enabled) colors.onSurface else colors.onSurfaceVariant)
                if(!enabled) Caption("Исключён")
                Switch(enabled,{ off=if(it) off-id else off+id;values=values-id })
            }
            if(enabled) Row(verticalAlignment=Alignment.CenterVertically) {
                val text=values[id] ?: (auto[id] ?: 0L).input()
                Box(Modifier.weight(1f)) { MoneyInput("",text,true) { values=values+(id to it) } }
                TextButton({values=if(locked) values-id else values+(id to text)}) {
                    Icon(if(locked) Icons.Outlined.Lock else Icons.Outlined.LockOpen,null,Modifier.size(16.dp))
                    Text(if(locked) "Закреплено" else "Авто")
                }
            }
        }
    }
    Panel { metric("Осталось распределить",plan?.let { money(it.reserve) } ?: "Проверьте суммы") }
    if(plan!=null) PrimaryAction("Применить") { apply(fixed,off) }
}

@Composable internal fun Details(book:Book,d:Debt,open:List<Debt>,value:String,date:LocalDate,today:LocalDate,
    initial:Boolean,select:(Debt)->Unit,amount:(String)->Unit,day:(LocalDate)->Unit,clarify:()->Unit,choose:(Quote)->Unit) {
    var lower by rememberSaveable(d.id) { mutableStateOf(initial) }
    var expanded by rememberSaveable { mutableStateOf(false) }
    Panel { Picker(d.caption+" · "+d.subtitle,open.map { it.caption+" · "+it.subtitle }) { select(open[it]) } }
    MoneyInput("Взнос",value,change=amount)
    Panel { DateSelect(date,today,change=day) }
    val n=parseMoney(value) ?: 0L
    if(n<=0) { Caption("Введите сумму для сравнения");return }
    val quotes=calculation(book,d,n,date,today) {
        (if(d.card) listOf(false) else listOf(false,true)).map { book.quote(d,n,date.toString(),today,it) }
    } ?: return
    val options=quotes.filter { it.applied>0 && (d.card || it.saving!=null) }
    val q=options.find { it.lower==lower } ?: options.firstOrNull()
    if(q==null) {
        Banner(quotes.first().issue?.title ?: "Уточните условия",true)
        PrimaryAction("Уточнить условия",clarify)
        return
    }
    if(d.card) {
        Panel {
            Big("Как зачтётся взнос",size=21)
            if(book.repaymentRules(d)["chargesFirst"]!="false") {
                Caption("Оценка при погашении начислений в первую очередь")
                Shares(listOf(q.charges,q.body),false)
                metric("Начисления",money(q.charges),colors.primary)
                metric("Основной долг",money(q.body),good)
            } else Caption("Разбивка зависит от очередности банка")
            metric("Минимум после взноса",q.minimum?.let(::money) ?: "Уточните")
        }
        Panel {
            Caption("Долг после взноса")
            Big(money(q.left))
            Banner((q.deadline?.let { "Льгота до "+LocalDate.parse(it).ruDay()+". " } ?: "")+
                (q.issue?.title ?: "Уточните порядок погашения."),true)
        }
        PrimaryAction("Уточнить условия",clarify)
    } else {
        Panel {
            Big("Сравнение вариантов",size=21)
            options.forEach { option ->
                val active=option==q
                Row(Modifier.fillMaxWidth().background(if(active) colors.secondaryContainer else colors.surface,MaterialTheme.shapes.medium)
                    .clickable { lower=option.lower }.padding(vertical=10.dp),verticalAlignment=Alignment.CenterVertically) {
                    RadioButton(active,{lower=option.lower})
                    Column(Modifier.weight(1f)) {
                        Big(if(option.lower) "Снизить платёж" else "Сократить срок",size=18)
                        Text("Экономия ≈ "+money(option.saving!!),color=good,fontWeight=FontWeight.Bold)
                        Text(if(option.lower) "На "+money(option.drop)+" в месяц" else "На "+option.months+" мес. раньше")
                    }
                }
            }
            HorizontalDivider()
            Row(verticalAlignment=Alignment.CenterVertically) {
                Icon(Icons.Outlined.CalendarToday,null,tint=colors.primary)
                Link("График платежей") { expanded=!expanded }
            }
            if(expanded) {
                Caption("Дата · без взноса / со взносом")
                (q.before+q.after).map { it.date }.distinct().sorted().take(120).forEach { key ->
                    metric(LocalDate.parse(key).ruDay("dd.MM.yy"),money(q.before.filter { it.date==key }.sumOf { it.payment })+
                        " / "+money(q.after.filter { it.date==key }.sumOf { it.payment }))
                }
            }
        }
    }
    if(d.card) Link("Выбрать вариант") { choose(q) } else PrimaryAction("Выбрать вариант") { choose(q) }
    Panel {
        Title("Прогноз погашения")
        metric("В счёт тела",money(q.body))
        metric("Не использовано",money(n-q.applied))
        metric("Следующий платёж",q.after.firstOrNull { it.date>=date.toString() && it.extra==0L }?.let { money(it.payment) } ?: "Сверьте с банком")
        Caption("Расчётная оценка. Обязательный платёж сохраняйте до подтверждения банка.")
        if(d.card) {
            q.grace?.let { metric("До порога льготы",money(it)) }
            val state=book.snapshot(d.id)?.data
            listOf(Field.MINIMUM,Field.PAID,Field.GRACED,Field.GRACE,Field.STOP,Field.FULL,
                Field.PURCHASES,Field.CASH,Field.TRANSFERS,Field.FEES,Field.PENALTY).forEach { field ->
                state?.amount(field)?.let { metric(field.label,money(it)) }
            }
            state?.windows?.forEach { window ->
                metric("Льгота до "+LocalDate.parse(window.end).ruDay(),window.amount?.let(::money) ?: "Уточнить")
            }
            val rules=book.repaymentRules(d)
            rules["extensionFee"]?.toLong()?.let { metric("Продление по выбору",money(it)) }
            if(rules["retroactive"]=="true" && q.grace!=0L)
                Banner("При срыве льготы банк может начислить проценты с даты покупок. Сумму уточните в выписке.",true)
            if(book.contract(d).cashFirst) Caption("Сначала наличные, затем покупки")
            Caption("Без новых покупок и будущих комиссий. Погашение долга не закрывает карту.")
        } else Link("Уточнить условия",clarify)
        var facts by rememberSaveable { mutableStateOf(false) }
        Link("Источники и условия") { facts=!facts }
        if(facts) {
            val history=book.observations(d.id)
            if(history.isEmpty()) Caption("Ручной договор · "+book.debtStarts[d.id].orEmpty())
            for(field in listOf(Field.PRINCIPAL,Field.TOTAL,Field.RATE,Field.INTEREST,Field.FEES,Field.DUE)) {
                val source=history.lastOrNull { field in it.data.values }
                if(source!=null) {
                    val data=source.data
                    metric(field.label,data.amount(field)?.takeIf { field.unit==UnitType.MONEY }?.let(::money) ?: data[field].orEmpty())
                    Caption(data.source.title+" · "+data.day.orEmpty()+if(field==Field.DUE && data[field]!!<today.toString()) " · устарело" else "")
                } else if(history.isNotEmpty()) Caption(field.label+" · нет сведений банка")
            }
            if(book.imports.any { it.debtId==d.id && it.approximate }) Caption("Есть оценочные данные")
            if(book.repaymentRules(d)["retroactive"]=="true") Caption("Возможны проценты за прошлые периоды.")
            book.repaymentRules(d)["extensionFee"]?.toLongOrNull()?.let { metric("Продление льготы",money(it)) }
        }
    }
}

@Composable internal fun Clarification(doc:Document,d:Debt,today:LocalDate,back:()->Unit,save:(Book,()->Unit)->Unit) {
    val book=doc.book
    val imported=book.imports.any { it.debtId==d.id }
    val grace=book.graceTarget(d,today)
    var end by rememberSaveable { mutableStateOf(grace?.first?.let { LocalDate.parse(it) } ?: today) }
    var raw by rememberSaveable { mutableStateOf(if(d.card) grace?.second?.input().orEmpty() else d.payment.input()) }
    var help by rememberSaveable { mutableStateOf(false) }
    var preview by remember { mutableStateOf<Book?>(null) }
    var error by remember { mutableStateOf(false) }
    val base=remember { doc }
    Panel {
        Row(Modifier.heightIn(min=42.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)) {
            Icon(Icons.Outlined.CreditCard,null,tint=colors.primary)
            Title(d.caption+" · "+d.subtitle)
        }
    }
    Banner("Остальные данные сохранены.")
    var value=parseMoney(raw)
    val options=listOf("Оба варианта","Сократить срок","Снизить платёж","Только полностью")
    Panel {
        Big(if(d.card) "Льготный период" else "Условия погашения",size=22)
        if(d.card) {
            Text("Какую сумму нужно внести до "+end.ruDay()+" для сохранения льготы?")
            if(!imported) DateSelect(end,today,change={end=it})
            MoneyInput("Сумма, ₽",raw,true) { raw=it }
        } else if(imported) {
            Text("Какие варианты предлагает банк при досрочном погашении?")
            value=chips(options,columns=1).toLong()
        } else {
            Text("Какой ежемесячный платёж указан в графике?")
            MoneyInput("Платёж, ₽",raw,true) { raw=it }
        }
        Caption("Посмотрите в разделе «Задолженность» банка.")
        Link("Где найти ответ?") { help=!help }
        if(help) Caption("Откройте актуальную выписку или раздел досрочного погашения. Не подтверждайте перевод.")
    }
    if(doc!=base) Banner("Книга изменилась. Откройте условия заново.",true)
    else PrimaryAction("Сохранить и пересчитать") {
        preview=runCatching { book.clarify(d,requireNotNull(value),end,doc.revision,today) }.getOrNull()
        error=preview==null
    }
    if(error) Text("Проверьте значение и дату выписки",color=colors.error)
    fun respond(reply:Reply) {
        if(base==doc) save(book.answer(d,today,doc.revision,reply,deadline=end),back)
    }
    if(doc.space.startsWith("cloud:")) Caption("Для истории ответов обновите оба телефона до 2.0.")
    TextButton({ respond(Reply.LATER) },Modifier.fillMaxWidth()) { Text("Уточнить позже") }
    Link("Не знаю") { respond(Reply.UNKNOWN) }
    val period=java.time.YearMonth.from(end).toString()
    book.answers.filter { it.debtId==d.id }.asReversed().forEach { row ->
        val fresh=row.period==period && row.batch==book.observations(d.id).lastOrNull()?.batch
        val fact=row.value?.let { if(row.field=="METHOD") options.getOrNull(it.toInt()) else money(it) }
        Caption(row.date+" · вручную · "+row.reply.title+(fact?.let { " · "+it } ?: "")+
            if(fresh) " · за "+period else " · архив")
    }
    preview?.let { updated ->
        AlertDialog(onDismissRequest={preview=null},title={Title("Проверить изменение")},
            text={Text(d.caption+" · "+if(imported && !d.card) options[value!!.toInt()] else money(value!!))},
            confirmButton={Link("Подтвердить") { if(base==doc) save(updated,back);preview=null }},
            dismissButton={Link("Отмена") { preview=null }})
    }
}

@Composable internal fun ConfirmContribution(doc:Document,d:Debt,max:Long,day:LocalDate,today:LocalDate,
    slot:Int,planId:String?,save:(Book,()->Unit)->Unit,back:()->Unit,done:(String)->Unit) {
    val book=doc.book
    val accounts=book.accounts.filterNot { it.archived }
    val base=remember { doc }
    var amount by rememberSaveable { mutableStateOf(max.input()) }
    var interest by rememberSaveable { mutableStateOf("0") }
    var date by rememberSaveable { mutableStateOf(day) }
    var account by rememberSaveable { mutableStateOf(accounts.firstOrNull()?.id) }
    var error by remember { mutableStateOf("") }
    val key=rememberSaveable { UUID.randomUUID().toString() }
    Panel { Big(d.caption,size=22);Caption(d.subtitle) }
    Panel {
        MoneyInput("Фактически внесено",amount) { amount=it }
        MoneyInput("Начисления по чеку",interest,true) { interest=it }
        Caption("Счёт списания")
        Picker(accounts.find { it.id==account }?.name ?: "Добавьте счёт",accounts.map { it.name }) { account=accounts[it].id }
        HorizontalDivider()
        DateSelect(date,today) { date=it }
    }
    Banner("Перевод выполните в банке. «Баланс» только запишет платёж.")
    val n=parseMoney(amount)
    val charges=parseMoney(interest)
    if(base!=doc) Text("Книга изменилась. Сверьте план заново.",color=colors.error)
    else if(date>today) Banner("Это прогноз. Подтвердите после зачисления.",true)
    else if(n!=null && n in 1..max && charges!=null && charges in 0..n && account!=null) {
        PrimaryAction("Записать платёж") {
            try {
                val updated=book.recordContribution(d,account!!,n,charges,date,today,book.members.getOrNull(slot-1).orEmpty(),key,planId)
                save(updated) { done(updated.entries.single { it.id.endsWith(key) }.id) }
            } catch(e:IllegalArgumentException) { error=e.message ?: "Проверьте платёж" }
        }
    } else Caption("Проверьте счёт, начисления и сумму до "+money(max))
    if(error.isNotBlank()) Text(error,color=colors.error)
    TextButton(back,Modifier.fillMaxWidth()) { Text("Отмена") }
}
