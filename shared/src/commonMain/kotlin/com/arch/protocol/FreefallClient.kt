package com.arch.protocol

import io.ktor.client.*
import io.ktor.client.engine.cio.*
import io.ktor.client.plugins.websocket.*
import io.ktor.client.plugins.logging.*
import io.ktor.client.request.*
import io.ktor.http.*
import io.ktor.http.cio.websocket.*
import io.ktor.serialization.kotlinx.json.*
import io.ktor.util.*
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.*
import kotlinx.coroutines.flow.*
import kotlinx.datetime.Clock
import kotlinx.serialization.json.Json
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * Freefall WebSocket Client - connects to the brain server
 * Handles session lifecycle, command/result exchange, media streaming
 */
class FreefallClient(
    private val brainUrl: String = ProtocolConstants.DEFAULT_ENDPOINT,
    private val clientName: String = "SkydiveReplacement/1.0",
    private val displays: List<Display>,
    private val supportedModes: List<Mode> = ProtocolConstants.SUPPORTED_MODES,
    private val initialMode: Mode = ProtocolConstants.DEFAULT_MODE,
    private val capabilities: List<String> = listOf(
        ProtocolConstants.CAP_AX_QUERY,
        ProtocolConstants.CAP_AX_ELEMENTS,
        ProtocolConstants.CAP_LIVE,
        ProtocolConstants.CAP_VOICE_OUT,
        ProtocolConstants.CAP_DRAW,
        ProtocolConstants.CAP_DRAW_VISIBLE,
        ProtocolConstants.CAP_ROUTINES
    ),
    private val platform: Platform = Platform.WINDOWS, // Will be overridden per platform
    private val inputBackend: String = "compose",
    private val capture: Capture = Capture.SCREEN,
    private val confirmations: Boolean = true,
    private val appNotes: Boolean = true,
    private val ownerToken: String? = null
) {
    
    private val httpClient = HttpClient(CIO) {
        install(WebSockets)
        install(Logging) {
            level = LogLevel.ALL
        }
        install(JsonFeature) {
            serializer = FreefallJson.json
        }
        expectSuccess = false
    }
    
    private val sessionId = AtomicReference<String?>(null)
    private val brainVersion = AtomicReference<String?>(null)
    private val isConnected = AtomicBoolean(false)
    private val isSessionCreated = AtomicBoolean(false)
    
    // Event channels
    private val incomingChannel = Channel<Envelope>(Channel.UNLIMITED)
    private val outgoingChannel = Channel<Envelope>(Channel.UNLIMITED)
    private val mediaChannel = Channel<MediaFrame>(Channel.UNLIMITED)
    
    // Public flows for UI
    val labels = MutableStateFlow<String>("Disconnected")
    val tasks = MutableStateFlow<List<Envelope.TaskUpdated>>(emptyList())
    val commands = MutableStateFlow<List<Envelope.WireCommand>>(emptyList())
    val safetyEvents = MutableStateFlow<List<Envelope.SafetyEvent>>(emptyList())
    val confirmRequests = MutableStateFlow<Envelope.ConfirmRequest?>(null)
    val drawings = MutableStateFlow<List<Envelope.InkDraw>>(emptyList())
    val spokenReplies = MutableStateFlow<String>("")
    val errors = MutableStateFlow<Envelope.Error?>(null)
    val connectionState = MutableStateFlow<ConnectionState>(ConnectionState.DISCONNECTED)
    
    // Media streams
    val screenFrames = MutableStateFlow<MediaFrame?>(null)
    val audioOutFrames = MutableStateFlow<MediaFrame?>(null)
    
    // Coroutine scope
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    
    enum class ConnectionState {
        DISCONNECTED, CONNECTING, CONNECTED, SESSION_CREATED, ERROR
    }
    
    /**
     * Connect to the brain and start session
     */
    suspend fun connect(): Result<Unit> {
        if (isConnected.get()) return Result.success(Unit)
        
        connectionState.value = ConnectionState.CONNECTING
        
        return try {
            val webSocketSession = httpClient.webSocketSession(brainUrl) {
                // Handle incoming messages
                incoming.consumeEach { frame ->
                    when (frame) {
                        is Frame.Text -> {
                            try {
                                val envelope = frame.readText().toEnvelope()
                                incomingChannel.send(envelope)
                            } catch (e: Exception) {
                                println("Failed to parse envelope: ${e.message}")
                            }
                        }
                        is Frame.Binary -> {
                            try {
                                val mediaFrame = MediaFrame.fromByteArray(frame.readBytes())
                                mediaChannel.send(mediaFrame)
                            } catch (e: Exception) {
                                println("Failed to parse media frame: ${e.message}")
                            }
                        }
                        is Frame.Close -> {
                            handleDisconnect()
                        }
                    }
                }
            }
            
            isConnected.set(true)
            connectionState.value = ConnectionState.CONNECTED
            
            // Send session.create
            val sessionCreate = createSessionCreate()
            outgoingChannel.send(sessionCreate)
            
            // Start message loops
            scope.launch { sendLoop(webSocketSession) }
            scope.launch { receiveLoop() }
            scope.launch { mediaReceiveLoop() }
            
            Result.success(Unit)
        } catch (e: Exception) {
            connectionState.value = ConnectionState.ERROR
            errors.value = Envelope.Error("connection_failed", e.message ?: "Unknown error")
            Result.failure(e)
        }
    }
    
    private fun createSessionCreate(): Envelope.SessionCreate {
        val ownerNonce = ownerToken?.let { 
            java.util.UUID.randomUUID().toString().replace("-", "").substring(0, 32)
        }
        val ownerProof = ownerToken?.let { token ->
            val nonce = ownerNonce!!
            val message = "freefall owner app\n$nonce"
            hmacSha256Hex(token, message)
        }
        
        return Envelope.SessionCreate(
            client = clientName,
            displays = displays,
            modes = supportedModes,
            mode = initialMode,
            inputBackend = inputBackend,
            targetApp = null,
            capabilities = capabilities,
            driveConsent = false,
            capture = capture,
            confirmations = confirmations,
            platform = platform,
            appNotes = appNotes,
            ownerNonce = ownerNonce,
            ownerProof = ownerProof
        )
    }
    
    private suspend fun sendLoop(webSocketSession: WebSocketSession) {
        for (envelope in outgoingChannel) {
            if (!isConnected.get()) break
            try {
                webSocketSession.send(Frame.Text(envelope.toJsonString()))
            } catch (e: Exception) {
                println("Send failed: ${e.message}")
                handleDisconnect()
                break
            }
        }
    }
    
    private suspend fun receiveLoop() {
        for (envelope in incomingChannel) {
            handleEnvelope(envelope)
        }
    }
    
    private suspend fun mediaReceiveLoop() {
        for (mediaFrame in mediaChannel) {
            when (mediaFrame.header.kind) {
                MediaKind.VOICE_OUT -> audioOutFrames.value = mediaFrame
                MediaKind.SCREEN_FRAME -> screenFrames.value = mediaFrame // Echo for debugging
                MediaKind.AUDIO_IN -> { /* We send this, don't receive */ }
            }
        }
    }
    
    private fun handleEnvelope(envelope: Envelope) {
        when (envelope) {
            is Envelope.SessionCreated -> {
                sessionId.value = envelope.session
                brainVersion.value = envelope.brain
                isSessionCreated.set(true)
                connectionState.value = ConnectionState.SESSION_CREATED
                labels.value = "Connected to ${envelope.brain}"
            }
            is Envelope.LabelUpdated -> labels.value = envelope.label
            is Envelope.TaskUpdated -> {
                tasks.update { current ->
                    val existing = current.indexOfFirst { it.taskId == envelope.taskId }
                    if (existing >= 0) {
                        current.toMutableList().apply { set(existing, envelope) }
                    } else {
                        current + envelope
                    }
                }
            }
            is Envelope.Commands -> commands.value = envelope.cmds
            is Envelope.SafetyEvent -> safetyEvents.update { it + envelope }
            is Envelope.ConfirmRequest -> confirmRequests.value = envelope
            is Envelope.InkDraw -> drawings.update { it + envelope }
            is Envelope.Say -> spokenReplies.value = envelope.text
            is Envelope.Error -> errors.value = envelope
            is Envelope.LiveState -> { /* Handle live state */ }
            is Envelope.LiveTranscript -> { /* Handle live transcript */ }
            is Envelope.LiveActivity -> { /* Handle live activity */ }
            is Envelope.AxQueryBrain -> { /* Handle AX query from brain */ }
            else -> println("Unhandled envelope: ${envelope.type}")
        }
    }
    
    /**
     * Send text input to the brain (user typed or spoke)
     */
    suspend fun sendText(text: String, routineOnly: Boolean = false, replay: Boolean = false, spoken: Boolean = false) {
        val envelope = Envelope.InputTextAppend(
            text = text,
            routineOnly = routineOnly,
            replay = replay,
            spoken = spoken
        )
        outgoingChannel.send(envelope)
    }
    
    /**
     * Send command results back to brain
     */
    suspend fun sendCommandResults(results: List<Envelope.CommandResult>) {
        val envelope = Envelope.CommandResults(results = results)
        outgoingChannel.send(envelope)
    }
    
    /**
     * Send input nack (user interrupted, escape, permission denied)
     */
    suspend fun sendInputNack(scope: NackScope, cmdIds: List<String>, released: List<String>) {
        val envelope = Envelope.InputNack(scope, cmdIds, released)
        outgoingChannel.send(envelope)
    }
    
    /**
     * Task control
     */
    suspend fun activateTask(taskId: String) {
        outgoingChannel.send(Envelope.TaskAction(taskId))
    }
    
    suspend fun dismissTask(taskId: String) {
        outgoingChannel.send(Envelope.TaskDismiss(taskId))
    }
    
    suspend fun finishTask(taskId: String) {
        outgoingChannel.send(Envelope.TaskFinish(taskId))
    }
    
    /**
     * Confirm/deny a confirmation request
     */
    suspend fun replyConfirm(confirmId: String, approved: Boolean) {
        val envelope = Envelope.ConfirmReply(confirmId, approved)
        outgoingChannel.send(envelope)
    }
    
    /**
     * Send client state update (pointer, held keys, focused app/element)
     */
    suspend fun sendClientState(
        held: List<String> = emptyList(),
        frontmostApp: String? = null,
        frontmostBundle: String? = null,
        pointer: Pointer,
        driveConsent: Boolean = false,
        axFocus: AxFocus? = null,
        framesHeld: String? = null,
        framesHeldSince: Double? = null
    ) {
        val envelope = Envelope.ClientState(
            held = held,
            frontmostApp = frontmostApp,
            frontmostBundle = frontmostBundle,
            pointer = pointer,
            driveConsent = driveConsent,
            axFocus = axFocus,
            framesHeld = framesHeld,
            framesHeldSince = framesHeldSince
        )
        outgoingChannel.send(envelope)
    }
    
    /**
     * Send screen frame metadata
     */
    suspend fun sendFrameMeta(
        seq: Int,
        width: Int? = null,
        height: Int? = null,
        display: Int? = null,
        scale: Double? = null,
        changedRect: List<Int>? = null,
        region: List<Double>? = null,
        windows: Int? = null,
        captured: Double? = null
    ) {
        val envelope = Envelope.FrameMeta(
            seq = seq,
            width = width,
            height = height,
            display = display,
            scale = scale,
            changedRect = changedRect,
            region = region,
            windows = windows,
            captured = captured
        )
        outgoingChannel.send(envelope)
    }
    
    /**
     * Send screen frame (JPEG) - binary frame
     */
    suspend fun sendScreenFrame(timestamp: Double, sequence: Int, jpegData: ByteArray) {
        val header = MediaHeader(MediaKind.SCREEN_FRAME, timestamp, sequence)
        val frame = MediaFrame(header, jpegData)
        // Send as binary via websocket
        // Note: Ktor websocket doesn't expose binary send easily, we'd need to use lower level
        // For now, queue it
        mediaChannel.send(frame)
    }
    
    /**
     * Send audio input (PCM16 24kHz mono) - binary frame
     */
    suspend fun sendAudioInput(timestamp: Double, sequence: Int, pcmData: ByteArray) {
        val header = MediaHeader(MediaKind.AUDIO_IN, timestamp, sequence)
        val frame = MediaFrame(header, pcmData)
        mediaChannel.send(frame)
    }
    
    /**
     * Send AX query result
     */
    suspend fun sendAxResult(queryId: String, elements: List<AxElement>, app: String? = null) {
        val envelope = Envelope.AxResult(
            queryId = queryId,
            app = app,
            elements = elements
        )
        outgoingChannel.send(envelope)
    }
    
    /**
     * Send AX elements table
     */
    suspend fun sendAxElements(table: String, frameSeq: Int, frame: List<Int>, elements: List<AxElement>) {
        val envelope = Envelope.AxElements(
            table = table,
            frameSeq = frameSeq,
            frame = frame,
            elements = elements
        )
        outgoingChannel.send(envelope)
    }
    
    /**
     * Send memory set
     */
    suspend fun sendMemory(text: String) {
        val envelope = Envelope.MemorySet(text = text)
        outgoingChannel.send(envelope)
    }
    
    /**
     * Send routines
     */
    suspend fun sendRoutines(routines: List<Envelope.Routine>) {
        val envelope = Envelope.RoutinesSet(routines = routines)
        outgoingChannel.send(envelope)
    }
    
    /**
     * Send answer insert
     */
    suspend fun sendAnswerInsert(text: String) {
        val envelope = Envelope.AnswerInsert(text = text)
        outgoingChannel.send(envelope)
    }
    
    /**
     * Send draw event
     */
    suspend fun sendDrawEvent(kind: DrawEventKind, ids: List<String> = emptyList(), by: DrawEventBy = DrawEventBy.USER) {
        val envelope = Envelope.DrawEvent(kind = kind, ids = ids, by = by)
        outgoingChannel.send(envelope)
    }
    
    /**
     * Start live mode
     */
    suspend fun startLive(provider: String? = null, speak: Boolean? = null) {
        val envelope = Envelope.LiveStart(provider, speak)
        outgoingChannel.send(envelope)
    }
    
    /**
     * Stop live mode
     */
    suspend fun stopLive() {
        outgoingChannel.send(Envelope.LiveStop)
    }
    
    /**
     * Send AX query to brain
     */
    suspend fun sendAxQuery(queryId: String, app: String? = null) {
        val envelope = Envelope.AxQuery(queryId, app)
        outgoingChannel.send(envelope)
    }
    
    private fun handleDisconnect() {
        isConnected.set(false)
        isSessionCreated.set(false)
        connectionState.value = ConnectionState.DISCONNECTED
        labels.value = "Disconnected"
    }
    
    /**
     * Disconnect and cleanup
     */
    fun disconnect() {
        scope.cancel()
        httpClient.close()
        handleDisconnect()
    }
    
    // HMAC-SHA256 for owner proof
    private fun hmacSha256Hex(key: String, message: String): String {
        val mac = javax.crypto.Mac.getInstance("HmacSHA256")
        val secretKey = javax.crypto.spec.SecretKeySpec(key.toByteArray(), "HmacSHA256")
        mac.init(secretKey)
        val hash = mac.doFinal(message.toByteArray())
        return hash.joinToString("") { "%02x".format(it) }
    }
}

