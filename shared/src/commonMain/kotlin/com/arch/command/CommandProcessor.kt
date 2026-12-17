package com.arch.command

import com.arch.accessibility.*
import com.arch.input.*
import com.arch.protocol.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.datetime.Clock
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.ConcurrentHashMap

/**
 * Command Processor - Parses Freefall command lines and executes them via InputInjection
 * Handles all command types: mouse, keyboard, text, accessibility, drawing, etc.
 */

// ============================================================================
// COMMAND DATA CLASSES
// ============================================================================

@Serializable
data class ParsedCommand(
    val cmdId: String,
    val originalLine: String,
    val commandType: CommandType,
    val parameters: Map<String, Any>,
    val target: Target? = null,
    val element: ElementRef? = null,
    val mode: Mode = Mode.DRY_RUN,
    val axOnly: Boolean = false,
    val timestamp: Double = Clock.System.now().toEpochMilliseconds() / 1000.0
)

enum class CommandType {
    // Mouse
    MOVE, CLICK, DOUBLE_CLICK, DRAG, SCROLL,
    HOLD_MOUSE, RELEASE_MOUSE,
    // Keyboard
    TYPE, PRESS, HOLD_KEY, RELEASE_KEY, WAIT,
    // Info/Query
    INSPECT, SAY, DONE,
    // Task management
    TASK_ADD, TASK_ACTIVATE, TASK_DONE, NOTE,
    // Guide/Pointer
    POINT,
    // App/System
    OPEN,
    // Clipboard
    COPY,
    // Accessibility elements
    PRESS_ELEMENT, CLICK_ELEMENT, TYPE_ELEMENT, FOCUS_ELEMENT,
    // Drawing (Guide mode)
    CIRCLE, BOX, ARROW, HIGHLIGHT, CLEAR, LABEL, CARD, STROKE, STEP, ANSWER, PEN, MARKER, ERASE,
    // Unknown
    UNKNOWN
}

data class ExecutionResult(
    val cmdId: String,
    val ok: Boolean,
    val at: Double = Clock.System.now().toEpochMilliseconds() / 1000.0,
    val error: String? = null,
    val observed: Map<String, Any>? = null
)

// ============================================================================
// COMMAND PARSER
// ============================================================================

object CommandParser {
    
    /**
     * Parse a command line into a ParsedCommand
     */
    fun parse(line: String, cmdId: String, frameSeq: Int, mode: Mode): ParsedCommand {
        val trimmed = line.trim()
        if (trimmed.isBlank()) {
            return ParsedCommand(cmdId, line, CommandType.UNKNOWN, emptyMap())
        }
        
        val parts = tokenize(trimmed)
        if (parts.isEmpty()) {
            return ParsedCommand(cmdId, line, CommandType.UNKNOWN, emptyMap())
        }
        
        val verb = parts[0].lowercase()
        val args = parts.drop(1)
        
        return when (verb) {
            // Mouse movement
            "move" -> parseMove(cmdId, line, args, frameSeq, mode)
            "click" -> parseClick(cmdId, line, args, frameSeq, mode)
            "double" -> parseDoubleClick(cmdId, line, args, frameSeq, mode)
            "drag" -> parseDrag(cmdId, line, args, frameSeq, mode)
            "scroll" -> parseScroll(cmdId, line, args, frameSeq, mode)
            "hold mouse" -> parseHoldMouse(cmdId, line, args, frameSeq, mode)
            "release mouse" -> parseReleaseMouse(cmdId, line, args, frameSeq, mode)
            
            // Keyboard
            "type" -> parseType(cmdId, line, args, frameSeq, mode)
            "press" -> parsePress(cmdId, line, args, frameSeq, mode)
            "hold" -> parseHoldKey(cmdId, line, args, frameSeq, mode)
            "release" -> parseReleaseKey(cmdId, line, args, frameSeq, mode)
            "wait" -> parseWait(cmdId, line, args, frameSeq, mode)
            
            // Info/Query
            "inspect" -> parseInspect(cmdId, line, args, frameSeq, mode)
            "say" -> parseSay(cmdId, line, args, frameSeq, mode)
            "done" -> parseDone(cmdId, line, args, frameSeq, mode)
            
            // Task management
            "task" -> parseTask(cmdId, line, args, frameSeq, mode)
            "note" -> parseNote(cmdId, line, args, frameSeq, mode)
            
            // Guide/Pointer
            "point" -> parsePoint(cmdId, line, args, frameSeq, mode)
            
            // App/System
            "open" -> parseOpen(cmdId, line, args, frameSeq, mode)
            
            // Clipboard
            "copy" -> parseCopy(cmdId, line, args, frameSeq, mode)
            
            // Accessibility elements (element references)
            else -> parseElementCommand(cmdId, line, verb, args, frameSeq, mode)
        }
    }
    
    private fun tokenize(input: String): List<String> {
        val tokens = mutableListOf<String>()
        val sb = StringBuilder()
        var inQuotes = false
        var escapeNext = false
        
        for (char in input) {
            when {
                escapeNext -> {
                    sb.append(char)
                    escapeNext = false
                }
                char == '\\' && inQuotes -> escapeNext = true
                char == '"' -> inQuotes = !inQuotes
                char.isWhitespace() && !inQuotes -> {
                    if (sb.isNotEmpty()) {
                        tokens.add(sb.toString())
                        sb.clear()
                    }
                }
                else -> sb.append(char)
            }
        }
        if (sb.isNotEmpty()) tokens.add(sb.toString())
        return tokens
    }
    
    // ========================================================================
    // PARSER FUNCTIONS
    // ========================================================================
    
    private fun parseMove(cmdId: String, line: String, args: List<String>, frameSeq: Int, mode: Mode): ParsedCommand {
        val (x, y) = parseCoords(args, 0)
        return ParsedCommand(cmdId, line, CommandType.MOVE, mapOf("x" to x, "y" to y))
    }
    
