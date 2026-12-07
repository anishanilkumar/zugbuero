package com.anishanilkumar.zugbuero.data

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.OffsetDateTime
import java.util.Locale
import kotlin.math.cos
import kotlin.math.roundToInt

/*
 * What the app asks Transitous, turned into what it shows. The same rules as RE's
 * server (github.com/anishanilkumar/re, re_server/search.py), on the phone:
 *
 * - stations: the three nearest stations that regional trains stop at, one each;
 * - departures: the RE, RB and S-Bahn leaving one (those the Deutschlandticket covers,
 *   and no big city's S-Bahn in the city: Ticket.kt), each with where it started
 *   ("starts here"), where it ends, how long that takes and its stops from here;
 * - oneChange: bigger places reached with one change and not directly;
 * - plan, reach, homeBy: journeys; live: one train as it runs now.
 *
 * Answers are shaped as RE's server shaped them (ISO times) and read with Models'
 * parsers, so the offline timetable, a saved board and a search look the same.
 */
class Search(private val t: Transitous) {
    /** Journey searches left today on this phone (Transitous's share, rationed). */
    val heavyLeft: Int get() = t.heavyLeft


    // --- stations ---------------------------------------------------------------------

    /** The nearest stations with regional trains, nearest first, each platform merged into its station. */
    suspend fun stations(lat: Double, lon: Double, count: Int = 3): List<Station> {
        val found = LinkedHashMap<String, JSONObject>()
        // The box sent is centred on a grid point, not on you: it says roughly where you are (the
        // privacy policy's "an area around where you are"), never the spot. It's made bigger by
        // the snapping's error, so it still holds everything within r of you.
        val (glat, glon) = snap(lat) to snap(lon)
        for (r in RADII_KM) {
            val dlat = (r + SNAP_SLACK_KM) / 110.57
            val dlon = (r + SNAP_SLACK_KM) / (111.32 * cos(Math.toRadians(lat)))
            val stops = t.arr("/api/v6/map/stops", mapOf("min" to "${f(glat - dlat)},${f(glon - dlon)}", "max" to "${f(glat + dlat)},${f(glon + dlon)}"), ttlSec = 86400)
            for (s in objects(stops)) {
                if (!modes(s).contains("REGIONAL_RAIL")) continue
                val d = km(lat, lon, s.getDouble("lat"), s.getDouble("lon"))
                // Feeds name one station differently ("S Ostkreuz Bhf (Berlin)", "Berlin Ostkreuz"): one
                // station is one place. Germany's own feeds' ids are kept over the others'.
                val key = found.entries.firstOrNull { (_, o) -> km(o.getDouble("lat"), o.getDouble("lon"), s.getDouble("lat"), s.getDouble("lon")) <= 0.4 }?.key
                    ?: s.getString("stopId")
                val have = found[key]
                val better = have == null || german(s.getString("stopId")) && !german(have.getString("id")) ||
                    german(s.getString("stopId")) == german(have.getString("id")) && d < have.getDouble("km")
                if (better) found[key] = JSONObject().put("id", stationId(s.getString("stopId"))).put("name", s.getString("name"))
                    .put("lat", s.getDouble("lat")).put("lon", s.getDouble("lon")).put("km", (d * 100).roundToInt() / 100.0)
            }
            val near = found.values.filter { it.getDouble("km") <= r }.sortedBy { it.getDouble("km") }
            if (near.size >= count) return near.take(count).map { Station.parse(it) }
        }
        return found.values.sortedBy { it.getDouble("km") }.take(count).map { Station.parse(it) }
    }

    /** Stations with regional trains by name ("Gesundbrunnen", "Leipzig Hbf"), best match first, one each. */
    suspend fun find(text: String, count: Int = 8): List<Station> {
        val hits = t.arr("/api/v1/geocode", mapOf("text" to text, "type" to "STOP"), ttlSec = 86400)
        val out = mutableListOf<Station>()
        for (h in objects(hits)) {
            if (modes(h).none { it == "REGIONAL_RAIL" || it == "SUBURBAN" }) continue
            if (out.any { km(h.getDouble("lat"), h.getDouble("lon"), it.lat, it.lon) <= 0.4 }) continue
            out += Station(stationId(h.getString("id")), stationName(h.getString("name")), h.getDouble("lat"), h.getDouble("lon"))
            if (out.size >= count) break
        }
        return out
    }

