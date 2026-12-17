package com.arch.voice

import com.arch.wake.*
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.*
import kotlinx.coroutines.flow.*
import kotlinx.datetime.Clock
import kotlinx.serialization.*
import kotlinx.serialization.json.Json
import java.util.concurrent.atomic.AtomicReference

/**
 * Voice Assistant Module - Based on Arch-AI patterns
 * Handles Speech-to-Text (STT), Text-to-Speech (TTS), and Voice Activity Detection (VAD)
 * Supports multiple providers: Local (Whisper.cpp), OpenAI, DeepSeek, Gemini, etc.
 */

// ============================================================================
// DATA CLASSES
// ============================================================================

@Serializable
data class VoiceConfig(
    val sttProvider: SttProvider = SttProvider.LOCAL_WHISPER,
    val ttsProvider: TtsProvider = TtsProvider.PIPER,  // Default to local Piper
    val language: String = "en",
    val wakeWord: String? = "hey assistant",
    val vadEnabled: Boolean = true,
    val vadThreshold: Float = 0.5f,
    val sampleRate: Int = 16000,
    val chunkSize: Int = 1024,
    // Whisper.cpp STT
    val whisperModel: String = "base",
    val whisperServerUrl: String = "http://127.0.0.1:8178/v1/audio/transcriptions",
    // Piper TTS
    val piperServerUrl: String = "http://127.0.0.1:5000",
    val piperVoice: String = "en_US-lessac-medium",  // Default voice
    val piperLengthScale: Float = 1.0f,
    val piperNoiseScale: Float = 0.667f,
    val piperNoiseW: Float = 0.8f,
    // Wake Word (Porcupine)
    val porcupineAccessKey: String = "",       // Get free key at console.picovoice.ai
    val porcupineKeyword: String = "hey assistant",
    val porcupineKeywordPath: String? = null,  // Custom .ppn file path
    val porcupineSensitivity: Float = 0.5f,
    val porcupineModelPath: String? = null,
    // API keys (optional)
    val openAiApiKey: String? = null,
    val geminiApiKey: String? = null,
    val deepSeekApiKey: String? = null,
    // Legacy TTS config (for OpenAI TTS)
    val ttsVoice: String = "alloy",
    val ttsSpeed: Float = 1.0f
)

enum class SttProvider {
    LOCAL_WHISPER,           // whisper.cpp server on localhost
    OPENAI_WHISPER,          // OpenAI Whisper API
    GEMINI,                  // Google Gemini STT
    DEEPSEEK,                // DeepSeek ASR
    SYSTEM,                  // Platform native (Android SpeechRecognizer, etc.)
    FAKE                     // For testing
}

enum class TtsProvider {
    SYSTEM,                  // Platform native TTS
    OPENAI_TTS,              // OpenAI TTS API
    PIPER,                   // Piper TTS (local)
    COQUI,                   // Coqui TTS (local)
    FAKE                     // For testing
}

data class TranscriptionResult(
    val text: String,
    val confidence: Float,
    val language: String,
    val duration: Double,
    val isFinal: Boolean,
    val timestamp: Double = Clock.System.now().toEpochMilliseconds() / 1000.0
)

data class VoiceCommand(
    val text: String,
    val timestamp: Double = Clock.System.now().toEpochMilliseconds() / 1000.0,
    val confidence: Float = 1.0f
)

// ============================================================================
// SPEECH-TO-TEXT INTERFACE
// ============================================================================

interface SpeechToText {
    val state: StateFlow<SttState>
    val transcriptions: MutableStateFlow<TranscriptionResult>
    
    suspend fun initialize(config: VoiceConfig): Result<Unit>
    suspend fun startListening(): Result<Unit>
    suspend fun stopListening(): Result<Unit>
    suspend fun shutdown(): Result<Unit>
    suspend fun transcribeAudio(audioData: ByteArray, sampleRate: Int): Result<TranscriptionResult>
    
    companion object {
        fun create(config: VoiceConfig): SpeechToText {
            return when (config.sttProvider) {
                SttProvider.LOCAL_WHISPER -> LocalWhisperStt(config)
                SttProvider.OPENAI_WHISPER -> OpenAiWhisperStt(config)
                SttProvider.GEMINI -> GeminiStt(config)
                SttProvider.DEEPSEEK -> DeepSeekStt(config)
                SttProvider.SYSTEM -> SystemStt(config)
                SttProvider.FAKE -> FakeStt(config)
            }
        }
    }
}

enum class SttState {
    UNINITIALIZED, INITIALIZING, READY, LISTENING, PROCESSING, ERROR
}

// ============================================================================
// TEXT-TO-SPEECH INTERFACE
// ============================================================================

interface TextToSpeech {
    val state: StateFlow<TtsState>
    
    suspend fun initialize(config: VoiceConfig): Result<Unit>
    suspend fun speak(text: String): Result<Unit>
    suspend fun stop(): Result<Unit>
    suspend fun shutdown(): Result<Unit>
    suspend fun synthesize(text: String): Result<ByteArray> // Returns audio data
    
