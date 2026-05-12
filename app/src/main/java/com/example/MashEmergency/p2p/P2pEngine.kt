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
import kotlinx.coroutines.launch

class P2pEngine(
    private val context: Context,
    private val deviceId: String,
    private val store: AlertStore,
    private val controller: WiFiDirectController,
    private val onStatusChanged: (String) -> Unit = {},
    private val onNewAlertReceived: (AlertMessage) -> Unit = {},
    private val onTransferStatus: (TransferStatus) -> Unit = {}
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    private var loopJob: Job? = null
    private var goServerJob: Job? = null
    private var clientSyncJob: Job? = null

    private var running = false

    private var burstModeUntil = 0L
    private var hasPendingRelay = false
    private var pendingRelayMessageId: String? = null
    private var lastSeenNewestId: String? = null

    private var lastDiscoverAt = 0L
    private var lastConnectAt = 0L
    private var lastSyncAt = 0L
    private var lastBusyAt = 0L
    private var lastDisconnectAt = 0L

    private var lastNotifiedMessageId: String? = null
    private var nextPeerIndex = 0
    private var currentTargetPeerAddress: String? = null

    private val passiveDiscoverIntervalMs = 30_000L
    private val activeDiscoverIntervalMs = 7_000L
    private val connectCooldownMs = 12_000L
    private val syncCooldownMs = 8_000L
    private val connectTimeoutMs = 15_000L
    private val busyBackoffMs = 15_000L

    // обычное удержание соединения после sync
    private val normalPostSyncHoldMs = 12_000L

    // если получили НОВУЮ тревогу — быстро освобождаем канал
    private val relayPostSyncHoldMs = 2_000L

    private val disconnectCooldownMs = 5_000L
    private val burstDurationMs = 45_000L

    fun start() {
        if (running) return
        running = true

        P2pLog.d("ENGINE", "start()")
        onStatusChanged("P2P engine started")

        loopJob = scope.launch {
            while (running) {
                try {
                    tick()
                } catch (e: Exception) {
                    P2pLog.e("ENGINE", "tick error", e)
                    onStatusChanged("P2P engine error: ${e.javaClass.simpleName}: ${e.message}")
                }
                delay(2000)
            }
        }
    }

    fun stop() {
        P2pLog.d("ENGINE", "stop()")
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
     * Вызывать только когда узел реально получил НОВУЮ тревогу
     * и теперь должен ретранслировать её дальше.
     */
    fun onSeedAlertAdded() {
        val newest = store.all().firstOrNull() ?: return
        markRelayNeeded(newest, "onSeedAlertAdded")
    }

    /**
     * Вызывать после загрузки старых тревог из БД,
     * чтобы они не запускали ретрансляцию.
     */
    fun markExistingAlertsAsSeen() {
        val newest = store.all().firstOrNull()
        lastSeenNewestId = newest?.messageId
        hasPendingRelay = false
        pendingRelayMessageId = null
        P2pLog.d("ENGINE", "markExistingAlertsAsSeen newest=${newest?.messageId?.take(8)}")
    }

    private suspend fun tick() {
        val state = controller.state.value
        val now = System.currentTimeMillis()

        if (controller.isConnectionAttemptTimedOut(connectTimeoutMs)) {
            P2pLog.d("ENGINE", "connection attempt timed out -> reset")
            runCatching { controller.resetStuckConnectionAttempt() }
                .onFailure { P2pLog.e("ENGINE", "resetStuckConnectionAttempt failed", it) }
            currentTargetPeerAddress = null
            lastBusyAt = now
            return
        }

        if (controller.lastFailureWasBusy()) {
            if (now - lastBusyAt < busyBackoffMs) {
                P2pLog.d("ENGINE", "busy backoff active")
                return
            }
        }

        if (state.connected) {
            if (state.isGroupOwner) {
                maybeRunGoServer(state)
            } else {
                maybeRunClientSync(state)
            }
            return
        }

        if (state.connecting) {
            P2pLog.d("ENGINE", "tick: waiting for connect to finish")
            return
        }

        val discoverInterval = if (hasPendingRelay || now < burstModeUntil) {
            activeDiscoverIntervalMs
        } else {
            passiveDiscoverIntervalMs
        }

        if (state.peers.isEmpty()) {
            if (now - lastDiscoverAt >= discoverInterval && now - lastBusyAt >= busyBackoffMs) {
                lastDiscoverAt = now
                P2pLog.d(
                    "ENGINE",
                    "discover() peers=0 connected=false activeRelay=$hasPendingRelay"
                )
                runCatching { controller.discover() }
                    .onFailure {
                        P2pLog.e("ENGINE", "discover failed", it)
                        onStatusChanged("Wi-Fi Direct discover error: ${it.message}")
                    }
            }
            return
        }

        if (!hasPendingRelay) {
            P2pLog.d("ENGINE", "passive mode: peers visible, but no pending relay")
            return
        }

        if (now - lastConnectAt < connectCooldownMs) {
            P2pLog.d("ENGINE", "connect cooldown active")
            return
        }

        if (now - lastDisconnectAt < disconnectCooldownMs) {
            P2pLog.d("ENGINE", "post-disconnect cooldown active")
            return
        }

        if (now - lastBusyAt < busyBackoffMs) {
            P2pLog.d("ENGINE", "post-busy cooldown active")
            return
        }

        val peer = chooseNextPeer(state)
        if (peer == null) {
            P2pLog.d("ENGINE", "no peer selected")
            return
        }

        currentTargetPeerAddress = peer.address
        lastConnectAt = now

        P2pLog.d("ENGINE", "connect() -> peer=${peer.name} ${peer.address}")
        onStatusChanged("Wi-Fi Direct: подключаюсь к ${peer.name}")

        runCatching { controller.connect(peer.address) }
            .onFailure {
                P2pLog.e("ENGINE", "connect failed", it)
                onStatusChanged("Wi-Fi Direct connect error: ${it.message}")
            }
    }

    private fun chooseNextPeer(state: P2pUiState): PeerUi? {
        if (state.peers.isEmpty()) return null

        val sorted = state.peers.sortedBy { it.name.lowercase() }

        currentTargetPeerAddress?.let { currentTarget ->
            val same = sorted.firstOrNull { it.address == currentTarget }
            if (same != null) return same
        }

        val peer = sorted[nextPeerIndex % sorted.size]
        nextPeerIndex++
        return peer
    }

    private fun maybeRunGoServer(state: P2pUiState) {
        val now = System.currentTimeMillis()
        if (goServerJob?.isActive == true) return
        if (now - lastSyncAt < syncCooldownMs) return

        lastSyncAt = now

        goServerJob = scope.launch(Dispatchers.IO) {
            val beforeNewestId = store.all().firstOrNull()?.messageId
            val beforeCount = store.all().size
            val startedAt = System.currentTimeMillis()

            P2pLog.d(
                "SYNC",
                "GO sync start, peer=${state.connectedPeerName}, alertsBefore=$beforeCount relay=$hasPendingRelay"
            )
            onStatusChanged("Wi-Fi Direct: GO ждёт клиента...")

            try {
                val session = P2pSession(
                    deviceId = deviceId,
                    store = store
                )
                WiFiDirectTcpBridge.syncAsGo(session)

                val syncDuration = System.currentTimeMillis() - startedAt
                val afterCount = store.all().size
                val newest = store.all().firstOrNull()
                val peerName = state.connectedPeerName ?: "Unknown peer"

                P2pLog.d(
                    "SYNC",
                    "GO sync end, peer=$peerName, alertsAfter=$afterCount, duration=$syncDuration"
                )

                var receivedNewAlert = false

                if (afterCount > beforeCount && newest != null && newest.messageId != beforeNewestId) {
                    receivedNewAlert = true
                    markRelayNeeded(newest, "GO sync received")
                    notifyNewAlert(newest)

                    onTransferStatus(
                        TransferStatus(
                            direction = "RECEIVED",
                            peerName = peerName,
                            alertIdShort = newest.messageId.take(8),
                            originalSenderId = newest.senderDeviceId,
                            endToEndDelayMs = System.currentTimeMillis() - newest.timestampUtc,
                            syncDurationMs = syncDuration,
                            transferredCount = afterCount - beforeCount
                        )
                    )

                    onStatusChanged("Wi-Fi Direct: GO sync OK, новых тревог +${afterCount - beforeCount}")
                } else {
                    onStatusChanged("Wi-Fi Direct: GO sync OK")

                    if (hasPendingRelay) {
                        P2pLog.d("ENGINE", "pending relay considered delivered on GO side")
                        clearPendingRelay()
                    }
                }

                scheduleDisconnectAfterHold(
                    reason = "GO sync complete",
                    fast = receivedNewAlert
                )
            } catch (e: Exception) {
                P2pLog.e("SYNC", "GO sync error", e)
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
            val startedAt = System.currentTimeMillis()

            P2pLog.d(
                "SYNC",
                "CLIENT sync start, peer=${state.connectedPeerName}, alertsBefore=$beforeCount relay=$hasPendingRelay"
            )
            onStatusChanged("Wi-Fi Direct: клиент синхронизируется с GO...")

            try {
                val session = P2pSession(
                    deviceId = deviceId,
                    store = store
                )
                WiFiDirectTcpBridge.syncAsClient(goIp, session)

                val syncDuration = System.currentTimeMillis() - startedAt
                val afterCount = store.all().size
                val newest = store.all().firstOrNull()
                val peerName = state.connectedPeerName ?: "Unknown peer"

                P2pLog.d(
                    "SYNC",
                    "CLIENT sync end, peer=$peerName, alertsAfter=$afterCount, duration=$syncDuration"
                )

                var receivedNewAlert = false

                if (afterCount > beforeCount && newest != null && newest.messageId != beforeNewestId) {
                    receivedNewAlert = true
                    markRelayNeeded(newest, "CLIENT sync received")
                    notifyNewAlert(newest)

                    onTransferStatus(
                        TransferStatus(
                            direction = "RECEIVED",
                            peerName = peerName,
                            alertIdShort = newest.messageId.take(8),
                            originalSenderId = newest.senderDeviceId,
                            endToEndDelayMs = System.currentTimeMillis() - newest.timestampUtc,
                            syncDurationMs = syncDuration,
                            transferredCount = afterCount - beforeCount
                        )
                    )

                    onStatusChanged("Wi-Fi Direct: клиент sync OK, новых тревог +${afterCount - beforeCount}")
                } else {
                    onStatusChanged("Wi-Fi Direct: клиент sync OK")

                    if (hasPendingRelay) {
                        P2pLog.d("ENGINE", "pending relay considered delivered on CLIENT side")
                        clearPendingRelay()
                    }
                }

                scheduleDisconnectAfterHold(
                    reason = "CLIENT sync complete",
                    fast = receivedNewAlert
                )
            } catch (e: Exception) {
                P2pLog.e("SYNC", "CLIENT sync error", e)
                onStatusChanged("Wi-Fi Direct client error: ${e.javaClass.simpleName}: ${e.message}")
            }
        }
    }

    private fun scheduleDisconnectAfterHold(reason: String, fast: Boolean) {
        scope.launch {
            val holdMs = if (fast) relayPostSyncHoldMs else normalPostSyncHoldMs
            P2pLog.d("ENGINE", "holding connection before disconnect, reason=$reason, holdMs=$holdMs")
            delay(holdMs)

            val state = controller.state.value
            if (!state.connected) return@launch
            if (System.currentTimeMillis() - lastDisconnectAt < disconnectCooldownMs) return@launch

            lastDisconnectAt = System.currentTimeMillis()
            currentTargetPeerAddress = null

            P2pLog.d("ENGINE", "disconnectAfterHold() reason=$reason")

            runCatching { controller.disconnect() }
                .onFailure { P2pLog.e("ENGINE", "disconnect failed", it) }
        }
    }

    private fun markRelayNeeded(alert: AlertMessage, source: String) {
        val isNewForThisNode = lastSeenNewestId != alert.messageId
        lastSeenNewestId = alert.messageId

        if (isNewForThisNode) {
            hasPendingRelay = true
            pendingRelayMessageId = alert.messageId
            burstModeUntil = System.currentTimeMillis() + burstDurationMs
            P2pLog.d(
                "ENGINE",
                "markRelayNeeded source=$source id=${alert.messageId.take(8)}"
            )
        } else {
            P2pLog.d(
                "ENGINE",
                "markRelayNeeded skipped as already seen source=$source id=${alert.messageId.take(8)}"
            )
        }
    }

    private fun clearPendingRelay() {
        P2pLog.d(
            "ENGINE",
            "clearPendingRelay id=${pendingRelayMessageId?.take(8)}"
        )
        hasPendingRelay = false
        pendingRelayMessageId = null
    }

    private fun notifyNewAlert(alert: AlertMessage) {
        if (alert.messageId == lastNotifiedMessageId) return
        lastNotifiedMessageId = alert.messageId

        P2pLog.d(
            "ENGINE",
            "notifyNewAlert id=${alert.messageId.take(8)} sender=${alert.senderDeviceId} ts=${alert.timestampUtc}"
        )

        onNewAlertReceived(alert)
    }
}