package com.example.MashEmergency.data

import androidx.room.Entity
import androidx.room.PrimaryKey
import com.example.MashEmergency.domain.AlertMessage
import com.example.MashEmergency.domain.AlertType

@Entity(tableName = "alerts")
data class AlertEntity(
    @PrimaryKey
    val messageId: String,
    val timestampUtc: Long,
    val type: String,
    val text: String,
    val address: String,
    val senderDeviceId: String,
    val alertType: String,
    val customTypeLabel: String?,
    val lat: Double?,
    val lon: Double?,
    val buildingId: String?,
    val updatedAtUtc: Long
) {
    fun toDomain(): AlertMessage {
        return AlertMessage(
            messageId = messageId,
            timestampUtc = timestampUtc,
            type = type,
            text = text,
            address = address,
            senderDeviceId = senderDeviceId,
            alertType = runCatching { AlertType.valueOf(alertType) }.getOrDefault(AlertType.TEST),
            customTypeLabel = customTypeLabel,
            lat = lat,
            lon = lon,
            buildingId = buildingId,
            updatedAtUtc = updatedAtUtc
        )
    }

    companion object {
        fun fromDomain(alert: AlertMessage): AlertEntity {
            return AlertEntity(
                messageId = alert.messageId,
                timestampUtc = alert.timestampUtc,
                type = alert.type,
                text = alert.text,
                address = alert.address,
                senderDeviceId = alert.senderDeviceId,
                alertType = alert.alertType.name,
                customTypeLabel = alert.customTypeLabel,
                lat = alert.lat,
                lon = alert.lon,
                buildingId = alert.buildingId,
                updatedAtUtc = alert.updatedAtUtc
            )
        }
    }
}