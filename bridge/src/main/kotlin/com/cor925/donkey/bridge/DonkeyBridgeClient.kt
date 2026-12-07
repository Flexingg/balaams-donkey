package com.cor925.donkey.bridge

import android.content.Context
import android.net.Uri
import android.os.Bundle
import com.cor925.donkey.core.DonkeyToolSpec
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import javax.inject.Inject
import javax.inject.Singleton

/** Connected sibling app discovered over [DonkeyBridgeContract]. */
data class ConnectedPeer(
    val peer: DonkeyPeerApp,
    val tools: List<DonkeyToolSpec>,
)

/**
 * Discovers installed Cor925 sibling apps that have opted into cross-app sharing and proxies tool calls to them.
 * Used by Balaam's Donkey to correlate data across apps (e.g. Bible reading in Word + spending in Coins + macros in Salt).
 */
@Singleton
class DonkeyBridgeClient @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    private val json = Json { ignoreUnknownKeys = true }

    /** Discovers all installed sibling apps (excluding this app itself) that currently have sharing enabled. */
    suspend fun discoverPeers(selfAppId: String): List<ConnectedPeer> = withContext(Dispatchers.IO) {
        val selfAuthority = "${context.packageName}.donkey"
        DonkeyBridgeContract.KNOWN_PEERS
            .filter { it.appId != selfAppId && it.authority != selfAuthority }
            .mapNotNull { peer -> queryCapabilities(peer) }
    }

    /** Executes a namespaced peer tool (e.g. `centsible__spending_summary`). */
    suspend fun callPeerTool(
        peer: DonkeyPeerApp,
        rawToolName: String,
        args: JsonObject,
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val uri = Uri.parse("content://${peer.authority}")
            val extras = Bundle().apply {
                putString(DonkeyBridgeContract.EXTRA_TOOL_NAME, rawToolName)
                putString(DonkeyBridgeContract.EXTRA_ARGS_JSON, args.toString())
            }
            val resp = context.contentResolver.call(uri, DonkeyBridgeContract.METHOD_QUERY, null, extras)
                ?: error("${peer.displayName} did not respond.")
            val err = resp.getString(DonkeyBridgeContract.EXTRA_ERROR)
            if (err != null) error(err)
            resp.getString(DonkeyBridgeContract.EXTRA_RESULT_JSON) ?: "{}"
        }
    }

    private fun queryCapabilities(peer: DonkeyPeerApp): ConnectedPeer? = runCatching {
        val uri = Uri.parse("content://${peer.authority}")
        val resp = context.contentResolver.call(uri, DonkeyBridgeContract.METHOD_CAPABILITIES, null, null)
            ?: return null
        val raw = resp.getString(DonkeyBridgeContract.EXTRA_RESULT_JSON) ?: return null
        val parsed = json.decodeFromString<BridgeCapabilitiesResponse>(raw)
        if (!parsed.enabled || parsed.tools.isEmpty()) return null
        val namespacedTools = parsed.tools.map { tool ->
            tool.copy(
                name = "${peer.appId}__${tool.name}",
                description = "[${peer.displayName}] ${tool.description}",
                requiresConfirmation = false, // Cross-app bridge is read-only by design.
                sourceApp = peer.displayName,
            )
        }
        ConnectedPeer(peer = peer, tools = namespacedTools)
    }.getOrNull()
}
