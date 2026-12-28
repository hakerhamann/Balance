package ru.balance

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import kotlinx.coroutines.*
import ru.balance.domain.*
import ru.balance.storage.Document

@Composable
internal fun Book.BankSummary(d: Debt) {
    val rows=observations(d.id)
    Panel {
        JsonButton()
        if (rows.isEmpty()) return@Panel
        val state=snapshot(d.id)
        Title("Банковская сверка")
        state?.let {
            Caption("На ${it.data.day} · ${it.data.source.title}")
            val estimated=imports.any { row -> row.debtId==d.id && row.batch==it.batch && row.approximate }
            metric(if (estimated) "Оценка" else "По банку",money(it.data.total!!))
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
                val record = imports.find { it.debtId==d.id && it.batch==row.batch }
                record?.note?.let { Caption(it) }
                row.data.points.forEach {
                    val origin = if(record?.estimated(it.date)==true) "Расчёт" else "По графику банка"
                    Caption("$origin · "+it.date+" · "+money(it.amount))
                }
                record?.let { Caption(it.details) }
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

internal val LocalBankPicker = staticCompositionLocalOf<() -> Unit> { {} }

@Composable
internal fun JsonButton(label: String = "Импорт из JSON") {
    Link(label,LocalBankPicker.current)
}

@Composable
internal fun rememberBankPicker(state: Imports): () -> Unit {
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri!=null) state.incoming=listOf(uri)
    }
    return {
        try {
            picker.launch(arrayOf("application/json","text/json","text/plain","application/octet-stream"))
        } catch (_: android.content.ActivityNotFoundException) {
            state.incoming=listOf(Uri.EMPTY)
        }
    }
}

internal class Imports(private val context: Context, private val scope: CoroutineScope) {
    var incoming by mutableStateOf(emptyList<Uri>())
    var base by mutableStateOf<Document?>(null)
    var undo by mutableStateOf<Pair<Document,Document>?>(null)
    var message by mutableStateOf("")
    var file by mutableStateOf<BalanceImport?>(null)
    var preview by mutableStateOf<ImportPreview?>(null)
    var choices by mutableStateOf(emptyMap<String,String>())
    private var job: Job? = null

    @Suppress("DEPRECATION")
    fun receive(intent: Intent) {
        if (intent.action !in listOf(Intent.ACTION_VIEW,Intent.ACTION_SEND)) return
        val uri = runCatching {
            if (intent.action==Intent.ACTION_VIEW) intent.data
            else intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM) ?: intent.clipData?.getItemAt(0)?.uri
        }.getOrNull()
        incoming=listOf(uri ?: Uri.EMPTY)
    }

    fun clear(all: Boolean=false) {
        job?.cancel()
        file=null
        base=null
        choices=emptyMap()
        message=""
        preview=null
        if (all) {
            undo=null
            incoming=emptyList()
        }
    }

    fun load(doc: Document, uri: Uri) {
        clear()
        base=doc
        message="Проверяем файл…"
        job=scope.launch {
            try {
                file=withContext(Dispatchers.IO) {
                    if (uri.scheme!="content" || uri.authority.isNullOrBlank() ||
                        uri.authority==context.packageName+".updates") throw ImportConflict("Выберите доступный файл JSON")
                    val bytes=context.contentResolver.openInputStream(uri)!!.use { input ->
                        val output=java.io.ByteArrayOutputStream()
                        val buffer=ByteArray(8192)
                        while (true) {
                            ensureActive()
                            val size=input.read(buffer)
                            if (size<0) break
                            if (output.size()+size>1048576) throw ImportConflict("Размер файла превышает 1 МБ")
                            output.write(buffer,0,size)
                        }
                        output.toByteArray()
                    }
                    BalanceImport.read(bytes,doc.book)
                }
                calculate()
            } catch (e: CancellationException) { throw e }
            catch (e: ImportConflict) { message=e.message.orEmpty() }
            catch (_: Exception) { message="Не удалось прочитать JSON. Проверьте файл и доступ." }
        }
    }

    fun choose(id: String, choice: String) {
        choices=choices+(id to choice)
        job?.cancel()
        preview=null
        job=scope.launch { calculate() }
    }

    private suspend fun calculate() {
        val request=file ?: return
        val revision=base?.revision ?: return
        val links=choices
        message="Проверяем суммы…"
        try {
            preview=withContext(Dispatchers.Default) { request.preview(revision,links) }
            message=""
        } catch (e: CancellationException) { throw e }
        catch (e: ImportConflict) { message=e.message.orEmpty() }
        catch (_: Exception) { message="Проверьте параметры продуктов и операций" }
    }
}

