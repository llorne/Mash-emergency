package com.example.MashEmergency.domain

data class AlertMessage(
    val messageId: String,     // UUID
    val timestampUtc: Long,
    val type: String,          // FIRE / GAS / TEST ...
    val text: String,
    val address: String,
    val senderDeviceId: String,
    val status: String = "ACTIVE", // ACTIVE / CONFIRMED / CLOSED
    val hopCount: Int = 0,
    val ttlSeconds: Long = 3600,
    val createdAtUtc: Long = System.currentTimeMillis()
)