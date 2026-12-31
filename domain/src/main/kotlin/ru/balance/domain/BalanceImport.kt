package ru.balance.domain

import java.time.LocalDate
import java.util.UUID
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*
import ru.balance.domain.Field.*

@Serializable
data class ImportRecord(
    val debtId: String, val batch: String, val fingerprint: String, val packet: JsonObject,
    val included: Set<String> = emptySet()
) {
    internal val product get() = packet.getValue("products").jsonArray.single().jsonObject
    internal val schedule get() = product["schedule"]?.jsonObject?.rows("rows")?.mapNotNull { it.point() }
    val details get() = packet.toString()
    internal val full get() = product["schedule"]?.jsonObject?.str("coverage")=="FULL"
    val approximate get() = packet.rows("sources").any { it.str("origin") in estimates } ||
        product["values"]?.jsonObject?.containsKey("TOTAL")==false
    val note get() = product.str("note")
    fun estimated(date: String) = product["schedule"]?.jsonObject?.rows("rows")?.any {
        it.str("date")==date && it.str("origin") in estimates
    } == true
}

private val estimates = setOf("CALCULATED","ESTIMATED","UNKNOWN")
private fun JsonObject.point(): Point? {
    if (str("status") in listOf("DEFERRED","CANCELLED")) return null
    return Point(str("date")!!,num("amount")!!,num("principal"),num("interest"),
        num("fee"),num("balance"),str("status")=="PAID")
}

data class ImportItem(
    val id: String, val owner: String, val bank: String, val name: String, val type: String,
    val day: String, val candidates: List<Debt>, val linked: Debt?, val details: String
)
data class ImportPreview(val result: Applied, val changes: Map<String,Debt>, val warnings: List<String>)

private fun List<JsonObject>.unique(key: String) {
    valid(distinctBy { it.str(key) }.size == size, "повтор $key")
}

class BalanceImport private constructor(private val root: JsonObject, private val book: Book) {
    companion object {
        fun read(bytes: ByteArray, book: Book) = BalanceImport(ImportSchema.read(bytes),book)
    }

    private val products = root.rows("products")
    private val sources = root.rows("sources")
    private val operations = root.rows("operations")
    private val hash = digest(root.canonical())
    private val today = LocalDate.now().toString()
    private val batch = UUID.randomUUID().toString()
    private val importId = root.str("importId")!!

    init {
        valid(root.str("asOf")!! <= today,"asOf · дата в будущем")
        sources.unique("id")
        products.unique("id")
        operations.unique("id")
        operations.forEach { op ->
            valid(products.any { it.str("id")==op.str("productId") },"operations.productId")
            valid(book.imports.none { row -> row.product.str("id")!=op.str("productId") &&
                row.packet.rows("operations").any { it.str("id")==op.str("id") } },"operations.id · другой договор")
            valid(op.str("date")!! <= today && (op.num("interest") ?: 0L) <= op.num("amount")!!,"operations.date / interest")
        }
        valid(book.imports.none { it.packet.str("importId")==importId && it.fingerprint!=hash },
            "importId · содержимое изменилось, нужен новый идентификатор")
    }

