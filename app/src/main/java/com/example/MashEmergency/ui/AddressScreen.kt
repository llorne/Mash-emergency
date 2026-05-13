package com.example.MashEmergency

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.example.MashEmergency.data.LocationHelper
import com.example.MashEmergency.data.YandexGeocoderClient
import com.example.MashEmergency.domain.UserLocation
import com.example.MashEmergency.ui.PickBuildingDialog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddressInputScreen(
    dataStoreHelper: DataStoreHelper,
    onAddressSaved: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    // ---- Ручной ввод ----
    val allSuggestions = listOf(
        "3-я Нововатутинская",
        "Ленинградский пр-т",
        "Тверская ул.",
        "Арбат ул.",
        "Садовая ул."
    )

    var street by remember { mutableStateOf("") }
    var expanded by remember { mutableStateOf(false) }
    var showManualDialog by remember { mutableStateOf(false) }

    var entrance by remember { mutableStateOf("") }
    var floor by remember { mutableStateOf("") }
    var apartment by remember { mutableStateOf("") }

    val filteredSuggestions = allSuggestions.filter {
        it.startsWith(street, ignoreCase = true)
    }

    // ---- Выбор на карте ----
    var showPickOnMap by remember { mutableStateOf(false) }

    // ---- Геолокация + геокодер ----
    var isResolving by remember { mutableStateOf(false) }
    var errorText by remember { mutableStateOf<String?>(null) }

    var foundAddress by remember { mutableStateOf<String?>(null) }
    var foundLat by remember { mutableStateOf<Double?>(null) }
    var foundLon by remember { mutableStateOf<Double?>(null) }
    var showFoundDialog by remember { mutableStateOf(false) }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (!granted) {
            errorText = "Нужно разрешение на геолокацию, чтобы определить адрес."
            return@rememberLauncherForActivityResult
        }

        scope.launch {
            isResolving = true
            errorText = null

            val lonLat = LocationHelper.getCurrentHighAccuracyLocation(context)
            if (lonLat == null) {
                isResolving = false
                errorText = "Не удалось получить геолокацию. Проверь GPS/геоданные."
                return@launch
            }

            val (lon, lat) = lonLat

            val resolved = withContext(Dispatchers.IO) {
                val client = YandexGeocoderClient(apiKey = BuildConfig.YANDEX_GEOCODER_KEY)
                client.reverseGeocodeToFormattedAddress(lon = lon, lat = lat)
            }

            isResolving = false

            if (resolved.isNullOrBlank()) {
                errorText = "Адрес по координатам не найден. Попробуй ещё раз или введи вручную."
            } else {
                foundAddress = resolved
                foundLat = lat
                foundLon = lon
                showFoundDialog = true
            }
        }
    }

    // ---- Диалог выбора на карте ----
    if (showPickOnMap) {
        PickBuildingDialog(
            geocoderKey = BuildConfig.YANDEX_GEOCODER_KEY,
            onDismiss = { showPickOnMap = false },
            onConfirmed = { picked ->
                showPickOnMap = false

                val resolvedAddress = picked.addressText

                scope.launch {
                    dataStoreHelper.saveUserLocation(
                        UserLocation(
                            address = resolvedAddress,
                            buildingId = resolvedAddress,
                            lat = picked.lat,
                            lon = picked.lon
                        )
                    )
                    onAddressSaved()
                }
            }
        )
    }

    // ---- Основной экран ----
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Text("Адрес проживания", style = MaterialTheme.typography.titleLarge)

        // --- Геолокация ---
        Button(
            onClick = {
                permissionLauncher.launch(Manifest.permission.ACCESS_FINE_LOCATION)
            },
            enabled = !isResolving,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(if (isResolving) "Определяю адрес..." else "Определить по геолокации")
        }

        if (errorText != null) {
            Text(
                text = errorText!!,
                color = MaterialTheme.colorScheme.error
            )
        }

        Divider()

        // --- Карта ---
        Button(
            onClick = { showPickOnMap = true },
            enabled = !isResolving,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("Выбрать на карте")
        }

        Divider()

        // --- Ручной ввод ---
        Text("Или введите вручную", style = MaterialTheme.typography.titleMedium)

        TextField(
            value = street,
            onValueChange = {
                street = it
                expanded = it.isNotEmpty()
            },
            label = { Text("Улица") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )

        DropdownMenu(
            expanded = expanded && filteredSuggestions.isNotEmpty(),
            onDismissRequest = { expanded = false }
        ) {
            filteredSuggestions.forEach { suggestion ->
                DropdownMenuItem(
                    text = { Text(suggestion) },
                    onClick = {
                        street = suggestion
                        expanded = false
                        showManualDialog = true
                    }
                )
            }
        }

        Button(
            onClick = {
                if (street.isNotBlank()) {
                    showManualDialog = true
                } else {
                    errorText = "Введите улицу или выберите адрес другим способом."
                }
            },
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("Далее (вручную)")
        }
    }

    // ---- Диалог найденного адреса по геолокации ----
    if (showFoundDialog && foundAddress != null) {
        AlertDialog(
            onDismissRequest = { showFoundDialog = false },
            title = { Text("Найден адрес") },
            text = { Text(foundAddress!!) },
            confirmButton = {
                Button(
                    onClick = {
                        scope.launch {
                            dataStoreHelper.saveUserLocation(
                                UserLocation(
                                    address = foundAddress!!,
                                    buildingId = foundAddress!!,
                                    lat = foundLat,
                                    lon = foundLon
                                )
                            )
                            showFoundDialog = false
                            onAddressSaved()
                        }
                    }
                ) {
                    Text("Подтвердить")
                }
            },
            dismissButton = {
                OutlinedButton(onClick = { showFoundDialog = false }) {
                    Text("Отмена")
                }
            }
        )
    }

    // ---- Диалог уточнения ручного адреса ----
    if (showManualDialog) {
        AlertDialog(
            onDismissRequest = { showManualDialog = false },
            title = { Text("Уточните адрес") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextField(
                        value = entrance,
                        onValueChange = { entrance = it },
                        label = { Text("Подъезд") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    TextField(
                        value = floor,
                        onValueChange = { floor = it },
                        label = { Text("Этаж") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    TextField(
                        value = apartment,
                        onValueChange = { apartment = it },
                        label = { Text("Квартира") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        showManualDialog = false
                        scope.launch {
                            val fullAddress = buildString {
                                append(street.trim())
                                if (entrance.isNotBlank()) append(", подъезд ${entrance.trim()}")
                                if (floor.isNotBlank()) append(", этаж ${floor.trim()}")
                                if (apartment.isNotBlank()) append(", кв. ${apartment.trim()}")
                            }

                            dataStoreHelper.saveUserLocation(
                                UserLocation(address = fullAddress)
                            )
                            onAddressSaved()
                        }
                    }
                ) {
                    Text("Сохранить")
                }
            },
            dismissButton = {
                OutlinedButton(onClick = { showManualDialog = false }) {
                    Text("Отмена")
                }
            }
        )
    }
}