    private fun parseClick(cmdId: String, line: String, args: List<String>, frameSeq: Int, mode: Mode): ParsedCommand {
        val (x, y) = parseCoords(args, 0)
        var button = MouseButton.LEFT
        var count = 1
        
        var i = 2
        while (i < args.size) {
            when (args[i].lowercase()) {
                "left", "right", "middle", "back", "forward" -> {
                    button = MouseButton.valueOf(args[i].uppercase())
                    i++
                }
                else -> {
                    if (args[i].startsWith("x")) {
                        count = args[i].substring(1).toIntOrNull() ?: 1
                    }
                    i++
                }
            }
        }
        
        return ParsedCommand(cmdId, line, CommandType.CLICK, mapOf(
            "x" to x, "y" to y, "button" to button, "count" to count
        ))
    }
    
    private fun parseDoubleClick(cmdId: String, line: String, args: List<String>, frameSeq: Int, mode: Mode): ParsedCommand {
        val (x, y) = parseCoords(args, 0)
        return ParsedCommand(cmdId, line, CommandType.DOUBLE_CLICK, mapOf("x" to x, "y" to y))
    }
    
    private fun parseDrag(cmdId: String, line: String, args: List<String>, frameSeq: Int, mode: Mode): ParsedCommand {
        val (x1, y1) = parseCoords(args, 0)
        val (x2, y2) = parseCoords(args, 2)
        return ParsedCommand(cmdId, line, CommandType.DRAG, mapOf(
            "x1" to x1, "y1" to y1, "x2" to x2, "y2" to y2
        ))
    }
    
    private fun parseScroll(cmdId: String, line: String, args: List<String>, frameSeq: Int, mode: Mode): ParsedCommand {
        val (x, y) = parseCoords(args, 0)
        val (dx, dy) = parseCoords(args, 2)
        return ParsedCommand(cmdId, line, CommandType.SCROLL, mapOf(
            "x" to x, "y" to y, "dx" to dx, "dy" to dy
        ))
    }
    
    private fun parseHoldMouse(cmdId: String, line: String, args: List<String>, frameSeq: Int, mode: Mode): ParsedCommand {
        var button = MouseButton.LEFT
        if (args.isNotEmpty()) {
            button = MouseButton.valueOf(args[0].uppercase())
        }
        return ParsedCommand(cmdId, line, CommandType.HOLD_MOUSE, mapOf("button" to button))
    }
    
    private fun parseReleaseMouse(cmdId: String, line: String, args: List<String>, frameSeq: Int, mode: Mode): ParsedCommand {
        return ParsedCommand(cmdId, line, CommandType.RELEASE_MOUSE, emptyMap())
    }
    
    private fun parseType(cmdId: String, line: String, args: List<String>, frameSeq: Int, mode: Mode): ParsedCommand {
        // Handle quoted text
        val text = if (args.isNotEmpty() && args[0].startsWith("\"")) {
            // Reconstruct quoted string
            val fullLine = line.substringAfter("type").trim()
            if (fullLine.startsWith("\"") && fullLine.endsWith("\"")) {
                fullLine.substring(1, fullLine.length - 1)
            } else {
                args.joinToString(" ")
            }
        } else {
            args.joinToString(" ")
        }
        
        // Check for element reference (#N)
        val elementRef = if (text.startsWith("#")) {
            parseElementRef(text)
        } else null
        
        return if (elementRef != null) {
            ParsedCommand(cmdId, line, CommandType.TYPE_ELEMENT, mapOf("text" to text.substringAfter("#")), element = elementRef)
        } else {
            ParsedCommand(cmdId, line, CommandType.TYPE, mapOf("text" to text))
        }
    }
    
    private fun parsePress(cmdId: String, line: String, args: List<String>, frameSeq: Int, mode: Mode): ParsedCommand {
        val keyCombo = args.joinToString("+")
        
        // Check for element reference (#N)
        if (keyCombo.startsWith("#")) {
            val elementRef = parseElementRef(keyCombo)
            return ParsedCommand(cmdId, line, CommandType.PRESS_ELEMENT, emptyMap(), element = elementRef)
        }
        
        return ParsedCommand(cmdId, line, CommandType.PRESS, mapOf("keys" to keyCombo))
    }
    
    private fun parseHoldKey(cmdId: String, line: String, args: List<String>, frameSeq: Int, mode: Mode): ParsedCommand {
        val keyCombo = args.joinToString("+")
        return ParsedCommand(cmdId, line, CommandType.HOLD_KEY, mapOf("keys" to keyCombo))
    }
    
    private fun parseReleaseKey(cmdId: String, line: String, args: List<String>, frameSeq: Int, mode: Mode): ParsedCommand {
        val keyCombo = args.joinToString("+")
        return ParsedCommand(cmdId, line, CommandType.RELEASE_KEY, mapOf("keys" to keyCombo))
    }
    
    private fun parseWait(cmdId: String, line: String, args: List<String>, frameSeq: Int, mode: Mode): ParsedCommand {
        val ms = args.firstOrNull()?.toIntOrNull() ?: 1000
        return ParsedCommand(cmdId, line, CommandType.WAIT, mapOf("ms" to ms))
    }
    
    private fun parseInspect(cmdId: String, line: String, args: List<String>, frameSeq: Int, mode: Mode): ParsedCommand {
        val (x, y) = parseCoords(args, 0)
        val (w, h) = parseCoords(args, 2)
        return ParsedCommand(cmdId, line, CommandType.INSPECT, mapOf(
            "x" to x, "y" to y, "w" to w, "h" to h
        ))
    }
    
