package com.example.MashEmergency

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.example.MashEmergency.data.AlertApiClient
import com.example.MashEmergency.data.AlertResponseStore
import com.example.MashEmergency.data.BuildingDirectoryStore
import com.example.MashEmergency.domain.AddressDetails
import com.example.MashEmergency.domain.AdminBuildingStats
import com.example.MashEmergency.domain.AlertMessage
import com.example.MashEmergency.domain.AlertResponseType
import com.example.MashEmergency.domain.AlertSecurity
import com.example.MashEmergency.domain.AlertType
import com.example.MashEmergency.domain.BuildingDirectoryEntry
import com.example.MashEmergency.domain.buildAdminAlertStats
import com.example.MashEmergency.domain.buildAdminBuildingStats
import com.example.MashEmergency.domain.buildAlertResponse
import com.example.MashEmergency.p2p.MeshForegroundService
import com.example.MashEmergency.ui.AddressDetailsDialog
import com.example.MashEmergency.ui.AdminAlertTypePanel
import com.example.MashEmergency.ui.AdminStatsMapDialog
import com.example.MashEmergency.ui.AdminTargetScopePanel
import com.example.MashEmergency.ui.CachedBuildingDialog
import com.example.MashEmergency.ui.NearbyHelpRequestsPanel
import com.example.MashEmergency.ui.PickBuildingDialog
import com.example.MashEmergency.ui.PickedBuilding
import com.example.MashEmergency.ui.QuickResponsePanel
import com.example.MashEmergency.ui.alertTargetScopes
import com.example.MashEmergency.ui.toAlertTypeLabel
import com.example.MashEmergency.ui.toResponseLabel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

