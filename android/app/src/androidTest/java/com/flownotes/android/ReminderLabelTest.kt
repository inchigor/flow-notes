package com.flownotes.android

import android.content.res.Configuration
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.flownotes.android.ui.dateTimeLabel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.Locale

@RunWith(AndroidJUnit4::class)
class ReminderLabelTest {
    @Test fun reminderLabelsAreShortAndLocalized() {
        val zone = ZoneId.systemDefault()
        val now = LocalDateTime.of(2026, 12, 1, 12, 0).atZone(zone).toInstant()
        val context = InstrumentationRegistry.getInstrumentation().targetContext

        fun label(locale: Locale, value: LocalDateTime): String {
            val configuration = Configuration(context.resources.configuration).apply { setLocale(locale) }
            return dateTimeLabel(
                context.createConfigurationContext(configuration),
                locale,
                value.atZone(zone).toInstant().toEpochMilli(),
                now,
            )
        }

        val russian = Locale.forLanguageTag("ru")
        val english = Locale.US
        val today = LocalDateTime.of(2026, 12, 1, 18, 0)
        val tomorrow = LocalDateTime.of(2026, 12, 2, 10, 42)
        val later = LocalDateTime.of(2026, 12, 5, 9, 0)

        assertEquals("Сегодня, 18:00", label(russian, today))
        assertEquals("Завтра, 10:42", label(russian, tomorrow))
        assertEquals("5 дек., 09:00", label(russian, later))
        assertTrue(label(russian, later.plusYears(1)).contains("2027"))
        assertEquals("Today, 18:00", label(english, today))
        assertEquals("Tomorrow, 10:42", label(english, tomorrow))
        assertFalse(label(english, later).contains("2026"))
        assertTrue(label(english, later.plusYears(1)).contains("2027"))
    }
}