    val items = products.map { p ->
        val id = p.str("id")!!
        val type = when (p.str("type")) {
            "MORTGAGE" -> "Ипотека"
            "INSTALLMENT" -> "Рассрочка"
            else -> Product.valueOf(p.str("type")!!).title
        }
        val owner = p.str("owner")!!
        val bank = Bank.valueOf(p.str("bank")!!).title
        val day = p.str("asOf")!!
        valid(day <= root.str("asOf")!! && (p.str("opened") ?: day)<=day,"$id.asOf / opened")
        val sourcesByField = p.rows("fieldSources")
        sourcesByField.unique("field")
        for (src in sourcesByField + p) valid(sources.any { it.str("id")==src.str("sourceId") },"$id.sourceId")
        valid(p.rows("fieldSources").all { it.str("field") in p["values"]?.jsonObject.orEmpty() },"$id.fieldSources")
        val related = book.imports.filter { it.product.str("id")==id }
        valid(related.all { it.product.str("owner")==owner && it.product.str("type")==p.str("type") &&
            it.product.str("bank")==p.str("bank") },"$id · другой владелец, банк или тип")
        val linked = related.lastOrNull()?.let { record -> book.debts.single { it.id==record.debtId } }
        val candidates = book.debts.filter {
            it.owner in listOf("",owner,"Я") && it.type==type && book.imports.none { row -> row.debtId==it.id } &&
                (it.bank==bank || it.bank.isBlank() || it.id !in book.bankHistory)
        }
        ImportItem(id,owner,bank,p.str("name")!!,type,day,candidates,linked,p.toString())
    }

    fun preview(revision: Long, choices: Map<String,String> = emptyMap()): ImportPreview {
        try {
            return build(revision,choices)
        } catch (e: ImportConflict) {
            throw e
        } catch (_: ArithmeticException) {
            throw ImportConflict("Сумма выходит за допустимые пределы")
        } catch (_: IllegalArgumentException) {
            throw ImportConflict("Проверьте даты, счета и суммы операций в книге")
        }
    }

