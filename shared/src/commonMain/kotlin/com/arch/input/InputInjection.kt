package com.arch.input

import com.archai.skydive.protocol.Display
import com.archai.skydive.protocol.Mode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Input Injection Abstraction - Platform agnostic interface for mouse/keyboard input
 * Supports different modes: dry-run, background, drive, guide
 */

// ============================================================================
// DATA CLASSES
// ============================================================================

data class PointerPosition(
    val x: Double,
    val y: Double,
    val displayId: Int = 1
)

data class KeyEvent(
    val key: Key,
    val action: KeyAction,
    val modifiers: Set<ModifierKey> = emptySet()
)

enum class KeyAction { PRESS, RELEASE, TAP }

enum class Key {
    // Letters
    A, B, C, D, E, F, G, H, I, J, K, L, M,
    N, O, P, Q, R, S, T, U, V, W, X, Y, Z,
    // Numbers
    DIGIT_0, DIGIT_1, DIGIT_2, DIGIT_3, DIGIT_4,
    DIGIT_5, DIGIT_6, DIGIT_7, DIGIT_8, DIGIT_9,
    // Function keys
    F1, F2, F3, F4, F5, F6, F7, F8, F9, F10, F11, F12,
    // Modifiers
    CONTROL, SHIFT, ALT, META, COMMAND, SUPER, WINDOWS,
    // Navigation
    UP, DOWN, LEFT, RIGHT,
    HOME, END, PAGE_UP, PAGE_DOWN,
    INSERT, DELETE,
    // Special
    ENTER, TAB, ESCAPE, SPACE, BACKSPACE,
    CAPS_LOCK, NUM_LOCK, SCROLL_LOCK,
    PRINT_SCREEN, PAUSE,
    // Numpad
    NUMPAD_0, NUMPAD_1, NUMPAD_2, NUMPAD_3, NUMPAD_4,
    NUMPAD_5, NUMPAD_6, NUMPAD_7, NUMPAD_8, NUMPAD_9,
    NUMPAD_ADD, NUMPAD_SUBTRACT, NUMPAD_MULTIPLY, NUMPAD_DIVIDE,
    NUMPAD_DECIMAL, NUMPAD_ENTER,
    // Media
    MEDIA_PLAY_PAUSE, MEDIA_STOP, MEDIA_NEXT, MEDIA_PREVIOUS,
    VOLUME_UP, VOLUME_DOWN, VOLUME_MUTE,
    // OEM
    SEMICOLON, EQUALS, COMMA, MINUS, PERIOD, SLASH,
    BACKQUOTE, BRACKET_LEFT, BACKSLASH, BRACKET_RIGHT, QUOTE,
    // Unknown
    UNKNOWN
}

enum class ModifierKey {
    CONTROL, SHIFT, ALT, META, COMMAND, SUPER, WINDOWS
}

data class MouseEvent(
    val position: PointerPosition,
    val action: MouseAction,
    val button: MouseButton = MouseButton.LEFT,
    val clickCount: Int = 1,
    val scrollDeltaX: Double = 0.0,
    val scrollDeltaY: Double = 0.0
)

enum class MouseAction {
    MOVE, PRESS, RELEASE, CLICK, DOUBLE_CLICK, DRAG, SCROLL
}

enum class MouseButton {
    LEFT, RIGHT, MIDDLE, BACK, FORWARD
}

data class InputConfig(
    val mode: Mode = Mode.DRY_RUN,
    val driveConsent: Boolean = false,
    val naturalScrolling: Boolean = false,
    val mouseAcceleration: Double = 1.0,
    val keyRepeatDelay: Int = 500,
    val keyRepeatRate: Int = 30
)

// ============================================================================
// INPUT INJECTION INTERFACE
// ============================================================================

interface InputInjection {
    /** Current injection state */
    val state: StateFlow<InjectionState>
    
    /** Current configuration */
    val config: InputConfig
    
    /** Current pointer position */
    val pointerPosition: StateFlow<PointerPosition>
    
