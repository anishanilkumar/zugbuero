package com.anishanilkumar.zugbuero.data

import org.json.JSONArray
import org.json.JSONObject
import java.time.OffsetDateTime

/*
 * Zugbüro's data, as Search.kt shapes Transitous's answers and as the phone keeps it.
 * Times are instants (ISO 8601 from a search, epoch ms on the phone); they are only
 * turned into the phone's local time when shown.
 */

/** A station with regional trains, and how far it is from where the phone was. */
data class Station(val id: String, val name: String, val lat: Double, val lon: Double, val km: Double? = null) {
    fun toJson(): JSONObject = JSONObject().put("id", id).put("name", name).put("lat", lat).put("lon", lon).put("km", km ?: JSONObject.NULL)

    companion object {
        fun parse(o: JSONObject) = Station(o.getString("id"), o.getString("name"), o.getDouble("lat"), o.getDouble("lon"),
            if (o.isNull("km")) null else o.optDouble("km"))
    }
}

/** A stop on a trip: [arrival] and [departure] are null where the train only starts or ends. [cancelled]: it won't stop there. */
data class Stop(val id: String?, val name: String, val lat: Double, val lon: Double, val arrival: Long?, val departure: Long?,
                val cancelled: Boolean = false) {
    val time: Long? get() = arrival ?: departure

    fun toJson(): JSONObject = JSONObject().put("id", id ?: JSONObject.NULL).put("name", name).put("lat", lat).put("lon", lon)
        .put("arrival", arrival ?: JSONObject.NULL).put("departure", departure ?: JSONObject.NULL).put("cancelled", cancelled)

    companion object {
        /** From a search (ISO times, scheduled as the fallback) or from the phone (ms). */
        fun parse(o: JSONObject) = Stop(
            id = o.optString("id").takeIf { !o.isNull("id") && it.isNotBlank() },
            name = o.getString("name"), lat = o.getDouble("lat"), lon = o.getDouble("lon"),
            arrival = time(o, "arrival") ?: time(o, "scheduled_arrival"),
            departure = time(o, "departure") ?: time(o, "scheduled_departure"),
            cancelled = o.optBoolean("cancelled"),
        )
    }
}

/** One train leaving the station: where it goes, how long it takes, and its stops from here on. */
data class Departure(
    val trip: String,
    val line: String,
    val operator: String,
    val mode: String,
    val headsign: String,
    val origin: String?,
    val startsHere: Boolean,
    val departure: Long,
    val scheduledDeparture: Long,
    val track: String?,
    val realtime: Boolean,
    val arrival: Long,
    val stops: List<Stop>,
    /** From the phone's own timetable, not Transitous: no live times. */
    val offline: Boolean = false,
    /** The whole train is cancelled. */
    val cancelled: Boolean = false,
) {
    val minutes: Int get() = ((arrival - departure) / 60_000).toInt()
    val end: Stop get() = stops.last()
    val delayMinutes: Int get() = ((departure - scheduledDeparture) / 60_000).toInt()
    /** Where it really ends, when it stops short of its last stop; null when it runs the whole way (or not at all). */
    val endsEarlyAt: Stop? get() =
        if (cancelled || stops.lastOrNull()?.cancelled != true) null else stops.dropLast(1).lastOrNull { !it.cancelled }

    fun toJson(): JSONObject = JSONObject().put("trip", trip).put("line", line).put("operator", operator).put("mode", mode)
        .put("headsign", headsign).put("origin", origin ?: JSONObject.NULL).put("starts_here", startsHere)
        .put("departure_ms", departure).put("scheduled_departure_ms", scheduledDeparture).put("track", track ?: JSONObject.NULL)
        .put("realtime", realtime).put("arrival_ms", arrival).put("offline", offline).put("cancelled", cancelled)
        .put("stops", JSONArray(stops.map { it.toJson() }))

    companion object {
        fun parse(o: JSONObject): Departure {
            val stops = o.getJSONArray("stops").let { a -> (0 until a.length()).map { Stop.parse(a.getJSONObject(it)) } }
            val dep = if (o.has("departure_ms")) o.getLong("departure_ms") else time(o, "departure")!!
            return Departure(
                trip = o.getString("trip"), line = o.optString("line"), operator = o.optString("operator"),
                mode = o.optString("mode"), headsign = o.optString("headsign"),
                origin = o.optString("origin").takeIf { !o.isNull("origin") && it.isNotBlank() },
                startsHere = o.optBoolean("starts_here"),
                departure = dep,
                scheduledDeparture = if (o.has("scheduled_departure_ms")) o.getLong("scheduled_departure_ms") else time(o, "scheduled_departure") ?: dep,
                track = o.optString("track").takeIf { !o.isNull("track") && it.isNotBlank() },
                realtime = o.optBoolean("realtime"),
                arrival = if (o.has("arrival_ms")) o.getLong("arrival_ms") else time(o, "arrival")!!,
                stops = stops,
                offline = o.optBoolean("offline"),
                cancelled = o.optBoolean("cancelled"),
            )
        }
    }
}

