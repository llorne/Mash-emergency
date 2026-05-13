package com.example.MashEmergency.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.Divider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.example.MashEmergency.domain.AdminAlertStats
import com.example.MashEmergency.domain.AlertResponse
import com.example.MashEmergency.domain.AlertResponseType

@Composable
fun AdminStatsDialog(
    stats: List<AdminAlertStats>,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Статистика тревог") },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 560.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                val totalResponses = stats.sumOf { it.responses.size }
                val totalDevices = stats.flatMap { it.responses.map { response -> response.deviceId } }
                    .distinct()
                    .size

                Text("Тревог: ${stats.size}")
                Text("Устройств с ответами: $totalDevices")
                Text("Ответов всего: $totalResponses")

                Divider()

                if (stats.isEmpty()) {
                    Text("На сервере пока нет тревог.")
                } else {
                    stats.forEach { item ->
                        AlertStatsCard(item)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("ОК")
            }
        }
    )
}

@Composable
private fun AlertStatsCard(item: AdminAlertStats) {
    Card(Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = item.alert.alertType.toAlertTypeLabel(item.alert.customTypeLabel),
                style = MaterialTheme.typography.titleMedium
            )
            Text(item.alert.address)
            Text("ID: ${item.alert.messageId.take(8)}")
            Text("Устройств с ответами: ${item.receivedDeviceCount}")

            Divider()

            Text("Нужна помощь: ${item.needHelpCount}")
            Text("В безопасности: ${item.safeCount}")
            Text("Вижу угрозу: ${item.seeDangerCount}")
            Text("Могу помочь: ${item.canHelpCount}")
            Text("Эвакуируюсь: ${item.evacuatingCount}")

            val needHelp = item.responses.filter { it.responseType == AlertResponseType.NEED_HELP }
            if (needHelp.isNotEmpty()) {
                Divider()
                Text("Кому нужна помощь", style = MaterialTheme.typography.titleSmall)
                needHelp.forEach { response ->
                    Text(response.toAdminLine())
                }
            }

            val messages = item.responses.filter {
                it.responseType == AlertResponseType.CUSTOM_MESSAGE && it.message.isNotBlank()
            }
            if (messages.isNotEmpty()) {
                Divider()
                Text("Сообщения", style = MaterialTheme.typography.titleSmall)
                messages.forEach { response ->
                    Text(response.toAdminLine())
                }
            }
        }
    }
}

private fun AlertResponse.toAdminLine(): String {
    val details = listOfNotNull(
        addressDetails.entrance.takeIf { it.isNotBlank() }?.let { "подъезд $it" },
        addressDetails.floor.takeIf { it.isNotBlank() }?.let { "этаж $it" },
        addressDetails.apartment.takeIf { it.isNotBlank() }?.let { "кв. $it" },
        addressDetails.comment.takeIf { it.isNotBlank() }
    ).joinToString(", ").ifBlank { "адрес не уточнён" }

    val messagePart = message.takeIf { it.isNotBlank() }?.let { ": $it" }.orEmpty()
    return "${deviceId.take(24)}$messagePart ($details)"
}
