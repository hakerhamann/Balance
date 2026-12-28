package ru.balance.domain

import java.time.LocalDate
import ru.balance.domain.Field.*

data class Page(val text: String, val number: Int = 1, val ocr: Boolean = false)
data class Candidate(val data: BankData, val warnings: List<String> = emptyList())
fun interface SourceProvider { fun read(): List<Page> }

private val months = "января февраля марта апреля мая июня июля августа сентября октября ноября декабря".split(" ")
private val datePattern = Regex("""\b(\d{1,2})[./ ](\d{1,2}|[а-я]+)[./ ](\d{4})\b""")
fun bankDate(text: String): String? {
    val (d,m,y) = datePattern.find(text.lowercase())?.destructured ?: return null
    return runCatching { LocalDate.of(y.toInt(),m.toIntOrNull() ?: (months.indexOf(m)+1),d.toInt()).toString() }.getOrNull()
}
private val number = Regex("""(?<![\d.,-])\d+(?: \d{3})*(?:[.,]\d+)?(?![\d.,])""")
private val spaces = Regex("""[\p{Zs}\t]+""")
private val confusion = Regex("""(?<=\d)[оoіi]|[оoіi](?=\d)""")
private fun clean(text: String) = text.lowercase().replace('ё','е').replace(spaces," ").trim()
private fun numeric(text: String): String? {
    val fixed = text.replace(confusion) { if (it.value in listOf("і","i")) "1" else "0" }
    val raw = number.find(fixed) ?: return null
    if (fixed.take(raw.range.first).any { it.isDigit() || it in "−-" } ||
        fixed.substring(raw.range.last+1).matches(Regex("""^\s*\d.*"""))) return null
    return raw.value.replace(" ","").replace(',','.')
}
private val fields = linkedMapOf(
    AS_OF to "по состоянию на|дата состояния|на дату|актуально на",
    DOCUMENT to "дата формирования|дата документа|дата выдачи справки",
    SIGNED to "дата договора|дата подписания", ISSUED to "дата выдачи|дата начала",
    EFFECTIVE to "действует с|дата вступления", ORIGINAL_END to "первоначальная дата окончания",
    END to "дата окончания|дата закрытия|окончание кредита", FIRST to "первый платеж",
    HOLIDAY_START to "каникулы с", HOLIDAY_END to "каникулы по",
    DUE to "ближайшая дата|дата ближайшего платежа|срок платежа|дата платежа|внести до|оплатить до",
    INITIAL to "сумма кредита|первоначальная сумма|сумма договора",
    ORIGINAL_LIMIT to "первоначальный лимит|исходный лимит", LIMIT to "кредитный лимит|лимит кредита|текущий лимит|лимит",
    AVAILABLE to "доступно|доступный лимит", OWN to "свои средства|собственные средства",
    GRACED to "(?:основной долг |основная задолженность )?в льготе",
    OUTSIDE to "(?:основной долг |основная задолженность )?вне льготы",
    OVERDRAFT to "технический овердрафт", PERIOD_BODY to "основной долг на конец периода|тело на конец периода",
    PRINCIPAL to "основной долг|основная задолженность|остаток основного долга|тело долга",
    PERIOD_INTEREST to "проценты к оплате", INTEREST to "начисленные проценты|проценты начислено|проценты",
    FEES to "комиссии|начисленные комиссии", PENALTY to "неустойка|штрафы|пени",
    CURRENT to "срочная задолженность", OVERDUE to "просроченная задолженность",
    TOTAL to "вся задолженность|полная задолженность|общая задолженность|текущая задолженность|остаток по кредиту|задолженность|общий долг|всего к погашению",
    FULL to "погасить все|для полного погашения", STOP to "чтобы не начислялись проценты|для прекращения начисления процентов",
    GRACE to "для сохранения льготы|платеж для льготы", PAID to "уже оплачено|оплаченная часть",
    MIN_INTEREST to "проценты в минимуме", MIN_BODY to "тело в минимуме|основной долг в минимуме",
    MINIMUM to "минимальный платеж|обязательный платеж|минимум",
    PAYMENT to "ежемесячный платеж|очередной платеж|размер платежа|ближайший платеж",
    CASH_RATE to "ставка на снятие|ставка на наличные", TRANSFER_RATE to "ставка на переводы",
    RATE to "номинальная ставка|годовая ставка|процентная ставка|ставка по покупкам|ставка",
    APR_MONEY to "пск в рублях|полная стоимость кредита в рублях", APR to "пск|полная стоимость кредита",
    PURCHASES to "покупки|долг за покупки", CASH to "наличные|снятие наличных", TRANSFERS to "переводы",
    REFINANCE to "погашение другой карты", FREE to "бесплатное снятие|без комиссии в месяц|лимит бесплатного снятия",
    FEE_MIN to "минимальная комиссия", FEE_RATE to "комиссия за снятие", FIXED to "фиксированная комиссия",
    MONTHS_COUNT to "срок кредита|срок договора|срок возврата", DAY to "платежный день|день платежа",
    POSTPONED to "количество переносов|перенос платежа", GRACE_DAYS to "льготный период до"
).map { (key,label) -> key to Regex("""^(?:$label)(?=\s|[:₽%]|$)\s*[:₽%]?\s*""") }

