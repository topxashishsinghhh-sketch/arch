package com.arch.ai

import com.archai.skydive.protocol.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.datetime.Clock
import kotlinx.serialization.*
import kotlinx.serialization.json.Json
import java.util.concurrent.atomic.AtomicReference

/**
 * AI Providers Module - Connects to various LLM providers for the planner/decider
 * Supports: OpenAI, Anthropic, Gemini, OpenRouter, Ollama, LM Studio, vLLM, Custom OpenAI-compatible
 */

// ============================================================================
// CONFIGURATION
// ============================================================================

@Serializable
data class AiConfig(
    val provider: AiProvider = AiProvider.OPENAI,
    val model: String = "gpt-4o",
    val apiKey: String? = null,
    val baseUrl: String? = null,
    val temperature: Double = 0.0,
    val maxTokens: Int = 4096,
    val timeoutSeconds: Int = 120,
    val systemPrompt: String = DEFAULT_SYSTEM_PROMPT,
    val enableStreaming: Boolean = true,
    // Decider config (for safety gate)
    val deciderProvider: AiProvider = AiProvider.OPENAI,
    val deciderModel: String = "gpt-4o-mini",
    val deciderApiKey: String? = null,
    val deciderBaseUrl: String? = null
)

enum class AiProvider {
    OPENAI,           // OpenAI API
    ANTHROPIC,        // Anthropic Claude
    GEMINI,           // Google Gemini
    OPENROUTER,       // OpenRouter (multiple models)
    OLLAMA,           // Local Ollama
    LM_STUDIO,        // Local LM Studio
    VLLM,             // Local vLLM
    OPENAI_COMPATIBLE, // Any OpenAI-compatible endpoint
    CHATGPT_CLI,      // Codex CLI (ChatGPT plan)
    FAKE              // For testing/dry-run
}

companion object AiConfig {
    const val DEFAULT_SYSTEM_PROMPT = """
        You are a computer control agent. You see the user's screen continuously and can control their mouse and keyboard.
        
        Write one command per line. Commands execute immediately as you write them.
        
        Available commands:
        - move X Y              - Move mouse to coordinates
        - click X Y [button] [xN] - Click at coordinates (button: left/right/middle, xN: repeat)
        - double X Y            - Double click
        - drag X1 Y1 X2 Y2      - Drag from X1,Y1 to X2,Y2
        - scroll X Y DX DY      - Scroll at X,Y by DX,DY
        - type "text"           - Type text (use quotes for spaces/special chars)
        - press KEY[+KEY]       - Press key combination (e.g., ctrl+c, cmd+v, enter)
        - hold KEY              - Hold key down
        - release KEY           - Release held key
        - wait MS               - Wait milliseconds
        - hold mouse [button]   - Hold mouse button
        - release mouse         - Release mouse button
        - inspect X Y W H       - Describe region at X,Y,W,H
        - say "text"            - Speak a short reply to user
        - done "summary"        - Task complete, provide summary
        - task add "..."        - Add sub-task
        - task activate ID      - Switch to sub-task
        - task done ID          - Complete sub-task
        - note "..."            - Add note for context
        - point "description"   - Guide mode: point at element (no click)
        - open "name"           - Open app, folder, or URL
        - copy X Y W H          - Copy screen region to clipboard
        - press #N              - Press accessibility element N
        - click #N              - Click accessibility element N
        - type #N "text"        - Type into accessibility element N
        - focus #N              - Focus accessibility element N
        
        Drawing commands (Guide mode):
        - circle X Y R ["label"]   - Draw circle
        - box X Y W H ["label"]    - Draw box/highlight
        - arrow X1 Y1 X2 Y2 ["label"] - Draw arrow
        - highlight X Y W H        - Highlight region
        - clear                    - Clear all drawings
        - label X Y "text"         - Text label
        - card X Y "text"          - Answer card
        
        Coordinates are in screenshot pixels. Use element references (#N) when available.
        
        Safety: Confirm before send, delete, pay, or enter credentials.
        """.trimIndent()
}

// ============================================================================
// AI CLIENT INTERFACE
// ============================================================================

interface AiClient {
    val provider: AiProvider
    val model: String
    val state: StateFlow<AiState>
    
    suspend fun initialize(config: AiConfig): Result<Unit>
    suspend fun complete(request: CompletionRequest): Result<CompletionResponse>
    suspend fun stream(request: CompletionRequest): Flow<StreamChunk>
    suspend fun shutdown(): Result<Unit>
    
