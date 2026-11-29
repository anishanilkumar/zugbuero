package com.anishanilkumar.zugbuero.data

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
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
 * Delays and cancellations of the train you're on, and of the one you'll take
 * next (one at a time: choosing another replaces it). The phone asks Transitous how the train runs now (Search.live): the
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
    private const val TRAIN_CHANNEL = "train"
    /** The one notification that says where your train is: while you wait for it, and on it. */
    const val TRAIN_NOTE = 7302

    /** Ask how [trip] runs, and tell what's new. Quietly does nothing without signal. Returns how it runs, for [progress]. */
    suspend fun check(context: Context, store: Store, trip: String): Live? {
        val w = store.watches.value[trip] ?: return null
        val live = runCatching { store.search.live(trip) }.getOrNull() ?: return null
        // The ride's times moved (or first came): the dead-spot warnings follow them.
        synchronized(Holes.live) { Holes.live[trip] = live }
        if (store.running?.train?.trip == trip) HoleWatcher.schedule(context)
        val alert = alertFor(w.train, live, store.lateBy.value, w.said) ?: return live
        store.said(trip, alert.key)
        val (title, text) = words(context, alert)
        val where = if (alert.kind == Alert.Kind.Cancelled) null else whereNow(live.stops)?.let { whereWords(context, live.stops, it) }
        notify(context, trip, title, listOfNotNull(text.ifBlank { null }, where).joinToString(" "))
        return live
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

    /** Where the train is, as a sentence: "Now between Blankenfelde and Südkreuz." */
    fun whereWords(c: Context, stops: List<LiveStop>, at: TrainAt): String {
        val here = shortName(stops[at.from].name)
        return when (at.kind) {
            TrainAt.Kind.NotYet -> c.getString(R.string.where_not_yet, here, stops[at.from].outAt()?.let { hm(it) } ?: "")
            TrainAt.Kind.At -> c.getString(R.string.where_at, here)
            TrainAt.Kind.Between -> c.getString(R.string.where_between, here, shortName(stops[at.to].name))
            TrainAt.Kind.Arrived -> c.getString(R.string.where_arrived, here)
        }
    }

    /** A time with its delay: "14:52 (+4)". */
    fun timeLate(at: Long?, late: Int?): String =
        (at?.let { hm(it) } ?: "") + if (late != null && late >= 1) " (+$late)" else ""

    /**
     * What the train notification says about [train] running as [live]: before you board,
     * when it leaves your stop and where it is; on it, the next stop and when it gets
     * to the end of your ride. Null once it's there.
     */
    fun progress(c: Context, train: Departure, live: Live, now: Long = System.currentTimeMillis()): Pair<String, String>? {
        val stops = live.stops
        val at = whereNow(stops, now) ?: return null
        val board = indexOf(stops, train.stops.first())
        val end = indexOf(stops, train.end).takeIf { it >= 0 } ?: stops.lastIndex
        val line = train.line.ifBlank { c.getString(R.string.your_train) }
        val title = c.getString(R.string.ride_line_to, line, shortName(train.end.name))
        if (at.passed(end) && !(at.kind == TrainAt.Kind.At && at.from == end)) return null
        val waiting = board >= 0 && (!at.passed(board) || at.kind == TrainAt.Kind.At && at.from == board && now < (stops[board].outAt() ?: 0))
        if (waiting) {
            val b = stops[board]
            val leaves = c.getString(R.string.note_leaves, shortName(b.name), timeLate(b.outAt(), b.departureLate))
            val platform = train.track?.let { c.getString(R.string.platform, it) }
            return "$title · $leaves" to listOfNotNull(platform, whereWords(c, stops, at)).joinToString(" · ")
        }
        val e = stops[end]
        val next = at.next?.let { stops[it] }
        val parts = listOfNotNull(
            next?.takeIf { at.next != end }?.let { c.getString(R.string.note_next, shortName(it.name), timeLate(it.inAt(), it.lateMinutes())) },
            c.getString(R.string.note_at_end, shortName(e.name), timeLate(e.inAt(), e.arrivalLate)),
        )
        return title to parts.joinToString(" · ")
    }

    /** Show (or update) the train notification for [trip], or take it away when [words] is null. */
    fun showProgress(context: Context, store: Store, trip: String, words: Pair<String, String>?) {
        val nm = context.getSystemService(NotificationManager::class.java)
        if (words == null) { nm.cancel(TRAIN_NOTE); return }
        if (!allowed(context)) return
        nm.createNotificationChannel(NotificationChannel(TRAIN_CHANNEL, context.getString(R.string.channel_train), NotificationManager.IMPORTANCE_LOW).apply {
            description = context.getString(R.string.channel_train_about)
            setShowBadge(false)
        })
        val onRide = store.running?.train?.trip == trip
        val open = PendingIntent.getActivity(context, TRAIN_NOTE,
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val act = PendingIntent.getBroadcast(context, TRAIN_NOTE,
            Intent(context, TrainNoteAction::class.java).setAction(if (onRide) TrainNoteAction.END else TrainNoteAction.STOP).putExtra("trip", trip),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        nm.notify(TRAIN_NOTE, NotificationCompat.Builder(context, TRAIN_CHANNEL)
            .setSmallIcon(R.drawable.ic_train)
            .setContentTitle(words.first)
            .setContentText(words.second)
            .setStyle(NotificationCompat.BigTextStyle().bigText(words.second))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setContentIntent(open)
            .addAction(0, context.getString(if (onRide) R.string.end_ride else R.string.stop_watching), act)
            .build())
    }

    fun clearProgress(context: Context) = context.getSystemService(NotificationManager::class.java).cancel(TRAIN_NOTE)

    private fun allowed(context: Context) =
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    private fun notify(context: Context, trip: String, title: String, text: String) {
        if (!allowed(context)) return
        val nm = context.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, context.getString(R.string.channel_delays), NotificationManager.IMPORTANCE_HIGH).apply {
            description = context.getString(R.string.channel_delays_about)
        })
        val open = PendingIntent.getActivity(context, trip.hashCode(),
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        nm.notify(trip.hashCode(), NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_train)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setAutoCancel(true)
            .setContentIntent(open)
            .build())
    }
}

