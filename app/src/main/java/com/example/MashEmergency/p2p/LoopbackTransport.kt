package com.example.MashEmergency.p2p

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.ServerSocket
import java.net.Socket

class LoopbackTransport(
    private val port: Int = 18988
) : SyncTransport {

    override suspend fun sync(session: P2pSession) = coroutineScope {
        // 1) Поднимаем локальный сервер на 127.0.0.1
        val serverJob = async(Dispatchers.IO) {
            ServerSocket(port).use { server ->
                val socket = server.accept()
                socket.use {
                    val reader = it.bufferedReader()
                    val writer = it.bufferedWriter()
                    session.runAsServer(reader, writer)
                }
            }
        }

        // 2) Подключаем локального клиента к этому же серверу
        val clientJob = async(Dispatchers.IO) {
            Socket("127.0.0.1", port).use { sock ->
                val reader = sock.bufferedReader()
                val writer = sock.bufferedWriter()
                session.runAsClient(reader, writer)
            }
        }

        // Дожидаемся окончания
        serverJob.await()
        clientJob.await()
    }
}

private fun Socket.bufferedReader(): BufferedReader =
    BufferedReader(InputStreamReader(getInputStream()))

private fun Socket.bufferedWriter(): BufferedWriter =
    BufferedWriter(OutputStreamWriter(getOutputStream()))