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

import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import java.util.UUID

private data class Source(val key:String, val title:String, val account:String="", val card:String="")

@Composable internal fun ColumnScope.QuickEntry(book:Book,page:String,slot:Int,prefs:SharedPreferences,go:(String)->Unit,pinned:Boolean,
                                    save:(Book,String)->Unit) = with(book) {
    val kind=when(page) {
        "quickIncome" -> Kind.INCOME
        "quickTransfer" -> Kind.TRANSFER
        else -> Kind.EXPENSE
    }
    val expense=kind==Kind.EXPENSE
    val options=accounts.filterNot { it.archived }.map { Source("a:"+it.id,it.name+" · "+it.type,it.id) } +
        debts.filter { expense && it.card }.map { Source("c:"+it.id,it.name+" · "+it.owner+" · кредит",card=it.id) }
    if(options.isEmpty() || kind==Kind.TRANSFER && options.size<2) {
        Action(if(options.isEmpty()) "Добавьте действующий счёт" else "Добавьте второй счёт") { go("account") }
        return@with
    }
    val edit=LocalEdited.current
    val id=rememberSaveable { UUID.randomUUID().toString() }
    var key by rememberSaveable { mutableStateOf(prefs.getString("source",null)) }
    val source=options.find { it.key==key } ?: options.first()
    val destinations=options.filter { it!=source }
    var target by rememberSaveable { mutableStateOf("") }
    val dest=destinations.find { it.key==target } ?: destinations.firstOrNull()
    val frequent=remember(book,slot) {
        val counts=active.filter { it.kind==Kind.EXPENSE && it.member==members.getOrNull(slot-1) }
            .groupingBy { it.category }.eachCount()
        categories.sortedByDescending { counts[it] ?: 0 }.take(5)
    }
    var category by rememberSaveable { mutableStateOf(frequent.firstOrNull().orEmpty()) }
    var menu by rememberSaveable { mutableStateOf(false) }
    var raw by rememberSaveable { mutableStateOf("") }
    var spontaneous by rememberSaveable { mutableStateOf(false) }
    var expanded by rememberSaveable { mutableStateOf(false) }
    var comment by rememberSaveable { mutableStateOf("") }
    var day by rememberSaveable { mutableStateOf(LocalDate.now()) }
    var error by rememberSaveable { mutableStateOf("") }
    val focus=remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    val scroll=rememberScrollState()
    Column(if(pinned) Modifier.weight(1f,fill=false).verticalScroll(scroll) else Modifier.fillMaxWidth(),
        verticalArrangement=Arrangement.spacedBy(8.dp)) {
        Panel {
            MoneyInput("Сумма, ₽",raw,modifier=Modifier.focusRequester(focus)) { raw=it; edit() }
            if(expense) {
                val names=if(category in categories && category !in frequent) frequent.take(4)+category else frequent
                (names+"Ещё").chunked(3).forEach { line ->
                    Row(horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                        line.forEach { name ->
                            val selected=name==category
                            val icon=when(name) {
                                "Продукты" -> Icons.Outlined.ShoppingCart
                                "Транспорт","Бензин" -> Icons.Outlined.DirectionsCar
                                "Дом" -> Icons.Outlined.Home
                                "Здоровье" -> Icons.Outlined.FavoriteBorder
                                "Ещё" -> Icons.Outlined.MoreHoriz
                                "Кафе" -> Icons.Outlined.LocalCafe
                                else -> Icons.Outlined.Category
                            }
                            Surface(onClick={
                                if(name=="Ещё") menu=true
                                else {
                                    category=name
                                    edit()
                                }
                            },
                                modifier=Modifier.weight(1f),shape=MaterialTheme.shapes.small,
                                color=if(selected) colors.secondaryContainer else colors.surface,
                                border=BorderStroke(1.dp,if(selected) primary else colors.outlineVariant)) {
                                Column(Modifier.padding(vertical=6.dp),horizontalAlignment=Alignment.CenterHorizontally) {
                                    Icon(icon,if(selected) "Выбрано" else null,tint=when(name) {
                                        "Здоровье" -> negative
                                        "Транспорт","Бензин" -> Color(0xFFC17A00)
                                        else -> if(selected) primary else colors.onSurfaceVariant
                                    })
                                    Text(name,fontSize=13.sp)
                                }
                            }
                        }
                    }
                }
            }
        }
        if(menu) AlertDialog(onDismissRequest={menu=false},title={Title("Категории расходов")},
            text={Column(Modifier.verticalScroll(rememberScrollState())) {
                categories.forEach { name -> Link(name) { category=name;menu=false;edit() } }
            }},confirmButton={Link("Управление категориями") { menu=false;go("categories") }})
        Panel {
            Picker(source.title,options.map { it.title }) { key=options[it].key;edit() }
            if(kind==Kind.TRANSFER) Picker("Куда · "+dest!!.title,destinations.map { it.title }) {
                target=destinations[it].key;edit()
            }
            HorizontalDivider()
            DateSelect(day,LocalDate.now()) { day=it;edit() }
        }
        if(expense) Surface(shape=MaterialTheme.shapes.medium) {
            Row(Modifier.padding(horizontal=12.dp),verticalAlignment=Alignment.CenterVertically) {
                Text("Спонтанная покупка",Modifier.weight(1f))
                Switch(spontaneous,{spontaneous=it;edit()})
            }
        }
        Link(if(expanded) "Свернуть" else "Комментарий и параметры") { expanded=!expanded }
        if(expanded) {
            OutlinedTextField(comment,{comment=it.take(100);edit()},Modifier.fillMaxWidth(),label={ Text("Комментарий") })
            Caption("Автор · "+members.getOrNull(slot-1).orEmpty())
            Link("Все типы операций") { go("entry") }
        }
        if(error.isNotBlank()) Text(error,color=negative)
    }
    PrimaryAction("Сохранить") {
        try {
            val n=requireNotNull(parseMoney(raw)) { "Введите сумму с точностью до копеек" }
            require(day<=LocalDate.now()) { "Выберите сегодня или прошедшую дату" }
            require(!expense || category in categories) { "Выберите категорию" }
            val entry=Entry(kind,n,source.account,day.toString(),if(expense) category else kinds.getValue(kind),
                members.getOrNull(slot-1).orEmpty(),comment,spontaneous,source.card,
                if(kind==Kind.TRANSFER) dest!!.account else "",id=id)
            save(post(entry),source.key)
        } catch(e:IllegalArgumentException) { error=e.message ?: "Проверьте данные" }
          catch(_:ArithmeticException) { error="Сумма слишком велика" }
    }
}

