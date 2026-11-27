package com.example.ui

import android.app.Application
import android.content.Intent
import android.net.Uri
import androidx.core.content.IntentCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.R
import com.example.data.ConnectionStatus
import com.example.data.DispatchOutcome
import com.example.data.ForwarderConfig
import com.example.data.ForwarderPreferences
import com.example.data.ForwardedPayload
import com.example.data.PipelineInfo
import com.example.data.RelayStateHub
import com.example.data.TelemetryLogEntry
import com.example.network.WebSocketManager
import com.example.service.MessageForwarderService
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class ConsoleUiState(
    val config: ForwarderConfig = ForwarderConfig(),
    val connectionStatus: ConnectionStatus = ConnectionStatus.Disconnected(),
    val isServiceRunning: Boolean = false,
    val pipelineInfo: PipelineInfo = PipelineInfo(),
    val bufferedCount: Int = 0,
    val recentLogs: List<TelemetryLogEntry> = emptyList(),
    val isUrlValid: Boolean = true,
    val hasPendingConfigChanges: Boolean = false,
    val selectedDispatchApp: String = "WhatsApp",
    val dispatchSender: String = "",
    val dispatchMessage: String = "",
    val dispatchError: String? = null,
    val customTagInput: String = "",
    val expandedLogIds: Set<String> = emptySet()
)

class ForwarderViewModel(application: Application) : AndroidViewModel(application) {

    private val preferences = ForwarderPreferences(application)

    private val _localState = MutableStateFlow(
        ConsoleUiState(
            config = preferences.loadConfig(),
            isUrlValid = WebSocketManager.isValidWebSocketUrl(preferences.loadConfig().serverUrl)
        )
    )

    private val _feedbackEvents = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val feedbackEvents: SharedFlow<String> = _feedbackEvents.asSharedFlow()

    val uiState: StateFlow<ConsoleUiState> = combine(
        _localState,
        RelayStateHub.connectionStatus,
        RelayStateHub.isServiceRunning,
        RelayStateHub.pipelineInfo,
        combine(RelayStateHub.bufferedCount, RelayStateHub.recentLogs) { b, l -> b to l }
    ) { local, status, running, pipeline, (buffered, logs) ->
        local.copy(
            connectionStatus = status,
            isServiceRunning = running,
            pipelineInfo = pipeline,
            bufferedCount = buffered,
            recentLogs = logs
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = _localState.value
    )

    fun onServerUrlChanged(url: String) {
        preferences.saveServerUrl(url)
        val valid = WebSocketManager.isValidWebSocketUrl(url)
        _localState.update { state ->
            state.copy(
                config = state.config.copy(serverUrl = url),
                isUrlValid = valid,
                hasPendingConfigChanges = RelayStateHub.isServiceRunning.value
            )
        }
    }

    fun onAuthTokenChanged(token: String) {
        preferences.saveAuthToken(token)
        _localState.update { state ->
            state.copy(
                config = state.config.copy(authToken = token),
                hasPendingConfigChanges = RelayStateHub.isServiceRunning.value
            )
        }
    }

    fun startService(): Boolean {
        val config = _localState.value.config
        if (!WebSocketManager.isValidWebSocketUrl(config.serverUrl)) {
            _localState.update { it.copy(isUrlValid = false) }
            emitFeedback(getApplication<Application>().getString(R.string.error_invalid_ws_url))
            return false
        }
        _localState.update { it.copy(hasPendingConfigChanges = false, isUrlValid = true) }
        MessageForwarderService.start(getApplication(), config.serverUrl, config.authToken)
        return true
    }

    fun reconnectService() {
        val config = _localState.value.config
        if (!WebSocketManager.isValidWebSocketUrl(config.serverUrl)) {
            _localState.update { it.copy(isUrlValid = false) }
            emitFeedback(getApplication<Application>().getString(R.string.error_invalid_ws_url))
            return
        }
        _localState.update { it.copy(hasPendingConfigChanges = false, isUrlValid = true) }
        MessageForwarderService.reconnect(getApplication(), config.serverUrl, config.authToken)
    }

    fun stopService() {
        _localState.update { it.copy(hasPendingConfigChanges = false) }
        MessageForwarderService.stop(getApplication())
    }

    fun onForwardAllToggled(enabled: Boolean) {
        preferences.saveForwardAllAlerts(enabled)
        _localState.update { it.copy(config = it.config.copy(forwardAllAlerts = enabled)) }
    }

    fun onAutoForwardSharedToggled(enabled: Boolean) {
        preferences.saveAutoForwardShared(enabled)
        _localState.update { it.copy(config = it.config.copy(autoForwardShared = enabled)) }
    }

    fun onAppTagToggled(tag: String) {
        val current = _localState.value.config.allowedAppTags
        val updated = if (tag in current) current - tag else current + tag
        preferences.saveAllowedAppTags(updated)
        _localState.update { it.copy(config = it.config.copy(allowedAppTags = updated)) }
    }

    fun onCustomTagInputChanged(input: String) {
        _localState.update { it.copy(customTagInput = input) }
    }

    fun addCustomAppTag() {
        val cleaned = _localState.value.customTagInput.trim()
        if (cleaned.isEmpty()) return

        val config = _localState.value.config
        val updatedCustom = config.customAppTags + cleaned
        val updatedAllowed = config.allowedAppTags + cleaned
        preferences.saveCustomAppTags(updatedCustom)
        preferences.saveAllowedAppTags(updatedAllowed)

        _localState.update {
            it.copy(
                config = it.config.copy(
                    customAppTags = updatedCustom,
                    allowedAppTags = updatedAllowed
                ),
                customTagInput = "",
                selectedDispatchApp = cleaned
            )
        }
    }

    fun onDispatchAppSelected(tag: String) {
        _localState.update { it.copy(selectedDispatchApp = tag) }
    }

    fun onDispatchSenderChanged(sender: String) {
        _localState.update { it.copy(dispatchSender = sender) }
    }

    fun onDispatchMessageChanged(message: String) {
        _localState.update { it.copy(dispatchMessage = message, dispatchError = null) }
    }

    fun submitQuickForward(postLocalNotification: Boolean = false) {
        val state = _localState.value
        val app = getApplication<Application>()
        val cleanMessage = state.dispatchMessage.trim()
        if (cleanMessage.isEmpty()) {
            _localState.update { it.copy(dispatchError = app.getString(R.string.error_empty_message)) }
            return
        }

        val outcome = RelayStateHub.dispatchPayload(
            appTag = state.selectedDispatchApp,
            sender = state.dispatchSender.ifBlank { state.selectedDispatchApp },
            message = cleanMessage,
            config = state.config,
            ownPackageName = app.packageName,
            sourcePackage = null,
            isOngoing = false
        )

        if (postLocalNotification && (outcome == DispatchOutcome.SENT || outcome == DispatchOutcome.BUFFERED)) {
            MessageForwarderService.postLocalRelayConfirmation(
                context = app,
                payload = ForwardedPayload(
                    app = state.selectedDispatchApp,
                    sender = state.dispatchSender.ifBlank { state.selectedDispatchApp },
                    message = cleanMessage
                )
            )
        }

        _localState.update { it.copy(dispatchMessage = "", dispatchError = null) }
        emitOutcomeFeedback(outcome)
    }

    fun handleIncomingShareIntent(intent: Intent?, referrerUri: Uri?) {
        if (intent == null || intent.action != Intent.ACTION_SEND) return
        if (intent.type?.startsWith("text/") != true) return

        val sharedText = intent.getStringExtra(Intent.EXTRA_TEXT)?.trim().orEmpty()
        if (sharedText.isEmpty()) return

        val sharedSubject = intent.getStringExtra(Intent.EXTRA_SUBJECT)?.trim().orEmpty()
        val extraReferrer = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_REFERRER, Uri::class.java)
        val sourcePkg = (referrerUri ?: extraReferrer)?.host
        val inferredAppTag = inferSourceAppTag(sourcePkg)
        val app = getApplication<Application>()
        val config = _localState.value.config

        _localState.update { state ->
            state.copy(
                selectedDispatchApp = inferredAppTag,
                dispatchSender = sharedSubject.ifBlank { inferredAppTag },
                dispatchMessage = if (config.autoForwardShared) "" else sharedText,
                dispatchError = null
            )
        }

        if (config.autoForwardShared) {
            val outcome = RelayStateHub.dispatchPayload(
                appTag = inferredAppTag,
                sender = sharedSubject.ifBlank { inferredAppTag },
                message = sharedText,
                config = config,
                ownPackageName = app.packageName,
                sourcePackage = sourcePkg,
                isOngoing = false
            )
            emitOutcomeFeedback(outcome)
        } else {
            emitFeedback(app.getString(R.string.feedback_shared_captured, inferredAppTag))
        }
    }

