package com.anishanilkumar.zugbuero.data

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.telephony.TelephonyManager
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.anishanilkumar.zugbuero.MainActivity
import com.anishanilkumar.zugbuero.R
import com.anishanilkumar.zugbuero.ZugApp
import com.anishanilkumar.zugbuero.core.Net
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Records a ride while it runs: every few seconds, where the phone is and what
 * signal it has, into the ride (ReStore.record). A foreground service, so it
 * keeps going with the screen off; Android shows its notification, which
 * also ends the ride. Only when "Record signal on rides" is on (Ride.tracked). When the train is near its last stop the
 * notification offers to end it; two hours after the train was due, it ends itself.
 *
 * Every two minutes, with signal, it also asks how the train runs (TrainWatch):
 * a delay past your threshold, a cancellation or a shortened run is told once,
 * and its notification says the next stop and when you'll be at the end.
 *
 * The signal is the phone's own reading: bars 0–4 (SignalStrength.level) and the
 * network isn't named (that permission reads as phone-call access). No bars, or no
 * reading at all, is a dead spot.
 */
class Recorder : Service(), LocationListener {
    private val handler = Handler(Looper.getMainLooper())
    private var rideId: String? = null
    private var nearOffered = false
    private var lastAt = 0L
    private var askedAt = 0L
    /** When GPS last gave a good fix. */
    private var goodAt = 0L
    /** Where the train is, as its notification says it (TrainAlerts.progress); null before the first answer. */
    @Volatile private var progress: Pair<String, String>? = null
    @Volatile private var nearShown = false
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val store get() = (application as ZugApp).store

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_END -> { rideId?.let { store.end(it) } ?: store.running?.let { store.end(it.id) }; stop(); return START_NOT_STICKY }
        }
        val ride = store.running ?: run { stop(); return START_NOT_STICKY }
        rideId = ride.id
        channel(this)
        val n = notification(ride, near = false)
        if (Build.VERSION.SDK_INT >= 29) startForeground(NOTE, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION) else startForeground(NOTE, n)
        listen()
        handler.removeCallbacks(tick)
        handler.post(tick)
        return START_STICKY
    }

    @SuppressLint("MissingPermission")
    private fun listen() {
        val lm = getSystemService(LocationManager::class.java)
        if (!can(this, Manifest.permission.ACCESS_FINE_LOCATION)) return
        lm.removeUpdates(this)
        for (provider in listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)) {
            if (lm.isProviderEnabled(provider)) lm.requestLocationUpdates(provider, EVERY_MS, 0f, this, Looper.getMainLooper())
        }
    }

    /** A reading even when the location doesn't change (a train standing in a dead spot is still dead). */
    private val tick = object : Runnable {
        override fun run() {
            val ride = rideId?.let { store.ride(it) }
            if (ride == null || !ride.running) { stop(); return }
            if (System.currentTimeMillis() > ride.train.arrival + GIVE_UP_MS) { store.end(ride.id); stop(); return }
            if (System.currentTimeMillis() - lastAt > EVERY_MS * 2) lastKnown()?.let { onLocationChanged(it) }
            if (System.currentTimeMillis() - askedAt > ASK_MS && Net.online.value && store.watching(ride.train.trip)) {
                askedAt = System.currentTimeMillis()
                scope.launch {
                    val live = TrainAlerts.check(this@Recorder, store, ride.train.trip) ?: return@launch
                    progress = TrainAlerts.progress(this@Recorder, ride.train, live)
                    TrainWidget.refresh(this@Recorder)
                    store.ride(ride.id)?.takeIf { it.running }?.let { getSystemService(NotificationManager::class.java).notify(NOTE, notification(it, near = nearShown)) }
                }
            }
            handler.postDelayed(this, EVERY_MS)
        }
    }

    @SuppressLint("MissingPermission")
    private fun lastKnown(): Location? {
        if (!can(this, Manifest.permission.ACCESS_FINE_LOCATION)) return null
        val lm = getSystemService(LocationManager::class.java)
        return listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)
            .mapNotNull { runCatching { lm.getLastKnownLocation(it) }.getOrNull() }.maxByOrNull { it.time }
    }

    override fun onLocationChanged(location: Location) {
        val id = rideId ?: return
        val now = System.currentTimeMillis()
        // A good GPS fix wins. The network's guess (cell towers, often hundreds of metres off)
        // is taken only when GPS has had nothing good for a while, so the signal is still read
        // in a cutting; the map draws the ride along the rails anyway (Shape.kt).
        val good = location.provider == LocationManager.GPS_PROVIDER && (!location.hasAccuracy() || location.accuracy <= GOOD_M)
        if (good) goodAt = now
        else if (now - goodAt < GPS_GRACE_MS || location.hasAccuracy() && location.accuracy > WORST_M) return
        if (now - lastAt < EVERY_MS / 2) return
        lastAt = now
        val (level, net) = signal()
        store.record(id, Signal(now, location.latitude, location.longitude, level, net))
        val ride = store.ride(id) ?: return
        val end = ride.train.end
        if (!nearOffered && km(location.latitude, location.longitude, end.lat, end.lon) < NEAR_KM) {
            nearOffered = true
            nearShown = true
            getSystemService(NotificationManager::class.java).notify(NOTE, notification(ride, near = true))
        }
    }

    @SuppressLint("MissingPermission")
    private fun signal(): Pair<Int, String> {
        val tm = getSystemService(TelephonyManager::class.java)
        val strength = runCatching { tm.signalStrength }.getOrNull()
        val level = strength?.level ?: -1
        // Only the bars: naming the network (LTE, 5G) needs a permission Android calls
        // "make and manage phone calls", which isn't worth asking for.
        val net = ""
        return level to net
    }

    private fun netName(t: Int) = when (t) {
        TelephonyManager.NETWORK_TYPE_NR -> "5G"
        TelephonyManager.NETWORK_TYPE_LTE -> "LTE"
        TelephonyManager.NETWORK_TYPE_HSPAP, TelephonyManager.NETWORK_TYPE_HSPA, TelephonyManager.NETWORK_TYPE_HSDPA,
        TelephonyManager.NETWORK_TYPE_HSUPA, TelephonyManager.NETWORK_TYPE_UMTS -> "3G"
        TelephonyManager.NETWORK_TYPE_EDGE, TelephonyManager.NETWORK_TYPE_GPRS -> "2G"
        TelephonyManager.NETWORK_TYPE_UNKNOWN -> "none"
        else -> ""
    }

    private fun notification(ride: Ride, near: Boolean): Notification {
        val open = PendingIntent.getActivity(this, 0,
            Intent(this, MainActivity::class.java).setAction(ACTION_OPEN).putExtra("ride", ride.id).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val end = PendingIntent.getService(this, 1, Intent(this, Recorder::class.java).setAction(ACTION_END),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val where = shortName(ride.train.end.name)
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_train)
            .setContentTitle(if (near) getString(R.string.ride_nearly_at, where) else progress?.first ?: getString(R.string.ride_line_to, ride.line, where))
            .setContentText(if (near) getString(R.string.ride_end_question) else progress?.second ?: getString(R.string.ride_recording))
            .setSubText(if (near) null else getString(R.string.ride_recording))
            .setOngoing(true)
            .setOnlyAlertOnce(!near)
            .setContentIntent(open)
            .addAction(0, getString(R.string.end_ride), end)
            .build()
    }

    private fun stop() {
        handler.removeCallbacks(tick)
        runCatching { getSystemService(LocationManager::class.java).removeUpdates(this) }
        if (rideId != null) store.flush()
        rideId = null
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        scope.cancel()
        handler.removeCallbacks(tick)
        runCatching { getSystemService(LocationManager::class.java).removeUpdates(this) }
        if (rideId != null) store.flush()
        super.onDestroy()
    }

    companion object {
        const val ACTION_OPEN = "com.anishanilkumar.zugbuero.RIDE"
        private const val ACTION_END = "com.anishanilkumar.zugbuero.END"
        private const val CHANNEL = "ride"
        private const val NOTE = 7301
        private const val EVERY_MS = 5_000L
        private const val NEAR_KM = 1.5
        private const val GIVE_UP_MS = 2 * 3600_000L
        private const val ASK_MS = 2 * 60_000L
        /** A GPS fix this accurate (metres) is good; worse ones count as guesses. */
        private const val GOOD_M = 50f
        /** Worse than this (metres), a fix isn't kept at all. */
        private const val WORST_M = 1500f
        /** Guesses are left out while GPS gave a good fix this recently. */
        private const val GPS_GRACE_MS = 30_000L

        fun can(context: Context, permission: String) =
            ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

        fun start(context: Context) {
            ContextCompat.startForegroundService(context, Intent(context, Recorder::class.java))
        }

        fun end(context: Context) {
            context.startService(Intent(context, Recorder::class.java).setAction(ACTION_END))
        }

        private fun channel(context: Context) {
            context.getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(CHANNEL, context.getString(R.string.channel_ride), NotificationManager.IMPORTANCE_LOW).apply {
                    description = context.getString(R.string.channel_ride_about)
                    setShowBadge(false)
                })
        }
    }
}
