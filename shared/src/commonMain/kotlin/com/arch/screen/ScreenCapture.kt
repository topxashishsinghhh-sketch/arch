package com.arch.screen

import com.archai.skydive.protocol.Display
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Screen Capture Abstraction - Platform agnostic interface for capturing screen frames
 * Each platform (Windows, macOS, Linux) provides its own implementation
 */

// ============================================================================
// DATA CLASSES
// ============================================================================

data class ScreenFrame(
    val timestamp: Double,
    val sequence: Int,
    val width: Int,
    val height: Int,
    val displayId: Int,
    val scale: Double,
    val format: FrameFormat,
    val data: ByteArray, // JPEG encoded
    val changedRect: Rect? = null
)

enum class FrameFormat {
    JPEG, PNG, RGBA, BGRA
}

data class Rect(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int
) {
    val width: Int get() = right - left
    val height: Int get() = bottom - top
    fun toList(): List<Int> = listOf(left, top, right, bottom)
}

data class ScreenConfig(
    val targetFps: Int = 30,
    val maxWidth: Int = 1920,
    val jpegQuality: Int = 75,
    val captureCursor: Boolean = true,
    val captureDisplays: List<Int> = emptyList(), // Empty = all displays
    val excludedApps: List<String> = emptyList()  // App bundle IDs/names to exclude
)

// ============================================================================
// SCREEN CAPTURE INTERFACE
// ============================================================================

interface ScreenCapture {
    /** Current capture state */
    val state: StateFlow<CaptureState>
    
    /** List of available displays */
    val displays: List<Display>
    
    /** Current configuration */
    val config: ScreenConfig
    
    /** Start capturing */
    suspend fun start(): Result<Unit>
    
    /** Stop capturing */
    suspend fun stop(): Result<Unit>
    
    /** Capture a single frame on demand */
    suspend fun captureFrame(): Result<ScreenFrame>
    
    /** Flow of captured frames */
    val frames: MutableStateFlow<ScreenFrame?>
    
    /** Update configuration */
    fun updateConfig(config: ScreenConfig)
    
    /** Check if capture is supported on this platform */
    companion object {
        fun isSupported(): Boolean
    }
}

enum class CaptureState {
    STOPPED, STARTING, RUNNING, STOPPING, ERROR
}

// ============================================================================
// FACTORY
// ============================================================================

object ScreenCaptureFactory {
    @Suppress("UNUSED_PARAMETER")
    fun create(config: ScreenConfig = ScreenConfig()): ScreenCapture {
        return when (Platform.current) {
            Platform.Type.WINDOWS -> WindowsScreenCapture(config)
            Platform.Type.MACOS -> MacosScreenCapture(config)
            Platform.Type.LINUX -> LinuxScreenCapture(config)
            Platform.Type.JVM -> JvmScreenCapture(config)
            else -> UnsupportedScreenCapture(config)
        }
    }
}

// ============================================================================
// PLATFORM DETECTION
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
    
    val isDesktop: Boolean
        get() = current in setOf(Type.WINDOWS, Type.MACOS, Type.LINUX, Type.JVM)
    
    val isNative: Boolean
        get() = current in setOf(Type.WINDOWS, Type.MACOS, Type.LINUX)
}

// ============================================================================
// PLATFORM IMPLEMENTATIONS (expect/actual pattern)
// ============================================================================

// Common base class with shared logic
abstract class BaseScreenCapture(override val config: ScreenConfig) : ScreenCapture {
    override val state = MutableStateFlow(CaptureState.STOPPED)
    override val frames = MutableStateFlow<ScreenFrame?>(null)
    protected var currentSequence = 0
    
    override fun updateConfig(newConfig: ScreenConfig) {
        // Config updates handled by subclasses
    }
    
    protected fun createFrame(
        width: Int,
        height: Int,
        displayId: Int,
        scale: Double,
        data: ByteArray,
        changedRect: Rect? = null
    ): ScreenFrame {
        currentSequence++
        return ScreenFrame(
            timestamp = System.currentTimeMillis() / 1000.0,
            sequence = currentSequence,
            width = width,
            height = height,
            displayId = displayId,
            scale = scale,
            format = FrameFormat.JPEG,
            data = data,
            changedRect = changedRect
        )
    }
}

// Windows implementation (expect declaration)
@kotlin.js.ExperimentalJsExport
expect class WindowsScreenCapture(config: ScreenConfig) : BaseScreenCapture(config) {
    override val displays: List<Display>
    override suspend fun start(): Result<Unit>
    override suspend fun stop(): Result<Unit>
    override suspend fun captureFrame(): Result<ScreenFrame>
    override fun updateConfig(config: ScreenConfig)
    companion object {
        fun isSupported(): Boolean
    }
}

