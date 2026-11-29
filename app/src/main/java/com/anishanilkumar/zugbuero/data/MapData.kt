package com.anishanilkumar.zugbuero.data

import org.json.JSONArray
import org.json.JSONObject

/*
 * What the map shows, as GeoJSON for MapLibre: the places a board's trains reach
 * directly, and your rides (each track coloured by its signal, and where it ended).
 * Plain functions, no Android.
 */

/** A place one train from the board reaches: the quickest train there, and how long it takes. */
data class Reachable(val name: String, val lat: Double, val lon: Double, val minutes: Int, val train: Departure)

/**
 * Every stop the board's trains reach in [minMinutes] or more, not only where they
 * end: one dot each (by name), with the quickest train. Cancelled trains and stops
 * are left out.
 */
fun reachable(trains: List<Departure>, minMinutes: Int): List<Reachable> {
    val best = mutableMapOf<String, Reachable>()
    for (d in trains) {
        if (d.cancelled) continue
        for (s in d.stops.drop(1)) {
            if (s.cancelled) continue
            val at = s.arrival ?: s.departure ?: continue
            val minutes = ((at - d.departure) / 60_000).toInt()
            if (minutes < minMinutes) continue
            val key = shortName(s.name).lowercase()
            val have = best[key]
            if (have == null || minutes < have.minutes) best[key] = Reachable(s.name, s.lat, s.lon, minutes, d)
        }
    }
    return best.values.sortedBy { it.minutes }
}

/** Colours for the map's features, as "#rrggbb". */
data class MapColors(val good: String, val weak: String, val dead: String, val dot: String, val end: String, val from: String = "#E8F1F8")

private fun point(lat: Double, lon: Double, props: JSONObject) = JSONObject().put("type", "Feature")
    .put("geometry", JSONObject().put("type", "Point").put("coordinates", JSONArray().put(lon).put(lat)))
    .put("properties", props)

private fun line(points: List<Signal>, props: JSONObject) = JSONObject().put("type", "Feature")
    .put("geometry", JSONObject().put("type", "LineString")
        .put("coordinates", JSONArray(points.map { JSONArray().put(it.lon).put(it.lat) })))
    .put("properties", props)

private fun collection(features: List<JSONObject>) = JSONObject().put("type", "FeatureCollection").put("features", JSONArray(features)).toString()

/**
 * The board's places as dots, each labelled with its name and ride length; `id` is
 * the index in [places]. The station they're from is a dot too, with the id "from".
 */
fun reachableGeoJson(places: List<Reachable>, colors: MapColors, from: Station? = null): String = collection(places.mapIndexed { i, r ->
    point(r.lat, r.lon, JSONObject().put("id", i.toString()).put("label", "${shortName(r.name)} · ${duration(r.minutes)}").put("color", colors.dot))
} + listOfNotNull(from?.let { point(it.lat, it.lon, JSONObject().put("id", "from").put("label", shortName(it.name)).put("color", colors.from)) }))

/**
 * Your rides: each track as stretches of one signal kind (good, one bar, none), and a
 * dot where each ride ended; `id` of a dot is the ride's. A gap of more than three
 * minutes between readings (the phone asleep) breaks the line.
 */
fun ridesGeoJson(rides: List<Ride>, colors: MapColors): String {
    val features = mutableListOf<JSONObject>()
    for (r in rides) {
        if (r.deleted) continue
        var run = mutableListOf<Signal>()
        var kind = -1
        fun close() {
            if (run.size >= 2) features += line(run, JSONObject().put("color", when (kind) { 0 -> colors.dead; 1 -> colors.weak; else -> colors.good }))
        }
        for (s in r.track) {
            val k = when { s.dead -> 0; s.level == 1 -> 1; else -> 2 }
            val gap = run.isNotEmpty() && s.at - run.last().at > 3 * 60_000L
            // A stretch has the kind of the reading it starts at, as on the ride's strip.
            if (gap) { close(); run = mutableListOf(s) }
            else if (k != kind && run.isNotEmpty()) { run += s; close(); run = mutableListOf(s) }
            else run += s
            kind = k
        }
        close()
        val end = r.train.end
        features += point(end.lat, end.lon, JSONObject().put("id", r.id).put("label", shortName(end.name)).put("color", colors.end))
    }
    return collection(features)
}

/** The points a view should take in: [lat, lon] pairs. */
fun reachableBounds(places: List<Reachable>, from: Station?): List<Pair<Double, Double>> =
    places.map { it.lat to it.lon } + listOfNotNull(from?.let { it.lat to it.lon })

fun ridesBounds(rides: List<Ride>): List<Pair<Double, Double>> =
    rides.filter { !it.deleted }.flatMap { r -> r.track.map { it.lat to it.lon } + r.train.stops.let { listOf(it.first(), it.last()) }.map { it.lat to it.lon } }
