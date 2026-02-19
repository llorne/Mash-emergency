package com.example.MashEmergency.data

import android.annotation.SuppressLint
import android.content.Context
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

object LocationHelper {

    /**
     * Получаем "текущую" локацию с высокой точностью.
     * Может вернуть null, если геолокация выключена/не доступна.
     */
    @SuppressLint("MissingPermission")
    suspend fun getCurrentHighAccuracyLocation(context: Context): Pair<Double, Double>? =
        suspendCancellableCoroutine { cont ->
            val client = LocationServices.getFusedLocationProviderClient(context)
            client.getCurrentLocation(Priority.PRIORITY_HIGH_ACCURACY, null)
                .addOnSuccessListener { loc ->
                    if (!cont.isActive) return@addOnSuccessListener
                    if (loc == null) cont.resume(null)
                    else cont.resume(loc.longitude to loc.latitude)
                }
                .addOnFailureListener {
                    if (cont.isActive) cont.resume(null)
                }
        }
}
