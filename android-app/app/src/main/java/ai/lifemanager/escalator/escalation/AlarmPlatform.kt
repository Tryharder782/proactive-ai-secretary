package ai.lifemanager.escalator.escalation

interface AlarmPlatform {
    fun arm(alarm: StoredAlarm, stage: StoredAlarm.Stage, atEpochMs: Long)
    fun cancel(alarm: StoredAlarm)
    fun present(alarm: StoredAlarm, stage: StoredAlarm.Stage)
    fun dismiss(alarm: StoredAlarm)
}
