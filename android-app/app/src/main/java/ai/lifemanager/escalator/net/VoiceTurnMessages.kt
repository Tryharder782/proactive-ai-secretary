package ai.lifemanager.escalator.net

import ai.lifemanager.escalator.net.dto.VoiceTurnResponse

fun BackendResult<VoiceTurnResponse>.userMessage(): String = when (this) {
    is BackendResult.Failure -> message
    is BackendResult.Success -> messageWithWarning(value.spokenReply)
}

fun BackendResult.Success<*>.messageWithWarning(message: String): String =
    warning?.let { "$message\n\n${it.message}" } ?: message
