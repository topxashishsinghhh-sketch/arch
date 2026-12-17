package com.arch.platform

import com.arch.accessibility.*
import kotlinx.coroutines.*
import platform.CoreFoundation.*
import platform.ApplicationServices.*
import platform.Foundation.*
import platform.objc.*
import platform.objc.ObjCRuntime.*
import java.util.concurrent.atomic.AtomicReference

/**
 * macOS Accessibility Provider using AXUIElement (Accessibility API)
 * Requires: Accessibility permission in System Settings
 */

actual class MacosAccessibilityProvider(actualConfig: AccessibilityConfig) : BaseAccessibilityProvider(actualConfig) {
    
    private var targetApp: AXUIElement? = null
    private var targetPid: Int = 0
    private var elementCache = mutableListOf<AccessibilityElement>()
    private var pidToElementMap = mutableMapOf<Int, AXUIElement>()
    
    // AX Attribute names
    private val kAXRoleAttribute = "AXRole"
    private val kAXTitleAttribute = "AXTitle"
    private val kAXValueAttribute = "AXValue"
    private val kAXDescriptionAttribute = "AXDescription"
    private val kAXPlaceholderAttribute = "AXPlaceholderValue"
    private val kAXEnabledAttribute = "AXEnabled"
    private val kAXFocusedAttribute = "AXFocused"
    private val kAXFrameAttribute = "AXFrame"
    private val kAXParentAttribute = "AXParent"
    private val kAXChildrenAttribute = "AXChildren"
    private val kAXWindowsAttribute = "AXWindows"
    private val kAXMainWindowAttribute = "AXMainWindow"
    private val kAXFocusedWindowAttribute = "AXFocusedWindow"
    
    // AX Actions
    private val kAXPressAction = "AXPress"
    private val kAXRaiseAction = "AXRaise"
    private val kAXSetValueAction = "AXSetValue"
    private val kAXConfirmAction = "AXConfirm"
    
    // Common roles
    private val interactiveRoles = setOf(
        "AXButton", "AXLink", "AXTextField", "AXTextArea",
        "AXCheckBox", "AXRadioButton", "AXPopUpButton",
        "AXMenuItem", "AXMenuBarItem", "AXTabGroup",
        "AXWindow", "AXSheet", "AXDialog", "AXDrawer"
    )
    
    override suspend fun initialize(config: AccessibilityConfig): Result<Unit> {
        state.value = ProviderState.INITIALIZING
        
        return try {
            // Check accessibility permission
            if (!isAccessibilityTrusted()) {
                state.value = ProviderState.PERMISSION_DENIED
                return Result.failure(SecurityException(
                    "Accessibility permission not granted. " +
                    "Go to System Settings > Privacy & Security > Accessibility and enable for this app."
                ))
            }
            
            // Find target app if specified
            if (config.targetApp != null && config.targetApp!.isNotBlank()) {
                val found = findTargetApp(config.targetApp!!)
                if (!found) {
                    state.value = ProviderState.ERROR
                    return Result.failure(Exception("Target app not found: ${config.targetApp}"))
                }
            }
            
            // Initial element refresh
            refreshElements()
            
            state.value = ProviderState.READY
            Result.success(Unit)
        } catch (e: Exception) {
            state.value = ProviderState.ERROR
            Result.failure(e)
        }
    }
    
    private fun isAccessibilityTrusted(): Boolean {
        return AXIsProcessTrusted()
    }
    
    private fun findTargetApp(target: String): Boolean {
        // Get running applications
        let appCount = 0
        let apps = NSArray()
        
        // Use NSWorkspace to get running apps
        val workspace = NSWorkspace.sharedWorkspace()
        val runningApps = workspace.runningApplications()
        
        for (app in runningApps) {
            val name = app.localizedName()?.toString() ?: ""
            val bundleId = app.bundleIdentifier()?.toString() ?: ""
            val pid = app.processIdentifier().toInt()
            
            if (name.equals(target, ignoreCase = true) ||
                bundleId.equals(target, ignoreCase = true) ||
                pid.toString() == target) {
                
                targetPid = pid
                targetApp = AXUIElementCreateApplication(pid)
                pidToElementMap[pid] = targetApp!!
                return true
            }
        }
        
        return false
    }
    
    override suspend fun shutdown(): Result<Unit> {
        targetApp = null
        pidToElementMap.clear()
        elementCache.clear()
        updateElementTable(emptyList())
        state.value = ProviderState.UNINITIALIZED
        Result.success(Unit)
    }
    
    override suspend fun refreshElements(): Result<List<AccessibilityElement>> {
        state.value = ProviderState.REFRESHING
        
        return try {
            val elements = mutableListOf<AccessibilityElement>()
            var idCounter = 0
            
            // Get root element (app or system-wide)
            val root = targetApp ?: AXUIElementCreateSystemWide()
            
            // Walk the element tree
            walkElementTree(root, elements, AtomicReference(idCounter))
            
            updateElementTable(elements)
            elementCache = elements
            
            state.value = ProviderState.READY
            Result.success(elements)
        } catch (e: Exception) {
            state.value = ProviderState.ERROR
            Result.failure(e)
        }
    }
    
    private fun walkElementTree(
        element: AXUIElement,
        elements: MutableList<AccessibilityElement>,
        idCounter: AtomicReference<Int>
    ) {
        try {
            val role = getStringAttribute(element, kAXRoleAttribute) ?: ""
            val title = getStringAttribute(element, kAXTitleAttribute)
            val value = getStringAttribute(element, kAXValueAttribute)
            val description = getStringAttribute(element, kAXDescriptionAttribute)
            val placeholder = getStringAttribute(element, kAXPlaceholderAttribute)
            val enabled = getBoolAttribute(element, kAXEnabledAttribute) ?: true
            val focused = getBoolAttribute(element, kAXFocusedAttribute) ?: false
            val frame = getFrameAttribute(element)
            
            // Only add interactive elements with valid bounds
            if (interactiveRoles.contains(role) && frame.width > 0 && frame.height > 0) {
                idCounter.set(idCounter.get() + 1)
                elements.add(AccessibilityElement(
                    id = idCounter.get(),
                    role = role.removePrefix("AX").lowercase(),
                    title = title,
                    value = value,
                    description = description,
                    placeholder = placeholder,
                    enabled = enabled,
                    focused = focused,
                    bounds = Rect(
                        frame.x.toInt(), frame.y.toInt(),
                        frame.width.toInt(), frame.height.toInt()
                    )
                ))
            }
            
            // Recurse children
            val children = getArrayAttribute(element, kAXChildrenAttribute)
            children?.forEach { child ->
                walkElementTree(child as AXUIElement, elements, idCounter)
            }
            
        } catch (e: Exception) {
            // Skip problematic elements
        }
    }
    
    // ========================================================================
    // AX ATTRIBUTE HELPERS
    // ========================================================================
    
    private fun getStringAttribute(element: AXUIElement, attribute: String): String? {
        var value: Any? = null
        val error = AXUIElementCopyAttributeValue(element, attribute.nsString, value.toCFTypeRef())
        if (error == KAXErrorSuccess && value != null) {
            return (value as NSString).toString()
        }
        return null
    }
    
    private fun getBoolAttribute(element: AXUIElement, attribute: String): Boolean? {
        var value: Any? = null
        val error = AXUIElementCopyAttributeValue(element, attribute.nsString, value.toCFTypeRef())
        if (error == KAXErrorSuccess && value != null) {
            return (value as NSNumber).boolValue()
        }
        return null
    }
    
    private fun getFrameAttribute(element: AXUIElement): CGRect {
        var value: Any? = null
        val error = AXUIElementCopyAttributeValue(element, kAXFrameAttribute.nsString, value.toCFTypeRef())
        if (error == KAXErrorSuccess && value != null) {
            var rect = CGRect()
            (value as NSValue).getValue(rect.pointer)
            return rect
        }
        return CGRect()
    }
    
    private fun getArrayAttribute(element: AXUIElement, attribute: String): NSArray? {
        var value: Any? = null
        val error = AXUIElementCopyAttributeValue(element, attribute.nsString, value.toCFTypeRef())
        if (error == KAXErrorSuccess && value != null) {
            return value as NSArray
        }
        return null
    }
    
    // ========================================================================
    // ACTION IMPLEMENTATIONS
    // ========================================================================
    
    override suspend fun pressElement(element: AccessibilityElement): Result<Unit> {
        return try {
            val axElement = findAXElementById(element.id)
            if (axElement == null) return Result.failure(Exception("Element not found: ${element.id}"))
            
            // Try AXPress action
            val actions = getArrayAttribute(axElement, "AXActions")
            if (actions?.contains(kAXPressAction.nsString) == true) {
                AXUIElementPerformAction(axElement, kAXPressAction.nsString)
                return Result.success(Unit)
            }
            
            // Fallback: AXRaise
            if (actions?.contains(kAXRaiseAction.nsString) == true) {
                AXUIElementPerformAction(axElement, kAXRaiseAction.nsString)
                return Result.success(Unit)
            }
            
            Result.failure(Exception("Element does not support press action"))
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
    
    override suspend fun focusElement(element: AccessibilityElement): Result<Unit> {
        return try {
            val axElement = findAXElementById(element.id)
            if (axElement == null) return Result.failure(Exception("Element not found: ${element.id}"))
            
            // Set focus via AXFocused attribute
            val focusedValue = NSNumber.numberWithBool(true)
            AXUIElementSetAttributeValue(axElement, kAXFocusedAttribute.nsString, focusedValue)
            
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
    
    override suspend fun typeIntoElement(element: AccessibilityElement, text: String): Result<Unit> {
        return try {
            val axElement = findAXElementById(element.id)
            if (axElement == null) return Result.failure(Exception("Element not found: ${element.id}"))
            
            // Try AXSetValue action
            val actions = getArrayAttribute(axElement, "AXActions")
            if (actions?.contains(kAXSetValueAction.nsString) == true) {
                AXUIElementPerformAction(axElement, kAXSetValueAction.nsString)
            }
            
            // Set value directly
            val value = text.nsString
            AXUIElementSetAttributeValue(axElement, kAXValueAttribute.nsString, value)
            
            // Confirm if needed
            if (actions?.contains(kAXConfirmAction.nsString) == true) {
                AXUIElementPerformAction(axElement, kAXConfirmAction.nsString)
            }
            
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
    
    override suspend fun getElementValue(element: AccessibilityElement): Result<String> {
        return try {
            val axElement = findAXElementById(element.id)
            if (axElement == null) return Result.failure(Exception("Element not found: ${element.id}"))
            
            val value = getStringAttribute(axElement, kAXValueAttribute) ?: ""
            Result.success(value)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
    
    override suspend fun isTargetAvailable(): Result<Boolean> {
        return if (targetApp != null) {
            // Check if app is still running
            val runningApps = NSWorkspace.sharedWorkspace().runningApplications()
            val stillRunning = runningApps.any { it.processIdentifier().toInt() == targetPid }
            Result.success(stillRunning)
        } else {
            Result.success(true)
        }
    }
    
    private fun findAXElementById(id: Int): AXUIElement? {
        return elementCache.find { it.id == id }?.let { _ ->
            // In production, cache AXUIElement references
            findAXElementByIdRecursive(targetApp ?: AXUIElementCreateSystemWide(), id, AtomicReference(0))
        }
    }
    
    private fun findAXElementByIdRecursive(
        element: AXUIElement,
        targetId: Int,
        idCounter: AtomicReference<Int>
    ): AXUIElement? {
        val role = getStringAttribute(element, kAXRoleAttribute) ?: ""
        if (interactiveRoles.contains(role)) {
            idCounter.set(idCounter.get() + 1)
            if (idCounter.get() == targetId) {
                return element
            }
        }
        
        val children = getArrayAttribute(element, kAXChildrenAttribute)
        children?.forEach { child ->
            val found = findAXElementByIdRecursive(child as AXUIElement, targetId, idCounter)
            if (found != null) return found
        }
        return null
    }
    
    companion object {
        actual fun isSupported(): Boolean = true
    }
}

// ============================================================================
// MACOS FRAMEWORK DECLARATIONS
// ============================================================================

package platform.CoreFoundation

import platform.objc.*

typealias CFTypeRef = COpaquePointer
typealias CFStringRef = COpaquePointer
typealias CFArrayRef = COpaquePointer
typealias CFNumberRef = COpaquePointer
typealias CFBooleanRef = COpaquePointer
typealias CFDictionaryRef = COpaquePointer

external fun CFStringCreateWithCString(allocator: CFAllocatorRef?, cStr: CString, encoding: CFStringEncoding): CFStringRef
external fun CFRelease(cf: CFTypeRef)
external fun CFArrayGetCount(array: CFArrayRef): CFIndex
external fun CFArrayGetValueAtIndex(array: CFArrayRef, index: CFIndex): CFTypeRef

typealias CFAllocatorRef = COpaquePointer
typealias CFStringEncoding = UInt32
typealias CFIndex = Int64
const val kCFStringEncodingUTF8 = 0x08000100
const val kCFAllocatorDefault: CFAllocatorRef? = null

package platform.ApplicationServices

import platform.CoreFoundation.*
import platform.CoreGraphics.*
import platform.objc.*

typealias AXUIElementRef = COpaquePointer
typealias AXError = Int32
typealias AXObserverRef = COpaquePointer

const val KAXErrorSuccess: AXError = 0
const val KAXErrorFailure: AXError = -25200
const val KAXErrorIllegalArgument: AXError = -25201
const val KAXErrorInvalidUIElement: AXError = -25202
const val KAXErrorInvalidUIElementObserver: AXError = -25203
const val KAXErrorCannotComplete: AXError = -25204
const val KAXErrorAttributeUnsupported: AXError = -25205
const val KAXErrorActionUnsupported: AXError = -25206
const val KAXErrorNotificationUnsupported: AXError = -25207
const val KAXErrorNotImplemented: AXError = -25208
const val KAXErrorNotificationAlreadyRegistered: AXError = -25209
const val KAXErrorNotificationNotRegistered: AXError = -25210
const val KAXErrorAPIDisabled: AXError = -25211

external fun AXUIElementCreateApplication(pid: Int32): AXUIElementRef
external fun AXUIElementCreateSystemWide(): AXUIElementRef
external fun AXUIElementCopyAttributeValue(element: AXUIElementRef, attribute: CFStringRef, value: CFTypeRefPtr?): AXError
external fun AXUIElementSetAttributeValue(element: AXUIElementRef, attribute: CFStringRef, value: CFTypeRef): AXError
external fun AXUIElementPerformAction(element: AXUIElementRef, action: CFStringRef): AXError
external fun AXIsProcessTrusted(): Boolean
external fun AXIsProcessTrustedWithOptions(options: CFDictionaryRef): Boolean

typealias CFTypeRefPtr = CPointer<CFTypeRef>

package platform.CoreGraphics

import platform.objc.*

class CGRect(
    var x: Double = 0.0,
    var y: Double = 0.0,
    var width: Double = 0.0,
    var height: Double = 0.0
) {
    var pointer: COpaquePointer? = null
        get() = COpaquePointer(this)
}

package platform.Foundation

import platform.objc.*

class NSNumber : NSObject() {
    companion object {
        fun numberWithBool(value: Boolean): NSNumber = NSNumber()
    }
    fun boolValue(): Boolean = false
}

class NSString : NSObject() {
    override fun toString(): String = ""
}

class NSValue : NSObject() {
    fun getValue(ptr: COpaquePointer?) {}
}

class NSArray : NSObject() {
    fun contains(obj: NSObject): Boolean = false
}

class NSWorkspace : NSObject() {
    companion object {
        fun sharedWorkspace(): NSWorkspace = NSWorkspace()
    }
    fun runningApplications(): NSArray = NSArray()
    fun runningApplicationWithProcessIdentifier(pid: Int): NSRunningApplication? = null
}

class NSRunningApplication : NSObject() {
    fun localizedName(): NSString? = null
    fun bundleIdentifier(): NSString? = null
    fun processIdentifier(): NSNumber = NSNumber()
}

package platform.objc

inline fun String.nsString(): NSString {
    return NSString()
}