package ru.balance.domain

import java.time.LocalDate
import java.time.YearMonth
import java.util.UUID
import kotlinx.serialization.json.*

data class ProjectionMonth(val date:LocalDate,val base:Long,val left:Long,val amounts:Map<String,Long>,
                           val released:Long,val interest:Long,val paidOff:List<String>)

fun Book.months(start:LocalDate, extra:Long, redirect:Boolean, aim:Aim, today:LocalDate,
                until:LocalDate?=null):List<ProjectionMonth> {
    require(start>=today && extra>=0)
    val open=debts.filter { liability(it)>0 }.sortedBy { it.id }
    val base=open.associateWith { liability(it) }.toMutableMap()
    val left=base.toMutableMap()
    val due=open.associateWith { dues(it) }
    val index=open.associateWith { 0L }.toMutableMap()
    // Остаток процентов ведётся отдельно. Между датами начисляем только на тело.
    val principal=open.associateWith { remaining(it) }.toMutableMap()
    val basePrincipal=principal.toMutableMap()
    val previous=open.associateWith { today }.toMutableMap()
    val priorBase=previous.toMutableMap()
    val rulesById=open.associateWith { repaymentRules(it) }
    val cardTarget=open.filter { it.card }.associateWith { graceTarget(it,today) }
    val rows=mutableListOf<ProjectionMonth>()
    var released=0L
    val first=YearMonth.from(today)
    for(i in 0 until 360) {
        if(Thread.currentThread().isInterrupted) throw InterruptedException()
        val month=first.plusMonths(i.toLong())
        val day=month.atDay(minOf(start.dayOfMonth,month.lengthOfMonth()))
        val was=left.toMap()
        var interest=0L
        val available=if(day>=start && (until==null || day<=until)) extra else 0L
        var budget=Math.addExact(available,if(day>=start && redirect) released else 0)
        val amounts=linkedMapOf<String,Long>()
        fun apply(d:Debt,date:LocalDate,value:Long,baseline:Boolean):Long {
            val balances=if(baseline) base else left
            val bodies=if(baseline) basePrincipal else principal
            val dates=if(baseline) priorBase else previous
            val body=bodies.getValue(d)
            val balance=balances.getValue(d)
            if(balance==0L) return 0L
            val charge=if(d.card || d.rate<0) 0L else contract(d).charge(d,body,0,0,
                dates.getValue(d),date,true,accrual(d))
            if(!baseline) interest=Math.addExact(interest,charge)
            val dueNow=Math.addExact(balance,charge)
            val used=minOf(value,dueNow)
            balances[d]=dueNow-used
            bodies[d]=minOf(body,dueNow-used)
            dates[d]=date
            return used
        }
        fun regular(through:LocalDate) {
            for(d in open) {
                val periods=due.getValue(d)
                val n=index.getValue(d)
                val date=periods.date(n)
                if(date>through || date<today || d.card && n>0) continue
                index[d]=n+1
                val payment=if(d.card) quote(d,0,today.toString(),today).minimum else periods.unpaid(n)
                if(payment==null || payment<=0L) continue
                apply(d,date,payment,true)
                apply(d,date,payment,false)
            }
        }
        regular(day.minusDays(1))
        val ranked=open.sortedWith(compareBy<Debt> { d ->
            val balance=left.getValue(d)
            when(aim) {
                Aim.COUNT,Aim.SMALL -> balance
                Aim.ORDER -> customOrder.indexOf(d.id).takeIf { it>=0 }?.toLong() ?: Long.MAX_VALUE
                Aim.FAST -> -balance/d.payment.coerceAtLeast(1)
                Aim.LOAD -> -d.payment
                Aim.SAFE -> if(d.card && cardTarget[d]?.first?.let { it>=day.toString() }==true) Long.MIN_VALUE else -effective(d,day).rate.toLong()
                Aim.MIX -> if(balance<=budget) -100001L else -effective(d,day).rate.toLong()
                else -> -effective(d,day).rate.toLong()
            }
        }.thenBy { it.id })
        for(d in ranked) {
            val value=left.getValue(d)
            val rules=rulesById.getValue(d)
            if(value==0L || budget==0L) continue
            val close=Math.addExact(value,if(d.card || d.rate<0) 0L else contract(d).charge(
                d,principal.getValue(d),0,0,previous.getValue(d),day,true,accrual(d)))
            val pay=minOf(close,budget)
            if(pay<=0 || (rules["earlyFee"]?.toLong() ?: 0)>0 ||
                rules["execution"]=="DUE" && due.getValue(d).date(index.getValue(d))!=day ||
                pay<close && (rules["method"]=="FULL" || pay<(rules["minimumExtra"]?.toLong() ?: 0))) continue
            val used=apply(d,day,pay,false)
            amounts[d.id]=used
            budget-=used
        }
        regular(month.atEndOfMonth())
        val closed=open.filter { was.getValue(it)>0 && left.getValue(it)==0L }
        val gain=closed.filterNot { it.card }.map { it.payment }.total()
        released=Math.addExact(released,gain)
        rows+=ProjectionMonth(day,base.values.total(),left.values.total(),amounts,gain,interest,closed.map { it.id })
        if(left.values.all { it==0L } && (base.values.all { it==0L } || base.any { it.key.card && it.value>0 })) break
        if(available==0L && left.all { it.value==0L || it.key.card && index.getValue(it.key)>0 } && day>=start) break
    }
    return rows
}

