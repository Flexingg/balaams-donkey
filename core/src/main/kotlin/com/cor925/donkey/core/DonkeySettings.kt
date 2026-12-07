package com.cor925.donkey.core

import android.content.Context
import android.content.SharedPreferences
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import javax.inject.Inject
import javax.inject.Singleton

private val Context.donkeyDataStore: DataStore<Preferences> by preferencesDataStore(name = "balaams_donkey_settings")

/**
 * User configuration for Balaam's Donkey.
 *
 * Cloud fallback is OFF by default and requires manual activation + an API key.
 * Turbo mode is OFF by default so every handoff to a cloud provider asks for explicit permission first.
 */
data class DonkeySettings(
    /** Master switch. When false, all Balaam's Donkey entry points are hidden. */
    val enabled: Boolean = true,
    /** Allow Tier 2 on-device AI (AICore/MediaPipe on Play, Gemma on FOSS). */
    val onDeviceEnabled: Boolean = true,
    /** Must be manually enabled in Settings before any data can leave the device. */
    val cloudEnabled: Boolean = false,
    val cloudProvider: CloudProviderId = CloudProviderId.ANTHROPIC,
    val cloudApiKeys: Map<CloudProviderId, String> = emptyMap(),
    val cloudModels: Map<CloudProviderId, String> = emptyMap(),
    val customBaseUrl: String = CloudProviderId.CUSTOM.defaultBaseUrl,
    /**
     * When false (default), Balaam's Donkey always asks explicit permission before passing a query to a cloud model.
     * When true ("Turbo"), escalation to the configured cloud provider happens seamlessly without asking.
     */
    val turboMode: Boolean = false,
    /** Allow sibling Cor925 apps (Word, Salt, Coins, Gauntlet) to query read-only summaries from this app. */
    val bridgeSharingEnabled: Boolean = false,
    /** Enabled context scopes (null = use app defaults). */
    val enabledScopes: Set<String>? = null,
) {
    fun apiKeyFor(provider: CloudProviderId): String = cloudApiKeys[provider].orEmpty().trim()
    fun modelFor(provider: CloudProviderId): String =
        cloudModels[provider]?.trim()?.takeIf { it.isNotEmpty() } ?: provider.defaultModel

    fun baseUrlFor(provider: CloudProviderId): String =
        if (provider == CloudProviderId.CUSTOM) customBaseUrl.trim().ifEmpty { provider.defaultBaseUrl }
        else provider.defaultBaseUrl

    val isCloudReady: Boolean
        get() = cloudEnabled && (apiKeyFor(cloudProvider).isNotEmpty() || cloudProvider == CloudProviderId.CUSTOM)

    fun activeCloudConfig(): CloudRequestConfig? {
        if (!isCloudReady) return null
        return CloudRequestConfig(
            provider = cloudProvider,
            apiKey = apiKeyFor(cloudProvider),
            model = modelFor(cloudProvider),
            baseUrl = baseUrlFor(cloudProvider),
        )
    }

    fun resolvedScopes(available: List<DonkeyContextScope>): Set<String> =
        enabledScopes ?: available.filter { it.defaultEnabled }.mapTo(linkedSetOf()) { it.id }
}