    private fun parseSay(cmdId: String, line: String, args: List<String>, frameSeq: Int, mode: Mode): ParsedCommand {
        val text = args.joinToString(" ").trim('"')
        return ParsedCommand(cmdId, line, CommandType.SAY, mapOf("text" to text))
    }
    
    private fun parseDone(cmdId: String, line: String, args: List<String>, frameSeq: Int, mode: Mode): ParsedCommand {
        val summary = args.joinToString(" ").trim('"')
        return ParsedCommand(cmdId, line, CommandType.DONE, mapOf("summary" to summary))
    }
    
    private fun parseTask(cmdId: String, line: String, args: List<String>, frameSeq: Int, mode: Mode): ParsedCommand {
        val subCommand = args.firstOrNull()?.lowercase() ?: "add"
        val text = args.drop(1).joinToString(" ").trim('"')
        
        return when (subCommand) {
            "add" -> ParsedCommand(cmdId, line, CommandType.TASK_ADD, mapOf("description" to text))
            "activate" -> ParsedCommand(cmdId, line, CommandType.TASK_ACTIVATE, mapOf("id" to text))
            "done" -> ParsedCommand(cmdId, line, CommandType.TASK_DONE, mapOf("id" to text))
            else -> ParsedCommand(cmdId, line, CommandType.UNKNOWN, mapOf("original" to line))
        }
    }
    
    private fun parseNote(cmdId: String, line: String, args: List<String>, frameSeq: Int, mode: Mode): ParsedCommand {
        val text = args.joinToString(" ").trim('"')
        return ParsedCommand(cmdId, line, CommandType.NOTE, mapOf("text" to text))
    }
    
    private fun parsePoint(cmdId: String, line: String, args: List<String>, frameSeq: Int, mode: Mode): ParsedCommand {
        // point "description" or point X Y ["label"] or point #N ["label"]
        val description = args.joinToString(" ").trim('"')
        
        // Check if it's coordinates
        if (args.size >= 2 && args[0].toDoubleOrNull() != null && args[1].toDoubleOrNull() != null) {
            val (x, y) = parseCoords(args, 0)
            val label = if (args.size > 2) args.drop(2).joinToString(" ").trim('"') else null
            return ParsedCommand(cmdId, line, CommandType.POINT, mapOf("x" to x, "y" to y, "label" to label))
        }
        
        // Check for element reference
        if (description.startsWith("#")) {
            val elementRef = parseElementRef(description)
            val label = if (args.size > 1) args.drop(1).joinToString(" ").trim('"') else null
            return ParsedCommand(cmdId, line, CommandType.POINT, mapOf("label" to label), element = elementRef)
        }
        
        return ParsedCommand(cmdId, line, CommandType.POINT, mapOf("description" to description))
    }
    
    private fun parseOpen(cmdId: String, line: String, args: List<String>, frameSeq: Int, mode: Mode): ParsedCommand {
        val target = args.joinToString(" ").trim('"')
        return ParsedCommand(cmdId, line, CommandType.OPEN, mapOf("target" to target))
    }
    
    private fun parseCopy(cmdId: String, line: String, args: List<String>, frameSeq: Int, mode: Mode): ParsedCommand {
        val (x, y) = parseCoords(args, 0)
        val (w, h) = parseCoords(args, 2)
        return ParsedCommand(cmdId, line, CommandType.COPY, mapOf(
            "x" to x, "y" to y, "w" to w, "h" to h
        ))
    }
    
    private fun parseElementCommand(
        cmdId: String, line: String, verb: String, args: List<String>, frameSeq: Int, mode: Mode
    ): ParsedCommand {
        // Commands like: press #2, click #3, type #1 "text", focus #4
        if (args.isNotEmpty() && args[0].startsWith("#")) {
            val elementRef = parseElementRef(args[0])
            return when (verb) {
                "press" -> ParsedCommand(cmdId, line, CommandType.PRESS_ELEMENT, emptyMap(), element = elementRef)
                "click" -> ParsedCommand(cmdId, line, CommandType.CLICK_ELEMENT, emptyMap(), element = elementRef)
                "type" -> {
                    val text = args.drop(1).joinToString(" ").trim('"')
                    ParsedCommand(cmdId, line, CommandType.TYPE_ELEMENT, mapOf("text" to text), element = elementRef)
                }
                "focus" -> ParsedCommand(cmdId, line, CommandType.FOCUS_ELEMENT, emptyMap(), element = elementRef)
                else -> ParsedCommand(cmdId, line, CommandType.UNKNOWN, mapOf("original" to line))
            }
        }
        
        // Drawing commands
        return when (verb) {
            "circle" -> parseCircle(cmdId, line, args, frameSeq, mode)
            "box", "highlight" -> parseBox(cmdId, line, args, frameSeq, mode, verb)
            "arrow" -> parseArrow(cmdId, line, args, frameSeq, mode)
            "clear" -> ParsedCommand(cmdId, line, CommandType.CLEAR, emptyMap())
            "label" -> parseLabel(cmdId, line, args, frameSeq, mode)
            "card" -> parseCard(cmdId, line, args, frameSeq, mode)
            "stroke" -> parseStroke(cmdId, line, args, frameSeq, mode)
            "step" -> parseStep(cmdId, line, args, frameSeq, mode)
            "answer" -> parseAnswer(cmdId, line, args, frameSeq, mode)
            "pen", "marker" -> parseInk(cmdId, line, args, frameSeq, mode, verb)
            "erase" -> parseErase(cmdId, line, args, frameSeq, mode)
            else -> ParsedCommand(cmdId, line, CommandType.UNKNOWN, mapOf("original" to line))
        }
    }
    
