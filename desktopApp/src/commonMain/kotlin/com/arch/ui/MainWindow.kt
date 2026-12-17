package com.arch.ui

import com.archai.skydive.ai.AiConfig
import com.archai.skydive.protocol.Mode
import com.archai.skydive.protocol.WireCommand
import com.archai.skydive.screen.ScreenConfig
import com.archai.skydive.screen.ScreenFrame
import com.archai.skydive.session.SessionConfig
import com.archai.skydive.session.SessionManager
import com.archai.skydive.session.SessionState
import com.archai.skydive.ui.components.CommandPanel
import com.archai.skydive.ui.components.ScreenPreview
import com.archai.skydive.ui.components.SettingsDialog
import com.archai.skydive.ui.components.StatusIndicator
import com.archai.skydive.ui.theme.SkydiveTheme
import com.archai.skydive.voice.VoiceConfig
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.flow.collectAsStateWithLifecycle
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle

// ============================================================================
// MAIN WINDOW
// ============================================================================

@Composable
fun MainWindow(
    sessionManager: SessionManager,
    onClose: () -> Unit
) {
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    
    // Collect state from session manager
    val state by sessionManager.sessionState.collectAsStateWithLifecycle()
    val status by sessionManager.sessionStatus.collectAsStateWithLifecycle()
    val mode by sessionManager.mode.collectAsStateWithLifecycle()
    val commands by sessionManager.commands.collectAsStateWithLifecycle()
    val currentTask by sessionManager.task.collectAsStateWithLifecycle()
    val frame by sessionManager.screenFrames.collectAsStateWithLifecycle()
    val confirmations by sessionManager.confirmations.collectAsStateWithLifecycle()
    val isListening by sessionManager.voiceState.collectAsStateWithLifecycle()
    val isConnected by sessionManager.sessionStatus.map { it.state == SessionState.RUNNING }.collectAsStateWithLifecycle()
    val error by sessionManager.sessionStatus.map { it.error }.collectAsStateWithLifecycle()
    
    // Settings dialog state
    var settingsOpen by remember { mutableStateOf(false) }
    
    // Show error snackbar
    LaunchedEffect(error) {
        error?.let { msg ->
            snackbarHostState.showSnackbar(
                message = msg,
                actionLabel = "Dismiss",
                duration = SnackbarDuration.Indefinite
            )
        }
    }
    
    // Handle confirmations
    LaunchedEffect(confirmations) {
        confirmations?.let { confirmation ->
            // Could show a confirmation dialog here
            // For now, auto-deny in dry-run/guide
            if (mode in setOf(Mode.DRY_RUN, Mode.GUIDE)) {
                scope.launch { sessionManager.replyConfirmation(confirmation.confirmId, false) }
            }
        }
    }
    
    Scaffold(
        modifier = Modifier.fillMaxSize(),
        topBar = {
            StatusIndicator(
                state = state,
                mode = mode,
                isListening = isListening,
                isConnected = isConnected,
                onSettingsClick = { settingsOpen = true },
                onModeClick = { cycleMode() },
                modifier = Modifier.fillMaxWidth()
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .background(com.archai.skydive.ui.theme.MaterialTheme.colorScheme.background)
        ) {
            Column(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(0.dp)
            ) {
                // Screen preview (top portion)
                ScreenPreview(
                    frame = frame,
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(0.6f)
                )
                
                // Command panel (bottom portion)
                CommandPanel(
                    mode = mode,
                    state = state,
                    pendingCommands = commands,
                    currentTask = currentTask,
                    onTextInput = { text -> scope.launch { sessionManager.sendUserInput(text) } },
                    onVoiceToggle = { scope.launch { toggleVoice() } },
                    onStopClick = { scope.launch { sessionManager.stop() } },
                    onPauseClick = { scope.launch { sessionManager.pause() } },
                    onResumeClick = { scope.launch { sessionManager.resume() } },
                    isListening = isListening,
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(0.4f)
                )
            }
            
            // Settings dialog overlay
            SettingsDialog(
                isOpen = settingsOpen,
                onDismiss = { settingsOpen = false },
                sessionConfig = SessionConfigUiState(
                    brainUrl = "ws://127.0.0.1:8765/v1/session",
                    autoConnect = true,
                    initialMode = mode,
                    requireConfirmation = true
                ),
                onConfigChange = { newConfig ->
                    // Apply settings
                    applySettings(newConfig)
                }
            )
        }
    }
    
    // Helper functions
    fun cycleMode() {
        val modes = listOf(Mode.DRY_RUN, Mode.BACKGROUND, Mode.DRIVE, Mode.GUIDE)
        val currentIndex = modes.indexOf(mode)
        val nextIndex = (currentIndex + 1) % modes.size
        scope.launch { sessionManager.setMode(modes[nextIndex]) }
    }
    
    fun toggleVoice() {
        if (isListening) {
            scope.launch { sessionManager.releasePushToTalk() }
        } else {
            scope.launch { sessionManager.pushToTalk() }
        }
    }
    
    fun applySettings(config: SessionConfigUiState) {
        // Apply settings to session manager
        // This would update the underlying config objects
    }
}

// ============================================================================
// UI STATE FOR SETTINGS
// ============================================================================

@kotlinx.serialization.Serializable
data class SessionConfigUiState(
    val brainUrl: String,
    val autoConnect: Boolean,
    val initialMode: Mode,
    val requireConfirmation: Boolean
) {
    // Additional fields would be added for full settings
}

// ============================================================================
// APP ENTRY POINT
// ============================================================================

@Composable
fun App() {
    val sessionManager = remember {
        val config = SessionConfig(
            brainUrl = "ws://127.0.0.1:8765/v1/session",
            screenConfig = ScreenConfig(),
            inputConfig = com.archai.skydive.input.InputConfig(),
            voiceConfig = VoiceConfig(),
            aiConfig = AiConfig()
        )
        SessionManager(config)
    }
    
    val lifecycleOwner = androidx.compose.ui.platform.LocalLifecycleOwner.current
    
    // Auto-start session on app launch
    val started by remember { mutableStateOf(false) }
    if (!started) {
        androidx.compose.runtime.LaunchedEffect(Unit) {
            sessionManager.start()
            started = true
        }
    }
    
    // Cleanup on dispose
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
