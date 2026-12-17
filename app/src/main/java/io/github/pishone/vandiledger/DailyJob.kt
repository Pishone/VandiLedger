package io.github.pishone.vandiledger

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import java.time.LocalDate
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** Runs about once a day, also after a reboot: checks reminders and makes the automatic backup. */
class DailyJob : JobService() {
    override fun onStartJob(params: JobParameters): Boolean {
        thread {
            try {
                Notifier.check(this)
                AutoBackup.runIfDue(this)
            } finally {
                jobFinished(params, false)
            }
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean = true

    companion object {
        private const val ID = 1

        fun schedule(c: Context) {
            val jobs = c.getSystemService(JobScheduler::class.java)
            if (jobs.getPendingJob(ID) != null) return
            jobs.schedule(
                JobInfo.Builder(ID, ComponentName(c, DailyJob::class.java))
                    .setPeriodic(TimeUnit.HOURS.toMillis(24), TimeUnit.HOURS.toMillis(6))
                    .setPersisted(true)
                    .build()
            )
        }
    }
}

object Notifier {
    private const val CHANNEL = "reminders"

    @Synchronized
    fun check(c: Context) {
        val manager = c.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, "Service and renewal reminders", NotificationManager.IMPORTANCE_DEFAULT)
        )
        if (!manager.areNotificationsEnabled()) return
        val data = Db.get(c).snapshot()
        val today = LocalDate.now()
        for (item in dueItems(data, today)) {
            if (!shouldNotify(item.reminder, item.due.stage, today)) continue
            val open = PendingIntent.getActivity(
                c, 0, Intent(c, MainActivity::class.java).putExtra(MainActivity.TAB, MainActivity.REMINDERS)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            manager.notify(
                item.reminder.id.toInt(),
                Notification.Builder(c, CHANNEL)
                    .setSmallIcon(R.drawable.ic_notify)
                    .setContentTitle("${item.vehicle.name}: ${item.reminder.title}")
                    .setContentText(dueText(item.due))
                    .setContentIntent(open)
                    .setAutoCancel(true)
                    .build()
            )
            Db.get(c).markNotified(item.reminder.id, item.due.stage, today)
        }
    }

    fun cancel(c: Context, reminderId: Long) =
        c.getSystemService(NotificationManager::class.java).cancel(reminderId.toInt())
}
