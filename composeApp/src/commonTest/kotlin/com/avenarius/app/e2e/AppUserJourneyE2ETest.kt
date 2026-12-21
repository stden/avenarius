package com.avenarius.app.e2e

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.text.AnnotatedString
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.avenarius.app.data.InMemoryStorage
import com.avenarius.app.data.Prefs
import com.avenarius.app.net.MaxClient
import com.avenarius.app.net.PacketTransport
import com.avenarius.app.ui.App
import com.avenarius.app.ui.AppViewModel
import com.avenarius.app.ui.FakeMaxClient
import com.avenarius.app.ui.FakeVoicePlayer
import com.avenarius.app.ui.Screen
import com.avenarius.app.ui.ensureBuildFingerprint
import com.avenarius.app.ui.runSupportedComposeUiTest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * End-to-end UI tests exercising the root [App] composable across complete user journeys:
 * authentication, chat browsing, messaging, tab navigation, settings, live server pushes,
 * and logout.
 */
@OptIn(ExperimentalTestApi::class)
class AppUserJourneyE2ETest {
    @BeforeTest
    fun setUp() {
        ensureBuildFingerprint()
    }

    private fun testLifecycleOwner(): LifecycleOwner =
        object : LifecycleOwner {
            override val lifecycle =
                LifecycleRegistry.createUnsafe(this).apply { currentState = Lifecycle.State.RESUMED }
        }

    private fun noopUriHandler(opened: MutableList<String> = mutableListOf()): UriHandler =
        object : UriHandler {
            override fun openUri(uri: String) {
                opened += uri
            }
        }

