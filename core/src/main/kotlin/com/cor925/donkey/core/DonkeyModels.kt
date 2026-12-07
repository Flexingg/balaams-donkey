package com.cor925.donkey.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

/** Cloud LLM providers supported by Balaam's Donkey (BYOK — keys never leave the device except to the chosen host). */
enum class CloudProviderId(
    val label: String,
    val shortName: String,
    val defaultModel: String,
    val keyHint: String,
    val defaultBaseUrl: String,
) {
    ANTHROPIC(
        label = "Claude (Anthropic)",
        shortName = "Claude",
        defaultModel = "claude-sonnet-4-20250514",
        keyHint = "sk-ant-…",
        defaultBaseUrl = "https://api.anthropic.com",
    ),
    GEMINI(
        label = "Gemini (Google)",
        shortName = "Gemini",
        defaultModel = "gemini-2.5-flash",
        keyHint = "AIza…",
        defaultBaseUrl = "https://generativelanguage.googleapis.com",
    ),
    OPENAI(
        label = "OpenAI",
        shortName = "OpenAI",
        defaultModel = "gpt-4.1-mini",
        keyHint = "sk-…",
        defaultBaseUrl = "https://api.openai.com/v1",
    ),
    DEEPSEEK(
        label = "DeepSeek",
        shortName = "DeepSeek",
        defaultModel = "deepseek-chat",
        keyHint = "sk-…",
        defaultBaseUrl = "https://api.deepseek.com/v1",
    ),
    CUSTOM(
        label = "Custom (OpenAI-compatible)",
        shortName = "Custom",
        defaultModel = "gemma3",
        keyHint = "Optional key (e.g. OpenRouter / Ollama)",
        defaultBaseUrl = "http://127.0.0.1:11434/v1",
    );

    companion object {
        fun fromName(name: String?): CloudProviderId =
            entries.firstOrNull { it.name.equals(name, ignoreCase = true) } ?: ANTHROPIC
    }
}

/** A user-toggleable data scope (e.g. Bible text, personal notes, prayer list, spending). */
data class DonkeyContextScope(
    val id: String,
    val label: String,
    val description: String,
    val defaultEnabled: Boolean = true,
)

/** App-agnostic rich result card rendered inside Balaam's Donkey (verses, lexicon entries, notes, spending, etc.). */
@Serializable
data class DonkeyCard(
    val kind: String,
    val title: String,
    val subtitle: String = "",
    val body: String = "",
    val deepLink: String? = null,
    val badge: String? = null,
)

/** A write/mutating action proposed by Tier 1 or an LLM; always requires explicit 1-tap user confirmation. */
data class DonkeyProposedAction(
    val id: String,
    val label: String,
    val description: String,
    val toolName: String,
    val args: JsonObject,
)

/** Grounded local context retrieved by Tier 1 to feed into Tier 2 or Tier 3. */
data class DonkeyContextPacket(
    /** Short human-readable summary shown in the cloud consent prompt (e.g. "2 BSB verses + 1 personal note"). */
    val summary: String,
    /** Text blocks appended to the prompt. */
    val blocks: List<String> = emptyList(),
    /** Scope IDs touched while building this packet. */
    val scopesUsed: Set<String> = emptySet(),
) {
    val isEmpty: Boolean get() = blocks.isEmpty()

    fun formattedContext(): String = blocks.joinToString("\n\n---\n\n")
}

/** Output of Tier 1 (built-in deterministic search & parser). */
sealed interface LocalOutcome {
    /** Answered completely offline and deterministically — no LLM needed. */
    data class Resolved(
        val answer: String,
        val cards: List<DonkeyCard> = emptyList(),
        val actions: List<DonkeyProposedAction> = emptyList(),
        val context: DonkeyContextPacket = DonkeyContextPacket("Local lookup"),
    ) : LocalOutcome

    /** Tier 1 gathered relevant context and/or preview cards, but an LLM is needed to synthesize an answer. */
    data class NeedsLlm(
        val context: DonkeyContextPacket,
        val localCards: List<DonkeyCard> = emptyList(),
        val systemAddendum: String = "",
    ) : LocalOutcome
}