    companion object {
        fun create(config: VoiceConfig): TextToSpeech {
            return when (config.ttsProvider) {
                TtsProvider.SYSTEM -> SystemTts(config)
                TtsProvider.OPENAI_TTS -> OpenAiTts(config)
                TtsProvider.PIPER -> PiperTts(config)
                TtsProvider.COQUI -> CoquiTts(config)
                TtsProvider.FAKE -> FakeTts(config)
            }
        }
    }
}

enum class TtsState {
    UNINITIALIZED, INITIALIZING, READY, SPEAKING, ERROR
}

// ============================================================================
// VOICE ACTIVITY DETECTION
// ============================================================================

interface VoiceActivityDetector {
    val voiceActivity: MutableStateFlow<Boolean>
    val audioLevel: MutableStateFlow<Float>
    
    suspend fun initialize(config: VoiceConfig): Result<Unit>
    suspend fun processAudio(audioData: ByteArray): Result<Unit>
    suspend fun shutdown(): Result<Unit>
    
    companion object {
        fun create(config: VoiceConfig): VoiceActivityDetector {
            return SileroVad(config)
        }
    }
}

// ============================================================================
// IMPLEMENTATIONS - STT
// ============================================================================

// Local Whisper.cpp server
class LocalWhisperStt(private val config: VoiceConfig) : SpeechToText {
    override val state = MutableStateFlow(SttState.UNINITIALIZED)
    override val transcriptions = MutableStateFlow<TranscriptionResult>(
        TranscriptionResult("", 0f, config.language, 0.0, false)
    )
    
    private val httpClient = io.ktor.client.HttpClient(io.ktor.client.engine.cio.CIO) {
        install(io.ktor.client.plugins.logging.Logging) {
            level = io.ktor.client.plugins.logging.LogLevel.NONE
        }
    }
    
    override suspend fun initialize(config: VoiceConfig): Result<Unit> {
        state.value = SttState.INITIALIZING
        return try {
            // Test connection to whisper server
            val response = httpClient.get(config.whisperServerUrl.replace("/v1/audio/transcriptions", "/health"))
            if (response.status.isSuccess()) {
                state.value = SttState.READY
                Result.success(Unit)
            } else {
                state.value = SttState.ERROR
                Result.failure(Exception("Whisper server not responding"))
            }
        } catch (e: Exception) {
            state.value = SttState.ERROR
            Result.failure(e)
        }
    }
    
    override suspend fun startListening(): Result<Unit> {
        state.value = SttState.LISTENING
        Result.success(Unit)
    }
    
    override suspend fun stopListening(): Result<Unit> {
        state.value = SttState.READY
        Result.success(Unit)
    }
    
    override suspend fun shutdown(): Result<Unit> {
        httpClient.close()
        state.value = SttState.UNINITIALIZED
        Result.success(Unit)
    }
    
    override suspend fun transcribeAudio(audioData: ByteArray, sampleRate: Int): Result<TranscriptionResult> {
        state.value = SttState.PROCESSING
        return try {
            val startTime = System.currentTimeMillis()
            
            // Convert audio to WAV format for whisper.cpp
            val wavData = audioToWav(audioData, sampleRate)
            
            val response = httpClient.submitForm<WhisperResponse> {
                url(config.whisperServerUrl)
                formData {
                    append("file", wavData) {
                        headers.contentDisposition = io.ktor.http.ContentDisposition.FileName("audio.wav")
                        headers.contentType = io.ktor.http.ContentType("audio/wav")
                    }
                    append("model", config.whisperModel)
                    append("language", config.language)
                    append("response_format", "json")
                    append("temperature", "0.0")
                }
            }
            
            val duration = (System.currentTimeMillis() - startTime) / 1000.0
            val result = TranscriptionResult(
                text = response.text ?: "",
                confidence = 0.9f, // Whisper doesn't return confidence
                language = config.language,
                duration = duration,
                isFinal = true
            )
            
            transcriptions.value = result
            state.value = SttState.READY
            Result.success(result)
        } catch (e: Exception) {
            state.value = SttState.ERROR
            Result.failure(e)
        }
    }
    
