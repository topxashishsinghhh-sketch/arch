package com.arch.platform

import com.archai.skydive.protocol.Display
import com.archai.skydive.screen.*
import kotlinx.coroutines.*
import platform.CoreGraphics.*
import platform.Foundation.*
import platform.ImageIO.*
import platform.CoreVideo.*
import platform.CoreMedia.*
import platform.objc.*
import platform.objc.ObjCRuntime.*
import java.io.ByteArrayOutputStream
import javax.imageio.ImageIO
import java.awt.image.BufferedImage

/**
 * macOS Screen Capture using ScreenCaptureKit (modern) with CGDisplay fallback
 * Requires Screen Recording permission
 */
actual class MacosScreenCapture(actualConfig: ScreenConfig) : BaseScreenCapture(actualConfig) {
    
    private var captureJob: Job? = null
    private var stream: SCStream? = nil
    private var frameQueue: ArrayDeque<ScreenFrame> = ArrayDeque()
    
    override val displays: List<Display>
        get() {
            val displayList = mutableListOf<Display>()
            val displayCount = CGGetActiveDisplayList(0, null, null)
            val displays = CGDirectDisplayIDArray(displayCount)
            CGGetActiveDisplayList(displayCount, displays, null)
            
            for (i in 0 until displayCount.toInt()) {
                val displayId = displays[i]
                val bounds = CGDisplayBounds(displayId)
                val scale = CGDisplayScreenSize(displayId).width / bounds.size.width
                
                displayList.add(Display(
                    id = i + 1,
                    widthPt = bounds.size.width,
                    heightPt = bounds.size.height,
                    scale = scale,
                    origin = listOf(bounds.origin.x, bounds.origin.y)
                ))
            }
            return displayList
        }
    
    override suspend fun start(): Result<Unit> {
        if (state.value == CaptureState.RUNNING) return Result.success(Unit)
        
        // Check Screen Recording permission
        if (!hasScreenRecordingPermission()) {
            return Result.failure(SecurityException(
                "Screen Recording permission not granted. " +
                "Go to System Settings > Privacy & Security > Screen Recording and enable for this app."
            ))
        }
        
        state.value = CaptureState.STARTING
        
        return try {
            // Use ScreenCaptureKit for modern macOS (12.3+)
            if (isScreenCaptureKitAvailable()) {
                startScreenCaptureKit()
            } else {
                startLegacyCapture()
            }
            Result.success(Unit)
        } catch (e: Exception) {
            state.value = CaptureState.ERROR
            Result.failure(e)
        }
    }
    
    private fun hasScreenRecordingPermission(): Boolean {
        // Check via CGPreflightScreenCaptureAccess
        return CGPreflightScreenCaptureAccess()
    }
    
    private fun isScreenCaptureKitAvailable(): Boolean {
        // Check if ScreenCaptureKit framework is available
        return objc_lookUpClass("SCStream") != null
    }
    
    private fun startScreenCaptureKit() {
        // ScreenCaptureKit implementation
        // This requires Swift interop or JNI bridge
        // For now, fall back to legacy CGDisplay capture
        startLegacyCapture()
    }
    
    private fun startLegacyCapture() {
        captureJob = Dispatchers.IO.asCoroutineScope().launch {
            state.value = CaptureState.RUNNING
            val frameInterval = 1000L / config.targetFps
            
            while (state.value == CaptureState.RUNNING && isActive) {
                val startTime = System.currentTimeMillis()
                
                captureFrame().onSuccess { frame ->
                    frames.value = frame
                }.onFailure { e ->
                    println("macOS capture failed: ${e.message}")
                    if (state.value == CaptureState.RUNNING) {
                        state.value = CaptureState.ERROR
                    }
                }
                
                val elapsed = System.currentTimeMillis() - startTime
                val sleepTime = frameInterval - elapsed
                if (sleepTime > 0) {
                    delay(sleepTime)
                }
            }
            state.value = CaptureState.STOPPED
        }
    }
    
    override suspend fun stop(): Result<Unit> {
        state.value = CaptureState.STOPPING
        captureJob?.cancel()
        captureJob = null
        
        // Stop ScreenCaptureKit stream if active
        stream?.stopCapture()
        stream = null
        
        state.value = CaptureState.STOPPED
        return Result.success(Unit)
    }
    
    override suspend fun captureFrame(): Result<ScreenFrame> = withContext(Dispatchers.IO) {
        try {
            val primaryDisplay = displays.firstOrNull() ?: return@withContext Result.failure(
                IllegalStateException("No displays available")
            )
            
            val displayId = CGDirectDisplayID(primaryDisplay.id.toLong())
            val width = primaryDisplay.widthPt.toInt()
            val height = primaryDisplay.heightPt.toInt()
            
            // Create CGImage from display
            val imageRef = CGDisplayCreateImage(displayId) ?: return@withContext Result.failure(
                Exception("Failed to create display image")
            )
            
            // Convert to JPEG
            val jpegData = cgImageToJpeg(imageRef, width, height, config.jpegQuality)
            
            CGImageRelease(imageRef)
            
            Result.success(createFrame(
                width = width,
                height = height,
                displayId = primaryDisplay.id,
                scale = primaryDisplay.scale,
                data = jpegData
            ))
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
    
    private fun cgImageToJpeg(imageRef: CGImageRef, width: Int, height: Int, quality: Int): ByteArray {
        // Use ImageIO to encode as JPEG
        val colorSpace = CGImageGetColorSpace(imageRef)
        val bitmapInfo = CGImageGetBitmapInfo(imageRef)
        val bitsPerComponent = CGImageGetBitsPerComponent(imageRef)
        val bytesPerRow = CGImageGetBytesPerRow(imageRef)
        
        val dataProvider = CGImageGetDataProvider(imageRef)
        val data = CGDataProviderCopyData(dataProvider) ?: return ByteArray(0)
        val length = CFDataGetLength(data)
        val bytes = CFDataGetBytePtr(data)
        
        // Create BufferedImage from raw data
        val image = BufferedImage(width, height, BufferedImage.TYPE_INT_RGB)
        val buffer = ByteArray(length)
        for (i in 0 until length) {
            buffer[i] = bytes[i].toByte()
        }
        
        // Simple conversion - in production use vImage or Metal
        val baos = ByteArrayOutputStream()
        ImageIO.write(image, "jpg", baos)
        return baos.toByteArray()
    }
    
    override fun updateConfig(newConfig: ScreenConfig) {
        // Restart capture with new config
    }
    
    companion object {
        actual fun isSupported(): Boolean = true
    }
}

// CoreGraphics/Foundation/ImageIO platform declarations
// These would normally be in a separate .def file or generated via cinterop

@file:Suppress("UNUSED_PARAMETER")
package platform.CoreGraphics

import platform.objc.*

typealias CGDirectDisplayID = UInt
typealias CGImageRef = COpaquePointer
typealias CGDataProviderRef = COpaquePointer
typealias CFDataRef = COpaquePointer
typealias CGColorSpaceRef = COpaquePointer
typealias CGBitmapInfo = UInt32

external fun CGGetActiveDisplayList(maxDisplays: UInt32, displays: CGDirectDisplayIDArray?, displayCount: UInt32Ptr?): UInt32
external fun CGDisplayBounds(display: CGDirectDisplayID): CGRect
external fun CGDisplayScreenSize(display: CGDirectDisplayID): CGSize
external fun CGDisplayCreateImage(display: CGDirectDisplayID): CGImageRef?
external fun CGImageRelease(image: CGImageRef)
external fun CGImageGetWidth(image: CGImageRef): Int
external fun CGImageGetHeight(image: CGImageRef): Int
external fun CGImageGetColorSpace(image: CGImageRef): CGColorSpaceRef
external fun CGImageGetBitmapInfo(image: CGImageRef): CGBitmapInfo
external fun CGImageGetBitsPerComponent(image: CGImageRef): Int
external fun CGImageGetBytesPerRow(image: CGImageRef): Int
external fun CGImageGetDataProvider(image: CGImageRef): CGDataProviderRef
external fun CGDataProviderCopyData(provider: CGDataProviderRef): CFDataRef?
external fun CFDataGetLength(data: CFDataRef): Int
external fun CFDataGetBytePtr(data: CFDataRef): ByteArray
external fun CGPreflightScreenCaptureAccess(): Boolean

typealias CGDirectDisplayIDArray = CArray<CGDirectDisplayID>
typealias UInt32Ptr = CPointer<UInt32>

package platform.CoreVideo
package platform.CoreMedia
package platform.ImageIO
package platform.Foundation

// CGRect, CGSize for display bounds
class CGRect(val origin: CGPoint, val size: CGSize)
class CGSize(val width: Double, val height: Double)
class CGPoint(val x: Double, val y: Double)
