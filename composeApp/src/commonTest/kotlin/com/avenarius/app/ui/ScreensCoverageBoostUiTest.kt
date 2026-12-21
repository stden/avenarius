package com.avenarius.app.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.lifecycle.ViewModelStore
import com.avenarius.app.data.SheetTab
import com.avenarius.app.data.SpreadsheetSnapshot
import com.avenarius.app.model.Chat
import com.avenarius.app.model.ChatFolder
import com.avenarius.app.model.Message
import com.avenarius.app.model.Sticker
import com.avenarius.app.model.StickerSet
import com.avenarius.app.model.StickerShelf
import com.avenarius.app.model.UserInfo
import com.avenarius.app.ui.screens.ChatScreen
import com.avenarius.app.ui.screens.GroupScreen
import com.avenarius.app.ui.screens.MainScreen
import com.avenarius.app.ui.screens.UserScreen
import com.avenarius.app.ui.theme.Accent
import com.avenarius.app.ui.theme.AvenariusTheme
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Targeted Compose UI tests covering previously missed interactive dialogs, sheets,
 * and action handlers across [UserScreen], [GroupScreen], [ChatScreen], and [MainScreen].
 */
@OptIn(ExperimentalTestApi::class)
class ScreensCoverageBoostUiTest {
    @BeforeTest
    fun setUp() {
        ensureBuildFingerprint()
    }

    private val noopUri =
        object : UriHandler {
            override fun openUri(uri: String) = Unit
        }

    @Test
    fun userScreenDialogsCoverRemoveClearBlockAndUnblock() =
        runSupportedComposeUiTest {
            val api = UiFakeMaxApi()
            val peerId = 200L
            val dialogId = api.dialogChatId(100L, peerId)
            val peer = UserInfo(id = peerId, name = "Анна Котова", firstName = "Анна", lastName = "Котова", phone = "79991112233")
            api.contactsList = listOf(peer)
            api.chats = listOf(Chat(id = dialogId, title = peer.name, lastMessageText = "Привет", lastEventTime = 1_000L, isDialog = true))

            val vm = silentVm(api, signedIn = false)
            val store = ViewModelStore().apply { put("user-cov-vm", vm) }
            try {
                vm._state.value =
                    vm.state.value.copy(
                        screen = Screen.USER,
                        account = api.account,
                        viewingUser = peer,
                        contactsList = listOf(peer),
                        contacts = mapOf(peerId to peer.name),
                        chats = api.chats,
                    )

                setContent {
                    val s = vm.state.collectAsState().value
                    CompositionLocalProvider(LocalUriHandler provides noopUri) {
                        AvenariusTheme(dark = false, accent = Accent.BLUE, uiScale = 1f, fontScale = 1f) {
                            UserScreen(vm = vm, state = s)
                        }
                    }
                }

                // Remove contact dialog -> confirm
                onNodeWithContentDescription("Ещё").performClick()
                onNodeWithText("Удалить контакт").performClick()
                onNodeWithText("Удалить контакт?").assertIsDisplayed()
                onNodeWithText("Удалить").performClick()

                // Clear history dialog -> confirm
                onNodeWithContentDescription("Ещё").performClick()
                onNodeWithText("Стереть переписку").performClick()
                onNodeWithText("Стереть").performClick()

                // Block user dialog -> confirm
                onNodeWithContentDescription("Ещё").performClick()
                onNodeWithText("Заблокировать").performClick()
                onNodeWithText("Заблокировать пользователя?").assertIsDisplayed()
                onAllNodesWithText("Заблокировать").onFirst().performClick()

                // Blocked state -> Unblock dialog -> confirm
                vm._state.value = vm.state.value.copy(viewingUser = peer.copy(blocked = true))
                waitForIdle()
                onNodeWithContentDescription("Ещё").performClick()
                onNodeWithText("Разблокировать").performClick()
                onNodeWithText("Разблокировать пользователя?").assertIsDisplayed()
                onAllNodesWithText("Разблокировать").onFirst().performClick()
            } finally {
                store.clear()
            }
        }