    private fun build(revision: Long, choices: Map<String,String>): ImportPreview {
        var next = book
        val changes = mutableMapOf<String,Debt>()
        val warnings = mutableListOf<String>()
        var created = 0
        val used = mutableSetOf<String>()
        for ((index,item) in items.withIndex()) {
            val p = products[index]
            val key = item.id
            val choice = choices[key]
            if (choice=="skip") continue
            val owner = if (book.members==listOf("Я")) "Я" else item.owner
            valid(owner in book.members,"$key.owner · участник отсутствует в книге")
            valid(item.linked!=null || item.candidates.isEmpty() || choice!=null,"$key · выберите договор")
            val target = item.linked ?: item.candidates.find { it.id==choice }
            valid(choice==null || choice=="new" || choice==target?.id,"$key · привязка")
            if(target==null) valid(book.imports.none { row ->
                val prior=row.product
                listOf("owner","type","bank","name","asOf","values").all { prior[it]==p[it] }
            },"$key · совпадение с существующим договором. Проверьте внешний идентификатор")
            val id = target?.id ?: UUID.nameUUIDFromBytes("balance:$key".toByteArray()).toString()
            valid(used.add(id) && (target!=null || book.debts.none { it.id==id }),"$key · повтор договора")
            val old = book.snapshot(id)?.data
            val day = item.day
            val history = book.imports.filter { it.debtId==id }
            if (history.any { it.fingerprint==hash }) continue
            if (root.str("mode")=="PATCH" || "baseBatch" in p) {
                valid(target!=null && target.owner==owner && item.linked==target && history.isNotEmpty() &&
                    history.last().batch==p.str("baseBatch") && day==old?.day &&
                    book.observations(id).lastOrNull()?.batch==p.str("baseBatch") &&
                    operations.isEmpty() && p.keys.all { it in setOf("id","name","owner","bank","type","sourceId",
                        "asOf","baseBatch","repayment","accrual","rounding","allocation","values") } &&
                    p["values"]?.jsonObject.orEmpty().keys.all { it in setOf("GRACE","STOP","MINIMUM","PAID","MIN_RATE","FLOOR") },
                    "$key · нужна актуальная версия существующего договора без операций")
                warnings += "$key · уточнение условий без изменения остатка"
            }
            if (day < old?.day.orEmpty()) {
                warnings += "$key · сведения устарели, продукт пропущен"
                continue
            }
            val ops = operations.filter { it.str("productId")==key }
            val sourceIds=(p.rows("fieldSources")+p).map { it.str("sourceId") }.toSet()
            val packet = JsonObject(root + mapOf("products" to JsonArray(listOf(p)), "operations" to JsonArray(ops),
                "sources" to JsonArray(sources.filter { it.str("id") in sourceIds })))
            if (history.any { it.product==p && it.packet.rows("operations")==ops && it.packet["sources"]==packet["sources"] && it.packet["note"]==packet["note"] }) continue
            val card = item.type==Product.CARD.title
            val source = sources.single { it.str("id")==p.str("sourceId") }
            if (source.str("origin") in estimates || p.rows("fieldSources").any { field ->
                sources.any { it.str("id")==field.str("sourceId") && it.str("origin") in estimates }
            }) warnings += "$key · есть оценочные или неизвестные параметры"
            val input = p["values"]?.jsonObject.orEmpty().map { (name,v) ->
                val field = Field.valueOf(name)
                field to if (field.unit==UnitType.MONEY) java.math.BigDecimal.valueOf(v.jsonPrimitive.long,2).toPlainString()
                    else v.jsonPrimitive.content
            }.toMap()
            val state = old?.values.orEmpty().toMutableMap()
            val balanceProvided = input.keys.any { it in setOf(TOTAL,PRINCIPAL,GRACED,OUTSIDE) }
            if (old!=null && target!=null && !balanceProvided) {
                state[DUE]=target.due.takeUnless { it==UNKNOWN_DATE } ?: state[DUE].orEmpty()
                if (state[DUE].isNullOrEmpty()) state.remove(DUE)
            }
            if (old!=null && day!=old.day && !balanceProvided)
                throw ImportConflict("$key · на новую дату нужен остаток. Для дополнения сохраните прежнюю asOf")
            if (input[MINIMUM]!=null && input[PAID]==null && day!=old?.day) state.remove(PAID)
            if (input[MINIMUM]!=null && input[PAID]==null && p.num("remainingMinimum")!=null) {
                val difference=parseMoney(input.getValue(MINIMUM))!!-p.num("remainingMinimum")!!
                valid(difference>=0,"$key.remainingMinimum")
                state[PAID]=java.math.BigDecimal.valueOf(difference,2).toPlainString()
            }
            // Новый остаток не наследует разбивку другого среза.
            if (balanceProvided &&
                (old?.day!=day || input.any { (f,v) -> f in listOf(TOTAL,PRINCIPAL) && parseMoney(v)!=old.amount(f) })) {
                state.keys.removeAll(setOf(PRINCIPAL,TOTAL,INTEREST,FEES,PENALTY,GRACED,OUTSIDE,PURCHASES,CASH,TRANSFERS,REFINANCE,AVAILABLE))
            }
            state.putAll(input)
            state[AS_OF] = day
            fun moneyField(f: Field, amount: Long) { state[f] = java.math.BigDecimal.valueOf(amount,2).toPlainString() }
            val rates = p.rows("rates")
            val limits = p.rows("limits")
            listOf(rates,limits).forEach { rows -> valid(rows.zipWithNext().all { (a,b) -> a.str("date")!! < b.str("date")!! },"$key.date · порядок истории") }
            val current = rates.lastOrNull { it.str("date")!! <= day }
            if (current!=null) {
                if (RATE !in input) state[RATE]=current.str("rate")!!
                if (CASH_RATE !in input) current.str("cashRate")?.let { state[CASH_RATE]=it }
                if (TRANSFER_RATE !in input) current.str("transferRate")?.let { state[TRANSFER_RATE]=it }
            }
            if (LIMIT !in input) limits.lastOrNull { it.str("date")!!<=day }?.let { moneyField(LIMIT,it.num("limit")!!) }
            valid(card || limits.isEmpty() && p.rows("grace").isEmpty() && p.rows("statements").isEmpty() &&
                input.keys.none { it in setOf(LIMIT,MINIMUM,AVAILABLE,GRACE,CASH_RATE) },"$key · условия карты")
            val statements = p.rows("statements")
            statements.unique("id")
            statements.forEach { valid(it.str("start")!!<=it.str("end")!! && it.str("end")!!<=it.str("date")!!,"$key.statements") }
            statements.filter { it.str("due")!=null && it.str("due")!!>=day }.minByOrNull { it.str("due")!! }?.let {
                if (DUE !in input) state[DUE]=it.str("due")!!
                if (MINIMUM !in input) it.num("minimum")?.let { v -> moneyField(MINIMUM,v) }
                if (PAID !in input) it.num("paid")?.let { v -> moneyField(PAID,v) }
            }
            val grace = p.rows("grace")
            grace.unique("id")
            val windows = if ("grace" !in p) old?.windows.orEmpty() else grace.map { g ->
                valid(g.str("start").orEmpty()<=g.str("end")!! &&
                    (g.str("statementId")==null || statements.any { it.str("id")==g.str("statementId") }),"$key.grace")
                Window(WindowType.entries.find { it.name==g.str("type") } ?: WindowType.OTHER,
                    g.str("end")!!,g.num("amount"),g.str("start"))
            }
            p.rows("changes").unique("id")
            val rules = old?.rules.orEmpty().toMutableSet()
            p.str("method")?.let {
                rules.removeAll(setOf(Rule.DIFFERENTIATED,Rule.ANNUITY,Rule.DEFERRED))
                rules.add(if (it=="INDIVIDUAL") Rule.DEFERRED else Rule.valueOf(it))
            }
            p.str("commission")?.let {
                rules.removeAll(setOf(Rule.ON_ALL,Rule.ON_EXCESS))
                rules.add(Rule.valueOf(it))
            }
            val schedule = p["schedule"]?.jsonObject
            val rows = schedule?.rows("rows").orEmpty()
            rows.unique("id")
            valid(rows.zipWithNext().all { (a,b) -> a.str("date")!! < b.str("date")!! },"$key.schedule.date")
            rows.forEach {
                valid(it.str("status")!="PAID" || (it.str("actualDate") ?: it.str("date")!!)<=day,"$key.schedule.status")
                valid(listOfNotNull(it.num("principal"),it.num("interest"),it.num("fee")).total()<=it.num("amount")!!,"$key.schedule.amount")
            }
            if (rows.any { it.str("origin") in estimates }) warnings += "$key · график содержит расчётные строки"
            val points = rows.mapNotNull { it.point() }
            val first = points.firstOrNull { !it.paid && it.date>day }
            if (schedule?.str("coverage")=="FULL" && first!=null) {
                valid(input[DUE]==null || input[DUE]==first.date,"$key.schedule · дата ближайшего платежа")
                val future=points.filter { !it.paid && it.date>day }
                if (future.all { it.principal!=null } && PRINCIPAL in state)
                    valid(future.mapNotNull { it.principal }.total()==parseMoney(state.getValue(PRINCIPAL)),"$key.schedule · сумма основного долга")
            }
            if (first!=null && DUE !in input && (state[DUE]==null || state.getValue(DUE)<=day ||
                    schedule?.str("coverage")=="FULL")) state[DUE]=first.date
            if (first!=null && state[DUE]!!>first.date) state[DUE]=first.date
            if (PAID in state && MINIMUM in state) valid(parseMoney(state.getValue(PAID))!! <= parseMoney(state.getValue(MINIMUM))!!,"$key.PAID")
            if (MINIMUM in state) rules.remove(Rule.NOT_BILLED)
            valid(state[HOLIDAY_START].orEmpty()<=(state[HOLIDAY_END] ?: "9999-12-31"),"$key.HOLIDAY_END")
            if (card && p.num("freeRemaining")!=null && FREE in state)
                valid(p.num("freeRemaining")!!<=parseMoney(state.getValue(FREE))!!,"$key.freeRemaining")
            val x = BankData(Bank.valueOf(p.str("bank")!!),if(card) Product.CARD else if(item.type=="Автокредит") Product.AUTO else Product.LOAN,
                Source.valueOf(source.str("kind")!!),state,old?.tokens.orEmpty(),old?.masks.orEmpty()+listOfNotNull(p.str("mask")),windows,points,rules)
            valid(x.total!=null,"$key · требуется TOTAL или PRINCIPAL")
            valid(x.errors().isEmpty(),"$key · "+x.errors().joinToString())
            valid(p.str("status")!="CLOSED" || x.total==0L,"$key.status")
            val paid = x.amount(PAID) ?: 0L
            val minimum = x.amount(MINIMUM)
            val remaining = p.num("remainingMinimum")
            valid(remaining==null || minimum==null || remaining==(minimum-paid).coerceAtLeast(0L),"$key.remainingMinimum")
            val due = state[DUE] ?: target?.due ?: UNKNOWN_DATE
            valid(due==UNKNOWN_DATE || due>=(book.debtStarts[id] ?: "1900-01-01"),"$key.DUE")
            val payment = when {
                card && target!=null && MINIMUM !in input && remaining==null && statements.isEmpty() -> target.payment
                card -> minimum ?: remaining
                target!=null && PAYMENT !in input -> target.payment
                else -> x.amount(PAYMENT)
            }
            val debt = (target ?: Debt(item.name,0,0,-1,0,UNKNOWN_DATE,id=id)).copy(
                type=item.type,bank=item.bank,owner=owner,initial=x.amount(INITIAL) ?: target?.initial ?: 0,
                rate=if (RATE !in input && current==null && target!=null) target.rate else x.amount(RATE)?.toInt() ?: -1,
                cashRate=if (target!=null && CASH_RATE !in input) target.cashRate else x.amount(CASH_RATE)?.toInt(),
                limit=if (target!=null && LIMIT !in input && limits.isEmpty()) target.limit else x.amount(LIMIT) ?: 0,
                payment=payment ?: target?.payment ?: 0,due=due)
            if (target!=null && (target.rate!=debt.rate || target.limit!=debt.limit || target.payment!=debt.payment ||
                target.due!=debt.due)) warnings += "$key · меняются условия книги, проверьте различия перед подтверждением"
            if (target!=null && old!=null && target.rate!=old.amount(RATE)?.toInt() && RATE in input &&
                debt.rate!=target.rate) warnings += "$key · ставка исправлялась вручную. Пропустите продукт, чтобы оставить её"
            if (target!=null && target.name!=item.name) warnings += "$key · сохранено название из книги"
            if (debt.rate<0) warnings += "$key · ставка неизвестна"
            if (due==UNKNOWN_DATE || debt.payment==0L && first==null) warnings += "$key · уточните дату и сумму платежа"
            if (x.principal==null) warnings += "$key · без основного долга расчёт процентов недоступен"
            if (TOTAL !in state && x.principal!=null) warnings += "$key · итог по известным частям задолженности"
            if ("repayment" in p) warnings += "$key · условия погашения: " + p["repayment"]
            if (card && windows.isEmpty() && GRACE !in state) warnings += "$key · льгота неизвестна"
            if (target!=null && next.active.any { it.debtId==id && it.date<=day && it.date>old?.day.orEmpty() })
                warnings += "$key · остаток заменит расчёт по операциям до $day включительно"
            val row = Observation(x,batch,revision,System.currentTimeMillis(),target?.let(book::liability),target==null)
            val record = ImportRecord(id,batch,hash,packet,
                if (!balanceProvided && history.isNotEmpty()) history.last().included
                else next.entries.filter { it.debtId==id && it.date==day }.map { it.id }.toSet())
            next = next.copy(debts=if(target==null) next.debts+debt else next.debts.map { if(it.id==id) debt else it },
                bankHistory=next.bankHistory+(id to (next.observations(id)+row)),
                imports=next.imports+record,
                priorTerms=if(target!=null && target!=debt) next.priorTerms+target else next.priorTerms,
                debtStarts=if(target==null) next.debtStarts+(id to minOf(day,due)) else next.debtStarts)
            next = next.terms(debt,p,day)
            for (op in ops) next = next.operation(debt,op,day,history)
            if(target==null) created++
            changes[key]=debt
        }
        return ImportPreview(Applied(next.checked(),created,changes.size-created,items.size-changes.size),changes,warnings)
    }
}
private fun Book.terms(debt: Debt, p: JsonObject, day: String): Book {
    val id = debt.id
    val contract = contract(debt)
    val steps = p.rows("rates").map {
        RateStep(it.str("date")!!,parseMoney(it.str("rate")!!)!!.toInt(),it.str("cashRate")?.let(::parseMoney)?.toInt())
    }.toMutableList()
    if (debt.rate>=0 && (steps.isNotEmpty() || contract.steps.isNotEmpty()) && p["values"]?.jsonObject?.containsKey("RATE")==true)
        steps.add(RateStep(day,debt.rate,debt.cashRate))
    val updated = contract.copy(cashFirst=p.str("allocation")?.let { it=="CASH_FIRST" } ?: contract.cashFirst,
        steps=(contract.steps+steps).associateBy { it.date }.toSortedMap().values.toList())
    val basis = p.str("accrual")
    val rounding = p.str("rounding")
    return copy(contracts=if (contract==updated) contracts else contracts+(id to updated),
        billingRules=if (basis==null) billingRules else billingRules+(id to billing(debt).copy(daily=basis!="MONTHLY")),
        accruals=if (basis==null && rounding==null) accruals else accruals+(id to Accrual(
            basis?.let { it.toIntOrNull() ?: 0 } ?: accrual(debt).basis,
            rounding?.let { it=="DAILY_HALF_UP" } ?: accrual(debt).roundDaily)))
}