@Composable
fun MainScreen(dataStoreHelper: DataStoreHelper) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val responseStore = remember { AlertResponseStore(context) }
    val buildingDirectoryStore = remember { BuildingDirectoryStore(context) }

    var address by remember { mutableStateOf("") }
    var role by remember { mutableStateOf("user") }
    var addressDetails by remember { mutableStateOf(AddressDetails()) }

    val isAdmin = role == "admin"

    var localStatus by remember { mutableStateOf("Готов") }
    var showPickDialog by remember { mutableStateOf(false) }
    var showCachedBuildingDialog by remember { mutableStateOf(false) }
    var showAddressDetailsDialog by remember { mutableStateOf(false) }
    var lastShownAlertId by remember { mutableStateOf<String?>(null) }
    var activeAlert by remember { mutableStateOf<AlertMessage?>(null) }
    var responseRevision by remember { mutableStateOf(0) }
    var selectedAdminAlertType by remember { mutableStateOf(AlertType.TEST) }
    var customAdminAlertTypeLabel by remember { mutableStateOf("") }
    var selectedTargetScope by remember { mutableStateOf(alertTargetScopes.first()) }
    var showAdminStatsDialog by remember { mutableStateOf(false) }
    var adminStatsLoading by remember { mutableStateOf(false) }
    var adminBuildings by remember { mutableStateOf<List<AdminBuildingStats>>(emptyList()) }
    var cachedBuildings by remember { mutableStateOf<List<BuildingDirectoryEntry>>(emptyList()) }

    val latestAlertState by MeshForegroundService.latestAlertState.collectAsState()

    fun requiredMeshPermissions(): List<String> {
        return buildList {
            add(Manifest.permission.ACCESS_FINE_LOCATION)
            if (Build.VERSION.SDK_INT >= 33) {
                add(Manifest.permission.NEARBY_WIFI_DEVICES)
                add(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    fun hasMeshPermissions(): Boolean {
        return requiredMeshPermissions().all { permission ->
            ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
        }
    }

    val permLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        if (hasMeshPermissions()) {
            MeshForegroundService.start(context)
            localStatus = "Mesh service started"
        } else {
            MeshForegroundService.serviceStatus.value = "Mesh permissions denied"
            localStatus = "Mesh service not started: permissions denied"
        }
    }

    fun startMeshServiceIfPermitted(): Boolean {
        if (!hasMeshPermissions()) {
            MeshForegroundService.serviceStatus.value = "Mesh permissions required"
            localStatus = "Mesh service needs permissions"
            return false
        }

        MeshForegroundService.start(context)
        localStatus = "Mesh service started"
        return true
    }

    fun requestRuntimePerms() {
        val missing = requiredMeshPermissions().filter { permission ->
            ContextCompat.checkSelfPermission(context, permission) != PackageManager.PERMISSION_GRANTED
        }

        if (missing.isEmpty()) {
            startMeshServiceIfPermitted()
        } else {
            localStatus = "Requesting mesh permissions"
            permLauncher.launch(missing.toTypedArray())
        }
    }

    fun isIgnoringBatteryOptimizations(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return true
        val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        return pm.isIgnoringBatteryOptimizations(context.packageName)
    }

    fun requestIgnoreBatteryOptimizations() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M || isIgnoringBatteryOptimizations()) {
            localStatus = "Battery optimization already disabled"
            return
        }

        val directIntent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
            data = Uri.parse("package:${context.packageName}")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }

        runCatching {
            context.startActivity(directIntent)
            localStatus = "Confirm battery optimization exemption"
        }.onFailure {
            val fallbackIntent = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            runCatching { context.startActivity(fallbackIntent) }
            localStatus = "Open battery optimization settings"
        }
    }

    val api = remember { AlertApiClient(BuildConfig.BACKEND_BASE_URL) }

    LaunchedEffect(Unit) {
        address = dataStoreHelper.getAddress.first()
        role = dataStoreHelper.getRole.first()
        addressDetails = dataStoreHelper.getAddressDetails().first()

        responseStore.loadFromDisk()
        cachedBuildings = withContext(Dispatchers.IO) {
            buildingDirectoryStore.recent()
        }

        if (!startMeshServiceIfPermitted()) {
            requestRuntimePerms()
        }
    }

    LaunchedEffect(latestAlertState?.messageId) {
        val alert = latestAlertState ?: return@LaunchedEffect
        if (alert.messageId != lastShownAlertId) {
            lastShownAlertId = alert.messageId
            activeAlert = alert
            localStatus = "Получена тревога: ${alert.messageId.take(8)}"
        }
    }

    LaunchedEffect(latestAlertState?.messageId) {
        if (latestAlertState == null) return@LaunchedEffect
        while (true) {
            delay(2000)
            responseRevision++
        }
    }

    fun relayAlertLocally(alert: AlertMessage, reason: String) {
        if (startMeshServiceIfPermitted()) {
            MeshForegroundService.notifyLocalAlertAdded(context, alert)
            localStatus = "Local mesh alert queued (${reason}): ${alert.messageId.take(8)}"
        } else {
            localStatus = "Local mesh alert not queued: permissions required"
        }
    }

    fun submitAdminAlert(picked: PickedBuilding, source: String) {
        val addressText = picked.addressText.trim()
        if (addressText.isBlank()) {
            localStatus = "Address is empty"
            return
        }

        val customTypeLabel = if (selectedAdminAlertType == AlertType.OTHER) {
            customAdminAlertTypeLabel.trim().ifBlank {
                localStatus = "Укажите название типа тревоги"
                return
            }
        } else {
            null
        }

        val now = System.currentTimeMillis()
        val hasCoordinates = picked.lat != null && picked.lon != null
        val alertTypeLabel = selectedAdminAlertType.toAlertTypeLabel(customTypeLabel)
        val alertLocal = AlertSecurity.seal(
            alert = AlertMessage(
                messageId = UUID.randomUUID().toString(),
                timestampUtc = now,
                type = "ALERT",
                text = "Тревога: $alertTypeLabel",
                address = addressText,
                senderDeviceId = "device-${Build.MODEL}",
                alertType = selectedAdminAlertType,
                customTypeLabel = customTypeLabel,
                lat = picked.lat,
                lon = picked.lon,
                buildingId = addressText,
                targetExactBuilding = selectedTargetScope.exactBuilding || !hasCoordinates,
                targetRadiusMeters = if (hasCoordinates) selectedTargetScope.radiusMeters else null,
                updatedAtUtc = now
            ),
            authorId = "device-${Build.MODEL}"
        )

        localStatus = "Sending alert to server..."

        scope.launch {
            cachedBuildings = withContext(Dispatchers.IO) {
                buildingDirectoryStore.upsert(
                    BuildingDirectoryEntry(
                        buildingId = addressText,
                        displayName = addressText,
                        lat = picked.lat,
                        lon = picked.lon,
                        updatedAtUtc = now,
                        source = source
                    )
                )
                buildingDirectoryStore.recent()
            }

            try {
                val published = withContext(Dispatchers.IO) {
                    api.publishAlert(alertLocal)
                }

                if (published != null) {
                    localStatus = "Alert sent to server: ${published.messageId.take(8)}"
                } else {
                    relayAlertLocally(alertLocal, "server rejected")
                }
            } catch (e: Exception) {
                relayAlertLocally(alertLocal, e.javaClass.simpleName)
            }
        }
    }

    if (showAddressDetailsDialog) {
        AddressDetailsDialog(
            initial = addressDetails,
            onDismiss = { showAddressDetailsDialog = false },
            onSave = { details ->
                showAddressDetailsDialog = false
                addressDetails = details

                scope.launch {
                    dataStoreHelper.saveAddressDetails(details)
                    localStatus = "Уточнение адреса сохранено"
                }
            }
        )
    }

    if (showAdminStatsDialog) {
        AdminStatsMapDialog(
            buildings = adminBuildings,
            onDismiss = { showAdminStatsDialog = false }
        )
    }

    if (showPickDialog) {
        PickBuildingDialog(
            geocoderKey = BuildConfig.YANDEX_GEOCODER_KEY,
            onDismiss = { showPickDialog = false },
            onConfirmed = { picked ->
                showPickDialog = false
                submitAdminAlert(picked, source = "map")
            }
        )
    }

    if (showCachedBuildingDialog) {
        CachedBuildingDialog(
            buildings = cachedBuildings,
            onDismiss = { showCachedBuildingDialog = false },
            onConfirmed = { picked ->
                showCachedBuildingDialog = false
                submitAdminAlert(picked, source = "offline")
            }
        )
    }

    activeAlert?.let { alert ->
        var selectedResponseType by remember(alert.messageId) {
            mutableStateOf<AlertResponseType?>(null)
        }
        var customResponseMessage by remember(alert.messageId) {
            mutableStateOf("")
        }

        val selectedMessage = when (selectedResponseType) {
            null -> ""
            AlertResponseType.CUSTOM_MESSAGE -> customResponseMessage.trim()
            else -> selectedResponseType?.toResponseLabel().orEmpty()
        }
        val canConfirmResponse = selectedResponseType != null && selectedMessage.isNotBlank()
        val nearbyHelpRequests = remember(alert.messageId, responseRevision) {
            responseStore.forAlert(alert.messageId)
                .filter { it.responseType == AlertResponseType.NEED_HELP }
        }

        AlertDialog(
            onDismissRequest = { },
            title = { Text("Получена тревога") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("${alert.text}\n\n${alert.address}")
                    Text("Тип: ${alert.alertType.toAlertTypeLabel(alert.customTypeLabel)}")

                    NearbyHelpRequestsPanel(requests = nearbyHelpRequests)

                    QuickResponsePanel(
                        selectedType = selectedResponseType,
                        customMessage = customResponseMessage,
                        onSelectedTypeChange = { selectedResponseType = it },
                        onCustomMessageChange = { customResponseMessage = it }
                    )

                    OutlinedButton(
                        onClick = { showAddressDetailsDialog = true },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Уточнить адрес")
                    }
                }
            },
            confirmButton = {
                Button(
                    enabled = canConfirmResponse,
                    onClick = {
                        val type = selectedResponseType ?: return@Button
                        val deviceId = "device-${Build.MODEL}"
                        val response = buildAlertResponse(
                            alertId = alert.messageId,
                            deviceId = deviceId,
                            type = type,
                            message = selectedMessage,
                            addressDetails = addressDetails
                        )
                        val existing = responseStore.getById(response.responseId)

                        responseStore.upsert(response)
                        MeshForegroundService.notifyLocalResponseAdded(context, response.responseId)
                        responseRevision++
                        MeshForegroundService.stopAlarm(context)
                        activeAlert = null
                        localStatus = if (existing == null || type == AlertResponseType.CUSTOM_MESSAGE) {
                            "Ответ отправлен: ${type.name}"
                        } else {
                            "Ответ обновлён без дубля: ${type.name}"
                        }
                    }
                ) {
                    Text("ОК")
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

        Text(
            "Уточнение адреса: " +
                    buildString {
                        append(
                            listOf(
                                addressDetails.entrance.takeIf { it.isNotBlank() }?.let { "подъезд $it" },
                                addressDetails.floor.takeIf { it.isNotBlank() }?.let { "этаж $it" },
                                addressDetails.apartment.takeIf { it.isNotBlank() }?.let { "кв. $it" },
                                addressDetails.comment.takeIf { it.isNotBlank() }
                            ).filterNotNull().joinToString(", ")
                        )
                        if (isBlank()) append("не задано")
                    }
        )

        OutlinedButton(
            onClick = { showAddressDetailsDialog = true },
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("Уточнить адрес")
        }

        if (isAdmin) {
            AdminAlertTypePanel(
                selectedType = selectedAdminAlertType,
                customTypeLabel = customAdminAlertTypeLabel,
                onSelectedTypeChange = { selectedAdminAlertType = it },
                onCustomTypeLabelChange = { customAdminAlertTypeLabel = it }
            )

            AdminTargetScopePanel(
                selected = selectedTargetScope,
                onSelectedChange = { selectedTargetScope = it }
            )

            OutlinedButton(
                enabled = !adminStatsLoading,
                onClick = {
                    scope.launch {
                        adminStatsLoading = true
                        val result = withContext(Dispatchers.IO) {
                            runCatching {
                                val alerts = api.fetchAlerts(after = 0L)
                                val responses = api.fetchResponses()
                                buildAdminBuildingStats(buildAdminAlertStats(alerts, responses))
                            }
                        }
                        adminStatsLoading = false

                        result.onSuccess { buildings ->
                            adminBuildings = buildings
                            showAdminStatsDialog = true
                        }.onFailure {
                            Toast.makeText(context, "Не удалось открыть карту тревог", Toast.LENGTH_SHORT).show()
                        }
                    }
                },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(if (adminStatsLoading) "Открываю карту..." else "Карта тревог")
            }

            Button(
                enabled = selectedAdminAlertType != AlertType.OTHER || customAdminAlertTypeLabel.trim().isNotBlank(),
                onClick = { showPickDialog = true },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Выбрать дом на карте")
            }

            OutlinedButton(
                enabled = selectedAdminAlertType != AlertType.OTHER || customAdminAlertTypeLabel.trim().isNotBlank(),
                onClick = {
                    scope.launch {
                        cachedBuildings = withContext(Dispatchers.IO) {
                            buildingDirectoryStore.recent()
                        }
                        showCachedBuildingDialog = true
                    }
                },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Ввести адрес вручную")
            }
        }

        if (!hasMeshPermissions() || !isIgnoringBatteryOptimizations()) {
            Card(Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text("Чтобы связь работала в фоне", style = MaterialTheme.typography.titleMedium)

                    if (!hasMeshPermissions()) {
                        Button(
                            onClick = { requestRuntimePerms() },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Разрешить связь рядом")
                        }
                    }

                    if (!isIgnoringBatteryOptimizations()) {
                        OutlinedButton(
                            onClick = { requestIgnoreBatteryOptimizations() },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Разрешить работу в фоне")
                        }
                    }
                }
            }
        }

        val currentAlert = latestAlertState
        val responses = remember(currentAlert?.messageId, responseRevision) {
            currentAlert?.messageId?.let { responseStore.forAlert(it) } ?: emptyList()
        }
        val helpRequests = remember(currentAlert?.messageId, responseRevision) {
            responses.filter { it.responseType == AlertResponseType.NEED_HELP }
        }

        if (currentAlert != null) {
            NearbyHelpRequestsPanel(requests = helpRequests)
        }

        if (responses.isNotEmpty()) {
            Card(Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text("Ответы людей", style = MaterialTheme.typography.titleMedium)
                    responses.forEach { response ->
                        val addressLine = listOfNotNull(
                            response.addressDetails.entrance.takeIf { it.isNotBlank() }?.let { "подъезд $it" },
                            response.addressDetails.floor.takeIf { it.isNotBlank() }?.let { "этаж $it" },
                            response.addressDetails.apartment.takeIf { it.isNotBlank() }?.let { "кв. $it" }
                        ).joinToString(", ")
                        val message = response.message.ifBlank { response.responseType.toResponseLabel() }
                        Text(
                            listOf(message, addressLine)
                                .filter { it.isNotBlank() }
                                .joinToString(" — ")
                        )
                    }
                }
            }
        }
    }
}
