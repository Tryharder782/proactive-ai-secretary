package ai.lifemanager.escalator.net

import kotlinx.serialization.json.Json

object BackendJson {
    val format = Json { ignoreUnknownKeys = true }
}
