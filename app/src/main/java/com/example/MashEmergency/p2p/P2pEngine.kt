package com.example.MashEmergency.p2p

import android.content.Context
import com.example.MashEmergency.data.AlertStore
import com.example.MashEmergency.domain.AlertMessage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

class P2pEngine(
    private val context: Context,
    private val deviceId: String,
    private val store: AlertStore,
    private val controller: WiFiDirectController,
    private val onStatusChanged: (String) -> Unit = {},
    private val onNewAlertReceived: (AlertMessage) -> Unit = {}
) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    private var loopJob: Job? = null
    private var goServerJob: Job? = null
    private var clientSyncJob: Job? = null

    private var running = false
    private var burstModeUntil = 0L

    private var lastDiscoverAt = 0L
    private var lastConnectAt = 0L
    private var lastSyncAt = 0L

    private var lastNotifiedMessageId: String? = null

    // интервалы
    private val normalDiscoverIntervalMs = 12_000L
    private val burstDiscoverIntervalMs = 4_000L
    private val connectCooldownMs = 8_000L
    private val syncCooldownMs = 5_000L
    private val burstDurationMs = 45_000L

    fun start() {
        if (running) return
        running = true

        onStatusChanged("P2P engine started")

        loopJob = scope.launch {
            while (running) {
                try {
                    tick()
                } catch (e: Exception) {
                    onStatusChanged("P2P engine error: ${e.javaClass.simpleName}: ${e.message}")
                }
                delay(2000)
            }
        }
    }

    fun stop() {
        running = false
        loopJob?.cancel()
        goServerJob?.cancel()
        clientSyncJob?.cancel()
        loopJob = null
        goServerJob = null
        clientSyncJob = null
        scope.cancel()
    }

    /**
     * Вызывать, когда устройство только что получило новую тревогу с сервера
     * или локально создало её как seed.
     */
    fun onSeedAlertAdded() {
        burstModeUntil = System.currentTimeMillis() + burstDurationMs
        onStatusChanged("P2P burst mode: ищу соседние устройства для передачи тревоги")
    }

    private suspend fun tick() {
        val state = controller.state.value
        val now = System.currentTimeMillis()

        // Если только что появилась тревога и мы ещё никого не нашли — ищем чаще
        val discoverInterval = if (now < burstModeUntil) {
            burstDiscoverIntervalMs
        } else {
            normalDiscoverIntervalMs
        }

        if (!state.connected) {
            // 1) Периодический поиск соседей
            if (now - lastDiscoverAt >= discoverInterval) {
                lastDiscoverAt = now
                runCatching { controller.discover() }
                    .onFailure {
                        onStatusChanged("Wi-Fi Direct discover error: ${it.message}")
                    }
            }

            // 2) Если peers уже найдены — пробуем подключиться к первому
            if (state.peers.isNotEmpty() && now - lastConnectAt >= connectCooldownMs) {
                lastConnectAt = now
                val peer = state.peers.first()
                onStatusChanged("Wi-Fi Direct: подключаюсь к ${peer.name}")
                runCatching { controller.connect(peer.address) }
                    .onFailure {
                        onStatusChanged("Wi-Fi Direct connect error: ${it.message}")
                    }
            }

            return
        }

        // Если connected:
        if (state.isGroupOwner) {
            maybeRunGoServer(state)
        } else {
            maybeRunClientSync(state)
        }
    }

    private fun maybeRunGoServer(state: P2pUiState) {
        val now = System.currentTimeMillis()
        if (goServerJob?.isActive == true) return
        if (now - lastSyncAt < syncCooldownMs) return

        lastSyncAt = now

        goServerJob = scope.launch(Dispatchers.IO) {
            val beforeNewestId = store.all().firstOrNull()?.messageId
            val beforeCount = store.all().size

            onStatusChanged("Wi-Fi Direct: GO ждёт клиента...")

            try {
                val session = P2pSession(
                    deviceId = deviceId,
                    store = store
                )
                WiFiDirectTcpBridge.syncAsGo(session)

                val afterCount = store.all().size
                val newest = store.all().firstOrNull()

                if (afterCount > beforeCount && newest != null && newest.messageId != beforeNewestId) {
                    notifyNewAlert(newest)
                    onStatusChanged("Wi-Fi Direct: GO sync OK, новых тревог +${afterCount - beforeCount}")
                } else {
                    onStatusChanged("Wi-Fi Direct: GO sync OK")
                }
            } catch (e: Exception) {
                onStatusChanged("Wi-Fi Direct GO error: ${e.javaClass.simpleName}: ${e.message}")
            }
        }
    }

    private fun maybeRunClientSync(state: P2pUiState) {
        val goIp = state.groupOwnerAddress ?: return
        val now = System.currentTimeMillis()
        if (clientSyncJob?.isActive == true) return
        if (now - lastSyncAt < syncCooldownMs) return

        lastSyncAt = now

        clientSyncJob = scope.launch(Dispatchers.IO) {
            val beforeNewestId = store.all().firstOrNull()?.messageId
            val beforeCount = store.all().size

            onStatusChanged("Wi-Fi Direct: клиент синхронизируется с GO...")

            try {
                val session = P2pSession(
                    deviceId = deviceId,
                    store = store
                )
                WiFiDirectTcpBridge.syncAsClient(goIp, session)

                val afterCount = store.all().size
                val newest = store.all().firstOrNull()

                if (afterCount > beforeCount && newest != null && newest.messageId != beforeNewestId) {
                    notifyNewAlert(newest)
                    onStatusChanged("Wi-Fi Direct: клиент sync OK, новых тревог +${afterCount - beforeCount}")
                } else {
                    onStatusChanged("Wi-Fi Direct: клиент sync OK")
                }
            } catch (e: Exception) {
                onStatusChanged("Wi-Fi Direct client error: ${e.javaClass.simpleName}: ${e.message}")
            }
        }
    }

    private fun notifyNewAlert(alert: AlertMessage) {
        if (alert.messageId == lastNotifiedMessageId) return
        lastNotifiedMessageId = alert.messageId
        onNewAlertReceived(alert)
    }
}