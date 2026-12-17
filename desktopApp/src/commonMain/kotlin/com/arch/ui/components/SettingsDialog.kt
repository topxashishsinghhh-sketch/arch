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
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MenuAnchorType
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Monitor
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Settings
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
import com.archai.skydive.ai.AiConfig
import com.archai.skydive.ai.AiProvider
import com.archai.skydive.protocol.Mode
import com.archai.skydive.screen.ScreenConfig
import com.archai.skydive.ui.theme.MaterialTheme
import com.archai.skydive.ui.theme.SkydiveColors
import com.archai.skydive.ui.theme.Typography
import com.archai.skydive.voice.VoiceConfig
import com.archai.skydive.voice.SttProvider
import com.archai.skydive.voice.TtsProvider

// ============================================================================
// SETTINGS DIALOG
// ============================================================================

@Composable
fun SettingsDialog(
    isOpen: Boolean,
    onDismiss: () -> Unit,
    sessionConfig: SessionConfigUiState,
    onConfigChange: (SessionConfigUiState) -> Unit
) {
    if (!isOpen) return
    
    androidx.compose.material3.Dialog(
        onDismissRequest = onDismiss,
        properties = androidx.compose.ui.window.DialogProperties(
            usePlatformDefaultWidth = false
        )
    ) {
        Card(
            modifier = Modifier
                .width(600.dp)
                .height(700.dp)
                .padding(24.dp),
            colors = androidx.compose.material3.CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surface
            )
        ) {
            Column(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(24.dp)
            ) {
                // Header
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Settings",
                        style = Typography.headlineMedium,
                        fontWeight = FontWeight.Bold
                    )
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Default.Close, contentDescription = "Close")
                    }
                }
                
                // Tabs
                SettingsTabs(
                    selectedTab = sessionConfig.selectedTab,
                    onTabChange = { tab -> onConfigChange(sessionConfig.copy(selectedTab = tab)) }
                )
                
                // Content
                androidx.compose.foundation.layout.Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(top = 8.dp)
                ) {
                    when (sessionConfig.selectedTab) {
                        SettingsTab.GENERAL -> GeneralSettings(
                            config = sessionConfig,
                            onChange = onConfigChange
                        )
                        SettingsTab.SCREEN -> ScreenSettings(
                            config = sessionConfig,
                            onChange = onConfigChange
                        )
                        SettingsTab.VOICE -> VoiceSettings(
                            config = sessionConfig,
                            onChange = onConfigChange
                        )
                        SettingsTab.AI -> AiSettings(
                            config = sessionConfig,
                            onChange = onConfigChange
                        )
                        SettingsTab.ADVANCED -> AdvancedSettings(
                            config = sessionConfig,
                            onChange = onConfigChange
                        )
                    }
                }
                
                // Footer
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Button(onClick = onDismiss) {
                        Text("Cancel")
                    }
                    androidx.compose.foundation.layout.Spacer(Modifier.width(8.dp))
                    Button(
                        onClick = { onConfigChange(sessionConfig.copy(saved = true)); onDismiss() },
                        colors = androidx.compose.material3.ButtonDefaults.buttonColors(
                            containerColor = SkydiveColors.Connected
                        )
                    ) {
                        Icon(Icons.Default.Save, contentDescription = "Save")
                        androidx.compose.foundation.layout.Spacer(Modifier.width(8.dp))
                        Text("Save")
                    }
                }
            }
        }
    }
}

// ============================================================================
// SETTINGS TABS
// ============================================================================

enum class SettingsTab { GENERAL, SCREEN, VOICE, AI, ADVANCED }

@Composable
fun SettingsTabs(
    selectedTab: SettingsTab,
    onTabChange: (SettingsTab) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        SettingsTab.values().forEach { tab ->
            val isSelected = tab == selectedTab
            androidx.compose.material3.SegmentedButton(
                selected = isSelected,
                onClick = { onTabChange(tab) },
                modifier = Modifier.weight(1f),
                single = true
            ) {
                Text(tab.name.capitalize(), style = Typography.labelMedium)
            }
        }
    }
}

// ============================================================================
// UI STATE
// ============================================================================

@kotlinx.serialization.Serializable
data class SessionConfigUiState(
    val selectedTab: SettingsTab = SettingsTab.GENERAL,
    val saved: Boolean = false,
    
    // General
    val brainUrl: String = "ws://127.0.0.1:8765/v1/session",
    val autoConnect: Boolean = true,
    val initialMode: Mode = Mode.DRY_RUN,
    val requireConfirmation: Boolean = true,
    
    // Screen
    val targetFps: Int = 30,
    val maxFrameWidth: Int = 1920,
    val jpegQuality: Int = 75,
    val captureCursor: Boolean = true,
    
    // Voice
    val enableVoice: Boolean = true,
    val sttProvider: SttProvider = SttProvider.LOCAL_WHISPER,
    val ttsProvider: TtsProvider = TtsProvider.SYSTEM,
    val language: String = "en",
    val wakeWord: String = "hey assistant",
    val enableWakeWord: Boolean = false,
    val vadThreshold: Float = 0.5f,
    
    // AI
    val aiProvider: AiProvider = AiProvider.OPENAI,
    val aiModel: String = "gpt-4o",
    val aiApiKey: String = "",
    val aiBaseUrl: String = "",
    val aiTemperature: Double = 0.0,
    val deciderProvider: AiProvider = AiProvider.OPENAI,
    val deciderModel: String = "gpt-4o-mini",
    val deciderApiKey: String = "",
    
    // Advanced
    val frameChangeThreshold: Double = 0.01,
    val logLevel: String = "INFO"
)