    companion object {
        fun create(config: AiConfig): AiClient {
            return when (config.provider) {
                AiProvider.OPENAI -> OpenAiClient(config)
                AiProvider.ANTHROPIC -> AnthropicClient(config)
                AiProvider.GEMINI -> GeminiClient(config)
                AiProvider.OPENROUTER -> OpenRouterClient(config)
                AiProvider.OLLAMA -> OllamaClient(config)
                AiProvider.LM_STUDIO -> LMStudioClient(config)
                AiProvider.VLLM -> VLLMClient(config)
                AiProvider.OPENAI_COMPATIBLE -> OpenAiCompatibleClient(config)
                AiProvider.CHATGPT_CLI -> ChatGptCliClient(config)
                AiProvider.FAKE -> FakeAiClient(config)
            }
        }
    }
}

enum class AiState {
    UNINITIALIZED, INITIALIZING, READY, PROCESSING, ERROR
}

@Serializable
data class CompletionRequest(
    val messages: List<ChatMessage>,
    val temperature: Double = 0.0,
    val maxTokens: Int = 4096,
    val stream: Boolean = false,
    val tools: List<Tool>? = null,
    val toolChoice: String? = null,
    val responseFormat: ResponseFormat? = null
)

@Serializable
data class ChatMessage(
    val role: String, // "system", "user", "assistant", "tool"
    val content: String?,
    val name: String? = null,
    val toolCallId: String? = null,
    val toolCalls: List<ToolCall>? = null
) {
    companion object {
        fun system(content: String) = ChatMessage("system", content)
        fun user(content: String) = ChatMessage("user", content)
        fun assistant(content: String) = ChatMessage("assistant", content)
        fun tool(content: String, toolCallId: String) = ChatMessage("tool", content, toolCallId = toolCallId)
    }
}

@Serializable
data class ToolCall(
    val id: String,
    val type: String = "function",
    val function: FunctionCall
)

@Serializable
data class FunctionCall(
    val name: String,
    val arguments: String // JSON string
)

@Serializable
data class Tool(
    val type: String = "function",
    val function: FunctionDef
)

@Serializable
data class FunctionDef(
    val name: String,
    val description: String,
    val parameters: Map<String, Any> // JSON Schema
)

@Serializable
data class ResponseFormat(
    val type: String = "text", // "text", "json_object", "json_schema"
    val jsonSchema: Map<String, Any>? = null
)

@Serializable
data class CompletionResponse(
    val id: String,
    val model: String,
    val choices: List<Choice>,
    val usage: Usage? = null
)

@Serializable
data class Choice(
    val index: Int,
    val message: ChatMessage,
    val finishReason: String? = null
)

@Serializable
data class Usage(
    val promptTokens: Int,
    val completionTokens: Int,
    val totalTokens: Int
)

@Serializable
data class StreamChunk(
    val id: String,
    val choices: List<StreamChoice>
)

@Serializable
data class StreamChoice(
    val index: Int,
    val delta: ChatMessage,
    val finishReason: String? = null
)

// ============================================================================
// BASE HTTP CLIENT
// ============================================================================

abstract class BaseHttpClient(protected val config: AiConfig) : AiClient {
    protected val httpClient = io.ktor.client.HttpClient(io.ktor.client.engine.cio.CIO) {
        install(io.ktor.client.plugins.logging.Logging) {
            level = io.ktor.client.plugins.logging.LogLevel.NONE
        }
        install(io.ktor.serialization.kotlinx.json.KotlinxSerializationPlugin) {
            json = Json { ignoreUnknownKeys = true }
        }
    }
    
    override val state = MutableStateFlow(AiState.UNINITIALIZED)
    
    override suspend fun initialize(config: AiConfig): Result<Unit> {
        state.value = AiState.INITIALIZING
        return try {
            validateConfig(config)
            state.value = AiState.READY
            Result.success(Unit)
        } catch (e: Exception) {
            state.value = AiState.ERROR
            Result.failure(e)
        }
    }
    
    protected abstract fun validateConfig(config: AiConfig)
    protected abstract val endpoint: String
    protected abstract fun buildHeaders(): Map<String, String>
    
    override suspend fun complete(request: CompletionRequest): Result<CompletionResponse> {
        state.value = AiState.PROCESSING
        return try {
            val response = httpClient.post<CompletionResponse> {
                url(endpoint)
                headers { buildHeaders().forEach { (k, v) -> append(k, v) } }
                contentType(io.ktor.http.ContentType.Application.Json)
                setBody(request)
            }
            state.value = AiState.READY
            Result.success(response)
        } catch (e: Exception) {
            state.value = AiState.ERROR
            Result.failure(e)
        }
    }
    
