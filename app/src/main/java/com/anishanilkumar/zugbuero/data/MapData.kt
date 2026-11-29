package com.anishanilkumar.zugbuero.data

import org.json.JSONArray
import org.json.JSONObject

/*
 * What the map shows, as GeoJSON for MapLibre: where a board's trains end, and
 * your rides (each track coloured by its signal, and where it ended).
 * Plain functions, no Android.
 */

/**
 * A dot on the map: where one of the board's trains ends, or ([nearHome]) the stop
 * where it comes nearest your home. The quickest train there, and how long it takes.
 */
data class Reachable(val name: String, val lat: Double, val lon: Double, val minutes: Int, val train: Departure,
                     val nearHome: Boolean = false)

/** A stop counts as near home within this distance: a short ride or a walk on from there. */
const val NEAR_HOME_KM = 20.0

/**
 * Where the board's trains end (a shortened train where it really stops), those
 * [minMinutes] or longer: one dot each (by name), with the quickest train. Not every
 * stop on the way: the ends are what you choose a train by, and the map stays clear.
 *
 * With [home] (lat, lon) set, also each train's stop nearest home, when it comes
 * within [NEAR_HOME_KM] and nearer than where you board: through Berlin Hbf and then
 * Südkreuz, Südkreuz if that's nearer your home; through Hbf alone, Hbf. Not where it
 * ends anyway (that dot is there already). Cancelled trains and stops are left out.
 */
fun reachable(trains: List<Departure>, minMinutes: Int, home: Pair<Double, Double>? = null): List<Reachable> {
    val best = mutableMapOf<String, Reachable>()
    val near = mutableMapOf<String, Reachable>()
    fun minutes(d: Departure, s: Stop) = ((s.arrival ?: s.departure ?: d.departure) - d.departure).div(60_000).toInt()
    for (d in trains) {
        if (d.cancelled) continue
        val end = d.endsEarlyAt ?: d.stops.lastOrNull { !it.cancelled } ?: continue
        if (end === d.stops.first()) continue
        if (end.arrival != null || end.departure != null) {
            val m = minutes(d, end)
            val key = shortName(end.name).lowercase()
            if (m >= minMinutes && (best[key]?.minutes ?: Int.MAX_VALUE) > m) best[key] = Reachable(end.name, end.lat, end.lon, m, d)
        }
        if (home == null) continue
        val (hLat, hLon) = home
        val from = km(d.stops.first().lat, d.stops.first().lon, hLat, hLon)
        val upTo = d.stops.indexOf(end)
        val s = d.stops.subList(1, upTo).filter { !it.cancelled }.minByOrNull { km(it.lat, it.lon, hLat, hLon) } ?: continue
        val k = km(s.lat, s.lon, hLat, hLon)
        if (k > NEAR_HOME_KM || k >= from) continue
        val m = minutes(d, s)
        val key = shortName(s.name).lowercase()
        if ((near[key]?.minutes ?: Int.MAX_VALUE) > m) near[key] = Reachable(s.name, s.lat, s.lon, m, d, nearHome = true)
    }
    return best.values.sortedBy { it.minutes } + near.filterKeys { it !in best }.values.sortedBy { it.minutes }
}

/** Colours for the map's features, as "#rrggbb". */
data class MapColors(val good: String, val weak: String, val dead: String, val dot: String, val end: String, val from: String = "#E8F1F8",
                     /** A ride's route where no signal was read near. */
                     val unknown: String = "#55647A")

private fun point(lat: Double, lon: Double, props: JSONObject) = JSONObject().put("type", "Feature")
    .put("geometry", JSONObject().put("type", "Point").put("coordinates", JSONArray().put(lon).put(lat)))
    .put("properties", props)

private fun collection(features: List<JSONObject>) = JSONObject().put("type", "FeatureCollection").put("features", JSONArray(features)).toString()

