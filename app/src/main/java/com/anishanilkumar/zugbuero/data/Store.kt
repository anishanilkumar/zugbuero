package com.anishanilkumar.zugbuero.data

import android.content.Context
import com.anishanilkumar.zugbuero.BuildConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.UUID
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPInputStream

/**
 * Everything Zugbüro keeps, all of it on the phone and nowhere else: the rides,
 * the last boards searched, the pinned stations, home, the settings, the trains
 * watched for delays, and the Berlin-Brandenburg timetable. Nothing is sent
 * anywhere; a ride leaves the phone only as a file you export yourself (and in
 * Android's own backup, if you have it on).
 *
 * Files under files/zug/, small enough to read whole.
 */
class Store(private val context: Context, transitous: Transitous? = null) {
    private val dir = File(context.filesDir, "zug").apply { mkdirs() }
    private val prefs = context.getSharedPreferences("zug", Context.MODE_PRIVATE)
    val transitous = transitous ?: Transitous(prefs = prefs, dir = File(context.cacheDir, "transitous"))
    val search = Search(this.transitous)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    val offline = Offline(File(context.noBackupFilesDir, "bb.sqlite"))

    /** Every ride, deleted ones left out at once (nothing to tell a server). Before [_rides], which fills it. */
    private var everything: List<Ride> = emptyList()
    private val _rides = MutableStateFlow(readRides())
    /** Every ride, newest first. */
    val rides: StateFlow<List<Ride>> = _rides.asStateFlow()

    private val _plugTable = MutableStateFlow(asset("plugs.json")?.let { parsePlugTable(JSONObject(it)) } ?: emptyList())
    val plugTable: StateFlow<List<PlugEntry>> = _plugTable.asStateFlow()
    private val _borders = MutableStateFlow(asset("borders.json")?.let { runCatching { Borders.parse(JSONObject(it)) }.getOrNull() })
    val borders: StateFlow<Borders?> = _borders.asStateFlow()

    private fun asset(name: String): String? = runCatching { context.assets.open(name).bufferedReader().use { it.readText() } }.getOrNull()

    // --- the two switches: where you are, and recording a ride's signal ----------------------
    // Both off until you turn them on; the app asks Android for the permission only then.

    private val _useLocation = MutableStateFlow(prefs.getBoolean("use-location", false))
    /** Find the nearest stations from where the phone is. Off: pins and search only. */
    val useLocation: StateFlow<Boolean> = _useLocation.asStateFlow()
    fun setUseLocation(on: Boolean) { prefs.edit().putBoolean("use-location", on).apply(); _useLocation.value = on }

    private val _recordSignal = MutableStateFlow(prefs.getBoolean("record-signal", false))
    /** Record where the phone is and its signal while a ride runs. Off: a ride is the train, your answers and a note. */
    val recordSignal: StateFlow<Boolean> = _recordSignal.asStateFlow()
    fun setRecordSignal(on: Boolean) { prefs.edit().putBoolean("record-signal", on).apply(); _recordSignal.value = on }

    private val _tellFriday = MutableStateFlow(prefs.getBoolean("tell-friday", false))
    /** Tell Friday, on this phone, about watched trains and rides (data/FridayLink.kt). Off by default. */
    val tellFriday: StateFlow<Boolean> = _tellFriday.asStateFlow()
    fun setTellFriday(on: Boolean) { prefs.edit().putBoolean("tell-friday", on).apply(); _tellFriday.value = on }

    /** The first start's note (what the app keeps and sends) was read. */
    var welcomed: Boolean
        get() = prefs.getBoolean("welcomed", false)
        set(v) { prefs.edit().putBoolean("welcomed", v).apply() }

    // --- pins ----------------------------------------------------------------------------------

    private val _pins = MutableStateFlow(readStations("pins"))
    /** Stations you chose to keep at the front, your favourite first. */
    val pins: StateFlow<List<Station>> = _pins.asStateFlow()

    fun pin(s: Station) {
        if (_pins.value.any { it.id == s.id }) return
        savePins(_pins.value + s.copy(km = null))
    }

    fun unpin(id: String) = savePins(_pins.value.filter { it.id != id })

