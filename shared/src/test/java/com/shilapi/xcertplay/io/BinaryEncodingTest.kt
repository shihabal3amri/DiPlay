package com.shilapi.xcertplay.io

import java.io.Closeable
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Test

class BinaryEncodingTest {
    @Test fun readsBigAndLittleEndianIntegersAtOffset() {
        val data = byteArrayOf(0x00, 0x12, 0x34, 0x56, 0x78.toByte(), 0x9a.toByte(), 0xbc.toByte(), 0xde.toByte())
        assertEquals(0x1234, BinaryEncoding.readU16Be(data, 1))
        assertEquals(0x3412, BinaryEncoding.readU16Le(data, 1))
        assertEquals(0x12345678, BinaryEncoding.readU32Be(data, 1))
        assertEquals(0x78563412, BinaryEncoding.readU32Le(data, 1))
        assertEquals(0x9abc_de00L ushr 8, BinaryEncoding.readU32BeLong(byteArrayOf(0x00, 0x9a.toByte(), 0xbc.toByte(), 0xde.toByte()), 0))
        assertEquals(0xdead_beefL, BinaryEncoding.readU32BeLong(byteArrayOf(0xde.toByte(), 0xad.toByte(), 0xbe.toByte(), 0xef.toByte()), 0))
    }

    @Test fun formatsHexWithCaseSliceAndSeparator() {
        val data = byteArrayOf(0x00, 0x0f, 0xa5.toByte(), 0xff.toByte())
        assertEquals("000fa5ff", BinaryEncoding.toHex(data))
        assertEquals("0F,A5", BinaryEncoding.toHex(data, offset = 1, length = 2, uppercase = true, separator = ","))
        assertEquals("00 0f a5 ff", BinaryEncoding.toHex(data, separator = " "))
        assertEquals("", BinaryEncoding.toHex(data, offset = 2, length = 0))
        assertEquals("a5ff", BinaryEncoding.toHex(data, offset = 2, length = 10))
    }

    @Test fun safeCloseSwallowsExceptionsAndHandlesNull() {
        var closed = false
        BinaryEncoding.safeClose(null)
        BinaryEncoding.safeClose(Closeable {
            closed = true
            throw IOException("ignore")
        })
        assertEquals(true, closed)
    }
}
