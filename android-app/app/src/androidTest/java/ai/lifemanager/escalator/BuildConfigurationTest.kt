package ai.lifemanager.escalator

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.security.NetworkSecurityPolicy
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import ai.lifemanager.escalator.config.AppConfig
import java.net.URI
import java.util.concurrent.TimeUnit
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class BuildConfigurationTest {
    @Test
    fun cleartextIsLimitedToConfiguredDebugHosts() {
        val policy = NetworkSecurityPolicy.getInstance()
        val endpoints = listOf(URI(AppConfig.backendBaseUrl), URI(AppConfig.backendWsUrl))
        val allowedHosts = endpoints.filter { it.scheme in setOf("http", "ws") }
            .map { it.host.removeSurrounding("[", "]").lowercase() }.toSet()
        assertFalse(policy.isCleartextTrafficPermitted)
        assertFalse(policy.isCleartextTrafficPermitted("unconfigured.invalid"))
        endpoints.forEach {
            val host = it.host.removeSurrounding("[", "]").lowercase()
            assertEquals(allowedHosts.contains(host), policy.isCleartextTrafficPermitted(host))
        }
    }

    @Test
    fun configuredBackendHealthIsReachableFromEmulator() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("backendSmoke") == "true")
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        if (Build.VERSION.SDK_INT >= 37 &&
            context.checkSelfPermission(Manifest.permission.ACCESS_LOCAL_NETWORK) != PackageManager.PERMISSION_GRANTED) {
            instrumentation.uiAutomation.grantRuntimePermission(context.packageName, Manifest.permission.ACCESS_LOCAL_NETWORK)
        }
        val request = Request.Builder().url("${AppConfig.backendBaseUrl}/healthz").build()
        // Readiness performs a bounded database ping, with no credentials or model calls.
        OkHttpClient.Builder().callTimeout(5, TimeUnit.SECONDS).build().newCall(request).execute().use { response ->
            assertTrue(response.isSuccessful)
            assertEquals("ok", JSONObject(response.body!!.string()).getString("status"))
        }
    }
}
