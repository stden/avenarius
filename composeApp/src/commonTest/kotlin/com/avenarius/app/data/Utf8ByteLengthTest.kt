package com.avenarius.app.data

import kotlin.test.Test
import kotlin.test.assertEquals

class Utf8ByteLengthTest {
    @Test
    fun utf8ByteLengthCalculatesCorrectBytesForVariousCharacters() {
        // Empty string
        assertEquals(0L, "".utf8ByteLength())

        // ASCII (1 byte each)
        assertEquals(5L, "hello".utf8ByteLength())

        // Cyrillic / Greek / Latin extended (2 bytes each)
        assertEquals(12L, "привет".utf8ByteLength()) // 6 * 2 = 12

        // CJK / Devanagari / BMP 3-byte characters (3 bytes each)
        assertEquals(9L, "日本語".utf8ByteLength()) // 3 * 3 = 9

        // Emoji / Surrogate pairs (4 bytes each)
        assertEquals(8L, "👋🚀".utf8ByteLength()) // 2 emojis * 4 = 8

        // Mixed string
        assertEquals(1L + 2L + 3L + 4L, "aб日👋".utf8ByteLength())
    }
}
