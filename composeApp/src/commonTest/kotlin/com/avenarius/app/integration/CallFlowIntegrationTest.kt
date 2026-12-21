package com.avenarius.app.integration

import androidx.lifecycle.ViewModelStore
import com.avenarius.app.data.InMemoryStorage
import com.avenarius.app.data.Prefs
import com.avenarius.app.model.CallDirection
import com.avenarius.app.model.CallKind
import com.avenarius.app.model.CallSetup
import com.avenarius.app.model.CallStatus
import com.avenarius.app.model.Chat
import com.avenarius.app.model.IceServer
import com.avenarius.app.model.IncomingCall
import com.avenarius.app.net.CallEngine
import com.avenarius.app.net.CallEngineEvent
import com.avenarius.app.net.CallSession
import com.avenarius.app.net.CallSignaling
import com.avenarius.app.net.CallSignalingClient
import com.avenarius.app.net.MaxApi
import com.avenarius.app.ui.AppViewModel
import com.avenarius.app.ui.FakeMaxClient
import com.avenarius.app.ui.FakeVoicePlayer
import com.avenarius.app.ui.Screen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.buildJsonObject
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds

/**
 * Integration tests covering the full call lifecycle across [AppViewModel],
 * [CallSession], [CallSignalingClient], and [CallEngine].
 */
@OptIn(ExperimentalCoroutinesApi::class)
class CallFlowIntegrationTest {
    private class StubCallEngine : CallEngine {
        override val events = MutableSharedFlow<CallEngineEvent>(replay = 4, extraBufferCapacity = 16)
        val remoteDescriptions = mutableListOf<Pair<String, String>>()
        var micOn = true
        var cameraOn = false
        var speakerOn = false
        var closed = false

        override suspend fun createOffer(): String = "v=0\r\nlocal-offer"

        override suspend fun setRemoteDescription(
            type: String,
            sdp: String,
        ) {
            remoteDescriptions += type to sdp
        }

        override suspend fun createAnswer(): String = "v=0\r\nlocal-answer"

        override fun addRemoteCandidate(
            candidate: String,
            sdpMid: String?,
            sdpMLineIndex: Int?,
        ) = Unit

        override fun setMicEnabled(enabled: Boolean) {
            micOn = enabled
        }

        override fun setCameraEnabled(enabled: Boolean) {
            cameraOn = enabled
        }

        override fun setSpeakerEnabled(enabled: Boolean) {
            speakerOn = enabled
        }

        override fun switchCamera() = Unit

        override fun close() {
            closed = true
        }
    }

    private class StubSignalingClient : CallSignalingClient {
        override val remoteSdp = MutableSharedFlow<CallSignaling.RemoteSdp>(replay = 4, extraBufferCapacity = 16)
        override val remoteCandidate = MutableSharedFlow<CallSignaling.RemoteCandidate>(replay = 4, extraBufferCapacity = 16)
        override val events = MutableSharedFlow<CallSignaling.SignalingEvent>(replay = 4, extraBufferCapacity = 16)

        val sentSdp = mutableListOf<Triple<Long, String, String>>()
        val mediaChanges = mutableListOf<Pair<Boolean, Boolean>>()
        var connected = false
        var acceptedCalls = 0
        val hangups = mutableListOf<String>()
        var closed = false

        override suspend fun connect() {
            connected = true
            events.emit(CallSignaling.SignalingEvent.Connected(buildJsonObject {}))
        }

        override suspend fun sendSdp(
            participantId: Long,
            type: String,
            sdp: String,
        ) {
            sentSdp += Triple(participantId, type, sdp)
        }

        override suspend fun sendCandidate(
            participantId: Long,
            candidate: String,
            sdpMid: String?,
            sdpMLineIndex: Int?,
            usernameFragment: String?,
        ) = Unit

        override suspend fun acceptCall(
            micEnabled: Boolean,
            cameraEnabled: Boolean,
        ) {
            acceptedCalls++
        }

        override suspend fun changeMediaSettings(
            micEnabled: Boolean,
            cameraEnabled: Boolean,
        ) {
            mediaChanges += micEnabled to cameraEnabled
        }

        override suspend fun hangup(reason: String) {
            hangups += reason
        }