    // Drawing commands
    private fun parseCircle(cmdId: String, line: String, args: List<String>, frameSeq: Int, mode: Mode): ParsedCommand {
        if (args[0].startsWith("#")) {
            val elementRef = parseElementRef(args[0])
            val label = if (args.size > 1) args.drop(1).joinToString(" ").trim('"') else null
            return ParsedCommand(cmdId, line, CommandType.CIRCLE, mapOf("label" to label), element = elementRef)
        }
        val (x, y) = parseCoords(args, 0)
        val r = args.getOrNull(2)?.toDoubleOrNull() ?: 50.0
        val label = if (args.size > 3) args.drop(3).joinToString(" ").trim('"') else null
        return ParsedCommand(cmdId, line, CommandType.CIRCLE, mapOf("x" to x, "y" to y, "r" to r, "label" to label))
    }
    
    private fun parseBox(cmdId: String, line: String, args: List<String>, frameSeq: Int, mode: Mode, verb: String): ParsedCommand {
        if (args[0].startsWith("#")) {
            val elementRef = parseElementRef(args[0])
            val label = if (args.size > 1) args.drop(1).joinToString(" ").trim('"') else null
            return ParsedCommand(cmdId, line, if (verb == "highlight") CommandType.HIGHLIGHT else CommandType.BOX,
                mapOf("label" to label), element = elementRef)
        }
        val (x, y) = parseCoords(args, 0)
        val (w, h) = parseCoords(args, 2)
        val label = if (args.size > 4) args.drop(4).joinToString(" ").trim('"') else null
        return ParsedCommand(cmdId, line, if (verb == "highlight") CommandType.HIGHLIGHT else CommandType.BOX,
            mapOf("x" to x, "y" to y, "w" to w, "h" to h, "label" to label))
    }
    
    private fun parseArrow(cmdId: String, line: String, args: List<String>, frameSeq: Int, mode: Mode): ParsedCommand {
        if (args[0].startsWith("#")) {
            val elementRef = parseElementRef(args[0])
            val label = if (args.size > 1) args.drop(1).joinToString(" ").trim('"') else null
            return ParsedCommand(cmdId, line, CommandType.ARROW, mapOf("label" to label), element = elementRef)
        }
        val (x1, y1) = parseCoords(args, 0)
        val (x2, y2) = parseCoords(args, 2)
        val label = if (args.size > 4) args.drop(4).joinToString(" ").trim('"') else null
        return ParsedCommand(cmdId, line, CommandType.ARROW, mapOf(
            "x1" to x1, "y1" to y1, "x2" to x2, "y2" to y2, "label" to label
        ))
    }
    
    private fun parseLabel(cmdId: String, line: String, args: List<String>, frameSeq: Int, mode: Mode): ParsedCommand {
        if (args[0].startsWith("#")) {
            val elementRef = parseElementRef(args[0])
            val text = args.drop(1).joinToString(" ").trim('"')
            return ParsedCommand(cmdId, line, CommandType.LABEL, mapOf("text" to text), element = elementRef)
        }
        val (x, y) = parseCoords(args, 0)
        val text = args.drop(2).joinToString(" ").trim('"')
        return ParsedCommand(cmdId, line, CommandType.LABEL, mapOf("x" to x, "y" to y, "text" to text))
    }
    
    private fun parseCard(cmdId: String, line: String, args: List<String>, frameSeq: Int, mode: Mode): ParsedCommand {
        if (args[0].startsWith("#")) {
            val elementRef = parseElementRef(args[0])
            val text = args.drop(1).joinToString(" ").trim('"')
            return ParsedCommand(cmdId, line, CommandType.CARD, mapOf("text" to text), element = elementRef)
        }
        val (x, y) = parseCoords(args, 0)
        val text = args.drop(2).joinToString(" ").trim('"')
        return ParsedCommand(cmdId, line, CommandType.CARD, mapOf("x" to x, "y" to y, "text" to text))
    }
    
    private fun parseStroke(cmdId: String, line: String, args: List<String>, frameSeq: Int, mode: Mode): ParsedCommand {
        val points = mutableListOf<Pair<Double, Double>>()
        var i = 0
        while (i + 1 < args.size) {
            val dx = args[i].toDoubleOrNull()
            val dy = args[i + 1].toDoubleOrNull()
            if (dx != null && dy != null) {
                points.add(dx to dy)
                i += 2
            } else {
                break
            }
        }
        return ParsedCommand(cmdId, line, CommandType.STROKE, mapOf("points" to points))
    }
    
    private fun parseStep(cmdId: String, line: String, args: List<String>, frameSeq: Int, mode: Mode): ParsedCommand {
        val k = args[0].toIntOrNull() ?: 1
        if (args[1].startsWith("#")) {
            val elementRef = parseElementRef(args[1])
            val label = if (args.size > 2) args.drop(2).joinToString(" ").trim('"') else null
            return ParsedCommand(cmdId, line, CommandType.STEP, mapOf("k" to k, "label" to label), element = elementRef)
        }
        val (x, y) = parseCoords(args, 1)
        val label = if (args.size > 3) args.drop(3).joinToString(" ").trim('"') else null
        return ParsedCommand(cmdId, line, CommandType.STEP, mapOf("k" to k, "x" to x, "y" to y, "label" to label))
    }
    
    private fun parseAnswer(cmdId: String, line: String, args: List<String>, frameSeq: Int, mode: Mode): ParsedCommand {
        if (args[0].startsWith("#")) {
            val elementRef = parseElementRef(args[0])
            val text = args.drop(1).joinToString(" ").trim('"')
            return ParsedCommand(cmdId, line, CommandType.ANSWER, mapOf("text" to text), element = elementRef)
        }
        val (x, y) = parseCoords(args, 0)
        val text = args.drop(2).joinToString(" ").trim('"')
        return ParsedCommand(cmdId, line, CommandType.ANSWER, mapOf("x" to x, "y" to y, "text" to text))
    }
    
