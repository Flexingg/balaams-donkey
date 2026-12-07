package com.cor925.donkey.bridge

import com.cor925.donkey.core.DonkeyToolSpec
import kotlinx.serialization.Serializable

/**
 * On-device ContentProvider protocol shared across the Cor925 app suite (Word, Salt, Coins/Centsible, Gauntlet).
 *
 * Each app registers a ContentProvider with authority `<applicationId>.donkey` protected by a shared signature
 * permission (`com.cor925.permission.DONKEY_BRIDGE`) AND gated by the user's explicit "Share with Cor925 apps"
 * toggle inside Settings -> Balaam's Donkey.
 */
object DonkeyBridgeContract {
    const val PERMISSION = "com.cor925.permission.DONKEY_BRIDGE"

    const val METHOD_CAPABILITIES = "donkey_capabilities"
    const val METHOD_QUERY = "donkey_query"

    const val EXTRA_TOOL_NAME = "tool_name"
    const val EXTRA_ARGS_JSON = "args_json"
    const val EXTRA_RESULT_JSON = "result_json"
    const val EXTRA_ERROR = "error"

    /** Known Cor925 suite apps and their Donkey Bridge authorities. */
    val KNOWN_PEERS: List<DonkeyPeerApp> = listOf(
        DonkeyPeerApp(appId = "word", displayName = "Word", authority = "com.cor925.word.donkey"),
        DonkeyPeerApp(appId = "salt", displayName = "Salt", authority = "com.cor925.salt.donkey"),
        DonkeyPeerApp(appId = "salt_foss", displayName = "Salt", authority = "com.bytelog.app.donkey"),
        DonkeyPeerApp(appId = "centsible", displayName = "Coins (Centsible)", authority = "com.cor925.centsible.donkey"),
        DonkeyPeerApp(appId = "gauntlet", displayName = "Gauntlet", authority = "com.cor925.gauntlet.donkey"),
    )
}

@Serializable
data class DonkeyPeerApp(
    val appId: String,
    val displayName: String,
    val authority: String,
)

@Serializable
data class BridgeCapabilitiesResponse(
    val appId: String,
    val displayName: String,
    val enabled: Boolean,
    val tools: List<DonkeyToolSpec> = emptyList(),
)
