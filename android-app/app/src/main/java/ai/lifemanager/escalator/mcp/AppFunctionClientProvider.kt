package ai.lifemanager.escalator.mcp

import ai.lifemanager.escalator.config.AppConfig
import ai.lifemanager.escalator.net.BackendOrchestratorRestClient

object AppFunctionClientProvider {
    private val defaultClient by lazy {
        BackendOrchestratorRestClient.adaptive(AppConfig.deviceApiToken)
    }
    internal var createClient: () -> BackendOrchestratorRestClient = {
        defaultClient
    }
}
