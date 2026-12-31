package ru.balance

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import ru.balance.domain.*
import ru.balance.storage.Document
import java.time.LocalDate
import java.util.UUID

@Composable internal fun Strategies(book:Book,n:Long,day:LocalDate,today:LocalDate,initial:Aim,
    monthly:Boolean,redirect:Boolean,end:LocalDate?,locks:Map<String,Long>,excluded:Set<String>,methods:Map<String,Boolean>,choose:(Aim)->Unit) {
    var selected by rememberSaveable { mutableStateOf(initial) }
    var expanded by rememberSaveable { mutableStateOf(false) }
    val icons=listOf(Icons.Outlined.AutoAwesome,Icons.Outlined.Savings,Icons.Outlined.TrendingDown,Icons.Outlined.Flag,Icons.Outlined.Bolt)
    Big("Выберите цель",size=22)
    Aim.entries.take(if(expanded) 9 else 5).forEach { goal ->
        val active=goal==selected
        val label=calculation(book,n,day,today,goal,monthly,redirect) {
            if(monthly) {
                val rows=book.months(day,n,redirect,goal,today,end)
                rows.firstOrNull { it.left==0L }?.date?.ruDay("LLLL yyyy") ?: "Неполный горизонт"
            } else {
                val a=book.advise(n,day,today,goal,locks,excluded,methods)
                when(goal) {
                    Aim.LOAD -> "В месяц ≈ −"+money(a.shares.filterNot { it.debt.card }.sumOf { it.quote.drop })
                    Aim.COUNT -> "Погашено · "+a.shares.count { it.quote.left==0L }
                    Aim.FAST -> "Срок короче до "+(a.shares.maxOfOrNull { it.quote.months } ?: 0)+" мес."
                    else -> a.saving?.let { "Экономия ≈ "+money(it) } ?: "Частичная оценка"
                }
            }
        }
        Surface(onClick={selected=goal},shape=MaterialTheme.shapes.medium,
            color=if(active) colors.secondaryContainer else colors.surface,
            border=BorderStroke(if(active) 2.dp else 1.dp,if(active) colors.primary else colors.outlineVariant)) {
            Row(Modifier.fillMaxWidth().heightIn(min=82.dp).padding(start=14.dp,end=14.dp),
                verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                Icon(icons.getOrElse(goal.ordinal) { Icons.Outlined.CompareArrows },null,Modifier.size(26.dp),tint=colors.primary)
                Column(Modifier.weight(1f)) {
                    Title(goal.title)
                    Text(label ?: "Расчёт…",color=good,fontWeight=FontWeight.Medium)
                }
                RadioButton(active,null)
            }
        }
    }
    PrimaryAction("Выбрать стратегию") { choose(selected) }
    Link(if(expanded) "Свернуть" else "Классические стратегии") { expanded=!expanded }
}

