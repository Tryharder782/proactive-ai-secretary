package ai.lifemanager.escalator.escalation

import kotlinx.serialization.Serializable
import ai.lifemanager.escalator.timers.StoppedTimer

@Serializable
data class AlarmLedger(val alarms: Map<String, StoredAlarm> = emptyMap(), val stoppedTimers: Map<String, StoppedTimer> = emptyMap())