    private fun audioToWav(pcmData: ByteArray, sampleRate: Int): ByteArray {
        // Simple WAV header for 16-bit PCM mono
        val dataSize = pcmData.size
        val header = ByteArray(44)
        
        // RIFF header
        header[0] = 'R'.toByte()
        header[1] = 'I'.toByte()
        header[2] = 'F'.toByte()
        header[3] = 'F'.toByte()
        
        // File size - 8
        val fileSize = 36 + dataSize
        header[4] = (fileSize and 0xFF).toByte()
        header[5] = ((fileSize ushr 8) and 0xFF).toByte()
        header[6] = ((fileSize ushr 16) and 0xFF).toByte()
        header[7] = ((fileSize ushr 24) and 0xFF).toByte()
        
        // WAVE
        header[8] = 'W'.toByte()
        header[9] = 'A'.toByte()
        header[10] = 'V'.toByte()
        header[11] = 'E'.toByte()
        
        // fmt chunk
        header[12] = 'f'.toByte()
        header[13] = 'm'.toByte()
        header[14] = 't'.toByte()
        header[15] = ' '.toByte()
        
        // fmt chunk size (16)
        header[16] = 16
        header[17] = 0
        header[18] = 0
        header[19] = 0
        
        // Audio format (1 = PCM)
        header[20] = 1
        header[21] = 0
        
        // Channels (1 = mono)
        header[22] = 1
        header[23] = 0
        
        // Sample rate
        header[24] = (sampleRate and 0xFF).toByte()
        header[25] = ((sampleRate ushr 8) and 0xFF).toByte()
        header[26] = ((sampleRate ushr 16) and 0xFF).toByte()
        header[27] = ((sampleRate ushr 24) and 0xFF).toByte()
        
        // Byte rate = sampleRate * channels * bitsPerSample/8
        val byteRate = sampleRate * 2
        header[28] = (byteRate and 0xFF).toByte()
        header[29] = ((byteRate ushr 8) and 0xFF).toByte()
        header[30] = ((byteRate ushr 16) and 0xFF).toByte()
        header[31] = ((byteRate ushr 24) and 0xFF).toByte()
        
        // Block align = channels * bitsPerSample/8
        header[32] = 2
        header[33] = 0
        
        // Bits per sample
        header[34] = 16
        header[35] = 0
        
        // data chunk
        header[36] = 'd'.toByte()
        header[37] = 'a'.toByte()
        header[38] = 't'.toByte()
        header[39] = 'a'.toByte()
        
        // Data size
        header[40] = (dataSize and 0xFF).toByte()
        header[41] = ((dataSize ushr 8) and 0xFF).toByte()
        header[42] = ((dataSize ushr 16) and 0xFF).toByte()
        header[43] = ((dataSize ushr 24) and 0xFF).toByte()
        
        return header + pcmData
    }
    
    @Serializable
    private data class WhisperResponse(
        val text: String?,
        val language: String?,
        val duration: Float?
    )
}

// OpenAI Whisper API
class OpenAiWhisperStt(private val config: VoiceConfig) : SpeechToText {
    override val state = MutableStateFlow(SttState.UNINITIALIZED)
    override val transcriptions = MutableStateFlow<TranscriptionResult>(
        TranscriptionResult("", 0f, config.language, 0.0, false)
    )
    
    private val httpClient = io.ktor.client.HttpClient(io.ktor.client.engine.cio.CIO) {
        install(io.ktor.client.plugins.logging.Logging) {
            level = io.ktor.client.plugins.logging.LogLevel.NONE
        }
    }
    
    override suspend fun initialize(config: VoiceConfig): Result<Unit> {
        state.value = SttState.INITIALIZING
        if (config.openAiApiKey == null || config.openAiApiKey!.isBlank()) {
            state.value = SttState.ERROR
            return Result.failure(Exception("OpenAI API key not configured"))
        }
        state.value = SttState.READY
        Result.success(Unit)
    }
    
    override suspend fun startListening(): Result<Unit> {
        state.value = SttState.LISTENING
        Result.success(Unit)
    }
    
    override suspend fun stopListening(): Result<Unit> {
        state.value = SttState.READY
        Result.success(Unit)
    }
    
    override suspend fun shutdown(): Result<Unit> {
        httpClient.close()
        state.value = SttState.UNINITIALIZED
        Result.success(Unit)
    }
    
    override suspend fun transcribeAudio(audioData: ByteArray, sampleRate: Int): Result<TranscriptionResult> {
        state.value = SttState.PROCESSING
        return try {
            val startTime = System.currentTimeMillis()
            val wavData = audioToWav(audioData, sampleRate)
            
            val response = httpClient.submitForm<OpenAiWhisperResponse> {
                url("https://api.openai.com/v1/audio/transcriptions")
                header("Authorization", "Bearer ${config.openAiApiKey}")
                formData {
                    append("file", wavData) {
                        headers.contentDisposition = io.ktor.http.ContentDisposition.FileName("audio.wav")
                        headers.contentType = io.ktor.http.ContentType("audio/wav")
                    }
                    append("model", "whisper-1")
                    append("language", config.language)
                    append("response_format", "json")
                    append("temperature", "0.0")
                }
            }
            
            val duration = (System.currentTimeMillis() - startTime) / 1000.0
            val result = TranscriptionResult(
                text = response.text ?: "",
                confidence = 0.9f,
                language = config.language,
                duration = duration,
                isFinal = true
            )
            
            transcriptions.value = result
            state.value = SttState.READY
            Result.success(result)
        } catch (e: Exception) {
            state.value = SttState.ERROR
            Result.failure(e)
        }
    }
    
