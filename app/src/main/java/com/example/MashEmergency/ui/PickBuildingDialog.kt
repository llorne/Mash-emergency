package com.example.MashEmergency.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Place
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.*
import com.example.MashEmergency.data.YandexGeocoderClient
import com.yandex.mapkit.geometry.Point
import com.yandex.mapkit.map.CameraPosition
import com.yandex.mapkit.mapview.MapView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class PickedBuilding(
    val lat: Double?,
    val lon: Double?,
    val addressText: String
)

@Composable
fun PickBuildingDialog(
    geocoderKey: String,
    onDismiss: () -> Unit,
    onConfirmed: (PickedBuilding) -> Unit
) {
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()

    val geocoder = remember { YandexGeocoderClient(geocoderKey) }

    var mapView: MapView? by remember { mutableStateOf(null) }
    var isResolving by remember { mutableStateOf(false) }
    var candidate by remember { mutableStateOf<PickedBuilding?>(null) }
    var error by remember { mutableStateOf<String?>(null) }

    // Lifecycle для MapView
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> mapView?.onStart()
                Lifecycle.Event.ON_STOP -> mapView?.onStop()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            shape = MaterialTheme.shapes.large
        ) {
            Box(Modifier.fillMaxSize()) {

                AndroidView(
                    factory = { context ->
                        MapView(context).also { mv ->
                            mapView = mv
                            val start = Point(55.751244, 37.618423)
                            mv.mapWindow.map.move(
                                CameraPosition(start, 16f, 0f, 0f)
                            )
                        }
                    },
                    modifier = Modifier.fillMaxSize()
                )

                // Маркер по центру
                Icon(
                    imageVector = Icons.Default.Place,
                    contentDescription = null,
                    modifier = Modifier
                        .align(Alignment.Center)
                        .size(44.dp)
                )

                Column(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {

                    if (error != null) {
                        Text(
                            text = error!!,
                            color = MaterialTheme.colorScheme.error
                        )
                    }

                    Button(
                        onClick = {
                            val mv = mapView ?: return@Button
                            val center = mv.mapWindow.map.cameraPosition.target

                            isResolving = true
                            error = null

                            scope.launch {
                                try {
                                    val address = withContext(Dispatchers.IO) {
                                        geocoder.reverseGeocodeToFormattedAddress(
                                            lon = center.longitude,
                                            lat = center.latitude
                                        )
                                    }

                                    if (address == null) {
                                        error = "Адрес не найден"
                                    } else {
                                        candidate = PickedBuilding(
                                            lat = center.latitude,
                                            lon = center.longitude,
                                            addressText = address
                                        )
                                    }

                                } catch (e: Exception) {
                                    error = e.message ?: "Ошибка геокодинга"
                                } finally {
                                    isResolving = false
                                }
                            }
                        },
                        enabled = !isResolving,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(if (isResolving) "Определяю адрес..." else "Выбрать здание по центру карты")
                    }

                    candidate?.let { c ->
                        Card(Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(12.dp)) {
                                Text("Адрес:", style = MaterialTheme.typography.titleMedium)
                                Text(c.addressText)

                                Spacer(Modifier.height(6.dp))
                                Text("Координаты: ${c.lat}, ${c.lon}")

                                Spacer(Modifier.height(10.dp))

                                Row(
                                    Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    OutlinedButton(
                                        onClick = { candidate = null },
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Text("Изменить")
                                    }

                                    Button(
                                        onClick = { onConfirmed(c) },
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Text("Подтвердить")
                                    }
                                }
                            }
                        }
                    }

                    OutlinedButton(
                        onClick = onDismiss,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Отмена")
                    }
                }
                Column(
                    modifier = Modifier.align(Alignment.TopEnd).padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(onClick = {
                        mapView?.mapWindow?.map?.move(
                            mapView!!.mapWindow.map.cameraPosition.run {
                                CameraPosition(target, zoom + 1f, azimuth, tilt)
                            }
                        )
                    }) { Text("+") }

                    Button(onClick = {
                        mapView?.mapWindow?.map?.move(
                            mapView!!.mapWindow.map.cameraPosition.run {
                                CameraPosition(target, zoom - 1f, azimuth, tilt)
                            }
                        )
                    }) { Text("-") }
                }
            }
        }
    }
}
