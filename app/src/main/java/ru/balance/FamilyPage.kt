package ru.balance

import android.content.SharedPreferences
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import ru.balance.domain.*
import java.time.LocalDate
import java.time.YearMonth

import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.*
import kotlin.math.atan2
import androidx.compose.ui.graphics.drawscope.Stroke
import ru.balance.storage.Document

@Composable internal fun FamilyPage(doc:Document,vm:BalanceModel,hidden:Boolean,go:(String)->Unit) {
    val book=doc.book
    var tab by rememberSaveable { mutableIntStateOf(0) }
    val status=when {
        doc.shared -> vm.cloud.message.collectAsStateWithLifecycle().value
        doc.space=="demo" -> "Демо · без синхронизации"
        else -> "Только на устройстве"
    }
    val avatars=if(doc.shared) vm.cloud.avatars.collectAsStateWithLifecycle().value else emptyMap()
    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp),
        verticalAlignment=Alignment.CenterVertically) {
        book.members.take(2).forEachIndexed { index,name ->
            Column(Modifier.weight(1f),horizontalAlignment=Alignment.CenterHorizontally) {
                val role=if(index+1==vm.cloud.slot) vm.cloud.role else vm.cloud.otherRole()
                Avatar(name.take(1),avatars[role]) { go("profile") }
                Caption(name)
            }
        }
        Column(Modifier.weight(1.7f).clickable { go("family") },horizontalAlignment=Alignment.CenterHorizontally) {
            val synced=status=="Синхронизировано"
            Icon(if(synced) Icons.Outlined.CloudDone else Icons.Outlined.CloudQueue,null,
                tint=if(synced) positive else colors.onSurfaceVariant)
            Text(status,fontSize=13.sp,color=if(synced) positive else colors.onSurfaceVariant)
        }
    }
    Panel { Segments(listOf("Лента","Планы"),tab) { tab=it } }
    val today=LocalDate.now()
    if(tab==0) {
        var limit by rememberSaveable { mutableIntStateOf(40) }
        val events=calculation(book,limit) {
            book.active.asReversed().sortedByDescending { it.date }.take(limit).groupBy { it.date }
        } ?: return
        if(events.isEmpty()) Caption("Операций пока нет")
        events.forEach { (date,list) ->
            Big(when(date) {
                today.toString() -> "Сегодня"
                today.minusDays(1).toString() -> "Вчера"
                else -> LocalDate.parse(date).ruDay("d MMMM yyyy")
            },size=18)
            Panel {
                list.forEachIndexed { i,e ->
                    if(i>0) HorizontalDivider()
                    val sign=when(e.kind) {
                        Kind.EXPENSE,Kind.PAYMENT -> "−"
                        Kind.INCOME,Kind.REFUND -> "+"
                        else -> ""
                    }
                    val icon=when(e.kind) {
                        Kind.INCOME,Kind.REFUND -> Icons.Outlined.South
                        Kind.TRANSFER -> Icons.Outlined.SwapHoriz
                        Kind.PAYMENT -> Icons.Outlined.CreditCard
                        else -> Icons.Outlined.ShoppingBag
                    }
                    AmountRow(e.comment.ifBlank { e.category },sign+shown(e.amount,hidden),icon,
                        if(sign=="+") positive else primary,kinds.getValue(e.kind)+" · "+e.member.ifBlank { "Автор неизвестен" },
                        book.debts.find { it.id==e.debtId }) { go("posting:"+android.net.Uri.encode(e.id)) }
                }
            }
        }
        if(limit<book.active.size) Link("Ещё операции") { limit+=40 }
        Link("Журнал операций") { go("expenses") }
    } else {
        val month=monthPicker(120)
        val rows=calculation(book,month,today) {
            book.calendar(month.atDay(1),month.atEndOfMonth(),today).filter { it.planId.isNotBlank() }
        } ?: return
        for(kind in listOf(Kind.INCOME,Kind.EXPENSE)) Panel {
            Big(if(kind==Kind.INCOME) "Поступления" else "Регулярные расходы",size=19)
            val group=rows.filter { it.kind==kind }
            if(group.isEmpty()) Caption("Нет предстоящих операций")
            group.forEach { row ->
                val income=kind==Kind.INCOME
                AmountRow(row.title,(if(income) "+" else "")+shown(row.amount,hidden),
                    if(income) Icons.Outlined.AccountBalanceWallet else Icons.Outlined.Home,
                    if(income) positive else primary,row.date.shortRu()) { go("calendar:"+row.date) }
            }
        }
        if(!doc.shared || vm.cloud.privateMode) {
            PrimaryAction("Добавить в план") { go("addPlan") }
            Link("Управление планами") { go("planned") }
        }
        Link("Финансовый прогноз") { go("payday") }
    }
}

