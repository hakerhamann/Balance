package ru.balance.domain

import java.io.File
import java.time.LocalDate
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class BalanceImportTest {
    private val book = Book(members=listOf("Муж","Жена"))
    private val examples = File("../examples/import")
    private val day = LocalDate.parse("2025-01-31")
    private fun text(name: String) = examples.resolve("$name.json").readText()
    private fun read(name: String, base: Book=book) = BalanceImport.read(text(name).toByteArray(),base)
    private fun import(name: String) = read(name).preview(0).result.book
    private fun Book.events() = calendar(day,day.plusMonths(3),day)

    @Test fun allPublishedFilesRoundTripAndReplay() {
        val files=examples.listFiles()!!.filter { it.extension=="json" }
        assertTrue(files.size>=10)
        files.forEach { f ->
            val saved=import(f.nameWithoutExtension)
            val reopened=Json.decodeFromString<Book>(Json.encodeToString(saved)).checked()
            assertEquals(f.name,saved,reopened)
            assertEquals(saved,read(f.nameWithoutExtension,reopened).preview(1).result.book)
            assertEquals(saved.debts.size,saved.bankHistory.size)
        }
    }

    @Test fun initialSnapshotAndPaymentForecast() {
        val saved=import("consumer-loan")
        assertEquals(63000000L,saved.totalDebt)
        assertEquals(100000000L,saved.debts.single().initial)
        assertTrue(saved.entries.isEmpty())
        assertEquals(0L,saved.cash)
        assertEquals(630000L,saved.forecast(saved.debts.single(),day).first().interest)
        assertEquals(2200000L,saved.events().first().amount)
        assertEquals(-2200000L,saved.dailyForecast(day,day.plusDays(15)).last().balance)
        assertEquals(0L,book.totalDebt)
    }

    @Test fun mixedPortfolioCountsOnlyNewFacts() {
        val saved=import("family-portfolio")
        assertEquals(7,saved.debts.size)
        assertEquals(12550L,saved.entries.single().amount)
        assertEquals(0L,saved.entries.income())
        assertEquals(12550L,saved.entries.expenses())
        assertEquals(63000000L+3000000L+1105000L+400000L+410000L+300000L+255000000L+12550L,saved.totalDebt)
        val reversed=saved.cancel(saved.entries.single().id)
        assertEquals(saved.totalDebt-12550L,reversed.totalDebt)
        assertEquals(reversed,read("family-portfolio",reversed).preview(1).result.book)
    }

    @Test fun entriesAfterReconciliationOnTheSameDay() {
        val saved=import("credit-card-multiple-grace")
        val card=saved.debts.single()
        val entry=Entry(Kind.EXPENSE,2000,"",day.toString(),debtId=card.id)
        val posted=saved.post(entry)
        assertEquals(402000L,posted.totalDebt)
        assertEquals(1898000L,posted.availableCredit(card))
        assertEquals(posted,posted.post(entry))
        assertEquals(saved.totalDebt,posted.cancel(entry.id).totalDebt)
    }

    @Test fun earlyPaymentAndCancellationKeepTheSourceSchedule() {
        val account=Account("Счёт",5000000L)
        val saved=import("loan-with-schedule").copy(accounts=listOf(account))
        val debt=saved.debts.single()
        val entry=Entry(Kind.PAYMENT,1000000,account.id,"2025-02-01",debtId=debt.id,id="early|test")
        val posted=saved.post(entry)
        assertEquals(62000000L,posted.totalDebt)
        assertEquals(4000000L,posted.cash)
        assertEquals(620000L,posted.forecast(debt,day.plusDays(1)).first().interest)
        assertEquals(2,posted.points(debt.id).size)
        val restored=posted.cancel(entry.id)
        assertEquals(saved.totalDebt,restored.totalDebt)
        assertEquals(saved.events(),restored.events())
    }

    @Test fun serverFixture() {
        val codec=Json { encodeDefaults=true }
        val payload=codec.encodeToString(import("family-portfolio"))
        val file=File("build/fixtures/family-import.json")
        file.parentFile.mkdirs()
        file.writeText(payload)
        assertEquals(7,codec.decodeFromString<Book>(payload).checked().debts.size)
    }

    @Test fun schedulesGraceAndRates() {
        assertEquals(listOf(2020000L,1020100L),import("auto-loan").events().map { it.amount })
        assertEquals("2025-03-17",import("loan-with-deferral").events().first().date.toString())
        val partial=import("loan-with-schedule")
        assertEquals(3,partial.events().size)
        assertTrue(partial.imports.single().estimated("2025-03-15"))
        val card=import("credit-card")
        assertEquals(1105000L,card.totalDebt)
        assertEquals(50000L,card.events().single().amount)
        assertEquals(900000L,card.graceStatus(card.debts.single(),day)!!.required)
        val alfa=import("credit-card-multiple-grace")
        assertEquals(listOf(120000L,280000L),alfa.graceLines(alfa.debts.single(),day).map { it.required })
        assertEquals(1900000L,alfa.availableCredit(alfa.debts.single()))
        assertFalse(alfa.rateKnown(alfa.debts.single()))
        val home=import("mortgage")
        assertEquals(850,home.effective(home.debts.single(),day).rate)
        assertEquals(825,home.effective(home.debts.single(),day.plusMonths(2)).rate)
        val ozon=import("multiple-products")
        assertEquals(100000L,ozon.cardBalance(ozon.debts.first()).cash)
    }

    @Test fun mergeStaleAndManualChoices() {
        val saved=import("consumer-loan")
        val after=read("product-update",saved).preview(1).result.book
        assertEquals(62000000L,after.totalDebt)
        assertEquals(1175,after.debts.single().rate)
        assertEquals(2200000L,after.debts.single().payment)
        val stale=text("product-update").replace("sample-product-update","stale").replace("2025-01-31","2024-12-01")
        assertEquals(after,BalanceImport.read(stale.toByteArray(),after).preview(2).result.book)
        val manual=book.copy(debts=listOf(saved.debts.single().copy(id="manual",name="Вручную")))
        val request=read("consumer-loan",manual)
        assertThrows(ImportConflict::class.java) { request.preview(1) }
        assertEquals(manual,request.preview(1,mapOf("husband-consumer" to "skip")).result.book)
        val linked=request.preview(1,mapOf("husband-consumer" to "manual")).result.book
        assertEquals("Вручную",linked.debts.single().name)
        assertEquals(2,request.preview(1,mapOf("husband-consumer" to "new")).result.book.debts.size)
    }

    @Test fun rejectBrokenDataWithoutPartialCommit() {
        val file=text("family-portfolio")
        for (invalid in listOf("{",file.replace("\"version\": 1","\"version\": 3"),
            file.replace("\"version\": 1","\"version\": 1, \"version\": 1"),
            file.replace("2025-01-31","2025-02-30"),file.replace("12550","\"12550\""),
            file.replace("12550","9223372036854775808"),file.replace("12550","1.5"),
            file.replace("1105000","999"),file.replace("purchase\"","past\""),
            file.replace("EXPENSE","WITHDRAWAL"),file.replace("currency","server"))) {
            assertNotEquals(file,invalid)
            assertThrows(ImportConflict::class.java) { BalanceImport.read(invalid.toByteArray(),book).preview(0) }
            assertTrue(book.debts.isEmpty() && book.entries.isEmpty())
        }
    }
}