    private fun parseInk(cmdId: String, line: String, args: List<String>, frameSeq: Int, mode: Mode, verb: String): ParsedCommand {
        val (x, y) = parseCoords(args, 0)
        val points = mutableListOf<Pair<Double, Double>>()
        var i = 2
        while (i + 1 < args.size) {
            val dx = args[i].toDoubleOrNull()
            val dy = args[i + 1].toDoubleOrNull()
            if (dx != null && dy != null) {
                points.add(dx to dy)
                i += 2
            } else {
                break
            }
        }
        return ParsedCommand(cmdId, line, if (verb == "pen") CommandType.PEN else CommandType.MARKER,
            mapOf("x" to x, "y" to y, "points" to points))
    }
    
    private fun parseErase(cmdId: String, line: String, args: List<String>, frameSeq: Int, mode: Mode): ParsedCommand {
        if (args[0].startsWith("@")) {
            val id = args[0].substring(1)
            return ParsedCommand(cmdId, line, CommandType.ERASE, mapOf("id" to id))
        }
        val (x, y) = parseCoords(args, 0)
        val (w, h) = parseCoords(args, 2)
        return ParsedCommand(cmdId, line, CommandType.ERASE, mapOf("x" to x, "y" to y, "w" to w, "h" to h))
    }
    
    // ========================================================================
    // HELPERS
    // ========================================================================
    
    private fun parseCoords(args: List<String>, start: Int): Pair<Double, Double> {
        val x = args.getOrNull(start)?.toDoubleOrNull() ?: 0.0
        val y = args.getOrNull(start + 1)?.toDoubleOrNull() ?: 0.0
        return x to y
    }
    
    private fun parseElementRef(text: String): ElementRef? {
        // Format: #N or #N@table
        val clean = text.substring(1)
        val parts = clean.split("@")
        val n = parts[0].toIntOrNull() ?: return null
        val table = parts.getOrNull(1) ?: "default"
        return ElementRef(table, n)
    }
}

// ============================================================================
// COMMAND EXECUTOR
// ============================================================================

