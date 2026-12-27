package ru.balance.storage

import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.nio.ByteBuffer
import java.util.UUID
import javax.crypto.BadPaddingException
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec
import org.junit.Assert.*
import org.junit.Test
import ru.balance.domain.*

class BackupTest {
    private val password = ("Тест " + UUID.randomUUID()).toCharArray()

    private fun encode(book: Book, space: String = "personal", key: CharArray = password): ByteArray =
        ByteArrayOutputStream().also { Backup.encrypt(space, book, key, it) }.toByteArray()

    private fun restore(data: ByteArray, space: String = "personal", key: CharArray = password) =
        Backup.decrypt(space, key, data.inputStream())

    @Test fun personalPreviewOnlyIntoEmptyHousehold() {
        val account = Account("Кошелёк", 12500L)
        val entry = Entry(Kind.EXPENSE,111L,account.id,member="Я")
        val source = Book(accounts=listOf(account),entries=listOf(entry))
        val target = Document("cloud:test",0L,Book(members=listOf("Жена","Муж")))
        val bytes = encode(source)
        val result = Backup.previewPersonal(password,bytes.inputStream(),target,"Муж")
        assertEquals(12389L,result.balance(account))
        assertEquals(entry.copy(member="Муж"),result.entries.single())
        assertThrows(IllegalArgumentException::class.java) {
            Backup.previewPersonal(password,bytes.inputStream(),target.copy(revision=1,book=result),"Муж")
        }
        assertThrows(Exception::class.java) {
            Backup.previewPersonal(password,encode(source,"demo").inputStream(),target,"Жена")
        }
    }

    @Test fun acceptsOriginalVersionWithoutPlanningFields() {
        val json = """{"accounts":[],"debts":[],"entries":[],"goals":[],"limits":{},"incomePlan":2500,"members":["Я"],"categories":["Дом"]}"""
        for (version in listOf("BAL1", "BAL2", "BAL3", "BAL4", "BAL5", "BAL6", "BAL7", "BAL8")) {
            val payload = when (version) {
                "BAL1" -> json
                "BAL2" -> json.dropLast(1) + ""","plans":[]}"""
                "BAL8" -> json.dropLast(1) + ""","plans":[],"budgets":{},"exceptions":[],"debtStarts":{},"moves":[],"statements":[],"rates":[],"goalAccounts":{},"contracts":{},"feeLinks":{},"billingRules":{},"accountStarts":{},"accruals":{},"cycles":{},"revisions":[],"priorTerms":[]}"""
                "BAL7" -> json.dropLast(1) + ""","plans":[],"budgets":{},"exceptions":[],"debtStarts":{},"moves":[],"statements":[],"rates":[],"goalAccounts":{},"contracts":{},"feeLinks":{},"billingRules":{}}"""
                "BAL6" -> json.dropLast(1) + ""","plans":[],"budgets":{},"exceptions":[],"debtStarts":{},"moves":[],"statements":[],"rates":[],"goalAccounts":{},"contracts":{},"feeLinks":{}}"""
                "BAL5" -> json.dropLast(1) + ""","plans":[],"budgets":{},"exceptions":[],"debtStarts":{},"moves":[],"statements":[],"rates":[],"goalAccounts":{}}"""
                "BAL4" -> json.dropLast(1) + ""","plans":[],"budgets":{},"exceptions":[],"debtStarts":{},"moves":[]}"""
                else -> json.dropLast(1) + ""","plans":[],"budgets":{},"exceptions":[],"debtStarts":{}}"""
            }
            assertEquals(Book(incomePlan = 2500, categories = listOf("Дом")), legacy(version, payload))
        }
    }

