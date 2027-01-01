package ru.balance

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import kotlinx.coroutines.*
import ru.balance.domain.*
import ru.balance.storage.Document
import java.time.LocalDate
import java.util.UUID

private val headings=listOf("","Досрочное погашение","Рекомендации","Изменить суммы","Калькулятор",
    "Кредитная карта","Уточнение условий","План погашения","Сравнение стратегий","Расчёт от цели",
    "По месяцам","Подтвердить взнос","Выполнение плана")

@Composable internal fun <T> calculation(vararg keys:Any?, block:()->T):T? = key(keys.toList()) {
    var result by remember { mutableStateOf<Result<T>?>(null) }
    LaunchedEffect(Unit) {
        result=try { Result.success(runInterruptible(Dispatchers.Default) { block() }) }
        catch(e:CancellationException) { throw e }
        catch(_:Exception) { Result.failure(IllegalArgumentException()) }
    }
    if(result?.isFailure==true) Text("Проверьте суммы и доступные средства",color=colors.error)
    result?.getOrNull()
}

@Composable
internal fun AdvisorScreen(doc:Document,initial:String,status:String,slot:Int,exit:()->Unit,
                           classic:()->Unit,go:((String)->Unit)?=null,available:Long?=null,save:(Book,()->Unit)->Unit) {
    val book=doc.book
    val large=LocalDensity.current.fontScale>1.15f
    var today by remember { mutableStateOf(LocalDate.now()) }
    LaunchedEffect(Unit) { while(true) { delay(30000); today=LocalDate.now() } }
    val open=remember(book) { book.debts.filter { book.liability(it)>0 } }
    var selected by rememberSaveable { mutableStateOf(initial.ifBlank { open.firstOrNull()?.id.orEmpty() }) }
    val d=book.debts.find { it.id==selected }
    var path by rememberSaveable { mutableStateOf(listOf(if(initial.isBlank()) 1 else if(d?.card==true) 5 else 4)) }
    val page=path.last()
    var raw by rememberSaveable { mutableStateOf("") }
    var date by rememberSaveable { mutableStateOf(today) }
    var monthly by rememberSaveable { mutableStateOf(false) }
    var end by rememberSaveable { mutableStateOf<LocalDate?>(null) }
    var redirect by rememberSaveable { mutableStateOf(true) }
    var aim by rememberSaveable { mutableStateOf(Aim.SAFE) }
    var locks by rememberSaveable { mutableStateOf(mapOf<String,Long>()) }
    var excluded by rememberSaveable { mutableStateOf(setOf<String>()) }
    var methods by rememberSaveable { mutableStateOf(mapOf<String,Boolean>()) }
    var plan by rememberSaveable { mutableStateOf(mapOf<String,Long>()) }
    var planId by rememberSaveable { mutableStateOf<String?>(null) }
    var recorded by rememberSaveable { mutableStateOf(listOf<String>()) }
    var success by rememberSaveable { mutableStateOf("") }
    var paymentDate by rememberSaveable { mutableStateOf(today) }
    var detailDate by rememberSaveable { mutableStateOf(today) }
    var detailAmount by rememberSaveable { mutableStateOf("") }
    var error by rememberSaveable { mutableStateOf("") }
    val amount=parseMoney(raw) ?: 0L
    fun push(n:Int) { error=""; path=path+n }
    fun back() { error=""; if(path.size==1) exit() else path=path.dropLast(1) }
    fun detail(item:Debt,value:Long) {
        selected=item.id
        detailDate=date
        detailAmount=if(value>0) value.input() else ""
        push(if(item.card) 5 else 4)
    }
    fun execute(items:Map<String,Long>,day:LocalDate,id:String?=null) {
        if(items.isEmpty()) { error="Нет взносов к выполнению";return }
        planId=id;plan=items; paymentDate=day; recorded=emptyList(); success=""; push(12)
    }
    fun valid():Boolean {
        error=when { amount<=0 -> "Введите свободную сумму"; date<today -> Issue.PAST.title; else -> "" }
        return error.isEmpty()
    }
    BackHandler { back() }
    val saved=book.savedPlans.singleOrNull { it.id==planId }
    val payments=saved?.payments(book) ?: book.active.filter { it.id in recorded }
    val paid=payments.groupBy { it.debtId }.mapValues { it.value.sumOf(Entry::amount) }
    val remaining=plan.mapValues { (id,n) -> (n-(paid[id] ?: 0L)).coerceAtLeast(0) }
    val scroll=key(page) { rememberScrollState() }
    Column(Modifier.fillMaxSize().imePadding().verticalScroll(scroll).padding(horizontal=Gutter,vertical=10.dp),
        verticalArrangement=Arrangement.spacedBy(11.dp)) {
        if (page==1 && go!=null) {
            PageHeader("Кредиты",{back()})
            CreditTabs(2,go)
        } else Row(verticalAlignment=Alignment.CenterVertically) {
            IconButton({back()}) { Icon(Icons.AutoMirrored.Outlined.ArrowBack,"Назад") }
            Column {
                Text(headings[page],style=MaterialTheme.typography.headlineSmall,letterSpacing=(-.4).sp)
                Text(status,style=MaterialTheme.typography.bodySmall,color=if(status=="Синхронизировано") good else colors.onSurfaceVariant)
            }
        }
        if(error.isNotBlank()) Text(error,color=colors.error)
        if(open.isEmpty() && page !in listOf(11,12)) {
            Panel { Title("Нет долгов для расчёта") }
            book.savedPlans.forEach { row ->
                Link("План · "+LocalDate.parse(row.date).ruDay()) {
                    execute(row.amounts,LocalDate.parse(row.date),row.id)
                }
            }
            return@Column
        }
        if(page==1 && go==null || page==7 || page in 4..5 && path.size>1 && path[path.lastIndex-1] in listOf(1,7)) {
            Row(Modifier.fillMaxWidth().then(if(large) Modifier.horizontalScroll(rememberScrollState()) else Modifier),horizontalArrangement=if(large) Arrangement.spacedBy(8.dp) else Arrangement.SpaceBetween) {
                listOf("Советник","План","Калькулятор").forEachIndexed { i,text ->
                    val active=when(i) { 0->page==1; 1->page==7; else->page in 4..5 }
                    Column(Modifier.width(IntrinsicSize.Max).clickable {
                        if(!active) when(i) {
                            0 -> { path=listOf(1);monthly=false }
                            1 -> { monthly=true;path=listOf(1,7) }
                            else -> detail(open.find { it.id==selected } ?: open.first(),amount)
                        }
                    }.padding(horizontal=3.dp)) {
                        Text(text,Modifier.padding(vertical=10.dp),fontSize=if(large) 15.sp else 16.sp,fontWeight=if(active) FontWeight.Bold else FontWeight.Medium,
                            color=if(active) colors.primary else colors.onSurfaceVariant)
                        if(active) HorizontalDivider(Modifier.fillMaxWidth(),3.dp,colors.primary)
                    }
                }
            }
        }
        val rows=if(page in listOf(7,10) && amount>0 && date>=today)
            calculation(book,date,today,amount,redirect,aim,end,locks,excluded) { book.months(date,amount,redirect,aim,today,end,locks,excluded) } else null
        when(page) {
            1 -> {
                Panel {
                    Big("Сколько направить на погашение?",size=21)
                    MoneyInput(if(monthly) "Доплата в месяц" else "Свободная сумма",raw) { raw=it;error="" }
                    Caption("Сверх обязательных платежей")
                    listOf(5,10,25,50).chunked(if(large) 2 else 4).forEach { group ->
                        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(5.dp)) {
                            group.forEach { n ->
                                Surface(onClick={raw=(n*1000).toString();error=""},modifier=Modifier.weight(1f),
                                    shape=MaterialTheme.shapes.small,border=BorderStroke(1.dp,colors.outlineVariant),
                                    color=if(amount==n*100000L) colors.secondaryContainer else colors.surface) {
                                    Box(Modifier.heightIn(min=48.dp),contentAlignment=Alignment.Center) {
                                        Text("$n 000 ₽",fontSize=13.sp)
                                    }
                                }
                            }
                        }
                    }
                    Mode(monthly) { monthly=it }
                    if (go!=null && amount>0 && (available==null || amount>available))
                        Caption(if(available==null) "Гипотеза. Проверьте запас до зарплаты" else "Риск дефицита. До зарплаты свободно "+money(available))
                    DateSelect(date,today,monthly) { date=it }
                    PrimaryAction("Рассчитать") {
                        if(valid()) {
                            if(locks.values.sum()>amount) locks=emptyMap()
                            push(if(monthly) 7 else 2)
                        }
                    }
                }
                if(go!=null) Panel {
                    AmountRow("Мой план",icon=Icons.Outlined.Description) { monthly=true;push(7) }
                    AmountRow("Калькулятор",icon=Icons.Outlined.Calculate) { detail(open.find { it.id==selected } ?: open.first(),amount) }
                }
                book.savedPlans.sortedBy { it.date }.forEach { row ->
                    val left=row.remaining(book).values.sum()
                    Link("План · "+LocalDate.parse(row.date).ruDay()+" · "+if(left==0L) "выполнен" else money(left)) {
                        execute(row.amounts,LocalDate.parse(row.date),row.id)
                    }
                }
                val risk=open.filter { item ->
                    item.card && book.answers.lastOrNull { it.debtId==item.id }?.let { row ->
                        val due=book.graceTarget(item,today)?.first ?: item.due
                        row.reply!=Reply.CONFIRMED && row.date==today.toString() &&
                            row.period==due.take(7) && row.batch==book.observations(item.id).lastOrNull()?.batch
                    }!=true
                }.minByOrNull { book.graceTarget(it,today)?.first ?: it.due }
                if(risk!=null) {
                    val deadline=book.graceTarget(risk,today)?.first ?: risk.due
                    Banner("Проверить льготу · "+risk.caption+if(deadline!=UNKNOWN_DATE) " · "+LocalDate.parse(deadline).ruDay() else "",true) {
                        selected=risk.id;push(6)
                    }
                }
                Panel {
                    Title("Ближайшие платежи")
                    open.sortedBy { it.due }.take(3).forEach { debt ->
                        val due=book.nextPayment(debt,today)
                        Caption(debt.caption+" · "+(due?.let { it.date.ruDay()+" · "+money(it.amount) } ?: "сверьте срок в банке"))
                    }
                    Caption("Оценка за день без льгот · "+money(book.dailyCost(today))+". По картам проценты условные.")
                }
            }
            2 -> {
                if(date<today) { Banner(Issue.PAST.title,true);return@Column }
                val advice=calculation(book,amount,today,date,aim,locks,excluded,methods) {
                    book.advise(amount,date,today,aim,locks,excluded,methods)
                }
                if(advice!=null) {
                    Panel {
                        Big(if(advice.shares.any { it.quote.fee>0 }) "Экономия с учётом комиссии" else "Экономия на процентах",size=20)
                        Big(advice.saving?.let { "≈ "+money(it) } ?: "Нет оценки",good,36)
                        Caption("Оценка по кредитам · "+aim.title)
                    }
                    Big("Распределено "+money(advice.shares.sumOf { it.quote.applied }),size=21)
                    advice.shares.forEach { (item,q) ->
                        Panel {
                            Row(Modifier.fillMaxWidth().clickable { detail(item,q.applied) }.padding(vertical=4.dp),
                                verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(9.dp)) {
                                BankMark(item)
                                Column(Modifier.weight(1f)) {
                                    Title(item.caption)
                                    if(large || money(q.applied).length>12) Title(money(q.applied))
                                    Caption(item.subtitle)
                                    Caption(if(item.card) "Снизить долг" else if(q.lower) "Снизить платёж" else "Сократить срок")
                                }
                                if(!large && money(q.applied).length<=12) Title(money(q.applied))
                                Icon(Icons.Outlined.KeyboardArrowRight,"Подробнее")
                            }
                        }
                    }
                    var why by rememberSaveable { mutableStateOf(false) }
                    var options by rememberSaveable { mutableStateOf(false) }
                    if(go!=null) {
                        metric("Не распределено",money(advice.reserve))
                        if (advice.shares.any { it.quote.fee!=0L }) metric("Комиссии",money(advice.shares.sumOf { it.quote.fee }))
                        Panel {
                            AmountRow("Почему так?") { why=!why }
                            AmountRow("Другие варианты") { options=!options }
                        }
                        if(advice.shares.isNotEmpty()) PrimaryAction("Перейти к погашению") {
                            execute(advice.shares.associate { it.debt.id to it.quote.applied },date)
                        }
                    }
                    if(go==null || options) {
                        TextButton({push(3)},Modifier.fillMaxWidth()) { Text("Изменить суммы") }
                        PrimaryAction("Сравнить стратегии") { push(8) }
                        if(go!=null) {
                            Link("Помесячный расчёт и цели") { monthly=true;push(7) }
                            Link("Классический план",classic)
                            Link("Все договоры и история") { go("allDebts") }
                        } else if(advice.shares.isNotEmpty()) Link("К выполнению") {
                            execute(advice.shares.associate { it.debt.id to it.quote.applied },date)
                        }
                    }
                    if(go!=null && (advice.safe==null || advice.safe!!<amount || available==null || available<amount))
                        Text("Гипотеза. Перед внесением проверьте остаток и ближайшие обязательства",color=colors.error)
                    if(go==null || why) Panel {
                        Title("Взнос · "+date.ruDay())
                        metric("Остаток",money(advice.reserve))
                        metric("Комиссии",money(advice.shares.sumOf { it.quote.fee }))
                        Caption("Лучший из проверенных вариантов. Без новых покупок. Сверьте исполнение и страховки с банком.")
                        advice.shares.forEach { (item,q) ->
                            metric(item.caption,money(book.liability(item))+" → "+money(q.left))
                            if(q.issue!=null) Caption(q.issue!!.title)
                            if(!item.card && q.before.isNotEmpty()) Caption("Платёж по оценке изменится на "+money(-q.drop))
                        }
                        if(advice.safe==null) Caption("Запас денег не проверен")
                        else if(advice.safe!!<amount) {
                            Caption("По календарю доступно "+money(advice.safe!!))
                            metric("Дефицит",money(amount-advice.safe!!))
                        }
                        advice.omitted.forEach { item ->
                            Caption(item.caption+" · "+if(item.id in excluded) "исключён" else
                                (book.quote(item,amount,date.toString(),today).issue?.title ?: "вне выбранного распределения"))
                        }
                    }
                }
                if(advice==null) Link("Изменить ограничения") { push(3) }
            }
            3 -> EditShares(book,open,amount,date,today,aim,locks,excluded,methods) { amounts,off ->
                locks=amounts;excluded=off;back()
            }
            4,5 -> if(d!=null) {
                val fromResult=path.dropLast(1).lastOrNull()==2
                Details(book,d,open,detailAmount,detailDate,today,methods[d.id] ?: false,
                    { selected=it.id;path=path.dropLast(1)+(if(it.card) 5 else 4) },{detailAmount=it},{detailDate=it},{push(6)}) { q ->
                    if(fromResult && q.applied+q.fee>amount) error="Сумма превышает бюджет"
                    else {
                        if(!fromResult) { raw=(q.applied+q.fee).input();locks=emptyMap();excluded=emptySet() }
                        val next=locks+(d.id to q.applied)
                        if(next.values.sum()>parseMoney(raw)!!) error="Проверьте закреплённые суммы"
                        else {
                            date=detailDate;locks=next;methods=methods+(d.id to q.lower);excluded=excluded-d.id
                            if(fromResult) back() else path=listOf(1,2)
                        }
                    }
                }
            } else Caption("Договор больше недоступен")
            6 -> if(d!=null) Clarification(doc,d,today,{back()},save)
            7 -> {
                Mode(true) { if(!it) { monthly=false;path=listOf(1) } }
                Panel {
                    MoneyInput("Доплата в месяц",raw) { raw=it }
                    DateSelect(date,today,true) { date=it }
                    HorizontalDivider()
                    Row(verticalAlignment=Alignment.CenterVertically) {
                        Text("Направлять освободившиеся платежи на другие долги",Modifier.weight(1f))
                        Switch(redirect,{redirect=it})
                    }
                }
                if(rows!=null && rows.isNotEmpty()) {
                    Panel {
                        val end=rows.indexOfFirst { it.left==0L }
                        val base=rows.indexOfFirst { it.base==0L }
                        Big(if(end<0) "Частичный прогноз" else "Без долгов · "+rows[end].date.ruDay("LLLL yyyy"),size=21)
                        if(end>=0 && base>end) Text("На "+(base-end)+" мес. раньше",color=good)
                        BalanceChart(rows,book.totalDebt)
                        Link("По месяцам") { push(10) }
                    }
                }
                Link("Сравнить стратегии") { if(valid()) push(8) }
                Link("Расчёт от цели") { push(9) }
                Link(if(end==null) "Ограничить срок доплат" else "Без ограничения срока") {
                    end=if(end==null) date.plusYears(1) else null
                }
                end?.let { last ->
                    Caption("Последняя доплата")
                    DateSelect(last,today) { end=maxOf(date,it) }
                }
                Link("Классический план",classic)
                Caption("Помесячная оценка. Только известный минимум карты, без новых трат и будущих комиссий. Дата исполнения требует сверки.")
            }
            8 -> Strategies(book,amount,date,today,aim,monthly,redirect,end,locks,excluded,methods) { aim=it;back() }
            9 -> Goals(book,today) { n,goal ->
                raw=n.input();date=today;monthly=goal==1;locks=emptyMap();excluded=emptySet()
                methods=emptyMap();end=null;redirect=true
                aim=listOf(Aim.LOAD,Aim.FAST,Aim.SAFE,Aim.COUNT)[goal]
                path=listOf(1,if(monthly) 7 else 2)
            }
            10 -> if(rows!=null) Timeline(book,rows,amount) { execute(it.amounts,it.date) }
            11 -> if(d!=null) ConfirmContribution(doc,d,remaining[d.id] ?: 0L,paymentDate,today,slot,planId,save,{back()}) { id ->
                recorded=recorded+id;success=id;back()
            }
            12 -> {
                if(planId!=null && saved?.amounts!=plan) {
                    Banner("План изменён. Откройте его заново.",true)
                    return@Column
                }
                val last=payments.find { it.id==success }
                Panel {
                    if(last!=null) {
                        Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                            Icon(Icons.Outlined.CheckCircle,null,Modifier.size(36.dp),tint=good)
                            Column {
                                Text("Платёж записан",color=good,style=MaterialTheme.typography.titleLarge,fontWeight=FontWeight.Bold)
                                Big(money(last.amount))
                            }
                        }
                    } else Title("Прогресс погашения")
                    LinearProgressIndicator(progress={paid.values.sum().toFloat()/plan.values.sum().coerceAtLeast(1)},
                        modifier=Modifier.fillMaxWidth().height(17.dp),trackColor=colors.secondaryContainer)
                    Caption("Выполнено "+money(paid.values.sum())+" из "+money(plan.values.sum()))
                }
                if(saved==null && payments.isEmpty() && paymentDate>=today) {
                    if(doc.space.startsWith("cloud:")) Caption("Перед сохранением плана обновите оба телефона до 2.0.")
                    Link("Сохранить план на "+paymentDate.ruDay()) {
                        val updated=runCatching { book.scheduleContributions(paymentDate,plan,doc.revision,today) }
                        updated.onSuccess { next -> save(next) { planId=next.savedPlans.last().id } }
                            .onFailure { error="Проверьте договоры и ранее сохранённые планы" }
                    }
                } else if(saved!=null) Caption("План сохранён · "+paymentDate.ruDay())
                plan.forEach { (id,value) ->
                    val item=book.debts.find { it.id==id }
                    val rest=remaining.getValue(id)
                    Panel {
                        Row(horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                            if(rest==0L) Icon(Icons.Outlined.CheckCircle,"Внесено",tint=good)
                            Column {
                                Title(item?.caption ?: "Договор недоступен")
                                Text(money(if(rest>0) rest else value),style=MaterialTheme.typography.titleLarge)
                                if(rest==0L) Caption("Внесено") else if(item!=null) {
                                    Caption(item.subtitle)
                                    Link(if(paymentDate>today) "Проверить план" else "Отметить внесённым") { selected=id;push(11) }
                                }
                            }
                        }
                    }
                }
                val left=remaining.values.sum()
                if(left>0) PrimaryAction("Пересчитать остаток") {
                    raw=left.input();date=maxOf(today,paymentDate);locks=emptyMap();excluded=emptySet();monthly=false;path=listOf(1,2)
                } else Title("План выполнен")
            }
        }
    }
}
