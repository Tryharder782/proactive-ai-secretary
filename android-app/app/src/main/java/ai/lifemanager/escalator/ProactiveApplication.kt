package ai.lifemanager.escalator

import ai.lifemanager.escalator.config.AppConfig
import ai.lifemanager.escalator.escalation.EscalationAlarmScheduler
import ai.lifemanager.escalator.net.ClientDiagnosticsReporter
import android.app.Application
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class ProactiveApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        val tokenSwitched = AppConfig.init(this)
        ClientDiagnosticsReporter.init(this)
        if (tokenSwitched) {
            CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
                runCatching { EscalationAlarmScheduler.cancelAll(applicationContext) }
            }
        }
    }
}
