package com.arch.platform

import com.archai.skydive.ui.main
import platform.Foundation.NSApplication
import platform.Foundation.NSAutoreleasePool
import platform.AppKit.NSApp
import platform.AppKit.NSApplicationActivationPolicyRegular
import platform.objc.ObjCRuntime.*

/**
 * macOS-specific entry point and native integration
 * Handles: App lifecycle, Permissions, Menu bar, Dock
 */

fun macosMain() {
    // Create autorelease pool
    val pool = NSAutoreleasePool.alloc().init()
    
    // Configure app
    val app = NSApplication.sharedApplication()
    app.setActivationPolicy(NSApplicationActivationPolicyRegular)
    
    // Set app delegate for lifecycle events
    app.setDelegate(AppDelegate.alloc().init())
    
    // Run Compose app
    main()
    
    pool.release()
}

class AppDelegate : NSObject() {
    private var sessionStarted = false
    
    @Suppress("UNUSED_PARAMETER")
    fun applicationDidFinishLaunching(notification: Any?) {
        // Request permissions on first launch
        requestPermissionsIfNeeded()
        
        // Start session manager
        if (!sessionStarted) {
            // Session manager would be started from Compose
            sessionStarted = true
        }
    }
    
    fun applicationShouldTerminateAfterLastWindowClosed(sender: Any?): Boolean {
        return true
    }
    
    fun applicationWillTerminate(notification: Any?) {
        // Cleanup
    }
    
    private fun requestPermissionsIfNeeded() {
        // Check and request:
        // - Screen Recording (ScreenCaptureKit)
        // - Accessibility (for input injection)
        // - Microphone (for voice input)
        // - Input Monitoring (for global hotkeys)
    }
}

// ============================================================================
// MACOS PERMISSIONS HELPER
// ============================================================================

object MacosPermissions {
    // Screen Recording
    fun hasScreenRecordingPermission(): Boolean {
        return platform.CoreGraphics.CGPreflightScreenCaptureAccess()
    }
    
    fun requestScreenRecordingPermission(): Boolean {
        return platform.CoreGraphics.CGRequestScreenCaptureAccess()
    }
    
    // Accessibility
    fun hasAccessibilityPermission(): Boolean {
        return platform.Foundation.AXIsProcessTrusted()
    }
    
    fun requestAccessibilityPermission(): Boolean {
        val options = platform.Foundation.NSDictionary.dictionaryWithObject(
            platform.Foundation.NSNumber.numberWithBool(true),
            forKey = platform.Foundation.kAXTrustedCheckOptionPrompt.takeUnretainedValue()
        )
        return platform.Foundation.AXIsProcessTrustedWithOptions(options)
    }
    
    // Microphone
    fun hasMicrophonePermission(): Boolean {
        val status = platform.AVFoundation.AVCaptureDevice.authorizationStatusForMediaType(
            platform.AVFoundation.AVMediaTypeAudio
        )
        return status == platform.AVFoundation.AVAuthorizationStatusAuthorized
    }
    
    fun requestMicrophonePermission(completion: (Boolean) -> Unit) {
        platform.AVFoundation.AVCaptureDevice.requestAccessForMediaType(
            platform.AVFoundation.AVMediaTypeAudio
        ) { granted ->
            completion(granted)
        }
    }
}

// ============================================================================
// MACOS MENU BAR INTEGRATION (Freefall-style)
// ============================================================================

/**
 * For menu-bar only app (like Freefall):
 * - Use LSUIElement = YES in Info.plist
 * - Create NSStatusItem for menu bar icon
 * - Handle popover for commands
 */
object MacosMenuBar {
    private var statusItem: platform.AppKit.NSStatusItem? = null
    private var popover: platform.AppKit.NSPopover? = null
    
    fun setup() {
        val statusBar = platform.AppKit.NSStatusBar.systemStatusBar()
        statusItem = statusBar.statusItemWithLength(platform.AppKit.NSStatusItem.squareLength)
        
        if (statusItem != null) {
            val button = statusItem!!.button
            if (button != null) {
                button.setTitle("🪂") // Or set image
                button.setAction(platform.objc.selector("statusItemClicked:"))
                button.setTarget(this)
            }
            
            // Create popover
            popover = platform.AppKit.NSPopover.alloc().init()
            popover!!.setBehavior(platform.AppKit.NSPopoverBehaviorTransient)
            // popover!!.setContentViewController(...) // Compose view controller
        }
    }
    
    @Suppress("UNUSED_PARAMETER")
    fun statusItemClicked(sender: Any?) {
        // Toggle popover
        if (popover != null && statusItem != null) {
            if (popover!!.isShown()) {
                popover!!.close()
            } else {
                popover!!.showRelativeToRect(
                    statusItem!!.button!!.bounds(),
                    ofView = statusItem!!.button!!,
                    preferredEdge = platform.AppKit.NSMinYEdge
                )
            }
        }
    }
}
