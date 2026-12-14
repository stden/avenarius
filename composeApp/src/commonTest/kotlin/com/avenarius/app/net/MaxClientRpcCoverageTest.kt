package com.avenarius.app.net

import com.avenarius.app.model.Account
import com.avenarius.app.model.BotButton
import com.avenarius.app.model.CallSetup
import com.avenarius.app.model.Chat
import com.avenarius.app.model.ChatFolder
import com.avenarius.app.model.IncomingCall
import com.avenarius.app.model.MaxLink
import com.avenarius.app.model.MediaContent
import com.avenarius.app.model.Message
import com.avenarius.app.model.OutAttach
import com.avenarius.app.model.Poll
import com.avenarius.app.model.PollAnswer
import com.avenarius.app.model.TextSpan
import com.avenarius.app.model.UserInfo
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private class RpcFakeTransport : PacketTransport {
    override val host: String = "api.oneme.ru"
    override val events = MutableSharedFlow<Pair<Int, JsonObject>>(extraBufferCapacity = 16)
    override val drops = MutableSharedFlow<Unit>(extraBufferCapacity = 4)
    override var isConnected: Boolean = true
    val requests = mutableListOf<Pair<Int, JsonObject>>()
    val notifications = mutableListOf<Pair<Int, JsonObject>>()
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
    ): JsonObject = buildJsonObject {}

    override suspend fun notify(
        opcode: Int,
        payload: JsonObject,
    ) {
        notifications += opcode to payload
    }
}

class MaxClientRpcCoverageTest {
    @Test
    fun sessionsCloseOtherSessionsAndUpdatePrivacy(): Unit =
        runTest {
            val transport = RpcFakeTransport()
            val client = MaxClient(transport = transport)

            transport.handler = { op, _ ->
                when (op) {
                    96 -> {
                        buildJsonObject {
                            putJsonArray("sessions") {
                                addJsonObject {
                                    put("client", "Avenarius")
                                    put("info", "Linux")
                                    put("location", "Москва")
                                    put("time", 12345L)
                                    put("current", true)
                                }
                                add(JsonPrimitive("ignored-non-object"))
                                addJsonObject {
                                    put("client", "MAX iOS")
                                    put("current", false)
                                }
                            }
                        }
                    }

                    97 -> {
                        buildJsonObject { put("token", "new-session-tok") }
                    }

                    else -> {
                        buildJsonObject {}
                    }
                }
            }

            val sessions = client.getSessions()
            assertEquals(2, sessions.size)
            assertTrue(sessions[0].current)
            assertEquals("Avenarius", sessions[0].client)
            assertEquals(12345L, sessions[0].time)
            assertFalse(sessions[1].current)

            assertEquals("new-session-tok", client.closeOtherSessions())

            // Lost reply during closeOtherSessions returns null instead of throwing
            transport.handler = { _, _ -> throw RuntimeException("connection dropped") }
            assertNull(client.closeOtherSessions())

            // Disconnected closeOtherSessions throws
            transport.isConnected = false
            assertFailsWith<IllegalStateException> { client.closeOtherSessions() }
            transport.isConnected = true

            // Server error on closeOtherSessions throws
            transport.handler = { _, _ ->
                buildJsonObject {
                    put("error", "fail")
                    put("localizedMessage", "Ошибка")
                }
            }
            assertFailsWith<IllegalStateException> { client.closeOtherSessions() }

            // Blank token returns null
            transport.handler = { _, _ -> buildJsonObject { put("token", "") } }
            assertNull(client.closeOtherSessions())
        }

