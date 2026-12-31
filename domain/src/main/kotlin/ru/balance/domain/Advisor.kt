package ru.balance.domain

import java.time.LocalDate
import kotlinx.serialization.json.*

enum class Aim(val title:String) {
    SAFE("Рекомендуемая"), SAVE("Максимум экономии"), LOAD("Снизить нагрузку"),
    COUNT("Закрыть долги"), FAST("Быстрее без долгов"), RATE("Лавина"),
    SMALL("Снежный ком"), ORDER("Мой порядок"), MIX("Комбинация")
}
enum class Issue(val title:String) {
    FORMAT("Проверьте формат даты"), PAST("Прогноз возможен с сегодняшнего дня"),
    AMOUNT("Проверьте сумму"), DAY("Исполнение только в день платежа"),
    STALE("Нужна свежая выписка"), MINIMUM("Следующий минимум неизвестен"),
    MODEL("Уточните ставку и график"), LIMIT("Срок прогноза исчерпан"),
    SMALL("Меньше минимального взноса"), CLOSED("К этой дате долг уже погашен"),
    NO_EFFECT("Взнос не уменьшит тело долга"), OVERFLOW("Сумма вне диапазона")
}
data class Quote(
    val applied:Long=0, val charges:Long=0, val left:Long=0,
    val before:List<Installment> = emptyList(), val after:List<Installment> = emptyList(),
    val saving:Long?=null, val issue:Issue?=null, val fee:Long=0, val lower:Boolean=false,
    val minimum:Long?=null, val grace:Long?=null, val deadline:String?=null
) {
    val body get() = applied-charges
    val months get() = before.size-after.count { it.extra==0L }
    val drop get() = if(applied==0L) 0L else (before.firstOrNull { it.date >= (after.firstOrNull { r -> r.extra>0 }?.date ?: "") }?.payment ?: 0L) -
        (after.dropWhile { it.extra==0L }.drop(1).firstOrNull()?.payment ?: 0L)
}
fun Book.repaymentRules(d:Debt):Map<String,String> = imports.asSequence().filter { it.debtId==d.id }
    .flatMap { it.product["repayment"]?.jsonObject.orEmpty().entries.asSequence() }
    .associate { it.key to it.value.jsonPrimitive.content }

fun Book.graceTarget(d:Debt, today:LocalDate):Pair<String,Long?>? {
    val x=snapshot(d.id)?.data
    val w=x?.windows?.filter { it.end>=today.toString() }?.minByOrNull { it.end }
    val lines=graceLines(d,today)
    val line=lines.firstOrNull { it.statement.deadline>=today.toString() && it.required>0 }
    val paid=active.filter { it.debtId==d.id && it.kind==Kind.PAYMENT && afterCutoff(it,x?.day) }.map { it.amount }.total()
    val required=x?.amount(Field.GRACE)?.let { (it-paid).coerceAtLeast(0) }
    if (w!=null && x.windows.any { it.end==w.end && it.amount==null }) return w.end to required
    val date=line?.statement?.deadline ?: w?.end ?: x?.get(Field.DUE) ?: return null
    val cash=if(contract(d).cashFirst) cardBalance(d).cash else 0L
    val knownCharges=if(repaymentRules(d)["chargesFirst"]=="false") 0L else liability(d)-remaining(d)
    return date to (required ?: line?.let { listOf(lines.filter { row -> row.statement.deadline==date }.map { row -> row.required }.total(),cash,knownCharges).total() })
}

fun Book.quote(d:Debt, amount:Long, date:String, today:LocalDate, lower:Boolean=false):Quote {
    val day=runCatching { LocalDate.parse(date) }.getOrNull() ?: return Quote(issue=Issue.FORMAT)
    if(day<today) return Quote(issue=Issue.PAST)
    if(amount<0) return Quote(issue=Issue.AMOUNT)
    return try { at(today).estimate(d,amount,day,today,lower) }
    catch (_:ArithmeticException) { Quote(issue=Issue.OVERFLOW) }
    catch (_:IllegalArgumentException) { Quote(issue=Issue.MODEL) }
}

