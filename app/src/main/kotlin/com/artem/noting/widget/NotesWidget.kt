package com.artem.noting.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.view.View
import androidx.core.net.toUri
import android.os.Build
import android.os.Bundle
import android.util.SizeF
import android.widget.RemoteViews
import com.artem.noting.MainActivity
import com.artem.noting.NotingApp
import com.artem.noting.R
import com.artem.noting.data.local.PublicHeading
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class NotesWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        val pending = goAsync()
        val app = context.applicationContext as NotingApp
        app.scope.launch(Dispatchers.IO) {
            try {
                update(app, app.headings.first())
            } finally {
                pending.finish()
            }
        }
    }

    override fun onAppWidgetOptionsChanged(
        context: Context, manager: AppWidgetManager, id: Int, options: Bundle,
    ) = onUpdate(context, manager, intArrayOf(id))

    companion object {
        fun update(context: Context, notes: List<PublicHeading>) {
            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(ComponentName(context, NotesWidget::class.java))
            if (ids.isEmpty()) return
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val layouts = (0..5).associate { count ->
                    val height = if (count == 0) 68 else 74 + count * 48
                    SizeF(200f, height.toFloat()) to render(context, notes, count)
                }
                manager.updateAppWidget(ids, RemoteViews(layouts))
            } else {
                for (id in ids) {
                    val options = manager.getAppWidgetOptions(id)
                    val height = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT)
                    manager.updateAppWidget(id, render(context, notes, ((height - 74) / 48).coerceIn(0, 5)))
                }
            }
        }

        internal fun render(context: Context, notes: List<PublicHeading>, count: Int): RemoteViews {
            fun action(name: String, id: String? = null): PendingIntent {
                val intent = Intent(context, MainActivity::class.java).apply {
                    action = name
                    flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
                    if (id != null) data = "noting://note/$id".toUri()
                }
                return PendingIntent.getActivity(
                    context, 0, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                )
            }

            return RemoteViews(context.packageName, R.layout.widget).apply {
                setOnClickPendingIntent(R.id.widget_root, action(MainActivity.HOME))
                setOnClickPendingIntent(R.id.widget_search, action(MainActivity.SEARCH))
                setOnClickPendingIntent(R.id.widget_new, action(MainActivity.NEW))
                removeAllViews(R.id.widget_rows)
                val rows = notes.take(count)
                val empty = if (rows.isEmpty() && count > 0) View.VISIBLE else View.GONE
                setViewVisibility(R.id.widget_empty, empty)
                setOnClickPendingIntent(R.id.widget_empty, action(MainActivity.NEW))
                for (note in rows) {
                    val row = RemoteViews(context.packageName, R.layout.widget_row)
                    val title = note.title.ifBlank { context.getString(R.string.untitled) }
                    row.setTextViewText(R.id.widget_title, title.take(120))
                    val icon = if (note.pinned) R.drawable.ic_pinned else R.drawable.ic_note
                    row.setTextViewCompoundDrawablesRelative(R.id.widget_title, icon, 0, 0, 0)
                    row.setOnClickPendingIntent(R.id.widget_title, action(MainActivity.OPEN, note.id))
                    addView(R.id.widget_rows, row)
                }
            }
        }
    }
}
