package com.example.MashEmergency.data

import com.example.MashEmergency.domain.AlertMessage
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

class AlertApiClient(
    private val baseUrl: String,
    private val http: OkHttpClient = OkHttpClient()
) {
    private val jsonMedia = "application/json; charset=utf-8".toMediaType()

    fun publishAlert(alert: AlertMessage): AlertMessage? {
        val bodyJson = JSONObject()
            .put("type", alert.type)
            .put("text", alert.text)
            .put("address", alert.address)
            .put("senderDeviceId", alert.senderDeviceId)

        val req = Request.Builder()
            .url("$baseUrl/alerts")
            .post(bodyJson.toString().toRequestBody(jsonMedia))
            .build()

        http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return null
            val body = resp.body?.string() ?: return null
            val o = JSONObject(body)
            return AlertMessage(
                messageId = o.getString("messageId"),
                timestampUtc = o.getLong("timestampUtc"),
                type = o.getString("type"),
                text = o.getString("text"),
                address = o.getString("address"),
                senderDeviceId = o.getString("senderDeviceId"),
                status = o.optString("status", "ACTIVE")
            )
        }
    }

    fun fetchAlerts(after: Long): List<AlertMessage> {
        val req = Request.Builder()
            .url("$baseUrl/alerts?after=$after")
            .get()
            .build()

        http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return emptyList()
            val body = resp.body?.string() ?: return emptyList()

            val arr = JSONArray(body)
            return (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                AlertMessage(
                    messageId = o.getString("messageId"),
                    timestampUtc = o.getLong("timestampUtc"),
                    type = o.getString("type"),
                    text = o.getString("text"),
                    address = o.getString("address"),
                    senderDeviceId = o.getString("senderDeviceId"),
                    status = o.optString("status", "ACTIVE")
                )
            }
        }
    }
    fun resetAlerts(): Boolean {
        val req = Request.Builder()
            .url("$baseUrl/alerts/reset")
            .post("".toRequestBody("application/json".toMediaType()))
            .build()

        http.newCall(req).execute().use { resp ->
            return resp.isSuccessful
        }
    }
}