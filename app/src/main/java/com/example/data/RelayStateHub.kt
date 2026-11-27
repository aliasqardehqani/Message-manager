package com.example.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.UUID

/**
 * Shared in-process state bus synchronizing the Foreground Service, WebSocketManager,
 * and Compose UI with thread-safe StateFlows.
 */
object RelayStateHub {

    const val MAX_RECENT_LOGS = 5

    private val _connectionStatus = MutableStateFlow<ConnectionStatus>(ConnectionStatus.Disconnected())
    val connectionStatus: StateFlow<ConnectionStatus> = _connectionStatus.asStateFlow()

    private val _isServiceRunning = MutableStateFlow(false)
    val isServiceRunning: StateFlow<Boolean> = _isServiceRunning.asStateFlow()

    private val _bufferedCount = MutableStateFlow(0)
    val bufferedCount: StateFlow<Int> = _bufferedCount.asStateFlow()

    private val _recentLogs = MutableStateFlow<List<TelemetryLogEntry>>(emptyList())
    val recentLogs: StateFlow<List<TelemetryLogEntry>> = _recentLogs.asStateFlow()

    @Volatile
    private var activeSender: ((entryId: String, jsonPayload: String) -> Boolean)? = null

    fun attachSender(sender: ((entryId: String, jsonPayload: String) -> Boolean)?) {
        activeSender = sender
    }

    fun updateConnectionStatus(status: ConnectionStatus) {
        _connectionStatus.value = status
    }

    fun updateServiceRunning(running: Boolean) {
        _isServiceRunning.value = running
        if (!running) {
            _bufferedCount.value = 0
        }
    }

    fun updateBufferedCount(count: Int) {
        _bufferedCount.value = count.coerceAtLeast(0)
    }

    /**
     * Validates non-empty messages, blocks ongoing/self-loop notifications, applies optional
     * app filter rules, serializes JSON, and forwards or buffers via the active WebSocket.
     */
    fun dispatchPayload(
        appTag: String,
        sender: String,
        message: String,
        config: ForwarderConfig,
        ownPackageName: String,
        sourcePackage: String? = null,
        isOngoing: Boolean = false
    ): DispatchOutcome {
        val cleanMessage = message.trim()
        if (cleanMessage.isEmpty()) {
            return DispatchOutcome.IGNORED_EMPTY
        }

        if (isOngoing || (sourcePackage != null && sourcePackage == ownPackageName)) {
            return DispatchOutcome.IGNORED_SELF_OR_ONGOING
        }

        val cleanApp = appTag.trim().ifEmpty { "Other" }
        val cleanSender = sender.trim().ifEmpty { cleanApp }

        val payload = ForwardedPayload(
            app = cleanApp,
            sender = cleanSender,
            message = cleanMessage,
            timestamp = System.currentTimeMillis()
        )
        val json = payload.toJsonString()
        val prettyJson = payload.toPrettyJsonString()
        val entryId = UUID.randomUUID().toString()

        if (!config.forwardAllAlerts) {
            val isAllowed = config.allowedAppTags.any { it.equals(cleanApp, ignoreCase = true) }
            if (!isAllowed) {
                recordLog(
                    TelemetryLogEntry(
                        id = entryId,
                        payload = payload,
                        jsonPayload = json,
                        prettyJsonPayload = prettyJson,
                        deliveryState = DeliveryState.FILTERED
                    )
                )
                return DispatchOutcome.FILTERED
            }
        }

        val sentImmediately = activeSender?.invoke(entryId, json) ?: false
        val state = if (sentImmediately) DeliveryState.SENT else DeliveryState.BUFFERED
        recordLog(
            TelemetryLogEntry(
                id = entryId,
                payload = payload,
                jsonPayload = json,
                prettyJsonPayload = prettyJson,
                deliveryState = state
            )
        )
        return if (sentImmediately) DispatchOutcome.SENT else DispatchOutcome.BUFFERED
    }

    fun markEntrySent(entryId: String) {
        _recentLogs.update { current ->
            current.map { entry ->
                if (entry.id == entryId) entry.copy(deliveryState = DeliveryState.SENT) else entry
            }
        }
    }

    fun clearLogs() {
        _recentLogs.value = emptyList()
    }

    private fun recordLog(entry: TelemetryLogEntry) {
        _recentLogs.update { current ->
            (listOf(entry) + current).take(MAX_RECENT_LOGS)
        }
    }
}
