package com.example.MashEmergency.domain

data class AlertResponse(
    val responseId: String,
    val alertId: String,
    val deviceId: String,
    val responseType: AlertResponseType,
    val message: String = "",
    val addressDetails: AddressDetails = AddressDetails(),
    val timestampUtc: Long,
    val updatedAtUtc: Long = timestampUtc,
    val syncedToServer: Boolean = false
)