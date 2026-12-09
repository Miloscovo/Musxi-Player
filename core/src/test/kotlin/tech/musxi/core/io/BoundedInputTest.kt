package tech.musxi.core.io

import java.io.ByteArrayInputStream
import java.io.IOException
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class BoundedInputTest {
    @Test fun acceptsInputExactlyAtLimitAcrossReads() {
        val bytes = ByteArray(1500) { it.toByte() }
        assertArrayEquals(bytes, BoundedInput.read(ByteArrayInputStream(bytes), bytes.size))
    }

    @Test fun rejectsOneExtraByteAfterAFullBuffer() {
        assertThrows(IOException::class.java) {
            BoundedInput.read(ByteArrayInputStream(ByteArray(1025)), 1024)
        }
    }
}
