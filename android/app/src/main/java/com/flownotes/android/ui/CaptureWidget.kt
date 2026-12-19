package com.flownotes.android.ui

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.widget.RemoteViews
import androidx.core.content.edit
import com.flownotes.android.MainActivity
import com.flownotes.android.R

internal fun capturePendingIntent(context: Context, requestCode: Int): PendingIntent {
    val intent = Intent(context, MainActivity::class.java).apply {
        action = MainActivity.ACTION_CAPTURE
        flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
    }
    return PendingIntent.getActivity(
        context,
        requestCode,
        intent,
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )
}

internal enum class WidgetAppearance(val label: Int, val layout: Int) {
    SYSTEM(R.string.theme_system, R.layout.widget_capture),
    LIGHT(R.string.theme_light, R.layout.widget_capture_light),
    DARK(R.string.theme_dark, R.layout.widget_capture_dark),
    TRANSPARENT(R.string.capture_widget_transparent, R.layout.widget_capture_dark),
}

private fun widgetPreferences(context: Context) =
    context.getSharedPreferences("capture-widgets", Context.MODE_PRIVATE)

class CaptureWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        for (id in ids) update(context, manager, id)
    }

    override fun onDeleted(context: Context, ids: IntArray) {
        widgetPreferences(context).edit {
            for (id in ids) remove(id.toString())
        }
    }

    companion object {
        internal fun appearance(context: Context, id: Int): WidgetAppearance {
            val stored = widgetPreferences(context).getString(id.toString(), null)
            return WidgetAppearance.entries.firstOrNull { it.name == stored } ?: WidgetAppearance.SYSTEM
        }

        internal fun saveAppearance(context: Context, id: Int, choice: WidgetAppearance): Boolean =
            widgetPreferences(context).edit().putString(id.toString(), choice.name).commit()

        fun refresh(context: Context) {
            val manager = AppWidgetManager.getInstance(context) ?: return
            val ids = manager.getAppWidgetIds(ComponentName(context, CaptureWidgetProvider::class.java))
            for (id in ids) update(context, manager, id)
        }

        internal fun update(context: Context, manager: AppWidgetManager, id: Int) {
            val choice = appearance(context, id)
            val views = RemoteViews(context.packageName, choice.layout)
            // Hosts can reuse the same dark layout when switching to or from Transparent.
            if (choice == WidgetAppearance.DARK || choice == WidgetAppearance.TRANSPARENT) {
                val background = if (choice == WidgetAppearance.TRANSPARENT) {
                    R.drawable.widget_background_transparent
                } else {
                    R.drawable.widget_background_night
                }
                views.setInt(R.id.widget_root, "setBackgroundResource", background)
            }
            views.setOnClickPendingIntent(R.id.widget_root, capturePendingIntent(context, 0))
            manager.updateAppWidget(id, views)
        }
    }
}

class CaptureTileService : TileService() {
    override fun onStartListening() {
        super.onStartListening()
        val tile = qsTile ?: return
        tile.label = getString(R.string.capture_tile_label)
        tile.icon = Icon.createWithResource(this, R.drawable.ic_note_add)
        tile.state = Tile.STATE_INACTIVE
        tile.updateTile()
    }

    @SuppressLint("StartActivityAndCollapseDeprecated")
    override fun onClick() {
        super.onClick()
        val pending = capturePendingIntent(this, 1)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startActivityAndCollapse(pending)
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(
                Intent(this, MainActivity::class.java).apply {
                    action = MainActivity.ACTION_CAPTURE
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
                },
            )
        }
    }
}