    /** Make [id] the favourite: first of the pins. */
    fun favourite(id: String) {
        val s = _pins.value.firstOrNull { it.id == id } ?: return
        savePins(listOf(s) + _pins.value.filter { it.id != id })
    }

    private fun savePins(list: List<Station>) {
        prefs.edit().putString("pins", JSONArray(list.map { it.toJson() }).toString()).apply()
        _pins.value = list
    }

    private fun readStations(key: String): List<Station> = runCatching {
        val a = JSONArray(prefs.getString(key, "[]"))
        (0 until a.length()).map { Station.parse(a.getJSONObject(it)) }
    }.getOrDefault(emptyList())

    fun lastStations(): List<Station> = readStations("stations")

    fun keepStations(s: List<Station>) {
        prefs.edit().putString("stations", JSONArray(s.map { it.toJson() }).toString()).apply()
    }

    // --- home and the other settings -------------------------------------------------------------

    private val _home = MutableStateFlow(runCatching { prefs.getString("home", null)?.let { Home.parse(JSONObject(it)) } }.getOrNull())
    val home: StateFlow<Home?> = _home.asStateFlow()

    fun setHome(h: Home?) {
        prefs.edit().apply { if (h == null) remove("home") else putString("home", h.toJson().toString()) }.apply()
        _home.value = h
    }

    private val _minMinutes = MutableStateFlow(prefs.getInt("min", 60))
    val minMinutes: StateFlow<Int> = _minMinutes.asStateFlow()

    fun setMinMinutes(m: Int) {
        val v = m.coerceIn(0, 600)
        prefs.edit().putInt("min", v).apply()
        _minMinutes.value = v
    }

    private val _lateBy = MutableStateFlow(prefs.getInt("late", 30))
    /** Tell when the train you're on (or watching) is this many minutes late or more. */
    val lateBy: StateFlow<Int> = _lateBy.asStateFlow()

    fun setLateBy(m: Int) {
        val v = m.coerceIn(5, 180)
        prefs.edit().putInt("late", v).apply()
        _lateBy.value = v
    }

    // --- boards: the last few searched, kept for offline -------------------------------------

    fun board(stationId: String): Board? = runCatching {
        File(dir, "boards.json").takeIf { it.exists() }?.readText()?.let { JSONObject(it) }?.optJSONObject(stationId)?.let { Board.parse(it) }
    }.getOrNull()

    fun keep(board: Board) {
        if (board.offline) return
        runCatching {
            val f = File(dir, "boards.json")
            val o = if (f.exists()) JSONObject(f.readText()) else JSONObject()
            o.put(board.station.id, board.toJson())
            val keys = o.keys().asSequence().toList().sortedByDescending { o.getJSONObject(it).optLong("fetched_at") }
            keys.drop(10).forEach { o.remove(it) }
            write(f, o.toString())
        }
    }

    // --- rides ------------------------------------------------------------------------------------

    val running: Ride? get() = _rides.value.firstOrNull { it.running }

    fun ride(id: String): Ride? = _rides.value.firstOrNull { it.id == id }

    /** Start a ride on [train], with what was asked as it began; its train is watched for delays from now on. */
    fun start(train: Departure, crowding: Crowding?, plugs: Boolean?): Ride {
        val now = System.currentTimeMillis()
        running?.let { save(it.copy(endedAt = now, updatedAt = now)) }
        // The ride's train is now your train: the others watched (one you meant to take, one you
        // looked at) are let go, so you're told only about this one.
        saveWatches(if (train.offline) emptyMap() else mapOf(train.trip to (_watches.value[train.trip]?.copy(train = train) ?: Watch(train, emptySet()))))
        TrainAlerts.clearProgress(context)
        // On a train again: not waiting for the last way home any more.
        if (_away.value != null) imHome()
        val r = Ride(UUID.randomUUID().toString(), now, train, now, crowding = crowding, plugs = plugs, tracked = _recordSignal.value)
        save(r)
        // Without the recorder, the background job watches the ride's train.
        if (!r.tracked && !train.offline) TrainWatcher.schedule(context)
        scope.launch { fetchShape(r.id) }
        if (_tellFriday.value) FridayLink.rideStarted(context, train)
        return r
    }

