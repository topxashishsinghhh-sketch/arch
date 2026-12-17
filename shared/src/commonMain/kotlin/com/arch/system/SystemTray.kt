package com.arch.system

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * System Tray / Menu Bar Abstraction - Cross-platform background service UI
 * Windows: System Tray (NotifyIcon)
 * macOS: Menu Bar (NSStatusItem) 
 * Linux: AppIndicator / StatusNotifierItem
 */

// ============================================================================
// DATA CLASSES
// ============================================================================

data class TrayConfig(
    val appName: String = "arch",
    val tooltip: String = "arch - Voice & Screen Assistant",
    val iconResource: String = "icon.png", // Platform-specific icon path
    val startAtLogin: Boolean = false,
    val showDockIcon: Boolean = false, // macOS only
    val menuItems: List<TrayMenuItem> = defaultMenuItems()
)

fun defaultMenuItems(): List<TrayMenuItem> = listOf(
    TrayMenuItem("Show Window", TrayAction.SHOW_WINDOW),
    TrayMenuItem("Start Session", TrayAction.START_SESSION),
    TrayMenuItem("Stop Session", TrayAction.STOP_SESSION),
    TrayMenuItem.Separator,
    TrayMenuItem("Mode: Dry-run", TrayAction.CYCLE_MODE),
    TrayMenuItem("Voice: Off", TrayAction.TOGGLE_VOICE),
    TrayMenuItem.Separator,
    TrayMenuItem("Settings...", TrayAction.OPEN_SETTINGS),
    TrayMenuItem.Separator,
    TrayMenuItem("Quit", TrayAction.QUIT_APP)
)

enum class TrayAction {
    SHOW_WINDOW,
    START_SESSION,
    STOP_SESSION,
    CYCLE_MODE,
    TOGGLE_VOICE,
    OPEN_SETTINGS,
    QUIT_APP,
    CUSTOM
}

data class TrayMenuItem(
    val label: String,
    val action: TrayAction = TrayAction.CUSTOM,
    val enabled: Boolean = true,
    val checked: Boolean = false,
    val shortcut: String? = null,
    val subItems: List<TrayMenuItem> = emptyList()
) {
    companion object {
        val Separator = TrayMenuItem("", TrayAction.CUSTOM, enabled = false)
    }
}

// ============================================================================
// SYSTEM TRAY INTERFACE
// ============================================================================

interface SystemTray {
    /** Current tray state */
    val state: StateFlow<TrayState>
    
    /** Current menu items */
    val menuItems: MutableStateFlow<List<TrayMenuItem>>
    
    /** Initialize and show tray icon */
    suspend fun initialize(config: TrayConfig): Result<Unit>
    
    /** Update menu items */
    suspend fun updateMenu(items: List<TrayMenuItem>): Result<Unit>
    
    /** Update single menu item */
    suspend fun updateMenuItem(label: String, enabled: Boolean? = null, checked: Boolean? = null): Result<Unit>
    
    /** Show/hide main window */
    suspend fun setWindowVisible(visible: Boolean): Result<Unit>
    
    /** Show notification balloon */
    suspend fun showNotification(title: String, message: String, type: NotificationType = NotificationType.INFO): Result<Unit>
    
    /** Set tooltip */
    suspend fun setTooltip(tooltip: String): Result<Unit>
    
    /** Cleanup and remove tray icon */
    suspend fun shutdown(): Result<Unit>
    
    /** Handle menu action callbacks */
    val onAction: (TrayAction) -> Unit
    
    companion object {
        fun create(config: TrayConfig, onAction: (TrayAction) -> Unit): SystemTray {
            return when (Platform.current) {
                Platform.Type.WINDOWS -> WindowsSystemTray(config, onAction)
                Platform.Type.MACOS -> MacosSystemTray(config, onAction)
                Platform.Type.LINUX -> LinuxSystemTray(config, onAction)
                else -> DummySystemTray(config, onAction)
            }
        }
    }
}

enum class TrayState {
    UNINITIALIZED, INITIALIZING, READY, ERROR
}

enum class NotificationType {
    INFO, WARNING, ERROR, SUCCESS
}

// ============================================================================
// BASE IMPLEMENTATION
// ============================================================================

abstract class BaseSystemTray(
    protected val config: TrayConfig,
    protected val onAction: (TrayAction) -> Unit
) : SystemTray {
    override val state = MutableStateFlow(TrayState.UNINITIALIZED)
    override val menuItems = MutableStateFlow(config.menuItems)
    
    override suspend fun updateMenu(items: List<TrayMenuItem>): Result<Unit> {
        menuItems.value = items
        Result.success(Unit)
    }
    
    override suspend fun updateMenuItem(label: String, enabled: Boolean? = null, checked: Boolean? = null): Result<Unit> {
        val updated = menuItems.value.map { item ->
            if (item.label == label) {
                item.copy(
                    enabled = enabled ?: item.enabled,
                    checked = checked ?: item.checked
                )
            } else item
        }
        menuItems.value = updated
        Result.success(Unit)
    }
    
    override suspend fun setWindowVisible(visible: Boolean): Result<Unit> {
        Result.success(Unit)
    }
    
    override suspend fun showNotification(title: String, message: String, type: NotificationType): Result<Unit> {
        Result.success(Unit)
    }
    
    override suspend fun setTooltip(tooltip: String): Result<Unit> {
        Result.success(Unit)
    }
}