internal fun Book.loanOpening(d:Debt,today:LocalDate):Pair<LocalDate,Long> {
    val x=snapshot(d.id)?.data
    val contract=contract(d)
    val accrual=accrual(d)
    val start=x?.day?.let { LocalDate.parse(it) } ?: today
    if(start.plusYears(100)<today) throw IllegalArgumentException()
    val changes=active.filter { it.debtId==d.id && afterCutoff(it,x?.day) && it.date>=start.toString() }.sortedBy { it.date }
    var cursor=start
    var pending=if(x==null) 0L else x.total!! - (x.principal ?: x.total!!)
    for(e in changes) {
        val event=LocalDate.parse(e.date)
        pending=Math.addExact(pending,contract.charge(d,outstanding(d,event.minusDays(1).toString()),
            0,0,cursor,event,true,accrual))
        pending=(pending-e.interest).coerceAtLeast(0)
        cursor=event
    }
    return cursor to if(changes.isEmpty()) liability(d)-remaining(d) else pending
}

internal fun Point.costAt(body:Long,estimated:Long):Long {
    val reduction=principal ?: balance?.let { body-it }
    if(reduction!=null) {
        require(reduction in 0..minOf(body,amount))
        require(balance==null || body-reduction==balance)
        require(interest==null || amount-reduction==Math.addExact(interest,fee ?: 0L))
        return amount-reduction
    }
    return interest?.let { Math.addExact(it,fee ?: 0L) } ?: estimated
}

