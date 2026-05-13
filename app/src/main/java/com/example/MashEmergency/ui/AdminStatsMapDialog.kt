package com.example.MashEmergency.ui

import android.graphics.Color
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Divider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.example.MashEmergency.domain.AdminBuildingStats
import com.example.MashEmergency.domain.AlertResponse
import com.yandex.mapkit.geometry.Circle
import com.yandex.mapkit.geometry.Point
import com.yandex.mapkit.map.CameraPosition
import com.yandex.mapkit.map.MapObject
import com.yandex.mapkit.map.MapObjectTapListener
import com.yandex.mapkit.map.TextStyle
import com.yandex.mapkit.mapview.MapView

@Composable
fun AdminStatsMapDialog(
    buildings: List<AdminBuildingStats>,
    onDismiss: () -> Unit
) {
    val lifecycleOwner = LocalLifecycleOwner.current
    val tapListeners = remember { mutableStateListOf<MapObjectTapListener>() }

    var mapView: MapView? by remember { mutableStateOf(null) }
    var selectedBuilding by remember(buildings) { mutableStateOf<AdminBuildingStats?>(null) }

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
                            val start = buildings.firstOrNull()?.let { Point(it.lat, it.lon) }
                                ?: Point(55.751244, 37.618423)
                            mv.mapWindow.map.move(CameraPosition(start, 15f, 0f, 0f))
                        }
                    },
                    update = { mv ->
                        val map = mv.mapWindow.map
                        tapListeners.clear()
                        map.mapObjects.clear()

                        buildings.forEach { building ->
                            val point = Point(building.lat, building.lon)
                            val selected = building == selectedBuilding
                            val circle = map.mapObjects.addCircle(
                                Circle(point, building.heatRadiusMeters())
                            )
                            circle.fillColor = building.heatFillColor()
                            circle.strokeColor = building.heatStrokeColor()
                            circle.strokeWidth = if (selected) 4f else 2f
                            circle.zIndex = building.receivedDeviceCount.toFloat()

                            val label = map.mapObjects.addEmptyPlacemark(point)
                            label.setText(
                                building.markerText(),
                                TextStyle()
                                    .setSize(if (selected) 13f else 11f)
                                    .setColor(Color.WHITE)
                                    .setOutlineColor(Color.rgb(120, 0, 0))
                                    .setOutlineWidth(2f)
                            )
                            label.zIndex = circle.zIndex + 1f

                            val listener = MapObjectTapListener { _: MapObject, _: Point ->
                                selectedBuilding = building
                                map.move(CameraPosition(point, 17f, 0f, 0f))
                                true
                            }
                            tapListeners.add(listener)
                            circle.addTapListener(listener)
                            label.addTapListener(listener)
                        }
                    },
                    modifier = Modifier.fillMaxSize()
                )

                Card(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(16.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f)
                    )
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Text("Карта инцидентов", style = MaterialTheme.typography.titleSmall)
                        Text("Подсвечено домов: ${buildings.size}")
                    }
                }

                Column(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(16.dp),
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

                    OutlinedButton(onClick = onDismiss) {
                        Text("×")
                    }
                }

                if (buildings.isEmpty()) {
                    Card(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .padding(16.dp),
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.95f)
                        )
                    ) {
                        Text(
                            text = "На сервере пока нет тревог с координатами.",
                            modifier = Modifier.padding(16.dp)
                        )
                    }
                } else if (selectedBuilding == null) {
                    Card(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .padding(16.dp),
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.95f)
                        )
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                text = "Выберите подсвеченный дом",
                                style = MaterialTheme.typography.titleMedium
                            )
                            Text("Чем насыщеннее красная область, тем больше подтверждений по этому дому.")
                        }
                    }
                } else {
                    BuildingStatsCard(
                        building = selectedBuilding!!,
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .padding(16.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun BuildingStatsCard(
    building: AdminBuildingStats,
    modifier: Modifier = Modifier
) {
    Card(
        modifier = modifier,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.97f)
        )
    ) {
        Column(
            modifier = Modifier
                .padding(12.dp)
                .heightIn(max = 330.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = building.latestAlert.alertType.toAlertTypeLabel(building.latestAlert.customTypeLabel),
                style = MaterialTheme.typography.titleMedium
            )
            Text(building.address)
            Text("Инцидентов: ${building.incidentCount}")
            Text("Подтверждений: ${building.receivedDeviceCount}")

            Divider()

            Text("Нужна помощь: ${building.needHelpCount}")
            Text("В безопасности: ${building.safeCount}")
            Text("Вижу угрозу: ${building.seeDangerCount}")
            Text("Могу помочь: ${building.canHelpCount}")
            Text("Эвакуируюсь: ${building.evacuatingCount}")

            if (building.helpResponses.isNotEmpty()) {
                Divider()
                Text("Кому нужна помощь", style = MaterialTheme.typography.titleSmall)
                building.helpResponses.forEach { response ->
                    Text(response.toMapStatsLine())
                }
            }

            if (building.messages.isNotEmpty()) {
                Divider()
                Text("Сообщения", style = MaterialTheme.typography.titleSmall)
                building.messages.forEach { response ->
                    Text(response.toMapStatsLine())
                }
            }
        }
    }
}

private fun AdminBuildingStats.markerText(): String {
    return receivedDeviceCount.coerceAtLeast(incidentCount).toString()
}

private fun AdminBuildingStats.heatRadiusMeters(): Float {
    val confirmations = receivedDeviceCount.coerceAtLeast(incidentCount)
    return (28f + confirmations * 16f + needHelpCount * 10f).coerceIn(42f, 150f)
}

private fun AdminBuildingStats.heatFillColor(): Int {
    val confirmations = receivedDeviceCount.coerceAtLeast(incidentCount)
    val alpha = (64 + confirmations * 24 + needHelpCount * 18).coerceIn(90, 210)
    val greenBlue = (80 - confirmations * 8 - needHelpCount * 10).coerceIn(0, 70)
    return Color.argb(alpha, 230, greenBlue, greenBlue)
}

private fun AdminBuildingStats.heatStrokeColor(): Int {
    val alpha = if (needHelpCount > 0) 245 else 210
    return Color.argb(alpha, 150, 0, 0)
}

private fun AlertResponse.toMapStatsLine(): String {
    val details = listOfNotNull(
        addressDetails.entrance.takeIf { it.isNotBlank() }?.let { "подъезд $it" },
        addressDetails.floor.takeIf { it.isNotBlank() }?.let { "этаж $it" },
        addressDetails.apartment.takeIf { it.isNotBlank() }?.let { "кв. $it" },
        addressDetails.comment.takeIf { it.isNotBlank() }
    ).joinToString(", ").ifBlank { "адрес не уточнён" }

    val messagePart = message.takeIf { it.isNotBlank() }?.let { ": $it" }.orEmpty()
    return "${deviceId.take(24)}$messagePart ($details)"
}
