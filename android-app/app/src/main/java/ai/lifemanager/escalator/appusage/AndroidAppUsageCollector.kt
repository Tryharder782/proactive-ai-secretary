package ai.lifemanager.escalator.appusage

import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Process
import android.provider.Settings
import ai.lifemanager.escalator.net.dto.AppUsageBucketInput
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

object AndroidAppUsageCollector {
    @Suppress("DEPRECATION")
    fun hasUsageStatsPermission(context: Context): Boolean {
        val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as? AppOpsManager ?: return false
        val mode = appOps.unsafeCheckOpNoThrow(
            AppOpsManager.OPSTR_GET_USAGE_STATS,
            Process.myUid(),
            context.packageName
        )
        return if (mode == AppOpsManager.MODE_DEFAULT) {
            context.checkCallingOrSelfPermission(android.Manifest.permission.PACKAGE_USAGE_STATS) ==
                PackageManager.PERMISSION_GRANTED
        } else {
            mode == AppOpsManager.MODE_ALLOWED
        }
    }

    fun openUsageAccessSettings(context: Context): Boolean {
        val packageIntent = Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS).apply {
            data = Uri.fromParts("package", context.packageName, null)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val genericIntent = Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return runCatching {
            context.startActivity(packageIntent)
            true
        }.getOrElse {
            runCatching {
                context.startActivity(genericIntent)
                true
            }.getOrDefault(false)
        }
    }

    suspend fun collectHourlyBuckets(
        context: Context,
        sinceMs: Long,
        untilMs: Long = System.currentTimeMillis()
    ): List<AppUsageBucketInput> = withContext(Dispatchers.IO) {
        if (!hasUsageStatsPermission(context) || untilMs <= sinceMs) return@withContext emptyList()
        val usageStats = context.getSystemService(Context.USAGE_STATS_SERVICE) as? UsageStatsManager
            ?: return@withContext emptyList()

        // Pull 2h prior context only when querying within bounds so active foreground intervals remain accurate,
        // while still clamping output segments strictly to [sinceMs, untilMs].
        val queryStart = (sinceMs - 2 * 3_600_000L).coerceAtLeast(0L)
        val eventsCursor = usageStats.queryEvents(queryStart, untilMs) ?: return@withContext emptyList()
        val rawEvents = ArrayList<RawAppSessionEvent>(256)
        val event = UsageEvents.Event()
        while (eventsCursor.hasNextEvent()) {
            eventsCursor.getNextEvent(event)
            val kind = when (event.eventType) {
                UsageEvents.Event.ACTIVITY_RESUMED -> AppUsageEventKind.MOVE_TO_FOREGROUND
                UsageEvents.Event.ACTIVITY_PAUSED,
                UsageEvents.Event.ACTIVITY_STOPPED -> AppUsageEventKind.MOVE_TO_BACKGROUND
                UsageEvents.Event.SCREEN_NON_INTERACTIVE,
                UsageEvents.Event.DEVICE_SHUTDOWN -> AppUsageEventKind.SCREEN_NON_INTERACTIVE
                else -> null
            } ?: continue
            rawEvents.add(
                RawAppSessionEvent(
                    packageName = event.packageName.orEmpty(),
                    timestampMs = event.timeStamp,
                    kind = kind
                )
            )
        }

        val pm = context.packageManager
        val metaCache = HashMap<String, AppMetadata>()
        val allBuckets = AppUsageAggregator.aggregateHourlyBuckets(
            events = rawEvents,
            sinceMs = queryStart,
            untilMs = untilMs,
            clampStartMs = sinceMs,
            metadataProvider = { pkg ->
                metaCache.getOrPut(pkg) {
                    runCatching {
                        val info = pm.getApplicationInfo(pkg, PackageManager.ApplicationInfoFlags.of(0))
                        val label = pm.getApplicationLabel(info).toString().trim().ifBlank { pkg }
                        val cat = AppUsageAggregator.resolveCategory(pkg, info.category)
                        AppMetadata(label = label, category = cat)
                    }.getOrElse {
                        AppMetadata(label = pkg, category = AppUsageAggregator.resolveCategory(pkg))
                    }
                }
            }
        )

        val floorHourMs = (sinceMs / 3_600_000L) * 3_600_000L
        allBuckets.filter { bucket ->
            val bucketMs = runCatching { java.time.Instant.parse(bucket.bucketStartUtc).toEpochMilli() }
                .getOrDefault(0L)
            bucketMs >= floorHourMs
        }
    }
}
