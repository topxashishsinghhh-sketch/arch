package com.arch.platform

import com.arch.wake.*
import com.sun.jna.*
import com.sun.jna.platform.unix.ALSA.*
import kotlinx.coroutines.*

/**
 * Linux Porcupine Wake Word Detector
 * Uses Porcupine C API via JNA with ALSA/PulseAudio for audio input
 */

actual class PorcupineWakeWordDetector(actualConfig: WakeWordConfig) : BaseWakeWordDetector(actualConfig) {
    
    private var porcupineHandle: Pointer? = null
    private var porcupineLibrary: PorcupineLibrary? = null
    private var alsaHandle: Pointer? = null
    private var processingJob: Job? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var isProcessing = false
    
    // JNA Interface for Porcupine C API
    interface PorcupineLibrary : Library {
        fun pv_porcupine_init(
            accessKey: String,
            modelPath: String?,
            numKeywords: Int,
            keywordPaths: Array<String>?,
            sensitivities: FloatArray?,
            handle: PointerByReference
        ): Int
        
        fun pv_porcupine_process(
            handle: Pointer,
            pcm: ShortArray,
            result: IntArray
        ): Int
        
        fun pv_porcupine_delete(handle: Pointer)
        
        fun pv_sample_rate(): Int
        
        fun pv_frame_length(): Int
        
        fun pv_version(): String
        
        fun pv_status_to_string(status: Int): String
        
        companion object {
            val INSTANCE: PorcupineLibrary by lazy {
                try {
                    Native.load("pv_porcupine", PorcupineLibrary::class.java)
                } catch (e: Exception) {
                    // Try alternative library names
                    try {
                        Native.load("libpv_porcupine.so", PorcupineLibrary::class.java)
                    } catch (e2: Exception) {
                        null
                    }
                }
            }
        }
    }
    
    // ALSA PCM interface for audio capture
    interface AlsaLibrary : Library {
        fun snd_pcm_open(pcm: PointerByReference, name: String, stream: Int, mode: Int): Int
        fun snd_pcm_close(pcm: Pointer): Int
        fun snd_pcm_set_params(
            pcm: Pointer,
            format: Int,
            access: Int,
            channels: Int,
            rate: Int,
            softResample: Int,
            latency: Long
        ): Int
        fun snd_pcm_readi(pcm: Pointer, buffer: ShortArray, size: Int): Int
        fun snd_pcm_prepare(pcm: Pointer): Int
        fun snd_pcm_start(pcm: Pointer): Int
        fun snd_pcm_drop(pcm: Pointer): Int
        fun snd_strerror(errnum: Int): String
        
        companion object {
            val INSTANCE: AlsaLibrary by lazy {
                Native.load("asound", AlsaLibrary::class.java)
            }
        }
    }
    
    // ALSA constants
    private val SND_PCM_STREAM_CAPTURE = 0
    private val SND_PCM_FORMAT_S16_LE = 2
    private val SND_PCM_ACCESS_RW_INTERLEAVED = 3
    
    override suspend fun initialize(config: WakeWordConfig): Result<Unit> {
        state.value = DetectorState.INITIALIZING
        
        return try {
            // Load Porcupine library
            porcupineLibrary = PorcupineLibrary.INSTANCE
            
            if (porcupineLibrary == null) {
                throw Exception("Porcupine library not found. Install libpv_porcupine.so")
            }
            
            // Verify library loaded
            val version = porcupineLibrary!!.pv_version()
            println("Porcupine version: $version")
            println("Sample rate: ${porcupineLibrary!!.pv_sample_rate()}")
            println("Frame length: ${porcupineLibrary!!.pv_frame_length()}")
            
            // Prepare keyword paths
            val keywordPaths = if (config.keywordPath != null && config.keywordPath!.isNotBlank()) {
                arrayOf(config.keywordPath!!)
            } else {
                getBuiltInKeywordPath(config.keyword)
            }
            
            val sensitivities = floatArrayOf(config.sensitivity)
            
            // Initialize Porcupine
            val handleRef = PointerByReference()
            val status = porcupineLibrary!!.pv_porcupine_init(
                config.accessKey,
                config.modelPath,
                keywordPaths.size,
                keywordPaths,
                sensitivities,
                handleRef
            )
            
            if (status != 0) {
                val errorMsg = porcupineLibrary!!.pv_status_to_string(status)
                throw Exception("Porcupine init failed: $errorMsg (status=$status)")
            }
            
            porcupineHandle = handleRef.value
            
            // Verify frame length
            val expectedFrameLength = porcupineLibrary!!.pv_frame_length()
            if (expectedFrameLength != config.frameLength) {
                println("Warning: Config frameLength (${config.frameLength}) != Porcupine frameLength ($expectedFrameLength)")
            }
            
            // Initialize ALSA
            initAlsa(config.inputSampleRate, config.frameLength)
            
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
    
    private fun getBuiltInKeywordPath(keyword: String): Array<String> {
        val lowerKeyword = keyword.lowercase()
        return when {
            lowerKeyword.contains("hey assistant") -> arrayOf("hey_assistant_linux.ppn")
            lowerKeyword.contains("hey google") -> arrayOf("hey_google_linux.ppn")
            lowerKeyword.contains("alexa") -> arrayOf("alexa_linux.ppn")
            lowerKeyword.contains("jarvis") -> arrayOf("jarvis_linux.ppn")
            lowerKeyword.contains("computer") -> arrayOf("computer_linux.ppn")
            else -> arrayOf("hey_assistant_linux.ppn")
        }
    }
    
    private fun initAlsa(sampleRate: Int, frameLength: Int) {
        val pcmRef = PointerByReference()
        var status = AlsaLibrary.INSTANCE.snd_pcm_open(
            pcmRef, "default", SND_PCM_STREAM_CAPTURE, 0
        )
        
        if (status < 0) {
            throw Exception("ALSA open failed: ${AlsaLibrary.INSTANCE.snd_strerror(status)}")
        }
        
        alsaHandle = pcmRef.value
        
        status = AlsaLibrary.INSTANCE.snd_pcm_set_params(
            alsaHandle!!,
            SND_PCM_FORMAT_S16_LE,
            SND_PCM_ACCESS_RW_INTERLEAVED,
            1, // mono
            sampleRate,
            1, // soft resample
            50000 // 50ms latency
        )
        
        if (status < 0) {
            throw Exception("ALSA set params failed: ${AlsaLibrary.INSTANCE.snd_strerror(status)}")
        }
        
        status = AlsaLibrary.INSTANCE.snd_pcm_prepare(alsaHandle!!)
        if (status < 0) {
            throw Exception("ALSA prepare failed: ${AlsaLibrary.INSTANCE.snd_strerror(status)}")
        }
    }
    
    override suspend fun start(): Result<Unit> {
        if (isListening) return Result.success(Unit)
        if (porcupineHandle == null) return Result.failure(Exception("Porcupine not initialized"))
        if (alsaHandle == null) return Result.failure(Exception("ALSA not initialized"))
        
        isListening = true
        isProcessing = true
        state.value = DetectorState.LISTENING
        events.value = WakeWordEvent.Started
        
        val frameLength = config.frameLength
        val buffer = ShortArray(frameLength)
        
        processingJob = scope.launch {
            try {
                var status = AlsaLibrary.INSTANCE.snd_pcm_start(alsaHandle!!)
                if (status < 0) {
                    throw Exception("ALSA start failed: ${AlsaLibrary.INSTANCE.snd_strerror(status)}")
                }
                
                while (isListening && porcupineHandle != null) {
                    val read = AlsaLibrary.INSTANCE.snd_pcm_readi(alsaHandle!!, buffer, frameLength)
                    
                    if (read < 0) {
                        // Try to recover from overrun
                        val recoverStatus = AlsaLibrary.INSTANCE.snd_pcm_prepare(alsaHandle!!)
                        if (recoverStatus < 0) {
                            events.value = WakeWordEvent.Error("ALSA recover failed")
                            break
                        }
                        continue
                    }
                    
                    if (read == frameLength) {
                        val result = IntArray(1)
                        val status = porcupineLibrary!!.pv_porcupine_process(
                            porcupineHandle!!,
                            buffer,
                            result
                        )
                        
                        if (status != 0) {
                            val errorMsg = porcupineLibrary!!.pv_status_to_string(status)
                            events.value = WakeWordEvent.Error("Porcupine process error: $errorMsg")
                            break
                        }
                        
                        if (result[0] >= 0) {
                            // Wake word detected!
                            events.value = WakeWordEvent.Detected(
                                keyword = config.keyword,
                                confidence = config.sensitivity
                            )
                            state.value = DetectorState.DETECTED
                            isListening = false
                            break
                        }
                    }
                    
                    // Small delay to prevent busy loop
                    kotlinx.coroutines.delay(1)
                }
            } catch (e: Exception) {
                events.value = WakeWordEvent.Error("Wake word processing error: ${e.message}")
                state.value = DetectorState.ERROR
            } finally {
                isProcessing = false
                isListening = false
                if (state.value == DetectorState.LISTENING) {
                    state.value = DetectorState.READY
                }
                events.value = WakeWordEvent.Stopped
            }
        }
        
        Result.success(Unit)
    }
    
    override suspend fun stop(): Result<Unit> {
        if (!isListening) return Result.success(Unit)
        
        isListening = false
        processingJob?.cancel()
        processingJob = null
        
        if (alsaHandle != null) {
            AlsaLibrary.INSTANCE.snd_pcm_drop(alsaHandle!!)
        }
        
        state.value = DetectorState.READY
        events.value = WakeWordEvent.Stopped
        Result.success(Unit)
    }
    
    override suspend fun shutdown(): Result<Unit> {
        stop()
        
        if (porcupineHandle != null) {
            porcupineLibrary!!.pv_porcupine_delete(porcupineHandle!!)
            porcupineHandle = null
        }
        
        if (alsaHandle != null) {
            AlsaLibrary.INSTANCE.snd_pcm_close(alsaHandle!!)
            alsaHandle = null
        }
        
        scope.cancel()
        state.value = DetectorState.UNINITIALIZED
        Result.success(Unit)
    }
    
    override suspend fun processFrame(pcmData: ShortArray): Result<Boolean> {
        if (porcupineHandle == null) return Result.failure(Exception("Not initialized"))
        if (pcmData.size != config.frameLength) {
            return Result.failure(Exception("Frame length mismatch: expected ${config.frameLength}, got ${pcmData.size}"))
        }
        
        return try {
            val result = IntArray(1)
            val status = porcupineLibrary!!.pv_porcupine_process(
                porcupineHandle!!,
                pcmData,
                result
            )
            
            if (status != 0) {
                Result.failure(Exception("Porcupine process error: ${porcupineLibrary!!.pv_status_to_string(status)}"))
            } else {
                val detected = result[0] >= 0
                if (detected) {
                    events.value = WakeWordEvent.Detected(
                        keyword = config.keyword,
                        confidence = config.sensitivity
                    )
                    state.value = DetectorState.DETECTED
                }
                Result.success(detected)
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
    
    companion object {
        actual fun isSupported(): Boolean = true
    }
}