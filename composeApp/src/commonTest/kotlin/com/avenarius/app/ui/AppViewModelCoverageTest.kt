package com.avenarius.app.ui

import com.avenarius.app.data.SheetTab
import com.avenarius.app.data.SpreadsheetAuthRequiredException
import com.avenarius.app.data.SpreadsheetContactEntry
import com.avenarius.app.data.SpreadsheetFetcher
import com.avenarius.app.data.SpreadsheetSnapshot
import com.avenarius.app.model.Chat
import com.avenarius.app.model.FileAttach
import com.avenarius.app.model.Message
import com.avenarius.app.model.Poll
import com.avenarius.app.model.PollAnswer
import com.avenarius.app.model.UserInfo
import com.avenarius.app.net.FoundUser
import com.avenarius.app.net.MessageHit
import com.avenarius.app.net.TypingEvent
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.update
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class AppViewModelCoverageTest : BaseAppViewModelTest() {
    @Test
    fun revokeChatLinkUpdatesChatNoticeAndHandlesFailure() {
        val group = Chat(id = 20L, title = "Группа", lastMessageText = null, lastEventTime = 100L, link = "https://max.ru/old")
        val vm = loggedIn(listOf(group))
        vm.openChat(group)
        vm.openGroup(group)

        // 1. Server returns updated chat with new link
        fake.revokeLinkResult = group.copy(link = "https://max.ru/new")
        vm.revokeChatLink(group)
        assertEquals(listOf(20L), fake.revokedLinkChats)
        assertEquals(
            "https://max.ru/new",
            vm.state.value.currentChat
                ?.link,
        )
        assertEquals(
            "https://max.ru/new",
            vm.state.value.viewingGroup
                ?.link,
        )
        assertEquals("Ссылка сброшена", vm.state.value.notice)

        // 2. Server returns null
        fake.revokeLinkResult = null
        vm.revokeChatLink(group)
        assertEquals("Ссылка сброшена, новая появится после обновления", vm.state.value.notice)

        // 3. Server throws
        fake.revokeLinkFailure = IllegalStateException("нет прав")
        vm.revokeChatLink(group)
        assertEquals("нет прав", vm.state.value.notice)
    }

    @Test
    fun startGroupCallAndOpenLinkGuardBranches() {
        val vm = loggedIn()

        // Desktop / groupCallsAvailable = false
        vm.startGroupCall()
        assertEquals("Групповые звонки доступны на Android", vm.state.value.notice)

        assertTrue(vm.openLink("https://max.ru/joincall/abc123"))
        assertEquals("Групповые звонки по ссылке пока не поддерживаются", vm.state.value.notice)
        assertFalse(vm.openLink("https://example.com/other"))

        // Demo mode
        vm._state.update { it.copy(demoMode = true, notice = null) }
        vm.startGroupCall()
        assertEquals("Звонки недоступны в демо-режиме", vm.state.value.notice)

        // groupCallsAvailable = true triggers callSession.enterGroupCall
        prefs.token = "tok"
        val vmWithGroupCalls =
            AppViewModel(
                prefs = prefs,
                realClient = fake,
                voiceSendRetryDelayMs = 0,
                voicePlayer = player,
                ioDispatcher = Dispatchers.Main.immediate,
                groupCallsAvailable = true,
            )
        vmWithGroupCalls.startGroupCall()
        assertNotNull(vmWithGroupCalls.callSession.state.value)
        // Second call while active shows notice
        vmWithGroupCalls.startGroupCall()
        assertEquals("Сначала завершите текущий звонок", vmWithGroupCalls.state.value.notice)
        vmWithGroupCalls.hangupCall()
        vmWithGroupCalls.dismissCall()
    }

    @Test
    fun searchOpenChatAndLoadUntilPagingAndErrors() {
        val chat = Chat(id = 10L, title = "Алиса", lastMessageText = "последнее", lastEventTime = 5000L)
        val oldest = Message(id = "1", cid = 1L, chatId = 10L, senderId = 2L, text = "самое старое", time = 1000L)
        val middle = Message(id = "2", cid = 2L, chatId = 10L, senderId = 2L, text = "середина", time = 2000L)
        val newest = Message(id = "3", cid = 3L, chatId = 10L, senderId = 2L, text = "новейшее", time = 3000L)
        fake.history = listOf(oldest, middle, newest)
        val vm = loggedIn(listOf(chat))
        vm.openChat(chat)

        // Blank search clears hits without hitting server
        vm.searchOpenChat("   ")
        assertTrue(
            vm.state.value.chatSearchHits
                .isEmpty(),
        )

        // Non-blank search populates hits
        fake.messageHits = listOf(MessageHit(oldest, chat))
        vm.searchOpenChat("старое")
        assertEquals(listOf(oldest), vm.state.value.chatSearchHits)

        // loadUntil pages backward to reach an older message not yet in state
        vm._state.update { it.copy(messages = listOf(newest)) }
        vm.loadUntil(oldest)
        assertTrue(
            vm.state.value.messages
                .any { it.id == oldest.id },
        )
        assertFalse(vm.state.value.loadingOlder)

        // loadUntil when target is unreachable shows notice or stops cleanly
        val wayTooOld = Message(id = "999", cid = 999L, chatId = 10L, senderId = 2L, text = "нет", time = 10L)
        vm.loadUntil(wayTooOld)
        assertFalse(vm.state.value.loadingOlder)

        // loadUntil error handling
        fake.historyHook = { error("сбой истории") }
        vm._state.update { it.copy(messages = listOf(newest)) }
        vm.loadUntil(oldest)
        assertEquals("сбой истории", vm.state.value.error)
        assertFalse(vm.state.value.loadingOlder)
    }

    @Test
    fun typingIndicatorsPruneClearAndNotify() {
        val chat = Chat(id = 10L, title = "Алиса", lastMessageText = null, lastEventTime = 100L)
        val vm = loggedIn(listOf(chat))

        // notifyTyping ignores blank and rate-limits repeat calls in same chat
        vm.notifyTyping(10L, "   ")
        assertTrue(fake.typingSent.isEmpty())
        vm.notifyTyping(10L, "привет")
        vm.notifyTyping(10L, "привет ещё")
        assertEquals(listOf(10L), fake.typingSent)

        // Inject expired and active typing entries, then pruneTyping
        val now = nowMillis()
        vm._state.update {
            it.copy(
                typing = mapOf(10L to mapOf(2L to (now - 1000L), 3L to (now + 60_000L))),
            )
        }
        vm.pruneTyping(10L)
        assertEquals(
            setOf(3L),
            vm.state.value.typing[10L]
                ?.keys,
        )

        // Second prune when nothing is expired keeps state unchanged
        vm.pruneTyping(10L)
        assertEquals(
            setOf(3L),
            vm.state.value.typing[10L]
                ?.keys,
        )

        // Expire remaining entry -> removes chatId key completely
        vm._state.update { it.copy(typing = mapOf(10L to mapOf(3L to (now - 10L)))) }
        vm.pruneTyping(10L)
        assertNull(vm.state.value.typing[10L])

        // clearTyping removes single user and drops chat key when empty
        vm._state.update { it.copy(typing = mapOf(10L to mapOf(2L to (now + 5000L), 3L to (now + 5000L)))) }
        vm.clearTyping(10L, 999L)
        assertEquals(
            2,
            vm.state.value.typing[10L]
                ?.size,
        )
        vm.clearTyping(10L, 2L)
        assertEquals(
            setOf(3L),
            vm.state.value.typing[10L]
                ?.keys,
        )
        vm.clearTyping(10L, 3L)
        assertNull(vm.state.value.typing[10L])

        // Incoming TypingEvent flow
        fake.emitTyping(TypingEvent(chatId = 10L, userId = 4L))
        assertTrue(
            vm.state.value.typing[10L]
                ?.containsKey(4L) == true,
        )
    }

    @Test
    fun spreadsheetRefreshIfStaleAuthFallbackAndFileImport() {
        var fetchHandler: (String) -> ByteArray = { "ФИО,Телефон\nИван Петров,+79991112233".encodeToByteArray() }
        val fetcher =
            SpreadsheetFetcher { url ->
                fetchHandler(url)
            }
        prefs.token = "tok"
        val vm =
            AppViewModel(
                prefs = prefs,
                realClient = fake,
                voiceSendRetryDelayMs = 0,
                voicePlayer = player,
                ioDispatcher = Dispatchers.Main.immediate,
                spreadsheetFetcher = fetcher,
                groupCallsAvailable = false,
            )

        // Invalid URL -> error when non-silent, no error when silent
        vm._state.update { it.copy(spreadsheetUrl = "not a url at all") }
        vm.refreshSpreadsheet(silent = true)
        assertNull(vm.state.value.spreadsheetError)
        vm.refreshSpreadsheet(silent = false)
        assertNotNull(vm.state.value.spreadsheetError)

        // Valid URL -> loads CSV and publishes snapshot
        val url = "https://example.com/contacts.csv"
        vm._state.update { it.copy(spreadsheetUrl = url, spreadsheetError = null) }
        vm.refreshSpreadsheet(silent = false)
        assertNotNull(vm.state.value.spreadsheet)
        assertEquals(
            1,
            vm.state.value.spreadsheet
                ?.sheets
                ?.size,
        )
        assertFalse(vm.state.value.spreadsheetLoading)

        // Silent failure when snapshot already exists suppresses error banner
        fetchHandler = { error("network down") }
        vm.refreshSpreadsheet(silent = true)
        assertNull(vm.state.value.spreadsheetError)

        // Non-silent failure sets error banner
        vm.refreshSpreadsheet(silent = false)
        assertEquals("network down", vm.state.value.spreadsheetError)

        // Auth required without fallback sets spreadsheetNeedsAuth = true
        fetchHandler = { throw SpreadsheetAuthRequiredException("нужен вход") }
        vm.refreshSpreadsheet(silent = false)
        assertTrue(vm.state.value.spreadsheetNeedsAuth)

        // Auth required WITH fallback URI succeeds via fallback
        prefs.spreadsheetFallbackUri = "file:///local-copy.csv"
        fetchHandler = { u ->
            if (u == "file:///local-copy.csv") {
                "Имя,Телефон\nМария,+79990001122".encodeToByteArray()
            } else {
                throw SpreadsheetAuthRequiredException("нужен вход")
            }
        }
        vm.refreshSpreadsheet(silent = false)
        assertFalse(vm.state.value.spreadsheetNeedsAuth)
        assertNotNull(vm.state.value.spreadsheet)

        // Empty spreadsheet bytes error
        fetchHandler = { ByteArray(0) }
        vm.refreshSpreadsheet(silent = false)
        assertNotNull(vm.state.value.spreadsheetError)

        // importSpreadsheetFile: empty error + valid CSV with persistentUri
        vm.importSpreadsheetFile("empty.csv", ByteArray(0))
        assertNotNull(vm.state.value.spreadsheetError)

        vm.importSpreadsheetFile(
            fileName = "team.csv",
            bytes = "Имя,Телефон\nАнна Смирнова,+79995554433".encodeToByteArray(),
            persistentUri = "content://doc/team.csv",
        )
        assertEquals("content://doc/team.csv", prefs.spreadsheetFallbackUri)
        assertEquals("Загружен файл: team.csv", vm.state.value.notice)
        assertEquals(
            "team",
            vm.state.value.spreadsheet
                ?.sheets
                ?.firstOrNull()
                ?.name,
        )

        // refreshSpreadsheetIfStale triggers when stale
        val staleSnap =
            SpreadsheetSnapshot(
                sourceUrl = url,
                fetchedAt = 0L,
                sheets = listOf(SheetTab("S", listOf(listOf("A")))),
            )
        vm._state.update { it.copy(spreadsheet = staleSnap, spreadsheetUrl = url) }
        fetchHandler = { "Имя,Телефон\nОбновлён,+79993334455".encodeToByteArray() }
        vm.refreshSpreadsheetIfStale()
        assertTrue(
            vm.state.value.spreadsheet!!
                .fetchedAt > 0L,
        )
    }

    @Test
    fun renameRemoveAndAddUserToContactsCoverAllBranches() {
        val alice = UserInfo(id = 2L, name = "Алиса", firstName = "Алиса", lastName = null, phone = "79991112233")
        val stranger = UserInfo(id = 3L, name = "Борис Орлов", firstName = "Борис", lastName = "Орлов", notContact = true)
        fake.contactsList = listOf(alice)
        fake.contacts = mapOf(2L to "Алиса")
        val vm = loggedIn(listOf(Chat(id = 102L, title = "Алиса", lastMessageText = null, lastEventTime = 100L)))

        // 1. renameContact: blank firstName is no-op
        vm.renameContact(alice, "   ", "Иванова")
        assertTrue(fake.renames.isEmpty())

        // 2. renameContact: server returns updated UserInfo
        fake.renameContactResult = alice.copy(name = "Алиса Смирнова", firstName = "Алиса", lastName = "Смирнова")
        vm.renameContact(alice, "Алиса", "Смирнова")
        assertEquals("Алиса Смирнова", vm.state.value.contacts[2L])

        // 3. renameContact: server throws Profile is limited -> keeps locally pinned
        fake.renameContactResult = null
        fake.contactFailure = IllegalStateException("Profile is limited")
        vm.renameContact(alice, "Алиса", "Локальная")
        assertEquals("Алиса Локальная", vm.state.value.contacts[2L])
        assertNull(vm.state.value.notice)

        // 4. renameContact: generic error reverts name and sets notice
        fake.contactFailure = IllegalStateException("ошибка сервера")
        val currentAlice =
            vm.state.value.contactsList
                .first { it.id == 2L }
        vm.renameContact(currentAlice, "Другое", "Имя")
        assertEquals("Алиса Локальная", vm.state.value.contacts[2L])
        assertEquals("ошибка сервера", vm.state.value.notice)

        // 5. removeContact: generic error restores contact
        fake.contactFailure = IllegalStateException("нельзя удалить")
        vm.removeContact(currentAlice)
        assertTrue(
            vm.state.value.contactsList
                .any { it.id == 2L },
        )
        assertEquals("нельзя удалить", vm.state.value.notice)

        // 6. removeContact: pinned local contact + contact.not.found succeeds locally
        fake.contactFailure = IllegalStateException("contact.not.found")
        vm.removeContact(currentAlice)
        assertTrue(
            vm.state.value.contactsList
                .none { it.id == 2L },
        )
        assertEquals("Контакт удалён", vm.state.value.notice)

        // 7. addUserToContacts: generic failure reverts, Profile is limited saves locally, success updates from server
        fake.contactFailure = IllegalStateException("add failed")
        vm.addUserToContacts(stranger, firstName = "Борис", lastName = "Орлов")
        assertTrue(
            vm.state.value.contactsList
                .none { it.id == 3L },
        )
        assertEquals("add failed", vm.state.value.notice)

        fake.contactFailure = IllegalStateException("Profile is limited")
        vm.addUserToContacts(stranger, firstName = "Борис", lastName = "Орлов")
        assertTrue(
            vm.state.value.contactsList
                .any { it.id == 3L },
        )
        assertTrue(
            vm.state.value.notice
                ?.contains("в приложении") == true,
        )

        fake.contactFailure = null
        fake.addContactResult = stranger.copy(name = "Борис С.", notContact = false)
        vm.addUserToContacts(stranger, firstName = "Борис", lastName = "С.")
        assertEquals("Борис С.", vm.state.value.contacts[3L])
        assertEquals("Контакт добавлен", vm.state.value.notice)
    }

    @Test
    fun spreadsheetContactImportEnrichmentEmailRescueRateLimitAndCancel() {
        val group = Chat(id = 500L, title = "Рабочая группа", lastMessageText = null, lastEventTime = 1000L)
        val existingNoPhone = UserInfo(id = 11L, name = "Ольга", firstName = "Ольга", lastName = null, phone = null)
        val existingSingleName = UserInfo(id = 12L, name = "Светлана", firstName = "Светлана", lastName = null, phone = "79991110009")
        val emailSender = UserInfo(id = 22L, name = "Дмитрий", firstName = "Дмитрий", lastName = null, notContact = true)
        fake.contactsList = listOf(existingNoPhone, existingSingleName)
        fake.contacts = mapOf(11L to "Ольга", 12L to "Светлана")
        fake.usersById = mapOf(22L to emailSender, 33L to UserInfo(id = 33L, name = "Елена Котова"))
        fake.chatMembersByChat = mapOf(500L to listOf(emailSender))
        fake.history =
            listOf(
                Message(id = "m1", cid = 10L, chatId = 500L, senderId = 22L, text = "Моя почта dmitry@company.ru", time = 500L),
            )
        fake.findByPhoneHandler = { phone ->
            when (phone) {
                "+79991110001" -> FoundUser(11L, "Ольга")

                // already saved, no phone -> enriched with phone
                "+79991110002" -> FoundUser(33L, "Елена Котова")

                // new user added
                "+79991110003" -> FoundUser(100L, "Тест")

                // self -> skipped
                else -> error("not found") // triggers email rescue for Dmitry, NotOnMax for unknown
            }
        }

        val vm = loggedIn(listOf(group))
        // 1. Run bulk import with mixed entries
        vm.importContactsFromSpreadsheet(
            entries =
                listOf(
                    SpreadsheetContactEntry("Ольга Петрова", "Ольга", "Петрова", "+79991110001", "Менеджер"),
                    SpreadsheetContactEntry("Светлана Иванова", "Светлана", "Иванова", "+79991110009", "Куратор"),
                    SpreadsheetContactEntry("Елена Котова", "Елена", "Котова", "+79991110002", "Дизайн"),
                    SpreadsheetContactEntry("Тест", "Тест", "", "+79991110003", "Я"),
                    SpreadsheetContactEntry("Дмитрий Соколов", "Дмитрий", "Соколов", "+79991110004", "Отдел", email = "dmitry@company.ru"),
                    SpreadsheetContactEntry("Неизвестный Человек", "Неизвестный", "Человек", "+79991110005", "Нет"),
                ),
            sheetLabel = "Отдел",
        )
        testDispatcher.scheduler.advanceUntilIdle()
        val progress = vm.state.value.spreadsheetContactImport
        assertNotNull(progress)
        assertTrue(progress.finished)
        assertTrue(progress.added >= 1)
        assertTrue(progress.notOnMax >= 1)
        // Existing contact Olga got enriched with phone, Svetlana got enriched with surname
        assertEquals(
            "79991110001",
            vm.state.value.contactsList
                .first { it.id == 11L }
                .phone,
        )
        assertEquals("Светлана Иванова", vm.state.value.contacts[12L])
        // Dmitry was rescued via group email match
        assertTrue(
            vm.state.value.contactsList
                .any { it.id == 22L },
        )

        // 2. cancelSpreadsheetContactImport when already finished clears progress
        vm.cancelSpreadsheetContactImport()
        assertNull(vm.state.value.spreadsheetContactImport)

        // 3. cancelSpreadsheetContactImport while in-flight cancels job and sets stopped notice
        vm.phoneLookupTimes.clear()
        val gate = CompletableDeferred<Unit>()
        fake.findByPhoneHandler = {
            gate.await()
            FoundUser(44L, "Игорь")
        }
        vm.importContactsFromSpreadsheet(
            entries = listOf(SpreadsheetContactEntry("Игорь", "Игорь", "Волков", "+79992223344", "Инженер")),
            sheetLabel = "Сотрудники",
        )
        assertNotNull(vm.state.value.spreadsheetContactImport)
        assertFalse(
            vm.state.value.spreadsheetContactImport!!
                .finished,
        )
        vm.cancelSpreadsheetContactImport()
        assertTrue(
            vm.state.value.spreadsheetContactImport!!
                .finished,
        )
        assertTrue(
            vm.state.value.notice
                ?.contains("остановлен") == true,
        )
    }

    @Test
    fun pollVoteOnBackAndOpenOrDownloadFileBranches() {
        val chat = Chat(id = 10L, title = "Алиса", lastMessageText = null, lastEventTime = 100L)
        val poll =
            Poll(
                pollId = 1L,
                title = "Куда пойдём?",
                settings = 4, // revote allowed
                answers = listOf(PollAnswer(0, "Парк", 0, false), PollAnswer(1, "Кафе", 0, false)),
                total = 0,
            )
        val pollMsg = Message(id = "50", cid = 50L, chatId = 10L, senderId = 2L, text = "", time = 100L, poll = poll)
        val fileMsg = Message(id = "51", cid = 51L, chatId = 10L, senderId = 2L, text = "", time = 101L)
        val badIdFileMsg = Message(id = "not-numeric", cid = 52L, chatId = 10L, senderId = 2L, text = "", time = 102L)
        fake.history = listOf(pollMsg, fileMsg)
        val vm = loggedIn(listOf(chat))
        vm.openChat(chat)

        // 1. vote with server Poll result
        fake.votePollResult =
            poll.copy(
                answers = listOf(PollAnswer(0, "Парк", 1, true), PollAnswer(1, "Кафе", 0, false)),
                total = 1,
            )
        vm.vote(pollMsg, setOf(0))
        assertEquals(listOf(listOf(0)), fake.votes)
        assertEquals(
            1,
            vm.state.value.messages
                .first { it.id == "50" }
                .poll
                ?.total,
        )

        // 2. vote failure reverts optimistic vote and sets notice
        fake.votePollResult = null
        fake.voteFailure = IllegalStateException("ошибка голосования")
        vm.vote(pollMsg, setOf(1))
        assertEquals("ошибка голосования", vm.state.value.notice)

        // 3. openOrDownloadFile: non-numeric id is ignored; null fileUrl reports error
        val file = FileAttach(fileId = 77L, name = "doc.pdf", size = 1024L)
        vm.openOrDownloadFile(badIdFileMsg, file)
        assertTrue(fake.fileUrlRequests.isEmpty())

        fake.fileUrl = null
        vm.openOrDownloadFile(fileMsg, file)
        assertEquals(listOf(77L), fake.fileUrlRequests)
        assertEquals("Не удалось получить ссылку на файл", vm.state.value.error)

        // 4. onBack and canGoBack across all screens
        assertTrue(vm.canGoBack(Screen.CHAT, Tab.CHATS))
        assertTrue(vm.canGoBack(Screen.ABOUT, Tab.CHATS))
        assertTrue(vm.canGoBack(Screen.CHATS, Tab.SETTINGS))
        assertFalse(vm.canGoBack(Screen.CHATS, Tab.CHATS))
        assertFalse(vm.canGoBack(Screen.LOGIN, Tab.CHATS))

        // CHAT -> searchBackTo = GROUP with searchOpenedChat = true
        vm._state.update { it.copy(screen = Screen.CHAT, searchBackTo = Screen.GROUP, searchOpenedChat = true) }
        vm.onBack()
        assertEquals(Screen.GROUP, vm.state.value.screen)
        assertNull(vm.state.value.searchBackTo)

        // ABOUT -> CHATS
        vm._state.update { it.copy(screen = Screen.ABOUT) }
        vm.onBack()
        assertEquals(Screen.CHATS, vm.state.value.screen)

        // CHATS on SETTINGS tab -> Tab.CHATS
        vm._state.update { it.copy(screen = Screen.CHATS, tab = Tab.SETTINGS) }
        vm.onBack()
        assertEquals(Tab.CHATS, vm.state.value.tab)

        // EDIT_PROFILE -> leaves edit profile
        vm._state.update { it.copy(screen = Screen.EDIT_PROFILE) }
        vm.onBack()
        assertEquals(Screen.CHATS, vm.state.value.screen)

        // CODE -> restarts login to LOGIN
        vm._state.update { it.copy(screen = Screen.CODE) }
        vm.onBack()
        assertEquals(Screen.LOGIN, vm.state.value.screen)
    }
}