@Composable internal fun Goals(book:Book,today:LocalDate,show:(Long,Int)->Unit) {
    var goal by rememberSaveable { mutableIntStateOf(0) }
    var raw by rememberSaveable { mutableStateOf("") }
    var date by rememberSaveable { mutableStateOf(today.plusYears(1)) }
    val icons=listOf(Icons.Outlined.TrendingDown,Icons.Outlined.CalendarToday,Icons.Outlined.Shield,Icons.Outlined.Layers)
    Panel {
        Big("Чего хотите достичь?",size=21)
        listOf("Снизить платёж","Выйти из долгов к дате","Сохранить льготы","Закрыть один долг").forEachIndexed { i,text ->
            Row(Modifier.fillMaxWidth().background(if(goal==i) colors.secondaryContainer else colors.surface,MaterialTheme.shapes.small)
                .clickable { goal=i }.heightIn(min=52.dp).padding(start=10.dp),
                verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                Icon(icons[i],null,tint=colors.primary)
                Text(text,Modifier.weight(1f),fontWeight=FontWeight.Medium)
                RadioButton(goal==i,{goal=i})
            }
            HorizontalDivider()
        }
        when(goal) {
            0 -> MoneyInput("На сколько в месяц?",raw,true) { raw=it }
            1 -> DateSelect(date,today) { date=it }
            else -> Caption("По известным остаткам на сегодня")
        }
    }
    val target=parseMoney(raw) ?: 0L
    if(goal==0 && target<=0) return
    val answer=calculation(book,goal,target,date,today) { listOf(book.goalAmount(goal,target,date,today)) } ?: return
    val n=answer.single()
    Panel {
        Big(if(goal==1) "Нужно ежемесячно" else "Нужен разовый взнос",size=21)
        Big(n?.let { "≈ "+money(it) } ?: "Нет решения",colors.primary,32)
        Caption(if(n==null) "Проверьте сроки и полноту условий" else "Предварительный расчёт")
    }
    if(n!=null && n>0) {
        PrimaryAction("Показать план") { show(n,goal) }
        var delayed by rememberSaveable { mutableStateOf(false) }
        Link("Если отложить на месяц") { delayed=!delayed }
        if(delayed) {
            val later=calculation(book,goal,target,date,today) {
                val start=today.plusMonths(1)
                if(goal==1) {
                    var lo=0L
                    var hi=book.totalDebt
                    fun possible(value:Long)=book.months(start,value,true,Aim.FAST,today)
                        .firstOrNull { it.left==0L }?.date?.let { it<=date }==true
                    while(lo<hi) {
                        val mid=lo+(hi-lo)/2
                        if(possible(mid)) hi=mid else lo=mid+1
                    }
                    if(possible(lo)) "Ежемесячно ≈ "+money(lo) else "Цель вне горизонта"
                } else {
                    val result=book.advise(n,start,today,if(goal==0) Aim.LOAD else if(goal==3) Aim.COUNT else Aim.SAFE)
                    "При том же взносе через месяц · "+when(goal) {
                        0 -> "снижение ≈ "+money(result.shares.sumOf { it.quote.drop })
                        2 -> "сверьте сроки льгот к "+start.ruDay()
                        else -> "погашено долгов · "+result.shares.count { it.quote.left==0L }
                    }
                }
            }
            if(later!=null) Caption(later)
        }
    }
}

@Composable internal fun Timeline(book:Book,rows:List<ProjectionMonth>,amount:Long,show:(ProjectionMonth)->Unit) {
    var selected by rememberSaveable { mutableIntStateOf(0) }
    var count by rememberSaveable { mutableIntStateOf(4) }
    val visible=rows.filter { it.amounts.isNotEmpty() }
    val current=visible.getOrNull(selected) ?: visible.firstOrNull()
    if(current==null) { Caption("Нет доплат в этом периоде");return }
    Panel {
        metric("Ежемесячно сверх графика",current.date.year.toString())
        Big(money(amount))
    }
    Panel {
        val blue=colors.primary
        visible.take(count).forEachIndexed { i,m ->
            Row(Modifier.fillMaxWidth().drawBehind {
                if(i<minOf(count,visible.size)-1) drawLine(blue.copy(alpha=.32f),
                    Offset(7.dp.toPx(),29.dp.toPx()),Offset(7.dp.toPx(),size.height+13.dp.toPx()),2.dp.toPx())
            }.clickable { selected=i }.padding(vertical=8.dp),horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                Box(Modifier.padding(top=6.dp).size(14.dp).background(if(current==m) blue else blue.copy(alpha=.65f),
                    androidx.compose.foundation.shape.CircleShape))
                Column {
                    Title(m.date.ruDay("LLLL yyyy").replaceFirstChar { it.uppercase() })
                    Big(money(m.amounts.values.sum()),size=21)
                    Caption(m.amounts.keys.joinToString { id -> book.debts.single { it.id==id }.caption })
                    if(m.released>0) Text("+ "+money(m.released)+" освободится",color=good)
                    else if(m.paidOff.isNotEmpty()) Text("Задолженность будет погашена",color=good)
                }
            }
        }
    }
    PrimaryAction("Открыть "+current.date.ruDay("LLLL")) { show(current) }
    if(count<visible.size) Link("Ещё месяцы") { count+=6 }
    Caption("Прогноз остатка · без доплаты / с доплатой")
    rows.take(count).forEach { metric(it.date.ruDay("LLL yy"),money(it.base)+" / "+money(it.left)) }
}