    fun toggleLogExpanded(entryId: String) {
        _localState.update { state ->
            val updated = if (entryId in state.expandedLogIds) {
                state.expandedLogIds - entryId
            } else {
                state.expandedLogIds + entryId
            }
            state.copy(expandedLogIds = updated)
        }
    }

    fun clearLogs() {
        RelayStateHub.clearLogs()
        _localState.update { it.copy(expandedLogIds = emptySet()) }
    }

    private fun emitOutcomeFeedback(outcome: DispatchOutcome) {
        val app = getApplication<Application>()
        val message = when (outcome) {
            DispatchOutcome.SENT -> app.getString(R.string.feedback_forwarded_sent)
            DispatchOutcome.BUFFERED -> app.getString(R.string.feedback_forwarded_buffered)
            DispatchOutcome.FILTERED -> app.getString(R.string.feedback_forwarded_filtered)
            DispatchOutcome.IGNORED_EMPTY -> app.getString(R.string.error_empty_message)
            DispatchOutcome.IGNORED_SELF_OR_ONGOING -> null
        }
        if (message != null) {
            emitFeedback(message)
        }
    }

    private fun emitFeedback(message: String) {
        viewModelScope.launch {
            _feedbackEvents.emit(message)
        }
    }

    companion object {
        fun inferSourceAppTag(packageName: String?): String {
            if (packageName.isNullOrBlank()) return "Other"
            val pkg = packageName.lowercase()
            return when {
                pkg.contains("whatsapp") -> "WhatsApp"
                pkg.contains("telegram") || pkg.contains("org.thunderdog") -> "Telegram"
                pkg.contains("mms") || pkg.contains("messaging") || pkg.contains("sms") -> "SMS"
                pkg.contains("signal") || pkg.contains("thoughtcrime") -> "Signal"
                pkg.contains("gm") || pkg.contains("mail") || pkg.contains("outlook") -> "Email"
                else -> packageName
            }
        }
    }
}
