package com.example.MashEmergency.p2p

import android.content.Context
import com.example.MashEmergency.data.AlertResponseStore
import com.example.MashEmergency.data.AlertStore
import com.example.MashEmergency.domain.AlertMessage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.random.Random

class P2pEngine(
    private val responseStore: AlertResponseStore,
    private val context: Context,
    private val deviceId: String,
    private val store: AlertStore,
    private val controller: WiFiDirectController,
    private val onStatusChanged: (String) -> Unit = {},
    private val onNewAlertReceived: (AlertMessage) -> Unit = {},
    private val onTransferStatus: (TransferStatus) -> Unit = {}
) {
    @Suppress("unused")
    private val appContext = context.applicationContext

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    private var loopJob: Job? = null
    private var goServerJob: Job? = null
    private var clientSyncJob: Job? = null
    private var disconnectJob: Job? = null

    private var running = false

    // Relay state: intentionally close to the first mesh version.
    private var hasPendingRelay = false
    private var hasPendingResponseRelay = false
    private var pendingRelayMessageId: String? = null
    private var lastSeenNewestId: String? = null
    private var lastNotifiedMessageId: String? = null

    // Timing.
    private var burstModeUntil = 0L
    private var lastDiscoverAt = 0L
    private var lastConnectAt = 0L
    private var lastSyncAt = 0L
    private var lastBusyUntil = 0L
    private var lastDisconnectAt = 0L
    private var nextBackgroundGossipAt = 0L
    private var highPriorityGoUntil = 0L

    // Targeting.
    private var nextPeerIndex = 0
    private var currentTargetPeerAddress: String? = null

    private val passiveDiscoverIntervalMs = 10_000L
    private val activeDiscoverIntervalMs = 4_000L
    private val activeConnectCooldownMs = 8_000L
    private val syncCooldownMs = 5_000L
    private val connectTimeoutMs = 12_000L

    private val busyBackoffBaseMs = 10_000L
    private val busyBackoffJitterMs = 6_000L
    private val connectFailureBackoffBaseMs = 5_000L
    private val connectFailureBackoffJitterMs = 4_000L
    private val initialBackgroundGossipBaseMs = 8_000L
    private val initialBackgroundGossipJitterMs = 8_000L
    private val backgroundGossipBaseMs = 20_000L
    private val backgroundGossipJitterMs = 20_000L

    private val fastDisconnectAfterReceiveMs = 1_000L
    private val normalPostSyncHoldMs = 8_000L
    private val disconnectCooldownMs = 4_000L
    private val burstDurationMs = 45_000L
    private val urgentGoIntentDurationMs = 20_000L

    fun start() {
        if (running) return
        running = true

        P2pLog.d("ENGINE", "start() old automatic mesh logic")
        onStatusChanged("P2P engine started")

        loopJob = scope.launch {
            scheduleNextBackgroundGossip(
                now = System.currentTimeMillis(),
                reason = "start",
                baseMs = initialBackgroundGossipBaseMs,
                jitterMs = initialBackgroundGossipJitterMs
            )

            runCatching { controller.discover() }
                .onFailure { P2pLog.e("ENGINE", "initial discover failed", it) }

            while (running) {
                try {
                    tick()
                } catch (e: Exception) {
                    P2pLog.e("ENGINE", "tick error", e)
                    onStatusChanged("P2P engine error: ${e.javaClass.simpleName}: ${e.message}")
                }
                delay(1500)
            }
        }
    }

    fun stop() {
        P2pLog.d("ENGINE", "stop()")
        running = false
        loopJob?.cancel()
        goServerJob?.cancel()
        clientSyncJob?.cancel()
        disconnectJob?.cancel()
        loopJob = null
        goServerJob = null
        clientSyncJob = null
        disconnectJob = null
        scope.cancel()
    }

    fun manualDiscover() {
        scope.launch {
            lastDiscoverAt = System.currentTimeMillis()
            lastBusyUntil = 0L
            P2pLog.d("ENGINE", "manual discover()")
            onStatusChanged("Wi-Fi Direct: manual search")

            runCatching { controller.discover() }
                .onFailure {
                    P2pLog.e("ENGINE", "manual discover failed", it)
                    onStatusChanged("Wi-Fi Direct manual search error: ${it.message}")
                }
        }
    }

    fun manualConnect(peerAddress: String) {
        scope.launch {
            val state = controller.state.value
            val peer = state.peers.firstOrNull { it.address == peerAddress } ?: run {
                P2pLog.d("ENGINE", "manual connect skipped: peer not found for $peerAddress")
                onStatusChanged("Wi-Fi Direct: peer not found")
                return@launch
            }

            lastBusyUntil = 0L
            lastConnectAt = 0L
            lastDisconnectAt = 0L

            P2pLog.d("ENGINE", "manual connect requested -> ${peer.name} ${peer.address}")
            connectToPeer(peer, System.currentTimeMillis(), "manual connect")
        }
    }

    fun manualDisconnect() {
        scope.launch {
            P2pLog.d("ENGINE", "manual disconnect()")
            currentTargetPeerAddress = null
            lastBusyUntil = 0L
            disconnectJob?.cancel()
            runCatching { controller.disconnect() }
                .onFailure { P2pLog.e("ENGINE", "manual disconnect failed", it) }
        }
    }

    fun manualCreateGroup() {
        scope.launch {
            P2pLog.d("ENGINE", "manual createGroup()")
            lastBusyUntil = 0L
            lastConnectAt = 0L
            lastDisconnectAt = 0L
            onStatusChanged("Wi-Fi Direct: create group")
            runCatching { controller.createGroup() }
                .onFailure {
                    P2pLog.e("ENGINE", "manual createGroup failed", it)
                    onStatusChanged("Wi-Fi Direct create group error: ${it.message}")
                }
        }
    }

    fun manualRelayGroup() {
        manualCreateGroup()
    }

    fun onSeedAlertAdded() {
        val newest = store.all().firstOrNull() ?: return
        markRelayNeeded(newest, "onSeedAlertAdded")
    }

    fun onSeedAlertsAdded(alerts: List<AlertMessage>) {
        val newestAdded = alerts.maxByOrNull { it.timestampUtc } ?: return
        markRelayNeeded(newestAdded, "onSeedAlertsAdded")
    }

    fun onLocalResponseAdded(responseId: String) {
        val now = System.currentTimeMillis()
        hasPendingResponseRelay = true
        burstModeUntil = now + burstDurationMs
        highPriorityGoUntil = now + urgentGoIntentDurationMs
        P2pLog.d("ENGINE", "markResponseRelayNeeded id=${responseId.take(8)}")
    }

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
        val shouldRelay = hasPendingRelay || hasPendingResponseRelay

        if (shouldRelay && now > burstModeUntil) {
            P2pLog.d("ENGINE", "burst mode expired -> clearPendingRelay()")
            clearPendingRelay()
        }

        if (controller.isConnectionAttemptTimedOut(connectTimeoutMs)) {
            P2pLog.d("ENGINE", "connection attempt timed out -> reset")
            runCatching { controller.resetStuckConnectionAttempt() }
                .onFailure { P2pLog.e("ENGINE", "resetStuckConnectionAttempt failed", it) }
            currentTargetPeerAddress = null
            setBusyBackoff(now, "connect-timeout")
            return
        }

        if (now < lastBusyUntil) {
            P2pLog.d("ENGINE", "busy backoff active until=$lastBusyUntil")
            return
        }

        val failureReason = controller.consumeConnectionFailureReason()
        if (failureReason != null) {
            if (failureReason == 2) {
                setBusyBackoff(now, "consumeBusyFailure")
            } else {
                currentTargetPeerAddress = null
                setConnectFailureBackoff(now, "connectFailure=$failureReason")
            }
            return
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

        if (!shouldRelay) {
            maybeRunBackgroundGossip(state, now)
            return
        }

        if (state.peers.isEmpty()) {
            if (now - lastDiscoverAt >= activeDiscoverIntervalMs) {
                lastDiscoverAt = now
                P2pLog.d("ENGINE", "active relay: peers empty -> discover()")
                runCatching { controller.discover() }
                    .onFailure {
                        P2pLog.e("ENGINE", "discover failed", it)
                        onStatusChanged("Wi-Fi Direct discover error: ${it.message}")
                    }
            } else {
                P2pLog.d("ENGINE", "active relay: peers empty, waiting next discover window")
            }
            return
        }

        if (now - lastConnectAt < activeConnectCooldownMs) {
            P2pLog.d("ENGINE", "connect cooldown active")
            return
        }

        if (now - lastDisconnectAt < disconnectCooldownMs) {
            P2pLog.d("ENGINE", "post-disconnect cooldown active")
            return
        }

        val peer = chooseNextPeer(state) ?: run {
            P2pLog.d("ENGINE", "no peer selected")
            return
        }

        val urgentGoIntentActive = now < highPriorityGoUntil
        val goIntent = if (urgentGoIntentActive) {
            15
        } else {
            randomBackgroundGoIntent()
        }
        val reason = if (urgentGoIntentActive) "active relay urgent" else "active relay"

        connectToPeer(peer, now, reason, goIntent)
    }

    private fun maybeRunBackgroundGossip(state: P2pUiState, now: Long) {
        var startedDiscover = false

        if (now - lastDiscoverAt >= passiveDiscoverIntervalMs) {
            lastDiscoverAt = now
            startedDiscover = true
            P2pLog.d("ENGINE", "passive auto-discover()")
            runCatching { controller.discover() }
                .onFailure { P2pLog.e("ENGINE", "passive discover failed", it) }
        }

        if (startedDiscover) {
            P2pLog.d("ENGINE", "background gossip waits for fresh discovery result")
            return
        }

        if (state.peers.isEmpty()) {
            P2pLog.d("ENGINE", "passive mode: waiting next discover/gossip window")
            return
        }

        if (nextBackgroundGossipAt == 0L) {
            scheduleNextBackgroundGossip(now, "init")
        }

        if (now < nextBackgroundGossipAt) {
            P2pLog.d("ENGINE", "background gossip waiting until=$nextBackgroundGossipAt")
            return
        }

        if (now - lastConnectAt < activeConnectCooldownMs) {
            P2pLog.d("ENGINE", "background gossip connect cooldown active")
            return
        }

        if (now - lastDisconnectAt < disconnectCooldownMs) {
            P2pLog.d("ENGINE", "background gossip post-disconnect cooldown active")
            return
        }

        val peer = chooseNextPeer(state) ?: run {
            P2pLog.d("ENGINE", "background gossip: no peer selected")
            return
        }

        val goIntent = randomBackgroundGoIntent()
        scheduleNextBackgroundGossip(now, "attempt")
        connectToPeer(peer, now, "background gossip", goIntent)
    }

    private fun connectToPeer(
        peer: PeerUi,
        now: Long,
        reason: String,
        groupOwnerIntent: Int? = null
    ) {
        currentTargetPeerAddress = peer.address
        lastConnectAt = now

        val intentText = groupOwnerIntent?.let { " goIntent=$it" }.orEmpty()
        P2pLog.d("ENGINE", "connect() reason=$reason$intentText -> peer=${peer.name} ${peer.address}")
        onStatusChanged("Wi-Fi Direct: подключаюсь к ${peer.name}")

        runCatching { controller.connect(peer.address, groupOwnerIntent) }
            .onFailure {
                P2pLog.e("ENGINE", "connect failed", it)
                currentTargetPeerAddress = null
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
        if (disconnectJob?.isActive == true) return
        if (now - lastSyncAt < syncCooldownMs) return

        lastSyncAt = now

        goServerJob = scope.launch(Dispatchers.IO) {
            val beforeIds = store.getKnownIds().toSet()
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
                    store = store,
                    responseStore = responseStore
                )
                val completedClients = WiFiDirectTcpBridge.syncAsGo(session)

                val syncDuration = System.currentTimeMillis() - startedAt
                val afterCount = store.all().size
                val newlyReceivedAlerts = store.all().filter { it.messageId !in beforeIds }
                val newestReceived = newlyReceivedAlerts.maxByOrNull { it.timestampUtc }
                val peerName = state.connectedPeerName ?: "Unknown peer"

                P2pLog.d(
                    "SYNC",
                    "GO sync end, peer=$peerName, completed=$completedClients, alertsAfter=$afterCount, duration=$syncDuration"
                )

                if (completedClients == 0) {
                    P2pLog.d("SYNC", "GO sync no TCP clients, keep pending relay")
                    onStatusChanged("Wi-Fi Direct: GO sync without TCP client")
                    scheduleDisconnectAfterHold(
                        reason = "GO sync no TCP client",
                        holdMs = fastDisconnectAfterReceiveMs
                    )
                    return@launch
                }

                val receivedNewAlert = newestReceived != null
                if (newestReceived != null) {
                    markRelayNeeded(newestReceived, "GO sync received")
                    notifyNewAlert(newestReceived)

                    onTransferStatus(
                        TransferStatus(
                            direction = "RECEIVED",
                            peerName = peerName,
                            alertIdShort = newestReceived.messageId.take(8),
                            originalSenderId = newestReceived.senderDeviceId,
                            endToEndDelayMs = System.currentTimeMillis() - newestReceived.timestampUtc,
                            syncDurationMs = syncDuration,
                            transferredCount = newlyReceivedAlerts.size
                        )
                    )

                    onStatusChanged("Wi-Fi Direct: GO sync OK, новых тревог +${newlyReceivedAlerts.size}")
                } else {
                    onStatusChanged("Wi-Fi Direct: GO sync OK")

                    if (hasPendingRelay || hasPendingResponseRelay) {
                        P2pLog.d("ENGINE", "pending relay considered delivered on GO side")
                        clearPendingRelay()
                    }
                }

                scheduleDisconnectAfterHold(
                    reason = "GO sync complete",
                    holdMs = if (receivedNewAlert) fastDisconnectAfterReceiveMs else normalPostSyncHoldMs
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
        if (disconnectJob?.isActive == true) return
        if (now - lastSyncAt < syncCooldownMs) return

        lastSyncAt = now

        clientSyncJob = scope.launch(Dispatchers.IO) {
            val beforeIds = store.getKnownIds().toSet()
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
                    store = store,
                    responseStore = responseStore
                )
                WiFiDirectTcpBridge.syncAsClient(goIp, session)

                val syncDuration = System.currentTimeMillis() - startedAt
                val afterCount = store.all().size
                val newlyReceivedAlerts = store.all().filter { it.messageId !in beforeIds }
                val newestReceived = newlyReceivedAlerts.maxByOrNull { it.timestampUtc }
                val peerName = state.connectedPeerName ?: "Unknown peer"

                P2pLog.d(
                    "SYNC",
                    "CLIENT sync end, peer=$peerName, alertsAfter=$afterCount, duration=$syncDuration"
                )

                val receivedNewAlert = newestReceived != null
                if (newestReceived != null) {
                    markRelayNeeded(newestReceived, "CLIENT sync received")
                    notifyNewAlert(newestReceived)

                    onTransferStatus(
                        TransferStatus(
                            direction = "RECEIVED",
                            peerName = peerName,
                            alertIdShort = newestReceived.messageId.take(8),
                            originalSenderId = newestReceived.senderDeviceId,
                            endToEndDelayMs = System.currentTimeMillis() - newestReceived.timestampUtc,
                            syncDurationMs = syncDuration,
                            transferredCount = newlyReceivedAlerts.size
                        )
                    )

                    onStatusChanged("Wi-Fi Direct: клиент sync OK, новых тревог +${newlyReceivedAlerts.size}")
                } else {
                    onStatusChanged("Wi-Fi Direct: клиент sync OK")

                    if (hasPendingRelay || hasPendingResponseRelay) {
                        P2pLog.d("ENGINE", "pending relay considered delivered on CLIENT side")
                        clearPendingRelay()
                    }
                }

                scheduleDisconnectAfterHold(
                    reason = "CLIENT sync complete",
                    holdMs = if (receivedNewAlert) fastDisconnectAfterReceiveMs else normalPostSyncHoldMs
                )
            } catch (e: Exception) {
                P2pLog.e("SYNC", "CLIENT sync error", e)
                onStatusChanged("Wi-Fi Direct client error: ${e.javaClass.simpleName}: ${e.message}")
            }
        }
    }

    private fun scheduleDisconnectAfterHold(reason: String, holdMs: Long) {
        disconnectJob?.cancel()
        disconnectJob = scope.launch {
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

            scheduleNextBackgroundGossip(
                now = lastDisconnectAt,
                reason = "post-disconnect",
                baseMs = backgroundGossipBaseMs,
                jitterMs = backgroundGossipJitterMs
            )
        }
    }

    private fun markRelayNeeded(alert: AlertMessage, source: String) {
        val isNewForThisNode = lastSeenNewestId != alert.messageId
        lastSeenNewestId = alert.messageId

        if (isNewForThisNode) {
            val now = System.currentTimeMillis()
            hasPendingRelay = true
            pendingRelayMessageId = alert.messageId
            burstModeUntil = now + burstDurationMs
            highPriorityGoUntil = now + urgentGoIntentDurationMs
            P2pLog.d("ENGINE", "markRelayNeeded source=$source id=${alert.messageId.take(8)}")
        } else {
            P2pLog.d("ENGINE", "markRelayNeeded skipped source=$source id=${alert.messageId.take(8)}")
        }
    }

    private fun clearPendingRelay() {
        P2pLog.d("ENGINE", "clearPendingRelay id=${pendingRelayMessageId?.take(8)}")
        hasPendingRelay = false
        hasPendingResponseRelay = false
        pendingRelayMessageId = null
        highPriorityGoUntil = 0L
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

    private fun setBusyBackoff(now: Long, reason: String) {
        val jitter = Random.nextLong(0L, busyBackoffJitterMs + 1)
        lastBusyUntil = now + busyBackoffBaseMs + jitter
        P2pLog.d("ENGINE", "setBusyBackoff reason=$reason until=$lastBusyUntil")
    }

    private fun setConnectFailureBackoff(now: Long, reason: String) {
        val jitter = Random.nextLong(0L, connectFailureBackoffJitterMs + 1)
        lastBusyUntil = now + connectFailureBackoffBaseMs + jitter
        scheduleNextBackgroundGossip(
            now = now,
            reason = reason,
            baseMs = connectFailureBackoffBaseMs,
            jitterMs = connectFailureBackoffJitterMs
        )
        P2pLog.d("ENGINE", "setConnectFailureBackoff reason=$reason until=$lastBusyUntil")
    }

    private fun scheduleNextBackgroundGossip(
        now: Long,
        reason: String,
        baseMs: Long = backgroundGossipBaseMs,
        jitterMs: Long = backgroundGossipJitterMs
    ) {
        val delayMs = baseMs + Random.nextLong(0L, jitterMs + 1)
        nextBackgroundGossipAt = now + delayMs
        P2pLog.d(
            "ENGINE",
            "next background gossip reason=$reason at=$nextBackgroundGossipAt delay=$delayMs"
        )
    }

    private fun randomBackgroundGoIntent(): Int {
        return if (Random.nextBoolean()) 15 else 0
    }
}
