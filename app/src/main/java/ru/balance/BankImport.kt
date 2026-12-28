package ru.balance

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException
import kotlinx.coroutines.*
import ru.balance.domain.*
import ru.balance.storage.Document
import java.time.LocalDate

internal data class ReviewItem(val proposal: Proposal)
internal class Attachment(val label:String,val hash:String,val pages:List<Page>)
internal class Imports(private val context: Context, private val scope: CoroutineScope) {
    var selection by mutableStateOf<BankSelection?>(null)
    var incoming by mutableStateOf<List<Input>>(emptyList())
    var items by mutableStateOf<List<ReviewItem>>(emptyList())
    var problems by mutableStateOf<List<String>>(emptyList())
    var progress by mutableStateOf("")
    var base by mutableStateOf<Document?>(null)
    var undo by mutableStateOf<Pair<Document,Document>?>(null)
    var message by mutableStateOf("")
    private var job: Job?=null
    private var generation=0
    var bank by mutableStateOf<Bank?>(null)
    var attachments by mutableStateOf<List<Attachment>>(emptyList())
    var sharedInputs by mutableStateOf<List<Input>>(emptyList())
    var draftLink by mutableStateOf<String?>(null)
    var draftSpace by mutableStateOf<String?>(null)
    var textDraft by mutableStateOf<String?>(null)

    fun recognize(doc:Document, link:String?) {
        val selected=bank ?: return
        if (progress.isNotEmpty() || base!=doc || attachments.isEmpty() || draftLink!=link) return
        val pages=attachments.flatMap { it.pages }.mapIndexed { i,page -> page.copy(number=i+1) }
        val prefix=if (doc.shared) doc.space.substringBefore(":device:").substringAfterLast(':') else doc.space
        val token=++generation
        progress="Распознаём один продукт…"
        message=""
        job=scope.launch {
            try {
                val c=withContext(Dispatchers.Default) { BankParser.single(selected,pages,prefix) }
                val target=doc.book.debts.find { it.id==link }
                val owner=target?.owner?.takeIf { it in doc.book.members } ?: doc.book.members.singleOrNull().orEmpty()
                items=listOf(ReviewItem(Proposal(c.data,owner,link,warnings=c.warnings)))
            } catch(e:CancellationException) { throw e }
            catch(e:ImportConflict) { message=e.message.orEmpty() }
            catch(_:Exception) { message="Не удалось распознать продукт. Проверьте банк и добавьте сведения о долге." }
            finally { if(token==generation) progress="" }
        }
    }

