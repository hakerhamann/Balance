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

@Composable internal fun CreditTabs(active:Int,go:(String)->Unit) {
    Sections(listOf("Обзор","Календарь","Досрочно"),active) {
        if(it!=active) go(listOf("debts","creditCalendar","calculator")[it])
    }
}

@Composable internal fun AddContract(go:(String)->Unit) {
    val pick=LocalBankPicker.current
    var menu by rememberSaveable { mutableStateOf(false) }
    Box {
        IconButton({ menu=true }) { Icon(Icons.Outlined.Add,"Добавить договор",tint=primary) }
        DropdownMenu(menu,{menu=false}) {
            DropdownMenuItem({Text("Добавить вручную")},{menu=false;go("addDebt")})
            DropdownMenuItem({Text("Импортировать JSON")},{menu=false;pick()})
        }
    }
}

@Composable internal fun ChooseContract(book:Book,go:(String)->Unit) {
    val debts=book.debts.filter { book.liability(it)>0 }
    if(debts.isEmpty()) Action("Добавить долг") { go("addDebt") }
    debts.forEach { debt ->
        Panel { AmountRow(debt.caption,money(book.liability(debt)),note=debt.subtitle,bank=debt) { go("pay:"+debt.id) } }
    }
}

@Composable internal fun Credits(book:Book,hidden:Boolean,go:(String)->Unit,calendar:Boolean) = with(book) {
    CreditTabs(if(calendar) 1 else 0,go)
    val today=LocalDate.now()
    val month=if(calendar) monthPicker(120) else YearMonth.now()
    val data=calculation(book,month,today) { paymentMonth(month,today) } ?: return@with
    fun amount(n:Long)=shown(n,hidden)
    if(calendar) {
        Panel { Title("Осталось внести"); Big(amount(data.left),positive,34) }
        val dates=(data.due.map { it.date }+data.paid.map { LocalDate.parse(it.date) }).distinct().sorted()
        if(dates.isEmpty()) Caption("За этот месяц платежей нет")
        dates.forEach { day ->
            data.due.filter { it.date==day }.forEach { item ->
                val debt=debts.single { it.id==item.debtId }
                Panel {
                    Row(verticalAlignment=Alignment.CenterVertically) {
                        Box(Modifier.weight(1f)) { Title(day.ruDay()) }; Big(amount(item.amount),size=18)
                    }
                    val state=when {
                        day<today -> "Просрочено"
                        day==today -> "Сегодня"
                        else -> "По графику"
                    }
                    Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                        BankMark(debt)
                        Column(Modifier.weight(1f).clickable { go("debt:"+debt.id) }.heightIn(min=48.dp)) {
                            Title(debt.caption)
                            Caption(state+if(item.partial) " · частично" else "")
                        }
                        Box(Modifier.widthIn(max=154.dp)) {
                            Link("Отметить оплату") { go("mark:"+item.debtId+"|"+day) }
                        }
                    }
                }
            }
            data.paid.filter { it.date==day.toString() }.forEach { e ->
                val d=debts.find { it.id==e.debtId }
                Panel {
                    AmountRow(day.ruDay()+" · "+(d?.caption ?: "Платёж"),amount(e.amount),bank=d,note="Оплачено") {
                        go("posting:"+e.id)
                    }
                }
            }
        }
        Link("Общий календарь и прогноз по дням") { go("calendar:"+month) }
        return@with
    }
    Panel {
        Title("Общий долг семьи")
        Big(amount(totalDebt),size=32)
        Text("В месяц "+amount(data.load),color=colors.onSurfaceVariant)
        if(debts.any { liability(it)>0 && (it.due==UNKNOWN_DATE || it.payment<=0 || !canForecast(it)) })
            Caption("По известным платежам. Уточните неполные данные")
    }
    val products=calculation(book,today) {
        debts.filter { it.card || liability(it)>0 }.map { d ->
            val grace=if(d.card) graceStatus(d,today)?.takeUnless { it.covered || it.expired } else null
            val date=minOf(nextPayment(d,today)?.date ?: LocalDate.MAX,
                grace?.let { LocalDate.parse(it.deadline) } ?: LocalDate.MAX)
            Triple(d,grace,date)
        }.sortedBy { it.third }
    } ?: return@with
    if(products.isEmpty()) Action("Добавить долг") { go("addDebt") }
    listOf(true,false).forEach { cards ->
        val rows=products.filter { it.first.card==cards }.take(2)
        if(rows.isNotEmpty()) Panel {
            Big(if(cards) "Кредитные карты" else "Кредиты",size=19)
            rows.forEachIndexed { index,(d,grace,_) ->
                if(index>0) HorizontalDivider()
                val note=if(cards) grace?.let { "Льгота ещё "+it.daysLeft+" дн." } ?: "Уточнить льготу" else ""
                AmountRow(d.caption,amount(liability(d)),bank=d,
                    note=listOf(d.subtitle,note).filter(String::isNotEmpty).joinToString(" · ")) { go("debt:"+d.id) }
            }
        }
    }
    OutlinedButton({go("allDebts")},Modifier.fillMaxWidth().heightIn(min=48.dp)) {
        Text("Все договоры · "+products.size)
    }
}

@Composable internal fun ContractPage(book:Book,d:Debt,hidden:Boolean,go:(String)->Unit) = with(book) {
    val balance=liability(d)
    fun amount(n:Long)=shown(n,hidden)
    Panel {
        Big("Остаток долга",size=20)
        Big(amount(balance),positive,34)
        if(!hidden && !d.card && d.initial>0 && balance in 0..d.initial &&
            (d.id !in bankHistory || snapshot(d.id)?.data?.principal!=null)) progress(d.initial-remaining(d),d.initial)
        if(d.card) {
            val split=cardBalance(d)
            if(d.id !in bankHistory) {
                metric("Покупки",amount(split.purchases))
                metric("Снятия",amount(split.cash))
            }
            val grace=graceStatus(d)
            metric("Для льготы",grace?.let { amount(it.required)+" · "+it.deadline } ?: "Уточнить")
            Link("Выписки и льготы") { go("statements:"+d.id) }
        }
    }
    if(balance>0) {
        Panel {
            Title(if(d.card) "Минимальный платёж" else "Ближайший платёж")
            val next=remember(book,d) { nextPayment(d) }
            if(next!=null) {
                Big(amount(next.amount)+" · "+next.date.ruDay(),size=22)
            } else Caption("Уточните график")
        }
        PrimaryAction("Внести платёж") { go("pay:"+d.id) }
        OutlinedButton({go("calculator:"+d.id)},Modifier.fillMaxWidth().heightIn(min=48.dp),
            shape=MaterialTheme.shapes.medium,border=BorderStroke(1.dp,primary)) { Big("Погасить досрочно",primary,18) }
    }
    Panel {
        AmountRow("График платежей",icon=Icons.Outlined.CalendarToday) { go("schedule:"+d.id) }
        AmountRow("Обновить данные",icon=Icons.Outlined.Refresh) { go("editDebt:"+d.id) }
        AmountRow("Условия договора",icon=Icons.Outlined.Description) { go("terms:"+d.id) }
    }
}
