package com.cor925.donkey.core

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DonkeyRouterTest {

    private val profile = object : DonkeyAppProfile {
        override val appId = "word"
        override val appName = "Word"
        override val systemPrompt = "You are Balaam's Donkey."
        override val contextScopes = listOf(
            DonkeyContextScope("bible", "Bible", "Scripture", defaultEnabled = true),
            DonkeyContextScope("notes", "Notes", "Personal notes", defaultEnabled = false),
        )
    }

    private fun router(
        local: LocalOutcome,
        onDevice: OnDeviceResult = OnDeviceResult.Escalate("Not installed"),
        cloudTurn: CloudLlmTurn = CloudLlmTurn("Cloud answer"),
        tools: List<DonkeyToolSpec> = emptyList(),
    ): DonkeyRouter {
        val localHandler = object : LocalIntentHandler {
            override suspend fun handle(query: String, activeScopes: Set<String>, contextHint: String?) = local
        }
        val engine = object : OnDeviceEngine {
            override val engineName = "TestGemma"
            override val status: Flow<OnDeviceStatus> = MutableStateFlow(OnDeviceStatus.Unsupported("test"))
            override suspend fun generate(
                systemPrompt: String,
                userPrompt: String,
                context: DonkeyContextPacket,
                history: List<ChatHistoryTurn>,
            ) = onDevice
        }
        val cloud = object : CloudLlmClient {
            override fun newSession(
                config: CloudRequestConfig,
                systemPrompt: String,
                history: List<ChatHistoryTurn>,
                userPrompt: String,
                tools: List<DonkeyToolSpec>,
            ) = object : CloudLlmSession {
                var called = false
                override suspend fun next(toolResults: List<DonkeyToolResult>): CloudLlmTurn {
                    if (!called) {
                        called = true
                        return cloudTurn
                    }
                    return CloudLlmTurn("Queued action for you.")
                }
            }

            override suspend fun testConnection(config: CloudRequestConfig) = Result.success(listOf(config.model))
        }
        val executor = object : DonkeyToolExecutor {
            override suspend fun availableTools(activeScopes: Set<String>) = tools
            override suspend fun execute(name: String, args: JsonObject) = "ok:$name"
        }
        return DonkeyRouter(profile, localHandler, engine, cloud, executor)
    }

    @Test
    fun tier1ResolvedSkipsLlm() = runTest {
        val r = router(LocalOutcome.Resolved("John 3:16 text"))
        val res = r.ask("John 3:16", DonkeySettings())
        assertTrue(res is DonkeyTurnResult.Answered)
        res as DonkeyTurnResult.Answered
        assertEquals(DonkeySource.LOCAL_SEARCH, res.source)
        assertEquals("John 3:16 text", res.text)
    }

    @Test
    fun tier2AnswersOffline() = runTest {
        val r = router(
            local = LocalOutcome.NeedsLlm(DonkeyContextPacket("1 verse")),
            onDevice = OnDeviceResult.Answered("Grace means unmerited favor.", "Gemma 3 1B"),
        )
        val res = r.ask("What is grace?", DonkeySettings())
        assertTrue(res is DonkeyTurnResult.Answered)
        res as DonkeyTurnResult.Answered
        assertEquals(DonkeySource.ON_DEVICE, res.source)
        assertEquals("Gemma 3 1B", res.engineLabel)
    }

    @Test
    fun tier2SentinelEscalatesToNeedsCloudSetupWhenCloudOff() = runTest {
        val r = router(
            local = LocalOutcome.NeedsLlm(DonkeyContextPacket("2 verses")),
            onDevice = OnDeviceResult.Answered(DonkeyRouter.ESCALATE_SENTINEL, "Gemma 3 1B"),
        )
        val res = r.ask("Compare Paul and James on faith", DonkeySettings(cloudEnabled = false))
        assertTrue(res is DonkeyTurnResult.NeedsCloudSetup)
    }

    @Test
    fun cloudEnabledWithoutTurboAsksPermissionFirst() = runTest {
        val settings = DonkeySettings(
            cloudEnabled = true,
            cloudProvider = CloudProviderId.ANTHROPIC,
            cloudApiKeys = mapOf(CloudProviderId.ANTHROPIC to "sk-ant-test"),
            turboMode = false,
        )
        val r = router(
            local = LocalOutcome.NeedsLlm(DonkeyContextPacket("Rom 8:1-4 + 1 note")),
            onDevice = OnDeviceResult.Escalate("Model not downloaded"),
        )
        val res = r.ask("Explain Rom 8", settings)
        assertTrue(res is DonkeyTurnResult.AwaitingCloudPermission)
        val pending = res as DonkeyTurnResult.AwaitingCloudPermission
        assertEquals("Rom 8:1-4 + 1 note", pending.contextSummary)

        val approved = r.approveCloudHandoff(pending, settings)
        assertTrue(approved is DonkeyTurnResult.Answered)
        assertEquals(DonkeySource.CLOUD, (approved as DonkeyTurnResult.Answered).source)
    }

    @Test
    fun turboModeTransfersDirectlyToCloudWithoutPermissionPrompt() = runTest {
        val settings = DonkeySettings(
            cloudEnabled = true,
            cloudProvider = CloudProviderId.GEMINI,
            cloudApiKeys = mapOf(CloudProviderId.GEMINI to "AIza-test"),
            turboMode = true,
        )
        val r = router(
            local = LocalOutcome.NeedsLlm(DonkeyContextPacket("Rom 8:1-4")),
            onDevice = OnDeviceResult.Escalate("Model not downloaded"),
        )
        val res = r.ask("Explain Rom 8", settings)
        assertTrue(res is DonkeyTurnResult.Answered)
        assertEquals(DonkeySource.CLOUD, (res as DonkeyTurnResult.Answered).source)
    }

    @Test
    fun writeToolIsQueuedForConfirmationInsteadOfExecutedSilently() = runTest {
        val settings = DonkeySettings(
            cloudEnabled = true,
            cloudProvider = CloudProviderId.OPENAI,
            cloudApiKeys = mapOf(CloudProviderId.OPENAI to "sk-test"),
            turboMode = true,
        )
        val writeSpec = DonkeyToolSpec(
            name = "add_prayer",
            description = "Add a prayer request.",
            schema = buildJsonObject {},
            requiresConfirmation = true,
        )
        val r = router(
            local = LocalOutcome.NeedsLlm(DonkeyContextPacket("Your question only")),
            onDevice = OnDeviceResult.Escalate("Needs tools"),
            cloudTurn = CloudLlmTurn(
                text = "",
                toolCalls = listOf(
                    DonkeyToolCall(
                        id = "call_1",
                        name = "add_prayer",
                        args = buildJsonObject { put("title", JsonPrimitive("Pray for Mom")) },
                    ),
                ),
            ),
            tools = listOf(writeSpec),
        )
        val res = r.ask("Add a prayer for Mom", settings) as DonkeyTurnResult.Answered
        assertEquals(1, res.actions.size)
        assertEquals("add_prayer", res.actions.first().toolName)
    }

    @Test
    fun malformedEscalateWrapperIsCleanedAndReturned() = runTest {
        val r = router(
            local = LocalOutcome.NeedsLlm(DonkeyContextPacket("3 BSB verses")),
            onDevice = OnDeviceResult.Answered(
                "[[ESCALATE\\nLeviticus 2:13 mentions adding salt to grain offerings.]",
                "MediaPipe · On-device",
            ),
        )
        val res = r.ask("verses about salt", DonkeySettings()) as DonkeyTurnResult.Answered
        assertEquals(DonkeySource.ON_DEVICE, res.source)
        assertEquals("Leviticus 2:13 mentions adding salt to grain offerings.", res.text)
    }

    @Test
    fun onDeviceModelCanCallReadToolAndSynthesizeAnswer() = runTest {
        var callCount = 0
        val searchTool = DonkeyToolSpec(
            name = "word_search_bible",
            description = "Search BSB verses.",
            schema = buildJsonObject {
                put("properties", buildJsonObject { put("query", buildJsonObject {}) })
            },
        )
        val localHandler = object : LocalIntentHandler {
            override suspend fun handle(query: String, activeScopes: Set<String>, contextHint: String?) =
                LocalOutcome.NeedsLlm(DonkeyContextPacket("Your question only"))
        }
        val engine = object : OnDeviceEngine {
            override val engineName = "Gemma"
            override val status: Flow<OnDeviceStatus> = MutableStateFlow(OnDeviceStatus.Unsupported("test"))
            override suspend fun generate(
                systemPrompt: String,
                userPrompt: String,
                context: DonkeyContextPacket,
                history: List<ChatHistoryTurn>,
            ): OnDeviceResult {
                callCount++
                return if (callCount == 1) {
                    OnDeviceResult.Answered("""TOOL: word_search_bible {"query": "salt"}""", "Gemma · On-device")
                } else {
                    assertTrue(context.formattedContext().contains("Matthew 5:13"))
                    OnDeviceResult.Answered("Jesus calls believers the salt of the earth in Matthew 5:13.", "Gemma · On-device")
                }
            }
        }
        val cloud = object : CloudLlmClient {
            override fun newSession(
                config: CloudRequestConfig,
                systemPrompt: String,
                history: List<ChatHistoryTurn>,
                userPrompt: String,
                tools: List<DonkeyToolSpec>,
            ) = error("Cloud should not be called")
            override suspend fun testConnection(config: CloudRequestConfig) = Result.success(emptyList<String>())
        }
        val executor = object : DonkeyToolExecutor {
            override suspend fun availableTools(activeScopes: Set<String>) = listOf(searchTool)
            override suspend fun execute(name: String, args: JsonObject): String {
                assertEquals("word_search_bible", name)
                return "Matthew 5:13: You are the salt of the earth."
            }
        }
        val r = DonkeyRouter(profile, localHandler, engine, cloud, executor)
        val res = r.ask("What did Jesus say about salt?", DonkeySettings()) as DonkeyTurnResult.Answered
        assertEquals(DonkeySource.ON_DEVICE, res.source)
        assertTrue(res.engineLabel.contains("1 tool"))
        assertTrue(res.text.contains("Matthew 5:13"))
    }

    @Test
    fun onDeviceToolParserHandlesFunctionParenSyntax() {
        val passageTool = DonkeyToolSpec(
            name = "word_get_passage",
            description = "Read a passage.",
            schema = buildJsonObject {
                put("properties", buildJsonObject { put("reference", buildJsonObject {}) })
            },
        )
        val parsed = DonkeyRouter.parseOnDeviceToolCall("""TOOL: word_get_passage("John 3:16")""", listOf(passageTool))
        assertEquals("word_get_passage", parsed?.name)
        assertEquals("John 3:16", parsed?.args?.get("reference")?.toString()?.trim('"'))
    }
}