    override suspend fun stream(request: CompletionRequest): Flow<StreamChunk> {
        state.value = AiState.PROCESSING
        return callbackFlow {
            try {
                httpClient.execute<HttpResponse> {
                    url(endpoint)
                    method = io.ktor.http.HttpMethod.Post
                    headers { buildHeaders().forEach { (k, v) -> append(k, v) } }
                    contentType(io.ktor.http.ContentType.Application.Json)
                    setBody(request.copy(stream = true))
                }.bodyAsChannel().consumeEach { bytes ->
                    val text = String(bytes.readRemaining())
                    // Parse SSE format
                    for (line in text.lines()) {
                        if (line.startsWith("data: ")) {
                            val data = line.substring(6)
                            if (data != "[DONE]") {
                                try {
                                    val chunk = Json { ignoreUnknownKeys = true }.decodeFromString<StreamChunk>(data)
                                    trySend(chunk)
                                } catch (e: Exception) {
                                    // Ignore parse errors
                                }
                            }
                        }
                    }
                }
            } catch (e: Exception) {
                close(e)
            } finally {
                state.value = AiState.READY
            }
        }
    }
    
    override suspend fun shutdown(): Result<Unit> {
        httpClient.close()
        state.value = AiState.UNINITIALIZED
        Result.success(Unit)
    }
}

// ============================================================================
// PROVIDER IMPLEMENTATIONS
// ============================================================================

// OpenAI
class OpenAiClient(config: AiConfig) : BaseHttpClient(config) {
    override val provider = AiProvider.OPENAI
    override val model = config.model
    
    override val endpoint = "${config.baseUrl ?: "https://api.openai.com"}/v1/chat/completions"
    
    override fun validateConfig(config: AiConfig) {
        if (config.apiKey == null || config.apiKey!.isBlank()) {
            throw IllegalArgumentException("OpenAI API key required")
        }
    }
    
    override fun buildHeaders() = mapOf(
        "Authorization" to "Bearer ${config.apiKey}",
        "Content-Type" to "application/json"
    )
}

// Anthropic
class AnthropicClient(config: AiConfig) : BaseHttpClient(config) {
    override val provider = AiProvider.ANTHROPIC
    override val model = config.model
    
    override val endpoint = "${config.baseUrl ?: "https://api.anthropic.com"}/v1/messages"
    
    override fun validateConfig(config: AiConfig) {
        if (config.apiKey == null || config.apiKey!.isBlank()) {
            throw IllegalArgumentException("Anthropic API key required")
        }
    }
    
    override fun buildHeaders() = mapOf(
        "x-api-key" to config.apiKey!!,
        "anthropic-version" to "2023-06-01",
        "Content-Type" to "application/json"
    )
    
    override suspend fun complete(request: CompletionRequest): Result<CompletionResponse> {
        state.value = AiState.PROCESSING
        return try {
            // Convert to Anthropic format
            val anthropicRequest = AnthropicRequest(
                model = config.model,
                messages = request.messages.map { msg ->
                    AnthropicMessage(msg.role, msg.content ?: "")
                },
                max_tokens = request.maxTokens,
                temperature = request.temperature,
                stream = request.stream,
                system = request.messages.firstOrNull { it.role == "system" }?.content
            )
            
            val response = httpClient.post<AnthropicResponse> {
                url(endpoint)
                headers { buildHeaders().forEach { (k, v) -> append(k, v) } }
                contentType(io.ktor.http.ContentType.Application.Json)
                setBody(anthropicRequest)
            }
            
            // Convert back to OpenAI format
            val completionResponse = CompletionResponse(
                id = response.id,
                model = response.model,
                choices = listOf(Choice(
                    index = 0,
                    message = ChatMessage.assistant(response.content.firstOrNull()?.text ?: ""),
                    finishReason = response.stop_reason
                )),
                usage = Usage(
                    promptTokens = response.usage.input_tokens,
                    completionTokens = response.usage.output_tokens,
                    totalTokens = response.usage.input_tokens + response.usage.output_tokens
                )
            )
            
            state.value = AiState.READY
            Result.success(completionResponse)
        } catch (e: Exception) {
            state.value = AiState.ERROR
            Result.failure(e)
        }
    }
    
    @Serializable
    private data class AnthropicRequest(
        val model: String,
        val messages: List<AnthropicMessage>,
        val max_tokens: Int,
        val temperature: Double,
        val stream: Boolean,
        val system: String? = null
    )
    
