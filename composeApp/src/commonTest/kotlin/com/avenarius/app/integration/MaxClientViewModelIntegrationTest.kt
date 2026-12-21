package com.avenarius.app.integration

import androidx.lifecycle.ViewModelStore
import com.avenarius.app.data.AppCache
import com.avenarius.app.data.InMemoryStorage
import com.avenarius.app.data.MessageCache
import com.avenarius.app.data.Prefs
import com.avenarius.app.net.MaxClient
import com.avenarius.app.net.PacketTransport
import com.avenarius.app.ui.AppViewModel
import com.avenarius.app.ui.FakeVoicePlayer
import com.avenarius.app.ui.Screen
import com.avenarius.app.ui.requestCode
import com.avenarius.app.ui.submitCode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds

/**
 * Integration tests wiring the real [MaxClient] protocol layer, real [AppViewModel],
 * and real [Prefs]/[AppCache]/[MessageCache] together over a scriptable [PacketTransport].
 */
@OptIn(ExperimentalCoroutinesApi::class)
class MaxClientViewModelIntegrationTest {
    private class ScriptedPacketTransport(
        override val host: String = "api.oneme.ru",
    ) : PacketTransport {
        override val events = MutableSharedFlow<Pair<Int, JsonObject>>(extraBufferCapacity = 64)
        override val drops = MutableSharedFlow<Unit>(extraBufferCapacity = 16)
        override var isConnected: Boolean = false

        val requests = mutableListOf<Pair<Int, JsonObject>>()
        var handler: suspend (Int, JsonObject) -> JsonObject = { _, _ -> buildJsonObject {} }

        override suspend fun connect() {
            isConnected = true
        }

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
            return handler(opcode, payload)
        }

        override suspend fun requestRaw(
            opcode: Int,
            ver: Int,
            flag: Int,
            payload: ByteArray,
            timeoutMs: Long,
        ): JsonObject {
            requests += opcode to buildJsonObject {}
            return handler(opcode, buildJsonObject {})
        }

