package com.avenarius.app.net

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class MsgPackTest {
    private fun roundTrip(obj: JsonObject) {
        val decoded = MsgPack.decode(MsgPack.encode(obj))
        assertEquals(obj, decoded, "round-trip mismatch")
    }

    @Test
    fun roundTripsScalars() {
        roundTrip(
            buildJsonObject {
                put("nil", null as String?)
                put("t", true)
                put("f", false)
                put("zero", 0)
                put("small", 42)
                put("neg", -1)
                put("negfix", -30)
                put("u8", 200)
                put("u16", 50_000)
                put("u32", 3_000_000_000L)
                put("i16", -1000)
                put("i32", -100_000)
                put("i64", -5_000_000_000L)
                put("str", "привет 👋 mixed ascii")
                put("empty", "")
                put("dbl", 3.5)
            },
        )
    }

    @Test
    fun roundTripsNestedAndArrays() {
        roundTrip(
            buildJsonObject {
                putJsonObject("user") {
                    put("id", 293679916L)
                    put("name", "Алиса")
                }
                putJsonArray("nums") { repeat(20) { add(JsonPrimitive(it)) } } // forces array16 path
                putJsonArray("strs") {
                    add(JsonPrimitive("a"))
                    add(JsonPrimitive("b"))
                }
            },
        )
    }

    @Test
    fun roundTripsLargeMap() {
        // >15 entries forces map16 instead of fixmap.
        roundTrip(buildJsonObject { repeat(40) { put("k$it", it) } })
    }

    @Test
    fun decodesKnownBytes() {
        // fixmap{1} "id" -> 7 :  0x81 0xa2 'i' 'd' 0x07
        val bytes = byteArrayOf(0x81.toByte(), 0xA2.toByte(), 'i'.code.toByte(), 'd'.code.toByte(), 0x07)
        val obj = MsgPack.decode(bytes).jsonObject
        assertEquals(JsonPrimitive(7L), obj["id"])
    }

    @Test
    fun skipsExtTypesWithoutDesync() {
        // {"a": fixext1(type=5,data=0x09), "b": 1}
        // fixext1 = 0xd4, then type byte, then 1 data byte. Must be consumed so "b" parses.
        val bytes =
            byteArrayOf(
                0x82.toByte(), // fixmap size 2
                0xA1.toByte(),
                'a'.code.toByte(), // "a"
                0xD4.toByte(),
                0x05,
                0x09, // fixext1 type=5 data=9 -> JsonNull
                0xA1.toByte(),
                'b'.code.toByte(), // "b"
                0x01, // 1
            )
        val obj = MsgPack.decode(bytes).jsonObject
        assertEquals(JsonPrimitive(1L), obj["b"], "field after ext must still parse")
        assertTrue(obj.containsKey("a"))
    }

    @Test
    fun decodesAllExtTypesAndBinTypesAndFloat() {
        // Test Float (0xca) -> 1.0f (0x3f800000)
        val floatBytes = byteArrayOf(0xCA.toByte(), 0x3F, 0x80.toByte(), 0x00, 0x00)
        assertEquals(JsonPrimitive(1.0), MsgPack.decode(floatBytes))

        // Test Bin8 (0xc4), Bin16 (0xc5), Bin32 (0xc6)
        val bin8 = byteArrayOf(0xC4.toByte(), 0x03, 'A'.code.toByte(), 'B'.code.toByte(), 'C'.code.toByte())
        assertEquals(JsonPrimitive("ABC"), MsgPack.decode(bin8))

        val bin16 = byteArrayOf(0xC5.toByte(), 0x00, 0x02, 'X'.code.toByte(), 'Y'.code.toByte())
        assertEquals(JsonPrimitive("XY"), MsgPack.decode(bin16))

        val bin32 = byteArrayOf(0xC6.toByte(), 0x00, 0x00, 0x00, 0x01, 'Z'.code.toByte())
        assertEquals(JsonPrimitive("Z"), MsgPack.decode(bin32))

        // Test all ext types: fixext2 (0xd5), fixext4 (0xd6), fixext8 (0xd7), fixext16 (0xd8), ext8 (0xc7), ext16 (0xc8), ext32 (0xc9)
        val exts =
            listOf(
                byteArrayOf(0xD5.toByte(), 0x01, 0x00, 0x00), // fixext2 (type + 2 bytes)
                byteArrayOf(0xD6.toByte(), 0x01, 0, 0, 0, 0), // fixext4
                byteArrayOf(0xD7.toByte(), 0x01, 0, 0, 0, 0, 0, 0, 0, 0), // fixext8
                byteArrayOf(0xD8.toByte(), 0x01) + ByteArray(16), // fixext16
                byteArrayOf(0xC7.toByte(), 0x02, 0x01, 0x00, 0x00), // ext8 len 2
                byteArrayOf(0xC8.toByte(), 0x00, 0x01, 0x01, 0x00), // ext16 len 1
                byteArrayOf(0xC9.toByte(), 0x00, 0x00, 0x00, 0x01, 0x01, 0x00), // ext32 len 1
            )
        for (ext in exts) {
            assertEquals(kotlinx.serialization.json.JsonNull, MsgPack.decode(ext))
        }

        // Unknown byte falls back to JsonNull
        assertEquals(kotlinx.serialization.json.JsonNull, MsgPack.decode(byteArrayOf(0xC1.toByte())))
    }

    @Test
    fun decodesUint64OverflowingLongAsString() {
        // uint64 (0xcf) with 0xFFFFFFFFFFFFFFFF -> ULong max as String
        val bytes = byteArrayOf(0xCF.toByte(), -1, -1, -1, -1, -1, -1, -1, -1)
        val decoded = MsgPack.decode(bytes)
        assertEquals(JsonPrimitive("18446744073709551615"), decoded)
    }

    @Test
    fun roundTripsStr8Str16Str32AndIntSizes() {
        val s8 = "A".repeat(35) // >31 -> str8 (0xd9)
        val s16 = "B".repeat(300) // >255 -> str16 (0xda)
        val obj =
            buildJsonObject {
                put("s8", s8)
                put("s16", s16)
                put("neg8", -100) // int8 (0xd0)
                put("neg16", -3000) // int16 (0xd1)
                put("neg32", -100000) // int32 (0xd2)
            }
        roundTrip(obj)
    }
}