    @Serializable
    private data class AnthropicMessage(
        val role: String,
        val content: String
    )
    
    @Serializable
    private data class AnthropicResponse(
        val id: String,
        val model: String,
        val content: List<AnthropicContent>,
        val stop_reason: String?,
        val usage: AnthropicUsage
    )
    
    @Serializable
    private data class AnthropicContent(
        val type: String,
        val text: String
    )
    
    @Serializable
    private data class AnthropicUsage(
        val input_tokens: Int,
        val output_tokens: Int
    )
}

// Gemini
class GeminiClient(config: AiConfig) : BaseHttpClient(config) {
    override val provider = AiProvider.GEMINI
    override val model = config.model
    
    override val endpoint = "${config.baseUrl ?: "https://generativelanguage.googleapis.com"}/v1beta/models/${config.model}:generateContent"
    
    override fun validateConfig(config: AiConfig) {
        if (config.apiKey == null || config.apiKey!.isBlank()) {
            throw IllegalArgumentException("Gemini API key required")
        }
    }
    
    override fun buildHeaders() = mapOf(
        "Content-Type" to "application/json"
    )
    
    override suspend fun complete(request: CompletionRequest): Result<CompletionResponse> {
        state.value = AiState.PROCESSING
        return try {
            val geminiRequest = GeminiRequest(
                contents = request.messages.map { msg ->
                    GeminiContent(
                        role = when (msg.role) { "user" -> "user", "assistant" -> "model", else -> "user" },
                        parts = listOf(GeminiPart(text = msg.content ?: ""))
                    )
                },
                generationConfig = GeminiGenerationConfig(
                    temperature = request.temperature,
                    maxOutputTokens = request.maxTokens
                )
            )
            
            val response = httpClient.post<GeminiResponse> {
                url("$endpoint?key=${config.apiKey}")
                headers { buildHeaders().forEach { (k, v) -> append(k, v) } }
                contentType(io.ktor.http.ContentType.Application.Json)
                setBody(geminiRequest)
            }
            
            val completionResponse = CompletionResponse(
                id = UUID.randomUUID().toString(),
                model = config.model,
                choices = response.candidates?.mapIndexed { idx, candidate ->
                    Choice(
                        index = idx,
                        message = ChatMessage.assistant(candidate.content.parts.firstOrNull()?.text ?: ""),
                        finishReason = candidate.finishReason
                    )
                } ?: emptyList(),
                usage = Usage(
                    promptTokens = response.usageMetadata?.promptTokenCount ?: 0,
                    completionTokens = response.usageMetadata?.candidatesTokenCount ?: 0,
                    totalTokens = response.usageMetadata?.totalTokenCount ?: 0
                )
            )
            
            state.value = AiState.READY
            Result.success(completionResponse)
        } catch (e: Exception) {
            state.value = AiState.ERROR
            Result.failure(e)
        }
    }
    
    @Serializable
    private data class GeminiRequest(
        val contents: List<GeminiContent>,
        val generationConfig: GeminiGenerationConfig
    )
    
    @Serializable
    private data class GeminiContent(
        val role: String,
        val parts: List<GeminiPart>
    )
    
    @Serializable
    private data class GeminiPart(
        val text: String
    )
    
    @Serializable
    private data class GeminiGenerationConfig(
        val temperature: Double,
        val maxOutputTokens: Int
    )
    
    @Serializable
    private data class GeminiResponse(
        val candidates: List<GeminiCandidate>? = null,
        val usageMetadata: GeminiUsageMetadata? = null
    )
    
    @Serializable
    private data class GeminiCandidate(
        val content: GeminiContent,
        val finishReason: String? = null
    )
    
    @Serializable
    private data class GeminiUsageMetadata(
        val promptTokenCount: Int,
        val candidatesTokenCount: Int,
        val totalTokenCount: Int
    )
}

// OpenRouter
class OpenRouterClient(config: AiConfig) : BaseHttpClient(config) {
    override val provider = AiProvider.OPENROUTER
    override val model = config.model
    
    override val endpoint = "${config.baseUrl ?: "https://openrouter.ai/api"}/v1/chat/completions"
    
    override fun validateConfig(config: AiConfig) {
        if (config.apiKey == null || config.apiKey!.isBlank()) {
            throw IllegalArgumentException("OpenRouter API key required")
        }
    }
    
