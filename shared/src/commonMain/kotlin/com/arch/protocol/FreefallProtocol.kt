package com.arch.protocol

import kotlinx.datetime.Clock
import kotlinx.serialization.*
import kotlinx.serialization.json.Json
import kotlinx.serialization.modules.SerializersModule

/**
 * Freefall Protocol v1 - Kotlin Multiplatform Implementation
 * Based on: https://github.com/walidboulanouar/freefall/blob/main/protocol/freefall-protocol.v1.json
 * 
 * This implements the client-brain WebSocket protocol for screen+voice AI agents.
 * One WebSocket per session at ws://127.0.0.1:8765/v1/session
 * Text frames carry JSON envelopes, binary frames carry media (screen/audio)
 */

// ============================================================================
// CORE ENVELOPE & MESSAGE TYPES
// ============================================================================

@Serializable
sealed class Envelope(
    @SerialName("type") val type: String,
    @SerialName("id") val id: String = "",
    @SerialName("session") val session: String? = null,
    @SerialName("ts") val timestamp: Double = Clock.System.now().toEpochMilliseconds() / 1000.0,
    @SerialName("data") val data: Any? = null
) {
    // Client -> Brain events
    @Serializable data class SessionCreate(
        @SerialName("client") val client: String,
        @SerialName("displays") val displays: List<Display>,
        @SerialName("modes") val modes: List<Mode>,
        @SerialName("mode") val mode: Mode,
        @SerialName("input_backend") val inputBackend: String,
        @SerialName("target_app") val targetApp: String? = null,
        @SerialName("capabilities") val capabilities: List<String> = emptyList(),
        @SerialName("drive_consent") val driveConsent: Boolean = false,
        @SerialName("capture") val capture: Capture = Capture.SCREEN,
        @SerialName("confirmations") val confirmations: Boolean = true,
        @SerialName("platform") val platform: Platform? = null,
        @SerialName("app_notes") val appNotes: Boolean = true,
        @SerialName("owner_nonce") val ownerNonce: String? = null,
        @SerialName("owner_proof") val ownerProof: String? = null
    ) : Envelope("session.create")

    @Serializable data class InputTextAppend(
        @SerialName("text") val text: String,
        @SerialName("routine_only") val routineOnly: Boolean = false,
        @SerialName("replay") val replay: Boolean = false,
        @SerialName("spoken") val spoken: Boolean = false
    ) : Envelope("input.text.append")

    @Serializable object InputAudioEnd : Envelope("input.audio.end")

    @Serializable data class CommandResults(
        @SerialName("results") val results: List<CommandResult>
    ) : Envelope("computer.command.results")

    @Serializable data class InputNack(
        @SerialName("scope") val scope: NackScope,
        @SerialName("cmd_ids") val cmdIds: List<String>,
        @SerialName("released") val released: List<String>
    ) : Envelope("computer.input.nack")

    @Serializable data class TaskAction(
        @SerialName("task_id") val taskId: String
    ) : Envelope("task.activate") {
        constructor(taskId: Int) : this(taskId.toString())
    }

    @Serializable data class TaskDismiss(
        @SerialName("task_id") val taskId: String
    ) : Envelope("task.dismiss") {
        constructor(taskId: Int) : this(taskId.toString())
    }

    @Serializable data class TaskFinish(
        @SerialName("task_id") val taskId: String
    ) : Envelope("task.finish") {
        constructor(taskId: Int) : this(taskId.toString())
    }

    @Serializable data class ConfirmReply(
        @SerialName("confirm_id") val confirmId: String,
        @SerialName("approved") val approved: Boolean
    ) : Envelope("confirm.reply")

    @Serializable data class ClientState(
        @SerialName("held") val held: List<String>,
        @SerialName("frontmost_app") val frontmostApp: String? = null,
        @SerialName("frontmost_bundle") val frontmostBundle: String? = null,
        @SerialName("pointer") val pointer: Pointer,
        @SerialName("drive_consent") val driveConsent: Boolean = false,
        @SerialName("ax_focus") val axFocus: AxFocus? = null,
        @SerialName("frames_held") val framesHeld: String? = null,
        @SerialName("frames_held_since") val framesHeldSince: Double? = null
    ) : Envelope("client.state")

    @Serializable data class FrameMeta(
        @SerialName("seq") val seq: Int,
        @SerialName("width") val width: Int? = null,
        @SerialName("height") val height: Int? = null,
        @SerialName("display") val display: Int? = null,
        @SerialName("scale") val scale: Double? = null,
        @SerialName("changed_rect") val changedRect: List<Int>? = null,
        @SerialName("region") val region: List<Double>? = null,
        @SerialName("windows") val windows: Int? = null,
        @SerialName("captured") val captured: Double? = null
    ) : Envelope("media.frame.meta")

    @Serializable data class LiveStart(
        @SerialName("provider") val provider: String? = null,
        @SerialName("speak") val speak: Boolean? = null
    ) : Envelope("live.start")

    @Serializable object LiveStop : Envelope("live.stop")

    @Serializable data class AxResult(
        @SerialName("query_id") val queryId: String,
        @SerialName("app") val app: String? = null,
        @SerialName("elements") val elements: List<AxElement>,
        @SerialName("windows") val windows: List<List<Int>> = emptyList(),
        @SerialName("frame") val frame: List<Int>? = null
    ) : Envelope("ax.result")

    @Serializable data class AxElements(
        @SerialName("table") val table: String,
        @SerialName("frame_seq") val frameSeq: Int,
        @SerialName("frame") val frame: List<Int>,
        @SerialName("elements") val elements: List<AxElement>,
        @SerialName("truncated") val truncated: Boolean = false,
        @SerialName("unchanged") val unchanged: Boolean = false
    ) : Envelope("ax.elements")

    @Serializable data class MemorySet(
        @SerialName("text") val text: String
    ) : Envelope("memory.set")

    @Serializable data class RoutinesSet(
        @SerialName("routines") val routines: List<Routine>
    ) : Envelope("routines.set")

    @Serializable data class AnswerInsert(
        @SerialName("text") val text: String
    ) : Envelope("answer.insert")

    @Serializable data class DrawEvent(
        @SerialName("kind") val kind: DrawEventKind,
        @SerialName("ids") val ids: List<String> = emptyList(),
        @SerialName("by") val by: DrawEventBy = DrawEventBy.USER
    ) : Envelope("draw.event")

    @Serializable data class AxQuery(
        @SerialName("query_id") val queryId: String,
        @SerialName("app") val app: String? = null
    ) : Envelope("ax.query")

    // Brain -> Client events
    @Serializable data class SessionCreated(
        @SerialName("session") val session: String,
        @SerialName("brain") val brain: String,
        @SerialName("provider") val provider: String? = null,
        @SerialName("decider") val decider: String? = null,
        @SerialName("stt") val stt: String? = null,
        @SerialName("routines") val routines: Boolean = false,
        @SerialName("voice_local") val voiceLocal: Boolean = false,
        @SerialName("owner_proof") val ownerProof: String? = null
    ) : Envelope("session.created")

    @Serializable data class LabelUpdated(
        @SerialName("label") val label: String,
        @SerialName("detail") val detail: String? = null
    ) : Envelope("computer.label.updated")

    @Serializable data class Commands(
        @SerialName("cmds") val cmds: List<WireCommand>,
        @SerialName("turn") val turn: String? = null,
        @SerialName("frame_seq") val frameSeq: Int? = null
    ) : Envelope("computer.commands")

    @Serializable data class SafetyEvent(
        @SerialName("cmd_id") val cmdId: String,
        @SerialName("risk") val risk: Double? = null,
        @SerialName("outcome") val outcome: SafetyOutcome? = null,
        @SerialName("reason") val reason: String? = null,
        @SerialName("target") val target: Target? = null,
        @SerialName("frame_seq") val frameSeq: Int? = null,
        @SerialName("withdrawn") val withdrawn: Boolean = false
    ) : Envelope("computer.safety.started") {
        constructor(
            cmdId: String,
            risk: Double? = null,
            outcome: SafetyOutcome? = null,
            reason: String? = null,
            target: Target? = null,
            frameSeq: Int? = null,
            withdrawn: Boolean = false,
            type: String = "computer.safety.finished"
        ) : this(cmdId, risk, outcome, reason, target, frameSeq, withdrawn) {
            this.type = type
        }
    }

    @Serializable data class ConfirmRequest(
        @SerialName("confirm_id") val confirmId: String,
        @SerialName("cmd_id") val cmdId: String? = null,
        @SerialName("summary") val summary: String,
        @SerialName("countdown_s") val countdownSec: Double
    ) : Envelope("confirm.request")

    @Serializable data class InkDraw(
        @SerialName("shape") val shape: InkShape,
        @SerialName("params") val params: Map<String, Any>,
        @SerialName("color") val color: String? = null,
        @SerialName("ttl_ms") val ttlMs: Int? = null
    ) : Envelope("ink.draw")

    @Serializable data class Say(
        @SerialName("text") val text: String
    ) : Envelope("say")

    @Serializable data class TaskUpdated(
        @SerialName("task_id") val taskId: String,
        @SerialName("state") val state: TaskState,
        @SerialName("title") val title: String,
        @SerialName("notes") val notes: List<String> = emptyList(),
        @SerialName("routine") val routine: RoutinePlan? = null,
        @SerialName("origin") val origin: TaskOrigin = TaskOrigin.USER
    ) : Envelope("task.updated") {
        constructor(taskId: Int, state: TaskState, title: String) : this(taskId.toString(), state, title)
    }

    @Serializable data class ClockReport(
        @SerialName("cmd_id") val cmdId: String,
        @SerialName("obs") val obs: Double? = null,
        @SerialName("net") val net: Double? = null,
        @SerialName("inf") val inf: Double? = null,
        @SerialName("line") val line: Double? = null,
        @SerialName("disp") val disp: Double? = null,
        @SerialName("app") val app: Double? = null,
        @SerialName("fb") val fb: Double? = null
    ) : Envelope("clock.report")

    @Serializable data class Error(
        @SerialName("code") val code: String,
        @SerialName("message") val message: String,
        @SerialName("speech_fallback") val speechFallback: Boolean = false
    ) : Envelope("error")

    @Serializable data class LiveState(
        @SerialName("on") val on: Boolean,
        @SerialName("provider") val provider: String? = null,
        @SerialName("fps") val fps: Double? = null,
        @SerialName("audio_rate") val audioRate: Int? = null,
        @SerialName("error") val error: String? = null
    ) : Envelope("live.state")

    @Serializable data class LiveTranscript(
        @SerialName("role") val role: LiveRole,
        @SerialName("text") val text: String,
        @SerialName("final") val isFinal: Boolean = false
    ) : Envelope("live.transcript")

    @Serializable data class LiveActivity(
        @SerialName("who") val who: LiveRole,
        @SerialName("active") val active: Boolean,
        @SerialName("interrupted") val interrupted: Boolean = false
    ) : Envelope("live.activity")

    @Serializable data class AxQueryBrain(
        @SerialName("query_id") val queryId: String,
        @SerialName("app") val app: String? = null
    ) : Envelope("ax.query")
}