    /** Any place by name, for home: an address, a street, a stop. Asked only while you set home. */
    suspend fun places(text: String, count: Int = 8): List<Spot> =
        objects(t.arr("/api/v1/geocode", mapOf("text" to text), ttlSec = 3600)).take(count).map { h ->
            val area = h.optJSONArray("areas")?.let { a -> objects(a).firstOrNull { it.optBoolean("default") } ?: objects(a).lastOrNull() }?.optString("name")
            val name = h.getString("name")
            Spot(if (area.isNullOrBlank() || name.contains(area)) name else "$name, $area", h.getDouble("lat"), h.getDouble("lon"))
        }

    // --- the board ------------------------------------------------------------------

    /**
     * The next [count] RE and RB from [at], and the S-Bahn over the same time: asked
     * apart, since at a Berlin station the S-Bahn alone would fill a board. The next
     * page is asked for from `next`, the time of the last RE or RB here.
     */
    suspend fun departures(stopId: String, at: Long?, minMinutes: Int, count: Int = 30): Board = coroutineScope {
        val time = at?.let { Instant.ofEpochMilli(it).toString() }
        val trains = t.obj("/api/v6/stoptimes", mapOf("stopId" to stopId, "n" to count, "mode" to "REGIONAL_RAIL", "time" to time), ttlSec = 60)
        val rows = objects(trains.optJSONArray("stopTimes"))
        val until = rows.mapNotNull { it.getJSONObject("place").str("departure") }.maxOrNull()
        val sBahn = t.obj("/api/v6/stoptimes", mapOf("stopId" to stopId, "n" to 20, "mode" to "SUBURBAN", "time" to time), ttlSec = 60)
        val here = trains.optJSONObject("place") ?: sBahn.optJSONObject("place") ?: JSONObject()
        val sRows = objects(sBahn.optJSONArray("stopTimes")).filter { until == null || (it.getJSONObject("place").str("departure") ?: "") <= until }

        val station = Pt(here.optDouble("lat").takeIf { !it.isNaN() }, here.optDouble("lon").takeIf { !it.isNaN() })
        rows.firstOrNull()?.getJSONObject("place")?.let { if (station.lat == null) { station.lat = it.getDouble("lat"); station.lon = it.getDouble("lon") } }

        // Only what the Deutschlandticket covers, and no big city's S-Bahn in the city (Ticket.kt).
        // Asked before each train's stops are, so what's dropped costs nothing more.
        val wanted = (rows + sRows).filter { onBoard(it.str("mode"), it.str("agencyName"), line(it), station.lat, station.lon) }

        // Two feeds (Germany's and Berlin-Brandenburg's) can carry the same train. A cancelled
        // train stays, marked: else it's only missing, and you wonder why.
        val seen = LinkedHashMap<String, JSONObject>()
        for (s in wanted) {
            val key = listOf(s.getJSONObject("place").str("scheduledDeparture"), line(s), plain(s.getJSONObject("tripTo").getString("name"))).joinToString("|")
            val have = seen[key]
            if (have != null && !(s.optBoolean("realTime") && !have.optBoolean("realTime"))) continue
            seen[key] = s
        }
        val found = seen.values.map { s -> async { one(s, station) } }.awaitAll().filterNotNull()
        // Once more by where the train really ends: the two feeds can name the board's
        // destination differently for one train. Live times and Germany's feed win.
        val best = LinkedHashMap<String, JSONObject>()
        for (d in found) {
            val stops = d.getJSONArray("stops")
            val key = d.str("scheduled_departure") + "|" + d.str("line") + "|" + plain(stops.getJSONObject(stops.length() - 1).getString("name"))
            val have = best[key]
            fun rank(o: JSONObject) = (if (o.optBoolean("realtime")) 2 else 0) + (if (o.getString("trip").contains("DELFI")) 1 else 0)
            if (have == null || rank(d) > rank(have)) best[key] = d
        }
        val trips = best.values.sortedBy { it.getString("departure") }
        val o = JSONObject()
            .put("station", JSONObject().put("id", stopId).put("name", here.optString("name", "")).put("lat", station.lat ?: 0.0).put("lon", station.lon ?: 0.0).put("km", JSONObject.NULL))
            .put("departures", JSONArray(trips.filter { it.getInt("minutes") >= minMinutes }))
            .put("shorter", trips.count { it.getInt("minutes") < minMinutes })
            .put("next", until ?: JSONObject.NULL)
        Board.parse(o)
    }

