package com.arch.platform

import com.arch.system.*
import com.sun.jna.*
import com.sun.jna.platform.win32.*
import com.sun.jna.platform.win32.WinDef.*
import com.sun.jna.platform.win32.WinUser.*
import kotlinx.coroutines.*

/**
 * Windows System Tray using Shell_NotifyIcon (native Win32)
 * Supports: custom icons, tooltips, balloon notifications, context menus
 */

actual class WindowsSystemTray(actualConfig: TrayConfig, actualOnAction: (TrayAction) -> Unit) : BaseSystemTray(actualConfig, actualOnAction) {
    
    private val user32 = User32.INSTANCE
    private val shell32 = Shell32.INSTANCE
    private var notifyIconData = NOTIFYICONDATA()
    private var hwnd: HWND? = null
    private var menuHandle: HMENU? = null
    private var windowClassRegistered = false
    private val messageId = WM_USER + 1
    
    override suspend fun initialize(config: TrayConfig): Result<Unit> {
        state.value = TrayState.INITIALIZING
        
        return try {
            // Register window class for receiving messages
            registerWindowClass()
            
            // Create hidden message window
            createMessageWindow()
            
            // Create context menu
            createContextMenu(config.menuItems)
            
            // Setup notify icon
            setupNotifyIcon(config)
            
            state.value = TrayState.READY
            Result.success(Unit)
        } catch (e: Exception) {
            state.value = TrayState.ERROR
            Result.failure(e)
        }
    }
    
    private fun registerWindowClass() {
        val wc = WNDCLASSEX()
        wc.cbSize = wc.size()
        wc.lpfnWndProc = WndProc { hwnd, msg, wParam, lParam ->
            when (msg) {
                messageId -> {
                    val mouseMsg = lParam.loword()
                    when (mouseMsg) {
                        WinUser.WM_RBUTTONUP -> showContextMenu()
                        WinUser.WM_LBUTTONUP -> actualOnAction(TrayAction.SHOW_WINDOW)
                        WinUser.WM_LBUTTONDBLCLK -> actualOnAction(TrayAction.SHOW_WINDOW)
                    }
                }
                WinUser.WM_DESTROY -> {
                    user32.PostQuitMessage(0)
                }
            }
            user32.DefWindowProc(hwnd, msg, wParam, lParam)
        }
        wc.hInstance = Kernel32.INSTANCE.GetModuleHandle(null)
        wc.lpszClassName = "ArchTrayWindowClass"
        wc.hIcon = user32.LoadIcon(null, WinUser.IDI_APPLICATION)
        wc.hCursor = user32.LoadCursor(null, WinUser.IDC_ARROW)
        
        val atom = user32.RegisterClassEx(wc)
        if (atom == 0) {
            throw Exception("Failed to register window class: ${Kernel32.INSTANCE.GetLastError()}")
        }
        windowClassRegistered = true
    }
    
    private fun createMessageWindow() {
        hwnd = user32.CreateWindowEx(
            0,
            "ArchTrayWindowClass",
            "ArchTrayHiddenWindow",
            0,
            0, 0, 0, 0,
            null,
            null,
            Kernel32.INSTANCE.GetModuleHandle(null),
            null
        )
        
        if (hwnd == null) {
            throw Exception("Failed to create message window: ${Kernel32.INSTANCE.GetLastError()}")
        }
    }
    
    private fun createContextMenu(items: List<TrayMenuItem>) {
        menuHandle = user32.CreatePopupMenu()
        
        items.forEachIndexed { index, item ->
            if (item.action == TrayAction.CUSTOM && item.label.isBlank()) {
                user32.AppendMenu(menuHandle!!, WinUser.MF_SEPARATOR, 0, null)
            } else {
                val flags = WinUser.MF_STRING or WinUser.MF_ENABLED
                val finalFlags = if (item.enabled) flags else (flags or WinUser.MF_GRAYED)
                if (item.checked) finalFlags or WinUser.MF_CHECKED else finalFlags
                
                val cmdId = 1000 + index
                user32.AppendMenu(menuHandle!!, finalFlags, cmdId, item.label)
                
                // Store action mapping
                menuActionMap[cmdId] = item.action
            }
        }
    }
    
    private val menuActionMap = mutableMapOf<Int, TrayAction>()
    
    private fun setupNotifyIcon(config: TrayConfig) {
        notifyIconData.cbSize = notifyIconData.size()
        notifyIconData.hWnd = hwnd!!
        notifyIconData.uID = 1
        notifyIconData.uFlags = WinUser.NIF_ICON or WinUser.NIF_MESSAGE or WinUser.NIF_TIP
        notifyIconData.uCallbackMessage = messageId
        
        // Load icon
        notifyIconData.hIcon = loadIcon(config.iconResource)
        
        // Tooltip
        config.tooltip.copyInto(notifyIconData.szTip)
        
        val result = shell32.Shell_NotifyIcon(WinUser.NIM_ADD, notifyIconData)
        if (result == 0) {
            throw Exception("Failed to add tray icon: ${Kernel32.INSTANCE.GetLastError()}")
        }
    }
    
    private fun loadIcon(resourceName: String): HICON {
        // Try to load from resources
        val moduleHandle = Kernel32.INSTANCE.GetModuleHandle(null)
        val iconHandle = user32.LoadImage(
            moduleHandle,
            resourceName,
            WinUser.IMAGE_ICON,
            16, 16,
            WinUser.LR_LOADFROMFILE
        )
        if (iconHandle != null) return iconHandle
        
        // Fallback to default app icon
        return user32.LoadIcon(null, WinUser.IDI_APPLICATION)
    }
    
    private fun showContextMenu() {
        val point = POINT()
        user32.GetCursorPos(point)
        
        // Set foreground window so menu dismisses properly
        user32.SetForegroundWindow(hwnd!!)
        
        val cmd = user32.TrackPopupMenu(
            menuHandle!!,
            WinUser.TPM_RETURNCMD or WinUser.TPM_NONOTIFY or WinUser.TPM_RIGHTBUTTON,
            point.x, point.y, 0, hwnd!!, null
        )
        
        if (cmd > 0) {
            menuActionMap[cmd]?.let { actualOnAction(it) }
        }
        
        user32.PostMessage(hwnd!!, WinUser.WM_NULL, 0, 0)
    }
    
    override suspend fun updateMenu(items: List<TrayMenuItem>): Result<Unit> {
        return withContext(Dispatchers.IO) {
            try {
                // Destroy old menu
                if (menuHandle != null) {
                    user32.DestroyMenu(menuHandle!!)
                }
                
                // Create new menu
                createContextMenu(items)
                menuItems.value = items
                Result.success(Unit)
            } catch (e: Exception) {
                Result.failure(e)
            }
        }
    }
    
    override suspend fun updateMenuItem(label: String, enabled: Boolean? = null, checked: Boolean? = null): Result<Unit> {
        return withContext(Dispatchers.IO) {
            try {
                if (menuHandle != null) {
                    val itemIndex = menuItems.value.indexOfFirst { it.label == label }
                    if (itemIndex >= 0) {
                        val cmdId = 1000 + itemIndex
                        var flags = WinUser.MF_BYCOMMAND
                        
                        if (enabled != null) {
                            if (enabled) flags = flags or WinUser.MF_ENABLED else flags = flags or WinUser.MF_GRAYED
                            user32.EnableMenuItem(menuHandle!!, cmdId, flags)
                        }
                        
                        if (checked != null) {
                            flags = if (checked) WinUser.MF_CHECKED else WinUser.MF_UNCHECKED
                            user32.CheckMenuItem(menuHandle!!, cmdId, flags or WinUser.MF_BYCOMMAND)
                        }
                    }
                }
                
                // Update local state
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
            } catch (e: Exception) {
                Result.failure(e)
            }
        }
    }
    
    override suspend fun showNotification(title: String, message: String, type: NotificationType): Result<Unit> {
        return withContext(Dispatchers.IO) {
            try {
                notifyIconData.dwInfoFlags = when (type) {
                    NotificationType.INFO -> WinUser.NIIF_INFO
                    NotificationType.WARNING -> WinUser.NIIF_WARNING
                    NotificationType.ERROR -> WinUser.NIIF_ERROR
                    NotificationType.SUCCESS -> WinUser.NIIF_INFO
                }
                title.copyInto(notifyIconData.szInfoTitle)
                message.copyInto(notifyIconData.szInfo)
                notifyIconData.uFlags = WinUser.NIF_INFO
                
                val result = shell32.Shell_NotifyIcon(WinUser.NIM_MODIFY, notifyIconData)
                if (result == 0) {
                    Result.failure(Exception("Failed to show notification"))
                } else {
                    Result.success(Unit)
                }
            } catch (e: Exception) {
                Result.failure(e)
            }
        }
    }
    
    override suspend fun setTooltip(tooltip: String): Result<Unit> {
        return withContext(Dispatchers.IO) {
            try {
                tooltip.copyInto(notifyIconData.szTip)
                notifyIconData.uFlags = WinUser.NIF_TIP
                val result = shell32.Shell_NotifyIcon(WinUser.NIM_MODIFY, notifyIconData)
                Result.success(Unit)
            } catch (e: Exception) {
                Result.failure(e)
            }
        }
    }
    
    override suspend fun shutdown(): Result<Unit> {
        return withContext(Dispatchers.IO) {
            try {
                // Remove tray icon
                shell32.Shell_NotifyIcon(WinUser.NIM_DELETE, notifyIconData)
                
                // Destroy menu
                if (menuHandle != null) {
                    user32.DestroyMenu(menuHandle!!)
                }
                
                // Destroy window
                if (hwnd != null) {
                    user32.DestroyWindow(hwnd!!)
                }
                
                // Unregister class
                if (windowClassRegistered) {
                    user32.UnregisterClass("ArchTrayWindowClass", Kernel32.INSTANCE.GetModuleHandle(null))
                }
                
                state.value = TrayState.UNINITIALIZED
                Result.success(Unit)
            } catch (e: Exception) {
                Result.failure(e)
            }
        }
    }
    
    companion object {
        actual fun isSupported(): Boolean = true
    }
}

// JNA WndProc callback
interface WndProc : Callback {
    fun callback(hwnd: HWND, msg: Int, wParam: WPARAM, lParam: LPARAM): LRESULT
}