    private fun audioToWav(pcmData: ByteArray, sampleRate: Int): ByteArray {
        // Same as LocalWhisperStt
        val dataSize = pcmData.size
        val header = ByteArray(44)
        header[0] = 'R'.toByte(); header[1] = 'I'.toByte(); header[2] = 'F'.toByte(); header[3] = 'F'.toByte()
        val fileSize = 36 + dataSize
        header[4] = (fileSize and 0xFF).toByte(); header[5] = ((fileSize ushr 8) and 0xFF).toByte()
        header[6] = ((fileSize ushr 16) and 0xFF).toByte(); header[7] = ((fileSize ushr 24) and 0xFF).toByte()
        header[8] = 'W'.toByte(); header[9] = 'A'.toByte(); header[10] = 'V'.toByte(); header[11] = 'E'.toByte()
        header[12] = 'f'.toByte(); header[13] = 'm'.toByte(); header[14] = 't'.toByte(); header[15] = ' '.toByte()
        header[16] = 16; header[20] = 1; header[22] = 1
        header[24] = (sampleRate and 0xFF).toByte(); header[25] = ((sampleRate ushr 8) and 0xFF).toByte()
        header[26] = ((sampleRate ushr 16) and 0xFF).toByte(); header[27] = ((sampleRate ushr 24) and 0xFF).toByte()
        val byteRate = sampleRate * 2
        header[28] = (byteRate and 0xFF).toByte(); header[29] = ((byteRate ushr 8) and 0xFF).toByte()
        header[30] = ((byteRate ushr 16) and 0xFF).toByte(); header[31] = ((byteRate ushr 24) and 0xFF).toByte()
        header[32] = 2; header[34] = 16
        header[36] = 'd'.toByte(); header[37] = 'a'.toByte(); header[38] = 't'.toByte(); header[39] = 'a'.toByte()
        header[40] = (dataSize and 0xFF).toByte(); header[41] = ((dataSize ushr 8) and 0xFF).toByte()
        header[42] = ((dataSize ushr 16) and 0xFF).toByte(); header[43] = ((dataSize ushr 24) and 0xFF).toByte()
        return header + pcmData
    }
    
    @Serializable
    private data class OpenAiWhisperResponse(
        val text: String?,
        val language: String?,
        val duration: Float?
    )
}

// Gemini STT (placeholder)
class GeminiStt(private val config: VoiceConfig) : SpeechToText {
    override val state = MutableStateFlow(SttState.UNINITIALIZED)
    override val transcriptions = MutableStateFlow<TranscriptionResult>(
        TranscriptionResult("", 0f, config.language, 0.0, false)
    )
    
    override suspend fun initialize(config: VoiceConfig): Result<Unit> {
        state.value = SttState.READY
        Result.success(Unit)
    }
    
    override suspend fun startListening(): Result<Unit> { state.value = SttState.LISTENING; Result.success(Unit) }
    override suspend fun stopListening(): Result<Unit> { state.value = SttState.READY; Result.success(Unit) }
    override suspend fun shutdown(): Result<Unit> { state.value = SttState.UNINITIALIZED; Result.success(Unit) }
    
    override suspend fun transcribeAudio(audioData: ByteArray, sampleRate: Int): Result<TranscriptionResult> {
        // TODO: Implement Gemini STT
        Result.failure(UnsupportedOperationException("Gemini STT not implemented yet"))
    }
}

// DeepSeek STT (placeholder)
class DeepSeekStt(private val config: VoiceConfig) : SpeechToText {
    override val state = MutableStateFlow(SttState.UNINITIALIZED)
    override val transcriptions = MutableStateFlow<TranscriptionResult>(
        TranscriptionResult("", 0f, config.language, 0.0, false)
    )
    
    override suspend fun initialize(config: VoiceConfig): Result<Unit> {
        state.value = SttState.READY
        Result.success(Unit)
    }
    
    override suspend fun startListening(): Result<Unit> { state.value = SttState.LISTENING; Result.success(Unit) }
    override suspend fun stopListening(): Result<Unit> { state.value = SttState.READY; Result.success(Unit) }
    override suspend fun shutdown(): Result<Unit> { state.value = SttState.UNINITIALIZED; Result.success(Unit) }
    
    override suspend fun transcribeAudio(audioData: ByteArray, sampleRate: Int): Result<TranscriptionResult> {
        Result.failure(UnsupportedOperationException("DeepSeek STT not implemented yet"))
    }
}

// System STT (platform native)
class SystemStt(private val config: VoiceConfig) : SpeechToText {
    override val state = MutableStateFlow(SttState.UNINITIALIZED)
    override val transcriptions = MutableStateFlow<TranscriptionResult>(
        TranscriptionResult("", 0f, config.language, 0.0, false)
    )
    
    override suspend fun initialize(config: VoiceConfig): Result<Unit> {
        state.value = SttState.READY
        Result.success(Unit)
    }
    
    override suspend fun startListening(): Result<Unit> { state.value = SttState.LISTENING; Result.success(Unit) }
    override suspend fun stopListening(): Result<Unit> { state.value = SttState.READY; Result.success(Unit) }
    override suspend fun shutdown(): Result<Unit> { state.value = SttState.UNINITIALIZED; Result.success(Unit) }
    
