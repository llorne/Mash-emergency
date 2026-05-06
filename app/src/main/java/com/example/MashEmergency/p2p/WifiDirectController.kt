package com.example.MashEmergency.p2p

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.NetworkInfo
import android.net.wifi.WpsInfo
import android.net.wifi.p2p.WifiP2pConfig
import android.net.wifi.p2p.WifiP2pDevice
import android.net.wifi.p2p.WifiP2pDeviceList
import android.net.wifi.p2p.WifiP2pManager
import android.net.wifi.p2p.WifiP2pManager.ConnectionInfoListener
import android.net.wifi.p2p.WifiP2pManager.PeerListListener
import androidx.annotation.RequiresPermission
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
    val status: String = "Idle",
    val discovering: Boolean = false,
    val connecting: Boolean = false
)

class WiFiDirectController(private val context: Context) {

    private val manager = context.getSystemService(Context.WIFI_P2P_SERVICE) as WifiP2pManager
    private val channel = manager.initialize(context, context.mainLooper, null)

    private val _state = MutableStateFlow(P2pUiState(status = "Wi-Fi Direct idle"))
    val state: StateFlow<P2pUiState> = _state

    private val peerListListener = PeerListListener { peers: WifiP2pDeviceList ->
        val filteredDevices = peers.deviceList.filter { shouldUseAsPeer(it) }

        val list = filteredDevices.map {
            PeerUi(
                name = it.deviceName ?: "Unknown",
                address = it.deviceAddress
            )
        }

        _state.value = _state.value.copy(
            peers = list,
            discovering = false,
            status = if (list.isEmpty()) {
                "Подходящие устройства не найдены"
            } else {
                "Найдено подходящих устройств: ${list.size}"
            }
        )
    }

    private val connectionInfoListener = ConnectionInfoListener { info ->
        if (info.groupFormed) {
            _state.value = _state.value.copy(
                connected = true,
                connecting = false,
                isGroupOwner = info.isGroupOwner,
                groupOwnerAddress = info.groupOwnerAddress,
                status = "Connected. GO=${info.isGroupOwner}, GO_IP=${info.groupOwnerAddress?.hostAddress}"
            )
        } else {
            _state.value = _state.value.copy(
                connected = false,
                connecting = false,
                isGroupOwner = false,
                groupOwnerAddress = null,
                status = "Disconnected"
            )
        }
    }

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context, intent: Intent) {
            when (intent.action) {
                WifiP2pManager.WIFI_P2P_STATE_CHANGED_ACTION -> {
                    val st = intent.getIntExtra(WifiP2pManager.EXTRA_WIFI_STATE, -1)
                    val enabled = st == WifiP2pManager.WIFI_P2P_STATE_ENABLED
                    _state.value = _state.value.copy(
                        enabled = enabled,
                        status = if (enabled) "Wi-Fi Direct включён" else "Wi-Fi Direct выключен"
                    )
                }

                WifiP2pManager.WIFI_P2P_PEERS_CHANGED_ACTION -> {
                    manager.requestPeers(channel, peerListListener)
                }

                WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION -> {
                    val networkInfo = intent.getParcelableExtra<NetworkInfo>(WifiP2pManager.EXTRA_NETWORK_INFO)
                    if (networkInfo?.isConnected == true) {
                        manager.requestConnectionInfo(channel, connectionInfoListener)
                    } else {
                        _state.value = _state.value.copy(
                            connected = false,
                            connecting = false,
                            isGroupOwner = false,
                            groupOwnerAddress = null,
                            status = "Disconnected"
                        )
                    }
                }
            }
        }
    }

    fun register() {
        val filter = IntentFilter().apply {
            addAction(WifiP2pManager.WIFI_P2P_STATE_CHANGED_ACTION)
            addAction(WifiP2pManager.WIFI_P2P_PEERS_CHANGED_ACTION)
            addAction(WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION)
        }
        context.registerReceiver(receiver, filter)
    }

    fun unregister() {
        runCatching { context.unregisterReceiver(receiver) }
    }

    @RequiresPermission(android.Manifest.permission.ACCESS_FINE_LOCATION)
    fun discover() {
        val current = _state.value
        if (!current.enabled) {
            _state.value = current.copy(status = "Wi-Fi Direct выключен")
            return
        }
        if (current.discovering) return

        _state.value = current.copy(
            discovering = true,
            status = "Поиск устройств..."
        )

        manager.discoverPeers(channel, object : WifiP2pManager.ActionListener {
            override fun onSuccess() {
                _state.value = _state.value.copy(
                    discovering = true,
                    status = "Поиск запущен"
                )
            }

            override fun onFailure(reason: Int) {
                _state.value = _state.value.copy(
                    discovering = false,
                    status = "Ошибка поиска: $reason"
                )
            }
        })
    }

    @RequiresPermission(allOf = [
        android.Manifest.permission.ACCESS_FINE_LOCATION,
        android.Manifest.permission.NEARBY_WIFI_DEVICES
    ])
    fun connect(deviceAddress: String) {
        val current = _state.value
        if (current.connected || current.connecting) return

        val peer = current.peers.firstOrNull { it.address == deviceAddress } ?: return

        val config = WifiP2pConfig().apply {
            this.deviceAddress = peer.address
            wps.setup = WpsInfo.PBC
        }

        _state.value = current.copy(
            connecting = true,
            status = "Подключение к ${peer.name}..."
        )

        manager.connect(channel, config, object : WifiP2pManager.ActionListener {
            override fun onSuccess() {
                _state.value = _state.value.copy(
                    connecting = true,
                    status = "Запрос на подключение отправлен"
                )
            }

            override fun onFailure(reason: Int) {
                _state.value = _state.value.copy(
                    connecting = false,
                    status = "Ошибка подключения: $reason"
                )
            }
        })
    }

    @RequiresPermission(allOf = [
        android.Manifest.permission.ACCESS_FINE_LOCATION,
        android.Manifest.permission.NEARBY_WIFI_DEVICES
    ])
    fun disconnect() {
        manager.removeGroup(channel, object : WifiP2pManager.ActionListener {
            override fun onSuccess() {
                _state.value = _state.value.copy(
                    connected = false,
                    connecting = false,
                    discovering = false,
                    isGroupOwner = false,
                    groupOwnerAddress = null,
                    status = "Группа удалена"
                )
            }

            override fun onFailure(reason: Int) {
                _state.value = _state.value.copy(
                    status = "Ошибка removeGroup: $reason"
                )
            }
        })
    }

    private fun shouldUseAsPeer(device: WifiP2pDevice): Boolean {
        val name = (device.deviceName ?: "").lowercase(Locale.ROOT)
        val type = (device.primaryDeviceType ?: "").lowercase(Locale.ROOT)

        val looksLikeTvByName =
            "tv" in name ||
                    "android tv" in name ||
                    "smart tv" in name ||
                    "bravia" in name ||
                    "samsung" in name ||
                    "lg" in name ||
                    "philips" in name ||
                    "mi tv" in name ||
                    "hisense" in name ||
                    "tcl" in name

        val looksLikeTvByType =
            "television" in type ||
                    "display" in type ||
                    "media renderer" in type

        return !(looksLikeTvByName || looksLikeTvByType)
    }
}