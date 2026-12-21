package com.avenarius.app.ui

import com.avenarius.app.data.SpreadsheetContactEntry
import com.avenarius.app.model.Chat
import com.avenarius.app.model.FileAttach
import com.avenarius.app.model.Message
import com.avenarius.app.model.UserInfo
import com.avenarius.app.net.FoundUser
import com.avenarius.app.net.MaxApi
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * High-impact coverage tests for [AppViewModel] spreadsheet contact import fallbacks,
 * FIO/email matching, single-name enrichment, group creation, contact lookup, and file download.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class AppViewModelSpreadsheetImportCoverageTest : BaseAppViewModelTest() {
    private class ScriptedContactsApi(
        val delegate: FakeMaxClient,
        private val onAdd: suspend (Long, String, String?) -> UserInfo? = { id, first, last ->
            delegate.addContact(id, first, last)
        },
        private val onRename: suspend (Long, String, String?) -> UserInfo? = { id, first, last ->
            delegate.renameContact(id, first, last)
        },
    ) : MaxApi by delegate {
        override suspend fun addContact(
            userId: Long,
            firstName: String,
            lastName: String?,
        ): UserInfo? = onAdd(userId, firstName, lastName)

        override suspend fun renameContact(
            userId: Long,
            firstName: String,
            lastName: String?,
        ): UserInfo? = onRename(userId, firstName, lastName)
    }

    private fun loggedInWith(api: MaxApi): AppViewModel {
        prefs.token = "tok"
        return AppViewModel(
            prefs = prefs,
            realClient = api,
            voiceSendRetryDelayMs = 0,
            voicePlayer = player,
            ioDispatcher = testDispatcher,
            spreadsheetFetcher = null,
            groupCallsAvailable = false,
        )
    }

    @Test
    fun spreadsheetImportMatchesKnownGroupMemberByPhoneAndHandlesRateLimitAndErrors() =
        runTest(testDispatcher) {
            val groupMember1 = UserInfo(id = 301L, name = "Сергей", firstName = "Сергей", phone = "79991112233", notContact = true)
            val groupMember2 = UserInfo(id = 302L, name = "Мария", firstName = "Мария", phone = "79992223344", notContact = true)
            val groupMember3 = UserInfo(id = 303L, name = "Павел", firstName = "Павел", phone = "79993334455", notContact = true)

            fake.peers = mapOf(301L to groupMember1, 302L to groupMember2, 303L to groupMember3)
            var addCalls = 0
            val api =
                ScriptedContactsApi(
                    delegate = fake,
                    onAdd = { id, first, last ->
                        addCalls++
                        when (id) {
                            301L -> UserInfo(id = id, name = "$first $last", firstName = first, lastName = last, phone = "79991112233")
                            302L -> throw IllegalStateException("Profile is limited")
                            else -> throw IllegalStateException("network failure")
                        }
                    },
                )

            val vm = loggedInWith(api)
            vm.importContactsFromSpreadsheet(
                entries =
                    listOf(
                        SpreadsheetContactEntry("Сергей Иванов", "Сергей", "Иванов", "+79991112233", "Центр"),
                        SpreadsheetContactEntry("Мария Петрова", "Мария", "Петрова", "+79992223344", "Север"),
                        SpreadsheetContactEntry("Павел Сидоров", "Павел", "Сидоров", "+79993334455", "Юг"),
                    ),
                sheetLabel = "Участники",
            )
            testDispatcher.scheduler.advanceUntilIdle()

            val progress = vm.state.value.spreadsheetContactImport
            assertNotNull(progress)
            assertEquals(3, progress.total)
            assertEquals(3, progress.processed)
            assertTrue(progress.added >= 2)
            assertTrue(progress.savedLocallyOnly >= 1)
            assertTrue(
                vm.state.value.contactsList
                    .any { it.id == 301L },
            )
            assertTrue(
                vm.state.value.contactsList
                    .any { it.id == 302L },
            )
            assertTrue(addCalls >= 2)
        }

    @Test
    fun spreadsheetImportMatchesFioEnrichesExistingContactAndMatchesGroupEmailSender() =
        runTest(testDispatcher) {
            val groupChat = Chat(id = 9001L, title = "Общий чат", lastMessageText = "Почта", lastEventTime = 1_000L, isDialog = false)
            val existingNoPhone =
                UserInfo(
                    id = 401L,
                    name = "Иван Смирнов",
                    firstName = "Иван",
                    lastName = "Смирнов",
                    phone = null,
                    notContact = false,
                )
            val fioMember =
                UserInfo(
                    id = 402L,
                    name = "Ольга Кузнецова",
                    firstName = "Ольга",
                    lastName = "Кузнецова",
                    phone = null,
                    notContact = true,
                )
            val surnameLessMember =
                UserInfo(
                    id = 403L,
                    name = "Алексей",
                    firstName = "Алексей",
                    lastName = null,
                    phone = null,
                    notContact = true,
                )
            val emailSender =
                UserInfo(
                    id = 404L,
                    name = "Наталья",
                    firstName = "Наталья",
                    lastName = null,
                    phone = null,
                    notContact = true,
                )

            fake.chats = listOf(groupChat)
            fake.contactsList = listOf(existingNoPhone)
            fake.contacts = mapOf(401L to "Иван Смирнов")
            fake.peers =
                mapOf(
                    402L to fioMember,
                    403L to surnameLessMember,
                    404L to emailSender,
                )
            fake.usersById =
                mapOf(
                    401L to existingNoPhone,
                    402L to fioMember,
                    403L to surnameLessMember,
                    404L to emailSender,
                )
            fake.history =
                listOf(
                    Message(
                        id = "gm-1",
                        cid = 1L,
                        chatId = groupChat.id,
                        senderId = 404L,
                        text = "Моя почта: natalia.k@school.example.org для связи",
                        time = 1_000L,
                    ),
                )
            fake.foundByPhoneMap = emptyMap()
            val api =
                ScriptedContactsApi(
                    delegate = fake,
                    onAdd = { id, first, last ->
                        UserInfo(id = id, name = "$first $last".trim(), firstName = first, lastName = last)
                    },
                )

            val vm = loggedInWith(api)
            vm.importContactsFromSpreadsheet(
                entries =
                    listOf(
                        SpreadsheetContactEntry("Иван Смирнов", "Иван", "Смирнов", "+79994440001", "Район 1"),
                        SpreadsheetContactEntry("Ольга Кузнецова", "Ольга", "Кузнецова", "+79994440002", "Район 2"),
                        SpreadsheetContactEntry("Алексей Викторович Морозов", "Алексей", "Морозов", "+79994440003", "Район 3"),
                        SpreadsheetContactEntry(
                            displayName = "Наталья Козлова",
                            firstName = "Наталья",
                            lastName = "Козлова",
                            phone = "+79994440004",
                            subtitle = "Район 4",
                            email = "natalia.k@school.example.org",
                        ),
                    ),
                sheetLabel = "Контакты",
            )
            testDispatcher.scheduler.advanceUntilIdle()

            val progress = vm.state.value.spreadsheetContactImport
            assertNotNull(progress)
            assertEquals(4, progress.processed)
            assertTrue(progress.alreadySaved >= 1)
            assertTrue(progress.added >= 2)
            assertTrue(
                vm.state.value.contactsList
                    .any { it.id == 401L && !it.phone.isNullOrBlank() },
            )
            assertTrue(
                vm.state.value.contactsList
                    .any { it.id == 402L },
            )
            assertTrue(
                vm.state.value.contactsList
                    .any { it.id == 404L },
            )
        }

    @Test
    fun spreadsheetImportEnrichesSingleNameExistingContactOnServerAndWhenLimited() =
        runTest(testDispatcher) {
            val singleName1 = UserInfo(id = 501L, name = "Дмитрий", firstName = "Дмитрий", lastName = null, phone = "79995550001")
            val singleName2 = UserInfo(id = 502L, name = "Татьяна", firstName = "Татьяна", lastName = null, phone = "79995550002")
            fake.contactsList = listOf(singleName1, singleName2)
            fake.contacts = mapOf(501L to "Дмитрий", 502L to "Татьяна")

            var renameCalls = 0
            val api =
                ScriptedContactsApi(
                    delegate = fake,
                    onRename = { id, first, last ->
                        renameCalls++
                        if (id == 501L) {
                            UserInfo(id = id, name = "$first $last", firstName = first, lastName = last, phone = "79995550001")
                        } else {
                            throw IllegalStateException("Profile is limited")
                        }
                    },
                )

            val vm = loggedInWith(api)
            vm.importContactsFromSpreadsheet(
                entries =
                    listOf(
                        SpreadsheetContactEntry("Дмитрий Волков", "Дмитрий", "Волков", "+79995550001", "A"),
                        SpreadsheetContactEntry("Татьяна Орлова", "Татьяна", "Орлова", "+79995550002", "B"),
                    ),
            )
            testDispatcher.scheduler.advanceUntilIdle()

            assertEquals(2, renameCalls)
            assertEquals(
                "Дмитрий Волков",
                vm.state.value.contactsList
                    .first { it.id == 501L }
                    .name,
            )
            assertEquals(
                "Татьяна Орлова",
                vm.state.value.contactsList
                    .first { it.id == 502L }
                    .name,
            )
        }

    @Test
    fun addContactByPhoneCreateGroupAndOpenOrDownloadFileHandleEdgeCases() =
        runTest(testDispatcher) {
            fake.foundByPhoneMap = mapOf("+79998887766" to FoundUser(601L, "Виктор"))
            fake.addContactResult =
                UserInfo(id = 601L, name = "Виктор Громов", firstName = "Виктор", lastName = "Громов", phone = "79998887766")

            val vm = loggedIn()

            vm.addContactByPhone("   ")
            assertEquals("Введите номер телефона", vm.state.value.notice)

            vm.addContactByPhone("+79998887766", firstName = "Виктор", lastName = "Громов")
            testDispatcher.scheduler.advanceUntilIdle()
            assertTrue(
                vm.state.value.contactsList
                    .any { it.id == 601L },
            )

            vm.createGroup("   ", emptyList(), emptyList(), null)
            vm.createGroup("Новая группа", listOf(601L), listOf("+79998887766"), null)
            testDispatcher.scheduler.advanceUntilIdle()
            assertTrue(fake.createdGroups.any { it.first == "Новая группа" })

            val msgNoId = Message(id = null, cid = 1L, chatId = 10L, senderId = 100L, text = "", time = 1_000L)
            vm.openOrDownloadFile(msgNoId, FileAttach(1L, "a.pdf", 10L))

            val msgWithId = Message(id = "777", cid = 2L, chatId = 10L, senderId = 100L, text = "", time = 1_000L)
            vm.openOrDownloadFile(msgWithId, FileAttach(99L, "report.pdf", 2048L))
            testDispatcher.scheduler.advanceUntilIdle()
        }
}