    @Test
    fun groupScreenCoversEditAddMembersClearAndLeaveDialogsForGroupAndChannel() =
        runSupportedComposeUiTest {
            val api = UiFakeMaxApi()
            val member = UserInfo(id = 200L, name = "Пётр Соколов", firstName = "Пётр", lastName = "Соколов")
            val addable = UserInfo(id = 300L, name = "Ольга Морозова", firstName = "Ольга", lastName = "Морозова")
            val group =
                Chat(
                    id = 500L,
                    title = "Команда разработки",
                    lastMessageText = "Старт",
                    lastEventTime = 1_000L,
                    isDialog = false,
                    ownerId = 100L,
                    adminIds = setOf(100L),
                    memberIds = setOf(100L, 200L),
                    participantsCount = 2,
                    canAddMembers = true,
                    link = "https://max.ru/join/team",
                )
            api.contactsList = listOf(member, addable)
            api.chats = listOf(group)

            val vm = silentVm(api, signedIn = false)
            val store = ViewModelStore().apply { put("group-cov-vm", vm) }
            try {
                vm._state.value =
                    vm.state.value.copy(
                        screen = Screen.GROUP,
                        account = api.account,
                        viewingGroup = group,
                        groupMemberList = listOf(member),
                        contactsList = listOf(member, addable),
                    )

                setContent {
                    val s = vm.state.collectAsState().value
                    CompositionLocalProvider(LocalUriHandler provides noopUri) {
                        AvenariusTheme(dark = false, accent = Accent.BLUE, uiScale = 1f, fontScale = 1f) {
                            GroupScreen(vm = vm, state = s)
                        }
                    }
                }

                // Add members dialog
                onNodeWithText("Добавить").performSemanticsAction(SemanticsActions.OnClick)
                waitForIdle()
                onNodeWithText("Добавить участников").assertIsDisplayed()
                onNodeWithText("Ольга Морозова").performClick()
                onAllNodesWithText("Добавить").onLast().performClick()

                // Edit chat sheet -> open and save
                onNodeWithContentDescription("Ещё").performClick()
                onNodeWithText("Изменить").performClick()
                waitForIdle()
                onNodeWithText("Сохранить").performScrollTo().performClick()

                // Clear history dialog
                onNodeWithContentDescription("Ещё").performClick()
                onNodeWithText("Стереть переписку").performClick()
                onNodeWithText("Стереть").performClick()

                // Leave group dialog
                onNodeWithContentDescription("Ещё").performClick()
                onNodeWithText("Выйти из группы").performClick()
                onNodeWithText("Выйти из группы?").assertIsDisplayed()
                onNodeWithText("Отмена").performClick()

                // Channel unsubscribe dialog
                vm._state.value = vm.state.value.copy(viewingGroup = group.copy(isChannel = true))
                waitForIdle()
                onNodeWithContentDescription("Ещё").performClick()
                onNodeWithText("Отписаться").performClick()
                onNodeWithText("Отписаться от канала?").assertIsDisplayed()
                onNodeWithText("Отмена").performClick()
            } finally {
                store.clear()
            }
        }