// ============================================================================
// SUPPORTING DATA CLASSES
// ============================================================================

@Serializable
data class Display(
    @SerialName("id") val id: Int,
    @SerialName("width_pt") val widthPt: Double,
    @SerialName("height_pt") val heightPt: Double,
    @SerialName("scale") val scale: Double,
    @SerialName("origin") val origin: List<Double>
)

@Serializable
enum class Mode {
    @SerialName("dry-run") DRY_RUN,
    @SerialName("background") BACKGROUND,
    @SerialName("drive") DRIVE,
    @SerialName("guide") GUIDE
}

@Serializable
enum class Capture {
    @SerialName("screen") SCREEN,
    @SerialName("app") APP
}

@Serializable
enum class Platform {
    @SerialName("macos") MACOS,
    @SerialName("windows") WINDOWS,
    @SerialName("linux") LINUX
}

@Serializable
enum class NackScope {
    @SerialName("user-input") USER_INPUT,
    @SerialName("escape") ESCAPE,
    @SerialName("permission") PERMISSION
}

@Serializable
data class Pointer(
    @SerialName("x") val x: Double,
    @SerialName("y") val y: Double
)

@Serializable
data class AxFocus(
    @SerialName("role") val role: String,
    @SerialName("title") val title: String,
    @SerialName("context") val context: String? = null,
    @SerialName("after_cmd") val afterCmd: String? = null
)

