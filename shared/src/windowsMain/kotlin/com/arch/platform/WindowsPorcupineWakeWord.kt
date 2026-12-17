package com.arch.platform

import com.arch.wake.*
import com.sun.jna.*
import com.sun.jna.platform.win32.*
import kotlinx.coroutines.*

/**
 * Windows Porcupine Wake Word Detector using JNA
 * Loads: libpv_porcupine.dll, libpv_recorder.dll (or uses JavaSound for audio)
 */

actual class PorcupineWakeWordDetector(actualConfig: WakeWordConfig) : BaseWakeWordDetector(actualConfig) {
    
    private var porcupineHandle: Pointer? = null
    private var porcupineLibrary: PorcupineLibrary? = null
    private var audioRecorder: AudioRecorder? = null
    private var processingJob: Job? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    
    // JNA Interface for Porcupine C API
    interface PorcupineLibrary : Library {
        // pv_porcupine_init
        fun pv_porcupine_init(
            accessKey: String,
            modelPath: String?,
            numKeywords: Int,
            keywordPaths: Array<String>?,
            sensitivities: FloatArray?,
            handle: PointerByReference
        ): Int
        
        // pv_porcupine_process
        fun pv_porcupine_process(
            handle: Pointer,
            pcm: ShortArray,
            result: IntArray
        ): Int
        
        // pv_porcupine_delete
        fun pv_porcupine_delete(handle: Pointer)
        
        // pv_sample_rate
        fun pv_sample_rate(): Int
        
        // pv_frame_length
        fun pv_frame_length(): Int
        
        // pv_version
        fun pv_version(): String
        
        // pv_status_to_string
        fun pv_status_to_string(status: Int): String
        
        companion object {
            val INSTANCE: PorcupineLibrary by lazy {
                Native.load("pv_porcupine", PorcupineLibrary::class.java)
            }
        }
    }
    
    // JNA Interface for PvRecorder (optional - can use JavaSound instead)
    interface PvRecorderLibrary : Library {
        fun pv_recorder_init(deviceIndex: Int, frameLength: Int, handle: PointerByReference): Int
        fun pv_recorder_delete(handle: Pointer)
        fun pv_recorder_start(handle: Pointer): Int
        fun pv_recorder_stop(handle: Pointer): Int
        fun pv_recorder_read(handle: Pointer, buffer: ShortArray): Int
        fun pv_recorder_get_available_devices(devices: PointerByReference, count: IntArray): Int
        fun pv_recorder_get_selected_device(handle: Pointer): Int
        fun pv_recorder_set_selected_device(handle: Pointer, deviceIndex: Int): Int
        fun pv_recorder_is_recording(handle: Pointer): Int
        
        companion object {
            val INSTANCE: PvRecorderLibrary by lazy {
                try {
                    Native.load("pv_recorder", PvRecorderLibrary::class.java)
                } catch (e: Exception) {
                    null
                }
            }
        }
    }
    
    override suspend fun initialize(config: WakeWordConfig): Result<Unit> {
        state.value = DetectorState.INITIALIZING
        
        return try {
            // Load Porcupine library
            porcupineLibrary = PorcupineLibrary.INSTANCE
            
            // Verify library loaded
            val version = porcupineLibrary!!.pv_version()
            println("Porcupine version: $version")
            println("Sample rate: ${porcupineLibrary!!.pv_sample_rate()}")
            println("Frame length: ${porcupineLibrary!!.pv_frame_length()}")
            
            // Prepare keyword paths
            val keywordPaths = if (config.keywordPath != null && config.keywordPath!.isNotBlank()) {
                arrayOf(config.keywordPath!!)
            } else {
                // Use built-in keyword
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
            
            // Verify frame length matches config
            val expectedFrameLength = porcupineLibrary!!.pv_frame_length()
            if (expectedFrameLength != config.frameLength) {
                println("Warning: Config frameLength (${config.frameLength}) != Porcupine frameLength ($expectedFrameLength)")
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
    
    private fun getBuiltInKeywordPath(keyword: String): Array<String> {
        // Built-in keywords are compiled into the library
        // For custom keywords, user provides .ppn file path
        // This is a simplified version - in reality, you'd need to extract
        // the built-in keyword files from the Porcupine resources
        val lowerKeyword = keyword.lowercase()
        return when {
            lowerKeyword.contains("hey assistant") -> arrayOf("hey_assistant_windows.ppn")
            lowerKeyword.contains("hey google") -> arrayOf("hey_google_windows.ppn")
            lowerKeyword.contains("alexa") -> arrayOf("alexa_windows.ppn")
            lowerKeyword.contains("jarvis") -> arrayOf("jarvis_windows.ppn")
            lowerKeyword.contains("computer") -> arrayOf("computer_windows.ppn")
            else -> arrayOf("hey_assistant_windows.ppn") // Default
        }
    }
    
    override suspend fun start(): Result<Unit> {
        if (isListening) return Result.success(Unit)
        if (porcupineHandle == null) return Result.failure(Exception("Porcupine not initialized"))
        
        isListening = true
        state.value = DetectorState.LISTENING
        events.value = WakeWordEvent.Started
        
        // Start audio recording (using JavaSound for simplicity)
        audioRecorder = AudioRecorder(config.inputSampleRate, config.frameLength)
        
        processingJob = scope.launch {
            val frameLength = config.frameLength
            val buffer = ShortArray(frameLength)
            
            try {
                audioRecorder?.start()
                
                while (isListening && porcupineHandle != null) {
                    val read = audioRecorder?.read(buffer, 0, frameLength) ?: 0
                    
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
                            val detectedKeyword = config.keyword
                            events.value = WakeWordEvent.Detected(
                                keyword = detectedKeyword,
                                confidence = config.sensitivity
                            )
                            state.value = DetectorState.DETECTED
                            
                            // Auto-stop after detection (or continue based on config)
                            isListening = false
                            state.value = DetectorState.READY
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
                audioRecorder?.stop()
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
        audioRecorder?.stop()
        audioRecorder = null
        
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

// Simple JavaSound-based audio recorder
class AudioRecorder(
    private val sampleRate: Int,
    private val frameLength: Int
) {
    private var targetDataLine: javax.sound.sampled.TargetDataLine? = null
    
    fun start() {
        val format = javax.sound.sampled.AudioFormat(
            sampleRate.toFloat(),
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
        targetDataLine?.open(format, frameLength * 2 * 4) // 4 frames buffer
        targetDataLine?.start()
    }
    
    fun read(buffer: ShortArray, offset: Int, length: Int): Int {
        return targetDataLine?.read(buffer, offset, length) ?: 0
    }
    
    fun stop() {
        targetDataLine?.stop()
        targetDataLine?.close()
        targetDataLine = null
    }
}