    /** Initialize the input system */
    suspend fun initialize(): Result<Unit>
    
    /** Shutdown the input system */
    suspend fun shutdown(): Result<Unit>
    
    /** Move pointer to position */
    suspend fun movePointer(position: PointerPosition): Result<Unit>
    
    /** Inject mouse event */
    suspend fun injectMouse(event: MouseEvent): Result<Unit>
    
    /** Inject key event */
    suspend fun injectKey(event: KeyEvent): Result<Unit>
    
    /** Type text string */
    suspend fun typeText(text: String): Result<Unit>
    
    /** Press and hold key(s) */
    suspend fun holdKeys(keys: List<Key>): Result<Unit>
    
    /** Release held keys */
    suspend fun releaseKeys(keys: List<Key>): Result<Unit>
    
    /** Release all held keys and mouse buttons */
    suspend fun releaseAll(): Result<Unit>
    
    /** Get current pointer position */
    suspend fun getPointerPosition(): Result<PointerPosition>
    
    /** Update configuration */
    fun updateConfig(config: InputConfig)
    
    /** Check if input injection is supported on this platform */
    companion object {
        fun isSupported(): Boolean
    }
}

enum class InjectionState {
    UNINITIALIZED, INITIALIZING, READY, INJECTING, ERROR, DENIED
}

// ============================================================================
// FACTORY
// ============================================================================

object InputInjectionFactory {
    @Suppress("UNUSED_PARAMETER")
    fun create(config: InputConfig = InputConfig()): InputInjection {
        return when (Platform.current) {
            Platform.Type.WINDOWS -> WindowsInputInjection(config)
            Platform.Type.MACOS -> MacosInputInjection(config)
            Platform.Type.LINUX -> LinuxInputInjection(config)
            Platform.Type.JVM -> JvmInputInjection(config)
            else -> UnsupportedInputInjection(config)
        }
    }
}

// ============================================================================
// BASE IMPLEMENTATION
// ============================================================================

abstract class BaseInputInjection(override val config: InputConfig) : InputInjection {
    override val state = MutableStateFlow(InjectionState.UNINITIALIZED)
    override val pointerPosition = MutableStateFlow(PointerPosition(0.0, 0.0))
    private val heldKeys = mutableSetOf<Key>()
    private val heldButtons = mutableSetOf<MouseButton>()
    
    override fun updateConfig(newConfig: InputConfig) {
        // Subclasses handle config updates
    }
    
    protected fun trackKeyHold(key: Key, isPress: Boolean) {
        if (isPress) heldKeys.add(key) else heldKeys.remove(key)
    }
    
    protected fun trackButtonHold(button: MouseButton, isPress: Boolean) {
        if (isPress) heldButtons.add(button) else heldButtons.remove(button)
    }
    
    protected fun getHeldKeys(): Set<Key> = heldKeys
    protected fun getHeldButtons(): Set<MouseButton> = heldButtons
}

// ============================================================================
// JVM FALLBACK (Robot-based)
// ============================================================================

