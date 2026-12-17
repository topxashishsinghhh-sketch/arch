package com.arch.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Send
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material.icons.filled.VoiceOverOff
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
import com.archai.skydive.protocol.Mode
import com.archai.skydive.protocol.WireCommand
import com.archai.skydive.session.SessionState
import com.archai.skydive.ui.theme.ModeColor
import com.archai.skydive.ui.theme.SkydiveColors
import com.archai.skydive.ui.theme.Typography

// ============================================================================
// COMMAND PANEL
// ============================================================================

@Composable
fun CommandPanel(
    mode: Mode,
    state: SessionState,
    pendingCommands: List<WireCommand>,
    currentTask: String?,
    onTextInput: (String) -> Unit,
    onVoiceToggle: () -> Unit,
    onStopClick: () -> Unit,
    onPauseClick: () -> Unit,
    onResumeClick: () -> Unit,
    isListening: Boolean,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Current task
        currentTask?.let { task ->
            TaskCard(task = task, state = state)
        }
        
        // Pending commands
        if (pendingCommands.isNotEmpty()) {
            CommandsList(commands = pendingCommands)
        }
        
        // Input area
        InputArea(
            mode = mode,
            state = state,
            onTextInput = onTextInput,
            onVoiceToggle = onVoiceToggle,
            onStopClick = onStopClick,
            onPauseClick = onPauseClick,
            onResumeClick = onResumeClick,
            isListening = isListening
        )
    }
}

@Composable
fun TaskCard(
    task: String,
    state: SessionState,
    modifier: Modifier = Modifier
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        colors = androidx.compose.material3.CardDefaults.cardColors(
            containerColor = com.archai.skydive.ui.theme.MaterialTheme.colorScheme.surfaceVariant
        )
    ) {
        Row(
            modifier = Modifier.padding(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // State indicator
            Box(
                modifier = Modifier.size(12.dp)
                    .background(
                        com.archai.skydive.ui.theme.StateColor(state),
                        RoundedCornerShape(6.dp)
                    )
            )
            
            androidx.compose.foundation.layout.Spacer(Modifier.width(12.dp))
            
            Text(
                text = task,
                style = Typography.bodyMedium,
                maxLines = 2,
                overflow = androidx.compose.ui.text.TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
fun CommandsList(
    commands: List<WireCommand>,
    modifier: Modifier = Modifier
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        colors = androidx.compose.material3.CardDefaults.cardColors(
            containerColor = com.archai.skydive.ui.theme.MaterialTheme.colorScheme.surfaceVariant
        )
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = "Pending Commands (${commands.size})",
                style = Typography.titleSmall,
                fontWeight = FontWeight.Bold
            )
            
            androidx.compose.foundation.lazy.LazyColumn(
                modifier = Modifier.fillMaxWidth().height(150.dp)
            ) {
                items(commands) { cmd ->
                    CommandRow(command = cmd)
                }
            }
        }
    }
}

@Composable
fun CommandRow(
    command: WireCommand,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp, horizontal = 8.dp)
            .background(
                com.archai.skydive.ui.theme.MaterialTheme.colorScheme.surface,
                RoundedCornerShape(8.dp)
            ),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // Sequence number
        Text(
            text = "#${command.seq ?: 0}",
            style = Typography.labelSmall,
            color = com.archai.skydive.ui.theme.MaterialTheme.colorScheme.onSurfaceVariant
        )
        
        androidx.compose.foundation.layout.Spacer(Modifier.width(8.dp))
        
        // Command line
        Text(
            text = command.line,
            style = Typography.bodySmall,
            maxLines = 1,
            overflow = androidx.compose.ui.text.TextOverflow.Ellipsis
        )
        
        androidx.compose.foundation.layout.Spacer(Modifier.width(8.dp))
        
        // Mode indicator
        Box(
            modifier = Modifier
                .width(8.dp)
                .height(8.dp)
                .background(
                    com.archai.skydive.ui.theme.ModeColor(command.mode ?: com.archai.skydive.protocol.Mode.DRY_RUN),
                    RoundedCornerShape(4.dp)
                )
        )
    }
}

// ============================================================================
// INPUT AREA
// ============================================================================

