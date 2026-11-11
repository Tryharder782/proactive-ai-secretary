package ai.lifemanager.escalator.timers

import ai.lifemanager.escalator.config.AppConfig
import ai.lifemanager.escalator.net.BackendOrchestratorRestClient

/** Injectable job transport; device tests never send stop mutations to the configured cloud. */
object TimerSyncClientProvider {
    @Volatile var create: () -> BackendOrchestratorRestClient = {
        BackendOrchestratorRestClient(AppConfig.backendBaseUrl, AppConfig.deviceApiToken)
    }
}
