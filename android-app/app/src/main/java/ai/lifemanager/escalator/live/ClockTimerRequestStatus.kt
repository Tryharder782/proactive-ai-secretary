package ai.lifemanager.escalator.live

enum class ClockTimerRequestStatus(val wireValue: String) {
    NOT_REQUESTED("not_requested"),
    REQUEST_SENT("request_sent"),
    FAILED("failed")
}
