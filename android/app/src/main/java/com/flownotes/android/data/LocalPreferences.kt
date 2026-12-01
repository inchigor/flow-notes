package com.flownotes.android.data

import android.app.LocaleManager
import android.content.Context
import android.content.res.Configuration
import android.os.Build
import androidx.core.content.edit
import java.util.Locale
import java.util.UUID

enum class ThemeMode { SYSTEM, LIGHT, DARK }
enum class DraftSlot { TIMELINE, CAPTURE }
data class Draft(val id: String, val text: String)

class LocalPreferences(private val context: Context) {
    private val preferences = context.getSharedPreferences("flow-notes", Context.MODE_PRIVATE)

    var theme: ThemeMode
        get() = ThemeMode.entries.find { it.name == preferences.getString("theme", null) } ?: ThemeMode.SYSTEM
        set(value) { preferences.edit { putString("theme", value.name) } }

    val language: String
        get() = if (Build.VERSION.SDK_INT >= 33) {
            context.getSystemService(LocaleManager::class.java).applicationLocales.toLanguageTags()
        } else {
            preferences.getString("language", "").orEmpty()
        }

    fun setLegacyLanguage(value: String) {
        preferences.edit { putString("language", value) }
    }

    fun localizedContext(): Context {
        val selected = language
        if (Build.VERSION.SDK_INT >= 33 || selected.isEmpty()) return context
        val config = Configuration(context.resources.configuration)
        config.setLocale(Locale.forLanguageTag(selected))
        return context.createConfigurationContext(config)
    }

    fun draft(slot: DraftSlot) = Draft(
        preferences.getString("${slot.name}.id", null) ?: UUID.randomUUID().toString(),
        preferences.getString("${slot.name}.text", "").orEmpty(),
    )

    fun saveDraft(slot: DraftSlot, draft: Draft) {
        preferences.edit {
            putString("${slot.name}.id", draft.id)
            putString("${slot.name}.text", draft.text)
        }
    }

    fun clearDraft(slot: DraftSlot, id: String) {
        if (preferences.getString("${slot.name}.id", null) != id) return
        preferences.edit { remove("${slot.name}.id"); remove("${slot.name}.text") }
    }
}
