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
import com.example.MashEmergency.p2p.P2pSession
import com.example.MashEmergency.p2p.WiFiDirectController
import com.example.MashEmergency.p2p.WiFiDirectTcpBridge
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
    val storeA = remember { AlertStore() } // реальное хранилище этого устройства
    val storeB = remember { AlertStore() } // только для loopback-теста

    // --- UI state ---
    var address by remember { mutableStateOf("") }
    var role by remember { mutableStateOf("user") }
    val isAdmin = role == "admin"

    var status by remember { mutableStateOf("Готов") }
    var showPickDialog by remember { mutableStateOf(false) }
    var isLoopbackSyncing by remember { mutableStateOf(false) }

    // Чтобы не показывать одну и ту же тревогу повторно
    var lastShownAlertId by remember { mutableStateOf<String?>(null) }

    // Диалог входящей тревоги + звук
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

    // --- Загружаем DataStore ---
    LaunchedEffect(Unit) {
        address = dataStoreHelper.getAddress().first()
        role = dataStoreHelper.getRole.first()
    }

    // --- Сервер (гибридный этап: initial seed через интернет) ---
    // Телефон: IP ПК в локальной сети (замени при необходимости)
    val baseUrl = "http://192.168.31.33:8080"
    val api = remember { AlertApiClient(baseUrl) }

    // polling-курсор
    var lastAfter by remember { mutableStateOf(0L) }
    var warmedUp by remember { mutableStateOf(false) }

    // --- Polling с сервера (seed/gateway) ---
    LaunchedEffect(baseUrl, address) {
        while (true) {
            try {
                val beforeCount = storeA.all().size
                val newAlerts = withContext(Dispatchers.IO) { api.fetchAlerts(lastAfter) }

                if (newAlerts.isNotEmpty()) {
                    val myAddr = address.trim()

                    // Временная адресная фильтрация (как у тебя было)
                    val filtered = if (myAddr.isBlank()) {
                        newAlerts
                    } else {
                        newAlerts.filter { it.address.contains(myAddr, ignoreCase = true) }
                    }

                    if (filtered.isNotEmpty()) {
                        filtered.forEach { storeA.upsert(it) }

                        // Двигаем курсор по всему набору, а не только filtered
                        lastAfter = maxOf(lastAfter, newAlerts.maxOf { it.timestampUtc })

                        if (warmedUp) {
                            val afterCount = storeA.all().size
                            if (afterCount > beforeCount) {
                                notifyIfNewAlertAppeared("сервер")
                            }
                        } else {
                            // Первый проход — не сигналим старыми тревогами
                            warmedUp = true
                            // Но зафиксируем последний показанный, чтобы не всплыло позже
                            storeA.all().maxByOrNull { it.timestampUtc }?.let {
                                lastShownAlertId = it.messageId
                            }
                            status = "Синхронизировано с сервером. Жду новые тревоги…"
                        }
                    } else {
                        // Даже если по адресу не подошло — курсор всё равно двигаем
                        lastAfter = maxOf(lastAfter, newAlerts.maxOf { it.timestampUtc })
                        if (!warmedUp) warmedUp = true
                    }
                }
            } catch (_: Exception) {
                // Сервер может быть недоступен — офлайн P2P всё равно должен работать
            }

            delay(5000)
        }
    }

    // --- Wi-Fi Direct ---
    val p2pController = remember { WiFiDirectController(context) }
    val p2pState by p2pController.state.collectAsState()

    DisposableEffect(Unit) {
        p2pController.register()
        onDispose { p2pController.unregister() }
    }

    // Разрешения для Wi-Fi Direct
    val p2pPermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { /* пользователь сам нажмёт Поиск */ }

    fun requestP2pPerms() {
        val perms = buildList {
            add(Manifest.permission.ACCESS_FINE_LOCATION)
            if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.NEARBY_WIFI_DEVICES)
        }.toTypedArray()
        p2pPermLauncher.launch(perms)
    }

    // Авто-синк по Wi-Fi Direct:
    // GO слушает, клиент синкается.
    var goServerRunning by remember { mutableStateOf(false) }
    var clientSyncRunning by remember { mutableStateOf(false) }
    var lastP2pSyncAt by remember { mutableStateOf(0L) }

    // Если соединение оборвалось — сбрасываем флаги
    LaunchedEffect(p2pState.connected) {
        if (!p2pState.connected) {
            goServerRunning = false
            clientSyncRunning = false
        }
    }

    // GO: автоматически поднимает сервер при подключении
    LaunchedEffect(p2pState.connected, p2pState.isGroupOwner) {
        if (p2pState.connected && p2pState.isGroupOwner && !goServerRunning) {
            val now = System.currentTimeMillis()
            if (now - lastP2pSyncAt < 1200) return@LaunchedEffect
            lastP2pSyncAt = now

            goServerRunning = true
            scope.launch {
                status = "Wi-Fi Direct: GO ждёт клиента..."
                try {
                    val beforeCount = storeA.all().size

                    val session = P2pSession(
                        deviceId = "device-${Build.MODEL}",
                        store = storeA
                    )
                    WiFiDirectTcpBridge.syncAsGo(session)

                    val afterCount = storeA.all().size
                    if (afterCount > beforeCount) {
                        notifyIfNewAlertAppeared("Wi-Fi Direct")
                    } else {
                        status = "Wi-Fi Direct: GO sync OK (новых тревог нет)"
                    }
                } catch (e: Exception) {
                    status = "Wi-Fi Direct GO error: ${e.javaClass.simpleName}: ${e.message}"
                } finally {
                    goServerRunning = false
                }
            }
        }
    }

    // Клиент: автоматически синкается к GO при подключении
    LaunchedEffect(
        p2pState.connected,
        p2pState.isGroupOwner,
        p2pState.groupOwnerAddress?.hostAddress
    ) {
        val goIp = p2pState.groupOwnerAddress
        if (p2pState.connected && !p2pState.isGroupOwner && goIp != null && !clientSyncRunning) {
            val now = System.currentTimeMillis()
            if (now - lastP2pSyncAt < 1200) return@LaunchedEffect
            lastP2pSyncAt = now

            clientSyncRunning = true
            scope.launch {
                status = "Wi-Fi Direct: клиент синхронизируется..."
                try {
                    val beforeCount = storeA.all().size

                    val session = P2pSession(
                        deviceId = "device-${Build.MODEL}",
                        store = storeA
                    )
                    WiFiDirectTcpBridge.syncAsClient(goIp, session)

                    val afterCount = storeA.all().size
                    if (afterCount > beforeCount) {
                        notifyIfNewAlertAppeared("Wi-Fi Direct")
                    } else {
                        status = "Wi-Fi Direct: клиент sync OK (новых тревог нет)"
                    }
                } catch (e: Exception) {
                    status = "Wi-Fi Direct client error: ${e.javaClass.simpleName}: ${e.message}"
                } finally {
                    clientSyncRunning = false
                }
            }
        }
    }

    // Периодический авто-sync, пока соединение активно
    // Это решает проблему "доходит только после переподключения"
    LaunchedEffect(p2pState.connected, p2pState.isGroupOwner, p2pState.groupOwnerAddress?.hostAddress) {
        while (p2pState.connected) {
            delay(8000) // каждые 8 секунд можно подкрутить

            if (p2pState.isGroupOwner) {
                if (goServerRunning) continue
                goServerRunning = true
                scope.launch {
                    try {
                        val beforeCount = storeA.all().size
                        val session = P2pSession("device-${Build.MODEL}", storeA)
                        WiFiDirectTcpBridge.syncAsGo(session)
                        val afterCount = storeA.all().size
                        if (afterCount > beforeCount) {
                            notifyIfNewAlertAppeared("Wi-Fi Direct")
                        }
                    } catch (_: Exception) {
                        // нормально, если в этот момент клиент не подключился
                    } finally {
                        goServerRunning = false
                    }
                }
            } else {
                val goIp = p2pState.groupOwnerAddress ?: continue
                if (clientSyncRunning) continue
                clientSyncRunning = true
                scope.launch {
                    try {
                        val beforeCount = storeA.all().size
                        val session = P2pSession("device-${Build.MODEL}", storeA)
                        WiFiDirectTcpBridge.syncAsClient(goIp, session)
                        val afterCount = storeA.all().size
                        if (afterCount > beforeCount) {
                            notifyIfNewAlertAppeared("Wi-Fi Direct")
                        }
                    } catch (_: Exception) {
                        // может не успеть/разрыв связи — это ок для оппортунистической сети
                    } finally {
                        clientSyncRunning = false
                    }
                }
            }
        }
    }

    // --- Диалог входящей тревоги ---
    activeAlert?.let { alert ->
        AlertDialog(
            onDismissRequest = { /* не закрываем тапом вне */ },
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

    // --- Админ: выбор здания на карте + отправка на сервер ---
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
                    val published = withContext(Dispatchers.IO) { api.publishAlert(alertLocal) }
                    if (published != null) {
                        storeA.upsert(published) // gateway хранит у себя
                        status = "Тревога отправлена: ${published.messageId.take(8)}"
                    } else {
                        status = "Ошибка отправки тревоги на сервер"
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

        // --- Админские кнопки ---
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

        // --- Wi-Fi Direct (минимально, но пока оставим для теста) ---
        Card(Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text("Wi-Fi Direct (без интернета)", style = MaterialTheme.typography.titleMedium)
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

                if (p2pState.connected) {
                    Text(
                        if (p2pState.isGroupOwner) {
                            if (goServerRunning) "Режим: GO (ожидание клиента)"
                            else "Режим: GO"
                        } else {
                            if (clientSyncRunning) "Режим: Клиент (синхронизация)"
                            else "Режим: Клиент"
                        }
                    )
                }
            }
        }

        // --- Loopback (для отладки протокола) ---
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

    DisposableEffect(Unit) {
        onDispose { stopAlarm() }
    }
}

/**
 * Симуляция соединения двух устройств через loopback (для теста протокола).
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