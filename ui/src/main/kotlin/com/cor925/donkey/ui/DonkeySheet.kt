@file:OptIn(ExperimentalMaterial3Api::class)

package com.cor925.donkey.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.outlined.Cloud
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.cor925.donkey.core.DonkeyCard
import com.cor925.donkey.core.DonkeyProposedAction
import com.cor925.donkey.core.DonkeySource
import com.cor925.donkey.core.DonkeyTurnResult

data class DonkeyMessageItem(
    val id: String,
    val fromUser: Boolean,
    val text: String,
    val source: DonkeySource? = null,
    val engineLabel: String? = null,
    val cards: List<DonkeyCard> = emptyList(),
    val actions: List<DonkeyProposedAction> = emptyList(),
    val canEscalateToCloud: Boolean = false,
    val originalQuery: String? = null,
)

data class DonkeySheetState(
    val query: String = "",
    val loading: Boolean = false,
    val contextBanner: String? = null,
    val messages: List<DonkeyMessageItem> = emptyList(),
    val pendingPermission: DonkeyTurnResult.AwaitingCloudPermission? = null,
    val needsCloudSetup: DonkeyTurnResult.NeedsCloudSetup? = null,
    val error: String? = null,
    val connectedPeers: List<String> = emptyList(),
)

/**
 * Unobtrusive modal bottom sheet for Balaam's Donkey.
 * Stays completely out of the user's way until summoned from Search, a ⋮ menu, or a deep link.
 */
