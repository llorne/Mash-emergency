package com.example.MashEmergency.p2p

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioManager
import android.media.MediaPlayer
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import com.example.MashEmergency.BuildConfig
import com.example.MashEmergency.DataStoreHelper
import com.example.MashEmergency.R
import com.example.MashEmergency.data.AlertApiClient
import com.example.MashEmergency.data.AlertResponseStore
import com.example.MashEmergency.data.AlertStore
import com.example.MashEmergency.domain.AlertMessage
import com.example.MashEmergency.domain.AlertSecurity
import com.example.MashEmergency.domain.AlertTargeting
import com.example.MashEmergency.domain.toAlertMessageDomain
import com.example.MashEmergency.domain.toJsonObject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

class MeshForegroundService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    private lateinit var dataStoreHelper: DataStoreHelper
    private lateinit var store: AlertStore
    private lateinit var responseStore: AlertResponseStore
    private lateinit var controller: WiFiDirectController
    private lateinit var engine: P2pEngine
    private lateinit var api: AlertApiClient

    private var alarmPlayer: MediaPlayer? = null
    private var lastAfter: Long = 0L
    private var pollingStarted = false
    private var responseSyncStarted = false
    private var foregroundWatchdogStarted = false
    private var lastWatchdogDiscoverAt = 0L
    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null

    override fun onCreate() {
        super.onCreate()

        dataStoreHelper = DataStoreHelper(applicationContext)
        store = AlertStore(applicationContext, "alerts_main.db")
        responseStore = AlertResponseStore(applicationContext)
        controller = WiFiDirectController(applicationContext)

        api = AlertApiClient(BuildConfig.BACKEND_BASE_URL)

        createNotificationChannel()
        acquireReliabilityLocks("onCreate")
        startMeshForeground("Mesh-сервис запущен")

        controller.register()

        serviceScope.launch {
            controller.state.collect { state ->
                meshUiState.value = state
            }
        }

        engine = P2pEngine(
            context = applicationContext,
            deviceId = "device-${Build.MODEL}",
            store = store,
            responseStore = responseStore,
            controller = controller,
            onStatusChanged = { status ->
                serviceStatus.value = status
                updateNotification(status)
                P2pLog.d("SERVICE", "status=$status")
            },
            onNewAlertReceived = { alert ->
                handleIncomingAlert(alert, "P2P")
            },
            onTransferStatus = { ts ->
                latestTransferStatus.value = ts
            }
        )

        serviceScope.launch {
            store.loadFromDisk()
            responseStore.loadFromDisk()
            engine.markExistingAlertsAsSeen()

            store.all().maxByOrNull { it.timestampUtc }?.let {
                lastAfter = it.timestampUtc
            }

            serviceStatus.value = "Сервис инициализирован"
            engine.start()
            startHttpPollingIfNeeded()
            startResponseSyncIfNeeded()
            startForegroundWatchdogIfNeeded()
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopSelf()
                return START_NOT_STICKY
            }

            ACTION_STOP_ALARM -> {
                stopAlarm()
                serviceStatus.value = "Тревога подтверждена"
            }

            ACTION_MANUAL_DISCOVER -> {
                P2pLog.d("SERVICE", "onStartCommand ACTION_MANUAL_DISCOVER")
                if (::engine.isInitialized) {
                    engine.manualDiscover()
                } else {
                    serviceStatus.value = "P2P engine is not ready yet"
                }
            }

            ACTION_MANUAL_CONNECT -> {
                val peerAddress = intent?.getStringExtra(EXTRA_PEER_ADDRESS).orEmpty()
                P2pLog.d("SERVICE", "onStartCommand ACTION_MANUAL_CONNECT peer=$peerAddress")
                if (::engine.isInitialized && peerAddress.isNotBlank()) {
                    engine.manualConnect(peerAddress)
                } else {
                    serviceStatus.value = "P2P peer is not ready"
                }
            }

            ACTION_MANUAL_CREATE_GROUP -> {
                P2pLog.d("SERVICE", "onStartCommand ACTION_MANUAL_CREATE_GROUP")
                if (::engine.isInitialized) {
                    engine.manualCreateGroup()
                } else {
                    serviceStatus.value = "P2P engine is not ready yet"
                }
            }

            ACTION_MANUAL_RELAY_GROUP -> {
                P2pLog.d("SERVICE", "onStartCommand ACTION_MANUAL_RELAY_GROUP")
                if (::engine.isInitialized) {
                    engine.manualRelayGroup()
                } else {
                    serviceStatus.value = "P2P engine is not ready yet"
                }
            }

            ACTION_MANUAL_DISCONNECT -> {
                P2pLog.d("SERVICE", "onStartCommand ACTION_MANUAL_DISCONNECT")
                if (::engine.isInitialized) {
                    engine.manualDisconnect()
                }
            }

            ACTION_LOCAL_RESPONSE_ADDED -> {
                val responseId = intent?.getStringExtra(EXTRA_RESPONSE_ID).orEmpty()
                P2pLog.d("SERVICE", "onStartCommand ACTION_LOCAL_RESPONSE_ADDED id=$responseId")
                if (::engine.isInitialized && responseId.isNotBlank()) {
                    engine.onLocalResponseAdded(responseId)
                }
            }

            ACTION_LOCAL_ALERT_ADDED -> {
                val alertJson = intent?.getStringExtra(EXTRA_ALERT_JSON).orEmpty()
                P2pLog.d("SERVICE", "onStartCommand ACTION_LOCAL_ALERT_ADDED")

                val alert = runCatching {
                    JSONObject(alertJson).toAlertMessageDomain()
                }.getOrElse { error ->
                    P2pLog.e("SERVICE", "local alert decode failed", error)
                    null
                }

                if (::engine.isInitialized && alert != null) {
                    store.upsert(alert)
                    engine.onSeedAlertsAdded(listOf(alert))
                    serviceStatus.value = "Local alert ready for mesh: ${alert.messageId.take(8)}"
                    updateNotification("Local alert: ${alert.messageId.take(8)}")
                    P2pLog.d("SERVICE", "local alert stored id=${alert.messageId.take(8)}")
                } else if (alert == null) {
                    serviceStatus.value = "Local alert ignored: invalid payload"
                } else {
                    serviceStatus.value = "P2P engine is not ready yet"
                }
            }

            ACTION_START, null -> {
                P2pLog.d("SERVICE", "onStartCommand ACTION_START")
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        P2pLog.d("SERVICE", "onDestroy")
        stopAlarm()
        engine.stop()
        controller.unregister()
        releaseReliabilityLocks()
        serviceScope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    @SuppressLint("WakelockTimeout")
    private fun acquireReliabilityLocks(reason: String) {
        runCatching {
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            val wl = wakeLock ?: pm.newWakeLock(
                PowerManager.PARTIAL_WAKE_LOCK,
                "$packageName:MeshWakeLock"
            ).apply {
                setReferenceCounted(false)
                wakeLock = this
            }

            if (!wl.isHeld) {
                wl.acquire()
                P2pLog.d("SERVICE", "wakeLock acquired reason=$reason")
            }
        }.onFailure { error ->
            P2pLog.e("SERVICE", "wakeLock acquire failed", error)
        }

        runCatching {
            val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
            val lock = wifiLock ?: wm.createWifiLock(
                WifiManager.WIFI_MODE_FULL_HIGH_PERF,
                "$packageName:MeshWifiLock"
            ).apply {
                setReferenceCounted(false)
                wifiLock = this
            }

            if (!lock.isHeld) {
                lock.acquire()
                P2pLog.d("SERVICE", "wifiLock acquired reason=$reason")
            }
        }.onFailure { error ->
            P2pLog.e("SERVICE", "wifiLock acquire failed", error)
        }
    }

    private fun releaseReliabilityLocks() {
        runCatching {
            if (wifiLock?.isHeld == true) {
                wifiLock?.release()
                P2pLog.d("SERVICE", "wifiLock released")
            }
        }
        wifiLock = null

        runCatching {
            if (wakeLock?.isHeld == true) {
                wakeLock?.release()
                P2pLog.d("SERVICE", "wakeLock released")
            }
        }
        wakeLock = null
    }

    private fun startMeshForeground(text: String) {
        val notification = buildNotification(text)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun startForegroundWatchdogIfNeeded() {
        if (foregroundWatchdogStarted) return
        foregroundWatchdogStarted = true

        serviceScope.launch {
            while (true) {
                delay(WATCHDOG_INTERVAL_MS)
                acquireReliabilityLocks("watchdog")

                val state = controller.state.value
                val mode = when {
                    state.connected -> "connected"
                    state.connecting -> "connecting"
                    state.discovering -> "discovering"
                    state.enabled -> "idle"
                    else -> "wifi-direct-off"
                }
                val summary = "Mesh $mode, peers=${state.peers.size}, GO=${state.isGroupOwner}"
                updateNotification(summary)
                P2pLog.d("WATCHDOG", summary)

                val now = System.currentTimeMillis()
                if (
                    ::engine.isInitialized &&
                    state.enabled &&
                    !state.connected &&
                    !state.connecting &&
                    !state.discovering &&
                    now - lastWatchdogDiscoverAt >= WATCHDOG_DISCOVER_MS
                ) {
                    lastWatchdogDiscoverAt = now
                    P2pLog.d("WATCHDOG", "idle service -> manualDiscover()")
                    engine.manualDiscover()
                }
            }
        }
    }

    private fun hasInternetConnection(): Boolean {
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val network = cm.activeNetwork ?: return false
        val capabilities = cm.getNetworkCapabilities(network) ?: return false

        return capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }

    private fun startHttpPollingIfNeeded() {
        if (pollingStarted) return

        if (!hasInternetConnection()) {
            P2pLog.d("SERVICE", "HTTP polling skipped: no internet connection")
            serviceStatus.value = "Waiting for internet: HTTP polling paused"
            P2pLog.d("SERVICE", "HTTP polling will keep waiting for internet")
        }

        pollingStarted = true

        serviceScope.launch {
            while (true) {
                try {
                    if (!hasInternetConnection()) {
                        serviceStatus.value = "Waiting for internet: HTTP polling paused"
                        P2pLog.d("SERVICE", "HTTP polling waiting for internet")
                        delay(5000)
                        continue
                    }

                    val userLocation = dataStoreHelper.getUserLocation().first()
                    val beforeIds = store.getKnownIds().toSet()
                    val newAlerts = withContext(Dispatchers.IO) { api.fetchAlerts(lastAfter) }

                    if (newAlerts.isNotEmpty()) {
                        val sealedAlerts = newAlerts.map { alert ->
                            AlertSecurity.sealIfMissing(
                                alert = alert,
                                authorId = "server-relay-${Build.MODEL}"
                            )
                        }

                        sealedAlerts.forEach { store.upsert(it) }
                        lastAfter = maxOf(lastAfter, newAlerts.maxOf { it.timestampUtc })

                        val newlyStoredAlerts = sealedAlerts.filter { it.messageId !in beforeIds }
                        if (newlyStoredAlerts.isNotEmpty()) {
                            engine.onSeedAlertsAdded(newlyStoredAlerts)
                        }

                        sealedAlerts.forEach { alert ->
                            logTargetMatch(alert, userLocation, "HTTP")
                        }

                        val newest = sealedAlerts
                            .filter { AlertTargeting.matches(it, userLocation) }
                            .maxByOrNull { it.timestampUtc }
                        if (newest != null) {
                            handleIncomingAlert(newest, "HTTP")
                        } else {
                            P2pLog.d("SERVICE", "HTTP alerts stored for relay, none match user location")
                        }
                    }
                } catch (e: Exception) {
                    val msg = "HTTP polling error: ${e.javaClass.simpleName}: ${e.message}"
                    serviceStatus.value = msg
                    P2pLog.e("SERVICE", msg, e)
                }

                delay(5000)
            }
        }
    }

    private fun startResponseSyncIfNeeded() {
        if (responseSyncStarted) return
        responseSyncStarted = true

        serviceScope.launch {
            while (true) {
                try {
                    if (!hasInternetConnection()) {
                        delay(5000)
                        continue
                    }

                    val unsynced = responseStore.unsynced()
                    if (unsynced.isNotEmpty()) {
                        P2pLog.d("SERVICE", "response sync start count=${unsynced.size}")

                        val ok = withContext(Dispatchers.IO) {
                            api.publishResponses(unsynced)
                        }

                        if (ok) {
                            responseStore.markSynced(unsynced.map { it.responseId })
                            P2pLog.d("SERVICE", "response sync success count=${unsynced.size}")
                        } else {
                            P2pLog.d("SERVICE", "response sync failed: server rejected batch")
                        }
                    }
                } catch (e: Exception) {
                    P2pLog.e("SERVICE", "response sync error", e)
                }

                delay(5000)
            }
        }
    }

    private fun handleIncomingAlert(alert: AlertMessage, source: String) {
        serviceScope.launch {
            val userLocation = dataStoreHelper.getUserLocation().first()
            val match = logTargetMatch(alert, userLocation, source)
            if (!match.matches) {
                serviceStatus.value = "Тревога получена для другой зоны: ${alert.messageId.take(8)}"
                P2pLog.d(
                    "SERVICE",
                    "handleIncomingAlert ignored by location source=$source id=${alert.messageId.take(8)}"
                )
                return@launch
            }

            latestAlertEvent.tryEmit(alert)
            latestAlertState.value = alert
            serviceStatus.value = "Получена тревога ($source): ${alert.messageId.take(8)}"
            updateNotification("Тревога: ${alert.messageId.take(8)}")
            startAlarm()
            P2pLog.d("SERVICE", "handleIncomingAlert source=$source id=${alert.messageId.take(8)}")
        }
    }

    private fun logTargetMatch(
        alert: AlertMessage,
        userLocation: com.example.MashEmergency.domain.UserLocation,
        source: String
    ): com.example.MashEmergency.domain.TargetMatchResult {
        val result = AlertTargeting.matchResult(alert, userLocation)
        P2pLog.d(
            "TARGET",
            "source=$source id=${alert.messageId.take(8)} match=${result.matches} reason=${result.reason} " +
                    "exact=${alert.targetExactBuilding} radius=${alert.targetRadiusMeters} " +
                    "distance=${result.distanceMeters?.toInt()} allowed=${result.radiusMeters?.toInt()} " +
                    "alertBuilding=${alert.buildingId?.take(36)} userBuilding=${userLocation.buildingId?.take(36)} " +
                    "alertLat=${alert.lat} alertLon=${alert.lon} userLat=${userLocation.lat} userLon=${userLocation.lon}"
        )
        return result
    }

    private fun startAlarm() {
        if (alarmPlayer != null) return

        runCatching {
            val uri =
                android.media.RingtoneManager.getDefaultUri(android.media.RingtoneManager.TYPE_ALARM)
                    ?: android.media.RingtoneManager.getDefaultUri(android.media.RingtoneManager.TYPE_NOTIFICATION)

            alarmPlayer = MediaPlayer().apply {
                setDataSource(applicationContext, uri)
                setAudioStreamType(AudioManager.STREAM_ALARM)
                isLooping = true
                prepare()
                start()
            }
        }.onFailure {
            val msg = "Не удалось включить сирену: ${it.message}"
            serviceStatus.value = msg
            P2pLog.e("SERVICE", msg, it)
        }
    }

    private fun stopAlarm() {
        runCatching {
            alarmPlayer?.stop()
            alarmPlayer?.release()
        }
        alarmPlayer = null
    }

    private fun buildNotification(text: String): Notification {
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle("MashEmergency Mesh")
            .setContentText(text)
            .setOngoing(true)
            .setSilent(false)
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
        private const val WATCHDOG_INTERVAL_MS = 30_000L
        private const val WATCHDOG_DISCOVER_MS = 45_000L

        const val ACTION_START = "com.example.MashEmergency.action.START_MESH"
        const val ACTION_STOP = "com.example.MashEmergency.action.STOP_MESH"
        const val ACTION_STOP_ALARM = "com.example.MashEmergency.action.STOP_ALARM"
        const val ACTION_MANUAL_DISCOVER = "com.example.MashEmergency.action.MANUAL_DISCOVER"
        const val ACTION_MANUAL_CONNECT = "com.example.MashEmergency.action.MANUAL_CONNECT"
        const val ACTION_MANUAL_CREATE_GROUP = "com.example.MashEmergency.action.MANUAL_CREATE_GROUP"
        const val ACTION_MANUAL_RELAY_GROUP = "com.example.MashEmergency.action.MANUAL_RELAY_GROUP"
        const val ACTION_MANUAL_DISCONNECT = "com.example.MashEmergency.action.MANUAL_DISCONNECT"
        const val ACTION_LOCAL_RESPONSE_ADDED = "com.example.MashEmergency.action.LOCAL_RESPONSE_ADDED"
        const val ACTION_LOCAL_ALERT_ADDED = "com.example.MashEmergency.action.LOCAL_ALERT_ADDED"
        const val EXTRA_PEER_ADDRESS = "peerAddress"
        const val EXTRA_RESPONSE_ID = "responseId"
        const val EXTRA_ALERT_JSON = "alertJson"

        val latestAlertEvent = MutableSharedFlow<AlertMessage>(extraBufferCapacity = 1)
        val latestAlertState = MutableStateFlow<AlertMessage?>(null)
        val latestTransferStatus = MutableStateFlow<TransferStatus?>(null)
        val serviceStatus = MutableStateFlow("Сервис не запущен")
        val meshUiState = MutableStateFlow(P2pUiState())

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

        fun stopAlarm(context: Context) {
            val intent = Intent(context, MeshForegroundService::class.java).apply {
                action = ACTION_STOP_ALARM
            }
            context.startService(intent)
        }

        fun discoverPeers(context: Context) {
            sendAction(context, ACTION_MANUAL_DISCOVER)
        }

        fun connectPeer(context: Context, peerAddress: String) {
            val intent = Intent(context, MeshForegroundService::class.java).apply {
                action = ACTION_MANUAL_CONNECT
                putExtra(EXTRA_PEER_ADDRESS, peerAddress)
            }
            startServiceCompat(context, intent)
        }

        fun createGroup(context: Context) {
            sendAction(context, ACTION_MANUAL_CREATE_GROUP)
        }

        fun relayGroup(context: Context) {
            sendAction(context, ACTION_MANUAL_RELAY_GROUP)
        }

        fun disconnectPeer(context: Context) {
            sendAction(context, ACTION_MANUAL_DISCONNECT)
        }

        fun notifyLocalResponseAdded(context: Context, responseId: String) {
            val intent = Intent(context, MeshForegroundService::class.java).apply {
                action = ACTION_LOCAL_RESPONSE_ADDED
                putExtra(EXTRA_RESPONSE_ID, responseId)
            }
            startServiceCompat(context, intent)
        }

        fun notifyLocalAlertAdded(context: Context, alert: AlertMessage) {
            val intent = Intent(context, MeshForegroundService::class.java).apply {
                action = ACTION_LOCAL_ALERT_ADDED
                putExtra(EXTRA_ALERT_JSON, alert.toJsonObject().toString())
            }
            startServiceCompat(context, intent)
        }

        private fun sendAction(context: Context, actionName: String) {
            val intent = Intent(context, MeshForegroundService::class.java).apply {
                action = actionName
            }
            startServiceCompat(context, intent)
        }

        private fun startServiceCompat(context: Context, intent: Intent) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }
    }
}
