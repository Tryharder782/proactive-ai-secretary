package ai.lifemanager.escalator.net

import ai.lifemanager.escalator.BuildConfig
import ai.lifemanager.escalator.config.AppConfig
import ai.lifemanager.escalator.net.dto.ClientDiagnosticEventPayload
import android.content.Context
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
    private const val PREFS_NAME = "client_diagnostics_pending"
    private const val KEY_PENDING_EVENTS = "pending_events"
    private const val MAX_PENDING_EVENTS = 10
    private const val CRASH_SEND_JOIN_MS = 1500L

    @Volatile internal var enabled = true
    @Volatile private var appContext: Context? = null
    private val queueLock = Any()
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

    fun init(context: Context) {
        appContext = context.applicationContext ?: context
        flushPendingReports()
    }

    fun installCrashHandler() {
        if (!crashHandlerInstalled.compareAndSet(false, true)) return
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            try {
                val payload = buildPayload(
                    source = "uncaught_exception",
                    level = "error",
                    code = throwable.javaClass.simpleName.ifBlank { "Throwable" },
                    message = (throwable.message ?: throwable.javaClass.name).take(1000),
                    details = throwable.stackTraceToString().take(3500)
                )
                persistPendingEvent(payload, synchronousCommit = true)

                val baseUrl = AppConfig.backendBaseUrl
                val token = AppConfig.deviceApiToken
                if (enabled && token.isNotBlank() && !isLocalLoopback(baseUrl)) {
                    val sent = AtomicBoolean(false)
                    val sender = Thread({
                        runCatching {
                            if (sendSync(baseUrl, token, payload, defaultHttpClient)) {
                                sent.set(true)
                            }
                        }
                    }, "crash-diag-upload").apply { isDaemon = true }
                    sender.start()
                    runCatching { sender.join(CRASH_SEND_JOIN_MS) }
                    if (sent.get()) {
                        removePendingEvent(payload, synchronousCommit = true)
                    }
                }
            } catch (_: Throwable) {
                // Never mask the original crash.
            } finally {
                previous?.uncaughtException(thread, throwable)
            }
        }
    }

    fun flushPendingReports() {
        val ctx = appContext ?: return
        val baseUrl = AppConfig.backendBaseUrl
        val token = AppConfig.deviceApiToken
        if (!enabled || token.isBlank() || isLocalLoopback(baseUrl)) return
        runCatching {
            executor.execute {
                val snapshot = synchronized(queueLock) { readPendingQueueLocked(ctx) }
                if (snapshot.isEmpty()) return@execute
                val remaining = ArrayList<ClientDiagnosticEventPayload>()
                for (item in snapshot) {
                    val ok = runCatching { sendSync(baseUrl, token, item, defaultHttpClient) }.getOrDefault(false)
                    if (!ok) {
                        remaining.add(item)
                    }
                }
                if (remaining.size != snapshot.size) {
                    synchronized(queueLock) {
                        val current = readPendingQueueLocked(ctx)
                        val sentSet = snapshot.filterNot { it in remaining }
                        val updated = current.toMutableList()
                        for (sentItem in sentSet) {
                            val idx = updated.indexOf(sentItem)
                            if (idx >= 0) updated.removeAt(idx)
                        }
                        writePendingQueueLocked(ctx, updated, synchronousCommit = false)
                    }
                }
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
                val ok = runCatching { sendSync(baseUrl, token, payload, defaultHttpClient) }.getOrDefault(false)
                if (!ok && payload.level == "error") {
                    persistPendingEvent(payload, synchronousCommit = false)
                }
            }
        } catch (_: Throwable) {
            if (payload.level == "error") {
                persistPendingEvent(payload, synchronousCommit = false)
            }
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

    internal fun encodePendingQueue(items: List<ClientDiagnosticEventPayload>): String =
        BackendJson.format.encodeToString(items.takeLast(MAX_PENDING_EVENTS))

    internal fun decodePendingQueue(raw: String?): List<ClientDiagnosticEventPayload> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            BackendJson.format.decodeFromString<List<ClientDiagnosticEventPayload>>(raw)
        }.getOrDefault(emptyList()).takeLast(MAX_PENDING_EVENTS)
    }

    internal fun enqueuePendingItem(
        items: List<ClientDiagnosticEventPayload>,
        item: ClientDiagnosticEventPayload
    ): List<ClientDiagnosticEventPayload> = (items + item).takeLast(MAX_PENDING_EVENTS)

    private fun persistPendingEvent(payload: ClientDiagnosticEventPayload, synchronousCommit: Boolean) {
        val ctx = appContext ?: return
        runCatching {
            synchronized(queueLock) {
                val next = enqueuePendingItem(readPendingQueueLocked(ctx), payload)
                writePendingQueueLocked(ctx, next, synchronousCommit = synchronousCommit)
            }
        }
    }

    private fun removePendingEvent(payload: ClientDiagnosticEventPayload, synchronousCommit: Boolean) {
        val ctx = appContext ?: return
        runCatching {
            synchronized(queueLock) {
                val updated = readPendingQueueLocked(ctx).toMutableList()
                val idx = updated.lastIndexOf(payload)
                if (idx >= 0) {
                    updated.removeAt(idx)
                    writePendingQueueLocked(ctx, updated, synchronousCommit = synchronousCommit)
                }
            }
        }
    }

    private fun readPendingQueueLocked(ctx: Context): List<ClientDiagnosticEventPayload> {
        val prefs = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return decodePendingQueue(prefs.getString(KEY_PENDING_EVENTS, null))
    }

    private fun writePendingQueueLocked(
        ctx: Context,
        items: List<ClientDiagnosticEventPayload>,
        synchronousCommit: Boolean
    ) {
        val prefs = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val editor = prefs.edit()
        if (items.isEmpty()) {
            editor.remove(KEY_PENDING_EVENTS)
        } else {
            editor.putString(KEY_PENDING_EVENTS, encodePendingQueue(items))
        }
        if (synchronousCommit) {
            editor.commit()
        } else {
            editor.apply()
        }
    }

    private fun isLocalLoopback(baseUrl: String): Boolean {
        val host = runCatching { URI(baseUrl.trim()).host?.lowercase() }.getOrNull() ?: return true
        return host in setOf("127.0.0.1", "localhost", "10.0.2.2", "::1")
    }
}