    @Suppress("DEPRECATION")
    fun receive(intent: Intent) {
        if (intent.action !in listOf(Intent.ACTION_SEND,Intent.ACTION_SEND_MULTIPLE)) return
        incoming = runCatching {
            val uris=linkedSetOf<Uri>()
            intent.clipData?.let { clip ->
                require(clip.itemCount<=MAX_FILES)
                repeat(clip.itemCount) { clip.getItemAt(it).uri?.let(uris::add) }
            }
            if (intent.action==Intent.ACTION_SEND) intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)?.let(uris::add)
            else intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM)?.let(uris::addAll)
            require(uris.size<=MAX_FILES && uris.all { it.scheme=="content" })
            if (uris.isEmpty()) listOf(Input(text=requireNotNull(intent.getStringExtra(Intent.EXTRA_TEXT)).also { require(it.length<=350000) }))
            else uris.map { Input(it) }
        }.getOrElse { listOf(Input()) }
    }
    fun clear(all: Boolean=false) {
        generation++
        job?.cancel()
        job=null
        bank=null
        attachments=emptyList()
        sharedInputs=emptyList()
        textDraft=null
        draftSpace=null
        draftLink=null
        progress=""
        problems=emptyList()
        items=emptyList()
        base=null
        message=""
        selection=null
        incoming=emptyList()
        if (all) undo=null
    }
    fun load(doc: Document, inputs: List<Input>, password: String, link: String?) {
        if (bank==null || progress.isNotEmpty() || inputs.isEmpty() || items.isNotEmpty()) return
        if (draftSpace!=null && (draftSpace!=doc.space || draftLink!=link)) return
        draftSpace=doc.space
        draftLink=link
        val seen=attachments.map { it.hash }.toMutableSet()
        if (inputs.size>MAX_FILES || seen.size+inputs.size>MAX_FILES) {
            problems=listOf("Выберите до 12 файлов за раз")
            return
        }
        if (base!=null && base!=doc) return
        base=doc
        message=""
        val token=++generation
        problems=emptyList()
        progress="Чтение…"
        job=scope.launch {
            val hashes=seen.toMutableSet()
            val offset=seen.size
            try {
                for ((i,input) in inputs.withIndex()) {
                    progress="Чтение · ${i+1} из ${inputs.size}"
                    val number=offset+i+1
                    try {
                        val pages=BankInput(context).read(input,password,hashes)
                        if (pages.isEmpty()) { problems+="Файл $number уже выбран"; continue }
                        if (attachments.sumOf { it.pages.size }+pages.size>40 ||
                            attachments.sumOf { a -> a.pages.sumOf { it.text.length } }+pages.sumOf { it.text.length }>350000)
                            throw SourceError("Для одного продукта доступно до 40 страниц и 350 000 символов")
                        val label=when {
                            input.text!=null -> "Текст"
                            input.kind==BankFile.PDF -> "PDF"
                            input.kind==BankFile.IMAGE -> "Скриншот"
                            else -> "Документ"
                        }
                        attachments+=Attachment(label,(hashes-seen).single(),pages)
                        seen.addAll(hashes)
                    } catch (e: CancellationException) { throw e }
                    catch (e: Exception) {
                        val reason=when(e) {
                            is InvalidPasswordException -> "Введите пароль и выберите PDF снова"
                            is SourceError -> e.reason
                            is SecurityException -> "Доступ отозван. Выберите файл снова"
                            else -> "Не удалось прочитать. Проверьте формат, размер и доступ"
                        }
                        problems+="Файл $number · $reason"
                        hashes.retainAll(seen)
                    }
                }
            } finally { if (token==generation) progress="" }
        }
    }
}

