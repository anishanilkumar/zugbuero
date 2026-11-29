package com.anishanilkumar.zugbuero.data

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.anishanilkumar.zugbuero.MainActivity
import com.anishanilkumar.zugbuero.R
import com.anishanilkumar.zugbuero.ZugApp
import com.anishanilkumar.zugbuero.core.Net
import org.json.JSONObject

/*
 * The home-screen widget: your train when you've chosen one (or are on one), as the
 * train notification says it; else the next long rides from your favourite station.
 * Android redraws it every half hour; the app asks sooner when your train changes
 * (TrainWatcher, choosing a train, starting or ending a ride). What it last showed is
 * kept, so it draws at once, also without signal.
 */

/** What the widget shows: a small label, a title and up to a few lines. */
data class WidgetText(val label: String, val title: String, val text: String) {
    fun toJson(): JSONObject = JSONObject().put("label", label).put("title", title).put("text", text)

    companion object {
        fun parse(o: JSONObject) = WidgetText(o.optString("label"), o.optString("title"), o.optString("text"))
    }
}

/** One departure as a widget line: "13:05 (+3)  RE8 → Wismar · 2 h 40". */
fun widgetLine(d: Departure): String =
    "${TrainAlerts.timeLate(d.departure, d.delayMinutes.takeIf { d.realtime })}  ${d.line} → ${shortName((d.endsEarlyAt ?: d.end).name)} · ${duration(d.minutes)}"

/** What the widget should show now: asks how your train runs (or the board), with the phone's timetable as the fallback. */
suspend fun widgetText(c: Context, store: Store): WidgetText {
    store.mainTrip()?.let { trip ->
        val w = store.watches.value[trip]
        if (w != null) {
            val live = if (Net.online.value) runCatching { store.search.live(trip) }.getOrNull()?.takeIf { it.found } else null
            val words = TrainAlerts.progress(c, w.train, live ?: Live(true, false, false, w.train.planned()))
            if (words != null) return WidgetText(c.getString(R.string.your_train), words.first,
                if (live?.realtime == true) words.second else listOfNotNull(w.train.track?.let { c.getString(R.string.platform, it) }, c.getString(R.string.widget_no_live)).joinToString(" · "))
        }
    }
    val from = store.pins.value.firstOrNull() ?: store.lastStations().firstOrNull()
        ?: return WidgetText(c.getString(R.string.app_name), c.getString(R.string.widget_pin), "")
    val now = System.currentTimeMillis()
    val board = (if (Net.online.value) runCatching { store.search.departures(from.id, null, store.minMinutes.value, count = 12) }.getOrNull() else null)
        ?: runCatching { store.offline.departures(from.id, now, store.minMinutes.value) }.getOrNull()
    val next = board?.departures?.filter { !it.cancelled && it.departure >= now - 60_000 }?.take(3).orEmpty()
    return WidgetText(c.getString(R.string.widget_from, shortName(from.name)),
        if (next.isEmpty()) c.getString(R.string.widget_none, duration(store.minMinutes.value)) else widgetLine(next.first()),
        next.drop(1).joinToString("\n") { widgetLine(it) })
}

class TrainWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        draw(context, cached(context))
        refresh(context)
    }

    companion object {
        private const val PREFS = "widget"

        fun cached(c: Context): WidgetText? = runCatching {
            c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("last", null)?.let { WidgetText.parse(JSONObject(it)) }
        }.getOrNull()

        /** Draw [t] on every widget placed (nothing when there's none). */
        fun draw(c: Context, t: WidgetText?) {
            val manager = AppWidgetManager.getInstance(c)
            val ids = manager.getAppWidgetIds(ComponentName(c, TrainWidget::class.java))
            if (ids.isEmpty()) return
            if (t != null) c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("last", t.toJson().toString()).apply()
            val open = PendingIntent.getActivity(c, 7303, Intent(c, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            val v = RemoteViews(c.packageName, R.layout.widget_train).apply {
                setTextViewText(R.id.widget_label, t?.label ?: c.getString(R.string.app_name))
                setTextViewText(R.id.widget_title, t?.title ?: c.getString(R.string.looking))
                setTextViewText(R.id.widget_text, t?.text ?: "")
                setOnClickPendingIntent(R.id.widget_root, open)
            }
            manager.updateAppWidget(ids, v)
        }

        fun placed(c: Context) = AppWidgetManager.getInstance(c).getAppWidgetIds(ComponentName(c, TrainWidget::class.java)).isNotEmpty()

        /** Ask again, in the background (only when a widget is placed). */
        fun refresh(c: Context) {
            if (!placed(c)) return
            runCatching {
                WorkManager.getInstance(c).enqueueUniqueWork("widget", ExistingWorkPolicy.REPLACE, OneTimeWorkRequestBuilder<WidgetWorker>().build())
            }
        }
    }
}

class WidgetWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val store = (applicationContext as ZugApp).store
        TrainWidget.draw(applicationContext, widgetText(applicationContext, store))
        return Result.success()
    }
}