    @Test
    fun fetchChatMediaPinMessageEditChatAndRevokeLink(): Unit =
        runTest {
            val transport = RpcFakeTransport()
            val client = MaxClient(transport = transport)

            // Non-numeric anchor short-circuits
            assertEquals(emptyList(), client.fetchChatMedia(10L, listOf("PHOTO"), "not-a-number", 20, true))

            transport.handler = { op, req ->
                when (op) {
                    51 -> {
                        assertEquals(10L, req["chatId"]?.jsonPrimitive?.long)
                        assertEquals(555L, req["messageId"]?.jsonPrimitive?.long)
                        assertEquals(1L, req["forward"]?.jsonPrimitive?.long)
                        buildJsonObject {
                            putJsonArray("messages") {
                                addJsonObject {
                                    put("id", "555")
                                    put("sender", 7L)
                                    put("text", "photo")
                                    put("time", 1000L)
                                }
                            }
                        }
                    }

                    55 -> {
                        buildJsonObject {
                            putJsonObject("chat") {
                                put("id", 10L)
                                put("type", "CHAT")
                                put("title", "Updated")
                                put("link", "https://max.ru/join/fresh")
                            }
                        }
                    }

                    else -> {
                        buildJsonObject {}
                    }
                }
            }

            val media = client.fetchChatMedia(10L, listOf("PHOTO", "VIDEO"), "555", 30, withAnchor = true)
            assertEquals(1, media.size)
            assertEquals("555", media[0].id)

            // withAnchor = false
            transport.handler = { _, req ->
                assertEquals(0L, req["forward"]?.jsonPrimitive?.long)
                buildJsonObject { putJsonArray("messages") {} }
            }
            assertEquals(emptyList(), client.fetchChatMedia(10L, listOf("FILE"), "555", 10, withAnchor = false))

            // pinMessage (pin + notify, and unpin)
            transport.handler = { _, _ ->
                buildJsonObject {
                    putJsonObject("chat") {
                        put("id", 10L)
                        put("type", "CHAT")
                        put("title", "PinnedGroup")
                    }
                }
            }
            val pinned = client.pinMessage(10L, "999", notify = true)
            assertEquals("PinnedGroup", pinned?.title)
            val pinReq = transport.requests.last().second
            assertEquals(999L, pinReq["pinMessageId"]?.jsonPrimitive?.long)
            assertEquals("true", pinReq["notifyPin"]?.jsonPrimitive?.content)

            val unpinned = client.pinMessage(10L, null, notify = false)
            assertNotNull(unpinned)
            assertEquals(
                0L,
                transport.requests
                    .last()
                    .second["pinMessageId"]
                    ?.jsonPrimitive
                    ?.long,
            )

            // editChat and revokeChatLink
            val edited =
                client.editChat(
                    chatId = 10L,
                    title = "Новое",
                    description = "Описание",
                    photoToken = "ptok",
                    options = mapOf("ALL_CAN_PIN_MESSAGE" to true),
                )
            assertNotNull(edited)
            val editReq = transport.requests.last().second
            assertEquals("Новое", editReq["theme"]?.jsonPrimitive?.content)
            assertEquals("Описание", editReq["description"]?.jsonPrimitive?.content)
            assertEquals("ptok", editReq["photoToken"]?.jsonPrimitive?.content)
            assertEquals(
                "true",
                editReq["options"]
                    ?.jsonObject
                    ?.get("ALL_CAN_PIN_MESSAGE")
                    ?.jsonPrimitive
                    ?.content,
            )

            val revoked = client.revokeChatLink(10L)
            assertNotNull(revoked)
            assertEquals(
                "true",
                transport.requests
                    .last()
                    .second["revokePrivateLink"]
                    ?.jsonPrimitive
                    ?.content,
            )

            // Error branch in chatUpdate
            transport.handler = { _, _ ->
                buildJsonObject {
                    put("error", "denied")
                    put("localizedMessage", "Нет прав")
                }
            }
            assertFailsWith<IllegalStateException> { client.revokeChatLink(10L) }
        }

