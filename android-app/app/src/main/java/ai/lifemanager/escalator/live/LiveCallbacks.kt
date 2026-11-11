package ai.lifemanager.escalator.live

data class LiveCallbacks(
    val onEvent: suspend (LiveEvent) -> Unit = {},
    val onState: suspend (LiveConnectionState) -> Unit = {},
    val onTiming: (LiveTimingEvent) -> Unit = {}
)
