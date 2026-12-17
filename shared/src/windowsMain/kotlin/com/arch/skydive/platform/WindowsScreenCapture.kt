package com.arch.platform

import com.archai.skydive.protocol.Display
import com.archai.skydive.screen.*
import com.sun.jna.*
import com.sun.jna.platform.win32.*
import com.sun.jna.platform.win32.WinDef.*
import com.sun.jna.platform.win32.WinGDI.*
import com.sun.jna.platform.win32.WinUser.*
import kotlinx.coroutines.*
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import javax.imageio.ImageIO

/**
 * Windows Screen Capture using Win32 API (BitBlt + WIC for JPEG encoding)
 * Uses JNA for native interop
 */
actual class WindowsScreenCapture(actualConfig: ScreenConfig) : BaseScreenCapture(actualConfig) {
    
    private var captureJob: Job? = null
    private val user32 = User32.INSTANCE
    private val gdi32 = GDI32.INSTANCE
    
    // WIC for JPEG encoding
    private val wicFactory = com.sun.jna.platform.win32.Wincodec.INSTANCE
    
    override val displays: List<Display>
        get() {
            val displayList = mutableListOf<Display>()
            var index = 0
            
            // EnumDisplayMonitors callback
            val callback = object : WinUser.MonitorEnumProc {
                override fun callback(hMonitor: HMONITOR, hdcMonitor: HDC, lprcMonitor: LPRECT, dwData: LPARAM): WinDef.BOOL {
                    val monitorInfo = MONITORINFOEX()
                    monitorInfo.cbSize = monitorInfo.size()
                    if (user32.GetMonitorInfo(hMonitor, monitorInfo)) {
                        val rc = monitorInfo.rcMonitor
                        val width = rc.right - rc.left
                        val height = rc.bottom - rc.top
                        
                        // Get scale factor (DPI awareness)
                        val dpiX = getDpiForMonitor(hMonitor)
                        val scale = dpiX / 96.0
                        
                        displayList.add(Display(
                            id = index + 1,
                            widthPt = width.toDouble(),
                            heightPt = height.toDouble(),
                            scale = scale,
                            origin = listOf(rc.left.toDouble(), rc.top.toDouble())
                        ))
                        index++
                    }
                    return true
                }
            }
            
            user32.EnumDisplayMonitors(null, null, callback, 0)
            return displayList
        }
    
    private fun getDpiForMonitor(hMonitor: HMONITOR): Int {
        try {
            val shcore = com.sun.jna.Native.load("shcore", com.sun.jna.Library::class.java)
            val dpiX = IntByReference()
            val dpiY = IntByReference()
            val method = shcore.javaClass.getMethod("GetDpiForMonitor", HMONITOR::class.java, Int::class.java, IntByReference::class.java, IntByReference::class.java)
            method.invoke(shcore, hMonitor, 0, dpiX, dpiY)
            return dpiX.value
        } catch (e: Exception) {
            return 96 // Default DPI
        }
    }
    
    override suspend fun start(): Result<Unit> {
        if (state.value == CaptureState.RUNNING) return Result.success(Unit)
        
        state.value = CaptureState.STARTING
        captureJob = Dispatchers.IO.asCoroutineScope().launch {
            state.value = CaptureState.RUNNING
            val frameInterval = 1000L / config.targetFps
            var lastFrame: ByteArray? = null
            
            while (state.value == CaptureState.RUNNING && isActive) {
                val startTime = System.currentTimeMillis()
                
                captureFrame().onSuccess { frame ->
                    // Simple change detection - only emit if frame changed significantly
                    if (lastFrame == null || !framesEqual(lastFrame, frame.data)) {
                        frames.value = frame
                        lastFrame = frame.data.copyOf()
                    }
                }.onFailure { e ->
                    println("Windows capture failed: ${e.message}")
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
    
    override suspend fun stop(): Result<Unit> {
        state.value = CaptureState.STOPPING
        captureJob?.cancel()
        captureJob = null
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
            val originX = primaryDisplay.origin[0].toInt()
            val originY = primaryDisplay.origin[1].toInt()
            
            // Create compatible DC and bitmap
            val hdcScreen = user32.GetDC(null)
            val hdcMem = gdi32.CreateCompatibleDC(hdcScreen)
            val hBitmap = gdi32.CreateCompatibleBitmap(hdcScreen, width, height)
            val hOldBitmap = gdi32.SelectObject(hdcMem, hBitmap)
            
            try {
                // BitBlt from screen to memory DC
                val success = gdi32.BitBlt(
                    hdcMem, 0, 0, width, height,
                    hdcScreen, originX, originY,
                    WinGDI.SRCCOPY
                )
                
                if (success == 0) {
                    return@withContext Result.failure(Exception("BitBlt failed"))
                }
                
                // Convert HBITMAP to JPEG using WIC
                val jpegData = bitmapToJpeg(hBitmap, width, height)
                
                Result.success(createFrame(
                    width = width,
                    height = height,
                    displayId = primaryDisplay.id,
                    scale = primaryDisplay.scale,
                    data = jpegData
                ))
            } finally {
                gdi32.SelectObject(hdcMem, hOldBitmap)
                gdi32.DeleteObject(hBitmap)
                gdi32.DeleteDC(hdcMem)
                user32.ReleaseDC(null, hdcScreen)
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
    
    private fun bitmapToJpeg(hBitmap: HBITMAP, width: Int, height: Int): ByteArray {
        // Use Java's ImageIO as fallback for JPEG encoding
        // In production, use WIC for better performance
        val bitmapInfo = BITMAPINFO()
        bitmapInfo.bmiHeader.biSize = BITMAPINFOHEADER.SIZE
        bitmapInfo.bmiHeader.biWidth = width
        bitmapInfo.bmiHeader.biHeight = -height // Negative for top-down DIB
        bitmapInfo.bmiHeader.biPlanes = 1
        bitmapInfo.bmiHeader.biBitCount = 32
        bitmapInfo.bmiHeader.biCompression = WinGDI.BI_RGB
        
        val buffer = ByteArray(width * height * 4)
        gdi32.GetDIBits(
            gdi32.CreateCompatibleDC(null), hBitmap, 0, height,
            buffer, bitmapInfo, WinGDI.DIB_RGB_COLORS
        )
        
        // Convert to BufferedImage and encode as JPEG
        val image = BufferedImage(width, height, BufferedImage.TYPE_INT_RGB)
        val pixels = IntArray(width * height)
        
        for (y in 0 until height) {
            for (x in 0 until width) {
                val srcIdx = (y * width + x) * 4
                // BGRA to RGB
                val r = buffer[srcIdx + 2] & 0xFF
                val g = buffer[srcIdx + 1] & 0xFF
                val b = buffer[srcIdx] & 0xFF
                pixels[y * width + x] = (r shl 16) or (g shl 8) or b
            }
        }
        image.setRGB(0, 0, width, height, pixels, 0, width)
        
        val baos = ByteArrayOutputStream()
        ImageIO.write(image, "jpg", baos)
        return baos.toByteArray()
    }
    
    private fun framesEqual(a: ByteArray, b: ByteArray): Boolean {
        if (a.size != b.size) return false
        // Quick sample comparison (every 100th byte)
        for (i in 0 until a.size step 100) {
            if (a[i] != b[i]) return false
        }
        return true
    }
    
    override fun updateConfig(newConfig: ScreenConfig) {
        // Config updates would require restart
    }
    
    companion object {
        actual fun isSupported(): Boolean = true
    }
}

// JNA Interface additions for WIC
interface Wincodec : Library {
    companion object {
        const val IID_IWICImagingFactory = "C56E2C30-42A5-41E7-94D7-1E5A9F8E1D2A"
    }
}
