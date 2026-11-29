package com.anishanilkumar.zugbuero.data

import org.json.JSONObject
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt

/*
 * What a trip shows beside its times: plugs, crowding, dead spots and the passport.
 * Worked out on the phone from its own rides and two tables (plugs, borders), so it
 * is the same with or without signal. Plain functions: no Android in here.
 */

fun km(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
    val p1 = Math.toRadians(lat1); val p2 = Math.toRadians(lat2)
    val dp = p2 - p1; val dl = Math.toRadians(lon2 - lon1)
    val a = sin(dp / 2) * sin(dp / 2) + cos(p1) * cos(p2) * sin(dl / 2) * sin(dl / 2)
    return 6371 * 2 * asin(sqrt(a))
}

/** Two operators' names for the same train company ("DB Regio AG Nordost", "DB Regio AG"). */
private fun sameOperator(a: String, b: String) = a.equals(b, true) || a.startsWith(b, true) || b.startsWith(a, true)

private fun sameLine(r: Ride, d: Departure) = r.line.equals(d.line, true) && sameOperator(r.operator, d.operator)

// --- plugs ----------------------------------------------------------------------------

enum class PlugSource { Rides, Table, Unknown }

/** Whether there'll be a socket: yes, some trains, no, or not known; and from what. */
data class Plugs(val value: String?, val source: PlugSource, val rides: Int = 0, val trains: String? = null)

/** One row of the plugs table (assets/plugs.json). */
data class PlugEntry(val operator: String, val lines: List<String>, val plugs: String, val trains: String)

fun parsePlugTable(o: JSONObject): List<PlugEntry> {
    val a = o.optJSONArray("entries") ?: return emptyList()
    return (0 until a.length()).map { a.getJSONObject(it) }.map { e ->
        val lines = e.optJSONArray("lines")
        PlugEntry(e.getString("operator"), (0 until (lines?.length() ?: 0)).map { lines!!.getString(it) },
            e.getString("plugs"), e.optString("trains"))
    }
}

/**
 * Your rides first: on that line, with that operator, the answers you gave
 * (most of them, the newest breaking a tie). Else the table's first match. Else unknown.
 */
fun plugs(d: Departure, rides: List<Ride>, table: List<PlugEntry>): Plugs {
    val answers = rides.filter { !it.deleted && it.plugs != null && sameLine(it, d) }.sortedByDescending { it.startedAt }
    if (answers.isNotEmpty()) {
        val yes = answers.count { it.plugs == true }
        val no = answers.size - yes
        val value = when {
            yes > no -> "yes"
            no > yes -> "no"
            else -> if (answers.first().plugs == true) "yes" else "no"
        }
        return Plugs(if (yes > 0 && no > 0) (if (value == "yes") "yes" else "some") else value, PlugSource.Rides, answers.size)
    }
    val hit = table.firstOrNull { e ->
        (d.operator.contains(e.operator, true) || e.operator.contains(d.operator, true) && d.operator.isNotBlank()) &&
            (e.lines.isEmpty() || e.lines.any { it.equals(d.line, true) })
    }
    return if (hit != null) Plugs(hit.plugs, PlugSource.Table, trains = hit.trains) else Plugs(null, PlugSource.Unknown)
}

// --- crowding ---------------------------------------------------------------------------

/** How crowded that line has been on your rides: the newest of them, and how many there were. */
data class CrowdingSeen(val latest: Crowding, val rides: Int, val worst: Crowding)

fun crowding(d: Departure, rides: List<Ride>): CrowdingSeen? {
    val seen = rides.filter { !it.deleted && it.crowding != null && sameLine(it, d) }.sortedByDescending { it.startedAt }
    if (seen.isEmpty()) return null
    return CrowdingSeen(seen.first().crowding!!, seen.size, seen.maxOf { it.crowding!! })
}

// --- signal -------------------------------------------------------------------------------

/** A stretch without signal on a ride: between which stops, and for how long. */
data class DeadSpot(val from: String, val to: String, val minutes: Int)

