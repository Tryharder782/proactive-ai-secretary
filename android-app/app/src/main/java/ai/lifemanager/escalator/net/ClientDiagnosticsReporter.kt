package ai.lifemanager.escalator.net

import ai.lifemanager.escalator.BuildConfig
import ai.lifemanager.escalator.config.AppConfig
import ai.lifemanager.escalator.net.dto.ClientDiagnosticEventPayload
import android.os.Build
import kotlinx.serialization.encodeToString
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.net.URI
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

object ClientDiagnosticsReporter {
    @Volatile internal var enabled = true
    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()
    private val crashHandlerInstalled = AtomicBoolean(false)
    private val executor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "client-diagnostics-reporter").apply { isDaemon = true }
    }
    private val defaultHttpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(5, TimeUnit.SECONDS)
            .writeTimeout(5, TimeUnit.SECONDS)
            .followRedirects(false)
            .followSslRedirects(false)
            .build()
    }

    fun installCrashHandler() {
        if (!crashHandlerInstalled.compareAndSet(false, true)) return
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            try {
                report(
                    source = "uncaught_exception",
                    code = throwable.javaClass.simpleName.ifBlank { "Throwable" },
                    message = (throwable.message ?: throwable.javaClass.name).take(1000),
                    details = throwable.stackTraceToString().take(3500)
                )
            } catch (_: Throwable) {
                // Never mask the original crash.
            } finally {
                previous?.uncaughtException(thread, throwable)
            }
        }
    }

    fun report(
        source: String,
        code: String,
        message: String,
        details: String? = null,
        level: String = "error"
    ) {
        val baseUrl = AppConfig.backendBaseUrl
        val token = AppConfig.deviceApiToken
        if (!enabled || token.isBlank() || isLocalLoopback(baseUrl)) return
        val payload = buildPayload(source, level, code, message, details)
        try {
            executor.execute {
                runCatching { sendSync(baseUrl, token, payload, defaultHttpClient) }
            }
        } catch (_: Throwable) {
            // Best-effort fire-and-forget telemetry.
        }
    }

    internal fun buildPayload(
        source: String,
        level: String,
        code: String,
        message: String,
        details: String? = null
    ): ClientDiagnosticEventPayload {
        val device = runCatching {
            val mfr = Build.MANUFACTURER ?: "Android"
            val mdl = Build.MODEL ?: "Device"
            "$mfr $mdl (SDK ${Build.VERSION.SDK_INT})"
        }.getOrDefault("Android").take(256)
        return ClientDiagnosticEventPayload(
            source = source.trim().ifEmpty { "android" }.take(64),
            level = level.lowercase().takeIf { it in setOf("info", "warning", "error") } ?: "error",
            code = code.trim().ifEmpty { "unknown" }.take(64),
            message = message.trim().ifEmpty { "Ошибка клиента" }.take(1000),
            details = details?.trim()?.takeIf { it.isNotEmpty() }?.take(4000),
            deviceInfo = ("APK ${BuildConfig.SOURCE_REVISION}" +
                (if (BuildConfig.SOURCE_DIRTY) "+dirty" else "") +
                " / ${BuildConfig.BUILD_TYPE} / $device").take(256)
        )
    }

    internal fun sendSync(
        baseUrl: String,
        deviceToken: String,
        payload: ClientDiagnosticEventPayload,
        client: OkHttpClient = defaultHttpClient
    ): Boolean {
        val body = BackendJson.format.encodeToString(payload).toRequestBody(jsonMediaType)
        val request = Request.Builder()
            .url("${baseUrl.trimEnd('/')}/api/v1/diagnostics/client-events")
            .header("Authorization", "Bearer $deviceToken")
            .post(body)
            .build()
        client.newCall(request).execute().use { response ->
            return response.isSuccessful
        }
    }

    private fun isLocalLoopback(baseUrl: String): Boolean {
        val host = runCatching { URI(baseUrl.trim()).host?.lowercase() }.getOrNull() ?: return true
        return host in setOf("127.0.0.1", "localhost", "10.0.2.2", "::1")
    }
}
