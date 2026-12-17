package com.arch.platform

import com.archai.skydive.ui.main
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Linux-specific entry point and native integration
 * Handles: Wayland/X11 detection, Portal permissions, Desktop entry, Systemd
 */

fun linuxMain() {
    // Detect display server
    val isWayland = isWaylandSession()
    println("Display server: ${if (isWayland) "Wayland" else "X11"}")
    
    // Check portal permissions for Wayland
    if (isWayland) {
        checkPortalPermissions()
    }
    
    // Set up single instance lock
    if (!acquireSingleInstanceLock()) {
        println("Another instance is already running")
        return
    }
    
    // Run Compose app
    main()
}

private fun isWaylandSession(): Boolean {
    val waylandDisplay = System.getenv("WAYLAND_DISPLAY")
    val xdgSessionType = System.getenv("XDG_SESSION_TYPE")
    val xdgCurrentDesktop = System.getenv("XDG_CURRENT_DESKTOP")
    
    return waylandDisplay != null || 
           xdgSessionType?.lowercase() == "wayland" ||
           xdgCurrentDesktop?.lowercase().contains("wayland") == true
}

private fun checkPortalPermissions() {
    // Check xdg-desktop-portal availability
    try {
        val process = ProcessBuilder("dbus-send", "--session", "--dest=org.freedesktop.portal.Desktop",
            "--type=method_call", "--print-reply", "/org/freedesktop/portal/desktop",
            "org.freedesktop.portal.ScreenCast.CreateSession")
            .redirectErrorStream(true)
            .start()
        
        val output = process.inputStream.readBytes().decodeToString()
        val exitCode = process.waitFor()
        
        if (exitCode != 0) {
            println("Warning: xdg-desktop-portal not available or ScreenCast not supported")
            println("Screen capture on Wayland may not work")
        }
    } catch (e: Exception) {
        println("Could not check portal permissions: ${e.message}")
    }
}

private fun acquireSingleInstanceLock(): Boolean {
    // Use a lock file in XDG_RUNTIME_DIR or /tmp
    val runtimeDir = System.getenv("XDG_RUNTIME_DIR") ?: "/tmp"
    val lockFile = java.io.File(runtimeDir, "skydive-replacement.lock")
    
    try {
        val channel = java.nio.channels.FileChannel.open(
            lockFile.toPath(),
            java.nio.file.StandardOpenOption.CREATE,
            java.nio.file.StandardOpenOption.WRITE
        )
        
        val lock = channel.tryLock()
        if (lock == null) {
            println("Could not acquire lock: ${lockFile.absolutePath}")
            return false
        }
        
        // Write PID
        val pid = ProcessHandle.current().pid()
        lockFile.writeText(pid.toString())
        
        // Keep lock until JVM shutdown
        Runtime.getRuntime().addShutdownHook(Thread {
            lock.release()
            channel.close()
            lockFile.delete()
        })
        
        return true
    } catch (e: Exception) {
        println("Could not create lock file: ${e.message}")
        return false
    }
}

// ============================================================================
// LINUX DESKTOP INTEGRATION
// ============================================================================

object LinuxDesktop {
    // .desktop file content for installation
    const val DESKTOP_ENTRY = """
        [Desktop Entry]
        Name=Skydive Replacement
        Comment=Cross-platform screen+voice AI assistant
        Exec=skydive-replacement
        Icon=skydive-replacement
        Terminal=false
        Type=Application
        Categories=Utility;Accessibility;
        Keywords=voice;assistant;screen;ai;
        StartupNotify=true
        """.trimIndent()
    
    // Systemd user service
    const val SYSTEMD_SERVICE = """
        [Unit]
        Description=Skydive Replacement
        After=graphical-session.target
        
        [Service]
        Type=simple
        ExecStart=%h/.local/bin/skydive-replacement
        Restart=on-failure
        RestartSec=5
        Environment=DISPLAY=:0
        Environment=WAYLAND_DISPLAY=%w
        
        [Install]
        WantedBy=default.target
        """.trimIndent()
    
    fun install() {
        // Install .desktop file
        val applicationsDir = java.io.File(System.getProperty("user.home"), ".local/share/applications")
        applicationsDir.mkdirs()
        
        val desktopFile = java.io.File(applicationsDir, "skydive-replacement.desktop")
        desktopFile.writeText(DESKTOP_ENTRY)
        
        // Install systemd user service
        val systemdDir = java.io.File(System.getProperty("user.home"), ".config/systemd/user")
        systemdDir.mkdirs()
        
        val serviceFile = java.io.File(systemdDir, "skydive-replacement.service")
        serviceFile.writeText(SYSTEMD_SERVICE)
        
        // Enable and start
        try {
            ProcessBuilder("systemctl", "--user", "daemon-reload").start().waitFor()
            ProcessBuilder("systemctl", "--user", "enable", "--now", "skydive-replacement").start().waitFor()
        } catch (e: Exception) {
            println("Could not enable systemd service: ${e.message}")
        }
    }
    
    fun uninstall() {
        val desktopFile = java.io.File(System.getProperty("user.home"), ".local/share/applications/skydive-replacement.desktop")
        desktopFile.delete()
        
        val serviceFile = java.io.File(System.getProperty("user.home"), ".config/systemd/user/skydive-replacement.service")
        serviceFile.delete()
        
        try {
            ProcessBuilder("systemctl", "--user", "disable", "--now", "skydive-replacement").start().waitFor()
            ProcessBuilder("systemctl", "--user", "daemon-reload").start().waitFor()
        } catch (e: Exception) {
            // Ignore
        }
    }
}

// ============================================================================
// LINUX NATIVE LIBRARIES
// ============================================================================

/**
 * Required system libraries for Linux:
 * - libpipewire-0.3 (for Wayland screen capture)
 * - libx11, libxext, libxfixes, libxdamage, libxcomposite, libxtst (for X11)
 * - libatspi2 (for accessibility)
 * - libdbus-1 (for portal communication)
 * - libglib-2.0, libgobject-2.0 (for GObject introspection)
 */
object LinuxNativeLibs {
    val REQUIRED_LIBS = listOf(
        "pipewire-0.3",
        "x11",
        "xext",
        "xfixes",
        "xdamage",
        "xcomposite",
        "xtst",
        "atspi",
        "dbus-1",
        "glib-2.0",
        "gobject-2.0"
    )
    
    fun checkDependencies(): List<String> {
        val missing = mutableListOf<String>()
        
        for (lib in REQUIRED_LIBS) {
            try {
                System.loadLibrary(lib)
            } catch (e: UnsatisfiedLinkError) {
                missing.add(lib)
            }
        }
        
        return missing
    }
}
