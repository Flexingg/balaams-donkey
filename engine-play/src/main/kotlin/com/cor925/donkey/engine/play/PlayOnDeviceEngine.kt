package com.cor925.donkey.engine.play

import android.content.Context
import android.net.Uri
import com.cor925.donkey.core.ChatHistoryTurn
import com.cor925.donkey.core.DonkeyContextPacket
import com.cor925.donkey.core.OnDeviceEngine
import com.cor925.donkey.core.OnDeviceModelInfo
import com.cor925.donkey.core.OnDeviceResult
import com.cor925.donkey.core.OnDeviceStatus
import com.google.mediapipe.tasks.genai.llminference.LlmInference
import com.google.mediapipe.tasks.genai.llminference.LlmInferenceSession
import com.google.mlkit.genai.common.FeatureStatus
import com.google.mlkit.genai.prompt.Generation
import com.google.mlkit.genai.prompt.GenerativeModel
import com.google.mlkit.genai.prompt.TextPart
import com.google.mlkit.genai.prompt.generateContentRequest
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Google Play on-device AI engine (mirroring Salt's proven on-phone assistant stack):
 * 1. Downloaded/imported MediaPipe `.task` model (Gemma 3 1B with HF token, Qwen 2.5 0.5B no-account,
 *    or any imported `.task` file) using MediaPipe 0.10.35 + per-turn [LlmInferenceSession].
 * 2. Gemini Nano through ML Kit GenAI Prompt (AICore) when available on the phone and no `.task` is installed.
 */
@Singleton
class PlayOnDeviceEngine @Inject constructor(
    @ApplicationContext private val context: Context,
) : OnDeviceEngine {

    override val engineName: String = "AICore / MediaPipe"

    /** Keep prompt + local RAG context comfortably inside 1024-token KV cache bundles. */
    override val maxContextChars: Int = 2_400

    private val modelDir: File get() = File(context.filesDir, "donkey/mediapipe").apply { mkdirs() }
    private val _status = MutableStateFlow(computeStatus())
    override val status: Flow<OnDeviceStatus> = _status.asStateFlow()

    private val inferenceMutex = Mutex()
    private var loadedLlm: LlmInference? = null
    private var loadedPath: String? = null
    private var nanoClient: GenerativeModel? = null

    @Volatile
    private var downloadJob: Job? = null

    override suspend fun generate(
        systemPrompt: String,
        userPrompt: String,
        context: DonkeyContextPacket,
        history: List<ChatHistoryTurn>,
    ): OnDeviceResult = withContext(Dispatchers.Default) {
        val fullPrompt = buildString {
            append(systemPrompt.take(1_400))
            if (!context.isEmpty) {
                append("\n\nLocal context:\n")
                append(context.formattedContext().take(1_400))
            }
            if (history.isNotEmpty()) {
                append("\n\nRecent:\n")
                history.takeLast(2).forEach { turn ->
                    append(if (turn.fromUser) "User: " else "Assistant: ")
                    append(turn.text.take(200))
                    append('\n')
                }
            }
            append("\nQuestion: ")
            append(userPrompt)
            append("\nAnswer concisely:")
        }

        // 1. Prefer an installed MediaPipe .task model (Gemma 3 1B / Qwen 2.5) if present.
        val taskFile = installedTaskFile()
        if (taskFile != null) {
            return@withContext inferenceMutex.withLock {
                runCatching {
                    val reply = generateWithMediaPipe(taskFile, fullPrompt)
                    if (reply.isEmpty()) {
                        OnDeviceResult.Escalate("MediaPipe returned an empty response.")
                    } else {
                        val label = if (taskFile.name.contains("gemma", ignoreCase = true)) {
                            "Gemma · On-device"
                        } else {
                            "MediaPipe · On-device"
                        }
                        OnDeviceResult.Answered(reply, label)
                    }
                }.getOrElse { err ->
                    closeLoadedLocked()
                    val brief = (err.message ?: err::class.simpleName ?: "Unknown error").take(260)
                    OnDeviceResult.Escalate("MediaPipe error: $brief")
                }
            }
        }

        // 2. Otherwise try Gemini Nano (AICore via ML Kit GenAI Prompt) if available on this phone.
        val nanoReply = runCatching { generateWithGeminiNanoIfAvailable(fullPrompt) }.getOrNull()
        if (!nanoReply.isNullOrBlank()) {
            return@withContext OnDeviceResult.Answered(nanoReply, "Gemini Nano · AICore")
        }

        OnDeviceResult.Escalate(
            "No on-device model installed yet. Download Gemma 3 1B or Qwen 2.5 in Settings → Balaam's Donkey.",
        )
    }

    private suspend fun generateWithGeminiNanoIfAvailable(prompt: String): String? {
        val client = nanoClient ?: Generation.getClient().also { nanoClient = it }
        if (client.checkStatus() != FeatureStatus.AVAILABLE) return null
        val request = generateContentRequest(TextPart(prompt)) {
            temperature = 0.2f
            topK = 20
            maxOutputTokens = 384
        }
        return client.generateContent(request).candidates.firstOrNull()?.text?.trim()
    }

    /**
     * Runs MediaPipe 0.10.35 with explicit LiteRT Backend.CPU and a fresh [LlmInferenceSession] per turn
     * (matching Salt's MediaPipeModel pattern).
     */
    private fun generateWithMediaPipe(taskFile: File, prompt: String): String {
        val llm = if (loadedLlm != null && loadedPath == taskFile.absolutePath) {
            loadedLlm!!
        } else {
            closeLoadedLocked()
            val opts = LlmInference.LlmInferenceOptions.builder()
                .setModelPath(taskFile.absolutePath)
                .setMaxTokens(1024)
                .setPreferredBackend(LlmInference.Backend.CPU)
                .build()
            LlmInference.createFromOptions(context.applicationContext, opts).also {
                loadedLlm = it
                loadedPath = taskFile.absolutePath
            }
        }
        val session = LlmInferenceSession.createFromOptions(
            llm,
            LlmInferenceSession.LlmInferenceSessionOptions.builder()
                .setTemperature(0.2f)
                .setTopK(20)
                .build(),
        )
        return try {
            session.addQueryChunk(prompt)
            session.generateResponse()?.trim().orEmpty()
        } finally {
            runCatching { session.close() }
        }
    }

    private fun closeLoadedLocked() {
        loadedLlm?.let { runCatching { it.close() } }
        loadedLlm = null
        loadedPath = null
    }

    override suspend fun downloadModel(model: OnDeviceModelInfo, authToken: String?): Result<Unit> =
        withContext(Dispatchers.IO) {
            runCatching {
                if (model.needsToken && authToken.isNullOrBlank()) {
                    error("Paste a free Hugging Face access token first (after accepting the Gemma license on Model page).")
                }
                _status.value = OnDeviceStatus.Downloading("MediaPipe", model.displayName, 0f, 0L, model.sizeBytes)
                inferenceMutex.withLock { closeLoadedLocked() }
                val dest = File(modelDir, model.fileName)
                val tmp = File(modelDir, "${model.fileName}.part")
                val conn = openFollowingRedirects(model.downloadUrl, authToken?.trim()?.takeIf { it.isNotEmpty() })
                try {
                    val code = conn.responseCode
                    if (code == 401 || code == 403) {
                        error("Access denied (HTTP $code). Accept the Gemma license on Model page and check your Hugging Face token.")
                    }
                    check(code in 200..299) { "Download failed (HTTP $code)" }
                    val total = conn.contentLengthLong.takeIf { it > 0L } ?: model.sizeBytes
                    var downloaded = 0L
                    _status.value = OnDeviceStatus.Downloading("MediaPipe", model.displayName, 0f, 0L, total)

                    coroutineScope {
                        downloadJob = coroutineContext[Job]
                        conn.inputStream.use { input ->
                            tmp.outputStream().use { output ->
                                val buf = ByteArray(128 * 1024)
                                while (true) {
                                    if (!isActive) throw CancellationException("Download cancelled")
                                    val n = input.read(buf)
                                    if (n <= 0) break
                                    output.write(buf, 0, n)
                                    downloaded += n
                                    val progress = if (total > 0L) (downloaded.toFloat() / total.toFloat()).coerceIn(0f, 1f) else 0f
                                    _status.value = OnDeviceStatus.Downloading("MediaPipe", model.displayName, progress, downloaded, total)
                                }
                            }
                        }
                    }
                    if (dest.exists()) dest.delete()
                    check(tmp.renameTo(dest)) { "Could not finalize MediaPipe bundle." }
                    _status.value = computeStatus()
                } catch (e: CancellationException) {
                    tmp.delete()
                    _status.value = computeStatus()
                    throw e
                } catch (e: Exception) {
                    tmp.delete()
                    _status.value = computeStatus()
                    throw e
                } finally {
                    conn.disconnect()
                    downloadJob = null
                }
            }
        }

    private fun openFollowingRedirects(initialUrl: String, bearerToken: String?, maxHops: Int = 8): HttpURLConnection {
        var current = initialUrl
        val initialHost = URL(initialUrl).host
        repeat(maxHops) {
            val url = URL(current)
            val conn = (url.openConnection() as HttpURLConnection).apply {
                connectTimeout = 20_000
                readTimeout = 60_000
                instanceFollowRedirects = false
                setRequestProperty("User-Agent", "BalaamsDonkey/1.0 (Android)")
                // Only send Authorization to the origin host (Hugging Face); signed CDN URLs reject extra auth headers.
                if (!bearerToken.isNullOrBlank() && url.host.equals(initialHost, ignoreCase = true)) {
                    setRequestProperty("Authorization", "Bearer $bearerToken")
                }
            }
            val code = conn.responseCode
            if (code in listOf(301, 302, 303, 307, 308)) {
                val loc = conn.getHeaderField("Location")
                conn.disconnect()
                check(!loc.isNullOrBlank()) { "Redirect missing Location header (HTTP $code)" }
                current = URL(url, loc).toString()
            } else {
                return conn
            }
        }
        error("Too many redirects while downloading model.")
    }

    override suspend fun importModelFromUri(uriString: String, displayName: String): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            inferenceMutex.withLock { closeLoadedLocked() }
            val safeName = displayName.replace(Regex("[^A-Za-z0-9._-]"), "_").ifBlank { "gemma.task" }
            val dest = File(modelDir, safeName)
            val uri = Uri.parse(uriString)
            context.contentResolver.openInputStream(uri)?.use { input ->
                dest.outputStream().use { output -> input.copyTo(output) }
            } ?: error("Could not read selected file.")
            _status.value = computeStatus()
        }
    }

    override suspend fun deleteModel(): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            inferenceMutex.withLock { closeLoadedLocked() }
            modelDir.listFiles()?.forEach { it.delete() }
            _status.value = computeStatus()
        }
    }

    override fun cancelDownload() {
        downloadJob?.cancel()
    }

    private fun installedTaskFile(): File? =
        modelDir.listFiles()?.firstOrNull { it.isFile && !it.name.endsWith(".part") && it.length() > 1024 }

    private fun computeStatus(): OnDeviceStatus {
        val installed = installedTaskFile()
        if (installed != null) {
            return OnDeviceStatus.Available(
                engineLabel = "MediaPipe",
                modelName = installed.name,
                sizeBytes = installed.length(),
                canDelete = true,
            )
        }
        return OnDeviceStatus.NotDownloaded(
            engineLabel = engineName,
            recommendedModel = GEMMA_3_1B_OFFER,
            alternativeModels = listOf(QWEN_2_5_0_5B_OFFER),
            detail = "Uses Gemini Nano (AICore) automatically if your phone has it, or download a MediaPipe .task model below.",
        )
    }

    companion object {
        val GEMMA_3_1B_OFFER = OnDeviceModelInfo(
            id = "gemma3-1b-it-int4",
            displayName = "Gemma 3 1B",
            description = "Google's small open model. Best at reading longer sentences. Needs a free Hugging Face account: accept the Gemma license, then paste an access token.",
            downloadUrl = "https://huggingface.co/litert-community/Gemma3-1B-IT/resolve/main/gemma3-1b-it-int4.task",
            fileName = "gemma3-1b-it-int4.task",
            sizeBytes = 555_000_000L,
            minRamMb = 3072,
            needsToken = true,
            modelPageUrl = "https://huggingface.co/litert-community/Gemma3-1B-IT",
        )

        val QWEN_2_5_0_5B_OFFER = OnDeviceModelInfo(
            id = "qwen2.5-0.5b-instruct",
            displayName = "Qwen 2.5 0.5B",
            description = "A smaller open model (Apache 2.0). No account needed.",
            downloadUrl = "https://huggingface.co/litert-community/Qwen2.5-0.5B-Instruct/resolve/main/Qwen2.5-0.5B-Instruct_multi-prefill-seq_q8_ekv1280.task",
            fileName = "Qwen2.5-0.5B-Instruct_multi-prefill-seq_q8_ekv1280.task",
            sizeBytes = 547_000_000L,
            minRamMb = 3072,
            needsToken = false,
            modelPageUrl = "https://huggingface.co/litert-community/Qwen2.5-0.5B-Instruct",
        )
    }
}
