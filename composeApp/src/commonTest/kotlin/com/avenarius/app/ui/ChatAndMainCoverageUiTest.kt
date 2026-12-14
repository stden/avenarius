package com.avenarius.app.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import com.avenarius.app.data.InMemoryStorage
import com.avenarius.app.data.Prefs
import com.avenarius.app.data.SheetTab
import com.avenarius.app.data.SpreadsheetSnapshot
import com.avenarius.app.model.Account
import com.avenarius.app.model.BotButton
import com.avenarius.app.model.Chat
import com.avenarius.app.model.ContactCard
import com.avenarius.app.model.GeoPoint
import com.avenarius.app.model.MediaAttach
import com.avenarius.app.model.MediaType
import com.avenarius.app.model.Message
import com.avenarius.app.model.Poll
import com.avenarius.app.model.PollAnswer
import com.avenarius.app.model.SearchResult
import com.avenarius.app.model.UserInfo
import com.avenarius.app.net.DemoMaxApi
import com.avenarius.app.ui.screens.ChatScreen
import com.avenarius.app.ui.screens.InviteViaLinkSheet
import com.avenarius.app.ui.screens.MainScreen
import com.avenarius.app.ui.screens.NewChatSheet
import com.avenarius.app.ui.screens.SearchByPhoneDialog
import com.avenarius.app.ui.theme.Accent
import com.avenarius.app.ui.theme.AvenariusTheme
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class ChatAndMainCoverageUiTest {
    @BeforeTest
    fun setUp() {
        ensureBuildFingerprint()
    }

    @Test
    fun chatScreenRendersPollsLocationVideoNotesBotButtonsAndContactCard() =
        runSupportedComposeUiTest {
            val chat = Chat(id = 10L, title = "Рабочий чат", lastMessageText = "Опрос", lastEventTime = 9_000L)
            val singlePoll =
                Poll(
                    pollId = 1L,
                    title = "Обед сегодня?",
                    settings = 0,
                    answers = listOf(PollAnswer(0, "Суши", 1, false), PollAnswer(1, "Пицца", 2, false)),
                    total = 3,
                )
            val multiPoll =
                Poll(
                    pollId = 2L,
                    title = "Дни встречи",
                    settings = 2 or 4, // multiple + revote
                    answers = listOf(PollAnswer(0, "Понедельник", 1, false), PollAnswer(1, "Среда", 0, false)),
                    total = 1,
                )
            val closedPoll =
                Poll(
                    pollId = 3L,
                    title = "Итоги спринта",
                    settings = 1 or 8, // anonymous + closed
                    answers = listOf(PollAnswer(0, "Отлично", 3, true), PollAnswer(1, "Нормально", 1, false)),
                    total = 4,
                )
            val cbBtn = BotButton(text = "Подтвердить", type = "CALLBACK", callbackId = "cb-1", payload = "ok")
            val busyBtn = BotButton(text = "Загрузка", type = "CALLBACK", callbackId = "cb-2", payload = "busy")
            val linkBtn = BotButton(text = "Открыть сайт", type = "LINK", url = "https://example.com")

            val messages =
                listOf(
                    Message(id = "m1", cid = 1L, chatId = 10L, senderId = 2L, text = "", time = 1_000L, poll = singlePoll),
                    Message(id = "m2", cid = 2L, chatId = 10L, senderId = 2L, text = "", time = 2_000L, poll = multiPoll),
                    Message(id = "m3", cid = 3L, chatId = 10L, senderId = 2L, text = "", time = 3_000L, poll = closedPoll),
                    Message(
                        id = "m4",
                        cid = 4L,
                        chatId = 10L,
                        senderId = 2L,
                        text = "",
                        time = 4_000L,
                        location = GeoPoint(59.93428, 30.33509),
                    ),
                    Message(
                        id = "m5",
                        cid = 5L,
                        chatId = 10L,
                        senderId = 2L,
                        text = "",
                        time = 5_000L,
                        media = listOf(MediaAttach(MediaType.VIDEO, "https://cdn/note1.jpg", 200, 200, videoId = 1L, isVideoNote = true)),
                    ),
                    Message(
                        id = "m6",
                        cid = 6L,
                        chatId = 10L,
                        senderId = 2L,
                        text = "",
                        time = 6_000L,
                        media = listOf(MediaAttach(MediaType.VIDEO, "https://cdn/note2.jpg", 200, 200, videoId = 2L, isVideoNote = true)),
                    ),
                    Message(
                        id = "m7",
                        cid = 7L,
                        chatId = 10L,
                        senderId = 2L,
                        text = "Выберите действие",
                        time = 7_000L,
                        buttons = listOf(listOf(cbBtn, busyBtn), listOf(linkBtn)),
                    ),
                    Message(
                        id = "m8",
                        cid = 8L,
                        chatId = 10L,
                        senderId = 2L,
                        text = "",
                        time = 8_000L,
                        contact = ContactCard(userId = 55L, name = "Сергей Орлов", phone = "+79995550011"),
                    ),
                )

            val votes = mutableListOf<Pair<String?, Set<Int>>>()
            val pressedBots = mutableListOf<String>()
            val addedContacts = mutableListOf<Triple<Long, String, String>>()
            val videoNotesClicked = mutableListOf<String?>()
            var playingNote by mutableStateOf<PlayingVideoNote?>(PlayingVideoNote(messageId = "m6", url = null))

            setContent {
                AvenariusTheme(dark = false, accent = Accent.BLUE, uiScale = 1f, fontScale = 1f) {
                    ChatScreen(
                        chat = chat,
                        messages = messages,
                        myId = 100L,
                        contacts = mapOf(2L to "Алиса"),
                        senderAvatars = emptyMap(),
                        unreadAtOpen = 0,
                        busy = false,
                        error = null,
                        loadingOlder = false,
                        replyingTo = null,
                        sendingAttachment = false,
                        stagedMedia = emptyList(),
                        initialDraft = "",
                        onLoadOlder = {},
                        onBack = {},
                        onStartCall = { _, _ -> },
                        onToggleMute = {},
                        onDraftChange = {},
                        onSend = { _, _ -> },
                        onSendMedia = { _, _ -> },
                        onStagedConsumed = {},
                        onMediaClick = { _, _ -> },
                        onOpenUser = {},
                        onReact = { _, _ -> },
                        onReply = {},
                        onForward = {},
                        onEditMessage = { _, _ -> },
                        onRetrySend = {},
                        onDiscardSend = {},
                        onLinkClick = { false },
                        onSendVoice = {},
                        onSendVideoNote = {},
                        onVoiceClick = {},
                        onVoiceSeek = {},
                        onVideoNoteClick = { videoNotesClicked += it.id },
                        playingVideoNote = playingNote,
                        onFileClick = { _, _ -> },
                        onCancelReply = {},
                        onDeleteChat = {},
                        onLeaveGroup = {},
                        onOpenGroup = {},
                        pressingButtons = setOf(busyBtn),
                        onBotButton = { pressedBots += it.text },
                        onVote = { msg, ids -> votes += msg.id to ids },
                        onAddContact = { u, f, l -> addedContacts += Triple(u.id, f, l) },
                        spreadsheet =
                            SpreadsheetSnapshot(
                                sourceUrl = "https://example.com/s.csv",
                                fetchedAt = 1000L,
                                sheets =
                                    listOf(
                                        SheetTab("Рабочий", listOf(listOf("Чат", "Телефон"), listOf("Рабочий чат", "+79991112233"))),
                                    ),
                            ),
                    )
                }
            }
            waitForIdle()

            // Scroll through message list to cover ContactCard, BotButtons, VideoNotes, Location, Polls
            val list = onNode(hasScrollToIndexAction())

            list.performScrollToNode(hasText("Сергей Орлов"))
            onNodeWithText("В контакты").performClick()
            waitForIdle()
            onNodeWithText("Добавить").performClick()
            waitForIdle()
            assertEquals(1, addedContacts.size)
            assertEquals(55L, addedContacts[0].first)
            onNodeWithText("Скопировать номер").performClick()
            waitForIdle()

            list.performScrollToNode(hasText("Подтвердить"))
            onNodeWithText("Подтвердить").performClick()
            waitForIdle()
            assertEquals(listOf("Подтвердить"), pressedBots)

            list.performScrollToNode(hasText("Местоположение"))
            onNodeWithText("Местоположение").assertIsDisplayed()

            list.performScrollToNode(hasText("Итоги спринта"))
            onNodeWithText("Опрос завершён").assertIsDisplayed()

            list.performScrollToNode(hasText("Дни встречи"))
            onNodeWithText("Понедельник").performClick()
            onNodeWithText("Среда").performClick()
            waitForIdle()
            onNodeWithText("Проголосовать").performClick()
            waitForIdle()
            assertTrue(votes.any { it.first == "m2" && it.second == setOf(0, 1) })

            list.performScrollToNode(hasText("Обед сегодня?"))
            onNodeWithText("Суши").performClick()
            waitForIdle()
            assertTrue(votes.any { it.first == "m1" && it.second == setOf(0) })

            // Click idle video note
            list.performScrollToNode(hasText("Выберите действие"))
            onAllNodesWithText("Подтвердить").onFirst().assertIsDisplayed()
            playingNote = null
            waitForIdle()
        }

    @Test
    fun contactsDialogsInviteLinkAndNewChatTabsCoverAllFlows() =
        runSupportedComposeUiTest {
            var mode by mutableStateOf("phone")
            var searchedPhone by mutableStateOf("")
            var copyNoticeCount = 0
            var createdChannel by mutableStateOf<Pair<String, String>?>(null)
            var createdGroup by mutableStateOf<Pair<String, List<Long>>?>(null)
            var openedPhone by mutableStateOf("")
            var pickedResult by mutableStateOf<SearchResult?>(null)
            var sheetSearching by mutableStateOf(false)
            var sheetResults by mutableStateOf<List<SearchResult>>(emptyList())

            setContent {
                AvenariusTheme(dark = false, accent = Accent.BLUE, uiScale = 1f, fontScale = 1f) {
                    when (mode) {
                        "phone" -> {
                            SearchByPhoneDialog(
                                onSearch = { searchedPhone = it },
                                onDismiss = {},
                            )
                        }

                        "inviteWithLink" -> {
                            InviteViaLinkSheet(
                                accountLink = "max.ru/u/testuser",
                                onCopyNotice = { copyNoticeCount++ },
                                onDismiss = {},
                            )
                        }

                        "inviteNoLink" -> {
                            InviteViaLinkSheet(
                                accountLink = null,
                                onCopyNotice = { copyNoticeCount++ },
                                onDismiss = {},
                            )
                        }

                        "newChat" -> {
                            NewChatSheet(
                                initialTab = 0,
                                searchResults = sheetResults,
                                searching = sheetSearching,
                                contacts = listOf(UserInfo(2L, "Алиса"), UserInfo(3L, "Борис")),
                                myId = 100L,
                                onSearch = {},
                                onPickResult = { pickedResult = it },
                                onPhone = { openedPhone = it },
                                onCreateGroup = { name, ids, _, _ -> createdGroup = name to ids },
                                onCreateChannel = { name, desc, _ -> createdChannel = name to desc },
                                onLoadDeviceContacts = {},
                                onDismiss = {},
                            )
                        }
                    }
                }
            }
            waitForIdle()

            // 1. SearchByPhoneDialog
            onNode(hasSetTextAction()).performTextInput("+79991112233")
            onNodeWithText("Найти").performClick()
            waitForIdle()
            assertEquals("+79991112233", searchedPhone)

            // 2. InviteViaLinkSheet with link
            mode = "inviteWithLink"
            waitForIdle()
            onNodeWithText("https://max.ru/u/testuser").assertIsDisplayed()
            onNodeWithText("Скопировать ссылку").performClick()
            waitForIdle()
            assertEquals(1, copyNoticeCount)

            // 3. InviteViaLinkSheet without link
            mode = "inviteNoLink"
            waitForIdle()
            onNodeWithText("Скопировать приглашение").performClick()
            waitForIdle()
            assertEquals(2, copyNoticeCount)

            // 4. NewChatSheet: Tab 0 (phone + search results + searching spinner)
            mode = "newChat"
            waitForIdle()
            sheetSearching = true
            waitForIdle()
            sheetSearching = false
            sheetResults =
                listOf(SearchResult(chatId = 99L, title = "Канал Новостей", avatarUrl = null, isDialog = false, subtitle = "@news"))
            waitForIdle()
            onNodeWithText("Канал Новостей").performClick()
            waitForIdle()
            assertEquals(99L, pickedResult?.chatId)

            onNode(hasSetTextAction()).performTextInput("+79990001122")
            waitForIdle()
            onNodeWithText("Открыть по номеру").performClick()
            waitForIdle()
            assertEquals("+79990001122", openedPhone)

            // Tab 2: Канал
            onNodeWithText("Канал").performClick()
            waitForIdle()
            onNodeWithText("Каким будет новый канал?").assertIsDisplayed()
            val channelFields = onAllNodes(hasSetTextAction())
            channelFields[0].performTextInput("Новости отдела")
            channelFields[1].performTextInput("Важные объявления")
            waitForIdle()
            onNodeWithText("Создать канал").performClick()
            waitForIdle()
            assertEquals("Новости отдела" to "Важные объявления", createdChannel)

            // Tab 1: Группа
            onNodeWithText("Группа").performClick()
            waitForIdle()
            onAllNodes(hasSetTextAction()).onFirst().performTextInput("Проект X")
            onNodeWithText("Алиса").performClick()
            waitForIdle()
            onNodeWithText("Создать группу").performClick()
            waitForIdle()
            assertEquals("Проект X" to listOf(2L), createdGroup)
        }

    @Test
    fun mainScreenContactsActionsSheetAndInlineSearch() =
        runSupportedComposeUiTest {
            val prefs = Prefs(InMemoryStorage())
            val vm = AppViewModel(prefs = prefs, realClient = DemoMaxApi())
            var tab by mutableStateOf(Tab.CHATS)
            val baseState =
                AppState(
                    screen = Screen.CHATS,
                    tab = Tab.CHATS,
                    account = Account(userId = 100L, firstName = "Тест", link = "max.ru/u/me"),
                    chats = listOf(Chat(id = 10L, title = "Алиса", lastMessageText = "Привет", lastEventTime = 1_000L, isDialog = true)),
                    contacts = mapOf(2L to "Алиса"),
                    contactsList = listOf(UserInfo(2L, "Алиса", phone = "79991112233")),
                    syncedOnce = true,
                )

            setContent {
                AvenariusTheme(dark = false, accent = Accent.BLUE, uiScale = 1f, fontScale = 1f) {
                    MainScreen(state = baseState.copy(tab = tab), vm = vm)
                }
            }
            waitForIdle()

            // 1. On Chats tab, exercise inline search pill & close
            onAllNodesWithText("Алиса").onLast().assertIsDisplayed()
            onNodeWithText("Поиск").performClick()
            waitForIdle()
            onNode(hasSetTextAction()).performTextInput("Алиса")
            waitForIdle()
            onNodeWithContentDescription("Закрыть поиск").performClick()
            waitForIdle()

            // 2. Switch to Contacts tab and exercise ContactsActionsSheet + dialogs/sheets
            tab = Tab.CONTACTS
            waitForIdle()

            onNodeWithContentDescription("Действия с контактами").performClick()
            waitForIdle()
            onNodeWithText("Добавить контакт").performClick()
            waitForIdle()
            onNodeWithText("Отмена").performClick()
            waitForIdle()

            onNodeWithContentDescription("Действия с контактами").performClick()
            waitForIdle()
            onNodeWithText("Найти по номеру").performClick()
            waitForIdle()
            onNodeWithText("Отмена").performClick()
            waitForIdle()

            onNodeWithContentDescription("Действия с контактами").performClick()
            waitForIdle()
            onNodeWithText("Пригласить по ссылке").performClick()
            waitForIdle()
            onNodeWithText("Скопировать ссылку").performClick()
            waitForIdle()

            onNodeWithContentDescription("Действия с контактами").performClick()
            waitForIdle()
            onNodeWithText("Создать группу").performClick()
            waitForIdle()
            onNodeWithText("Новая группа").assertIsDisplayed()
        }
}
