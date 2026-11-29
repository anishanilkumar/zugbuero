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
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalTime
import java.time.ZoneId
import java.util.concurrent.TimeUnit

/*
 * The last train home. A ride that ends more than [AWAY_KM] from home leaves you away;
 * until you start another ride or say you're home, the phone keeps tonight's last way
 * home (Search.lastHome: anything the Deutschlandticket covers) and tells you an hour
 * and a quarter of an hour before it leaves, and again if it changes. It's asked again
 * 75 and 25 minutes before, so a delay or a cancellation moves it: three journey
 * searches an evening. No location: where the ride ended is where you are.
 */

/** Farther than this from home (km), a ride's end leaves you away. */
const val AWAY_KM = 30.0
/** Away is forgotten after this long (ms): the next day has begun. */
const val AWAY_FOR_MS = 18 * 3600_000L

/** Away from home at [from], since [since]; the last way home as last found (null: not yet, or none), and what was told. */
data class Away(val from: Station, val since: Long, val leaves: Long? = null, val home: Long? = null, val lines: String = "",
                val none: Boolean = false, val said: Set<String> = emptySet()) {
    fun toJson(): JSONObject = JSONObject().put("from", from.toJson()).put("since", since).put("leaves", leaves ?: JSONObject.NULL)
        .put("home", home ?: JSONObject.NULL).put("lines", lines).put("none", none).put("said", JSONArray(said.toList()))

    companion object {
        fun parse(o: JSONObject) = Away(Station.parse(o.getJSONObject("from")), o.getLong("since"),
            if (o.isNull("leaves")) null else o.optLong("leaves"), if (o.isNull("home")) null else o.optLong("home"),
            o.optString("lines"), o.optBoolean("none"),
            o.optJSONArray("said")?.let { a -> (0 until a.length()).map { a.getString(it) }.toSet() } ?: emptySet())
    }
}

/** What to ask by: tonight's small hours (03:00), so the night's last trains count; from 03:00 on, the next night's. */
fun lastHomeBy(now: Long, zone: ZoneId = ZoneId.systemDefault()): Long {
    val t = java.time.Instant.ofEpochMilli(now).atZone(zone)
    val day = if (t.toLocalTime() < LocalTime.of(3, 0)) t.toLocalDate() else t.toLocalDate().plusDays(1)
    return day.atTime(3, 0).atZone(zone).toInstant().toEpochMilli()
}

/** The moments around the last way home, minutes before it leaves: ask again (75, 25), tell (60, 15). */
private val ASK_AT = listOf(75, 25)
private val TELL_AT = listOf(60, 15)

/** What's due for [a] at [now]: "ask" when it should be looked up (again), the notice key to give, and when to look next (ms). */
data class HomeStep(val ask: Boolean, val tell: String?, val next: Long?)

fun homeStep(a: Away, now: Long): HomeStep {
    val m = 60_000L
    val leaves = a.leaves
    if (leaves == null) return if (a.none && "asked" in a.said) HomeStep(false, null, null)   // no way home tonight: told, done
        else HomeStep(ask = true, tell = null, next = now + 15 * m)
    val ask = ASK_AT.firstOrNull { now >= leaves - it * m && "ask:$it" !in a.said }?.let { true } ?: false
    // The latest notice due and not given yet (an hour, then a quarter), only while it's still to leave.
    val tell = TELL_AT.lastOrNull { now >= leaves - it * m && now < leaves && "tell:$it" !in a.said }?.let { "tell:$it" }
    val next = (ASK_AT + TELL_AT).map { leaves - it * m }.filter { it > now }.minOrNull() ?: (leaves + 5 * m).takeIf { it > now }
    return HomeStep(ask, tell, next)
}

object HomeAlerts {
    private const val CHANNEL = "home"
    const val NOTE = 7304