@Composable
internal fun ReviewCard(book: Book, item: ReviewItem, update: (ReviewItem)->Unit) {
    val p=item.proposal
    val x=p.data
    var expand by remember { mutableStateOf(false) }
    fun change(data: BankData) = update(item.copy(proposal=p.copy(data=data,verified=false)))
    Panel {
        Title("${x.bank.title} · ${x.product.title}")
        Caption("Состояние на ${x.day ?: "уточните дату"}")
        val owners=book.members
        if (owners.size>1) {
            Text("Владелец")
            owners.forEach { owner ->
                FilterChip(p.owner==owner,{ update(item.copy(proposal=p.copy(owner=owner,link=null,group=null,verified=false))) },{ Text(owner) })
            }
        }
        val exact=book.matches(x,p.owner).singleOrNull()
        val target=book.debts.find { it.id==p.link } ?: exact
        val options=book.debts.filter { it.card==(x.product==Product.CARD) && it.owner in listOf("",p.owner) }
        if (exact==null && options.isNotEmpty()) {
            Link("Создать новый долг") { update(item.copy(proposal=p.copy(link=null,verified=false))) }
            options.forEach { d ->
                FilterChip(d==target,{ update(item.copy(proposal=p.copy(link=d.id,group=null,verified=false))) },
                    { Text("Обновить · ${d.name} · ${money(book.liability(d))}") })
            }
        }
        val old=target?.let { book.snapshot(it.id)?.data }
        Title(when {
            target==null -> "Новая карточка"
            book.observations(target.id).any { it.data.fingerprint==x.fingerprint } -> "Повтор · будет пропущен"
            x.day!=null && x.day!! < old?.day.orEmpty() -> "Устаревший снимок"
            else -> "Обновление · "+target.name
        })
        if (target!=null) metric("Было",money(book.liability(target)))
        x.total?.let { metric("По документу",money(it)) }
        if (x.total!=null && x.day==null) Text("Укажите дату состояния в деталях")
        if (x.principal==null) Caption("Для прогноза нужна детализация основного долга")
        if (x[Field.RATE]==null && target==null) Caption("Добавьте экран ставки или условия договора")
        p.warnings.forEach { Text(it,color=MaterialTheme.colorScheme.error) }
        x.errors().forEach { Text(it,color=MaterialTheme.colorScheme.error) }
        Link(if (expand) "Свернуть" else "Все поля и исправления") { expand=!expand }
        if (expand) {
            Product.entries.forEach { type ->
                FilterChip(x.product==type,{ change(x.copy(product=type)) },{ Text(type.title) })
            }
            val keys=(x.values.keys+x.evidence.keys+listOf(Field.AS_OF,Field.TOTAL,Field.PRINCIPAL,Field.RATE,
                if (x.product==Product.CARD) Field.MINIMUM else Field.PAYMENT,Field.DUE,Field.LIMIT)).distinct()
            for (f in keys) key(f) {
                val e=x.evidence[f]
                OutlinedTextField(x[f].orEmpty(),{ v ->
                    val value=v.take(24).trim()
                    change(x.copy(values=if (value.isEmpty()) x.values-f else x.values+(f to value),
                        evidence=x.evidence+(f to Evidence(e?.page ?: 0,e?.line ?: 0,false,true))))
                },label={ Text(f.label+if(f.unit==UnitType.DATE) " · ГГГГ-ММ-ДД" else "") },singleLine=true)
                if (e!=null) Caption(if (e.corrected) "Введено вручную" else "Стр. ${e.page} · строка ${e.line}"+if (e.ocr) " · OCR" else "")
                target?.let { book.fact(it.id,f) }?.let { Caption("Было · $it") }
            }
            x.points.take(40).forEach { point ->
                Link("Исключить · ${point.date} · ${money(point.amount)}") { change(x.copy(points=x.points-point)) }
            }
            x.windows.forEach { Caption(it.description()) }
            if (x.masks.isNotEmpty()) Caption(x.masks.joinToString { "•• $it" })
        }
        Row(verticalAlignment=androidx.compose.ui.Alignment.CenterVertically) {
            Checkbox(p.verified,{ update(item.copy(proposal=p.copy(verified=it))) })
            Text("Сверил поля, договор и остаток на конец дня")
        }
    }
}

@Composable
internal fun ImportPage(doc: Document,vm: BalanceModel,link: String?) {
    val state=vm.imports
    LaunchedEffect(doc) { vm.restoreUndo(doc) }
    val window=androidx.activity.compose.LocalActivity.current?.window
    DisposableEffect(window) {
        window?.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
        onDispose { if (doc.space=="demo" && state.base==null) window?.clearFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE) }
    }
    Panel {
        val bank=state.bank
        if (state.draftSpace!=null && (state.draftSpace!=doc.space || state.draftLink!=link)) {
            Text("Открыт другой черновик. Завершите его или начните заново.")
            Link("Удалить прежний черновик") { state.clear() }
            return@Panel
        }
        if (bank==null) {
            Title("Выберите банк")
            Caption("За один раз можно добавить один кредит или одну карту.")
            Bank.entries.filter { it!=Bank.OTHER }.forEach { choice ->
                Action(choice.title) {
                    state.draftLink=link
                    state.draftSpace=doc.space
                    state.bank=choice
                    val shared=state.sharedInputs
                    state.sharedInputs=emptyList()
                    if (shared.isNotEmpty()) state.load(doc,shared,"",link)
                }
            }
        } else {
            Title(bank.title)
            Caption("Все материалы относятся к одному продукту. Можно сочетать PDF, скриншоты и текст.")
            if (state.progress.isNotEmpty()) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
                Text(state.progress)
            } else if (state.items.isEmpty()) {
                Caption("До 12 вложений по 12 МиБ, всего до 40 страниц. Оригиналы не сохраняются.")
                state.attachments.forEachIndexed { index,a ->
                    Row(verticalAlignment=androidx.compose.ui.Alignment.CenterVertically) {
                        Text("${index+1}. ${a.label} · стр. ${a.pages.size}",Modifier.weight(1f))
                        Link("Убрать") { state.attachments=state.attachments-a;state.message="" }
                    }
                }
                BankActions(doc,link,state)
            } else {
                Caption("Учтено источников · ${state.attachments.size}")
                Link("Изменить материалы и сбросить правки") { state.items=emptyList();state.message="" }
            }
        }
        state.problems.forEach { Text(it) }
        if (state.bank!=null) Link("Начать заново") { state.clear() }
        if (state.message.isNotEmpty()) Text(state.message)
        state.undo?.takeIf { it.second.space==doc.space }?.let { (before,after) ->
            if (after==doc) Link("Отменить последнее применение") { vm.undoImport(before,after) }
            else Caption("Книга изменилась. Отмена требует отдельной сверки.")
        }
    }
    if (state.base!=null && state.base!=doc) {
        Text("Книга изменилась. Проверьте предложения заново.")
        Link("Пересчитать по текущей версии") {
            if (state.base?.space==doc.space) {
                state.base=doc
                state.items=state.items.map { it.copy(proposal=it.proposal.copy(verified=false)) }
            } else state.clear(true)
        }
        return
    }
    if(state.draftSpace!=doc.space || state.draftLink!=link) return
    state.items.singleOrNull()?.let { item ->
        ReviewCard(doc.book,item) { replacement -> state.items=listOf(replacement) }
        Caption("До подтверждения книга не изменится. Состояние долга учитывается на конец указанного дня.")
        Action("Подтвердить импорт") { vm.confirmImport(doc,item.proposal) }
    }
}