actual class JvmInputInjection(actualConfig: InputConfig) : BaseInputInjection(actualConfig) {
    private val robot = java.awt.Robot()
    private var currentPos = PointerPosition(0.0, 0.0)
    
    override suspend fun initialize(): Result<Unit> {
        state.value = InjectionState.INITIALIZING
        try {
            // Get initial pointer position
            val pointerInfo = java.awt.MouseInfo.getPointerInfo()
            if (pointerInfo != null) {
                val loc = pointerInfo.location
                currentPos = PointerPosition(loc.x.toDouble(), loc.y.toDouble())
                pointerPosition.value = currentPos
            }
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
                if (config.mode == Mode.DRY_RUN || config.mode == Mode.GUIDE) {
                    // In dry-run/guide, just update position without moving
                    currentPos = position
                    pointerPosition.value = currentPos
                    return@withContext Result.success(Unit)
                }
                
                robot.mouseMove(position.x.toInt(), position.y.toInt())
                currentPos = position
                pointerPosition.value = currentPos
                Result.success(Unit)
            } catch (e: Exception) {
                Result.failure(e)
            }
        }
    }
    
    override suspend fun injectMouse(event: MouseEvent): Result<Unit> {
        return withContext(Dispatchers.IO) {
            try {
                if (config.mode == Mode.DRY_RUN || config.mode == Mode.GUIDE) {
                    // Simulate only
                    currentPos = event.position
                    pointerPosition.value = currentPos
                    return@withContext Result.success(Unit)
                }
                
                // Move to position first
                robot.mouseMove(event.position.x.toInt(), event.position.y.toInt())
                currentPos = event.position
                
                when (event.action) {
                    MouseAction.PRESS -> {
                        val mask = getButtonMask(event.button)
                        robot.mousePress(mask)
                        trackButtonHold(event.button, true)
                    }
                    MouseAction.RELEASE -> {
                        val mask = getButtonMask(event.button)
                        robot.mouseRelease(mask)
                        trackButtonHold(event.button, false)
                    }
                    MouseAction.CLICK -> {
                        val mask = getButtonMask(event.button)
                        robot.mousePress(mask)
                        robot.mouseRelease(mask)
                    }
                    MouseAction.DOUBLE_CLICK -> {
                        val mask = getButtonMask(event.button)
                        robot.mousePress(mask)
                        robot.mouseRelease(mask)
                        Thread.sleep(50)
                        robot.mousePress(mask)
                        robot.mouseRelease(mask)
                    }
                    MouseAction.SCROLL -> {
                        robot.mouseWheel(event.scrollDeltaY.toInt())
                    }
                    MouseAction.DRAG -> {
                        val mask = getButtonMask(event.button)
                        robot.mousePress(mask)
                        trackButtonHold(event.button, true)
                        // Drag movement would be handled by subsequent MOVE events
                    }
                }
                
                pointerPosition.value = currentPos
                Result.success(Unit)
            } catch (e: Exception) {
                Result.failure(e)
            }
        }
    }
    
    override suspend fun injectKey(event: KeyEvent): Result<Unit> {
        return withContext(Dispatchers.IO) {
            try {
                if (config.mode == Mode.DRY_RUN || config.mode == Mode.GUIDE) {
                    return@withContext Result.success(Unit)
                }
                
                val keyCode = keyToKeyCode(event.key)
                if (keyCode == -1) return@withContext Result.failure(
                    IllegalArgumentException("Unknown key: ${event.key}")
                )
                
                // Handle modifiers
                for (mod in event.modifiers) {
                    val modCode = modifierToKeyCode(mod)
                    if (modCode != -1) {
                        if (event.action == KeyAction.PRESS) {
                            robot.keyPress(modCode)
                        } else if (event.action == KeyAction.RELEASE) {
                            robot.keyRelease(modCode)
                        }
                    }
                }
                
                when (event.action) {
                    KeyAction.PRESS -> {
                        robot.keyPress(keyCode)
                        trackKeyHold(event.key, true)
                    }
                    KeyAction.RELEASE -> {
                        robot.keyRelease(keyCode)
                        trackKeyHold(event.key, false)
                    }
                    KeyAction.TAP -> {
                        robot.keyPress(keyCode)
                        robot.keyRelease(keyCode)
                    }
                }
                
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
                
                for (char in text) {
                    val keyCode = charToKeyCode(char)
                    if (keyCode != -1) {
                        robot.keyPress(keyCode)
                        robot.keyRelease(keyCode)
                        Thread.sleep(10) // Small delay between keystrokes
                    }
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
                    val keyCode = keyToKeyCode(key)
                    if (keyCode != -1) {
                        robot.keyPress(keyCode)
                        trackKeyHold(key, true)
                    }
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
                    val keyCode = keyToKeyCode(key)
                    if (keyCode != -1) {
                        robot.keyRelease(keyCode)
                        trackKeyHold(key, false)
                    }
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
                
                // Release all keys
                for (key in heldKeys) {
                    val keyCode = keyToKeyCode(key)
                    if (keyCode != -1) robot.keyRelease(keyCode)
                }
                heldKeys.clear()
                
                // Release all mouse buttons
                for (button in heldButtons) {
                    val mask = getButtonMask(button)
                    robot.mouseRelease(mask)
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
            val pointerInfo = java.awt.MouseInfo.getPointerInfo()
            if (pointerInfo != null) {
                val loc = pointerInfo.location
                currentPos = PointerPosition(loc.x.toDouble(), loc.y.toDouble())
                pointerPosition.value = currentPos
            }
            Result.success(currentPos)
        }
    }
    
    private fun getButtonMask(button: MouseButton): Int {
        return when (button) {
            MouseButton.LEFT -> java.awt.event.InputEvent.BUTTON1_DOWN_MASK
            MouseButton.RIGHT -> java.awt.event.InputEvent.BUTTON3_DOWN_MASK
            MouseButton.MIDDLE -> java.awt.event.InputEvent.BUTTON2_DOWN_MASK
            else -> java.awt.event.InputEvent.BUTTON1_DOWN_MASK
        }
    }
    
    private fun keyToKeyCode(key: Key): Int {
        return when (key) {
            Key.A -> java.awt.event.KeyEvent.VK_A
            Key.B -> java.awt.event.KeyEvent.VK_B
            Key.C -> java.awt.event.KeyEvent.VK_C
            Key.D -> java.awt.event.KeyEvent.VK_D
            Key.E -> java.awt.event.KeyEvent.VK_E
            Key.F -> java.awt.event.KeyEvent.VK_F
            Key.G -> java.awt.event.KeyEvent.VK_G
            Key.H -> java.awt.event.KeyEvent.VK_H
            Key.I -> java.awt.event.KeyEvent.VK_I
            Key.J -> java.awt.event.KeyEvent.VK_J
            Key.K -> java.awt.event.KeyEvent.VK_K
            Key.L -> java.awt.event.KeyEvent.VK_L
            Key.M -> java.awt.event.KeyEvent.VK_M
            Key.N -> java.awt.event.KeyEvent.VK_N
            Key.O -> java.awt.event.KeyEvent.VK_O
            Key.P -> java.awt.event.KeyEvent.VK_P
            Key.Q -> java.awt.event.KeyEvent.VK_Q
            Key.R -> java.awt.event.KeyEvent.VK_R
            Key.S -> java.awt.event.KeyEvent.VK_S
            Key.T -> java.awt.event.KeyEvent.VK_T
            Key.U -> java.awt.event.KeyEvent.VK_U
            Key.V -> java.awt.event.KeyEvent.VK_V
            Key.W -> java.awt.event.KeyEvent.VK_W
            Key.X -> java.awt.event.KeyEvent.VK_X
            Key.Y -> java.awt.event.KeyEvent.VK_Y
            Key.Z -> java.awt.event.KeyEvent.VK_Z
            Key.DIGIT_0 -> java.awt.event.KeyEvent.VK_0
            Key.DIGIT_1 -> java.awt.event.KeyEvent.VK_1
            Key.DIGIT_2 -> java.awt.event.KeyEvent.VK_2
            Key.DIGIT_3 -> java.awt.event.KeyEvent.VK_3
            Key.DIGIT_4 -> java.awt.event.KeyEvent.VK_4
            Key.DIGIT_5 -> java.awt.event.KeyEvent.VK_5
            Key.DIGIT_6 -> java.awt.event.KeyEvent.VK_6
            Key.DIGIT_7 -> java.awt.event.KeyEvent.VK_7
            Key.DIGIT_8 -> java.awt.event.KeyEvent.VK_8
            Key.DIGIT_9 -> java.awt.event.KeyEvent.VK_9
            Key.F1 -> java.awt.event.KeyEvent.VK_F1
            Key.F2 -> java.awt.event.KeyEvent.VK_F2
            Key.F3 -> java.awt.event.KeyEvent.VK_F3
            Key.F4 -> java.awt.event.KeyEvent.VK_F4
            Key.F5 -> java.awt.event.KeyEvent.VK_F5
            Key.F6 -> java.awt.event.KeyEvent.VK_F6
            Key.F7 -> java.awt.event.KeyEvent.VK_F7
            Key.F8 -> java.awt.event.KeyEvent.VK_F8
            Key.F9 -> java.awt.event.KeyEvent.VK_F9
            Key.F10 -> java.awt.event.KeyEvent.VK_F10
            Key.F11 -> java.awt.event.KeyEvent.VK_F11
            Key.F12 -> java.awt.event.KeyEvent.VK_F12
            Key.CONTROL -> java.awt.event.KeyEvent.VK_CONTROL
            Key.SHIFT -> java.awt.event.KeyEvent.VK_SHIFT
            Key.ALT -> java.awt.event.KeyEvent.VK_ALT
            Key.META, Key.COMMAND, Key.SUPER, Key.WINDOWS -> java.awt.event.KeyEvent.VK_META
            Key.UP -> java.awt.event.KeyEvent.VK_UP
            Key.DOWN -> java.awt.event.KeyEvent.VK_DOWN
            Key.LEFT -> java.awt.event.KeyEvent.VK_LEFT
            Key.RIGHT -> java.awt.event.KeyEvent.VK_RIGHT
            Key.HOME -> java.awt.event.KeyEvent.VK_HOME
            Key.END -> java.awt.event.KeyEvent.VK_END
            Key.PAGE_UP -> java.awt.event.KeyEvent.VK_PAGE_UP
            Key.PAGE_DOWN -> java.awt.event.KeyEvent.VK_PAGE_DOWN
            Key.INSERT -> java.awt.event.KeyEvent.VK_INSERT
            Key.DELETE -> java.awt.event.KeyEvent.VK_DELETE
            Key.ENTER -> java.awt.event.KeyEvent.VK_ENTER
            Key.TAB -> java.awt.event.KeyEvent.VK_TAB
            Key.ESCAPE -> java.awt.event.KeyEvent.VK_ESCAPE
            Key.SPACE -> java.awt.event.KeyEvent.VK_SPACE
            Key.BACKSPACE -> java.awt.event.KeyEvent.VK_BACK_SPACE
            Key.CAPS_LOCK -> java.awt.event.KeyEvent.VK_CAPS_LOCK
            Key.NUM_LOCK -> java.awt.event.KeyEvent.VK_NUM_LOCK
            Key.SCROLL_LOCK -> java.awt.event.KeyEvent.VK_SCROLL_LOCK
            Key.PRINT_SCREEN -> java.awt.event.KeyEvent.VK_PRINTSCREEN
            Key.PAUSE -> java.awt.event.KeyEvent.VK_PAUSE
            Key.NUMPAD_0 -> java.awt.event.KeyEvent.VK_NUMPAD0
            Key.NUMPAD_1 -> java.awt.event.KeyEvent.VK_NUMPAD1
            Key.NUMPAD_2 -> java.awt.event.KeyEvent.VK_NUMPAD2
            Key.NUMPAD_3 -> java.awt.event.KeyEvent.VK_NUMPAD3
            Key.NUMPAD_4 -> java.awt.event.KeyEvent.VK_NUMPAD4
            Key.NUMPAD_5 -> java.awt.event.KeyEvent.VK_NUMPAD5
            Key.NUMPAD_6 -> java.awt.event.KeyEvent.VK_NUMPAD6
            Key.NUMPAD_7 -> java.awt.event.KeyEvent.VK_NUMPAD7
            Key.NUMPAD_8 -> java.awt.event.KeyEvent.VK_NUMPAD8
            Key.NUMPAD_9 -> java.awt.event.KeyEvent.VK_NUMPAD9
            Key.NUMPAD_ADD -> java.awt.event.KeyEvent.VK_ADD
            Key.NUMPAD_SUBTRACT -> java.awt.event.KeyEvent.VK_SUBTRACT
            Key.NUMPAD_MULTIPLY -> java.awt.event.KeyEvent.VK_MULTIPLY
            Key.NUMPAD_DIVIDE -> java.awt.event.KeyEvent.VK_DIVIDE
            Key.NUMPAD_DECIMAL -> java.awt.event.KeyEvent.VK_DECIMAL
            Key.NUMPAD_ENTER -> java.awt.event.KeyEvent.VK_ENTER
            Key.SEMICOLON -> java.awt.event.KeyEvent.VK_SEMICOLON
            Key.EQUALS -> java.awt.event.KeyEvent.VK_EQUALS
            Key.COMMA -> java.awt.event.KeyEvent.VK_COMMA
            Key.MINUS -> java.awt.event.KeyEvent.VK_MINUS
            Key.PERIOD -> java.awt.event.KeyEvent.VK_PERIOD
            Key.SLASH -> java.awt.event.KeyEvent.VK_SLASH
            Key.BACKQUOTE -> java.awt.event.KeyEvent.VK_BACK_QUOTE
            Key.BRACKET_LEFT -> java.awt.event.KeyEvent.VK_OPEN_BRACKET
            Key.BACKSLASH -> java.awt.event.KeyEvent.VK_BACK_SLASH
            Key.BRACKET_RIGHT -> java.awt.event.KeyEvent.VK_CLOSE_BRACKET
            Key.QUOTE -> java.awt.event.KeyEvent.VK_QUOTE
            else -> -1
        }
    }
    
    private fun modifierToKeyCode(mod: ModifierKey): Int {
        return when (mod) {
            ModifierKey.CONTROL -> java.awt.event.KeyEvent.VK_CONTROL
            ModifierKey.SHIFT -> java.awt.event.KeyEvent.VK_SHIFT
            ModifierKey.ALT -> java.awt.event.KeyEvent.VK_ALT
            ModifierKey.META, ModifierKey.COMMAND, ModifierKey.SUPER, ModifierKey.WINDOWS -> java.awt.event.KeyEvent.VK_META
        }
    }
    
    private fun charToKeyCode(char: Char): Int {
        return when (char) {
            'a'..'z', 'A'..'Z' -> keyToKeyCode(Key.valueOf(char.uppercaseChar()))
            '0'..'9' -> keyToKeyCode(Key.valueOf("DIGIT_$char"))
            ' ' -> java.awt.event.KeyEvent.VK_SPACE
            '\n', '\r' -> java.awt.event.KeyEvent.VK_ENTER
            '\t' -> java.awt.event.KeyEvent.VK_TAB
            '.' -> java.awt.event.KeyEvent.VK_PERIOD
            ',' -> java.awt.event.KeyEvent.VK_COMMA
            '-' -> java.awt.event.KeyEvent.VK_MINUS
            '=' -> java.awt.event.KeyEvent.VK_EQUALS
            ';' -> java.awt.event.KeyEvent.VK_SEMICOLON
            '\'' -> java.awt.event.KeyEvent.VK_QUOTE
            '`' -> java.awt.event.KeyEvent.VK_BACK_QUOTE
            '[' -> java.awt.event.KeyEvent.VK_OPEN_BRACKET
            ']' -> java.awt.event.KeyEvent.VK_CLOSE_BRACKET
            '\\' -> java.awt.event.KeyEvent.VK_BACK_SLASH
            '/' -> java.awt.event.KeyEvent.VK_SLASH
            else -> -1
        }
    }
    
    companion object {
        actual fun isSupported(): Boolean = true
    }
}

// ============================================================================
// PLATFORM DECLARATIONS (expect classes)
// ============================================================================

// Windows
expect class WindowsInputInjection(config: InputConfig) : BaseInputInjection(config) {
    override suspend fun initialize(): Result<Unit>
    override suspend fun shutdown(): Result<Unit>
    override suspend fun movePointer(position: PointerPosition): Result<Unit>
    override suspend fun injectMouse(event: MouseEvent): Result<Unit>
    override suspend fun injectKey(event: KeyEvent): Result<Unit>
    override suspend fun typeText(text: String): Result<Unit>
    override suspend fun holdKeys(keys: List<Key>): Result<Unit>
    override suspend fun releaseKeys(keys: List<Key>): Result<Unit>
    override suspend fun releaseAll(): Result<Unit>
    override suspend fun getPointerPosition(): Result<PointerPosition>
    override fun updateConfig(config: InputConfig)
    companion object {
        fun isSupported(): Boolean
    }
}

// macOS
expect class MacosInputInjection(config: InputConfig) : BaseInputInjection(config) {
    override suspend fun initialize(): Result<Unit>
    override suspend fun shutdown(): Result<Unit>
    override suspend fun movePointer(position: PointerPosition): Result<Unit>
    override suspend fun injectMouse(event: MouseEvent): Result<Unit>
    override suspend fun injectKey(event: KeyEvent): Result<Unit>
    override suspend fun typeText(text: String): Result<Unit>
    override suspend fun holdKeys(keys: List<Key>): Result<Unit>
    override suspend fun releaseKeys(keys: List<Key>): Result<Unit>
    override suspend fun releaseAll(): Result<Unit>
    override suspend fun getPointerPosition(): Result<PointerPosition>
    override fun updateConfig(config: InputConfig)
    companion object {
        fun isSupported(): Boolean
    }
}

// Linux
expect class LinuxInputInjection(config: InputConfig) : BaseInputInjection(config) {
    override suspend fun initialize(): Result<Unit>
    override suspend fun shutdown(): Result<Unit>
    override suspend fun movePointer(position: PointerPosition): Result<Unit>
    override suspend fun injectMouse(event: MouseEvent): Result<Unit>
    override suspend fun injectKey(event: KeyEvent): Result<Unit>
    override suspend fun typeText(text: String): Result<Unit>
    override suspend fun holdKeys(keys: List<Key>): Result<Unit>
    override suspend fun releaseKeys(keys: List<Key>): Result<Unit>
    override suspend fun releaseAll(): Result<Unit>
    override suspend fun getPointerPosition(): Result<PointerPosition>
    override fun updateConfig(config: InputConfig)
    companion object {
        fun isSupported(): Boolean
    }
}

// Unsupported fallback
class UnsupportedInputInjection(config: InputConfig) : BaseInputInjection(config) {
    override suspend fun initialize(): Result<Unit> = Result.failure(
        UnsupportedOperationException("Input injection not supported on this platform")
    )
    override suspend fun shutdown(): Result<Unit> = Result.success(Unit)
    override suspend fun movePointer(position: PointerPosition): Result<Unit> = Result.failure(
        UnsupportedOperationException("Input injection not supported on this platform")
    )
    override suspend fun injectMouse(event: MouseEvent): Result<Unit> = Result.failure(
        UnsupportedOperationException("Input injection not supported on this platform")
    )
    override suspend fun injectKey(event: KeyEvent): Result<Unit> = Result.failure(
        UnsupportedOperationException("Input injection not supported on this platform")
    )
    override suspend fun typeText(text: String): Result<Unit> = Result.failure(
        UnsupportedOperationException("Input injection not supported on this platform")
    )
    override suspend fun holdKeys(keys: List<Key>): Result<Unit> = Result.failure(
        UnsupportedOperationException("Input injection not supported on this platform")
    )
    override suspend fun releaseKeys(keys: List<Key>): Result<Unit> = Result.failure(
        UnsupportedOperationException("Input injection not supported on this platform")
    )
    override suspend fun releaseAll(): Result<Unit> = Result.success(Unit)
    override suspend fun getPointerPosition(): Result<PointerPosition> = Result.failure(
        UnsupportedOperationException("Input injection not supported on this platform")
    )
    override fun updateConfig(config: InputConfig) {}
    companion object {
        fun isSupported(): Boolean = false
    }
}