    @Test
    fun botButtonVotePollReactionsUnreadClearBlockedAndSearch(): Unit =
        runTest {
            val transport = RpcFakeTransport()
            val client = MaxClient(transport = transport)

            // pressBotButton: null callbackId no-op, valid callback, error response
            client.pressBotButton(BotButton(text = "NoCb", type = "LINK", url = "https://x"))
            assertTrue(transport.requests.isEmpty())

            client.pressBotButton(BotButton(text = "Go", type = "CALLBACK", callbackId = "cb-1", payload = "p-1"))
            assertEquals(118, transport.requests.last().first)
            assertEquals(
                "cb-1",
                transport.requests
                    .last()
                    .second["callbackId"]
                    ?.jsonPrimitive
                    ?.content,
            )

            transport.handler = { _, _ -> buildJsonObject { put("error", "bot.err") } }
            assertFailsWith<IllegalStateException> {
                client.pressBotButton(BotButton(text = "Fail", type = "CALLBACK", callbackId = "cb-2"))
            }

            // votePoll: non-numeric mid returns null, valid vote returns updated poll, error throws
            val poll =
                Poll(
                    pollId = 42L,
                    title = "Цвет?",
                    settings = 0,
                    answers = listOf(PollAnswer(1, "Синий"), PollAnswer(2, "Зелёный")),
                )
            assertNull(client.votePoll(10L, "bad-id", poll, listOf(1)))

            transport.handler = { _, req ->
                assertEquals(304, transport.requests.last().first)
                assertEquals(42L, req["pollId"]?.jsonPrimitive?.long)
                buildJsonObject {
                    putJsonObject("state") {
                        put("total", 3)
                        putJsonArray("result") {
                            addJsonObject {
                                put("answerId", 1)
                                put("voteCount", 3)
                                put("options", 1)
                            }
                        }
                    }
                }
            }
            val voted = client.votePoll(10L, "1001", poll, listOf(1))
            assertNotNull(voted)
            assertEquals(setOf(1), voted.myAnswerIds())
            assertEquals(3, voted.answers.first { it.id == 1 }.votes)

            transport.handler = { _, _ -> buildJsonObject { put("error", "poll.closed") } }
            assertFailsWith<IllegalStateException> { client.votePoll(10L, "1001", poll, listOf(1)) }

            // getReactionUsers: non-numeric mid, valid list, error
            assertEquals(emptyList(), client.getReactionUsers(10L, "bad"))
            transport.handler = { _, _ ->
                buildJsonObject {
                    putJsonArray("reactions") {
                        addJsonObject {
                            put("userId", 5L)
                            putJsonObject("reaction") {
                                put("reactionType", "EMOJI")
                                put("id", "👍")
                            }
                        }
                        addJsonObject { put("reaction", "ignored-no-user") }
                    }
                }
            }
            val reactors = client.getReactionUsers(10L, "1001")
            assertEquals(listOf(5L to "👍"), reactors)

            transport.handler = { _, _ -> buildJsonObject { put("error", "err") } }
            assertFailsWith<IllegalStateException> { client.getReactionUsers(10L, "1001") }

            // markUnread, clearHistory, setBlocked (block + unblock)
            transport.handler = { _, _ -> buildJsonObject {} }
            client.markUnread(10L, 9999L)
            assertEquals(
                "SET_AS_UNREAD",
                transport.requests
                    .last()
                    .second["type"]
                    ?.jsonPrimitive
                    ?.content,
            )

            client.clearHistory(10L, 9999L)
            assertEquals(54, transport.requests.last().first)

            client.setBlocked(77L, blocked = true)
            assertEquals(
                "BLOCK",
                transport.requests
                    .last()
                    .second["action"]
                    ?.jsonPrimitive
                    ?.content,
            )
            client.setBlocked(77L, blocked = false)
            assertEquals(
                "UNBLOCK",
                transport.requests
                    .last()
                    .second["action"]
                    ?.jsonPrimitive
                    ?.content,
            )

            // searchMessages (single chat & global) + error
            transport.handler = { _, _ ->
                buildJsonObject {
                    putJsonArray("result") {
                        addJsonObject {
                            put("chatId", 10L)
                            putJsonObject("message") {
                                put("id", "88")
                                put("sender", 2L)
                                put("text", "нашлось")
                                put("time", 5000L)
                            }
                        }
                    }
                }
            }
            val inChat = client.searchMessages(10L, "нашлось")
            assertEquals(73, transport.requests.last().first)
            assertEquals(1, inChat.size)

            val global = client.searchMessages(null, "нашлось")
            assertEquals(68, transport.requests.last().first)
            assertEquals(1, global.size)

            transport.handler = { _, _ -> buildJsonObject { put("error", "search.fail") } }
            assertFailsWith<IllegalStateException> { client.searchMessages(10L, "q") }
        }