// ============================================================================
// PLATFORM IMPLEMENTATIONS (expect/actual pattern)
// ============================================================================

expect class WindowsSystemTray(config: TrayConfig, onAction: (TrayAction) -> Unit) : BaseSystemTray(config, onAction) {
    override suspend fun initialize(config: TrayConfig): Result<Unit>
    override suspend fun shutdown(): Result<Unit>
    companion object {
        fun isSupported(): Boolean
    }
}

expect class MacosSystemTray(config: TrayConfig, onAction: (TrayAction) -> Unit) : BaseSystemTray(config, onAction) {
    override suspend fun initialize(config: TrayConfig): Result<Unit>
    override suspend fun shutdown(): Result<Unit>
    override suspend fun updateMenu(items: List<TrayMenuItem>): Result<Unit>
    override suspend fun updateMenuItem(label: String, enabled: Boolean? = null, checked: Boolean? = null): Result<Unit>
    override suspend fun showNotification(title: String, message: String, type: NotificationType): Result<Unit>
    companion object {
        fun isSupported(): Boolean
    }
}

expect class LinuxSystemTray(config: TrayConfig, onAction: (TrayAction) -> Unit) : BaseSystemTray(config, onAction) {
    override suspend fun initialize(config: TrayConfig): Result<Unit>
    override suspend fun shutdown(): Result<Unit>
    companion object {
        fun isSupported(): Boolean
    }
}

// JVM fallback for development
actual class JvmSystemTray(actualConfig: TrayConfig, actualOnAction: (TrayAction) -> Unit) : BaseSystemTray(actualConfig, actualOnAction) {
    override suspend fun initialize(config: TrayConfig): Result<Unit> {
        state.value = TrayState.INITIALIZING
        
        return try {
            if (!java.awt.SystemTray.isSupported()) {
                state.value = TrayState.ERROR
                return Result.failure(UnsupportedOperationException("System tray not supported"))
            }
            
            val systemTray = java.awt.SystemTray.getSystemTray()
            
            // Load icon
            val iconImage = try {
                val resource = this::class.java.getResource("/${config.iconResource}")
                if (resource != null) {
                    javax.imageio.ImageIO.read(resource)
                } else {
                    // Create default icon
                    createDefaultIcon()
                }
            } catch (e: Exception) {
                createDefaultIcon()
            }
            
            // Create popup menu
            val popup = java.awt.PopupMenu()
            config.menuItems.forEach { item ->
                if (item.action == TrayAction.CUSTOM && item.label.isBlank()) {
                    popup.addSeparator()
                } else {
                    val menuItem = java.awt.MenuItem(item.label)
                    menuItem.isEnabled = item.enabled
                    menuItem.addActionListener {
                        actualOnAction(item.action)
                    }
                    popup.add(menuItem)
                }
            }
            
            val trayIcon = java.awt.TrayIcon(iconImage, config.tooltip, popup)
            trayIcon.imageAutoSize = true
            
            trayIcon.addActionListener {
                actualOnAction(TrayAction.SHOW_WINDOW)
            }
            
            systemTray.add(trayIcon)
            
            state.value = TrayState.READY
            Result.success(Unit)
        } catch (e: Exception) {
            state.value = TrayState.ERROR
            Result.failure(e)
        }
    }
    
    private fun createDefaultIcon(): java.awt.Image {
        val img = java.awt.image.BufferedImage(32, 32, java.awt.image.BufferedImage.TYPE_INT_ARGB)
        val g = img.graphics
        g.color = java.awt.Color(0x64B5F6)
        g.fillOval(4, 4, 24, 24)
        g.color = java.awt.Color.WHITE
        g.font = java.awt.Font("SansSerif", java.awt.Font.BOLD, 16)
        g.drawString("A", 8, 22)
        g.dispose()
        return img
    }
    
    override suspend fun shutdown(): Result<Unit> {
        try {
            val systemTray = java.awt.SystemTray.getSystemTray()
            systemTray.getTrayIcons().forEach { systemTray.remove(it) }
            state.value = TrayState.UNINITIALIZED
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
    
    override suspend fun showNotification(title: String, message: String, type: NotificationType): Result<Unit> {
        try {
            val systemTray = java.awt.SystemTray.getSystemTray()
            val trayIcons = systemTray.getTrayIcons()
            if (trayIcons.isNotEmpty()) {
                val msgType = when (type) {
                    NotificationType.INFO -> java.awt.TrayIcon.MessageType.INFO
                    NotificationType.WARNING -> java.awt.TrayIcon.MessageType.WARNING
                    NotificationType.ERROR -> java.awt.TrayIcon.MessageType.ERROR
                    NotificationType.SUCCESS -> java.awt.TrayIcon.MessageType.INFO
                }
                trayIcons[0].displayMessage(title, message, msgType)
            }
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
    
    companion object {
        actual fun isSupported(): Boolean = java.awt.SystemTray.isSupported()
    }
}

// Dummy fallback
class DummySystemTray(config: TrayConfig, onAction: (TrayAction) -> Unit) : BaseSystemTray(config, onAction) {
    override suspend fun initialize(config: TrayConfig): Result<Unit> = Result.failure(
        UnsupportedOperationException("System tray not supported on this platform")
    )
    override suspend fun shutdown(): Result<Unit> = Result.success(Unit)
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