    override suspend fun transcribeAudio(audioData: ByteArray, sampleRate: Int): Result<TranscriptionResult> {
        // Platform-specific implementation would go here
        Result.failure(UnsupportedOperationException("System STT requires platform-specific implementation"))
    }
}

// Fake STT for testing
class FakeStt(private val config: VoiceConfig) : SpeechToText {
    override val state = MutableStateFlow(SttState.READY)
    override val transcriptions = MutableStateFlow<TranscriptionResult>(
        TranscriptionResult("", 0f, config.language, 0.0, false)
    )
    
    override suspend fun initialize(config: VoiceConfig): Result<Unit> = Result.success(Unit)
    override suspend fun startListening(): Result<Unit> { state.value = SttState.LISTENING; Result.success(Unit) }
    override suspend fun stopListening(): Result<Unit> { state.value = SttState.READY; Result.success(Unit) }
    override suspend fun shutdown(): Result<Unit> { state.value = SttState.UNINITIALIZED; Result.success(Unit) }
    
    override suspend fun transcribeAudio(audioData: ByteArray, sampleRate: Int): Result<TranscriptionResult> {
        val result = TranscriptionResult("fake transcription", 1.0f, config.language, 0.1, true)
        transcriptions.value = result
        Result.success(result)
    }
}

// ============================================================================
// IMPLEMENTATIONS - TTS
// ============================================================================

// System TTS (platform native)
class SystemTts(private val config: VoiceConfig) : TextToSpeech {
    override val state = MutableStateFlow(TtsState.UNINITIALIZED)
    
    override suspend fun initialize(config: VoiceConfig): Result<Unit> {
        state.value = TtsState.READY
        Result.success(Unit)
    }
    
    override suspend fun speak(text: String): Result<Unit> {
        state.value = TtsState.SPEAKING
        // Platform-specific implementation
        state.value = TtsState.READY
        Result.success(Unit)
    }
    
    override suspend fun stop(): Result<Unit> {
        state.value = TtsState.READY
        Result.success(Unit)
    }
    
    override suspend fun shutdown(): Result<Unit> {
        state.value = TtsState.UNINITIALIZED
        Result.success(Unit)
    }
    
    override suspend fun synthesize(text: String): Result<ByteArray> {
        Result.failure(UnsupportedOperationException("System TTS synthesis requires platform implementation"))
    }
}

// OpenAI TTS
class OpenAiTts(private val config: VoiceConfig) : TextToSpeech {
    override val state = MutableStateFlow(TtsState.UNINITIALIZED)
    
    private val httpClient = io.ktor.client.HttpClient(io.ktor.client.engine.cio.CIO)
    
    override suspend fun initialize(config: VoiceConfig): Result<Unit> {
        state.value = TtsState.INITIALIZING
        if (config.openAiApiKey == null || config.openAiApiKey!.isBlank()) {
            state.value = TtsState.ERROR
            return Result.failure(Exception("OpenAI API key not configured"))
        }
        state.value = TtsState.READY
        Result.success(Unit)
    }
    
    override suspend fun speak(text: String): Result<Unit> {
        synthesize(text).onSuccess { audioData ->
            // Play audio data - platform specific
        }
        state.value = TtsState.READY
        Result.success(Unit)
    }
    
    override suspend fun stop(): Result<Unit> {
        state.value = TtsState.READY
        Result.success(Unit)
    }
    
    override suspend fun shutdown(): Result<Unit> {
        httpClient.close()
        state.value = TtsState.UNINITIALIZED
        Result.success(Unit)
    }
    
    override suspend fun synthesize(text: String): Result<ByteArray> {
        state.value = TtsState.SPEAKING
        return try {
            val response = httpClient.post<ByteArray> {
                url("https://api.openai.com/v1/audio/speech")
                header("Authorization", "Bearer ${config.openAiApiKey}")
                header("Content-Type", "application/json")
                setBody("""{"model":"tts-1","voice":"${config.ttsVoice}","input":"$text","speed":${config.ttsSpeed}}""")
                responseType<ByteArray>()
            }
            state.value = TtsState.READY
            Result.success(response)
        } catch (e: Exception) {
            state.value = TtsState.ERROR
            Result.failure(e)
        }
    }
}

// Piper TTS (local - connects to piper-http server)
class PiperTts(private val config: VoiceConfig) : TextToSpeech {
    override val state = MutableStateFlow(TtsState.UNINITIALIZED)
    
    private val httpClient = io.ktor.client.HttpClient(io.ktor.client.engine.cio.CIO) {
        install(io.ktor.client.plugins.logging.Logging) {
            level = io.ktor.client.plugins.logging.LogLevel.NONE
        }
    }
    