    override fun buildHeaders() = mapOf(
        "Authorization" to "Bearer ${config.apiKey}",
        "Content-Type" to "application/json",
        "HTTP-Referer" to "https://github.com/archai/skydive-replacement",
        "X-Title" to "Skydive Replacement"
    )
}

// Ollama (local)
class OllamaClient(config: AiConfig) : BaseHttpClient(config) {
    override val provider = AiProvider.OLLAMA
    override val model = config.model
    
    override val endpoint = "${config.baseUrl ?: "http://localhost:11434"}/api/chat"
    
    override fun validateConfig(config: AiConfig) {
        // No API key needed for local Ollama
    }
    
    override fun buildHeaders() = mapOf(
        "Content-Type" to "application/json"
    )
    
    override suspend fun complete(request: CompletionRequest): Result<CompletionResponse> {
        state.value = AiState.PROCESSING
        return try {
            val ollamaRequest = OllamaRequest(
                model = config.model,
                messages = request.messages.map { msg ->
                    OllamaMessage(msg.role, msg.content ?: "")
                },
                stream = request.stream,
                options = OllamaOptions(
                    temperature = request.temperature,
                    num_predict = request.maxTokens
                )
            )
            
            val response = httpClient.post<OllamaResponse> {
                url(endpoint)
                headers { buildHeaders().forEach { (k, v) -> append(k, v) } }
                contentType(io.ktor.http.ContentType.Application.Json)
                setBody(ollamaRequest)
            }
            
            val completionResponse = CompletionResponse(
                id = UUID.randomUUID().toString(),
                model = response.model,
                choices = listOf(Choice(
                    index = 0,
                    message = ChatMessage.assistant(response.message.content),
                    finishReason = if (response.done) "stop" else null
                )),
                usage = Usage(
                    promptTokens = response.prompt_eval_count,
                    completionTokens = response.eval_count,
                    totalTokens = response.prompt_eval_count + response.eval_count
                )
            )
            
            state.value = AiState.READY
            Result.success(completionResponse)
        } catch (e: Exception) {
            state.value = AiState.ERROR
            Result.failure(e)
        }
    }
    
    @Serializable
    private data class OllamaRequest(
        val model: String,
        val messages: List<OllamaMessage>,
        val stream: Boolean,
        val options: OllamaOptions
    )
    
    @Serializable
    private data class OllamaMessage(
        val role: String,
        val content: String
    )
    
    @Serializable
    private data class OllamaOptions(
        val temperature: Double,
        val num_predict: Int
    )
    
    @Serializable
    private data class OllamaResponse(
        val model: String,
        val message: OllamaMessage,
        val done: Boolean,
        val prompt_eval_count: Int,
        val eval_count: Int
    )
}

// LM Studio (local, OpenAI-compatible)
class LMStudioClient(config: AiConfig) : OpenAiCompatibleClient(config) {
    override val provider = AiProvider.LM_STUDIO
    
    override val endpoint = "${config.baseUrl ?: "http://localhost:1234"}/v1/chat/completions"
    
    override fun validateConfig(config: AiConfig) {
        // LM Studio doesn't require API key by default
    }
}

// vLLM (local, OpenAI-compatible)
class VLLMClient(config: AiConfig) : OpenAiCompatibleClient(config) {
    override val provider = AiProvider.VLLM
    
    override val endpoint = "${config.baseUrl ?: "http://localhost:8000"}/v1/chat/completions"
    
    override fun validateConfig(config: AiConfig) {
        // vLLM doesn't require API key by default
    }
}

// Generic OpenAI-compatible
class OpenAiCompatibleClient(config: AiConfig) : BaseHttpClient(config) {
    override val provider = AiProvider.OPENAI_COMPATIBLE
    override val model = config.model
    
    override val endpoint = "${config.baseUrl ?: "http://localhost:8000"}/v1/chat/completions"
    
    override fun validateConfig(config: AiConfig) {
        // Optional API key
    }
    
    override fun buildHeaders() = mapOf(
        "Authorization" to "Bearer ${config.apiKey ?: "dummy"}",
        "Content-Type" to "application/json"
    )
}

// ChatGPT CLI (Codex)
class ChatGptCliClient(config: AiConfig) : AiClient {
    override val provider = AiProvider.CHATGPT_CLI
    override val model = config.model
    override val state = MutableStateFlow(AiState.UNINITIALIZED)
    
