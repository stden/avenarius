package com.avenarius.app.net

import kotlin.test.Test
import kotlin.test.assertEquals

class Sha256Test {
    private fun ByteArray.hex() = joinToString("") { ((it.toInt() and 0xff) + 0x100).toString(16).substring(1) }

    @Test
    fun sha256EmptyInputMatchesStandardHash() {
        val hash = sha256(ByteArray(0))
        assertEquals(32, hash.size)
        assertEquals("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855", hash.hex())
    }

    @Test
    fun sha256AbcMatchesStandardHash() {
        val hash = sha256("abc".encodeToByteArray())
        assertEquals(32, hash.size)
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", hash.hex())
    }

    @Test
    fun sha256BinaryDataMatchesKnownHash() {
        val input = byteArrayOf(0x01, 0x02, 0x03, 0x04, 0x05)
        val hash = sha256(input)
        assertEquals(32, hash.size)
        assertEquals("74f81fe167d99b4cb41d6d0ccda82278caee9f3e2f25d5e5a3936ff3dcec60d0", hash.hex())
    }
}