@Serializable
data class AxElement(
    @SerialName("n") val n: Int,
    @SerialName("role") val role: String,
    @SerialName("title") val title: String? = null,
    @SerialName("label") val label: String? = null,
    @SerialName("placeholder") val placeholder: String? = null,
    @SerialName("id") val id: String? = null,
    @SerialName("value") val value: String? = null,
    @SerialName("enabled") val enabled: Boolean = true,
    @SerialName("help") val help: String? = null,
    @SerialName("ancestor") val ancestor: String? = null,
    @SerialName("dialog") val dialog: String? = null,
    @SerialName("layer") val layer: String? = null,
    @SerialName("x") val x: Int,
    @SerialName("y") val y: Int,
    @SerialName("w") val w: Int,
    @SerialName("h") val h: Int
)

@Serializable
enum class DrawEventKind {
    @SerialName("cleared") CLEARED,
    @SerialName("dismissed") DISMISSED,
    @SerialName("moved") MOVED,
    @SerialName("paused") PAUSED,
    @SerialName("resumed") RESUMED
}

@Serializable
enum class DrawEventBy {
    @SerialName("user") USER,
    @SerialName("client") CLIENT
}

@Serializable
data class CommandResult(
    @SerialName("cmd_id") val cmdId: String,
    @SerialName("ok") val ok: Boolean,
    @SerialName("at") val at: Double,
    @SerialName("error") val error: String? = null,
    @SerialName("observed") val observed: Map<String, Any>? = null
)