    override suspend fun initialize(config: AiConfig): Result<Unit> {
        state.value = AiState.INITIALIZING
        // Check if codex CLI is available
        return try {
            val process = ProcessBuilder("codex", "--version").start()
            process.waitFor()
            if (process.exitValue() == 0) {
                state.value = AiState.READY
                Result.success(Unit)
            } else {
                state.value = AiState.ERROR
                Result.failure(Exception("Codex CLI not found"))
            }
        } catch (e: Exception) {
            state.value = AiState.ERROR
            Result.failure(Exception("Codex CLI not available: ${e.message}"))
        }
    }
    
    override suspend fun complete(request: CompletionRequest): Result<CompletionResponse> {
        state.value = AiState.PROCESSING
        return try {
            // Use codex CLI with the prompt
            val prompt = request.messages.map { "${it.role}: ${it.content}" }.joinToString("\n\n")
            val process = ProcessBuilder("codex", "exec", prompt).start()
            val output = process.inputStream.readBytes().decodeToString()
            process.waitFor()
            
            val completionResponse = CompletionResponse(
                id = UUID.randomUUID().toString(),
                model = "chatgpt-cli",
                choices = listOf(Choice(
                    index = 0,
                    message = ChatMessage.assistant(output.trim()),
                    finishReason = "stop"
                )),
                usage = Usage(0, 0, 0)
            )
            
            state.value = AiState.READY
            Result.success(completionResponse)
        } catch (e: Exception) {
            state.value = AiState.ERROR
            Result.failure(e)
        }
    }
    
    override suspend fun stream(request: CompletionRequest): Flow<StreamChunk> {
        return channelFlow {
            val result = complete(request)
            if (result.isSuccess) {
                val response = result.getOrNull()!!
                send(StreamChunk(
                    id = response.id,
                    choices = response.choices.map { choice ->
                        StreamChoice(
                            index = choice.index,
                            delta = choice.message,
                            finishReason = choice.finishReason
                        )
                    }
                ))
            }
            state.value = AiState.READY
        }
    }
    
    override suspend fun shutdown(): Result<Unit> {
        state.value = AiState.UNINITIALIZED
        Result.success(Unit)
    }
}

// Fake client for testing
class FakeAiClient(config: AiConfig) : AiClient {
    override val provider = AiProvider.FAKE
    override val model = "fake"
    override val state = MutableStateFlow(AiState.READY)
    
    override suspend fun initialize(config: AiConfig): Result<Unit> = Result.success(Unit)
    
    override suspend fun complete(request: CompletionRequest): Result<CompletionResponse> {
        // Generate fake commands based on last user message
        val lastUserMsg = request.messages.lastOrNull { it.role == "user" }?.content ?: ""
        val commands = generateFakeCommands(lastUserMsg)
        
        val response = CompletionResponse(
            id = "fake_${System.currentTimeMillis()}",
            model = "fake",
            choices = listOf(Choice(
                index = 0,
                message = ChatMessage.assistant(commands.joinToString("\n")),
                finishReason = "stop"
            )),
            usage = Usage(100, 50, 150)
        )
        Result.success(response)
    }
    
    override suspend fun stream(request: CompletionRequest): Flow<StreamChunk> {
        return channelFlow {
            val result = complete(request)
            if (result.isSuccess) {
                val response = result.getOrNull()!!
                for (line in response.choices[0].message.content?.lines() ?: emptyList()) {
                    send(StreamChunk(
                        id = response.id,
                        choices = listOf(StreamChoice(
                            index = 0,
                            delta = ChatMessage.assistant(line + "\n"),
                            finishReason = null
                        ))
                    ))
                    delay(50) // Simulate streaming
                }
                send(StreamChunk(
                    id = response.id,
                    choices = listOf(StreamChoice(
                        index = 0,
                        delta = ChatMessage.assistant(""),
                        finishReason = "stop"
                    ))
                ))
            }
        }
    }
    
    override suspend fun shutdown(): Result<Unit> = Result.success(Unit)
    
    private fun generateFakeCommands(input: String): List<String> {
        val lower = input.lowercase()
        return when {
            lower.contains("scroll down") -> listOf("scroll 0 0 0 -500")
            lower.contains("scroll up") -> listOf("scroll 0 0 0 500")
            lower.contains("click") -> listOf("click 640 360")
            lower.contains("type") -> listOf("type \"hello world\"")
            lower.contains("open") -> listOf("open \"Safari\"")
            else -> listOf("say \"I heard: $input. This is a dry run.\"")
        }
    }
}

// ============================================================================
// DECIDER CLIENT (for safety gate)
// ============================================================================

/**
 * Decider client - fast yes/no decisions for safety gate
 * Uses structured output for reliable boolean responses
 */
