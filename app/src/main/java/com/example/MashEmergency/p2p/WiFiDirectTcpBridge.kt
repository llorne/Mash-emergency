package com.example.MashEmergency.p2p

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket

object WiFiDirectTcpBridge {
    const val PORT = 8988

    suspend fun syncAsGo(serverSession: P2pSession) = withContext(Dispatchers.IO) {
        ServerSocket(PORT).use { ss ->
            ss.soTimeout = 20_000
            val socket = ss.accept()
            socket.use { s ->
                s.soTimeout = 20_000
                val reader = s.getInputStream().bufferedReader()
                val writer = s.getOutputStream().bufferedWriter()
                serverSession.runAsServer(reader, writer)
                writer.flush()
            }
        }
    }

    suspend fun syncAsClient(goAddress: InetAddress, clientSession: P2pSession) = withContext(Dispatchers.IO) {
        Socket(goAddress, PORT).use { s ->
            s.soTimeout = 20_000
            val reader = s.getInputStream().bufferedReader()
            val writer = s.getOutputStream().bufferedWriter()
            clientSession.runAsClient(reader, writer)
            writer.flush()
        }
    }
}