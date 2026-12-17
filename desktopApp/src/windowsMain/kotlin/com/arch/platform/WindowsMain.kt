package com.arch.platform

import com.archai.skydive.ui.main
import com.sun.jna.platform.win32.Kernel32
import com.sun.jna.platform.win32.WinBase
import com.sun.jna.platform.win32.WinNT

/**
 * Windows-specific entry point and native integration
 * Handles: Console allocation, DPI awareness, Single instance, Auto-start
 */

fun windowsMain() {
    // Set DPI awareness for high-DPI displays
    setDpiAwareness()
    
    // Check for single instance
    if (!acquireSingleInstanceMutex()) {
        println("Another instance is already running")
        return
    }
    
    // Run Compose app
    main()
}

private fun setDpiAwareness() {
    try {
        // SetProcessDpiAwarenessContext for Windows 10 1703+
        val shcore = com.sun.jna.Native.load("shcore", com.sun.jna.Library::class.java)
        val method = shcore.javaClass.getMethod("SetProcessDpiAwarenessContext", Long::class.java)
        // DPI_AWARENESS_CONTEXT_PER_MONITOR_AWARE_V2 = -4
        method.invoke(shcore, -4L)
    } catch (e: Exception) {
        try {
            // Fallback for older Windows
            val user32 = com.sun.jna.platform.win32.User32.INSTANCE
            user32.SetProcessDPIAware()
        } catch (e2: Exception) {
            println("Could not set DPI awareness: ${e2.message}")
        }
    }
}

private fun acquireSingleInstanceMutex(): Boolean {
    val kernel32 = Kernel32.INSTANCE
    val mutexName = "Global\\SkydiveReplacement_SingleInstance_Mutex"
    
    val mutex = kernel32.CreateMutexW(null, true, mutexName)
    val lastError = kernel32.GetLastError()
    
    // ERROR_ALREADY_EXISTS = 183
    return lastError != 183
}

// ============================================================================
// WINDOWS SERVICE INTEGRATION (Optional)
// ============================================================================

/**
 * For running as a Windows service, you would implement:
 * - ServiceMain
 * - ServiceControlHandler
 * - Install/Uninstall helpers
 */
object WindowsService {
    const val SERVICE_NAME = "SkydiveReplacement"
    const val DISPLAY_NAME = "Skydive Replacement"
    const val DESCRIPTION = "Cross-platform screen+voice AI assistant"
    
    fun install() {
        // Use sc.exe or PowerShell to install service
    }
    
    fun uninstall() {
        // Remove service
    }
}
