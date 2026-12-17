package com.arch.session

import com.arch.accessibility.*
import com.arch.ai.*
import com.arch.command.*
import com.arch.input.*
import com.arch.protocol.*
import com.arch.screen.*
import com.arch.system.*
import com.arch.util.PropertiesReader
import com.arch.voice.*
import com.arch.wake.WakeWordEvent
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.*
import kotlinx.coroutines.flow.*
import kotlinx.datetime.Clock
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * Main Session Manager - Orchestrates all components for a Skydive session
 * Manages: Screen capture, Input injection, Voice assistant, AI providers, Command processing, Freefall protocol
 */

// ============================================================================
// SESSION CONFIGURATION
// ============================================================================

@Serializable
data class SessionConfig(
    // Brain connection
    val brainUrl: String = ProtocolConstants.DEFAULT_ENDPOINT,
    val autoConnectBrain: Boolean = true,
    
    // Screen capture
    val screenConfig: ScreenConfig = ScreenConfig(),
    
    // Input injection
    val inputConfig: InputConfig = InputConfig(),
    
    // Voice
    val voiceConfig: VoiceConfig = VoiceConfig(),
    
    // AI Planner
    val aiConfig: AiConfig = AiConfig(),
    
    // System Tray
    val trayConfig: TrayConfig = TrayConfig(),
    val enableTray: Boolean = true,
    
    // Session behavior
    val initialMode: Mode = Mode.DRY_RUN,
    val enableVoice: Boolean = true,
    val enableWakeWord: Boolean = false,
    val pushToTalkKey: String? = null, // e.g., "ctrl+space"
    
    // Safety
    val requireConfirmation: Boolean = true,
    val dangerousActions: List<String> = listOf("send", "submit", "delete", "pay", "password", "credential"),
    
    // Performance
    val targetFps: Int = 30,
    val maxFrameWidth: Int = 1920,
    val frameChangeThreshold: Double = 0.01 // 1% pixel change
)

// ============================================================================
// SESSION STATE
// ============================================================================

enum class SessionState {
    STOPPED, STARTING, CONNECTING, RUNNING, PAUSED, ERROR, STOPPING
}

@Serializable
data class SessionStatus(
    val state: SessionState,
    val mode: Mode,
    val currentTask: String? = null,
    val lastCommand: String? = null,
    val frameRate: Double = 0.0,
    val latency: Double = 0.0,
    val error: String? = null
)

// ============================================================================
// SESSION MANAGER
// ============================================================================

class SessionManager(private val config: SessionConfig) {
    
    // Core components
    private val screenCapture = ScreenCaptureFactory.create(config.screenConfig)
    private val inputInjection = InputInjectionFactory.create(config.inputConfig)
    private val voiceAssistant: VoiceAssistant by lazy {
        // Initialize properties reader
        PropertiesReader.init(File("."))
        
        val porcupineAccessKey = PropertiesReader.get("PORCUPINE_ACCESS_KEY", "")
        val porcupineKeywordPath = PropertiesReader.get("PORCUPINE_KEYWORD_PATH", "")
        val porcupineSensitivity = PropertiesReader.getFloat("PORCUPINE_SENSITIVITY", 0.5f)
        
        val voiceConfigWithPorcupine = config.voiceConfig.copy(
            porcupineAccessKey = if (porcupineAccessKey.isNotBlank()) porcupineAccessKey else config.voiceConfig.porcupineAccessKey,
            porcupineKeywordPath = if (PropertiesReader.get("PORCUPINE_KEYWORD_PATH", "").isNotBlank()) 
                PropertiesReader.get("PORCUPINE_KEYWORD_PATH", "") else config.voiceConfig.porcupineKeywordPath,
            porcupineSensitivity = if (PropertiesReader.getFloat("PORCUPINE_SENSITIVITY", -1f) >= 0f) 
                PropertiesReader.getFloat("PORCUPINE_SENSITIVITY", 0.5f) else config.voiceConfig.porcupineSensitivity
        )
        
        VoiceAssistant(voiceConfigWithPorcupine)
    }
    private val aiOrchestrator = AiOrchestrator(config.aiConfig)
    private val commandParser = CommandParser
    private val commandExecutor: CommandExecutor
    private val freefallClient: FreefallClient
    private val accessibilityProvider: AccessibilityProvider
    private val systemTray: SystemTray?
    
