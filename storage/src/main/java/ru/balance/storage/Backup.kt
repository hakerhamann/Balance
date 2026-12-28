package ru.balance.storage

import java.io.DataInputStream
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.security.SecureRandom
import java.time.LocalDate
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import ru.balance.domain.Book
import ru.balance.domain.removedCard
import ru.balance.domain.Kind
import ru.balance.domain.expenses
import ru.balance.domain.income
import ru.balance.domain.personalPreview

/** Синхронный кодек. Потоки и массив пароля принадлежат вызывающему коду. */
object Backup {
    const val MIN_PASSWORD = 12
    private const val LEGACY = 0x42414C31 // BAL1
    private const val PREVIOUS = 0x42414C32 // BAL2
    private const val MONTHLY = 0x42414C33 // BAL3
    private const val MOVES = 0x42414C34 // BAL4
    private const val PORTFOLIO = 0x42414C35 // BAL5
    private const val CONTRACTS = 0x42414C36 // BAL6
    private const val BILLING = 0x42414C37 // BAL7
    private const val PERIODS = 0x42414C38 // BAL8
    private const val IMPORT = 0x42414C41 // BALA
    private const val MAGIC = 0x42414C39 // BAL9
    private const val SALT = 16
    private const val NONCE = 12
    private const val TAG = 16
    private const val HEADER = 4 + 1 + SALT + NONCE + 4
    private const val MAX_BYTES = 4 * 1024 * 1024
    private const val MAX_JSON = 32 * 1024 * 1024
    private fun compress(bytes: ByteArray): ByteArray {
        require(bytes.size <= MAX_JSON) { "Книга превышает 32 МиБ" }
        val buffer = java.io.ByteArrayOutputStream()
        java.util.zip.GZIPOutputStream(buffer).use { it.write(bytes) }
        return buffer.toByteArray()
    }

    private fun expand(bytes: ByteArray): ByteArray {
        val buffer = java.io.ByteArrayOutputStream()
        java.util.zip.GZIPInputStream(bytes.inputStream()).use { input ->
            val chunk = ByteArray(16384)
            while (true) {
                val n = input.read(chunk)
                if (n < 0) break
                require(buffer.size() <= MAX_JSON - n)
                buffer.write(chunk, 0, n)
            }
        }
        return buffer.toByteArray()
    }
    private val format = Json { encodeDefaults = true }
    private val random = SecureRandom()

    private fun spaceId(space: String): Byte = when (space) {
        "personal" -> 1
        "demo" -> 2
        else -> throw IllegalArgumentException("Недоступное пространство")
    }

    private fun cipher(mode: Int, password: CharArray, salt: ByteArray, nonce: ByteArray): Cipher {
        require(password.size >= MIN_PASSWORD && password.any { !it.isWhitespace() })
        val spec = PBEKeySpec(password, salt, 600_000, 256)
        val raw = try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
        return try {
            Cipher.getInstance("AES/GCM/NoPadding").apply {
                init(mode, SecretKeySpec(raw, "AES"), GCMParameterSpec(TAG * 8, nonce))
            }
        } finally {
            raw.fill(0)
        }
    }

    fun encrypt(space: String, book: Book, password: CharArray, output: OutputStream) {
        val scope = spaceId(space)
        validate(book)
        val bytes = compress(format.encodeToString(book).encodeToByteArray(throwOnInvalidSequence = true))
        try {
            require(bytes.size <= MAX_BYTES)
            val salt = ByteArray(SALT).also(random::nextBytes)
            val nonce = ByteArray(NONCE).also(random::nextBytes)
            val header = ByteBuffer.allocate(HEADER).putInt(if (book.bankHistory.isEmpty()) MAGIC else IMPORT).put(scope)
                .put(salt).put(nonce).putInt(bytes.size).array()
            val engine = cipher(Cipher.ENCRYPT_MODE, password, salt, nonce)
            engine.updateAAD(header)
            val encrypted = engine.doFinal(bytes)
            output.write(header)
            output.write(encrypted)
        } finally {
            bytes.fill(0)
        }
    }

