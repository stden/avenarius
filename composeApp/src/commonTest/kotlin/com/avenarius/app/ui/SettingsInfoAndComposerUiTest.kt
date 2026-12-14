package com.avenarius.app.ui

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import com.avenarius.app.data.InMemoryStorage
import com.avenarius.app.data.Prefs
import com.avenarius.app.data.SheetTab
import com.avenarius.app.data.SpreadsheetSnapshot
import com.avenarius.app.model.Account
import com.avenarius.app.model.Chat
import com.avenarius.app.model.ChatFolder
import com.avenarius.app.model.FileAttach
import com.avenarius.app.model.LinkPreview
import com.avenarius.app.model.MediaAttach
import com.avenarius.app.model.MediaContent
import com.avenarius.app.model.MediaType
import com.avenarius.app.model.Message
import com.avenarius.app.model.PickedKind
import com.avenarius.app.model.PickedMedia
import com.avenarius.app.model.Reaction
import com.avenarius.app.model.TextSpan
import com.avenarius.app.model.UserInfo
import com.avenarius.app.model.VoiceAttach
import com.avenarius.app.net.DemoMaxApi
import com.avenarius.app.net.Presence
import com.avenarius.app.net.Privacy
import com.avenarius.app.net.SessionInfo
import com.avenarius.app.ui.screens.AddContactPrompt
import com.avenarius.app.ui.screens.ChatComposerSection
import com.avenarius.app.ui.screens.ChatOverlaysAndDialogs
import com.avenarius.app.ui.screens.ChatTopBarSection
import com.avenarius.app.ui.screens.SettingsTab
import com.avenarius.app.ui.screens.UserScreen
import com.avenarius.app.ui.theme.Accent
import com.avenarius.app.ui.theme.AvenariusTheme
import com.avenarius.app.ui.theme.ThemeMode
import io.ktor.utils.io.ByteReadChannel
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class SettingsInfoAndComposerUiTest {
    @BeforeTest
    fun setUp() = ensureBuildFingerprint()

    @Test
    fun settingsTabCoversSheetsPrivacyQuickReactionAndSubtitles(): Unit =
        runSupportedComposeUiTest {
            val account = Account(userId = 100L, firstName = "Иван", lastName = "Петров")
            val folders =
                listOf(
                    ChatFolder(id = ChatFolder.ALL_ID, title = "Все"),
                    ChatFolder(id = "work", title = "Работа"),
                    ChatFolder(id = "home", title = "Дом"),
                )
            var privacy by mutableStateOf(Privacy(searchByPhone = Privacy.ALL, incomingCall = Privacy.ALL, chatsInvite = Privacy.CONTACTS))
            var quickReaction by mutableStateOf<String?>("👍")
            var sessions by mutableStateOf<List<SessionInfo>?>(null)
            var blocked by mutableStateOf<List<UserInfo>?>(null)
            var spreadsheetLoading by mutableStateOf(true)
            var spreadsheetNeedsAuth by mutableStateOf(false)
            var spreadsheetError by mutableStateOf<String?>(null)
            var spreadsheet by mutableStateOf<SpreadsheetSnapshot?>(null)
            var spreadsheetUrl by mutableStateOf("https://docs.google.com/spreadsheets/d/x/edit")

            var closedOthers = 0
            val unblocked = mutableListOf<Long>()
            var clearedCache = 0
            var loggedOut = 0
            var openedAbout = 0
            var movedFolder: Pair<String, Int>? = null
            var editedFolder: ChatFolder? = null

            setContent {
                AvenariusTheme(dark = false, accent = Accent.BLUE, uiScale = 1f, fontScale = 1f) {
                    SettingsTab(
                        account = account,
                        theme = ThemeMode.LIGHT,
                        accent = Accent.BLUE,
                        uiScale = 1f,
                        fontScale = 1f,
                        onSetAccent = {},
                        onSetUiScale = {},
                        onSetFontScale = {},
                        demoMode = false,
                        privacy = privacy,
                        onUpdatePrivacy = { privacy = it },
                        dataCacheBytes = 1024L,
                        imageCacheBytes = 2048L,
                        onSetTheme = {},
                        onConfirmWebLogin = {},
                        onOpenProfile = {},
                        onEditProfile = {},
                        onOpenSaved = {},
                        onOpenAbout = { openedAbout++ },
                        onClearCache = { clearedCache++ },
                        onRefreshCacheSize = {},
                        onLogout = { loggedOut++ },
                        twoFaEnabled = true,
                        quickReaction = quickReaction,
                        onSetQuickReaction = { quickReaction = it },
                        reactionChoices = listOf("👍", "❤️", "🔥", "😂", "🎉"),
                        sessions = sessions,
                        onLoadSessions = {},
                        onCloseOthers = { closedOthers++ },
                        blockedUsers = blocked,
                        onLoadBlocked = {},
                        onUnblock = { unblocked += it.id },
                        folders = folders,
                        onMoveFolder = { id, by -> movedFolder = id to by },
                        onEditFolder = { editedFolder = it },
                        spreadsheetUrl = spreadsheetUrl,
                        spreadsheet = spreadsheet,
                        spreadsheetLoading = spreadsheetLoading,
                        spreadsheetError = spreadsheetError,
                        spreadsheetNeedsAuth = spreadsheetNeedsAuth,
                    )
                }
            }

            // Spreadsheet subtitle branches
            onNodeWithText("Загрузка данных…").performScrollTo().assertExists()
            runOnIdle {
                spreadsheetLoading = false
                spreadsheet =
                    SpreadsheetSnapshot(spreadsheetUrl, 1_700_000_000_000L, listOf(SheetTab("Лист1", listOf(listOf("A"), listOf("1")))))
                spreadsheetNeedsAuth = true
            }
            onNodeWithText("нужен вход", substring = true).performScrollTo().assertExists()
            runOnIdle { spreadsheet = null }
            onNodeWithText("Требуется вход в Google или импорт файла").performScrollTo().assertExists()
            runOnIdle {
                spreadsheetNeedsAuth = false
                spreadsheetError = "Ошибка таблицы"
            }
            onNodeWithText("Ошибка таблицы").performScrollTo().assertExists()
            runOnIdle {
                spreadsheetError = null
                spreadsheetUrl = ""
            }
            onNodeWithText("Ссылка не задана").performScrollTo().assertExists()
            runOnIdle { spreadsheetUrl = "https://docs.google.com/spreadsheets/d/y/edit" }
            onNodeWithText("Google Таблицы подключены").performScrollTo().assertExists()

            // Quick reaction menu: turn off and select emoji
            onNodeWithText("Быстрая реакция").performScrollTo().performClick()
            onNodeWithText("Выключить").performClick()
            runOnIdle { assertEquals(null, quickReaction) }
            onNodeWithText("Быстрая реакция").performScrollTo().performClick()
            onNodeWithText("🔥").performClick()
            runOnIdle { assertEquals("🔥", quickReaction) }

            // Privacy dropdowns and switches
            onNodeWithText("Поиск по номеру").performScrollTo().performClick()
            onAllNodesWithText("Контакты").onLast().performClick()
            onNodeWithText("Звонки").performScrollTo().performClick()
            onAllNodesWithText("Никто").onLast().performClick()
            onNodeWithText("Приглашения в чаты").performScrollTo().performClick()
            onAllNodesWithText("Все").onLast().performClick()
            onNodeWithText("Скрывать «в сети»").performScrollTo().performClick()
            onNodeWithText("Отметки о прочтении").performScrollTo().performClick()
            runOnIdle {
                assertEquals(Privacy.CONTACTS, privacy.searchByPhone)
                assertEquals(Privacy.NOBODY, privacy.incomingCall)
                assertEquals(Privacy.ALL, privacy.chatsInvite)
                assertTrue(privacy.hideOnline)
            }

            // SessionsSheet: loading -> empty -> populated + close others confirm
            onNodeWithText("Устройства").performScrollTo().performClick()
            runOnIdle { sessions = emptyList() }
            onNodeWithText("Список устройств недоступен").assertExists()
            runOnIdle {
                sessions =
                    listOf(
                        SessionInfo(client = "Avenarius", info = "Desktop", location = "Москва", time = 1_700_000_000_000L, current = true),
                        SessionInfo(client = "", info = "Android", location = "СПб", time = 1_699_000_000_000L, current = false),
                    )
            }
            onNodeWithText("Avenarius · это устройство").assertExists()
            onNodeWithText("Завершить все сессии, кроме текущей").performClick()
            onNodeWithText("Завершить другие сеансы?").assertExists()
            onNodeWithText("Завершить").performClick()
            runOnIdle { assertEquals(1, closedOthers) }

            // Open a new SettingsTab instance for BlackListSheet + FoldersSheet + dialogs
            runOnIdle {
                blocked = emptyList()
            }
        }

    @Test
    fun settingsTabCoversBlackListFoldersAndDialogs(): Unit =
        runSupportedComposeUiTest {
            val account = Account(userId = 100L, firstName = "Иван")
            var blocked by mutableStateOf<List<UserInfo>?>(null)
            val unblocked = mutableListOf<Long>()
            var cleared = 0
            var loggedOut = 0
            var openedAbout = 0
            val folders =
                listOf(
                    ChatFolder(id = ChatFolder.ALL_ID, title = "Все"),
                    ChatFolder(id = "f1", title = "Работа"),
                    ChatFolder(id = "f2", title = "Семья"),
                )
            var editedFolder: ChatFolder? = null
            var stage by mutableStateOf(0)

            setContent {
                AvenariusTheme(dark = false, accent = Accent.BLUE, uiScale = 1f, fontScale = 1f) {
                    if (stage == 0) {
                        SettingsTab(
                            account = account,
                            theme = ThemeMode.DARK,
                            accent = Accent.BLUE,
                            uiScale = 1f,
                            fontScale = 1f,
                            onSetAccent = {},
                            onSetUiScale = {},
                            onSetFontScale = {},
                            demoMode = false,
                            privacy = null,
                            onUpdatePrivacy = {},
                            dataCacheBytes = 0L,
                            imageCacheBytes = 0L,
                            onSetTheme = {},
                            onConfirmWebLogin = {},
                            onOpenProfile = {},
                            onEditProfile = {},
                            onOpenSaved = {},
                            onOpenAbout = { openedAbout++ },
                            onClearCache = { cleared++ },
                            onRefreshCacheSize = {},
                            onLogout = { loggedOut++ },
                            blockedUsers = blocked,
                            onUnblock = { unblocked += it.id },
                            folders = folders,
                            onEditFolder = { editedFolder = it },
                        )
                    } else {
                        SettingsTab(
                            account = account,
                            theme = ThemeMode.LIGHT,
                            accent = Accent.BLUE,
                            uiScale = 1f,
                            fontScale = 1f,
                            onSetAccent = {},
                            onSetUiScale = {},
                            onSetFontScale = {},
                            demoMode = false,
                            privacy = null,
                            onUpdatePrivacy = {},
                            dataCacheBytes = 0L,
                            imageCacheBytes = 0L,
                            onSetTheme = {},
                            onConfirmWebLogin = {},
                            onOpenProfile = {},
                            onEditProfile = {},
                            onOpenSaved = {},
                            onOpenAbout = { openedAbout++ },
                            onClearCache = { cleared++ },
                            onRefreshCacheSize = {},
                            onLogout = { loggedOut++ },
                            blockedUsers = blocked,
                            onUnblock = { unblocked += it.id },
                            folders = folders,
                            onEditFolder = { editedFolder = it },
                        )
                    }
                }
            }

            // Stage 0: BlackListSheet (null -> empty -> user + unblock)
            onNodeWithText("Чёрный список").performScrollTo().performClick()
            runOnIdle { blocked = emptyList() }
            onNodeWithText("Список пуст").assertExists()
            runOnIdle { blocked = listOf(UserInfo(55L, "Спамер", phone = "79998887766")) }
            onNodeWithText("Спамер").assertExists()
            onNodeWithText("Разблокировать").performClick()
            runOnIdle {
                assertEquals(listOf(55L), unblocked)
                stage = 1
            }

            // Stage 1: FoldersSheet + clear cache + about + logout
            onNodeWithText("Папки").performScrollTo().performClick()
            onNodeWithText("Создать папку").performClick()
            runOnIdle { assertEquals("", editedFolder?.id) }

            onNodeWithText("Очистить кэш").performScrollTo().performClick()
            onNodeWithText("Очистить").performClick()
            onNodeWithText("О программе").performScrollTo().performClick()
            onNodeWithText("Пригласить друзей").performScrollTo().performClick()
            onNodeWithText("Выйти из аккаунта").performScrollTo().performClick()
            onNodeWithText("Выйти").performClick()
            runOnIdle {
                assertEquals(1, cleared)
                assertEquals(1, openedAbout)
                assertEquals(1, loggedOut)
            }
        }

    @Test
    fun infoPageMediaFilesLinksAndVoiceTabsRenderAndHandleClicks(): Unit =
        runSupportedComposeUiTest {
            val vm = AppViewModel(Prefs(InMemoryStorage()), realClient = DemoMaxApi())
            val openedUris = mutableListOf<String>()
            val uriHandler =
                object : UriHandler {
                    override fun openUri(uri: String) {
                        openedUris += uri
                    }
                }
            val peer = UserInfo(id = 200L, name = "Алиса", phone = "79991112233", description = "Инженер")
            val chatId = 100L xor 200L
            val mediaMsg =
                Message(
                    id = "m1",
                    cid = null,
                    chatId = chatId,
                    senderId = 200L,
                    text = "",
                    time = 1_700_000_000_000L,
                    media =
                        listOf(
                            MediaAttach(MediaType.PHOTO, "https://example.com/p.jpg", width = 100, height = 100),
                            MediaAttach(
                                MediaType.VIDEO,
                                "https://example.com/v.jpg",
                                width = 100,
                                height = 100,
                                videoId = 9L,
                                durationSec = 75,
                            ),
                        ),
                )
            val fileMsg =
                Message(
                    id = "m2",
                    cid = null,
                    chatId = chatId,
                    senderId = 200L,
                    text = "",
                    time = 1_700_000_001_000L,
                    files =
                        listOf(
                            FileAttach(fileId = 11L, name = "report.pdf", size = 4096L),
                            FileAttach(fileId = 12L, name = "readme", size = 512L),
                        ),
                )
            val linkMsg1 =
                Message(
                    id = "m3",
                    cid = null,
                    chatId = chatId,
                    senderId = 200L,
                    text = "https://example.org/docs",
                    time = 1_700_000_002_000L,
                    linkPreview =
                        LinkPreview(
                            url = "https://example.org/docs",
                            title = "Документация",
                            description = "Описание",
                            imageUrl = null,
                        ),
                )
            val linkMsg2 =
                Message(
                    id = "m4",
                    cid = null,
                    chatId = chatId,
                    senderId = 200L,
                    text = "https://example.net/page",
                    time = 1_700_000_003_000L,
                    linkPreview = LinkPreview(url = "https://example.net/page", title = null, description = null, imageUrl = null),
                )
            val voiceMsg1 =
                Message(
                    id = "m5",
                    cid = null,
                    chatId = chatId,
                    senderId = 100L,
                    text = "",
                    time = 1_700_000_004_000L,
                    voice = VoiceAttach(audioId = 1L, durationSeconds = 12),
                )
            val voiceMsg2 =
                Message(
                    id = "m6",
                    cid = null,
                    chatId = chatId,
                    senderId = 200L,
                    text = "",
                    time = 1_700_000_005_000L,
                    voice = VoiceAttach(audioId = 2L, durationSeconds = 30),
                )

            var currentMedia by mutableStateOf(
                ChatMedia(chatId = chatId, kind = MediaKind.MEDIA, items = listOf(mediaMsg), loading = false, end = true),
            )
            val baseState =
                AppState(
                    account = Account(userId = 100L, firstName = "Я"),
                    viewingUser = peer,
                    contacts = mapOf(200L to "Алиса"),
                    downloadedFiles = mapOf(11L to "/tmp/report.pdf"),
                )

            setContent {
                CompositionLocalProvider(LocalUriHandler provides uriHandler) {
                    AvenariusTheme(dark = false, accent = Accent.BLUE, uiScale = 1f, fontScale = 1f) {
                        Box(Modifier.width(380.dp)) {
                            UserScreen(state = baseState.copy(infoMedia = currentMedia), vm = vm)
                        }
                    }
                }
            }

            // Media tab
            val list = onNode(hasScrollToIndexAction())
            onNodeWithText("Медиа").performClick()
            list.performScrollToNode(hasText("1:15", substring = true))
            onNodeWithContentDescription("Видео").assertExists()

            // Files tab
            runOnIdle {
                currentMedia = ChatMedia(chatId = chatId, kind = MediaKind.FILES, items = listOf(fileMsg), loading = false, end = true)
            }
            onNodeWithText("Файлы").performClick()
            list.performScrollToNode(hasText("readme"))
            onNodeWithText("report.pdf").assertExists()
            onNodeWithText("readme").assertExists()
            onNodeWithText("FILE").assertExists()

            // Links tab
            runOnIdle {
                currentMedia =
                    ChatMedia(chatId = chatId, kind = MediaKind.LINKS, items = listOf(linkMsg1, linkMsg2), loading = false, end = true)
            }
            onNodeWithText("Ссылки").performClick()
            list.performScrollToNode(hasText("Документация"))
            onNodeWithText("Документация").performClick()
            list.performScrollToNode(hasText("example.net"))
            onNodeWithText("example.net").assertExists()
            runOnIdle { assertTrue("https://example.org/docs" in openedUris) }

            // Voice tab
            runOnIdle {
                currentMedia =
                    ChatMedia(chatId = chatId, kind = MediaKind.VOICE, items = listOf(voiceMsg1, voiceMsg2), loading = false, end = true)
            }
            onNodeWithText("Голосовые").performClick()
            list.performScrollToNode(hasText("Алиса · 0:30"))
            onNodeWithText("Вы · 0:12").assertExists()
            onNodeWithText("Алиса · 0:30").assertExists()
        }

    @Test
    fun chatTopBarComposerAndOverlaysCoverInteractiveBranches(): Unit =
        runSupportedComposeUiTest {
            val dummyContent =
                object : MediaContent {
                    override val size: Long = 3L
                    override val previewModel: Any? = null

                    override fun openChannel(): ByteReadChannel = ByteReadChannel(byteArrayOf(1, 2, 3))
                }
            val msg1 =
                Message(
                    id = "m1",
                    cid = 1L,
                    chatId = 100L,
                    senderId = 10L,
                    text = "Первое сообщение",
                    time = 1_700_000_000_000L,
                    reactions = listOf(Reaction("👍", 2, mine = true)),
                )
            val msg2 = Message(id = "m2", cid = 2L, chatId = 100L, senderId = 20L, text = "Второе", time = 1_700_000_010_000L)
            val dialogChat =
                Chat(
                    id = 100L,
                    title = "Алиса",
                    lastMessageText = "Второе",
                    lastEventTime = 1_700_000_010_000L,
                    isDialog = true,
                    official = true,
                    pinnedMessage = msg1,
                )
            val readOnlyGroup =
                Chat(
                    id = 200L,
                    title = "Объявления",
                    lastMessageText = null,
                    lastEventTime = 1L,
                    isDialog = false,
                    isChannel = false,
                    canWrite = false,
                )
            val readOnlyChannel =
                Chat(
                    id = 300L,
                    title = "Канал",
                    lastMessageText = null,
                    lastEventTime = 1L,
                    isDialog = false,
                    isChannel = true,
                    canWrite = false,
                    muted = false,
                )

            val events = mutableListOf<String>()
            var mode by mutableStateOf(0)
            var recording by mutableStateOf(false)
            var emojiOpen by mutableStateOf(false)
            var composerChat by mutableStateOf<Chat?>(dialogChat)
            var editingMsg by mutableStateOf<Message?>(null)
            var replyingMsg by mutableStateOf<Message?>(msg2)
            var pendingList by mutableStateOf(listOf(PickedMedia(dummyContent, "image/jpeg", "pic.jpg", PickedKind.PHOTO)))
            var sendingAttach by mutableStateOf(false)
            var overlayStage by mutableStateOf(0)
            var addPrompt: AddContactPrompt? = null

            val fakeRecorder =
                object : VoiceRecording {
                    override fun start() {
                        events += "recStart"
                    }

                    override fun stop() {
                        events += "recStop"
                    }

                    override fun cancel() {
                        events += "recCancel"
                    }
                }

            val fieldState = mutableStateOf(TextFieldValue("Привет мир", TextRange(0, 6)))
            setContent {
                val clipboard = LocalClipboardManager.current
                val spansState = remember { mutableStateOf<List<TextSpan>>(emptyList()) }
                val focus = remember { FocusRequester() }
                val interactions = remember { MutableInteractionSource() }

                AvenariusTheme(dark = false, accent = Accent.BLUE, uiScale = 1f, fontScale = 1f) {
                    when (mode) {
                        0 -> {
                            ChatTopBarSection(
                                chat = dialogChat,
                                messages = listOf(msg1, msg2),
                                isDialog = true,
                                isSaved = false,
                                isService = false,
                                otherUserId = 20L,
                                headingAvatar = null,
                                onlineUsers = setOf(20L),
                                presence = mapOf(20L to Presence(userId = 20L, online = true, seen = 1_700_000_000L)),
                                peerDistrict = "Центральный",
                                connecting = null,
                                typingText = null,
                                contacts = mapOf(20L to "Алиса"),
                                contactIds = emptySet(),
                                selecting = false,
                                selected = emptySet(),
                                onClearSelection = {},
                                onSetDeleteTargets = {},
                                onForwardMany = {},
                                clipboard = clipboard,
                                searchOpen = false,
                                searchQuery = "",
                                matchesCount = 0,
                                matchesLastIndex = -1,
                                searchPos = 0,
                                loadingOlder = false,
                                onOpenSearch = { events += "openSearch" },
                                onCloseSearch = {},
                                onSearchQueryChange = {},
                                onStepOlder = {},
                                onStepNewer = {},
                                onBack = { events += "back" },
                                onOpenGroup = {},
                                onOpenUser = { events += "user:$it" },
                                onStartCall = { id, video -> events += "call:$id:$video" },
                                onToggleMute = { events += "mute" },
                                onAddContactPrompt = { addPrompt = it },
                                spreadsheet = null,
                                spreadsheetUrl = "https://docs.google.com/spreadsheets/d/1/edit",
                                spreadsheetMatches = emptyList(),
                                hideSpreadsheetBar = false,
                                onShowSpreadsheet = { events += "sheet" },
                                onHideSpreadsheetBar = {},
                                onConfirmClear = { events += "clear" },
                                onConfirmAction = { events += "deleteChat" },
                                jumpTo = { false },
                                onShowPinned = { events += "showPinned" },
                            )
                        }

                        1 -> {
                            ChatTopBarSection(
                                chat = dialogChat,
                                messages = listOf(msg1, msg2),
                                isDialog = true,
                                isSaved = false,
                                isService = false,
                                otherUserId = 20L,
                                headingAvatar = null,
                                onlineUsers = emptySet(),
                                presence = emptyMap(),
                                connecting = null,
                                typingText = null,
                                contacts = emptyMap(),
                                contactIds = emptySet(),
                                selecting = true,
                                selected = setOf("m1"),
                                onClearSelection = { events += "clearSel" },
                                onSetDeleteTargets = { events += "delTargets:${it.size}" },
                                onForwardMany = { events += "fwdMany:${it.size}" },
                                clipboard = clipboard,
                                searchOpen = false,
                                searchQuery = "",
                                matchesCount = 0,
                                matchesLastIndex = -1,
                                searchPos = 0,
                                loadingOlder = false,
                                onOpenSearch = {},
                                onCloseSearch = {},
                                onSearchQueryChange = {},
                                onStepOlder = {},
                                onStepNewer = {},
                                onBack = {},
                                onOpenGroup = {},
                                onOpenUser = {},
                                onStartCall = { _, _ -> },
                                onToggleMute = {},
                                onAddContactPrompt = {},
                                spreadsheet = null,
                                spreadsheetUrl = "",
                                spreadsheetMatches = emptyList(),
                                hideSpreadsheetBar = false,
                                onShowSpreadsheet = {},
                                onHideSpreadsheetBar = {},
                                onConfirmClear = {},
                                onConfirmAction = {},
                                jumpTo = { false },
                                onShowPinned = {},
                            )
                        }

                        2 -> {
                            ChatComposerSection(
                                chat = composerChat,
                                myId = 10L,
                                contacts = mapOf(20L to "Алиса"),
                                fieldState = fieldState,
                                draftSpansState = spansState,
                                editing = editingMsg,
                                replyingTo = replyingMsg,
                                pending = pendingList,
                                sendingAttachment = sendingAttach,
                                sendOnEnter = true,
                                emojiOpen = emojiOpen,
                                recording = recording,
                                recentEmojis = listOf("🔥"),
                                composerFocus = focus,
                                composerInteractions = interactions,
                                recorder = fakeRecorder,
                                recordVideoNote = { events += "videoNote" },
                                onToggleMute = { events += "channelMute" },
                                onUpdateDraft = { fieldState.value = it },
                                onCancelEdit = { editingMsg = null },
                                onCancelReply = { replyingMsg = null },
                                onRemovePending = { pendingList = emptyList() },
                                onOpenAttachMenu = { events += "attach" },
                                onSetEmojiOpen = { emojiOpen = it },
                                onSetRecording = { recording = it },
                                onSubmit = { events += "submit" },
                                onOpenStickerPanel = { events += "stickers" },
                                onEmojiUsed = { events += "emoji:$it" },
                            )
                        }

                        else -> {
                            ChatOverlaysAndDialogs(
                                chat = dialogChat,
                                messages = listOf(msg1, msg2),
                                myId = 10L,
                                isDialog = overlayStage != 0,
                                menuTarget = if (overlayStage == 0) msg1 else null,
                                onDismissMenu = { events += "dismissMenu" },
                                onPinFromMenu = { _, pin -> events += "pin:$pin" },
                                readMarks = mapOf(20L to 1_700_000_005_000L),
                                reactionsMenu = emptyList(),
                                onSelectMessage = { events += "select:$it" },
                                onReactFromMenu = { _, e -> events += "react:$e" },
                                onReplyFromMenu = { events += "reply" },
                                onForwardFromMenu = { events += "forward" },
                                onEditFromMenu = { events += "edit" },
                                onDeleteFromMenu = { events += "delete" },
                                onShowReadByFromMenu = { events += "readBy" },
                                onShowReactionsFromMenu = { events += "reactions" },
                                reactionsMessageId = if (overlayStage == 1) "m1" else null,
                                reactedBy = mapOf("👍" to listOf(20L)),
                                readerInfo = { UserInfo(it, "Участник $it") },
                                onCloseReactions = { events += "closeReactions" },
                                onOpenUser = { events += "openUser:$it" },
                                readingMessageId = if (overlayStage == 2) "m1" else null,
                                readMarksLoading = false,
                                onCloseReadBy = { events += "closeReadBy" },
                                showPinned = overlayStage == 3,
                                onDismissPinned = { events += "dismissPinned" },
                                onLinkClick = { false },
                                deleteTargets = if (overlayStage == 4) listOf(msg1, msg2) else emptyList(),
                                onDismissDelete = { events += "dismissDelete" },
                                onConfirmDeleteMany = { t, forAll -> events += "confirmDel:${t.size}:$forAll" },
                                confirmAction = overlayStage == 5,
                                onDismissConfirmAction = { events += "dismissConfirm" },
                                onLeaveGroup = { events += "leaveGroup" },
                                onDeleteChat = { events += "confirmDeleteChat" },
                            )
                        }
                    }
                }
            }

            // Mode 0: ChatTopBarSection normal + menu + pinned
            onNodeWithText("Центральный · в сети").assertExists()
            onNodeWithContentDescription("Аудиозвонок").performClick()
            onNodeWithContentDescription("Видеозвонок").performClick()
            onNodeWithText("Закреплённое сообщение").performClick()
            onNodeWithContentDescription("Меню").performClick()
            onNodeWithText("Добавить в контакты").performClick()
            onNodeWithContentDescription("Меню").performClick()
            onNodeWithText("Поиск").performClick()
            onNodeWithContentDescription("Меню").performClick()
            onNodeWithText("Таблица данных").performClick()
            onNodeWithContentDescription("Меню").performClick()
            onNodeWithText("Отключить уведомления").performClick()
            onNodeWithContentDescription("Меню").performClick()
            onNodeWithText("Стереть переписку").performClick()
            onNodeWithContentDescription("Меню").performClick()
            onNodeWithText("Удалить чат").performClick()
            runOnIdle {
                assertEquals(20L, addPrompt?.userId)
                assertTrue(
                    listOf("call:20:false", "call:20:true", "showPinned", "openSearch", "sheet", "mute", "clear", "deleteChat").all {
                        it in
                            events
                    },
                )
                mode = 1
            }

            // Mode 1: ChatTopBarSection selecting
            onNodeWithContentDescription("Копировать").performClick()
            onNodeWithContentDescription("Переслать").performClick()
            onNodeWithContentDescription("Удалить").performClick()
            runOnIdle {
                assertTrue(listOf("clearSel", "fwdMany:1", "delTargets:1").all { it in events })
                mode = 2
            }

            // Mode 2: ChatComposerSection (pending, reply, emoji, stickers, formatBar, recording, read-only)
            onNodeWithContentDescription("Эмодзи").performClick()
            onNodeWithText("Стикеры").performClick()
            onNodeWithContentDescription("Клавиатура").performClick()
            onNodeWithContentDescription("Прикрепить").performClick()
            runOnIdle {
                pendingList = emptyList()
                fieldState.value = TextFieldValue("Привет мир", TextRange(0, 6))
            }
            onNodeWithText("Ж").performClick()
            onNodeWithContentDescription("Отправить").performClick()
            runOnIdle { recording = true }
            onNodeWithText("Идёт запись…").assertExists()
            onNodeWithContentDescription("Отправить").performClick()
            onNodeWithContentDescription("Отменить запись").performClick()
            runOnIdle {
                recording = false
                editingMsg = msg1
                sendingAttach = true
            }
            runOnIdle {
                sendingAttach = false
                composerChat = readOnlyGroup
            }
            onNodeWithText("Писать в этот чат могут только администраторы").assertExists()
            runOnIdle { composerChat = readOnlyChannel }
            onNodeWithText("Отключить уведомления").performClick()
            runOnIdle {
                assertTrue(listOf("stickers", "attach", "submit", "recStop", "recCancel", "channelMute").all { it in events })
                mode = 3
            }

            // Mode 3: ChatOverlaysAndDialogs stages
            onNodeWithText("Кто прочитал (1)").performClick()
            runOnIdle { overlayStage = 1 }
            onNodeWithText("Участник 20").performClick()
            runOnIdle { overlayStage = 2 }
            onNodeWithText("Участник 20").performClick()
            runOnIdle { overlayStage = 3 }
            onNodeWithText("Закреплённое сообщение").assertExists()
            onNodeWithText("Закрыть").performClick()
            runOnIdle { overlayStage = 4 }
            onNodeWithText("Удалить 2 сообщения?").assertExists()
            onNodeWithText("Удалить у меня").performClick()
            runOnIdle { overlayStage = 5 }
            onNodeWithText("Удалить чат?").assertExists()
            onNodeWithText("Удалить").performClick()
            runOnIdle {
                assertTrue(
                    listOf("readBy", "openUser:20", "dismissPinned", "confirmDel:2:false", "confirmDeleteChat").all { it in events },
                )
            }
        }
}
