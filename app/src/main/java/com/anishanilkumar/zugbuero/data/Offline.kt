package com.anishanilkumar.zugbuero.data

import android.database.sqlite.SQLiteDatabase
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * The timetable kept on the phone: Berlin-Brandenburg's trains (RE, RB, FEX, S),
 * from VBB's open data, built weekly by the repo's GitHub Actions job (tools/offline.py,
 * which has the schema). Searched here when there's no signal, giving the same [Board] the
 * online search would (Search.kt), without live times. Its stations' ids are VBB's; Transitous knows
 * them as "de-VBB_<id>", so a station found offline is searched online the same.
 */
class Offline(val file: File) {
    private val zone = ZoneId.of("Europe/Berlin")
    private val ymd = DateTimeFormatter.BASIC_ISO_DATE

    val present get() = file.exists() && file.length() > 0

    private fun <T> read(block: (SQLiteDatabase) -> T): T {
        val db = SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READONLY)
        return try { block(db) } finally { db.close() }
    }

    /** What the file says about itself: built, valid_from, valid_to, source. */
    fun meta(): Map<String, String> = if (!present) emptyMap() else read { db ->
        db.rawQuery("SELECT key, value FROM meta", null).use { c ->
            buildMap { while (c.moveToNext()) put(c.getString(0), c.getString(1)) }
        }
    }

    /** The nearest stations with RE or RB trains. */
    fun stations(lat: Double, lon: Double, count: Int = 3): List<Station> = if (!present) emptyList() else read { db ->
        val box = 0.6   // about 50 km: the region is small, the stations few
        db.rawQuery(
            """SELECT DISTINCT s.id, s.name, s.lat, s.lon FROM stations s
               JOIN times t ON t.station = s.num JOIN trips r ON r.id = t.trip JOIN lines l ON l.id = r.line
               WHERE l.mode = 'REGIONAL_RAIL' AND s.lat BETWEEN ? AND ? AND s.lon BETWEEN ? AND ?""",
            arrayOf("${lat - box}", "${lat + box}", "${lon - box}", "${lon + box}"),
        ).use { c ->
            buildList { while (c.moveToNext()) add(Station(ONLINE_PREFIX + c.getString(0), c.getString(1), c.getDouble(2), c.getDouble(3))) }
        }.map { it.copy(km = Math.round(km(lat, lon, it.lat, it.lon) * 100) / 100.0) }.sortedBy { it.km }.take(count)
    }

    /** Stations with RE or RB trains whose name has every word of [q] ("gesund", "frankfurt oder"). */
    fun find(q: String, count: Int = 8): List<Station> {
        val words = q.lowercase().split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotBlank() }
        if (!present || words.isEmpty()) return emptyList()
        return read { db ->
            db.rawQuery(
                """SELECT DISTINCT s.id, s.name, s.lat, s.lon FROM stations s
                   JOIN times t ON t.station = s.num JOIN trips r ON r.id = t.trip JOIN lines l ON l.id = r.line
                   WHERE l.mode = 'REGIONAL_RAIL' AND """ + words.joinToString(" AND ") { "lower(s.name) LIKE ?" },
                words.map { "%$it%" }.toTypedArray(),
            ).use { c ->
                buildList { while (c.moveToNext()) add(Station(ONLINE_PREFIX + c.getString(0), c.getString(1), c.getDouble(2), c.getDouble(3))) }
            }.sortedBy { it.name.length }
                // One station once, though an older timetable may have it under several ids.
                .fold(mutableListOf<Station>()) { out, s -> out.apply { if (none { it.name == s.name && km(it.lat, it.lon, s.lat, s.lon) <= 0.5 }) add(s) } }
                .take(count)
        }
    }

    /** The station with this id (online or VBB's own), if the timetable has it. */
    private fun num(db: SQLiteDatabase, id: String): Pair<Int, Station>? =
        db.rawQuery("SELECT num, id, name, lat, lon FROM stations WHERE id = ?", arrayOf(vbbId(id))).use { c ->
            if (c.moveToFirst()) c.getInt(0) to Station(ONLINE_PREFIX + c.getString(1), c.getString(2), c.getDouble(3), c.getDouble(4)) else null
        }

    /** The network map (tools/coverage.py) around [shape]: cells with 0 or 1 networks, by [cellKey]; empty without it. */
    fun coverage(shape: List<LatLon>): Map<Long, Int> = if (!present || shape.isEmpty()) emptyMap() else runCatching {
        read { db ->
            val cells = shape.map { gridCell(it.first, it.second) }
            val ns = cells.map { (it / 100_000L).toInt() }; val es = cells.map { (it % 100_000L).toInt() }
            db.rawQuery("SELECT n, e, nets FROM coverage WHERE n BETWEEN ? AND ? AND e BETWEEN ? AND ?",
                arrayOf("${ns.min() - 1}", "${ns.max() + 1}", "${es.min() - 1}", "${es.max() + 1}")).use { c ->
                buildMap { while (c.moveToNext()) put(cellKey(c.getInt(0), c.getInt(1)), c.getInt(2)) }
            }
        }
    }.getOrDefault(emptyMap())

    /** Whether the file has the network map (older ones don't). */
    fun hasCoverage(): Boolean = present && runCatching {
        read { db -> db.rawQuery("SELECT 1 FROM sqlite_master WHERE name = 'coverage'", null).use { it.moveToFirst() } }
    }.getOrDefault(false)

    fun has(stationId: String): Boolean = present && read { db -> num(db, stationId) != null }

    /**
     * The next [count] RE and RB from [stationId] after [at] (and the S-Bahn over
     * the same time), those of [minMinutes] or longer, as the online board.
     */
    fun departures(stationId: String, at: Long, minMinutes: Int = 60, count: Int = 30): Board? = if (!present) null else read { db ->
        val (num, station) = num(db, stationId) ?: return@read null
        val day = Instant.ofEpochMilli(at).atZone(zone).toLocalDate()
        val rows = mutableListOf<Row>()
        // Yesterday's service day too: a train at 00:30 can be yesterday's 24:30.
        for (d in listOf(day.minusDays(1), day)) {
            val services = active(db, d)
            if (services.isEmpty()) continue
            val midnight = d.atStartOfDay(zone).toInstant().toEpochMilli()
            val from = ((at - midnight) / 1000).toInt()
            db.rawQuery(
                """SELECT t.trip, t.seq, t.dep, r.service, r.headsign, l.line, l.operator, l.mode FROM times t
                   JOIN trips r ON r.id = t.trip JOIN lines l ON l.id = r.line
                   WHERE t.station = ? AND t.dep >= ? AND t.dep < ? ORDER BY t.dep""",
                arrayOf("$num", "$from", "${from + 6 * 3600}"),
            ).use { c ->
                while (c.moveToNext()) {
                    if (c.getInt(3) !in services) continue
                    rows += Row(c.getInt(0), c.getInt(1), midnight + c.getInt(2) * 1000L, midnight, c.getString(4), c.getString(5), c.getString(6), c.getString(7))
                }
            }
        }
        rows.sortBy { it.departs }
        val trains = rows.filter { it.mode == "REGIONAL_RAIL" }.take(count)
        val until = trains.lastOrNull()?.departs
        val chosen = trains + rows.filter { it.mode == "SUBURBAN" && (until == null || it.departs <= until) }
        val out = chosen.filter { onBoard(it.mode, it.operator, it.line, station.lat, station.lon) }
            .mapNotNull { r -> departure(db, r, station) }.sortedBy { it.departure }
        val loops = out.filter { d -> d.stops.map { it.name }.toSet().size < d.stops.size }
        val kept = out - loops.toSet()
        Board(station, kept.filter { it.minutes >= minMinutes }, kept.count { it.minutes < minMinutes }, until?.plus(60_000),
            System.currentTimeMillis(), offline = true)
    }

    /**
     * The first direct train from near ([fromLat], [fromLon]) to near ([toLat], [toLon]) leaving
     * at [after] or later (within four hours), as a one-train journey; null when the timetable
     * has none. For the way back without signal, or with today's searches used up.
     */
    fun direct(fromLat: Double, fromLon: Double, toLat: Double, toLon: Double, after: Long): Journey? = if (!present) null else read { db ->
        val a = near(db, fromLat, fromLon)
        val b = near(db, toLat, toLon)
        if (a.isEmpty() || b.isEmpty() || a.keys.any { it in b }) return@read null
        val day = Instant.ofEpochMilli(after).atZone(zone).toLocalDate()
        var best: Journey? = null
        for (d in listOf(day.minusDays(1), day)) {
            val services = active(db, d)
            if (services.isEmpty()) continue
            val midnight = d.atStartOfDay(zone).toInstant().toEpochMilli()
            val from = ((after - midnight) / 1000).toInt()
            db.rawQuery(
                """SELECT x.station, x.dep, y.station, y.arr, r.service, r.headsign, l.line, l.operator, l.mode, x.trip FROM times x
                   JOIN times y ON y.trip = x.trip AND y.seq > x.seq JOIN trips r ON r.id = x.trip JOIN lines l ON l.id = r.line
                   WHERE x.station IN (${a.keys.joinToString(",")}) AND y.station IN (${b.keys.joinToString(",")})
                     AND x.dep >= ? AND x.dep < ? ORDER BY y.arr""",
                arrayOf("$from", "${from + 4 * 3600}"),
            ).use { c ->
                while (c.moveToNext()) {
                    if (c.getInt(4) !in services || !dTicket(c.getString(7), c.getString(6))) continue
                    val dep = midnight + c.getInt(1) * 1000L
                    val arr = midnight + c.getInt(3) * 1000L
                    if (best != null && best!!.arrival <= arr) break
                    val s1 = a.getValue(c.getInt(0)); val s2 = b.getValue(c.getInt(2))
                    best = Journey(dep, arr, 0, listOf(Leg(c.getString(8), c.getString(6), c.getString(7), "offline:${c.getInt(9)}:$midnight",
                        c.getString(5), dep, arr, listOf(Stop(s1.id, s1.name, s1.lat, s1.lon, null, dep), Stop(s2.id, s2.name, s2.lat, s2.lon, arr, null)))))
                    break
                }
            }
        }
        best
    }

    /** The timetable's stations within half a km of a place, by their number. */
    private fun near(db: SQLiteDatabase, lat: Double, lon: Double): Map<Int, Station> {
        val box = 0.01
        return db.rawQuery("SELECT num, id, name, lat, lon FROM stations WHERE lat BETWEEN ? AND ? AND lon BETWEEN ? AND ?",
            arrayOf("${lat - box}", "${lat + box}", "${lon - box}", "${lon + box}")).use { c ->
            buildMap {
                while (c.moveToNext()) if (km(lat, lon, c.getDouble(3), c.getDouble(4)) <= 0.5)
                    put(c.getInt(0), Station(ONLINE_PREFIX + c.getString(1), c.getString(2), c.getDouble(3), c.getDouble(4)))
            }
        }
    }

    private data class Row(val trip: Int, val seq: Int, val departs: Long, val midnight: Long, val headsign: String,
                           val line: String, val operator: String, val mode: String)

    private fun departure(db: SQLiteDatabase, r: Row, station: Station): Departure? {
        val stops = mutableListOf<Stop>()
        var first = Int.MAX_VALUE
        var origin: String? = null
        db.rawQuery(
            """SELECT t.seq, t.arr, t.dep, s.id, s.name, s.lat, s.lon FROM times t JOIN stations s ON s.num = t.station
               WHERE t.trip = ? ORDER BY t.seq""",
            arrayOf("${r.trip}"),
        ).use { c ->
            while (c.moveToNext()) {
                val seq = c.getInt(0)
                if (seq < first) { first = seq; origin = c.getString(4) }
                if (seq < r.seq) continue
                stops += Stop(ONLINE_PREFIX + c.getString(3), c.getString(4), c.getDouble(5), c.getDouble(6),
                    if (seq == r.seq) null else r.midnight + c.getInt(1) * 1000L,
                    r.midnight + c.getInt(2) * 1000L)
            }
        }
        if (stops.size < 2) return null
        val last = stops.last().let { it.copy(departure = null) }
        stops[stops.size - 1] = last
        return Departure(
            trip = "offline:${r.trip}:${r.midnight}", line = r.line, operator = r.operator, mode = r.mode,
            headsign = r.headsign.ifBlank { last.name }, origin = origin, startsHere = first == r.seq,
            departure = r.departs, scheduledDeparture = r.departs, track = null, realtime = false,
            arrival = last.arrival ?: r.departs, stops = stops, offline = true,
        )
    }

    /** The services running on [day]: by weekday within their dates, then the exceptions. */
    private fun active(db: SQLiteDatabase, day: LocalDate): Set<Int> {
        val d = day.format(ymd)
        val bit = 1 shl (day.dayOfWeek.value - 1)
        val on = mutableSetOf<Int>()
        db.rawQuery("""SELECT id FROM services WHERE start <= ? AND "end" >= ? AND (days & ?) != 0""", arrayOf(d, d, "$bit")).use { c ->
            while (c.moveToNext()) on += c.getInt(0)
        }
        db.rawQuery("SELECT service, added FROM exceptions WHERE date = ?", arrayOf(d)).use { c ->
            while (c.moveToNext()) if (c.getInt(1) == 1) on += c.getInt(0) else on -= c.getInt(0)
        }
        return on
    }

    companion object {
        const val ONLINE_PREFIX = "de-VBB_"
        fun vbbId(id: String) = id.removePrefix(ONLINE_PREFIX).removePrefix("de-DELFI_")
    }
}
