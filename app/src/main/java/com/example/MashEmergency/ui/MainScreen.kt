package com.example.MashEmergency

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
import com.example.MashEmergency.data.AlertStore
import com.example.MashEmergency.domain.AlertMessage
import com.example.MashEmergency.p2p.P2pEngine
import com.example.MashEmergency.p2p.P2pSession
import com.example.MashEmergency.p2p.WiFiDirectController
import com.example.MashEmergency.ui.PickBuildingDialog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.UUID

@Composable
fun MainScreen(dataStoreHelper: DataStoreHelper) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    // --- Stores ---
    val storeA = remember { AlertStore() }
    val storeB = remember { AlertStore() } // только для loopback-теста

    // --- UI state ---
    var address by remember { mutableStateOf("") }
    var role by remember { mutableStateOf("user") }
    val isAdmin = role == "admin"

    var status by remember { mutableStateOf("Готов") }
    var showPickDialog by remember { mutableStateOf(false) }
    var isLoopbackSyncing by remember { mutableStateOf(false) }

    // Чтобы не показывать одну и ту же тревогу дважды
    var lastShownAlertId by remember { mutableStateOf<String?>(null) }

    // Диалог и звук
    var activeAlert by remember { mutableStateOf<AlertMessage?>(null) }
    var alarmPlayer by remember { mutableStateOf<android.media.MediaPlayer?>(null) }

    fun startAlarm() {
        if (alarmPlayer != null) return
        runCatching {
            val uri =
                android.media.RingtoneManager.getDefaultUri(android.media.RingtoneManager.TYPE_ALARM)
                    ?: android.media.RingtoneManager.getDefaultUri(android.media.RingtoneManager.TYPE_NOTIFICATION)

            alarmPlayer = android.media.MediaPlayer().apply {
                setDataSource(context, uri)
                setAudioStreamType(android.media.AudioManager.STREAM_ALARM)
                isLooping = true
                prepare()
                start()
            }
        }.onFailure {
            status = "Не удалось воспроизвести сигнал: ${it.message}"
        }
    }

    fun stopAlarm() {
        runCatching {
            alarmPlayer?.stop()
            alarmPlayer?.release()
        }
        alarmPlayer = null
    }

    fun notifyIfNewAlertAppeared(source: String) {
        val newest = storeA.all().maxByOrNull { it.timestampUtc } ?: return
        if (newest.messageId != lastShownAlertId) {
            lastShownAlertId = newest.messageId
            activeAlert = newest
            startAlarm()
            status = "Получена тревога ($source): ${newest.messageId.take(8)}"
        }
    }

    // --- DataStore ---
    LaunchedEffect(Unit) {
        address = dataStoreHelper.getAddress().first()
        role = dataStoreHelper.getRole.first()
    }

    // --- Серверный seed ---
    val isEmulator = Build.FINGERPRINT.contains("generic", ignoreCase = true) ||
            Build.MODEL.contains("Emulator", ignoreCase = true) ||
            Build.MODEL.contains("Android SDK built for x86", ignoreCase = true)

    val baseUrl = if (isEmulator) {
        "http://10.0.2.2:8080"
    } else {
        "http://192.168.31.33:8080"
    }
    val api = remember { AlertApiClient(baseUrl) }

    var lastAfter by remember { mutableStateOf(0L) }
    var warmedUp by remember { mutableStateOf(false) }

    // --- Wi-Fi Direct controller ---
    val p2pController = remember { WiFiDirectController(context) }
    val p2pState by p2pController.state.collectAsState()

    // --- Новый P2P engine ---
    val p2pEngine = remember {
        P2pEngine(
            context = context,
            deviceId = "device-${Build.MODEL}",
            store = storeA,
            controller = p2pController,
            onStatusChanged = { newStatus -> status = newStatus },
            onNewAlertReceived = { alert ->
                if (alert.messageId != lastShownAlertId) {
                    lastShownAlertId = alert.messageId
                    activeAlert = alert
                    startAlarm()
                    status = "Получена тревога (Wi-Fi Direct): ${alert.messageId.take(8)}"
                }
            }
        )
    }

    DisposableEffect(Unit) {
        p2pController.register()
        p2pEngine.start()

        onDispose {
            p2pEngine.stop()
            p2pController.unregister()
            stopAlarm()
        }
    }

    // Разрешения Wi-Fi Direct
    val p2pPermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { }

    fun requestP2pPerms() {
        val perms = buildList {
            add(Manifest.permission.ACCESS_FINE_LOCATION)
            if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.NEARBY_WIFI_DEVICES)
        }.toTypedArray()
        p2pPermLauncher.launch(perms)
    }

    // --- Polling с сервера (gateway/seed) ---
    LaunchedEffect(baseUrl, address) {
        while (true) {
            try {
                val beforeCount = storeA.all().size
                val newAlerts = withContext(Dispatchers.IO) { api.fetchAlerts(lastAfter) }

                if (newAlerts.isNotEmpty()) {
                    val myAddr = address.trim()

                    val filtered = if (myAddr.isBlank()) {
                        newAlerts
                    } else {
                        newAlerts.filter { it.address.contains(myAddr, ignoreCase = true) }
                    }

                    if (filtered.isNotEmpty()) {
                        filtered.forEach { storeA.upsert(it) }
                        lastAfter = maxOf(lastAfter, newAlerts.maxOf { it.timestampUtc })

                        if (warmedUp) {
                            val afterCount = storeA.all().size
                            if (afterCount > beforeCount) {
                                notifyIfNewAlertAppeared("сервер")

                                // КЛЮЧЕВАЯ СТРОКА:
                                // как только seed получил новую тревогу — запускаем burst-режим P2P
                                p2pEngine.onSeedAlertAdded()
                            }
                        } else {
                            warmedUp = true
                            storeA.all().maxByOrNull { it.timestampUtc }?.let {
                                lastShownAlertId = it.messageId
                            }
                            status = "Синхронизировано с сервером. Жду новые тревоги…"
                        }
                    } else {
                        lastAfter = maxOf(lastAfter, newAlerts.maxOf { it.timestampUtc })
                        if (!warmedUp) warmedUp = true
                    }
                }
            } catch (_: Exception) {
                // Нет сервера/интернета — офлайн часть всё равно должна жить
            }

            delay(5000)
        }
    }

    // --- Входящая тревога ---
    activeAlert?.let { alert ->
        AlertDialog(
            onDismissRequest = { },
            title = { Text("Получена тревога") },
            text = { Text("${alert.text}\n\n${alert.address}") },
            confirmButton = {
                Button(
                    onClick = {
                        stopAlarm()
                        activeAlert = null
                        status = "Тревога подтверждена"
                    }
                ) {
                    Text("ОК")
                }
            }
        )
    }

    // --- Админ: выбор здания и отправка на сервер ---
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

                status = "Отправка тревоги на сервер..."
                scope.launch {
                    try {
                        val published = withContext(Dispatchers.IO) { api.publishAlert(alertLocal) }
                        if (published != null) {
                            storeA.upsert(published)
                            status = "Тревога отправлена: ${published.messageId.take(8)}"
                            p2pEngine.onSeedAlertAdded()
                        } else {
                            status = "Ошибка отправки тревоги на сервер"
                        }
                    } catch (e: Exception) {
                        status = "Сервер недоступен: ${e.javaClass.simpleName}"
                    }
                }
            }
        )
    }

    // --- UI ---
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
                        status = "Сброс тревог на сервере..."
                        val ok = withContext(Dispatchers.IO) {
                            runCatching { api.resetAlerts() }.getOrDefault(false)
                        }
                        status = if (ok) "Сервер очищен" else "Ошибка очистки (нет /alerts/reset?)"
                    }
                },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Сбросить тревоги (сервер)")
            }

            Divider()
        }

        // Минимальный Wi-Fi Direct UI
        Card(Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text("Wi-Fi Direct", style = MaterialTheme.typography.titleMedium)
                Text(p2pState.status)

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { requestP2pPerms() }) {
                        Text("Разрешения")
                    }
                    OutlinedButton(
                        onClick = { p2pController.discover() },
                        enabled = p2pState.enabled
                    ) {
                        Text("Поиск")
                    }
                    OutlinedButton(
                        onClick = { p2pController.disconnect() },
                        enabled = p2pState.connected
                    ) {
                        Text("Отключить")
                    }
                }

                Text("Устройства рядом:")
                if (p2pState.peers.isEmpty()) {
                    Text("— не найдены —")
                } else {
                    p2pState.peers.forEach { peer ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(peer.name)
                            Button(onClick = { p2pController.connect(peer.address) }) {
                                Text("Connect")
                            }
                        }
                    }
                }
            }
        }

        // Loopback оставим как отладку протокола
        OutlinedButton(
            onClick = {
                scope.launch {
                    if (isLoopbackSyncing) return@launch
                    isLoopbackSyncing = true
                    status = "Loopback sync..."
                    try {
                        val sessionA = P2pSession("device-A", storeA)
                        val sessionB = P2pSession("device-B", storeB)
                        loopbackSyncTcpSafe(sessionA, sessionB)
                        status = "Loopback OK. A=${storeA.all().size}, B=${storeB.all().size}"
                    } catch (e: Exception) {
                        status = "Loopback error: ${e.javaClass.simpleName}: ${e.message}"
                    } finally {
                        isLoopbackSyncing = false
                    }
                }
            },
            enabled = !isLoopbackSyncing,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(if (isLoopbackSyncing) "Loopback..." else "Тест протокола (loopback)")
        }

        Divider()

        Text("StoreA: ${storeA.all().size} тревог")
        Text("StoreB: ${storeB.all().size} тревог (только loopback)")
        Text(status)
    }
}

