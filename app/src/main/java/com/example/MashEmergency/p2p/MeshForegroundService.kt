package com.example.MashEmergency.p2p

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.example.MashEmergency.DataStoreHelper
import com.example.MashEmergency.R
import com.example.MashEmergency.data.AlertStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class MeshForegroundService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    private var controller: WiFiDirectController? = null
    private var engine: P2pEngine? = null
    private var store: AlertStore? = null

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        startForeground(NOTIFICATION_ID, buildNotification("Mesh-сервис запущен"))

        val appContext = applicationContext
        val dataStoreHelper = DataStoreHelper(appContext)

        store = AlertStore(appContext, "alerts_main.db")
        controller = WiFiDirectController(appContext)

        engine = P2pEngine(
            context = appContext,
            deviceId = "device-${Build.MODEL}",
            store = store!!,
            controller = controller!!,
            onStatusChanged = { status ->
                updateNotification(status)
                P2pLog.d("SERVICE", "status=$status")
            },
            onNewAlertReceived = { alert ->
                P2pLog.d("SERVICE", "new alert received id=${alert.messageId.take(8)}")
                updateNotification("Новая тревога: ${alert.messageId.take(8)}")
            },
            onTransferStatus = { ts ->
                P2pLog.d(
                    "SERVICE",
                    "transfer direction=${ts.direction} peer=${ts.peerName} delay=${ts.endToEndDelayMs}"
                )
            }
        )

        controller?.register()

        serviceScope.launch {
            store?.loadFromDisk()
            engine?.markExistingAlertsAsSeen()

            val role = dataStoreHelper.getRole.first()
            val address = dataStoreHelper.getAddress().first()

            P2pLog.d("SERVICE", "loaded role=$role address=$address")

            engine?.start()
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_START, null -> {
                P2pLog.d("SERVICE", "onStartCommand ACTION_START")
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        P2pLog.d("SERVICE", "onDestroy")
        engine?.stop()
        controller?.unregister()
        serviceScope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun buildNotification(text: String): Notification {
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle("MashEmergency Mesh")
            .setContentText(text)
            .setOngoing(true)
            .setSilent(true)
            .build()
    }

    private fun updateNotification(text: String) {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(NOTIFICATION_ID, buildNotification(text))
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "MashEmergency Mesh Service",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Фоновая работа mesh-сети"
            }

            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.createNotificationChannel(channel)
        }
    }

    companion object {
        private const val CHANNEL_ID = "mesh_service_channel"
        private const val NOTIFICATION_ID = 1001

        const val ACTION_START = "com.example.MashEmergency.action.START_MESH"
        const val ACTION_STOP = "com.example.MashEmergency.action.STOP_MESH"

        fun start(context: Context) {
            val intent = Intent(context, MeshForegroundService::class.java).apply {
                action = ACTION_START
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun stop(context: Context) {
            val intent = Intent(context, MeshForegroundService::class.java).apply {
                action = ACTION_STOP
            }
            context.startService(intent)
        }
    }
}