@Singleton
class DonkeySettingsRepository @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    private val store: DataStore<Preferences> get() = context.donkeyDataStore

    // Local-only key store (never included in JSON backups or Firestore cloud sync).
    private val secretPrefs: SharedPreferences by lazy {
        context.getSharedPreferences("balaams_donkey_secrets", Context.MODE_PRIVATE)
    }

    private val apiKeysFlow = MutableStateFlow(readAllKeys())

    val settings: Flow<DonkeySettings> = combine(store.data, apiKeysFlow) { p, keys ->
        val models = buildMap {
            CloudProviderId.entries.forEach { provider ->
                p[modelKey(provider)]?.takeIf { it.isNotBlank() }?.let { put(provider, it) }
            }
        }
        DonkeySettings(
            enabled = p[ENABLED] ?: true,
            onDeviceEnabled = p[ON_DEVICE_ENABLED] ?: true,
            cloudEnabled = p[CLOUD_ENABLED] ?: false,
            cloudProvider = CloudProviderId.fromName(p[CLOUD_PROVIDER]),
            cloudApiKeys = keys,
            cloudModels = models,
            customBaseUrl = p[CUSTOM_BASE_URL] ?: CloudProviderId.CUSTOM.defaultBaseUrl,
            turboMode = p[TURBO_MODE] ?: false,
            bridgeSharingEnabled = p[BRIDGE_SHARING] ?: false,
            enabledScopes = p[ENABLED_SCOPES],
        )
    }

    suspend fun setEnabled(value: Boolean) {
        store.edit { it[ENABLED] = value }
    }

    suspend fun setOnDeviceEnabled(value: Boolean) {
        store.edit { it[ON_DEVICE_ENABLED] = value }
    }

    suspend fun setCloudEnabled(value: Boolean) {
        store.edit { it[CLOUD_ENABLED] = value }
    }

    suspend fun setCloudProvider(provider: CloudProviderId) {
        store.edit { it[CLOUD_PROVIDER] = provider.name }
    }

    fun setApiKey(provider: CloudProviderId, key: String) {
        val cleaned = key.trim()
        secretPrefs.edit().apply {
            if (cleaned.isEmpty()) remove(provider.name) else putString(provider.name, cleaned)
        }.apply()
        apiKeysFlow.value = readAllKeys()
    }

    suspend fun setCloudModel(provider: CloudProviderId, model: String) {
        store.edit {
            val cleaned = model.trim()
            if (cleaned.isEmpty()) it.remove(modelKey(provider)) else it[modelKey(provider)] = cleaned
        }
    }

    suspend fun setCustomBaseUrl(url: String) {
        store.edit { it[CUSTOM_BASE_URL] = url.trim() }
    }

    suspend fun setTurboMode(value: Boolean) {
        store.edit { it[TURBO_MODE] = value }
    }

    suspend fun setBridgeSharingEnabled(value: Boolean) {
        store.edit { it[BRIDGE_SHARING] = value }
    }

    suspend fun setScopeEnabled(scopeId: String, enabled: Boolean, allScopes: List<DonkeyContextScope>) {
        store.edit { prefs ->
            val current = (prefs[ENABLED_SCOPES] ?: allScopes.filter { it.defaultEnabled }.map { it.id }.toSet()).toMutableSet()
            if (enabled) current.add(scopeId) else current.remove(scopeId)
            prefs[ENABLED_SCOPES] = current
        }
    }

    private fun readAllKeys(): Map<CloudProviderId, String> = buildMap {
        CloudProviderId.entries.forEach { provider ->
            secretPrefs.getString(provider.name, null)?.takeIf { it.isNotBlank() }?.let { put(provider, it) }
        }
    }

    private fun modelKey(provider: CloudProviderId) = stringPreferencesKey("cloud_model_${provider.name.lowercase()}")

    private companion object {
        val ENABLED = booleanPreferencesKey("donkey_enabled")
        val ON_DEVICE_ENABLED = booleanPreferencesKey("donkey_on_device_enabled")
        val CLOUD_ENABLED = booleanPreferencesKey("donkey_cloud_enabled")
        val CLOUD_PROVIDER = stringPreferencesKey("donkey_cloud_provider")
        val CUSTOM_BASE_URL = stringPreferencesKey("donkey_custom_base_url")
        val TURBO_MODE = booleanPreferencesKey("donkey_turbo_mode")
        val BRIDGE_SHARING = booleanPreferencesKey("donkey_bridge_sharing")
        val ENABLED_SCOPES = stringSetPreferencesKey("donkey_enabled_scopes")
    }
}