fun Book.goalAmount(goal:Int, target:Long, date:LocalDate, today:LocalDate):Long? {
    val open=debts.filter { liability(it)>0 }
    if(open.isEmpty()) return null
    return when(goal) {
        0 -> {
            if(target<=0) return null
            val loans=open.filterNot { it.card }
            fun meets(n:Long)=advise(n,today,today,Aim.LOAD).shares.map { it.quote.drop.coerceAtLeast(0) }.total()>=target
            var high=loans.map(::liability).total()
            if(!meets(high)) return null
            var low=0L
            while(low<high) {
                val mid=low+(high-low)/2
                if(meets(mid)) high=mid else low=mid+1
            }
            low.takeIf { meets(it) }
        }
        1 -> {
            if(date<today || date>today.plusYears(29)) return null
            fun meets(n:Long)=months(today,n,true,Aim.FAST,today).firstOrNull { it.left==0L }?.date?.let { it<=date }==true
            var high=totalDebt
            var low=0L
            while(low<high) {
                val mid=low+(high-low)/2
                if(meets(mid)) high=mid else low=mid+1
            }
            low.takeIf { meets(it) }
        }
        2 -> open.filter { it.card }.mapNotNull { graceTarget(it,today)?.second }.takeIf { it.isNotEmpty() }?.total()
        else -> open.mapNotNull { d ->
            val q=quote(d,999999999999999L,today.toString(),today)
            (q.applied+q.fee).takeIf { q.left==0L && q.applied>0 && q.issue==null }
        }.minOrNull()
    }
}

fun Book.recordContribution(d:Debt, account:String, amount:Long, interest:Long, day:LocalDate,
                            today:LocalDate, member:String, key:String):Book {
    require(day<=today) { "Будущий взнос можно только запланировать" }
    val entry=Entry(Kind.PAYMENT,amount,account,day.toString(),"Платёж",member,
        debtId=d.id,interest=interest,id=(if(d.card) "" else "early|")+key)
    if(entries.any { it.id==entry.id }) return post(entry)
    require(d in debts && amount>0 && interest in 0..amount && amount-interest<=remaining(d))
    require(afterCutoff(entry,snapshot(d.id)?.data?.day)) { "Дата уже учтена в снимке банка" }
    require(active.none { it.kind==Kind.PAYMENT && it.debtId==d.id && it.amount==amount && it.date==entry.date }) {
        "Такой платёж уже есть. Проверьте журнал."
    }
    return post(entry)
}

fun Book.clarify(d:Debt, value:Long, deadline:LocalDate, revision:Long, today:LocalDate):Book {
    require(d in debts && value>=0)
    val last=imports.lastOrNull { it.debtId==d.id }
    if(last==null) {
        val updated=if(d.card) {
            require(deadline>=today && value<=d.limit)
            d.copy(grace=deadline.toString(),graceSince=today.toString(),graceAmount=value)
        } else d.copy(payment=value.also { require(it>0) })
        return withDebt(updated,debtStarts[d.id].orEmpty(),today)
    }
    val product=last.product
    val p=buildJsonObject {
        product.filterKeys { it in setOf("id","name","owner","bank","type","asOf") }.forEach { (k,v) -> put(k,v) }
        put("sourceId","manual")
        put("baseBatch",last.batch)
        if(d.card) putJsonObject("values") {
            val cutoff=snapshot(d.id)?.data?.day
            val paid=active.filter { it.debtId==d.id && it.kind==Kind.PAYMENT && afterCutoff(it,cutoff) }.map { it.amount }.total()
            put("GRACE",Math.addExact(value,paid))
        }
        else putJsonObject("repayment") { put("method",listOf("BOTH","TERM","PAYMENT","FULL")[value.toInt()]) }
    }
    val patch=buildJsonObject {
        put("version",2); put("mode","PATCH"); put("format","Balance Import"); put("currency","RUB")
        put("importId","manual-"+UUID.randomUUID().toString()); put("generatedAt",java.time.OffsetDateTime.now().toString())
        put("asOf",today.toString())
        putJsonArray("sources") { addJsonObject {
            put("id","manual"); put("kind","SCREEN"); put("origin","USER_CONFIRMED"); put("date",today.toString())
        } }
        putJsonArray("products") { add(p) }
    }
    return BalanceImport.read(patch.toString().encodeToByteArray(),this).preview(revision).result.book
}
