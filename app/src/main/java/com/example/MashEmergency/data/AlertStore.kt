package com.example.MashEmergency.data

import com.example.MashEmergency.domain.AlertMessage
import java.util.concurrent.ConcurrentHashMap

class AlertStore {
    private val map = ConcurrentHashMap<String, AlertMessage>()

    fun upsert(alert: AlertMessage) { map[alert.messageId] = alert }
    fun getKnownIds(): List<String> = map.keys().toList()
    fun getByIds(ids: List<String>): List<AlertMessage> = ids.mapNotNull { map[it] }
    fun all(): List<AlertMessage> = map.values.sortedByDescending { it.timestampUtc }
}