@Serializable
data class WireCommand(
    @SerialName("cmd_id") val cmdId: String,
    @SerialName("line") val line: String,
    @SerialName("seq") val seq: Int? = null,
    @SerialName("frame_seq") val frameSeq: Int? = null,
    @SerialName("mode") val mode: Mode? = null,
    @SerialName("target") val target: Target? = null,
    @SerialName("element") val element: ElementRef? = null,
    @SerialName("ax_only") val axOnly: Boolean = false,
    @SerialName("image") val image: ImageData? = null
)

@Serializable
data class Target(
    @SerialName("x") val x: Double,
    @SerialName("y") val y: Double,
    @SerialName("display") val display: Int? = null
)

@Serializable
data class ElementRef(
    @SerialName("table") val table: String,
    @SerialName("n") val n: Int
)

@Serializable
data class ImageData(
    @SerialName("png") val png: String, // base64
    @SerialName("width") val width: Int,
    @SerialName("height") val height: Int
)

@Serializable
enum class SafetyOutcome {
    @SerialName("allow") ALLOW,
    @SerialName("confirm") CONFIRM,
    @SerialName("block") BLOCK
}

@Serializable
enum class InkShape {
    @SerialName("circle") CIRCLE,
    @SerialName("rect") RECT,
    @SerialName("arrow") ARROW,
    @SerialName("line") LINE,
    @SerialName("text") TEXT,
    @SerialName("clear") CLEAR
}

@Serializable
enum class TaskState {
    @SerialName("active") ACTIVE,
    @SerialName("queued") QUEUED,
    @SerialName("done") DONE,
    @SerialName("stopped") STOPPED
}

@Serializable
enum class TaskOrigin {
    @SerialName("user") USER,
    @SerialName("model") MODEL
}

@Serializable
enum class LiveRole {
    @SerialName("user") USER,
    @SerialName("agent") AGENT
}

@Serializable
data class Routine(
    @SerialName("name") val name: String,
    @SerialName("plan") val plan: RoutinePlan
)

@Serializable
data class RoutinePlan(
    @SerialName("request") val request: String,
    @SerialName("target") val target: String,
    @SerialName("steps") val steps: List<RoutineStep>
)

@Serializable
data class RoutineStep(
    @SerialName("action") val action: RoutineAction,
    @SerialName("role") val role: String? = null,
    @SerialName("label") val label: String? = null,
    @SerialName("word") val word: Int? = null
) {
    // Validation: plan action has no role/label/word; others need role+label; type needs word
}

@Serializable
enum class RoutineAction {
    @SerialName("press") PRESS,
    @SerialName("focus") FOCUS,
    @SerialName("type") TYPE,
    @SerialName("plan") PLAN
}

// ============================================================================
// JSON SERIALIZATION CONFIGURATION
// ============================================================================

object FreefallJson {
    val json: Json = Json {
        ignoreUnknownKeys = false
        allowStructuredMapKeys = true
        prettyPrint = true
        isLenient = false
        coerceInputValues = false
        explicitNulls = true
        useArrayPolymorphism = true
        serializersModule = SerializersModule {
            // Register polymorphic serializers for sealed classes
            polymorphic(Envelope::class) {
                // Client -> Brain
                subclass(Envelope.SessionCreate::class)
                subclass(Envelope.InputTextAppend::class)
                subclass(Envelope.InputAudioEnd::class)
                subclass(Envelope.CommandResults::class)
                subclass(Envelope.InputNack::class)
                subclass(Envelope.TaskAction::class)
                subclass(Envelope.TaskDismiss::class)
                subclass(Envelope.TaskFinish::class)
                subclass(Envelope.ConfirmReply::class)
                subclass(Envelope.ClientState::class)
                subclass(Envelope.FrameMeta::class)
                subclass(Envelope.LiveStart::class)
                subclass(Envelope.LiveStop::class)
                subclass(Envelope.AxResult::class)
                subclass(Envelope.AxElements::class)
                subclass(Envelope.MemorySet::class)
                subclass(Envelope.RoutinesSet::class)
                subclass(Envelope.AnswerInsert::class)
                subclass(Envelope.DrawEvent::class)
                subclass(Envelope.AxQuery::class)
                // Brain -> Client
                subclass(Envelope.SessionCreated::class)
                subclass(Envelope.LabelUpdated::class)
                subclass(Envelope.Commands::class)
                subclass(Envelope.SafetyEvent::class)
                subclass(Envelope.ConfirmRequest::class)
                subclass(Envelope.InkDraw::class)
                subclass(Envelope.Say::class)
                subclass(Envelope.TaskUpdated::class)
                subclass(Envelope.ClockReport::class)
                subclass(Envelope.Error::class)
                subclass(Envelope.LiveState::class)
                subclass(Envelope.LiveTranscript::class)
                subclass(Envelope.LiveActivity::class)
                subclass(Envelope.AxQueryBrain::class)
            }
        }
    }
}

