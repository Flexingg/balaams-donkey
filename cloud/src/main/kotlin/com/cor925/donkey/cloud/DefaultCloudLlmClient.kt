package com.cor925.donkey.cloud

import com.cor925.donkey.core.ChatHistoryTurn
import com.cor925.donkey.core.CloudLlmClient
import com.cor925.donkey.core.CloudLlmSession
import com.cor925.donkey.core.CloudLlmTurn
import com.cor925.donkey.core.CloudProviderId
import com.cor925.donkey.core.CloudRequestConfig
import com.cor925.donkey.core.DonkeyException
import com.cor925.donkey.core.DonkeyToolCall
import com.cor925.donkey.core.DonkeyToolResult
import com.cor925.donkey.core.DonkeyToolSpec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Zero-dependency BYOK Cloud LLM client supporting Anthropic (Claude), Gemini, OpenAI, DeepSeek,
 * and Custom OpenAI-compatible endpoints (OpenRouter, Ollama, LM Studio, etc.).
 */
@Singleton
class DefaultCloudLlmClient @Inject constructor() : CloudLlmClient {

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    override fun newSession(
        config: CloudRequestConfig,
        systemPrompt: String,
        history: List<ChatHistoryTurn>,
        userPrompt: String,
        tools: List<DonkeyToolSpec>,
    ): CloudLlmSession = when (config.provider) {
        CloudProviderId.ANTHROPIC -> AnthropicSession(config, systemPrompt, history, userPrompt, tools, json)
        CloudProviderId.GEMINI -> GeminiSession(config, systemPrompt, history, userPrompt, tools, json)
        CloudProviderId.OPENAI,
        CloudProviderId.DEEPSEEK,
        CloudProviderId.CUSTOM,
        -> OpenAiCompatibleSession(config, systemPrompt, history, userPrompt, tools, json)
    }

    override suspend fun testConnection(config: CloudRequestConfig): Result<List<String>> = withContext(Dispatchers.IO) {
        runCatching {
            val base = config.baseUrl.trimEnd('/')
            when (config.provider) {
                CloudProviderId.ANTHROPIC -> {
                    val raw = httpRequest(
                        url = "$base/v1/models",
                        method = "GET",
                        headers = mapOf(
                            "x-api-key" to config.apiKey,
                            "anthropic-version" to "2023-06-01",
                        ),
                    )
                    json.parseToJsonElement(raw).jsonObject["data"]?.jsonArray
                        ?.mapNotNull { it.jsonObject["id"]?.jsonPrimitive?.contentOrNull }
                        .orEmpty()
                }
                CloudProviderId.GEMINI -> {
                    val raw = httpRequest(
                        url = "$base/v1beta/models?key=${config.apiKey}",
                        method = "GET",
                        headers = emptyMap(),
                    )
                    json.parseToJsonElement(raw).jsonObject["models"]?.jsonArray
                        ?.mapNotNull { it.jsonObject["name"]?.jsonPrimitive?.contentOrNull?.removePrefix("models/") }
                        ?.filter { it.startsWith("gemini") }
                        .orEmpty()
                }
                CloudProviderId.OPENAI,
                CloudProviderId.DEEPSEEK,
                CloudProviderId.CUSTOM,
                -> {
                    val headers = buildMap {
                        if (config.apiKey.isNotBlank()) put("Authorization", "Bearer ${config.apiKey}")
                    }
                    val raw = httpRequest(url = "$base/models", method = "GET", headers = headers)
                    json.parseToJsonElement(raw).jsonObject["data"]?.jsonArray
                        ?.mapNotNull { it.jsonObject["id"]?.jsonPrimitive?.contentOrNull }
                        .orEmpty()
                }
            }
        }
    }
}

