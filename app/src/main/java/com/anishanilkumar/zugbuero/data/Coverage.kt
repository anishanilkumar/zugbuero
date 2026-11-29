package com.anishanilkumar.zugbuero.data

import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/*
 * Dead spots ahead: where a ride will have no signal, from the network map kept in
 * the offline timetable (tools/coverage.py: the Bundesnetzagentur's 100 m grid, the
 * cells along the rail lines where at most one network covers) and from your own
 * rides, which win where you've ridden. Along the ride's route (Shape.kt), stretch
 * by stretch, timed by its stops. Nothing is asked for: the file is on the phone.
 */

/** WGS84/ETRS89 to UTM zone 32N (easting, northing) in metres, as tools/coverage.py. */
fun utm32(lat: Double, lon: Double): Pair<Double, Double> {
    val a = 6378137.0; val f = 1 / 298.257222101
    val k0 = 0.9996; val lon0 = Math.toRadians(9.0)
    val e2 = f * (2 - f); val ep2 = e2 / (1 - e2)
    val phi = Math.toRadians(lat); val lam = Math.toRadians(lon)
    val n = a / sqrt(1 - e2 * sin(phi).pow(2))
    val t = tan(phi).pow(2); val c = ep2 * cos(phi).pow(2)
    val aa = cos(phi) * (lam - lon0)
    val m = a * ((1 - e2 / 4 - 3 * e2.pow(2) / 64 - 5 * e2.pow(3) / 256) * phi
        - (3 * e2 / 8 + 3 * e2.pow(2) / 32 + 45 * e2.pow(3) / 1024) * sin(2 * phi)
        + (15 * e2.pow(2) / 256 + 45 * e2.pow(3) / 1024) * sin(4 * phi)
        - (35 * e2.pow(3) / 3072) * sin(6 * phi))
    val x = k0 * n * (aa + (1 - t + c) * aa.pow(3) / 6 + (5 - 18 * t + t * t + 72 * c - 58 * ep2) * aa.pow(5) / 120) + 500000.0
    val y = k0 * (m + n * tan(phi) * (aa * aa / 2 + (5 - t + 9 * c + 4 * c * c) * aa.pow(4) / 24
        + (61 - 58 * t + t * t + 600 * c - 330 * ep2) * aa.pow(6) / 720))
    return x to y
}

/** The grid cell a point is in, as the Bundesnetzagentur names it ("100mN<n>E<e>"). */
fun gridCell(lat: Double, lon: Double): Long {
    val (x, y) = utm32(lat, lon)
    return cellKey(Math.floorDiv(y.toLong(), 100L).toInt(), Math.floorDiv(x.toLong(), 100L).toInt())
}

fun cellKey(n: Int, e: Int): Long = n.toLong() * 100_000L + e

/** A stretch of a ride without signal ([dead]) or maybe without (one network), between two stops, and when. */
data class Hole(val dead: Boolean, val from: Int, val to: Int, val startAt: Long, val endAt: Long, val after: String, val before: String) {
    val minutes: Int get() = ((endAt - startAt) / 60_000).toInt()
}

/** Shorter than this (minutes) isn't worth telling. */
const val HOLE_MIN = 3

/**
 * The holes along [shape]: each point is dead (0 networks), weak (1) or fine, by
 * [nets] (the map: cells not in it are fine) unless your own readings near it ([own],
 * within 300 m) say otherwise. Timed by [stops] (live where known: arrival, else
 * departure), each point at its share of the way between the stops it lies between.
 * Stretches of [HOLE_MIN] minutes or more; a weak one with a dead part counts as dead.
 */
fun holesAlong(shape: List<LatLon>, stops: List<LiveStop>, nets: Map<Long, Int>, own: List<Signal> = emptyList()): List<Hole> {
    if (shape.size < 2 || stops.size < 2) return emptyList()
    val ownKinds = if (own.isEmpty()) null else kindsAlong(shape, own, withinKm = 0.3)
    // 0 dead, 1 weak, 2 fine.
    val kind = shape.mapIndexed { i, (lat, lon) ->
        ownKinds?.get(i)?.takeIf { it >= 0 }?.let { k -> if (k == 0) 0 else 2 }
            ?: (nets[gridCell(lat, lon)] ?: 2).coerceAtMost(2)
    }
    val times = timesAlong(shape, stops) ?: return emptyList()
    val out = mutableListOf<Hole>()
    var i = 0
    while (i < shape.size) {
        if (kind[i] == 2) { i++; continue }
        var j = i
        while (j + 1 < shape.size && kind[j + 1] != 2) j++
        val start = times[i]; val end = times[j]
        if ((end - start) / 60_000 >= HOLE_MIN) {
            val (after, before) = between(shape, stops, i, j)
            out += Hole((i..j).any { kind[it] == 0 }, i, j, start, end, after, before)
        }
        i = j + 1
    }
    return out
}

/** When the train is at each point of [shape]: stops placed on it in order, time shared out by distance between them. */
fun timesAlong(shape: List<LatLon>, stops: List<LiveStop>): List<Long>? {
    val dist = DoubleArray(shape.size)
    for (k in 1 until shape.size) dist[k] = dist[k - 1] + km(shape[k - 1].first, shape[k - 1].second, shape[k].first, shape[k].second)
    // Each stop at its nearest point, never before the previous stop's.
    val anchors = mutableListOf<Pair<Int, Long>>()
    var from = 0
    for (s in stops) {
        if (s.cancelled) continue
        val t = s.arrival ?: s.scheduledArrival ?: s.departure ?: s.scheduledDeparture ?: continue
        var best = from; var bestKm = Double.MAX_VALUE
        for (k in from until shape.size) {
            val d = km(shape[k].first, shape[k].second, s.lat, s.lon)
            if (d < bestKm) { bestKm = d; best = k }
        }
        if (bestKm > 2.0) continue          // not on this part of the route
        if (anchors.isEmpty() || t >= anchors.last().second) anchors += best to t
        from = best
    }
    if (anchors.size < 2) return null
    return shape.indices.map { k ->
        val b = anchors.indexOfFirst { it.first >= k }
        when {
            b <= 0 -> anchors.first().second
            else -> {
                val (ia, ta) = anchors[b - 1]; val (ib, tb) = anchors[b]
                val span = dist[ib] - dist[ia]
                if (span <= 0) ta else ta + ((tb - ta) * ((dist[k] - dist[ia]) / span)).toLong()
            }
        }
    }.let { list -> if (anchors.last().first < shape.lastIndex) list.mapIndexed { k, t -> if (k > anchors.last().first) anchors.last().second else t } else list }
}

/** The stops a stretch lies between, by name. */
private fun between(shape: List<LatLon>, stops: List<LiveStop>, i: Int, j: Int): Pair<String, String> {
    fun nearestIndex(s: LiveStop) = shape.indices.minBy { km(shape[it].first, shape[it].second, s.lat, s.lon) }
    val placed = stops.filter { !it.cancelled }.map { it to nearestIndex(it) }
    val after = placed.lastOrNull { it.second <= i }?.first ?: placed.first().first
    val before = placed.firstOrNull { it.second >= j }?.first ?: placed.last().first
    return shortName(after.name) to shortName(before.name)
}
