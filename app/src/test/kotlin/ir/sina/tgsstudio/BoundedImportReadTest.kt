package ir.sina.tgsstudio

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.IOException

class BoundedImportReadTest {
    @Test
    fun readsInputWithinConfiguredLimitWithoutChangingBytes() {
        val source = ByteArray(4096) { (it % 251).toByte() }
        assertArrayEquals(source, readBoundedImportBytes(ByteArrayInputStream(source), 4096))
    }

    @Test
    fun rejectsInputThatExceedsConfiguredLimit() {
        val source = ByteArray(4097) { it.toByte() }
        assertThrows(IllegalArgumentException::class.java) {
            readBoundedImportBytes(ByteArrayInputStream(source), 4096)
        }
    }

    @Test
    fun handlesStreamsThatTemporarilyReturnZeroBytes() {
        val source = byteArrayOf(1, 2, 3, 4)
        val stream = object : ByteArrayInputStream(source) {
            private var first = true
            override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                if (first) { first = false; return 0 }
                return super.read(buffer, offset, length)
            }
        }
        assertArrayEquals(source, readBoundedImportBytes(stream, source.size))
    }
}
