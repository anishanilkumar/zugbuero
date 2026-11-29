package com.anishanilkumar.zugbuero.data

import kotlin.math.floor

/*
 * Day trips: out on one of the board's trains, and back (home, or to where you set
 * off) by a time you choose, with at least so long there. The way out is the board;
 * the way back is one search for every stop at once (Search.backBy: the latest you
 * can leave each and still be back, by anything the Deutschlandticket covers).
 */

/** Out on [out] to [name], there at [arrive]; back by leaving at [leave], [backMinutes] on the way. */
data class DayTrip(val name: String, val lat: Double, val lon: Double, val out: Departure, val arrive: Long, val leave: Long, val backMinutes: Int) {
    val thereMinutes: Int get() = ((leave - arrive) / 60_000).toInt()
    val outMinutes: Int get() = ((arrive - out.departure) / 60_000).toInt()
    val backAt: Long get() = leave + backMinutes * 60_000L
}

/**
 * The best [count] day trips: every stop of the board's [trains] reached in [minRide]
 * minutes or more, matched with its way back in [backs] (by place: the feeds name a
 * station's platforms apart), with at least [minThere] minutes there. One per place
 * (the longest stay), longest stay first.
 */
fun dayTrips(trains: List<Departure>, backs: Map<String, Back>, minThere: Int, minRide: Int, count: Int = 10): List<DayTrip> {
    val cell = 0.01
    fun key(lat: Double, lon: Double) = floor(lat / cell).toLong() * 1_000_000 + floor(lon / cell).toLong()
    val grid = HashMap<Long, MutableList<Back>>()
    for (b in backs.values) grid.getOrPut(key(b.lat, b.lon)) { mutableListOf() } += b
    fun backFor(s: Stop): Back? {
        val y = floor(s.lat / cell).toLong(); val x = floor(s.lon / cell).toLong()
        var best: Back? = null
        for (dy in -1L..1L) for (dx in -1L..1L) for (b in grid[(y + dy) * 1_000_000 + (x + dx)] ?: continue) {
            if (km(s.lat, s.lon, b.lat, b.lon) <= Search.SAME_PLACE_KM && (best == null || b.leave > best.leave)) best = b
        }
        return best
    }
    val best = HashMap<String, DayTrip>()
    for (d in trains) {
        if (d.cancelled) continue
        for (s in d.stops.drop(1)) {
            if (s.cancelled) continue
            val arrive = s.arrival ?: s.departure ?: continue
            if ((arrive - d.departure) / 60_000 < minRide) continue
            val b = backFor(s) ?: continue
            val t = DayTrip(s.name, s.lat, s.lon, d, arrive, b.leave, b.minutes)
            if (t.thereMinutes < minThere) continue
            val k = shortName(s.name).lowercase()
            if ((best[k]?.thereMinutes ?: -1) < t.thereMinutes) best[k] = t
        }
    }
    return best.values.sortedByDescending { it.thereMinutes }.take(count)
}