    private fun ComposeUiTest.awaitState(
        label: String,
        timeoutMs: Long = 5_000L,
        predicate: () -> Boolean,
    ) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (!predicate() && System.currentTimeMillis() < deadline) {
            mainClock.advanceTimeBy(25)
            Thread.sleep(10)
        }
        mainClock.advanceTimeBy(50)
        assertTrue(predicate(), "E2E condition timed out: $label")
    }

    private fun ComposeUiTest.settleAnimations(ms: Long = 500L) {
        var remaining = ms
        while (remaining > 0) {
            val step = minOf(50L, remaining)
            mainClock.advanceTimeBy(step)
            remaining -= step
        }
    }

    private fun ComposeUiTest.signInThroughDemoUi(vm: AppViewModel) {
        onNodeWithText("Авенариус").assertIsDisplayed()
        onNode(hasSetTextAction()).performSemanticsAction(SemanticsActions.SetText) { setText ->
            check(setText(AnnotatedString(AppViewModel.DEMO_PHONE)))
        }
        mainClock.advanceTimeBy(50)
        onNodeWithText("Получить код").performClick()

        awaitState("navigated to CODE screen") { vm.state.value.screen == Screen.CODE }
        // Let the LOGIN -> CODE AnimatedContent transition finish so only the CODE input exists
        settleAnimations(600)
        onNodeWithText("Подтверждение").assertIsDisplayed()

        onNode(hasSetTextAction()).performTextInput(AppViewModel.DEMO_CODE)
        mainClock.advanceTimeBy(50)
        onNodeWithText("Войти").performClick()

        awaitState("signed into demo CHATS screen") {
            vm.state.value.screen == Screen.CHATS &&
                vm.state.value.chats
                    .isNotEmpty()
        }
        settleAnimations(600)
    }

    @Test
    fun demoLoginBrowseOpenChatSendMessageAndVerifyPersistenceE2E() =
        runSupportedComposeUiTest {
            val prefs = Prefs(InMemoryStorage())
            val vm =
                AppViewModel(
                    prefs = prefs,
                    realClient = FakeMaxClient(),
                    voiceSendRetryDelayMs = 0,
                    voicePlayer = FakeVoicePlayer(),
                    ioDispatcher = Dispatchers.Unconfined,
                    spreadsheetFetcher = null,
                    groupCallsAvailable = false,
                )
            val store = ViewModelStore().apply { put("e2e-demo-vm", vm) }
            try {
                mainClock.autoAdvance = false
                setContent {
                    CompositionLocalProvider(
                        LocalUriHandler provides noopUriHandler(),
                        LocalLifecycleOwner provides testLifecycleOwner(),
                    ) {
                        App(viewModel = vm)
                    }
                }

                // 1) Sign in with demo credentials via real LoginScreen -> CodeScreen
                signInThroughDemoUi(vm)

                // 2) Open Boris's chat from the live chat list
                onAllNodesWithText("Борис Петров").onFirst().assertIsDisplayed().performClick()
                awaitState("opened Boris chat with history") {
                    vm.state.value.screen == Screen.CHAT &&
                        vm.state.value.messages
                            .isNotEmpty()
                }
                settleAnimations(400)

                // 3) Type and send a new message via the composer UI
                val sentText = "Привет из E2E теста"
                onNode(hasSetTextAction()).performTextInput(sentText)
                mainClock.advanceTimeBy(100)
                onNodeWithContentDescription("Отправить").performClick()

                awaitState("sent message appeared in ViewModel") {
                    vm.state.value.messages
                        .any { it.text == sentText }
                }
                settleAnimations(300)
                onAllNodesWithText(sentText).onFirst().assertIsDisplayed()

                // 4) Navigate back to chat list and verify the preview reflects the sent message
                onNodeWithContentDescription("Назад").performClick()
                awaitState("returned to CHATS screen") { vm.state.value.screen == Screen.CHATS }
                settleAnimations(400)
                onAllNodesWithText(sentText).onFirst().assertExists()

                // 5) Re-open Boris's chat and verify the message persisted
                onAllNodesWithText("Борис Петров").onFirst().performClick()
                awaitState("re-opened Boris chat") { vm.state.value.screen == Screen.CHAT }
                settleAnimations(400)
                onAllNodesWithText(sentText).onFirst().assertIsDisplayed()
            } finally {
                store.clear()
            }
        }

    @Test
    fun tabsContactsSettingsAboutAndLogoutJourneyE2E() =
        runSupportedComposeUiTest {
            val prefs = Prefs(InMemoryStorage())
            val vm =
                AppViewModel(
                    prefs = prefs,
                    realClient = FakeMaxClient(),
                    voiceSendRetryDelayMs = 0,
                    voicePlayer = FakeVoicePlayer(),
                    ioDispatcher = Dispatchers.Unconfined,
                    spreadsheetFetcher = null,
                    groupCallsAvailable = false,
                )
            val store = ViewModelStore().apply { put("e2e-nav-vm", vm) }
            try {
                mainClock.autoAdvance = false
                setContent {
                    CompositionLocalProvider(
                        LocalUriHandler provides noopUriHandler(),
                        LocalLifecycleOwner provides testLifecycleOwner(),
                    ) {
                        App(viewModel = vm)
                    }
                }

                signInThroughDemoUi(vm)

                // 1) Switch to Contacts tab and verify contacts render
                onNodeWithText("Контакты").performClick()
                settleAnimations(300)
                onAllNodesWithText("Борис Петров").onFirst().assertExists()

                // 2) Switch to Settings tab and open About screen
                onNodeWithText("Настройки").performClick()
                settleAnimations(300)
                mainClock.autoAdvance = true
                onNodeWithText("О программе").performScrollTo().performSemanticsAction(SemanticsActions.OnClick)
                mainClock.autoAdvance = false

                awaitState("opened About screen") { vm.state.value.screen == Screen.ABOUT }
                settleAnimations(400)
                onNodeWithText("Авенариус").assertIsDisplayed()

                // 3) Return to Settings and log out through the confirmation dialog
                onNodeWithContentDescription("Назад").performClick()
                awaitState("returned to CHATS host from About") { vm.state.value.screen == Screen.CHATS }
                settleAnimations(400)

                mainClock.autoAdvance = true
                onNodeWithText("Выйти из аккаунта").performScrollTo().performSemanticsAction(SemanticsActions.OnClick)
                mainClock.autoAdvance = false
                settleAnimations(200)

                onNodeWithText("Выйти из аккаунта?").assertIsDisplayed()
                onNodeWithText("Выйти").performClick()

                awaitState("logged out back to LOGIN screen") { vm.state.value.screen == Screen.LOGIN }
                settleAnimations(400)
                onNodeWithText("Получить код").assertIsDisplayed()
                assertNull(prefs.token)
            } finally {
                store.clear()
            }
        }

    @Test
    fun fullProtocolBackedAppJourneyWithIncomingPushAndReplyE2E() =
        runSupportedComposeUiTest {
            val chatId = 100L xor 200L
            val sentWireTexts = mutableListOf<String>()
            val transport =
                object : PacketTransport {
                    override val host: String = "api.oneme.ru"
                    override val events = MutableSharedFlow<Pair<Int, JsonObject>>(extraBufferCapacity = 32)
                    override val drops = MutableSharedFlow<Unit>(extraBufferCapacity = 8)
                    override var isConnected: Boolean = false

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
                    ): JsonObject =
                        when (opcode) {
                            6 -> {
                                buildJsonObject { put("callsSeed", 123L) }
                            }

                            19 -> {
                                buildJsonObject {
                                    put("token", "e2e-tok")
                                    putJsonObject("profile") {
                                        putJsonObject("contact") {
                                            put("id", 100L)
                                            putJsonArray("names") { addJsonObject { put("firstName", "Я") } }
                                        }
                                    }
                                    putJsonArray("chats") {
                                        addJsonObject {
                                            put("id", chatId)
                                            put("type", "DIALOG")
                                            put("lastEventTime", 1_700_000_001_000L)
                                            putJsonObject("participants") {
                                                put("100", 0L)
                                                put("200", 0L)
                                            }
                                            putJsonObject("lastMessage") {
                                                put("id", "5001")
                                                put("sender", 200L)
                                                put("text", "Стартовое сообщение")
                                                put("time", 1_700_000_001_000L)
                                            }
                                        }
                                    }
                                    putJsonArray("contacts") {
                                        addJsonObject {
                                            put("id", 200L)
                                            putJsonArray("names") {
                                                addJsonObject {
                                                    put("firstName", "Елена")
                                                    put("lastName", "Волкова")
                                                }
                                            }
                                        }
                                    }
                                }
                            }

                            49 -> {
                                buildJsonObject {
                                    putJsonArray("messages") {
                                        addJsonObject {
                                            put("id", "5001")
                                            put("sender", 200L)
                                            put("text", "Стартовое сообщение")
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
                                sentWireTexts += text
                                buildJsonObject {
                                    putJsonObject("message") {
                                        put("id", "5003")
                                        put("cid", cid)
                                        put("sender", 100L)
                                        put("text", text)
                                        put("time", 1_700_000_003_000L)
                                    }
                                }
                            }

                            else -> {
                                buildJsonObject {}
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

            val client = MaxClient(transport = transport)
            val prefs = Prefs(InMemoryStorage()).apply { token = "e2e-tok" }
            val vm =
                AppViewModel(
                    prefs = prefs,
                    realClient = client,
                    voiceSendRetryDelayMs = 0,
                    voicePlayer = FakeVoicePlayer(),
                    ioDispatcher = Dispatchers.Unconfined,
                    spreadsheetFetcher = null,
                    groupCallsAvailable = false,
                )
            val store = ViewModelStore().apply { put("e2e-proto-vm", vm) }
            try {
                mainClock.autoAdvance = false
                setContent {
                    CompositionLocalProvider(
                        LocalUriHandler provides noopUriHandler(),
                        LocalLifecycleOwner provides testLifecycleOwner(),
                    ) {
                        App(viewModel = vm)
                    }
                }

                awaitState("protocol sync completed") {
                    vm.state.value.screen == Screen.CHATS && vm.state.value.chats.size == 1
                }
                settleAnimations(400)

                // Open Елена Волкова from the UI
                onAllNodesWithText("Елена Волкова").onFirst().assertIsDisplayed().performClick()
                awaitState("opened Елена chat") {
                    vm.state.value.screen == Screen.CHAT &&
                        vm.state.value.messages
                            .any { it.id == "5001" }
                }
                settleAnimations(400)
                onAllNodesWithText("Стартовое сообщение").onFirst().assertIsDisplayed()

                // Push a live server message through PacketTransport -> MaxClient -> AppViewModel -> Compose UI
                transport.events.tryEmit(
                    MaxClient.OP_NEW_MESSAGE to
                        buildJsonObject {
                            put("chatId", chatId)
                            putJsonObject("message") {
                                put("id", "5002")
                                put("sender", 200L)
                                put("text", "Живой пуш с сервера")
                                put("time", 1_700_000_002_000L)
                            }
                        },
                )
                awaitState("incoming push displayed in ViewModel") {
                    vm.state.value.messages
                        .any { it.id == "5002" }
                }
                settleAnimations(300)
                onAllNodesWithText("Живой пуш с сервера").onFirst().assertIsDisplayed()

                // Reply through the UI composer -> MaxClient OP_SEND_MESSAGE (64)
                val replyText = "Ответ через полный стек"
                onNode(hasSetTextAction()).performTextInput(replyText)
                mainClock.advanceTimeBy(100)
                onNodeWithContentDescription("Отправить").performClick()

                awaitState("reply confirmed via wire protocol") {
                    sentWireTexts.contains(replyText) &&
                        vm.state.value.messages
                            .any { it.id == "5003" && it.text == replyText }
                }
                settleAnimations(300)
                onAllNodesWithText(replyText).onFirst().assertIsDisplayed()
                assertEquals(listOf(replyText), sentWireTexts)
            } finally {
                client.disconnect()
                store.clear()
            }
        }
}