    @Test
    fun chatScreenCoversAttachPollStickerPinConfirmAndSpreadsheetSheet() =
        runSupportedComposeUiTest {
            val chat =
                Chat(
                    id = 700L,
                    title = "Проектный чат",
                    lastMessageText = "Привет",
                    lastEventTime = 2_000L,
                    isDialog = false,
                    canWrite = true,
                    ownerId = 100L,
                )
            val msg = Message(id = "m-700", cid = 1L, chatId = 700L, senderId = 200L, text = "Важное объявление", time = 2_000L)
            val sheet =
                SpreadsheetSnapshot(
                    sourceUrl = "https://example.test/data.csv",
                    fetchedAt = 1_000L,
                    sheets =
                        listOf(
                            SheetTab("Лист 1", listOf(listOf("Имя", "Район"), listOf("Проектный чат", "Центральный"))),
                        ),
                )
            val sticker = Sticker(id = 42L, url = "https://example.test/st.webp")
            val shelf =
                StickerShelf(
                    sets = listOf(StickerSet(id = 1L, name = "Набор", iconUrl = null, stickerIds = listOf(42L))),
                    recent = listOf(42L),
                )

            var sentPollTitle: String? = null
            var sentStickerId: Long? = null
            var pinnedNotify: Boolean? = null

            setContent {
                CompositionLocalProvider(LocalUriHandler provides noopUri) {
                    AvenariusTheme(dark = false, accent = Accent.BLUE, uiScale = 1f, fontScale = 1f) {
                        ChatScreen(
                            chat = chat,
                            messages = listOf(msg),
                            myId = 100L,
                            contacts = mapOf(200L to "Олег"),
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
                            onVideoNoteClick = {},
                            onFileClick = { _, _ -> },
                            onCancelReply = {},
                            onDeleteChat = {},
                            onLeaveGroup = {},
                            onOpenGroup = {},
                            onPin = { _, _, notify -> pinnedNotify = notify },
                            onSendPoll = { title, _, _ -> sentPollTitle = title },
                            pollsInDialogs = true,
                            stickerShelf = shelf,
                            stickers = mapOf(42L to sticker),
                            onLoadStickers = {},
                            onSendSticker = { sentStickerId = it.id },
                            spreadsheetUrl = sheet.sourceUrl,
                            spreadsheet = sheet,
                        )
                    }
                }
            }

            // 1) Open AttachSheet -> open PollFormSheet -> create poll
            onNodeWithContentDescription("Прикрепить").performClick()
            onNodeWithText("Опрос").performClick()
            waitForIdle()
            val pollInputs = onAllNodes(hasSetTextAction())
            val inputCount = pollInputs.fetchSemanticsNodes().size
            pollInputs[inputCount - 3].performTextReplacement("Когда релиз?")
            pollInputs[inputCount - 2].performTextReplacement("Сегодня")
            pollInputs[inputCount - 1].performTextReplacement("Завтра")
            onNodeWithText("Создать").performClick()
            assertEquals("Когда релиз?", sentPollTitle)

            // 2) Open Emoji panel -> switch to StickerSheet -> send sticker
            onNodeWithContentDescription("Эмодзи").performClick()
            onNodeWithText("Стикеры").performClick()
            waitForIdle()
            onNodeWithContentDescription("Стикер").performClick()
            waitForIdle()
            assertEquals(42L, sentStickerId)

            // 3) Long-click message -> Pin -> toggle notify checkbox -> Confirm PinConfirmDialog
            onNodeWithText("Важное объявление").performTouchInput { longClick() }
            onNodeWithText("Закрепить").performClick()
            onNodeWithText("Закрепить сообщение?").assertIsDisplayed()
            onNodeWithText("Уведомить участников").performClick()
            onNodeWithText("Закрепить").performClick()
            assertEquals(true, pinnedNotify)
        }

    @Test
    fun mainScreenCoversFolderLongPressActionsAndEditor() =
        runSupportedComposeUiTest {
            val api = UiFakeMaxApi()
            val c1 = Chat(id = 10L, title = "Рабочий чат", lastMessageText = "Ок", lastEventTime = 2_000L, isDialog = false)
            val customFolder = ChatFolder(id = "f-work", title = "Работа", include = listOf(10L))
            api.chats = listOf(c1)
            api.contactsList = listOf(UserInfo(200L, "Иван Петров", firstName = "Иван", lastName = "Петров"))

            val vm = silentVm(api, signedIn = false)
            val store = ViewModelStore().apply { put("main-cov-vm", vm) }
            try {
                vm._state.value =
                    vm.state.value.copy(
                        screen = Screen.CHATS,
                        account = api.account,
                        chats = listOf(c1),
                        folders = listOf(ChatFolder(ChatFolder.ALL_ID, "Все"), customFolder),
                        folderOrder = listOf(ChatFolder.ALL_ID, "f-work"),
                    )

                setContent {
                    val stateHolder = vm.state.collectAsState()
                    CompositionLocalProvider(LocalUriHandler provides noopUri) {
                        AvenariusTheme(dark = false, accent = Accent.BLUE, uiScale = 1f, fontScale = 1f) {
                            MainScreen(vm = vm, stateState = stateHolder)
                        }
                    }
                }

                // Long-press custom folder chip -> FolderActionsSheet -> Edit -> FolderEditorSheet -> Save
                onNodeWithText("Работа").performTouchInput { longClick() }
                onNodeWithText("Настроить папку").performClick()
                waitForIdle()
                onNodeWithText("Сохранить").performSemanticsAction(SemanticsActions.OnClick)

                // Long-press custom folder chip -> Delete folder -> confirm
                onNodeWithText("Работа").performTouchInput { longClick() }
                onNodeWithText("Удалить папку").performClick()
                onNodeWithText("Удалить").performClick()
                waitForIdle()
            } finally {
                store.clear()
            }
        }
}
