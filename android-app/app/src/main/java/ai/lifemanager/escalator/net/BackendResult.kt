package ai.lifemanager.escalator.net

sealed interface BackendResult<out T> {
    data class Success<T>(val value: T, val warning: Failure? = null) : BackendResult<T>

    data class Failure(
        val kind: Kind,
        val message: String,
        val httpStatus: Int? = null
    ) : BackendResult<Nothing>

    enum class Kind { NETWORK, TIMEOUT, HTTP, INVALID_RESPONSE, CONFIGURATION, LOCAL_ALARM }
}
