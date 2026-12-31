package ru.balance.domain

import java.time.LocalDate
import java.time.YearMonth
import java.util.UUID
import kotlinx.serialization.Serializable

@Serializable
enum class Reply(val title:String) { LATER("Уточнить позже"), UNKNOWN("Не знаю"), CONFIRMED("Подтверждено") }

@Serializable
data class ClarificationRecord(
    val debtId:String, val date:String, val period:String, val reply:Reply,
    val revision:Long, val batch:String?, val value:Long?, val field:String,
    val source:String="USER"
)

@Serializable
data class SavedPlan(val id:String,val date:String,val amounts:Map<String,Long>,val revision:Long) {
    fun payments(book:Book)=book.active.filter {
        it.kind==Kind.PAYMENT && it.debtId in amounts && it.id.removePrefix("early|").startsWith("advisor|$id|")
    }
    fun remaining(book:Book):Map<String,Long> {
        val paid=payments(book).groupBy { it.debtId }
        return amounts.mapValues { (id,n) -> (n-paid[id].orEmpty().map { it.amount }.total()).coerceAtLeast(0) }
    }
}

fun Book.scheduleContributions(day:LocalDate,amounts:Map<String,Long>,revision:Long,today:LocalDate):Book {
    require(day>=today && amounts.isNotEmpty())
    require(amounts.all { (id,n) -> n>0 && debts.any { it.id==id && liability(it)>0 } })
    require(savedPlans.none { it.date==day.toString() && it.amounts==amounts }) { "План уже сохранён" }
    val plan=SavedPlan(UUID.randomUUID().toString(),day.toString(),amounts.toMap(),revision)
    return copy(savedPlans=savedPlans+plan).checked()
}

fun Book.answer(d:Debt,today:LocalDate,revision:Long,reply:Reply,value:Long?=null,
                deadline:LocalDate=today):Book {
    require(d in debts && (value!=null)==(reply==Reply.CONFIRMED))
    val batch=observations(d.id).lastOrNull()?.batch
    val field=if(d.card) "GRACE" else if(imports.any { it.debtId==d.id }) "METHOD" else "PAYMENT"
    val row=ClarificationRecord(d.id,today.toString(),YearMonth.from(deadline).toString(),reply,revision,batch,value,field)
    return copy(answers=answers+row).checked()
}

internal fun Book.validateAdvisor() {
    val ids=debts.map { it.id }.toSet()
    require(savedPlans.distinctBy { it.id }.size==savedPlans.size)
    for(plan in savedPlans) {
        require(UUID.fromString(plan.id).toString()==plan.id && plan.revision>=0)
        LocalDate.parse(plan.date)
        require(plan.amounts.isNotEmpty() && plan.amounts.all { (id,n) -> id in ids && n>0 })
        plan.amounts.values.total()
    }
    for(row in answers) {
        require(row.debtId in ids && row.revision>=0 && row.source=="USER")
        LocalDate.parse(row.date)
        YearMonth.parse(row.period)
        require(row.field in setOf("GRACE","METHOD","PAYMENT"))
        require((row.reply==Reply.CONFIRMED)==(row.value!=null) && (row.value ?: 0)>=0)
    }
}