private class AnthropicSession(
    private val config: CloudRequestConfig,
    private val systemPrompt: String,
    history: List<ChatHistoryTurn>,
    userPrompt: String,
    private val tools: List<DonkeyToolSpec>,
    private val json: Json,
) : CloudLlmSession {
    private val messages = mutableListOf<JsonObject>().apply {
        history.forEach { turn ->
            add(buildJsonObject {
                put("role", JsonPrimitive(if (turn.fromUser) "user" else "assistant"))
                put("content", JsonPrimitive(turn.text))
            })
        }
        add(buildJsonObject {
            put("role", JsonPrimitive("user"))
            put("content", JsonPrimitive(userPrompt))
        })
    }

    override suspend fun next(toolResults: List<DonkeyToolResult>): CloudLlmTurn = withContext(Dispatchers.IO) {
        if (toolResults.isNotEmpty()) {
            messages += buildJsonObject {
                put("role", JsonPrimitive("user"))
                put("content", buildJsonArray {
                    toolResults.forEach { res ->
                        add(buildJsonObject {
                            put("type", JsonPrimitive("tool_result"))
                            put("tool_use_id", JsonPrimitive(res.callId))
                            put("content", JsonPrimitive(res.text))
                            if (res.isError) put("is_error", JsonPrimitive(true))
                        })
                    }
                })
            }
        }

        val body = buildJsonObject {
            put("model", JsonPrimitive(config.model))
            put("max_tokens", JsonPrimitive(2048))
            put("system", JsonPrimitive(systemPrompt))
            put("messages", JsonArray(messages))
            if (tools.isNotEmpty()) {
                put("tools", buildJsonArray {
                    tools.forEach { t ->
                        add(buildJsonObject {
                            put("name", JsonPrimitive(t.name))
                            put("description", JsonPrimitive(t.description))
                            put("input_schema", t.schema)
                        })
                    }
                })
            }
        }

        val raw = httpRequest(
            url = "${config.baseUrl.trimEnd('/')}/v1/messages",
            method = "POST",
            headers = mapOf(
                "x-api-key" to config.apiKey,
                "anthropic-version" to "2023-06-01",
                "content-type" to "application/json",
            ),
            body = body.toString(),
        )
        val root = json.parseToJsonElement(raw).jsonObject
        val content = root["content"]?.jsonArray ?: JsonArray(emptyList())
        messages += buildJsonObject {
            put("role", JsonPrimitive("assistant"))
            put("content", content)
        }

        val textParts = mutableListOf<String>()
        val calls = mutableListOf<DonkeyToolCall>()
        content.forEach { el ->
            val obj = el.jsonObject
            when (obj["type"]?.jsonPrimitive?.contentOrNull) {
                "text" -> obj["text"]?.jsonPrimitive?.contentOrNull?.let(textParts::add)
                "tool_use" -> {
                    val id = obj["id"]?.jsonPrimitive?.contentOrNull ?: "call_${calls.size}"
                    val name = obj["name"]?.jsonPrimitive?.contentOrNull ?: return@forEach
                    val input = obj["input"]?.jsonObject ?: buildJsonObject {}
                    calls += DonkeyToolCall(id = id, name = name, args = input)
                }
            }
        }
        CloudLlmTurn(text = textParts.joinToString("\n"), toolCalls = calls)
    }
}

private class GeminiSession(
    private val config: CloudRequestConfig,
    private val systemPrompt: String,
    history: List<ChatHistoryTurn>,
    userPrompt: String,
    private val tools: List<DonkeyToolSpec>,
    private val json: Json,
) : CloudLlmSession {
    private val contents = mutableListOf<JsonObject>().apply {
        history.forEach { turn ->
            add(buildJsonObject {
                put("role", JsonPrimitive(if (turn.fromUser) "user" else "model"))
                put("parts", buildJsonArray { add(buildJsonObject { put("text", JsonPrimitive(turn.text)) }) })
            })
        }
        add(buildJsonObject {
            put("role", JsonPrimitive("user"))
            put("parts", buildJsonArray { add(buildJsonObject { put("text", JsonPrimitive(userPrompt)) }) })
        })
    }

    override suspend fun next(toolResults: List<DonkeyToolResult>): CloudLlmTurn = withContext(Dispatchers.IO) {
        if (toolResults.isNotEmpty()) {
            contents += buildJsonObject {
                put("role", JsonPrimitive("user"))
                put("parts", buildJsonArray {
                    toolResults.forEach { res ->
                        add(buildJsonObject {
                            put("functionResponse", buildJsonObject {
                                put("name", JsonPrimitive(res.name))
                                put("response", buildJsonObject { put("result", JsonPrimitive(res.text)) })
                            })
                        })
                    }
                })
            }
        }

        val body = buildJsonObject {
            put("systemInstruction", buildJsonObject {
                put("parts", buildJsonArray { add(buildJsonObject { put("text", JsonPrimitive(systemPrompt)) }) })
            })
            put("contents", JsonArray(contents))
            if (tools.isNotEmpty()) {
                put("tools", buildJsonArray {
                    add(buildJsonObject {
                        put("functionDeclarations", buildJsonArray {
                            tools.forEach { t ->
                                add(buildJsonObject {
                                    put("name", JsonPrimitive(t.name))
                                    put("description", JsonPrimitive(t.description))
                                    put("parameters", t.schema)
                                })
                            }
                        })
                    })
                })
            }
        }

        val url = "${config.baseUrl.trimEnd('/')}/v1beta/models/${config.model}:generateContent?key=${config.apiKey}"
        val raw = httpRequest(
            url = url,
            method = "POST",
            headers = mapOf("content-type" to "application/json"),
            body = body.toString(),
        )
        val root = json.parseToJsonElement(raw).jsonObject
        val candidate = root["candidates"]?.jsonArray?.firstOrNull()?.jsonObject
            ?: throw DonkeyException("Gemini returned no candidates.")
        val modelContent = candidate["content"]?.jsonObject ?: buildJsonObject {}
        contents += modelContent

        val parts = modelContent["parts"]?.jsonArray ?: JsonArray(emptyList())
        val textParts = mutableListOf<String>()
        val calls = mutableListOf<DonkeyToolCall>()
        parts.forEach { el ->
            val obj = el.jsonObject
            obj["text"]?.jsonPrimitive?.contentOrNull?.let(textParts::add)
            obj["functionCall"]?.jsonObject?.let { fc ->
                val name = fc["name"]?.jsonPrimitive?.contentOrNull ?: return@let
                val args = fc["args"]?.jsonObject ?: buildJsonObject {}
                calls += DonkeyToolCall(id = "gemini_${calls.size}_$name", name = name, args = args)
            }
        }
        CloudLlmTurn(text = textParts.joinToString("\n"), toolCalls = calls)
    }
}