private fun Book.estimate(d:Debt, amount:Long, day:LocalDate, today:LocalDate, lower:Boolean):Quote {
    val rules=repaymentRules(d)
    val x=snapshot(d.id)?.data
    val total=liability(d)
    val body=remaining(d)
    val charges=total-body
    val applied=minOf(total,amount)
    val minimum=rules["minimumExtra"]?.toLong() ?: 0L
    if(amount in 1 until minOf(minimum,total)) return Quote(issue=Issue.SMALL)
    if(d.card) {
        val target=graceTarget(d,today)
        val paid=active.filter { it.debtId==d.id && it.kind==Kind.PAYMENT && afterCutoff(it,x?.day) }.map { it.amount }.total()
        val due=x?.amount(Field.MINIMUM)?.let { (it-(x.amount(Field.PAID) ?: 0L)-paid).coerceAtLeast(0) }
            ?: d.payment.takeIf { x==null && it>0 }?.let { (it-paid).coerceAtLeast(0) }
        val stale=d.due<day.toString() || target!=null && target.first<day.toString()
        val cost=if(rules["chargesFirst"]=="false") (applied-body).coerceAtLeast(0) else minOf(charges,applied)
        return Quote(applied,cost,total-applied,
            issue=when { stale -> Issue.STALE; due==null -> Issue.MINIMUM; else -> null },
            minimum=due?.takeUnless { stale }?.let { (it-applied).coerceAtLeast(0) },
            grace=target?.second?.takeUnless { stale }?.let { (it-applied).coerceAtLeast(0) },deadline=target?.first)
    }
    if(!rateKnown(d) || d.due==UNKNOWN_DATE || d.payment<=0 || x!=null && x.principal==null)
        return Quote(applied,minOf(applied,charges),total-applied,issue=Issue.MODEL)
    val periods=dues(d)
    if(periods.date(0)<today) return Quote(applied,minOf(applied,charges),total-applied,issue=Issue.STALE)
    val points=activePoints(d).associateBy { it.date }
    val contract=contract(d)
    val accrual=accrual(d)
    val insurance=rules["monthlyInsurance"]?.toLong() ?: 0L
    val fee=if(amount>0) rules["earlyFee"]?.toLong() ?: 0L else 0L
    if(x?.day?.let { LocalDate.parse(it).plusYears(100)<today }==true) return Quote(issue=Issue.STALE)
    val (anchor,initial)=loanOpening(d,today)
    val differentiated=Rule.DIFFERENTIATED in x?.rules.orEmpty()
    val fixedPortion=if(differentiated) {
        val first=periods.date(0)
        val dueInterest=Math.addExact(initial,contract.charge(d,body,0,0,anchor,first,true,accrual))
        points[first.toString()]?.principal ?: (d.payment-dueInterest).coerceAtLeast(0)
    } else 0L
    if(differentiated && fixedPortion==0L) return Quote(issue=Issue.MODEL)
    fun run(extra:Long, count:Int):List<Installment> {
        val rows=mutableListOf<Installment>()
        var balance=body
        var owed=initial
        var from=anchor
        var changed=false
        var payment=d.payment
        var portion=0L
        fun advance(end:LocalDate) {
            owed=Math.addExact(owed,contract.charge(d,balance,0,0,from,end,true,accrual))
            from=end
        }
        for(i in 0L until MONTHS.toLong()) {
            if(balance==0L && owed==0L) break
            if(Thread.currentThread().isInterrupted) throw InterruptedException()
            val date=periods.date(i)
            val scheduled=periods.unpaid(i)
            if(extra>0 && !changed && day<=date) {
                advance(day)
                val cost=minOf(if(rules["chargesFirst"]=="false") (extra-balance).coerceAtLeast(0) else extra,owed)
                val principal=minOf(balance,extra-cost)
                balance-=principal
                owed-=cost
                rows+=Installment(day.toString(),principal,cost,Math.addExact(balance,owed),cost+principal)
                changed=true
                if(balance==0L && owed==0L) break
                val n=maxOf(1,count-i.toInt())
                if(lower) payment=annuity(balance,effective(d,day).rate,n)
                if(differentiated) portion=if(lower) balance/n else fixedPortion
            }
            if(scheduled==0L) continue
            advance(date)
            val point=points[date.toString()].takeUnless { changed }
            val cost=point?.costAt(balance,owed) ?: owed
            val target=when {
                !changed && differentiated && point==null && i>0 -> Math.addExact(fixedPortion,cost)
                !changed -> scheduled
                differentiated -> Math.addExact(portion.coerceAtLeast(1),cost)
                lower && i>=count-1 -> Math.addExact(balance,cost)
                else -> payment
            }
            val principal=minOf(balance,(target-cost).coerceAtLeast(0))
            if(point?.balance!=null && balance-principal!=point.balance) return emptyList()
            val paid=minOf(cost,target)
            owed=cost-paid
            balance-=principal
            rows+=Installment(date.toString(),principal,paid,balance)
            if(balance>0 && principal==0L && owed>payment && points.isEmpty()) return emptyList()
        }
        return rows.takeIf { balance==0L && owed==0L }.orEmpty()
    }
    val before=run(0,0)
    if(before.isEmpty()) return Quote(issue=Issue.LIMIT)
    if(amount==0L) return Quote(left=total,before=before,after=before,saving=0)
    if(rules["execution"]=="DUE" && before.none { it.date==day.toString() }) return Quote(issue=Issue.DAY)
    if(rules["method"]==if(lower) "TERM" else "PAYMENT") return Quote(issue=Issue.MODEL)
    val after=run(amount,before.size)
    if(after.isEmpty()) return Quote(issue=Issue.LIMIT)
    val row=after.firstOrNull { it.extra>0 } ?: return Quote(issue=Issue.CLOSED)
    if(rules["method"]=="FULL" && row.remaining>0) return Quote(issue=Issue.SMALL)
    val saved=before.map { it.interest }.total()-after.map { it.interest }.total()
    val months=before.size-after.size+1
    val net=Math.subtractExact(Math.addExact(saved,Math.multiplyExact(insurance,months.toLong())),fee)
    return Quote(row.payment,row.interest,row.remaining,before,after,net,
        if(row.principal==0L) Issue.NO_EFFECT else null,fee,lower)
}

