package com.arch.platform

import com.archai.skydive.input.*
import kotlinx.coroutines.*
import platform.CoreGraphics.*
import platform.Foundation.*
import platform.AppKit.*
import platform.objc.*

/**
 * macOS Input Injection using CGEvent (Quartz Event Services)
 * Supports all modes: dry-run, background, drive, guide
 * Requires Accessibility permission for drive mode
 */
actual class MacosInputInjection(actualConfig: InputConfig) : BaseInputInjection(actualConfig) {
    
    private val currentPos = AtomicReference<PointerPosition>(PointerPosition(0.0, 0.0))
    private var driveModeEnabled = false
    private var accessibilityEnabled = false
    
    // macOS virtual key codes
    private val keyMap = mapOf(
        Key.A to 0x00, Key.B to 0x0B, Key.C to 0x08, Key.D to 0x02, Key.E to 0x0E,
        Key.F to 0x03, Key.G to 0x05, Key.H to 0x04, Key.I to 0x22, Key.J to 0x26,
        Key.K to 0x28, Key.L to 0x25, Key.M to 0x2E, Key.N to 0x2D, Key.O to 0x1F,
        Key.P to 0x23, Key.Q to 0x0C, Key.R to 0x0F, Key.S to 0x01, Key.T to 0x11,
        Key.U to 0x20, Key.V to 0x09, Key.W to 0x0D, Key.X to 0x07, Key.Y to 0x10,
        Key.Z to 0x06,
        Key.DIGIT_0 to 0x1D, Key.DIGIT_1 to 0x12, Key.DIGIT_2 to 0x13, Key.DIGIT_3 to 0x14,
        Key.DIGIT_4 to 0x15, Key.DIGIT_5 to 0x17, Key.DIGIT_6 to 0x16, Key.DIGIT_7 to 0x1A,
        Key.DIGIT_8 to 0x1C, Key.DIGIT_9 to 0x19,
        Key.F1 to 0x7A, Key.F2 to 0x78, Key.F3 to 0x63, Key.F4 to 0x76, Key.F5 to 0x60,
        Key.F6 to 0x61, Key.F7 to 0x62, Key.F8 to 0x64, Key.F9 to 0x65, Key.F10 to 0x6D,
        Key.F11 to 0x67, Key.F12 to 0x6F,
        Key.CONTROL to 0x3B, Key.SHIFT to 0x38, Key.ALT to 0x3A,
        Key.META to 0x37, Key.COMMAND to 0x37, Key.SUPER to 0x37, Key.WINDOWS to 0x37,
        Key.UP to 0x7E, Key.DOWN to 0x7D, Key.LEFT to 0x7B, Key.RIGHT to 0x7C,
        Key.HOME to 0x73, Key.END to 0x77, Key.PAGE_UP to 0x74, Key.PAGE_DOWN to 0x79,
        Key.INSERT to 0x72, Key.DELETE to 0x75,
        Key.ENTER to 0x24, Key.TAB to 0x30, Key.ESCAPE to 0x35, Key.SPACE to 0x31,
        Key.BACKSPACE to 0x33, Key.CAPS_LOCK to 0x39, Key.NUM_LOCK to 0x47,
        Key.PRINT_SCREEN to 0x4F, Key.PAUSE to 0x1B,
        Key.SEMICOLON to 0x29, Key.EQUALS to 0x18, Key.COMMA to 0x2B,
        Key.MINUS to 0x1B, Key.PERIOD to 0x2F, Key.SLASH to 0x2C,
        Key.BACKQUOTE to 0x32, Key.BRACKET_LEFT to 0x21, Key.BACKSLASH to 0x2A,
        Key.BRACKET_RIGHT to 0x1E, Key.QUOTE to 0x27
    )
    
    override suspend fun initialize(): Result<Unit> {
        state.value = InjectionState.INITIALIZING
        
        return try {
            // Check Accessibility permission
            accessibilityEnabled = checkAccessibilityPermission()
            if (!accessibilityEnabled) {
                println("Warning: Accessibility permission not granted. Drive mode will not work.")
            }
            
            // Get initial cursor position
            val event = CGEventCreate(null)
            val location = CGEventGetLocation(event)
            CFRelease(event)
            currentPos.set(PointerPosition(location.x, location.y))
            pointerPosition.value = currentPos.get()
            
            state.value = InjectionState.READY
            Result.success(Unit)
        } catch (e: Exception) {
            state.value = InjectionState.ERROR
            Result.failure(e)
        }
    }
    
    private fun checkAccessibilityPermission(): Boolean {
        // Check via AXIsProcessTrusted
        val trusted = AXIsProcessTrusted()
        return trusted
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
                    currentPos.set(position)
                    pointerPosition.value = position
                    return@withContext Result.success(Unit)
                }
                
                if (mode == Mode.BACKGROUND && !driveModeEnabled) {
                    currentPos.set(position)
                    pointerPosition.value = position
                    return@withContext Result.success(Unit)
                }
                
                if (!accessibilityEnabled) {
                    return@withContext Result.failure(SecurityException(
                        "Accessibility permission required for pointer movement"
                    ))
                }
                
                // Create mouse move event
                val event = CGEventCreateMouseEvent(
                    null,
                    kCGEventMouseMoved,
                    CGPointMake(position.x, position.y),
                    kCGMouseButtonLeft
                )
                CGEventPost(kCGHIDEventTap, event)
                CFRelease(event)
                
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
                    currentPos.set(event.position)
                    pointerPosition.value = event.position
                    return@withContext Result.success(Unit)
                }
                
                if (mode == Mode.BACKGROUND && !driveModeEnabled) {
                    // Background mode: use AXUIElement for accessibility injection
                    return injectMouseAccessibility(event)
                }
                
                if (!accessibilityEnabled) {
                    return@withContext Result.failure(SecurityException(
                        "Accessibility permission required for mouse injection"
                    ))
                }
                
                return injectMouseCGEvent(event)
            } catch (e: Exception) {
                Result.failure(e)
            }
        }
    }
    
    private fun injectMouseAccessibility(event: MouseEvent): Result<Unit> {
        // Use AXUIElement to perform actions on target application
        // This requires finding the target element and using AXUIElementPerformAction
        currentPos.set(event.position)
        pointerPosition.value = event.position
        return Result.success(Unit)
    }
    
    private fun injectMouseCGEvent(event: MouseEvent): Result<Unit> {
        val position = event.position
        val button = when (event.button) {
            MouseButton.LEFT -> kCGMouseButtonLeft
            MouseButton.RIGHT -> kCGMouseButtonRight
            MouseButton.MIDDLE -> kCGMouseButtonCenter
            else -> kCGMouseButtonLeft
        }
        
        val cgPoint = CGPointMake(position.x, position.y)
        
        when (event.action) {
            MouseAction.MOVE -> {
                val moveEvent = CGEventCreateMouseEvent(null, kCGEventMouseMoved, cgPoint, button)
                CGEventPost(kCGHIDEventTap, moveEvent)
                CFRelease(moveEvent)
            }
            MouseAction.PRESS -> {
                val downType = when (button) {
                    kCGMouseButtonLeft -> kCGEventLeftMouseDown
                    kCGMouseButtonRight -> kCGEventRightMouseDown
                    kCGMouseButtonCenter -> kCGEventOtherMouseDown
                    else -> kCGEventLeftMouseDown
                }
                val downEvent = CGEventCreateMouseEvent(null, downType, cgPoint, button)
                CGEventPost(kCGHIDEventTap, downEvent)
                CFRelease(downEvent)
                trackButtonHold(event.button, true)
            }
            MouseAction.RELEASE -> {
                val upType = when (button) {
                    kCGMouseButtonLeft -> kCGEventLeftMouseUp
                    kCGMouseButtonRight -> kCGEventRightMouseUp
                    kCGMouseButtonCenter -> kCGEventOtherMouseUp
                    else -> kCGEventLeftMouseUp
                }
                val upEvent = CGEventCreateMouseEvent(null, upType, cgPoint, button)
                CGEventPost(kCGHIDEventTap, upEvent)
                CFRelease(upEvent)
                trackButtonHold(event.button, false)
            }
            MouseAction.CLICK -> {
                val downType = when (button) {
                    kCGMouseButtonLeft -> kCGEventLeftMouseDown
                    kCGMouseButtonRight -> kCGEventRightMouseDown
                    kCGMouseButtonCenter -> kCGEventOtherMouseDown
                    else -> kCGEventLeftMouseDown
                }
                val upType = when (button) {
                    kCGMouseButtonLeft -> kCGEventLeftMouseUp
                    kCGMouseButtonRight -> kCGEventRightMouseUp
                    kCGMouseButtonCenter -> kCGEventOtherMouseUp
                    else -> kCGEventLeftMouseUp
                }
                
                val downEvent = CGEventCreateMouseEvent(null, downType, cgPoint, button)
                CGEventPost(kCGHIDEventTap, downEvent)
                CFRelease(downEvent)
                
                val upEvent = CGEventCreateMouseEvent(null, upType, cgPoint, button)
                CGEventPost(kCGHIDEventTap, upEvent)
                CFRelease(upEvent)
            }
            MouseAction.DOUBLE_CLICK -> {
                val downType = when (button) {
                    kCGMouseButtonLeft -> kCGEventLeftMouseDown
                    kCGMouseButtonRight -> kCGEventRightMouseDown
                    kCGMouseButtonCenter -> kCGEventOtherMouseDown
                    else -> kCGEventLeftMouseDown
                }
                val upType = when (button) {
                    kCGMouseButtonLeft -> kCGEventLeftMouseUp
                    kCGMouseButtonRight -> kCGEventRightMouseUp
                    kCGMouseButtonCenter -> kCGEventOtherMouseUp
                    else -> kCGEventLeftMouseUp
                }
                
                repeat(2) {
                    val downEvent = CGEventCreateMouseEvent(null, downType, cgPoint, button)
                    CGEventSetIntegerValueField(downEvent, kCGMouseEventClickState, 2)
                    CGEventPost(kCGHIDEventTap, downEvent)
                    CFRelease(downEvent)
                    
                    val upEvent = CGEventCreateMouseEvent(null, upType, cgPoint, button)
                    CGEventSetIntegerValueField(upEvent, kCGMouseEventClickState, 2)
                    CGEventPost(kCGHIDEventTap, upEvent)
                    CFRelease(upEvent)
                }
            }
            MouseAction.SCROLL -> {
                val scrollEvent = CGEventCreateScrollWheelEvent(
                    null,
                    kCGScrollEventUnitPixel,
                    2,
                    event.scrollDeltaY.toInt(),
                    event.scrollDeltaX.toInt()
                )
                CGEventPost(kCGHIDEventTap, scrollEvent)
                CFRelease(scrollEvent)
            }
            MouseAction.DRAG -> {
                val downType = when (button) {
                    kCGMouseButtonLeft -> kCGEventLeftMouseDown
                    kCGMouseButtonRight -> kCGEventRightMouseDown
                    kCGMouseButtonCenter -> kCGEventOtherMouseDown
                    else -> kCGEventLeftMouseDown
                }
                val downEvent = CGEventCreateMouseEvent(null, downType, cgPoint, button)
                CGEventPost(kCGHIDEventTap, downEvent)
                CFRelease(downEvent)
                trackButtonHold(event.button, true)
            }
        }
        
        currentPos.set(position)
        pointerPosition.value = position
        Result.success(Unit)
    }
    
    override suspend fun injectKey(event: KeyEvent): Result<Unit> {
        return withContext(Dispatchers.IO) {
            try {
                val mode = config.mode
                
                if (mode == Mode.DRY_RUN || mode == Mode.GUIDE) {
                    return@withContext Result.success(Unit)
                }
                
                val keyCode = keyMap[event.key] ?: return@withContext Result.failure(
                    IllegalArgumentException("Unknown key: ${event.key}")
                )
                
                // Create keyboard event
                val keyDownEvent = CGEventCreateKeyboardEvent(null, keyCode.toUInt(), true)
                val keyUpEvent = CGEventCreateKeyboardEvent(null, keyCode.toUInt(), false)
                
                // Set modifier flags
                var flags = 0
                for (mod in event.modifiers) {
                    val modCode = keyMap[mod.key]
                    if (modCode != null) {
                        // CGEventSetFlags for modifiers
                    }
                }
                
                when (event.action) {
                    KeyAction.PRESS -> {
                        CGEventPost(kCGHIDEventTap, keyDownEvent)
                        trackKeyHold(event.key, true)
                    }
                    KeyAction.RELEASE -> {
                        CGEventPost(kCGHIDEventTap, keyUpEvent)
                        trackKeyHold(event.key, false)
                    }
                    KeyAction.TAP -> {
                        CGEventPost(kCGHIDEventTap, keyDownEvent)
                        CGEventPost(kCGHIDEventTap, keyUpEvent)
                    }
                }
                
                CFRelease(keyDownEvent)
                CFRelease(keyUpEvent)
                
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
                
                // Use CGEventKeyboardSetUnicodeString for Unicode text
                for (char in text) {
                    val event = CGEventCreateKeyboardEvent(null, 0, true)
                    CGEventKeyboardSetUnicodeString(event, 1, charArrayOf(char))
                    CGEventPost(kCGHIDEventTap, event)
                    
                    val upEvent = CGEventCreateKeyboardEvent(null, 0, false)
                    CGEventKeyboardSetUnicodeString(upEvent, 1, charArrayOf(char))
                    CGEventPost(kCGHIDEventTap, upEvent)
                    
                    CFRelease(event)
                    CFRelease(upEvent)
                    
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
                    val keyCode = keyMap[key] ?: continue
                    val event = CGEventCreateKeyboardEvent(null, keyCode.toUInt(), true)
                    CGEventPost(kCGHIDEventTap, event)
                    CFRelease(event)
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
                    val keyCode = keyMap[key] ?: continue
                    val event = CGEventCreateKeyboardEvent(null, keyCode.toUInt(), false)
                    CGEventPost(kCGHIDEventTap, event)
                    CFRelease(event)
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
                    val keyCode = keyMap[key] ?: continue
                    val event = CGEventCreateKeyboardEvent(null, keyCode.toUInt(), false)
                    CGEventPost(kCGHIDEventTap, event)
                    CFRelease(event)
                }
                heldKeys.clear()
                
                // Release mouse buttons
                for (button in heldButtons) {
                    val cgButton = when (button) {
                        MouseButton.LEFT -> kCGMouseButtonLeft
                        MouseButton.RIGHT -> kCGMouseButtonRight
                        MouseButton.MIDDLE -> kCGMouseButtonCenter
                        else -> kCGMouseButtonLeft
                    }
                    val upType = when (cgButton) {
                        kCGMouseButtonLeft -> kCGEventLeftMouseUp
                        kCGMouseButtonRight -> kCGEventRightMouseUp
                        kCGMouseButtonCenter -> kCGEventOtherMouseUp
                        else -> kCGEventLeftMouseUp
                    }
                    val pos = currentPos.get()
                    val event = CGEventCreateMouseEvent(null, upType, CGPointMake(pos.x, pos.y), cgButton)
                    CGEventPost(kCGHIDEventTap, event)
                    CFRelease(event)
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
            val event = CGEventCreate(null)
            val location = CGEventGetLocation(event)
            CFRelease(event)
            val pos = PointerPosition(location.x, location.y)
            currentPos.set(pos)
            pointerPosition.value = pos
            Result.success(pos)
        }
    }
    
    override fun updateConfig(newConfig: InputConfig) {
        config.mode = newConfig.mode
        config.driveConsent = newConfig.driveConsent
        driveModeEnabled = newConfig.driveConsent && newConfig.mode == Mode.DRIVE && accessibilityEnabled
    }
    
    companion object {
        actual fun isSupported(): Boolean = true
    }
}

// CoreGraphics/Foundation/AppKit declarations
package platform.CoreGraphics

import platform.objc.*

typealias CGEventRef = COpaquePointer
typealias CGEventTapLocation = UInt32
typealias CGMouseButton = UInt32
typealias CGScrollEventUnit = UInt32
typealias CGPoint = CStruct

external fun CGEventCreate(source: CGEventSourceRef?): CGEventRef?
external fun CGEventCreateMouseEvent(
    source: CGEventSourceRef?,
    mouseType: UInt32,
    cursorPosition: CGPoint,
    button: CGMouseButton
): CGEventRef?
external fun CGEventCreateKeyboardEvent(
    source: CGEventSourceRef?,
    virtualKey: UInt16,
    keyDown: Boolean
): CGEventRef?
external fun CGEventCreateScrollWheelEvent(
    source: CGEventSourceRef?,
    units: CGScrollEventUnit,
    wheelCount: UInt32,
    wheel1: Int32,
    wheel2: Int32
): CGEventRef?
external fun CGEventPost(tap: CGEventTapLocation, event: CGEventRef)
external fun CGEventGetLocation(event: CGEventRef): CGPoint
external fun CGEventSetIntegerValueField(event: CGEventRef, field: UInt32, value: Int64)
external fun CGEventKeyboardSetUnicodeString(event: CGEventRef, length: Int, string: CharArray)
external fun CFRelease(obj: Any?)

const val kCGEventMouseMoved = 5
const val kCGEventLeftMouseDown = 1
const val kCGEventLeftMouseUp = 2
const val kCGEventRightMouseDown = 3
const val kCGEventRightMouseUp = 4
const val kCGEventOtherMouseDown = 25
const val kCGEventOtherMouseUp = 26
const val kCGEventScrollWheel = 22
const val kCGHIDEventTap = 0
const val kCGMouseButtonLeft = 0
const val kCGMouseButtonRight = 1
const val kCGMouseButtonCenter = 2
const val kCGScrollEventUnitPixel = 0
const val kCGMouseEventClickState = 1

fun CGPointMake(x: Double, y: Double): CGPoint {
    val point = CGPoint()
    point.setField("x", x)
    point.setField("y", y)
    return point
}

package platform.Foundation

import platform.objc.*

external fun AXIsProcessTrusted(): Boolean

package platform.AppKit

import platform.objc.*