/**
 * The board's places as dots, each labelled with its name and ride length (a stop
 * near home in the rides' end colour, marked [homeWord]); `id` is the index in [places]. The station they're from is a dot too, with the id "from".
 */
fun reachableGeoJson(places: List<Reachable>, colors: MapColors, from: Station? = null, homeWord: String = "home"): String = collection(places.mapIndexed { i, r ->
    val label = "${shortName(r.name)} · ${duration(r.minutes)}" + if (r.nearHome) " · $homeWord" else ""
    point(r.lat, r.lon, JSONObject().put("id", i.toString()).put("label", label).put("color", if (r.nearHome) colors.end else colors.dot))
} + listOfNotNull(from?.let { point(it.lat, it.lon, JSONObject().put("id", "from").put("label", shortName(it.name)).put("color", colors.from)) }))

/**
 * Your rides: each as stretches of one signal kind (good, one bar, none), and a dot
 * where each ride ended; `id` of a dot is the ride's. A ride with its route ([Ride.shape])
 * is drawn along the rails, each stretch coloured by the reading nearest it, and in
 * [MapColors.unknown] where nothing was read near. One without is drawn from its fixes,
 * cleaned of the jumps (cleanTrack); there a gap of more than three minutes between
 * readings (the phone asleep) breaks the line.
 */
fun ridesGeoJson(rides: List<Ride>, colors: MapColors): String {
    val features = mutableListOf<JSONObject>()
    fun color(kind: Int) = when (kind) { 0 -> colors.dead; 1 -> colors.weak; 2 -> colors.good; else -> colors.unknown }
    fun stretch(points: List<LatLon>, kind: Int) {
        if (points.size >= 2) features += JSONObject().put("type", "Feature")
            .put("geometry", JSONObject().put("type", "LineString").put("coordinates", JSONArray(points.map { JSONArray().put(it.second).put(it.first) })))
            .put("properties", JSONObject().put("color", color(kind)))
    }
    for (r in rides) {
        if (r.deleted) continue
        if (r.shape.size >= 2) {
            val kinds = kindsAlong(r.shape, r.track)
            var run = mutableListOf(r.shape[0]); var kind = kinds[0]
            for (i in 1 until r.shape.size) {
                run += r.shape[i]
                // A stretch has the kind of the point it starts at; the next one starts where this ends, so the line is unbroken.
                if (kinds[i] != kind) { stretch(run, kind); run = mutableListOf(r.shape[i]); kind = kinds[i] }
            }
            stretch(run, kind)
        } else {
            var run = mutableListOf<Signal>()
            var kind = -1
            fun close() = stretch(run.map { it.lat to it.lon }, kind)
            for (s in cleanTrack(r.track)) {
                val k = kindOf(s)
                val gap = run.isNotEmpty() && s.at - run.last().at > 3 * 60_000L
                // A stretch has the kind of the reading it starts at, as on the ride's strip.
                if (gap) { close(); run = mutableListOf(s) }
                else if (k != kind && run.isNotEmpty()) { run += s; close(); run = mutableListOf(s) }
                else run += s
                kind = k
            }
            close()
        }
        val end = r.train.end
        features += point(end.lat, end.lon, JSONObject().put("id", r.id).put("label", shortName(end.name)).put("color", colors.end))
    }
    return collection(features)
}

/** The points a view should take in: [lat, lon] pairs. */
fun reachableBounds(places: List<Reachable>, from: Station?): List<Pair<Double, Double>> =
    places.map { it.lat to it.lon } + listOfNotNull(from?.let { it.lat to it.lon })

fun ridesBounds(rides: List<Ride>): List<Pair<Double, Double>> =
    rides.filter { !it.deleted }.flatMap { r -> r.shape.ifEmpty { cleanTrack(r.track).map { it.lat to it.lon } } + r.train.stops.let { listOf(it.first(), it.last()) }.map { it.lat to it.lon } }
