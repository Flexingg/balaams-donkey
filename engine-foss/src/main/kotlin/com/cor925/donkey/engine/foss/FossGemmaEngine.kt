package com.cor925.donkey.engine.foss

import android.app.ActivityManager
import android.content.Context
import android.net.Uri
import com.cor925.donkey.core.ChatHistoryTurn
import com.cor925.donkey.core.DonkeyContextPacket
import com.cor925.donkey.core.OnDeviceEngine
import com.cor925.donkey.core.OnDeviceModelInfo
import com.cor925.donkey.core.OnDeviceResult
import com.cor925.donkey.core.OnDeviceStatus
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.ffmpegkit.llama.Llama
import dev.ffmpegkit.llama.LlamaConfig
import dev.ffmpegkit.llama.LlamaModel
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
 * Pure FOSS on-device Gemma engine for the `foss` flavor (zero Google Play / AICore / MediaPipe dependencies).
 *
 * Uses `llama.cpp` JNI (`dev.ffmpegkit-maintained:llama-android`, MIT) to run downloaded or user-imported
 * Gemma GGUF models completely offline under `filesDir/donkey/models/`.
 */
@Singleton
class FossGemmaEngine @Inject constructor(
    @ApplicationContext private val context: Context,
) : OnDeviceEngine {

    override val engineName: String = "Gemma (FOSS · llama.cpp)"

    private val modelDir: File get() = File(context.filesDir, "donkey/models").apply { mkdirs() }
    private val _status = MutableStateFlow(computeInitialStatus())
    override val status: Flow<OnDeviceStatus> = _status.asStateFlow()

    private val inferenceMutex = Mutex()
    private var loadedModel: LlamaModel? = null
    private var loadedModelPath: String? = null

    @Volatile
    private var downloadJob: Job? = null

    override suspend fun generate(
        systemPrompt: String,
        userPrompt: String,
        context: DonkeyContextPacket,
        history: List<ChatHistoryTurn>,
    ): OnDeviceResult = withContext(Dispatchers.Default) {
        val modelFile = installedModelFile()
            ?: return@withContext OnDeviceResult.Escalate(
                "Gemma isn't downloaded yet. Download it in Settings → Balaam's Donkey for offline answers.",
            )

        val prompt = buildString {
            if (!context.isEmpty) {
                append("Local context:\n")
                append(context.formattedContext())
                append("\n\n")
            }
            if (history.isNotEmpty()) {
                append("Recent conversation:\n")
                history.takeLast(4).forEach { turn ->
                    append(if (turn.fromUser) "User: " else "Assistant: ")
                    append(turn.text.take(300))
                    append('\n')
                }
                append('\n')
            }
            append(userPrompt)
        }

        inferenceMutex.withLock {
            runCatching {
                val model = ensureModelLoaded(modelFile)
                val result = Llama.complete(
                    model = model,
                    prompt = prompt,
                    systemPrompt = systemPrompt,
                    maxTokens = 512,
                )
                val text = result.text.trim()
                if (text.isEmpty()) {
                    OnDeviceResult.Escalate("Gemma returned an empty response.")
                } else {
                    OnDeviceResult.Answered(text, "Gemma · On-device")
                }
            }.getOrElse { err ->
                releaseModelLocked()
                OnDeviceResult.Escalate("On-device Gemma error: ${err.message ?: err::class.simpleName}")
            }
        }
    }

    override suspend fun downloadModel(model: OnDeviceModelInfo, authToken: String?): Result<Unit> =
        withContext(Dispatchers.IO) {
        runCatching {
            _status.value = OnDeviceStatus.Downloading(engineName, model.displayName, 0f, 0L, model.sizeBytes)
            inferenceMutex.withLock { releaseModelLocked() }
            val dest = File(modelDir, model.fileName)
            val tmp = File(modelDir, "${model.fileName}.part")
            val conn = openFollowingRedirects(model.downloadUrl)
            try {
                val code = conn.responseCode
                check(code in 200..299) { "Download failed (HTTP $code)" }
                val total = conn.contentLengthLong.takeIf { it > 0L } ?: model.sizeBytes
                var downloaded = 0L
                _status.value = OnDeviceStatus.Downloading(engineName, model.displayName, 0f, 0L, total)

                coroutineScope {
                    downloadJob = coroutineContext[Job]
                    conn.inputStream.use { input ->
                        tmp.outputStream().use { output ->
                            val buf = ByteArray(64 * 1024)
                            while (true) {
                                if (!isActive) throw CancellationException("Download cancelled")
                                val n = input.read(buf)
                                if (n <= 0) break
                                output.write(buf, 0, n)
                                downloaded += n
                                val progress = if (total > 0L) (downloaded.toFloat() / total.toFloat()).coerceIn(0f, 1f) else 0f
                                _status.value = OnDeviceStatus.Downloading(engineName, model.displayName, progress, downloaded, total)
                            }
                        }
                    }
                }
                if (dest.exists()) dest.delete()
                check(tmp.renameTo(dest)) { "Could not finalize downloaded model file." }
                _status.value = computeInitialStatus()
            } catch (e: CancellationException) {
                tmp.delete()
                _status.value = computeInitialStatus()
                throw e
            } catch (e: Exception) {
                tmp.delete()
                _status.value = computeInitialStatus()
                throw e
            } finally {
                conn.disconnect()
                downloadJob = null
            }
        }
    }

    private fun openFollowingRedirects(initialUrl: String, maxHops: Int = 8): HttpURLConnection {
        var current = initialUrl
        repeat(maxHops) {
            val conn = (URL(current).openConnection() as HttpURLConnection).apply {
                connectTimeout = 20_000
                readTimeout = 60_000
                instanceFollowRedirects = false
                setRequestProperty("User-Agent", "BalaamsDonkey/1.0 (Android)")
            }
            val code = conn.responseCode
            if (code in listOf(301, 302, 303, 307, 308)) {
                val loc = conn.getHeaderField("Location")
                conn.disconnect()
                check(!loc.isNullOrBlank()) { "Redirect missing Location header (HTTP $code)" }
                current = URL(URL(current), loc).toString()
            } else {
                return conn
            }
        }
        error("Too many redirects while downloading model.")
    }

    override suspend fun importModelFromUri(uriString: String, displayName: String): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            inferenceMutex.withLock { releaseModelLocked() }
            val safeName = displayName.replace(Regex("[^A-Za-z0-9._-]"), "_").ifBlank { "gemma.gguf" }
            val dest = File(modelDir, safeName)
            val uri = Uri.parse(uriString)
            context.contentResolver.openInputStream(uri)?.use { input ->
                dest.outputStream().use { output -> input.copyTo(output) }
            } ?: error("Could not read selected file.")
            _status.value = computeInitialStatus()
        }
    }

    override suspend fun deleteModel(): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            inferenceMutex.withLock { releaseModelLocked() }
            modelDir.listFiles()?.forEach { it.delete() }
            _status.value = computeInitialStatus()
        }
    }

    override fun cancelDownload() {
        downloadJob?.cancel()
    }

    private suspend fun ensureModelLoaded(file: File): LlamaModel {
        val current = loadedModel
        if (current != null && loadedModelPath == file.absolutePath) return current
        releaseModelLocked()
        val threads = (Runtime.getRuntime().availableProcessors() / 2).coerceIn(2, 6)
        val model = Llama.loadModel(
            modelPath = file.absolutePath,
            config = LlamaConfig(contextSize = 2048, threads = threads),
        )
        loadedModel = model
        loadedModelPath = file.absolutePath
        return model
    }

    private suspend fun releaseModelLocked() {
        loadedModel?.let { model ->
            runCatching { Llama.releaseModel(model) }
        }
        loadedModel = null
        loadedModelPath = null
    }

    private fun installedModelFile(): File? =
        modelDir.listFiles()?.firstOrNull { it.isFile && !it.name.endsWith(".part") && it.length() > 1024 }

    private fun computeInitialStatus(): OnDeviceStatus {
        val installed = installedModelFile()
        if (installed != null) {
            return OnDeviceStatus.Available(
                engineLabel = engineName,
                modelName = installed.name,
                sizeBytes = installed.length(),
                canDelete = true,
            )
        }
        val totalRamMb = deviceRamMb()
        if (totalRamMb in 1 until RECOMMENDED_MODEL.minRamMb) {
            return OnDeviceStatus.Unsupported(
                "This device has ${totalRamMb} MB RAM; Gemma 3 1B needs at least ${RECOMMENDED_MODEL.minRamMb} MB.",
            )
        }
        return OnDeviceStatus.NotDownloaded(
            engineLabel = engineName,
            recommendedModel = RECOMMENDED_MODEL,
            detail = "Optional download — runs completely offline via llama.cpp.",
        )
    }

    private fun deviceRamMb(): Int = runCatching {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return 0
        val info = ActivityManager.MemoryInfo()
        am.getMemoryInfo(info)
        (info.totalMem / (1024L * 1024L)).toInt()
    }.getOrDefault(0)

    companion object {
        val RECOMMENDED_MODEL = OnDeviceModelInfo(
            id = "gemma-3-1b-it-q4",
            displayName = "Gemma 3 1B (Q4_K_M)",
            description = "Compact, fast, open-weights Gemma model for offline study & summaries.",
            downloadUrl = "https://huggingface.co/bartowski/google_gemma-3-1b-it-GGUF/resolve/main/google_gemma-3-1b-it-Q4_K_M.gguf",
            fileName = "gemma-3-1b-it-Q4_K_M.gguf",
            sizeBytes = 806_000_000L,
            minRamMb = 3072,
        )
    }
}
