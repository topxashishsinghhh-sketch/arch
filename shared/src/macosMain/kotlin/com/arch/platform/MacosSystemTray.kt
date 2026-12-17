package com.arch.platform

import com.arch.system.*
import kotlinx.coroutines.*
import platform.AppKit.*
import platform.Foundation.*
import platform.objc.*
import platform.objc.ObjCRuntime.*

/**
 * macOS Menu Bar (NSStatusItem) Implementation
 * Supports: menu bar icon, dropdown menu, notifications, LSUIElement for dockless mode
 */

actual class MacosSystemTray(actualConfig: TrayConfig, actualOnAction: (TrayAction) -> Unit) : BaseSystemTray(actualConfig, actualOnAction) {
    
    private var statusItem: NSStatusItem? = null
    private var menu: NSMenu? = nil
    private var statusBarButton: NSStatusBarButton? = nil
    
    override suspend fun initialize(config: TrayConfig): Result<Unit> {
        state.value = TrayState.INITIALIZING
        
        return try {
            // Hide dock icon if configured
            if (!config.showDockIcon) {
                hideDockIcon()
            }
            
            // Create status item
            val statusBar = NSStatusBar.systemStatusBar()
            statusItem = statusBar.statusItemWithLength(NSStatusItem.variableLength)
            
            if (statusItem == null) {
                throw Exception("Failed to create status item")
            }
            
            // Configure button
            statusBarButton = statusItem!!.button
            if (statusBarButton != null) {
                // Load icon
                val icon = loadIcon(config.iconResource)
                if (icon != null) {
                    statusBarButton!!.setImage(icon)
                    statusBarButton!!.setImagePosition(NSImage.ImagePosition.ImageOnly)
                }
                
                // Set tooltip
                statusBarButton!!.setToolTip(config.tooltip.nsString)
                
                // Left click action
                statusBarButton!!.setTarget(this)
                statusBarButton!!.setAction(platform.objc.selector("statusItemClicked:"))
            }
            
            // Create menu
            createMenu(config.menuItems)
            statusItem!!.setMenu(menu)
            
            state.value = TrayState.READY
            Result.success(Unit)
        } catch (e: Exception) {
            state.value = TrayState.ERROR
            Result.failure(e)
        }
    }
    
    private fun hideDockIcon() {
        // Transform to accessory app (no dock icon)
        val app = NSApplication.sharedApplication()
        app.setActivationPolicy(NSApplicationActivationPolicyAccessory)
    }
    
    private fun loadIcon(resourceName: String): NSImage? {
        // Try to load from bundle resources
        val bundle = NSBundle.mainBundle()
        val path = bundle.pathForResource(resourceName, ofType = null)
        if (path != null) {
            return NSImage.alloc().initWithContentsOfFile(path)
        }
        
        // Fallback: create template icon programmatically
        return createTemplateIcon()
    }
    
    private fun createTemplateIcon(): NSImage {
        val size = NSSize(18.0, 18.0)
        val image = NSImage.alloc().initWithSize(size)
        image.setTemplate(true)
        image.lockFocus()
        
        // Draw "A" letter as icon
        val attrs = NSMutableDictionary()
        attrs.setObject(NSColor.whiteColor(), forKey = NSForegroundColorAttributeName.nsString)
        attrs.setObject(NSFont.systemFontOfSize(12.0, weight = NSFontWeightBold), forKey = NSFontAttributeName.nsString)
        
        val text = "A".nsString
        val textSize = text.sizeWithAttributes(attrs)
        val x = (size.width - textSize.width) / 2
        val y = (size.height - textSize.height) / 2
        text.drawAtPoint(NSPoint(x, y), withAttributes = attrs)
        
        image.unlockFocus()
        return image
    }
    
    private fun createMenu(items: List<TrayMenuItem>) {
        menu = NSMenu.alloc().init()
        
        items.forEach { item ->
            if (item.action == TrayAction.CUSTOM && item.label.isBlank()) {
                menu!!.addItem(NSMenuItem.separatorItem())
            } else {
                val menuItem = NSMenuItem.alloc().initWithTitle(
                    item.label.nsString,
                    platform.objc.selector("menuItemAction:"),
                    "".nsString
                )
                menuItem.setTarget(this)
                menuItem.setEnabled(item.enabled)
                menuItem.setState(if (item.checked) NSOnState else NSOffState)
                
                // Store action in represented object
                menuItem.setRepresentedObject(item.action.ordinal.nsNumber)
                
                if (item.shortcut != null) {
                    menuItem.setKeyEquivalent(item.shortcut!!.nsString)
                    menuItem.setKeyEquivalentModifierMask(NSEventModifierFlagCommand.rawValue)
                }
                
                menu!!.addItem(menuItem)
            }
        }
    }
    
    @Suppress("UNUSED_PARAMETER")
    fun statusItemClicked(sender: Any?) {
        // Left click - handled by menu automatically
        // Could add custom behavior here
    }
    
    @Suppress("UNUSED_PARAMETER")
    fun menuItemAction(sender: Any?) {
        val menuItem = sender as NSMenuItem
        val actionOrdinal = (menuItem.representedObject() as? NSNumber)?.intValue() ?: -1
        if (actionOrdinal >= 0 && actionOrdinal < TrayAction.values().size) {
            actualOnAction(TrayAction.values()[actionOrdinal])
        }
    }
    
    override suspend fun updateMenu(items: List<TrayMenuItem>): Result<Unit> {
        return withContext(Dispatchers.Main) {
            try {
                menu?.removeAllItems()
                createMenu(items)
                statusItem!!.setMenu(menu)
                menuItems.value = items
                Result.success(Unit)
            } catch (e: Exception) {
                Result.failure(e)
            }
        }
    }
    
    override suspend fun updateMenuItem(label: String, enabled: Boolean? = null, checked: Boolean? = null): Result<Unit> {
        return withContext(Dispatchers.Main) {
            try {
                menu?.items()?.forEach { menuItem ->
                    if (menuItem.title().toString() == label) {
                        if (enabled != null) menuItem.setEnabled(enabled)
                        if (checked != null) menuItem.setState(if (checked) NSOnState else NSOffState)
                    }
                }
                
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
        return withContext(Dispatchers.Main) {
            try {
                val notification = NSUserNotification.alloc().init()
                notification.setTitle(title.nsString)
                notification.setInformativeText(message.nsString)
                
                // Set sound based on type
                when (type) {
                    NotificationType.ERROR -> notification.setSoundName(NSUserNotificationDefaultSoundName)
                    NotificationType.WARNING -> notification.setSoundName(NSUserNotificationDefaultSoundName)
                    else -> notification.setSoundName(NSUserNotificationDefaultSoundName)
                }
                
                NSUserNotificationCenter.defaultUserNotificationCenter().deliverNotification(notification)
                Result.success(Unit)
            } catch (e: Exception) {
                Result.failure(e)
            }
        }
    }
    
    override suspend fun setTooltip(tooltip: String): Result<Unit> {
        return withContext(Dispatchers.Main) {
            try {
                statusBarButton?.setToolTip(tooltip.nsString)
                Result.success(Unit)
            } catch (e: Exception) {
                Result.failure(e)
            }
        }
    }
    
    override suspend fun shutdown(): Result<Unit> {
        return withContext(Dispatchers.Main) {
            try {
                statusItem?.let {
                    NSStatusBar.systemStatusBar().removeStatusItem(it)
                }
                statusItem = null
                menu = null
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