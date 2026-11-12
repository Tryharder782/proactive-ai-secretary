package ai.lifemanager.escalator

import ai.lifemanager.escalator.net.BackendOrchestratorRestClient
import ai.lifemanager.escalator.net.ClientDiagnosticsReporter
import ai.lifemanager.escalator.timers.TimerSyncClientProvider
import android.os.Bundle
import androidx.test.runner.AndroidJUnitRunner
import okhttp3.*
import okhttp3.ResponseBody.Companion.toResponseBody

/** A pending test stop may start a real platform job; keep its transport inside the fixture. */
class IsolatedAndroidTestRunner : AndroidJUnitRunner() {
    override fun onCreate(arguments: Bundle?) {
        ClientDiagnosticsReporter.enabled = false
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(503)
                .message("Isolated test transport").body("{}".toResponseBody()).build()
        }.build()
        TimerSyncClientProvider.create = { BackendOrchestratorRestClient("http://localhost", "test-only", http) }
        super.onCreate(arguments)
    }
}