    // State
    private val state = MutableStateFlow(SessionState.STOPPED)
    private val status = MutableStateFlow(SessionStatus(SessionState.STOPPED, config.initialMode))
    private val currentMode = MutableStateFlow(config.initialMode)
    private val currentTask = MutableStateFlow<String?>(null)
    private val pendingCommands = MutableStateFlow<List<WireCommand>>(emptyList())
    private val pendingConfirmations = MutableStateFlow<ConfirmRequest?>(null)
    private val frameCount = AtomicReference(0L)
    private val lastFrameTime = AtomicReference(System.currentTimeMillis())
    
    // Coroutines
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var screenJob: Job? = null
    private var commandJob: Job? = null
    private var frameRateJob: Job? = null
    private var accessibilityJob: Job? = null
    private var isRunning = AtomicBoolean(false)
    private var isPaused = AtomicBoolean(false)
    
    // Channels for inter-component communication
    private val userInputChannel = Channel<String>(Channel.UNLIMITED)
    private val voiceCommandChannel = Channel<VoiceCommand>(Channel.UNLIMITED)
    private val commandQueue = Channel<ParsedCommand>(Channel.UNLIMITED)
    
    init {
        // Initialize properties reader
        PropertiesReader.init(File("."))
        
        // Create system tray
        systemTray = if (config.enableTray) {
            SystemTray.create(config.trayConfig) { action ->
                handleTrayAction(action)
            }
        } else null
        
        // Create accessibility provider
        val accessibilityConfig = AccessibilityConfig()
        accessibilityProvider = AccessibilityProvider.create(accessibilityConfig)
        
        // Create command executor with references
        commandExecutor = CommandExecutor(inputInjection, screenCapture, accessibilityProvider)
        
        // Create Freefall client
        val displays = screenCapture.displays
        freefallClient = FreefallClient(
            brainUrl = config.brainUrl,
            displays = displays,
            supportedModes = listOf(Mode.DRY_RUN, Mode.BACKGROUND, Mode.DRIVE, Mode.GUIDE),
            initialMode = config.initialMode,
            platform = detectPlatform()
        )
        
        setupEventHandlers()
    }
    
    // ========================================================================
    // PUBLIC API
    // ========================================================================
    
    /** Current session state */
    val sessionState: StateFlow<SessionState> = state
    
    /** Detailed status */
    val sessionStatus: StateFlow<SessionStatus> = status
    
    /** Current mode */
    val mode: StateFlow<Mode> = currentMode
    
    /** Current task */
    val task: StateFlow<String?> = currentTask
    
    /** Pending commands from brain */
    val commands: StateFlow<List<WireCommand>> = pendingCommands
    
    /** Pending confirmation requests */
    val confirmations: StateFlow<ConfirmRequest?> = pendingConfirmations
    
    /** Voice assistant state */
    val voiceState = voiceAssistant.state
    
    /** AI state */
    val aiState = aiOrchestrator.plannerState
    
    /** Screen capture frames */
    val screenFrames = screenCapture.frames
    
    /** Input injection pointer position */
    val pointerPosition = inputInjection.pointerPosition
    
    /** Start the session */
    suspend fun start(): Result<Unit> {
        if (isRunning.get()) return Result.success(Unit)
        
        state.value = SessionState.STARTING
        updateStatus()
        
        return try {
            // Initialize components in parallel
            val initResults = awaitAll(
                screenCapture.start(),
                inputInjection.initialize(),
                voiceAssistant.initialize(),
                aiOrchestrator.initialize(),
                accessibilityProvider.initialize(AccessibilityConfig()),
                systemTray?.initialize(config.trayConfig) ?: Result.success(Unit)
            )
            
            val failures = initResults.filter { it.isFailure }
            if (failures.isNotEmpty()) {
                throw failures.first().exceptionOrNull() ?: Exception("Initialization failed")
            }
            
            // Connect to brain if configured
            if (config.autoConnectBrain) {
                state.value = SessionState.CONNECTING
                updateStatus()
                
                val connectResult = freefallClient.connect()
                if (connectResult.isFailure) {
                    throw connectResult.exceptionOrNull() ?: Exception("Failed to connect to brain")
                }
                
                // Wait for session.created
                waitForSessionCreated()
            }
            
            isRunning.set(true)
            isPaused.set(false)
            state.value = SessionState.RUNNING
            
            // Start processing loops
            startProcessingLoops()
            
            // Start accessibility element refresh loop (for Background mode)
            accessibilityJob = scope.launch {
                while (isRunning.get()) {
                    if (!isPaused.get() && currentMode.value == Mode.BACKGROUND) {
                        accessibilityProvider.refreshElements()
                    }
                    delay(2000) // Refresh every 2 seconds in Background mode
                }
            }
            
            // Start voice if enabled
            if (config.enableVoice) {
                voiceAssistant.startListening()
                
                // Listen for wake word
                if (config.enableWakeWord) {
                    scope.launch { listenForWakeWord() }
                }
                
                // Listen for voice commands
                scope.launch { listenForVoiceCommands() }
            }
            
            updateStatus()
            Result.success(Unit)
        } catch (e: Exception) {
            state.value = SessionState.ERROR
            updateStatus(error = e.message)
            Result.failure(e)
        }
    }
    
