package com.arch.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.ExperimentalComposeUiApi
import androidx.compose.ui.window.Application
import androidx.compose.ui.window.Window
import com.archai.skydive.ui.MainWindow
import com.archai.skydive.session.SessionManager
import com.archai.skydive.session.SessionConfig
import com.archai.skydive.screen.ScreenConfig
import com.archai.skydive.input.InputConfig
import com.archai.skydive.voice.VoiceConfig
import com.archai.skydive.ai.AiConfig

/**
 * Desktop Application Entry Point
 * Uses Compose Multiplatform for native desktop UI
 */

@OptIn(
    ExperimentalComposeUiApi::class,
    ExperimentalFoundationApi::class,
    ExperimentalMaterial3Api::class
)
fun main() = Application {
    val sessionManager = SessionManager(
        SessionConfig(
            brainUrl = "ws://127.0.0.1:8765/v1/session",
            screenConfig = ScreenConfig(),
            inputConfig = InputConfig(),
            voiceConfig = VoiceConfig(),
            aiConfig = AiConfig()
        )
    )
    
    Window(
        title = "Skydive Replacement",
        width = 1200,
        height = 800,
        minWidth = 800,
        minHeight = 600,
        isResizable = true
    ) {
        AppContent(sessionManager)
    }
}

@Composable
fun AppContent(sessionManager: SessionManager) {
    // Auto-start session
    val started by remember { mutableStateOf(false) }
    if (!started) {
        androidx.compose.runtime.LaunchedEffect(Unit) {
            sessionManager.start()
            started = true
        }
    }
    
    // Cleanup on dispose
    val lifecycleOwner = androidx.compose.ui.platform.LocalLifecycleOwner.current
    androidx.compose.runtime.DisposableEffect(lifecycleOwner.lifecycle) {
        onDispose {
            sessionManager.stop()
            sessionManager.shutdown()
        }
    }
    
    SkydiveTheme {
        MainWindow(
            sessionManager = sessionManager,
            onClose = { /* Handle close */ }
        )
    }
}
