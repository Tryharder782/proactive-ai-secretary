package ai.lifemanager.escalator.escalation

import kotlinx.serialization.Serializable

@Serializable
data class AlarmLedger(val alarms: Map<String, StoredAlarm> = emptyMap())