    fun decrypt(space: String, password: CharArray, input: InputStream): Book {
        val scope = spaceId(space)
        val stream = DataInputStream(input)
        val header = ByteArray(HEADER).also(stream::readFully)
        val buffer = ByteBuffer.wrap(header)
        val version = buffer.int
        require((version in LEGACY..MAGIC || version == IMPORT) && buffer.get() == scope)
        val salt = ByteArray(SALT).also { buffer.get(it) }
        val nonce = ByteArray(NONCE).also { buffer.get(it) }
        val length = buffer.int
        require(length in 1..MAX_BYTES)
        val encrypted = ByteArray(length + TAG).also(stream::readFully)
        require(stream.read() == -1)
        val engine = cipher(Cipher.DECRYPT_MODE, password, salt, nonce)
        engine.updateAAD(header)
        val bytes = engine.doFinal(encrypted)
        return try {
            val text = (if (version >= MAGIC) expand(bytes) else bytes).decodeToString(throwOnInvalidSequence = true)
            val book = format.decodeFromString<Book>(text)
            require(version == IMPORT || book.bankHistory.isEmpty())
            val canonical = format.encodeToString(book)
            // Сравниваем со строгой схемой исходной версии, включая порядок и обязательные поля.
            val previous = when (version) {
                LEGACY -> text.dropLast(1) + ""","plans":[],"budgets":{},"exceptions":[],"debtStarts":{},"moves":[]}"""
                PREVIOUS -> text.dropLast(1) + ""","budgets":{},"exceptions":[],"debtStarts":{},"moves":[]}"""
                MONTHLY -> text.dropLast(1) + ""","moves":[]}"""
                else -> text
            }
            val portfolio = if (version >= PORTFOLIO) previous else
                previous.dropLast(1) + ""","statements":[],"rates":[],"goalAccounts":{}}"""
            val contracts = if (version >= CONTRACTS) portfolio else
                portfolio.dropLast(1) + ""","contracts":{},"feeLinks":{}}"""
            val billing = if (version >= BILLING) contracts else contracts.dropLast(1) + ""","billingRules":{}}"""
            val periods = if (version >= PERIODS) billing else billing.dropLast(1) +
                ""","accountStarts":{},"accruals":{},"cycles":{},"revisions":[],"priorTerms":[]}"""
            val expected = if (version >= MAGIC) periods else periods.dropLast(1) +
                ""","customOrder":[],"tariffs":{},"graceExcluded":[]}"""
            require(text.endsWith("}") && canonical == expected)
            validate(book)
            book
        } finally {
            bytes.fill(0)
        }
    }

    /** Проверка личной копии на изолированном стенде. Не меняет Room и не обращается в сеть. */
    fun previewPersonal(password: CharArray, input: InputStream, target: Document, owner: String): Book {
        require(target.space.startsWith("cloud:"))
        val source = decrypt("personal", password, input)
        val candidate = source.personalPreview(target.book, target.revision, owner)
        checkFamilySize(format.encodeToString(candidate).toByteArray().size)
        return candidate
    }

