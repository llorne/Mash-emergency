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
    val targetExactBuilding: Boolean,
    val targetRadiusMeters: Double?,
    val targetEntrance: String?,
    val targetFloor: String?,
    val targetApartment: String?,
    val targetComment: String?,
    val updatedAtUtc: Long,
    val securityVersion: Int,
    val authorId: String?,
    val keyId: String?,
    val signedAtUtc: Long?,
    val expiresAtUtc: Long?,
    val signature: String?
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
            targetExactBuilding = targetExactBuilding,
            targetRadiusMeters = targetRadiusMeters,
            targetAddressDetails = if (
                targetEntrance.isNullOrBlank() &&
                targetFloor.isNullOrBlank() &&
                targetApartment.isNullOrBlank() &&
                targetComment.isNullOrBlank()
            ) {
                null
            } else {
                com.example.MashEmergency.domain.AddressDetails(
                    entrance = targetEntrance.orEmpty(),
                    floor = targetFloor.orEmpty(),
                    apartment = targetApartment.orEmpty(),
                    comment = targetComment.orEmpty()
                )
            },
            updatedAtUtc = updatedAtUtc,
            securityVersion = securityVersion,
            authorId = authorId,
            keyId = keyId,
            signedAtUtc = signedAtUtc,
            expiresAtUtc = expiresAtUtc,
            signature = signature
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
                targetExactBuilding = alert.targetExactBuilding,
                targetRadiusMeters = alert.targetRadiusMeters,
                targetEntrance = alert.targetAddressDetails?.entrance,
                targetFloor = alert.targetAddressDetails?.floor,
                targetApartment = alert.targetAddressDetails?.apartment,
                targetComment = alert.targetAddressDetails?.comment,
                updatedAtUtc = alert.updatedAtUtc,
                securityVersion = alert.securityVersion,
                authorId = alert.authorId,
                keyId = alert.keyId,
                signedAtUtc = alert.signedAtUtc,
                expiresAtUtc = alert.expiresAtUtc,
                signature = alert.signature
            )
        }
    }
}