private fun Book.operation(debt: Debt, op: JsonObject, day: String, history: List<ImportRecord>): Book {
    val external = op.str("id")!!
    val previous = history.flatMap { it.packet.rows("operations") }.firstOrNull { it.str("id")==external }
    valid(previous==null || previous==op,"operations.id · конфликт")
    val kind = op.str("kind")!!
    val payment = kind in listOf("PAYMENT","EARLY")
    valid(payment || debt.card && op.num("interest")==null,"operations.kind")
    val date = op.str("date")!!
    if (date<=day || previous!=null) return this
    val account = if (payment || kind=="WITHDRAWAL")
        accounts.singleOrNull { !it.archived && it.name==op.str("account") }?.id
            ?: throw ImportConflict("operations.account · нужен один действующий счёт с таким названием")
        else ""
    val entry = Entry(if(payment) Kind.PAYMENT else Kind.valueOf(kind),op.num("amount")!!,account,date,
        category=op.str("category") ?: "Прочее",member=debt.owner,debtId=debt.id,interest=op.num("interest") ?: 0L,
        id=(if(kind=="EARLY") "early|" else "")+"json|"+digest(debt.id+"|"+external))
    valid(active.none { it.debtId==debt.id && it.date==date && it.kind==entry.kind &&
        it.amount==entry.amount && !it.id.contains("json|") },"operations · совпадение с ручной записью")
    return post(entry)
}

private fun JsonElement.canonical(): String = when (this) {
    is JsonObject -> entries.sortedBy { it.key }.joinToString(",", "{", "}") { JsonPrimitive(it.key).toString()+":"+it.value.canonical() }
    is JsonArray -> joinToString(",", "[", "]") { it.canonical() }
    else -> toString()
}

// Проводки, внесённые после сверки в тот же день, ещё не входят в её остаток.
internal fun Book.afterCutoff(entry: Entry, day: String?): Boolean {
    if (day==null || entry.date!=day) return day==null || entry.date>day
    val record=imports.lastOrNull { it.debtId==entry.debtId && it.product.str("asOf")==day } ?: return false
    return entry.id !in record.included
}
