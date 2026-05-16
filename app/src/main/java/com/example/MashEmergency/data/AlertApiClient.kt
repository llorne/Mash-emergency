package com.example.MashEmergency.data

import com.example.MashEmergency.domain.AlertMessage
import com.example.MashEmergency.domain.AlertResponse
import com.example.MashEmergency.domain.AlertResponseType
import com.example.MashEmergency.domain.AlertType
import com.example.MashEmergency.domain.AddressDetails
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
            .put("alertType", alert.alertType.name)
            .put("customTypeLabel", alert.customTypeLabel)
            .put("lat", alert.lat)
            .put("lon", alert.lon)
            .put("buildingId", alert.buildingId)
            .put("targetExactBuilding", alert.targetExactBuilding)
            .put("targetRadiusMeters", alert.targetRadiusMeters)
            .put("targetAddressDetails", alert.targetAddressDetails?.toJson())
            .put("updatedAtUtc", alert.updatedAtUtc)
            .put("securityVersion", alert.securityVersion)
            .put("authorId", alert.authorId)
            .put("keyId", alert.keyId)
            .put("signedAtUtc", alert.signedAtUtc)
            .put("expiresAtUtc", alert.expiresAtUtc)
            .put("signature", alert.signature)

        val req = Request.Builder()
            .url("$baseUrl/alerts")
            .post(bodyJson.toString().toRequestBody(jsonMedia))
            .build()

        http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return null
            val body = resp.body?.string() ?: return null
            val o = JSONObject(body)
            return o.toAlertMessage()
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
                arr.getJSONObject(i).toAlertMessage()
            }
        }
    }

    fun publishResponses(responses: List<AlertResponse>): Boolean {
        if (responses.isEmpty()) return true

        val arr = JSONArray()
        responses.forEach { r ->
            arr.put(
                JSONObject()
                    .put("responseId", r.responseId)
                    .put("alertId", r.alertId)
                    .put("deviceId", r.deviceId)
                    .put("responseType", r.responseType.name)
                    .put("message", r.message)
                    .put("timestampUtc", r.timestampUtc)
                    .put("updatedAtUtc", r.updatedAtUtc)
                    .put("syncedToServer", true)
                    .put(
                        "addressDetails",
                        JSONObject()
                            .put("entrance", r.addressDetails.entrance)
                            .put("floor", r.addressDetails.floor)
                            .put("apartment", r.addressDetails.apartment)
                            .put("comment", r.addressDetails.comment)
                    )
            )
        }

        val req = Request.Builder()
            .url("$baseUrl/alert-responses/bulk")
            .post(arr.toString().toRequestBody(jsonMedia))
            .build()

        http.newCall(req).execute().use { resp ->
            return resp.isSuccessful
        }
    }

    fun fetchResponses(): List<AlertResponse> {
        val req = Request.Builder()
            .url("$baseUrl/alert-responses")
            .get()
            .build()

        http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return emptyList()
            val body = resp.body?.string() ?: return emptyList()

            val arr = JSONArray(body)
            return (0 until arr.length()).mapNotNull { i ->
                runCatching { arr.getJSONObject(i).toAlertResponse() }.getOrNull()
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

private fun JSONObject.toAlertMessage(): AlertMessage {
    val timestampUtc = getLong("timestampUtc")

    return AlertMessage(
        messageId = getString("messageId"),
        timestampUtc = timestampUtc,
        type = getString("type"),
        text = getString("text"),
        address = getString("address"),
        senderDeviceId = getString("senderDeviceId"),
        alertType = runCatching {
            AlertType.valueOf(optString("alertType", AlertType.TEST.name))
        }.getOrDefault(AlertType.TEST),
        customTypeLabel = optString("customTypeLabel", "").ifBlank { null },
        lat = if (has("lat") && !isNull("lat")) getDouble("lat") else null,
        lon = if (has("lon") && !isNull("lon")) getDouble("lon") else null,
        buildingId = optString("buildingId", "").ifBlank { null },
        targetExactBuilding = optBoolean("targetExactBuilding", false),
        targetRadiusMeters = if (has("targetRadiusMeters") && !isNull("targetRadiusMeters")) {
            getDouble("targetRadiusMeters")
        } else {
            null
        },
        targetAddressDetails = optJSONObject("targetAddressDetails")?.toAddressDetails(),
        updatedAtUtc = optLong("updatedAtUtc", timestampUtc),
        securityVersion = optInt("securityVersion", 1),
        authorId = optString("authorId", "").ifBlank { null },
        keyId = optString("keyId", "").ifBlank { null },
        signedAtUtc = if (has("signedAtUtc") && !isNull("signedAtUtc")) getLong("signedAtUtc") else null,
        expiresAtUtc = if (has("expiresAtUtc") && !isNull("expiresAtUtc")) getLong("expiresAtUtc") else null,
        signature = optString("signature", "").ifBlank { null }
    )
}

private fun AddressDetails.toJson(): JSONObject {
    return JSONObject()
        .put("entrance", entrance)
        .put("floor", floor)
        .put("apartment", apartment)
        .put("comment", comment)
}

private fun JSONObject.toAddressDetails(): AddressDetails {
    return AddressDetails(
        entrance = optString("entrance", ""),
        floor = optString("floor", ""),
        apartment = optString("apartment", ""),
        comment = optString("comment", "")
    )
}

private fun JSONObject.toAlertResponse(): AlertResponse {
    val timestampUtc = optLong("timestampUtc", System.currentTimeMillis())
    val addressObj = optJSONObject("addressDetails") ?: JSONObject()

    return AlertResponse(
        responseId = getString("responseId"),
        alertId = getString("alertId"),
        deviceId = getString("deviceId"),
        responseType = runCatching {
            AlertResponseType.valueOf(optString("responseType", AlertResponseType.CUSTOM_MESSAGE.name))
        }.getOrDefault(AlertResponseType.CUSTOM_MESSAGE),
        message = optString("message", ""),
        addressDetails = AddressDetails(
            entrance = addressObj.optString("entrance", ""),
            floor = addressObj.optString("floor", ""),
            apartment = addressObj.optString("apartment", ""),
            comment = addressObj.optString("comment", "")
        ),
        timestampUtc = timestampUtc,
        updatedAtUtc = optLong("updatedAtUtc", timestampUtc),
        syncedToServer = optBoolean("syncedToServer", true)
    )
}
