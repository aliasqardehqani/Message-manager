package com.example.data

import org.json.JSONObject
import java.util.UUID

sealed interface ConnectionStatus {
    data class Disconnected(val reason: String? = null) : ConnectionStatus
    data object Connecting : ConnectionStatus
    data class Connected(val connectedSinceMs: Long) : ConnectionStatus
    data class Reconnecting(
        val attempt: Int,
        val nextRetrySeconds: Int,
        val lastError: String? = null
    ) : ConnectionStatus
}

enum class DeliveryState {
    SENT,
    BUFFERED,
    FILTERED
}

/**
 * Exact wire payload schema:
 * {"app": "...", "sender": "...", "message": "...", "timestamp": 123456789}
 */
data class ForwardedPayload(
    val app: String,
    val sender: String,
    val message: String,
    val timestamp: Long = System.currentTimeMillis()
) {
    fun toJsonString(): String {
        return JSONObject().apply {
            put("app", app)
            put("sender", sender)
            put("message", message)
            put("timestamp", timestamp)
        }.toString()
    }

    fun toPrettyJsonString(): String {
        return JSONObject().apply {
            put("app", app)
            put("sender", sender)
            put("message", message)
            put("timestamp", timestamp)
        }.toString(2)
    }
}

data class TelemetryLogEntry(
    val id: String = UUID.randomUUID().toString(),
    val payload: ForwardedPayload,
    val jsonPayload: String,
    val prettyJsonPayload: String,
    val deliveryState: DeliveryState
)

data class ForwarderConfig(
    val serverUrl: String = DEFAULT_SERVER_URL,
    val authToken: String = "",
    val forwardAllAlerts: Boolean = true,
    val allowedAppTags: Set<String> = DEFAULT_PRESET_TAGS.toSet(),
    val customAppTags: Set<String> = emptySet(),
    val autoForwardShared: Boolean = true
) {
    val allAvailableTags: List<String>
        get() = (DEFAULT_PRESET_TAGS + customAppTags.sorted()).distinct()

    companion object {
        const val DEFAULT_SERVER_URL = "ws://192.168.1.100:8765/ws/mobile"
        val DEFAULT_PRESET_TAGS = listOf("SMS", "Telegram", "WhatsApp", "Signal", "Email", "Other")
    }
}

enum class DispatchOutcome {
    SENT,
    BUFFERED,
    FILTERED,
    IGNORED_EMPTY,
    IGNORED_SELF_OR_ONGOING
}