class CommandExecutor(
    private val inputInjection: InputInjection,
    private val screenCapture: com.arch.screen.ScreenCapture,
    private val accessibility: AccessibilityProvider? = null
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var lastCommandTime = 0L
    private val elementTables = ConcurrentHashMap<String, List<AccessibilityElement>>()
    
    /**
     * Execute a parsed command
     */
    suspend fun execute(command: ParsedCommand): ExecutionResult {
        return try {
            when (command.commandType) {
                // Mouse commands
                CommandType.MOVE -> executeMove(command)
                CommandType.CLICK -> executeClick(command)
                CommandType.DOUBLE_CLICK -> executeDoubleClick(command)
                CommandType.DRAG -> executeDrag(command)
                CommandType.SCROLL -> executeScroll(command)
                CommandType.HOLD_MOUSE -> executeHoldMouse(command)
                CommandType.RELEASE_MOUSE -> executeReleaseMouse(command)
                
                // Keyboard commands
                CommandType.TYPE -> executeType(command)
                CommandType.PRESS -> executePress(command)
                CommandType.HOLD_KEY -> executeHoldKey(command)
                CommandType.RELEASE_KEY -> executeReleaseKey(command)
                CommandType.WAIT -> executeWait(command)
                
                // Info/Query
                CommandType.INSPECT -> executeInspect(command)
                CommandType.SAY -> executeSay(command)
                CommandType.DONE -> executeDone(command)
                
                // Task management
                CommandType.TASK_ADD -> executeTaskAdd(command)
                CommandType.TASK_ACTIVATE -> executeTaskActivate(command)
                CommandType.TASK_DONE -> executeTaskDone(command)
                CommandType.NOTE -> executeNote(command)
                
                // Guide/Pointer
                CommandType.POINT -> executePoint(command)
                
                // App/System
                CommandType.OPEN -> executeOpen(command)
                
                // Clipboard
                CommandType.COPY -> executeCopy(command)
                
                // Accessibility elements
                CommandType.PRESS_ELEMENT -> executePressElement(command)
                CommandType.CLICK_ELEMENT -> executeClickElement(command)
                CommandType.TYPE_ELEMENT -> executeTypeElement(command)
                CommandType.FOCUS_ELEMENT -> executeFocusElement(command)
                
                // Drawing
                CommandType.CIRCLE, CommandType.BOX, CommandType.ARROW,
                CommandType.HIGHLIGHT, CommandType.CLEAR, CommandType.LABEL,
                CommandType.CARD, CommandType.STROKE, CommandType.STEP,
                CommandType.ANSWER, CommandType.PEN, CommandType.MARKER, CommandType.ERASE
                    -> executeDrawing(command)
                
                else -> ExecutionResult(command.cmdId, false, error = "Unknown command type: ${command.commandType}")
            }
        } catch (e: Exception) {
            ExecutionResult(command.cmdId, false, error = e.message)
        }
    }
    
    // ========================================================================
    // MOUSE EXECUTION
    // ========================================================================
    
    private suspend fun executeMove(command: ParsedCommand): ExecutionResult {
        val x = command.parameters["x"] as Double
        val y = command.parameters["y"] as Double
        val displayId = (command.parameters["display"] as? Int) ?: 1
        
        val position = PointerPosition(x, y, displayId)
        val result = inputInjection.movePointer(position)
        
        return if (result.isSuccess) {
            ExecutionResult(command.cmdId, true, observed = mapOf("action" to "mouse_move $x $y"))
        } else {
            ExecutionResult(command.cmdId, false, error = result.exceptionOrNull()?.message)
        }
    }
    
    private suspend fun executeClick(command: ParsedCommand): ExecutionResult {
        val x = command.parameters["x"] as Double
        val y = command.parameters["y"] as Double
        val button = command.parameters["button"] as? MouseButton ?: MouseButton.LEFT
        val count = command.parameters["count"] as? Int ?: 1
        val displayId = (command.parameters["display"] as? Int) ?: 1
        
        val position = PointerPosition(x, y, displayId)
        
        // Move first
        inputInjection.movePointer(position)
        
        // Click
        repeat(count) {
            val clickEvent = MouseEvent(
                position = position,
                action = MouseAction.CLICK,
                button = button
            )
            val result = inputInjection.injectMouse(clickEvent)
            if (result.isFailure) {
                return ExecutionResult(command.cmdId, false, error = result.exceptionOrNull()?.message)
            }
            if (count > 1) delay(50)
        }
        
        return ExecutionResult(command.cmdId, true, observed = mapOf("action" to "click $x $y ${button.name} x$count"))
    }
    
    private suspend fun executeDoubleClick(command: ParsedCommand): ExecutionResult {
        val x = command.parameters["x"] as Double
        val y = command.parameters["y"] as Double
        val displayId = (command.parameters["display"] as? Int) ?: 1
        
        val position = PointerPosition(x, y, displayId)
        inputInjection.movePointer(position)
        
        val clickEvent = MouseEvent(position = position, action = MouseAction.DOUBLE_CLICK)
        val result = inputInjection.injectMouse(clickEvent)
        
        return if (result.isSuccess) {
            ExecutionResult(command.cmdId, true, observed = mapOf("action" to "double_click $x $y"))
        } else {
            ExecutionResult(command.cmdId, false, error = result.exceptionOrNull()?.message)
        }
    }
    
    private suspend fun executeDrag(command: ParsedCommand): ExecutionResult {
        val x1 = command.parameters["x1"] as Double
        val y1 = command.parameters["y1"] as Double
        val x2 = command.parameters["x2"] as Double
        val y2 = command.parameters["y2"] as Double
        val displayId = (command.parameters["display"] as? Int) ?: 1
        
        val startPos = PointerPosition(x1, y1, displayId)
        val endPos = PointerPosition(x2, y2, displayId)
        
        // Move to start, press, move to end, release
        inputInjection.movePointer(startPos)
        
        var pressEvent = MouseEvent(position = startPos, action = MouseAction.PRESS)
        inputInjection.injectMouse(pressEvent)
        
        // Drag in steps
        val steps = 10
        for (i in 1..steps) {
            val t = i / steps.toDouble()
            val interpX = x1 + (x2 - x1) * t
            val interpY = y1 + (y2 - y1) * t
            inputInjection.movePointer(PointerPosition(interpX, interpY, displayId))
            delay(10)
        }
        
        var releaseEvent = MouseEvent(position = endPos, action = MouseAction.RELEASE)
        inputInjection.injectMouse(releaseEvent)
        
        return ExecutionResult(command.cmdId, true, observed = mapOf("action" to "drag $x1 $y1 $x2 $y2"))
    }
    
    private suspend fun executeScroll(command: ParsedCommand): ExecutionResult {
        val x = command.parameters["x"] as Double
        val y = command.parameters["y"] as Double
        val dx = command.parameters["dx"] as Double
        val dy = command.parameters["dy"] as Double
        val displayId = (command.parameters["display"] as? Int) ?: 1
        
        val position = PointerPosition(x, y, displayId)
        inputInjection.movePointer(position)
        
        val scrollEvent = MouseEvent(
            position = position,
            action = MouseAction.SCROLL,
            scrollDeltaX = dx,
            scrollDeltaY = dy
        )
        val result = inputInjection.injectMouse(scrollEvent)
        
        return if (result.isSuccess) {
            ExecutionResult(command.cmdId, true, observed = mapOf("action" to "scroll $x $y $dx $dy"))
        } else {
            ExecutionResult(command.cmdId, false, error = result.exceptionOrNull()?.message)
        }
    }
    
    private suspend fun executeHoldMouse(command: ParsedCommand): ExecutionResult {
        val button = command.parameters["button"] as? MouseButton ?: MouseButton.LEFT
        val position = inputInjection.pointerPosition.value
        
        val pressEvent = MouseEvent(position = position, action = MouseAction.PRESS, button = button)
        val result = inputInjection.injectMouse(pressEvent)
        
        return if (result.isSuccess) {
            ExecutionResult(command.cmdId, true, observed = mapOf("action" to "hold_mouse ${button.name}"))
        } else {
            ExecutionResult(command.cmdId, false, error = result.exceptionOrNull()?.message)
        }
    }
    
    private suspend fun executeReleaseMouse(command: ParsedCommand): ExecutionResult {
        val button = MouseButton.LEFT // Would track which button is held
        val position = inputInjection.pointerPosition.value
        
        val releaseEvent = MouseEvent(position = position, action = MouseAction.RELEASE, button = button)
        val result = inputInjection.injectMouse(releaseEvent)
        
        return if (result.isSuccess) {
            ExecutionResult(command.cmdId, true, observed = mapOf("action" to "release_mouse"))
        } else {
            ExecutionResult(command.cmdId, false, error = result.exceptionOrNull()?.message)
        }
    }
    
    // ========================================================================
    // KEYBOARD EXECUTION
    // ========================================================================
    
    private suspend fun executeType(command: ParsedCommand): ExecutionResult {
        val text = command.parameters["text"] as String
        val result = inputInjection.typeText(text)
        
        return if (result.isSuccess) {
            ExecutionResult(command.cmdId, true, observed = mapOf("action" to "type ${text.length} chars"))
        } else {
            ExecutionResult(command.cmdId, false, error = result.exceptionOrNull()?.message)
        }
    }
    
    private suspend fun executePress(command: ParsedCommand): ExecutionResult {
        val keys = command.parameters["keys"] as String
        val keyList = keys.split("+").map { parseKey(it.trim()) }.filterNotNull()
        
        if (keyList.size == 1) {
            val event = KeyEvent(key = keyList[0], action = KeyAction.TAP)
            val result = inputInjection.injectKey(event)
            return if (result.isSuccess) {
                ExecutionResult(command.cmdId, true, observed = mapOf("action" to "press $keys"))
            } else {
                ExecutionResult(command.cmdId, false, error = result.exceptionOrNull()?.message)
            }
        } else {
            // Key combination: press all, release in reverse
            val pressEvents = keyList.map { KeyEvent(it, KeyAction.PRESS) }
            val releaseEvents = keyList.reversed().map { KeyEvent(it, KeyAction.RELEASE) }
            
            for (event in pressEvents) {
                inputInjection.injectKey(event)
            }
            for (event in releaseEvents) {
                inputInjection.injectKey(event)
            }
            
            return ExecutionResult(command.cmdId, true, observed = mapOf("action" to "press $keys"))
        }
    }
    
    private suspend fun executeHoldKey(command: ParsedCommand): ExecutionResult {
        val keys = command.parameters["keys"] as String
        val keyList = keys.split("+").map { parseKey(it.trim()) }.filterNotNull()
        
        for (key in keyList) {
            val event = KeyEvent(key, KeyAction.PRESS)
            inputInjection.injectKey(event)
        }
        
        return ExecutionResult(command.cmdId, true, observed = mapOf("action" to "hold $keys"))
    }
    
    private suspend fun executeReleaseKey(command: ParsedCommand): ExecutionResult {
        val keys = command.parameters["keys"] as String
        val keyList = keys.split("+").map { parseKey(it.trim()) }.filterNotNull()
        
        for (key in keyList) {
            val event = KeyEvent(key, KeyAction.RELEASE)
            inputInjection.injectKey(event)
        }
        
        return ExecutionResult(command.cmdId, true, observed = mapOf("action" to "release $keys"))
    }
    
    private suspend fun executeWait(command: ParsedCommand): ExecutionResult {
        val ms = command.parameters["ms"] as Int
        delay(ms.toLong())
        return ExecutionResult(command.cmdId, true, observed = mapOf("action" to "wait $ms ms"))
    }
    
    // ========================================================================
    // INFO/QUERY EXECUTION
    // ========================================================================
    
    private suspend fun executeInspect(command: ParsedCommand): ExecutionResult {
        // Would capture screen region and analyze
        return ExecutionResult(command.cmdId, true, observed = mapOf("action" -> "inspect"))
    }
    
    private suspend fun executeSay(command: ParsedCommand): ExecutionResult {
        val text = command.parameters["text"] as String
        // Would use TTS to speak
        return ExecutionResult(command.cmdId, true, observed = mapOf("action" -> "say", "text" -> text))
    }
    
    private suspend fun executeDone(command: ParsedCommand): ExecutionResult {
        val summary = command.parameters["summary"] as String
        return ExecutionResult(command.cmdId, true, observed = mapOf("action" -> "done", "summary" -> summary))
    }
    
    // ========================================================================
    // TASK MANAGEMENT
    // ========================================================================
    
    private suspend fun executeTaskAdd(command: ParsedCommand): ExecutionResult {
        val description = command.parameters["description"] as String
        return ExecutionResult(command.cmdId, true, observed = mapOf("action" -> "task_add", "description" -> description))
    }
    
    private suspend fun executeTaskActivate(command: ParsedCommand): ExecutionResult {
        val id = command.parameters["id"] as String
        return ExecutionResult(command.cmdId, true, observed = mapOf("action" -> "task_activate", "id" -> id))
    }
    
    private suspend fun executeTaskDone(command: ParsedCommand): ExecutionResult {
        val id = command.parameters["id"] as String
        return ExecutionResult(command.cmdId, true, observed = mapOf("action" -> "task_done", "id" -> id))
    }
    
    private suspend fun executeNote(command: ParsedCommand): ExecutionResult {
        val text = command.parameters["text"] as String
        return ExecutionResult(command.cmdId, true, observed = mapOf("action" -> "note", "text" -> text))
    }
    
    // ========================================================================
    // GUIDE/POINTER
    // ========================================================================
    
    private suspend fun executePoint(command: ParsedCommand): ExecutionResult {
        // Guide mode: show pointer/highlight without clicking
        return ExecutionResult(command.cmdId, true, observed = mapOf("action" -> "point"))
    }
    
    // ========================================================================
    // APP/SYSTEM
    // ========================================================================
    
    private suspend fun executeOpen(command: ParsedCommand): ExecutionResult {
        val target = command.parameters["target"] as String
        
        // Platform-specific app launching
        when (Platform.current) {
            Platform.Type.WINDOWS -> {
                // Use Runtime.exec or ProcessBuilder
                try {
                    ProcessBuilder("cmd", "/c", "start", "", target).start()
                } catch (e: Exception) {
                    return ExecutionResult(command.cmdId, false, error = e.message)
                }
            }
            Platform.Type.MACOS -> {
                try {
                    ProcessBuilder("open", target).start()
                } catch (e: Exception) {
                    return ExecutionResult(command.cmdId, false, error = e.message)
                }
            }
            Platform.Type.LINUX -> {
                try {
                    ProcessBuilder("xdg-open", target).start()
                } catch (e: Exception) {
                    return ExecutionResult(command.cmdId, false, error = e.message)
                }
            }
            else -> {
                // JVM fallback
                try {
                    java.awt.Desktop.getDesktop().open(java.io.File(target))
                } catch (e: Exception) {
                    return ExecutionResult(command.cmdId, false, error = e.message)
                }
            }
        }
        
        return ExecutionResult(command.cmdId, true, observed = mapOf("action" -> "open", "target" -> target))
    }
    
    // ========================================================================
    // CLIPBOARD
    // ========================================================================
    
    private suspend fun executeCopy(command: ParsedCommand): ExecutionResult {
        // Would capture screen region and put on clipboard
        return ExecutionResult(command.cmdId, true, observed = mapOf("action" -> "copy"))
    }
    
    // ========================================================================
    // ACCESSIBILITY ELEMENTS
    // ========================================================================
    
    private suspend fun executePressElement(command: ParsedCommand): ExecutionResult {
        val elementRef = command.element ?: return ExecutionResult(command.cmdId, false, error = "No element reference")
        val accessibilityProvider = accessibility ?: return ExecutionResult(command.cmdId, false, error = "Accessibility not available")
        
        // Get element from provider's table
        val elements = accessibilityProvider.elementTable.value
        val element = elements.getOrNull(elementRef.n - 1) ?: return ExecutionResult(command.cmdId, false, error = "Element not found")
        
        val result = accessibilityProvider.pressElement(element)
        return if (result.isSuccess) {
            ExecutionResult(command.cmdId, true, observed = mapOf("action" -> "press_element", "element" -> elementRef.n))
        } else {
            ExecutionResult(command.cmdId, false, error = result.exceptionOrNull()?.message)
        }
    }
    
    private suspend fun executeClickElement(command: ParsedCommand): ExecutionResult {
        val elementRef = command.element ?: return ExecutionResult(command.cmdId, false, error = "No element reference")
        val accessibilityProvider = accessibility ?: return ExecutionResult(command.cmdId, false, error = "Accessibility not available")
        
        val elements = accessibilityProvider.elementTable.value
        val element = elements.getOrNull(elementRef.n - 1) ?: return ExecutionResult(command.cmdId, false, error = "Element not found")
        
        val result = accessibilityProvider.pressElement(element) // pressElement handles click via InvokePattern
        return if (result.isSuccess) {
            ExecutionResult(command.cmdId, true, observed = mapOf("action" -> "click_element", "element" -> elementRef.n))
        } else {
            ExecutionResult(command.cmdId, false, error = result.exceptionOrNull()?.message)
        }
    }
    
    private suspend fun executeTypeElement(command: ParsedCommand): ExecutionResult {
        val elementRef = command.element ?: return ExecutionResult(command.cmdId, false, error = "No element reference")
        val text = command.parameters["text"] as String
        val accessibilityProvider = accessibility ?: return ExecutionResult(command.cmdId, false, error = "Accessibility not available")
        
        val elements = accessibilityProvider.elementTable.value
        val element = elements.getOrNull(elementRef.n - 1) ?: return ExecutionResult(command.cmdId, false, error = "Element not found")
        
        val result = accessibilityProvider.typeIntoElement(element, text)
        return if (result.isSuccess) {
            ExecutionResult(command.cmdId, true, observed = mapOf("action" -> "type_element", "element" -> elementRef.n))
        } else {
            ExecutionResult(command.cmdId, false, error = result.exceptionOrNull()?.message)
        }
    }
    
    private suspend fun executeFocusElement(command: ParsedCommand): ExecutionResult {
        val elementRef = command.element ?: return ExecutionResult(command.cmdId, false, error = "No element reference")
        val accessibilityProvider = accessibility ?: return ExecutionResult(command.cmdId, false, error = "Accessibility not available")
        
        val elements = accessibilityProvider.elementTable.value
        val element = elements.getOrNull(elementRef.n - 1) ?: return ExecutionResult(command.cmdId, false, error = "Element not found")
        
        val result = accessibilityProvider.focusElement(element)
        return if (result.isSuccess) {
            ExecutionResult(command.cmdId, true, observed = mapOf("action" -> "focus_element", "element" -> elementRef.n))
        } else {
            ExecutionResult(command.cmdId, false, error = result.exceptionOrNull()?.message)
        }
    }
    
    // ========================================================================
    // DRAWING (Guide mode)
    // ========================================================================
    
    private suspend fun executeDrawing(command: ParsedCommand): ExecutionResult {
        // Drawing commands are handled by the overlay/UI layer
        // Just acknowledge
        return ExecutionResult(command.cmdId, true, observed = mapOf("action" -> "draw", "type" -> command.commandType.name))
    }
    
    // ========================================================================
    // HELPERS
    // ========================================================================
    
    private fun parseKey(keyStr: String): Key? {
        return try {
            Key.valueOf(keyStr.uppercase().replace("-", "_"))
        } catch (e: Exception) {
            // Try common aliases
            when (keyStr.lowercase()) {
                "ctrl", "control" -> Key.CONTROL
                "shift" -> Key.SHIFT
                "alt", "option" -> Key.ALT
                "cmd", "command", "meta", "super", "win", "windows" -> Key.META
                "enter", "return" -> Key.ENTER
                "esc", "escape" -> Key.ESCAPE
                "space", "spc" -> Key.SPACE
                "tab" -> Key.TAB
                "backspace", "back" -> Key.BACKSPACE
                "up", "down", "left", "right" -> Key.valueOf(keyStr.uppercase())
                "f1".."f12" -> Key.valueOf(keyStr.uppercase())
                else -> null
            }
        }
    }
    
    /**
     * Update element table from accessibility provider
     */
    fun updateElementTable(tableId: String, elements: List<AccessibilityElement>) {
        elementTables[tableId] = elements
    }
    
    fun shutdown() {
        scope.cancel()
    }
}

// ============================================================================
// PLATFORM (reused)
// ============================================================================

object Platform {
    enum class Type { WINDOWS, MACOS, LINUX, JVM, UNKNOWN }
    
    val current: Type
        get() {
            val osName = System.getProperty("os.name").lowercase()
            return when {
                osName.contains("windows") -> Type.WINDOWS
                osName.contains("mac") -> Type.MACOS
                osName.contains("linux") -> Type.LINUX
                else -> Type.JVM
            }
        }
}
