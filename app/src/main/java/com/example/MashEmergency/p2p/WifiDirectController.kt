package com.example.MashEmergency.p2p

import android.Manifest
import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.NetworkInfo
import android.net.wifi.WpsInfo
import android.net.wifi.p2p.WifiP2pConfig
import android.net.wifi.p2p.WifiP2pDevice
import android.net.wifi.p2p.WifiP2pDeviceList
import android.net.wifi.p2p.WifiP2pManager
import android.net.wifi.p2p.WifiP2pManager.ConnectionInfoListener
import android.net.wifi.p2p.WifiP2pManager.PeerListListener
import android.os.Build
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.net.InetAddress
import java.util.Locale

data class PeerUi(
    val name: String,
    val address: String
)

data class P2pUiState(
    val enabled: Boolean = false,
    val peers: List<PeerUi> = emptyList(),
    val connected: Boolean = false,
    val isGroupOwner: Boolean = false,
    val groupOwnerAddress: InetAddress? = null,
    val connectedPeerName: String? = null,
    val status: String = "Wi-Fi Direct idle",
    val discovering: Boolean = false,
    val connecting: Boolean = false
)

class WiFiDirectController(private val context: Context) {

    private val manager = context.getSystemService(Context.WIFI_P2P_SERVICE) as WifiP2pManager
    private val channel = manager.initialize(context, context.mainLooper, null)

    private val _state = MutableStateFlow(P2pUiState())
    val state: StateFlow<P2pUiState> = _state

    private var lastRequestedPeerName: String? = null
    private var connectRequestedAtMs: Long = 0L
    private var discoverStartedAtMs: Long = 0L
    private var lastFailureReason: Int? = null
    private var keepLastPeersUntilMs: Long = 0L

    private val discoverTimeoutMs = 12_000L
    private val peerListGraceMs = 30_000L
    private val connectingDisconnectGraceMs = 4_000L

    private val peerListListener = PeerListListener { peers: WifiP2pDeviceList ->
        val filteredDevices = peers.deviceList.filter { shouldUseAsPeer(it) }

        val freshList = filteredDevices.map {
            PeerUi(
                name = it.deviceName ?: "Unknown",
                address = it.deviceAddress
            )
        }

        val current = _state.value
        val now = System.currentTimeMillis()

        val list = if (
            freshList.isEmpty() &&
            current.peers.isNotEmpty() &&
            now < keepLastPeersUntilMs &&
            !current.connected
        ) {
            P2pLog.d("WFD", "peers changed empty, keeping cached peers during grace")
            current.peers
        } else {
            if (freshList.isNotEmpty()) {
                keepLastPeersUntilMs = now + peerListGraceMs
            }
            freshList
        }

        P2pLog.d("WFD", "peers changed: ${list.joinToString { it.name }}")

        val statusText = when {
            current.connected -> current.status
            current.connecting -> current.status
            current.discovering && list.isEmpty() -> "Поиск устройств..."
            list.isEmpty() -> "Устройства пока не обнаружены"
            else -> "Найдено подходящих устройств: ${list.size}"
        }

        _state.value = current.copy(
            peers = list,
            discovering = false,
            status = statusText
        )
    }

    private fun clearVisiblePeers(status: String? = null) {
        keepLastPeersUntilMs = 0L
        _state.value = _state.value.copy(
            peers = emptyList(),
            status = status ?: _state.value.status
        )
    }