@Composable internal fun Analysis(book:Book,hidden:Boolean,go:(String)->Unit,save:(Book)->Unit) {
    val month=monthPicker()
    var tab by rememberSaveable { mutableIntStateOf(0) }
    Sections(listOf("Обзор","Категории","Вне плана","Кредиты"),tab) { tab=it }
    val analysis=if(book.entries.size<1000) remember(book,month) { book.monthAnalysis(month) }
        else calculation(book,month) { book.monthAnalysis(month) } ?: return
    val purchases=analysis.spending.rows
    val impulse=analysis.spending.marked
    val total=analysis.spending.net
    val slices=analysis.slices
    var filter by rememberSaveable(month,tab) { mutableStateOf<List<String>?>(null) }
    val selection=filter
    if(!hidden && (selection!=null || tab>=2)) {
        if(selection!=null) {
            androidx.activity.compose.BackHandler { filter=null }
            Link("К диаграмме") { filter=null }
        }
        val list=when(tab) {
            2 -> impulse
            3 -> analysis.payments
            else -> purchases.filter { selection?.contains(it.category)==true }
        }
        if(tab==3) {
            Panel { metric("Проценты",money(analysis.interest)); metric("Основной долг",money(analysis.principal)) }
        }
        if(tab==2) Big(money(analysis.spending.unplanned))
        book.history(list,save)
    } else Panel {
        Big("Расходы",size=20)
        Big(shown(total,hidden),size=33)
        val palette=listOf(primary,Color(0xFF00A693),Color(0xFFFFB528),Color(0xFF9882E8))
        val ring=!hidden && total>0 && slices.all { it.amount>=0 }
        val chart:@Composable ()->Unit = {
            Box(Modifier.size(136.dp).semantics {
                contentDescription="Расходы по категориям"
                onClick("Показать расходы") { filter=slices.flatMap { it.categories }; true }
            }.pointerInput(slices) {
                detectTapGestures { point ->
                    val dx=point.x-size.width/2f
                    val dy=point.y-size.height/2f
                    val fraction=(Math.toDegrees(atan2(dy,dx).toDouble())+450)%360/360
                    var end=0.0
                    filter=if(dx*dx+dy*dy<size.width*size.width*.1f) slices.flatMap { it.categories }
                    else slices.firstOrNull {
                        end+=it.amount.toDouble()/total
                        fraction<end
                    }?.categories
                }
            },
                contentAlignment=Alignment.Center) {
                Canvas(Modifier.fillMaxSize().padding(13.dp)) {
                    var start=-90f
                    slices.forEachIndexed { i,s ->
                        val sweep=(360.0*s.amount/total).toFloat()
                        drawArc(palette[i],start,sweep,false,style=Stroke(24.dp.toPx()))
                        start+=sweep
                    }
                }
                if(money(total).length<=12 && LocalDensity.current.fontScale<=1.1f) Text(money(total),fontWeight=FontWeight.Bold,fontSize=12.sp)
            }
        }
        val legend:@Composable ()->Unit = {
            if(purchases.isEmpty()) Caption("В этом месяце расходов нет")
            if(!hidden && !ring && purchases.isNotEmpty()) Caption("Итог с учётом возвратов. Доли не показаны")
            slices.forEachIndexed { index,s ->
                Row(Modifier.fillMaxWidth().clickable { filter=s.categories }.heightIn(min=48.dp),
                    verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(5.dp)) {
                    if(ring) Box(Modifier.size(10.dp).background(palette[index],androidx.compose.foundation.shape.CircleShape))
                    Box(Modifier.weight(1f)) { metric(s.label,shown(s.amount,hidden)) }
                }
            }
        }
        if(ring && LocalDensity.current.fontScale<=1.1f && androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp>=385) {
            Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                chart()
                Column(Modifier.weight(1f)) { legend() }
            }
        } else {
            if(ring) Box(Modifier.align(Alignment.CenterHorizontally)) { chart() }
            legend()
        }
        if(tab==1 && !hidden) book.history(purchases,save)
    }
    if(tab==0 && selection==null) Panel {
        Big("Вне плана",size=19)
        Big(shown(analysis.spending.unplanned,hidden))
        Link("Смотреть покупки") { tab=2 }
    }
    Link("Журнал операций") { go("expenses") }
    Link("История месяцев") { go("months") }
    Link("Доходы, долги и баланс") { go("reports") }
    Link("Сравнение и лимиты") { go("spending") }
}
