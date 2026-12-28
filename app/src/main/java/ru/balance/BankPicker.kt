package ru.balance

import android.app.Activity
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import ru.balance.storage.Document

internal enum class BankFile(val mime: String, val types: List<String>) {
    PDF("application/pdf",listOf("application/pdf")),
    IMAGE("image/*",listOf("image/png","image/jpeg","image/webp"));

    fun intent() = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
        addCategory(Intent.CATEGORY_OPENABLE)
        type=mime
        putExtra(Intent.EXTRA_ALLOW_MULTIPLE,true)
        putExtra(Intent.EXTRA_MIME_TYPES,types.toTypedArray())
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
}

// The private workspace leaves composition while device_profile is checked on return.
// Register above it, and consume the result only inside the unlocked original book.
internal class BankSelection(val space: String,val link: String?,val kind: BankFile,val password: String) {
    var files by mutableStateOf<List<Input>?>(null)
}

internal val LocalBankPicker=staticCompositionLocalOf<(BankSelection)->Unit> { error("Нет выбора документов") }

internal fun selectedFiles(data: Intent?,kind: BankFile): List<Input> {
    val uris=linkedSetOf<Uri>()
    data?.data?.let(uris::add)
    data?.clipData?.let { clip ->
        require(clip.itemCount<=MAX_FILES)
        repeat(clip.itemCount) { uris.add(requireNotNull(clip.getItemAt(it).uri)) }
    }
    require(uris.size in 1..MAX_FILES && uris.all { it.scheme=="content" && !it.authority.isNullOrBlank() })
    return uris.map { Input(uri=it,kind=kind) }
}

@Composable
internal fun rememberBankPicker(state: Imports): (BankSelection)->Unit {
    val picker=rememberLauncherForActivityResult(StartActivityForResult()) { result ->
        val request=state.selection
        if (result.resultCode!=Activity.RESULT_OK) state.selection=null
        else if (request==null) state.message="Выберите документы повторно"
        else runCatching { selectedFiles(result.data,request.kind) }
            .onSuccess { request.files=it }
            .onFailure {
                state.selection=null
                state.message="Выберите до 12 доступных файлов через системный диалог"
            }
    }
    return { request ->
        state.selection=request
        runCatching { picker.launch(request.kind.intent()) }.recoverCatching {
            picker.launch(Intent(Intent.ACTION_GET_CONTENT).apply {
                type=request.kind.mime
                addCategory(Intent.CATEGORY_OPENABLE)
                putExtra(Intent.EXTRA_ALLOW_MULTIPLE,true)
            })
        }.recoverCatching {
            picker.launch(Intent.createChooser(Intent(Intent.ACTION_GET_CONTENT).setType(request.kind.mime),"Выбрать файл"))
        }.onFailure {
            state.selection=null
            state.message="Не удалось открыть системный выбор файлов"
        }
    }
}

@Composable
internal fun BankActions(doc: Document,link: String?,state: Imports) {
    val pick=LocalBankPicker.current
    val context=LocalContext.current
    var password by remember(doc.space) { mutableStateOf("") }
    var encrypted by remember(doc.space) { mutableStateOf(false) }
    val text=state.textDraft
    val selection=state.selection
    val files=selection?.files
    LaunchedEffect(selection,files,doc.space,link) {
        if (selection!=null && files!=null) {
            state.selection=null
            if (selection.space==doc.space && selection.link==link) {
                state.load(doc,files,selection.password,link)
            } else state.message="Книга или долг изменились. Выберите файлы заново."
        }
    }
    if (selection!=null) {
        Caption("Ожидаем выбранные документы")
        Link("Отменить выбор") { state.selection=null }
        return
    }
    Link(if (encrypted) "Скрыть пароль PDF" else "PDF с паролем") { encrypted=!encrypted; password="" }
    if (encrypted) OutlinedTextField(password,{password=it},label={Text("Пароль до выбора файла")},
        visualTransformation=PasswordVisualTransformation(),singleLine=true)
    Action("Добавить PDF") {
        pick(BankSelection(doc.space,link,BankFile.PDF,password))
        password=""
    }
    Action("Добавить скриншоты") { pick(BankSelection(doc.space,link,BankFile.IMAGE,"")) }
    Action("Вставить текст") {
        // Never coerce URIs or intents and never read the clipboard on screen entry.
        val clip=runCatching { context.getSystemService(ClipboardManager::class.java).primaryClip }
            .getOrNull()?.takeIf { it.itemCount>0 }?.getItemAt(0)?.text
        state.textDraft=clip?.takeIf { it.length<=350000 }?.toString().orEmpty()
        if (clip!=null && clip.length>350000) state.message="Слишком много текста. Вставьте фрагмент."
    }
    text?.let { value ->
        Caption("Оставьте только сведения о долге. Удалите личные данные и коды.")
        OutlinedTextField(value,{ if(it.length<=350000) state.textDraft=it },Modifier.fillMaxWidth(),
            label={ Text("Текст из банка") },minLines=3,maxLines=7)
        if (value.isNotBlank()) Action("Прикрепить текст") {
            state.load(doc,listOf(Input(text=value)),"",link)
            state.textDraft=null
        }
        Link("Удалить текст") { state.textDraft=null }
    }
    if (state.attachments.isNotEmpty() && text==null && state.progress.isEmpty()) {
        Action("Распознать продукт") { state.recognize(doc,link) }
    }
}