    private class Pt(var lat: Double?, var lon: Double?)

    private suspend fun one(s: JSONObject, station: Pt): JSONObject? {
        val place = s.getJSONObject("place")
        val sLat = station.lat ?: place.getDouble("lat")
        val sLon = station.lon ?: place.getDouble("lon")
        val trip = runCatching { t.obj("/api/v6/trip", mapOf("tripId" to s.getString("tripId")), ttlSec = 300) }.getOrNull() ?: return null
        val leg = trip.optJSONArray("legs")?.optJSONObject(0) ?: return null
        val stops = fromHere(leg, sLat, sLon, place.str("scheduledDeparture"))
        val names = stops.map { plain(it.getString("name")) }
        // A loop (the Ringbahn) goes nowhere: a train that comes back past a station is dropped.
        if (stops.size < 2 || names.toSet().size < names.size ||
            km(sLat, sLon, stops.last().getDouble("lat"), stops.last().getDouble("lon")) <= SAME_PLACE_KM) return null
        val origin = s.optJSONObject("tripFrom") ?: JSONObject()
        val depart = place.str("departure") ?: place.str("scheduledDeparture") ?: return null
        val arrive = stops.last().str("arrival") ?: stops.last().str("scheduled_arrival") ?: return null
        return JSONObject()
            .put("trip", s.getString("tripId"))
            .put("line", line(s))
            .put("operator", s.str("agencyName") ?: "")
            .put("mode", s.str("mode") ?: "")
            .put("headsign", s.str("headsign") ?: "")
            .put("origin", origin.str("name") ?: JSONObject.NULL)
            .put("starts_here", km(sLat, sLon, origin.optDouble("lat", 0.0), origin.optDouble("lon", 0.0)) <= SAME_PLACE_KM)
            .put("departure", depart)
            .put("scheduled_departure", place.str("scheduledDeparture") ?: depart)
            .put("track", place.str("track") ?: JSONObject.NULL)
            .put("realtime", s.optBoolean("realTime"))
            .put("cancelled", s.optBoolean("tripCancelled") || place.optBoolean("cancelled") || leg.optBoolean("cancelled"))
            .put("arrival", arrive)
            .put("minutes", minutes(depart, arrive))
            .put("stops", JSONArray(stops))
    }

    /** The trip's stops from this station on: the stop at the departure time we know, near where we asked. */
    private fun fromHere(leg: JSONObject, lat: Double, lon: Double, scheduled: String?): List<JSONObject> {
        val stops = listOf(leg.getJSONObject("from")) + objects(leg.optJSONArray("intermediateStops")) + leg.getJSONObject("to")
        var best: Int? = null
        for ((i, s) in stops.withIndex()) {
            val near = km(lat, lon, s.getDouble("lat"), s.getDouble("lon")) <= SAME_PLACE_KM
            if (near && scheduled != null && s.str("scheduledDeparture") == scheduled) { best = i; break }
            if (near && best == null) best = i
        }
        return best?.let { b -> stops.drop(b).map { place(it) } } ?: emptyList()
    }

    // --- one change, journeys --------------------------------------------------------