data class Share(val debt:Debt,val quote:Quote)
data class Advice(val budget:Long,val shares:List<Share>,val reserve:Long,val safe:Long?,val omitted:List<Debt>) {
    val saving get()=shares.mapNotNull { it.quote.saving }.takeIf { it.isNotEmpty() }?.total()
    val used get()=budget-reserve
}

fun Book.safeBudget(today:LocalDate,day:LocalDate):Long? {
    if(accounts.isEmpty()) return null
    if(day.plusMonths(1)>today.plusDays(365)) return 0L
    val forecast=dailyForecast(today,day.plusMonths(1))
    if(forecast.any { it.date<day && it.balance<0L }) return 0L
    return forecast.filter { it.date>=day }.minOfOrNull { it.balance }?.coerceAtLeast(0)
}

fun Book.advise(budget:Long,day:LocalDate,today:LocalDate,aim:Aim=Aim.SAFE,
                locks:Map<String,Long> = emptyMap(), excluded:Set<String> = emptySet(),
                methods:Map<String,Boolean> = emptyMap()):Advice {
    require(budget>=0 && day>=today && locks.values.all { it>=0 })
    val current=at(today)
    if(current!==this) return current.advise(budget,day,today,aim,locks,excluded,methods)
    val open=debts.filter { liability(it)>0 }.sortedBy { it.id }
    val safe=safeBudget(today,day)
    val cap=minOf(budget,safe ?: budget)
    require(locks.values.total()<=cap && locks.keys.all { id -> id !in excluded && open.any { it.id==id } })
    val options=open.filter { it.id !in excluded && it.id !in locks }
    val cache=object:LinkedHashMap<Pair<String,Long>,Quote>(256,.75f,true) {
        override fun removeEldestEntry(eldest:MutableMap.MutableEntry<Pair<String,Long>,Quote>)=size>256
    }
    fun offer(d:Debt,n:Long)=cache.getOrPut(d.id to n) {
        val lower=methods[d.id] ?: (aim==Aim.LOAD)
        val q=quote(d,n,day.toString(),today,lower)
        if(q.issue==Issue.MODEL && !d.card && d.id !in methods) quote(d,n,day.toString(),today,!lower) else q
    }
    val fixed=open.mapNotNull { d -> locks[d.id]?.takeIf { it>0 }?.let { n ->
        val q=offer(d,n)
        require(q.applied==n && (q.issue==null || q.issue==Issue.MINIMUM))
        Share(d,q)
    } }
    val free=cap-fixed.map { Math.addExact(it.quote.applied,it.quote.fee) }.total()
    require(free>=0)
    val targets=options.associateWith { d -> if(d.card) graceTarget(d,today)?.takeIf { it.first>=day.toString() }?.second else null }
    fun rate(d:Debt)=if(d.card && (targets[d] ?: 0)>=remaining(d)) 0 else effective(d,day).rate
    val order=options.sortedWith(compareBy<Debt> { d -> when(aim) {
        Aim.SMALL,Aim.COUNT -> liability(d)
        Aim.ORDER -> customOrder.indexOf(d.id).takeIf { it>=0 }?.toLong() ?: Long.MAX_VALUE
        Aim.FAST -> -liability(d)/d.payment.coerceAtLeast(1)
        Aim.MIX -> if(liability(d)<=free) -100001L else -rate(d).toLong()
        else -> -rate(d).toLong()
    } }.thenBy { it.id })
    fun distribute(first:Debt?,part:Long):List<Share> {
        var rest=free
        val rows=mutableListOf<Share>()
        for(d in listOfNotNull(first)+order.filter { it!=first }) {
            if(rest==0L) break
            val fee=if(d.card) 0L else repaymentRules(d)["earlyFee"]?.toLong() ?: 0L
            val n=minOf(if(d==first) part else rest,rest-fee)
            if(n<=0) continue
            val q=offer(d,n)
            if(q.applied==0L || q.fee>rest-q.applied || q.issue in listOf(Issue.MODEL,Issue.STALE,Issue.NO_EFFECT) || (aim==Aim.SAVE && (q.saving ?: 0L)<0)) continue
            rows+=Share(d,q)
            rest-=q.applied+q.fee
        }
        return rows.sortedBy { it.debt.id }
    }
    val terms=if(aim==Aim.FAST) options.associateWith { offer(it,0).before.size.toLong() } else emptyMap()
    fun score(rows:List<Share>):List<Long> {
        val saving=rows.map { it.quote.saving ?: 0L }.total()
        val closed=rows.count { it.quote.left==0L }.toLong()
        val protected=rows.count { (targets[it.debt] ?: 0)>0 && it.quote.grace==0L }.toLong()
        val drop=rows.map { if(it.debt.card) 0L else it.quote.drop.coerceAtLeast(0) }.total()
        val primary=when(aim) {
            Aim.SAFE -> protected
            Aim.LOAD -> drop
            Aim.COUNT -> closed
            Aim.FAST -> -(options.maxOfOrNull { d ->
                val q=rows.find { it.debt==d }?.quote
                when {
                    q?.left==0L -> 0L
                    d.card -> (q?.left ?: liability(d)).let { 1+(it-1)/d.payment.coerceAtLeast(1) }
                    q!=null -> q.after.count { it.extra==0L }.toLong()
                    else -> terms.getValue(d)
                }
            } ?: 0L)
            else -> saving
        }
        return listOf(primary,saving,rows.map { it.quote.body }.total(),-rows.size.toLong())
    }
    var best=distribute(null,0)
    var rank=score(best)
    fun consider(rows:List<Share>) {
        val trial=score(rows)
        val first=rank.indices.firstOrNull { trial[it]!=rank[it] }
        if(first!=null && trial[first]>rank[first] || first==null &&
            rows.joinToString { it.debt.id } < best.joinToString { it.debt.id }) {
            best=rows.toList()
            rank=trial
        }
    }
    if(aim.ordinal<=Aim.FAST.ordinal && free in 1..40 && options.size<=3) {
        // Полный перебор с резервом и отдельной ценой перевода.
        fun search(index:Int,rest:Long,rows:List<Share>) {
            if(index==options.size || rest==0L) { consider(rows);return }
            val d=options[index]
            search(index+1,rest,rows)
            for(n in 1..rest) {
                val q=offer(d,n)
                if(q.applied!=n || q.fee>rest-n || q.issue in listOf(Issue.MODEL,Issue.STALE,Issue.NO_EFFECT)) continue
                search(index+1,rest-n-q.fee,rows+Share(d,q))
            }
        }
        search(0,free,emptyList())
    } else if(aim.ordinal<=Aim.FAST.ordinal && free>0) {
        consider(emptyList())
        for(d in order.take(24)) {
            if(Thread.currentThread().isInterrupted) throw InterruptedException()
            val choices=if(free<=100 && order.size<=3) (0..free).toList() else
                listOfNotNull(free,free/2,liability(d),targets[d],snapshot(d.id)?.data?.amount(Field.STOP),
                    repaymentRules(d)["minimumExtra"]?.toLong()).flatMap { listOf(it-1,it,it+1) }.distinct()
            for(n in choices.filter { it in 0..free }) {
                consider(distribute(d,n))
            }
        }
    }
    val all=fixed+best
    val used=all.map { Math.addExact(it.quote.applied,it.quote.fee) }.total()
    return Advice(budget,all,budget-used,safe,open.filter { d -> all.none { it.debt==d } })
}

fun Book.dailyCost(today:LocalDate)=debts.filter { rateKnown(it) }.map { d ->
    contract(d).charge(d,remaining(d),if(d.card) cardBalance(d).cash else 0L,0,
        today,today.plusDays(1),true,accrual(d))
}.total()
