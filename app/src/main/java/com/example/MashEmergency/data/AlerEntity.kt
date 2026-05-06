package com.example.MashEmergency.data

import androidx.room.Entity
import androidx.room.PrimaryKey
import com.example.MashEmergency.domain.AlertMessage

@Entity(tableName = "alerts")
data class AlertEntity(
    @PrimaryKey
    val messageId: String,
    val timestampUtc: Long,
    val type: String,
    val text: String,
    val address: String,
    val senderDeviceId: String,
    val status: String
) {
    fun toDomain(): AlertMessage {
        return AlertMessage(
            messageId = messageId,
            timestampUtc = timestampUtc,
            type = type,
            text = text,
            address = address,
            senderDeviceId = senderDeviceId,
            status = status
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
                status = alert.status
            )
        }
    }
}