    /** The bigger places one change away that no direct train reaches, ranked by size and spread out. */
    suspend fun oneChange(stopId: String, at: Long?, minMinutes: Int, maxMinutes: Int = 300, count: Int = 15): List<Place> {
        val data = t.obj("/api/v6/one-to-all", mapOf("one" to stopId, "time" to at?.let { Instant.ofEpochMilli(it).toString() },
            "maxTravelTime" to maxMinutes, "maxTransfers" to 1, "transitModes" to REGIONAL), ttlSec = 600)
        val all = objects(data.optJSONArray("all"))
        val direct = all.filter { it.optInt("k") == 1 }.map { plain(it.getJSONObject("place").getString("name")) }.toSet()
        val candidates = all.filter { a ->
            val p = a.getJSONObject("place")
            a.optInt("k") == 2 && a.optInt("duration") >= minMinutes && plain(p.getString("name")) !in direct && modes(p).contains("REGIONAL_RAIL")
        }.sortedByDescending { it.getJSONObject("place").optDouble("importance", 0.0) }
        val picked = mutableListOf<Place>()
        for (a in candidates) {
            val p = a.getJSONObject("place")
            if (picked.any { km(p.getDouble("lat"), p.getDouble("lon"), it.lat, it.lon) < 15 }) continue
            picked += Place(p.getString("stopId"), p.getString("name"), p.getDouble("lat"), p.getDouble("lon"), a.getInt("duration"))
            if (picked.size >= count) break
        }
        return picked.sortedBy { it.minutes }
    }

    /** Journeys from one place to another: a stop id, or "lat,lon". */
    /**
     * Journeys from one place to another: a stop id, or "lat,lon". [regionalOnly]: regional
     * trains and the S-Bahn; else anything the Deutschlandticket covers ([LOCAL]: buses and
     * trams too, never an ICE or IC). [arriveBy]: [at] is when to be there by, and the
     * latest journeys that make it come back.
     */
    suspend fun plan(from: String, to: String, at: Long?, regionalOnly: Boolean = true, maxTransfers: Int? = 1, arriveBy: Boolean = false,
                     ttlSec: Int = 300): List<Journey> {
        val data = t.obj("/api/v6/plan", mapOf("fromPlace" to from, "toPlace" to to, "time" to at?.let { Instant.ofEpochMilli(it).toString() },
            "numItineraries" to 3, "transitModes" to if (regionalOnly) REGIONAL else LOCAL, "maxTransfers" to maxTransfers,
            "arriveBy" to if (arriveBy) "true" else null), ttlSec = ttlSec)
        return objects(data.optJSONArray("itineraries")).filter { it ->
            // A feed can file Flixtrain or a night train as regional: a journey on one isn't for the ticket.
            objects(it.getJSONArray("legs")).all { l -> l.str("mode") == "WALK" || dTicket(l.str("agencyName"), line(l)) }
        }.map { it ->
            Journey.parse(JSONObject().put("departure", it.getString("startTime")).put("arrival", it.getString("endTime"))
                .put("transfers", it.optInt("transfers")).put("legs", JSONArray(objects(it.getJSONArray("legs")).map { leg(it) })))
        }
    }

    /** How soon you can be at [station] from where you are ([lat], [lon], sent rounded to about 100 m), by anything. */
    suspend fun reach(lat: Double, lon: Double, station: String): Journey? =
        plan("${f3(lat)},${f3(lon)}", station, null, regionalOnly = false, maxTransfers = null).minByOrNull { it.arrival }

    /** When you'd be home turning back at [from] at [at]: any train, bus or tram, to the stop nearest home. */
    suspend fun homeBy(from: String, home: Home, at: Long): Journey? =
        plan(from, home.place, at, regionalOnly = false, maxTransfers = null, ttlSec = LONG_TTL).minByOrNull { it.arrival }

