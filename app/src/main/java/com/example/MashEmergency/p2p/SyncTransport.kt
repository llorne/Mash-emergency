package com.example.MashEmergency.p2p

interface SyncTransport {
    suspend fun sync(session: P2pSession)
}