/** A board: the trains from one station, an hour or longer, and when the next page starts. */
data class Board(
    val station: Station,
    val departures: List<Departure>,
    val shorter: Int,
    val next: Long?,
    val fetchedAt: Long,
    val offline: Boolean = false,
) {
    fun toJson(): JSONObject = JSONObject().put("station", station.toJson()).put("departures", JSONArray(departures.map { it.toJson() }))
        .put("shorter", shorter).put("next_ms", next ?: JSONObject.NULL).put("fetched_at", fetchedAt).put("offline", offline)

    companion object {
        fun parse(o: JSONObject, fetchedAt: Long = System.currentTimeMillis()) = Board(
            station = Station.parse(o.getJSONObject("station")),
            departures = o.getJSONArray("departures").let { a -> (0 until a.length()).map { Departure.parse(a.getJSONObject(it)) } },
            shorter = o.optInt("shorter"),
            next = if (o.has("next_ms")) (if (o.isNull("next_ms")) null else o.getLong("next_ms")) else time(o, "next"),
            fetchedAt = if (o.has("fetched_at")) o.getLong("fetched_at") else fetchedAt,
            offline = o.optBoolean("offline"),
        )
    }
}

/** A place one change away, with how long it takes to get there. */
data class Place(val id: String, val name: String, val lat: Double, val lon: Double, val minutes: Int) {
    companion object {
        fun parse(o: JSONObject) = Place(o.getString("id"), o.getString("name"), o.getDouble("lat"), o.getDouble("lon"), o.getInt("minutes"))
    }
}

/** One leg of a journey: a train, a bus, or a walk. */
data class Leg(val mode: String, val line: String?, val operator: String?, val trip: String?, val headsign: String?,
               val departure: Long, val arrival: Long, val stops: List<Stop>) {
    val walk get() = mode == "WALK"
    val minutes get() = ((arrival - departure) / 60_000).toInt()

    /** This leg as a train to ride, for Start ride. */
    fun asDeparture(): Departure? = if (walk || trip == null || stops.size < 2) null else Departure(
        trip = trip, line = line ?: "", operator = operator ?: "", mode = mode, headsign = headsign ?: stops.last().name,
        origin = null, startsHere = false, departure = departure, scheduledDeparture = departure, track = null,
        realtime = false, arrival = arrival, stops = stops)

    companion object {
        fun parse(o: JSONObject) = Leg(
            mode = o.getString("mode"), line = o.optString("line").takeIf { !o.isNull("line") && it.isNotBlank() },
            operator = o.optString("operator").takeIf { !o.isNull("operator") && it.isNotBlank() },
            trip = o.optString("trip").takeIf { !o.isNull("trip") && it.isNotBlank() },
            headsign = o.optString("headsign").takeIf { !o.isNull("headsign") && it.isNotBlank() },
            departure = time(o, "departure")!!, arrival = time(o, "arrival")!!,
            stops = o.getJSONArray("stops").let { a -> (0 until a.length()).map { Stop.parse(a.getJSONObject(it)) } },
        )
    }
}

data class Journey(val departure: Long, val arrival: Long, val transfers: Int, val legs: List<Leg>) {
    val minutes get() = ((arrival - departure) / 60_000).toInt()
    val trains get() = legs.filter { !it.walk }

    companion object {
        fun parse(o: JSONObject) = Journey(time(o, "departure")!!, time(o, "arrival")!!, o.optInt("transfers"),
            o.getJSONArray("legs").let { a -> (0 until a.length()).map { Leg.parse(a.getJSONObject(it)) } })
    }
}

/** Crowding as DB says it: four steps. */
enum class Crowding(val key: String, val label: String) {
    Low("low", "Low"), Medium("medium", "Medium"), High("high", "High"), Full("full", "Full");

    companion object {
        fun of(key: String?) = entries.firstOrNull { it.key == key }
    }
}

/** One reading on a ride: where the phone was and what signal it had. [level] 0–4, -1 for no service. */
data class Signal(val at: Long, val lat: Double, val lon: Double, val level: Int, val net: String) {
    val dead get() = level <= 0

    fun toJson(): JSONArray = JSONArray().put(at).put(lat).put(lon).put(level).put(net)

    companion object {
        fun parse(a: JSONArray) = Signal(a.getLong(0), a.getDouble(1), a.getDouble(2), a.getInt(3), a.optString(4))
    }
}

/**
 * A ride: the train taken, what it was like, and the signal along the way. Made on
 * the phone and kept there, never sent anywhere. [tracked]: the location and signal
 * were recorded (the setting was on); without it, [track] is empty.
 */
