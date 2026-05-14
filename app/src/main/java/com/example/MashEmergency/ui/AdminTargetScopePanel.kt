package com.example.MashEmergency.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

data class AlertTargetScope(
    val label: String,
    val radiusMeters: Double?,
    val exactBuilding: Boolean = false
)

val alertTargetScopes = listOf(
    AlertTargetScope("Точный дом", radiusMeters = null, exactBuilding = true),
    AlertTargetScope("Зона 120 м", radiusMeters = 120.0),
    AlertTargetScope("Квартал", radiusMeters = 350.0),
    AlertTargetScope("Район", radiusMeters = 1_000.0)
)

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun AdminTargetScopePanel(
    selected: AlertTargetScope,
    onSelectedChange: (AlertTargetScope) -> Unit,
    modifier: Modifier = Modifier
) {
    Card(modifier = modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text("Область действия", style = MaterialTheme.typography.titleMedium)

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                alertTargetScopes.forEach { scope ->
                    if (selected == scope) {
                        Button(onClick = { onSelectedChange(scope) }) {
                            Text(scope.label)
                        }
                    } else {
                        OutlinedButton(onClick = { onSelectedChange(scope) }) {
                            Text(scope.label)
                        }
                    }
                }
            }

            val description = if (selected.exactBuilding) {
                "Тревога будет показана только пользователям выбранного дома."
            } else {
                "Радиус: ${selected.radiusMeters?.toInt()} м от выбранного дома"
            }
            Text(description)
        }
    }
}