/** Metadata for a downloadable or sideloadable on-device model. */
data class OnDeviceModelInfo(
    val id: String,
    val displayName: String,
    val description: String,
    val downloadUrl: String,
    val fileName: String,
    val sizeBytes: Long,
    val minRamMb: Int,
    val sha256: String? = null,
    /** True when the host (e.g. Hugging Face gated Gemma) requires an access token. */
    val needsToken: Boolean = false,
    /** Optional web page where the user can review/accept the model license. */
    val modelPageUrl: String? = null,
)

/** Availability state of the flavor's on-device AI engine. */
sealed interface OnDeviceStatus {
    data class Available(
        val engineLabel: String,
        val modelName: String,
        val sizeBytes: Long? = null,
        val canDelete: Boolean = false,
    ) : OnDeviceStatus

    data class NotDownloaded(
        val engineLabel: String,
        val recommendedModel: OnDeviceModelInfo,
        val detail: String = "",
        val alternativeModels: List<OnDeviceModelInfo> = emptyList(),
    ) : OnDeviceStatus

    data class Downloading(
        val engineLabel: String,
        val modelName: String,
        val progress: Float,
        val downloadedBytes: Long,
        val totalBytes: Long,
    ) : OnDeviceStatus

    data class Unsupported(val reason: String) : OnDeviceStatus
}

/** Output of Tier 2 (on-device AI). */
sealed interface OnDeviceResult {
    data class Answered(val text: String, val engineLabel: String) : OnDeviceResult
    data class Escalate(val reason: String) : OnDeviceResult
}

/** Schema for a tool exposed to the LLM (either app-local or via cross-app DonkeyBridge). */
@Serializable
data class DonkeyToolSpec(
    val name: String,
    val description: String,
    val schema: JsonObject,
    val requiresConfirmation: Boolean = false,
    val sourceApp: String? = null,
    /** Lightweight routing keywords (e.g. "spend", "budget", "prayer") used by [ToolSelector] for small models. */
    val keywords: List<String> = emptyList(),
)

data class DonkeyToolCall(
    val id: String,
    val name: String,
    val args: JsonObject,
    val parseError: String? = null,
)

data class DonkeyToolResult(
    val callId: String,
    val name: String,
    val text: String,
    val isError: Boolean = false,
)

data class ChatHistoryTurn(
    val fromUser: Boolean,
    val text: String,
)

enum class DonkeySource(val label: String) {
    LOCAL_SEARCH("Search"),
    ON_DEVICE("On-device"),
    CLOUD("Cloud"),
}

/** Final outcome of a single Balaam's Donkey turn. */
sealed interface DonkeyTurnResult {
    data class Answered(
        val text: String,
        val source: DonkeySource,
        val engineLabel: String,
        val cards: List<DonkeyCard> = emptyList(),
        val actions: List<DonkeyProposedAction> = emptyList(),
        val canEscalateToCloud: Boolean = false,
        val contextSummary: String = "",
        val usedCrossAppTools: List<String> = emptyList(),
    ) : DonkeyTurnResult

    /**
     * Tier 2 escalated (or user asked for cloud), cloud is enabled, and Turbo mode is OFF:
     * UI must show an explicit permission card before transmitting anything off-device.
     */
    data class AwaitingCloudPermission(
        val provider: CloudProviderId,
        val model: String,
        val contextSummary: String,
        val escalationReason: String,
        val localCards: List<DonkeyCard> = emptyList(),
        val pendingQuery: String,
        val pendingContext: DonkeyContextPacket,
        val systemAddendum: String = "",
    ) : DonkeyTurnResult

    /** Tier 2 could not answer and cloud fallback is turned off or missing an API key. */
    data class NeedsCloudSetup(
        val reason: String,
        val localCards: List<DonkeyCard> = emptyList(),
    ) : DonkeyTurnResult

    data class Error(
        val message: String,
        val localCards: List<DonkeyCard> = emptyList(),
    ) : DonkeyTurnResult
}

/** Safe user-facing exception for cloud/on-device failures (never includes secrets). */
class DonkeyException(message: String, val code: Int? = null) : Exception(message)