interface BankAdapter {
    val bank: Bank
    fun detect(text: String): Boolean
    fun classify(text: String): Product?
    fun extract(pages: List<Page>, space: String): List<Candidate>
}
private open class Template(override val bank: Bank, pattern: String, val default: Product?) : BankAdapter {
    private val marker = Regex(pattern)
    private val aliases = when(bank) {
        Bank.SBER -> mapOf("сумма обязательного платежа" to "обязательный платеж",
            "долг по кредиту" to "вся задолженность", "для сохранения беспроцентного периода" to "для сохранения льготы")
        Bank.ALFA -> mapOf("минимальный платеж по карте" to "минимальный платеж",
            "общая сумма задолженности" to "вся задолженность", "беспроцентный период на покупки до" to "льгота на покупки до")
        Bank.OZON -> mapOf("основная задолженность в льготном периоде" to "в льготе",
            "основная задолженность вне льготного периода" to "вне льготы",
            "сумма кредитного лимита" to "кредитный лимит")
        Bank.LOKO -> mapOf("остаток ссудной задолженности" to "остаток основного долга",
            "дата следующего платежа" to "дата ближайшего платежа")
        Bank.OTHER -> emptyMap()
    }
    private fun normalize(raw: String): String {
        val text=clean(raw)
        val alias=aliases.entries.firstOrNull { text.startsWith(it.key) } ?: return text
        return alias.value+text.removePrefix(alias.key)
    }
    override fun detect(text: String) = marker.containsMatchIn(text)
    override fun classify(text: String) = when {
        "рассрочк" in text -> null
        "автокредит" in text -> Product.AUTO
        Regex("кредитн[а-я]+ (?:ozon )?карт|сберкарт|кредитный лимит").containsMatchIn(text) -> Product.CARD
        "потребительск" in text || "сумма кредита" in text -> Product.LOAN
        else -> default
    }
    override fun extract(pages: List<Page>, space: String) = extract(pages,space,false)
    fun extract(pages: List<Page>, space: String, single: Boolean): List<Candidate> {
        val lines = pages.flatMap { page -> page.text.lines().flatMapIndexed { index,raw ->
            val cells=raw.split('|').map(::clean)
            val scheduleRow=cells.size>1 && (cells.first()=="дата" || bankDate(cells.first())!=null && datePattern.matchEntire(cells.first())!=null)
            val parts=if (scheduleRow) listOf(cells.joinToString(" | ")) else raw.split(';','|')
            parts.map { normalize(it) to Evidence(page.number,index+1,page.ocr) }
        } }.filter { it.first.isNotEmpty() && it.first.length<=650 }
        val text = lines.joinToString("\n") { it.first }
        val source = when {
            "справка" in text -> Source.CERTIFICATE
            "индивидуальные условия" in text -> Source.CONTRACT
            "график" in text -> Source.SCHEDULE
            "тариф" in text -> Source.TERMS
            else -> Source.SCREEN
        }
        val boundaries = lines.indices.filter { lines[it].first.matches(Regex("""(?:\d+[.)] )?(?:автокредит|потребительский кредит|кредитная карта|кредит №).*""")) }
        val groups = if (!single && boundaries.size > 1 && source == Source.CERTIFICATE)
            boundaries.mapIndexed { i,start -> lines.take(boundaries.first()) + lines.subList(start,boundaries.getOrNull(i+1) ?: lines.size) }
            else listOf(lines)
        require(groups.size<=60)
        val results = groups.map { group ->
            val part = group.joinToString("\n") { it.first }
            val product = classify(part)
            val warnings = linkedSetOf<String>()
            val values = linkedMapOf<Field,String>()
            val evidence = mutableMapOf<Field,Evidence>()
            val tokens = mutableMapOf<String,String>()
            val masks = mutableSetOf<String>()
            val points = mutableListOf<Point>()
            val windows = mutableListOf<Window>()
            val rules = mutableSetOf<Rule>()
            if (product == null || bank==Bank.OTHER) warnings += "Не удалось уверенно определить продукт"
            if (group.any { it.second.ocr }) warnings += "Сверьте цифры распознавания с оригиналом"
            fun put(key: Field,value: String?,location: Evidence) {
                if (value==null) return
                if (values[key]?.let { it!=value } == true) {
                    warnings += "Разные значения · "+key.label
                    return
                }
                values[key]=value
                evidence[key]=location
            }
            var columns = listOf("платеж","основной долг","проценты","комиссия","остаток")
            for ((i,pair) in group.withIndex()) {
                val (line,loc) = pair
                if (Regex("паспорт|подпись|телефон|адрес|код подтверждения|пароль|cvv|пин-код|https?://").containsMatchIn(line)) continue
                Regex("""(?:номер договора|договора?\s*№|уид|кредитный счет)\s*[:№]?\s*([a-zа-я0-9/-]{6,64})""")
                    .findAll(line).forEach { m ->
                        val id=m.groupValues[1]
                        if (id.any(Char::isDigit)) {
                            val key=when { m.value.startsWith("уид")->"uid"; m.value.startsWith("кредитный")->"account"; else->"contract" }
                            val token=digest("balance-v1|$space|$bank|$key|$id")
                            if (tokens.put(key,token)?.let { it!=token }==true) warnings+="Проверьте разные номера договоров"
                        }
                    }
                Regex("""[*•]{2,}\s*(\d{4})\b""").findAll(line).forEach { masks += it.groupValues[1] }
                if ("до востребования" in line) rules+=Rule.ON_DEMAND
                if ("аннуитет" in line) rules+=Rule.ANNUITY
                if ("дифференцирован" in line) rules+=Rule.DIFFERENTIATED
                if ("отсрочк" in line || "перенос платежа" in line || "каникулы" in line) rules+=Rule.DEFERRED
                if ("на сумму превышения" in line) rules+=Rule.ON_EXCESS
                if ("на всю сумму" in line) rules+=Rule.ON_ALL
                if ("не выставлен" in line || "еще не сформирован" in line) { rules+=Rule.NOT_BILLED; continue }
                if (line.startsWith("льгота") && bankDate(line)!=null) {
                    val dates=datePattern.findAll(line).mapNotNull { bankDate(it.value) }.toList()
                    val kind=when { "покуп" in line->WindowType.PURCHASES; "другой карт" in line->WindowType.REFINANCE; else->WindowType.OTHER }
                    windows+=Window(kind,dates.last(),numeric(line.substringAfterLast(datePattern.findAll(line).last().value))?.let(::parseMoney),dates.firstOrNull().takeIf { dates.size>1 })
                    continue
                }
                if (line.startsWith("дата ") && "платеж" in line && "процент" in line) {
                    columns = Regex("платеж|основной долг|проценты|комиссия|остаток").findAll(line).map { it.value }.toList()
                    continue
                }
                val date = bankDate(line)
                if (date!=null && datePattern.find(line)?.range?.first==0 && source==Source.SCHEDULE) {
                    val amounts = if ('|' in line) line.split('|').drop(1).map { numeric(it)?.let(::parseMoney) }
                        else number.findAll(line.substringAfter(datePattern.find(line)!!.value)).map { parseMoney(it.value.replace(" ","")) }.toList()
                    val row = columns.zip(amounts).toMap()
                    row["платеж"]?.let { points += Point(date,it,row["основной долг"],row["проценты"],row["комиссия"],row["остаток"],Regex("""\bоплачен\b""").containsMatchIn(line) && "не оплачен" !in line) }
                    continue
                }
                val item=line.replaceFirst(Regex("""^(?:п\.?\s*)?\d{1,2}[.)]\s*"""),"")
                val (original,re) = fields.firstOrNull { it.second.containsMatchIn(item) } ?: continue
                val key = when {
                    source==Source.CONTRACT && original==LIMIT -> ORIGINAL_LIMIT
                    source==Source.CONTRACT && original==END -> ORIGINAL_END
                    else -> original
                }
                val tail = item.replaceFirst(re,"").ifBlank { group.getOrNull(i+1)?.first?.takeIf { it.first().isDigit() }.orEmpty() }
                if (key==MINIMUM && '%' in tail) {
                    if ("до " in tail || '–' in tail || "конец" !in tail) rules+=Rule.FLOATING
                    else {
                        put(MIN_RATE,numeric(tail.substringBefore('%')),loc)
                        put(FLOOR,Regex("""(?:не менее|минимум)\s+([\d .,]+)""").find(tail)?.groupValues?.get(1)?.trim()?.replace(" ","")?.replace(',','.'),loc)
                    }
                    continue
                }
                if (key==FEE_RATE && '+' in tail) put(FIXED,numeric(tail.substringAfter('+')),loc)
                if (key==APR && " до " in tail) put(APR_MAX,numeric(tail.substringAfter(" до ")),loc)
                if (key in listOf(MINIMUM,PAYMENT,DUE)) {
                    put(DUE,bankDate(tail),loc)
                    if ("мск" in tail) put(TIME,Regex("""\d\d:\d\d""").find(tail)?.value,loc)
                }
                if (key.unit == UnitType.DATE) { put(key,bankDate(tail),loc); continue }
                if (key.unit == UnitType.MONEY && '%' in tail) continue
                if (key.unit == UnitType.RATE && '%' !in tail) { warnings+="Проверьте единицы · "+key.label; continue }
                val value=numeric(tail.replace(datePattern,""))
                if (value==null || key.unit!=UnitType.DECIMAL && parseMoney(value)==null) {
                    warnings+="Неразборчиво · "+key.label
                } else put(key,value,loc)
            }
            val data=BankData(bank,product ?: Product.LOAN,source,values,tokens,masks,windows.distinct(),points.distinct(),rules,evidence)
            Candidate(data,warnings.toList())
        }
        val total = lines.firstOrNull { it.first.startsWith("итого") }?.first?.let(::numeric)?.let(::parseMoney)
        return if (source==Source.CERTIFICATE && total!=null && total!=results.mapNotNull { it.data.total }.total())
            results.map { it.copy(warnings=it.warnings+"Итог справки не совпал") } else results
    }
}