    override suspend fun initialize(config: VoiceConfig): Result<Unit> {
        state.value = TtsState.INITIALIZING
        return try {
            // Test connection to piper-http server
            val response = httpClient.get("${config.piperServerUrl}/health")
            if (response.status.isSuccess()) {
                state.value = TtsState.READY
                Result.success(Unit)
            } else {
                state.value = TtsState.ERROR
                Result.failure(Exception("Piper server not responding at ${config.piperServerUrl}"))
            }
        } catch (e: Exception) {
            state.value = TtsState.ERROR
            Result.failure(Exception("Cannot connect to Piper TTS server: ${e.message}"))
        }
    }
    
    override suspend fun speak(text: String): Result<Unit> {
        return synthesize(text).onSuccess { audioData ->
            // Play audio data - platform specific
            playAudio(audioData)
        }
    }
    
    override suspend fun stop(): Result<Unit> {
        state.value = TtsState.READY
        Result.success(Unit)
    }
    
    override suspend fun shutdown(): Result<Unit> {
        httpClient.close()
        state.value = TtsState.UNINITIALIZED
        Result.success(Unit)
    }
    
    override suspend fun synthesize(text: String): Result<ByteArray> {
        state.value = TtsState.SPEAKING
        return try {
            val requestBody = PiperSynthesizeRequest(
                text = text,
                voice = config.piperVoice,
                length_scale = config.piperLengthScale,
                noise_scale = config.piperNoiseScale,
                noise_w = config.piperNoiseW
            )
            
            val response = httpClient.post<ByteArray> {
                url("${config.piperServerUrl}/api/tts")
                contentType(io.ktor.http.ContentType.Application.Json)
                setBody(requestBody)
                responseType<ByteArray>()
            }
            
            state.value = TtsState.READY
            Result.success(response)
        } catch (e: Exception) {
            state.value = TtsState.ERROR
            Result.failure(Exception("Piper synthesis failed: ${e.message}"))
        }
    }
    
    private suspend fun playAudio(audioData: ByteArray) {
        // Platform-specific audio playback
        when (Platform.current) {
            Platform.Type.WINDOWS, Platform.Type.LINUX, Platform.Type.JVM -> {
                // Use JavaSound for playback
                try {
                    val audioInputStream = javax.sound.sampled.AudioSystem.getAudioInputStream(
                        java.io.ByteArrayInputStream(audioData)
                    )
                    val clip = javax.sound.sampled.AudioSystem.getClip()
                    clip.open(audioInputStream)
                    clip.start()
                    // Wait for playback to complete
                    while (clip.isRunning) {
                        kotlinx.coroutines.delay(50)
                    }
                    clip.close()
                } catch (e: Exception) {
                    println("Audio playback failed: ${e.message}")
                }
            }
            Platform.Type.MACOS -> {
                // Use afplay on macOS
                try {
                    val tempFile = java.io.File.createTempFile("piper_", ".wav")
                    tempFile.deleteOnExit()
                    tempFile.writeBytes(audioData)
                    ProcessBuilder("afplay", tempFile.absolutePath).start().waitFor()
                } catch (e: Exception) {
                    println("Audio playback failed: ${e.message}")
                }
            }
            else -> println("Audio playback not implemented for ${Platform.current}")
        }
    }
    
    @Serializable
    private data class PiperSynthesizeRequest(
        val text: String,
        val voice: String,
        val length_scale: Float,
        val noise_scale: Float,
        val noise_w: Float
    )
}

// Coqui TTS (local, placeholder)
class CoquiTts(private val config: VoiceConfig) : TextToSpeech {
    override val state = MutableStateFlow(TtsState.UNINITIALIZED)
    
    override suspend fun initialize(config: VoiceConfig): Result<Unit> {
        state.value = TtsState.READY
        Result.success(Unit)
    }
    
    override suspend fun speak(text: String): Result<Unit> { state.value = TtsState.READY; Result.success(Unit) }
    override suspend fun stop(): Result<Unit> { state.value = TtsState.READY; Result.success(Unit) }
    override suspend fun shutdown(): Result<Unit> { state.value = TtsState.UNINITIALIZED; Result.success(Unit) }
    override suspend fun synthesize(text: String): Result<ByteArray> {
        Result.failure(UnsupportedOperationException("Coqui TTS not implemented yet"))
    }
}

// Fake TTS for testing
class FakeTts(private val config: VoiceConfig) : TextToSpeech {
    override val state = MutableStateFlow(TtsState.READY)
    
    override suspend fun initialize(config: VoiceConfig): Result<Unit> = Result.success(Unit)
    override suspend fun speak(text: String): Result<Unit> { Result.success(Unit) }
    override suspend fun stop(): Result<Unit> { Result.success(Unit) }
    override suspend fun shutdown(): Result<Unit> { Result.success(Unit) }
    override suspend fun synthesize(text: String): Result<ByteArray> { Result.success(ByteArray(0)) }
}

// ============================================================================
// IMPLEMENTATIONS - WAKE WORD
// ============================================================================

// Porcupine Wake Word (Picovoice)
class PorcupineWakeWord(private val config: VoiceConfig) : WakeWordDetector {
    override val state = MutableStateFlow(WakeWordState.UNINITIALIZED)
    override val detections = MutableStateFlow<WakeWordDetection>(
        WakeWordDetection("", 0f)
    )
    
