package com.example.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.BatteryAlert
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.ConnectionStatus
import com.example.data.DeliveryState
import com.example.data.PipelineInfo
import com.example.data.PipelineState
import com.example.data.TelemetryLogEntry
import com.example.ui.theme.MonoBadgeStyle
import com.example.ui.theme.MonoCodeStyle
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun TelemetryStatusHeader(
    status: ConnectionStatus,
    isServiceRunning: Boolean,
    pipelineInfo: PipelineInfo,
    bufferedCount: Int,
    onToggleService: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colorScheme = MaterialTheme.colorScheme
    val accentColor by animateColorAsState(
        targetValue = when (status) {
            is ConnectionStatus.Connected -> colorScheme.primary
            is ConnectionStatus.Connecting, is ConnectionStatus.Reconnecting -> colorScheme.tertiary
            is ConnectionStatus.Disconnected -> colorScheme.error
        },
        animationSpec = tween(260),
        label = "statusAccent"
    )

    val infiniteTransition = rememberInfiniteTransition(label = "beaconPulse")
    val pulseAlpha by infiniteTransition.animateFloat(
        initialValue = 0.25f,
        targetValue = 0.9f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1200, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "pulseAlpha"
    )

    val statusTitle = when (status) {
        is ConnectionStatus.Connected -> stringResource(R.string.status_connected)
        is ConnectionStatus.Connecting -> stringResource(R.string.status_connecting)
        is ConnectionStatus.Reconnecting -> stringResource(R.string.status_reconnecting)
        is ConnectionStatus.Disconnected -> stringResource(R.string.status_disconnected)
    }

    val statusDetail = when (status) {
        is ConnectionStatus.Connected -> stringResource(R.string.status_service_running)
        is ConnectionStatus.Connecting -> "Opening WebSocket handshake..."
        is ConnectionStatus.Reconnecting -> buildString {
            append(
                stringResource(
                    R.string.status_retry_detail,
                    status.attempt,
                    status.nextRetrySeconds
                )
            )
            if (!status.lastError.isNullOrBlank()) {
                append(" · ")
                append(status.lastError)
            }
        }

        is ConnectionStatus.Disconnected -> status.reason ?: stringResource(R.string.status_service_stopped)
    }

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = colorScheme.surface,
        border = BorderStroke(1.dp, accentColor.copy(alpha = 0.35f))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .drawBehind {
                    drawRect(
                        brush = Brush.radialGradient(
                            colors = listOf(
                                accentColor.copy(alpha = 0.16f),
                                Color.Transparent
                            ),
                            center = Offset(size.width * 0.12f, size.height * 0.2f),
                            radius = size.maxDimension * 0.85f
                        )
                    )
                }
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Box(
                        modifier = Modifier.size(28.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        if (status !is ConnectionStatus.Disconnected) {
                            Box(
                                modifier = Modifier
                                    .size(26.dp)
                                    .clip(CircleShape)
                                    .background(accentColor.copy(alpha = pulseAlpha * 0.32f))
                            )
                        }
                        Box(
                            modifier = Modifier
                                .size(11.dp)
                                .clip(CircleShape)
                                .background(accentColor)
                        )
                    }

                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = statusTitle,
                            style = MaterialTheme.typography.headlineSmall,
                            color = colorScheme.onSurface
                        )
                        Text(
                            text = statusDetail,
                            style = MaterialTheme.typography.labelMedium,
                            color = colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                Spacer(modifier = Modifier.width(8.dp))

                StatusPill(
                    text = stringResource(R.string.status_heartbeat_badge),
                    containerColor = colorScheme.surfaceVariant,
                    contentColor = if (status is ConnectionStatus.Connected) {
                        colorScheme.primary
                    } else {
                        colorScheme.onSurfaceVariant
                    }
                )
            }

            val (pipelineLabel, pipelineBg, pipelineFg) = when (pipelineInfo.state) {
                PipelineState.ACTIVE -> Triple(
                    if (!pipelineInfo.windowsHost.isNullOrBlank()) {
                        stringResource(R.string.pipeline_active_host, pipelineInfo.windowsHost)
                    } else {
                        stringResource(R.string.pipeline_active_generic)
                    },
                    colorScheme.primaryContainer,
                    colorScheme.onPrimaryContainer
                )

                PipelineState.WAITING_FOR_WINDOWS -> Triple(
                    stringResource(R.string.pipeline_waiting),
                    colorScheme.secondaryContainer,
                    colorScheme.onSecondaryContainer
                )

                PipelineState.IDLE -> Triple(
                    stringResource(R.string.pipeline_idle),
                    colorScheme.surfaceVariant,
                    colorScheme.onSurfaceVariant
                )
            }

            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("windows_pipeline_banner"),
                shape = MaterialTheme.shapes.small,
                color = pipelineBg.copy(alpha = 0.72f)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Filled.Hub,
                        contentDescription = null,
                        tint = pipelineFg,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = pipelineLabel,
                        style = MaterialTheme.typography.labelMedium,
                        color = pipelineFg,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Button(
                    onClick = onToggleService,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 50.dp)
                        .testTag("service_toggle_button"),
                    shape = MaterialTheme.shapes.medium,
                    colors = if (isServiceRunning) {
                        ButtonDefaults.buttonColors(
                            containerColor = colorScheme.errorContainer,
                            contentColor = colorScheme.onErrorContainer
                        )
                    } else {
                        ButtonDefaults.buttonColors(
                            containerColor = colorScheme.primary,
                            contentColor = colorScheme.onPrimary
                        )
                    }
                ) {
                    Icon(
                        imageVector = if (isServiceRunning) Icons.Filled.Stop else Icons.Filled.PlayArrow,
                        contentDescription = null,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = stringResource(
                            if (isServiceRunning) R.string.action_stop_service else R.string.action_start_service
                        ),
                        style = MaterialTheme.typography.labelLarge
                    )
                }

                if (bufferedCount > 0) {
                    StatusPill(
                        text = stringResource(R.string.status_buffered_count, bufferedCount),
                        containerColor = colorScheme.tertiaryContainer,
                        contentColor = colorScheme.onTertiaryContainer
                    )
                }
            }
        }
    }
}

