package ai.lifemanager.escalator.timers

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.util.Log
import kotlinx.coroutines.*

/** Persisted platform job: retry an idempotent stop without reopening a microphone or model session. */
class TimerSyncJob : JobService() {
    private val jobs = mutableMapOf<Int, Job>()
    override fun onStartJob(params: JobParameters): Boolean {
        jobs[params.jobId] = CoroutineScope(Dispatchers.IO).launch {
            val retry = try {
                withTimeout(90000) {
                    val client = TimerSyncClientProvider.create()
                    TimerStopSync.run(this@TimerSyncJob, client)
                }
            } catch (_: TimeoutCancellationException) { true }
            catch (error: CancellationException) { throw error }
            catch (_: Exception) { Log.w("Timer", "Timer stop synchronization will retry"); true }
            withContext(Dispatchers.Main.immediate) { jobs.remove(params.jobId); jobFinished(params, retry) }
        }
        return true
    }
    override fun onStopJob(params: JobParameters): Boolean { jobs.remove(params.jobId)?.cancel(); return true }
    override fun onDestroy() { jobs.values.forEach { it.cancel() }; jobs.clear(); super.onDestroy() }

    companion object {
        private const val ID = 17016
        private const val RECOVERY_ID = 17018
        fun schedule(context: Context) {
            // Keep an already running/pending job: replacing it can cancel its in-flight acknowledgement.
            val scheduler = context.getSystemService(JobScheduler::class.java) ?: return
            try {
                // A periodic safety net closes the commit/job-finish crash window and survives reboot.
                if (scheduler.getPendingJob(RECOVERY_ID) == null) scheduler.schedule(
                    JobInfo.Builder(RECOVERY_ID, ComponentName(context, TimerSyncJob::class.java))
                        .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setPersisted(true).setPeriodic(15 * 60 * 1000L).build())
                if (scheduler.getPendingJob(ID) == null) scheduler.schedule(JobInfo.Builder(ID, ComponentName(context, TimerSyncJob::class.java))
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setPersisted(true)
                    .setMinimumLatency(10000).setBackoffCriteria(30000, JobInfo.BACKOFF_POLICY_EXPONENTIAL).build())
            } catch (_: RuntimeException) { Log.w("Timer", "Timer synchronization will be scheduled on recovery") }
        }
    }
}