@Composable
fun InputArea(
    mode: Mode,
    state: SessionState,
    onTextInput: (String) -> Unit,
    onVoiceToggle: () -> Unit,
    onStopClick: () -> Unit,
    onPauseClick: () -> Unit,
    onResumeClick: () -> Unit,
    isListening: Boolean,
    modifier: Modifier = Modifier
) {
    val isRunning = state == SessionState.RUNNING
    val isPaused = state == SessionState.PAUSED
    
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // Text input
        var text by remember { mutableStateOf("") }
        
        androidx.compose.material3.TextField(
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp),
            value = text,
            onValueChange = { text = it },
            label = { Text("Type a command... (Enter to send)") },
            placeholder = { Text("e.g., scroll down, click, open Safari") },
            singleLine = true,
            keyboardOptions = androidx.compose.ui.text.input.KeyboardOptions(
                imeAction = androidx.compose.ui.text.input.ImeAction.Done
            ),
            keyboardActions = androidx.compose.ui.text.input.KeyboardActions(
                onDone = {
                    if (text.isNotBlank()) {
                        onTextInput(text)
                        text = ""
                    }
                }
            ),
            enabled = isRunning,
            colors = androidx.compose.material3.TextFieldDefaults.textFieldColors(
                containerColor = com.archai.skydive.ui.theme.MaterialTheme.colorScheme.surface,
                focusedContainerColor = com.archai.skydive.ui.theme.MaterialTheme.colorScheme.surface
            )
        )
        
        // Voice button
        Button(
            onClick = onVoiceToggle,
            modifier = Modifier.height(48.dp).width(48.dp),
            enabled = isRunning,
            colors = androidx.compose.material3.ButtonDefaults.buttonColors(
                containerColor = if (isListening) SkydiveColors.Connected else com.archai.skydive.ui.theme.MaterialTheme.colorScheme.primaryContainer
            )
        ) {
            Icon(
                imageVector = if (isListening) Icons.Default.Stop else Icons.Default.Mic,
                contentDescription = if (isListening) "Stop listening" : "Start voice input",
                tint = if (isListening) Color.White else com.archai.skydive.ui.theme.MaterialTheme.colorScheme.onPrimaryContainer
            )
        }
        
        // Control buttons
        if (isRunning) {
            if (!isPaused) {
                Button(
                    onClick = onPauseClick,
                    modifier = Modifier.height(48.dp).width(48.dp),
                    colors = androidx.compose.material3.ButtonDefaults.buttonColors(
                        containerColor = SkydiveColors.Warning
                    )
                ) {
                    Icon(
                        imageVector = Icons.Default.Pause,
                        contentDescription = "Pause",
                        tint = Color.White
                    )
                }
            } else {
                Button(
                    onClick = onResumeClick,
                    modifier = Modifier.height(48.dp).width(48.dp),
                    colors = androidx.compose.material3.ButtonDefaults.buttonColors(
                        containerColor = SkydiveColors.Connected
                    )
                ) {
                    Icon(
                        imageVector = Icons.Default.PlayArrow,
                        contentDescription = "Resume",
                        tint = Color.White
                    )
                }
            }
            
            Button(
                onClick = onStopClick,
                modifier = Modifier.height(48.dp).width(48.dp),
                colors = androidx.compose.material3.ButtonDefaults.buttonColors(
                    containerColor = SkydiveColors.Error
                )
            ) {
                Icon(
                    imageVector = Icons.Default.Stop,
                    contentDescription = "Stop",
                    tint = Color.White
                )
            }
        }
    }
}

// ============================================================================
// MODE SELECTOR
// ============================================================================

@Composable
fun ModeSelector(
    currentMode: Mode,
    onModeChange: (Mode) -> Unit,
    modifier: Modifier = Modifier
) {
    val modes = listOf(
        Mode.DRY_RUN,
        Mode.BACKGROUND,
        Mode.DRIVE,
        Mode.GUIDE
    )
    
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        modes.forEach { mode ->
            val isSelected = mode == currentMode
            val color = ModeColor(mode)
            
            androidx.compose.material3.Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(80.dp)
                    .clickable { onModeChange(mode) }
                    .weight(1f),
                shape = RoundedCornerShape(12.dp),
                color = if (isSelected) color.copy(alpha = 0.2f) else com.archai.skydive.ui.theme.MaterialTheme.colorScheme.surfaceVariant,
                border = if (isSelected) 
                    androidx.compose.ui.graphics.BorderStroke(2.dp, color) 
                else 
                    androidx.compose.ui.graphics.BorderStroke(1.dp, com.archai.skydive.ui.theme.MaterialTheme.colorScheme.outlineVariant)
            ) {
                Column(
                    modifier = Modifier.fillMaxSize().padding(16.dp),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = mode.name.uppercase(),
                        style = Typography.titleMedium,
                        color = if (isSelected) color else com.archai.skydive.ui.theme.MaterialTheme.colorScheme.onSurfaceVariant,
                        fontWeight = FontWeight.Bold
                    )
                    
                    androidx.compose.foundation.layout.Spacer(Modifier.height(4.dp))
                    
                    Text(
                        text = modeDescription(mode),
                        style = Typography.bodySmall,
                        color = com.archai.skydive.ui.theme.MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = androidx.compose.ui.text.TextAlign.Center,
                        maxLines = 2
                    )
                }
            }
        }
    }
}

private fun modeDescription(mode: Mode): String {
    return when (mode) {
        Mode.DRY_RUN -> "Simulates actions, shows what would happen"
        Mode.BACKGROUND -> "Acts in target app, your mouse stays put"
        Mode.DRIVE -> "Uses real mouse/keyboard, you can take over"
        Mode.GUIDE -> "Explains & points, never clicks or types"
    }
}
