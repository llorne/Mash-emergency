package com.example.MashEmergency.domain

data class AlertMessage(
    val messageId: String,     // UUID
    val timestampUtc: Long,
    val type: String,          // FIRE / GAS / TEST ...
    val text: String,
    val address: String,
    val senderDeviceId: String,
    val status: String = "ACTIVE" // ACTIVE / CONFIRMED / CLOSED
)