private class OpenAiCompatibleSession(
    private val config: CloudRequestConfig,
    systemPrompt: String,
    history: List<ChatHistoryTurn>,
    userPrompt: String,
    private val tools: List<DonkeyToolSpec>,
    private val json: Json,
) : CloudLlmSession {
    private val messages = mutableListOf<JsonObject>().apply {
        add(buildJsonObject {
            put("role", JsonPrimitive("system"))
            put("content", JsonPrimitive(systemPrompt))
        })
        history.forEach { turn ->
            add(buildJsonObject {
                put("role", JsonPrimitive(if (turn.fromUser) "user" else "assistant"))
                put("content", JsonPrimitive(turn.text))
            })
        }
        add(buildJsonObject {
            put("role", JsonPrimitive("user"))
            put("content", JsonPrimitive(userPrompt))
        })
    }

    override suspend fun next(toolResults: List<DonkeyToolResult>): CloudLlmTurn = withContext(Dispatchers.IO) {
        toolResults.forEach { res ->
            messages += buildJsonObject {
                put("role", JsonPrimitive("tool"))
                put("tool_call_id", JsonPrimitive(res.callId))
                put("content", JsonPrimitive(res.text))
            }
        }

        val body = buildJsonObject {
            put("model", JsonPrimitive(config.model))
            put("messages", JsonArray(messages))
            if (tools.isNotEmpty()) {
                put("tools", buildJsonArray {
                    tools.forEach { t ->
                        add(buildJsonObject {
                            put("type", JsonPrimitive("function"))
                            put("function", buildJsonObject {
                                put("name", JsonPrimitive(t.name))
                                put("description", JsonPrimitive(t.description))
                                put("parameters", t.schema)
                            })
                        })
                    }
                })
            }
        }

        val headers = buildMap {
            put("content-type", "application/json")
            if (config.apiKey.isNotBlank()) put("Authorization", "Bearer ${config.apiKey}")
        }
        val raw = httpRequest(
            url = "${config.baseUrl.trimEnd('/')}/chat/completions",
            method = "POST",
            headers = headers,
            body = body.toString(),
        )
        val root = json.parseToJsonElement(raw).jsonObject
        val message = root["choices"]?.jsonArray?.firstOrNull()?.jsonObject?.get("message")?.jsonObject
            ?: throw DonkeyException("${config.provider.shortName} returned no response.")
        messages += message

        val text = message["content"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val calls = message["tool_calls"]?.jsonArray?.mapIndexedNotNull { idx, el ->
            val obj = el.jsonObject
            val id = obj["id"]?.jsonPrimitive?.contentOrNull ?: "call_$idx"
            val fn = obj["function"]?.jsonObject ?: return@mapIndexedNotNull null
            val name = fn["name"]?.jsonPrimitive?.contentOrNull ?: return@mapIndexedNotNull null
            val argStr = fn["arguments"]?.jsonPrimitive?.contentOrNull.orEmpty()
            val parsed: Result<JsonElement> = runCatching {
                if (argStr.isBlank()) buildJsonObject {} else json.parseToJsonElement(argStr)
            }
            parsed.fold(
                onSuccess = { DonkeyToolCall(id, name, it as? JsonObject ?: buildJsonObject {}) },
                onFailure = { DonkeyToolCall(id, name, buildJsonObject {}, parseError = it.message) },
            )
        }.orEmpty()

        CloudLlmTurn(text = text, toolCalls = calls)
    }
}

private fun httpRequest(
    url: String,
    method: String,
    headers: Map<String, String>,
    body: String? = null,
): String {
    val conn = (URL(url).openConnection() as HttpURLConnection).apply {
        requestMethod = method
        connectTimeout = 20_000
        readTimeout = 60_000
        headers.forEach { (k, v) -> setRequestProperty(k, v) }
        if (body != null) {
            doOutput = true
            outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
        }
    }
    return try {
        val code = conn.responseCode
        val stream = if (code in 200..299) conn.inputStream else conn.errorStream
        val text = stream?.let { BufferedReader(InputStreamReader(it, Charsets.UTF_8)).use(BufferedReader::readText) }.orEmpty()
        if (code !in 200..299) {
            val snippet = text.take(240).replace('\n', ' ').trim()
            throw DonkeyException("HTTP $code: ${snippet.ifEmpty { conn.responseMessage ?: "Request failed" }}", code)
        }
        text
    } finally {
        conn.disconnect()
    }
}