// macOS implementation (expect declaration)
expect class MacosScreenCapture(config: ScreenConfig) : BaseScreenCapture(config) {
    override val displays: List<Display>
    override suspend fun start(): Result<Unit>
    override suspend fun stop(): Result<Unit>
    override suspend fun captureFrame(): Result<ScreenFrame>
    override fun updateConfig(config: ScreenConfig)
    companion object {
        fun isSupported(): Boolean
    }
}

// Linux implementation (expect declaration)
expect class LinuxScreenCapture(config: ScreenConfig) : BaseScreenCapture(config) {
    override val displays: List<Display>
    override suspend fun start(): Result<Unit>
    override suspend fun stop(): Result<Unit>
    override suspend fun captureFrame(): Result<ScreenFrame>
    override fun updateConfig(config: ScreenConfig)
    companion object {
        fun isSupported(): Boolean
    }
}

// JVM fallback implementation (Robot-based)
actual class JvmScreenCapture(config: ScreenConfig) : BaseScreenCapture(config) {
    private val robot = java.awt.Robot()
    private var captureJob: kotlinx.coroutines.Job? = null
    
    override val displays: List<Display>
        get() {
            val graphicsEnv = java.awt.GraphicsEnvironment.localGraphicsEnvironment
            return graphicsEnv.screenDevices.mapIndexed { index, device ->
                val bounds = device.defaultConfiguration.bounds
                Display(
                    id = index + 1,
                    widthPt = bounds.width.toDouble(),
                    heightPt = bounds.height.toDouble(),
                    scale = 1.0,
                    origin = listOf(bounds.x.toDouble(), bounds.y.toDouble())
                )
            }
        }
    
    override suspend fun start(): Result<Unit> {
        if (state.value == CaptureState.RUNNING) return Result.success(Unit)
        
        state.value = CaptureState.STARTING
        captureJob = kotlinx.coroutines.Dispatchers.IO.asCoroutineScope().launch {
            state.value = CaptureState.RUNNING
            val frameInterval = 1000L / config.targetFps
            
            while (state.value == CaptureState.RUNNING && kotlinx.coroutines.isActive) {
                val startTime = System.currentTimeMillis()
                
                captureFrame().onSuccess { frame ->
                    frames.value = frame
                }.onFailure { e ->
                    println("Capture failed: ${e.message}")
                }
                
                val elapsed = System.currentTimeMillis() - startTime
                val sleepTime = frameInterval - elapsed
                if (sleepTime > 0) {
                    kotlinx.coroutines.delay(sleepTime)
                }
            }
            state.value = CaptureState.STOPPED
        }
        return Result.success(Unit)
    }
    
    override suspend fun stop(): Result<Unit> {
        state.value = CaptureState.STOPPING
        captureJob?.cancel()
        captureJob = null
        state.value = CaptureState.STOPPED
        return Result.success(Unit)
    }
    
    override suspend fun captureFrame(): Result<ScreenFrame> {
        return kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            try {
                val primaryDisplay = displays.firstOrNull() ?: return@withContext Result.failure(
                    IllegalStateException("No displays available")
                )
                
                val bounds = java.awt.Rectangle(
                    primaryDisplay.origin[0].toInt(),
                    primaryDisplay.origin[1].toInt(),
                    primaryDisplay.widthPt.toInt(),
                    primaryDisplay.heightPt.toInt()
                )
                
                val image = robot.createScreenCapture(bounds)
                
                // Convert to JPEG
                val baos = java.io.ByteArrayOutputStream()
                javax.imageio.ImageIO.write(image, "jpg", baos)
                val jpegData = baos.toByteArray()
                
                Result.success(createFrame(
                    width = bounds.width,
                    height = bounds.height,
                    displayId = primaryDisplay.id,
                    scale = primaryDisplay.scale,
                    data = jpegData
                ))
            } catch (e: Exception) {
                Result.failure(e)
            }
        }
    }
    
    override fun updateConfig(newConfig: ScreenConfig) {
        // Config is immutable in this implementation
    }
    
    companion object {
        actual fun isSupported(): Boolean = true
    }
}

// Unsupported platform fallback
class UnsupportedScreenCapture(config: ScreenConfig) : BaseScreenCapture(config) {
    override val displays: List<Display> = emptyList()
    
    override suspend fun start(): Result<Unit> = Result.failure(
        UnsupportedOperationException("Screen capture not supported on this platform")
    )
    
    override suspend fun stop(): Result<Unit> = Result.success(Unit)
    
    override suspend fun captureFrame(): Result<ScreenFrame> = Result.failure(
        UnsupportedOperationException("Screen capture not supported on this platform")
    )
    
    override fun updateConfig(config: ScreenConfig) {}
    
    companion object {
        fun isSupported(): Boolean = false
    }
}
