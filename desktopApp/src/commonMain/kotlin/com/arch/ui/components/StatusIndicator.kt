package com.arch.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material.icons.filled.WifiOff
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.filled.Error
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.archai.skydive.protocol.Mode
import com.archai.skydive.session.SessionState
import com.archai.skydive.ui.theme.ModeColor
import com.archai.skydive.ui.theme.SkydiveColors
import com.archai.skydive.ui.theme.StateColor
import com.archai.skydive.ui.theme.Typography

// ============================================================================
// STATUS INDICATOR
// ============================================================================

@Composable
fun StatusIndicator(
    state: SessionState,
    mode: Mode,
    isListening: Boolean = false,
    isConnected: Boolean = false,
    onSettingsClick: () -> Unit = {},
    onModeClick: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(48.dp)
            .padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        // Left: Connection status + Mode
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Connection dot
            Box(
                modifier = Modifier.size(10.dp)
                    .background(
                        StateColor(state),
                        RoundedCornerShape(5.dp)
                    )
            )
            
            Text(
                text = state.name,
                style = Typography.bodyMedium,
                color = StateColor(state),
                fontWeight = FontWeight.Medium
            )
            
            // Mode pill
            ModePill(mode = mode, onClick = onModeClick)
            
            // Listening indicator
            if (isListening) {
                ListeningIndicator()
            }
        }
        
        // Right: Controls
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            // Mic toggle
            IconButton(onClick = { /* Toggle mic */ }) {
                Icon(
                    imageVector = if (isListening) Icons.Default.Mic else Icons.Default.MicOff,
                    contentDescription = if (isListening) "Listening" : "Microphone off",
                    tint = if (isListening) SkydiveColors.Connected else SkydiveColors.Disconnected
                )
            }
            
            // Settings
            IconButton(onClick = onSettingsClick) {
                Icon(
                    imageVector = Icons.Default.Settings,
                    contentDescription = "Settings"
                )
            }
        }
    }
}

@Composable
fun ModePill(
    mode: Mode,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    androidx.compose.material3.Surface(
        modifier = modifier
            .fillMaxHeight()
            .padding(vertical = 4.dp)
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(16.dp),
        color = ModeColor(mode).copy(alpha = 0.2f),
        border = androidx.compose.ui.graphics.BorderStroke(1.dp, ModeColor(mode))
    ) {
        Text(
            text = mode.name.uppercase(),
            style = Typography.labelSmall,
            color = ModeColor(mode),
            fontWeight = FontWeight.Bold
        )
    }
}

@Composable
fun ListeningIndicator(
    modifier: Modifier = Modifier
) {
    var animated by remember { mutableStateOf(false) }
    
    androidx.compose.animation.animateFloatAsState(
        targetValue = if (animated) 1f else 0.5f,
        animationSpec = androidx.compose.animation.infiniteRepeatable(
            animation = androidx.compose.animation.tween(1000),
            repeatMode = androidx.compose.animation.RepeatMode.Reverse
        )
    ).value.also { animated = it }
    
    Box(
        modifier = modifier
            .size(12.dp)
            .background(
                SkydiveColors.Connected.copy(alpha = animated),
                RoundedCornerShape(6.dp)
            )
    )
}

// ============================================================================
// TOP APP BAR
// ============================================================================

@Composable
fun SkydiveTopAppBar(
    state: SessionState,
    mode: Mode,
    isListening: Boolean,
    isConnected: Boolean,
    onSettingsClick: () -> Unit,
    onModeClick: () -> Unit,
    onMicClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    TopAppBar(
        modifier = modifier,
        title = {
            StatusIndicator(
                state = state,
                mode = mode,
                isListening = isListening,
                isConnected = isConnected,
                onSettingsClick = onSettingsClick,
                onModeClick = onModeClick
            )
        },
        colors = TopAppBarDefaults.topAppBarColors(
            containerColor = com.archai.skydive.ui.theme.SkydiveColors.OverlayCard,
            titleContentColor = com.archai.skydive.ui.theme.MaterialTheme.colorScheme.onSurface
        )
    )
}