        override fun close() {
            closed = true
        }
    }

    private class CallEnabledFakeMaxClient(
        val delegate: FakeMaxClient = FakeMaxClient(),
    ) : MaxApi by delegate {
        val hangups = mutableListOf<Pair<String, String>>()
        val startedCalls = mutableListOf<Pair<Long, Boolean>>()
        val acceptedCalls = mutableListOf<String>()

        override suspend fun startCall(
            peerId: Long,
            isVideo: Boolean,
        ): CallSetup {
            startedCalls += peerId to isVideo
            return CallSetup(
                conversationId = "conv-out-1",
                internalId = 100L,
                externalId = "100",
                wsEndpoint = "wss://sfu.example.test/ws",
                iceServers = listOf(IceServer(listOf("stun:stun.example.test:3478"))),
            )
        }

        override suspend fun acceptCall(
            conversationId: String,
            peerId: Long,
            isVideo: Boolean,
        ): CallSetup {
            acceptedCalls += conversationId
            return CallSetup(
                conversationId = conversationId,
                internalId = 100L,
                externalId = "100",
                wsEndpoint = "wss://sfu.example.test/ws",
                iceServers = listOf(IceServer(listOf("stun:stun.example.test:3478"))),
            )
        }

        override suspend fun hangupCall(
            conversationId: String,
            reason: String,
            peerId: Long?,
        ) {
            hangups += conversationId to reason
        }
    }