    private fun validate(book: Book) = with(book) {
        require(members.size in 1..2 && members.all { it.isNotBlank() } && members.distinct() == members)
        require(categories.isNotEmpty() && categories.all { it.isNotBlank() })
        require(incomePlan >= 0 && limits.all { it.key.isNotBlank() && it.value >= 0 })
        require(goals.distinctBy { it.id }.size == goals.size)
        goals.forEach {
            require(it.id.isNotBlank() && it.name.isNotBlank() && it.target > 0 && it.saved >= 0)
            LocalDate.parse(it.date)
        }
        val accountsById = accounts.associateBy { it.id }
        val debtsById = debts.associateBy { it.id }
        accounts.forEach { require(it.id.isNotBlank() && it.name.isNotBlank()) }
        debts.forEach {
            if (it.id in bankHistory) {
                require(it.name.isNotBlank() && it.payment >= 0 && it.initial >= 0 && it.limit>=0 && it.rate in -1..100000)
                LocalDate.parse(it.due)
                return@forEach
            }
            require(it.id.isNotBlank() && it.name.isNotBlank() && it.payment > 0 && it.initial > 0)
            require(it.opening >= 0 && if (it.card) it.limit > 0 else it.opening <= it.initial)
            require(it.rate in 0..100_000 && (it.cashRate ?: 0) in 0..100_000 && it.graceAmount >= 0)
            LocalDate.parse(it.due)
            if (it.grace.isNotBlank()) LocalDate.parse(it.grace)
            if (it.graceSince.isNotEmpty()) require(it.card && LocalDate.parse(it.graceSince) <= LocalDate.parse(it.grace))
        }
        // История может ссылаться на архивные счета и содержать отменённые операции.
        entries.forEach { e ->
            LocalDate.parse(e.date)
            require(e.id.isNotBlank() && (e.member.isBlank() || e.member in members))
            require(e.amount > 0 || (e.kind == Kind.ADJUSTMENT && e.amount < 0))
            require(if (e.kind == Kind.PAYMENT) e.interest in 0..e.amount else e.interest == 0L)
            require(!e.spontaneous || e.kind == Kind.EXPENSE)
            if (e.debtId.isNotEmpty() && (e.kind == Kind.EXPENSE || e.kind == Kind.REFUND)) {
                require(e.accountId.isEmpty() && (debtsById[e.debtId]?.card == true || removedCard(e.debtId)))
            } else {
                require(e.accountId in accountsById)
                require(if (e.kind == Kind.PAYMENT || e.kind == Kind.WITHDRAWAL) e.debtId in debtsById || removals.any { it.id==e.debtId } else e.debtId.isEmpty())
            }
            require(if (e.kind == Kind.TRANSFER) e.toId in accountsById && e.toId != e.accountId else e.toId.isEmpty())
        }
        entries.expenses()
        entries.income()
        checked()
        Unit
    }

    private fun cell(text: String): String {
        val flat = text.map { if (it.isISOControl()) ' ' else it }.joinToString("")
        val first = flat.firstOrNull { !it.isWhitespace() && it.category != CharCategory.FORMAT }
        val prefix = if (first != null && first in "=+-@＝＋－＠") "'" else ""
        return "\"" + prefix + flat.replace("\"", "\"\"") + "\""
    }

    fun csv(book: Book, output: OutputStream) {
        val writer = output.bufferedWriter(Charsets.UTF_8)
        writer.write("\uFEFFДата;Тип;Сумма в копейках;Проценты в копейках;Счёт;Получатель;Долг;Категория;Участник;Комментарий;Спонтанная;Отменена;Идентификатор\r\n")
        val accounts = book.accounts.associate { it.id to it.name }
        val debts = book.debts.associate { it.id to it.name }
        for (e in book.entries) {
            val label = when (e.kind) {
                Kind.EXPENSE -> "Расход"
                Kind.INCOME -> "Доход"
                Kind.TRANSFER -> "Перевод"
                Kind.PAYMENT -> "Платёж"
                Kind.REFUND -> "Возврат"
                Kind.ADJUSTMENT -> "Корректировка"
                Kind.WITHDRAWAL -> "Снятие наличных"
            }
            val row = listOf(
                cell(e.date), label, e.amount.toString(), e.interest.toString(),
                cell(accounts[e.accountId].orEmpty()), cell(accounts[e.toId].orEmpty()),
                cell(debts[e.debtId].orEmpty()), cell(e.category), cell(e.member), cell(e.comment),
                if (e.spontaneous) "Да" else "Нет", if (e.cancelled) "Да" else "Нет", cell(e.id)
            )
            writer.write(row.joinToString(";"))
            writer.write("\r\n")
        }
        writer.flush()
    }
}