@Composable
fun EndpointConfigCard(
    serverUrl: String,
    authToken: String,
    isUrlValid: Boolean,
    showReconnectButton: Boolean,
    onServerUrlChanged: (String) -> Unit,
    onAuthTokenChanged: (String) -> Unit,
    onReconnectClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    var tokenVisible by rememberSaveable { mutableStateOf(false) }
    val colorScheme = MaterialTheme.colorScheme

    ConsoleSectionCard(
        title = stringResource(R.string.section_endpoint_title),
        icon = Icons.Filled.Hub,
        modifier = modifier
    ) {
        OutlinedTextField(
            value = serverUrl,
            onValueChange = onServerUrlChanged,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("ws_url_input"),
            label = { Text(stringResource(R.string.label_ws_url)) },
            placeholder = {
                Text(
                    text = stringResource(R.string.placeholder_ws_url),
                    style = MonoCodeStyle
                )
            },
            textStyle = MonoCodeStyle.copy(color = colorScheme.onSurface),
            singleLine = true,
            isError = !isUrlValid,
            supportingText = if (!isUrlValid) {
                {
                    Text(
                        text = stringResource(R.string.error_invalid_ws_url),
                        color = colorScheme.error
                    )
                }
            } else {
                null
            },
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Uri,
                imeAction = ImeAction.Next
            ),
            colors = telemetryTextFieldColors()
        )

        OutlinedTextField(
            value = authToken,
            onValueChange = onAuthTokenChanged,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("auth_token_input"),
            label = { Text(stringResource(R.string.label_auth_token)) },
            placeholder = {
                Text(
                    text = stringResource(R.string.placeholder_auth_token),
                    style = MonoCodeStyle
                )
            },
            leadingIcon = {
                Icon(
                    imageVector = Icons.Filled.Key,
                    contentDescription = null,
                    tint = colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp)
                )
            },
            trailingIcon = {
                IconButton(
                    onClick = { tokenVisible = !tokenVisible },
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("toggle_token_visibility_button")
                ) {
                    Icon(
                        imageVector = if (tokenVisible) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                        contentDescription = stringResource(R.string.cd_toggle_token_visibility),
                        tint = colorScheme.onSurfaceVariant
                    )
                }
            },
            visualTransformation = if (tokenVisible) {
                VisualTransformation.None
            } else {
                PasswordVisualTransformation()
            },
            textStyle = MonoCodeStyle.copy(color = colorScheme.onSurface),
            singleLine = true,
            supportingText = {
                Text(
                    text = stringResource(R.string.helper_auth_header),
                    style = MaterialTheme.typography.labelSmall,
                    color = colorScheme.onSurfaceVariant
                )
            },
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Password,
                imeAction = ImeAction.Done
            ),
            colors = telemetryTextFieldColors()
        )

        AnimatedVisibility(visible = showReconnectButton) {
            FilledTonalButton(
                onClick = onReconnectClick,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag("reconnect_apply_button"),
                colors = ButtonDefaults.filledTonalButtonColors(
                    containerColor = colorScheme.secondaryContainer,
                    contentColor = colorScheme.onSecondaryContainer
                )
            ) {
                Icon(
                    imageVector = Icons.Filled.Refresh,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(stringResource(R.string.action_reconnect_apply))
            }
        }
    }
}