object BankParser {
    const val VERSION = 1
    private val adapters = listOf(
        Template(Bank.SBER,"сбер|sber",null),
        Template(Bank.ALFA,"альфа|alfa",Product.CARD),
        Template(Bank.OZON,"ozon|озон банк",Product.CARD),
        Template(Bank.LOKO,"локо|loko",Product.AUTO))
    private val universal=Template(Bank.OTHER,"",null)
    fun single(bank: Bank, pages: List<Page>, space: String): Candidate {
        require(pages.size in 1..40 && pages.sumOf { it.text.length.toLong() }<=350000)
        val adapter=adapters.single { it.bank==bank }
        val text=clean(pages.joinToString("\n") { it.text })
        require("рассрочк" !in text && !(bank==Bank.OZON && "потребительский кредит" in text && "карт" !in text))
        val found=adapter.extract(pages,space,true).single()
        val data=found.data
        require(data.values.isNotEmpty() || data.points.isNotEmpty() || data.windows.isNotEmpty() || data.rules.isNotEmpty())
        if ("Проверьте разные номера договоров" in found.warnings)
            throw ImportConflict("В материалах разные номера договоров или счетов. Оставьте источники одного продукта.")
        val warnings=found.warnings.toMutableList()
        if (!adapter.detect(text) && adapters.any { it.detect(text) }) warnings+="Проверьте выбранный банк"
        if (pages.mapNotNull { adapter.classify(clean(it.text)) }.distinct().size>1)
            warnings+="Проверьте тип продукта во всех источниках"
        return found.copy(warnings=warnings.distinct())
    }

    fun parse(pages: List<Page>,space: String): List<Candidate> {
        require(pages.size in 1..40 && pages.sumOf { it.text.length.toLong() }<=350000)
        val text=clean(pages.joinToString("\n") { it.text })
        require("рассрочк" !in text && !("ozon" in text && "потребительский кредит" in text && "карт" !in text)) { "Этот продукт пока не поддерживается" }
        val selected=adapters.filter { it.detect(text) }.singleOrNull() ?: universal
        return selected.extract(pages,space).filter { it.data.values.isNotEmpty() || it.data.points.isNotEmpty() ||
            it.data.windows.isNotEmpty() || it.data.rules.isNotEmpty() }
    }
}
