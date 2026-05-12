package com.example.MashEmergency.p2p

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException

object WiFiDirectTcpBridge {
    const val PORT = 8988

    /**
     * GO теперь принимает несколько клиентов подряд в одном окне ожидания.
     *
     * serverAcceptWindowMs — сколько максимум GO держит сервер открытым.
     * acceptIdleTimeoutMs — сколько ждать следующего клиента перед завершением окна.
     */
    suspend fun syncAsGo(
        serverSession: P2pSession,
        serverAcceptWindowMs: Long = 8_000L,
        acceptIdleTimeoutMs: Int = 2_500
    ) = withContext(Dispatchers.IO) {
        coroutineScope {
            ServerSocket(PORT).use { ss ->
                ss.reuseAddress = true
                ss.soTimeout = acceptIdleTimeoutMs

                val startedAt = System.currentTimeMillis()
                val jobs = mutableListOf<kotlinx.coroutines.Deferred<Unit>>()

                P2pLog.d(
                    "SYNC",
                    "GO server opened on port=$PORT, window=${serverAcceptWindowMs}ms, idleTimeout=${acceptIdleTimeoutMs}ms"
                )

                while (System.currentTimeMillis() - startedAt < serverAcceptWindowMs) {
                    try {
                        val socket = ss.accept()
                        P2pLog.d("SYNC", "GO accepted client ${socket.inetAddress.hostAddress}")

                        val job = async(Dispatchers.IO) {
                            socket.use { s ->
                                s.soTimeout = 5_000

                                val reader = s.getInputStream().bufferedReader()
                                val writer = s.getOutputStream().bufferedWriter()

                                serverSession.runAsServer(reader, writer)
                                writer.flush()
                            }
                        }

                        jobs += job
                    } catch (_: SocketTimeoutException) {
                        P2pLog.d("SYNC", "GO accept idle timeout, closing accept loop")
                        break
                    }
                }

                jobs.forEach { job ->
                    runCatching { job.await() }
                        .onFailure { P2pLog.e("SYNC", "GO client handler failed", it) }
                }

                P2pLog.d("SYNC", "GO server window closed")
            }
        }
    }

    suspend fun syncAsClient(
        goAddress: InetAddress,
        clientSession: P2pSession
    ) = withContext(Dispatchers.IO) {
        var lastError: Exception? = null
        var socket: Socket? = null

        for (attempt in 1..4) {
            try {
                P2pLog.d(
                    "SYNC",
                    "CLIENT tcp connect attempt=$attempt host=${goAddress.hostAddress}:$PORT"
                )
                socket = Socket(goAddress, PORT)
                break
            } catch (e: Exception) {
                lastError = e
                P2pLog.d(
                    "SYNC",
                    "CLIENT tcp connect failed attempt=$attempt: ${e.javaClass.simpleName}: ${e.message}"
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