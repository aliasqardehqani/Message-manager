package com.example.service

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R
import com.example.data.ConnectionStatus
import com.example.data.ForwarderPreferences
import com.example.data.ForwardedPayload
import com.example.data.PipelineInfo
import com.example.data.PipelineState
import com.example.data.RelayStateHub
import com.example.data.WindowsControlCommand
import com.example.network.WebSocketManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetSocketAddress

/**
 * Android 15 (API 35+) compliant Foreground Service using foregroundServiceType="specialUse"
 * to keep the OkHttp WebSocket relay alive on HyperOS 2.0 and automatically start the
 * streaming pipeline whenever the Windows companion app launches.
 */
class MessageForwarderService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var webSocketManager: WebSocketManager
    private lateinit var preferences: ForwarderPreferences

    private var udpBeaconJob: Job? = null
    @Volatile
    private var udpSocket: DatagramSocket? = null

    override fun onCreate() {
        super.onCreate()
        preferences = ForwarderPreferences(applicationContext)
        createNotificationChannels(this)

        webSocketManager = WebSocketManager(
            onStatusChanged = { status ->
                RelayStateHub.updateConnectionStatus(status)
            },
            onBufferedCountChanged = { count ->
                RelayStateHub.updateBufferedCount(count)
            },
            onQueuedMessageFlushed = { entryId ->
                RelayStateHub.markEntrySent(entryId)
            },
            onTextMessageReceived = { rawText ->
                handleIncomingWindowsCommand(rawText)
            }
        )

        RelayStateHub.attachSender { entryId, jsonPayload ->
            webSocketManager.sendOrQueue(entryId, jsonPayload)
        }

        serviceScope.launch {
            combine(
                RelayStateHub.connectionStatus,
                RelayStateHub.bufferedCount,
                RelayStateHub.pipelineInfo
            ) { status, buffered, pipeline ->
                Triple(status, buffered, pipeline)
            }.collect { (status, buffered, pipeline) ->
                if (RelayStateHub.isServiceRunning.value) {
                    updateForegroundNotification(status, buffered, pipeline)
                }
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopRelayService()
                return START_NOT_STICKY
            }

            ACTION_START, ACTION_RECONNECT, null -> {
                val savedConfig = preferences.loadConfig()
                val url = intent?.getStringExtra(EXTRA_URL) ?: savedConfig.serverUrl
                val token = intent?.getStringExtra(EXTRA_TOKEN) ?: savedConfig.authToken

                promoteToForeground(
                    status = ConnectionStatus.Connecting,
                    bufferedCount = RelayStateHub.bufferedCount.value,
                    pipeline = RelayStateHub.pipelineInfo.value
                )
                RelayStateHub.updateServiceRunning(true)
                webSocketManager.connect(url, token)
                startWindowsStartupBeaconListener()
                return START_STICKY
            }

            else -> return START_STICKY
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        stopWindowsStartupBeaconListener()
        RelayStateHub.attachSender(null)
        RelayStateHub.updateServiceRunning(false)
        webSocketManager.release()
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun handleIncomingWindowsCommand(rawText: String) {
        when (val cmd = WindowsControlCommand.parse(rawText)) {
            is WindowsControlCommand.StartPipeline -> {
                RelayStateHub.updatePipeline(PipelineState.ACTIVE, cmd.host)
                webSocketManager.setPipelinePaused(false)
                val ack = JSONObject().apply {
                    put("type", "ack")
                    put("action", "PIPELINE_STARTED")
                    put("device", "${Build.MANUFACTURER} ${Build.MODEL}".trim())
                    put("timestamp", System.currentTimeMillis())
                }.toString()
                webSocketManager.sendControlFrame(ack)
            }

            is WindowsControlCommand.StopPipeline -> {
                RelayStateHub.updatePipeline(PipelineState.WAITING_FOR_WINDOWS, cmd.host)
                webSocketManager.setPipelinePaused(true)
                val ack = JSONObject().apply {
                    put("type", "ack")
                    put("action", "PIPELINE_STOPPED")
                    put("device", "${Build.MANUFACTURER} ${Build.MODEL}".trim())
                    put("timestamp", System.currentTimeMillis())
                }.toString()
                webSocketManager.sendControlFrame(ack)
            }

            is WindowsControlCommand.Ping -> {
                val pong = JSONObject().apply {
                    put("type", "ack")
                    put("action", "PONG")
                    put("timestamp", System.currentTimeMillis())
                }.toString()
                webSocketManager.sendControlFrame(pong)
            }

            null -> Unit
        }
    }

    /**
     * Listens on local UDP port 8766 for startup wake beacons sent when the Windows
     * companion app starts, immediately waking WebSocketManager from reconnect backoff.
     */
    private fun startWindowsStartupBeaconListener() {
        if (udpBeaconJob?.isActive == true) return
        udpBeaconJob = serviceScope.launch(Dispatchers.IO) {
            try {
                val socket = DatagramSocket(null).apply {
                    reuseAddress = true
                    broadcast = true
                    bind(InetSocketAddress(WINDOWS_BEACON_UDP_PORT))
                }
                udpSocket = socket
                val buffer = ByteArray(1024)
                while (isActive && !socket.isClosed) {
                    val packet = DatagramPacket(buffer, buffer.size)
                    socket.receive(packet)
                    val text = String(packet.data, 0, packet.length, Charsets.UTF_8)
                    val cmd = WindowsControlCommand.parse(text)
                    if (cmd is WindowsControlCommand.StartPipeline) {
                        Log.i(TAG, "Received Windows startup beacon from ${packet.address.hostAddress}")
                        webSocketManager.triggerImmediateReconnect()
                    }
                }
            } catch (e: Exception) {
                Log.d(TAG, "UDP beacon listener stopped: ${e.message}")
            } finally {
                udpSocket?.close()
                udpSocket = null
            }
        }
    }

    private fun stopWindowsStartupBeaconListener() {
        udpBeaconJob?.cancel()
        udpBeaconJob = null
        try {
            udpSocket?.close()
        } catch (_: Exception) {
        }
        udpSocket = null
    }

    private fun stopRelayService() {
        stopWindowsStartupBeaconListener()
        RelayStateHub.updateServiceRunning(false)
        webSocketManager.disconnect("Stopped by user")
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun promoteToForeground(
        status: ConnectionStatus,
        bufferedCount: Int,
        pipeline: PipelineInfo
    ) {
        val notification = buildServiceNotification(status, bufferedCount, pipeline)
        val serviceType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
        } else {
            0
        }
        ServiceCompat.startForeground(this, FOREGROUND_NOTIFICATION_ID, notification, serviceType)
    }

    private fun updateForegroundNotification(
        status: ConnectionStatus,
        bufferedCount: Int,
        pipeline: PipelineInfo
    ) {
        val manager = getSystemService(NotificationManager::class.java) ?: return
        manager.notify(
            FOREGROUND_NOTIFICATION_ID,
            buildServiceNotification(status, bufferedCount, pipeline)
        )
    }

    private fun buildServiceNotification(
        status: ConnectionStatus,
        bufferedCount: Int,
        pipeline: PipelineInfo
    ): Notification {
        val openAppIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val contentPendingIntent = PendingIntent.getActivity(
            this,
            REQUEST_OPEN_APP,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = Intent(this, MessageForwarderService::class.java).apply {
            action = ACTION_STOP
        }
        val stopPendingIntent = PendingIntent.getService(
            this,
            REQUEST_STOP_SERVICE,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val statusText = when (status) {
            is ConnectionStatus.Connected -> {
                val pipeLabel = if (pipeline.state == PipelineState.ACTIVE) {
                    val host = pipeline.windowsHost?.let { " ($it)" } ?: ""
                    "Pipeline active$host"
                } else {
                    "Connected · Waiting for Windows start"
                }
                if (bufferedCount > 0) "$pipeLabel · $bufferedCount queued" else pipeLabel
            }

            is ConnectionStatus.Connecting -> "Connecting to Windows WebSocket server..."
            is ConnectionStatus.Reconnecting -> {
                val queueSuffix = if (bufferedCount > 0) " · $bufferedCount queued" else ""
                "Waiting for Windows (#${status.attempt} in ${status.nextRetrySeconds}s)$queueSuffix"
            }

            is ConnectionStatus.Disconnected -> {
                status.reason?.let { "Disconnected · $it" } ?: "Disconnected"
            }
        }

        return NotificationCompat.Builder(this, CHANNEL_ID_SERVICE)
            .setSmallIcon(R.drawable.ic_stat_relay)
            .setContentTitle(getString(R.string.fgs_notif_title))
            .setContentText(statusText)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentIntent(contentPendingIntent)
            .addAction(
                0,
                getString(R.string.fgs_notif_stop_action),
                stopPendingIntent
            )
            .build()
    }

    companion object {
        private const val TAG = "MessageForwarderSvc"
        const val WINDOWS_BEACON_UDP_PORT = 8766

        const val ACTION_START = "com.example.action.START_RELAY"
        const val ACTION_STOP = "com.example.action.STOP_RELAY"
        const val ACTION_RECONNECT = "com.example.action.RECONNECT_RELAY"
        const val EXTRA_URL = "extra_ws_url"
        const val EXTRA_TOKEN = "extra_auth_token"

        private const val CHANNEL_ID_SERVICE = "relay_service_channel"
        private const val CHANNEL_ID_LOCAL_ALERTS = "relay_local_alert_channel"
        private const val FOREGROUND_NOTIFICATION_ID = 1001
        private const val LOCAL_ALERT_NOTIFICATION_ID = 2001
        private const val REQUEST_OPEN_APP = 101
        private const val REQUEST_STOP_SERVICE = 102

        fun start(context: Context, url: String, token: String) {
            val intent = Intent(context, MessageForwarderService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_URL, url)
                putExtra(EXTRA_TOKEN, token)
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun reconnect(context: Context, url: String, token: String) {
            val intent = Intent(context, MessageForwarderService::class.java).apply {
                action = ACTION_RECONNECT
                putExtra(EXTRA_URL, url)
                putExtra(EXTRA_TOKEN, token)
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun stop(context: Context) {
            val intent = Intent(context, MessageForwarderService::class.java).apply {
                action = ACTION_STOP
            }
            context.startService(intent)
        }

        fun createNotificationChannels(context: Context) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val manager = context.getSystemService(NotificationManager::class.java) ?: return

                val serviceChannel = NotificationChannel(
                    CHANNEL_ID_SERVICE,
                    context.getString(R.string.fgs_channel_name),
                    NotificationManager.IMPORTANCE_LOW
                ).apply {
                    description = context.getString(R.string.fgs_channel_desc)
                    setShowBadge(false)
                }

                val localAlertChannel = NotificationChannel(
                    CHANNEL_ID_LOCAL_ALERTS,
                    context.getString(R.string.local_alert_channel_name),
                    NotificationManager.IMPORTANCE_DEFAULT
                ).apply {
                    description = context.getString(R.string.local_alert_channel_desc)
                }

                manager.createNotificationChannel(serviceChannel)
                manager.createNotificationChannel(localAlertChannel)
            }
        }

        fun postLocalRelayConfirmation(context: Context, payload: ForwardedPayload) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                val granted = ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.POST_NOTIFICATIONS
                ) == PackageManager.PERMISSION_GRANTED
                if (!granted) return
            }

            createNotificationChannels(context)
            val notification = NotificationCompat.Builder(context, CHANNEL_ID_LOCAL_ALERTS)
                .setSmallIcon(R.drawable.ic_stat_relay)
                .setContentTitle("${payload.app} · ${payload.sender}")
                .setContentText(payload.message)
                .setAutoCancel(true)
                .build()

            NotificationManagerCompat.from(context).notify(
                LOCAL_ALERT_NOTIFICATION_ID + (payload.timestamp % 100).toInt(),
                notification
            )
        }
    }
}