// ============================================================================
// FAKE BRAIN FOR TESTING/DRY-RUN
// ============================================================================

/**
 * Fake brain implementation for dry-run mode and testing
 * Simulates the Freefall brain protocol locally without external server
 */
class FakeBrain(
    private val client: FreefallClient
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val commandQueue = Channel<Envelope.WireCommand>(Channel.UNLIMITED)
    private var frameSequence = 0
    
    fun start() {
        scope.launch { commandProcessor() }
    }
    
    fun stop() {
        scope.cancel()
    }
    
    private suspend fun commandProcessor() {
        // Simulate session.created
        delay(100)
        client.handleEnvelope(Envelope.SessionCreated(
            session = "fake_session_${System.currentTimeMillis()}",
            brain = "fake-brain/1.0",
            provider = "fake:demo",
            decider = "local",
            stt = "off",
            routines = false,
            voiceLocal = false
        ))
        
        // Listen for commands from client
        for (cmd in client.commands) {
            commandQueue.send(cmd)
        }
    }
    
    /**
     * Process a user request and generate fake commands
     */
    suspend fun processRequest(text: String): List<Envelope.WireCommand> {
        frameSequence++
        return when (text.lowercase().trim()) {
            "scroll down" -> listOf(
                createCommand("scroll 0 0 0 -500", frameSequence)
            )
            "scroll up" -> listOf(
                createCommand("scroll 0 0 0 500", frameSequence)
            )
            "click" -> listOf(
                createCommand("click 640 360", frameSequence)
            )
            "type hello" -> listOf(
                createCommand("type \"hello\"", frameSequence)
            )
            "open safari", "open chrome", "open browser" -> listOf(
                createCommand("open \"Safari\"", frameSequence)
            )
            else -> listOf(
                createCommand("say \"I heard: $text. This is a dry run.\"", frameSequence)
            )
        }
    }
    
    private fun createCommand(line: String, frameSeq: Int): Envelope.WireCommand {
        return Envelope.WireCommand(
            cmdId = "%04d".format(frameSeq),
            line = line,
            seq = frameSeq,
            frameSeq = frameSeq,
            mode = Mode.DRY_RUN,
            target = Target(640.0, 360.0, 1)
        )
    }
}
