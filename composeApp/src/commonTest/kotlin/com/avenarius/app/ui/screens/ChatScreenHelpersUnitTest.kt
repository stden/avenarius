package com.avenarius.app.ui.screens

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.avenarius.app.model.BotButton
import com.avenarius.app.model.ContactCard
import com.avenarius.app.model.FileAttach
import com.avenarius.app.model.GeoPoint
import com.avenarius.app.model.LinkPreview
import com.avenarius.app.model.MediaAttach
import com.avenarius.app.model.MediaType
import com.avenarius.app.model.Message
import com.avenarius.app.model.PendingAttach
import com.avenarius.app.model.PickedKind
import com.avenarius.app.model.Poll
import com.avenarius.app.model.ReplyInfo
import com.avenarius.app.model.ServiceEvent
import com.avenarius.app.model.UploadState
import com.avenarius.app.model.VoiceAttach
import com.avenarius.app.ui.ensureBuildFingerprint
import com.avenarius.app.ui.runSupportedComposeUiTest
import com.avenarius.app.ui.theme.Accent
import com.avenarius.app.ui.theme.AvenariusTheme
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class ChatScreenHelpersUnitTest {
    @BeforeTest
    fun setUp() {
        ensureBuildFingerprint()
    }

    private fun baseMessage() =
        Message(
            id = "m1",
            cid = 1L,
            chatId = 10L,
            senderId = 2L,
            text = "Привет",
            time = 1_000L,
        )

    @Test
    fun messageContentTypeClassifiesAllStructuralBuckets() {
        val photo = MediaAttach(MediaType.PHOTO, url = "https://example.com/p.jpg", width = 640, height = 480)
        val videoNote =
            MediaAttach(
                MediaType.VIDEO,
                url = "https://example.com/v.mp4",
                width = 360,
                height = 360,
                isVideoNote = true,
            )
        val pending = PendingAttach(preview = null, kind = PickedKind.PHOTO, state = UploadState.UPLOADING, progress = 0.5f)

        assertEquals("text", messageContentType(baseMessage()))
        assertEquals("reply_text", messageContentType(baseMessage().copy(replyTo = ReplyInfo(1L, "hi", "r1"))))
        assertEquals(
            "rich",
            messageContentType(baseMessage().copy(linkPreview = LinkPreview("https://a.test", "A", null, null))),
        )
        assertEquals("rich", messageContentType(baseMessage().copy(location = GeoPoint(55.75, 37.61))))
        assertEquals("rich", messageContentType(baseMessage().copy(contact = ContactCard(5L, "Иван", "+79990001122"))))
        assertEquals("rich", messageContentType(baseMessage().copy(buttons = listOf(listOf(BotButton("OK", type = "CALLBACK"))))))
        assertEquals("file", messageContentType(baseMessage().copy(files = listOf(FileAttach(1L, "doc.pdf", 128L)))))
        assertEquals("media", messageContentType(baseMessage().copy(media = listOf(photo))))
        assertEquals("media", messageContentType(baseMessage().copy(pending = listOf(pending))))
        assertEquals("media", messageContentType(baseMessage().copy(media = listOf(videoNote, photo))))
        assertEquals("poll", messageContentType(baseMessage().copy(poll = Poll(1L, "Вопрос", 0, emptyList(), 0))))
        assertEquals("voice", messageContentType(baseMessage().copy(voice = VoiceAttach(1L, 5))))
        assertEquals("video_note", messageContentType(baseMessage().copy(media = listOf(videoNote))))
        assertEquals("sticker", messageContentType(baseMessage().copy(stickerUrl = "https://example.com/s.webp")))
        assertEquals("service", messageContentType(baseMessage().copy(service = ServiceEvent("new", actorId = 1L, title = "Группа"))))
    }

    @Test
    fun messageContentTypeRespectsPriorityPrecedence() {
        val videoNote =
            MediaAttach(
                MediaType.VIDEO,
                url = "https://example.com/v.mp4",
                width = 360,
                height = 360,
                isVideoNote = true,
            )
        val voice = VoiceAttach(1L, 5)
        val poll = Poll(1L, "Опрос", 0, emptyList(), 0)
        val file = FileAttach(1L, "doc.pdf", 128L)

        // service > sticker > video_note > voice > poll > media > file > rich > reply_text
        val all =
            baseMessage().copy(
                service = ServiceEvent("new", actorId = 1L),
                stickerUrl = "https://example.com/s.webp",
                media = listOf(videoNote),
                voice = voice,
                poll = poll,
                files = listOf(file),
                linkPreview = LinkPreview("https://a.test", "A", null, null),
                replyTo = ReplyInfo(1L, "hi", "r1"),
            )
        assertEquals("service", messageContentType(all))
        assertEquals("sticker", messageContentType(all.copy(service = null)))
        assertEquals("video_note", messageContentType(all.copy(service = null, stickerUrl = null)))
        assertEquals("voice", messageContentType(all.copy(service = null, stickerUrl = null, media = emptyList())))
        assertEquals("poll", messageContentType(all.copy(service = null, stickerUrl = null, media = emptyList(), voice = null)))
    }

    @Test
    fun chatErrorBannerRendersNothingWhenNullAndDismissesOnClick() =
        runSupportedComposeUiTest {
            var dismissed = 0
            setContent {
                AvenariusTheme(dark = false, accent = Accent.BLUE, uiScale = 1f, fontScale = 1f) {
                    ChatErrorBanner(error = null, onDismiss = { dismissed++ })
                    ChatErrorBanner(error = "Не удалось отправить", onDismiss = { dismissed++ })
                }
            }
            onNodeWithText("Не удалось отправить").assertIsDisplayed()
            onNodeWithContentDescription("Закрыть ошибку").performClick()
            assertEquals(1, dismissed)
        }
}
