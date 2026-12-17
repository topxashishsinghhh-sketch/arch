package com.arch.platform

import com.archai.skydive.protocol.Display
import com.archai.skydive.screen.*
import com.sun.jna.*
import com.sun.jna.platform.unix.X11.*
import kotlinx.coroutines.*
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import javax.imageio.ImageIO

/**
 * Linux Screen Capture - Supports both X11 and Wayland
 * X11: XGetImage / MIT-SHM for performance
 * Wayland: Screencast portal via PipeWire (requires portal implementation)
 */
actual class LinuxScreenCapture(actualConfig: ScreenConfig) : BaseScreenCapture(actualConfig) {
    
    private var captureJob: Job? = null
    private var x11Display: X11.Display? = null
    private var useWayland = false
    private var shmAvailable = false
    
    override val displays: List<Display>
        get() {
            val displayList = mutableListOf<Display>()
            
            if (isWayland()) {
                // Wayland: Use portal for display info
                useWayland = true
                return getWaylandDisplays()
            } else {
                // X11
                useWayland = false
                return getX11Displays()
            }
        }
    
    private fun isWayland(): Boolean {
        val waylandDisplay = System.getenv("WAYLAND_DISPLAY")
        val xdgSessionType = System.getenv("XDG_SESSION_TYPE")
        return waylandDisplay != null || xdgSessionType?.lowercase() == "wayland"
    }
    
    private fun getX11Displays(): List<Display> {
        val displayList = mutableListOf<Display>()
        
        try {
            val x11 = X11Library.INSTANCE
            x11Display = x11.XOpenDisplay(null)
            if (x11Display == null) return emptyList()
            
            val screenCount = x11.XScreenCount(x11Display!!)
            for (i in 0 until screenCount) {
                val screen = x11.XScreenOfDisplay(x11Display!!, i)
                val width = x11.XWidthOfScreen(screen)
                val height = x11.XHeightOfScreen(screen)
                val rootWindow = x11.XRootWindow(x11Display!!, i)
                
                // Check for MIT-SHM extension
                val shmMajor = IntByReference()
                val shmMinor = IntByReference()
                val shmPixmaps = BooleanByReference()
                shmAvailable = x11.XShmQueryExtension(x11Display!!) != 0 &&
                    x11.XShmQueryVersion(x11Display!!, shmMajor, shmMinor, shmPixmaps) != 0
                
                displayList.add(Display(
                    id = i + 1,
                    widthPt = width.toDouble(),
                    heightPt = height.toDouble(),
                    scale = 1.0, // X11 doesn't have native scaling info
                    origin = listOf(0.0, 0.0)
                ))
            }
        } catch (e: Exception) {
            println("X11 display enumeration failed: ${e.message}")
        }
        
        return displayList
    }
    
    private fun getWaylandDisplays(): List<Display> {
        // Wayland display enumeration via portal
        // This is a simplified version - real implementation uses xdg-desktop-portal
        val displayList = mutableListOf<Display>()
        
        // Try to get display info from environment or portal
        val width = System.getenv("WAYLAND_WIDTH")?.toIntOrNull() ?: 1920
        val height = System.getenv("WAYLAND_HEIGHT")?.toIntOrNull() ?: 1080
        val scale = System.getenv("WAYLAND_SCALE")?.toDoubleOrNull() ?: 1.0
        
        displayList.add(Display(
            id = 1,
            widthPt = width.toDouble(),
            heightPt = height.toDouble(),
            scale = scale,
            origin = listOf(0.0, 0.0)
        ))
        
        return displayList
    }
    
    override suspend fun start(): Result<Unit> {
        if (state.value == CaptureState.RUNNING) return Result.success(Unit)
        
        if (useWayland) {
            return startWaylandCapture()
        } else {
            return startX11Capture()
        }
    }
    
    private suspend fun startX11Capture(): Result<Unit> {
        if (x11Display == null) {
            return Result.failure(Exception("X11 display not initialized"))
        }
        
        state.value = CaptureState.STARTING
        captureJob = Dispatchers.IO.asCoroutineScope().launch {
            state.value = CaptureState.RUNNING
            val frameInterval = 1000L / config.targetFps
            var lastFrame: ByteArray? = null
            
            while (state.value == CaptureState.RUNNING && isActive) {
                val startTime = System.currentTimeMillis()
                
                captureFrame().onSuccess { frame ->
                    if (lastFrame == null || !framesEqual(lastFrame, frame.data)) {
                        frames.value = frame
                        lastFrame = frame.data.copyOf()
                    }
                }.onFailure { e ->
                    println("X11 capture failed: ${e.message}")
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
        return Result.success(Unit)
    }
    
    private suspend fun startWaylandCapture(): Result<Unit> {
        // Wayland capture requires xdg-desktop-portal and PipeWire
        // This is a complex implementation that uses DBus to negotiate
        // screen capture with the portal
        
        state.value = CaptureState.STARTING
        captureJob = Dispatchers.IO.asCoroutineScope().launch {
            state.value = CaptureState.RUNNING
            val frameInterval = 1000L / config.targetFps
            
            while (state.value == CaptureState.RUNNING && isActive) {
                val startTime = System.currentTimeMillis()
                
                captureFrame().onSuccess { frame ->
                    frames.value = frame
                }.onFailure { e ->
                    println("Wayland capture failed: ${e.message}")
                }
                
                val elapsed = System.currentTimeMillis() - startTime
                val sleepTime = frameInterval - elapsed
                if (sleepTime > 0) {
                    delay(sleepTime)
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
        
        if (x11Display != null) {
            X11Library.INSTANCE.XCloseDisplay(x11Display!!)
            x11Display = null
        }
        
        state.value = CaptureState.STOPPED
        return Result.success(Unit)
    }
    
    override suspend fun captureFrame(): Result<ScreenFrame> = withContext(Dispatchers.IO) {
        try {
            val primaryDisplay = displays.firstOrNull() ?: return@withContext Result.failure(
                IllegalStateException("No displays available")
            )
            
            val width = primaryDisplay.widthPt.toInt()
            val height = primaryDisplay.heightPt.toInt()
            
            if (useWayland) {
                captureWaylandFrame(width, height, primaryDisplay)
            } else {
                captureX11Frame(width, height, primaryDisplay)
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
    
    private fun captureX11Frame(width: Int, height: Int, display: Display): Result<ScreenFrame> {
        val x11 = X11Library.INSTANCE
        val displayPtr = x11Display!!
        val rootWindow = x11.XRootWindow(displayPtr, display.id - 1)
        
        var image: XImage? = null
        var shmInfo: X11.XShmSegmentInfo? = null
        
        try {
            if (shmAvailable && config.targetFps > 10) {
                // Use MIT-SHM for better performance
                image = x11.XShmCreateImage(
                    displayPtr,
                    x11.XDefaultVisual(displayPtr, display.id - 1),
                    x11.XDefaultDepth(displayPtr, display.id - 1),
                    X11.ZPixmap,
                    null,
                    shmInfo!!,
                    width,
                    height
                )
                
                shmInfo!!.shmid = shmget(0, image!!.bytes_per_line * height, 0777 or X11.IPC_CREAT)
                shmInfo!!.shmaddr = image!!.data
                shmInfo!!.readOnly = false
                
                x11.XShmAttach(displayPtr, shmInfo)
                x11.XShmGetImage(displayPtr, rootWindow, image, 0, 0, 0xFFFFFFFF.toLong())
                x11.XShmDetach(displayPtr, shmInfo)
                shmctl(shmInfo!!.shmid, X11.IPC_RMID, null)
            } else {
                // Fallback to XGetImage
                image = x11.XGetImage(displayPtr, rootWindow, 0, 0, width, height, 0xFFFFFFFF.toLong(), X11.ZPixmap)
            }
            
            // Convert XImage to JPEG
            val jpegData = xImageToJpeg(image!!, width, height)
            
            return Result.success(createFrame(
                width = width,
                height = height,
                displayId = display.id,
                scale = display.scale,
                data = jpegData
            ))
        } catch (e: Exception) {
            Result.failure(e)
        } finally {
            image?.let { x11.XDestroyImage(it) }
        }
    }
    
    private fun captureWaylandFrame(width: Int, height: Int, display: Display): Result<ScreenFrame> {
        // Wayland frame capture via PipeWire/screencast portal
        // This requires a complex DBus + PipeWire implementation
        // For now, return a placeholder
        
        // In production:
        // 1. Use xdg-desktop-portal to request screen capture
        // 2. Get PipeWire stream
        // 3. Read frames from PipeWire
        // 4. Convert to JPEG
        
        return Result.failure(UnsupportedOperationException(
            "Wayland capture requires PipeWire portal implementation. " +
            "Install xdg-desktop-portal and pipewire, or use X11 session."
        ))
    }
    
    private fun xImageToJpeg(xImage: XImage, width: Int, height: Int): ByteArray {
        // Convert XImage data to BufferedImage then JPEG
        val image = BufferedImage(width, height, BufferedImage.TYPE_INT_RGB)
        val data = xImage.data
        
        // XImage is typically ZPixmap with 32-bit pixels (BGRA)
        for (y in 0 until height) {
            for (x in 0 until width) {
                val offset = (y * xImage.bytes_per_line) + (x * 4)
                val b = data[offset] & 0xFF
                val g = data[offset + 1] & 0xFF
                val r = data[offset + 2] & 0xFF
                image.setRGB(x, y, (r shl 16) or (g shl 8) or b)
            }
        }
        
        val baos = ByteArrayOutputStream()
        ImageIO.write(image, "jpg", baos)
        return baos.toByteArray()
    }
    
    private fun framesEqual(a: ByteArray, b: ByteArray): Boolean {
        if (a.size != b.size) return false
        for (i in 0 until a.size step 100) {
            if (a[i] != b[i]) return false
        }
        return true
    }
    
    override fun updateConfig(newConfig: ScreenConfig) {
        // Restart needed for config changes
    }
    
    companion object {
        actual fun isSupported(): Boolean = true
    }
}

// JNA shmget/shmctl for MIT-SHM
class LinuxShm {
    companion object {
        @JvmStatic
        external fun shmget(key: Int, size: Int, flags: Int): Int
        
        @JvmStatic
        external fun shmctl(shmid: Int, cmd: Int, buf: Any?): Int
    }
}