    @Test
    fun stickersFoldersAndBlockedPages(): Unit =
        runTest {
            val transport = RpcFakeTransport()
            val client = MaxClient(transport = transport)

            // getStickerShelf empty sets
            transport.handler = { _, _ ->
                buildJsonObject {
                    putJsonArray("sections") {
                        addJsonObject {
                            put("type", "RECENTS")
                            putJsonArray("stickers") { add(101L) }
                        }
                    }
                }
            }
            val emptyShelf = client.getStickerShelf()
            assertTrue(emptyShelf.sets.isEmpty())
            assertEquals(listOf(101L), emptyShelf.recent)

            // getStickerShelf with sets + getStickers
            transport.handler = { op, req ->
                when (op) {
                    27 -> {
                        buildJsonObject {
                            putJsonArray("sections") {
                                addJsonObject {
                                    put("type", "STICKER_SETS")
                                    putJsonArray("stickerSets") { add(7L) }
                                }
                                addJsonObject {
                                    put("type", "RECENTS")
                                    putJsonArray("stickers") { add(101L) }
                                }
                            }
                        }
                    }

                    28 -> {
                        if (req["type"]?.jsonPrimitive?.content == "STICKER_SET") {
                            buildJsonObject {
                                putJsonArray("stickerSets") {
                                    addJsonObject {
                                        put("id", 7L)
                                        put("name", "Коты")
                                        putJsonArray("stickers") {
                                            add(101L)
                                            add(102L)
                                        }
                                    }
                                }
                            }
                        } else {
                            buildJsonObject {
                                putJsonArray("stickers") {
                                    addJsonObject {
                                        put("id", 101L)
                                        put("url", "https://cdn/101.webp")
                                        put("width", 512)
                                        put("height", 512)
                                    }
                                }
                            }
                        }
                    }

                    else -> {
                        buildJsonObject {}
                    }
                }
            }
            val shelf = client.getStickerShelf()
            assertEquals(1, shelf.sets.size)
            assertEquals("Коты", shelf.sets[0].name)
            val stickers = client.getStickers(listOf(101L))
            assertEquals(1, stickers.size)
            assertEquals("https://cdn/101.webp", stickers[0].url)

            // saveFolder, reorderFolders, deleteFolder
            val folder =
                ChatFolder(
                    id = "f-1",
                    title = "Работа",
                    include = listOf(10L, 20L),
                    favorites = listOf(10L),
                    filters = JsonArray(listOf(JsonPrimitive(2))),
                    options = JsonArray(emptyList()),
                )
            transport.handler = { _, _ -> buildJsonObject {} }
            client.saveFolder(folder)
            assertEquals(274, transport.requests.last().first)
            assertEquals(
                "Работа",
                transport.requests
                    .last()
                    .second["title"]
                    ?.jsonPrimitive
                    ?.content,
            )

            transport.handler = { _, _ -> buildJsonObject { put("error", "folder.validation.title.too-long") } }
            val err = assertFailsWith<IllegalStateException> { client.saveFolder(folder) }
            assertEquals("Слишком длинное название папки", err.message)

            transport.handler = { _, _ -> buildJsonObject {} }
            client.reorderFolders(listOf(ChatFolder.ALL_ID, "f-1"))
            assertEquals(275, transport.requests.last().first)
            assertEquals(
                2,
                transport.requests
                    .last()
                    .second["foldersOrder"]
                    ?.jsonArray
                    ?.size,
            )

            client.deleteFolder("f-1")
            assertEquals(276, transport.requests.last().first)

            // getBlockedPage (from = 0 and from > 0)
            transport.handler = { _, req ->
                assertEquals("BLOCKED", req["status"]?.jsonPrimitive?.content)
                buildJsonObject {
                    putJsonArray("contacts") {
                        addJsonObject {
                            put("id", 301L)
                            putJsonArray("names") {
                                addJsonObject {
                                    put("firstName", "Спам")
                                    put("lastName", "Бот")
                                }
                            }
                        }
                    }
                }
            }
            val page0 = client.getBlockedPage(0)
            assertNull(transport.requests.last().second["from"])
            assertEquals(1, page0.users.size)
            assertTrue(page0.users[0].blocked)

            val page40 = client.getBlockedPage(40)
            assertEquals(
                40L,
                transport.requests
                    .last()
                    .second["from"]
                    ?.jsonPrimitive
                    ?.long,
            )
            assertEquals(1, page40.received)
        }

