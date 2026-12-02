package com.flownotes.android

import android.app.Notification
import android.app.NotificationManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class ReminderDeliveryTest {
    @Test fun exactAlarmPostsOnePrivateNotificationAfterRescheduling() = runBlocking {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as FlowNotesApplication
        val manager = app.getSystemService(NotificationManager::class.java)
        val id = UUID.randomUUID().toString()
        val text = "Private reminder test fixture"
        val access = app.reminders.access()
        assertTrue("Enable notifications on the test emulator", access.notifications)
        assertTrue("Enable exact alarms on the test emulator", access.exact)
        app.notes.create(id, text)
        try {
            app.reminders.mutate(id) { app.notes.setReminder(id, System.currentTimeMillis() + 2_000) }
            app.reminders.mutate(id) { app.notes.setReminder(id, System.currentTimeMillis() + 5_000) }
            delay(2_800)
            assertFalse(manager.activeNotifications.any { it.tag == id })
            withTimeout(18_000) {
                while (app.notes.snapshot().find { it.id == id }?.pendingReminder != null) delay(100)
                // Android posts notifications asynchronously, even after the database is updated.
                while (manager.activeNotifications.none { it.tag == id }) delay(100)
            }
            val card = manager.activeNotifications.single { it.tag == id }.notification
            assertNotNull(card.contentIntent)
            assertTrue(card.visibility == Notification.VISIBILITY_PRIVATE)
            assertFalse(card.extras.getCharSequence(Notification.EXTRA_TEXT).toString().contains(text))
            app.reminders.refresh()
            assertTrue(manager.activeNotifications.count { it.tag == id } == 1)
            app.reminders.mutate(id) { app.notes.setReminder(id, System.currentTimeMillis() + 4_000) }
            app.reminders.mutate(id) { app.notes.setReminder(id, null) }
            delay(4_300)
            assertFalse(manager.activeNotifications.any { it.tag == id })
        } finally {
            app.reminders.mutate(id) { app.notes.delete(id) }
        }
    }
}
