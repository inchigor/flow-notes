package com.flownotes.android.reminder

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import com.flownotes.android.FlowNotesApplication
import com.flownotes.android.MainActivity
import com.flownotes.android.R
import com.flownotes.android.data.LocalPreferences
import com.flownotes.android.data.NoteDao
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

private const val ACTION_ALARM = "com.flownotes.android.REMINDER"

data class ReminderAccess(val notifications: Boolean, val exact: Boolean)

class ReminderCoordinator(
    private val context: Context,
    private val dao: NoteDao,
    private val preferences: LocalPreferences,
) {
    private val alarms = context.getSystemService(AlarmManager::class.java)
    private val notifications = context.getSystemService(NotificationManager::class.java)
    private val mutex = Mutex()

    fun access(): ReminderAccess {
        ensureChannel()
        return ReminderAccess(
            notifications.areNotificationsEnabled() &&
                notifications.getNotificationChannel(CHANNEL).importance != NotificationManager.IMPORTANCE_NONE,
            Build.VERSION.SDK_INT < 31 || alarms.canScheduleExactAlarms(),
        )
    }

    suspend fun refresh() = withContext(Dispatchers.IO) { mutex.withLock { reconcile() } }

    suspend fun <T> mutate(noteId: String? = null, operation: suspend () -> T): T =
        mutate(listOfNotNull(noteId), operation)

    suspend fun <T> mutate(noteIds: Collection<String>, operation: suspend () -> T): T =
        mutate({ noteIds }, operation)

    suspend fun <T> mutate(cancelledNotes: (T) -> Collection<String>, operation: suspend () -> T): T =
        withContext(Dispatchers.IO) {
            mutex.withLock {
                val result = operation()
                withContext(NonCancellable) {
                    try {
                        cancelledNotes(result).forEach { notifications.cancel(it, NOTE_NOTIFICATION) }
                        reconcile()
                    } catch (error: Exception) {
                        // The database mutation is already committed. Keep its result available for Undo.
                        android.util.Log.w("FlowNotes", "Could not reconcile reminders: ${error.javaClass.simpleName}")
                    }
                }
                result
            }
        }

    fun testNotification(): Boolean {
        if (!access().notifications) return false
        val strings = preferences.localizedContext()
        return try {
            notifications.notify(
                TEST_NOTIFICATION,
                notification().setContentText(strings.getString(R.string.test_notification_body)).build(),
            )
            true
        } catch (_: SecurityException) {
            false
        }
    }

    private suspend fun reconcile() {
        val access = access()
        val exact = alarmIntent(EXACT_ALARM)
        val fallback = alarmIntent(FALLBACK_ALARM)
        if (!access.notifications) {
            alarms.cancel(exact)
            alarms.cancel(fallback)
            return
        }

        val now = System.currentTimeMillis()
        for (note in dao.due(now)) {
            val at = note.pendingReminder ?: continue
            if (!post(note.id, at)) break
            dao.finishReminder(note.id, at, now)
        }

        val next = dao.nextReminder()
        if (next == null) {
            alarms.cancel(exact)
            alarms.cancel(fallback)
            return
        }

        val at = if (next <= now) now + FALLBACK_DELAY else next
        // Revocation removes exact alarms. A separate inexact alarm can still wake reconciliation.
        alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at + if (access.exact) FALLBACK_DELAY else 0L, fallback)
        try {
            if (access.exact) alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, exact)
            else alarms.cancel(exact)
        } catch (_: SecurityException) {
            alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, fallback)
        }
    }

    private fun alarmIntent(requestCode: Int) = PendingIntent.getBroadcast(
        context, requestCode, Intent(context, ReminderReceiver::class.java).setAction(ACTION_ALARM),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    private fun post(noteId: String, at: Long): Boolean {
        val intent = Intent(context, MainActivity::class.java)
            .setAction(MainActivity.ACTION_VIEW_NOTE)
            .setData(Uri.fromParts(MainActivity.NOTE_SCHEME, noteId, null))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        val openNote = PendingIntent.getActivity(context, 0, intent, PendingIntent.FLAG_IMMUTABLE)
        val strings = preferences.localizedContext()
        return try {
            notifications.notify(
                noteId, NOTE_NOTIFICATION,
                notification()
                    .setContentText(strings.getString(R.string.reminder_notification_body))
                    .setWhen(at)
                    .setShowWhen(true)
                    .setContentIntent(openNote)
                    .build(),
            )
            true
        } catch (_: SecurityException) {
            false
        }
    }

    private fun notification() = Notification.Builder(context, CHANNEL)
        .setSmallIcon(R.drawable.ic_reminder)
        .setContentTitle(preferences.localizedContext().getString(R.string.app_name))
        .setVisibility(Notification.VISIBILITY_PRIVATE)
        .setCategory(Notification.CATEGORY_REMINDER)
        .setOnlyAlertOnce(true)
        .setAutoCancel(true)

    private fun ensureChannel() {
        val strings = preferences.localizedContext()
        notifications.createNotificationChannel(
            NotificationChannel(CHANNEL, strings.getString(R.string.reminders), NotificationManager.IMPORTANCE_DEFAULT)
                .apply { lockscreenVisibility = Notification.VISIBILITY_PRIVATE },
        )
    }

    companion object {
        const val CHANNEL = "note_reminders"
        private const val FALLBACK_DELAY = 120_000L
        private const val EXACT_ALARM = 1
        private const val FALLBACK_ALARM = 2
        private const val NOTE_NOTIFICATION = 1
        private const val TEST_NOTIFICATION = 2
    }
}

class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            ACTION_ALARM, Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED,
            Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED,
            AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED -> Unit
            else -> return
        }
        val application = context.applicationContext as FlowNotesApplication
        val result = goAsync()
        application.background.launch {
            try {
                application.reminders.refresh()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                android.util.Log.w("FlowNotes", "Could not deliver reminders: ${error.javaClass.simpleName}")
            } finally {
                result.finish()
            }
        }
    }
}
