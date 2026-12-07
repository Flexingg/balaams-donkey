package com.cor925.donkey.core

import kotlinx.serialization.json.JsonObject
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Orchestrates Balaam's Donkey's 3-tier pipeline:
 * 1. Tier 1 — Built-in deterministic search & parser (+ local RAG context builder)
 * 2. Tier 2 — On-device AI (AICore/MediaPipe on Play; downloadable Gemma on FOSS)
 * 3. Tier 3 — Cloud API LLM (manual opt-in; requires explicit per-request permission unless Turbo mode is on)
 */
@Singleton
class DonkeyRouter @Inject constructor(
    private val profile: DonkeyAppProfile,
    private val localHandler: LocalIntentHandler,
    private val onDeviceEngine: OnDeviceEngine,
    private val cloudClient: CloudLlmClient,
    private val toolExecutor: DonkeyToolExecutor,
) {
    /**
     * Runs a query through Tier 1 -> Tier 2 -> (optional Tier 3).
     *
     * @param forceCloud skips Tier 1/2 resolution and goes directly to the cloud permission/Turbo gate.
     * @param cloudConsentGranted true when the user explicitly tapped "Send once" on a permission prompt.
     */
    suspend fun ask(
        query: String,
        settings: DonkeySettings,
        history: List<ChatHistoryTurn> = emptyList(),
        contextHint: String? = null,
        forceCloud: Boolean = false,
        cloudConsentGranted: Boolean = false,
    ): DonkeyTurnResult {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) {
            return DonkeyTurnResult.Error("Ask a question, verse reference, or search phrase.")
        }

        val activeScopes = settings.resolvedScopes(profile.contextScopes)

        // Tier 1: Built-in search & parse (always runs first so even cloud queries get grounded local context).
        val localOutcome = localHandler.handle(trimmed, activeScopes, contextHint)

        if (localOutcome is LocalOutcome.Resolved && !forceCloud) {
            return DonkeyTurnResult.Answered(
                text = localOutcome.answer,
                source = DonkeySource.LOCAL_SEARCH,
                engineLabel = "Built-in Search",
                cards = localOutcome.cards,
                actions = localOutcome.actions,
                canEscalateToCloud = settings.isCloudReady,
                contextSummary = localOutcome.context.summary,
            )
        }

        val contextPacket = when (localOutcome) {
            is LocalOutcome.Resolved -> localOutcome.context
            is LocalOutcome.NeedsLlm -> localOutcome.context
        }
        val localCards = when (localOutcome) {
            is LocalOutcome.Resolved -> localOutcome.cards
            is LocalOutcome.NeedsLlm -> localOutcome.localCards
        }
        val systemAddendum = (localOutcome as? LocalOutcome.NeedsLlm)?.systemAddendum.orEmpty()

        // Tier 2: On-device AI with local tool calling (unless user explicitly requested cloud or turned on-device off).
        var escalationReason = "Requested cloud model"
        if (!forceCloud && settings.onDeviceEnabled) {
            val totalContextSize = contextPacket.formattedContext().length + trimmed.length
            if (totalContextSize > onDeviceEngine.maxContextChars) {
                escalationReason = "Context is larger than the on-device model's window."
            } else {
                when (
                    val onDeviceOutcome = runOnDeviceWithTools(
                        query = trimmed,
                        context = contextPacket,
                        systemAddendum = systemAddendum,
                        history = history,
                        activeScopes = activeScopes,
                        localCards = localCards,
                        canEscalateToCloud = settings.isCloudReady,
                    )
                ) {
                    is OnDeviceLoopOutcome.Answered -> return onDeviceOutcome.turn
                    is OnDeviceLoopOutcome.Escalate -> escalationReason = onDeviceOutcome.reason
                }
            }
        } else if (!forceCloud && !settings.onDeviceEnabled) {
            escalationReason = "On-device AI is turned off."
        }

        // Tier 3: Cloud API LLM — must be manually enabled in Settings.
        val cloudConfig = settings.activeCloudConfig()
            ?: return DonkeyTurnResult.NeedsCloudSetup(
                reason = if (!settings.cloudEnabled) {
                    "$escalationReason Enable Cloud fallback in Settings → Balaam's Donkey to ask a cloud model."
                } else {
                    "$escalationReason Add an API key for ${settings.cloudProvider.label} in Settings → Balaam's Donkey."
                },
                localCards = localCards,
            )

        // Consent gate: require explicit permission unless Turbo mode is enabled.
        if (!settings.turboMode && !cloudConsentGranted) {
            return DonkeyTurnResult.AwaitingCloudPermission(
                provider = cloudConfig.provider,
                model = cloudConfig.model,
                contextSummary = contextPacket.summary.ifBlank { "Your question only" },
                escalationReason = escalationReason,
                localCards = localCards,
                pendingQuery = trimmed,
                pendingContext = contextPacket,
                systemAddendum = systemAddendum,
            )
        }

        return runCloudWithTools(
            config = cloudConfig,
            query = trimmed,
            context = contextPacket,
            systemAddendum = systemAddendum,
            history = history,
            activeScopes = activeScopes,
            localCards = localCards,
        )
    }

    /** Approves a pending [DonkeyTurnResult.AwaitingCloudPermission] handoff and sends it to the cloud provider. */
    suspend fun approveCloudHandoff(
        pending: DonkeyTurnResult.AwaitingCloudPermission,
        settings: DonkeySettings,
        history: List<ChatHistoryTurn> = emptyList(),
    ): DonkeyTurnResult {
        val cloudConfig = settings.activeCloudConfig()
            ?: return DonkeyTurnResult.NeedsCloudSetup(
                reason = "Cloud provider is no longer configured.",
                localCards = pending.localCards,
            )
        val activeScopes = settings.resolvedScopes(profile.contextScopes)
        return runCloudWithTools(
            config = cloudConfig,
            query = pending.pendingQuery,
            context = pending.pendingContext,
            systemAddendum = pending.systemAddendum,
            history = history,
            activeScopes = activeScopes,
            localCards = pending.localCards,
        )
    }

    /** Executes a user-confirmed write action (e.g. Save Note, Add Prayer, Memorize). */
    suspend fun executeConfirmedAction(action: DonkeyProposedAction): Result<String> =
        runCatching { toolExecutor.execute(action.toolName, action.args) }

    private suspend fun runCloudWithTools(
        config: CloudRequestConfig,
        query: String,
        context: DonkeyContextPacket,
        systemAddendum: String,
        history: List<ChatHistoryTurn>,
        activeScopes: Set<String>,
        localCards: List<DonkeyCard>,
    ): DonkeyTurnResult {
        val tools = toolExecutor.availableTools(activeScopes)
        val toolsByName = tools.associateBy { it.name }
        val userPrompt = buildString {
            if (!context.isEmpty) {
                append("Local context from ${profile.appName}:\n")
                append(context.formattedContext())
                append("\n\nUser request:\n")
            }
            append(query)
        }

        val session = cloudClient.newSession(
            config = config,
            systemPrompt = buildSystemPrompt(systemAddendum, forOnDevice = false),
            history = history,
            userPrompt = userPrompt,
            tools = tools,
        )

        val proposedActions = mutableListOf<DonkeyProposedAction>()
        val usedCrossApp = linkedSetOf<String>()
        var pendingResults = emptyList<DonkeyToolResult>()

        return try {
            for (round in 0 until MAX_TOOL_ROUNDS) {
                val turn = session.next(pendingResults)
                if (turn.toolCalls.isEmpty()) {
                    val answer = turn.text.trim().ifEmpty { turn.notice ?: "Done." }
                    return DonkeyTurnResult.Answered(
                        text = answer,
                        source = DonkeySource.CLOUD,
                        engineLabel = "${config.provider.shortName} · ${config.model}",
                        cards = localCards,
                        actions = proposedActions,
                        canEscalateToCloud = false,
                        contextSummary = context.summary,
                        usedCrossAppTools = usedCrossApp.toList(),
                    )
                }

                pendingResults = turn.toolCalls.map { call ->
                    if (call.parseError != null) {
                        DonkeyToolResult(call.id, call.name, "Invalid JSON arguments: ${call.parseError}", isError = true)
                    } else {
                        val spec = toolsByName[call.name]
                        if (spec == null) {
                            DonkeyToolResult(call.id, call.name, "Unknown tool: ${call.name}", isError = true)
                        } else if (spec.requiresConfirmation) {
                            proposedActions += DonkeyProposedAction(
                                id = call.id,
                                label = spec.description.substringBefore('.').take(48),
                                description = formatActionDescription(call.name, call.args),
                                toolName = call.name,
                                args = call.args,
                            )
                            DonkeyToolResult(
                                call.id,
                                call.name,
                                "Queued for user confirmation. Tell the user they can tap the button below to confirm.",
                            )
                        } else {
                            spec.sourceApp?.let { usedCrossApp += it }
                            runCatching { toolExecutor.execute(call.name, call.args) }.fold(
                                onSuccess = { DonkeyToolResult(call.id, call.name, it) },
                                onFailure = { DonkeyToolResult(call.id, call.name, "Tool error: ${it.message}", isError = true) },
                            )
                        }
                    }
                }
            }
            DonkeyTurnResult.Error("Reached tool-call limit before completing an answer.", localCards)
        } catch (e: DonkeyException) {
            DonkeyTurnResult.Error(e.message ?: "Cloud request failed.", localCards)
        } catch (e: Exception) {
            DonkeyTurnResult.Error("Cloud request failed: ${e.message ?: e::class.simpleName}", localCards)
        }
    }

    private sealed interface OnDeviceLoopOutcome {
        data class Answered(val turn: DonkeyTurnResult.Answered) : OnDeviceLoopOutcome
        data class Escalate(val reason: String) : OnDeviceLoopOutcome
    }

    private suspend fun runOnDeviceWithTools(
        query: String,
        context: DonkeyContextPacket,
        systemAddendum: String,
        history: List<ChatHistoryTurn>,
        activeScopes: Set<String>,
        localCards: List<DonkeyCard>,
        canEscalateToCloud: Boolean,
    ): OnDeviceLoopOutcome {
        val allTools = toolExecutor.availableTools(activeScopes)
        val selectedTools = ToolSelector.selectForOnDevice(query, allTools, maxTools = MAX_ON_DEVICE_TOOLS)
        val toolsByName = allTools.associateBy { it.name }

        val toolAddendum = buildString {
            if (systemAddendum.isNotBlank()) {
                append(systemAddendum.trim())
                append("\n\n")
            }
            if (selectedTools.isNotEmpty()) {
                append(formatCompactToolList(selectedTools))
            }
        }
        val promptWithTools = buildSystemPrompt(toolAddendum, forOnDevice = true)
        val promptNoTools = buildSystemPrompt(systemAddendum, forOnDevice = true)

        val scratchBlocks = context.blocks.toMutableList()
        val proposedActions = mutableListOf<DonkeyProposedAction>()
        val usedCrossApp = linkedSetOf<String>()
        val seenCalls = mutableSetOf<String>()
        var toolCallsMade = 0
        var consecutiveErrors = 0
        var forceFinalAnswer = false
        var lastEngineLabel = onDeviceEngine.engineName

        for (round in 0..MAX_ON_DEVICE_TOOL_ROUNDS) {
            val isFinalRound = round == MAX_ON_DEVICE_TOOL_ROUNDS || forceFinalAnswer
            val roundContext = context.copy(blocks = scratchBlocks)
            val roundPrompt = if (round == 0) {
                query
            } else {
                "$query\n(Using the tool results above, give a clear, concise final answer in plain prose. Do NOT call another tool.)"
            }
            val roundSystemPrompt = if (isFinalRound) promptNoTools else promptWithTools

            val result = kotlinx.coroutines.withTimeoutOrNull(ON_DEVICE_ROUND_TIMEOUT_MS) {
                onDeviceEngine.generate(roundSystemPrompt, roundPrompt, roundContext, history)
            } ?: return OnDeviceLoopOutcome.Escalate("On-device model timed out.")

            when (result) {
                is OnDeviceResult.Escalate -> return OnDeviceLoopOutcome.Escalate(result.reason)
                is OnDeviceResult.Answered -> {
                    lastEngineLabel = result.engineLabel
                    val parsedCall = if (!isFinalRound && allTools.isNotEmpty()) {
                        parseOnDeviceToolCall(result.text, allTools)
                    } else {
                        null
                    }

                    if (parsedCall != null) {
                        val spec = toolsByName[parsedCall.name]
                        if (spec != null) {
                            val signature = "${parsedCall.name}:${parsedCall.args}"
                            // Duplicate-call breaker: stop looping if the model repeats the exact same call.
                            if (!seenCalls.add(signature)) {
                                forceFinalAnswer = true
                                continue
                            }

                            toolCallsMade++
                            if (spec.requiresConfirmation) {
                                proposedActions += DonkeyProposedAction(
                                    id = "od_${round}_${parsedCall.name}",
                                    label = spec.description.substringBefore('.').take(48),
                                    description = formatActionDescription(parsedCall.name, parsedCall.args),
                                    toolName = parsedCall.name,
                                    args = parsedCall.args,
                                )
                                scratchBlocks += "Tool ${parsedCall.name} queued for user confirmation."
                                consecutiveErrors = 0
                            } else {
                                spec.sourceApp?.let { usedCrossApp += it }
                                val execResult = runCatching { toolExecutor.execute(parsedCall.name, parsedCall.args) }
                                execResult.fold(
                                    onSuccess = { output ->
                                        consecutiveErrors = 0
                                        scratchBlocks += "Tool ${parsedCall.name} result:\n${output.take(MAX_ON_DEVICE_TOOL_RESULT_CHARS)}"
                                    },
                                    onFailure = { err ->
                                        consecutiveErrors++
                                        scratchBlocks += "Tool ${parsedCall.name} error: ${err.message}"
                                        if (consecutiveErrors >= MAX_CONSECUTIVE_TOOL_ERRORS) {
                                            forceFinalAnswer = true
                                        }
                                    },
                                )
                            }
                            continue
                        }
                    }

                    val cleaned = sanitizeOnDeviceReply(result.text)
                        ?: return OnDeviceLoopOutcome.Escalate("On-device model recommended a larger model for this question.")

                    val label = if (toolCallsMade > 0) {
                        "$lastEngineLabel · $toolCallsMade tool${if (toolCallsMade == 1) "" else "s"}"
                    } else {
                        lastEngineLabel
                    }
                    return OnDeviceLoopOutcome.Answered(
                        DonkeyTurnResult.Answered(
                            text = cleaned,
                            source = DonkeySource.ON_DEVICE,
                            engineLabel = label,
                            cards = localCards,
                            actions = proposedActions,
                            canEscalateToCloud = canEscalateToCloud,
                            contextSummary = context.summary,
                            usedCrossAppTools = usedCrossApp.toList(),
                        ),
                    )
                }
            }
        }

        return OnDeviceLoopOutcome.Escalate("On-device model did not finish within the tool limit.")
    }

    private fun buildSystemPrompt(addendum: String, forOnDevice: Boolean): String = buildString {
        append(profile.systemPrompt.trim())
        if (forOnDevice) {
            append("\n\nAnswer directly in plain prose. Only if you truly cannot answer at all, reply with the single word: ")
            append(ESCALATE_SENTINEL)
        }
        if (addendum.isNotBlank()) {
            append("\n\n")
            append(addendum.trim())
        }
    }

    private fun formatCompactToolList(tools: List<DonkeyToolSpec>): String = buildString {
        append("Local tools (call one if you need exact text, searches, or stats):\n")
        tools.take(10).forEach { tool ->
            val props = (tool.schema["properties"] as? JsonObject)?.keys?.joinToString(", ").orEmpty()
            append("- ${tool.name}($props): ${tool.description.substringBefore('.')}\n")
        }
        append("To use a tool, reply ONLY with:\nTOOL: tool_name {\"arg\": \"value\"}")
    }

    private fun formatActionDescription(toolName: String, args: JsonObject): String {
        val summary = args.entries.take(3).joinToString(", ") { (k, v) -> "$k: ${v.toString().trim('"').take(40)}" }
        return if (summary.isNotEmpty()) "$toolName ($summary)" else toolName
    }

    companion object {
        const val ESCALATE_SENTINEL = "ESCALATE"
        private const val MAX_TOOL_ROUNDS = 6
        private const val MAX_ON_DEVICE_TOOL_ROUNDS = 3
        private const val MAX_ON_DEVICE_TOOLS = 6
        private const val MAX_CONSECUTIVE_TOOL_ERRORS = 2
        private const val ON_DEVICE_ROUND_TIMEOUT_MS = 25_000L
        private const val MAX_ON_DEVICE_TOOL_RESULT_CHARS = 900
        private val lenientJson = kotlinx.serialization.json.Json { ignoreUnknownKeys = true; isLenient = true }

        /**
         * Parses a lightweight on-device tool invocation in any of the formats small models produce:
         * 1. `TOOL: word_search_bible {"query": "salt"}`
         * 2. `TOOL: word_get_passage("John 3:16")`
         * 3. `{"tool": "word_search_bible", "args": {"query": "salt"}}`
         */
        internal fun parseOnDeviceToolCall(raw: String, tools: List<DonkeyToolSpec>): DonkeyToolCall? {
            val cleaned = raw
                .replace(Regex("```[a-zA-Z]*\\s*"), "")
                .replace("```", "")
                .trim()
            if (cleaned.isEmpty()) return null

            val toolNames = tools.associateBy { it.name.lowercase() }

            // Format 1 & 2: TOOL: <name> <json-or-parens>
            val line = cleaned.lines().firstOrNull { it.trim().startsWith("TOOL:", ignoreCase = true) }?.trim()
            if (line != null) {
                val afterPrefix = line.substringAfter(':').trim()
                val nameMatch = Regex("^([a-zA-Z0-9_]+)(.*)$").find(afterPrefix) ?: return null
                val rawName = nameMatch.groupValues[1]
                val spec = toolNames[rawName.lowercase()] ?: return null
                val rest = nameMatch.groupValues[2].trim()
                val args = parseFlexibleArgs(rest, spec)
                return DonkeyToolCall(id = "od_${spec.name}", name = spec.name, args = args)
            }

            // Format 3: Pure JSON object {"tool": "...", "args": {...}}
            if (cleaned.startsWith("{") && cleaned.endsWith("}")) {
                val obj = runCatching { lenientJson.parseToJsonElement(cleaned) as? JsonObject }.getOrNull() ?: return null
                val rawName = (obj["tool"] ?: obj["name"])?.toString()?.trim('"') ?: return null
                val spec = toolNames[rawName.lowercase()] ?: return null
                val args = (obj["args"] ?: obj["arguments"] ?: obj["parameters"]) as? JsonObject
                    ?: kotlinx.serialization.json.buildJsonObject {}
                return DonkeyToolCall(id = "od_${spec.name}", name = spec.name, args = args)
            }

            return null
        }

        private fun parseFlexibleArgs(rest: String, spec: DonkeyToolSpec): JsonObject {
            if (rest.isEmpty() || rest == "()" || rest == "{}") {
                return kotlinx.serialization.json.buildJsonObject {}
            }
            val braceStart = rest.indexOf('{')
            val braceEnd = rest.lastIndexOf('}')
            if (braceStart >= 0 && braceEnd > braceStart) {
                val jsonSlice = rest.substring(braceStart, braceEnd + 1)
                val parsed = runCatching { lenientJson.parseToJsonElement(jsonSlice) as? JsonObject }.getOrNull()
                if (parsed != null) return parsed
            }
            // Fallback for single positional argument: ("John 3:16") or ("salt")
            val parenMatch = Regex("^\\((.*)\\)$").find(rest)
            if (parenMatch != null) {
                val inner = parenMatch.groupValues[1].trim().trim('"', '\'')
                val firstProp = (spec.schema["properties"] as? JsonObject)?.keys?.firstOrNull()
                if (firstProp != null && inner.isNotEmpty()) {
                    return kotlinx.serialization.json.buildJsonObject {
                        put(firstProp, kotlinx.serialization.json.JsonPrimitive(inner))
                    }
                }
            }
            return kotlinx.serialization.json.buildJsonObject {}
        }

        /**
         * Cleans up small on-device model output:
         * - Returns null (triggering escalation) ONLY if the model emitted an escalation token with no answer.
         * - Strips malformed wrappers like `[[ESCALATE\nActual answer.]]` and converts escaped `\n` to real newlines.
         */
        internal fun sanitizeOnDeviceReply(raw: String): String? {
            var text = raw.replace("\\n", "\n").trim()
            if (text.isEmpty()) return null

            val normalized = text.trim('[', ']', ' ', '\n', '\r', '.', ':')
            if (normalized.equals("ESCALATE", ignoreCase = true)) return null

            val leadingEscalate = Regex("^\\[*\\s*ESCALATE\\]*\\s*[:\\-]?\\s*", RegexOption.IGNORE_CASE)
            if (leadingEscalate.containsMatchIn(text)) {
                val hadOpeningBrackets = text.startsWith("[")
                text = text.replaceFirst(leadingEscalate, "").trim()
                if (hadOpeningBrackets) {
                    text = text.trimEnd(']').trim()
                }
            }
            return text.takeIf { it.isNotBlank() }
        }
    }
}