    /** A train's route along the rails, as Transitous has it: an encoded polyline and its precision. */
    suspend fun legGeometry(trip: String): Pair<String, Int>? {
        val g = t.obj("/api/v6/trip", mapOf("tripId" to trip), ttlSec = 60).optJSONArray("legs")?.optJSONObject(0)?.optJSONObject("legGeometry") ?: return null
        return g.optString("points").takeIf { it.isNotEmpty() }?.let { it to g.optInt("precision", 6) }
    }

    /**
     * The last way home from [from] tonight: the journeys that still get you to [home]'s
     * station by [by] (the small hours: the night's last trains), latest leaving last.
     */
    suspend fun lastHome(from: String, home: Home, by: Long): Journey? =
        plan(from, home.place, by, regionalOnly = false, maxTransfers = null, arriveBy = true).maxByOrNull { it.departure }

    /**
     * Everywhere you can still get back from to [to] (a stop) by [by], and the latest you
     * can leave each: by stop id, epoch ms. One search for the whole map (a day trip's way back).
     */
    suspend fun backBy(to: String, by: Long, maxMinutes: Int = 300): Map<String, Back> {
        val data = t.obj("/api/v6/one-to-all", mapOf("one" to to, "time" to Instant.ofEpochMilli(by).toString(), "arriveBy" to "true",
            "maxTravelTime" to maxMinutes, "maxTransfers" to 2, "transitModes" to LOCAL), ttlSec = 600)
        val out = HashMap<String, Back>()
        for (a in objects(data.optJSONArray("all"))) {
            val p = a.getJSONObject("place")
            val leave = p.str("departure")?.let { OffsetDateTime.parse(it).toInstant().toEpochMilli() } ?: continue
            out[p.getString("stopId")] = Back(p.getString("name"), p.getDouble("lat"), p.getDouble("lon"), leave, a.optInt("duration"))
        }
        return out
    }

    /** One train as it runs now: every stop with its live and planned times, and what's cancelled. */
    suspend fun live(trip: String): Live {
        val data = t.obj("/api/v6/trip", mapOf("tripId" to trip), ttlSec = 60)
        val leg = data.optJSONArray("legs")?.optJSONObject(0) ?: return Live(false, false, false, emptyList())
        val stops = (listOf(leg.getJSONObject("from")) + objects(leg.optJSONArray("intermediateStops")) + leg.getJSONObject("to")).map { place(it) }
        return Live.parse(JSONObject().put("found", true)
            .put("cancelled", leg.optBoolean("cancelled") || stops.all { it.optBoolean("cancelled") })
            .put("realtime", leg.optBoolean("realTime")).put("stops", JSONArray(stops)))
    }

    private fun leg(l: JSONObject): JSONObject {
        val walk = l.getString("mode") == "WALK"
        val stops = if (walk) listOf(l.getJSONObject("from"), l.getJSONObject("to"))
            else listOf(l.getJSONObject("from")) + objects(l.optJSONArray("intermediateStops")) + l.getJSONObject("to")
        return JSONObject().put("mode", l.getString("mode")).put("line", line(l).ifEmpty { null } ?: JSONObject.NULL)
            .put("operator", l.str("agencyName") ?: JSONObject.NULL).put("trip", l.str("tripId") ?: JSONObject.NULL)
            .put("headsign", l.str("headsign") ?: JSONObject.NULL)
            .put("departure", l.getString("startTime")).put("arrival", l.getString("endTime"))
            .put("realtime", l.optBoolean("realTime")).put("stops", JSONArray(stops.map { place(it) }))
    }

