package com.cor925.donkey.core

import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.json.JsonObject

/**
 * Tier 1: App-specific deterministic search, reference/command parser, and local RAG context builder.
 * Runs instantly and completely offline before any LLM is invoked.
 */
interface LocalIntentHandler {
    suspend fun handle(
        query: String,
        activeScopes: Set<String>,
        contextHint: String? = null,
    ): LocalOutcome
}

/**
 * Tier 2: Flavor-specific on-device AI engine.
 * - `play` flavor: Android AICore (Gemini Nano) with MediaPipe LLM Inference (Gemma) fallback.
 * - `foss` flavor: Pure FOSS Gemma runtime with optional in-app download / local file import.
 */
interface OnDeviceEngine {
    val engineName: String
    val status: Flow<OnDeviceStatus>

    /** Maximum approximate character budget for prompt + context before escalating. */
    val maxContextChars: Int get() = 6_000

    suspend fun generate(
        systemPrompt: String,
        userPrompt: String,
        context: DonkeyContextPacket,
        history: List<ChatHistoryTurn>,
    ): OnDeviceResult

    /** Starts downloading an on-device model (optionally using a bearer [authToken], e.g. Hugging Face). */
    suspend fun downloadModel(model: OnDeviceModelInfo, authToken: String? = null): Result<Unit> =
        Result.failure(UnsupportedOperationException())

    /** Imports a user-picked local model file (`.gguf` or `.task`). */
    suspend fun importModelFromUri(uriString: String, displayName: String): Result<Unit> =
        Result.failure(UnsupportedOperationException())

    /** Deletes the downloaded on-device model to reclaim storage. */
    suspend fun deleteModel(): Result<Unit> = Result.success(Unit)

    /** Cancels an active download, if any. */
    fun cancelDownload() {}
}

/** One round trip with a cloud LLM provider. */
data class CloudLlmTurn(
    val text: String,
    val toolCalls: List<DonkeyToolCall> = emptyList(),
    val notice: String? = null,
)

/** Stateful multi-turn session for tool calling against a single cloud provider. */
interface CloudLlmSession {
    suspend fun next(toolResults: List<DonkeyToolResult> = emptyList()): CloudLlmTurn
}

/** Tier 3: BYOK Cloud LLM provider client (implemented in `:donkey:cloud`). */
interface CloudLlmClient {
    fun newSession(
        config: CloudRequestConfig,
        systemPrompt: String,
        history: List<ChatHistoryTurn>,
        userPrompt: String,
        tools: List<DonkeyToolSpec>,
    ): CloudLlmSession

    suspend fun testConnection(config: CloudRequestConfig): Result<List<String>>
}

data class CloudRequestConfig(
    val provider: CloudProviderId,
    val apiKey: String,
    val model: String,
    val baseUrl: String,
)

/** Executes tools declared by the host app or discovered via `:donkey:bridge`. */
interface DonkeyToolExecutor {
    suspend fun availableTools(activeScopes: Set<String>): List<DonkeyToolSpec>
    suspend fun execute(name: String, args: JsonObject): String
}

/** Static identity & default prompt configuration provided by each host app (Word, Salt, Coins, Gauntlet). */
interface DonkeyAppProfile {
    val appId: String
    val appName: String
    val systemPrompt: String
    val contextScopes: List<DonkeyContextScope>
}
