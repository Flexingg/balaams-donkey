package com.cor925.donkey.bridge

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.Bundle
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject

/**
 * Base ContentProvider that any Cor925 app (Word, Salt, Coins, Gauntlet) subclasses to expose read-only
 * summaries to Balaam's Donkey running in sibling apps.
 */
abstract class DonkeyBridgeProvider : ContentProvider() {

    private val json = Json { ignoreUnknownKeys = true }

    protected abstract fun bridgeHandler(): DonkeyBridgeHost?

    override fun onCreate(): Boolean = true

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle {
        val out = Bundle()
        val host = bridgeHandler() ?: run {
            out.putString(DonkeyBridgeContract.EXTRA_ERROR, "Bridge host not initialized.")
            return out
        }
        return when (method) {
            DonkeyBridgeContract.METHOD_CAPABILITIES -> {
                val resp = runBlocking { host.capabilities() }
                out.putString(DonkeyBridgeContract.EXTRA_RESULT_JSON, json.encodeToString(resp))
                out
            }
            DonkeyBridgeContract.METHOD_QUERY -> {
                val toolName = extras?.getString(DonkeyBridgeContract.EXTRA_TOOL_NAME).orEmpty()
                val argsRaw = extras?.getString(DonkeyBridgeContract.EXTRA_ARGS_JSON).orEmpty()
                val args = runCatching {
                    if (argsRaw.isBlank()) buildJsonObject {}
                    else json.parseToJsonElement(argsRaw) as? JsonObject ?: buildJsonObject {}
                }.getOrElse { buildJsonObject {} }

                val result = runBlocking { host.execute(toolName, args) }
                result.fold(
                    onSuccess = { out.putString(DonkeyBridgeContract.EXTRA_RESULT_JSON, it) },
                    onFailure = { out.putString(DonkeyBridgeContract.EXTRA_ERROR, it.message ?: "Query failed") },
                )
                out
            }
            else -> {
                out.putString(DonkeyBridgeContract.EXTRA_ERROR, "Unknown bridge method: $method")
                out
            }
        }
    }

    override fun query(u: Uri, p: Array<out String>?, s: String?, a: Array<out String>?, o: String?): Cursor? = null
    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0
}

/** App-side implementation of a cross-app bridge host. */
interface DonkeyBridgeHost {
    suspend fun capabilities(): BridgeCapabilitiesResponse
    suspend fun execute(toolName: String, args: JsonObject): Result<String>
}