    private val connectionInfoListener = ConnectionInfoListener { info ->
        if (info.groupFormed) {
            connectRequestedAtMs = 0L
            discoverStartedAtMs = 0L
            lastFailureReason = null

            P2pLog.d(
                "WFD",
                "connected: GO=${info.isGroupOwner}, GO_IP=${info.groupOwnerAddress?.hostAddress}, peer=$lastRequestedPeerName"
            )

            _state.value = _state.value.copy(
                connected = true,
                connecting = false,
                discovering = false,
                isGroupOwner = info.isGroupOwner,
                groupOwnerAddress = info.groupOwnerAddress,
                connectedPeerName = lastRequestedPeerName,
                status = "Connected. GO=${info.isGroupOwner}, GO_IP=${info.groupOwnerAddress?.hostAddress}"
            )
        } else {
            P2pLog.d("WFD", "connectionInfoListener: group not formed")
            connectRequestedAtMs = 0L

            _state.value = _state.value.copy(
                connected = false,
                connecting = false,
                isGroupOwner = false,
                groupOwnerAddress = null,
                connectedPeerName = null,
                status = "Ожидание соединения"
            )
        }
    }

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context, intent: Intent) {
            when (intent.action) {
                WifiP2pManager.WIFI_P2P_STATE_CHANGED_ACTION -> {
                    val st = intent.getIntExtra(WifiP2pManager.EXTRA_WIFI_STATE, -1)
                    val enabled = st == WifiP2pManager.WIFI_P2P_STATE_ENABLED

                    P2pLog.d("WFD", "state changed: enabled=$enabled")

                    _state.value = _state.value.copy(
                        enabled = enabled,
                        status = if (enabled) "Wi-Fi Direct включён" else "Wi-Fi Direct выключен"
                    )
                }

                WifiP2pManager.WIFI_P2P_PEERS_CHANGED_ACTION -> {
                    P2pLog.d("WFD", "WIFI_P2P_PEERS_CHANGED_ACTION")
                    requestPeersSafely("peers-changed")
                }

                WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION -> {
                    @Suppress("DEPRECATION")
                    val networkInfo =
                        intent.getParcelableExtra<NetworkInfo>(WifiP2pManager.EXTRA_NETWORK_INFO)

                    P2pLog.d(
                        "WFD",
                        "WIFI_P2P_CONNECTION_CHANGED_ACTION isConnected=${networkInfo?.isConnected}"
                    )

                    if (networkInfo?.isConnected == true) {
                        requestConnectionInfoSafely("connection-changed")
                    } else {
                        val current = _state.value
                        val now = System.currentTimeMillis()
                        val stillInConnectGrace =
                            current.connecting &&
                                    connectRequestedAtMs != 0L &&
                                    now - connectRequestedAtMs < connectingDisconnectGraceMs

                        if (stillInConnectGrace) {
                            P2pLog.d(
                                "WFD",
                                "disconnected while connecting -> ignored during grace window"
                            )
                            requestPeersSafely("disconnect-during-connect-grace")
                            return
                        }

                        connectRequestedAtMs = 0L

                        _state.value = _state.value.copy(
                            connected = false,
                            connecting = false,
                            isGroupOwner = false,
                            groupOwnerAddress = null,
                            connectedPeerName = null,
                            status = if (_state.value.peers.isEmpty()) {
                                "Ожидание обнаружения устройств"
                            } else {
                                "Соединение разорвано"
                            }
                        )
                    }
                }
            }
        }
    }

    fun register() {
        P2pLog.d("WFD", "register receiver")

        val filter = IntentFilter().apply {
            addAction(WifiP2pManager.WIFI_P2P_STATE_CHANGED_ACTION)
            addAction(WifiP2pManager.WIFI_P2P_PEERS_CHANGED_ACTION)
            addAction(WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION)
        }
        context.registerReceiver(receiver, filter)
    }

    fun unregister() {
        P2pLog.d("WFD", "unregister receiver")
        runCatching { context.unregisterReceiver(receiver) }
    }

    private fun hasP2pPermissions(): Boolean {
        val fineLocationGranted =
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.ACCESS_FINE_LOCATION
            ) == PackageManager.PERMISSION_GRANTED

        val nearbyGranted =
            if (Build.VERSION.SDK_INT >= 33) {
                ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.NEARBY_WIFI_DEVICES
                ) == PackageManager.PERMISSION_GRANTED
            } else {
                true
            }

        return fineLocationGranted && nearbyGranted
    }

    @SuppressLint("MissingPermission")
    private fun requestPeersSafely(source: String) {
        if (!hasP2pPermissions()) {
            P2pLog.d("WFD", "requestPeers skipped: no permissions ($source)")
            return
        }

        runCatching {
            manager.requestPeers(channel, peerListListener)
        }.onFailure {
            P2pLog.e("WFD", "requestPeers failed ($source)", it)
            if (it is SecurityException) {
                _state.value = _state.value.copy(
                    discovering = false,
                    status = "Wi-Fi Direct permission denied"
                )
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun requestConnectionInfoSafely(source: String) {
        if (!hasP2pPermissions()) {
            P2pLog.d("WFD", "requestConnectionInfo skipped: no permissions ($source)")
            return
        }

        runCatching {
            manager.requestConnectionInfo(channel, connectionInfoListener)
        }.onFailure {
            P2pLog.e("WFD", "requestConnectionInfo failed ($source)", it)
            if (it is SecurityException) {
                _state.value = _state.value.copy(
                    connecting = false,
                    connected = false,
                    status = "Wi-Fi Direct permission denied"
                )
            }
        }
    }

    @SuppressLint("MissingPermission")
    fun discover() {
        lastFailureReason = null
        val current = _state.value

        if (!current.enabled) {
            _state.value = current.copy(status = "Wi-Fi Direct выключен")
            P2pLog.d("WFD", "discover skipped: disabled")
            return
        }

        if (!hasP2pPermissions()) {
            _state.value = current.copy(
                discovering = false,
                status = "Нет разрешений для Wi-Fi Direct"
            )
            P2pLog.d("WFD", "discover skipped: no permissions")
            return
        }

        if (current.connected) {
            P2pLog.d("WFD", "discover skipped: already connected")
            return
        }

        if (current.connecting) {
            P2pLog.d("WFD", "discover skipped: connecting in progress")
            return
        }

        if (current.discovering) {
            val stuck = isDiscoverStuck(discoverTimeoutMs)
            if (!stuck) {
                P2pLog.d("WFD", "discover skipped: already discovering")
                return
            }

            P2pLog.d("WFD", "discover watchdog: previous discovery stuck -> reset")
            discoverStartedAtMs = 0L
            _state.value = current.copy(
                discovering = false,
                status = "Перезапуск поиска устройств..."
            )
        }

        P2pLog.d("WFD", "discover requested")

        discoverStartedAtMs = System.currentTimeMillis()

        _state.value = _state.value.copy(
            discovering = true,
            status = "Поиск устройств..."
        )

        manager.discoverPeers(channel, object : WifiP2pManager.ActionListener {
            override fun onSuccess() {
                P2pLog.d("WFD", "discover success")
                _state.value = _state.value.copy(
                    discovering = true,
                    status = "Поиск устройств..."
                )
                requestPeersSafely("discover-success")
            }

            override fun onFailure(reason: Int) {
                lastFailureReason = reason
                discoverStartedAtMs = 0L
                P2pLog.d("WFD", "discover failure: $reason")

                _state.value = _state.value.copy(
                    discovering = false,
                    status = if (reason == 2) {
                        "Wi-Fi Direct занят, повтор позже"
                    } else {
                        "Ошибка поиска: $reason"
                    }
                )
            }
        })
    }

    @SuppressLint("MissingPermission")
    fun connect(deviceAddress: String, groupOwnerIntent: Int? = null) {
        lastFailureReason = null
        val current = _state.value

        if (!hasP2pPermissions()) {
            _state.value = current.copy(
                connecting = false,
                status = "Нет разрешений для Wi-Fi Direct"
            )
            P2pLog.d("WFD", "connect skipped: no permissions")
            return
        }

        if (current.connected || current.connecting) {
            P2pLog.d(
                "WFD",
                "connect skipped: connected=${current.connected}, connecting=${current.connecting}"
            )
            return
        }

        val peer = current.peers.firstOrNull { it.address == deviceAddress } ?: run {
            P2pLog.d("WFD", "connect skipped: peer not found for $deviceAddress")
            return
        }

        lastRequestedPeerName = peer.name
        connectRequestedAtMs = System.currentTimeMillis()
        keepLastPeersUntilMs = connectRequestedAtMs + peerListGraceMs

        val requestedGoIntent = groupOwnerIntent?.coerceIn(0, 15)
        val config = WifiP2pConfig().apply {
            this.deviceAddress = peer.address
            wps.setup = WpsInfo.PBC
            requestedGoIntent?.let { this.groupOwnerIntent = it }
        }

        val intentText = requestedGoIntent?.let { ", goIntent=$it" }.orEmpty()
        P2pLog.d("WFD", "connect requested -> ${peer.name} (${peer.address})$intentText")

        _state.value = current.copy(
            connecting = true,
            discovering = false,
            status = "Подключение к ${peer.name}..."
        )

        manager.connect(channel, config, object : WifiP2pManager.ActionListener {
            override fun onSuccess() {
                P2pLog.d("WFD", "connect success callback -> ${peer.name}")
                _state.value = _state.value.copy(
                    connecting = true,
                    status = "Запрос на подключение отправлен"
                )
            }

            override fun onFailure(reason: Int) {
                lastFailureReason = reason
                P2pLog.d("WFD", "connect failure: $reason -> ${peer.name}")
                connectRequestedAtMs = 0L
                keepLastPeersUntilMs = System.currentTimeMillis() + peerListGraceMs
                _state.value = _state.value.copy(
                    connecting = false,
                    status = if (reason == 2) {
                        "Подсистема занята, повтор позже"
                    } else {
                        "Ошибка подключения: $reason"
                    }
                )
            }
        })
    }

    @SuppressLint("MissingPermission")
    fun createGroup() {
        lastFailureReason = null
        val current = _state.value

        if (!hasP2pPermissions()) {
            _state.value = current.copy(
                connecting = false,
                status = "Нет разрешений для Wi-Fi Direct"
            )
            P2pLog.d("WFD", "createGroup skipped: no permissions")
            return
        }

        if (current.connected || current.connecting) {
            P2pLog.d(
                "WFD",
                "createGroup skipped: connected=${current.connected}, connecting=${current.connecting}"
            )
            return
        }

        connectRequestedAtMs = System.currentTimeMillis()
        keepLastPeersUntilMs = connectRequestedAtMs + peerListGraceMs

        P2pLog.d("WFD", "createGroup requested")

        _state.value = current.copy(
            connecting = true,
            discovering = false,
            status = "Создание Wi-Fi Direct группы..."
        )

        manager.createGroup(channel, object : WifiP2pManager.ActionListener {
            override fun onSuccess() {
                P2pLog.d("WFD", "createGroup success")
                requestConnectionInfoSafely("create-group-success")
                requestPeersSafely("create-group-success")
            }

            override fun onFailure(reason: Int) {
                lastFailureReason = reason
                P2pLog.d("WFD", "createGroup failure: $reason")
                connectRequestedAtMs = 0L
                _state.value = _state.value.copy(
                    connecting = false,
                    status = if (reason == 2) {
                        "Wi-Fi Direct занят, сбросьте и повторите"
                    } else {
                        "Ошибка создания группы: $reason"
                    }
                )
            }
        })
    }

    fun isConnectionAttemptTimedOut(timeoutMs: Long): Boolean {
        val current = _state.value
        if (!current.connecting || current.connected) return false
        if (connectRequestedAtMs == 0L) return false
        return System.currentTimeMillis() - connectRequestedAtMs > timeoutMs
    }

    fun isDiscoverStuck(timeoutMs: Long): Boolean {
        val current = _state.value
        if (!current.discovering) return false
        if (discoverStartedAtMs == 0L) return false
        return System.currentTimeMillis() - discoverStartedAtMs > timeoutMs
    }

    @SuppressLint("MissingPermission")
    fun resetStuckConnectionAttempt(removeGroup: Boolean = true) {
        P2pLog.d("WFD", "resetStuckConnectionAttempt(removeGroup=$removeGroup)")

        connectRequestedAtMs = 0L
        discoverStartedAtMs = 0L
        keepLastPeersUntilMs = if (removeGroup) 0L else System.currentTimeMillis() + peerListGraceMs

        _state.value = _state.value.copy(
            peers = if (removeGroup) emptyList() else _state.value.peers,
            connecting = false,
            connected = false,
            discovering = false,
            isGroupOwner = false,
            groupOwnerAddress = null,
            connectedPeerName = null,
            status = "Сброс зависшего подключения"
        )

        if (!hasP2pPermissions()) {
            P2pLog.d("WFD", "reset skipped: no permissions")
            return
        }

        manager.cancelConnect(channel, object : WifiP2pManager.ActionListener {
            override fun onSuccess() {
                P2pLog.d("WFD", "cancelConnect success")
            }

            override fun onFailure(reason: Int) {
                P2pLog.d("WFD", "cancelConnect failure: $reason")
            }
        })

        if (!removeGroup) {
            requestPeersSafely("soft-reset")
            return
        }

        manager.removeGroup(channel, object : WifiP2pManager.ActionListener {
            override fun onSuccess() {
                P2pLog.d("WFD", "removeGroup success after timeout reset")
            }

            override fun onFailure(reason: Int) {
                P2pLog.d("WFD", "removeGroup failure after timeout reset: $reason")
            }
        })
    }

    @SuppressLint("MissingPermission")
    fun disconnect() {
        if (!hasP2pPermissions()) {
            _state.value = _state.value.copy(
                connecting = false,
                discovering = false,
                connected = false,
                status = "Нет разрешений для Wi-Fi Direct"
            )
            P2pLog.d("WFD", "disconnect skipped: no permissions")
            return
        }

        P2pLog.d("WFD", "disconnect/removeGroup")

        connectRequestedAtMs = 0L
        discoverStartedAtMs = 0L
        clearVisiblePeers("Сброс Wi-Fi Direct...")

        manager.removeGroup(channel, object : WifiP2pManager.ActionListener {
            override fun onSuccess() {
                P2pLog.d("WFD", "removeGroup success")
                _state.value = _state.value.copy(
                    peers = emptyList(),
                    connected = false,
                    connecting = false,
                    discovering = false,
                    isGroupOwner = false,
                    groupOwnerAddress = null,
                    connectedPeerName = null,
                    status = "Группа удалена"
                )
            }

            override fun onFailure(reason: Int) {
                P2pLog.d("WFD", "removeGroup failure: $reason")
                _state.value = _state.value.copy(
                    peers = emptyList(),
                    connecting = false,
                    discovering = false,
                    status = "Ошибка removeGroup: $reason"
                )
            }
        })
    }

    fun consumeConnectionFailureReason(): Int? {
        val reason = lastFailureReason
        lastFailureReason = null
        return reason
    }

    private fun shouldUseAsPeer(device: WifiP2pDevice): Boolean {
        val name = (device.deviceName ?: "").lowercase(Locale.ROOT)
        val type = (device.primaryDeviceType ?: "").lowercase(Locale.ROOT)

        val looksLikeTvByName =
            "tv" in name ||
                    "android tv" in name ||
                    "smart tv" in name ||
                    "bravia" in name ||
                    "philips" in name ||
                    "hisense" in name ||
                    "tcl" in name ||
                    "mi tv" in name

        val looksLikeTvByType =
            "television" in type ||
                    "display" in type ||
                    "media renderer" in type

        return !(looksLikeTvByName || looksLikeTvByType)
    }
}