    /**
     * A ride you took without starting it here: on [train] from its first stop to the stop
     * at [offAt] (where you got off), as it ran by the timetable, with your answers. Saved
     * as finished, without a signal track, and nothing is watched.
     */
    fun addPast(train: Departure, offAt: Int, crowding: Crowding?, plugs: Boolean?, note: String): Ride {
        val k = offAt.coerceIn(1, train.stops.lastIndex)
        val off = train.stops[k]
        val ridden = train.copy(stops = train.stops.subList(0, k + 1), arrival = off.arrival ?: off.departure ?: train.arrival)
        val now = System.currentTimeMillis()
        val r = Ride(UUID.randomUUID().toString(), now, ridden, ridden.departure, endedAt = ridden.arrival,
            crowding = crowding, plugs = plugs, note = note.trim(), tracked = false)
        save(r)
        scope.launch { fetchShape(r.id) }
        return r
    }

    /**
     * The ride's route along the rails, for the map, kept with the ride. Quietly
     * nothing without signal, or once Transitous no longer knows the train (a day or so on).
     */
    suspend fun fetchShape(id: String) {
        val r = ride(id) ?: return
        if (r.shape.isNotEmpty() || r.train.offline || !com.anishanilkumar.zugbuero.core.Net.online.value) return
        val shape = runCatching { search.shape(r.train.trip, r.train) }.getOrNull()?.takeIf { it.size >= 2 } ?: return
        edit(id) { it.copy(shape = shape) }
        // With its route known, a running ride's dead spots can be told.
        if (ride(id)?.running == true) HoleWatcher.schedule(context)
    }

    fun end(id: String) {
        val r = ride(id) ?: return
        val now = System.currentTimeMillis()
        save(r.copy(endedAt = r.endedAt ?: now, updatedAt = now))
        // Ended far from home: the last way home is looked after, from the stop the train had
        // reached by now (by the timetable; you may have got off before the end).
        if (r.endedAt == null) {
            val reached = r.train.stops.drop(1).lastOrNull { !it.cancelled && (it.arrival ?: it.departure ?: Long.MAX_VALUE) <= now + 5 * 60_000 }
            maybeAway(reached ?: r.train.stops.first(), now)
        }
        if (r.endedAt == null && _tellFriday.value) FridayLink.rideEnded(context, r.train)
        // Off the train: no more notices about it. The train notification moves to your next train, if any.
        saveWatches(_watches.value - r.train.trip)
        TrainAlerts.clearProgress(context)
        if (_watches.value.isNotEmpty()) TrainWatcher.schedule(context)
    }

    @Synchronized
    fun edit(id: String, change: (Ride) -> Ride) {
        val r = ride(id) ?: return
        save(change(r).copy(updatedAt = System.currentTimeMillis()))
    }

    fun delete(id: String) {
        everything = everything.filter { it.id != id }
        publish()
        writeRides()
    }

    /** A reading from the recorder: added to the running ride, written now and then (not each time). */
    @Synchronized
    fun record(id: String, s: Signal) {
        val r = ride(id) ?: return
        if (!r.running) return
        replace(r.copy(track = r.track + s))
        if ((r.track.size + 1) % 12 == 0) writeRides()
    }

    /** The recorder stopped: write what's in memory. */
    fun flush() = writeRides()

    private fun save(r: Ride) {
        replace(r)
        writeRides()
    }

    @Synchronized
    private fun replace(r: Ride) {
        everything = everything.filter { it.id != r.id } + r
        publish()
    }

    private fun publish() {
        _rides.value = everything.filter { !it.deleted }.sortedByDescending { it.startedAt }
    }

    private fun readRides(): List<Ride> {
        val f = File(dir, "rides.json")
        everything = runCatching {
            val a = JSONArray(f.readText())
            (0 until a.length()).mapNotNull { runCatching { Ride.parse(a.getJSONObject(it)) }.getOrNull() }
        }.getOrDefault(emptyList())
        return everything.filter { !it.deleted }.sortedByDescending { it.startedAt }
    }

    @Synchronized
    private fun writeRides() {
        write(File(dir, "rides.json"), JSONArray(everything.map { it.toJson() }).toString())
    }

    private fun write(f: File, text: String) {
        val tmp = File(f.path + ".tmp")
        tmp.writeText(text)
        if (!tmp.renameTo(f)) { f.delete(); tmp.renameTo(f) }
    }