/** Gaps shorter than this are a tunnel or a blip, not a dead spot worth saying. */
const val DEAD_MIN_MS = 2 * 60_000L
/** Readings further apart than this are the phone asleep, not a dead stretch. */
private const val READING_GAP_MS = 3 * 60_000L

/** The stop nearest a point, by name, from a ride's stops. */
fun nearestStop(stops: List<Stop>, lat: Double, lon: Double): Stop? = stops.minByOrNull { km(lat, lon, it.lat, it.lon) }

/** The dead stretches on one ride, in order, each at least [DEAD_MIN_MS] long. */
fun deadSpots(ride: Ride): List<DeadSpot> {
    val out = mutableListOf<DeadSpot>()
    var start: Signal? = null
    var last: Signal? = null
    fun close() {
        val s = start ?: return
        val e = last ?: return
        if (e.at - s.at >= DEAD_MIN_MS) {
            val a = nearestStop(ride.train.stops, s.lat, s.lon)?.name ?: "?"
            val b = nearestStop(ride.train.stops, e.lat, e.lon)?.name ?: "?"
            out += DeadSpot(a, b, ((e.at - s.at) / 60_000).toInt())
        }
        start = null
    }
    for (p in ride.track) {
        if (last != null && p.at - last!!.at > READING_GAP_MS) close()
        if (p.dead) { if (start == null) start = p } else close()
        last = p
    }
    close()
    return out
}

/** What your rides on this line say about signal: the dead stretches of the newest ride that recorded any. */
data class SignalSeen(val spots: List<DeadSpot>, val rides: Int) {
    val minutes get() = spots.sumOf { it.minutes }
}

fun signal(d: Departure, rides: List<Ride>): SignalSeen? {
    val tracked = rides.filter { !it.deleted && it.track.size >= 10 && sameLine(it, d) }.sortedByDescending { it.startedAt }
    if (tracked.isEmpty()) return null
    // Only the stretches this train passes: a ride the other way, or further, still counts where it overlaps.
    val names = d.stops.map { it.name }.toSet()
    val spots = deadSpots(tracked.first()).filter { it.from in names || it.to in names }
    return SignalSeen(spots, tracked.size)
}

/** A ride's track as stretches for the strip on its page: good, weak (1 bar) or dead, each with its share of the time. */
data class Stretch(val kind: Int, val share: Float)   // kind: 2 good, 1 weak, 0 dead

fun strip(track: List<Signal>): List<Stretch> {
    if (track.size < 2) return emptyList()
    val total = (track.last().at - track.first().at).toFloat().coerceAtLeast(1f)
    val out = mutableListOf<Stretch>()
    for (i in 0 until track.size - 1) {
        val kind = when { track[i].dead -> 0; track[i].level == 1 -> 1; else -> 2 }
        val share = (track[i + 1].at - track[i].at) / total
        if (out.isNotEmpty() && out.last().kind == kind) out[out.size - 1] = Stretch(kind, out.last().share + share)
        else out += Stretch(kind, share)
    }
    return out
}

// --- the passport ---------------------------------------------------------------------------

/** Germany's outline and land borders (assets/borders.json): [lon, lat] points. */
class Borders(val germany: List<List<DoubleArray>>, val lines: List<Pair<String, List<DoubleArray>>>) {
    fun inGermany(lat: Double, lon: Double): Boolean = germany.any { ring -> inside(ring, lon, lat) }

    /** The nearest land border: which country is over it, and how far, in km. */
    fun nearest(lat: Double, lon: Double): Pair<String, Double>? {
        var best: Pair<String, Double>? = null
        for ((country, line) in lines) {
            for (i in 0 until line.size - 1) {
                val d = toSegment(lat, lon, line[i], line[i + 1])
                if (best == null || d < best.second) best = country to d
            }
        }
        return best
    }

