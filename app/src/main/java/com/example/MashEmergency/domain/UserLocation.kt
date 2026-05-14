package com.example.MashEmergency.domain

data class UserLocation(
    val address: String = "",
    val buildingId: String? = null,
    val lat: Double? = null,
    val lon: Double? = null,
    val addressDetails: AddressDetails = AddressDetails(),
    val zoneRadiusMeters: Double = DEFAULT_USER_ZONE_RADIUS_METERS
) {
    val hasCoordinates: Boolean = lat != null && lon != null

    companion object {
        const val DEFAULT_USER_ZONE_RADIUS_METERS = 120.0
    }
}
