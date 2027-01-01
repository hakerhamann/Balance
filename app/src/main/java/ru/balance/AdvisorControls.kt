package ru.balance

import android.app.DatePickerDialog
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.*
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import ru.balance.domain.*

internal fun LocalDate.ruDay(pattern:String="d MMMM")=format(DateTimeFormatter.ofPattern(pattern,Locale.forLanguageTag("ru")))
internal val Debt.caption get()=bank.ifBlank { name }
internal val Debt.subtitle get()=listOf(owner,if(card) "Карта" else type,name.takeIf { it!=caption }.orEmpty()).filter { it.isNotBlank() }.distinct().joinToString(" · ")
internal val colors @Composable get()=MaterialTheme.colorScheme
internal val good @Composable get()=if(colors.background==Color(0xFF10151D)) Color(0xFF71DB99) else Positive

@Composable internal fun PrimaryAction(text:String,click:()->Unit) {
    MaterialTheme(typography=MaterialTheme.typography.copy(labelLarge=MaterialTheme.typography.labelLarge.copy(
        fontSize=18.sp,lineHeight=22.sp,fontWeight=FontWeight.Bold))) { Action(text,click) }
}
@Composable internal fun Big(text:String,color:Color=colors.onSurface,size:Int=30) {
    Text(text,fontSize=size.sp,lineHeight=(size+6).sp,fontWeight=FontWeight.Bold,color=color)
}
@Composable internal fun MoneyInput(label:String,value:String,small:Boolean=false,modifier:Modifier=Modifier,change:(String)->Unit) {
    val focus=LocalFocusManager.current
    OutlinedTextField(value,{ change(it.take(16)) },modifier.fillMaxWidth(),singleLine=true,
        label=if(label.isBlank()) null else ({ Text(label) }),suffix={Text("₽")},
        visualTransformation=groupedMoney,keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Decimal,imeAction=ImeAction.Done),
        keyboardActions=KeyboardActions(onDone={ focus.clearFocus() }),
        textStyle=LocalTextStyle.current.copy(fontWeight=FontWeight.Bold,fontSize=if(small) 18.sp else 25.sp),
        colors=OutlinedTextFieldDefaults.colors(unfocusedContainerColor=colors.surface,focusedContainerColor=colors.surface),
        shape=RoundedCornerShape(10.dp))
}
@Composable internal fun DateSelect(day:LocalDate,today:LocalDate,month:Boolean=false,change:(LocalDate)->Unit) {
    val context=LocalContext.current
    Row(Modifier.fillMaxWidth().clickable {
        DatePickerDialog(context,{ _,y,m,d -> change(LocalDate.of(y,m+1,d)) },day.year,day.monthValue-1,day.dayOfMonth).show()
    }.heightIn(min=48.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)) {
        Icon(Icons.Outlined.CalendarToday,"Изменить дату",tint=colors.primary)
        Text(if(month) "Старт · "+day.ruDay("LLLL yyyy") else (if(day==today) "Сегодня, " else "")+day.ruDay(if(day.year==today.year) "d MMMM" else "d MMMM yyyy"),Modifier.weight(1f))
        Icon(Icons.Outlined.KeyboardArrowDown,null)
    }
}
@Composable internal fun Picker(label:String,values:List<String>,select:(Int)->Unit) {
    var menu by remember { mutableStateOf(false) }
    Box {
        Row(Modifier.fillMaxWidth().heightIn(min=48.dp).clickable { menu=true },verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)) {
            Icon(Icons.Outlined.CreditCard,null,tint=colors.primary)
            Text(label,Modifier.weight(1f),fontWeight=FontWeight.Medium)
            Icon(Icons.Outlined.KeyboardArrowDown,"Выбрать")
        }
        DropdownMenu(menu,{menu=false}) {
            values.forEachIndexed { i,v -> DropdownMenuItem({Text(v)},{menu=false;select(i)}) }
        }
    }
}
@Composable internal fun Banner(label:String,warning:Boolean=false,click:(()->Unit)?=null) {
    val shade=if(warning) Color(0xFFE99A19) else colors.primary
    Row(Modifier.fillMaxWidth().background(if(warning) shade.copy(alpha=.16f) else colors.secondaryContainer,MaterialTheme.shapes.medium)
        .then(if(click==null) Modifier else Modifier.clickable(onClick=click)).padding(14.dp),
        verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)) {
        Icon(if(warning) Icons.Outlined.Schedule else Icons.Outlined.Info,null,tint=shade)
        Text(label,Modifier.weight(1f))
        if(click!=null) Icon(Icons.Outlined.KeyboardArrowRight,null)
    }
}
@Composable internal fun BankMark(d:Debt) {
    val palette=listOf(Color(0xFF1954CA),Color(0xFF006C53),Color(0xFFA42F38),Color(0xFF6142AC))
    val mark=when {
        d.caption.contains("сбер",true) -> Color(0xFF128335)
        d.caption.contains("альфа",true) -> Color(0xFFC52030)
        d.caption.contains("ozon",true) || d.caption.contains("озон",true) -> Color(0xFF1559DD)
        else -> palette[Math.floorMod(d.caption.hashCode(),palette.size)]
    }
    Box(Modifier.size(39.dp).background(mark,RoundedCornerShape(9.dp)),contentAlignment=Alignment.Center) {
        if(d.bank.isNotBlank()) Text(d.bank.trim().take(1).uppercase(),fontWeight=FontWeight.Bold,
            fontSize=19.sp,color=Color.White)
        else Icon(if(d.card) Icons.Outlined.CreditCard else Icons.Outlined.AccountBalance,null,tint=Color.White)
    }
}
@Composable internal fun Shares(parts:List<Long>,labels:Boolean=true) {
    val palette=listOf(colors.primary,good,Color(0xFF008C9F),Color(0xFF8561C4))
    val total=parts.sum()
    Row(Modifier.fillMaxWidth().height(if(labels) 32.dp else 19.dp).clip(MaterialTheme.shapes.small).background(colors.surfaceVariant,MaterialTheme.shapes.small)) {
        parts.forEachIndexed { i,n -> if(n>0) {
            val portion=n.toFloat()/total
            Box(Modifier.weight(portion).fillMaxHeight().background(palette[i%palette.size]),contentAlignment=Alignment.Center) {
                if(labels && portion>.095f) Text(percent(n,total).replace(",0 ","").replace(" ",""),color=if(palette[i%palette.size].luminance()>.42f) Color.Black else Color.White,
                    fontSize=if(portion<.16f) 11.sp else 14.sp,fontWeight=FontWeight.Bold)
            }
        } }
    }
}
@Composable internal fun Mode(monthly:Boolean,select:(Boolean)->Unit) =
    Segments(listOf("Разово","Ежемесячно"),if(monthly) 1 else 0) { select(it==1) }

