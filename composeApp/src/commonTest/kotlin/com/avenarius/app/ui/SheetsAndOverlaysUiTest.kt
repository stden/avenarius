package com.avenarius.app.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.avenarius.app.data.SheetTab
import com.avenarius.app.data.SpreadsheetMatch
import com.avenarius.app.data.SpreadsheetSnapshot
import com.avenarius.app.model.Chat
import com.avenarius.app.model.ChatFolder
import com.avenarius.app.model.MediaContent
import com.avenarius.app.model.Message
import com.avenarius.app.model.PendingAttach
import com.avenarius.app.model.PickedKind
import com.avenarius.app.model.PickedMedia
import com.avenarius.app.model.TextSpan
import com.avenarius.app.model.UploadState
import com.avenarius.app.model.UserInfo
import com.avenarius.app.ui.screens.AttachSheet
import com.avenarius.app.ui.screens.ChatSearchBar
import com.avenarius.app.ui.screens.EditChatSheet
import com.avenarius.app.ui.screens.FloatingDateChip
import com.avenarius.app.ui.screens.FolderActionsSheet
import com.avenarius.app.ui.screens.FolderEditorSheet
import com.avenarius.app.ui.screens.FolderPickSheet
import com.avenarius.app.ui.screens.FoldersSheet
import com.avenarius.app.ui.screens.FormatBar
import com.avenarius.app.ui.screens.JumpToLatestButton
import com.avenarius.app.ui.screens.MediaViewerOverlay
import com.avenarius.app.ui.screens.PendingAction
import com.avenarius.app.ui.screens.PendingThumbnail
import com.avenarius.app.ui.screens.PhotoPicker
import com.avenarius.app.ui.screens.PinnedBar
import com.avenarius.app.ui.screens.ReactionsSheet
import com.avenarius.app.ui.screens.ReadBySheet
import com.avenarius.app.ui.screens.RecordingDot
import com.avenarius.app.ui.screens.RecordingTimerText
import com.avenarius.app.ui.screens.SelectionBar
import com.avenarius.app.ui.screens.SpreadsheetContextBar
import com.avenarius.app.ui.screens.SpreadsheetSheet
import com.avenarius.app.ui.screens.followAppended
import com.avenarius.app.ui.screens.listKey
import com.avenarius.app.ui.screens.olderPrepended
import com.avenarius.app.ui.screens.spansShown
import com.avenarius.app.ui.theme.Accent
import com.avenarius.app.ui.theme.AvenariusTheme
import io.ktor.utils.io.ByteReadChannel
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class SheetsAndOverlaysUiTest {
    @BeforeTest
    fun setUp() = ensureBuildFingerprint()

    @Test
    fun editChatSheetCoversGroupOptionsRevokeLinkAndChannelMode(): Unit =
        runSupportedComposeUiTest {
            val group =
                Chat(
                    id = 10L,
                    title = "Команда",
                    description = "Старое описание",
                    lastMessageText = null,
                    lastEventTime = 1L,
                    isDialog = false,
                    isChannel = false,
                    link = "https://max.ru/join/abc123",
                    options = setOf("ALL_CAN_PIN_MESSAGE"),
                )
            val channel =
                Chat(
                    id = 20L,
                    title = "Новости",
                    description = null,
                    lastMessageText = null,
                    lastEventTime = 2L,
                    isDialog = false,
                    isChannel = true,
                    link = "https://max.ru/public_news",
                )
            var currentChat by mutableStateOf(group)
            var savedTitle = ""
            var savedDesc = ""
            var savedOptions: Map<String, Boolean> = emptyMap()
            var revoked = 0
            var pickedClicks = 0

            val dummyContent =
                object : MediaContent {
                    override val size: Long = 3L
                    override val previewModel: Any? = null

                    override fun openChannel(): ByteReadChannel = ByteReadChannel(byteArrayOf(1, 2, 3))
                }

            var showSheet by mutableStateOf(true)
            setContent {
                AvenariusTheme(dark = false, accent = Accent.BLUE, uiScale = 1f, fontScale = 1f) {
                    if (showSheet) {
                        EditChatSheet(
                            chat = currentChat,
                            onSave = { _, title, desc, _, opts ->
                                savedTitle = title
                                savedDesc = desc
                                savedOptions = opts
                            },
                            onRevokeLink = { revoked++ },
                            onDismiss = {},
                        )
                    } else {
                        Column {
                            PhotoPicker(
                                picked = PickedMedia(dummyContent, "image/jpeg", "a.jpg", PickedKind.PHOTO),
                                currentUrl = null,
                                name = "A",
                                size = 48.dp,
                                onPick = { pickedClicks++ },
                            )
                            PhotoPicker(
                                picked = null,
                                currentUrl = null,
                                name = "Б",
                                size = 48.dp,
                                onPick = { pickedClicks++ },
                                showInitialsFallback = true,
                            )
                        }
                    }
                }
            }

            onNodeWithText("Группа").assertExists()
            onNodeWithText("Все могут закреплять сообщения").performScrollTo().performClick()
            onNodeWithText("Звонить в группу могут только админы").performScrollTo().performClick()

            val inputs = onAllNodes(hasSetTextAction())
            inputs[0].performScrollTo().performTextReplacement("Обновлённая команда")
            inputs[1].performScrollTo().performTextReplacement("Новое описание")

            onNodeWithText("Сбросить ссылку").performScrollTo().performClick()
            onNodeWithText("Сбросить ссылку?").assertExists()
            onNodeWithText("Сбросить").performClick()

            onNodeWithText("Сохранить").performScrollTo().performClick()
            runOnIdle {
                assertEquals("Обновлённая команда", savedTitle)
                assertEquals("Новое описание", savedDesc)
                assertEquals(false, savedOptions["ALL_CAN_PIN_MESSAGE"])
                assertEquals(true, savedOptions["ONLY_ADMIN_CAN_CALL"])
                assertEquals(1, revoked)
                currentChat = channel
            }

            onNodeWithText("Канал").assertExists()
            runOnIdle { showSheet = false }
            onNodeWithContentDescription("Фото").performClick()
            runOnIdle { assertEquals(1, pickedClicks) }
        }

    @Test
    fun folderSheetsCoverActionsPickReorderAndEditorFlows(): Unit =
        runSupportedComposeUiTest {
            val fAll = ChatFolder(id = ChatFolder.ALL_ID, title = "Все")
            val fWork =
                ChatFolder(
                    id = "work",
                    title = "Работа",
                    include = listOf(1L),
                    filters = JsonArray(listOf(JsonPrimitive(2))),
                )
            val fFriends = ChatFolder(id = "friends", title = "Друзья", include = emptyList())
            val chats =
                listOf(
                    Chat(id = 1L, title = "Алиса", lastMessageText = null, lastEventTime = 1L, isDialog = true),
                    Chat(id = 2L, title = "Борис", lastMessageText = null, lastEventTime = 2L, isDialog = true),
                )

            var stage by mutableStateOf(0)
            var edited = 0
            var deleted = 0
            val toggled = mutableListOf<String>()
            val moves = mutableListOf<Pair<String, Int>>()
            var openedFolder: String? = null
            var createdClicks = 0
            var savedEditor: Pair<String, List<Long>>? = null

            setContent {
                AvenariusTheme(dark = false, accent = Accent.BLUE, uiScale = 1f, fontScale = 1f) {
                    when (stage) {
                        0 -> {
                            FolderActionsSheet(
                                folder = fWork,
                                onDismiss = {},
                                onEdit = { edited++ },
                                onDelete = { deleted++ },
                            )
                        }

                        1 -> {
                            FolderPickSheet(
                                chat = chats[0],
                                folders = listOf(fWork, fFriends),
                                onToggle = { toggled += it.id },
                                onDismiss = {},
                            )
                        }

                        2 -> {
                            FoldersSheet(
                                folders = listOf(fAll, fWork, fFriends),
                                onMove = { id, by -> moves += id to by },
                                onOpen = { openedFolder = it.id },
                                onCreate = { createdClicks++ },
                                onDismiss = {},
                            )
                        }

                        3 -> {
                            FolderEditorSheet(
                                folder = fWork,
                                chats = chats,
                                avatarOf = { null },
                                onSave = { t, ids -> savedEditor = t to ids },
                                onDelete = { deleted++ },
                                onDismiss = {},
                            )
                        }

                        else -> {
                            FolderEditorSheet(
                                folder = ChatFolder(id = "", title = ""),
                                chats = chats,
                                avatarOf = { null },
                                onSave = { t, ids -> savedEditor = t to ids },
                                onDelete = null,
                                onDismiss = {},
                            )
                        }
                    }
                }
            }

            // Stage 0: FolderActionsSheet
            onNodeWithText("Настроить папку").performClick()
            onNodeWithText("Удалить папку").performClick()
            onNodeWithText("Удалить папку «Работа»?").assertExists()
            onNodeWithText("Удалить").performClick()
            runOnIdle {
                assertEquals(1, edited)
                assertEquals(1, deleted)
                stage = 1
            }

            // Stage 1: FolderPickSheet
            onNodeWithText("Добавить в папку").assertExists()
            onNodeWithText("Работа").performClick()
            onNodeWithText("Друзья").performClick()
            runOnIdle {
                assertEquals(listOf("work", "friends"), toggled)
                stage = 2
            }

            // Stage 2: FoldersSheet
            onNodeWithText("Папки").assertExists()
            onNodeWithText("Все").assertExists()
            onAllNodesWithContentDescription("Ниже")[0].performClick()
            onAllNodesWithContentDescription("Выше")[1].performClick()
            onNodeWithText("Работа").performClick()
            onNodeWithText("Создать папку").performClick()
            runOnIdle {
                assertEquals(listOf("work" to 1, "friends" to -1), moves)
                assertEquals("work", openedFolder)
                assertEquals(1, createdClicks)
                stage = 3
            }

            // Stage 3: FolderEditorSheet (existing folder with filterIds + search + delete)
            onNodeWithText("Кроме отмеченных, в папку попадают чаты по её правилам.").assertExists()
            val editInputs = onAllNodes(hasSetTextAction())
            editInputs[0].performTextReplacement("Офис")
            editInputs[1].performTextReplacement("Бор")
            onNodeWithText("Борис").performClick()
            onNodeWithText("Сохранить").performClick()
            onNodeWithText("Удалить папку").performClick()
            onNodeWithText("Удалить").performClick()
            runOnIdle {
                assertEquals("Офис", savedEditor?.first)
                assertEquals(setOf(1L, 2L), savedEditor?.second?.toSet())
                assertEquals(2, deleted)
                stage = 4
            }

            // Stage 4: FolderEditorSheet (new folder)
            onNodeWithText("Новая папка").assertExists()
            onNodeWithText("Создать папку").assertIsNotEnabled()
            val newInputs = onAllNodes(hasSetTextAction())
            newInputs[0].performTextReplacement("Важное")
            onNodeWithText("Алиса").performClick()
            onNodeWithText("Создать папку").assertIsEnabled().performClick()
            runOnIdle {
                assertEquals("Важное", savedEditor?.first)
                assertEquals(listOf(1L), savedEditor?.second)
            }
        }

    @Test
    fun spreadsheetSheetCoversAllStatesSearchImportAndRowActions(): Unit =
        runSupportedComposeUiTest {
            val openedUris = mutableListOf<String>()
            val uriHandler =
                object : UriHandler {
                    override fun openUri(uri: String) {
                        openedUris += uri
                    }
                }
            val snapshot =
                SpreadsheetSnapshot(
                    sourceUrl = "https://docs.google.com/spreadsheets/d/demo/edit",
                    fetchedAt = 1_700_000_000_000L,
                    sheets =
                        listOf(
                            SheetTab(
                                name = "Координаторы",
                                rows =
                                    listOf(
                                        listOf("ФИО", "Телефон", "Школа"),
                                        listOf("Иванов Иван", "+79991112233", "Школа 1"),
                                        listOf("Петрова Анна", "+79994445566", "Школа 2"),
                                    ),
                            ),
                            SheetTab(
                                name = "Резерв",
                                rows =
                                    listOf(
                                        listOf("Школа", "Заметка"),
                                        listOf("Школа", "Только заголовок"),
                                    ),
                            ),
                        ),
                )
            val contextMatch =
                SpreadsheetMatch(
                    sheetName = "Координаторы",
                    rowNumber = 2,
                    headers = listOf("ФИО", "Телефон", "Школа"),
                    cells = listOf("Иванов Иван", "+79991112233", "Школа 1"),
                )

            var url by mutableStateOf("https://docs.google.com/spreadsheets/d/demo/edit")
            var currentSnapshot by mutableStateOf<SpreadsheetSnapshot?>(snapshot)
            var loading by mutableStateOf(false)
            var error by mutableStateOf<String?>("Сбой сети")
            var needsAuth by mutableStateOf(false)
            var existingPhones by mutableStateOf(emptySet<String>())
            var importProgress by mutableStateOf<SpreadsheetContactImportProgress?>(null)
            var contextMatches by mutableStateOf(listOf(contextMatch))

            val savedUrls = mutableListOf<String>()
            var refreshed = 0
            val insertedDrafts = mutableListOf<String>()
            val startedChats = mutableListOf<String>()
            val addedContacts = mutableListOf<Triple<String, String, String>>()
            val importedBatches = mutableListOf<Pair<String, Int>>()
            var cancelledImport = 0
            var dismissed = 0

            setContent {
                CompositionLocalProvider(LocalUriHandler provides uriHandler) {
                    AvenariusTheme(dark = false, accent = Accent.BLUE, uiScale = 1f, fontScale = 1f) {
                        SpreadsheetSheet(
                            spreadsheetUrl = url,
                            spreadsheet = currentSnapshot,
                            loading = loading,
                            error = error,
                            needsAuth = needsAuth,
                            showUrlEditorByDefault = false,
                            contextMatches = contextMatches,
                            onSaveUrl = { savedUrls += it },
                            onRefresh = { refreshed++ },
                            onInsertToDraft = { insertedDrafts += it },
                            onStartChatByPhone = { startedChats += it },
                            onAddContactByPhone = { p, f, l -> addedContacts += Triple(p, f, l) },
                            existingContactPhones = existingPhones,
                            contactImportProgress = importProgress,
                            onImportSheetContacts = { entries, label -> importedBatches += label to entries.size },
                            onCancelContactImport = { cancelledImport++ },
                            onDismiss = { dismissed++ },
                        )
                    }
                }
            }

            mainClock.advanceTimeBy(300)
            waitForIdle()

            // Verify error banner, context match card actions (copy, save contact, message, insert)
            onNodeWithText("Сбой сети").assertExists()
            onNodeWithText("Координаторы · строка #2").performClick()
            onNodeWithText("Скопировано: строка #2 (Координаторы)").assertExists()
            onNodeWithText("В контакты").performClick()
            onNodeWithText("Написать").performClick()
            onNodeWithText("В черновик").performClick()
            runOnIdle {
                assertEquals(1, addedContacts.size)
                assertEquals(1, startedChats.size)
                assertEquals(1, insertedDrafts.size)
                assertEquals(2, dismissed)
            }

            // Toggle URL editor, open browser, refresh, edit URL, save, clear
            onNodeWithContentDescription("Ссылка на таблицу").performClick()
            onNodeWithContentDescription("Открыть в браузере").performClick()
            onNodeWithContentDescription("Обновить таблицу").performClick()
            val inputs = onAllNodes(hasSetTextAction())
            inputs[0].performTextReplacement("https://docs.google.com/spreadsheets/d/other/edit")
            onNodeWithText("Сохранить и загрузить").performClick()
            onNodeWithText("Очистить").performClick()
            runOnIdle {
                assertTrue(openedUris.isNotEmpty())
                assertEquals(1, refreshed)
                assertTrue("https://docs.google.com/spreadsheets/d/other/edit" in savedUrls)
                assertTrue("" in savedUrls)
            }

            // Switch to "Все листы" chip to trigger coordinators import & all contacts import
            onNodeWithText("Все листы").performClick()
            mainClock.advanceTimeBy(300)
            waitForIdle()
            onNodeWithText("Добавить из «Координаторы»").performClick()
            mainClock.advanceTimeBy(300)
            waitForIdle()
            onNodeWithText("Все листы").performClick()
            mainClock.advanceTimeBy(300)
            waitForIdle()
            onNodeWithText("Добавить все контакты (2)").performClick()
            runOnIdle {
                assertTrue(importedBatches.any { it.first == "Координаторы" && it.second == 2 })
                assertTrue(importedBatches.any { it.first == "Все листы" && it.second == 2 })
            }

            // Switch to "Резерв" tab (row where header == value) and test empty search result
            onNodeWithText("Резерв").performClick()
            mainClock.advanceTimeBy(300)
            waitForIdle()
            onNodeWithText("Только заголовок", substring = true).assertExists()

            val searchInputs = onAllNodes(hasSetTextAction())
            searchInputs.onLast().performTextReplacement("НесуществующийЗапросXYZ")
            mainClock.advanceTimeBy(300)
            waitForIdle()
            onNodeWithText("Ничего не найдено").assertExists()

            // Return to context chip & test in-progress import banner with rate limit + cancel
            onNodeWithText("По переписке (1)").performClick()
            runOnIdle {
                importProgress =
                    SpreadsheetContactImportProgress(
                        sheetLabel = "Координаторы",
                        processed = 1,
                        total = 2,
                        added = 1,
                        waitingForRateLimit = true,
                        finished = false,
                    )
            }
            mainClock.advanceTimeBy(300)
            waitForIdle()
            onNodeWithText("пауза антиспам MAX", substring = true).assertExists()
            onNodeWithText("Стоп").performClick()
            runOnIdle {
                assertEquals(1, cancelledImport)
                importProgress =
                    SpreadsheetContactImportProgress(
                        sheetLabel = "Координаторы",
                        processed = 2,
                        total = 2,
                        added = 2,
                        finished = true,
                        summaryMessage = "Импорт завершён: 2",
                    )
                existingPhones = setOf("+79991112233", "+79994445566")
                needsAuth = true
            }
            mainClock.advanceTimeBy(300)
            waitForIdle()
            onNodeWithText("Требуется доступ к таблице").assertExists()
            onNodeWithText("Импорт завершён: 2").assertExists()
            onNodeWithText("уже в ваших контактах", substring = true).assertExists()

            // Test loading + empty snapshot states
            runOnIdle {
                needsAuth = false
                loading = true
                currentSnapshot = null
                contextMatches = emptyList()
            }
            onNodeWithText("Синхронизация таблицы…").assertExists()
            runOnIdle {
                loading = false
                url = ""
            }
            onNodeWithText("Ссылка на таблицу не указана").assertExists()
        }

    @Test
    fun chatSheetsAndOverlaysWidgetsCoverAllBranches(): Unit =
        runSupportedComposeUiTest {
            val users =
                mapOf(
                    1L to UserInfo(1L, "Я"),
                    2L to UserInfo(2L, "Алиса"),
                    3L to UserInfo(3L, "Борис"),
                )
            val msg = Message(id = "m1", cid = 11L, chatId = 100L, senderId = 2L, text = "Привет\nмир", time = 1_700_000_000_000L)
            val match1 = SpreadsheetMatch("Лист1", 2, listOf("ФИО"), listOf("Алиса"))
            val match2 = SpreadsheetMatch("Лист1", 3, listOf("ФИО"), listOf("Борис"))

            // Pure helper functions in ChatSheetsAndOverlays.kt
            assertEquals("m1", msg.listKey())
            assertEquals(11L, msg.copy(id = null).listKey())
            assertEquals(msg.time, msg.copy(id = null, cid = null).listKey())
            assertTrue(followAppended(mine = true, lastVisible = 0, prevSize = 10))
            assertTrue(followAppended(mine = false, lastVisible = 8, prevSize = 10))
            assertFalse(followAppended(mine = false, lastVisible = 5, prevSize = 10))
            assertTrue(olderPrepended(firstKey = "m0", anchorKey = "m1"))
            assertFalse(olderPrepended(firstKey = "m1", anchorKey = "m1"))
            assertFalse(olderPrepended(firstKey = "m0", anchorKey = null))

            assertEquals(VisualTransformation.None, spansShown(emptyList()))
            val transformed =
                spansShown(listOf(TextSpan("STRONG", 0, 6), TextSpan("UNKNOWN", 0, 3)))
                    .filter(AnnotatedString("Привет"))
            assertEquals(1, transformed.text.spanStyles.size)

            var stage by mutableStateOf(0)
            var openedUser = -1L
            val actions = mutableListOf<String>()

            setContent {
                AvenariusTheme(dark = false, accent = Accent.BLUE, uiScale = 1f, fontScale = 1f) {
                    when (stage) {
                        0 -> {
                            ReactionsSheet(
                                byEmoji = null,
                                myId = 1L,
                                userInfo = { users[it] ?: UserInfo(it, "U$it") },
                                onDismiss = {},
                                onOpenUser = { openedUser = it },
                            )
                        }

                        1 -> {
                            ReactionsSheet(
                                byEmoji = mapOf("👍" to listOf(1L, 2L), "🔥" to listOf(3L)),
                                myId = 1L,
                                userInfo = { users[it] ?: UserInfo(it, "U$it") },
                                onDismiss = {},
                                onOpenUser = { openedUser = it },
                            )
                        }

                        2 -> {
                            ReadBySheet(
                                readers = emptyList(),
                                totalMembers = 5,
                                loading = true,
                                onDismiss = {},
                                onOpenUser = { openedUser = it },
                            )
                        }

                        3 -> {
                            ReadBySheet(
                                readers = emptyList(),
                                totalMembers = 0,
                                loading = false,
                                onDismiss = {},
                                onOpenUser = { openedUser = it },
                            )
                        }

                        4 -> {
                            ReadBySheet(
                                readers = listOf(users[2L]!!, users[3L]!!),
                                totalMembers = 5,
                                loading = false,
                                onDismiss = {},
                                onOpenUser = { openedUser = it },
                            )
                        }

                        5 -> {
                            Column {
                                ChatSearchBar(
                                    query = "тест",
                                    onQuery = { actions += "q:$it" },
                                    position = "1 / 3",
                                    nothingFound = false,
                                    loading = true,
                                    onOlder = { actions += "older" },
                                    onNewer = { actions += "newer" },
                                    onClose = { actions += "closeSearch" },
                                )
                                ChatSearchBar(
                                    query = "нет",
                                    onQuery = {},
                                    position = null,
                                    nothingFound = true,
                                    loading = false,
                                    onOlder = {},
                                    onNewer = {},
                                    onClose = {},
                                )
                                FormatBar { actions += "fmt:$it" }
                                RecordingDot()
                                RecordingTimerText(Color.Red)
                                PinnedBar(msg) { actions += "pinned" }
                                SpreadsheetContextBar(
                                    matches = listOf(match1),
                                    onClick = { actions += "ctx1" },
                                    onDismiss = { actions += "ctxDismiss" },
                                )
                                SpreadsheetContextBar(
                                    matches = listOf(match1, match2),
                                    onClick = { actions += "ctx2" },
                                    onDismiss = {},
                                )
                                SelectionBar(
                                    count = 2,
                                    onClose = { actions += "selClose" },
                                    onCopy = { actions += "selCopy" },
                                    onForward = { actions += "selFwd" },
                                    onDelete = { actions += "selDel" },
                                )
                                PendingAction(AppIcons.Retry, "Повторить", Color.Blue) { actions += "retry" }
                            }
                        }

                        6 -> {
                            Column {
                                PendingThumbnail(PendingAttach(null, PickedKind.FILE, UploadState.FAILED, 0f))
                                PendingThumbnail(PendingAttach(null, PickedKind.PHOTO, UploadState.DONE, 1f))
                                PendingThumbnail(PendingAttach(null, PickedKind.PHOTO, UploadState.UPLOADING, 0.5f))
                                PendingThumbnail(PendingAttach(null, PickedKind.PHOTO, UploadState.UPLOADING, 0f))
                            }
                        }

                        7 -> {
                            AttachSheet(
                                onDismiss = { actions += "attachDismiss" },
                                onGallery = { actions += "gallery" },
                                onFile = { actions += "file" },
                                onPhoto = { actions += "photo" },
                                onVideo = { actions += "video" },
                                onPoll = { actions += "poll" },
                            )
                        }

                        8 -> {
                            val listState = rememberLazyListState()
                            val many = List(30) { i -> msg.copy(id = "m$i", time = 1_700_000_000_000L + i * 1_000L) }
                            Box(Modifier.fillMaxSize()) {
                                LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
                                    items(many.size) { i -> Text("Msg $i", Modifier.height(60.dp)) }
                                }
                                FloatingDateChip(listState, many, Color.LightGray)
                                JumpToLatestButton(listState, many.size, Color.LightGray)
                            }
                        }

                        9 -> {
                            MediaViewerOverlay(
                                viewer = MediaViewer.Loading,
                                canForward = false,
                                onDownload = {},
                                onForward = {},
                                onShare = {},
                                onGalleryPage = {},
                                onClose = { actions += "closeLoading" },
                            )
                        }

                        10 -> {
                            val img1 = MediaViewer.Image("https://example.com/1.jpg", source = msg)
                            val img2 = MediaViewer.Image("https://example.com/2.jpg", source = msg)
                            MediaViewerOverlay(
                                viewer = img1.copy(gallery = listOf(img1, img2)),
                                canForward = true,
                                onDownload = { actions += "dl" },
                                onForward = { actions += "fwd" },
                                onShare = { actions += "share" },
                                onGalleryPage = { actions += "page:$it" },
                                onClose = { actions += "closeGallery" },
                            )
                        }

                        else -> {
                            MediaViewerOverlay(
                                viewer = MediaViewer.Video("https://example.com/v.mp4", source = msg),
                                canForward = true,
                                onDownload = {},
                                onForward = {},
                                onShare = {},
                                onGalleryPage = {},
                                onClose = { actions += "closeVideo" },
                            )
                        }
                    }
                }
            }

            // Stage 0 -> 1: ReactionsSheet loading -> populated
            onNodeWithText("Реакции").assertExists()
            runOnIdle { stage = 1 }
            onNodeWithText("Вы").assertExists()
            onNodeWithText("Алиса").performClick()
            runOnIdle {
                assertEquals(2L, openedUser)
                stage = 2
            }

            // Stage 2 -> 3 -> 4: ReadBySheet loading -> empty -> readers
            onNodeWithText("Прочитали 0 из 5").assertExists()
            runOnIdle { stage = 3 }
            onNodeWithText("Пока никто не прочитал").assertExists()
            runOnIdle { stage = 4 }
            onNodeWithText("Борис").performClick()
            runOnIdle {
                assertEquals(3L, openedUser)
                stage = 5
            }

            // Stage 5: bars & widgets
            mainClock.advanceTimeBy(1500)
            onAllNodesWithContentDescription("Раньше")[0].performClick()
            onAllNodesWithContentDescription("Позже")[0].performClick()
            onAllNodesWithContentDescription("Закрыть поиск")[0].performClick()
            onNodeWithText("Ж").performClick()
            onNodeWithText("моно").performClick()
            onNodeWithText("Закреплённое сообщение").performClick()
            onNodeWithText("Таблица · Лист1 (#2)").performClick()
            onAllNodesWithContentDescription("Скрыть подсказку таблицы")[0].performClick()
            onNodeWithText("Таблица · найдено совпадений: 2").performClick()
            onNodeWithContentDescription("Копировать").performClick()
            onNodeWithContentDescription("Переслать").performClick()
            onNodeWithContentDescription("Удалить").performClick()
            onNodeWithContentDescription("Отменить выбор").performClick()
            onNodeWithText("Повторить").performClick()
            runOnIdle {
                assertTrue(
                    listOf(
                        "older",
                        "newer",
                        "closeSearch",
                        "fmt:STRONG",
                        "fmt:MONOSPACED",
                        "pinned",
                        "ctx1",
                        "ctxDismiss",
                        "ctx2",
                        "selCopy",
                        "selFwd",
                        "selDel",
                        "selClose",
                        "retry",
                    ).all { it in actions },
                )
                stage = 6
            }

            // Stage 6: PendingThumbnail
            onNodeWithText("Не отправлено").assertExists()
            onNodeWithContentDescription("Загружено").assertExists()
            runOnIdle { stage = 7 }

            // Stage 7: AttachSheet
            onNodeWithText("Галерея").performClick()
            onNodeWithText("Камера").performClick()
            onNodeWithText("Видео").performClick()
            onNodeWithText("Файл").performClick()
            onNodeWithText("Опрос").performClick()
            runOnIdle {
                assertTrue(listOf("gallery", "photo", "video", "file", "poll").all { it in actions })
                stage = 8
            }

            // Stage 8: JumpToLatestButton
            mainClock.advanceTimeBy(300)
            onNodeWithContentDescription("К последним сообщениям").performClick()
            mainClock.advanceTimeBy(500)
            runOnIdle { stage = 9 }

            // Stage 9 -> 10 -> 11: MediaViewerOverlay
            onNodeWithContentDescription("Закрыть").performClick()
            runOnIdle { stage = 10 }
            onNodeWithContentDescription("Действия").performClick()
            onAllNodesWithText("Сохранить")[0].performClick()
            onNodeWithContentDescription("Действия").performClick()
            onAllNodesWithText("Поделиться")[0].performClick()
            onNodeWithContentDescription("Действия").performClick()
            onAllNodesWithText("Переслать")[0].performClick()
            runOnIdle {
                assertTrue(listOf("closeLoading", "dl", "share", "fwd").all { it in actions })
                stage = 11
            }
            onNodeWithContentDescription("Закрыть").performClick()
            runOnIdle { assertNotEquals(-1, actions.indexOf("closeVideo")) }
        }
}
