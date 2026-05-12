package com.example.MashEmergency.p2p

data class TransferStatus(
    val direction: String,           // "RECEIVED" / "SENT"
    val peerName: String,            // имя соседнего устройства
    val alertIdShort: String,        // короткий messageId
    val originalSenderId: String,    // senderDeviceId из AlertMessage
    val endToEndDelayMs: Long,       // now - alert.timestampUtc
    val syncDurationMs: Long,        // длина самой p2p sync-сессии
    val transferredCount: Int,       // сколько сообщений ушло/пришло в этой сессии
    val timestampMs: Long = System.currentTimeMillis()
)