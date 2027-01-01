package ru.balance.storage

import java.io.File
import java.time.LocalDate
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import ru.balance.domain.*

// Этот генератор также запускается в изолированной копии v1.5.1.
// Условный ключ воспроизводим только для синтетической тестовой базы.
@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34])
class UpgradeFixtureTest {
    @Test fun generate() = runBlocking {
        val ctx=RuntimeEnvironment.getApplication()
        val vault=Vault { SecretKeySpec(ByteArray(32) { it.toByte() },"AES") }
        val local=Local(ctx,vault)
        val out=File("build/upgrade").apply { mkdirs() }
        val codec=Json { encodeDefaults=true }
        val account=Account("Тест",500000,id="wallet")
        val b=Book(accounts=listOf(account),members=listOf("Муж","Жена"))
        val seed=BalanceImport.read(File("../examples/import/family-portfolio.json").readBytes(),b).preview(0).result.book
        val manual=Debt("Восьмой",75000,75000,1050,9000,"2027-01-12",owner="Муж",id="manual")
        val other=Account("Второй",80000,id="second")
        val archived=Debt("Архив",10000,0,1100,1000,"2025-01-15",owner="Жена",id="archived")
        val current=seed.copy(accounts=listOf(account,other)).withDebt(archived,"2024-01-01",LocalDate.of(2025,2,1))
            .withPlan(Planned("Связь",Kind.EXPENSE,2000,account.id,"Дом","2025-02-01",id="series"))
            .post(Entry(Kind.TRANSFER,3000,account.id,"2025-02-01",toId=other.id,member="Жена",id="transfer"))
            .post(Entry(Kind.EXPENSE,1200,other.id,"2025-02-01",member="Муж",id="expense"))
            .post(Entry(Kind.REFUND,150,other.id,"2025-02-02",member="Муж",id="refund"))
            .withDebt(manual,"2025-02-01",LocalDate.of(2025,2,1))
            .post(Entry(Kind.PAYMENT,5000,account.id,"2025-02-02",debtId=manual.id,id="early|test"))
            .post(Entry(Kind.EXPENSE,1,account.id,"2025-02-02",id="cancel")).cancel("cancel")
        check(current.debts.size==9)
        val result=current
        File(out,"totals").writeText(listOf(result.cash,result.totalDebt,
            result.overview(java.time.YearMonth.of(2025,2)).expenses).joinToString())
        val bytes=codec.encodeToString(result).toByteArray()
        val space="cloud:synthetic"
        local.db.journal().commit(vault.pack(space,1,bytes).single(),Pending("test",space,0,vault.seal(bytes,"$space:1")))
        local.close()
        ctx.getDatabasePath("balance.db").copyTo(File(out,"old.db"),overwrite=true)
        File(out,"old.bala").outputStream().use { Backup.encrypt("demo",result,"synthetic-test-only".toCharArray(),it) }
        File(out,"expected.sha256").writeBytes(java.security.MessageDigest.getInstance("SHA-256").digest(bytes))
        Unit
    }
}