@Composable
fun SystemReadinessCard(
    showNotificationPermissionBanner: Boolean,
    onRequestNotificationPermission: () -> Unit,
    onOpenNotificationSettings: () -> Unit,
    onOpenBatterySettings: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colorScheme = MaterialTheme.colorScheme

    ConsoleSectionCard(
        title = stringResource(R.string.section_system_title),
        icon = Icons.Filled.Tune,
        trailingBadge = {
            StatusPill(
                text = stringResource(R.string.badge_share_receiver_ready),
                containerColor = colorScheme.secondaryContainer,
                contentColor = colorScheme.onSecondaryContainer
            )
        },
        modifier = modifier
    ) {
        AnimatedVisibility(visible = showNotificationPermissionBanner) {
            Surface(
                shape = MaterialTheme.shapes.small,
                color = colorScheme.tertiaryContainer,
                border = BorderStroke(1.dp, colorScheme.tertiary.copy(alpha = 0.4f))
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = stringResource(R.string.banner_notification_permission_denied),
                        style = MaterialTheme.typography.bodySmall,
                        color = colorScheme.onTertiaryContainer
                    )
                    TextButton(
                        onClick = onRequestNotificationPermission,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("request_notif_permission_button"),
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.action_grant_notification_permission),
                            color = colorScheme.tertiary
                        )
                    }
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            OutlinedButton(
                onClick = onOpenNotificationSettings,
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp)
                    .testTag("notification_settings_button"),
                shape = MaterialTheme.shapes.small,
                border = BorderStroke(1.dp, colorScheme.outline),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp)
            ) {
                Icon(
                    imageVector = Icons.Outlined.Notifications,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                    tint = colorScheme.secondary
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = stringResource(R.string.action_notification_settings),
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    color = colorScheme.onSurface
                )
            }

            OutlinedButton(
                onClick = onOpenBatterySettings,
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp)
                    .testTag("battery_optimization_button"),
                shape = MaterialTheme.shapes.small,
                border = BorderStroke(1.dp, colorScheme.outline),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp)
            ) {
                Icon(
                    imageVector = Icons.Filled.BatteryAlert,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                    tint = colorScheme.tertiary
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = stringResource(R.string.action_battery_optimization),
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    color = colorScheme.onSurface
                )
            }
        }

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
                contentDescription = null,
                modifier = Modifier.size(15.dp),
                tint = colorScheme.onSurfaceVariant
            )
            Text(
                text = stringResource(R.string.hint_hyperos_battery),
                style = MaterialTheme.typography.bodySmall,
                color = colorScheme.onSurfaceVariant
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AlertFilterCard(
    forwardAllAlerts: Boolean,
    autoForwardShared: Boolean,
    allTags: List<String>,
    allowedTags: Set<String>,
    customTagInput: String,
    onForwardAllToggled: (Boolean) -> Unit,
    onAutoForwardSharedToggled: (Boolean) -> Unit,
    onTagToggled: (String) -> Unit,
    onCustomTagInputChanged: (String) -> Unit,
    onAddCustomTag: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colorScheme = MaterialTheme.colorScheme

    ConsoleSectionCard(
        title = stringResource(R.string.section_filter_title),
        icon = Icons.Filled.FilterList,
        modifier = modifier
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = stringResource(R.string.toggle_forward_all_label),
                    style = MaterialTheme.typography.titleSmall,
                    color = colorScheme.onSurface
                )
                Text(
                    text = stringResource(R.string.toggle_forward_all_desc),
                    style = MaterialTheme.typography.bodySmall,
                    color = colorScheme.onSurfaceVariant
                )
            }
            Spacer(modifier = Modifier.width(12.dp))
            Switch(
                checked = forwardAllAlerts,
                onCheckedChange = onForwardAllToggled,
                modifier = Modifier.testTag("forward_all_switch"),
                colors = SwitchDefaults.colors(
                    checkedThumbColor = colorScheme.onPrimary,
                    checkedTrackColor = colorScheme.primary
                )
            )
        }

        AnimatedVisibility(
            visible = !forwardAllAlerts,
            enter = fadeIn() + expandVertically(spring()),
            exit = fadeOut() + shrinkVertically()
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    allTags.forEach { tag ->
                        val selected = tag in allowedTags
                        FilterChip(
                            selected = selected,
                            onClick = { onTagToggled(tag) },
                            modifier = Modifier.testTag("filter_chip_${tag.lowercase()}"),
                            label = {
                                Text(
                                    text = tag,
                                    style = MaterialTheme.typography.labelMedium
                                )
                            },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = colorScheme.primaryContainer,
                                selectedLabelColor = colorScheme.onPrimaryContainer,
                                containerColor = colorScheme.surfaceVariant,
                                labelColor = colorScheme.onSurfaceVariant
                            ),
                            border = FilterChipDefaults.filterChipBorder(
                                enabled = true,
                                selected = selected,
                                borderColor = colorScheme.outlineVariant,
                                selectedBorderColor = colorScheme.primary
                            )
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedTextField(
                        value = customTagInput,
                        onValueChange = onCustomTagInputChanged,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("custom_tag_input"),
                        label = { Text(stringResource(R.string.label_custom_app_tag)) },
                        placeholder = { Text(stringResource(R.string.placeholder_custom_app_tag)) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { onAddCustomTag() }),
                        colors = telemetryTextFieldColors()
                    )
                    FilledTonalButton(
                        onClick = onAddCustomTag,
                        modifier = Modifier
                            .heightIn(min = 52.dp)
                            .testTag("add_custom_tag_button"),
                        colors = ButtonDefaults.filledTonalButtonColors(
                            containerColor = colorScheme.secondaryContainer,
                            contentColor = colorScheme.onSecondaryContainer
                        )
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Add,
                            contentDescription = stringResource(R.string.action_add_tag),
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        }

        HorizontalDivider(color = colorScheme.outlineVariant)

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.weight(1f)
            ) {
                Icon(
                    imageVector = Icons.Filled.Share,
                    contentDescription = null,
                    modifier = Modifier.size(17.dp),
                    tint = colorScheme.secondary
                )
                Text(
                    text = stringResource(R.string.toggle_auto_forward_shared),
                    style = MaterialTheme.typography.bodyMedium,
                    color = colorScheme.onSurface
                )
            }
            Spacer(modifier = Modifier.width(8.dp))
            Switch(
                checked = autoForwardShared,
                onCheckedChange = onAutoForwardSharedToggled,
                modifier = Modifier.testTag("auto_forward_shared_switch"),
                colors = SwitchDefaults.colors(
                    checkedThumbColor = colorScheme.onSecondary,
                    checkedTrackColor = colorScheme.secondary
                )
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun QuickForwardCard(
    allTags: List<String>,
    selectedApp: String,
    sender: String,
    message: String,
    errorText: String?,
    onAppSelected: (String) -> Unit,
    onSenderChanged: (String) -> Unit,
    onMessageChanged: (String) -> Unit,
    onForwardClick: () -> Unit,
    onForwardAndNotifyClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colorScheme = MaterialTheme.colorScheme

    ConsoleSectionCard(
        title = stringResource(R.string.section_dispatch_title),
        icon = Icons.AutoMirrored.Filled.Send,
        modifier = modifier
    ) {
        Text(
            text = stringResource(R.string.dispatch_subtitle),
            style = MaterialTheme.typography.bodySmall,
            color = colorScheme.onSurfaceVariant
        )

        Text(
            text = stringResource(R.string.label_source_app),
            style = MaterialTheme.typography.labelMedium,
            color = colorScheme.onSurfaceVariant
        )

        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            allTags.forEach { tag ->
                val selected = tag == selectedApp
                FilterChip(
                    selected = selected,
                    onClick = { onAppSelected(tag) },
                    modifier = Modifier.testTag("dispatch_app_chip_${tag.lowercase()}"),
                    label = {
                        Text(
                            text = tag,
                            style = MaterialTheme.typography.labelMedium
                        )
                    },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = colorScheme.secondaryContainer,
                        selectedLabelColor = colorScheme.onSecondaryContainer,
                        containerColor = colorScheme.surfaceVariant,
                        labelColor = colorScheme.onSurfaceVariant
                    ),
                    border = FilterChipDefaults.filterChipBorder(
                        enabled = true,
                        selected = selected,
                        borderColor = colorScheme.outlineVariant,
                        selectedBorderColor = colorScheme.secondary
                    )
                )
            }
        }

        OutlinedTextField(
            value = sender,
            onValueChange = onSenderChanged,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("sender_input"),
            label = { Text(stringResource(R.string.label_sender)) },
            placeholder = { Text(stringResource(R.string.placeholder_sender)) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
            colors = telemetryTextFieldColors()
        )

        OutlinedTextField(
            value = message,
            onValueChange = onMessageChanged,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("message_input"),
            label = { Text(stringResource(R.string.label_message_body)) },
            placeholder = { Text(stringResource(R.string.placeholder_message_body)) },
            minLines = 2,
            maxLines = 4,
            isError = errorText != null,
            supportingText = errorText?.let { err ->
                { Text(text = err, color = colorScheme.error) }
            },
            colors = telemetryTextFieldColors()
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Button(
                onClick = onForwardClick,
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp)
                    .testTag("forward_message_button"),
                shape = MaterialTheme.shapes.small,
                colors = ButtonDefaults.buttonColors(
                    containerColor = colorScheme.primary,
                    contentColor = colorScheme.onPrimary
                )
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.Send,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(stringResource(R.string.action_forward_now))
            }

            FilledTonalButton(
                onClick = onForwardAndNotifyClick,
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("forward_and_notify_button"),
                shape = MaterialTheme.shapes.small,
                colors = ButtonDefaults.filledTonalButtonColors(
                    containerColor = colorScheme.surfaceVariant,
                    contentColor = colorScheme.secondary
                )
            ) {
                Icon(
                    imageVector = Icons.Filled.NotificationsActive,
                    contentDescription = stringResource(R.string.action_post_local_alert),
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}

@Composable
fun RecentTelemetryLogCard(
    logs: List<TelemetryLogEntry>,
    expandedIds: Set<String>,
    onToggleExpanded: (String) -> Unit,
    onClearLogs: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colorScheme = MaterialTheme.colorScheme
    val timeFormatter = remember { SimpleDateFormat("HH:mm:ss", Locale.getDefault()) }

    ConsoleSectionCard(
        title = stringResource(R.string.section_log_title),
        icon = Icons.Filled.Terminal,
        trailingBadge = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                StatusPill(
                    text = stringResource(R.string.log_limit_badge),
                    containerColor = colorScheme.surfaceVariant,
                    contentColor = colorScheme.onSurfaceVariant
                )
                if (logs.isNotEmpty()) {
                    IconButton(
                        onClick = onClearLogs,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("clear_logs_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.DeleteSweep,
                            contentDescription = stringResource(R.string.action_clear_log),
                            tint = colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }
        },
        modifier = modifier
    ) {
        if (logs.isEmpty()) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.small,
                color = colorScheme.background,
                border = BorderStroke(1.dp, colorScheme.outlineVariant)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 24.dp, horizontal = 16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Filled.Code,
                        contentDescription = null,
                        tint = colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(28.dp)
                    )
                    Text(
                        text = stringResource(R.string.empty_log_title),
                        style = MaterialTheme.typography.titleSmall,
                        color = colorScheme.onSurface
                    )
                    Text(
                        text = stringResource(R.string.empty_log_subtitle),
                        style = MaterialTheme.typography.bodySmall,
                        color = colorScheme.onSurfaceVariant
                    )
                }
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                logs.forEach { entry ->
                    val isExpanded = entry.id in expandedIds
                    val (badgeLabel, badgeContainer, badgeContent) = when (entry.deliveryState) {
                        DeliveryState.SENT -> Triple(
                            stringResource(R.string.status_badge_sent),
                            colorScheme.primaryContainer,
                            colorScheme.onPrimaryContainer
                        )

                        DeliveryState.BUFFERED -> Triple(
                            stringResource(R.string.status_badge_buffered),
                            colorScheme.tertiaryContainer,
                            colorScheme.onTertiaryContainer
                        )

                        DeliveryState.FILTERED -> Triple(
                            stringResource(R.string.status_badge_filtered),
                            colorScheme.surfaceVariant,
                            colorScheme.onSurfaceVariant
                        )
                    }

                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(MaterialTheme.shapes.small)
                            .clickable { onToggleExpanded(entry.id) }
                            .testTag("log_entry_${entry.id}"),
                        shape = MaterialTheme.shapes.small,
                        color = colorScheme.background,
                        border = BorderStroke(1.dp, colorScheme.outlineVariant)
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    StatusPill(
                                        text = entry.payload.app,
                                        containerColor = colorScheme.secondaryContainer,
                                        contentColor = colorScheme.onSecondaryContainer
                                    )
                                    Text(
                                        text = entry.payload.sender,
                                        style = MaterialTheme.typography.titleSmall,
                                        color = colorScheme.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }

                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    StatusPill(
                                        text = badgeLabel,
                                        containerColor = badgeContainer,
                                        contentColor = badgeContent
                                    )
                                    Icon(
                                        imageVector = if (isExpanded) {
                                            Icons.Filled.ExpandLess
                                        } else {
                                            Icons.Filled.ExpandMore
                                        },
                                        contentDescription = stringResource(R.string.cd_expand_json),
                                        tint = colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }

                            Text(
                                text = entry.payload.message,
                                style = MaterialTheme.typography.bodyMedium,
                                color = colorScheme.onSurface,
                                maxLines = if (isExpanded) 10 else 2,
                                overflow = TextOverflow.Ellipsis
                            )

                            Text(
                                text = timeFormatter.format(Date(entry.payload.timestamp)),
                                style = MaterialTheme.typography.labelSmall,
                                color = colorScheme.onSurfaceVariant
                            )

                            AnimatedVisibility(
                                visible = isExpanded,
                                enter = fadeIn() + expandVertically(spring()),
                                exit = fadeOut() + shrinkVertically()
                            ) {
                                Surface(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(top = 4.dp),
                                    shape = RoundedCornerShape(8.dp),
                                    color = colorScheme.surface
                                ) {
                                    Text(
                                        text = entry.prettyJsonPayload,
                                        style = MonoCodeStyle.copy(color = colorScheme.primary),
                                        modifier = Modifier.padding(10.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ConsoleSectionCard(
    title: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    modifier: Modifier = Modifier,
    trailingBadge: (@Composable () -> Unit)? = null,
    content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit
) {
    val colorScheme = MaterialTheme.colorScheme
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = colorScheme.surface,
        border = BorderStroke(1.dp, colorScheme.outlineVariant)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = colorScheme.primary,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleMedium,
                        color = colorScheme.onSurface
                    )
                }
                trailingBadge?.invoke()
            }
            content()
        }
    }
}

@Composable
private fun StatusPill(
    text: String,
    containerColor: Color,
    contentColor: Color
) {
    Surface(
        shape = RoundedCornerShape(999.dp),
        color = containerColor
    ) {
        Text(
            text = text,
            style = MonoBadgeStyle,
            color = contentColor,
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
        )
    }
}

@Composable
private fun telemetryTextFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedBorderColor = MaterialTheme.colorScheme.primary,
    unfocusedBorderColor = MaterialTheme.colorScheme.outline,
    focusedLabelColor = MaterialTheme.colorScheme.primary,
    unfocusedLabelColor = MaterialTheme.colorScheme.onSurfaceVariant,
    cursorColor = MaterialTheme.colorScheme.primary,
    focusedContainerColor = MaterialTheme.colorScheme.background,
    unfocusedContainerColor = MaterialTheme.colorScheme.background
)
