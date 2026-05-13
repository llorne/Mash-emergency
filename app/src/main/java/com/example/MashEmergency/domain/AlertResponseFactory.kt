package com.example.MashEmergency.domain

import java.util.UUID

fun buildAlertResponse(
    alertId: String,
    deviceId: String,
    type: AlertResponseType,
    message: String,
    addressDetails: AddressDetails
): AlertResponse {
    val now = System.currentTimeMillis()
    val responseId = if (type == AlertResponseType.CUSTOM_MESSAGE) {
        UUID.randomUUID().toString()
    } else {
        "${alertId}_${deviceId}_${type.name}"
    }

    return AlertResponse(
        responseId = responseId,
        alertId = alertId,
        deviceId = deviceId,
        responseType = type,
        message = message,
        addressDetails = addressDetails,
        timestampUtc = now,
        updatedAtUtc = now,
        syncedToServer = false
    )
}
