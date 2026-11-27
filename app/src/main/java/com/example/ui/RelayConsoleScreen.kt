package com.example.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R

@Composable
fun RelayConsoleScreen(
    viewModel: ForwarderViewModel
) {
    val context = LocalContext.current
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }

    var hasNotificationPermission by remember {
        mutableStateOf(checkNotificationPermission(context))
    }
    var pendingStartAfterPermission by remember { mutableStateOf(false) }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasNotificationPermission = granted
        if (pendingStartAfterPermission) {
            pendingStartAfterPermission = false
            // Android 15 FGS can still run even if notification is silenced,
            // though granted permission ensures visible HyperOS foreground persistence.
            viewModel.startService()
        }
    }

    LaunchedEffect(Unit) {
        viewModel.feedbackEvents.collect { message ->
            snackbarHostState.showSnackbar(message)
        }
    }

    val handleStartOrStop: () -> Unit = {
        if (uiState.isServiceRunning) {
            viewModel.stopService()
        } else {
            val granted = checkNotificationPermission(context)
            hasNotificationPermission = granted
            if (!granted && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pendingStartAfterPermission = true
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            } else {
                viewModel.startService()
            }
        }
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets.safeDrawing,
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) }
    ) { innerPadding ->
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            val isExpandedLayout = maxWidth >= 840.dp

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .widthIn(max = if (isExpandedLayout) 1120.dp else 640.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    // Brand Title Header
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = stringResource(R.string.app_name),
                            style = MaterialTheme.typography.headlineMedium,
                            color = MaterialTheme.colorScheme.onBackground
                        )
                        Text(
                            text = stringResource(R.string.app_subtitle),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    if (isExpandedLayout) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(16.dp),
                            verticalAlignment = Alignment.Top
                        ) {
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(14.dp)
                            ) {
                                TelemetryStatusHeader(
                                    status = uiState.connectionStatus,
                                    isServiceRunning = uiState.isServiceRunning,
                                    pipelineInfo = uiState.pipelineInfo,
                                    bufferedCount = uiState.bufferedCount,
                                    onToggleService = handleStartOrStop
                                )
                                EndpointConfigCard(
                                    serverUrl = uiState.config.serverUrl,
                                    authToken = uiState.config.authToken,
                                    isUrlValid = uiState.isUrlValid,
                                    showReconnectButton = uiState.hasPendingConfigChanges && uiState.isServiceRunning,
                                    onServerUrlChanged = viewModel::onServerUrlChanged,
                                    onAuthTokenChanged = viewModel::onAuthTokenChanged,
                                    onReconnectClick = viewModel::reconnectService
                                )
                                SystemReadinessCard(
                                    showNotificationPermissionBanner = !hasNotificationPermission &&
                                        Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU,
                                    onRequestNotificationPermission = {
                                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                            notificationPermissionLauncher.launch(
                                                Manifest.permission.POST_NOTIFICATIONS
                                            )
                                        }
                                    },
                                    onOpenNotificationSettings = { openAppNotificationSettings(context) },
                                    onOpenBatterySettings = { openBatteryAppSettings(context) }
                                )
                            }

                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(14.dp)
                            ) {
                                QuickForwardCard(
                                    allTags = uiState.config.allAvailableTags,
                                    selectedApp = uiState.selectedDispatchApp,
                                    sender = uiState.dispatchSender,
                                    message = uiState.dispatchMessage,
                                    errorText = uiState.dispatchError,
                                    onAppSelected = viewModel::onDispatchAppSelected,
                                    onSenderChanged = viewModel::onDispatchSenderChanged,
                                    onMessageChanged = viewModel::onDispatchMessageChanged,
                                    onForwardClick = { viewModel.submitQuickForward(postLocalNotification = false) },
                                    onForwardAndNotifyClick = {
                                        viewModel.submitQuickForward(postLocalNotification = true)
                                    }
                                )
                                AlertFilterCard(
                                    forwardAllAlerts = uiState.config.forwardAllAlerts,
                                    autoForwardShared = uiState.config.autoForwardShared,
                                    allTags = uiState.config.allAvailableTags,
                                    allowedTags = uiState.config.allowedAppTags,
                                    customTagInput = uiState.customTagInput,
                                    onForwardAllToggled = viewModel::onForwardAllToggled,
                                    onAutoForwardSharedToggled = viewModel::onAutoForwardSharedToggled,
                                    onTagToggled = viewModel::onAppTagToggled,
                                    onCustomTagInputChanged = viewModel::onCustomTagInputChanged,
                                    onAddCustomTag = viewModel::addCustomAppTag
                                )
                                RecentTelemetryLogCard(
                                    logs = uiState.recentLogs,
                                    expandedIds = uiState.expandedLogIds,
                                    onToggleExpanded = viewModel::toggleLogExpanded,
                                    onClearLogs = viewModel::clearLogs
                                )
                            }
                        }
                    } else {
                        TelemetryStatusHeader(
                            status = uiState.connectionStatus,
                            isServiceRunning = uiState.isServiceRunning,
                            pipelineInfo = uiState.pipelineInfo,
                            bufferedCount = uiState.bufferedCount,
                            onToggleService = handleStartOrStop
                        )
                        EndpointConfigCard(
                            serverUrl = uiState.config.serverUrl,
                            authToken = uiState.config.authToken,
                            isUrlValid = uiState.isUrlValid,
                            showReconnectButton = uiState.hasPendingConfigChanges && uiState.isServiceRunning,
                            onServerUrlChanged = viewModel::onServerUrlChanged,
                            onAuthTokenChanged = viewModel::onAuthTokenChanged,
                            onReconnectClick = viewModel::reconnectService
                        )
                        SystemReadinessCard(
                            showNotificationPermissionBanner = !hasNotificationPermission &&
                                Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU,
                            onRequestNotificationPermission = {
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                    notificationPermissionLauncher.launch(
                                        Manifest.permission.POST_NOTIFICATIONS
                                    )
                                }
                            },
                            onOpenNotificationSettings = { openAppNotificationSettings(context) },
                            onOpenBatterySettings = { openBatteryAppSettings(context) }
                        )
                        QuickForwardCard(
                            allTags = uiState.config.allAvailableTags,
                            selectedApp = uiState.selectedDispatchApp,
                            sender = uiState.dispatchSender,
                            message = uiState.dispatchMessage,
                            errorText = uiState.dispatchError,
                            onAppSelected = viewModel::onDispatchAppSelected,
                            onSenderChanged = viewModel::onDispatchSenderChanged,
                            onMessageChanged = viewModel::onDispatchMessageChanged,
                            onForwardClick = { viewModel.submitQuickForward(postLocalNotification = false) },
                            onForwardAndNotifyClick = {
                                viewModel.submitQuickForward(postLocalNotification = true)
                            }
                        )
                        AlertFilterCard(
                            forwardAllAlerts = uiState.config.forwardAllAlerts,
                            autoForwardShared = uiState.config.autoForwardShared,
                            allTags = uiState.config.allAvailableTags,
                            allowedTags = uiState.config.allowedAppTags,
                            customTagInput = uiState.customTagInput,
                            onForwardAllToggled = viewModel::onForwardAllToggled,
                            onAutoForwardSharedToggled = viewModel::onAutoForwardSharedToggled,
                            onTagToggled = viewModel::onAppTagToggled,
                            onCustomTagInputChanged = viewModel::onCustomTagInputChanged,
                            onAddCustomTag = viewModel::addCustomAppTag
                        )
                        RecentTelemetryLogCard(
                            logs = uiState.recentLogs,
                            expandedIds = uiState.expandedLogIds,
                            onToggleExpanded = viewModel::toggleLogExpanded,
                            onClearLogs = viewModel::clearLogs
                        )
                    }

                    Spacer(modifier = Modifier.height(12.dp))
                }
            }
        }
    }
}

private fun checkNotificationPermission(context: Context): Boolean {
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.POST_NOTIFICATIONS
        ) == PackageManager.PERMISSION_GRANTED
    } else {
        true
    }
}

private fun openAppNotificationSettings(context: Context) {
    val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
            putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
        }
    } else {
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.fromParts("package", context.packageName, null)
        }
    }
    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    context.startActivity(intent)
}

private fun openBatteryAppSettings(context: Context) {
    val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
        data = Uri.fromParts("package", context.packageName, null)
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    context.startActivity(intent)
}
