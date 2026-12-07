package com.javateacher.reminder

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.javateacher.R
import com.javateacher.core.LearningRepository
import java.time.ZonedDateTime
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal const val OPEN_REVIEWS = "com.javateacher.OPEN_REVIEWS"
internal const val REVIEW_LAUNCHER = "com.javateacher.ReviewLauncher"
private const val CHANNEL_ID = "study_reminders"
private const val WORK_NAME = "daily_review_reminder"
private const val NOTIFICATION_ID = 1

internal fun configureReminders(context: Context, enabled: Boolean) {
    val manager = WorkManager.getInstance(context)
    if (enabled) {
        // Check the device's current local time so a time-zone or clock change needs no stored offset.
        manager.enqueueUniquePeriodicWork(
            WORK_NAME,
            ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<ReminderWorker>(15, TimeUnit.MINUTES).build(),
        )
    } else {
        manager.cancelUniqueWork(WORK_NAME)
        context.getSystemService(NotificationManager::class.java).cancel(NOTIFICATION_ID)
    }
}

class ReminderWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        val manager = applicationContext.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Повторение Java", NotificationManager.IMPORTANCE_DEFAULT),
        )
        if (!manager.areNotificationsEnabled() ||
            manager.getNotificationChannel(CHANNEL_ID).importance == NotificationManager.IMPORTANCE_NONE ||
            (Build.VERSION.SDK_INT >= 33 &&
                applicationContext.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
        ) {
            return Result.success()
        }

        return try {
            val repository = LearningRepository.open(applicationContext)
            repository.initialize()
            if (!repository.claimReminder(ZonedDateTime.now())) return Result.success()
            currentCoroutineContext().ensureActive()
            if (!repository.snapshot.value.settings.reminderEnabled) return Result.success()

            val launch = Intent().setClassName(applicationContext, REVIEW_LAUNCHER)
                .setAction(OPEN_REVIEWS)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            val pending = PendingIntent.getActivity(
                applicationContext, 0, launch, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            manager.notify(
                NOTIFICATION_ID,
                Notification.Builder(applicationContext, CHANNEL_ID)
                    .setSmallIcon(R.drawable.ic_reminder)
                    .setContentTitle("Пора повторить Java")
                    .setContentText("В очереди есть задания, которые уже можно повторить.")
                    .setContentIntent(pending)
                    .setAutoCancel(true)
                    .build(),
            )
            Result.success()
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            Result.retry()
        }
    }
}