class DeciderClient(private val config: AiConfig) {
    private val client = AiClient.create(config.copy(
        provider = config.deciderProvider,
        model = config.deciderModel,
        apiKey = config.deciderApiKey,
        baseUrl = config.deciderBaseUrl,
        temperature = 0.0,
        maxTokens = 10
    ))
    
    private val decisionSchema = mapOf(
        "type" to "object",
        "properties" to mapOf(
            "decision" to mapOf("type" to "boolean"),
            "reason" to mapOf("type" to "string")
        ),
        "required" to listOf("decision")
    )
    
    suspend fun initialize(): Result<Unit> = client.initialize(config)
    
    /**
     * Ask a yes/no question
     */
    suspend fun decide(question: String, context: String = ""): Result<Decision> {
        val request = CompletionRequest(
            messages = listOf(
                ChatMessage.system("""
                    You are a fast decision model. Answer ONLY with a JSON object:
                    {"decision": true/false, "reason": "brief explanation"}
                    
                    Be decisive. True = allow/yes, False = block/no.
                    """.trimIndent()),
                ChatMessage.user("Context: $context\n\nQuestion: $question")
            ),
            temperature = 0.0,
            maxTokens = 100,
            responseFormat = ResponseFormat(
                type = "json_object",
                jsonSchema = decisionSchema
            )
        )
        
        return client.complete(request).map { response ->
            val content = response.choices[0].message.content ?: "{}"
            val parsed = Json { ignoreUnknownKeys = true }.decodeFromString<DecisionResponse>(content)
            Decision(parsed.decision, parsed.reason)
        }
    }
    
    /**
     * Pick one option from a list
     */
    suspend fun pick(question: String, options: List<String>, context: String = ""): Result<PickResult> {
        val schema = mapOf(
            "type" to "object",
            "properties" to mapOf(
                "choice" to mapOf("type" to "integer", "minimum" to 0, "maximum" to options.size - 1),
                "reason" to mapOf("type" to "string")
            ),
            "required" to listOf("choice")
        )
        
        val request = CompletionRequest(
            messages = listOf(
                ChatMessage.system("""
                    Pick the best option. Answer ONLY with JSON:
                    {"choice": index, "reason": "brief explanation"}
                    Options: ${options.joinToString(", ") { "\"$it\"" }}
                    """.trimIndent()),
                ChatMessage.user("Context: $context\n\nQuestion: $question")
            ),
            temperature = 0.0,
            maxTokens = 100,
            responseFormat = ResponseFormat(type = "json_object", jsonSchema = schema)
        )
        
        return client.complete(request).map { response ->
            val content = response.choices[0].message.content ?: "{}"
            val parsed = Json { ignoreUnknownKeys = true }.decodeFromString<PickResponse>(content)
            PickResult(parsed.choice, options[parsed.choice], parsed.reason)
        }
    }
    
    suspend fun shutdown() = client.shutdown()
    
    @Serializable
    private data class DecisionResponse(
        val decision: Boolean,
        val reason: String? = null
    )
    
    @Serializable
    private data class PickResponse(
        val choice: Int,
        val reason: String? = null
    )
}

data class Decision(
    val allowed: Boolean,
    val reason: String? = null
)

data class PickResult(
    val index: Int,
    val choice: String,
    val reason: String? = null
)

// ============================================================================
// AI ORCHESTRATOR (Planner + Decider)
// ============================================================================

/**
 * Main AI orchestrator combining planner and decider
 * Manages conversation history, tool calls, and safety
 */
