package com.example.MashEmergency.domain

data class AlertMessage(
    val messageId: String,
    val timestampUtc: Long,
    val type: String,
    val text: String,
    val address: String,
    val senderDeviceId: String,

    val alertType: AlertType = AlertType.TEST,
    val customTypeLabel: String? = null,
    val lat: Double? = null,
    val lon: Double? = null,
    val buildingId: String? = null,
    val targetExactBuilding: Boolean = false,
    val targetRadiusMeters: Double? = null,
    val targetAddressDetails: AddressDetails? = null,
    val updatedAtUtc: Long = timestampUtc
)
