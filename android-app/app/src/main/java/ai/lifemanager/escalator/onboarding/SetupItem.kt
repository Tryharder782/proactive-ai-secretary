package ai.lifemanager.escalator.onboarding

data class SetupItem(val capability: SetupCapability, val status: Status) {
    enum class Status { GRANTED, NEEDS_ACTION, UNAVAILABLE }
}
