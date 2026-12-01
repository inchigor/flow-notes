package com.flownotes.syncprobe

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ProbeDataTest {
    @Test
    fun bothPayloadsMatchSharedFixtures() {
        val id = checkNotNull(parseRunId("6cd938e8-59c4-4d60-9018-16bba4a09cd8"))
        val assets = InstrumentationRegistry.getInstrumentation().context.assets
        for (writer in Writer.entries) {
            val text = assets.open("${writer.label}.json").bufferedReader().use { it.readText() }
            verifyDocument(JSONObject(text), id, writer)
            verifyDocument(probeDocument(id, writer), id, writer)
            assertEquals("sync-probe-$id-${writer.label}.json", fileName(id, writer))
            assertThrows(IllegalArgumentException::class.java) {
                verifyDocument(JSONObject(text).put("text", "modified"), id, writer)
            }
        }
    }

    @Test
    fun rejectsNonCanonicalOrNonRandomRunIds() {
        assertNull(parseRunId("6CD938E8-59C4-4D60-9018-16BBA4A09CD8"))
        assertNull(parseRunId("00000000-0000-0000-0000-000000000000"))
        assertNull(parseRunId("../data"))
    }
}