/**
 * Симуляция соединения двух устройств через loopback.
 */
private suspend fun loopbackSyncTcpSafe(
    serverSession: P2pSession,
    clientSession: P2pSession
) = coroutineScope {
    val serverSocket = withContext(Dispatchers.IO) {
        ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
    }
    val port = serverSocket.localPort

    val serverJob = async(Dispatchers.IO) {
        serverSocket.use { ss ->
            ss.soTimeout = 4000
            val socket = ss.accept()
            socket.use {
                it.soTimeout = 4000
                val reader = it.getInputStream().bufferedReader()
                val writer = it.getOutputStream().bufferedWriter()
                serverSession.runAsServer(reader, writer)
                writer.flush()
            }
        }
    }

    val clientJob = async(Dispatchers.IO) {
        Socket("127.0.0.1", port).use { sock ->
            sock.soTimeout = 4000
            val reader = sock.getInputStream().bufferedReader()
            val writer = sock.getOutputStream().bufferedWriter()
            clientSession.runAsClient(reader, writer)
            writer.flush()
        }
    }

    serverJob.await()
    clientJob.await()
}

private fun Socket.bufferedReader(): BufferedReader =
    BufferedReader(InputStreamReader(getInputStream()))

private fun Socket.bufferedWriter(): BufferedWriter =
    BufferedWriter(OutputStreamWriter(getOutputStream()))