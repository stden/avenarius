package com.avenarius.app.net

import com.avenarius.app.data.SheetTab
import com.avenarius.app.data.SpreadsheetSnapshot
import com.avenarius.app.model.OutAttach
import com.avenarius.app.model.TextSpan
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Unit coverage tests targeting uncovered branches in [MaxClient] (poll & sticker attachments),
 * [MaxPayloadParsers] (`toElements`, `defaultMaxHttpClient`), [DemoMaxApi], and [SpreadsheetSnapshot].
 */
class ProtocolAndSpreadsheetCoverageTest {
    private class RecordingTransport : PacketTransport {
        override val host: String = "api.oneme.ru"
        override val events = MutableSharedFlow<Pair<Int, JsonObject>>(extraBufferCapacity = 8)
        override val drops = MutableSharedFlow<Unit>(extraBufferCapacity = 4)
        override var isConnected: Boolean = true
        val requests = mutableListOf<Pair<Int, JsonObject>>()

        override suspend fun connect() = Unit

        override fun startPing(intervalMs: Long) = Unit

        override fun disconnect() {
            isConnected = false
        }

        override suspend fun request(
            opcode: Int,
            payload: JsonObject,
            timeoutMs: Long,
        ): JsonObject {
            requests += opcode to payload
            return buildJsonObject {
                putJsonObject("message") {
                    put("id", "9001")
                    put("cid", 1L)
                    put("sender", 10L)
                    put("text", "ok")
                    put("time", 1_700_000_000_000L)
                }
            }
        }

        override suspend fun requestRaw(
            opcode: Int,
            ver: Int,
            flag: Int,
            payload: ByteArray,
            timeoutMs: Long,
        ): JsonObject = buildJsonObject {}

        override suspend fun notify(
            opcode: Int,
            payload: JsonObject,
        ) = Unit
    }

    @Test
    fun maxClientSerializesPollStickerAndFormattedTextSpanElements() =
        runBlocking {
            val transport = RecordingTransport()
            val client = MaxClient(transport = transport)
            try {
                val spans =
                    listOf(
                        TextSpan(type = "STRONG", from = 0, length = 5),
                        TextSpan(type = "LINK", from = 6, length = 4, url = "https://example.org"),
                    )
                val elements = spans.toElements()
                assertEquals(2, elements.size)
                assertEquals(
                    "STRONG",
                    elements[0]
                        .jsonObject["type"]
                        ?.jsonPrimitive
                        ?.content,
                )
                assertEquals(
                    "https://example.org",
                    elements[1]
                        .jsonObject["attributes"]
                        ?.jsonObject
                        ?.get("url")
                        ?.jsonPrimitive
                        ?.content,
                )

                client.sendMessage(
                    chatId = 100L,
                    text = "Голосуем",
                    cid = 10L,
                    attaches = listOf(OutAttach.Poll(title = "Дата?", answers = listOf("Пн", "Вт"), settings = 3)),
                    spans = spans,
                )
                client.sendMessage(
                    chatId = 100L,
                    text = "",
                    cid = 11L,
                    attaches = listOf(OutAttach.Sticker(stickerId = 777L)),
                )

                assertEquals(2, transport.requests.size)
                val pollAttach =
                    transport.requests[0]
                        .second["message"]
                        ?.jsonObject
                        ?.get("attaches")
                        ?.jsonArray
                        ?.first()
                        ?.jsonObject
                assertEquals("POLL", pollAttach?.get("_type")?.jsonPrimitive?.content)
                assertEquals("Дата?", pollAttach?.get("title")?.jsonPrimitive?.content)
                assertEquals(2, pollAttach?.get("answers")?.jsonArray?.size)

                val stickerAttach =
                    transport.requests[1]
                        .second["message"]
                        ?.jsonObject
                        ?.get("attaches")
                        ?.jsonArray
                        ?.first()
                        ?.jsonObject
                assertEquals("STICKER", stickerAttach?.get("_type")?.jsonPrimitive?.content)
                assertEquals("777", stickerAttach?.get("stickerId")?.jsonPrimitive?.content)
            } finally {
                client.disconnect()
            }
        }

    @Test
    fun defaultMaxHttpClientCanBeConstructedAndClosed() {
        val http = defaultMaxHttpClient()
        assertNotNull(http)
        http.close()
    }

    @Test
    fun demoMaxApiCoversCallRefusalsAndProfileLookup() =
        runBlocking {
            val demo = DemoMaxApi()
            assertFailsWith<IllegalStateException> { demo.startCall(DemoFixtures.ALICE, isVideo = false) }
            assertFailsWith<IllegalStateException> { demo.acceptCall("c1", DemoFixtures.ALICE, isVideo = false) }
            assertFailsWith<IllegalStateException> { demo.closeOtherSessions() }

            val alice = demo.fetchUser(DemoFixtures.ALICE)
            assertNotNull(alice)
            assertTrue(alice.name.contains("Алиса"))

            val blockedPage = demo.getBlockedPage(0)
            assertTrue(blockedPage.users.isNotEmpty())
        }

    @Test
    fun spreadsheetContactExtractionRecognizesAdultRolesAndFallbackFioColumns() {
        val sheet =
            SheetTab(
                name = "Педагоги",
                rows =
                    listOf(
                        listOf("Роль", "Дополнительно", "Телефон", "Почта"),
                        listOf("Учитель математики", "Иванов Пётр Сергеевич", "+79991002030", "ivanov@school.test"),
                        listOf("Методист", "Петрова Анна Ивановна", "+79991002031", "petrova@school.test"),
                        listOf("Координатор", "Сидоров Олег Павлович", "+79991002032", ""),
                        listOf("Педагог-организатор", "Кузнецова Елена Викторовна", "+79991002033", ""),
                        listOf("Преподаватель", "Соколов Дмитрий Игоревич", "+79991002034", ""),
                        listOf("Наставник", "Волкова Ольга Николаевна", "+79991002035", ""),
                        listOf("Сопровождающий", "Морозов Алексей Андреевич", "+79991002036", ""),
                        listOf("Руководитель кружка", "Новикова Мария Олеговна", "+79991002037", ""),
                        listOf("Директор", "Орлов Виктор Иванович", "+79991002038", ""),
                        listOf("Завуч", "Лебедева Наталья Сергеевна", "+79991002039", ""),
                        listOf("Специалист", "Фёдоров Максим Петрович", "+79991002040", ""),
                        listOf("Тьютор", "Смирнова Дарья Алексеевна", "+79991002041", ""),
                    ),
            )
        val snapshot = SpreadsheetSnapshot(sourceUrl = "https://example.test/roles.csv", fetchedAt = 1L, sheets = listOf(sheet))
        val entries = snapshot.extractContacts()
        assertTrue(entries.size >= 10, "Expected entries for adult roles, got ${entries.size}")
        assertTrue(entries.any { it.phone.contains("9991002030") })
        assertTrue(entries.any { it.email == "ivanov@school.test" })
        assertTrue(
            snapshot
                .matchChatContext(
                    chatTitle = "Иванов Пётр",
                    messageTexts = listOf("учитель математики"),
                    peerPhone = "+79991002030",
                ).isNotEmpty(),
        )
    }
}