@Composable
internal fun ImportPage(doc: Document,vm: BalanceModel,back: () -> Unit) {
    val state=vm.imports
    val cancel = { state.clear(); back() }
    androidx.activity.compose.BackHandler { cancel() }
    LaunchedEffect(doc) { vm.restoreUndo(doc) }
    if (state.base!=null && state.base!=doc) {
        Text("Книга изменилась. Выберите файл заново.")
        JsonButton()
        Link("Отмена",cancel)
        return
    }
    val preview=state.preview
    val result=preview?.result
    Panel {
        if (state.message.isNotEmpty()) Text(state.message)
        if (result!=null) {
            Title("Новых · "+result.created+"   Обновлений · "+result.updated+"   Пропущено · "+result.skipped)
            Text("Долг семьи · "+money(doc.book.totalDebt)+" → "+money(result.book.totalDebt))
            Text("Деньги · "+money(doc.book.cash)+" → "+money(result.book.cash))
            Caption("Новых операций · "+(result.book.entries.size-doc.book.entries.size))
            preview.warnings.forEach { Text(it) }
        }
        if (state.base==null) {
            JsonButton()
            state.undo?.takeIf { it.second==doc }?.let { (before,after) ->
                Link("Отменить последний импорт") { vm.undoImport(before,after) }
            }
            if (doc.book.imports.isEmpty()) Caption("Пока нет импортов JSON")
            doc.book.imports.asReversed().take(20).forEach { record ->
                Caption(doc.book.debts.find { it.id==record.debtId }?.name.orEmpty()+" · "+record.batch.take(8))
            }
        }
    }
    state.file?.items?.forEach { item ->
        Panel {
            Title(item.name+" · "+item.type)
            Caption(item.bank+" · "+item.owner+" · на "+item.day)
            val old=item.linked ?: item.candidates.find { it.id==state.choices[item.id] }
            val debt=preview?.changes?.get(item.id)
            if (debt!=null && result!=null) {
                val x=result.book.snapshot(debt.id)!!.data
                fun diff(before: String?,after: String) = if (before!=null && before!=after) "$before → $after" else after
                metric("Долг",diff(old?.let { money(doc.book.liability(it)) },money(result.book.liability(debt))))
                fun rate(d: Debt) = if (d.rate<0) "неизвестна" else java.math.BigDecimal.valueOf(d.rate.toLong(),2).toPlainString()+" %"
                metric("Ставка",diff(old?.let(::rate),rate(debt)))
                if (debt.card) metric("Лимит",diff(old?.let { money(it.limit) },x.amount(Field.LIMIT)?.let(::money) ?: "неизвестен"))
                val point=remember(result.book,debt) { result.book.nextPayment(debt) }
                val amount=point?.amount
                metric("Платёж",diff(old?.let { money(it.payment) },amount?.let(::money) ?: "неизвестен"))
                Caption(diff(old?.due,point?.date?.toString() ?: debt.due.takeUnless { it==UNKNOWN_DATE } ?: "Дата неизвестна"))
                if (old!=null) {
                    val previous=doc.book.snapshot(old.id)?.data
                    x.values.forEach { (field,value) ->
                        if (previous?.get(field)!=value) Caption(field.label+" · "+diff(previous?.get(field) ?: "нет данных",value))
                    }
                }
            } else if (preview!=null) Caption("Пропущено")
            if (item.linked==null && item.candidates.isNotEmpty()) {
                item.candidates.forEach { candidate ->
                    Link("Обновить · "+candidate.name+" · "+money(doc.book.liability(candidate))) { state.choose(item.id,candidate.id) }
                }
                Link("Создать новый продукт") { state.choose(item.id,"new") }
            }
            if (state.choices[item.id]=="skip") Link("Вернуть") { state.choose(item.id,item.linked?.id ?: "new") }
            else Link("Пропустить") { state.choose(item.id,"skip") }
            var details by remember(item) { mutableStateOf(false) }
            Link(if(details) "Свернуть" else "Подробнее") { details=!details }
            if(details) {
                Caption(item.details)
                result?.book?.entries?.drop(doc.book.entries.size)?.filter { it.debtId==debt?.id }?.forEach {
                    Caption(it.date+" · "+money(it.amount)+" · "+it.category)
                }
            }
        }
    }
    if (state.base!=null) {
        Caption("Остатки указаны на конец дня. До подтверждения книга не изменится.")
        if (result!=null && result.book!=doc.book) Action("Подтвердить импорт") { vm.confirmImport(doc,result) }
        Link("Отмена",cancel)
    }
}
