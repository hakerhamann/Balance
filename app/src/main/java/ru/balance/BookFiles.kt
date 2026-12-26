package ru.balance

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import androidx.lifecycle.ViewModel
import kotlinx.coroutines.*
import ru.balance.domain.Book
import ru.balance.domain.money
import ru.balance.storage.Backup
import ru.balance.storage.Document
import java.time.LocalDate

internal enum class Transfer { CSV, COPY, OPEN, UNDO }
internal class BookFiles : ViewModel() {
    var source: Document? = null
    var uri by mutableStateOf<Uri?>(null)
    var mode by mutableStateOf<Transfer?>(null)
    var preview by mutableStateOf<Book?>(null)

    fun clear() {
        source = null
        uri = null
        mode = null
        preview = null
    }

    fun receive(action: Transfer, result: Uri?) {
        if (result?.scheme != "content" || source == null) return clear()
        uri = result
        mode = action
    }
}

internal val LocalPick = staticCompositionLocalOf<(Transfer, Document) -> Unit> { { _, _ -> } }

@Composable
internal fun rememberFilePicker(files: BookFiles): (Transfer, Document) -> Unit {
    val csv = rememberLauncherForActivityResult(CreateDocument("text/csv")) { files.receive(Transfer.CSV, it) }
    val backup = rememberLauncherForActivityResult(CreateDocument("application/octet-stream")) { files.receive(Transfer.COPY, it) }
    val open = rememberLauncherForActivityResult(OpenDocument()) { files.receive(Transfer.OPEN, it) }
    return { action, doc ->
        files.clear()
        files.source = doc
        val name = "Balance-${doc.space}-${LocalDate.now()}"
        when (action) {
            Transfer.CSV -> csv.launch("$name.csv")
            Transfer.COPY -> backup.launch("$name.balance")
            Transfer.OPEN -> open.launch(arrayOf("*/*"))
            Transfer.UNDO -> files.mode = action
        }
    }
}

@Composable
internal fun ExportOptions(doc: Document) {
    val pick = LocalPick.current
    if (doc.shared) {
        Panel { Text("Перенос доступен только для локальных книг. Общая книга хранится отдельно.") }
        return
    }
    Panel {
        Title("Зашифрованная копия")
        Text("Счета, долги, операции, планы, бюджет и цели. Восстановление возможно только в том же режиме.")
        Caption(if (doc.space == "demo") "Демонстрационная книга" else "Личная книга")
        Action("Создать копию") { pick(Transfer.COPY, doc) }
        Link("Восстановить из файла") { pick(Transfer.OPEN, doc) }
        Link("Вернуться к книге до восстановления") { pick(Transfer.UNDO, doc) }
    }
    Panel {
        Title("Журнал для таблиц")
        Text("CSV содержит суммы и комментарии без шифрования. Сохраняйте его только в защищённом месте.")
        Caption("CSV не подходит для восстановления книги.")
        Link("Экспортировать CSV") { pick(Transfer.CSV, doc) }
    }
}

@Composable
internal fun TransferDialog(files: BookFiles, doc: Document?, vm: BalanceModel) {
    val action = files.mode ?: return
    if (doc == null || doc.shared || doc != files.source) {
        LaunchedEffect(Unit) { files.clear() }
        return
    }
    val preview = files.preview
    val resolver = LocalContext.current.contentResolver
    var password by remember { mutableStateOf("") }
    var repeat by remember { mutableStateOf("") }
    val exporting = action == Transfer.COPY
    val needsPassword = preview == null && (exporting || action == Transfer.OPEN)
    val valid = !needsPassword || (password.isNotBlank() && password.length >= Backup.MIN_PASSWORD &&
        (!exporting || password == repeat))
    val label = when {
        preview != null -> "Заменить книгу"
        action == Transfer.UNDO -> "Проверить копию"
        action == Transfer.CSV -> "Сохранить CSV"
        exporting -> "Зашифровать"
        else -> "Открыть копию"
    }
    // Явная ширина исключает повторные измерения полей пароля по содержимому.
    Dialog(
        properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn, usePlatformDefaultWidth = false),
        onDismissRequest = files::clear
    ) {
        Surface(Modifier.padding(20.dp).widthIn(max = 480.dp).fillMaxWidth(),
            shape = MaterialTheme.shapes.extraLarge) {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Title(if (preview == null) label else "Проверка перед заменой")
                if (preview != null) {
                    Text("В копии счетов — ${preview.accounts.size}, долгов — ${preview.debts.size}, операций — ${preview.entries.size}, планов — ${preview.plans.size}.")
                    Text("Остаток сейчас — " + money(doc.book.cash))
                    Text("После замены — " + money(preview.cash))
                    Text("Текущая книга заменится целиком. Для отката сохранится одна предыдущая версия на этом устройстве.")
                } else if (needsPassword) {
                    Text("Минимум ${Backup.MIN_PASSWORD} символов. Без пароля копию открыть нельзя.")
                    PasswordField("Пароль копии", password) { password = it }
                    if (exporting) PasswordField("Повторите пароль", repeat) { repeat = it }
                    if (repeat.isNotEmpty() && password != repeat) Text("Пароли не совпадают", color = Negative)
                } else if (action == Transfer.UNDO) {
                    Text("Проверить последнюю локальную версию до восстановления?")
                } else Text("Записать журнал без шифрования? В нём ${doc.book.entries.size} операций.")
                TextButton(files::clear, Modifier.fillMaxWidth()) { Text("Отмена") }
                TextButton(modifier = Modifier.fillMaxWidth(), enabled = valid, onClick = {
                    if (preview != null) {
                        files.clear()
                        vm.restore(doc, preview)
                    } else {
                        val pass = password.toCharArray()
                        password = ""
                        repeat = ""
                        val uri = files.uri
                        files.mode = null
                        vm.fileOperation {
                            val result = try {
                                withContext(Dispatchers.IO) {
                                    when (action) {
                                        Transfer.OPEN -> checkNotNull(resolver.openInputStream(checkNotNull(uri))).use {
                                            Backup.decrypt(doc.space, pass, it)
                                        }
                                        Transfer.UNDO -> vm.previous(doc.space)
                                        else -> {
                                            checkNotNull(resolver.openOutputStream(checkNotNull(uri), "wt")).use {
                                                if (exporting) Backup.encrypt(doc.space, doc.book, pass, it)
                                                else Backup.csv(doc.book, it)
                                            }
                                            null
                                        }
                                    }
                                }
                            } catch (e: Exception) {
                                files.clear()
                                throw e
                            } finally { pass.fill('\u0000') }
                            if (result != null) {
                                files.preview = result
                                files.mode = action
                            } else {
                                files.clear()
                                vm.notice(when (action) {
                                    Transfer.UNDO -> "Нет версии для отката."
                                    Transfer.COPY -> "Зашифрованная копия сохранена."
                                    else -> "Журнал CSV сохранён."
                                })
                            }
                        }
                    }
                }) { Text(label) }
            }
        }
    }
}

@Composable
private fun PasswordField(label: String, value: String, update: (String) -> Unit) {
    OutlinedTextField(value, update, Modifier.fillMaxWidth(), singleLine = true,
        label = { Text(label) }, visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password))
}
