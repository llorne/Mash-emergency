package com.example.MashEmergency

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.example.MashEmergency.data.AlertStore
import com.example.MashEmergency.data.YandexGeocoderClient
import com.example.MashEmergency.domain.AlertMessage
import com.example.MashEmergency.p2p.P2pSession
import com.example.MashEmergency.ui.PickBuildingDialog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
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

    val scope = rememberCoroutineScope()

    var address by remember { mutableStateOf("") }
    var role by remember { mutableStateOf("user") }
    var isSyncing by remember { mutableStateOf(false) }

    // Загружаем данные из DataStore
    LaunchedEffect(Unit) {
        address = dataStoreHelper.getAddress().first()
        role = dataStoreHelper.getRole.first()
    }

    val isAdmin = role == "admin"

    // Два "виртуальных устройства"
    val storeA = remember { AlertStore() }
    val storeB = remember { AlertStore() }
    val geocoder = remember { YandexGeocoderClient(BuildConfig.YANDEX_GEOCODER_KEY) }

    var status by remember { mutableStateOf("Готов") }
    var showPickDialog by remember { mutableStateOf(false) }

    if (showPickDialog) {

        PickBuildingDialog(
            geocoderKey = "e5a26a87-3a8e-4606-9daf-d8dbe1618366",
            onDismiss = { showPickDialog = false },
            onConfirmed = { picked ->
                showPickDialog = false

                val fullAddress =
                    "${picked.addressText} (lat=${picked.lat}, lon=${picked.lon})"

                val alert = AlertMessage(
                    messageId = UUID.randomUUID().toString(),
                    timestampUtc = System.currentTimeMillis(),
                    type = "TEST",
                    text = "Тестовая тревога",
                    address = fullAddress,
                    senderDeviceId = "device-A"
                )

                storeA.upsert(alert)
                status = "Создана тревога: ${alert.messageId.take(8)}"
            }
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {

        Text("Ваш адрес:", style = MaterialTheme.typography.titleMedium)
        Text(if (address.isBlank()) "не задан" else address)

        Text("Роль: ${if (isAdmin) "Админ" else "Пользователь"}")

        Divider()

        // КНОПКА ТОЛЬКО ДЛЯ АДМИНА
        if (isAdmin) {
            Button(
                onClick = {
                    showPickDialog = true
                },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Отправить тревогу")
            }
        }

        Button(
            onClick = {
                scope.launch {
                    if (isSyncing) return@launch
                    isSyncing = true
                    status = "Синхронизация..."
                    try {
                        val sessionA = P2pSession("device-A", storeA)
                        val sessionB = P2pSession("device-B", storeB)
                        loopbackSyncTcpSafe(sessionA, sessionB) // ← лучше вызвать safe-версию
                        status = "Готово. A=${storeA.all().size}, B=${storeB.all().size}"
                    } catch (e: Exception) {
                        status = "Ошибка sync: ${e.javaClass.simpleName}: ${e.message}"
                    } finally {
                        isSyncing = false
                    }
                }
            },
            enabled = !isSyncing,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(if (isSyncing) "Синхронизация..." else "Синхронизировать (loopback)")
        }
        Button(
            onClick = { /* позже добавим подтверждение */ },
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("Подтвердить получение")
        }

        Divider()

        Text("Устройство A: ${storeA.all().size} тревог")
        Text("Устройство B: ${storeB.all().size} тревог")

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

    // port = 0 → ОС сама выдаст свободный порт (убирает “порт занят”)
    val serverSocket = withContext(Dispatchers.IO) { ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")) }
    val port = serverSocket.localPort

    val serverJob = async(Dispatchers.IO) {
        serverSocket.use { ss ->
            ss.soTimeout = 4000 // 4 секунды на accept, иначе не висим вечно
            val socket = ss.accept()
            socket.use {
                it.soTimeout = 4000 // таймаут на чтение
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