    /** Stop the session */
    suspend fun stop(): Result<Unit> {
        if (!isRunning.get()) return Result.success(Unit)
        
        state.value = SessionState.STOPPING
        updateStatus()
        
        isRunning.set(false)
        isPaused.set(true)
        
        // Cancel processing loops
        screenJob?.cancel()
        commandJob?.cancel()
        frameRateJob?.cancel()
        accessibilityJob?.cancel()
        
        // Stop components
        awaitAll(
            screenCapture.stop(),
            inputInjection.shutdown(),
            voiceAssistant.stopListening(),
            freefallClient.disconnect(),
            accessibilityProvider.shutdown(),
            systemTray?.shutdown() ?: Result.success(Unit)
        )
        
        // Shutdown AI
        aiOrchestrator.shutdown()
        voiceAssistant.shutdown()
        
        scope.cancel()
        
        state.value = SessionState.STOPPED
        updateStatus()
        
        Result.success(Unit)
    }
    
    /** Pause the session (keep connections, stop processing) */
    suspend fun pause(): Result<Unit> {
        if (!isRunning.get() || isPaused.get()) return Result.success(Unit)
        
        isPaused.set(true)
        state.value = SessionState.PAUSED
        
        // Release all input
        inputInjection.releaseAll()
        
        // Send pause to brain
        freefallClient.sendInputNack(
            scope = NackScope.USER_INPUT,
            cmdIds = pendingCommands.value.map { it.cmdId },
            released = listOf("all")
        )
        
        updateStatus()
        Result.success(Unit)
    }
    
    /** Resume the session */
    suspend fun resume(): Result<Unit> {
        if (!isRunning.get() || !isPaused.get()) return Result.success(Unit)
        
        isPaused.set(false)
        state.value = SessionState.RUNNING
        updateStatus()
        Result.success(Unit)
    }
    
    /** Change mode */
    suspend fun setMode(mode: Mode): Result<Unit> {
        currentMode.value = mode
        config.inputConfig.mode = mode
        inputInjection.updateConfig(config.inputConfig)
        
        // Notify brain of mode change
        // (Would send a mode change event if protocol supports it)
        
        updateStatus()
        Result.success(Unit)
    }
    
    /** Send text input to brain (user typed) */
    suspend fun sendUserInput(text: String): Result<Unit> {
        userInputChannel.send(text)
        Result.success(Unit)
    }
    
    /** Send voice command */
    suspend fun sendVoiceCommand(command: VoiceCommand): Result<Unit> {
        voiceCommandChannel.send(command)
        Result.success(Unit)
    }
    
    /** Reply to confirmation request */
    suspend fun replyConfirmation(confirmId: String, approved: Boolean): Result<Unit> {
        freefallClient.replyConfirm(confirmId, approved)
        pendingConfirmations.value = null
        Result.success(Unit)
    }
    
    /** Trigger push-to-talk */
    suspend fun pushToTalk(): Result<Unit> {
        voiceAssistant.startListening()
        Result.success(Unit)
    }
    
    /** Release push-to-talk */
    suspend fun releasePushToTalk(): Result<Unit> {
        voiceAssistant.stopListening()
        Result.success(Unit)
    }
    
