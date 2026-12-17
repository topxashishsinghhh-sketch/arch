package com.arch.platform

import com.arch.wake.*
import kotlinx.coroutines.*
import platform.CoreAudio.*
import platform.Foundation.*
import platform.objc.*
import kotlinx.cinterop.*

/**
 * macOS Porcupine Wake Word Detector
 * Uses Porcupine C API via JNA/JNI with CoreAudio for audio input
 */

actual class PorcupineWakeWordDetector(actualConfig: WakeWordConfig) : BaseWakeWordDetector(actualConfig) {
    
    private var porcupineHandle: COpaquePointer? = null
    private var audioQueue: AudioQueueRef? = nil
    private var audioBuffers: Array<AudioQueueBufferRef?> = arrayOfNulls(3)
    private var processingJob: Job? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var isProcessing = false
    
    // Porcupine C API function pointers (loaded via JNA/JNI)
    // In a real implementation, these would be loaded via JNA
    // For now, we provide the structure
    
    external fun pv_porcupine_init(
        accessKey: CString,
        modelPath: CString?,
        numKeywords: Int32,
        keywordPaths: Array<CString?>?,
        sensitivities: FloatArray?,
        handle: CPointer<COpaquePointer?>
    ): Int32
    
    external fun pv_porcupine_process(
        handle: COpaquePointer,
        pcm: CArray<Int16>,
        result: CArray<Int32>
    ): Int32
    
    external fun pv_porcupine_delete(handle: COpaquePointer)
    
    external fun pv_sample_rate(): Int32
    
    external fun pv_frame_length(): Int32
    
    external fun pv_version(): CString
    
    external fun pv_status_to_string(status: Int32): CString
    
    override suspend fun initialize(config: WakeWordConfig): Result<Unit> {
        state.value = DetectorState.INITIALIZING
        
        return try {
            // Load Porcupine native library
            // System.loadLibrary("pv_porcupine")
            
            // Verify library loaded
            val version = String(pv_version())
            println("Porcupine version: $version")
            println("Sample rate: ${pv_sample_rate()}")
            println("Frame length: ${pv_frame_length()}")
            
            // Prepare keyword paths
            val keywordPaths = if (config.keywordPath != null && config.keywordPath!.isNotBlank()) {
                arrayOf(config.keywordPath!!.cString())
            } else {
                getBuiltInKeywordPath(config.keyword)
            }
            
            val sensitivities = config.sensitivity.toFloatArray()
            
            // Initialize Porcupine
            val handleRef = CPointer<COpaquePointer?>()
            val status = pv_porcupine_init(
                config.accessKey.cString(),
                config.modelPath?.cString(),
                keywordPaths.size.toInt32(),
                keywordPaths,
                sensitivities,
                handleRef
            )
            
            if (status != 0) {
                val errorMsg = String(pv_status_to_string(status))
                throw Exception("Porcupine init failed: $errorMsg (status=$status)")
            }
            
            porcupineHandle = handleRef.value
            
            // Verify frame length
            val expectedFrameLength = pv_frame_length()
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
    
    private fun getBuiltInKeywordPath(keyword: String): Array<CString?> {
        val lowerKeyword = keyword.lowercase()
        return when {
            lowerKeyword.contains("hey assistant") -> arrayOf("hey_assistant_macos.ppn".cString())
            lowerKeyword.contains("hey google") -> arrayOf("hey_google_macos.ppn".cString())
            lowerKeyword.contains("alexa") -> arrayOf("alexa_macos.ppn".cString())
            lowerKeyword.contains("jarvis") -> arrayOf("jarvis_macos.ppn".cString())
            lowerKeyword.contains("computer") -> arrayOf("computer_macos.ppn".cString())
            else -> arrayOf("hey_assistant_macos.ppn".cString())
        }
    }
    
    override suspend fun start(): Result<Unit> {
        if (isListening) return Result.success(Unit)
        if (porcupineHandle == null) return Result.failure(Exception("Porcupine not initialized"))
        
        isListening = true
        isProcessing = true
        state.value = DetectorState.LISTENING
        events.value = WakeWordEvent.Started
        
        // Setup CoreAudio AudioQueue for input
        setupAudioQueue()
        
        processingJob = scope.launch {
            while (isListening && porcupineHandle != null) {
                kotlinx.coroutines.delay(10) // AudioQueue callback handles processing
            }
        }
        
        Result.success(Unit)
    }
    
    private fun setupAudioQueue() {
        var dataFormat = AudioStreamBasicDescription()
        dataFormat.mSampleRate = config.inputSampleRate.toDouble()
        dataFormat.mFormatID = kAudioFormatLinearPCM
        dataFormat.mFormatFlags = kAudioFormatFlagIsSignedInteger or kAudioFormatFlagIsPacked
        dataFormat.mBitsPerChannel = 16
        dataFormat.mChannelsPerFrame = 1
        dataFormat.mFramesPerPacket = 1
        dataFormat.mBytesPerFrame = 2
        dataFormat.mBytesPerPacket = 2
        
        // Create audio queue
        var queue: AudioQueueRef? = null
        val status = AudioQueueNewInput(
            dataFormat.ptr,
            { inUserData, inAQ, inBuffer, inStartTime, inNumPackets, inPacketDesc ->
                // Audio input callback
                val self = inUserData?.reinterpret<PorcupineWakeWordDetector>()?.pointed
                self?.processAudioBuffer(inBuffer!!, inNumPackets.toInt())
            },
            this.reinterpretAsVoid(),
            null, null, 0, queue.ptr
        )
        
        if (status != 0) {
            println("AudioQueueNewInput failed: $status")
            return
        }
        
        audioQueue = queue!!
        
        // Allocate buffers
        val bufferSize = config.frameLength * 2 // bytes (16-bit mono)
        for (i in audioBuffers.indices) {
            var buffer: AudioQueueBufferRef? = null
            AudioQueueAllocateBuffer(audioQueue!!, bufferSize.toUInt(), buffer.ptr)
            audioBuffers[i] = buffer!!
            AudioQueueEnqueueBuffer(audioQueue!!, buffer!!, 0, null)
        }
        
        // Start queue
        AudioQueueStart(audioQueue!!, null)
    }
    
    private fun processAudioBuffer(buffer: AudioQueueBufferRef, numPackets: Int) {
        if (!isListening || porcupineHandle == null) return
        
        val frameLength = config.frameLength
        val audioData = buffer.mAudioData as CArray<Int16>
        val dataSize = buffer.mAudioDataByteSize.toInt() / 2 // 16-bit = 2 bytes
        
        // Process in frames
        var offset = 0
        while (offset + frameLength <= dataSize && isListening) {
            val frame = audioData.subArray(offset, offset + frameLength)
            val result = CArray<Int32>(1)
            
            val status = pv_porcupine_process(porcupineHandle!!, frame, result)
            
            if (status != 0) {
                events.value = WakeWordEvent.Error("Porcupine process error: ${String(pv_status_to_string(status))}")
                isListening = false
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
            
            offset += frameLength
        }
        
        // Re-queue buffer
        if (isListening) {
            AudioQueueEnqueueBuffer(audioQueue!!, buffer, 0, null)
        }
    }
    
    override suspend fun stop(): Result<Unit> {
        if (!isListening) return Result.success(Unit)
        
        isListening = false
        
        // Stop audio queue
        audioQueue?.let { AudioQueueStop(it, true) }
        audioQueue?.let { AudioQueueDispose(it, true) }
        audioQueue = null
        
        isProcessing = false
        state.value = DetectorState.READY
        events.value = WakeWordEvent.Stopped
        Result.success(Unit)
    }
    
    override suspend fun shutdown(): Result<Unit> {
        stop()
        
        if (porcupineHandle != null) {
            pv_porcupine_delete(porcupineHandle!!)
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
            val result = CArray<Int32>(1)
            val frame = pcmData.toCArray()
            val status = pv_porcupine_process(porcupineHandle!!, frame, result.toCArray())
            
            if (status != 0) {
                Result.failure(Exception("Porcupine process error: ${String(pv_status_to_string(status))}"))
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

// CoreAudio declarations
package platform.CoreAudio

import platform.CoreFoundation.*
import platform.objc.*

typealias AudioQueueRef = COpaquePointer
typealias AudioQueueBufferRef = COpaquePointer

class AudioStreamBasicDescription(
    var mSampleRate: Double = 0.0,
    var mFormatID: UInt32 = 0,
    var mFormatFlags: UInt32 = 0,
    var mBitsPerChannel: UInt32 = 0,
    var mChannelsPerFrame: UInt32 = 0,
    var mFramesPerPacket: UInt32 = 0,
    var mBytesPerFrame: UInt32 = 0,
    var mBytesPerPacket: UInt32 = 0,
    var mReserved: UInt32 = 0
) {
    var ptr: COpaquePointer? = null
        get() = COpaquePointer(this)
}

external fun AudioQueueNewInput(
    inFormat: COpaquePointer,
    inCallback: AudioQueueInputCallback,
    inUserData: COpaquePointer?,
    inCallbackRunLoop: CFRunLoopRef?,
    inCallbackRunLoopMode: CFStringRef?,
    inFlags: UInt32,
    outAQ: CPointer<AudioQueueRef?>
): Int32

external fun AudioQueueAllocateBuffer(
    inAQ: AudioQueueRef,
    inBufferByteSize: UInt32,
    outBuffer: CPointer<AudioQueueBufferRef?>
): Int32

external fun AudioQueueEnqueueBuffer(
    inAQ: AudioQueueRef,
    inBuffer: AudioQueueBufferRef,
    inNumPacketDescs: UInt32,
    inPacketDescs: COpaquePointer?
): Int32

external fun AudioQueueStart(
    inAQ: AudioQueueRef,
    inStartTime: COpaquePointer?
): Int32

external fun AudioQueueStop(
    inAQ: AudioQueueRef,
    inImmediate: Boolean
): Int32

external fun AudioQueueDispose(
    inAQ: AudioQueueRef,
    inImmediate: Boolean
): Int32

typealias AudioQueueInputCallback = @Suppress("UNUSED_PARAMETER") fun (
    inUserData: COpaquePointer?,
    inAQ: AudioQueueRef,
    inBuffer: AudioQueueBufferRef,
    inStartTime: COpaquePointer?,
    inNumPackets: UInt32,
    inPacketDesc: COpaquePointer?
): Unit

const val kAudioFormatLinearPCM: UInt32 = 0x00000029
const val kAudioFormatFlagIsSignedInteger: UInt32 = 0x00000002
const val kAudioFormatFlagIsPacked: UInt32 = 0x00000004

package platform.CoreFoundation

import platform.objc.*

typealias CFRunLoopRef = COpaquePointer
typealias CFStringRef = COpaquePointer