    companion object {
        fun parse(o: JSONObject): Borders {
            fun pts(a: org.json.JSONArray) = (0 until a.length()).map { a.getJSONArray(it).let { p -> doubleArrayOf(p.getDouble(0), p.getDouble(1)) } }
            val g = o.getJSONArray("germany")
            val b = o.getJSONArray("borders")
            return Borders((0 until g.length()).map { pts(g.getJSONArray(it)) },
                (0 until b.length()).map { b.getJSONObject(it) }.map { it.getString("country") to pts(it.getJSONArray("line")) })
        }

        private fun inside(ring: List<DoubleArray>, x: Double, y: Double): Boolean {
            var c = false
            var j = ring.size - 1
            for (i in ring.indices) {
                val (xi, yi) = ring[i][0] to ring[i][1]
                val (xj, yj) = ring[j][0] to ring[j][1]
                if ((yi > y) != (yj > y) && x < (xj - xi) * (y - yi) / (yj - yi) + xi) c = !c
                j = i
            }
            return c
        }

        private fun toSegment(lat: Double, lon: Double, a: DoubleArray, b: DoubleArray): Double {
            val kx = 111.32 * cos(Math.toRadians(lat)); val ky = 110.57
            val bx = (b[0] - a[0]) * kx; val by = (b[1] - a[1]) * ky
            val px = (lon - a[0]) * kx; val py = (lat - a[1]) * ky
            val d2 = bx * bx + by * by
            val t = if (d2 == 0.0) 0.0 else ((px * bx + py * by) / d2).coerceIn(0.0, 1.0)
            return hypot(px - t * bx, py - t * by)
        }
    }
}

/**
 * "A short hop or a walk": the end of the line is this close to a border, in a
 * straight line. 12 km takes in Bad Schandau (the S1 goes on to Schöna, Děčín is
 * 20 minutes on) and leaves out Pasewalk or Cottbus.
 */
const val PASSPORT_KM = 12.0

/** Why to take the passport: the train itself leaves Germany, or it ends near a border. */
data class Passport(val country: String, val crosses: Boolean, val km: Double)

fun passport(all: List<Stop>, borders: Borders?): Passport? {
    borders ?: return null
    // Only where the train really goes: a stop it no longer calls at (it ends early) doesn't count.
    val stops = all.filter { !it.cancelled }
    val abroad = stops.firstOrNull { !borders.inGermany(it.lat, it.lon) }
    if (abroad != null) {
        val (country, _) = borders.nearest(abroad.lat, abroad.lon) ?: return Passport("abroad", true, 0.0)
        return Passport(country, true, 0.0)
    }
    val end = stops.lastOrNull() ?: return null
    return passportNear(end.lat, end.lon, borders)
}

fun passportNear(lat: Double, lon: Double, borders: Borders?): Passport? {
    borders ?: return null
    if (!borders.inGermany(lat, lon)) return Passport(borders.nearest(lat, lon)?.first ?: "abroad", true, 0.0)
    val (country, d) = borders.nearest(lat, lon) ?: return null
    return if (d <= PASSPORT_KM) Passport(country, false, d) else null
}

// --- words ---------------------------------------------------------------------------------

/** "45 min", "2 h", "2 h 05". */
fun duration(minutes: Int): String = when {
    minutes < 60 -> "$minutes min"
    minutes % 60 == 0 -> "${minutes / 60} h"
    else -> "${minutes / 60} h %02d".format(minutes % 60)
}

/** "Lübbenau, Bahnhof" as "Lübbenau"; "S Ostkreuz Bhf (Berlin)" as "Ostkreuz". The full name is on the trip's page. */
fun shortName(name: String): String {
    var n = name.replace(Regex(",\\s*(Bahnhof|Bhf)\\b.*$"), "")
    n = n.replace(Regex("^(S\\+U|S|U)\\s+"), "").replace(Regex("\\s+Bhf\\b"), "").replace(Regex("\\s*\\((Berlin)\\)"), "")
    return n.trim().ifEmpty { name }
}

/** "09:41", in the phone's time zone. */
fun hm(ms: Long): String = java.time.format.DateTimeFormatter.ofPattern("HH:mm").format(java.time.Instant.ofEpochMilli(ms).atZone(java.time.ZoneId.systemDefault()))