    companion object {
        /** What counts as a regional train: RE and RB are REGIONAL_RAIL, the S-Bahn SUBURBAN. */
        const val REGIONAL = "REGIONAL_RAIL,SUBURBAN"
        /** Everything the Deutschlandticket covers: local and regional transport, never long-distance trains or coaches. */
        const val LOCAL = "REGIONAL_FAST_RAIL,REGIONAL_RAIL,SUBURBAN,SUBWAY,TRAM,BUS,FERRY"
        val RADII_KM = listOf(3.0, 8.0, 20.0, 50.0)
        /**
         * How long a journey from a fixed time (home by, a way back) is kept: half an hour, on
         * disk too. Opening a train again, or the app, doesn't spend another search on it.
         */
        const val LONG_TTL = 1800
        /** The grid a station search's box is centred on: 0.02° (about 2 km north-south). */
        const val SNAP_DEG = 0.02
        /** Half a grid cell's diagonal and some: how far the box's centre can be from you. */
        const val SNAP_SLACK_KM = 1.5
        internal fun snap(d: Double) = Math.round(d / SNAP_DEG) * SNAP_DEG
        const val SAME_PLACE_KM = 0.5

        private fun f(d: Double) = "%.5f".format(Locale.ROOT, d)
        private fun f3(d: Double) = "%.3f".format(Locale.ROOT, d)

        /** A station's name without the decoration two feeds disagree on. */
        fun plain(name: String): String {
            var n = name.lowercase()
            n = n.replace(Regex("\\((berlin|tf|meckl|mark|pr)\\)"), " ")
            n = n.replace(Regex("\\b(s\\+u|s|u|bhf|bahnhof|hbf|hauptbahnhof)\\b"), " ")
            return n.replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim().split(Regex("\\s+")).joinToString(" ")
        }

        /** A station's name without its platform, which a stop found by name can carry ("Wismar Gl. 3" to "Wismar"). */
        fun stationName(name: String): String =
            name.replace(Regex("\\s*,?\\s+(Gl\\.|Gleis|Bstg\\.?|Bahnsteig|Steig)\\s*\\S+$", RegexOption.IGNORE_CASE), "").ifBlank { name }

        /** A platform's id to its station's ("…:900120003:1:50" to "…:900120003"), so the board has every platform. */
        fun stationId(stopId: String): String = Regex("^(de-(?:DELFI|VBB)_de:\\d+:\\d+).*$").replace(stopId, "$1")

        /**
         * A train's line as people say it: "RE3", not "RE3 (3350)". Transitous's display name
         * now carries the train number; its route's short name doesn't.
         */
        fun line(o: JSONObject): String =
            o.str("routeShortName") ?: o.str("displayName")?.replace(Regex("\\s*\\(\\d+\\)$"), "") ?: ""

        private fun german(id: String) = id.startsWith("de-VBB") || id.startsWith("de-DELFI")

        fun minutes(a: String, b: String): Int =
            ((OffsetDateTime.parse(b).toInstant().toEpochMilli() - OffsetDateTime.parse(a).toInstant().toEpochMilli()) / 60_000.0).roundToInt()

        private fun modes(o: JSONObject): List<String> = o.optJSONArray("modes")?.let { a -> (0 until a.length()).map { a.getString(it) } } ?: emptyList()

        private fun objects(a: JSONArray?): List<JSONObject> = if (a == null) emptyList() else (0 until a.length()).map { a.getJSONObject(it) }

        private fun JSONObject.str(key: String): String? = if (has(key) && !isNull(key)) optString(key).takeIf { it.isNotEmpty() } else null

        private fun place(p: JSONObject): JSONObject = JSONObject().put("id", p.str("stopId") ?: JSONObject.NULL).put("name", p.getString("name"))
            .put("lat", p.getDouble("lat")).put("lon", p.getDouble("lon"))
            .put("arrival", p.str("arrival") ?: JSONObject.NULL).put("departure", p.str("departure") ?: JSONObject.NULL)
            .put("scheduled_arrival", p.str("scheduledArrival") ?: JSONObject.NULL).put("scheduled_departure", p.str("scheduledDeparture") ?: JSONObject.NULL)
            .put("track", p.str("track") ?: JSONObject.NULL).put("cancelled", p.optBoolean("cancelled"))
    }
}

/** Where a day trip's way back starts: the latest you can leave [name] and still be back, and how long it takes. */
data class Back(val name: String, val lat: Double, val lon: Double, val leave: Long, val minutes: Int)

/** A place found by name for home: an address, a street or a stop. */
data class Spot(val name: String, val lat: Double, val lon: Double)