    private fun legacy(version: String, json: String): Book {
        val plain = json.toByteArray()
        val random = java.security.SecureRandom()
        val salt = ByteArray(16).also(random::nextBytes)
        val nonce = ByteArray(12).also(random::nextBytes)
        val header = ByteBuffer.allocate(37).put(version.toByteArray()).put(1.toByte())
            .put(salt).put(nonce).putInt(plain.size).array()
        val key = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
            .generateSecret(PBEKeySpec(password, salt, 600_000, 256)).encoded
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce))
        cipher.updateAAD(header)
        return restore(header + cipher.doFinal(plain))
    }

    @Test fun monthlyDataSurvivesTransfer() {
        val day = java.time.LocalDate.of(2026, 2, 4)
        val sample = demo(day)
        val old = sample.copy(debtStarts = mapOf(sample.debts.first().id to "2025-01-01"))
            .withBudget(java.time.YearMonth.from(day), BudgetSettings(777, mapOf("Дом" to 55)))
            .changeOccurrence(sample.plans.first().id, day, 525)
            .moveOccurrence(sample.plans.first().id, day, day.plusDays(2))
        val card = old.debts.last()
        val portfolio = old.withDebt(card.copy(rate = 3000), "", day)
            .withGoal(old.goals.first(), old.accounts.last().id)
            .copy(statements = listOf(Statement(card.id, day.toString(), day.plusMonths(2).toString(), 500)))
            .withContract(card, Contract(true, 200, 30, listOf(RateStep(day.toString(), 2700, 3300))))
            .withBilling(card, Billing(true, 5000, 800))
            .copy(accruals = mapOf(card.id to Accrual(360, true)),
                cycles = mapOf(card.id to CardCycle("2026-01-01", "2026-01-31", "2026-02-10", 50)),
                accountStarts = mapOf(sample.accounts.first().id to "2020-01-01"))
            .withdraw(Entry(Kind.WITHDRAWAL, 800, old.accounts.first().id, day.toString(), debtId = card.id), 40, true)
            .setTariff(card, Tariff("2026-02-01",230,50,3000,350), true)
            .withOrder(listOf(card.id))
            .post(Entry(Kind.EXPENSE,100,"",day.toString(),debtId=card.id,id="off"))
            .copy(graceExcluded = setOf("off"))
        val updated = encode(portfolio)
        assertEquals("BAL9", String(updated, 0, 4))
        assertEquals(portfolio, restore(updated))
    }

    @Test fun rejectsPlanWithMissingAccountBeforeEncryption() {
        val rule = Planned("Обед", Kind.EXPENSE, 100, "missing", "Еда", "2026-03-01")
        assertThrows(IllegalArgumentException::class.java) { encode(Book(plans = listOf(rule))) }
    }

    @Test fun demoRoundTripPreservesCancelledHistoryAndArchives() {
        val sample = demo()
        val book = sample.cancel(sample.entries.first().id).copy(
            accounts = sample.accounts.map { it.copy(archived = true) }
        )
        val data = encode(book, "demo")
        assertEquals(book, restore(data, "demo"))
        assertFalse(data.contentEquals(encode(book, "demo")))
        assertFalse(data.decodeToString().contains(book.entries.first().id))
        assertThrows(IllegalArgumentException::class.java) { restore(data) }
        assertThrows(IllegalArgumentException::class.java) { encode(book, "family") }
    }

    @Test fun rejectsWrongPasswordAndTampering() {
        val data = encode(Book())
        assertEquals(Book(), restore(data))
        assertThrows(BadPaddingException::class.java) {
            restore(data, key = UUID.randomUUID().toString().toCharArray())
        }
        val forged = data.copyOf().apply { this[4] = 2 }
        assertThrows(BadPaddingException::class.java) { restore(forged, "demo") }
        val damaged = data.copyOf().apply { this[lastIndex] = (last().toInt() xor 1).toByte() }
        assertThrows(BadPaddingException::class.java) { restore(damaged) }
    }

    @Test fun rejectsUnsupportedMetadataTruncationAndTrailingData() {
        val data = encode(Book())
        assertThrows(IllegalArgumentException::class.java) { restore(data.copyOf().apply { this[3] = 0 }) }
        assertThrows(IllegalArgumentException::class.java) {
            restore(data.copyOf().apply { ByteBuffer.wrap(this).putInt(33, Int.MAX_VALUE) })
        }
        assertThrows(EOFException::class.java) { restore(data.copyOf(data.size - 1)) }
        assertThrows(IllegalArgumentException::class.java) { restore(data + byteArrayOf(1)) }
        assertThrows(IllegalArgumentException::class.java) { encode(Book(), key = charArrayOf('x')) }
    }

    @Test fun rejectsInvalidBookBeforeWriting() {
        val account = Account("Кошелёк")
        val entry = Entry(Kind.EXPENSE, 100, account.id)
        assertThrows(IllegalArgumentException::class.java) { encode(Book(entries = listOf(entry))) }
        val book = Book(accounts = listOf(account))
        assertThrows(IllegalArgumentException::class.java) {
            encode(book.copy(entries = listOf(entry.copy(interest = 1))))
        }
        assertThrows(IllegalArgumentException::class.java) {
            encode(book.copy(entries = listOf(entry.copy(kind = Kind.TRANSFER, toId = account.id))))
        }
    }

    @Test fun csvEscapesFieldsAndProtectsAgainstFormulas() {
        val account = Account("=1+1")
        val entry = Entry(
            Kind.EXPENSE, 12345, account.id, category = "  @опасно",
            comment = "\t+2; \"A\"\r\n-3", spontaneous = true, cancelled = true
        )
        val out = ByteArrayOutputStream()
        Backup.csv(Book(accounts = listOf(account), entries = listOf(entry)), out)
        val text = out.toByteArray().decodeToString()
        assertTrue(text.startsWith("\uFEFFДата;"))
        assertEquals(2, text.lines().count { it.isNotBlank() })
        assertTrue(text.contains(";Расход;12345;0;\"'=1+1\";"))
        assertTrue(text.contains("\"'  @опасно\""))
        assertTrue(text.contains("\"' +2; \"\"A\"\"  -3\";Да;Да;"))
    }
}
