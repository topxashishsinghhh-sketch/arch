package com.arch.ui.components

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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Monitor
import androidx.compose.material.icons.filled.VideocamOff
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Painter
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.archai.skydive.screen.ScreenFrame
import com.archai.skydive.ui.theme.MaterialTheme
import com.archai.skydive.ui.theme.SkydiveColors
import com.archai.skydive.ui.theme.Typography

// ============================================================================
// SCREEN PREVIEW
// ============================================================================

@Composable
fun ScreenPreview(
    frame: ScreenFrame?,
    overlayPainter: Painter? = null,
    onFrameClick: (Float, Float) -> Unit = { _, _ -> },
    modifier: Modifier = Modifier
) {
    val aspectRatio = if (frame != null) frame.width.toFloat() / frame.height.toFloat() else 16f / 9f
    
    Box(
        modifier = modifier
            .fillMaxWidth()
            .aspectRatio(aspectRatio)
            .background(
                com.archai.skydive.ui.theme.MaterialTheme.colorScheme.surfaceVariant,
                RoundedCornerShape(12.dp)
            )
            .padding(16.dp)
    ) {
        if (frame != null) {
            // Display frame image
            val imageBitmap = remember { frameToBitmap(frame) }
            
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center
            ) {
                androidx.compose.ui.graphics.painter.Painter
                    .asImageBitmap(imageBitmap)?.let { bitmap ->
                        androidx.compose.foundation.Image(
                            bitmap = bitmap,
                            contentDescription = "Screen capture",
                            contentScale = ContentScale.Fit,
                            modifier = Modifier.fillMaxSize()
                        )
                    } ?: PlaceholderContent()
                
                // Overlay (drawings, pointers, etc.)
                overlayPainter?.let { painter ->
                    androidx.compose.foundation.Image(
                        painter = painter,
                        contentDescription = "Overlay",
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxSize()
                    )
                }
            }
        } else {
            PlaceholderContent()
        }
        
        // Frame info overlay
        frame?.let { f ->
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.BottomStart)
                    .padding(12.dp)
                    .background(
                        SkydiveColors.OverlayBg,
                        RoundedCornerShape(8.dp)
                    )
            ) {
                Row(
                    modifier = Modifier.padding(8.dp),
                    horizontalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    InfoChip(
                        icon = Icons.Default.Monitor,
                        text = "${f.width}x${f.height}",
                        color = SkydiveColors.Connected
                    )
                    
                    InfoChip(
                        icon = Icons.Default.VideocamOff,
                        text = "Seq: ${f.sequence}",
                        color = com.archai.skydive.ui.theme.MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    
                    InfoChip(
                        icon = Icons.Default.Monitor,
                        text = "Display ${f.displayId} @ ${f.scale}x",
                        color = com.archai.skydive.ui.theme.MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@Composable
private fun PlaceholderContent() {
    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Icon(
                imageVector = Icons.Default.Monitor,
                contentDescription = "No screen",
                tint = com.archai.skydive.ui.theme.MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                modifier = Modifier.size(64.dp)
            )
            
            Text(
                text = "No screen capture",
                style = Typography.bodyLarge,
                color = com.archai.skydive.ui.theme.MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
            )
            
            Text(
                text = "Start session to begin capturing",
                style = Typography.bodySmall,
                color = com.archai.skydive.ui.theme.MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
            )
        }
    }
}

@Composable
private fun InfoChip(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    text: String,
    color: Color
) {
    Row(
        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = color,
            modifier = Modifier.size(16.dp)
        )
        androidx.compose.foundation.layout.Spacer(Modifier.width(4.dp))
        Text(
            text = text,
            style = Typography.labelSmall,
            color = color
        )
    }
}

// ============================================================================
// FRAME TO BITMAP CONVERSION
// ============================================================================

private fun frameToBitmap(frame: ScreenFrame): ImageBitmap {
    // Convert JPEG byte array to ImageBitmap
    // This is platform-specific - for desktop we can use ImageIO
    return try {
        val inputStream = java.io.ByteArrayInputStream(frame.data)
        val awtImage = javax.imageio.ImageIO.read(inputStream)
        
        if (awtImage != null) {
            // Convert BufferedImage to Compose ImageBitmap
            val width = awtImage.width
            val height = awtImage.height
            val pixels = IntArray(width * height)
            awtImage.getRGB(0, 0, width, height, pixels, 0, width)
            
            // Create ImageBitmap from pixels
            androidx.compose.ui.graphics.ImageBitmap.companion.fromPixels(
                pixels = pixels,
                width = width,
                height = height,
                config = androidx.compose.ui.graphics.ImageBitmap.Config.ARGB_8888
            )
        } else {
            // Fallback
            createPlaceholderBitmap(frame.width, frame.height)
        }
    } catch (e: Exception) {
        createPlaceholderBitmap(frame.width, frame.height)
    }
}

private fun createPlaceholderBitmap(width: Int, height: Int): ImageBitmap {
    // Create a simple placeholder bitmap
    val pixels = IntArray(width * height)
    val color = com.archai.skydive.ui.theme.MaterialTheme.colorScheme.surfaceVariant.toArgb()
    for (i in pixels.indices) {
        pixels[i] = color
    }
    return androidx.compose.ui.graphics.ImageBitmap.companion.fromPixels(
        pixels = pixels,
        width = width,
        height = height,
        config = androidx.compose.ui.graphics.ImageBitmap.Config.ARGB_8888
    )
}

// ============================================================================
// SCREEN PREVIEW WITH COMPANION (Freefall-style)
// ============================================================================

@Composable
fun CompanionOverlay(
    state: String, // "idle", "listening", "thinking", "working", "paused", "error", "done"
    position: Float, // 0-1 horizontal position
    modifier: Modifier = Modifier
) {
    val (color, icon, label) = when (state) {
        "listening" -> SkydiveColors.Connected to Icons.Default.Mic to "Listening"
        "thinking" -> SkydiveColors.Warning to Icons.Default.Psychology to "Thinking"
        "working" -> SkydiveColors.Connected to Icons.Default.PlayArrow to "Working"
        "paused" -> SkydiveColors.Warning to Icons.Default.Pause to "Paused"
        "error" -> SkydiveColors.Error to Icons.Default.Error to "Error"
        "done" -> SkydiveColors.Connected to Icons.Default.CheckCircle to "Done"
        else -> com.archai.skydive.ui.theme.MaterialTheme.colorScheme.onSurfaceVariant to Icons.Default.RadioButtonUnchecked to "Idle"
    }
    
    Box(
        modifier = modifier
            .fillMaxSize()
            .padding(16.dp),
        contentAlignment = Alignment.Center
    ) {
        // Animated companion indicator
        androidx.compose.animation.AnimatedVisibility(visible = state != "idle") {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                // Pulse animation
                val animatedScale by androidx.compose.animation.animateFloatAsState(
                    targetValue = if (state == "working") 1.2f else 1f,
                    animationSpec = androidx.compose.animation.tween(500)
                )
                
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .graphicsLayer { scaleX = animatedScale; scaleY = animatedScale }
                        .background(
                            color,
                            androidx.compose.foundation.shape.CircleShape
                        )
                        .padding(4.dp)
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = label,
                        tint = Color.White,
                        modifier = Modifier
                            .fillMaxSize()
                            .align(Alignment.Center)
                    )
                }
                
                // Label
                androidx.compose.material3.Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = SkydiveColors.OverlayCard,
                    border = androidx.compose.ui.graphics.BorderStroke(1.dp, color)
                ) {
                    Text(
                        text = label,
                        style = Typography.bodySmall,
                        color = color,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                    )
                }
            }
        }
    }
}
