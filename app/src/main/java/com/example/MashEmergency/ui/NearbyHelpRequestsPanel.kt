package com.example.MashEmergency.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.example.MashEmergency.domain.AlertResponse

@Composable
fun NearbyHelpRequestsPanel(
    requests: List<AlertResponse>,
    modifier: Modifier = Modifier
) {
    Card(modifier = modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = "Людям рядом нужна помощь",
                style = MaterialTheme.typography.titleMedium
            )

            if (requests.isEmpty()) {
                Text("Пока нет запросов о помощи по этой тревоге.")
            } else {
                requests.forEach { request ->
                    Text(request.toNearbyHelpLine())
                }
            }
        }
    }
}

private fun AlertResponse.toNearbyHelpLine(): String {
    val details = listOfNotNull(
        addressDetails.entrance.takeIf { it.isNotBlank() }?.let { "подъезд $it" },
        addressDetails.floor.takeIf { it.isNotBlank() }?.let { "этаж $it" },
        addressDetails.apartment.takeIf { it.isNotBlank() }?.let { "кв. $it" },
        addressDetails.comment.takeIf { it.isNotBlank() }
    ).joinToString(", ").ifBlank { "адрес не уточнен" }

    val messagePart = message
        .takeIf { it.isNotBlank() && it != "Нужна помощь" }
        ?.let { ": $it" }
        .orEmpty()

    return "${deviceId.take(24)}$messagePart ($details)"
}
