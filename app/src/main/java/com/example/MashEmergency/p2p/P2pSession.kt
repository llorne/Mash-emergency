package com.example.MashEmergency.p2p

import android.util.Log
import com.example.MashEmergency.data.AlertStore
import com.example.MashEmergency.domain.AlertMessage
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.BufferedWriter
import kotlin.math.min

class P2pSession(
    private val deviceId: String,
    private val store: AlertStore
) {

    // ---- Protocol tuning (safe defaults) ----
    private companion object {
        private const val TAG = "P2P"
        private const val MAX_FRAME_CHARS = 200_000      // защитный лимит на один JSON-фрейм
        private const val MAX_IDS_IN_HELLO = 2_000       // чтобы HELLO не раздувался бесконечно
        private const val SEND_BATCH_SIZE = 20           // сколько AlertMessage в одном SEND
        private const val ENABLE_PACKET_LOGS = true      // выключи, если логов слишком много
    }

    // ---- Public API ----
    fun runAsServer(reader: BufferedReader, writer: BufferedWriter) {
        // 1) receive HELLO
        val hello = readFrame(reader) ?: return
        if (hello.optString("t") != "HELLO") return
        val peerKnown = hello.optJSONArray("known")?.toStringList() ?: emptyList()

        // 2) send HELLO
        sendHello(writer)

        // 3) receive WANT from client -> SEND what client asked
        val want1 = readFrame(reader) ?: return
        if (want1.optString("t") != "WANT") return
        val wantIds1 = want1.optJSONArray("ids")?.toStringList() ?: emptyList()
        val toClient = store.getByIds(wantIds1)
        sendAlertsBatched(writer, toClient)

        // 4) server requests what it needs from client (based on peer HELLO)
        val needFromClient = peerKnown.filterNot { it in store.getKnownIdsSetSnapshot() }
        val want2 = JSONObject()
            .put("t", "WANT")
            .put("ids", JSONArray(needFromClient))
        writeFrame(writer, want2)

        // 5) receive client's SEND batches until SEND_END
        receiveAlertsUntilEnd(reader)
    }

    fun runAsClient(reader: BufferedReader, writer: BufferedWriter) {
        // 1) send HELLO
        sendHello(writer)

        // 2) receive server HELLO
        val serverHello = readFrame(reader) ?: return
        if (serverHello.optString("t") != "HELLO") return
        val serverKnown = serverHello.optJSONArray("known")?.toStringList() ?: emptyList()

        // 3) client requests what it needs from server
        val needFromServer = serverKnown.filterNot { it in store.getKnownIdsSetSnapshot() }
        val want1 = JSONObject()
            .put("t", "WANT")
            .put("ids", JSONArray(needFromServer))
        writeFrame(writer, want1)

        // 4) receive server's SEND batches until SEND_END
        receiveAlertsUntilEnd(reader)

        // 5) receive WANT from server -> SEND what server asked
        val want2 = readFrame(reader) ?: return
        if (want2.optString("t") != "WANT") return
        val idsServerNeeds = want2.optJSONArray("ids")?.toStringList() ?: emptyList()
        val toServer = store.getByIds(idsServerNeeds)
        sendAlertsBatched(writer, toServer)
    }

    // ---- HELLO ----
    private fun sendHello(writer: BufferedWriter) {
        val known = store.getKnownIds()
        val capped = if (known.size > MAX_IDS_IN_HELLO) known.take(MAX_IDS_IN_HELLO) else known

        val hello = JSONObject()
            .put("t", "HELLO")
            .put("device", deviceId)
            .put("known", JSONArray(capped))

        writeFrame(writer, hello)
    }

    // ---- SEND (batched) ----
    private fun sendAlertsBatched(writer: BufferedWriter, alerts: List<AlertMessage>) {
        if (alerts.isEmpty()) {
            // всё равно отправим маркер конца, чтобы другая сторона не ждала
            writeFrame(writer, JSONObject().put("t", "SEND_END"))
            return
        }

        alerts.chunked(SEND_BATCH_SIZE).forEach { chunk ->
            val arr = JSONArray()
            chunk.forEach { a ->
                val json = JSONObject()
                    .put("messageId", a.messageId)
                    .put("timestampUtc", a.timestampUtc)
                    .put("type", a.type)
                    .put("text", a.text)
                    .put("address", a.address)
                    .put("senderDeviceId", a.senderDeviceId)
                    .put("status", a.status)

                if (ENABLE_PACKET_LOGS) Log.d("P2P_JSON", json.toString(2))
                arr.put(json)
            }

            val msg = JSONObject()
                .put("t", "SEND")
                .put("alerts", arr)

            if (ENABLE_PACKET_LOGS) Log.d("P2P_PACKET", msg.toString(2))

            writeFrame(writer, msg)
        }

        // marker: end of SEND stream
        writeFrame(writer, JSONObject().put("t", "SEND_END"))
    }

    private fun receiveAlertsUntilEnd(reader: BufferedReader) {
        while (true) {
            val msg = readFrame(reader) ?: return
            when (msg.optString("t")) {
                "SEND" -> {
                    val arr = msg.optJSONArray("alerts") ?: JSONArray()
                    val alerts = arr.toAlerts()
                    alerts.forEach { store.upsert(it) }
                }
                "SEND_END" -> return
                else -> {
                    // неизвестный тип — выходим, чтобы не зависать в протоколе
                    return
                }
            }
        }
    }

    // ---- Framing: LEN + JSON ----
    private fun writeFrame(writer: BufferedWriter, json: JSONObject) {
        val payload = json.toString()
        writer.write(payload.length.toString())
        writer.newLine()
        writer.write(payload)
        writer.newLine()
        writer.flush()
    }

    private fun readFrame(reader: BufferedReader): JSONObject? {
        val lenLine = reader.readLine() ?: return null
        val len = lenLine.toIntOrNull() ?: return null
        if (len <= 0 || len > MAX_FRAME_CHARS) {
            Log.w(TAG, "Bad frame length: $len")
            return null
        }

        val buf = CharArray(len)
        var readTotal = 0
        while (readTotal < len) {
            val r = reader.read(buf, readTotal, len - readTotal)
            if (r == -1) return null
            readTotal += r
        }

        // consume trailing newline after payload
        reader.readLine()

        return try {
            JSONObject(String(buf))
        } catch (e: Exception) {
            Log.w(TAG, "Bad JSON frame", e)
            null
        }
    }

    // ---- JSON helpers ----
    private fun JSONArray.toStringList(): List<String> =
        (0 until length()).map { getString(it) }

    private fun JSONArray.toAlerts(): List<AlertMessage> =
        (0 until length()).map { idx ->
            val o = getJSONObject(idx)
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

    // ---- Store helpers (no changes required in AlertStore, but speeds up membership checks) ----

    private fun AlertStore.getKnownIdsSetSnapshot(): Set<String> = try {
        getKnownIds().toHashSet()
    } catch (_: Exception) {
        emptySet()
    }
}