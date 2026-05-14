package com.example.MashEmergency.domain

import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

object AlertTargeting {
    private const val EARTH_RADIUS_METERS = 6_371_000.0
    private const val DEFAULT_ALERT_RADIUS_METERS = 120.0

    fun matches(alert: AlertMessage, userLocation: UserLocation): Boolean {
        return matchResult(alert, userLocation).matches
    }

    fun matchResult(alert: AlertMessage, userLocation: UserLocation): TargetMatchResult {
        if (alert.targetExactBuilding) {
            return if (matchesExactBuilding(alert, userLocation)) {
                TargetMatchResult(true, "exact-building")
            } else {
                TargetMatchResult(false, "exact-building-miss")
            }
        }

        val targetDetails = alert.targetAddressDetails
        if (targetDetails != null && targetDetails.hasExactTarget()) {
            val baseMatch = matchBaseLocation(alert, userLocation)
            if (!baseMatch.matches) return baseMatch

            return if (targetDetails.matchesUserDetails(userLocation.addressDetails)) {
                TargetMatchResult(true, "exact-address")
            } else {
                TargetMatchResult(false, "exact-address-details-miss")
            }
        }

        if (userLocation.address.isBlank() && userLocation.buildingId.isNullOrBlank()) {
            return TargetMatchResult(true, "no-user-location")
        }

        return matchBaseLocation(alert, userLocation)
    }

    private fun matchesBaseLocation(alert: AlertMessage, userLocation: UserLocation): Boolean {
        return matchBaseLocation(alert, userLocation).matches
    }

    private fun matchesExactBuilding(alert: AlertMessage, userLocation: UserLocation): Boolean {
        val alertBuildingId = alert.buildingId?.normalizeLocationKey()
        val userBuildingId = userLocation.buildingId?.normalizeLocationKey()
        if (!alertBuildingId.isNullOrBlank() && alertBuildingId == userBuildingId) {
            return true
        }

        val alertAddress = alert.address.normalizeLocationKey()
        val userAddress = userLocation.address.normalizeLocationKey()
        return alertAddress.isNotBlank() && alertAddress == userAddress
    }

    private fun matchBaseLocation(alert: AlertMessage, userLocation: UserLocation): TargetMatchResult {
        val alertBuildingId = alert.buildingId?.normalizeLocationKey()
        val userBuildingId = userLocation.buildingId?.normalizeLocationKey()
        if (!alertBuildingId.isNullOrBlank() && alertBuildingId == userBuildingId) {
            return TargetMatchResult(true, "building-id")
        }

        if (alert.lat != null && alert.lon != null && userLocation.lat != null && userLocation.lon != null) {
            val distance = distanceMeters(
                lat1 = alert.lat,
                lon1 = alert.lon,
                lat2 = userLocation.lat,
                lon2 = userLocation.lon
            )
            val radius = maxOf(
                alert.targetRadiusMeters ?: DEFAULT_ALERT_RADIUS_METERS,
                userLocation.zoneRadiusMeters
            )
            return TargetMatchResult(
                matches = distance <= radius,
                reason = if (distance <= radius) "radius" else "radius-miss",
                distanceMeters = distance,
                radiusMeters = radius
            )
        }

        val alertAddress = alert.address.normalizeLocationKey()
        val userAddress = userLocation.address.normalizeLocationKey()
        val addressMatches = userAddress.isNotBlank() &&
                (alertAddress.contains(userAddress) || userAddress.contains(alertAddress))
        return TargetMatchResult(
            matches = addressMatches,
            reason = if (addressMatches) "address-fallback" else "miss-no-coordinates"
        )
    }

    fun distanceMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val dLat = Math.toRadians(lat2 - lat1)
        val dLon = Math.toRadians(lon2 - lon1)
        val rLat1 = Math.toRadians(lat1)
        val rLat2 = Math.toRadians(lat2)

        val a = sin(dLat / 2).pow(2.0) +
                cos(rLat1) * cos(rLat2) * sin(dLon / 2).pow(2.0)
        val c = 2 * atan2(sqrt(a), sqrt(1 - a))
        return EARTH_RADIUS_METERS * c
    }

    private fun String.normalizeLocationKey(): String {
        return lowercase()
            .replace("ё", "е")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    private fun AddressDetails.hasExactTarget(): Boolean {
        return entrance.isNotBlank() || floor.isNotBlank() || apartment.isNotBlank()
    }

    private fun AddressDetails.matchesUserDetails(userDetails: AddressDetails): Boolean {
        return detailMatches(entrance, userDetails.entrance) &&
                detailMatches(floor, userDetails.floor) &&
                detailMatches(apartment, userDetails.apartment)
    }

    private fun detailMatches(target: String, user: String): Boolean {
        return target.isBlank() || target.normalizeLocationKey() == user.normalizeLocationKey()
    }
}

data class TargetMatchResult(
    val matches: Boolean,
    val reason: String,
    val distanceMeters: Double? = null,
    val radiusMeters: Double? = null
)
