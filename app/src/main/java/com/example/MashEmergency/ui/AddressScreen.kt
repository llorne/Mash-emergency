package com.example.MashEmergency

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext

import androidx.compose.ui.unit.dp
import com.example.MashEmergency.data.LocationHelper
import com.example.MashEmergency.data.YandexGeocoderClient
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

    // ---- СТАРАЯ ЛОГИКА (ручной ввод) ----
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

    val filteredSuggestions = allSuggestions.filter { it.startsWith(street, ignoreCase = true) }

    // ---- НОВОЕ: геолокация + Яндекс геокодер ----
    var isResolving by remember { mutableStateOf(false) }
    var errorText by remember { mutableStateOf<String?>(null) }

    var foundAddress by remember { mutableStateOf<String?>(null) }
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

            // 1) координаты
            val lonLat = LocationHelper.getCurrentHighAccuracyLocation(context)
            if (lonLat == null) {
                isResolving = false
                errorText = "Не удалось получить геолокацию. Проверь GPS/геоданные."
                return@launch
            }

            val (lon, lat) = lonLat

            // 2) reverse geocoding (HTTP) — строго НЕ на главном потоке
            val resolved = withContext(Dispatchers.IO) {
                val client = YandexGeocoderClient(apiKey = BuildConfig.YANDEX_GEOCODER_KEY)
                client.reverseGeocodeToFormattedAddress(lon = lon, lat = lat)
            }

            isResolving = false

            if (resolved.isNullOrBlank()) {
                errorText = "Адрес по координатам не найден. Попробуй ещё раз или введи вручную."
            } else {
                foundAddress = resolved
                showFoundDialog = true
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        verticalArrangement = Arrangement.Center
    ) {
        Text("Адрес проживания", style = MaterialTheme.typography.titleLarge)
        Spacer(Modifier.height(16.dp))

        // --- Кнопка: определить по геолокации ---
        Button(
            onClick = {
                // запрос разрешения, дальше всё пойдёт в callback
                permissionLauncher.launch(Manifest.permission.ACCESS_FINE_LOCATION)
            },
            enabled = !isResolving,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(if (isResolving) "Определяю адрес..." else "Определить по геолокации")
        }

        if (errorText != null) {
            Spacer(Modifier.height(12.dp))
            Text(errorText!!, color = MaterialTheme.colorScheme.error)
        }

        Spacer(Modifier.height(28.dp))

        Divider()
        Spacer(Modifier.height(16.dp))

        // --- Ручной ввод (как было) ---
        Text("Или введите вручную", style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(12.dp))

        Column {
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
                onDismissRequest = { expanded = false },
                modifier = Modifier.fillMaxWidth()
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
        }

        Spacer(Modifier.height(24.dp))

        Button(
            onClick = {
                if (street.isNotBlank()) showManualDialog = true
            },
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("Далее (вручную)")
        }
    }

    // ---- Диалог: найденный адрес (геолокация) ----
    if (showFoundDialog && foundAddress != null) {
        AlertDialog(
            onDismissRequest = { showFoundDialog = false },
            title = { Text("Найден адрес") },
            text = { Text(foundAddress!!) },
            confirmButton = {
                Button(onClick = {
                    scope.launch {
                        dataStoreHelper.saveAddress(foundAddress!!)
                        showFoundDialog = false
                        onAddressSaved()
                    }
                }) {
                    Text("Подтвердить")
                }
            },
            dismissButton = {
                Button(onClick = { showFoundDialog = false }) {
                    Text("Отмена")
                }
            }
        )
    }

    // ---- ТВОЙ старый диалог: уточнение подъезда/этаж/кв (ручной ввод) ----
    if (showManualDialog) {
        AlertDialog(
            onDismissRequest = { showManualDialog = false },
            title = { Text("Уточните адрес") },
            text = {
                Column {
                    TextField(
                        value = entrance,
                        onValueChange = { entrance = it },
                        label = { Text("Подъезд") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(8.dp))
                    TextField(
                        value = floor,
                        onValueChange = { floor = it },
                        label = { Text("Этаж") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(8.dp))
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
                Button(onClick = {
                    showManualDialog = false
                    scope.launch {
                        val fullAddress =
                            "$street, подъезд $entrance, этаж $floor, кв. $apartment"
                        dataStoreHelper.saveAddress(fullAddress)
                        onAddressSaved()
                    }
                }) { Text("Сохранить") }
            },
            dismissButton = {
                Button(onClick = { showManualDialog = false }) {
                    Text("Отмена")
                }
            }
        )
    }

}


