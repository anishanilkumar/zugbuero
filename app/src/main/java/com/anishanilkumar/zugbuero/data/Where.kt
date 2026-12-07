package com.anishanilkumar.zugbuero.data

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope

/*
 * Where a train is now, from its stops' times (live where Transitous has them,
 * else as planned), and, on a ride, where you could get off to go back.
 */

/** Where a train is: not left its first stop yet, standing at [from], between [from] and [to] ([share] of the way), or arrived. */
data class TrainAt(val kind: Kind, val from: Int, val to: Int = from, val share: Float = 0f) {
    enum class Kind { NotYet, At, Between, Arrived }

    /** The stops behind it: passed, or the one it stands at. */
    fun passed(i: Int) = when (kind) {
        Kind.NotYet -> false
        Kind.Arrived -> true
        Kind.At -> i <= from
        Kind.Between -> i <= from
    }

    /** The next stop it will reach (stand at or arrive at), or null when it has arrived. */
    val next: Int? get() = when (kind) {
        Kind.NotYet -> from
        Kind.At -> from
        Kind.Between -> to
        Kind.Arrived -> null
    }
}

internal fun LiveStop.inAt() = arrival ?: scheduledArrival ?: departure ?: scheduledDeparture
internal fun LiveStop.outAt() = departure ?: scheduledDeparture ?: arrival ?: scheduledArrival

/** Where the train running as [stops] is at [now]. Stops it skips (cancelled) are passed by, not stood at. */
fun whereNow(stops: List<LiveStop>, now: Long = System.currentTimeMillis()): TrainAt? {
    val calls = stops.indices.filter { !stops[it].cancelled && stops[it].inAt() != null }
    if (calls.isEmpty()) return null
    val first = calls.first()
    if (now < stops[first].outAt()!!) return TrainAt(TrainAt.Kind.NotYet, first)
    for ((k, i) in calls.withIndex()) {
        val s = stops[i]
        if (now in s.inAt()!!..s.outAt()!!) return TrainAt(TrainAt.Kind.At, i)
        val j = calls.getOrNull(k + 1) ?: break
        val leftAt = s.outAt()!!
        val inAt = stops[j].inAt()!!
        if (now in leftAt until inAt) return TrainAt(TrainAt.Kind.Between, i, j, ((now - leftAt).toFloat() / (inAt - leftAt).coerceAtLeast(1)).coerceIn(0f, 1f))
    }
    return TrainAt(TrainAt.Kind.Arrived, calls.last())
}

/** A planned train's stops as live ones (no live times known): for the phone's timetable, or before any answer. */
fun Departure.planned(): List<LiveStop> = stops.map {
    LiveStop(it.id, it.name, it.lat, it.lon, it.arrival, it.arrival, it.departure, it.departure, it.cancelled)
}

/** Where on [live] (the whole train, from where it began) [stop] is: by its id, else within half a km. */
fun indexOf(live: List<LiveStop>, stop: Stop): Int =
    live.indexOfFirst { it.id != null && it.id == stop.id }.takeIf { it >= 0 }
        ?: live.indexOfFirst { km(it.lat, it.lon, stop.lat, stop.lon) <= 0.5 }

/** Minutes late, by the live time against the planned one, at a stop's arrival (else its departure). */
fun LiveStop.lateMinutes(): Int? = arrivalLate ?: departureLate

// --- going back ----------------------------------------------------------------------------------

/**
 * Getting off at [stop] (arriving [arrive]) to go back: [first] is the journey that
 * leaves soonest there, [soonest] the one that gets you back earliest (often the same).
 */
data class Way(val stop: LiveStop, val arrive: Long, val first: Journey, val soonest: Journey) {
    /** When [j]'s first train leaves (a walk to it counts as part of the wait). */
    fun leaves(j: Journey): Long = j.trains.firstOrNull()?.departure ?: j.departure
    val wait: Int get() = ((leaves(first) - arrive) / 60_000).toInt()
}

/** Time to change trains where you get off. */
const val CHANGE_MS = 3 * 60_000L

/**
 * The stops still ahead of you on a ride, in order: where you could get off.
 * [live] is the whole train; you ride from [ride]'s first stop to its last.
 */
fun stopsAhead(ride: Departure, live: List<LiveStop>, now: Long = System.currentTimeMillis()): List<LiveStop> {
    val from = indexOf(live, ride.stops.first()).coerceAtLeast(0)
    val to = indexOf(live, ride.end).takeIf { it >= 0 } ?: live.lastIndex
    return live.subList(from + 1, (to + 1).coerceAtMost(live.size))
        .filter { !it.cancelled && it.id != null && (it.arrival ?: it.scheduledArrival ?: 0) > now }
}

/**
 * Ways back from [stops] to [to] (the station nearest home, or where the ride began):
 * one journey search per stop, so few at a time. A journey that stays on [trip]
 * (riding on before turning) isn't a way back from that stop.
 */
suspend fun Search.waysBack(trip: String, stops: List<LiveStop>, to: String): List<Way> = coroutineScope {
    stops.map { s ->
        async {
            val arrive = s.arrival ?: s.scheduledArrival ?: return@async null
            val js = runCatching { plan(s.id!!, to, arrive + CHANGE_MS, regionalOnly = false, maxTransfers = null, ttlSec = Search.LONG_TTL) }
                .getOrElse { if (it is Transitous.Unavailable && it.kind == Transitous.Unavailable.Kind.Enough) throw it else return@async null }
                .filter { j -> j.trains.isNotEmpty() && j.trains.first().trip != trip }
            if (js.isEmpty()) return@async null
            val first = js.minBy { j -> j.trains.first().departure }
            Way(s, arrive, first, js.minBy { it.arrival })
        }
    }.awaitAll().filterNotNull()
}

/**
 * Ways back from the phone's timetable (Berlin-Brandenburg): the first direct train from
 * each of [stops] to near ([toLat], [toLon]). No live times, no changes; for when
 * Transitous can't be asked (no signal, down, or today's searches used up).
 */
fun Offline.waysBack(stops: List<LiveStop>, toLat: Double, toLon: Double): List<Way> = stops.mapNotNull { s ->
    val arrive = s.arrival ?: s.scheduledArrival ?: return@mapNotNull null
    val j = runCatching { direct(s.lat, s.lon, toLat, toLon, arrive + CHANGE_MS) }.getOrNull() ?: return@mapNotNull null
    Way(s, arrive, j, j)
}