    // ========================================================================
    // EVENT HANDLERS SETUP
    // ========================================================================
    
    private fun setupEventHandlers() {
        // Freefall client events
        scope.launch {
            freefallClient.commands.collect { commands ->
                pendingCommands.value = commands
                // Queue commands for execution
                for (cmd in commands) {
                    val parsed = commandParser.parse(cmd.line, cmd.cmdId, cmd.frameSeq ?: 0, cmd.mode ?: currentMode.value)
                    commandQueue.send(parsed)
                }
            }
        }
        
        scope.launch {
            freefallClient.confirmRequests.collect { request ->
                request?.let {
                    pendingConfirmations.value = it
                    // Auto-deny in dry-run/guide mode
                    if (currentMode.value in setOf(Mode.DRY_RUN, Mode.GUIDE)) {
                        freefallClient.replyConfirm(it.confirmId, false)
                    }
                }
            }
        }
        
        scope.launch {
            freefallClient.labels.collect { label ->
                currentTask.value = label
                updateStatus()
            }
        }
        
        scope.launch {
            freefallClient.errors.collect { error ->
                error?.let {
                    state.value = SessionState.ERROR
                    updateStatus(error = it.message)
                }
            }
        }
        
        // Screen capture frame metadata
        scope.launch {
            screenCapture.frames.collect { frame ->
                frame?.let {
                    frameCount.getAndIncrement()
                    lastFrameTime.set(System.currentTimeMillis())
                    
                    // Send frame metadata to brain
                    freefallClient.sendFrameMeta(
                        seq = it.sequence,
                        width = it.width,
                        height = it.height,
                        display = it.displayId,
                        scale = it.scale,
                        captured = it.timestamp
                    )
                    
                    // Send screen frame (JPEG) - binary
                    // freefallClient.sendScreenFrame(it.timestamp, it.sequence, it.data)
                }
            }
        }
        
        // Input injection state
        scope.launch {
            inputInjection.pointerPosition.collect { pos ->
                // Send client state to brain periodically
                freefallClient.sendClientState(
                    pointer = PointerPosition(pos.x, pos.y, pos.displayId)
                )
            }
        }
    }
    
    // ========================================================================
    // TRAY ACTION HANDLER
    // ========================================================================
    
    private fun handleTrayAction(action: TrayAction) {
        scope.launch {
            when (action) {
                TrayAction.SHOW_WINDOW -> {
                    // Would show main window
                    systemTray?.setWindowVisible(true)
                }
                TrayAction.START_SESSION -> {
                    if (!isRunning.get()) {
                        start()
                    }
                }
                TrayAction.STOP_SESSION -> {
                    if (isRunning.get()) {
                        stop()
                    }
                }
                TrayAction.CYCLE_MODE -> {
                    val modes = listOf(Mode.DRY_RUN, Mode.BACKGROUND, Mode.DRIVE, Mode.GUIDE)
                    val currentIndex = modes.indexOf(currentMode.value)
                    val nextIndex = (currentIndex + 1) % modes.size
                    setMode(modes[nextIndex])
                }
                TrayAction.TOGGLE_VOICE -> {
                    if (voiceAssistant.state.value == com.arch.voice.VoiceAssistant.AssistantState.LISTENING) {
                        voiceAssistant.stopListening()
                    } else {
                        voiceAssistant.startListening()
                    }
                }
                TrayAction.OPEN_SETTINGS -> {
                    // Would open settings window
                    systemTray?.setWindowVisible(true)
                }
                TrayAction.QUIT_APP -> {
                    stop()
                    // App shutdown would be handled by UI layer
                }
            }
        }
    }
    
    // ========================================================================
    // PROCESSING LOOPS
    // ========================================================================
    
