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
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    private var loopJob: Job? = null
    private var goServerJob: Job? = null
    private var clientSyncJob: Job? = null

    private var running = false
    private val automaticWifiDirectEnabled = true

    // relay-state
    private var hasPendingRelay = false
    private var pendingRelayMessageId: String? = null
    private var lastSeenNewestId: String? = null
    private var lastNotifiedMessageId: String? = null

    // timing
    private var burstModeUntil = 0L
    private var lastDiscoverAt = 0L
    private var lastConnectAt = 0L
    private var lastSyncAt = 0L
    private var lastBusyUntil = 0L
    private var lastDisconnectAt = 0L
    private var lastPassiveConnectAt = 0L
    private var connectedSinceAt = 0L
    private var disconnectHoldUntil = 0L
    private var manualGroupHoldUntil = 0L
    private var connectionEpoch = 0L

    // targeting
    private var nextPeerIndex = 0
    private var currentTargetPeerAddress: String? = null

    // peer-specific cooldowns
    private val recentPeerSuccessUntil = mutableMapOf<String, Long>()
    private val recentPeerFailUntil = mutableMapOf<String, Long>()

    // intervals
    private val passiveDiscoverIntervalMs = 15_000L
    private val passiveConnectIntervalMs = 20_000L
    private val activeDiscoverIntervalMs = 4_000L
    private val activeConnectCooldownMs = 6_000L
    private val syncCooldownMs = 5_000L
    private val connectTimeoutMs = 12_000L

    private val peerSuccessCooldownMs = 45_000L
    private val peerFailCooldownMs = 8_000L

    private val busyBackoffBaseMs = 6_000L
    private val busyBackoffJitterMs = 4_000L

    private val fastDisconnectAfterReceiveMs = 1_000L
    private val normalPostSyncHoldMs = 8_000L
    private val disconnectCooldownMs = 4_000L

    private val burstDurationMs = 180_000L
    private val postSyncFanoutMs = 180_000L
    private val activeGroupHoldMs = 45_000L

    // recovery
    private val clientPreTcpDelayMs = 1_200L
    private val connectedWatchdogMs = 30_000L

    private fun bumpConnectionEpoch(reason: String): Long {
        connectionEpoch += 1L
        P2pLog.d("ENGINE", "connectionEpoch=$connectionEpoch reason=$reason")
        return connectionEpoch
    }

    fun start() {
        if (running) return
        running = true

        P2pLog.d("ENGINE", "start() automatic mode: auto discover/connect enabled")
        onStatusChanged("P2P automatic mode: discovering and syncing")

        loopJob = scope.launch {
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
            val peer = state.peers.firstOrNull { it.address == peerAddress }
            if (peer == null) {
                P2pLog.d("ENGINE", "manual connect skipped: peer not found for $peerAddress")
                onStatusChanged("Wi-Fi Direct: peer not found")
                return@launch
            }

            recentPeerFailUntil.remove(peer.address)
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
            connectedSinceAt = 0L
            disconnectHoldUntil = 0L
            manualGroupHoldUntil = 0L
            lastBusyUntil = 0L
            bumpConnectionEpoch("manual-disconnect")
            runCatching { controller.disconnect() }
                .onFailure { P2pLog.e("ENGINE", "manual disconnect failed", it) }
        }
    }

    fun manualCreateGroup() {
        scope.launch {
            lastBusyUntil = 0L
            lastConnectAt = 0L
            lastDisconnectAt = 0L
            bumpConnectionEpoch("manual-create-group")
            manualGroupHoldUntil = System.currentTimeMillis() + 120_000L
            P2pLog.d("ENGINE", "manual createGroup() holdUntil=$manualGroupHoldUntil")
            onStatusChanged("Wi-Fi Direct: create group")

            runCatching { controller.createGroup() }
                .onFailure {
                    P2pLog.e("ENGINE", "manual createGroup failed", it)
                    onStatusChanged("Wi-Fi Direct create group error: ${it.message}")
                }
        }
    }

    fun manualRelayGroup() {
        scope.launch {
            P2pLog.d("ENGINE", "manual relay group: disconnect then createGroup()")
            onStatusChanged("Wi-Fi Direct: preparing relay group")

            currentTargetPeerAddress = null
            connectedSinceAt = 0L
            disconnectHoldUntil = 0L
            manualGroupHoldUntil = 0L
            lastBusyUntil = 0L
            lastConnectAt = 0L
            lastDisconnectAt = 0L
            bumpConnectionEpoch("manual-relay-disconnect")

            runCatching { controller.disconnect() }
                .onFailure { P2pLog.e("ENGINE", "manual relay disconnect failed", it) }

            delay(1_800L)

            bumpConnectionEpoch("manual-relay-create-group")
            manualGroupHoldUntil = System.currentTimeMillis() + 120_000L
            P2pLog.d("ENGINE", "manual relay createGroup() holdUntil=$manualGroupHoldUntil")
            onStatusChanged("Wi-Fi Direct: relay group")

            runCatching { controller.createGroup() }
                .onFailure {
                    P2pLog.e("ENGINE", "manual relay createGroup failed", it)
                    onStatusChanged("Wi-Fi Direct relay group error: ${it.message}")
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

    fun onSeedAlertAdded() {
        val newest = store.all().firstOrNull() ?: return
        markRelayNeeded(newest, "onSeedAlertAdded")
    }

    fun onSeedAlertsAdded(alerts: List<AlertMessage>) {
        val newestAdded = alerts.maxByOrNull { it.timestampUtc } ?: return
        markRelayNeeded(newestAdded, "onSeedAlertsAdded")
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
        val hasPendingResponses = responseStore.unsynced().isNotEmpty()

        if (hasPendingRelay && now > burstModeUntil) {
            P2pLog.d("ENGINE", "burst mode expired -> clearPendingRelay()")
            clearPendingRelay()
        }

        if (controller.isConnectionAttemptTimedOut(connectTimeoutMs)) {
            P2pLog.d("ENGINE", "connection attempt timed out -> reset")
            recoverFromBrokenSession("connect-timeout")
            return
        }

        if (state.connected) {
            if (connectedSinceAt == 0L) {
                connectedSinceAt = now
                bumpConnectionEpoch("connected")
                P2pLog.d("ENGINE", "connectedSinceAt initialized=$connectedSinceAt")
            } else if (
                !(state.isGroupOwner && now < manualGroupHoldUntil) &&
                now - connectedSinceAt > connectedWatchdogMs &&
                goServerJob?.isActive != true &&
                clientSyncJob?.isActive != true
            ) {
                P2pLog.d("ENGINE", "connected watchdog fired -> recovery")
                recoverFromBrokenSession("connected-watchdog")
                return
            }
        } else {
            connectedSinceAt = 0L
        }

        if (state.connected) {
            if (now < disconnectHoldUntil) {
                P2pLog.d("ENGINE", "post-sync hold active until=$disconnectHoldUntil")
                return
            }

            if (state.isGroupOwner) {
                maybeRunGoServer(state)
            } else {
                maybeRunClientSync(state)
            }
            return
        }

        if (now < lastBusyUntil) {
            P2pLog.d("ENGINE", "busy backoff active until=$lastBusyUntil")
            return
        }

        controller.consumeConnectionFailureReason()?.let { reason ->
            currentTargetPeerAddress?.let { markPeerFail(it) }
            currentTargetPeerAddress = null
            setBusyBackoff(now, "connectFailure=$reason")
            recoverFromBrokenSession("connect-failure-$reason")
            return
        }

        if (state.connecting) {
            P2pLog.d("ENGINE", "tick: waiting for connect to finish")
            return
        }

        if (!automaticWifiDirectEnabled) {
            return
        }

        if (!hasPendingRelay && !hasPendingResponses) {
            if (now - lastDiscoverAt >= passiveDiscoverIntervalMs) {
                lastDiscoverAt = now
                P2pLog.d("ENGINE", "passive auto-discover()")
                runCatching { controller.discover() }
                    .onFailure { P2pLog.e("ENGINE", "passive discover failed", it) }
            }

            if (state.peers.isNotEmpty() &&
                now - lastPassiveConnectAt >= passiveConnectIntervalMs &&
                now - lastConnectAt >= activeConnectCooldownMs &&
                now - lastDisconnectAt >= disconnectCooldownMs
            ) {
                val peer = chooseNextPeer(state) ?: run {
                    P2pLog.d("ENGINE", "passive pull: no peer selected")
                    return
                }
                lastPassiveConnectAt = now
                connectToPeer(peer, now, "passive pull")
                return
            }

            P2pLog.d("ENGINE", "passive mode: advertising only, waiting for active peer")
            return
        }

        if (now - lastConnectAt >= activeConnectCooldownMs &&
            now - lastDisconnectAt >= disconnectCooldownMs
        ) {
            createRelayGroup(now, if (hasPendingRelay) "active relay" else "response relay")
            return
        }

        if (state.peers.isEmpty()) {
            if (now - lastDiscoverAt >= activeDiscoverIntervalMs) {
                lastDiscoverAt = now
                P2pLog.d("ENGINE", "active sync: peers empty -> discover()")
                runCatching { controller.discover() }
                    .onFailure {
                        P2pLog.e("ENGINE", "discover failed", it)
                        onStatusChanged("Wi-Fi Direct discover error: ${it.message}")
                    }
            } else {
                P2pLog.d("ENGINE", "active sync: peers empty, waiting next discover window")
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

        connectToPeer(peer, now, "active sync")
    }

    private fun createRelayGroup(now: Long, reason: String) {
        currentTargetPeerAddress = null
        lastConnectAt = now
        manualGroupHoldUntil = now + activeGroupHoldMs
        bumpConnectionEpoch("auto-create-group-$reason")

        P2pLog.d("ENGINE", "createGroup() reason=$reason holdUntil=$manualGroupHoldUntil")
        onStatusChanged("Wi-Fi Direct: relay group")

        runCatching { controller.createGroup() }
            .onFailure {
                P2pLog.e("ENGINE", "createGroup failed", it)
                onStatusChanged("Wi-Fi Direct create group error: ${it.message}")
            }
    }

    private fun connectToPeer(peer: PeerUi, now: Long, reason: String) {
        currentTargetPeerAddress = peer.address
        lastConnectAt = now
        val groupOwnerIntent = when {
            reason == "manual connect" -> 0
            reason == "passive pull" -> 0
            responseStore.unsynced().isNotEmpty() -> 0
            else -> 7
        }

        P2pLog.d("ENGINE", "connect() reason=$reason goIntent=$groupOwnerIntent -> peer=${peer.name} ${peer.address}")
        onStatusChanged("Wi-Fi Direct: подключаюсь к ${peer.name}")

        runCatching { controller.connect(peer.address, groupOwnerIntent) }
            .onFailure {
                markPeerFail(peer.address)
                currentTargetPeerAddress = null
                P2pLog.e("ENGINE", "connect failed", it)
                onStatusChanged("Wi-Fi Direct connect error: ${it.message}")
            }
    }

    private fun chooseNextPeer(state: P2pUiState): PeerUi? {
        if (state.peers.isEmpty()) return null

        val now = System.currentTimeMillis()
        cleanupPeerCooldowns(now)

        val sorted = state.peers.sortedBy { it.name.lowercase() }

        val preferred = sorted.filter { peer ->
            val successBlocked = (recentPeerSuccessUntil[peer.address] ?: 0L) > now
            val failBlocked = (recentPeerFailUntil[peer.address] ?: 0L) > now
            !successBlocked && !failBlocked
        }

        val pool = preferred

        P2pLog.d(
            "ENGINE",
            "chooseNextPeer preferred=${preferred.size}/${sorted.size} pool=${pool.joinToString { it.name }}"
        )

        if (pool.isEmpty()) return null

        currentTargetPeerAddress?.let { currentTarget ->
            val same = pool.firstOrNull { it.address == currentTarget }
            if (same != null) return same
        }

        val peer = pool[nextPeerIndex % pool.size]
        nextPeerIndex++
        return peer
    }

    private fun markPeerSuccess(peerAddress: String?) {
        if (peerAddress.isNullOrBlank()) return
        val until = System.currentTimeMillis() + peerSuccessCooldownMs
        recentPeerSuccessUntil[peerAddress] = until
        P2pLog.d("ENGINE", "markPeerSuccess peer=$peerAddress until=$until")
    }

    private fun markPeerFail(peerAddress: String?) {
        if (peerAddress.isNullOrBlank()) return
        val until = System.currentTimeMillis() + peerFailCooldownMs
        recentPeerFailUntil[peerAddress] = until
        P2pLog.d("ENGINE", "markPeerFail peer=$peerAddress until=$until")
    }

    private fun cleanupPeerCooldowns(now: Long) {
        recentPeerSuccessUntil.entries.removeAll { it.value <= now }
        recentPeerFailUntil.entries.removeAll { it.value <= now }
    }

    private fun maybeRunGoServer(state: P2pUiState) {
        val now = System.currentTimeMillis()
        if (goServerJob?.isActive == true) return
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
                val peerAddress = resolveConnectedPeerAddress(state)

                if (completedClients == 0) {
                    P2pLog.d(
                        "SYNC",
                        "GO sync no TCP clients, peer=$peerName, duration=$syncDuration"
                    )
                    if (System.currentTimeMillis() < manualGroupHoldUntil) {
                        onStatusChanged("Wi-Fi Direct: GO waiting for client")
                        return@launch
                    }
                    markPeerFail(peerAddress)
                    onStatusChanged("Wi-Fi Direct: GO sync without TCP client")
                    scheduleDisconnectAfterHold(
                        reason = "GO sync no TCP client",
                        holdMs = fastDisconnectAfterReceiveMs
                    )
                    return@launch
                }

                P2pLog.d(
                    "SYNC",
                    "GO sync end, peer=$peerName, completed=$completedClients, alertsAfter=$afterCount, duration=$syncDuration"
                )

                var receivedNewAlert = false

                if (newestReceived != null) {
                    receivedNewAlert = true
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

                    onStatusChanged("Wi-Fi Direct: GO sync OK, новых тревог +${afterCount - beforeCount}")
                } else {
                    onStatusChanged("Wi-Fi Direct: GO sync OK")
                }

                markPeerSuccess(peerAddress)
                extendRelayWindowAfterSync("GO sync fanout")

                scheduleDisconnectAfterHold(
                    reason = "GO sync complete",
                    holdMs = if (receivedNewAlert) fastDisconnectAfterReceiveMs else normalPostSyncHoldMs
                )
            } catch (e: Exception) {
                markPeerFail(currentTargetPeerAddress)
                P2pLog.e("SYNC", "GO sync error", e)
                onStatusChanged("Wi-Fi Direct GO error: ${e.javaClass.simpleName}: ${e.message}")
                recoverFromBrokenSession("go-sync-error")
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

                delay(clientPreTcpDelayMs)

                if (!controller.state.value.connected) {
                    P2pLog.d("SYNC", "CLIENT sync aborted: connection dropped before TCP start")
                    markPeerFail(resolveConnectedPeerAddress(state))
                    recoverFromBrokenSession("client-connection-dropped-before-tcp")
                    return@launch
                }

                WiFiDirectTcpBridge.syncAsClient(goIp, session)

                val syncDuration = System.currentTimeMillis() - startedAt
                val afterCount = store.all().size
                val newlyReceivedAlerts = store.all().filter { it.messageId !in beforeIds }
                val newestReceived = newlyReceivedAlerts.maxByOrNull { it.timestampUtc }
                val peerName = state.connectedPeerName ?: "Unknown peer"
                val peerAddress = resolveConnectedPeerAddress(state)

                P2pLog.d(
                    "SYNC",
                    "CLIENT sync end, peer=$peerName, alertsAfter=$afterCount, duration=$syncDuration"
                )

                var receivedNewAlert = false

                if (newestReceived != null) {
                    receivedNewAlert = true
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

                    onStatusChanged("Wi-Fi Direct: клиент sync OK, новых тревог +${afterCount - beforeCount}")
                } else {
                    onStatusChanged("Wi-Fi Direct: клиент sync OK")
                }

                markPeerSuccess(peerAddress)
                extendRelayWindowAfterSync("CLIENT sync fanout")

                scheduleDisconnectAfterHold(
                    reason = "CLIENT sync complete",
                    holdMs = if (receivedNewAlert) fastDisconnectAfterReceiveMs else normalPostSyncHoldMs
                )
            } catch (e: Exception) {
                markPeerFail(currentTargetPeerAddress)
                P2pLog.e("SYNC", "CLIENT sync error", e)
                onStatusChanged("Wi-Fi Direct client error: ${e.javaClass.simpleName}: ${e.message}")
                recoverFromBrokenSession("client-sync-error")
            }
        }
    }

    private fun scheduleDisconnectAfterHold(reason: String, holdMs: Long) {
        val scheduledEpoch = connectionEpoch
        scope.launch {
            P2pLog.d("ENGINE", "holding connection before disconnect, reason=$reason, holdMs=$holdMs")
            disconnectHoldUntil = System.currentTimeMillis() + holdMs
            delay(holdMs)

            if (scheduledEpoch != connectionEpoch) {
                P2pLog.d(
                    "ENGINE",
                    "disconnectAfterHold skipped stale reason=$reason scheduledEpoch=$scheduledEpoch currentEpoch=$connectionEpoch"
                )
                return@launch
            }

            val state = controller.state.value
            if (!state.connected) return@launch
            if (System.currentTimeMillis() - lastDisconnectAt < disconnectCooldownMs) return@launch

            lastDisconnectAt = System.currentTimeMillis()
            currentTargetPeerAddress = null
            connectedSinceAt = 0L
            disconnectHoldUntil = 0L
            bumpConnectionEpoch("disconnect-after-hold")

            P2pLog.d("ENGINE", "disconnectAfterHold() reason=$reason")

            runCatching { controller.disconnect() }
                .onFailure { P2pLog.e("ENGINE", "disconnect failed", it) }
        }
    }

    private fun resolveConnectedPeerAddress(state: P2pUiState): String? {
        currentTargetPeerAddress?.let { return it }
        val connectedPeerName = state.connectedPeerName ?: return null
        return state.peers.firstOrNull { it.name == connectedPeerName }?.address
    }

    private fun extendRelayWindowAfterSync(source: String) {
        val newest = store.all().firstOrNull()
        if (newest == null && responseStore.all().isEmpty()) return

        val until = System.currentTimeMillis() + postSyncFanoutMs
        hasPendingRelay = true
        pendingRelayMessageId = newest?.messageId ?: pendingRelayMessageId
        burstModeUntil = maxOf(burstModeUntil, until)

        P2pLog.d(
            "ENGINE",
            "extendRelayWindowAfterSync source=$source newest=${newest?.messageId?.take(8)} until=$burstModeUntil"
        )
    }

    private fun recoverFromBrokenSession(reason: String) {
        scope.launch {
            P2pLog.d("ENGINE", "recoverFromBrokenSession reason=$reason")

            currentTargetPeerAddress?.let { markPeerFail(it) }
            currentTargetPeerAddress = null
            connectedSinceAt = 0L
            disconnectHoldUntil = 0L
            lastDisconnectAt = System.currentTimeMillis()
            bumpConnectionEpoch("recovery-$reason")

            runCatching { controller.resetStuckConnectionAttempt(removeGroup = automaticWifiDirectEnabled) }
                .onFailure { P2pLog.e("ENGINE", "resetStuckConnectionAttempt failed during recovery", it) }

            onStatusChanged("Wi-Fi Direct recovery: $reason")
        }
    }

    private fun markRelayNeeded(alert: AlertMessage, source: String) {
        val isNewForThisNode = lastSeenNewestId != alert.messageId
        lastSeenNewestId = alert.messageId

        if (isNewForThisNode) {
            hasPendingRelay = true
            pendingRelayMessageId = alert.messageId
            burstModeUntil = System.currentTimeMillis() + burstDurationMs
            P2pLog.d("ENGINE", "markRelayNeeded source=$source id=${alert.messageId.take(8)}")
        } else {
            P2pLog.d("ENGINE", "markRelayNeeded skipped source=$source id=${alert.messageId.take(8)}")
        }
    }

    private fun clearPendingRelay() {
        P2pLog.d("ENGINE", "clearPendingRelay id=${pendingRelayMessageId?.take(8)}")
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

    private fun setBusyBackoff(now: Long, reason: String) {
        val jitter = Random.nextLong(0L, busyBackoffJitterMs + 1)
        lastBusyUntil = now + busyBackoffBaseMs + jitter
        P2pLog.d("ENGINE", "setBusyBackoff reason=$reason until=$lastBusyUntil")
    }
}
