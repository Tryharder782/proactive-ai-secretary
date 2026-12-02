package ai.lifemanager.escalator.study

import ai.lifemanager.escalator.config.AppConfig
import ai.lifemanager.escalator.net.BackendOrchestratorRestClient

object StudyClientProvider {
    internal var createClient: () -> BackendOrchestratorRestClient = {
        BackendOrchestratorRestClient.adaptive(AppConfig.deviceApiToken)
    }
}