class AiOrchestrator(
    private val plannerConfig: AiConfig,
    private val deciderConfig: AiConfig? = null
) {
    private val planner = AiClient.create(plannerConfig)
    private val decider = deciderConfig?.let { DeciderClient(it) }
    
    private val conversationHistory = mutableListOf<ChatMessage>()
    private val systemPrompt = plannerConfig.systemPrompt
    
    val plannerState = planner.state
    val deciderState = decider?.client.state ?: MutableStateFlow(AiState.UNINITIALIZED)
    
    suspend fun initialize(): Result<Unit> {
        val plannerResult = planner.initialize(plannerConfig)
        if (plannerResult.isFailure) return plannerResult
        
        decider?.initialize()
        return Result.success(Unit)
    }
    
    /**
     * Process user input with screen context
     */
    suspend fun processRequest(
        userInput: String,
        screenContext: String? = null,
        accessibilityElements: String? = null
    ): Result<List<String>> {
        // Build messages
        val messages = buildMessages(userInput, screenContext, accessibilityElements)
        
        // Get planner response
        val request = CompletionRequest(
            messages = messages,
            temperature = plannerConfig.temperature,
            maxTokens = plannerConfig.maxTokens,
            stream = plannerConfig.enableStreaming
        )
        
        val response = if (plannerConfig.enableStreaming) {
            // Collect streaming response
            val chunks = planner.stream(request).toList()
            CompletionResponse(
                id = chunks.last().id,
                model = plannerConfig.model,
                choices = listOf(Choice(
                    index = 0,
                    message = ChatMessage.assistant(
                        chunks.flatMap { it.choices }.map { it.delta.content }.joinToString("")
                    ),
                    finishReason = chunks.last().choices[0].finishReason
                ))
            )
        } else {
            planner.complete(request).getOrThrow()
        }
        
        val content = response.choices[0].message.content ?: ""
        
        // Parse commands from response
        val commands = parseCommands(content)
        
        // Run safety checks through decider
        val safeCommands = if (decider != null) {
            commands.mapNotNull { cmd ->
                checkSafety(cmd).getOrNull()?.let { if (it.allowed) cmd else null }
            }
        } else {
            commands
        }
        
        // Update history
        conversationHistory.add(ChatMessage.user(userInput))
        conversationHistory.add(ChatMessage.assistant(content))
        
        // Trim history
        trimHistory()
        
        Result.success(safeCommands)
    }
    
    private fun buildMessages(
        userInput: String,
        screenContext: String?,
        accessibilityElements: String?
    ): List<ChatMessage> {
        val messages = mutableListOf<ChatMessage>()
        
        // System prompt
        messages.add(ChatMessage.system(systemPrompt))
        
        // Screen context
        screenContext?.let {
            messages.add(ChatMessage.system("Current screen: $it"))
        }
        
        // Accessibility elements
        accessibilityElements?.let {
            messages.add(ChatMessage.system("Accessibility elements:\n$it"))
        }
        
        // Conversation history (last 10 exchanges)
        messages.addAll(conversationHistory.takeLast(20))
        
        // Current user input
        messages.add(ChatMessage.user(userInput))
        
        return messages
    }
    
    private fun parseCommands(response: String): List<String> {
        return response.lines()
            .map { it.trim() }
            .filter { it.isNotBlank() && !it.startsWith("#") }
            .filter { it.matches(COMMAND_PATTERN) }
            .toList()
    }
    
    private fun checkSafety(command: String): Result<Decision> {
        // Determine risk level
        val risk = assessRisk(command)
        
        if (risk == RiskLevel.LOW) {
            return Result.success(Decision(true, "Low risk command"))
        }
        
        // Ask decider
        val question = "Should the agent execute this command? Command: $command"
        return decider!!.decide(question, "Safety check for command execution")
    }
    
    private enum class RiskLevel { LOW, MEDIUM, HIGH, CRITICAL }
    
    private fun assessRisk(command: String): RiskLevel {
        val lower = command.lowercase()
        return when {
            lower.startsWith("type") && (lower.contains("password") || lower.contains("secret") || lower.contains("token")) -> RiskLevel.CRITICAL
            lower.startsWith("press") && (lower.contains("enter") && (lower.contains("send") || lower.contains("submit") || lower.contains("pay"))) -> RiskLevel.HIGH
            lower.startsWith("click") && (lower.contains("buy") || lower.contains("purchase") || lower.contains("pay") || lower.contains("delete") || lower.contains("remove")) -> RiskLevel.HIGH
            lower.startsWith("open") && (lower.contains("bank") || lower.contains("payment") || lower.contains("wallet")) -> RiskLevel.HIGH
            lower.startsWith("type") -> RiskLevel.MEDIUM
            lower.startsWith("press") -> RiskLevel.MEDIUM
            lower.startsWith("click") -> RiskLevel.MEDIUM
            else -> RiskLevel.LOW
        }
    }
    
    private fun trimHistory() {
        // Keep last 20 messages (10 exchanges)
        while (conversationHistory.size > 20) {
            conversationHistory.removeAt(0)
        }
    }
    
    fun shutdown() {
        planner.shutdown()
        decider?.shutdown()
    }
    
    companion object {
        private val COMMAND_PATTERN = """^(move|click|double|drag|scroll|type|press|hold|release|wait|inspect|say|done|task|note|point|open|copy|circle|box|arrow|highlight|clear|label|card|stroke|step|answer|pen|marker|erase)""".toRegex()
    }
}
