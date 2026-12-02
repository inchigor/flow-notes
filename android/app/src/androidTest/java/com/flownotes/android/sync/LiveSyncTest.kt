package com.flownotes.android.sync

import androidx.test.platform.app.InstrumentationRegistry
import com.flownotes.android.FlowNotesApplication
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

class LiveSyncTest {
    @Test
    fun exchangeSyntheticNotes() = runBlocking {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue(args.getString("liveSyncProbe") == "true")
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as FlowNotesApplication
        check(app.packageName == "com.flownotes.android.syncdev")
        val mac = "fn-syncdev-mac-v1"
        val android = "fn-syncdev-android-v1"
        app.sync.initialize()
        val stage = args.getString("stage")
        if (stage != "resolve") {
            assertTrue("Link the empty test app first", app.sync.status.value.enabled)
            app.sync.syncNow()
        }
        when (stage) {
            "push" -> {
                val note = app.notes.snapshot().single { it.id == mac }
                assertEquals("Synthetic note from macOS", note.text)
                app.notes.edit(mac, "Synthetic note edited on Android")
                app.notes.favorite(mac, true)
                app.reminders.mutate(mac) { app.notes.setReminder(mac, System.currentTimeMillis() + 172_800_000) }
                app.notes.create(android, "Synthetic note from Android")
                app.sync.syncNow()
            }
            "deleted" -> {
                assertTrue(app.notes.snapshot().none { it.id == mac })
                assertTrue(app.notes.snapshot().any { it.id == android })
            }
            "undo" -> {
                val restored = app.notes.snapshot().single { it.id == mac }
                assertEquals("Synthetic note edited on Android", restored.text)
                assertTrue(restored.favorite)
                assertTrue((restored.pendingReminder ?: 0) > System.currentTimeMillis())
            }
            "pause-and-edit" -> {
                app.sync.setEnabled(false)
                val success = app.sync.status.value.lastSuccess
                app.notes.edit(mac, "Synthetic concurrent Android edit")
                app.sync.syncNow()
                assertEquals(success, app.sync.status.value.lastSuccess)
                assertTrue(!app.sync.status.value.enabled)
            }
            "resolve" -> {
                assertTrue(!app.sync.status.value.enabled)
                assertTrue(app.notes.snapshot().any { it.id == mac && it.text == "Synthetic concurrent Android edit" })
                app.sync.setEnabled(true)
                app.sync.syncNow()
                val texts = app.notes.snapshot().filter { it.id == mac || it.id.startsWith("sync-conflict-") }
                    .map { it.text }.toSet()
                assertEquals(setOf("Synthetic concurrent Android edit", "Synthetic concurrent macOS edit"), texts)
            }
            else -> error("Unknown live test stage")
        }
        Unit
    }
}
