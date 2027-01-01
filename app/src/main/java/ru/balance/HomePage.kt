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
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import ru.balance.domain.*
import java.time.LocalDate
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import ru.balance.storage.ForecastReserve

internal class ForecastSettings(val key:String, val reserve:ForecastReserve, val prefs:SharedPreferences) {
    var generation by mutableIntStateOf(0)
}

@Composable internal fun rememberPreferences(space:String,slot:Int):ForecastSettings {
    val context = LocalContext.current
    return remember(space,slot) {
        val key = java.util.UUID.nameUUIDFromBytes("$space|$slot".toByteArray())
        ForecastSettings(key.toString(),(context.applicationContext as BalanceApp).local,context.getSharedPreferences("ui21-$key",0))
    }
}

internal fun shown(value:Long, hidden:Boolean) = if (hidden) "•••• ₽" else money(value)

@Composable internal fun PageHeader(title:String, back:(()->Unit)?, subtitle:String="",
                                    actions:@Composable RowScope.()->Unit = {}) {
    Row(Modifier.fillMaxWidth().heightIn(min=48.dp), verticalAlignment=Alignment.CenterVertically) {
        if (back!=null) IconButton(back) { Icon(Icons.AutoMirrored.Outlined.ArrowBack,"Назад") }
        Column(Modifier.weight(1f)) {
            Big(title,size=23)
            if (subtitle.isNotBlank()) Text(subtitle,color=positive)
        }
        actions()
    }
}

@Composable internal fun Sections(names:List<String>, active:Int, select:(Int)->Unit) {
    val wide = LocalDensity.current.fontScale>1.15f
    Row(Modifier.fillMaxWidth().then(if(wide) Modifier.horizontalScroll(rememberScrollState()) else Modifier)) {
        names.forEachIndexed { index, name ->
            val selected = index==active
            Column((if(wide) Modifier.width(IntrinsicSize.Max) else Modifier.weight(1f))
                .semantics { this.selected=selected }.clickable { select(index) }, horizontalAlignment=Alignment.CenterHorizontally) {
                Box(Modifier.heightIn(min=48.dp).padding(horizontal=3.dp),contentAlignment=Alignment.Center) {
                    Text(name,color=if(selected) primary else colors.onSurfaceVariant,
                        fontSize=if(names.size>3) 13.sp else 15.sp,
                        fontWeight=if(selected) FontWeight.Bold else FontWeight.Medium)
                }
                HorizontalDivider(thickness=if(selected) 3.dp else 1.dp,color=if(selected) primary else colors.outlineVariant)
            }
        }
    }
}

@Composable internal fun AmountRow(label:String,value:String="",icon:ImageVector?=null,
                                    tint:Color=primary, note:String="", bank:Debt?=null, click:()->Unit) {
    val stacked = LocalDensity.current.fontScale>1.2f || value.length>13 && "₽" in value ||
        (value.length>17 && androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp<380)
    Row(Modifier.fillMaxWidth().clickable(onClick=click).heightIn(min=48.dp),
        horizontalArrangement=Arrangement.spacedBy(9.dp),verticalAlignment=Alignment.CenterVertically) {
        if (bank!=null) BankMark(bank) else if(icon!=null) Icon(icon,null,tint=tint)
        Column(Modifier.weight(1f)) {
            Text(label,fontWeight=FontWeight.SemiBold)
            if(note.isNotBlank()) Caption(note)
            if(stacked && value.isNotBlank()) Title(value)
        }
        if(value.isEmpty()) Icon(Icons.Outlined.ChevronRight,null,tint=colors.onSurfaceVariant)
        else if(!stacked) Text(value,fontSize=if(value.length>14) 14.sp else 17.sp,
            fontWeight=if("₽" in value) FontWeight.Bold else FontWeight.Medium)
    }
}

private data class Shortcut(val title:String,val icon:ImageVector,val route:String,val color:Color)
private val shortcuts = listOf(
    Shortcut("Расход",Icons.Outlined.Restaurant,"quickExpense",Color(0xFF2167EF)),
    Shortcut("Доход",Icons.Outlined.South,"quickIncome",Positive),
    Shortcut("Перевод",Icons.Outlined.SwapHoriz,"quickTransfer",Color(0xFF2167EF)),
    Shortcut("Платёж по кредиту",Icons.Outlined.CalendarToday,"chooseDebt",Color(0xFF8052DD)),
    Shortcut("Досрочное погашение",Icons.Outlined.RocketLaunch,"calculator",Color(0xFFBE6300))
)

