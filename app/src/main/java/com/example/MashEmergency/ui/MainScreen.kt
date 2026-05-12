package com.example.MashEmergency
import com.example.MashEmergency.p2p.PeerUi
import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.example.MashEmergency.data.AlertApiClient
import com.example.MashEmergency.domain.AlertMessage
import com.example.MashEmergency.p2p.MeshForegroundService
import com.example.MashEmergency.p2p.TransferStatus
import com.example.MashEmergency.ui.PickBuildingDialog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

@Composable
fun MainScreen(dataStoreHelper: DataStoreHelper) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var address by remember { mutableStateOf("") }
    var role by remember { mutableStateOf("user") }
    val isAdmin = role == "admin"

    var localStatus by remember { mutableStateOf("Готов") }
    var showPickDialog by remember { mutableStateOf(false) }
    var lastShownAlertId by remember { mutableStateOf<String?>(null) }
    var activeAlert by remember { mutableStateOf<AlertMessage?>(null) }

    val serviceStatus by MeshForegroundService.serviceStatus.collectAsState()
    val serviceTransferStatus by MeshForegroundService.latestTransferStatus.collectAsState()
    val latestAlertState by MeshForegroundService.latestAlertState.collectAsState()
    val meshUiState by MeshForegroundService.meshUiState.collectAsState()

    val permLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { }

    fun requestRuntimePerms() {
        val perms = buildList {
            add(Manifest.permission.ACCESS_FINE_LOCATION)
            if (Build.VERSION.SDK_INT >= 33) {
                add(Manifest.permission.NEARBY_WIFI_DEVICES)
                add(Manifest.permission.POST_NOTIFICATIONS)
            }
        }.toTypedArray()

        permLauncher.launch(perms)
    }

    val isEmulator = Build.FINGERPRINT.contains("generic", ignoreCase = true) ||
            Build.MODEL.contains("Emulator", ignoreCase = true) ||
            Build.MODEL.contains("Android SDK built for x86", ignoreCase = true)

    val baseUrl = if (isEmulator) {
        "http://10.0.2.2:8080"
    } else {
        "http://192.168.1.228:8080"
    }

    val api = remember { AlertApiClient(baseUrl) }

    LaunchedEffect(Unit) {
        address = dataStoreHelper.getAddress().first()
        role = dataStoreHelper.getRole.first()

        requestRuntimePerms()
        MeshForegroundService.start(context)
    }

    LaunchedEffect(latestAlertState?.messageId) {
        val alert = latestAlertState ?: return@LaunchedEffect
        if (alert.messageId != lastShownAlertId) {
            lastShownAlertId = alert.messageId
            activeAlert = alert
            localStatus = "Получена тревога: ${alert.messageId.take(8)}"
        }
    }

    activeAlert?.let { alert ->
        AlertDialog(
            onDismissRequest = { },
            title = { Text("Получена тревога") },
            text = { Text("${alert.text}\n\n${alert.address}") },
            confirmButton = {
                Button(
                    onClick = {
                        MeshForegroundService.stopAlarm(context)
                        activeAlert = null
                        localStatus = "Тревога подтверждена"
                    }
                ) {
                    Text("ОК")
                }
            }
        )
    }

    if (showPickDialog) {
        PickBuildingDialog(
            geocoderKey = BuildConfig.YANDEX_GEOCODER_KEY,
            onDismiss = { showPickDialog = false },
            onConfirmed = { picked ->
                showPickDialog = false

                val fullAddress = "${picked.addressText} (lat=${picked.lat}, lon=${picked.lon})"
                val alertLocal = AlertMessage(
                    messageId = UUID.randomUUID().toString(),
                    timestampUtc = System.currentTimeMillis(),
                    type = "TEST",
                    text = "Тестовая тревога",
                    address = fullAddress,
                    senderDeviceId = "device-A"
                )

                localStatus = "Отправка тревоги на сервер..."
                scope.launch {
                    try {
                        val published = withContext(Dispatchers.IO) { api.publishAlert(alertLocal) }
                        localStatus = if (published != null) {
                            "Тревога отправлена: ${published.messageId.take(8)}"
                        } else {
                            "Ошибка отправки тревоги на сервер"
                        }
                    } catch (e: Exception) {
                        localStatus = "Сервер недоступен: ${e.javaClass.simpleName}"
                    }
                }
            }
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Text("Ваш адрес:", style = MaterialTheme.typography.titleMedium)
        Text(if (address.isBlank()) "не задан" else address)

        Text("Роль: ${if (isAdmin) "Админ" else "Пользователь"}")

        Divider()

        if (isAdmin) {
            Button(
                onClick = { showPickDialog = true },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Отправить тревогу (карта)")
            }

            OutlinedButton(
                onClick = {
                    scope.launch {
                        localStatus = "Сброс тревог на сервере..."
                        val ok = withContext(Dispatchers.IO) {
                            runCatching { api.resetAlerts() }.getOrDefault(false)
                        }
                        localStatus = if (ok) {
                            "Сервер очищен"
                        } else {
                            "Ошибка очистки (нет /alerts/reset?)"
                        }
                    }
                },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Сбросить тревоги (сервер)")
            }

            Divider()
        }

        Card(Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text("Mesh-сервис", style = MaterialTheme.typography.titleMedium)
                Text(serviceStatus)
                OutlinedButton(
                    onClick = { requestRuntimePerms() },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Запросить разрешения")
                }
            }
            Card(Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text("Wi-Fi Direct", style = MaterialTheme.typography.titleMedium)
                    Text("Статус: ${meshUiState.status}")
                    Text("Connected: ${meshUiState.connected}")
                    Text("Connecting: ${meshUiState.connecting}")
                    Text("GO: ${meshUiState.isGroupOwner}")
                    Text("GO IP: ${meshUiState.groupOwnerAddress?.hostAddress ?: "—"}")

                    Divider()

                    Text("Видимые устройства:")
                    if (meshUiState.peers.isEmpty()) {
                        Text("— устройств не видно —")
                    } else {
                        meshUiState.peers.forEach { peer ->
                            Text("• ${peer.name} (${peer.address})")
                        }
                    }
                }
            }
        }

        serviceTransferStatus?.let { ts: TransferStatus ->
            Divider()
            Text("Сетевой статус", style = MaterialTheme.typography.titleMedium)
            Text("Направление: ${if (ts.direction == "RECEIVED") "Получено" else "Отправлено"}")
            Text("Соседний узел: ${ts.peerName}")
            Text("Исходный senderDeviceId: ${ts.originalSenderId}")
            Text("ID тревоги: ${ts.alertIdShort}")
            Text("End-to-end задержка: ${ts.endToEndDelayMs} мс")
            Text("Длительность Wi-Fi Direct sync: ${ts.syncDurationMs} мс")
            Text("Сообщений в сессии: ${ts.transferredCount}")
        }

        Divider()
        Text("Локальный статус: $localStatus")
        Text("Статус сервиса: $serviceStatus")
    }
}