// ============================================================================
// MEDIA FRAME TYPES (Binary frames)
// ============================================================================

/**
 * Media frame header: 13 bytes big-endian
 * struct >BdI = uint8 kind, float64 ts, uint32 seq
 */
@Serializable
data class MediaHeader(
    val kind: MediaKind,
    val timestamp: Double,
    val sequence: Int
)

enum class MediaKind(val value: Byte) {
    SCREEN_FRAME(1),  // JPEG
    AUDIO_IN(2),      // PCM16 24kHz mono
    VOICE_OUT(3)      // PCM16 24kHz mono
}

@Serializable
data class MediaFrame(
    val header: MediaHeader,
    val payload: ByteArray
)

// ============================================================================
// PROTOCOL CONSTANTS
// ============================================================================

object ProtocolConstants {
    const val PROTOCOL_VERSION = 1
    const val DEFAULT_ENDPOINT = "ws://127.0.0.1:8765/v1/session"
    const val MEDIA_HEADER_BYTES = 13
    const val MEDIA_HEADER_FORMAT = ">BdI" // big-endian: uint8, float64, uint32
    
    // Capabilities
    const val CAP_AX_QUERY = "ax.query"
    const val CAP_AX_ELEMENTS = "ax.elements"
    const val CAP_LIVE = "live"
    const val CAP_VOICE_OUT = "voice.out"
    const val CAP_DRAW = "draw"
    const val CAP_DRAW_VISIBLE = "draw.visible"
    const val CAP_ROUTINES = "routines"
    
    // Default mode
    const val DEFAULT_MODE = Mode.DRY_RUN
    
    // Modes supported
    val SUPPORTED_MODES = listOf(Mode.DRY_RUN, Mode.BACKGROUND, Mode.DRIVE, Mode.GUIDE)
}

// ============================================================================
// EXTENSION FUNCTIONS
// ============================================================================

fun Envelope.toJsonString(): String = FreefallJson.json.encodeToString(this)

fun String.toEnvelope(): Envelope = FreefallJson.json.decodeFromString(this)

fun MediaFrame.toByteArray(): ByteArray {
    val buffer = ByteArray(MEDIA_HEADER_BYTES + payload.size)
    // Write header: kind (1 byte), timestamp (8 bytes), sequence (4 bytes) - all big-endian
    buffer[0] = header.kind.value
    // timestamp as double (8 bytes)
    val tsBits = java.lang.Double.doubleToLongBits(header.timestamp)
    for (i in 0..7) {
        buffer[1 + i] = (tsBits.ushr(56 - i * 8)).toByte()
    }
    // sequence as uint32 (4 bytes)
    for (i in 0..3) {
        buffer[9 + i] = (header.sequence.ushr(24 - i * 8)).toByte()
    }
    // payload
    payload.copyInto(buffer, MEDIA_HEADER_BYTES)
    return buffer
}

companion object MediaFrame {
    fun fromByteArray(data: ByteArray): MediaFrame {
        require(data.size >= MEDIA_HEADER_BYTES) { "Data too short for media header" }
        val kind = MediaKind.valueOf(data[0].toInt())
        var tsBits = 0L
        for (i in 0..7) {
            tsBits = (tsBits shl 8) | (data[1 + i].toLong() and 0xFF)
        }
        val timestamp = java.lang.Double.longBitsToDouble(tsBits)
        var seq = 0
        for (i in 0..3) {
            seq = (seq shl 8) | (data[9 + i].toInt() and 0xFF)
        }
        val payload = data.copyOfRange(MEDIA_HEADER_BYTES, data.size)
        return MediaFrame(MediaHeader(kind, timestamp, seq), payload)
    }
}