    @Test
    fun demoMaxApiCreateChannelAndReactionBranches(): Unit =
        runTest {
            val api = DemoMaxApi()
            val chanId = api.createChannel("Новости демо", photoToken = null)
            val sync = api.sync("demo")
            val chat = sync.chats.firstOrNull { it.id == chanId }
            assertNotNull(chat)
            assertTrue(chat.isChannel)
            assertEquals("Новости демо", chat.title)

            val firstChat = sync.chats.first()
            val history = api.fetchHistory(firstChat.id, Long.MAX_VALUE, 10)
            val msgId = history.first().id!!
            api.setReaction(firstChat.id, msgId, "🔥")
            api.setReaction(firstChat.id, msgId, "👍")
            api.setReaction(firstChat.id, msgId, null)
            val after = api.fetchHistory(firstChat.id, Long.MAX_VALUE, 10).first { it.id == msgId }
            assertTrue(after.reactions.none { it.mine })
        }

    @Test
    fun maxApiDefaultMethodsAndFolderHelpers(): Unit =
        runTest {
            val stub =
                object : MaxApi {
                    override val incoming: SharedFlow<Message> = MutableSharedFlow()
                    override val readMarks: SharedFlow<ReadMark> = MutableSharedFlow()
                    override val presence: SharedFlow<Presence> = MutableSharedFlow()
                    override val reactionUpdates: SharedFlow<ReactionUpdate> = MutableSharedFlow()
                    override val chatUpdates: SharedFlow<Chat> = MutableSharedFlow()
                    override val deletions: SharedFlow<MessageDeletion> = MutableSharedFlow()
                    override val incomingCalls: SharedFlow<IncomingCall> = MutableSharedFlow()
                    override val drops: SharedFlow<Unit> = MutableSharedFlow()
                    override val isConnected: Boolean = false

                    override suspend fun connect(
                        deviceId: String,
                        mtInstance: String,
                    ) = Unit

                    override fun disconnect() = Unit

                    override suspend fun startCall(
                        peerId: Long,
                        isVideo: Boolean,
                    ): CallSetup = error("unused")

                    override suspend fun acceptCall(
                        conversationId: String,
                        peerId: Long,
                        isVideo: Boolean,
                    ): CallSetup = error("unused")

                    override suspend fun hangupCall(
                        conversationId: String,
                        reason: String,
                        peerId: Long?,
                    ) = Unit

                    override suspend fun setChatMuted(
                        chatId: Long,
                        muted: Boolean,
                    ) = Unit

                    override suspend fun startAuth(phone: String): Int = 6

                    override suspend fun checkCode(code: String): CodeResult = CodeResult.NeedRegister

                    override suspend fun register(
                        firstName: String,
                        lastName: String?,
                    ): String = "t"

                    override suspend fun checkPassword(
                        password: String,
                        trackId: String,
                    ): String = "t"

                    override suspend fun sync(token: String): SyncResult =
                        SyncResult(Account(1L, "A"), emptyList(), emptyMap(), emptyList(), emptySet(), null)

                    override suspend fun fetchHistory(
                        chatId: Long,
                        fromTime: Long,
                        count: Int,
                    ): List<Message> = emptyList()

                    override suspend fun sendMessage(
                        chatId: Long,
                        text: String,
                        cid: Long,
                        replyToId: String?,
                        attaches: List<OutAttach>,
                        spans: List<TextSpan>,
                    ): Message? = null

                    override suspend fun uploadPhoto(
                        content: MediaContent,
                        fileName: String,
                        mime: String,
                        profile: Boolean,
                        onProgress: ((Float) -> Unit)?,
                    ): OutAttach.Photo = OutAttach.Photo("tok")

                    override suspend fun forwardMessage(
                        toChatId: Long,
                        messageId: String,
                        fromChatId: Long,
                        cid: Long,
                    ): Message? = null

                    override suspend fun editMessage(
                        chatId: Long,
                        messageId: String,
                        text: String,
                        spans: List<TextSpan>?,
                    ) = Unit

                    override suspend fun deleteMessages(
                        chatId: Long,
                        messageIds: List<String>,
                        forAll: Boolean,
                    ) = Unit

                    override suspend fun updateProfile(
                        firstName: String,
                        lastName: String?,
                        description: String?,
                        photoToken: String?,
                    ) = Unit

                    override suspend fun getAudioUrl(
                        chatId: Long,
                        messageId: Long,
                        audioId: Long,
                        token: String?,
                    ): String? = null

                    override suspend fun uploadVideo(
                        content: MediaContent,
                        fileName: String,
                        mime: String,
                        onProgress: ((Float) -> Unit)?,
                    ): OutAttach.Video = OutAttach.Video(1L, "tok")

                    override suspend fun uploadVoice(
                        content: MediaContent,
                        durationSeconds: Int,
                        onProgress: ((Float) -> Unit)?,
                    ): OutAttach.Voice = OutAttach.Voice("tok", durationSeconds)

                    override suspend fun uploadVideoNote(
                        content: MediaContent,
                        durationSeconds: Int,
                        onProgress: ((Float) -> Unit)?,
                    ): OutAttach.VideoNote = OutAttach.VideoNote("tok", durationSeconds)

                    override suspend fun uploadFile(
                        content: MediaContent,
                        fileName: String,
                        mime: String,
                        onProgress: ((Float) -> Unit)?,
                    ): OutAttach.File = OutAttach.File(1L)

                    override suspend fun markRead(
                        chatId: Long,
                        messageId: String,
                        mark: Long,
                    ) = Unit

                    override suspend fun reportHostReachability() = Unit

                    override suspend fun setReaction(
                        chatId: Long,
                        messageId: String,
                        emoji: String?,
                    ) = Unit

                    override suspend fun deleteChat(
                        chatId: Long,
                        lastEventTime: Long,
                        forAll: Boolean,
                    ) = Unit

                    override suspend fun leaveGroup(chatId: Long) = Unit

                    override suspend fun joinByLink(link: String): Chat? = null

                    override suspend fun approveQrLogin(qrLink: String) = Unit

                    override suspend fun getChatMembers(chatId: Long): List<UserInfo> = emptyList()

                    override suspend fun addMembers(
                        chatId: Long,
                        userIds: List<Long>,
                    ) = Unit

                    override suspend fun removeMember(
                        chatId: Long,
                        userId: Long,
                    ) = Unit

                    override suspend fun setAdmin(
                        chatId: Long,
                        userId: Long,
                        admin: Boolean,
                    ) = Unit

                    override suspend fun createGroup(
                        title: String,
                        memberIds: List<Long>,
                        photoToken: String?,
                    ): Long? = null

                    override suspend fun findByPhone(phone: String): FoundUser = FoundUser(1L, "U")

                    override suspend fun addContact(
                        userId: Long,
                        firstName: String,
                    ) = Unit

                    override fun dialogChatId(
                        myId: Long,
                        otherId: Long,
                    ): Long = myId xor otherId

                    override suspend fun fetchUser(userId: Long): UserInfo? = if (userId == 1L) UserInfo(1L, "Аня") else null

                    override suspend fun searchChats(
                        query: String,
                        marker: Long?,
                    ): SearchPage = SearchPage(emptyList())

                    override suspend fun fetchContactName(userId: Long): String? = null

                    override suspend fun getVideoUrl(
                        chatId: Long,
                        messageId: Long,
                        videoId: Long,
                    ): String? = null

                    override suspend fun getFileUrl(
                        chatId: Long,
                        messageId: Long,
                        fileId: Long,
                    ): String? = null
                }

            assertNotNull(stub.typing)
            assertNull(stub.recoveryUrl)
            stub.sendTyping(1L)
            assertTrue(stub.getSessions().isEmpty())
            assertNull(stub.closeOtherSessions())
            assertFailsWith<IllegalStateException> { stub.twoFaCreateTrack() }
            assertFailsWith<IllegalStateException> { stub.twoFaDetails(null) }
            assertFailsWith<IllegalStateException> { stub.twoFaValidatePassword("tr", "p") }
            assertFailsWith<IllegalStateException> { stub.twoFaValidateHint("tr", "h") }
            assertFailsWith<IllegalStateException> { stub.twoFaVerifyEmail("tr", "a@b.c") }
            assertFailsWith<IllegalStateException> { stub.twoFaCheckEmail("tr", "123") }
            assertFailsWith<IllegalStateException> { stub.twoFaCheckPassword("tr", "p") }
            assertFailsWith<IllegalStateException> { stub.twoFaSet("tr", "p", null, update = false, withEmail = false) }
            assertFailsWith<IllegalStateException> { stub.twoFaRemove("tr") }
            assertFailsWith<IllegalStateException> { stub.restoreSendEmailCode("tr") }
            assertFailsWith<IllegalStateException> { stub.restoreCheckEmailCode("tr", "123") }
            assertFailsWith<IllegalStateException> { stub.restorePassword("tr", "p", null) }
            assertFailsWith<IllegalStateException> { stub.createGroupCall() }
            assertFailsWith<IllegalStateException> { stub.joinGroupCall(MaxLink.JoinCall("slug")) }
            val priv = Privacy(hideOnline = true)
            assertEquals(priv, stub.updatePrivacy(priv))
            assertNull(stub.pinMessage(1L, "m1"))
            assertTrue(stub.fetchChatMedia(1L, listOf("PHOTO"), "0", 10, true).isEmpty())
            stub.setBlocked(1L, true)
            stub.clearHistory(1L, 100L)
            stub.markUnread(1L, 100L)
            stub.pressBotButton(BotButton(text = "Ok", type = "CALLBACK", callbackId = "cb", payload = "p"))
            assertTrue(stub.getReactionUsers(1L, "m1").isEmpty())
            assertNull(stub.votePoll(1L, "m1", Poll(1L, "t", 0, emptyList(), 0), emptyList()))
            assertEquals(BlockedPage(emptyList(), 0), stub.getBlockedPage(0))
            assertTrue(stub.getStickerShelf().sets.isEmpty())
            assertTrue(stub.getStickers(listOf(1L)).isEmpty())
            assertNotNull(stub.folderUpdates)
            assertNull(stub.getFolders())
            stub.saveFolder(ChatFolder("f1", "Work"))
            stub.reorderFolders(listOf(ChatFolder.ALL_ID, "f1"))
            stub.deleteFolder("f1")
            assertNull(stub.editChat(1L, title = "T"))
            assertNull(stub.renameContact(1L, "A", null))
            stub.removeContact(1L)
            assertNull(stub.revokeChatLink(1L))
            assertNull(stub.createChannel("C", null))
            assertTrue(stub.getReadMarks(1L).isEmpty())
            assertNull(stub.addContact(1L, "Аня", "Б"))
            assertEquals(1, stub.fetchUsers(listOf(1L, 2L)).size)
            assertTrue(stub.fetchPresence(listOf(1L)).isEmpty())
            assertTrue(stub.searchMessages(null, "q").isEmpty())

            // Folder helper edge cases
            val f1 = ChatFolder("f1", "Работа")
            val f2 = ChatFolder("f2", "Личное")
            assertEquals(listOf(f2, f1), listOf(f1).applying(FoldersUpdate(listOf(f2), listOf("f2", "f1"))))
            assertEquals(2, listOf(f1).applying(FoldersUpdate(listOf(f2), null)).size)
            assertEquals(listOf("all", "f1", "f2"), listOf("all", "f1").applyingOrder(FoldersUpdate(listOf(f1, f2), null)))
            assertEquals(listOf("f2", "f1"), listOf("all").applyingOrder(FoldersUpdate(emptyList(), listOf("f2", "f1"))))
            assertEquals(listOf("all", "f2", "f1"), listOf("all", "f1").swapping("f1", "f2"))
        }
}