/** The train notification's button: stop watching the train you were waiting for, or end the ride. */
class TrainNoteAction : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val store = (context.applicationContext as ZugApp).store
        when (intent.action) {
            STOP -> intent.getStringExtra("trip")?.let { store.unwatch(it) }
            END -> store.running?.let { store.end(it.id) }
            HOME -> { store.imHome(); return }
        }
        TrainAlerts.clearProgress(context)
    }

    companion object {
        const val STOP = "com.anishanilkumar.zugbuero.STOP_WATCHING"
        const val END = "com.anishanilkumar.zugbuero.END_RIDE"
        const val HOME = "com.anishanilkumar.zugbuero.IM_HOME"
    }
}

/**
 * Checks your trains every few minutes while one is still to arrive: the ride's,
 * and the one you'll take next. The running ride's train is left to the recorder
 * when it records (it asks more often, and its own notification says where the train is).
 */
class TrainWatcher(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val store = (applicationContext as ZugApp).store
        store.dropOldWatches()
        val recorded = store.running?.takeIf { it.tracked }?.train?.trip
        val main = store.mainTrip()
        for (trip in store.watches.value.keys) if (trip != recorded) {
            val live = TrainAlerts.check(applicationContext, store, trip)
            val w = store.watches.value[trip]
            if (trip == main && live != null && w != null) TrainAlerts.showProgress(applicationContext, store, trip, TrainAlerts.progress(applicationContext, w.train, live))
        }
        if (main == null || main == recorded) TrainAlerts.clearProgress(applicationContext)
        if (store.watches.value.keys.any { it != recorded }) schedule(applicationContext, EVERY_MIN)
        TrainWidget.refresh(applicationContext)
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
            // From inside the job itself: after this run, not instead of it. From the app (a train just
            // chosen): now, instead of the run waiting.
            val policy = if (delayMinutes == 0L) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.APPEND_OR_REPLACE
            runCatching { WorkManager.getInstance(context).enqueueUniqueWork(NAME, policy, req) }
        }
    }
}