    /** One look: ask again when due, tell what's due, and when to look next (ms from now), null when done. */
    suspend fun run(c: Context, store: Store, now: Long = System.currentTimeMillis()): Long? {
        var a = store.away.value ?: return null
        val home = store.home.value
        if (home == null || now > a.since + AWAY_FOR_MS || (a.leaves != null && now > a.leaves!! + 5 * 60_000L)) {
            store.setAway(null); clear(c); return null
        }
        val step = homeStep(a, now)
        if (step.ask) {
            val key = a.leaves?.let { l -> ASK_AT.first { now >= l - it * 60_000L && "ask:$it" !in a.said }.let { "ask:$it" } } ?: "asked"
            val j = runCatching { store.search.lastHome(a.from.id, home, lastHomeBy(now)) }
            if (j.isFailure) return 15 * 60_000L          // no signal, or today's searches used: later
            val found = j.getOrNull()
            val before = a.leaves
            a = a.copy(leaves = found?.trains?.firstOrNull()?.departure ?: found?.departure, home = found?.arrival,
                lines = found?.trains?.joinToString(", ") { it.line ?: it.mode.lowercase() } ?: "", none = found == null, said = a.said + key)
            store.setAway(a)
            if (found == null && "none" !in a.said) {
                notify(c, c.getString(R.string.home_none, shortName(a.from.name)), c.getString(R.string.home_none_text))
                a = a.copy(said = a.said + "none"); store.setAway(a)
            } else if (before != null && a.leaves != null && kotlin.math.abs(a.leaves!! - before) >= 5 * 60_000L && a.said.any { it.startsWith("tell:") }) {
                notify(c, c.getString(R.string.home_last_title, shortName(a.from.name), hm(a.leaves!!)),
                    c.getString(R.string.home_last_changed, hm(a.leaves!!), a.lines, a.home?.let { hm(it) } ?: ""))
            }
        }
        homeStep(a, now).tell?.let { key ->
            val l = a.leaves!!
            notify(c, c.getString(R.string.home_last_title, shortName(a.from.name), hm(l)),
                c.getString(R.string.home_last_in, duration(((l - now) / 60_000).toInt().coerceAtLeast(1)), a.lines, a.home?.let { hm(it) } ?: ""))
            store.setAway(a.copy(said = a.said + key + TELL_AT.filter { "tell:$it" != key && now >= l - it * 60_000L }.map { "tell:$it" }))
        }
        return homeStep(store.away.value ?: return null, now).next?.let { (it - now).coerceAtLeast(60_000L) }
    }

    private fun notify(c: Context, title: String, text: String) {
        if (ContextCompat.checkSelfPermission(c, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val nm = c.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, c.getString(R.string.channel_home), NotificationManager.IMPORTANCE_HIGH).apply {
            description = c.getString(R.string.channel_home_about)
        })
        val open = PendingIntent.getActivity(c, NOTE, Intent(c, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val home = PendingIntent.getBroadcast(c, NOTE, Intent(c, TrainNoteAction::class.java).setAction(TrainNoteAction.HOME),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        nm.notify(NOTE, NotificationCompat.Builder(c, CHANNEL)
            .setSmallIcon(R.drawable.ic_train)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setAutoCancel(true)
            .setContentIntent(open)
            .addAction(0, c.getString(R.string.im_home), home)
            .build())
    }

    fun clear(c: Context) = c.getSystemService(NotificationManager::class.java).cancel(NOTE)
}

/** Looks after the last way home while you're away: at the moments [homeStep] says, else every quarter of an hour. */
class HomeWatcher(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val store = (applicationContext as ZugApp).store
        HomeAlerts.run(applicationContext, store)?.let { schedule(applicationContext, it) }
        return Result.success()
    }

    companion object {
        private const val NAME = "home"

        fun schedule(c: Context, delayMs: Long = 0) {
            val req = OneTimeWorkRequestBuilder<HomeWatcher>()
                .setInitialDelay(delayMs, TimeUnit.MILLISECONDS)
                .build()
            val policy = if (delayMs == 0L) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.APPEND_OR_REPLACE
            runCatching { WorkManager.getInstance(c).enqueueUniqueWork(NAME, policy, req) }
        }

        fun stop(c: Context) = runCatching { WorkManager.getInstance(c).cancelUniqueWork(NAME) }
    }
}