    override suspend fun initialize(config: VoiceConfig): Result<Unit> {
        state.value = WakeWordState.INITIALIZING
        // Would initialize Porcupine with access key and keyword file
        state.value = WakeWordState.READY
        Result.success(Unit)
    }
    
    override suspend fun start(): Result<Unit> {
        state.value = WakeWordState.LISTENING
        Result.success(Unit)
    }
    
    override suspend fun stop(): Result<Unit> {
        state.value = WakeWordState.READY
        Result.success(Unit)
    }
    
    override suspend fun shutdown(): Result<Unit> {
        state.value = WakeWordState.UNINITIALIZED
        Result.success(Unit)
    }
}

// No-op wake word detector (when disabled)
class NoOpWakeWordDetector(private val config: VoiceConfig) : WakeWordDetector {
    override val state = MutableStateFlow(WakeWordState.READY)
    override val detections = MutableStateFlow<WakeWordDetection>(
        WakeWordDetection("", 0f)
    )
    
    override suspend fun initialize(config: VoiceConfig): Result<Unit> = Result.success(Unit)
    override suspend fun start(): Result<Unit> = Result.success(Unit)
    override suspend fun stop(): Result<Unit> = Result.success(Unit)
    override suspend fun shutdown(): Result<Unit> = Result.success(Unit)
}

// ============================================================================
// IMPLEMENTATIONS - VAD
// ============================================================================

// Silero VAD (Voice Activity Detection)
class SileroVad(private val config: VoiceConfig) : VoiceActivityDetector {
    override val voiceActivity = MutableStateFlow(false)
    override val audioLevel = MutableStateFlow(0f)
    
    private var vadModel: Any? = null // Would hold ONNX model
    
    override suspend fun initialize(config: VoiceConfig): Result<Unit> {
        // Load Silero VAD ONNX model
        // For now, use simple energy-based VAD
        Result.success(Unit)
    }
    
    override suspend fun processAudio(audioData: ByteArray): Result<Unit> {
        // Simple energy-based VAD
        var sum = 0L
        for (i in 0 until audioData.size step 2) {
            val sample = (audioData[i].toInt() + (audioData[i + 1].toInt() shl 8)).toShort()
            sum += (sample * sample).toLong()
        }
        val rms = Math.sqrt(sum.toDouble() / (audioData.size / 2))
        val level = (rms / 32768.0).toFloat()
        
        audioLevel.value = level
        voiceActivity.value = level > config.vadThreshold
        
        Result.success(Unit)
    }
    
    override suspend fun shutdown(): Result<Unit> {
        Result.success(Unit)
    }
}

// ============================================================================
// VOICE ASSISTANT ORCHESTRATOR
// ============================================================================

/**
 * Main orchestrator combining STT, TTS, Wake Word, and VAD
 * Based on Arch-AI's VoiceViewModel pattern
 */
class VoiceAssistant(private val config: VoiceConfig) {
    private val stt = SpeechToText.create(config)
    private val tts = TextToSpeech.create(config)
    private val vad = VoiceActivityDetector.create(config)
    
    // Wake word detector using new Porcupine implementation
    private val wakeWordConfig = WakeWordConfig(
        accessKey = config.porcupineAccessKey,
        keyword = config.porcupineKeyword,
        keywordPath = config.porcupineKeywordPath,
        sensitivity = config.porcupineSensitivity,
        modelPath = config.porcupineModelPath,
        inputSampleRate = config.sampleRate,
        frameLength = 512, // Porcupine default
        enableAutoStart = false
    )
    private val wakeWord = WakeWordDetector.create(wakeWordConfig)
    
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var audioInput: AudioInput? = null
    private var isListening = false
    private var wakeWordActive = config.porcupineAccessKey.isNotBlank() && config.porcupineKeyword.isNotBlank()
    
    // Public state flows
    val state = MutableStateFlow<AssistantState>(AssistantState.IDLE)
    val lastTranscription = MutableStateFlow<TranscriptionResult?>(null)
    val lastCommand = MutableStateFlow<VoiceCommand?>(null)
    val error = MutableStateFlow<String?>(null)
    val wakeWordState = wakeWord.state
    val wakeWordEvents = wakeWord.events
    
    enum class AssistantState {
        IDLE, INITIALIZING, WAITING_WAKE_WORD, LISTENING, PROCESSING, SPEAKING, ERROR
    }
    
    /**
     * Initialize all voice components
     */
    suspend fun initialize(): Result<Unit> {
        state.value = AssistantState.INITIALIZING
        
        val results = listOf(
            stt.initialize(config),
            tts.initialize(config),
            wakeWord.initialize(wakeWordConfig),
            vad.initialize(config)
        )
        
        val failures = results.filter { it.isFailure }
        if (failures.isNotEmpty()) {
            state.value = AssistantState.ERROR
            error.value = failures.first().exceptionOrNull()?.message ?: "Initialization failed"
            return Result.failure(Exception(error.value!!))
        }
        
        if (wakeWordActive) {
            state.value = AssistantState.WAITING_WAKE_WORD
            wakeWord.start()
        } else {
            state.value = AssistantState.IDLE
        }
        
        Result.success(Unit)
    }
    
