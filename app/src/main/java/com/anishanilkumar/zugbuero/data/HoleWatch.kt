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
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.anishanilkumar.zugbuero.MainActivity
import com.anishanilkumar.zugbuero.R
import com.anishanilkumar.zugbuero.ZugApp
import java.util.concurrent.TimeUnit

/*
 * "No signal in 3 min": on a ride, before each stretch without signal (Coverage.kt),
 * once. The job wakes at the next warning's time and is set again whenever the
 * train's live times come in (TrainWatch, the recorder), so a late train moves it.
 */

/** How long before a dead stretch you're told (ms). */
const val HOLE_WARN_MS = 3 * 60_000L

object Holes {
    private val nets = HashMap<String, Map<Long, Int>>()     // by ride id: the map around its route, read once
    val live = HashMap<String, Live>()                       // by trip: the newest answer, from TrainAlerts.check

    /** The holes ahead on [ride]: by its route, the network map and your rides on the same line; timed by the newest live times. */
    fun of(store: Store, ride: Ride): List<Hole> {
        if (ride.shape.size < 2) return emptyList()
        val map = synchronized(nets) { nets.getOrPut(ride.id) { store.offline.coverage(ride.shape) } }
        val own = store.rides.value.filter { it.id != ride.id && it.line == ride.line && it.track.isNotEmpty() }.take(10).flatMap { it.track } + ride.track
        val all = synchronized(live) { live[ride.train.trip] }?.stops
        val stops = all?.let { part(it, ride.train) } ?: ride.train.planned()
        return holesAlong(ride.shape, stops, map, own)
    }

    /** Your part of the train's stops: from where you got on to where you get off. */
    private fun part(all: List<LiveStop>, ride: Departure): List<LiveStop>? {
        val a = indexOf(all, ride.stops.first()); val b = indexOf(all, ride.end)
        return if (a >= 0 && b > a) all.subList(a, b + 1) else null
    }

    private const val CHANNEL = "holes"
    private const val NOTE = 7305

    /** Tell what's due on the running ride, and when to look next (ms from now), null when nothing's ahead. */
    fun run(c: Context, store: Store, now: Long = System.currentTimeMillis()): Long? {
        val ride = store.running ?: return null
        val said = store.watches.value[ride.train.trip]?.said ?: emptySet()
        val ahead = of(store, ride).filter { it.dead && "hole:${it.from}" !in said && it.endAt > now }
        ahead.firstOrNull { it.startAt - now in -60_000L..HOLE_WARN_MS + 30_000L }?.let { h ->
            store.said(ride.train.trip, "hole:${h.from}")
            notify(c, h, now)
        }
        val next = ahead.filter { "hole:${it.from}" !in (store.watches.value[ride.train.trip]?.said ?: emptySet()) && it.startAt - HOLE_WARN_MS > now }
            .minOfOrNull { it.startAt - HOLE_WARN_MS } ?: return null
        return next - now
    }

    private fun notify(c: Context, h: Hole, now: Long) {
        if (ContextCompat.checkSelfPermission(c, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val nm = c.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, c.getString(R.string.channel_holes), NotificationManager.IMPORTANCE_HIGH).apply {
            description = c.getString(R.string.channel_holes_about)
        })
        val open = PendingIntent.getActivity(c, NOTE, Intent(c, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val text = c.getString(R.string.hole_text, duration(h.minutes.coerceAtLeast(1)), h.after, h.before)
        nm.notify(NOTE, NotificationCompat.Builder(c, CHANNEL)
            .setSmallIcon(R.drawable.ic_train)
            .setContentTitle(c.getString(R.string.hole_title, duration(((h.startAt - now) / 60_000).toInt().coerceAtLeast(1))))
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setAutoCancel(true)
            .setTimeoutAfter((h.endAt - now).coerceAtLeast(60_000L))
            .setContentIntent(open)
            .build())
    }
}

class HoleWatcher(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val store = (applicationContext as ZugApp).store
        Holes.run(applicationContext, store)?.let { schedule(applicationContext, it, again = true) }
        return Result.success()
    }

    companion object {
        /** Look now (and from then on at each warning's time); [again]: from the job itself, after this run. */
        fun schedule(c: Context, delayMs: Long = 0, again: Boolean = false) {
            val req = OneTimeWorkRequestBuilder<HoleWatcher>().setInitialDelay(delayMs.coerceAtLeast(0), TimeUnit.MILLISECONDS).build()
            runCatching { WorkManager.getInstance(c).enqueueUniqueWork("holes", if (again) ExistingWorkPolicy.APPEND_OR_REPLACE else ExistingWorkPolicy.REPLACE, req) }
        }
    }
}
