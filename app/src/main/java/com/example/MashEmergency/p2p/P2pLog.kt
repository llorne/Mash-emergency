package com.example.MashEmergency.p2p

import android.util.Log

object P2pLog {
    fun d(tag: String, msg: String) {
        Log.d("MESH_$tag", "${System.currentTimeMillis()} | $msg")
    }

    fun e(tag: String, msg: String, tr: Throwable? = null) {
        Log.e("MESH_$tag", "${System.currentTimeMillis()} | $msg", tr)
    }
}