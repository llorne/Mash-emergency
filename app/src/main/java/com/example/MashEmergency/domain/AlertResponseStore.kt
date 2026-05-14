package com.example.MashEmergency.data

import android.content.Context
import com.example.MashEmergency.domain.AddressDetails
import com.example.MashEmergency.domain.AlertResponse
import com.example.MashEmergency.domain.AlertResponseType
import com.example.MashEmergency.p2p.P2pLog
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.ConcurrentHashMap

class AlertResponseStore(
    private val context: Context,
    private val fileName: String = "alert_responses.json"
) {
    private val file = File(context.filesDir, fileName)
    private val items = stores.getOrPut(file.absolutePath) {
        ConcurrentHashMap()
    }

    fun all(): List<AlertResponse> {
        return items.values.sortedByDescending { it.timestampUtc }
    }

    fun forAlert(alertId: String): List<AlertResponse> {
        return items.values
            .filter { it.alertId == alertId }
            .sortedByDescending { it.timestampUtc }
    }

    fun unsynced(): List<AlertResponse> {
        return items.values
            .filter { !it.syncedToServer }
            .sortedBy { it.timestampUtc }
    }

    fun getById(responseId: String): AlertResponse? {
        return items[responseId]
    }

    fun upsert(response: AlertResponse) {
        val existing = items[response.responseId]

        if (existing == null) {
            items[response.responseId] = response
            P2pLog.d(
                "RESP_STORE",
                "upsert existed=false id=${response.responseId.take(8)} alert=${response.alertId.take(8)} type=${response.responseType}"
            )
            saveToDisk()
            return
        }

        if (response.updatedAtUtc >= existing.updatedAtUtc) {
            val merged = response.copy(
                syncedToServer = existing.syncedToServer || response.syncedToServer
            )

            if (merged == existing) {
                P2pLog.d(
                    "RESP_STORE",
                    "upsert skipped same id=${response.responseId.take(8)}"
                )
                return
            }

            items[response.responseId] = merged
            P2pLog.d(
                "RESP_STORE",
                "upsert existed=true updated id=${merged.responseId.take(8)} alert=${merged.alertId.take(8)} type=${merged.responseType}"
            )
            saveToDisk()
        } else {
            P2pLog.d(
                "RESP_STORE",
                "upsert skipped older id=${response.responseId.take(8)} existingUpdated=${existing.updatedAtUtc} incomingUpdated=${response.updatedAtUtc}"
            )
        }
    }

    fun markSynced(responseIds: List<String>) {
        var changed = false

        responseIds.forEach { id ->
            val current = items[id] ?: return@forEach
            if (!current.syncedToServer) {
                items[id] = current.copy(syncedToServer = true)
                changed = true
            }
        }

        if (changed) {
            P2pLog.d("RESP_STORE", "markSynced count=${responseIds.size}")
            saveToDisk()
        }
    }

    fun loadFromDisk() {
        val file = getFile()
        if (!file.exists()) {
            P2pLog.d("RESP_STORE", "loadFromDisk no file")
            return
        }

        runCatching {
            val text = file.readText()
            val arr = JSONArray(text)

            items.clear()

            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                val response = obj.toAlertResponse()
                items[response.responseId] = response
            }

            P2pLog.d("RESP_STORE", "loadFromDisk count=${items.size}")
        }.onFailure {
            P2pLog.e("RESP_STORE", "loadFromDisk failed", it)
        }
    }

    fun saveToDisk() {
        runCatching {
            val arr = JSONArray()
            all().forEach { arr.put(it.toJson()) }
            getFile().writeText(arr.toString())
            P2pLog.d("RESP_STORE", "saveToDisk count=${items.size}")
        }.onFailure {
            P2pLog.e("RESP_STORE", "saveToDisk failed", it)
        }
    }

    fun clear() {
        items.clear()
        saveToDisk()
    }

    private fun getFile(): File {
        return file
    }

    companion object {
        private val stores = ConcurrentHashMap<String, ConcurrentHashMap<String, AlertResponse>>()
    }
}

private fun AlertResponse.toJson(): JSONObject {
    return JSONObject().apply {
        put("responseId", responseId)
        put("alertId", alertId)
        put("deviceId", deviceId)
        put("responseType", responseType.name)
        put("message", message)
        put("timestampUtc", timestampUtc)
        put("updatedAtUtc", updatedAtUtc)
        put("syncedToServer", syncedToServer)

        put(
            "addressDetails",
            JSONObject().apply {
                put("entrance", addressDetails.entrance)
                put("floor", addressDetails.floor)
                put("apartment", addressDetails.apartment)
                put("comment", addressDetails.comment)
            }
        )
    }
}

private fun JSONObject.toAlertResponse(): AlertResponse {
    val addressObj = optJSONObject("addressDetails") ?: JSONObject()

    return AlertResponse(
        responseId = getString("responseId"),
        alertId = getString("alertId"),
        deviceId = getString("deviceId"),
        responseType = AlertResponseType.valueOf(getString("responseType")),
        message = optString("message", ""),
        addressDetails = AddressDetails(
            entrance = addressObj.optString("entrance", ""),
            floor = addressObj.optString("floor", ""),
            apartment = addressObj.optString("apartment", ""),
            comment = addressObj.optString("comment", "")
        ),
        timestampUtc = getLong("timestampUtc"),
        updatedAtUtc = optLong("updatedAtUtc", getLong("timestampUtc")),
        syncedToServer = optBoolean("syncedToServer", false)
    )
}
