package ru.balance.storage

import javax.crypto.KeyGenerator
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import ru.balance.domain.*

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34])
class ImportStorageTest {
    private val context=RuntimeEnvironment.getApplication()
    private val vault=Vault { KeyGenerator.getInstance("AES").generateKey() }
    private val x=BankData(Bank.LOKO,Product.AUTO,Source.SCREEN,mapOf(Field.AS_OF to "2025-02-10",Field.TOTAL to "12500"),tokens=mapOf("uid" to "a".repeat(64)))

    @Test fun encryptedUndoSurvivesReopeningAndRejectsLateEdits() = runBlocking {
        val local=Local(context,vault)
        val before=local.open("personal")
        val json=java.io.File("../examples/import/consumer-loan.json").readBytes()
        val plan=BalanceImport.read(json,before.book).preview(before.revision).result
        val after=local.save(before,plan.book)
        assertTrue(runCatching { local.save(before,plan.book) }.isFailure)
        local.close()
        val second=Local(context,vault)
        try {
            assertEquals(after,second.open("personal"))
            assertEquals(before,second.personalUndo(after))
            assertNull(second.personalUndo(after.copy(book=after.book.copy(incomePlan=100))))
            val late=second.save(after,plan.book.copy(incomePlan=200))
            assertNull(second.personalUndo(late))
            assertTrue(runCatching { second.save(after,before.book) }.isFailure)
            assertEquals(late,second.open("personal"))
        } finally { second.close() }
    }

    @Test fun backupScopesAndUnknownPayload() {
        val legacyDebt=Debt("Автокредит",0,0,-1,0,UNKNOWN_DATE,type=Product.AUTO.title,
            bank=Bank.LOKO.title,owner="Я",id="legacy")
        val legacy=Book(debts=listOf(legacyDebt),bankHistory=mapOf("legacy" to
            listOf(Observation(x,"00000000-0000-0000-0000-000000000001",0,1,null,true))))
        assertEquals(1250000L,legacy.checked().totalDebt)
        val b=BalanceImport.read(java.io.File("../examples/import/credit-card.json").readBytes(),legacy).preview(2).result.book
        val out=ByteArrayOutputStream()
        val pass=java.util.UUID.randomUUID().toString().toCharArray()
        Backup.encrypt("demo",b,pass,out)
        val bytes=out.toByteArray()
        assertEquals("BALA",String(bytes,0,4))
        assertEquals(b,Backup.decrypt("demo",pass,bytes.inputStream()))
        assertThrows(Exception::class.java) { Backup.decrypt("personal",pass,bytes.inputStream()) }
        val payload=Json.encodeToString(b)
        assertFalse(payload.contains("TEST09456",true))
        assertThrows(Exception::class.java) { Json.decodeFromString<Book>(payload.replaceFirst("\"bankHistory\":","\"rawOCR\":0,\"bankHistory\":")) }
    }

    @Test fun advisorAcrossTwoDevicesAndBackup() {
        val today=java.time.LocalDate.of(2026,1,1)
        val base=Book(accounts=listOf(Account("Счёт",200000,id="wallet")),members=listOf("Муж","Жена"))
        val book=BalanceImport.read(java.io.File("../examples/import/loan-v2.json").readBytes(),base).preview(1).result.book
        val debt=book.debts.single()
        val codec=Json { encodeDefaults=true }
        val a=book.scheduleContributions(today.plusDays(2),mapOf(debt.id to 30000L),2,today)
            .answer(debt,today,3,Reply.UNKNOWN)
        val payload=codec.encodeFamilyBook(a)
        val b=codec.decodeFamilyBook(payload).checked()
        assertEquals(a,b)
        val dir=java.io.File("build/fixtures").apply { mkdirs() }
        java.io.File(dir,"advisor.json").writeText(payload.toString())
        val payDay=today.plusDays(2)
        val paid=b.recordContribution(debt,"wallet",5000L,0,payDay,payDay,"Жена","unique",b.savedPlans.single().id)
        val received=codec.decodeFamilyBook(codec.encodeFamilyBook(paid)).checked()
        assertEquals(25000L,a.savedPlans.single().remaining(received)[debt.id])
        val out=ByteArrayOutputStream()
        val pass=java.util.UUID.randomUUID().toString().toCharArray()
        Backup.encrypt("demo",received,pass,out)
        assertEquals(received,Backup.decrypt("demo",pass,out.toByteArray().inputStream()))
    }

    @Test fun deleteLastProductKeepsTransactionsAndSurvivesSync() {
        val account=Account("Счёт",500000)
        val base=Book(accounts=listOf(account),members=listOf("Муж","Жена"))
        val file=java.io.File("../examples/import/credit-card.json")
        val saved=BalanceImport.read(file.readBytes(),base).preview(0).result.book
        val card=saved.debts.single()
        val paid=saved.post(Entry(Kind.PAYMENT,100000,account.id,"2025-02-01",debtId=card.id))
            .post(Entry(Kind.EXPENSE,2000,"","2025-02-02",debtId=card.id))
        val after=paid.removeDebt(card)
        assertTrue(after.debts.isEmpty() && after.imports.isEmpty() && after.bankHistory.isEmpty())
        assertEquals(0L,after.totalDebt)
        assertEquals(400000L,after.balance(account))
        assertEquals(2000L,after.entries.expenses())
        assertEquals(after,after.removeDebt(card))
        val codec=Json { encodeDefaults=true }
        val payload=codec.encodeFamilyBook(after)
        assertEquals(after,codec.decodeFamilyBook(payload))
        assertFalse(payload.toString().contains(card.name))
        val fileOut=java.io.File("build/fixtures/delete.json")
        fileOut.parentFile.mkdirs()
        fileOut.writeText(payload.toString())
        java.io.File(fileOut.parentFile,"before.json").writeText(codec.encodeFamilyBook(paid).toString())
        val pass=java.util.UUID.randomUUID().toString().toCharArray()
        val out=ByteArrayOutputStream()
        Backup.encrypt("demo",after,pass,out)
        assertEquals(after,Backup.decrypt("demo",pass,out.toByteArray().inputStream()))
    }

    @Test fun noSignalBeforeConsentOrAcrossLeases() {
        val s=Signals(context,vault)
        val key="cloud:a:device:one"
        s.receive("bank","one",1) { error("Disabled") }
        s.configure(key,mapOf("bank" to Bank.ALFA))
        s.receive("other","one",1) { error("Wrong source") }
        s.receive("bank","one",1) { "Код 12345" }
        repeat(2) { s.receive("bank","two",2) { "Покупка 123,45 ₽" } }
        assertEquals(12345L,s.view(key).items.single().amount)
        assertTrue(s.view("cloud:a:device:two").items.isEmpty())
        assertFalse(context.noBackupFilesDir.resolve("signals").readText().contains("Покупка"))
        s.forget(key)
        assertEquals(Inbox(),s.view(key))
    }
}
