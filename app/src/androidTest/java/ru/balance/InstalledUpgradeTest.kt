package ru.balance

import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import ru.balance.domain.*

/** Запускается только по явной команде на отдельном эмуляторе DEV. */
class InstalledUpgradeTest {
    @Test fun installedBook() {
        val app=InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as BalanceApp
        val mode=InstrumentationRegistry.getArguments().getString("upgrade")
        assumeTrue(mode!=null && app.packageName=="ru.balance.dev")
        val version=app.packageManager.getPackageInfo(app.packageName,0).versionCode
        val proof=app.getSharedPreferences("syntheticUpgrade",0)
        runBlocking {
            val doc=app.local.open("personal")
            val debt=Debt("Стенд",100000,100000,1000,9000,"2028-01-11",id="loan")
            val b=Book().copy(accounts=listOf(Account("Счёт",200000,id="account")),debts=listOf(debt))
                .post(Entry(Kind.PAYMENT,10001,"account","2025-01-01",debtId="loan",id="early|seed"))
                .post(Entry(Kind.EXPENSE,1,"account","2025-01-02",id="cancel")).cancel("cancel")
            if(mode=="seed") {
                assertTrue(version in 22..23)
                assertEquals(1L,doc.revision)
                assertEquals(Book(),doc.book)
                val saved=app.local.save(doc,b)
                assertTrue(proof.edit().putLong("rev",saved.revision).commit())
            } else {
                assertEquals("check",mode)
                assertEquals(24,version)
                assertEquals(proof.getLong("rev",-1),doc.revision)
                assertEquals(b,doc.book)
                assertEquals(89999L,doc.book.totalDebt)
                assertTrue(doc.book.entries.single { it.id=="cancel" }.cancelled)
                assertEquals(doc,app.local.open("personal"))
            }
        }
    }
}