    private lateinit var api: CallEnabledFakeMaxClient
    private lateinit var prefs: Prefs
    private var now: Long = 1_700_000_000_000L

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        api = CallEnabledFakeMaxClient()
        prefs = Prefs(InMemoryStorage()).apply { token = "valid-token" }
        api.delegate.chats =
            listOf(
                Chat(
                    id = 100L xor 200L,
                    title = "Олег",
                    lastMessageText = "Алло",
                    lastEventTime = 1_000L,
                ),
            )
        api.delegate.contacts = mapOf(200L to "Олег")
    }

    @AfterTest
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private suspend fun awaitUntil(
        description: String,
        timeoutMs: Long = 3_000L,
        condition: () -> Boolean,
    ) {
        withTimeout(timeoutMs) {
            while (!condition()) {
                delay(10.milliseconds)
            }
        }
        assertTrue(condition(), "Timed out waiting for: $description")
    }

    @Test
    fun outgoingAudioCallConnectsTogglesControlsAndHangsUpCleanly() =
        runBlocking {
            val engine = StubCallEngine()
            val signaling = StubSignalingClient()
            val session =
                CallSession(
                    api = api,
                    nowMs = { now },
                    engineFactory = { _, _ -> engine },
                    signalingFactory = { _, _ -> signaling },
                    offerGlareDelayMs = 10L,
                )
            val vm =
                AppViewModel(
                    prefs = prefs,
                    realClient = api,
                    voiceSendRetryDelayMs = 0,
                    voicePlayer = FakeVoicePlayer(),
                    callSession = session,
                    ioDispatcher = Dispatchers.Main.immediate,
                    spreadsheetFetcher = null,
                    groupCallsAvailable = false,
                )
            val store = ViewModelStore().apply { put("call-vm", vm) }
            try {
                awaitUntil("synced to CHATS") { vm.state.value.screen == Screen.CHATS }

                vm.startCall(userId = 200L, isVideo = false)
                awaitUntil("signaling connected") { signaling.connected }

                assertEquals(listOf(200L to false), api.startedCalls)
                assertEquals(
                    CallDirection.OUTGOING,
                    vm.state.value.call
                        ?.direction,
                )
                assertEquals(
                    "Олег",
                    vm.state.value.call
                        ?.peerName,
                )

                // Remote accepts -> caller sends SDP offer -> remote answers SDP -> ICE connects
                signaling.events.emit(CallSignaling.SignalingEvent.Accepted(200L))
                awaitUntil("offer sent over signaling") {
                    signaling.sentSdp.any { it.second == "offer" }
                }
                signaling.remoteSdp.emit(
                    CallSignaling.RemoteSdp(
                        type = "answer",
                        sdp = "v=0\r\nremote-answer",
                        participantId = 200L,
                    ),
                )
                awaitUntil("remote answer applied to engine") {
                    engine.remoteDescriptions.any { it.first == "answer" }
                }

                engine.events.emit(CallEngineEvent.Connected)
                awaitUntil("call state active") {
                    vm.state.value.call
                        ?.status == CallStatus.ACTIVE
                }

                // Toggle mic and speaker through AppViewModel
                vm.toggleCallMic()
                assertEquals(
                    false,
                    vm.state.value.call
                        ?.media
                        ?.micEnabled,
                )
                assertFalse(engine.micOn)

                vm.toggleCallSpeaker()
                assertEquals(
                    true,
                    vm.state.value.call
                        ?.media
                        ?.speakerOn,
                )
                assertTrue(engine.speakerOn)

                // Hang up and dismiss
                vm.hangupCall()
                awaitUntil("call ended and resources closed") {
                    vm.state.value.call
                        ?.status == CallStatus.ENDED && engine.closed && signaling.closed
                }
                assertTrue(api.hangups.any { it.first == "conv-out-1" })

                vm.dismissCall()
                awaitUntil("call cleared") { vm.state.value.call == null }
            } finally {
                session.clear()
                store.clear()
            }
        }

    @Test
    fun incomingCallRingsAcceptsConnectsAndHandlesRemoteHangup() =
        runBlocking {
            val engine = StubCallEngine()
            val signaling = StubSignalingClient()
            val session =
                CallSession(
                    api = api,
                    nowMs = { now },
                    engineFactory = { _, _ -> engine },
                    signalingFactory = { _, _ -> signaling },
                    offerGlareDelayMs = 10L,
                )
            val vm =
                AppViewModel(
                    prefs = prefs,
                    realClient = api,
                    voiceSendRetryDelayMs = 0,
                    voicePlayer = FakeVoicePlayer(),
                    callSession = session,
                    ioDispatcher = Dispatchers.Main.immediate,
                    spreadsheetFetcher = null,
                    groupCallsAvailable = false,
                )
            val store = ViewModelStore().apply { put("incoming-call-vm", vm) }
            try {
                awaitUntil("synced to CHATS") { vm.state.value.screen == Screen.CHATS }

                val setup =
                    CallSetup(
                        conversationId = "conv-in-42",
                        internalId = 100L,
                        externalId = "100",
                        wsEndpoint = "wss://sfu.example.test/ws",
                        iceServers = listOf(IceServer(listOf("stun:stun.example.test:3478"))),
                    )
                val incoming =
                    IncomingCall(
                        conversationId = "conv-in-42",
                        callerId = 200L,
                        chatId = 100L xor 200L,
                        kind = CallKind.AUDIO,
                        callerName = "Олег",
                        setup = setup,
                    )
                session.onIncomingCall(incoming, peerName = "Олег", peerAvatarUrl = null)

                awaitUntil("incoming call ringing in VM state") {
                    val call = vm.state.value.call
                    call?.status == CallStatus.RINGING && call.direction == CallDirection.INCOMING
                }

                vm.acceptCall()
                awaitUntil("signaling accept sent") { signaling.acceptedCalls == 1 }

                signaling.remoteSdp.emit(
                    CallSignaling.RemoteSdp(
                        type = "offer",
                        sdp = "v=0\r\nremote-offer",
                        participantId = 200L,
                    ),
                )
                awaitUntil("answer sent back") { signaling.sentSdp.any { it.second == "answer" } }

                engine.events.emit(CallEngineEvent.Connected)
                awaitUntil("incoming call active") {
                    vm.state.value.call
                        ?.status == CallStatus.ACTIVE
                }
                assertNotNull(vm.currentCallEngine())

                signaling.events.emit(CallSignaling.SignalingEvent.Hungup(reason = "HUNGUP", participantId = 200L))
                awaitUntil("remote hangup ends call") {
                    vm.state.value.call
                        ?.status == CallStatus.ENDED && engine.closed
                }

                vm.dismissCall()
                awaitUntil("call dismissed") { vm.state.value.call == null }
                assertNull(vm.currentCallEngine())
            } finally {
                session.clear()
                store.clear()
            }
        }
}
