package dev.fabi.holdshort.data

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.hilt.work.HiltWorker
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

private const val WORK = "refresh"

@Singleton
class RefreshScheduler @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val repository: FlightRepository,
    private val live: LiveFlight
) {
    /** Called after everything that can change a flight, so the live notification follows along. */
    suspend fun schedule(policy: ExistingWorkPolicy = ExistingWorkPolicy.REPLACE) {
        live.update()
        val work = WorkManager.getInstance(context)
        wakeForDeparture()
        val delay = repository.nextDelay()
        if (delay == null) {
            if (policy == ExistingWorkPolicy.REPLACE) work.cancelUniqueWork(WORK)
            return
        }
        val request = OneTimeWorkRequestBuilder<RefreshWorker>()
            .setInitialDelay(delay)
            .setConstraints(Constraints(requiredNetworkType = NetworkType.CONNECTED))
            .build()
        work.enqueueUniqueWork(WORK, policy, request)
    }

    /** With the screen off WorkManager can be half an hour late, so around a departure an alarm starts the refresh. */
    private suspend fun wakeForDeparture() {
        val alarms = context.getSystemService(AlarmManager::class.java)
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        val wake = PendingIntent.getBroadcast(context, 0, Intent(context, DepartureReceiver::class.java), flags)
        val at = repository.nextWake()
        if (at == null) alarms.cancel(wake) else alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at.toEpochMilli(), wake)
    }
}

/** Starts the waiting refresh right now, see [RefreshScheduler]. */
class DepartureReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val request = OneTimeWorkRequestBuilder<RefreshWorker>()
            .setConstraints(Constraints(requiredNetworkType = NetworkType.CONNECTED))
        // Older versions would show a notification for it.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) request.setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
        WorkManager.getInstance(context).enqueueUniqueWork(WORK, ExistingWorkPolicy.REPLACE, request.build())
    }
}

/** Refreshes what is due, then queues itself for the next due time. */
@HiltWorker
class RefreshWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val repository: FlightRepository,
    private val scheduler: RefreshScheduler,
    private val notifier: Notifier
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        repository.refreshDue(notifier::announce)
        // Append, because replacing would cancel this very run.
        scheduler.schedule(ExistingWorkPolicy.APPEND_OR_REPLACE)
        return Result.success()
    }
}
