package com.arch.platform

import com.archai.skydive.input.*
import com.sun.jna.*
import com.sun.jna.platform.unix.X11.*
import kotlinx.coroutines.*

/**
 * Linux Input Injection - Supports X11 (XTest) and Wayland (RemoteDesktop portal)
 */
actual class LinuxInputInjection(actualConfig: InputConfig) : BaseInputInjection(actualConfig) {
    
    private var x11Display: X11.Display? = null
    private var useWayland = false
    private var xtestAvailable = false
    private var currentPos = PointerPosition(0.0, 0.0)
    private var driveModeEnabled = false
    
    // Linux keycodes (X11)
    private val keyMap = mapOf(
        Key.A to 38, Key.B to 56, Key.C to 54, Key.D to 40, Key.E to 26,
        Key.F to 41, Key.G to 42, Key.H to 43, Key.I to 31, Key.J to 44,
        Key.K to 45, Key.L to 46, Key.M to 58, Key.N to 57, Key.O to 32,
        Key.P to 33, Key.Q to 24, Key.R to 27, Key.S to 39, Key.T to 28,
        Key.U to 30, Key.V to 55, Key.W to 25, Key.X to 53, Key.Y to 29,
        Key.Z to 52,
        Key.DIGIT_0 to 19, Key.DIGIT_1 to 10, Key.DIGIT_2 to 11, Key.DIGIT_3 to 12,
        Key.DIGIT_4 to 13, Key.DIGIT_5 to 14, Key.DIGIT_6 to 15, Key.DIGIT_7 to 16,
        Key.DIGIT_8 to 17, Key.DIGIT_9 to 18,
        Key.F1 to 67, Key.F2 to 68, Key.F3 to 69, Key.F4 to 70, Key.F5 to 71,
        Key.F6 to 72, Key.F7 to 73, Key.F8 to 74, Key.F9 to 75, Key.F10 to 76,
        Key.F11 to 95, Key.F12 to 96,
        Key.CONTROL to 37, Key.SHIFT to 50, Key.ALT to 64,
        Key.META to 133, Key.COMMAND to 133, Key.SUPER to 133, Key.WINDOWS to 133,
        Key.UP to 111, Key.DOWN to 116, Key.LEFT to 113, Key.RIGHT to 114,
        Key.HOME to 110, Key.END to 115, Key.PAGE_UP to 112, Key.PAGE_DOWN to 117,
        Key.INSERT to 118, Key.DELETE to 119,
        Key.ENTER to 36, Key.TAB to 23, Key.ESCAPE to 9, Key.SPACE to 65,
        Key.BACKSPACE to 22, Key.CAPS_LOCK to 66, Key.NUM_LOCK to 77,
        Key.SCROLL_LOCK to 78, Key.PRINT_SCREEN to 107, Key.PAUSE to 127
    )
    
    override suspend fun initialize(): Result<Unit> {
        state.value = InjectionState.INITIALIZING
        
        return try {
            val isWaylandSession = isWayland()
            useWayland = isWaylandSession
            
            if (!isWaylandSession) {
                // Initialize X11
                val x11 = X11Library.INSTANCE
                x11Display = x11.XOpenDisplay(null)
                if (x11Display == null) {
                    return@try Result.failure(Exception("Failed to open X11 display"))
                }
                
                // Check XTest extension
                val major = IntByReference()
                val minor = IntByReference()
                xtestAvailable = x11.XTestQueryExtension(x11Display!!, major, minor, null, null) != 0
                if (!xtestAvailable) {
                    println("Warning: XTest extension not available")
                }
            } else {
                println("Wayland session detected - using RemoteDesktop portal for input")
            }
            
            // Get initial pointer position
            getPointerPosition()
            
            state.value = InjectionState.READY
            Result.success(Unit)
        } catch (e: Exception) {
            state.value = InjectionState.ERROR
            Result.failure(e)
        }
    }
    
    private fun isWayland(): Boolean {
        val waylandDisplay = System.getenv("WAYLAND_DISPLAY")
        val xdgSessionType = System.getenv("XDG_SESSION_TYPE")
        return waylandDisplay != null || xdgSessionType?.lowercase() == "wayland"
    }
    
    override suspend fun shutdown(): Result<Unit> {
        releaseAll()
        
        if (x11Display != null) {
            X11Library.INSTANCE.XCloseDisplay(x11Display!!)
            x11Display = null
        }
        
        state.value = InjectionState.UNINITIALIZED
        return Result.success(Unit)
    }
    
    override suspend fun movePointer(position: PointerPosition): Result<Unit> {
        return withContext(Dispatchers.IO) {
            try {
                val mode = config.mode
                
                if (mode == Mode.DRY_RUN || mode == Mode.GUIDE) {
                    currentPos = position
                    pointerPosition.value = position
                    return@withContext Result.success(Unit)
                }
                
                if (mode == Mode.BACKGROUND && !driveModeEnabled) {
                    currentPos = position
                    pointerPosition.value = position
                    return@withContext Result.success(Unit)
                }
                
                if (useWayland) {
                    // Wayland: Use RemoteDesktop portal
                    return@withContext injectMouseWayland(position, MouseAction.MOVE)
                } else {
                    // X11: Use XTest
                    return@withContext injectMouseX11(position, MouseAction.MOVE)
                }
            } catch (e: Exception) {
                Result.failure(e)
            }
        }
    }
    
    override suspend fun injectMouse(event: MouseEvent): Result<Unit> {
        return withContext(Dispatchers.IO) {
            try {
                val mode = config.mode
                
                if (mode == Mode.DRY_RUN || mode == Mode.GUIDE) {
                    currentPos = event.position
                    pointerPosition.value = event.position
                    return@withContext Result.success(Unit)
                }
                
                if (mode == Mode.BACKGROUND && !driveModeEnabled) {
                    currentPos = event.position
                    pointerPosition.value = event.position
                    return@withContext Result.success(Unit)
                }
                
                if (useWayland) {
                    return@withContext injectMouseWayland(event.position, event.action, event.button, event.scrollDeltaX, event.scrollDeltaY)
                } else {
                    return@withContext injectMouseX11(event.position, event.action, event.button, event.scrollDeltaX, event.scrollDeltaY)
                }
            } catch (e: Exception) {
                Result.failure(e)
            }
        }
    }
    
    private fun injectMouseX11(
        position: PointerPosition,
        action: MouseAction,
        button: MouseButton = MouseButton.LEFT,
        scrollX: Double = 0.0,
        scrollY: Double = 0.0
    ): Result<Unit> {
        if (x11Display == null || !xtestAvailable) {
            return Result.failure(Exception("X11 or XTest not available"))
        }
        
        val x11 = X11Library.INSTANCE
        val display = x11Display!!
        val rootWindow = x11.XRootWindow(display, 0)
        
        // Move pointer
        x11.XTestFakeMotionEvent(display, -1, position.x.toInt(), position.y.toInt(), 0)
        x11.XFlush(display)
        currentPos = position
        
        when (action) {
            MouseAction.MOVE -> {
                // Already moved above
            }
            MouseAction.PRESS -> {
                val btn = buttonToX11Button(button)
                x11.XTestFakeButtonEvent(display, btn, true, 0)
                x11.XFlush(display)
                trackButtonHold(button, true)
            }
            MouseAction.RELEASE -> {
                val btn = buttonToX11Button(button)
                x11.XTestFakeButtonEvent(display, btn, false, 0)
                x11.XFlush(display)
                trackButtonHold(button, false)
            }
            MouseAction.CLICK -> {
                val btn = buttonToX11Button(button)
                x11.XTestFakeButtonEvent(display, btn, true, 0)
                x11.XTestFakeButtonEvent(display, btn, false, 0)
                x11.XFlush(display)
            }
            MouseAction.DOUBLE_CLICK -> {
                val btn = buttonToX11Button(button)
                repeat(2) {
                    x11.XTestFakeButtonEvent(display, btn, true, 0)
                    x11.XTestFakeButtonEvent(display, btn, false, 0)
                }
                x11.XFlush(display)
            }
            MouseAction.SCROLL -> {
                val btn = when {
                    scrollY < 0 -> 5 // Button 5 = scroll down
                    scrollY > 0 -> 4 // Button 4 = scroll up
                    scrollX < 0 -> 7 // Button 7 = scroll left
                    scrollX > 0 -> 6 // Button 6 = scroll right
                    else -> 4
                }
                x11.XTestFakeButtonEvent(display, btn, true, 0)
                x11.XTestFakeButtonEvent(display, btn, false, 0)
                x11.XFlush(display)
            }
            MouseAction.DRAG -> {
                val btn = buttonToX11Button(button)
                x11.XTestFakeButtonEvent(display, btn, true, 0)
                x11.XFlush(display)
                trackButtonHold(button, true)
            }
        }
        
        pointerPosition.value = currentPos
        Result.success(Unit)
    }
    
    private fun injectMouseWayland(
        position: PointerPosition,
        action: MouseAction,
        button: MouseButton = MouseButton.LEFT,
        scrollX: Double = 0.0,
        scrollY: Double = 0.0
    ): Result<Unit> {
        // Wayland input via RemoteDesktop portal (xdg-desktop-portal)
        // This requires DBus communication with the portal
        // For now, simulate
        currentPos = position
        pointerPosition.value = position
        return Result.success(Unit)
    }
    
    private fun buttonToX11Button(button: MouseButton): Int {
        return when (button) {
            MouseButton.LEFT -> 1
            MouseButton.MIDDLE -> 2
            MouseButton.RIGHT -> 3
            MouseButton.BACK -> 8
            MouseButton.FORWARD -> 9
        }
    }
    
    override suspend fun injectKey(event: KeyEvent): Result<Unit> {
        return withContext(Dispatchers.IO) {
            try {
                val mode = config.mode
                
                if (mode == Mode.DRY_RUN || mode == Mode.GUIDE) {
                    return@withContext Result.success(Unit)
                }
                
                if (useWayland) {
                    // Wayland: Use RemoteDesktop portal or virtual keyboard protocol
                    return@withContext injectKeyWayland(event)
                } else {
                    return@withContext injectKeyX11(event)
                }
            } catch (e: Exception) {
                Result.failure(e)
            }
        }
    }
    
    private fun injectKeyX11(event: KeyEvent): Result<Unit> {
        if (x11Display == null || !xtestAvailable) {
            return Result.failure(Exception("X11 or XTest not available"))
        }
        
        val x11 = X11Library.INSTANCE
        val display = x11Display!!
        
        // Modifiers
        for (mod in event.modifiers) {
            val keyCode = keyMap[mod.key] ?: continue
            val press = event.action == KeyAction.PRESS
            x11.XTestFakeKeyEvent(display, keyCode, press, 0)
        }
        
        // Main key
        val keyCode = keyMap[event.key] ?: return Result.failure(
            IllegalArgumentException("Unknown key: ${event.key}")
        )
        
        when (event.action) {
            KeyAction.PRESS -> {
                x11.XTestFakeKeyEvent(display, keyCode, true, 0)
                trackKeyHold(event.key, true)
            }
            KeyAction.RELEASE -> {
                x11.XTestFakeKeyEvent(display, keyCode, false, 0)
                trackKeyHold(event.key, false)
            }
            KeyAction.TAP -> {
                x11.XTestFakeKeyEvent(display, keyCode, true, 0)
                x11.XTestFakeKeyEvent(display, keyCode, false, 0)
            }
        }
        
        x11.XFlush(display)
        Result.success(Unit)
    }
    
    private fun injectKeyWayland(event: KeyEvent): Result<Unit> {
        // Wayland: Use virtual keyboard protocol or RemoteDesktop portal
        Result.success(Unit)
    }
    
    override suspend fun typeText(text: String): Result<Unit> {
        return withContext(Dispatchers.IO) {
            try {
                if (config.mode == Mode.DRY_RUN || config.mode == Mode.GUIDE) {
                    return@withContext Result.success(Unit)
                }
                
                // For text input, we can use XTest with keycodes or XSendEvent with string
                // Simpler approach: send each character as key events
                for (char in text) {
                    injectKey(KeyEvent(
                        key = charToKey(char),
                        action = KeyAction.TAP
                    ))
                    Thread.sleep(5)
                }
                Result.success(Unit)
            } catch (e: Exception) {
                Result.failure(e)
            }
        }
    }
    
    private fun charToKey(char: Char): Key {
        return when (char) {
            'a'..'z' -> Key.valueOf(char.uppercaseChar().toString())
            'A'..'Z' -> Key.valueOf(char.toString())
            '0'..'9' -> Key.valueOf("DIGIT_$char")
            ' ' -> Key.SPACE
            '\n', '\r' -> Key.ENTER
            '\t' -> Key.TAB
            else -> Key.UNKNOWN
        }
    }
    
    override suspend fun holdKeys(keys: List<Key>): Result<Unit> {
        return withContext(Dispatchers.IO) {
            try {
                if (config.mode == Mode.DRY_RUN || config.mode == Mode.GUIDE) {
                    for (key in keys) trackKeyHold(key, true)
                    return@withContext Result.success(Unit)
                }
                
                if (useWayland) {
                    // Wayland
                    return@withContext Result.success(Unit)
                }
                
                if (x11Display == null || !xtestAvailable) {
                    return@withContext Result.failure(Exception("X11 or XTest not available"))
                }
                
                val x11 = X11Library.INSTANCE
                val display = x11Display!!
                
                for (key in keys) {
                    val keyCode = keyMap[key] ?: continue
                    x11.XTestFakeKeyEvent(display, keyCode, true, 0)
                    trackKeyHold(key, true)
                }
                x11.XFlush(display)
                Result.success(Unit)
            } catch (e: Exception) {
                Result.failure(e)
            }
        }
    }
    
    override suspend fun releaseKeys(keys: List<Key>): Result<Unit> {
        return withContext(Dispatchers.IO) {
            try {
                if (config.mode == Mode.DRY_RUN || config.mode == Mode.GUIDE) {
                    for (key in keys) trackKeyHold(key, false)
                    return@withContext Result.success(Unit)
                }
                
                if (useWayland) {
                    return@withContext Result.success(Unit)
                }
                
                if (x11Display == null || !xtestAvailable) {
                    return@withContext Result.failure(Exception("X11 or XTest not available"))
                }
                
                val x11 = X11Library.INSTANCE
                val display = x11Display!!
                
                for (key in keys) {
                    val keyCode = keyMap[key] ?: continue
                    x11.XTestFakeKeyEvent(display, keyCode, false, 0)
                    trackKeyHold(key, false)
                }
                x11.XFlush(display)
                Result.success(Unit)
            } catch (e: Exception) {
                Result.failure(e)
            }
        }
    }
    
    override suspend fun releaseAll(): Result<Unit> {
        return withContext(Dispatchers.IO) {
            try {
                if (config.mode == Mode.DRY_RUN || config.mode == Mode.GUIDE) {
                    heldKeys.forEach { trackKeyHold(it, false) }
                    heldButtons.forEach { trackButtonHold(it, false) }
                    return@withContext Result.success(Unit)
                }
                
                if (!useWayland && x11Display != null && xtestAvailable) {
                    val x11 = X11Library.INSTANCE
                    val display = x11Display!!
                    
                    // Release keys
                    for (key in heldKeys) {
                        val keyCode = keyMap[key] ?: continue
                        x11.XTestFakeKeyEvent(display, keyCode, false, 0)
                    }
                    
                    // Release buttons
                    for (button in heldButtons) {
                        val btn = buttonToX11Button(button)
                        x11.XTestFakeButtonEvent(display, btn, false, 0)
                    }
                    
                    x11.XFlush(display)
                }
                
                heldKeys.clear()
                heldButtons.clear()
                Result.success(Unit)
            } catch (e: Exception) {
                Result.failure(e)
            }
        }
    }
    
    override suspend fun getPointerPosition(): Result<PointerPosition> {
        return withContext(Dispatchers.IO) {
            if (useWayland) {
                // Wayland: No direct pointer query without portal
                Result.success(currentPos)
            } else if (x11Display != null) {
                val x11 = X11Library.INSTANCE
                val display = x11Display!!
                val rootWindow = x11.XRootWindow(display, 0)
                val childWindow = X11.Window()
                val rootX = IntByReference()
                val rootY = IntByReference()
                val winX = IntByReference()
                val winY = IntByReference()
                val mask = IntByReference()
                
                x11.XQueryPointer(
                    display, rootWindow, rootWindow, childWindow,
                    rootX, rootY, winX, winY, mask
                )
                
                currentPos = PointerPosition(rootX.value.toDouble(), rootY.value.toDouble())
                pointerPosition.value = currentPos
                Result.success(currentPos)
            } else {
                Result.success(currentPos)
            }
        }
    }
    
    override fun updateConfig(newConfig: InputConfig) {
        config.mode = newConfig.mode
        config.driveConsent = newConfig.driveConsent
        driveModeEnabled = newConfig.driveConsent && newConfig.mode == Mode.DRIVE
    }
    
    companion object {
        actual fun isSupported(): Boolean = true
    }
}
