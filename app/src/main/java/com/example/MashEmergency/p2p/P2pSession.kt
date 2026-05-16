package com.example.MashEmergency.p2p

import android.util.Log
import com.example.MashEmergency.data.AlertResponseStore
import com.example.MashEmergency.data.AlertStore
import com.example.MashEmergency.domain.AddressDetails
import com.example.MashEmergency.domain.AlertMessage
import com.example.MashEmergency.domain.AlertResponse
import com.example.MashEmergency.domain.AlertResponseType
import com.example.MashEmergency.domain.AlertSecurity
import com.example.MashEmergency.domain.AlertType
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.BufferedWriter

class P2pSession(
    private val deviceId: String,
    private val store: AlertStore,
    private val responseStore: AlertResponseStore
) {
    companion object {
        private const val ENABLE_PACKET_LOGS = false
    }

    fun runAsClient(reader: BufferedReader, writer: BufferedWriter) {
        val request = buildSnapshotPayload()

        if (ENABLE_PACKET_LOGS) {
            Log.d("P2P_JSON", "CLIENT -> SERVER\n${request.toString(2)}")
        }

        writer.write(request.toString())
        writer.newLine()
        writer.flush()

        val line = reader.readLine() ?: return
        val response = JSONObject(line)

        if (ENABLE_PACKET_LOGS) {
            Log.d("P2P_JSON", "SERVER -> CLIENT\n${response.toString(2)}")
        }

        mergeIncomingPayload(response)
    }

    fun runAsServer(reader: BufferedReader, writer: BufferedWriter) {
        val line = reader.readLine() ?: return
        val request = JSONObject(line)

        if (ENABLE_PACKET_LOGS) {
            Log.d("P2P_JSON", "CLIENT -> SERVER\n${request.toString(2)}")
        }

        mergeIncomingPayload(request)

        val response = buildSnapshotPayload()

        if (ENABLE_PACKET_LOGS) {
            Log.d("P2P_JSON", "SERVER -> CLIENT\n${response.toString(2)}")
        }

        writer.write(response.toString())
        writer.newLine()
        writer.flush()
    }

    private fun buildSnapshotPayload(): JSONObject {
        val alerts = store.all().mapNotNull { alert ->
            val trust = AlertSecurity.verify(alert)
            when {
                trust.trusted -> alert
                alert.signature.isNullOrBlank() -> AlertSecurity.seal(alert, authorId = deviceId)
                else -> {
                    P2pLog.d(
                        "SECURITY",
                        "skip outgoing alert id=${alert.messageId.take(8)} reason=${trust.reason}"
                    )
                    null
                }
            }
        }
        val responses = responseStore.all()

        return JSONObject()
            .put("deviceId", deviceId)
            .put("sentAtUtc", System.currentTimeMillis())
            .put("alerts", alerts.toAlertsJsonArray())
            .put("responses", responses.toResponsesJsonArray())
    }

    private fun mergeIncomingPayload(payload: JSONObject) {
        val incomingAlerts = payload.optJSONArray("alerts")?.toAlerts().orEmpty()
        val incomingResponses = payload.optJSONArray("responses")?.toResponses().orEmpty()

        if (incomingAlerts.isNotEmpty()) {
            P2pLog.d("SESSION", "mergeIncomingPayload alerts=${incomingAlerts.size}")

            incomingAlerts.forEach { alert ->
                val trust = AlertSecurity.verify(alert)
                if (trust.trusted) {
                    store.upsert(alert)
                } else {
                    P2pLog.d(
                        "SECURITY",
                        "rejected p2p alert id=${alert.messageId.take(8)} reason=${trust.reason}"
                    )
                }
            }
        }

        if (incomingResponses.isNotEmpty()) {
            P2pLog.d("SESSION", "mergeIncomingPayload responses=${incomingResponses.size}")
            incomingResponses.forEach { responseStore.upsert(it) }
        }
    }

    private fun List<AlertMessage>.toAlertsJsonArray(): JSONArray {
        val arr = JSONArray()

        forEach { a ->
            val json = JSONObject()
                .put("messageId", a.messageId)
                .put("timestampUtc", a.timestampUtc)
                .put("type", a.type)
                .put("text", a.text)
                .put("address", a.address)
                .put("senderDeviceId", a.senderDeviceId)
                .put("alertType", a.alertType.name)
                .put("customTypeLabel", a.customTypeLabel)
                .put("lat", a.lat)
                .put("lon", a.lon)
                .put("buildingId", a.buildingId)
                .put("targetExactBuilding", a.targetExactBuilding)
                .put("targetRadiusMeters", a.targetRadiusMeters)
                .put("targetAddressDetails", a.targetAddressDetails?.toJson())
                .put("updatedAtUtc", a.updatedAtUtc)
                .put("securityVersion", a.securityVersion)
                .put("authorId", a.authorId)
                .put("keyId", a.keyId)
                .put("signedAtUtc", a.signedAtUtc)
                .put("expiresAtUtc", a.expiresAtUtc)
                .put("signature", a.signature)

            if (ENABLE_PACKET_LOGS) Log.d("P2P_JSON", json.toString(2))
            arr.put(json)
        }

        return arr
    }

    private fun List<AlertResponse>.toResponsesJsonArray(): JSONArray {
        val arr = JSONArray()

        forEach { r ->
            val json = JSONObject()
                .put("responseId", r.responseId)
                .put("alertId", r.alertId)
                .put("deviceId", r.deviceId)
                .put("responseType", r.responseType.name)
                .put("message", r.message)
                .put("timestampUtc", r.timestampUtc)
                .put("updatedAtUtc", r.updatedAtUtc)
                .put("syncedToServer", r.syncedToServer)
                .put(
                    "addressDetails",
                    JSONObject()
                        .put("entrance", r.addressDetails.entrance)
                        .put("floor", r.addressDetails.floor)
                        .put("apartment", r.addressDetails.apartment)
                        .put("comment", r.addressDetails.comment)
                )

            if (ENABLE_PACKET_LOGS) Log.d("P2P_JSON", json.toString(2))
            arr.put(json)
        }

        return arr
    }

    private fun JSONArray.toAlerts(): List<AlertMessage> =
        (0 until length()).map { idx ->
            val o = getJSONObject(idx)
            val timestampUtc = o.getLong("timestampUtc")

            AlertMessage(
                messageId = o.getString("messageId"),
                timestampUtc = timestampUtc,
                type = o.getString("type"),
                text = o.getString("text"),
                address = o.getString("address"),
                senderDeviceId = o.getString("senderDeviceId"),
                alertType = runCatching {
                    AlertType.valueOf(o.optString("alertType", AlertType.TEST.name))
                }.getOrDefault(AlertType.TEST),
                customTypeLabel = o.optString("customTypeLabel", "").ifBlank { null },
                lat = if (o.has("lat") && !o.isNull("lat")) o.getDouble("lat") else null,
                lon = if (o.has("lon") && !o.isNull("lon")) o.getDouble("lon") else null,
                buildingId = o.optString("buildingId", "").ifBlank { null },
                targetExactBuilding = o.optBoolean("targetExactBuilding", false),
                targetRadiusMeters = if (o.has("targetRadiusMeters") && !o.isNull("targetRadiusMeters")) {
                    o.getDouble("targetRadiusMeters")
                } else {
                    null
                },
                targetAddressDetails = o.optJSONObject("targetAddressDetails")?.toAddressDetails(),
                updatedAtUtc = o.optLong("updatedAtUtc", timestampUtc),
                securityVersion = o.optInt("securityVersion", 1),
                authorId = o.optString("authorId", "").ifBlank { null },
                keyId = o.optString("keyId", "").ifBlank { null },
                signedAtUtc = if (o.has("signedAtUtc") && !o.isNull("signedAtUtc")) o.getLong("signedAtUtc") else null,
                expiresAtUtc = if (o.has("expiresAtUtc") && !o.isNull("expiresAtUtc")) o.getLong("expiresAtUtc") else null,
                signature = o.optString("signature", "").ifBlank { null }
            )
        }

    private fun JSONArray.toResponses(): List<AlertResponse> =
        (0 until length()).map { idx ->
            val o = getJSONObject(idx)
            val timestampUtc = o.getLong("timestampUtc")
            val addressObj = o.optJSONObject("addressDetails") ?: JSONObject()

            AlertResponse(
                responseId = o.getString("responseId"),
                alertId = o.getString("alertId"),
                deviceId = o.getString("deviceId"),
                responseType = runCatching {
                    AlertResponseType.valueOf(
                        o.optString("responseType", AlertResponseType.CUSTOM_MESSAGE.name)
                    )
                }.getOrDefault(AlertResponseType.CUSTOM_MESSAGE),
                message = o.optString("message", ""),
                addressDetails = AddressDetails(
                    entrance = addressObj.optString("entrance", ""),
                    floor = addressObj.optString("floor", ""),
                    apartment = addressObj.optString("apartment", ""),
                    comment = addressObj.optString("comment", "")
                ),
                timestampUtc = timestampUtc,
                updatedAtUtc = o.optLong("updatedAtUtc", timestampUtc),
                syncedToServer = o.optBoolean("syncedToServer", false)
            )
        }

    private fun AddressDetails.toJson(): JSONObject =
        JSONObject()
            .put("entrance", entrance)
            .put("floor", floor)
            .put("apartment", apartment)
            .put("comment", comment)

    private fun JSONObject.toAddressDetails(): AddressDetails =
        AddressDetails(
            entrance = optString("entrance", ""),
            floor = optString("floor", ""),
            apartment = optString("apartment", ""),
            comment = optString("comment", "")
        )
}