    // --- export and import: your rides as a file, the only way they leave the phone ----------------

    /** Every ride, home, pins and settings, as one JSON document. */
    fun export(): String = JSONObject()
        .put("app", "zugbuero").put("version", 1).put("exported_at", System.currentTimeMillis())
        .put("rides", JSONArray(everything.filter { !it.deleted }.map { it.toJson() }))
        .put("pins", JSONArray(_pins.value.map { it.toJson() }))
        .put("home", _home.value?.toJson() ?: JSONObject.NULL)
        .put("settings", JSONObject().put("min", _minMinutes.value).put("late", _lateBy.value))
        .toString(1)

    /**
     * Rides from a file made by [export] (on this phone or another): added, and where
     * a ride is already here, the newer edit kept. Pins are added; home and settings
     * are taken only when this phone has none. Returns how many rides were new.
     */
    fun import(text: String): Int {
        val o = try { JSONObject(text) } catch (e: Exception) { throw IllegalArgumentException("not json") }
        require(o.optString("app") == "zugbuero") { "not ours" }
        val incoming = o.optJSONArray("rides")?.let { a -> (0 until a.length()).mapNotNull { runCatching { Ride.parse(a.getJSONObject(it)) }.getOrNull() } } ?: emptyList()
        var added = 0
        val byId = everything.associateBy { it.id }.toMutableMap()
        for (r in incoming) {
            val mine = byId[r.id]
            if (mine == null) added++
            if (mine == null || r.updatedAt > mine.updatedAt) byId[r.id] = r
        }
        everything = byId.values.toList()
        publish(); writeRides()
        o.optJSONArray("pins")?.let { a -> (0 until a.length()).mapNotNull { runCatching { Station.parse(a.getJSONObject(it)) }.getOrNull() }.forEach { pin(it) } }
        if (_home.value == null) o.optJSONObject("home")?.let { runCatching { setHome(Home.parse(it)) } }
        return added
    }

    // --- away from home: the last way home (HomeWatch.kt) ---------------------------------------

    private val _away = MutableStateFlow(runCatching { prefs.getString("away", null)?.let { Away.parse(JSONObject(it)) } }.getOrNull())
    val away: StateFlow<Away?> = _away.asStateFlow()

    @Synchronized
    fun setAway(a: Away?) {
        prefs.edit().apply { if (a == null) remove("away") else putString("away", a.toJson().toString()) }.apply()
        _away.value = a
    }

    /** You're home (or don't want to be told): no more about the last way home. */
    fun imHome() {
        setAway(null)
        HomeAlerts.clear(context)
        HomeWatcher.stop(context)
    }

    /** A ride ended at [end]: far enough from home, you're away, and the last way home is looked after. */
    private fun maybeAway(end: Stop, now: Long) {
        val h = _home.value ?: return
        val id = end.id ?: return
        if (km(end.lat, end.lon, h.lat, h.lon) <= AWAY_KM) { if (_away.value != null) imHome(); return }
        setAway(Away(Station(id, end.name, end.lat, end.lon), now))
        HomeWatcher.schedule(context)
    }

    // --- trains watched for delays and cancellations -------------------------------------------

    private val _watches = MutableStateFlow(readWatches())
    val watches: StateFlow<Map<String, Watch>> = _watches.asStateFlow()

    fun watching(trip: String) = trip in _watches.value

    /**
     * Your next train: the one you mean to take. One at a time: it replaces the one
     * chosen before. The train of a running ride stays watched too (you may be on it,
     * changing to this one).
     */
    fun watch(train: Departure) {
        val ride = running?.train?.trip
        val keep = _watches.value.filterKeys { it == ride || it == train.trip }
        saveWatches(keep + (train.trip to (keep[train.trip] ?: Watch(train, emptySet()))))
        TrainWatcher.schedule(context)
        if (_tellFriday.value && train.trip != ride) FridayLink.watching(context, train)
    }

    fun unwatch(trip: String) {
        if (trip == mainTrip()) TrainAlerts.clearProgress(context)
        if (_tellFriday.value && trip != running?.train?.trip) FridayLink.unwatched(context, _watches.value[trip]?.train)
        saveWatches(_watches.value - trip)
    }