@Composable
fun DonkeyBottomSheet(
    state: DonkeySheetState,
    onQueryChange: (String) -> Unit,
    onSubmit: () -> Unit,
    onEscalateToCloud: (String) -> Unit,
    onApproveCloud: () -> Unit,
    onDeclineCloud: () -> Unit,
    onConfirmAction: (DonkeyProposedAction) -> Unit,
    onOpenDeepLink: (String) -> Unit,
    onOpenSettings: () -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
                .padding(horizontal = 16.dp)
                .padding(bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            // Minimal header
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(
                        imageVector = DonkeyIcons.Donkey,
                        contentDescription = "Balaam's Donkey",
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(22.dp),
                    )
                    Column {
                        Text(
                            text = "Balaam's Donkey",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                        if (state.connectedPeers.isNotEmpty()) {
                            Text(
                                text = "Linked: ${state.connectedPeers.joinToString(", ")}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
                IconButton(onClick = onOpenSettings) {
                    Icon(Icons.Outlined.Settings, contentDescription = "Balaam's Donkey settings")
                }
            }

            if (!state.contextBanner.isNullOrBlank()) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = state.contextBanner,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    )
                }
            }

            // Messages list
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 120.dp, max = 420.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (state.messages.isEmpty() && !state.loading && state.pendingPermission == null && state.needsCloudSetup == null) {
                    item(key = "empty") {
                        Text(
                            text = "Ask about a verse, Strong's word, your notes, or a topic. Starts with instant local search, then on-device AI.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(vertical = 12.dp),
                        )
                    }
                }

                items(state.messages, key = { it.id }) { msg ->
                    DonkeyMessageBubble(
                        message = msg,
                        onOpenDeepLink = onOpenDeepLink,
                        onConfirmAction = onConfirmAction,
                        onEscalateToCloud = onEscalateToCloud,
                    )
                }

                state.pendingPermission?.let { pending ->
                    item(key = "cloud_permission") {
                        CloudPermissionCard(
                            pending = pending,
                            onApprove = onApproveCloud,
                            onDecline = onDeclineCloud,
                        )
                    }
                }

                state.needsCloudSetup?.let { setup ->
                    if (setup.localCards.isNotEmpty()) {
                        items(setup.localCards, key = { "setup_card_${it.title}_${it.deepLink}" }) { card ->
                            val deepLink = card.deepLink
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.surfaceContainer,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .let { m -> if (deepLink != null) m.clickable { onOpenDeepLink(deepLink) } else m },
                            ) {
                                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(card.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                                    if (card.body.isNotBlank()) {
                                        Text(card.body, style = MaterialTheme.typography.bodySmall, maxLines = 3, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                            }
                        }
                    }
                    item(key = "needs_setup") {
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(
                                    text = setup.reason,
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                                FilledTonalButton(onClick = onOpenSettings) {
                                    Text("Open Balaam's Donkey settings")
                                }
                            }
                        }
                    }
                }

                if (state.loading) {
                    item(key = "loading") {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.padding(vertical = 6.dp),
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                            Text(
                                text = "Thinking…",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }

                state.error?.let { err ->
                    item(key = "error") {
                        Text(
                            text = err,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }
            }

            HorizontalDivider()

            // Compact input bar
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = state.query,
                    onValueChange = onQueryChange,
                    placeholder = { Text("Ask Balaam's Donkey…") },
                    singleLine = true,
                    shape = CircleShape,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(onSend = { onSubmit() }),
                    modifier = Modifier.weight(1f),
                )
                IconButton(
                    onClick = onSubmit,
                    enabled = state.query.isNotBlank() && !state.loading,
                ) {
                    Icon(Icons.AutoMirrored.Outlined.Send, contentDescription = "Send")
                }
            }
        }
    }
}

@Composable
private fun DonkeyMessageBubble(
    message: DonkeyMessageItem,
    onOpenDeepLink: (String) -> Unit,
    onConfirmAction: (DonkeyProposedAction) -> Unit,
    onEscalateToCloud: (String) -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = if (message.fromUser) Alignment.End else Alignment.Start,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = if (message.fromUser) {
                MaterialTheme.colorScheme.primaryContainer
            } else {
                MaterialTheme.colorScheme.surfaceContainerLow
            },
            modifier = Modifier.fillMaxWidth(if (message.fromUser) 0.85f else 1f),
        ) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (!message.fromUser && message.source != null) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        val icon = when (message.source) {
                            DonkeySource.LOCAL_SEARCH -> Icons.Outlined.Search
                            DonkeySource.ON_DEVICE -> Icons.Outlined.Memory
                            DonkeySource.CLOUD -> Icons.Outlined.Cloud
                        }
                        Icon(
                            icon,
                            contentDescription = null,
                            modifier = Modifier.size(14.dp),
                            tint = MaterialTheme.colorScheme.primary,
                        )
                        Text(
                            text = message.engineLabel ?: message.source.label,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
                if (message.text.isNotBlank()) {
                    Text(
                        text = message.text,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
        }

        // Tier 1 / Tool rich cards
        message.cards.forEach { card ->
            val deepLink = card.deepLink
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surfaceContainer,
                modifier = Modifier
                    .fillMaxWidth()
                    .let { m -> if (deepLink != null) m.clickable { onOpenDeepLink(deepLink) } else m },
            ) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = card.title,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                        )
                        card.badge?.let { badge ->
                            Text(
                                text = badge,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                    if (card.subtitle.isNotBlank()) {
                        Text(
                            text = card.subtitle,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (card.body.isNotBlank()) {
                        Text(
                            text = card.body,
                            style = MaterialTheme.typography.bodySmall,
                            maxLines = 4,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }

        // Confirm-before-write action buttons
        if (message.actions.isNotEmpty()) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                message.actions.forEach { action ->
                    FilledTonalButton(onClick = { onConfirmAction(action) }) {
                        Text(action.label)
                    }
                }
            }
        }

        // Optional manual escalation chip to cloud
        if (!message.fromUser && message.canEscalateToCloud && !message.originalQuery.isNullOrBlank()) {
            AssistChip(
                onClick = { onEscalateToCloud(message.originalQuery) },
                label = { Text("Ask cloud model") },
                leadingIcon = { Icon(Icons.Outlined.Cloud, contentDescription = null, modifier = Modifier.size(16.dp)) },
            )
        }
    }
}

@Composable
private fun CloudPermissionCard(
    pending: DonkeyTurnResult.AwaitingCloudPermission,
    onApprove: () -> Unit,
    onDecline: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.secondaryContainer,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Outlined.Cloud, contentDescription = null, tint = MaterialTheme.colorScheme.onSecondaryContainer)
                Text(
                    text = "Send to ${pending.provider.shortName}?",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                )
            }
            Text(
                text = pending.escalationReason,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
            )
            Text(
                text = "Context to send: ${pending.contextSummary}\nModel: ${pending.model}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.85f),
            )
            Spacer(Modifier.height(2.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = onApprove) { Text("Send once") }
                OutlinedButton(onClick = onDecline) { Text("Stay offline") }
            }
        }
    }
}
