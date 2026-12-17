package com.arch.accessibility

import com.arch.protocol.AxElement
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Accessibility Provider Abstraction - Platform agnostic interface for accessibility tree access
 * Used for Background mode element-based commands (press #N, click #N, type #N "text", focus #N)
 */

// ============================================================================
// DATA CLASSES
// ============================================================================

data class AccessibilityConfig(
    val targetApp: String? = null,  // Bundle ID / process name / window title
    val cacheElements: Boolean = true,
    val cacheTimeoutMs: Int = 5000
)

data class AccessibilityElement(
    val id: Int,                    // Element number in current table (1-based)
    val role: String,               // AXRole: button, textField, link, etc.
    val title: String? = null,      // AXTitle
    val description: String? = null, // AXDescription
    val value: String? = null,      // AXValue (for text fields)
    val placeholder: String? = null, // AXPlaceholder
    val enabled: Boolean = true,
    val focused: Boolean = false,
    val bounds: Rect,               // Screen coordinates
    val parentId: Int? = null,
    val children: List<Int> = emptyList()
)

data class Rect(
    val x: Int,
    val y: Int,
    val width: Int,
    val height: Int
) {
    fun centerX() = x + width / 2
    fun centerY() = y + height / 2
}

// ============================================================================
// ACCESSIBILITY PROVIDER INTERFACE
// ============================================================================

interface AccessibilityProvider {
    /** Current provider state */
    val state: StateFlow<ProviderState>
    
    /** Current element table (for #N references) */
    val elementTable: StateFlow<List<AccessibilityElement>>
    
    /** Initialize the provider */
    suspend fun initialize(config: AccessibilityConfig): Result<Unit>
    
    /** Shutdown the provider */
    suspend fun shutdown(): Result<Unit>
    
    /** Refresh element tree for target app */
    suspend fun refreshElements(): Result<List<AccessibilityElement>>
    
    /** Get element by ID from current table */
    fun getElement(id: Int): AccessibilityElement?
    
    /** Perform AXPress on element (click button, activate link) */
    suspend fun pressElement(element: AccessibilityElement): Result<Unit>
    
    /** Perform AXFocus on element (focus text field) */
    suspend fun focusElement(element: AccessibilityElement): Result<Unit>
    
    /** Type text into element via AXInsert (for text fields) */
    suspend fun typeIntoElement(element: AccessibilityElement, text: String): Result<Unit>
    
    /** Get element value (for reading text fields) */
    suspend fun getElementValue(element: AccessibilityElement): Result<String>
    
    /** Check if target app is running and accessible */
    suspend fun isTargetAvailable(): Result<Boolean>
    
    companion object {
        fun create(config: AccessibilityConfig): AccessibilityProvider {
            return when (Platform.current) {
                Platform.Type.WINDOWS -> WindowsAccessibilityProvider(config)
                Platform.Type.MACOS -> MacosAccessibilityProvider(config)
                Platform.Type.LINUX -> LinuxAccessibilityProvider(config)
                else -> DummyAccessibilityProvider(config)
            }
        }
    }
}

enum class ProviderState {
    UNINITIALIZED, INITIALIZING, READY, REFRESHING, ERROR, PERMISSION_DENIED
}

// ============================================================================
// PLATFORM IMPLEMENTATIONS (expect/actual pattern)
// ============================================================================

// Common base
abstract class BaseAccessibilityProvider(protected val config: AccessibilityConfig) : AccessibilityProvider {
    override val state = MutableStateFlow(ProviderState.UNINITIALIZED)
    override val elementTable = MutableStateFlow<List<AccessibilityElement>>(emptyList())
    protected val elementsById = mutableMapOf<Int, AccessibilityElement>()
    
    override fun getElement(id: Int): AccessibilityElement? = elementsById[id]
    
    protected fun updateElementTable(elements: List<AccessibilityElement>) {
        elementsById.clear()
        elements.forEachIndexed { idx, elem ->
            elementsById[idx + 1] = elem.copy(id = idx + 1)
        }
        elementTable.value = elementsById.values.toList().sortedBy { it.id }
    }
}

// Windows implementation
expect class WindowsAccessibilityProvider(config: AccessibilityConfig) : BaseAccessibilityProvider(config) {
    override suspend fun initialize(config: AccessibilityConfig): Result<Unit>
    override suspend fun shutdown(): Result<Unit>
    override suspend fun refreshElements(): Result<List<AccessibilityElement>>
    override suspend fun pressElement(element: AccessibilityElement): Result<Unit>
    override suspend fun focusElement(element: AccessibilityElement): Result<Unit>
    override suspend fun typeIntoElement(element: AccessibilityElement, text: String): Result<Unit>
    override suspend fun getElementValue(element: AccessibilityElement): Result<String>
    override suspend fun isTargetAvailable(): Result<Boolean>
    companion object {
        fun isSupported(): Boolean
    }
}

// macOS implementation
expect class MacosAccessibilityProvider(config: AccessibilityConfig) : BaseAccessibilityProvider(config) {
    override suspend fun initialize(config: AccessibilityConfig): Result<Unit>
    override suspend fun shutdown(): Result<Unit>
    override suspend fun refreshElements(): Result<List<AccessibilityElement>>
    override suspend fun pressElement(element: AccessibilityElement): Result<Unit>
    override suspend fun focusElement(element: AccessibilityElement): Result<Unit>
    override suspend fun typeIntoElement(element: AccessibilityElement, text: String): Result<Unit>
    override suspend fun getElementValue(element: AccessibilityElement): Result<String>
    override suspend fun isTargetAvailable(): Result<Boolean>
    companion object {
        fun isSupported(): Boolean
    }
}

// Linux implementation
expect class LinuxAccessibilityProvider(config: AccessibilityConfig) : BaseAccessibilityProvider(config) {
    override suspend fun initialize(config: AccessibilityConfig): Result<Unit>
    override suspend fun shutdown(): Result<Unit>
    override suspend fun refreshElements(): Result<List<AccessibilityElement>>
    override suspend fun pressElement(element: AccessibilityElement): Result<Unit>
    override suspend fun focusElement(element: AccessibilityElement): Result<Unit>
    override suspend fun typeIntoElement(element: AccessibilityElement, text: String): Result<Unit>
    override suspend fun getElementValue(element: AccessibilityElement): Result<String>
    override suspend fun isTargetAvailable(): Result<Boolean>
    companion object {
        fun isSupported(): Boolean
    }
}

// JVM fallback (for development)
actual class JvmAccessibilityProvider(actualConfig: AccessibilityConfig) : BaseAccessibilityProvider(actualConfig) {
    override suspend fun initialize(config: AccessibilityConfig): Result<Unit> {
        state.value = ProviderState.INITIALIZING
        state.value = ProviderState.READY
        Result.success(Unit)
    }
    
    override suspend fun shutdown(): Result<Unit> {
        state.value = ProviderState.UNINITIALIZED
        Result.success(Unit)
    }
    
    override suspend fun refreshElements(): Result<List<AccessibilityElement>> {
        // Return dummy elements for testing
        val elements = listOf(
            AccessibilityElement(1, "button", "OK", bounds = Rect(100, 100, 80, 30)),
            AccessibilityElement(2, "textField", "Search", placeholder = "Search...", bounds = Rect(100, 150, 200, 30)),
            AccessibilityElement(3, "link", "Sign in", bounds = Rect(100, 200, 80, 20))
        )
        updateElementTable(elements)
        Result.success(elements)
    }
    
    override suspend fun pressElement(element: AccessibilityElement): Result<Unit> {
        println("JVM AXPress: ${element.role} '${element.title}'")
        Result.success(Unit)
    }
    
    override suspend fun focusElement(element: AccessibilityElement): Result<Unit> {
        println("JVM AXFocus: ${element.role} '${element.title}'")
        Result.success(Unit)
    }
    
    override suspend fun typeIntoElement(element: AccessibilityElement, text: String): Result<Unit> {
        println("JVM AXInsert: '$text' into ${element.role} '${element.title}'")
        Result.success(Unit)
    }
    
    override suspend fun getElementValue(element: AccessibilityElement): Result<String> {
        Result.success(element.value ?: "")
    }
    
    override suspend fun isTargetAvailable(): Result<Boolean> {
        Result.success(true)
    }
    
    companion object {
        actual fun isSupported(): Boolean = true
    }
}

// Dummy fallback
class DummyAccessibilityProvider(config: AccessibilityConfig) : BaseAccessibilityProvider(config) {
    override suspend fun initialize(config: AccessibilityConfig): Result<Unit> = Result.failure(
        UnsupportedOperationException("Accessibility not supported on this platform")
    )
    override suspend fun shutdown(): Result<Unit> = Result.success(Unit)
    override suspend fun refreshElements(): Result<List<AccessibilityElement>> = Result.failure(
        UnsupportedOperationException("Accessibility not supported on this platform")
    )
    override suspend fun pressElement(element: AccessibilityElement): Result<Unit> = Result.failure(
        UnsupportedOperationException("Accessibility not supported on this platform")
    )
    override suspend fun focusElement(element: AccessibilityElement): Result<Unit> = Result.failure(
        UnsupportedOperationException("Accessibility not supported on this platform")
    )
    override suspend fun typeIntoElement(element: AccessibilityElement, text: String): Result<Unit> = Result.failure(
        UnsupportedOperationException("Accessibility not supported on this platform")
    )
    override suspend fun getElementValue(element: AccessibilityElement): Result<String> = Result.failure(
        UnsupportedOperationException("Accessibility not supported on this platform")
    )
    override suspend fun isTargetAvailable(): Result<Boolean> = Result.failure(
        UnsupportedOperationException("Accessibility not supported on this platform")
    )
    companion object {
        fun isSupported(): Boolean = false
    }
}

// ============================================================================
// PLATFORM (reused)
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
}