    private fun startProcessingLoops() {
        // Screen capture loop
        screenJob = scope.launch {
            while (isRunning.get()) {
                if (!isPaused.get()) {
                    screenCapture.captureFrame()
                }
                delay(1000 / config.targetFps)
            }
        }
        
        // Command execution loop
        commandJob = scope.launch {
            for (command in commandQueue) {
                if (!isRunning.get()) break
                if (isPaused.get()) {
                    delay(100)
                    continue
                }
                
                executeCommand(command)
            }
        }
        
        // User input processing loop
        scope.launch {
            for (input in userInputChannel) {
                if (!isRunning.get()) break
                processUserInput(input)
            }
        }
        
        // Voice command processing loop
        scope.launch {
            for (voiceCmd in voiceCommandChannel) {
                if (!isRunning.get()) break
                processVoiceCommand(voiceCmd)
            }
        }
        
        // Frame rate monitoring
        frameRateJob = scope.launch {
            while (isRunning.get()) {
                delay(1000)
                val count = frameCount.getAndSet(0)
                val elapsed = (System.currentTimeMillis() - lastFrameTime.get()) / 1000.0
                val fps = if (elapsed > 0) count / elapsed else 0.0
                updateStatus(frameRate = fps)
            }
        }
    }
    
    // ========================================================================
    // COMMAND EXECUTION
    // ========================================================================
    
    private suspend fun executeCommand(command: ParsedCommand) {
        // Check mode - in dry-run/guide, don't actually execute
        val mode = command.mode
        val shouldExecute = mode in setOf(Mode.BACKGROUND, Mode.DRIVE)
        
        if (!shouldExecute) {
            // Dry-run/guide: just report what would happen
            val result = ExecutionResult(
                cmdId = command.cmdId,
                ok = true,
                observed = mapOf("mode" to mode.name, "simulated" to command.originalLine)
            )
            sendCommandResult(result)
            return
        }
        
        // Execute command
        val result = commandExecutor.execute(command)
        
        // Send result to brain
        sendCommandResult(result)
        
        // If failed, send nack
        if (!result.ok) {
            freefallClient.sendInputNack(
                scope = NackScope.USER_INPUT,
                cmdIds = listOf(command.cmdId),
                released = emptyList()
            )
        }
    }
    
    private suspend fun sendCommandResult(result: ExecutionResult) {
        val commandResult = CommandResult(
            cmdId = result.cmdId,
            ok = result.ok,
            at = result.at,
            error = result.error,
            observed = result.observed
        )
        
        freefallClient.sendCommandResults(listOf(commandResult))
    }
    
    // ========================================================================
    // USER INPUT PROCESSING
    // ========================================================================
    
    private suspend fun processUserInput(text: String) {
        currentTask.value = "Processing: $text"
        
        // Get screen context
        val screenContext = getScreenContext()
        val accessibilityContext = getAccessibilityContext()
        
        // Process through AI orchestrator
        val result = aiOrchestrator.processRequest(text, screenContext, accessibilityContext)
        
        if (result.isSuccess) {
            val commands = result.getOrNull()!!
            
            // Send commands to brain as if they came from the model
            for ((index, cmd) in commands.withIndex()) {
                val wireCmd = WireCommand(
                    cmdId = "%04d".format(System.currentTimeMillis() + index),
                    line = cmd,
                    seq = index,
                    frameSeq = 0,
                    mode = currentMode.value,
                    target = Target(0.0, 0.0, 1)
                )
                commandQueue.send(commandParser.parse(cmd, wireCmd.cmdId, 0, currentMode.value))
            }
        }
    }
    
    // ========================================================================
    // VOICE COMMAND PROCESSING
    // ========================================================================
    
    private fun listenForWakeWord() {
        // Listen for wake word detection events from new Porcupine detector
        scope.launch {
            voiceAssistant.wakeWordEvents.collect { event ->
                when (event) {
                    is WakeWordEvent.Detected -> {
                        // Wake word detected - start listening for command
                        state.value = SessionState.LISTENING
                        voiceAssistant.startListening()
                        
                        // Notify brain
                        freefallClient.sendInputNack(
                            scope = NackScope.USER_INPUT,
                            cmdIds = emptyList(),
                            released = emptyList()
                        )
                    }
                    is WakeWordEvent.Error -> {
                        // Wake word error
                        println("Wake word error: ${event.message}")
                    }
                    else -> {}
                }
            }
        }
    }
    
    private fun listenForVoiceCommands() {
        // Voice assistant emits transcriptions
        voiceAssistant.lastTranscription.collect { transcription ->
            transcription?.let {
                if (it.isFinal && it.text.isNotBlank()) {
                    val voiceCmd = VoiceCommand(text = it.text, confidence = it.confidence)
                    voiceCommandChannel.send(voiceCmd)
                }
            }
        }
    }
    
