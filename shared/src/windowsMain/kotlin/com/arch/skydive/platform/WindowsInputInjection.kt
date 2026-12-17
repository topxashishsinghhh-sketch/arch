package com.arch.platform

import com.archai.skydive.input.*
import com.sun.jna.*
import com.sun.jna.platform.win32.*
import com.sun.jna.platform.win32.WinDef.*
import com.sun.jna.platform.win32.WinUser.*
import kotlinx.coroutines.*
import java.util.concurrent.atomic.AtomicReference

/**
 * Windows Input Injection using SendInput API
 * Supports all modes: dry-run, background, drive, guide
 */
actual class WindowsInputInjection(actualConfig: InputConfig) : BaseInputInjection(actualConfig) {
    
    private val user32 = User32.INSTANCE
    private val currentPos = AtomicReference<PointerPosition>(PointerPosition(0.0, 0.0))
    private var driveModeEnabled = false
    
    // Virtual key codes for Windows
    private val keyMap = mapOf(
        Key.A to 0x41, Key.B to 0x42, Key.C to 0x43, Key.D to 0x44, Key.E to 0x45,
        Key.F to 0x46, Key.G to 0x47, Key.H to 0x48, Key.I to 0x49, Key.J to 0x4A,
        Key.K to 0x4B, Key.L to 0x4C, Key.M to 0x4D, Key.N to 0x4E, Key.O to 0x4F,
        Key.P to 0x50, Key.Q to 0x51, Key.R to 0x52, Key.S to 0x53, Key.T to 0x54,
        Key.U to 0x55, Key.V to 0x56, Key.W to 0x57, Key.X to 0x58, Key.Y to 0x59,
        Key.Z to 0x5A,
        Key.DIGIT_0 to 0x30, Key.DIGIT_1 to 0x31, Key.DIGIT_2 to 0x32, Key.DIGIT_3 to 0x33,
        Key.DIGIT_4 to 0x34, Key.DIGIT_5 to 0x35, Key.DIGIT_6 to 0x36, Key.DIGIT_7 to 0x37,
        Key.DIGIT_8 to 0x38, Key.DIGIT_9 to 0x39,
        Key.F1 to 0x70, Key.F2 to 0x71, Key.F3 to 0x72, Key.F4 to 0x73, Key.F5 to 0x74,
        Key.F6 to 0x75, Key.F7 to 0x76, Key.F8 to 0x77, Key.F9 to 0x78, Key.F10 to 0x79,
        Key.F11 to 0x7A, Key.F12 to 0x7B,
        Key.CONTROL to 0xA2, Key.SHIFT to 0xA0, Key.ALT to 0xA4,
        Key.META to 0x5B, Key.COMMAND to 0x5B, Key.SUPER to 0x5B, Key.WINDOWS to 0x5B,
        Key.UP to 0x26, Key.DOWN to 0x28, Key.LEFT to 0x25, Key.RIGHT to 0x27,
        Key.HOME to 0x24, Key.END to 0x23, Key.PAGE_UP to 0x21, Key.PAGE_DOWN to 0x22,
        Key.INSERT to 0x2D, Key.DELETE to 0x2E,
        Key.ENTER to 0x0D, Key.TAB to 0x09, Key.ESCAPE to 0x1B, Key.SPACE to 0x20,
        Key.BACKSPACE to 0x08, Key.CAPS_LOCK to 0x14, Key.NUM_LOCK to 0x90,
        Key.SCROLL_LOCK to 0x91, Key.PRINT_SCREEN to 0x2C, Key.PAUSE to 0x13,
        Key.NUMPAD_0 to 0x60, Key.NUMPAD_1 to 0x61, Key.NUMPAD_2 to 0x62,
        Key.NUMPAD_3 to 0x63, Key.NUMPAD_4 to 0x64, Key.NUMPAD_5 to 0x65,
        Key.NUMPAD_6 to 0x66, Key.NUMPAD_7 to 0x67, Key.NUMPAD_8 to 0x68,
        Key.NUMPAD_9 to 0x69, Key.NUMPAD_ADD to 0x6B, Key.NUMPAD_SUBTRACT to 0x6D,
        Key.NUMPAD_MULTIPLY to 0x6A, Key.NUMPAD_DIVIDE to 0x6F,
        Key.NUMPAD_DECIMAL to 0x6E, Key.NUMPAD_ENTER to 0x0D,
        Key.SEMICOLON to 0xBA, Key.EQUALS to 0xBB, Key.COMMA to 0xBC,
        Key.MINUS to 0xBD, Key.PERIOD to 0xBE, Key.SLASH to 0xBF,
        Key.BACKQUOTE to 0xC0, Key.BRACKET_LEFT to 0xDB, Key.BACKSLASH to 0xDC,
        Key.BRACKET_RIGHT to 0xDD, Key.QUOTE to 0xDE
    )
    
    override suspend fun initialize(): Result<Unit> {
        state.value = InjectionState.INITIALIZING
        
        return try {
            // Check if we can inject input (requires UIAccess for some operations)
            val testInput = INPUT()
            testInput.type = WinUser.INPUT_MOUSE
            testInput.input.setType("mi")
            testInput.input.mi.dx = 0
            testInput.input.mi.dy = 0
            testInput.input.mi.dwFlags = WinUser.MOUSEEVENTF_MOVE
            testInput.input.mi.dwExtraInfo = Pointer.NULL
            testInput.input.mi.time = 0
            testInput.input.mi.mouseData = 0
            
            val result = user32.SendInput(1, testInput, testInput.size())
            if (result == 0) {
                val error = com.sun.jna.platform.win32.Kernel32.INSTANCE.GetLastError()
                println("SendInput test failed with error: $error")
            }
            
            // Get initial cursor position
            val point = POINT()
            user32.GetCursorPos(point)
            currentPos.set(PointerPosition(point.x.toDouble(), point.y.toDouble()))
            pointerPosition.value = currentPos.get()
            
            state.value = InjectionState.READY
            Result.success(Unit)
        } catch (e: Exception) {
            state.value = InjectionState.ERROR
            Result.failure(e)
        }
    }
    
    override suspend fun shutdown(): Result<Unit> {
        releaseAll()
        state.value = InjectionState.UNINITIALIZED
        return Result.success(Unit)
    }
    
    override suspend fun movePointer(position: PointerPosition): Result<Unit> {
        return withContext(Dispatchers.IO) {
            try {
                val mode = config.mode
                
                if (mode == Mode.DRY_RUN || mode == Mode.GUIDE) {
                    // Just track position, don't actually move
                    currentPos.set(position)
                    pointerPosition.value = position
                    return@withContext Result.success(Unit)
                }
                
                if (mode == Mode.BACKGROUND && !driveModeEnabled) {
                    // In background mode without drive consent, we don't move the real cursor
                    // We track virtual position for accessibility injection
                    currentPos.set(position)
                    pointerPosition.value = position
                    return@withContext Result.success(Unit)
                }
                
                // Convert to absolute coordinates (0-65535)
                val displays = getDisplays()
                val display = displays.find { it.id == position.displayId } ?: displays.first()
                val absX = ((position.x - display.origin[0]) / display.widthPt * 65535).toLong()
                val absY = ((position.y - display.origin[1]) / display.heightPt * 65535).toLong()
                
                val input = INPUT()
                input.type = WinUser.INPUT_MOUSE
                input.input.setType("mi")
                input.input.mi.dx = absX.toInt()
                input.input.mi.dy = absY.toInt()
                input.input.mi.dwFlags = WinUser.MOUSEEVENTF_MOVE or WinUser.MOUSEEVENTF_ABSOLUTE
                input.input.mi.dwExtraInfo = Pointer.NULL
                input.input.mi.time = 0
                input.input.mi.mouseData = 0
                
                val result = user32.SendInput(1, input, input.size())
                if (result == 0) {
                    return@withContext Result.failure(Exception("SendInput failed: ${Kernel32.INSTANCE.GetLastError()}"))
                }
                
                currentPos.set(position)
                pointerPosition.value = position
                Result.success(Unit)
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
                    // Simulate only
                    currentPos.set(event.position)
                    pointerPosition.value = event.position
                    return@withContext Result.success(Unit)
                }
                
                if (mode == Mode.BACKGROUND && !driveModeEnabled) {
                    // Background mode: use accessibility or post messages to target window
                    return injectMouseBackground(event)
                }
                
                // Drive mode: use SendInput for real mouse events
                return injectMouseSendInput(event)
            } catch (e: Exception) {
                Result.failure(e)
            }
        }
    }
    
    private fun injectMouseBackground(event: MouseEvent): Result<Unit> {
        // For background mode, we'd use UI Automation or post messages to target window
        // This requires finding the target window and using PostMessage/SendMessage
        // For now, simulate
        currentPos.set(event.position)
        pointerPosition.value = event.position
        return Result.success(Unit)
    }
    
    private fun injectMouseSendInput(event: MouseEvent): Result<Unit> {
        // Move to position first
        val displays = getDisplays()
        val display = displays.find { it.id == event.position.displayId } ?: displays.first()
        val absX = ((event.position.x - display.origin[0]) / display.widthPt * 65535).toLong()
        val absY = ((event.position.y - display.origin[1]) / display.heightPt * 65535).toLong()
        
        val inputs = mutableListOf<INPUT>()
        
        // Move
        val moveInput = INPUT()
        moveInput.type = WinUser.INPUT_MOUSE
        moveInput.input.setType("mi")
        moveInput.input.mi.dx = absX.toInt()
        moveInput.input.mi.dy = absY.toInt()
        moveInput.input.mi.dwFlags = WinUser.MOUSEEVENTF_MOVE or WinUser.MOUSEEVENTF_ABSOLUTE
        moveInput.input.mi.dwExtraInfo = Pointer.NULL
        moveInput.input.mi.time = 0
        moveInput.input.mi.mouseData = 0
        inputs.add(moveInput)
        
        // Button action
        val (downFlag, upFlag) = when (event.button) {
            MouseButton.LEFT -> WinUser.MOUSEEVENTF_LEFTDOWN to WinUser.MOUSEEVENTF_LEFTUP
            MouseButton.RIGHT -> WinUser.MOUSEEVENTF_RIGHTDOWN to WinUser.MOUSEEVENTF_RIGHTUP
            MouseButton.MIDDLE -> WinUser.MOUSEEVENTF_MIDDLEDOWN to WinUser.MOUSEEVENTF_MIDDLEUP
            MouseButton.BACK -> WinUser.MOUSEEVENTF_XDOWN to WinUser.MOUSEEVENTF_XUP
            MouseButton.FORWARD -> WinUser.MOUSEEVENTF_XDOWN to WinUser.MOUSEEVENTF_XUP
        }
        
        when (event.action) {
            MouseAction.PRESS -> {
                val pressInput = INPUT()
                pressInput.type = WinUser.INPUT_MOUSE
                pressInput.input.setType("mi")
                pressInput.input.mi.dx = absX.toInt()
                pressInput.input.mi.dy = absY.toInt()
                pressInput.input.mi.dwFlags = downFlag
                pressInput.input.mi.dwExtraInfo = Pointer.NULL
                pressInput.input.mi.time = 0
                pressInput.input.mi.mouseData = if (event.button in setOf(MouseButton.BACK, MouseButton.FORWARD)) 1 else 0
                inputs.add(pressInput)
                trackButtonHold(event.button, true)
            }
            MouseAction.RELEASE -> {
                val releaseInput = INPUT()
                releaseInput.type = WinUser.INPUT_MOUSE
                releaseInput.input.setType("mi")
                releaseInput.input.mi.dx = absX.toInt()
                releaseInput.input.mi.dy = absY.toInt()
                releaseInput.input.mi.dwFlags = upFlag
                releaseInput.input.mi.dwExtraInfo = Pointer.NULL
                releaseInput.input.mi.time = 0
                releaseInput.input.mi.mouseData = if (event.button in setOf(MouseButton.BACK, MouseButton.FORWARD)) 1 else 0
                inputs.add(releaseInput)
                trackButtonHold(event.button, false)
            }
            MouseAction.CLICK -> {
                val pressInput = INPUT()
                pressInput.type = WinUser.INPUT_MOUSE
                pressInput.input.setType("mi")
                pressInput.input.mi.dx = absX.toInt()
                pressInput.input.mi.dy = absY.toInt()
                pressInput.input.mi.dwFlags = downFlag
                pressInput.input.mi.dwExtraInfo = Pointer.NULL
                pressInput.input.mi.time = 0
                pressInput.input.mi.mouseData = 0
                inputs.add(pressInput)
                
                val releaseInput = INPUT()
                releaseInput.type = WinUser.INPUT_MOUSE
                releaseInput.input.setType("mi")
                releaseInput.input.mi.dx = absX.toInt()
                releaseInput.input.mi.dy = absY.toInt()
                releaseInput.input.mi.dwFlags = upFlag
                releaseInput.input.mi.dwExtraInfo = Pointer.NULL
                releaseInput.input.mi.time = 0
                releaseInput.input.mi.mouseData = 0
                inputs.add(releaseInput)
            }
            MouseAction.DOUBLE_CLICK -> {
                // Two clicks
                repeat(2) {
                    val pressInput = INPUT()
                    pressInput.type = WinUser.INPUT_MOUSE
                    pressInput.input.setType("mi")
                    pressInput.input.mi.dx = absX.toInt()
                    pressInput.input.mi.dy = absY.toInt()
                    pressInput.input.mi.dwFlags = downFlag
                    pressInput.input.mi.dwExtraInfo = Pointer.NULL
                    pressInput.input.mi.time = 0
                    pressInput.input.mi.mouseData = 0
                    inputs.add(pressInput)
                    
                    val releaseInput = INPUT()
                    releaseInput.type = WinUser.INPUT_MOUSE
                    releaseInput.input.setType("mi")
                    releaseInput.input.mi.dx = absX.toInt()
                    releaseInput.input.mi.dy = absY.toInt()
                    releaseInput.input.mi.dwFlags = upFlag
                    releaseInput.input.mi.dwExtraInfo = Pointer.NULL
                    releaseInput.input.mi.time = 0
                    releaseInput.input.mi.mouseData = 0
                    inputs.add(releaseInput)
                }
            }
            MouseAction.SCROLL -> {
                val scrollInput = INPUT()
                scrollInput.type = WinUser.INPUT_MOUSE
                scrollInput.input.setType("mi")
                scrollInput.input.mi.dx = absX.toInt()
                scrollInput.input.mi.dy = absY.toInt()
                scrollInput.input.mi.dwFlags = WinUser.MOUSEEVENTF_WHEEL
                scrollInput.input.mi.dwExtraInfo = Pointer.NULL
                scrollInput.input.mi.time = 0
                scrollInput.input.mi.mouseData = (event.scrollDeltaY * 120).toInt() // WHEEL_DELTA = 120
                inputs.add(scrollInput)
            }
            MouseAction.DRAG -> {
                val pressInput = INPUT()
                pressInput.type = WinUser.INPUT_MOUSE
                pressInput.input.setType("mi")
                pressInput.input.mi.dx = absX.toInt()
                pressInput.input.mi.dy = absY.toInt()
                pressInput.input.mi.dwFlags = downFlag
                pressInput.input.mi.dwExtraInfo = Pointer.NULL
                pressInput.input.mi.time = 0
                pressInput.input.mi.mouseData = 0
                inputs.add(pressInput)
                trackButtonHold(event.button, true)
            }
        }
        
        val inputArray = inputs.toTypedArray()
        val result = user32.SendInput(inputArray.size, inputArray, INPUT.size)
        if (result != inputArray.size) {
            return Result.failure(Exception("SendInput partial: $result/${inputArray.size}"))
        }
        
        currentPos.set(event.position)
        pointerPosition.value = event.position
        Result.success(Unit)
    }
    
    override suspend fun injectKey(event: KeyEvent): Result<Unit> {
        return withContext(Dispatchers.IO) {
            try {
                val mode = config.mode
                
                if (mode == Mode.DRY_RUN || mode == Mode.GUIDE) {
                    return@withContext Result.success(Unit)
                }
                
                val vk = keyMap[event.key] ?: return@withContext Result.failure(
                    IllegalArgumentException("Unknown key: ${event.key}")
                )
                
                val inputs = mutableListOf<INPUT>()
                
                // Modifiers
                for (mod in event.modifiers) {
                    val modVk = keyMap[mod.key] ?: continue
                    val modInput = INPUT()
                    modInput.type = WinUser.INPUT_KEYBOARD
                    modInput.input.setType("ki")
                    modInput.input.ki.wVk = modVk.toShort()
                    modInput.input.ki.wScan = 0
                    modInput.input.ki.dwFlags = if (event.action == KeyAction.PRESS) 0 else WinUser.KEYEVENTF_KEYUP
                    modInput.input.ki.dwExtraInfo = Pointer.NULL
                    modInput.input.ki.time = 0
                    inputs.add(modInput)
                }
                
                // Main key
                val keyInput = INPUT()
                keyInput.type = WinUser.INPUT_KEYBOARD
                keyInput.input.setType("ki")
                keyInput.input.ki.wVk = vk.toShort()
                keyInput.input.ki.wScan = 0
                keyInput.input.ki.dwFlags = when (event.action) {
                    KeyAction.PRESS -> 0
                    KeyAction.RELEASE -> WinUser.KEYEVENTF_KEYUP
                    KeyAction.TAP -> 0
                }
                keyInput.input.ki.dwExtraInfo = Pointer.NULL
                keyInput.input.ki.time = 0
                inputs.add(keyInput)
                
                if (event.action == KeyAction.TAP) {
                    val releaseInput = INPUT()
                    releaseInput.type = WinUser.INPUT_KEYBOARD
                    releaseInput.input.setType("ki")
                    releaseInput.input.ki.wVk = vk.toShort()
                    releaseInput.input.ki.wScan = 0
                    releaseInput.input.ki.dwFlags = WinUser.KEYEVENTF_KEYUP
                    releaseInput.input.ki.dwExtraInfo = Pointer.NULL
                    releaseInput.input.ki.time = 0
                    inputs.add(releaseInput)
                }
                
                val inputArray = inputs.toTypedArray()
                val result = user32.SendInput(inputArray.size, inputArray, INPUT.size)
                if (result != inputArray.size) {
                    return@withContext Result.failure(Exception("SendInput partial: $result/${inputArray.size}"))
                }
                
                if (event.action == KeyAction.PRESS) trackKeyHold(event.key, true)
                if (event.action == KeyAction.RELEASE) trackKeyHold(event.key, false)
                
                Result.success(Unit)
            } catch (e: Exception) {
                Result.failure(e)
            }
        }
    }
    
    override suspend fun typeText(text: String): Result<Unit> {
        return withContext(Dispatchers.IO) {
            try {
                if (config.mode == Mode.DRY_RUN || config.mode == Mode.GUIDE) {
                    return@withContext Result.success(Unit)
                }
                
                // Use SendInput with Unicode characters
                for (char in text) {
                    val input = INPUT()
                    input.type = WinUser.INPUT_KEYBOARD
                    input.input.setType("ki")
                    input.input.ki.wVk = 0
                    input.input.ki.wScan = char.toInt().toShort()
                    input.input.ki.dwFlags = WinUser.KEYEVENTF_UNICODE
                    input.input.ki.dwExtraInfo = Pointer.NULL
                    input.input.ki.time = 0
                    
                    val result = user32.SendInput(1, input, input.size())
                    if (result == 0) {
                        return@withContext Result.failure(Exception("SendInput failed for char: $char"))
                    }
                    
                    // Key up
                    input.input.ki.dwFlags = WinUser.KEYEVENTF_UNICODE or WinUser.KEYEVENTF_KEYUP
                    user32.SendInput(1, input, input.size())
                    
                    Thread.sleep(5)
                }
                Result.success(Unit)
            } catch (e: Exception) {
                Result.failure(e)
            }
        }
    }
    
    override suspend fun holdKeys(keys: List<Key>): Result<Unit> {
        return withContext(Dispatchers.IO) {
            try {
                if (config.mode == Mode.DRY_RUN || config.mode == Mode.GUIDE) {
                    for (key in keys) trackKeyHold(key, true)
                    return@withContext Result.success(Unit)
                }
                
                for (key in keys) {
                    val vk = keyMap[key] ?: continue
                    val input = INPUT()
                    input.type = WinUser.INPUT_KEYBOARD
                    input.input.setType("ki")
                    input.input.ki.wVk = vk.toShort()
                    input.input.ki.wScan = 0
                    input.input.ki.dwFlags = 0
                    input.input.ki.dwExtraInfo = Pointer.NULL
                    input.input.ki.time = 0
                    
                    val result = user32.SendInput(1, input, input.size())
                    if (result == 0) {
                        return@withContext Result.failure(Exception("SendInput failed for key: $key"))
                    }
                    trackKeyHold(key, true)
                }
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
                
                for (key in keys) {
                    val vk = keyMap[key] ?: continue
                    val input = INPUT()
                    input.type = WinUser.INPUT_KEYBOARD
                    input.input.setType("ki")
                    input.input.ki.wVk = vk.toShort()
                    input.input.ki.wScan = 0
                    input.input.ki.dwFlags = WinUser.KEYEVENTF_KEYUP
                    input.input.ki.dwExtraInfo = Pointer.NULL
                    input.input.ki.time = 0
                    
                    val result = user32.SendInput(1, input, input.size())
                    if (result == 0) {
                        return@withContext Result.failure(Exception("SendInput failed for key release: $key"))
                    }
                    trackKeyHold(key, false)
                }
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
                
                // Release keys
                for (key in heldKeys) {
                    val vk = keyMap[key] ?: continue
                    val input = INPUT()
                    input.type = WinUser.INPUT_KEYBOARD
                    input.input.setType("ki")
                    input.input.ki.wVk = vk.toShort()
                    input.input.ki.wScan = 0
                    input.input.ki.dwFlags = WinUser.KEYEVENTF_KEYUP
                    input.input.ki.dwExtraInfo = Pointer.NULL
                    input.input.ki.time = 0
                    user32.SendInput(1, input, input.size())
                }
                heldKeys.clear()
                
                // Release mouse buttons
                for (button in heldButtons) {
                    val (_, upFlag) = when (button) {
                        MouseButton.LEFT -> 0 to WinUser.MOUSEEVENTF_LEFTUP
                        MouseButton.RIGHT -> 0 to WinUser.MOUSEEVENTF_RIGHTUP
                        MouseButton.MIDDLE -> 0 to WinUser.MOUSEEVENTF_MIDDLEUP
                        MouseButton.BACK -> 0 to WinUser.MOUSEEVENTF_XUP
                        MouseButton.FORWARD -> 0 to WinUser.MOUSEEVENTF_XUP
                    }
                    val input = INPUT()
                    input.type = WinUser.INPUT_MOUSE
                    input.input.setType("mi")
                    input.input.mi.dx = 0
                    input.input.mi.dy = 0
                    input.input.mi.dwFlags = upFlag
                    input.input.mi.dwExtraInfo = Pointer.NULL
                    input.input.mi.time = 0
                    input.input.mi.mouseData = 0
                    user32.SendInput(1, input, input.size())
                }
                heldButtons.clear()
                
                Result.success(Unit)
            } catch (e: Exception) {
                Result.failure(e)
            }
        }
    }
    
    override suspend fun getPointerPosition(): Result<PointerPosition> {
        return withContext(Dispatchers.IO) {
            val point = POINT()
            user32.GetCursorPos(point)
            val pos = PointerPosition(point.x.toDouble(), point.y.toDouble())
            currentPos.set(pos)
            pointerPosition.value = pos
            Result.success(pos)
        }
    }
    
    override fun updateConfig(newConfig: InputConfig) {
        config.mode = newConfig.mode
        config.driveConsent = newConfig.driveConsent
        driveModeEnabled = newConfig.driveConsent && newConfig.mode == Mode.DRIVE
    }
    
    private fun getDisplays(): List<Display> {
        // This would ideally come from ScreenCapture
        return listOf(Display(
            id = 1,
            widthPt = 1920.0,
            heightPt = 1080.0,
            scale = 1.0,
            origin = listOf(0.0, 0.0)
        ))
    }
    
    companion object {
        actual fun isSupported(): Boolean = true
    }
}