@Composable
internal fun Book.BankSummary(d: Debt,go: (String)->Unit) {
    val rows=observations(d.id)
    Panel {
        Link("Умный импорт") { go("import:"+d.id) }
        if (rows.isEmpty()) return@Panel
        val state=snapshot(d.id)
        Title("Банковская сверка")
        state?.let {
            Caption("На ${it.data.day} · ${it.data.source.title}")
            metric("По банку",money(it.data.total!!))
            it.calculated?.let { prior -> metric("Разница с журналом",money(it.data.total!!-prior)) }
        }
        val masks=rows.flatMap { it.data.masks }.distinct()
        if (masks.isNotEmpty()) Caption(masks.joinToString { "•• $it" })
        state?.data?.let { data ->
            data.principal?.let { metric("Основной долг",money(it)) }
            if (data[Field.MINIMUM]==null) data.estimatedMinimum()?.let { metric("Оценка минимума",money(it)) }
            data.windows.forEach { Caption(it.description()) }
        }
        if (!canForecast(d)) Caption(when {
            state?.data?.principal==null -> "Нужны данные · экран с разбивкой основного долга"
            !rateKnown(d) -> "Нужны данные · ставка из индивидуальных условий"
            d.card -> "Прогноз ограничен. Сверьте минимум и льготные периоды в банке."
            else -> "Прогноз недоступен. Уточните ближайший платёж и условия начисления."
        })
        val tariff=rows.lastOrNull { it.data[Field.RATE]!=null || it.data[Field.FEE_RATE]!=null }
        Caption("Дата тарифа · "+(tariff?.data?.let { it[Field.EFFECTIVE] ?: it.day ?: it[Field.SIGNED] } ?: "неизвестна"))
        var details by remember { mutableStateOf(false) }
        Link(if(details) "Свернуть" else "Сведения банка и история · ${rows.size}") { details=!details }
        if (details) {
            rows.asReversed().forEach { row ->
                Title(row.data.source.title+" · версия "+(row.revision+1))
                row.data.values.forEach { (field,value) -> metric(field.label,value) }
                if (Rule.NOT_BILLED in row.data.rules) Caption("Минимум ещё не выставлен")
                row.data.windows.forEach { Caption(it.description()) }
                row.data.points.forEach { Caption("По графику банка · "+it.date+" · "+money(it.amount)) }
            }
        }
    }
}

private fun ru.balance.domain.Window.description(): String {
    val label=when(type) {
        WindowType.PURCHASES -> "Покупки"
        WindowType.REFINANCE -> "Погашение другой карты"
        WindowType.OTHER -> "Льгота"
    }
    return "$label до $end · "+(amount?.let(::money) ?: "уточните сумму")
}
