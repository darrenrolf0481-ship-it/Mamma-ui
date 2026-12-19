package com.example.alarm

import android.app.job.JobParameters
import android.app.job.JobService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

/**
 * Non-exported Android JobService that wakes Mama briefly (<=60s) when a user-enabled
 * home alarm fires, writes her check-in to her local Journal, and immediately sleeps again.
 * Requires ZERO foreground notification and ZERO external scheduler app running.
 */
class MamaAlarmJobService : JobService() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val runningJobs = ConcurrentHashMap<Int, Job>()

    override fun onStartJob(params: JobParameters): Boolean {
        val alarm = MamaAlarmId.fromJobId(params.jobId)
        if (alarm != null && MamaAlarmClock.isEnabled(applicationContext, alarm)) {
            val handle = scope.launch {
                try {
                    MamaAlarmClock.executeScheduledWake(applicationContext, alarm)
                } finally {
                    runningJobs.remove(params.jobId)
                    jobFinished(params, false)
                }
            }
            runningJobs[params.jobId] = handle
            return true
        }
        val customTask = MamaScheduledTaskManager.findEnabledByOsJobId(applicationContext, params.jobId)
        if (customTask != null) {
            val handle = scope.launch {
                try {
                    MamaScheduledTaskManager.executeScheduledWake(applicationContext, customTask)
                } finally {
                    runningJobs.remove(params.jobId)
                    jobFinished(params, false)
                }
            }
            runningJobs[params.jobId] = handle
            return true
        }
        jobFinished(params, false)
        return false
    }

    override fun onStopJob(params: JobParameters): Boolean {
        runningJobs.remove(params.jobId)?.cancel(CancellationException("job_stopped_by_os"))
        return false
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }
}
