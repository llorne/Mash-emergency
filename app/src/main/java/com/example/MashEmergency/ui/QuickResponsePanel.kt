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
import com.example.MashEmergency.domain.AlertResponseType

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun QuickResponsePanel(
    selectedType: AlertResponseType?,
    customMessage: String,
    onSelectedTypeChange: (AlertResponseType) -> Unit,
    onCustomMessageChange: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    Card(
        modifier = modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = "Выберите ответ",
                style = MaterialTheme.typography.titleMedium
            )

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                responseOptions.forEach { option ->
                    SelectableResponseButton(
                        text = option.label,
                        selected = selectedType == option.type,
                        onClick = { onSelectedTypeChange(option.type) }
                    )
                }

                SelectableResponseButton(
                    text = "Свое сообщение",
                    selected = selectedType == AlertResponseType.CUSTOM_MESSAGE,
                    onClick = { onSelectedTypeChange(AlertResponseType.CUSTOM_MESSAGE) }
                )
            }

            if (selectedType == AlertResponseType.CUSTOM_MESSAGE) {
                OutlinedTextField(
                    value = customMessage,
                    onValueChange = onCustomMessageChange,
                    label = { Text("Сообщение") },
                    modifier = Modifier.fillMaxWidth(),
                    minLines = 2,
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

            Text(selectedType?.let { "Выбрано: ${it.toResponseLabel()}" } ?: "Ответ пока не выбран")
        }
    }
}

@Composable
private fun SelectableResponseButton(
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

private data class ResponseOption(
    val type: AlertResponseType,
    val label: String
)

private val responseOptions = listOf(
    ResponseOption(AlertResponseType.NEED_HELP, "Нужна помощь"),
    ResponseOption(AlertResponseType.SAFE, "Я в безопасности"),
    ResponseOption(AlertResponseType.SEE_DANGER, "Вижу угрозу"),
    ResponseOption(AlertResponseType.CAN_HELP, "Могу помочь"),
    ResponseOption(AlertResponseType.EVACUATING, "Эвакуируюсь")
)

fun AlertResponseType.toResponseLabel(): String {
    return when (this) {
        AlertResponseType.NEED_HELP -> "Нужна помощь"
        AlertResponseType.SAFE -> "Я в безопасности"
        AlertResponseType.SEE_DANGER -> "Вижу угрозу"
        AlertResponseType.CAN_HELP -> "Могу помочь"
        AlertResponseType.EVACUATING -> "Эвакуируюсь"
        AlertResponseType.CUSTOM_MESSAGE -> "Свое сообщение"
    }
}