// ============================================================================
// SETTINGS PANELS
// ============================================================================

@Composable
fun GeneralSettings(
    config: SessionConfigUiState,
    onChange: (SessionConfigUiState) -> Unit
) {
    Column(
        modifier = Modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        SectionTitle("Connection")
        
        LabeledTextField(
            label = "Brain WebSocket URL",
            value = config.brainUrl,
            onValueChange = { onChange(config.copy(brainUrl = it)) },
            placeholder = "ws://127.0.0.1:8765/v1/session"
        )
        
        LabeledSwitch(
            label = "Auto-connect to brain on startup",
            checked = config.autoConnect,
            onCheckedChange = { onChange(config.copy(autoConnect = it)) }
        )
        
        SectionTitle("Session")
        
        LabeledDropdown(
            label = "Initial Mode",
            value = config.initialMode,
            options = Mode.values(),
            onValueChange = { onChange(config.copy(initialMode = it)) }
        )
        
        LabeledSwitch(
            label = "Require confirmation for dangerous actions",
            checked = config.requireConfirmation,
            onCheckedChange = { onChange(config.copy(requireConfirmation = it)) }
        )
    }
}

@Composable
fun ScreenSettings(
    config: SessionConfigUiState,
    onChange: (SessionConfigUiState) -> Unit
) {
    Column(
        modifier = Modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        SectionTitle("Capture")
        
        LabeledSlider(
            label = "Target FPS: ${config.targetFps}",
            value = config.targetFps.toFloat(),
            range = 1f..60f,
            onValueChange = { onChange(config.copy(targetFps = it.toInt())) }
        )
        
        LabeledSlider(
            label = "Max Frame Width: ${config.maxFrameWidth}px",
            value = config.maxFrameWidth.toFloat(),
            range = 320f..3840f,
            onValueChange = { onChange(config.copy(maxFrameWidth = it.toInt())) }
        )
        
        LabeledSlider(
            label = "JPEG Quality: ${config.jpegQuality}%",
            value = config.jpegQuality.toFloat(),
            range = 10f..100f,
            onValueChange = { onChange(config.copy(jpegQuality = it.toInt())) }
        )
        
        LabeledSwitch(
            label = "Capture mouse cursor",
            checked = config.captureCursor,
            onCheckedChange = { onChange(config.copy(captureCursor = it)) }
        )
        
        SectionTitle("Performance")
        
        LabeledSlider(
            label = "Frame Change Threshold: ${"%.2f".format(config.frameChangeThreshold * 100)}%",
            value = (config.frameChangeThreshold * 100f),
            range = 0.1f..50f,
            onValueChange = { onChange(config.copy(frameChangeThreshold = it / 100f)) }
        )
    }
}

@Composable
fun VoiceSettings(
    config: SessionConfigUiState,
    onChange: (SessionConfigUiState) -> Unit
) {
    Column(
        modifier = Modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        SectionTitle("Speech Recognition")
        
        LabeledSwitch(
            label = "Enable voice input",
            checked = config.enableVoice,
            onCheckedChange = { onChange(config.copy(enableVoice = it)) }
        )
        
        LabeledDropdown(
            label = "STT Provider",
            value = config.sttProvider,
            options = SttProvider.values(),
            onValueChange = { onChange(config.copy(sttProvider = it)) }
        )
        
        LabeledDropdown(
            label = "TTS Provider",
            value = config.ttsProvider,
            options = TtsProvider.values(),
            onValueChange = { onChange(config.copy(ttsProvider = it)) }
        )
        
        LabeledTextField(
            label = "Language",
            value = config.language,
            onValueChange = { onChange(config.copy(language = it)) },
            placeholder = "en"
        )
        
        SectionTitle("Wake Word")
        
        LabeledSwitch(
            label = "Enable wake word detection",
            checked = config.enableWakeWord,
            onCheckedChange = { onChange(config.copy(enableWakeWord = it)) }
        )
        
        LabeledTextField(
            label = "Wake Word",
            value = config.wakeWord,
            onValueChange = { onChange(config.copy(wakeWord = it)) },
            placeholder = "hey assistant",
            enabled = config.enableWakeWord
        )
        
        LabeledSlider(
            label = "VAD Threshold: ${"%.0f".format(config.vadThreshold * 100)}%",
            value = config.vadThreshold * 100f,
            range = 10f..90f,
            onValueChange = { onChange(config.copy(vadThreshold = it / 100f)) }
        )
    }
}

