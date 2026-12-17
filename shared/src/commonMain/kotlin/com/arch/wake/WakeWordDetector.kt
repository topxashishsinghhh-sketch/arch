package com.arch.wake

import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.datetime.Clock

/**
 * Wake Word Detector - Cross-platform interface for "Hey Assistant" detection
 * Uses Picovoice Porcupine (free tier for personal use)
 * No API keys required for local inference
 */

// ============================================================================
// CONFIGURATION
// ============================================================================

@Serializable
data class WakeWordConfig(
    val accessKey: String = "",           // Picovoice AccessKey (free at console.picovoice.ai)
    val keyword: String = "hey assistant", // Keyword to detect
    val keywordPath: String? = null,      // Custom .ppn file path (optional)
    val sensitivity: Float = 0.5f,        // 0.0 - 1.0 (higher = more sensitive)
    val modelPath: String? = null,        // Custom language model (optional)
    val libraryPath: String? = null,      // Native library path (optional)
    val inputSampleRate: Int = 16000,     // Must match Porcupine requirement
    val frameLength: Int = 512,           // Must match Porcupine requirement
    val enableAutoStart: Boolean = true
)

// ============================================================================
// EVENTS
// ============================================================================

sealed class WakeWordEvent {
    data class Detected(
        val keyword: String,
        val confidence: Float,
        val timestamp: Double = Clock.System.now().toEpochMilliseconds() / 1000.0
    ) : WakeWordEvent()
    
    data class Error(val message: String) : WakeWordEvent()
    
    object Started : WakeWordEvent()
    object Stopped : WakeWordEvent()
}

// ============================================================================
// INTERFACE
// ============================================================================

interface WakeWordDetector {
    val state: StateFlow<DetectorState>
    val events: MutableStateFlow<WakeWordEvent>
    
    suspend fun initialize(config: WakeWordConfig): Result<Unit>
    suspend fun start(): Result<Unit>
    suspend fun stop(): Result<Unit>
    suspend fun shutdown(): Result<Unit>
    
    /** Process audio frame (for external audio input) */
    suspend fun processFrame(pcmData: ShortArray): Result<Boolean> // Returns true if wake word detected
    
    companion object {
        fun create(config: WakeWordConfig): WakeWordDetector {
            return when (Platform.current) {
                Platform.Type.WINDOWS -> PorcupineWakeWordDetector(config)
                Platform.Type.MACOS -> PorcupineWakeWordDetector(config)
                Platform.Type.LINUX -> PorcupineWakeWordDetector(config)
                else -> DummyWakeWordDetector(config)
            }
        }
    }
}

enum class DetectorState {
    UNINITIALIZED, INITIALIZING, READY, LISTENING, DETECTED, ERROR
}

// ============================================================================
// BASE IMPLEMENTATION
// ============================================================================

abstract class BaseWakeWordDetector(protected val config: WakeWordConfig) : WakeWordDetector {
    override val state = MutableStateFlow(DetectorState.UNINITIALIZED)
    override val events = MutableStateFlow<WakeWordEvent>(WakeWordEvent.Stopped)
    protected var isListening = false
    
    override suspend fun processFrame(pcmData: ShortArray): Result<Boolean> {
        return Result.failure(UnsupportedOperationException("Use platform-specific implementation"))
    }
}

// ============================================================================
// PLATFORM IMPLEMENTATIONS (expect/actual)
// ============================================================================

expect class PorcupineWakeWordDetector(config: WakeWordConfig) : BaseWakeWordDetector(config) {
    override suspend fun initialize(config: WakeWordConfig): Result<Unit>
    override suspend fun start(): Result<Unit>
    override suspend fun stop(): Result<Unit>
    override suspend fun shutdown(): Result<Unit>
    override suspend fun processFrame(pcmData: ShortArray): Result<Boolean>
    companion object {
        fun isSupported(): Boolean
    }
}

// JVM fallback for development
actual class JvmPorcupineWakeWordDetector(actualConfig: WakeWordConfig) : BaseWakeWordDetector(actualConfig) {
    override suspend fun initialize(config: WakeWordConfig): Result<Unit> {
        state.value = DetectorState.INITIALIZING
        
        return try {
            // Check if Porcupine library is available
            if (!isPorcupineAvailable()) {
                state.value = DetectorState.ERROR
                return Result.failure(Exception("Porcupine library not found. Add porcupine-java dependency."))
            }
            
            state.value = DetectorState.READY
            if (config.enableAutoStart) {
                start()
            }
            Result.success(Unit)
        } catch (e: Exception) {
            state.value = DetectorState.ERROR
            Result.failure(e)
        }
    }
    
    private fun isPorcupineAvailable(): Boolean {
        return try {
            Class.forName("ai.picovoice.porcupine.Porcupine")
            true
        } catch (e: ClassNotFoundException) {
            false
        }
    }
    
    override suspend fun start(): Result<Unit> {
        if (isListening) return Result.success(Unit)
        
        state.value = DetectorState.LISTENING
        isListening = true
        events.value = WakeWordEvent.Started
        
        // In a real implementation, this would start the audio processing loop
        // For JVM fallback, we simulate
        scope.launch {
            while (isListening) {
                delay(100)
            }
        }
        
        Result.success(Unit)
    }
    
    override suspend fun stop(): Result<Unit> {
        if (!isListening) return Result.success(Unit)
        
        isListening = false
        state.value = DetectorState.READY
        events.value = WakeWordEvent.Stopped
        Result.success(Unit)
    }
    
    override suspend fun shutdown(): Result<Unit> {
        stop()
        state.value = DetectorState.UNINITIALIZED
        Result.success(Unit)
    }
    
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    
    companion object {
        actual fun isSupported(): Boolean = true
    }
}

// Dummy fallback
class DummyWakeWordDetector(config: WakeWordConfig) : BaseWakeWordDetector(config) {
    override suspend fun initialize(config: WakeWordConfig): Result<Unit> = Result.failure(
        UnsupportedOperationException("Wake word detection not supported on this platform")
    )
    override suspend fun start(): Result<Unit> = Result.failure(
        UnsupportedOperationException("Wake word detection not supported on this platform")
    )
    override suspend fun stop(): Result<Unit> = Result.success(Unit)
    override suspend fun shutdown(): Result<Unit> = Result.success(Unit)
    companion object {
        fun isSupported(): Boolean = false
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