@Composable internal fun Segments(names:List<String>,selected:Int,select:(Int)->Unit) {
    Row(Modifier.fillMaxWidth().background(colors.surfaceVariant,MaterialTheme.shapes.medium)) {
        names.forEachIndexed { i,s ->
            val active=i==selected
            Box(Modifier.weight(1f).background(if(active) colors.secondaryContainer else Color.Transparent,MaterialTheme.shapes.medium)
                .semantics { this.selected=active }.clickable { select(i) }.heightIn(min=48.dp),contentAlignment=Alignment.Center) {
                Text(s,fontWeight=if(active) FontWeight.Bold else FontWeight.Medium)
            }
        }
    }
}
@Composable internal fun BalanceChart(rows:List<ProjectionMonth>,opening:Long) {
    val blue=colors.primary
    val gray=colors.onSurfaceVariant.copy(alpha=.86f)
    val top=maxOf(1L,opening,rows.maxOf { maxOf(it.base,it.left) })
    Caption("Остаток долга · от "+money(opening))
    Row(Modifier.fillMaxWidth()) {
        Column(Modifier.height(137.dp).padding(end=6.dp),verticalArrangement=Arrangement.SpaceBetween,
            horizontalAlignment=Alignment.End) {
            for(i in 4 downTo 0) {
                val value=top/4*i
                Caption(when {
                    value>=100000000 -> (value/1000000L).let { "${it/100},${it%100/10} млн" }
                    value>=100000 -> "${value/100000} тыс."
                    else -> (value/100).toString()
                })
            }
        }
        Canvas(Modifier.weight(1f).height(137.dp)) {
            repeat(5) { i -> drawLine(gray.copy(alpha=.22f),androidx.compose.ui.geometry.Offset(size.width*i/4,0f),androidx.compose.ui.geometry.Offset(size.width*i/4,size.height)) }
            repeat(5) { i -> drawLine(gray.copy(alpha=.22f),androidx.compose.ui.geometry.Offset(0f,size.height*i/4),androidx.compose.ui.geometry.Offset(size.width,size.height*i/4)) }
            fun line(color:Color,values:List<Long>) {
                fun point(i:Int,v:Long)=androidx.compose.ui.geometry.Offset(size.width*i/values.size,size.height*(1-v.toFloat()/top))
                var last=point(0,opening)
                values.forEachIndexed { i,v ->
                    val next=point(i+1,v)
                    drawLine(color,last,next,3.dp.toPx(),cap=StrokeCap.Round)
                    last=next
                }
            }
            line(gray,rows.map { it.base })
            line(blue,rows.map { it.left })
        }
    }
    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween) {
        Caption(rows.first().date.ruDay("LLL yyyy")); Caption(rows.last().date.ruDay("LLL yyyy"))
    }
    Row(horizontalArrangement=Arrangement.spacedBy(12.dp)) {
        Text("━ С доплатой",color=blue); Text("━ Без доплаты",color=gray)
    }
}
