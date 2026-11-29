package com.anishanilkumar.zugbuero.data

import kotlin.math.floor

/*
 * A ride drawn along the rails, not along the phone's fixes. On a train the phone's
 * position is often the network's (cell towers, off by hundreds of metres), so the
 * fixes zig-zag. Transitous knows the route's shape: a ride keeps it (from where you
 * got on to where you got off), and the map colours each stretch of it by the signal
 * read nearest. A ride without a shape (an older one, or begun without signal) is
 * drawn from its fixes, cleaned of the impossible jumps (cleanTrack).
 */

typealias LatLon = Pair<Double, Double>

/** Google's encoded polyline, as Transitous gives a leg's geometry, at [precision] digits (6 there). */
fun decodePolyline(s: String, precision: Int = 6): List<LatLon> {
    val factor = Math.pow(10.0, precision.toDouble())
    val out = ArrayList<LatLon>()
    var i = 0; var lat = 0L; var lon = 0L
    fun next(): Long {
        var result = 0L; var shift = 0
        while (true) {
            val b = s[i++].code - 63
            result = result or ((b and 0x1f).toLong() shl shift)
            shift += 5
            if (b < 0x20) break
        }
        return if (result and 1L != 0L) (result shr 1).inv() else result shr 1
    }
    while (i < s.length) {
        lat += next(); lon += next()
        out += lat / factor to lon / factor
    }
    return out
}

/** The part of [shape] between the points nearest [from] and [to], with points closer than [stepKm] dropped. */
fun cut(shape: List<LatLon>, from: LatLon, to: LatLon, stepKm: Double = 0.05): List<LatLon> {
    if (shape.size < 2) return emptyList()
    val a = shape.indices.minBy { km(shape[it].first, shape[it].second, from.first, from.second) }
    val b = shape.indices.minBy { km(shape[it].first, shape[it].second, to.first, to.second) }
    val part = if (a <= b) shape.subList(a, b + 1) else shape.subList(b, a + 1).reversed()
    val out = ArrayList<LatLon>()
    for (p in part) if (out.isEmpty() || km(out.last().first, out.last().second, p.first, p.second) >= stepKm) out += p
    if (out.last() != part.last()) out += part.last()
    return if (out.size >= 2) out else emptyList()
}

/** A ride's route along the rails, from its first stop to its last: [] when Transitous no longer knows the train. */
suspend fun Search.shape(trip: String, ride: Departure): List<LatLon> {
    val g = legGeometry(trip) ?: return emptyList()
    val whole = decodePolyline(g.first, g.second)
    val from = ride.stops.first(); val to = ride.end
    return cut(whole, from.lat to from.lon, to.lat to to.lon).map { (la, lo) -> Math.round(la * 1e5) / 1e5 to Math.round(lo * 1e5) / 1e5 }
}

/**
 * The signal kind (0 none, 1 one bar, 2 good) along [shape]: each point takes the
 * reading nearest it, within [withinKm]; -1 where nothing was read near (no readings,
 * or the phone asleep). Readings are put in a grid first, so a long ride stays quick.
 */
fun kindsAlong(shape: List<LatLon>, track: List<Signal>, withinKm: Double = 1.5): List<Int> {
    val cell = 0.02      // about 2 km by 1.3 km here
    fun key(lat: Double, lon: Double) = floor(lat / cell).toLong() * 100_000 + floor(lon / cell).toLong()
    val grid = HashMap<Long, MutableList<Signal>>()
    for (s in track) grid.getOrPut(key(s.lat, s.lon)) { mutableListOf() } += s
    return shape.map { (lat, lon) ->
        var best: Signal? = null; var bestKm = withinKm
        val y = floor(lat / cell).toLong(); val x = floor(lon / cell).toLong()
        for (dy in -1L..1L) for (dx in -1L..1L) {
            for (s in grid[(y + dy) * 100_000 + (x + dx)] ?: continue) {
                val d = km(lat, lon, s.lat, s.lon)
                if (d < bestKm) { bestKm = d; best = s }
            }
        }
        best?.let { kindOf(it) } ?: -1
    }
}

internal fun kindOf(s: Signal) = when { s.dead -> 0; s.level == 1 -> 1; else -> 2 }

/** Faster than this between two fixes is the network's guess jumping, not the train. */
const val MAX_KMH = 230.0

/**
 * A ride's fixes without the zig-zag, for one with no shape: a fix the train couldn't
 * have reached from the last one kept (faster than [MAX_KMH]) is dropped, and the
 * rest are smoothed over their neighbours. The signal readings themselves stay as read.
 */
fun cleanTrack(track: List<Signal>): List<Signal> {
    val kept = ArrayList<Signal>()
    for (s in track) {
        val last = kept.lastOrNull()
        if (last != null) {
            val hours = (s.at - last.at) / 3_600_000.0
            if (hours > 0 && km(last.lat, last.lon, s.lat, s.lon) / hours > MAX_KMH) continue
        }
        kept += s
    }
    return kept.mapIndexed { i, s ->
        val near = kept.subList((i - 2).coerceAtLeast(0), (i + 3).coerceAtMost(kept.size)).filter { kotlin.math.abs(it.at - s.at) <= 60_000 }
        s.copy(lat = near.map { it.lat }.average(), lon = near.map { it.lon }.average())
    }
}
