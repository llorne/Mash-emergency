package com.example.MashEmergency.domain

data class AdminBuildingStats(
    val buildingId: String,
    val address: String,
    val lat: Double,
    val lon: Double,
    val alerts: List<AdminAlertStats>
) {
    val latestAlert: AlertMessage = alerts.maxBy { it.alert.timestampUtc }.alert
    val responses: List<AlertResponse> = alerts.flatMap { it.responses }
    val incidentCount: Int = alerts.size
    val receivedDeviceCount: Int = responses.map { it.deviceId }.distinct().size
    val needHelpCount: Int = count(AlertResponseType.NEED_HELP)
    val safeCount: Int = count(AlertResponseType.SAFE)
    val seeDangerCount: Int = count(AlertResponseType.SEE_DANGER)
    val canHelpCount: Int = count(AlertResponseType.CAN_HELP)
    val evacuatingCount: Int = count(AlertResponseType.EVACUATING)
    val helpResponses: List<AlertResponse> = responses
        .filter { it.responseType == AlertResponseType.NEED_HELP }
        .sortedByDescending { it.updatedAtUtc }
    val messages: List<AlertResponse> = responses
        .filter { it.message.isNotBlank() }
        .sortedByDescending { it.updatedAtUtc }

    private fun count(type: AlertResponseType): Int {
        return responses.count { it.responseType == type }
    }
}

fun buildAdminBuildingStats(stats: List<AdminAlertStats>): List<AdminBuildingStats> {
    return stats
        .filter { it.alert.lat != null && it.alert.lon != null }
        .groupBy { it.alert.buildingId ?: "${it.alert.lat}_${it.alert.lon}" }
        .map { (buildingId, items) ->
            val latest = items.maxBy { it.alert.timestampUtc }.alert
            AdminBuildingStats(
                buildingId = buildingId,
                address = latest.address,
                lat = latest.lat ?: 0.0,
                lon = latest.lon ?: 0.0,
                alerts = items.sortedByDescending { it.alert.timestampUtc }
            )
        }
        .sortedByDescending { it.latestAlert.timestampUtc }
}