    /** The train you'll take next (not the one you're on), if you chose one. */
    val nextTrain: Watch? get() = _watches.value.values.firstOrNull { it.train.trip != running?.train?.trip }

    /** The train the train notification is about: the one you're on, else the one you'll take. */
    fun mainTrip(): String? = running?.train?.trip?.takeIf { watching(it) } ?: nextTrain?.train?.trip

    @Synchronized
    fun said(trip: String, key: String) {
        val w = _watches.value[trip] ?: return
        saveWatches(_watches.value + (trip to w.copy(said = w.said + key)))
    }

    /** Forget trains that have arrived a while ago. */
    fun dropOldWatches(now: Long = System.currentTimeMillis()) {
        val keep = _watches.value.filterValues { now < it.train.arrival + Watch.AFTER_MS }
        if (keep.size != _watches.value.size) saveWatches(keep)
    }

    @Synchronized
    private fun saveWatches(m: Map<String, Watch>) {
        val changed = m.keys != _watches.value.keys
        prefs.edit().putString("watches", JSONArray(m.values.map { it.toJson() }).toString()).apply()
        _watches.value = m
        // Your train changed: the widget says so (the notices' bookkeeping alone doesn't count).
        if (changed) TrainWidget.refresh(context)
    }

    private fun readWatches(): Map<String, Watch> = runCatching {
        val a = JSONArray(prefs.getString("watches", "[]"))
        (0 until a.length()).map { Watch.parse(a.getJSONObject(it)) }.associateBy { it.train.trip }
    }.getOrDefault(emptyMap())

    // --- the offline timetable: one file from the repo's releases, fetched when it changes ------

    private val _timetable = MutableStateFlow(offline.meta())
    /** The phone's timetable, as it says about itself; empty when there is none. */
    val timetable: StateFlow<Map<String, String>> = _timetable.asStateFlow()
    private val _downloading = MutableStateFlow(false)
    val downloading: StateFlow<Boolean> = _downloading.asStateFlow()
    private val _timetableProblem = MutableStateFlow<Boolean>(false)
    /** The last fetch failed. */
    val timetableProblem: StateFlow<Boolean> = _timetableProblem.asStateFlow()

    /** Fetch the timetable if it changed since the last time (or there is none). Unpacked aside first, so a broken download never replaces a working one. */
    suspend fun refreshTimetable(url: String = BuildConfig.TIMETABLE_URL) = withContext(Dispatchers.IO) {
        if (_downloading.value) return@withContext
        _downloading.value = true
        try {
            val f = offline.file
            val req = Request.Builder().url(url).header("User-Agent", Transitous.USER_AGENT).apply {
                prefs.getString("timetable-etag", null)?.takeIf { f.exists() }?.let { header("If-None-Match", it) }
            }.build()
            OkHttpClient.Builder().readTimeout(5, TimeUnit.MINUTES).build().newCall(req).execute().use { res ->
                when {
                    res.code == 304 -> Unit
                    !res.isSuccessful -> throw IOException("HTTP ${res.code}")
                    else -> {
                        val part = File(f.path + ".part")
                        GZIPInputStream(res.body!!.byteStream()).use { input -> part.outputStream().use { input.copyTo(it) } }
                        if (part.length() < 1024) { part.delete(); throw IOException("short") }
                        if (!part.renameTo(f)) { f.delete(); if (!part.renameTo(f)) throw IOException("rename") }
                        prefs.edit().putString("timetable-etag", res.header("ETag")).apply()
                    }
                }
            }
            prefs.edit().putLong("timetable-checked", System.currentTimeMillis()).apply()
            _timetable.value = offline.meta()
            _timetableProblem.value = false
        } catch (e: Exception) {
            _timetableProblem.value = true
        } finally {
            _downloading.value = false
        }
    }

    /** Checked at most once a day, and only once you've fetched it the first time. */
    val timetableDue: Boolean
        get() = offline.present && System.currentTimeMillis() - prefs.getLong("timetable-checked", 0) > 24 * 3600_000L

    fun removeTimetable() {
        offline.file.delete()
        prefs.edit().remove("timetable-etag").remove("timetable-checked").apply()
        _timetable.value = emptyMap()
    }
}
