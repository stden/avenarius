package com.avenarius.app.integration

import androidx.lifecycle.ViewModelStore
import com.avenarius.app.DesktopStorage
import com.avenarius.app.data.AppCache
import com.avenarius.app.data.MessageCache
import com.avenarius.app.data.PlatformSpreadsheetFetcher
import com.avenarius.app.data.Prefs
import com.avenarius.app.data.SpreadsheetCache
import com.avenarius.app.model.Account
import com.avenarius.app.model.Chat
import com.avenarius.app.model.Message
import com.avenarius.app.ui.AppViewModel
import com.avenarius.app.ui.FakeMaxClient
import com.avenarius.app.ui.FakeVoicePlayer
import com.avenarius.app.ui.Screen
import com.avenarius.app.ui.theme.Accent
import com.avenarius.app.ui.theme.ThemeMode
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import java.io.File
import java.net.InetSocketAddress
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds

/**
 * JVM/Desktop integration tests exercising real filesystem persistence ([DesktopStorage])
 * across ViewModel restarts and real loopback HTTP downloads through [PlatformSpreadsheetFetcher].
 */
@OptIn(ExperimentalCoroutinesApi::class)
class DesktopPersistenceAndSpreadsheetIntegrationTest {
    private lateinit var tempDir: File
    private lateinit var testDispatcher: TestDispatcher

    @BeforeTest
    fun setUp() {
        testDispatcher = StandardTestDispatcher()
        Dispatchers.setMain(testDispatcher)
        tempDir = Files.createTempDirectory("avenarius-int-").toFile()
    }

    @AfterTest
    fun tearDown() {
        Dispatchers.resetMain()
        tempDir.deleteRecursively()
    }

    private suspend fun awaitUntil(
        description: String,
        timeoutMs: Long = 5_000L,
        condition: () -> Boolean,
    ) {
        withTimeout(timeoutMs) {
            while (!condition()) {
                testDispatcher.scheduler.runCurrent()
                delay(15.milliseconds)
            }
        }
        assertTrue(condition(), "Timed out waiting for: $description")
    }

    @Test
    fun preferencesAndCachesPersistOnDiskAcrossViewModelRestarts() =
        runBlocking {
            val chatId = 100L xor 205L
            val initialMessage =
                Message(
                    id = "m-1",
                    cid = 1L,
                    chatId = chatId,
                    senderId = 205L,
                    text = "Старое сообщение",
                    time = 1_700_000_000_000L,
                )

            val storage1 = DesktopStorage(tempDir)
            val prefs1 = Prefs(storage1).apply { token = "persisted-token" }
            val api1 =
                FakeMaxClient().apply {
                    account = Account(userId = 100L, firstName = "Денис")
                    chats =
                        listOf(
                            Chat(
                                id = chatId,
                                title = "Команда",
                                lastMessageText = "Старое сообщение",
                                lastEventTime = 1_700_000_000_000L,
                            ),
                        )
                    contacts = mapOf(205L to "Команда")
                    history = listOf(initialMessage)
                }
            val vm1 =
                AppViewModel(
                    prefs = prefs1,
                    realClient = api1,
                    voiceSendRetryDelayMs = 0,
                    voicePlayer = FakeVoicePlayer(),
                    ioDispatcher = Dispatchers.IO,
                    spreadsheetFetcher = null,
                    groupCallsAvailable = false,
                )
            val store1 = ViewModelStore().apply { put("vm1", vm1) }

            try {
                awaitUntil("session synced") {
                    vm1.state.value.screen == Screen.CHATS &&
                        vm1.state.value.chats
                            .isNotEmpty()
                }

                // Change user settings (persisted to DesktopStorage prefs.properties)
                vm1.setTheme(ThemeMode.DARK)
                vm1.setAccent(Accent.TEAL)
                vm1.setSendOnEnter(false)
                vm1.setQuickReaction("🔥")

                // Open chat and send a new message
                vm1.openChat(
                    vm1.state.value.chats
                        .single(),
                )
                awaitUntil("chat opened") {
                    vm1.state.value.screen == Screen.CHAT &&
                        vm1.state.value.messages
                            .any { it.id == "m-1" }
                }
                vm1.sendMessage("Сохранено на диск")
                awaitUntil("sent message in state") {
                    vm1.state.value.messages
                        .any { it.text == "Сохранено на диск" }
                }

                // Advance virtual clock while polling so throttled AppCache/MessageCache disk writers flush
                awaitUntil("message and session persisted to DesktopStorage") {
                    testDispatcher.scheduler.advanceTimeBy(1_000L)
                    testDispatcher.scheduler.runCurrent()
                    MessageCache(storage1).load(chatId).any { it.text == "Сохранено на диск" } &&
                        AppCache(storage1).loadSession(100L) != null
                }
            } finally {
                store1.clear()
            }

            // Verify real files were written inside tempDir
            assertTrue(File(tempDir, "prefs.properties").exists(), "prefs.properties should exist on disk")

            // Fresh storage + prefs + ViewModel simulating an app relaunch
            val storage2 = DesktopStorage(tempDir)
            val prefs2 = Prefs(storage2)
            assertEquals("persisted-token", prefs2.token)
            assertEquals("dark", prefs2.theme)
            assertEquals("TEAL", prefs2.accent)
            assertEquals(false, prefs2.sendOnEnter)
            assertEquals("🔥", prefs2.quickReaction)

            val reloadedMessages = MessageCache(storage2).load(chatId)
            assertTrue(reloadedMessages.any { it.text == "Старое сообщение" })
            assertTrue(reloadedMessages.any { it.text == "Сохранено на диск" })

            val reloadedSession = AppCache(storage2).loadSession(100L)
            assertNotNull(reloadedSession)
            assertEquals(100L, reloadedSession.userId)
            assertEquals(100L, reloadedSession.account?.userId)
            assertTrue(reloadedSession.chats.any { it.id == chatId })

            val vm2 =
                AppViewModel(
                    prefs = prefs2,
                    realClient = FakeMaxClient(),
                    voiceSendRetryDelayMs = 0,
                    voicePlayer = FakeVoicePlayer(),
                    ioDispatcher = Dispatchers.IO,
                    spreadsheetFetcher = null,
                    groupCallsAvailable = false,
                )
            val store2 = ViewModelStore().apply { put("vm2", vm2) }
            try {
                assertEquals(ThemeMode.DARK, vm2.state.value.theme)
                assertEquals(Accent.TEAL, vm2.state.value.accent)
                assertEquals(false, vm2.state.value.sendOnEnter)
                assertEquals("🔥", vm2.state.value.quickReaction)
            } finally {
                store2.clear()
            }
        }

