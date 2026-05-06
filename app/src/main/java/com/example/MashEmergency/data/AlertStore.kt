package com.example.MashEmergency.data

import android.content.Context
import com.example.MashEmergency.domain.AlertMessage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

class AlertStore(
    context: Context? = null,
    dbName: String = "alerts.db"
) {
    private val map = ConcurrentHashMap<String, AlertMessage>()

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val dao: AlertDao? = context?.applicationContext
        ?.let { AlertDatabase.getInstance(it, dbName).alertDao() }

    suspend fun loadFromDisk() {
        val loaded = dao?.getAllOnce().orEmpty().map { it.toDomain() }
        map.clear()
        loaded.forEach { alert ->
            map[alert.messageId] = alert
        }
    }

    fun upsert(alert: AlertMessage) {
        map[alert.messageId] = alert

        dao?.let { safeDao ->
            appScope.launch {
                safeDao.upsert(AlertEntity.fromDomain(alert))
            }
        }
    }

    fun upsertAll(alerts: List<AlertMessage>) {
        alerts.forEach { alert ->
            map[alert.messageId] = alert
        }

        dao?.let { safeDao ->
            appScope.launch {
                safeDao.upsertAll(alerts.map { AlertEntity.fromDomain(it) })
            }
        }
    }

    fun getKnownIds(): List<String> = map.keys().toList()

    fun getByIds(ids: List<String>): List<AlertMessage> =
        ids.mapNotNull { map[it] }

    fun all(): List<AlertMessage> =
        map.values.sortedByDescending { it.timestampUtc }

    fun clearMemoryOnly() {
        map.clear()
    }

    fun clearAllPersisted() {
        map.clear()
        dao?.let { safeDao ->
            appScope.launch {
                safeDao.clearAll()
            }
        }
    }
}