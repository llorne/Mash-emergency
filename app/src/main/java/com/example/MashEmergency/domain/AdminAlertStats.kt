package com.example.MashEmergency.domain

data class AdminAlertStats(
    val alert: AlertMessage,
    val responses: List<AlertResponse>
) {
    val receivedDeviceCount: Int = responses.map { it.deviceId }.distinct().size
    val needHelpCount: Int = count(AlertResponseType.NEED_HELP)
    val safeCount: Int = count(AlertResponseType.SAFE)
    val seeDangerCount: Int = count(AlertResponseType.SEE_DANGER)
    val canHelpCount: Int = count(AlertResponseType.CAN_HELP)
    val evacuatingCount: Int = count(AlertResponseType.EVACUATING)
    val customMessages: List<AlertResponse> = responses.filter {
        it.responseType == AlertResponseType.CUSTOM_MESSAGE && it.message.isNotBlank()
    }

    private fun count(type: AlertResponseType): Int {
        return responses.count { it.responseType == type }
    }
}

fun buildAdminAlertStats(
    alerts: List<AlertMessage>,
    responses: List<AlertResponse>
): List<AdminAlertStats> {
    val responsesByAlert = responses.groupBy { it.alertId }

    return alerts
        .sortedByDescending { it.timestampUtc }
        .map { alert ->
            AdminAlertStats(
                alert = alert,
                responses = responsesByAlert[alert.messageId].orEmpty()
                    .sortedByDescending { it.updatedAtUtc }
            )
        }
}
