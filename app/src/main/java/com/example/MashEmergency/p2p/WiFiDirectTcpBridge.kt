package com.example.MashEmergency.p2p

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException

object WiFiDirectTcpBridge {
    const val PORT = 8988

    suspend fun syncAsGo(
        serverSession: P2pSession,
        serverAcceptWindowMs: Long = 15_000L,
        acceptIdleTimeoutMs: Int = 3_000
    ): Int = withContext(Dispatchers.IO) {
        coroutineScope {
            ServerSocket().use { ss ->
                ss.reuseAddress = true
                ss.bind(InetSocketAddress(PORT))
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
                        if (jobs.isNotEmpty()) {
                            P2pLog.d("SYNC", "GO accept idle timeout after clients, closing accept loop")
                            break
                        }
                        P2pLog.d("SYNC", "GO accept idle timeout, still waiting for first client")
                    }
                }

                var completedClients = 0

                jobs.forEach { job ->
                    runCatching { job.await() }
                        .onSuccess { completedClients++ }
                        .onFailure { P2pLog.e("SYNC", "GO client handler failed", it) }
                }

                P2pLog.d("SYNC", "GO server window closed, accepted=${jobs.size}, completed=$completedClients")
                completedClients
            }
        }
    }

    suspend fun syncAsClient(
        goAddress: InetAddress,
        clientSession: P2pSession
    ) = withContext(Dispatchers.IO) {
        var lastError: Exception? = null
        var socket: Socket? = null

        for (attempt in 1..6) {
            try {
                P2pLog.d(
                    "SYNC",
                    "CLIENT tcp connect attempt=$attempt host=${goAddress.hostAddress}:$PORT"
                )

                val s = Socket()
                s.soTimeout = 5_000
                s.connect(InetSocketAddress(goAddress.hostAddress, PORT), 2_000)

                socket = s
                break
            } catch (e: Exception) {
                lastError = e
                P2pLog.d(
                    "SYNC",
                    "CLIENT tcp connect failed attempt=$attempt: ${e.javaClass.simpleName}: ${e.message}"
                )
                delay(700)
            }
        }

        val s = socket ?: throw (lastError ?: IllegalStateException("TCP connect failed"))

        s.use {
            val reader = it.getInputStream().bufferedReader()
            val writer = it.getOutputStream().bufferedWriter()

            clientSession.runAsClient(reader, writer)
            writer.flush()
        }
    }
}