@Composable internal fun MarkPayment(book:Book,debt:Debt,key:String,slot:Int,go:(String)->Unit,
                                     finish:(Book)->Unit) = with(book) {
    val due=LocalDate.parse(key)
    val today=LocalDate.now()
    val event=remember(book,key,today) { calendar(due,due,today).singleOrNull { it.debtId==debt.id } }
    if(event==null) { Caption("Платёж уже учтён или график изменился");return@with }
    val sources=accounts.filterNot { it.archived }
    if(sources.isEmpty()) { Action("Добавить счёт") { go("account") };return@with }
    val id=rememberSaveable { UUID.randomUUID().toString() }
    Title(debt.name+" · "+due.ruDay())
    Caption("Запись в журнале. Перевода в банк не будет.")
    val n=parseMoney(field("Сумма, ₽",event.amount.input(),true))
    val interest=parseMoney(field("В том числе проценты, ₽","0",true))
    val account=sources[chips(sources.map { it.name })]
    var date by rememberSaveable { mutableStateOf(minOf(today,due)) }
    DateSelect(date,today) { date=it }
    val similar=active.filter { it.debtId==debt.id && it.kind==Kind.PAYMENT && it.date==date.toString() }
    var checked by rememberSaveable(date,n) { mutableStateOf(false) }
    if(similar.isNotEmpty()) {
        Text("Уже записано за эту дату",color=negative)
        similar.forEach { Link(money(it.amount)) { go("posting:"+it.id) } }
        Row(verticalAlignment=Alignment.CenterVertically) {
            Checkbox(checked,{checked=it})
            Text("Это отдельный платёж")
        }
    }
    var error by rememberSaveable { mutableStateOf("") }
    if(error!="") Text(error,color=negative)
    submit("Подтвердить оплату",n!=null && interest!=null && (similar.isEmpty() || checked)) {
        try {
            finish(markPayment(event,Entry(Kind.PAYMENT,n!!,account.id,date.toString(),"Погашение",
                members.getOrNull(slot-1).orEmpty(),debtId=debt.id,interest=interest!!,id=id),today))
        } catch(e:IllegalArgumentException) { error=e.message ?: "Проверьте данные" }
          catch(_:ArithmeticException) { error="Сумма слишком велика" }
    }
}
