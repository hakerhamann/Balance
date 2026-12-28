package ru.balance

import org.junit.Assert.*
import org.junit.Test

class UpdateProgressTest {
    @Test fun downloadWithAndWithoutSize() {
        assertNull(downloadStatus(1024,-1).percent)
        assertEquals(0,downloadStatus(0,120000000).percent)
        assertEquals(50,downloadStatus(60000000,120000000).percent)
        assertEquals(100,downloadStatus(120000000,120000000).percent)
    }
}