        override suspend fun notify(
            opcode: Int,
            payload: JsonObject,
        ) = Unit
    }

    private lateinit var testDispatcher: kotlinx.coroutines.test.TestDispatcher
    private lateinit var transport: ScriptedPacketTransport
    private lateinit var client: MaxClient
    private lateinit var storage: InMemoryStorage
    private lateinit var prefs: Prefs

    @BeforeTest
    fun setUp() {
        testDispatcher = UnconfinedTestDispatcher()
        Dispatchers.setMain(testDispatcher)
        transport = ScriptedPacketTransport()
        client = MaxClient(transport = transport)
        storage = InMemoryStorage()
        prefs = Prefs(storage)
    }

    @AfterTest
    fun tearDown() {
        client.disconnect()
        Dispatchers.resetMain()
    }

    private fun buildVm(): Pair<AppViewModel, ViewModelStore> {
        val vm =
            AppViewModel(
                prefs = prefs,
                realClient = client,
                voiceSendRetryDelayMs = 0,
                voicePlayer = FakeVoicePlayer(),
                ioDispatcher = Dispatchers.Main.immediate,
                spreadsheetFetcher = null,
                groupCallsAvailable = false,
            )
        val store = ViewModelStore().apply { put("integration-vm", vm) }
        return vm to store
    }

    private fun syncPayload(
        myId: Long = 100L,
        peerId: Long = 200L,
        lastText: String = "Добро пожаловать",
        lastTime: Long = 1_700_000_001_000L,
    ): JsonObject =
        buildJsonObject {
            put("token", "live-session-token")
            putJsonObject("profile") {
                putJsonObject("contact") {
                    put("id", myId)
                    putJsonArray("names") {
                        addJsonObject {
                            put("firstName", "Интеграция")
                            put("lastName", "Тест")
                        }
                    }
                }
            }
            putJsonArray("chats") {
                addJsonObject {
                    put("id", myId xor peerId)
                    put("type", "DIALOG")
                    put("lastEventTime", lastTime)
                    putJsonObject("participants") {
                        put(myId.toString(), 0L)
                        put(peerId.toString(), 0L)
                    }
                    putJsonObject("lastMessage") {
                        put("id", "1001")
                        put("sender", peerId)
                        put("text", lastText)
                        put("time", lastTime)
                    }
                }
            }
            putJsonArray("contacts") {
                addJsonObject {
                    put("id", peerId)
                    putJsonArray("names") {
                        addJsonObject {
                            put("firstName", "Анна")
                            put("lastName", "Смирнова")
                        }
                    }
                }
            }
        }

    private suspend fun awaitUntil(
        description: String,
        timeoutMs: Long = 3_000L,
        condition: () -> Boolean,
    ) {
        withTimeout(timeoutMs) {
            while (!condition()) {
                delay(10.milliseconds)
            }
        }
        assertTrue(condition(), "Condition timed out: $description")
    }

    @Test
    fun authSyncAndCacheHydrationWorkAcrossProtocolAndViewModel() =
        runBlocking {
            val chatId = 100L xor 200L
            transport.handler = { op, _ ->
                when (op) {
                    6 -> {
                        buildJsonObject { put("callsSeed", 42L) }
                    }

                    17 -> {
                        buildJsonObject {
                            put("token", "tmp-auth-tok")
                            put("codeLength", 6)
                        }
                    }

                    18 -> {
                        buildJsonObject {
                            putJsonObject("tokenAttrs") {
                                putJsonObject("LOGIN") { put("token", "live-session-token") }
                            }
                        }
                    }

                    19 -> {
                        syncPayload()
                    }

                    else -> {
                        buildJsonObject {}
                    }
                }
            }

            val (vm, store) = buildVm()
            try {
                assertEquals(Screen.LOGIN, vm.state.value.screen)

                vm.requestCode("+79991112233")
                awaitUntil("moved to CODE screen") { vm.state.value.screen == Screen.CODE }
                assertEquals(6, vm.state.value.codeLength)

                vm.submitCode("123456")
                awaitUntil("synced to CHATS screen") {
                    vm.state.value.screen == Screen.CHATS &&
                        vm.state.value.chats
                            .isNotEmpty()
                }

                assertEquals("live-session-token", prefs.token)
                assertEquals(
                    100L,
                    vm.state.value.account
                        ?.userId,
                )
                assertEquals(
                    "Анна Смирнова",
                    vm.state.value.chats
                        .single()
                        .title,
                )
                assertEquals(
                    chatId,
                    vm.state.value.chats
                        .single()
                        .id,
                )

                val cached = AppCache(storage).loadSession(100L)
                assertNotNull(cached)
                assertEquals(100L, cached.userId)
                assertEquals(100L, cached.account?.userId)
                assertEquals(1, cached.chats.size)
                assertEquals("Анна Смирнова", cached.contacts[200L])
            } finally {
                store.clear()
            }
        }

    @Test
    fun messagingLifecycleAndRealtimeServerPushesStayConsistentWithMessageCache() =
        runBlocking {
            val chatId = 100L xor 200L
            prefs.token = "live-session-token"
            var nextServerMsgId = 2000L

            transport.handler = { op, payload ->
                when (op) {
                    6 -> {
                        buildJsonObject { put("callsSeed", 7L) }
                    }

                    19 -> {
                        syncPayload()
                    }

                    49 -> {
                        buildJsonObject {
                            putJsonArray("messages") {
                                addJsonObject {
                                    put("id", "1001")
                                    put("sender", 200L)
                                    put("text", "Добро пожаловать")
                                    put("time", 1_700_000_001_000L)
                                }
                            }
                        }
                    }

                    64 -> {
                        val msg = payload["message"]?.jsonObject
                        val cid = msg?.get("cid")?.jsonPrimitive?.longOrNull ?: 0L
                        val text =
                            msg
                                ?.get("text")
                                ?.jsonPrimitive
                                ?.content
                                .orEmpty()
                        val id = (++nextServerMsgId).toString()
                        buildJsonObject {
                            putJsonObject("message") {
                                put("id", id)
                                put("cid", cid)
                                put("sender", 100L)
                                put("text", text)
                                put("time", 1_700_000_002_000L)
                            }
                        }
                    }

                    else -> {
                        buildJsonObject {}
                    }
                }
            }

            val (vm, store) = buildVm()
            try {
                awaitUntil("initial sync complete") {
                    vm.state.value.screen == Screen.CHATS && vm.state.value.chats.size == 1
                }

                vm.openChat(
                    vm.state.value.chats
                        .single(),
                )
                awaitUntil("history loaded") {
                    vm.state.value.screen == Screen.CHAT &&
                        vm.state.value.messages
                            .any { it.id == "1001" }
                }

                // 1) Outgoing message through real MaxClient (opcode 64)
                vm.sendMessage("Привет из интеграционного теста")
                awaitUntil("sent message confirmed by server") {
                    vm.state.value.messages.any {
                        it.id == "2001" && it.text == "Привет из интеграционного теста"
                    }
                }
                val sent =
                    vm.state.value.messages
                        .first { it.id == "2001" }

                // 2) Edit our own message (opcode 67)
                vm.editMessage(sent, "Отредактированное сообщение")
                awaitUntil("edit request sent") {
                    transport.requests.any { it.first == 67 } &&
                        vm.state.value.messages
                            .any { it.id == "2001" && it.text == "Отредактированное сообщение" && it.edited }
                }

                // 3) Toggle reaction (opcode 178)
                val edited =
                    vm.state.value.messages
                        .first { it.id == "2001" }
                vm.toggleReaction(edited, "👍")
                awaitUntil("reaction request sent") {
                    transport.requests.any { it.first == 178 }
                }

                // 4) Incoming server push (opcode 128)
                transport.events.emit(
                    MaxClient.OP_NEW_MESSAGE to
                        buildJsonObject {
                            put("chatId", chatId)
                            putJsonObject("message") {
                                put("id", "3001")
                                put("sender", 200L)
                                put("text", "Ответ с сервера")
                                put("time", 1_700_000_003_000L)
                            }
                        },
                )
                awaitUntil("incoming push rendered") {
                    vm.state.value.messages
                        .any { it.id == "3001" && it.text == "Ответ с сервера" }
                }

                // 5) Server reaction push (opcode 155)
                transport.events.emit(
                    MaxClient.OP_REACTION_UPDATE to
                        buildJsonObject {
                            put("chatId", chatId)
                            put("messageId", 3001L)
                            putJsonArray("counters") {
                                addJsonObject {
                                    put("reaction", "🔥")
                                    put("count", 2)
                                }
                            }
                        },
                )
                awaitUntil("reaction push applied") {
                    vm.state.value.messages
                        .firstOrNull { it.id == "3001" }
                        ?.reactions
                        ?.any { it.emoji == "🔥" && it.count == 2 } == true
                }

                // 6) Server deletion push (opcode 142)
                transport.events.emit(
                    MaxClient.OP_NOTIF_MSG_DELETE to
                        buildJsonObject {
                            put("chatId", chatId)
                            putJsonArray("messageIds") { add(3001L) }
                        },
                )
                awaitUntil("deletion push removed message") {
                    vm.state.value.messages
                        .none { it.id == "3001" }
                }

                // Advance virtual clock so throttled MessageCache collector flushes latest state
                testDispatcher.scheduler.advanceTimeBy(2_000L)
                testDispatcher.scheduler.runCurrent()

                // MessageCache persists the confirmed history
                val cachedMsgs = MessageCache(storage).load(chatId)
                assertTrue(cachedMsgs.any { it.id == "1001" })
                assertTrue(cachedMsgs.any { it.id == "2001" })
                assertFalse(cachedMsgs.any { it.id == "3001" })
            } finally {
                store.clear()
            }
        }

    @Test
    fun connectionDropTriggersResyncThroughRealMaxClientAndUpdatesState() =
        runBlocking {
            prefs.token = "live-session-token"
            var syncCount = 0

            transport.handler = { op, _ ->
                when (op) {
                    6 -> {
                        buildJsonObject { put("callsSeed", 99L) }
                    }

                    19 -> {
                        syncCount++
                        if (syncCount == 1) {
                            syncPayload(lastText = "До разрыва", lastTime = 1_700_000_001_000L)
                        } else {
                            syncPayload(lastText = "После переподключения", lastTime = 1_700_000_005_000L)
                        }
                    }

                    else -> {
                        buildJsonObject {}
                    }
                }
            }

            val (vm, store) = buildVm()
            try {
                awaitUntil("first sync complete") {
                    vm.state.value.screen == Screen.CHATS &&
                        vm.state.value.chats
                            .singleOrNull()
                            ?.lastMessageText == "До разрыва"
                }

                transport.drops.emit(Unit)

                awaitUntil("resynced after drop") {
                    syncCount >= 2 &&
                        !vm.state.value.reconnecting &&
                        vm.state.value.chats
                            .singleOrNull()
                            ?.lastMessageText == "После переподключения"
                }
                assertTrue(transport.requests.count { it.first == 19 } >= 2)
            } finally {
                store.clear()
            }
        }
}