    /**
     * Start listening for voice commands
     */
    suspend fun startListening(): Result<Unit> {
        if (isListening) return Result.success(Unit)
        
        isListening = true
        state.value = AssistantState.LISTENING
        
        val sttResult = stt.startListening()
        if (sttResult.isFailure) {
            state.value = AssistantState.ERROR
            error.value = sttResult.exceptionOrNull()?.message ?: "Failed to start listening"
            return sttResult
        }
        
        // Start audio input
        audioInput = AudioInput.create(config)
        audioInput?.start { audioData ->
            scope.launch {
                // Process VAD
                vad.processAudio(audioData)
                
                // Send to STT for streaming transcription
                // (In practice, you'd buffer and send chunks)
            }
        }
        
        Result.success(Unit)
    }
    
    /**
     * Stop listening
     */
    suspend fun stopListening(): Result<Unit> {
        if (!isListening) return Result.success(Unit)
        
        isListening = false
        audioInput?.stop()
        audioInput = null
        
        val sttResult = stt.stopListening()
        if (wakeWordActive) {
            state.value = AssistantState.WAITING_WAKE_WORD
        } else {
            state.value = AssistantState.IDLE
        }
        
        sttResult
    }
    
    /**
     * Process a voice command (from push-to-talk or wake word)
     */
    suspend fun processCommand(audioData: ByteArray): Result<VoiceCommand> {
        state.value = AssistantState.PROCESSING
        
        val result = stt.transcribeAudio(audioData, config.sampleRate)
        
        if (result.isSuccess) {
            val transcription = result.getOrNull()!!
            lastTranscription.value = transcription
            
            if (transcription.text.isNotBlank()) {
                val command = VoiceCommand(
                    text = transcription.text,
                    confidence = transcription.confidence
                )
                lastCommand.value = command
                state.value = AssistantState.IDLE
                return Result.success(command)
            }
        }
        
        state.value = AssistantState.IDLE
        return Result.failure(Exception("No speech detected"))
    }
    
    /**
     * Speak a response
     */
    suspend fun speak(text: String): Result<Unit> {
        state.value = AssistantState.SPEAKING
        val result = tts.speak(text)
        state.value = if (wakeWordActive) AssistantState.WAITING_WAKE_WORD else AssistantState.IDLE
        result
    }
    
    /**
     * Shutdown all components
     */
    fun shutdown() {
        scope.cancel()
        stt.shutdown()
        tts.shutdown()
        wakeWord.shutdown()
        vad.shutdown()
        audioInput?.stop()
    }
}

// ============================================================================
// AUDIO INPUT ABSTRACTION
// ============================================================================

interface AudioInput {
    fun start(onAudioData: (ByteArray) -> Unit)
    fun stop()
    
    companion object {
        fun create(config: VoiceConfig): AudioInput {
            return when (Platform.current) {
                Platform.Type.JVM -> JvmAudioInput(config)
                Platform.Type.WINDOWS, Platform.Type.MACOS, Platform.Type.LINUX -> JvmAudioInput(config)
                else -> DummyAudioInput(config)
            }
        }
    }
}

class JvmAudioInput(private val config: VoiceConfig) : AudioInput {
    private var targetDataLine: javax.sound.sampled.TargetDataLine? = null
    private var captureThread: Thread? = null
    private var onAudioData: ((ByteArray) -> Unit)? = null
    
    override fun start(onAudioData: (ByteArray) -> Unit) {
        this.onAudioData = onAudioData
        
        val format = javax.sound.sampled.AudioFormat(
            config.sampleRate.toFloat(),
            16, // sample size in bits
            1,  // channels
            true, // signed
            false // big endian
        )
        
        val info = javax.sound.sampled.DataLine.Info(
            javax.sound.sampled.TargetDataLine::class.java,
            format
        )
        
        targetDataLine = javax.sound.sampled.AudioSystem.getLine(info) as javax.sound.sampled.TargetDataLine
        targetDataLine?.open(format)
        targetDataLine?.start()
        
        captureThread = Thread {
            val buffer = ByteArray(config.chunkSize * 2)
            while (!Thread.interrupted() && targetDataLine != null) {
                val read = targetDataLine?.read(buffer, 0, buffer.size) ?: 0
                if (read > 0) {
                    onAudioData?.invoke(buffer.copyOfRange(0, read))
                }
            }
        }.apply { start() }
    }
    
    override fun stop() {
        captureThread?.interrupt()
        captureThread = null
        targetDataLine?.stop()
        targetDataLine?.close()
        targetDataLine = null
    }
}

class DummyAudioInput(private val config: VoiceConfig) : AudioInput {
    override fun start(onAudioData: (ByteArray) -> Unit) {}
    override fun stop() {}
}

// ============================================================================
// PLATFORM DETECTION (reused from ScreenCapture)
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