data class Ride(
    val id: String,
    val updatedAt: Long,
    val train: Departure,
    val startedAt: Long,
    val endedAt: Long? = null,
    val crowding: Crowding? = null,
    val plugs: Boolean? = null,
    val note: String = "",
    val track: List<Signal> = emptyList(),
    val deleted: Boolean = false,
    val tracked: Boolean = false,
    /** The route along the rails, from where you got on to where you got off (Shape.kt); empty when not known. */
    val shape: List<Pair<Double, Double>> = emptyList(),
) {
    val running get() = endedAt == null && !deleted
    val line get() = train.line
    val operator get() = train.operator

    fun toJson(): JSONObject = JSONObject().put("id", id).put("updated_at", updatedAt).put("train", train.toJson())
        .put("started_at", startedAt).put("ended_at", endedAt ?: JSONObject.NULL)
        .put("crowding", crowding?.key ?: JSONObject.NULL).put("plugs", plugs ?: JSONObject.NULL)
        .put("note", note).put("track", JSONArray(track.map { it.toJson() })).put("deleted", deleted).put("tracked", tracked)
        .put("shape", JSONArray(shape.map { JSONArray().put(it.first).put(it.second) }))

    companion object {
        fun parse(o: JSONObject): Ride {
            val track = o.optJSONArray("track") ?: JSONArray()
            return Ride(
                id = o.getString("id"), updatedAt = o.getLong("updated_at"),
                train = Departure.parse(o.getJSONObject("train")),
                startedAt = o.getLong("started_at"),
                endedAt = if (o.isNull("ended_at")) null else o.optLong("ended_at"),
                crowding = Crowding.of(o.optString("crowding").takeIf { !o.isNull("crowding") }),
                plugs = if (o.isNull("plugs") || !o.has("plugs")) null else o.getBoolean("plugs"),
                note = o.optString("note"),
                track = (0 until track.length()).map { Signal.parse(track.getJSONArray(it)) },
                deleted = o.optBoolean("deleted"),
                tracked = o.optBoolean("tracked", track.length() > 0),
                shape = o.optJSONArray("shape")?.let { a -> (0 until a.length()).map { a.getJSONArray(it).let { p -> p.getDouble(0) to p.getDouble(1) } } } ?: emptyList(),
            )
        }
    }
}

/** A stop as the train runs now: planned and live times. */
data class LiveStop(val id: String?, val name: String, val lat: Double, val lon: Double,
                    val arrival: Long?, val scheduledArrival: Long?, val departure: Long?, val scheduledDeparture: Long?,
                    val cancelled: Boolean) {
    val arrivalLate: Int? get() = if (arrival != null && scheduledArrival != null) ((arrival - scheduledArrival) / 60_000).toInt() else null
    val departureLate: Int? get() = if (departure != null && scheduledDeparture != null) ((departure - scheduledDeparture) / 60_000).toInt() else null

    companion object {
        fun parse(o: JSONObject) = LiveStop(
            id = o.optString("id").takeIf { !o.isNull("id") && it.isNotBlank() }, name = o.getString("name"),
            lat = o.getDouble("lat"), lon = o.getDouble("lon"),
            arrival = time(o, "arrival"), scheduledArrival = time(o, "scheduled_arrival"),
            departure = time(o, "departure"), scheduledDeparture = time(o, "scheduled_departure"),
            cancelled = o.optBoolean("cancelled"))
    }
}

/** A train as it runs now (Search.live). [found] false: Transitous no longer knows it. */
data class Live(val found: Boolean, val cancelled: Boolean, val realtime: Boolean, val stops: List<LiveStop>) {
    companion object {
        fun parse(o: JSONObject) = Live(o.optBoolean("found"), o.optBoolean("cancelled"), o.optBoolean("realtime"),
            o.optJSONArray("stops")?.let { a -> (0 until a.length()).map { LiveStop.parse(a.getJSONObject(it)) } } ?: emptyList())
    }
}

/** Where home is, for "home by". Set on the phone. */
/**
 * Where "home by" counts to: a stop or an address you picked (or where you were).
 * Searches for the way home are sent with [stop], the station nearest it, not
 * the place itself, so your address stays on the phone.
 */
data class Home(val name: String, val lat: Double, val lon: Double, val stop: Station?) {
    /** What a search is given: the nearest station's id, else the place (rounded to about 100 m). */
    val place get() = stop?.id ?: "%.3f,%.3f".format(java.util.Locale.ROOT, lat, lon)

    fun toJson(): JSONObject = JSONObject().put("name", name).put("lat", lat).put("lon", lon).put("stop", stop?.toJson() ?: JSONObject.NULL)

    companion object {
        fun parse(o: JSONObject) = Home(o.getString("name"), o.getDouble("lat"), o.getDouble("lon"),
            o.optJSONObject("stop")?.let { Station.parse(it) })
    }
}

/** A time as a search has it (ISO 8601) or as the phone keeps it (epoch ms). */
internal fun time(o: JSONObject, key: String): Long? {
    if (!o.has(key) || o.isNull(key)) return null
    return when (val v = o.get(key)) {
        is Number -> v.toLong()
        is String -> v.takeIf { it.isNotBlank() }?.let { OffsetDateTime.parse(it).toInstant().toEpochMilli() }
        else -> null
    }
}