@Composable
fun AiSettings(
    config: SessionConfigUiState,
    onChange: (SessionConfigUiState) -> Unit
) {
    Column(
        modifier = Modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        SectionTitle("Planner Model")
        
        LabeledDropdown(
            label = "Provider",
            value = config.aiProvider,
            options = AiProvider.values(),
            onValueChange = { onChange(config.copy(aiProvider = it)) }
        )
        
        LabeledTextField(
            label = "Model",
            value = config.aiModel,
            onValueChange = { onChange(config.copy(aiModel = it)) },
            placeholder = "gpt-4o"
        )
        
        LabeledTextField(
            label = "API Key",
            value = config.aiApiKey,
            onValueChange = { onChange(config.copy(aiApiKey = it)) },
            placeholder = "Enter API key",
            isPassword = true
        )
        
        LabeledTextField(
            label = "Base URL (optional)",
            value = config.aiBaseUrl,
            onValueChange = { onChange(config.copy(aiBaseUrl = it)) },
            placeholder = "https://api.openai.com"
        )
        
        LabeledSlider(
            label = "Temperature: ${"%.1f".format(config.aiTemperature)}",
            value = config.aiTemperature.toFloat(),
            range = 0f..2f,
            onValueChange = { onChange(config.copy(aiTemperature = it.toDouble())) }
        )
        
        SectionTitle("Decider Model (Safety Gate)")
        
        LabeledDropdown(
            label = "Provider",
            value = config.deciderProvider,
            options = AiProvider.values(),
            onValueChange = { onChange(config.copy(deciderProvider = it)) }
        )
        
        LabeledTextField(
            label = "Model",
            value = config.deciderModel,
            onValueChange = { onChange(config.copy(deciderModel = it)) },
            placeholder = "gpt-4o-mini"
        )
        
        LabeledTextField(
            label = "API Key",
            value = config.deciderApiKey,
            onValueChange = { onChange(config.copy(deciderApiKey = it)) },
            placeholder = "Enter API key",
            isPassword = true
        )
    }
}

@Composable
fun AdvancedSettings(
    config: SessionConfigUiState,
    onChange: (SessionConfigUiState) -> Unit
) {
    Column(
        modifier = Modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        SectionTitle("Logging")
        
        LabeledDropdown(
            label = "Log Level",
            value = config.logLevel,
            options = listOf("DEBUG", "INFO", "WARN", "ERROR"),
            onValueChange = { onChange(config.copy(logLevel = it)) }
        )
        
        SectionTitle("Debug")
        
        LabeledSwitch(
            label = "Show debug overlay",
            checked = false,
            onCheckedChange = { /* TODO */ }
        )
        
        LabeledSwitch(
            label = "Dump frames to disk",
            checked = false,
            onCheckedChange = { /* TODO */ }
        )
    }
}

// ============================================================================
// SETTING COMPONENTS
// ============================================================================

@Composable
fun SectionTitle(text: String) {
    Text(
        text = text,
        style = Typography.titleMedium,
        fontWeight = FontWeight.Bold,
        color = MaterialTheme.colorScheme.primary
    )
}

@Composable
fun LabeledTextField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String = "",
    isPassword: Boolean = false,
    enabled: Boolean = true,
    modifier: Modifier = Modifier.fillMaxWidth()
) {
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Text(text = label, style = Typography.labelMedium)
        OutlinedTextField(
            modifier = Modifier.fillMaxWidth(),
            value = value,
            onValueChange = onValueChange,
            label = { Text(placeholder) },
            singleLine = true,
            isEnabled = enabled,
            visualTransformation = if (isPassword) androidx.compose.material3.PasswordVisualTransformation() else androidx.compose.foundation.text.VisualTransformation.None
        )
    }
}

@Composable
fun LabeledSwitch(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier.fillMaxWidth()
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(text = label, style = Typography.bodyMedium)
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
fun <T> LabeledDropdown(
    label: String,
    value: T,
    options: List<T>,
    onValueChange: (T) -> Unit,
    modifier: Modifier = Modifier.fillMaxWidth()
) {
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Text(text = label, style = Typography.labelMedium)
        ExposedDropdownMenuBox(
            modifier = Modifier.fillMaxWidth()
        ) { expanded, onToggle ->
            OutlinedTextField(
                value = value.toString(),
                onValueChange = { /* Not used */ },
                label = { Text("Select...") },
                readOnly = true,
                trailingIcon = {
                    Icon(
                        imageVector = if (expanded) Icons.Default.ExpandMore else Icons.Default.ExpandMore,
                        contentDescription = null
                    )
                },
                modifier = Modifier.fillMaxWidth().clickable { onToggle() }
            )
            androidx.compose.material3.DropdownMenu(
                expanded = expanded,
                onDismissRequest = { /* Handled by ExposedDropdownMenuBox */ }
            ) {
                options.forEach { option ->
                    DropdownMenuItem(
                        text = { Text(option.toString()) },
                        onClick = { onValueChange(option) }
                    )
                }
            }
        }
    }
}

@Composable
fun LabeledSlider(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier.fillMaxWidth()
) {
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Text(text = label, style = Typography.labelMedium)
        Slider(
            modifier = Modifier.fillMaxWidth(),
            value = value,
            onValueChange = onValueChange,
            valueRange = range
        )
    }
}