    @Test
    fun spreadsheetRefreshOverRealLoopbackHttpParsesCachesAndHandlesHttpError() =
        runBlocking {
            val csvBody =
                """
                Имя,Телефон,Район
                Алиса Демидова,+79995550101,Центральный
                Борис Петров,+79995550102,Северный
                """.trimIndent().toByteArray(Charsets.UTF_8)

            val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
            server.createContext("/contacts.csv") { ex ->
                ex.responseHeaders.add("Content-Type", "text/csv; charset=utf-8")
                ex.sendResponseHeaders(200, csvBody.size.toLong())
                ex.responseBody.use { it.write(csvBody) }
            }
            server.createContext("/missing.csv") { ex ->
                val body = "Not Found".toByteArray()
                ex.sendResponseHeaders(404, body.size.toLong())
                ex.responseBody.use { it.write(body) }
            }
            server.start()

            val port = server.address.port
            val okUrl = "http://127.0.0.1:$port/contacts.csv"
            val missingUrl = "http://127.0.0.1:$port/missing.csv"

            val storage = DesktopStorage(tempDir)
            val prefs = Prefs(storage).apply { token = "tok-http" }
            val fake =
                FakeMaxClient().apply {
                    chats =
                        listOf(
                            Chat(
                                id = 100L xor 201L,
                                title = "Алиса Демидова",
                                lastMessageText = "Привет",
                                lastEventTime = 1_000L,
                            ),
                        )
                    contacts = mapOf(201L to "Алиса Демидова")
                }
            val vm =
                AppViewModel(
                    prefs = prefs,
                    realClient = fake,
                    voiceSendRetryDelayMs = 0,
                    voicePlayer = FakeVoicePlayer(),
                    ioDispatcher = Dispatchers.IO,
                    spreadsheetFetcher = PlatformSpreadsheetFetcher,
                    groupCallsAvailable = false,
                )
            val store = ViewModelStore().apply { put("sheet-vm", vm) }
            try {
                awaitUntil("vm synced") { vm.state.value.screen == Screen.CHATS }

                vm.setSpreadsheetUrl(okUrl)
                awaitUntil("spreadsheet downloaded and parsed") {
                    vm.state.value.spreadsheet != null && !vm.state.value.spreadsheetLoading
                }

                val snapshot = vm.state.value.spreadsheet
                assertNotNull(snapshot)
                assertEquals(okUrl, snapshot.sourceUrl)
                assertEquals(1, snapshot.sheets.size)
                assertEquals(
                    3,
                    snapshot.sheets
                        .single()
                        .rows.size,
                )
                assertEquals("Центральный", snapshot.sheets.single().rows[1][2])

                // Verify disk cache persistence through DesktopStorage
                val cachedSheet = SpreadsheetCache(storage).load()
                assertNotNull(cachedSheet)
                assertEquals(okUrl, cachedSheet.sourceUrl)

                // Now point to a 404 URL and verify error is surfaced cleanly
                vm.setSpreadsheetUrl(missingUrl)
                awaitUntil("404 error reported") {
                    !vm.state.value.spreadsheetLoading && vm.state.value.spreadsheetError != null
                }
                assertTrue(
                    vm.state.value.spreadsheetError!!
                        .contains("404"),
                )
            } finally {
                store.clear()
                server.stop(0)
            }
        }
}
