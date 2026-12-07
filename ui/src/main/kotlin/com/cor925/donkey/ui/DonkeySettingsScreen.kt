@file:OptIn(ExperimentalMaterial3Api::class)

package com.cor925.donkey.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.cor925.donkey.core.CloudProviderId
import com.cor925.donkey.core.DonkeyContextScope
import com.cor925.donkey.core.DonkeySettings
import com.cor925.donkey.core.OnDeviceModelInfo
import com.cor925.donkey.core.OnDeviceStatus

/**
 * Reusable Settings screen for Balaam's Donkey across Word, Salt, Coins, and Gauntlet.
 */
@Composable
fun DonkeySettingsScreen(
    settings: DonkeySettings,
    onDeviceStatus: OnDeviceStatus,
    onDeviceMessage: String? = null,
    contextScopes: List<DonkeyContextScope>,
    connectedPeers: List<String>,
    connectionTestMessage: String?,
    onBack: () -> Unit,
    onToggleEnabled: (Boolean) -> Unit,
    onToggleOnDevice: (Boolean) -> Unit,
    onDownloadModel: (OnDeviceModelInfo, String?) -> Unit,
    onImportModelFile: (() -> Unit)?,
    onDeleteModel: () -> Unit,
    onCancelDownload: () -> Unit,
    onToggleCloud: (Boolean) -> Unit,
    onSelectProvider: (CloudProviderId) -> Unit,
    onApiKeyChange: (CloudProviderId, String) -> Unit,
    onModelChange: (CloudProviderId, String) -> Unit,
    onCustomBaseUrlChange: (String) -> Unit,
    onTestCloud: () -> Unit,
    onToggleTurbo: (Boolean) -> Unit,
    onToggleScope: (String, Boolean) -> Unit,
    onToggleBridgeSharing: (Boolean) -> Unit,
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(DonkeyIcons.Donkey, contentDescription = null, modifier = Modifier.size(22.dp))
                        Text("Balaam's Donkey")
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Back")
                    }
                },
            )
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 12.dp)
                .navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // 1. Master switch
            SettingsCard {
                ToggleRow(
                    title = "Enable Balaam's Donkey",
                    subtitle = "Starts with built-in search & parse, then on-device AI. Turn off to hide all assistant icons.",
                    checked = settings.enabled,
                    onCheckedChange = onToggleEnabled,
                )
            }

            if (settings.enabled) {
                // 2. On-device AI (Play: AICore / MediaPipe; FOSS: Gemma optional download)
                SectionTitle("On-device AI (Offline)")
                SettingsCard {
                    ToggleRow(
                        title = "Use on-device AI",
                        subtitle = "Runs privately on your phone after local search/parse.",
                        checked = settings.onDeviceEnabled,
                        onCheckedChange = onToggleOnDevice,
                    )
                    if (settings.onDeviceEnabled) {
                        HorizontalDivider()
                        OnDeviceStatusBlock(
                            status = onDeviceStatus,
                            message = onDeviceMessage,
                            onDownload = onDownloadModel,
                            onImport = onImportModelFile,
                            onDelete = onDeleteModel,
                            onCancel = onCancelDownload,
                        )
                    }
                }

                // 3. Cloud fallback (manually enabled, explicit permission unless Turbo)
                SectionTitle("Cloud fallback (Optional BYOK)")
                SettingsCard {
                    ToggleRow(
                        title = "Allow cloud fallback",
                        subtitle = "Off by default. Requires your own API key. Keys stay on this device and are never synced.",
                        checked = settings.cloudEnabled,
                        onCheckedChange = onToggleCloud,
                    )
                    if (settings.cloudEnabled) {
                        HorizontalDivider()
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            Row(
                                modifier = Modifier.horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                CloudProviderId.entries.forEach { provider ->
                                    FilterChip(
                                        selected = settings.cloudProvider == provider,
                                        onClick = { onSelectProvider(provider) },
                                        label = { Text(provider.shortName) },
                                    )
                                }
                            }

                            val activeProvider = settings.cloudProvider
                            var apiKeyText by remember(activeProvider, settings.apiKeyFor(activeProvider)) {
                                mutableStateOf(settings.apiKeyFor(activeProvider))
                            }
                            OutlinedTextField(
                                value = apiKeyText,
                                onValueChange = {
                                    apiKeyText = it
                                    onApiKeyChange(activeProvider, it)
                                },
                                label = { Text("${activeProvider.label} API key") },
                                placeholder = { Text(activeProvider.keyHint) },
                                visualTransformation = PasswordVisualTransformation(),
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )

                            var modelText by remember(activeProvider, settings.cloudModels[activeProvider]) {
                                mutableStateOf(settings.cloudModels[activeProvider].orEmpty())
                            }
                            OutlinedTextField(
                                value = modelText,
                                onValueChange = {
                                    modelText = it
                                    onModelChange(activeProvider, it)
                                },
                                label = { Text("Model (optional)") },
                                placeholder = { Text(activeProvider.defaultModel) },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )

                            if (activeProvider == CloudProviderId.CUSTOM) {
                                var baseUrlText by remember(settings.customBaseUrl) { mutableStateOf(settings.customBaseUrl) }
                                OutlinedTextField(
                                    value = baseUrlText,
                                    onValueChange = {
                                        baseUrlText = it
                                        onCustomBaseUrlChange(it)
                                    },
                                    label = { Text("OpenAI-compatible base URL") },
                                    placeholder = { Text(CloudProviderId.CUSTOM.defaultBaseUrl) },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }

                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                FilledTonalButton(
                                    onClick = onTestCloud,
                                    enabled = settings.isCloudReady,
                                ) {
                                    Text("Test connection")
                                }
                                if (!connectionTestMessage.isNullOrBlank()) {
                                    Text(
                                        text = connectionTestMessage,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                        HorizontalDivider()
                        ToggleRow(
                            title = "Turbo mode",
                            subtitle = "Automatically hand off to your cloud model without asking first. Leave off to approve every cloud transfer.",
                            checked = settings.turboMode,
                            onCheckedChange = onToggleTurbo,
                        )
                    }
                }

                // 4. Context & Privacy Scopes
                if (contextScopes.isNotEmpty()) {
                    SectionTitle("Context & privacy")
                    SettingsCard {
                        val active = settings.resolvedScopes(contextScopes)
                        contextScopes.forEachIndexed { index, scope ->
                            if (index > 0) HorizontalDivider()
                            ToggleRow(
                                title = scope.label,
                                subtitle = scope.description,
                                checked = scope.id in active,
                                onCheckedChange = { onToggleScope(scope.id, it) },
                            )
                        }
                    }
                }

                // 5. Cross-app Cor925 Bridge
                SectionTitle("Cross-app bridge (Cor925)")
                SettingsCard {
                    ToggleRow(
                        title = "Share summaries with other Cor925 apps",
                        subtitle = "Allows Balaam's Donkey in Salt, Coins, or Gauntlet to correlate read-only summaries from this app on-device.",
                        checked = settings.bridgeSharingEnabled,
                        onCheckedChange = onToggleBridgeSharing,
                    )
                    if (connectedPeers.isNotEmpty()) {
                        HorizontalDivider()
                        Text(
                            text = "Connected sibling apps: ${connectedPeers.joinToString(", ")}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(16.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun OnDeviceStatusBlock(
    status: OnDeviceStatus,
    message: String?,
    onDownload: (OnDeviceModelInfo, String?) -> Unit,
    onImport: (() -> Unit)?,
    onDelete: () -> Unit,
    onCancel: () -> Unit,
) {
    val uriHandler = LocalUriHandler.current
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        when (status) {
            is OnDeviceStatus.Available -> {
                Text(
                    text = "${status.engineLabel} · ${status.modelName}",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                val sizeLabel = status.sizeBytes?.let { " (${formatBytes(it)})" }.orEmpty()
                Text(
                    text = "Ready offline$sizeLabel",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                )
                if (status.canDelete) {
                    OutlinedButton(onClick = onDelete) { Text("Remove downloaded model") }
                }
            }
            is OnDeviceStatus.NotDownloaded -> {
                if (status.detail.isNotBlank()) {
                    Text(
                        text = status.detail,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                val offers = listOf(status.recommendedModel) + status.alternativeModels
                offers.forEachIndexed { idx, offer ->
                    if (idx > 0) HorizontalDivider()
                    var hfToken by remember(offer.id) { mutableStateOf("") }
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = "${offer.displayName} · ${formatBytes(offer.sizeBytes)}",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = offer.description,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (offer.needsToken) {
                            OutlinedTextField(
                                value = hfToken,
                                onValueChange = { hfToken = it },
                                label = { Text("Hugging Face access token") },
                                placeholder = { Text("hf_…") },
                                visualTransformation = PasswordVisualTransformation(),
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = { onDownload(offer, hfToken.takeIf { it.isNotBlank() }) },
                                enabled = !offer.needsToken || hfToken.isNotBlank(),
                            ) {
                                Text("Download")
                            }
                            offer.modelPageUrl?.let { pageUrl ->
                                OutlinedButton(onClick = { runCatching { uriHandler.openUri(pageUrl) } }) {
                                    Text("Model page")
                                }
                            }
                        }
                    }
                }
                if (onImport != null) {
                    HorizontalDivider()
                    OutlinedButton(onClick = onImport) { Text("Import a model file") }
                }
            }
            is OnDeviceStatus.Downloading -> {
                Text(
                    text = if (status.downloadedBytes == 0L) "Connecting to download ${status.modelName}…"
                    else "Downloading ${status.modelName}…",
                    style = MaterialTheme.typography.titleSmall,
                )
                if (status.downloadedBytes == 0L) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                } else {
                    LinearProgressIndicator(
                        progress = { status.progress.coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                Text(
                    text = "${formatBytes(status.downloadedBytes)} / ${formatBytes(status.totalBytes)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedButton(onClick = onCancel) { Text("Cancel") }
            }
            is OnDeviceStatus.Unsupported -> {
                Text(
                    text = "Unavailable on this device",
                    style = MaterialTheme.typography.titleSmall,
                )
                Text(
                    text = status.reason,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (!message.isNullOrBlank()) {
            Text(
                text = message,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier.padding(start = 4.dp),
    )
}

@Composable
private fun SettingsCard(content: @Composable () -> Unit) {
    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column { content() }
    }
}

@Composable
private fun ToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

private fun formatBytes(bytes: Long): String {
    if (bytes <= 0L) return "0 B"
    val mb = bytes / (1024.0 * 1024.0)
    return if (mb >= 1024.0) "%.2f GB".format(mb / 1024.0) else "%.0f MB".format(mb)
}
