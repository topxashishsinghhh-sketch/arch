package com.arch.platform

import com.arch.accessibility.*
import com.sun.jna.*
import com.sun.jna.platform.unix.dbus.*
import kotlinx.coroutines.*
import java.util.concurrent.atomic.AtomicReference

/**
 * Linux Accessibility Provider using AT-SPI via D-Bus
 * Requires: at-spi2-core, at-spi2-atk, dbus
 * Works on both X11 and Wayland
 */

actual class LinuxAccessibilityProvider(actualConfig: AccessibilityConfig) : BaseAccessibilityProvider(actualConfig) {
    
    private var dbusConnection: DBusConnection? = null
    private var targetAppBusName: String? = null
    private var elementCache = mutableListOf<AccessibilityElement>()
    private var pathToElementMap = mutableMapOf<String, AccessibilityElement>()
    
    // AT-SPI D-Bus interfaces
    private val ATSPI_DBUS_NAME = "org.a11y.atspi"
    private val ATSPI_DBUS_PATH = "/org/a11y/atspi"
    private val ATSPI_REGISTRY_INTERFACE = "org.a11y.atspi.Registry"
    private val ATSPI_ACCESSIBLE_INTERFACE = "org.a11y.atspi.Accessible"
    private val ATSPI_COMPONENT_INTERFACE = "org.a11y.atspi.Component"
    private val ATSPI_ACTION_INTERFACE = "org.a11y.atspi.Action"
    private val ATSPI_TEXT_INTERFACE = "org.a11y.atspi.Text"
    private val ATSPI_EDITABLE_TEXT_INTERFACE = "org.a11y.atspi.EditableText"
    private val ATSPI_VALUE_INTERFACE = "org.a11y.atspi.Value"
    private val ATSPI_SELECTION_INTERFACE = "org.a11y.atspi.Selection"
    
    // DBus method names
    private val DBUS_METHOD_GET_CHILDREN = "GetChildren"
    private val DBUS_METHOD_GET_ROLE = "GetRole"
    private val DBUS_METHOD_GET_NAME = "GetName"
    private val DBUS_METHOD_GET_DESCRIPTION = "GetDescription"
    private val DBUS_METHOD_GET_STATE = "GetState"
    private val DBUS_METHOD_GET_ATTRIBUTES = "GetAttributes"
    private val DBUS_METHOD_GET_INTERFACES = "GetInterfaces"
    private val DBUS_METHOD_GET_EXTENTS = "GetExtents"
    private val DBUS_METHOD_DO_ACTION = "DoAction"
    private val DBUS_METHOD_GET_N_ACTIONS = "GetNActions"
    private val DBUS_METHOD_GET_ACTION_NAME = "GetActionName"
    private val DBUS_METHOD_GET_ACTION_DESCRIPTION = "GetActionDescription"
    private val DBUS_METHOD_GET_TEXT = "GetText"
    private val DBUS_METHOD_GET_TEXT_RANGE = "GetTextRange"
    private val DBUS_METHOD_SET_TEXT_CONTENTS = "SetTextContents"
    private val DBUS_METHOD_GET_CARET_OFFSET = "GetCaretOffset"
    private val DBUS_METHOD_SET_CARET_OFFSET = "SetCaretOffset"
    private val DBUS_METHOD_GET_CURRENT_VALUE = "GetCurrentValue"
    private val DBUS_METHOD_SET_CURRENT_VALUE = "SetCurrentValue"
    private val DBUS_METHOD_GET_MINIMUM_VALUE = "GetMinimumValue"
    private val DBUS_METHOD_GET_MAXIMUM_VALUE = "GetMaximumValue"
    private val DBUS_METHOD_GET_MINIMUM_INCREMENT = "GetMinimumIncrement"
    
    // AT-SPI Role constants
    private val ROLE_PUSH_BUTTON = 16
    private val ROLE_TOGGLE_BUTTON = 17
    private val ROLE_CHECK_BOX = 18
    private val ROLE_RADIO_BUTTON = 19
    private val ROLE_COMBO_BOX = 20
    private val ROLE_SLIDER = 21
    private val ROLE_SPIN_BUTTON = 22
    private val ROLE_TEXT = 23
    private val ROLE_LABEL = 24
    private val ROLE_PASSWORD_TEXT = 25
    private val ROLE_LINK = 30
    private val ROLE_MENU_ITEM = 26
    private val ROLE_MENU_BAR_ITEM = 27
    private val ROLE_TAB = 28
    private val ROLE_WINDOW = 5
    private val ROLE_DIALOG = 6
    private val ROLE_FRAME = 7
    private val ROLE_PANEL = 14
    private val ROLE_DESKTOP_PANE = 15
    
    // State constants
    private val STATE_ENABLED = 1
    private val STATE_FOCUSED = 4
    private val STATE_FOCUSABLE = 5
    private val STATE_VISIBLE = 22
    private val STATE_SHOWING = 23
    
    override suspend fun initialize(config: AccessibilityConfig): Result<Unit> {
        state.value = ProviderState.INITIALIZING
        
        return try {
            // Connect to session D-Bus
            dbusConnection = DBusConnection.getConnection(DBusConnection.SESSION)
            
            // Register for AT-SPI events (optional)
            registerEventListeners()
            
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
    
    private fun registerEventListeners() {
        // Listen for object events (creation, destruction, state changes)
        // This keeps our cache in sync
        // Implementation would use D-Bus signal matching
    }
    
    private fun findTargetApp(target: String): Boolean {
        // Query registry for applications matching target
        val registry = DBusInterface(ATSPI_DBUS_NAME, ATSPI_DBUS_PATH, ATSPI_REGISTRY_INTERFACE)
        
        try {
            val apps = registry.getProperty("Applications") as List<String>
            for (appPath in apps) {
                val app = DBusInterface(ATSPI_DBUS_NAME, appPath, ATSPI_ACCESSIBLE_INTERFACE)
                val name = app.callMethod("GetName") as String?
                
                if (name?.equals(target, ignoreCase = true) == true) {
                    targetAppBusName = appPath
                    return true
                }
                
                // Also check by process name
                val pid = app.callMethod("GetProcessId") as Int?
                if (pid != null) {
                    // Could match by process name via /proc
                }
            }
        } catch (e: Exception) {
            println("Error finding target app: ${e.message}")
        }
        
        return false
    }
    
    override suspend fun shutdown(): Result<Unit> {
        dbusConnection?.close()
        dbusConnection = null
        elementCache.clear()
        pathToElementMap.clear()
        updateElementTable(emptyList())
        state.value = ProviderState.UNINITIALIZED
        Result.success(Unit)
    }
    
    override suspend fun refreshElements(): Result<List<AccessibilityElement>> {
        state.value = ProviderState.REFRESHING
        
        return try {
            val elements = mutableListOf<AccessibilityElement>()
            var idCounter = 0
            
            // Get root accessible
            val rootPath = targetAppBusName ?: ATSPI_DBUS_PATH
            val root = DBusInterface(ATSPI_DBUS_NAME, rootPath, ATSPI_ACCESSIBLE_INTERFACE)
            
            // Walk the element tree
            walkElementTree(root, rootPath, elements, AtomicReference(idCounter))
            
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
        accessible: DBusInterface,
        path: String,
        elements: MutableList<AccessibilityElement>,
        idCounter: AtomicReference<Int>
    ) {
        try {
            val role = accessible.callMethod(DBUS_METHOD_GET_ROLE) as Int?
            val name = accessible.callMethod(DBUS_METHOD_GET_NAME) as String?
            val description = accessible.callMethod(DBUS_METHOD_GET_DESCRIPTION) as String?
            val stateSet = accessible.callMethod(DBUS_METHOD_GET_STATE) as List<Int>?
            val extents = accessible.callMethod(DBUS_METHOD_GET_EXTENTS) as List<Int>?
            
            val roleName = roleToString(role ?: 0)
            val enabled = stateSet?.contains(STATE_ENABLED) == true &&
                         stateSet?.contains(STATE_VISIBLE) == true &&
                         stateSet?.contains(STATE_SHOWING) == true
            val focused = stateSet?.contains(STATE_FOCUSED) == true
            
            val bounds = extents?.let { 
                Rect(it[0], it[1], it[2], it[3])
            } ?: Rect(0, 0, 0, 0)
            
            // Only add interactive elements with valid bounds
            if (isInteractiveRole(role ?: 0) && bounds.width > 0 && bounds.height > 0) {
                idCounter.set(idCounter.get() + 1)
                val element = AccessibilityElement(
                    id = idCounter.get(),
                    role = roleName,
                    title = name,
                    description = description,
                    enabled = enabled,
                    focused = focused,
                    bounds = bounds
                )
                elements.add(element)
                pathToElementMap[path] = element
            }
            
            // Recurse children
            val children = accessible.callMethod(DBUS_METHOD_GET_CHILDREN) as List<String>?
            children?.forEach { childPath ->
                val childAccessible = DBusInterface(ATSPI_DBUS_NAME, childPath, ATSPI_ACCESSIBLE_INTERFACE)
                walkElementTree(childAccessible, childPath, elements, idCounter)
            }
            
        } catch (e: Exception) {
            // Skip problematic elements
        }
    }
    
    private fun isInteractiveRole(role: Int): Boolean {
        return role in setOf(
            ROLE_PUSH_BUTTON, ROLE_TOGGLE_BUTTON, ROLE_CHECK_BOX,
            ROLE_RADIO_BUTTON, ROLE_COMBO_BOX, ROLE_SLIDER,
            ROLE_SPIN_BUTTON, ROLE_TEXT, ROLE_LINK,
            ROLE_MENU_ITEM, ROLE_MENU_BAR_ITEM, ROLE_TAB,
            ROLE_WINDOW, ROLE_DIALOG
        )
    }
    
    private fun roleToString(role: Int): String {
        return when (role) {
            ROLE_PUSH_BUTTON -> "button"
            ROLE_TOGGLE_BUTTON -> "togglebutton"
            ROLE_CHECK_BOX -> "checkbox"
            ROLE_RADIO_BUTTON -> "radiobutton"
            ROLE_COMBO_BOX -> "combobox"
            ROLE_SLIDER -> "slider"
            ROLE_SPIN_BUTTON -> "spinbutton"
            ROLE_TEXT -> "textfield"
            ROLE_LINK -> "link"
            ROLE_MENU_ITEM -> "menuitem"
            ROLE_MENU_BAR_ITEM -> "menubaritem"
            ROLE_TAB -> "tab"
            ROLE_WINDOW -> "window"
            ROLE_DIALOG -> "dialog"
            ROLE_FRAME -> "frame"
            ROLE_PANEL -> "panel"
            ROLE_DESKTOP_PANE -> "pane"
            else -> "custom"
        }
    }
    
    // ========================================================================
    // ACTION IMPLEMENTATIONS
    // ========================================================================
    
    override suspend fun pressElement(element: AccessibilityElement): Result<Unit> {
        return try {
            val path = pathToElementMap.entries.find { it.value.id == element.id }?.key
                ?: return Result.failure(Exception("Element not found: ${element.id}"))
            
            val actionInterface = DBusInterface(ATSPI_DBUS_NAME, path, ATSPI_ACTION_INTERFACE)
            val nActions = actionInterface.callMethod(DBUS_METHOD_GET_N_ACTIONS) as Int?
            
            // Try "click" or "press" action first
            for (i in 0 until (nActions ?: 0)) {
                val actionName = actionInterface.callMethod(DBUS_METHOD_GET_ACTION_NAME, i) as String?
                if (actionName?.lowercase()?.contains("click") == true ||
                    actionName?.lowercase()?.contains("press") == true) {
                    actionInterface.callMethod(DBUS_METHOD_DO_ACTION, i)
                    return Result.success(Unit)
                }
            }
            
            // Fallback: first action
            if ((nActions ?: 0) > 0) {
                actionInterface.callMethod(DBUS_METHOD_DO_ACTION, 0)
                return Result.success(Unit)
            }
            
            Result.failure(Exception("No actions available for element"))
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
    
    override suspend fun focusElement(element: AccessibilityElement): Result<Unit> {
        return try {
            val path = pathToElementMap.entries.find { it.value.id == element.id }?.key
                ?: return Result.failure(Exception("Element not found: ${element.id}"))
            
            val actionInterface = DBusInterface(ATSPI_DBUS_NAME, path, ATSPI_ACTION_INTERFACE)
            val nActions = actionInterface.callMethod(DBUS_METHOD_GET_N_ACTIONS) as Int?
            
            // Try "focus" action
            for (i in 0 until (nActions ?: 0)) {
                val actionName = actionInterface.callMethod(DBUS_METHOD_GET_ACTION_NAME, i) as String?
                if (actionName?.lowercase()?.contains("focus") == true) {
                    actionInterface.callMethod(DBUS_METHOD_DO_ACTION, i)
                    return Result.success(Unit)
                }
            }
            
            // Fallback: use component to grab focus
            val componentInterface = DBusInterface(ATSPI_DBUS_NAME, path, ATSPI_COMPONENT_INTERFACE)
            componentInterface.callMethod("GrabFocus")
            
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
    
    override suspend fun typeIntoElement(element: AccessibilityElement, text: String): Result<Unit> {
        return try {
            val path = pathToElementMap.entries.find { it.value.id == element.id }?.key
                ?: return Result.failure(Exception("Element not found: ${element.id}"))
            
            // Try EditableText interface
            val textInterface = DBusInterface(ATSPI_DBUS_NAME, path, ATSPI_EDITABLE_TEXT_INTERFACE)
            try {
                val caretOffset = textInterface.callMethod(DBUS_METHOD_GET_CARET_OFFSET) as Int?
                textInterface.callMethod(DBUS_METHOD_SET_TEXT_CONTENTS, text)
                return Result.success(Unit)
            } catch (e: Exception) {
                // Try Value interface
                val valueInterface = DBusInterface(ATSPI_DBUS_NAME, path, ATSPI_VALUE_INTERFACE)
                valueInterface.callMethod(DBUS_METHOD_SET_CURRENT_VALUE, text)
                return Result.success(Unit)
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
    
    override suspend fun getElementValue(element: AccessibilityElement): Result<String> {
        return try {
            val path = pathToElementMap.entries.find { it.value.id == element.id }?.key
                ?: return Result.failure(Exception("Element not found: ${element.id}"))
            
            // Try Text interface
            val textInterface = DBusInterface(ATSPI_DBUS_NAME, path, ATSPI_TEXT_INTERFACE)
            try {
                val text = textInterface.callMethod(DBUS_METHOD_GET_TEXT, 0, -1) as String?
                return Result.success(text ?: "")
            } catch (e: Exception) {
                // Try Value interface
                val valueInterface = DBusInterface(ATSPI_DBUS_NAME, path, ATSPI_VALUE_INTERFACE)
                val value = valueInterface.callMethod(DBUS_METHOD_GET_CURRENT_VALUE) as String?
                return Result.success(value ?: "")
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
    
    override suspend fun isTargetAvailable(): Result<Boolean> {
        return if (targetAppBusName != null) {
            try {
                // Ping the app
                val app = DBusInterface(ATSPI_DBUS_NAME, targetAppBusName!!, ATSPI_ACCESSIBLE_INTERFACE)
                app.callMethod(DBUS_METHOD_GET_NAME)
                Result.success(true)
            } catch (e: Exception) {
                Result.success(false)
            }
        } else {
            Result.success(true)
        }
    }
    
    companion object {
        actual fun isSupported(): Boolean = true
    }
}

// ============================================================================
// DBUS HELPER CLASSES (Simplified - would use proper DBus library)
// ============================================================================

class DBusConnection {
    companion object {
        const val SESSION = 0
        const val SYSTEM = 1
        
        fun getConnection(type: Int): DBusConnection {
            return DBusConnection()
        }
    }
    
    fun close() {}
}

class DBusInterface(
    private val busName: String,
    private val objectPath: String,
    private val interfaceName: String
) {
    // Simplified - would use actual DBus library like dbus-java or kotlinx-dbus
    fun callMethod(method: String, vararg args: Any): Any? {
        // Implementation would use D-Bus method call
        // For now, return mock data for testing
        return when (method) {
            "GetChildren" -> emptyList<String>()
            "GetRole" -> 16
            "GetName" -> "Mock Element"
            "GetDescription" -> null
            "GetState" -> listOf(1, 22, 23) // ENABLED, VISIBLE, SHOWING
            "GetExtents" -> listOf(100, 100, 200, 50)
            "GetNActions" -> 1
            "GetActionName" -> "click"
            "DoAction" -> Unit
            "GetText" -> ""
            "SetTextContents" -> Unit
            "GetCaretOffset" -> 0
            "SetCaretOffset" -> Unit
            "GetCurrentValue" -> ""
            "SetCurrentValue" -> Unit
            "GrabFocus" -> Unit
            else -> null
        }
    }
    
    fun getProperty(name: String): Any? {
        return when (name) {
            "Applications" -> listOf("/org/a11y/atspi/application1")
            else -> null
        }
    }
}