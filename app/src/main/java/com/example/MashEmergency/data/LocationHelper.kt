package com.example.MashEmergency.data

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.os.Looper
import androidx.core.content.ContextCompat
import com.google.android.gms.location.*
import com.google.android.gms.location.Priority
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

object LocationHelper {

    /**
     * Самый живучий способ получить координаты (lon, lat):
     * 1) lastLocation (часто уже есть, если система отдаёт network points)
     * 2) requestLocationUpdates и ждём 1 точку до 10 секунд
     */
    @SuppressLint("MissingPermission")
    suspend fun getCurrentHighAccuracyLocation(context: Context): Pair<Double, Double>? {
        val fineGranted = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val coarseGranted = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (!fineGranted && !coarseGranted) return null

        val client = LocationServices.getFusedLocationProviderClient(context)

        // 1) lastLocation — часто спасает именно такие устройства
        val last = suspendCancellableCoroutine<Pair<Double, Double>?> { cont ->
            client.lastLocation
                .addOnSuccessListener { loc ->
                    if (!cont.isActive) return@addOnSuccessListener
                    cont.resume(if (loc == null) null else (loc.longitude to loc.latitude))
                }
                .addOnFailureListener {
                    if (cont.isActive) cont.resume(null)
                }
        }
        if (last != null) return last

        // 2) updates fallback — ждём первый фикс
        val priority = if (fineGranted) Priority.PRIORITY_HIGH_ACCURACY else Priority.PRIORITY_BALANCED_POWER_ACCURACY
        val req = LocationRequest.Builder(priority, 1000L)
            .setMinUpdateIntervalMillis(500L)
            .setMaxUpdateDelayMillis(0L)
            .build()

        return withTimeoutOrNull(10_000L) {
            suspendCancellableCoroutine<Pair<Double, Double>?> { cont ->
                val cb = object : LocationCallback() {
                    override fun onLocationResult(result: LocationResult) {
                        val loc = result.lastLocation
                        client.removeLocationUpdates(this)
                        if (!cont.isActive) return
                        cont.resume(if (loc == null) null else (loc.longitude to loc.latitude))
                    }
                }

                client.requestLocationUpdates(req, cb, Looper.getMainLooper())
                cont.invokeOnCancellation { client.removeLocationUpdates(cb) }
            }
        }
    }
}