@Composable internal fun AddActions(go:(String)->Unit) {
    Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal=Gutter).navigationBarsPadding()) {
        Big("Добавить",size=23)
        shortcuts.forEach {
            Row(Modifier.fillMaxWidth().clickable { go(it.route) }.heightIn(min=54.dp),
                verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                Icon(it.icon,null,Modifier.background(it.color,MaterialTheme.shapes.small).padding(6.dp),tint=Color.White)
                Text(it.title,Modifier.weight(1f),fontSize=17.sp,fontWeight=FontWeight.SemiBold)
                Icon(Icons.Outlined.ChevronRight,null)
            }
            HorizontalDivider()
        }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable internal fun currentPayday(book:Book,settings:ForecastSettings):Payday? {
    val prefs=settings.prefs
    var today by remember { mutableStateOf(LocalDate.now()) }
    var tick by remember { mutableIntStateOf(0) }
    DisposableEffect(prefs) {
        val listener=SharedPreferences.OnSharedPreferenceChangeListener { _,key-> if(key in setOf("plan","once","reserve")) tick++ }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    LaunchedEffect(Unit) { while(true) { kotlinx.coroutines.delay(30000); today=LocalDate.now() } }
    return calculation(book,today,tick,settings.generation) {
        book.payday(today,prefs.getString("plan","").orEmpty(),
            prefs.getString("once",null)?.let(LocalDate::parse),settings.reserve.readReserve(settings.key))
    }
}

@Composable internal fun HomePage(book:Book,settings:ForecastSettings,hidden:Boolean,eye:()->Unit,
                                  go:(String)->Unit,details:Boolean) {
    val prefs=settings.prefs
    val result = currentPayday(book,settings)
    if(result==null) { Caption("Обновляем прогноз…"); return }
    val today=LocalDate.now()
    val until=result.until
    val context=LocalContext.current
    fun amount(n:Long)=shown(n,hidden)
    val color=primary
    Panel {
        Row(verticalAlignment=Alignment.CenterVertically) {
            Column(Modifier.weight(1f).clickable(enabled=!details) { go("payday") }.padding(vertical=5.dp)) {
                Big(if(details && until!=null) "До зарплаты · "+until.ruDay() else "Свободно до зарплаты",size=19)
                if (until==null) Text("Выберите поступление",color=primary)
                else Big(amount(result.free!!),size=36)
            }
            if (!details) IconButton(eye) {
                Icon(if(hidden) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                    if(hidden) "Показать суммы" else "Скрыть суммы")
            }
        }
        if (until!=null) {
            val gap=result.gap
            when {
                gap!=null -> Text("Дефицит с "+gap.first.ruDay()+" · "+amount(gap.second),color=negative)
                !result.complete -> Caption("Оценка по известным суммам. Уточните график и счета")
                details -> Text("Денег хватает по плану",color=positive)
                result.wholeRubles!=null -> Text(amount(result.wholeRubles!!)+" в день",color=positive,fontSize=19.sp,fontWeight=FontWeight.Bold)
                else -> Caption("Поступление сегодня")
            }
        }
        if(details && !hidden && until!=null && result.steps.isNotEmpty()) {
            Canvas(Modifier.fillMaxWidth().height(100.dp)) {
                val start=(result.liquid-result.reserve).toDouble()
                val min=result.free!!.toDouble()
                val span=(start-min).coerceAtLeast(1.0)
                val widthDays=(until.toEpochDay()-today.toEpochDay()+1).toFloat()
                val path=androidx.compose.ui.graphics.Path()
                var y=0f
                path.moveTo(0f,y)
                result.steps.forEach {
                    val x=(maxOf(today,it.event.date).toEpochDay()-today.toEpochDay()+0.5f)*size.width/widthDays
                    path.lineTo(x,y)
                    y=((start-it.balance)/span*size.height*.8).toFloat()
                    path.lineTo(x,y)
                }
                path.lineTo(size.width,y)
                drawPath(path,color,style=androidx.compose.ui.graphics.drawscope.Stroke(2.dp.toPx()))
                path.lineTo(size.width,size.height); path.lineTo(0f,size.height); path.close()
                drawPath(path,color.copy(alpha=.09f))
            }
            metric(today.shortRu(),until.shortRu())
        }
    }
    if(!details) {
        Panel {
            AmountRow("На счетах",amount(result.liquid),Icons.Outlined.Layers) { go("accounts") }
            HorizontalDivider()
            AmountRow("Обязательства",if(until==null) "Уточнить" else amount(result.obligations),
                Icons.Outlined.Assignment,Color(0xFF8650D8)) { go("payday") }
        }
        Row(horizontalArrangement=Arrangement.spacedBy(9.dp)) {
            shortcuts.take(3).forEach {
                Surface(onClick={go(it.route)},modifier=Modifier.weight(1f),shape=MaterialTheme.shapes.medium,
                    border=BorderStroke(1.dp,colors.outlineVariant.copy(alpha=.45f))) {
                    Column(Modifier.padding(vertical=16.dp),horizontalAlignment=Alignment.CenterHorizontally) {
                        Icon(it.icon,null,tint=if(it.route=="quickIncome") positive else primary)
                        Text(it.title,Modifier.padding(top=6.dp),fontSize=14.sp)
                    }
                }
            }
        }
        Panel {
            Row(verticalAlignment=Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) { Big("Ближайшие платежи",size=18) }
                Link("Все") { go("creditCalendar") }
            }
            if(result.upcoming.isEmpty()) Caption("Нет известных платежей на год")
            result.upcoming.forEachIndexed { index,event ->
                if(index>0) HorizontalDivider()
                val debt=book.debts.first { it.id==event.debtId }
                AmountRow(debt.caption,amount(event.amount),bank=debt,note=when {
                    event.date<today -> "Просрочено · "+event.date.shortRu()
                    event.date==today -> "Сегодня"
                    else -> event.date.shortRu()
                }) { go("debt:"+event.debtId) }
            }
        }
        Surface(color=Color(0xFFFFB300).copy(alpha=.12f),shape=MaterialTheme.shapes.medium) {
            Box(Modifier.padding(horizontal=12.dp)) {
                AmountRow("Советник","Как погасить быстрее",Icons.Outlined.Lightbulb,Color(0xFFBA6900)) { go("calculator") }
            }
        }
        return
    }
    if(until!=null) Panel {
        Title("Как изменится остаток")
        AmountRow("Сегодня",amount(result.liquid),Icons.Outlined.CalendarToday) { go("accounts") }
        if(result.reserve>0) metric("Защищённый запас",amount(result.reserve))
        result.steps.forEach {
            HorizontalDivider()
            AmountRow(it.event.date.shortRu()+" · "+it.event.title,amount(it.balance),
                note="По плану −"+amount(it.event.amount),bank=book.debts.find { d-> d.id==it.event.debtId }) {
                go(if(it.event.debtId.isEmpty()) "calendar:"+it.event.date else "debt:"+it.event.debtId)
            }
        }
        Caption("Включены минимумы без доплат за льготу. Расходы в день зарплаты учтены до зачисления.")
    }
    Panel {
        Title("Следующее поступление")
        result.choices.forEach { event ->
            AmountRow(event.title,event.date.ruDay(),Icons.Outlined.CalendarMonth) {
                prefs.edit().remove("once").putString("plan",event.planId).apply()
            }
        }
        Link("Указать разовую дату") {
            android.app.DatePickerDialog(context,{ _,y,m,d ->
                prefs.edit().remove("plan").putString("once",LocalDate.of(y,m+1,d).toString()).apply()
            },today.year,today.monthValue-1,today.dayOfMonth).apply {
                datePicker.minDate=System.currentTimeMillis()
                datePicker.maxDate=today.plusYears(1).atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
            }.show()
        }
        if(!hidden) {
            val scope=rememberCoroutineScope()
            var error by remember { mutableStateOf(false) }
            if(error) Text("Запас не сохранён. Повторите попытку",color=negative)
            val raw=field("Защищённый запас, ₽",result.reserve.input(),true)
            submit("Применить запас",(parseMoney(raw) ?: -1)>=0) {
                scope.launch {
                    try {
                        withContext(Dispatchers.IO) { settings.reserve.writeReserve(settings.key,parseMoney(raw)!!) }
                        settings.generation++
                    } catch (e:kotlinx.coroutines.CancellationException) { throw e }
                      catch (_:Exception) { error=true }
                }
            }
            Caption("Только на этом устройстве. Включите накопления один раз.")
        }
    }
}