    private suspend fun processVoiceCommand(voiceCmd: VoiceCommand) {
        // Check if it's an instant command (no model needed)
        if (isInstantCommand(voiceCmd.text)) {
            executeInstantCommand(voiceCmd.text)
        } else {
            // Send to brain for processing
            freefallClient.sendText(voiceCmd.text, spoken = true)
        }
    }
    
    private fun isInstantCommand(text: String): Boolean {
        val lower = text.lowercase().trim()
        return lower in setOf(
            "scroll down", "scroll up", "scroll down a bit",
            "next tab", "previous tab",
            "zoom in", "zoom out",
            "click", "double click", "right click",
            "type hello", "type hi"
        ) || lower.startsWith("press ") || lower.startsWith("open ")
    }
    
    private suspend fun executeInstantCommand(text: String) {
        // Map to command and execute locally
        val commands = mapInstantCommand(text)
        for (cmd in commands) {
            commandQueue.send(commandParser.parse(cmd, "%04d".format(System.currentTimeMillis()), 0, currentMode.value))
        }
    }
    
    private fun mapInstantCommand(text: String): List<String> {
        val lower = text.lowercase().trim()
        return when {
            lower.contains("scroll down") -> listOf("scroll 0 0 0 -500")
            lower.contains("scroll up") -> listOf("scroll 0 0 0 500")
            lower.contains("next tab") -> listOf("press ctrl+tab")
            lower.contains("previous tab") -> listOf("press ctrl+shift+tab")
            lower.contains("zoom in") -> listOf("press cmd+=")
            lower.contains("zoom out") -> listOf("press cmd+-")
            lower == "click" -> listOf("click 640 360")
            lower == "double click" -> listOf("double 640 360")
            lower == "right click" -> listOf("click 640 360 right")
            lower.startsWith("type ") -> listOf("type \"${text.substringAfter(" ")}\"")
            lower.startsWith("press ") -> listOf("press ${text.substringAfter(" ")}")
            lower.startsWith("open ") -> listOf("open \"${text.substringAfter(" ")}\"")
            else -> emptyList()
        }
    }
    
    // ========================================================================
    // HELPERS
    // ========================================================================
    
    private suspend fun waitForSessionCreated() {
        // Wait for session.created event
        var attempts = 0
        while (freefallClient.isSessionCreated.get() == false && attempts < 50) {
            delay(100)
            attempts++
        }
        if (!freefallClient.isSessionCreated.get()) {
            throw Exception("Timeout waiting for session creation")
        }
    }
    
    private fun getScreenContext(): String {
        val frame = screenCapture.frames.value
        return if (frame != null) {
            "Screen: ${frame.width}x${frame.height} @ ${frame.scale}x, Display ${frame.displayId}"
        } else {
            "No screen frame available"
        }
    }
    
    private fun getAccessibilityContext(): String? {
        // Would query accessibility provider
        return null
    }
    
    private fun detectPlatform(): Platform {
        return when (Platform.current) {
            Platform.Type.WINDOWS -> Platform.WINDOWS
            Platform.Type.MACOS -> Platform.MACOS
            Platform.Type.LINUX -> Platform.LINUX
            else -> Platform.WINDOWS
        }
    }
    
    private fun updateStatus(
        frameRate: Double? = null,
        latency: Double? = null,
        error: String? = null
    ) {
        status.value = SessionStatus(
            state = state.value,
            mode = currentMode.value,
            currentTask = currentTask.value,
            lastCommand = pendingCommands.value.lastOrNull()?.line,
            frameRate = frameRate ?: status.value.frameRate,
            latency = latency ?: status.value.latency,
            error = error
        )
    }
    
    // ========================================================================
    // CLEANUP
    // ========================================================================
    
    fun shutdown() {
        scope.cancel()
        commandExecutor.shutdown()
    }
}

// ============================================================================
// PLATFORM (reused)
// ============================================================================

object Platform {
    enum class Type { WINDOWS, MACOS, LINUX, JVM, UNKNOWN }
    
    val current: Type
        get() {
            val osName = System.getProperty("os.name").lowercase()
            return when {
                osName.contains("windows") -> Type.WINDOWS
                osName.contains("mac") -> Type.MACOS
                osName.contains("linux") -> Type.LINUX
                else -> Type.JVM
            }
        }
}
