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
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.example.MashEmergency.domain.AlertType

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun AdminAlertTypePanel(
    selectedType: AlertType,
    customTypeLabel: String,
    onSelectedTypeChange: (AlertType) -> Unit,
    onCustomTypeLabelChange: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    Card(modifier = modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = "Тип тревоги",
                style = MaterialTheme.typography.titleMedium
            )

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                AlertType.entries.forEach { type ->
                    SelectableAlertTypeButton(
                        text = type.toAlertTypeLabel(),
                        selected = selectedType == type,
                        onClick = { onSelectedTypeChange(type) }
                    )
                }
            }

            if (selectedType == AlertType.OTHER) {
                OutlinedTextField(
                    value = customTypeLabel,
                    onValueChange = onCustomTypeLabelChange,
                    label = { Text("Название типа") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = MaterialTheme.colorScheme.onSurface,
                        unfocusedTextColor = MaterialTheme.colorScheme.onSurface,
                        focusedContainerColor = MaterialTheme.colorScheme.surface,
                        unfocusedContainerColor = MaterialTheme.colorScheme.surface,
                        cursorColor = MaterialTheme.colorScheme.primary,
                        focusedLabelColor = MaterialTheme.colorScheme.primary,
                        unfocusedLabelColor = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                )
            }

            Text("Выбрано: ${selectedType.toAlertTypeLabel(customTypeLabel.trim().ifBlank { null })}")
        }
    }
}

@Composable
private fun SelectableAlertTypeButton(
    text: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    if (selected) {
        Button(onClick = onClick) {
            Text(text)
        }
    } else {
        OutlinedButton(onClick = onClick) {
            Text(text)
        }
    }
}

fun AlertType.toAlertTypeLabel(customLabel: String? = null): String {
    return when (this) {
        AlertType.FIRE -> "Пожар"
        AlertType.TEST -> "Тест"
        AlertType.MEDICAL -> "Медицина"
        AlertType.SECURITY -> "Угроза"
        AlertType.EVACUATION -> "Эвакуация"
        AlertType.OTHER -> customLabel?.takeIf { it.isNotBlank() } ?: "Другое"
    }
}
