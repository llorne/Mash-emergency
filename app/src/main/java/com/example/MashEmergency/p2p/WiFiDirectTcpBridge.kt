package com.example.MashEmergency.p2p

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException

object WiFiDirectTcpBridge {
    const val PORT = 8988

    suspend fun syncAsGo(serverSession: P2pSession) = withContext(Dispatchers.IO) {
        ServerSocket(PORT).use { ss ->
            ss.soTimeout = 5_000

            try {
                val socket = ss.accept()
                socket.use { s ->
                    s.soTimeout = 5_000

                    val reader = s.getInputStream().bufferedReader()
                    val writer = s.getOutputStream().bufferedWriter()

                    serverSession.runAsServer(reader, writer)
                    writer.flush()
                }
            } catch (e: SocketTimeoutException) {
                P2pLog.d("SYNC", "GO sync timeout: no client connected")
                throw e
            }
        }
    }

    suspend fun syncAsClient(goAddress: InetAddress, clientSession: P2pSession) =
        withContext(Dispatchers.IO) {
            var lastError: Exception? = null
            var socket: Socket? = null

            repeat(4) { attempt ->
                try {
                    P2pLog.d(
                        "SYNC",
                        "CLIENT tcp connect attempt=${attempt + 1} host=${goAddress.hostAddress}:$PORT"
                    )

                    socket = Socket(goAddress, PORT)
                    return@repeat
                } catch (e: Exception) {
                    lastError = e
                    P2pLog.d(
                        "SYNC",
                        "CLIENT tcp connect failed attempt=${attempt + 1}: ${e.javaClass.simpleName}: ${e.message}"
                    )
                    delay(500)
                }
            }

            val s = socket ?: throw (lastError ?: IllegalStateException("TCP connect failed"))

            s.use {
                it.soTimeout = 5_000

                val reader = it.getInputStream().bufferedReader()
                val writer = it.getOutputStream().bufferedWriter()

                clientSession.runAsClient(reader, writer)
                writer.flush()
            }
        }
}