package com.anishanilkumar.zugbuero.data

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.anishanilkumar.zugbuero.MainActivity
import com.anishanilkumar.zugbuero.R
import com.anishanilkumar.zugbuero.ZugApp
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/*
 * Delays and cancellations of a train you're on, or one you asked about before
 * boarding. The phone asks Transitous how the train runs now (Search.live): the
 * ride recorder every two minutes when it records, else a background job every
 * few minutes (TrainWatcher) until the train has arrived. Each notice is said
 * once: a train 35 minutes late is told once, and again only if it gets another
 * 15 minutes later.
 */

/** A train watched, and the notices already given for it. */
data class Watch(val train: Departure, val said: Set<String>) {
    fun toJson(): JSONObject = JSONObject().put("train", train.toJson()).put("said", JSONArray(said.toList()))

    companion object {
        /** Watched until this long after it was due at its last stop. */
        const val AFTER_MS = 30 * 60_000L

        fun parse(o: JSONObject) = Watch(Departure.parse(o.getJSONObject("train")),
            o.optJSONArray("said")?.let { a -> (0 until a.length()).map { a.getString(it) }.toSet() } ?: emptySet())
    }
}

/** One notice: [key] says which, so it isn't given twice; the words are made from the rest ([TrainAlerts.words]). */
data class Alert(val key: String, val kind: Kind, val line: String, val to: String,
                 val stop: String? = null, val minutes: Int = 0, val at: Long? = null) {
    enum class Kind { Cancelled, NotStoppingHere, EndsEarly, LateLeaving, LateArriving }
}

/** Lateness past the threshold is told again for each further step of this many minutes. */
const val LATER_STEP = 15

private fun match(stops: List<LiveStop>, s: Stop): Int =
    stops.indexOfFirst { it.id != null && it.id == s.id }.takeIf { it >= 0 }
        ?: stops.indexOfFirst { km(it.lat, it.lon, s.lat, s.lon) <= 0.5 }

/**
 * What to tell about [train] now that it runs as [live], or null. Before it leaves
 * (by its live time at your stop, [now]) the lateness is its departure from your
 * stop; after, its arrival at the end of your ride.
 */
fun alertFor(train: Departure, live: Live, lateBy: Int, said: Set<String>, now: Long = System.currentTimeMillis()): Alert? {
    if (!live.found) return null
    val line = train.line
    val to = shortName(train.end.name)
    val from = match(live.stops, train.stops.first())
    val end = match(live.stops, train.end)
    val board = live.stops.getOrNull(from)
    val last = live.stops.getOrNull(end)

    val out = mutableListOf<Alert>()
    if (live.cancelled) out += Alert("cancelled", Alert.Kind.Cancelled, line, to)
    else if (board?.cancelled == true) out += Alert("cancelled", Alert.Kind.NotStoppingHere, line, to, stop = shortName(train.stops.first().name))
    else if (last?.cancelled == true && from >= 0) {
        val stopsAt = live.stops.subList(from, end).lastOrNull { !it.cancelled }
        if (stopsAt != null) out += Alert("short:${stopsAt.name}", Alert.Kind.EndsEarly, line, to, stop = shortName(stopsAt.name))
    }
    val leftAt = board?.departure ?: train.departure
    val leaving = now < leftAt
    val late = if (leaving) board?.departureLate else last?.arrivalLate
    if (late != null && late >= lateBy && live.realtime) {
        val step = (late - lateBy) / LATER_STEP
        out += if (leaving) Alert("late:$step", Alert.Kind.LateLeaving, line, to, stop = shortName(train.stops.first().name), minutes = late, at = board?.departure)
            else Alert("late:$step", Alert.Kind.LateArriving, line, to, minutes = late, at = last?.arrival)
    }
    return out.firstOrNull { it.key !in said }
}

object TrainAlerts {
    private const val CHANNEL = "delays"

    /** Ask how [trip] runs, and tell what's new. Quietly does nothing without signal. */
    suspend fun check(context: Context, store: Store, trip: String) {
        val w = store.watches.value[trip] ?: return
        val live = runCatching { store.search.live(trip) }.getOrNull() ?: return
        val alert = alertFor(w.train, live, store.lateBy.value, w.said) ?: return
        store.said(trip, alert.key)
        notify(context, trip, alert)
    }

    /** The notice's title and text, in the phone's language. */
    fun words(c: Context, a: Alert): Pair<String, String> {
        val line = a.line.ifBlank { c.getString(R.string.your_train) }
        return when (a.kind) {
            Alert.Kind.Cancelled -> c.getString(R.string.alert_cancelled, line, a.to) to c.getString(R.string.alert_cancelled_text)
            Alert.Kind.NotStoppingHere -> c.getString(R.string.alert_cancelled, line, a.to) to c.getString(R.string.alert_not_stopping, a.stop)
            Alert.Kind.EndsEarly -> c.getString(R.string.alert_ends_early, line, a.stop) to c.getString(R.string.alert_ends_early_text, a.to)
            Alert.Kind.LateLeaving -> c.getString(R.string.alert_late, line, a.to, a.minutes) to (a.at?.let { c.getString(R.string.alert_leaves_at, a.stop, hm(it)) } ?: "")
            Alert.Kind.LateArriving -> c.getString(R.string.alert_late, line, a.to, a.minutes) to (a.at?.let { c.getString(R.string.alert_due_at, a.to, hm(it)) } ?: "")
        }
    }

    private fun notify(context: Context, trip: String, a: Alert) {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val nm = context.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, context.getString(R.string.channel_delays), NotificationManager.IMPORTANCE_HIGH).apply {
            description = context.getString(R.string.channel_delays_about)
        })
        val open = PendingIntent.getActivity(context, trip.hashCode(),
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val (title, text) = words(context, a)
        nm.notify(trip.hashCode(), NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_train)
            .setContentTitle(title)
            .setContentText(text)
            .setAutoCancel(true)
            .setContentIntent(open)
            .build())
    }
}

/**
 * Checks the watched trains every few minutes while any is still to arrive. The
 * running ride's train is left to the recorder when it records (it asks more often).
 */
class TrainWatcher(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val store = (applicationContext as ZugApp).store
        store.dropOldWatches()
        val recorded = store.running?.takeIf { it.tracked }?.train?.trip
        for (trip in store.watches.value.keys) if (trip != recorded) TrainAlerts.check(applicationContext, store, trip)
        if (store.watches.value.keys.any { it != recorded }) schedule(applicationContext, EVERY_MIN)
        return Result.success()
    }

    companion object {
        private const val NAME = "watch"
        private const val EVERY_MIN = 4L

        fun schedule(context: Context, delayMinutes: Long = 0) {
            val req = OneTimeWorkRequestBuilder<TrainWatcher>()
                .setInitialDelay(delayMinutes, TimeUnit.MINUTES)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            // From inside the job itself: after this run, not instead of it.
            runCatching { WorkManager.getInstance(context).enqueueUniqueWork(NAME, ExistingWorkPolicy.APPEND_OR_REPLACE, req) }
        }
    }
}
