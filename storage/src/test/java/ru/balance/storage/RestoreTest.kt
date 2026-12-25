package ru.balance.storage

import javax.crypto.KeyGenerator
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import ru.balance.domain.Book

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RestoreTest {
    @Test fun replacementAndRollbackRespectRevisionAndSpace() = runBlocking {
        val vault = Vault { KeyGenerator.getInstance("AES").generateKey() }
        val local = Local(RuntimeEnvironment.getApplication(), vault)
        try {
            val initial = local.open("demo")
            val replaced = local.restore(initial, Book())
            assertEquals(replaced, local.open("demo"))
            assertNull(local.previousBook("personal"))
            assertTrue(runCatching { local.restore(initial, Book()) }.exceptionOrNull() is IllegalStateException)
            assertEquals(replaced, local.open("demo"))
            val previous = checkNotNull(local.previousBook("demo"))
            assertEquals(initial.book, previous)
            val reverted = local.restore(replaced, previous)
            assertEquals(initial.book, local.open("demo").book)
            assertEquals(initial.revision + 2, reverted.revision)
            assertEquals(Book(), local.previousBook("demo"))
        } finally {
            local.close()
        }
    }
}
