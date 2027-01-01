package ru.balance.domain

import java.time.LocalDate
import java.time.YearMonth
import java.util.UUID
import kotlinx.serialization.json.*

data class ProjectionMonth(val date:LocalDate,val base:Long,val left:Long,val amounts:Map<String,Long>,
                           val released:Long,val interest:Long,val paidOff:List<String>,val asOf:LocalDate=date,val fees:Long=0)

fun Book.months(start:LocalDate, extra:Long, redirect:Boolean, aim:Aim, today:LocalDate,
                until:LocalDate?=null,locks:Map<String,Long> = emptyMap(),
                excluded:Set<String> = emptySet()):List<ProjectionMonth> {
    require(start>=today && extra>=0)
    val current=at(today)
    if(current!==this) return current.months(start,extra,redirect,aim,today,until,locks,excluded)
    val open=debts.filter { liability(it)>0 }.sortedBy { it.id }
    require(locks.all { (id,n) -> n>=0 && id !in excluded && open.any { it.id==id } })
    val openings=open.filterNot { it.card }.mapNotNull { d ->
        if(!rateKnown(d) || snapshot(d.id)?.data?.let { it.principal==null }==true) null
        else try { d to loanOpening(d,today) } catch (_:IllegalArgumentException) { null }
    }.toMap()
    val base=open.associateWith { d -> openings[d]?.let { Math.addExact(remaining(d),it.second) } ?: liability(d) }.toMutableMap()
    val points=open.associateWith { d -> activePoints(d).associateBy { it.date } }
    val changed=mutableSetOf<Debt>()
    val blocked=mutableSetOf<Debt>()
    val prepaid=mutableMapOf<Debt,Long>()
    val left=base.toMutableMap()
    val due=open.associateWith { dues(it) }
    val index=open.associateWith { 0L }.toMutableMap()
    // Остаток процентов ведётся отдельно. Между датами начисляем только на тело.
    val principal=open.associateWith { remaining(it) }.toMutableMap()
    val basePrincipal=principal.toMutableMap()
    val previous=open.associateWith { openings[it]?.first ?: today }.toMutableMap()
    val priorBase=previous.toMutableMap()
    val rulesById=open.associateWith { repaymentRules(it) }
    val portions=open.filter { Rule.DIFFERENTIATED in snapshot(it.id)?.data?.rules.orEmpty() }
        .associateWith { quote(it,0,today.toString(),today).before.firstOrNull()?.principal }
    val cardTarget=open.filter { it.card }.associateWith { graceTarget(it,today) }
    val rows=mutableListOf<ProjectionMonth>()
    val forecast=if(accounts.isEmpty()) null else dailyForecast(today,today.plusDays(365))
    var spent=0L
    var released=0L
    val first=YearMonth.from(today)
    for(i in 0 until 360) {
        if(Thread.currentThread().isInterrupted) throw InterruptedException()
        val month=first.plusMonths(i.toLong())
        val day=maxOf(today,month.atDay(minOf(start.dayOfMonth,month.lengthOfMonth())))
        var asOf=month.atDay(1)
        var fees=0L
        val was=left.toMap()
        var interest=0L
        val available=if(day>=start && (until==null || day<=until)) extra else 0L
        var budget=Math.addExact(available,if(day>=start && redirect) released else 0)
        if(budget>0 && forecast!=null) {
            val through=day.plusMonths(1)
            val safe=if(through>forecast.last().date || forecast.any { it.date<day && it.balance<0 }) 0L
                else forecast.filter { it.date in day..through }.minOf { it.balance }.coerceAtLeast(0)
            budget=minOf(budget,(safe-spent).coerceAtLeast(0))
        }
        val amounts=linkedMapOf<String,Long>()
        fun apply(d:Debt,date:LocalDate,value:Long,baseline:Boolean,extraPayment:Boolean=false):Long {
            val balances=if(baseline) base else left
            val bodies=if(baseline) basePrincipal else principal
            val dates=if(baseline) priorBase else previous
            val body=bodies.getValue(d)
            val balance=balances.getValue(d)
            if(balance==0L || d in blocked) return 0L
            val charge=if(d !in openings) 0L else contract(d).charge(d,body,0,0,
                dates.getValue(d),date,true,accrual(d))
            val point=points.getValue(d)[date.toString()].takeIf { baseline || d !in changed }
            val dueNow=if(point!=null && !d.card)
                try { Math.addExact(body,point.costAt(body,Math.addExact(balance-body,charge))) }
                catch (_:IllegalArgumentException) {
                    // Противоречивый остаток не позволяет погасить договор в прогнозе.
                    blocked+=d
                    return 0L
                } else Math.addExact(balance,charge)
            if(!baseline) {
                asOf=maxOf(asOf,date)
                interest=Math.addExact(interest,(dueNow-balance).coerceAtLeast(0))
            }
            val portion=portions[d]
            val target=if(!extraPayment && portion!=null && (point==null || !baseline && d in changed))
                Math.addExact(portion,dueNow-body) else value
            val used=minOf(target,dueNow)
            balances[d]=dueNow-used
            bodies[d]=if(extraPayment && rulesById.getValue(d)["chargesFirst"]=="false")
                (body-used).coerceAtLeast(0) else minOf(body,dueNow-used)
            dates[d]=date
            return used
        }
        fun regular(through:LocalDate) {
            for(d in open) {
                val periods=due.getValue(d)
                val n=index.getValue(d)
                val date=periods.date(n)
                if(date>through || date<today || d.card && n>0 || !d.card && d !in openings) continue
                index[d]=n+1
                val payment=if(d.card) quote(d,0,today.toString(),today).minimum else periods.unpaid(n)
                if(payment==null || payment<=0L) continue
                apply(d,date,payment,true)
                apply(d,date,(payment-(prepaid[d] ?: 0L)).coerceAtLeast(0),false)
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
        for(d in ranked.sortedBy { it.id !in locks }) {
            val value=left.getValue(d)
            val rules=rulesById.getValue(d)
            if(value==0L || budget==0L || d in blocked || d.id in excluded || due.getValue(d).date(0)<today ||
                !d.card && (d !in openings || d.payment<=0)) continue
            val close=Math.addExact(value,if(d !in openings) 0L else contract(d).charge(
                d,principal.getValue(d),0,0,previous.getValue(d),day,true,accrual(d)))
            val fee=rules["earlyFee"]?.toLong() ?: 0L
            val pay=minOf(close,budget-fee,locks[d.id] ?: Long.MAX_VALUE)
            if(rules["chargesFirst"]!="false" && pay<=close-principal.getValue(d) && pay<close || pay<=0 ||
                rules["execution"]=="DUE" && due.getValue(d).date(index.getValue(d))!=day ||
                pay<close && (rules["method"]=="FULL" || pay<(rules["minimumExtra"]?.toLong() ?: 0))) continue
            changed+=d
            val used=apply(d,day,pay,false,true)
            if(d.card) prepaid[d]=Math.addExact(prepaid[d] ?: 0L,used)
            fees=Math.addExact(fees,fee)
            spent=Math.addExact(spent,Math.addExact(used,fee))
            budget-=fee
            amounts[d.id]=used
            budget-=used
        }
        regular(month.atEndOfMonth())
        val closed=open.filter { was.getValue(it)>0 && left.getValue(it)==0L }
        val gain=closed.filterNot { it.card }.map { it.payment }.total()
        released=Math.addExact(released,gain)
        rows+=ProjectionMonth(day,base.values.total(),left.values.total(),amounts,gain,interest,closed.map { it.id },asOf,fees)
        if(left.values.all { it==0L } && (base.values.all { it==0L } || base.any { it.key.card && it.value>0 })) break
        if(available==0L && left.all { it.value==0L || it.key.card && index.getValue(it.key)>0 } && day>=start) break
    }
    return rows
}

// Проверяем точки разрыва независимо. На больших интервалах это оценка.
internal fun candidateAmount(high:Long, thresholds:List<Long>, meets:(Long)->Boolean):Long? {
    if(high<=100) return (0L..high).firstOrNull(meets)
    val probes=(thresholds+listOf(0L,high/4,high/2,high-high/4,high))
        .flatMap { listOf(it-1,it,it+1) }.filter { it in 0..high }.distinct().sorted()
    var low=0L
    for(probe in probes) {
        if(Thread.currentThread().isInterrupted) throw InterruptedException()
        if(!meets(probe)) { low=probe+1; continue }
        var result=probe
        while(low<result) {
            val mid=low+(result-low)/2
            if(meets(mid)) result=mid else low=mid+1
        }
        if(meets(result)) return result
    }
    return null
}

fun Book.goalAmount(goal:Int, target:Long, date:LocalDate, today:LocalDate,start:LocalDate=today):Long? {
    val open=debts.filter { liability(it)>0 }
    if(open.isEmpty()) return null
    val thresholds=open.flatMap { d ->
        val rules=repaymentRules(d)
        val fee=rules["earlyFee"]?.toLong() ?: 0L
        listOfNotNull(liability(d),rules["minimumExtra"]?.toLong(),if(d.card) graceTarget(d,today)?.second else null)
            .map { Math.addExact(it,fee) }
    }
    val maximum=open.map { d ->
        val q=quote(d,Long.MAX_VALUE,start.toString(),today,repaymentRules(d)["method"]=="PAYMENT")
        Math.addExact(maxOf(q.applied,liability(d)),q.fee)
    }.total()
    return when(goal) {
        0 -> {
            if(target<=0) return null
            candidateAmount(maximum,thresholds) { n ->
                advise(n,start,today,Aim.LOAD).shares.map { it.quote.drop.coerceAtLeast(0) }.total()>=target
            }
        }
        1 -> {
            if(date<today || date>today.plusYears(29)) return null
            candidateAmount(maximum,thresholds) { n ->
                months(start,n,true,Aim.FAST,today,date).firstOrNull { it.left==0L }?.asOf?.let { it<=date }==true
            }
        }
        2 -> open.filter { it.card }.mapNotNull { graceTarget(it,today)?.second }.takeIf { it.isNotEmpty() }?.total()
        else -> open.mapNotNull { d ->
            val q=quote(d,999999999999999L,today.toString(),today)
            (q.applied+q.fee).takeIf { q.left==0L && q.applied>0 && q.issue==null }
        }.minOrNull()
    }
}

fun Book.recordContribution(d:Debt, account:String, amount:Long, interest:Long, day:LocalDate,
                            today:LocalDate, member:String, key:String,planId:String?=null):Book {
    require(day<=today) { "Будущий взнос можно только запланировать" }
    require(key.isNotBlank() && "|" !in key)
    val token=if(planId==null) key else "advisor|$planId|$key"
    val entry=Entry(Kind.PAYMENT,amount,account,day.toString(),"Платёж",member,
        debtId=d.id,interest=interest,id=(if(d.card) "" else "early|")+token)
    entries.find { it.id==entry.id }?.let {
        require(!it.cancelled) { "Операция отменена. Сформируйте новый взнос." }
        return post(entry)
    }
    if(planId!=null) {
        val plan=savedPlans.single { it.id==planId }
        require(amount<=(plan.remaining(this)[d.id] ?: 0L)) { "План изменён. Проверьте остаток." }
    }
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
            .answer(updated,today,revision,Reply.CONFIRMED,value,deadline)
    }
    require(d.card || value in 0..3)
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
        put("importId","manual-"+UUID.randomUUID().toString().replace('-', '_')); put("generatedAt",java.time.OffsetDateTime.now().toString())
        put("asOf",today.toString())
        putJsonArray("sources") { addJsonObject {
            put("id","manual"); put("kind","SCREEN"); put("origin","USER_CONFIRMED"); put("date",today.toString())
        } }
        putJsonArray("products") { add(p) }
    }
    return BalanceImport.read(patch.toString().encodeToByteArray(),this).preview(revision).result.book.let { updated ->
        updated.answer(updated.debts.single { it.id==d.id },today,revision,Reply.CONFIRMED,value,deadline)
    }
}
