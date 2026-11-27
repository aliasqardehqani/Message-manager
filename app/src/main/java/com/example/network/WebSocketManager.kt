package com.example.network

import android.util.Log
import com.example.data.ConnectionStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.util.ArrayDeque
import java.util.concurrent.TimeUnit
import kotlin.math.min
import kotlin.math.pow

/**
 * Persistent OkHttp WebSocket client with:
 * - Configurable Authorization: Bearer <TOKEN> handshake header
 * - 30-second ping heartbeat for HyperOS / NAT keepalive
 * - Exponential backoff automatic reconnection (1s -> 30s cap)
 * - Immediate wake-up trigger when Windows companion broadcasts startup
 * - Thread-safe bounded in-memory FIFO queue while reconnecting or paused
 */
class WebSocketManager(
    private val onStatusChanged: (ConnectionStatus) -> Unit,
    private val onBufferedCountChanged: (Int) -> Unit,
    private val onQueuedMessageFlushed: (entryId: String) -> Unit,
    private val onTextMessageReceived: (String) -> Unit = {}
) {

    private data class QueuedFrame(
        val entryId: String,
        val jsonPayload: String
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Any()
    private val pendingQueue = ArrayDeque<QueuedFrame>()

    private val client: OkHttpClient = OkHttpClient.Builder()
        .pingInterval(PING_INTERVAL_SECONDS, TimeUnit.SECONDS)
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    @Volatile
    private var activeSocket: WebSocket? = null

    @Volatile
    private var isConnected: Boolean = false

    @Volatile
    private var shouldReconnect: Boolean = false

    @Volatile
    private var isPipelinePausedByWindows: Boolean = false

    @Volatile
    private var currentUrl: String = ""

    @Volatile
    private var currentToken: String = ""

    private var reconnectAttempt: Int = 0
    private var reconnectJob: Job? = null

    fun connect(url: String, authToken: String) {
        val trimmedUrl = url.trim()
        if (!isValidWebSocketUrl(trimmedUrl)) {
            shouldReconnect = false
            onStatusChanged(ConnectionStatus.Disconnected("Invalid URL (must start with ws:// or wss://)"))
            return
        }

        synchronized(lock) {
            currentUrl = trimmedUrl
            currentToken = authToken.trim()
            shouldReconnect = true
            isPipelinePausedByWindows = false
            reconnectAttempt = 0
            reconnectJob?.cancel()
            reconnectJob = null
            activeSocket?.cancel()
            activeSocket = null
            isConnected = false
        }

        openSocketInternal()
    }

    /**
     * Immediately interrupts exponential backoff sleep and reconnects (e.g., when
     * the Windows companion app starts and broadcasts a LAN startup beacon).
     */
    fun triggerImmediateReconnect() {
        val shouldOpen = synchronized(lock) {
            if (!shouldReconnect || isConnected || currentUrl.isBlank()) {
                false
            } else {
                reconnectJob?.cancel()
                reconnectJob = null
                reconnectAttempt = 0
                true
            }
        }
        if (shouldOpen) {
            openSocketInternal()
        }
    }

    fun setPipelinePaused(paused: Boolean) {
        val socketToFlush = synchronized(lock) {
            isPipelinePausedByWindows = paused
            if (!paused && isConnected) activeSocket else null
        }
        if (socketToFlush != null) {
            flushPendingQueue(socketToFlush)
        }
    }

    fun sendControlFrame(jsonPayload: String): Boolean {
        synchronized(lock) {
            val socket = activeSocket
            return if (isConnected && socket != null) {
                socket.send(jsonPayload)
            } else {
                false
            }
        }
    }

    fun disconnect(reason: String = "Stopped by user") {
        synchronized(lock) {
            shouldReconnect = false
            isPipelinePausedByWindows = false
            reconnectAttempt = 0
            reconnectJob?.cancel()
            reconnectJob = null
            isConnected = false
            activeSocket?.close(NORMAL_CLOSURE_CODE, reason)
            activeSocket = null
        }
        onStatusChanged(ConnectionStatus.Disconnected(reason))
    }

    /**
     * Sends a JSON payload immediately if connected and pipeline is not paused,
     * or buffers it in memory (up to MAX_BUFFER_SIZE) until connected/resumed.
     */
    fun sendOrQueue(entryId: String, jsonPayload: String): Boolean {
        synchronized(lock) {
            val socket = activeSocket
            if (isConnected && !isPipelinePausedByWindows && socket != null) {
                val sent = socket.send(jsonPayload)
                if (sent) {
                    return true
                }
            }

            if (pendingQueue.size >= MAX_BUFFER_SIZE) {
                pendingQueue.removeFirst()
            }
            pendingQueue.addLast(QueuedFrame(entryId, jsonPayload))
            onBufferedCountChanged(pendingQueue.size)
            return false
        }
    }

    fun release() {
        disconnect("Service destroyed")
        synchronized(lock) {
            pendingQueue.clear()
            onBufferedCountChanged(0)
        }
        scope.cancel()
        client.dispatcher.executorService.shutdown()
        client.connectionPool.evictAll()
    }

    private fun openSocketInternal() {
        val urlSnapshot: String
        val tokenSnapshot: String
        synchronized(lock) {
            if (!shouldReconnect) return
            urlSnapshot = currentUrl
            tokenSnapshot = currentToken
        }

        onStatusChanged(ConnectionStatus.Connecting)

        val requestBuilder = try {
            Request.Builder().url(urlSnapshot)
        } catch (e: IllegalArgumentException) {
            shouldReconnect = false
            onStatusChanged(ConnectionStatus.Disconnected("Malformed endpoint URL"))
            return
        }

        if (tokenSnapshot.isNotEmpty()) {
            requestBuilder.addHeader("Authorization", "Bearer $tokenSnapshot")
        }

        val socket = client.newWebSocket(requestBuilder.build(), socketListener)
        synchronized(lock) {
            activeSocket = socket
        }
    }

    private val socketListener = object : WebSocketListener() {

        override fun onOpen(webSocket: WebSocket, response: Response) {
            val shouldFlush: Boolean
            synchronized(lock) {
                if (activeSocket !== webSocket) {
                    webSocket.close(NORMAL_CLOSURE_CODE, "Superseded")
                    return
                }
                isConnected = true
                reconnectAttempt = 0
                reconnectJob?.cancel()
                reconnectJob = null
                shouldFlush = !isPipelinePausedByWindows
            }

            onStatusChanged(ConnectionStatus.Connected(System.currentTimeMillis()))
            if (shouldFlush) {
                flushPendingQueue(webSocket)
            }
        }

        override fun onMessage(webSocket: WebSocket, text: String) {
            Log.d(TAG, "Server message: $text")
            onTextMessageReceived(text)
        }

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            webSocket.close(NORMAL_CLOSURE_CODE, null)
        }

        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
            handleDisconnect(webSocket, "Closed ($code): ${reason.ifBlank { "Connection closed" }}")
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            val httpCode = response?.code
            val detail = when {
                httpCode != null -> "HTTP $httpCode ${response.message}"
                !t.message.isNullOrBlank() -> t.message!!
                else -> t.javaClass.simpleName
            }
            Log.w(TAG, "WebSocket failure: $detail")
            handleDisconnect(webSocket, detail)
        }
    }

    private fun flushPendingQueue(socket: WebSocket) {
        val flushedIds = mutableListOf<String>()
        val remainingSize: Int

        synchronized(lock) {
            while (pendingQueue.isNotEmpty() && isConnected && !isPipelinePausedByWindows && activeSocket === socket) {
                val frame = pendingQueue.peekFirst() ?: break
                if (socket.send(frame.jsonPayload)) {
                    pendingQueue.removeFirst()
                    flushedIds.add(frame.entryId)
                } else {
                    break
                }
            }
            remainingSize = pendingQueue.size
        }

        onBufferedCountChanged(remainingSize)
        flushedIds.forEach { onQueuedMessageFlushed(it) }
    }

    private fun handleDisconnect(webSocket: WebSocket, errorDetail: String) {
        val scheduleRetry: Boolean
        val attemptNumber: Int

        synchronized(lock) {
            if (activeSocket !== webSocket) return
            activeSocket = null
            isConnected = false
            scheduleRetry = shouldReconnect
            if (scheduleRetry) {
                reconnectAttempt += 1
            }
            attemptNumber = reconnectAttempt
        }

        if (!scheduleRetry) {
            onStatusChanged(ConnectionStatus.Disconnected(errorDetail))
            return
        }

        val backoffSeconds = computeBackoffSeconds(attemptNumber)
        reconnectJob?.cancel()
        reconnectJob = scope.launch {
            for (remaining in backoffSeconds downTo 1) {
                if (!isActive || !shouldReconnect) return@launch
                onStatusChanged(
                    ConnectionStatus.Reconnecting(
                        attempt = attemptNumber,
                        nextRetrySeconds = remaining,
                        lastError = errorDetail
                    )
                )
                delay(1_000L)
            }
            if (isActive && shouldReconnect) {
                openSocketInternal()
            }
        }
    }

    companion object {
        private const val TAG = "WebSocketManager"
        private const val NORMAL_CLOSURE_CODE = 1000
        const val PING_INTERVAL_SECONDS = 30L
        const val MAX_BUFFER_SIZE = 50
        const val MAX_BACKOFF_SECONDS = 30

        fun isValidWebSocketUrl(url: String): Boolean {
            val trimmed = url.trim()
            return (trimmed.startsWith("ws://", ignoreCase = true) ||
                trimmed.startsWith("wss://", ignoreCase = true)) &&
                trimmed.length > 6 &&
                !trimmed.contains(" ")
        }

        fun computeBackoffSeconds(attempt: Int): Int {
            val exponent = (attempt - 1).coerceIn(0, 6)
            return min(MAX_BACKOFF_SECONDS, 2.0.pow(exponent.toDouble()).toInt())
        }
    }
}
