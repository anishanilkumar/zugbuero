package com.anishanilkumar.zugbuero

import android.database.sqlite.SQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import com.anishanilkumar.zugbuero.data.*
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.time.LocalDate
import java.time.ZoneId

/** The logic, as in RE (Friday's RE tests, ported): the marks, the rides' JSON, the offline timetable, delay notices, the map's data. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LogicTest {
    private val berlin = ZoneId.of("Europe/Berlin")
    private val borders by lazy { Borders.parse(JSONObject(File("src/main/assets/borders.json").readText())) }
    private val table by lazy { parsePlugTable(JSONObject(File("src/main/assets/plugs.json").readText())) }

    private fun stop(name: String, lat: Double, lon: Double, t: Long) = Stop(null, name, lat, lon, t, t)

    private val t0 = 1_795_000_000_000L
    private val re1 = Departure(
        trip = "T1", line = "RE1", operator = "ODEG Ostdeutsche Eisenbahn GmbH", mode = "REGIONAL_RAIL", headsign = "Frankfurt (Oder)",
        origin = "Brandenburg Hbf", startsHere = false, departure = t0, scheduledDeparture = t0, track = "3", realtime = true,
        arrival = t0 + 70 * 60_000,
        stops = listOf(stop("S Ostkreuz Bhf (Berlin)", 52.5029, 13.4686, t0), stop("Erkner, Bahnhof", 52.4227, 13.7525, t0 + 20 * 60_000),
            stop("Fürstenwalde (Spree), Bahnhof", 52.3626, 14.0632, t0 + 35 * 60_000), stop("Frankfurt (Oder), Bahnhof", 52.3367, 14.5470, t0 + 70 * 60_000)),
    )

    private fun ride(d: Departure = re1, at: Long = t0, plugs: Boolean? = null, crowding: Crowding? = null, track: List<Signal> = emptyList()) =
        Ride("r-$at", at, d, at, at + 3_600_000, crowding, plugs, "", track)

    // --- marks, JSON, offline, delays, the map ---

    @Test fun plugsFromYourRidesOverTheTable() {
        assertEquals(Plugs("yes", PlugSource.Table, trains = table[0].trains), plugs(re1, emptyList(), table))
        val mine = plugs(re1, listOf(ride(plugs = false, at = t0), ride(plugs = false, at = t0 + 1)), table)
        assertEquals("no", mine.value); assertEquals(PlugSource.Rides, mine.source); assertEquals(2, mine.rides)
        val mixed = plugs(re1, listOf(ride(plugs = true, at = t0), ride(plugs = false, at = t0 + 1), ride(plugs = false, at = t0 + 2)), table)
        assertEquals("some", mixed.value)
        // Another line's answers don't count.
        assertEquals(PlugSource.Table, plugs(re1, listOf(ride(re1.copy(line = "RE8"), plugs = false)), table).source)
        assertEquals(PlugSource.Unknown, plugs(re1.copy(operator = "Hanseatische Eisenbahn"), emptyList(), table).source)
        // "DB Regio AG" (one feed) is the same company as the table's "DB Regio AG Nordost".
        assertEquals("some", plugs(re1.copy(operator = "DB Regio AG Nordost", line = "RE2"), emptyList(), table).value)
    }

    @Test fun crowdingIsTheNewestRideAndTheWorst() {
        val c = crowding(re1, listOf(ride(at = t0, crowding = Crowding.Full), ride(at = t0 + 10, crowding = Crowding.Low)))!!
        assertEquals(Crowding.Low, c.latest); assertEquals(Crowding.Full, c.worst); assertEquals(2, c.rides)
        assertNull(crowding(re1, listOf(ride())))
    }

    @Test fun deadSpotsOfTwoMinutesOrMoreBetweenStops() {
        fun at(min: Int, lat: Double, lon: Double, level: Int) = Signal(t0 + min * 60_000L, lat, lon, level, "LTE")
        val track = buildList {
            for (m in 0..10) add(at(m, 52.50, 13.47 + m * 0.03, 3))
            for (m in 11..16) add(at(m, 52.40, 13.80 + (m - 11) * 0.04, 0))     // dead near Erkner..Fürstenwalde
            for (m in 17..20) add(at(m, 52.36, 14.06, 4))
            add(at(21, 52.36, 14.10, -1))                                         // one blip: not a spot
            for (m in 22..30) add(at(m, 52.34, 14.3 + (m - 22) * 0.03, 2))
        }
        val spots = deadSpots(ride(track = track))
        assertEquals(1, spots.size)
        assertEquals("Erkner, Bahnhof", spots[0].from)
        assertEquals(5, spots[0].minutes)
        assertEquals(5, signal(re1, listOf(ride(track = track)))!!.minutes)
        val s = strip(track)
        assertEquals(1f, s.sumOf { it.share.toDouble() }.toFloat(), 0.001f)
        assertTrue(s.any { it.kind == 0 })
    }

    @Test fun passportNearAndAcross() {
        val near = passport(re1.stops, borders)!!
        assertEquals("Poland", near.country); assertFalse(near.crosses); assertTrue(near.km < 3)
        val berlin = passport(re1.stops.take(2), borders)
        assertNull(berlin)
        val szczecin = passport(re1.stops + stop("Szczecin Główny", 53.4183, 14.5502, t0 + 9e6.toLong()), borders)!!
        assertTrue(szczecin.crosses); assertEquals("Poland", szczecin.country)
        // The coast isn't a border.
        assertNull(passportNear(54.0924, 12.1290, borders))                       // Rostock
        assertEquals("Czech Republic", passportNear(50.9171, 14.0624, borders)!!.country)   // Bad Schandau
    }

    @Test fun wordsForTheList() {
        assertEquals("45 min", duration(45)); assertEquals("2 h", duration(120)); assertEquals("3 h 05", duration(185))
        assertEquals("Ostkreuz", shortName("S Ostkreuz Bhf (Berlin)"))
        assertEquals("Lübbenau", shortName("Lübbenau, Bahnhof"))
        assertEquals("Frankfurt (Oder)", shortName("Frankfurt (Oder), Bahnhof"))
        assertEquals("Schwerin Hauptbahnhof", shortName("Schwerin Hauptbahnhof"))
    }

    @Test fun aRideRoundTrips() {
        val r = ride(plugs = true, crowding = Crowding.High, track = listOf(Signal(t0, 52.5, 13.4, 3, "5G"))).copy(note = "Table seat")
        assertEquals(r, Ride.parse(JSONObject(r.toJson().toString())))
    }

    @Test fun theServersDepartureParses() {
        val o = JSONObject("""{"trip":"20261129_10:07_de-DELFI_1","line":"RE20","operator":"DB Regio AG Nordost","mode":"REGIONAL_RAIL",
            "headsign":"Lübbenau","origin":"S+U Berlin Hauptbahnhof","starts_here":true,"departure":"2026-11-29T09:07:00Z",
            "scheduled_departure":"2026-11-29T09:05:00Z","track":"14","realtime":true,"cancelled":false,"arrival":"2026-11-29T10:22:00Z","minutes":75,
            "stops":[{"id":"a","name":"S+U Berlin Hauptbahnhof","lat":52.52,"lon":13.37,"arrival":null,"departure":"2026-11-29T09:07:00Z",
                      "scheduled_arrival":null,"scheduled_departure":"2026-11-29T09:05:00Z","track":"14"},
                     {"id":"b","name":"Lübbenau, Bahnhof","lat":51.86,"lon":13.97,"arrival":null,"departure":null,
                      "scheduled_arrival":"2026-11-29T10:22:00Z","scheduled_departure":null,"track":null}]}""")
        val d = Departure.parse(o)
        assertTrue(d.startsHere); assertEquals(75, d.minutes); assertEquals(2, d.delayMinutes)
        assertEquals(d.arrival, d.stops.last().arrival)       // scheduled when there's no live time
        assertEquals(d, Departure.parse(JSONObject(d.toJson().toString())))
    }

    @Test fun offlineBoardLikeTheServers() {
        val o = Offline(timetable())
        val b = o.departures("de-VBB_de:1:1", ms("2026-12-01", 9, 30))!!     // a Tuesday
        assertTrue(b.offline)
        assertEquals(listOf("RE9"), b.departures.map { it.line })
        val d = b.departures.single()
        assertTrue(d.startsHere); assertEquals(90, d.minutes); assertEquals("C, Bahnhof", d.end.name)
        assertEquals("de-VBB_de:1:3", d.end.id)
        assertEquals(1, b.shorter)           // the RB; the S-Bahn loop isn't counted at all
        assertEquals(2, o.departures("de-VBB_de:1:1", ms("2026-12-01", 9, 30), minMinutes = 0)!!.departures.size)
        // Saturday: no RB (weekdays only); Christmas: no RE.
        assertEquals(0, o.departures("de-VBB_de:1:1", ms("2026-12-05", 9, 30))!!.shorter)
        assertTrue(o.departures("de-VBB_de:1:1", ms("2026-12-25", 9, 30))!!.departures.isEmpty())
        // The online id of another feed finds it too.
        assertNotNull(o.departures("de-DELFI_de:1:1", ms("2026-12-01", 9, 30)))
    }

    @Test fun offlineAfterMidnightIsYesterdaysService() {
        val o = Offline(timetable())
        val b = o.departures("de-VBB_de:1:1", ms("2026-12-02", 0, 15))!!
        val d = b.departures.single()
        assertEquals(ms("2026-12-02", 0, 30), d.departure)
        assertFalse(d.startsHere)
        assertEquals("B", d.origin)
    }

    @Test fun offlineNearestStations() {
        val o = Offline(timetable())
        assertEquals(listOf("A Hbf", "D", "B"), o.stations(52.49, 13.41).map { it.name })   // C is regional too, but further
    }

    @Test fun offlineFindByName() {
        val o = Offline(timetable())
        assertEquals(listOf("A Hbf"), o.find("a hbf").map { it.name })
        assertEquals(listOf("C, Bahnhof"), o.find("C bahn").map { it.name })
        assertTrue(o.find("nowhere").isEmpty())
    }

    @Test fun lateIsToldOnceAndAgainWhenLater() {
        val before = t0 - 10 * 60_000
        // Before boarding: the departure from your stop counts.
        assertNull(alertFor(re1, live(depLate = 20, arrLate = 40), 30, emptySet(), now = before))
        val a = alertFor(re1, live(depLate = 31, arrLate = 31), 30, emptySet(), now = before)!!
        assertEquals("late:0", a.key); assertEquals(Alert.Kind.LateLeaving, a.kind); assertEquals(31, a.minutes); assertEquals("Frankfurt (Oder)", a.to)
        assertNull(alertFor(re1, live(depLate = 40, arrLate = 40), 30, setOf("late:0"), now = before))
        assertEquals("late:1", alertFor(re1, live(depLate = 46, arrLate = 46), 30, setOf("late:0"), now = before)!!.key)
        // On board: the arrival at the end of your ride.
        val on = alertFor(re1, live(depLate = 0, arrLate = 35), 30, emptySet(), now = t0 + 60_000)!!
        assertEquals(Alert.Kind.LateArriving, on.kind); assertEquals(35, on.minutes)
    }

    @Test fun cancelledAndEndingEarlyAreTold() {
        assertEquals("cancelled", alertFor(re1, live(0, 0, cancelled = true), 30, emptySet(), now = t0)!!.key)
        val short = alertFor(re1, live(0, 0, endCancelled = true), 30, emptySet(), now = t0)!!
        assertEquals(Alert.Kind.EndsEarly, short.kind); assertEquals("Fürstenwalde (Spree)", short.stop)
        assertNull(alertFor(re1, live(0, 0), 30, emptySet(), now = t0))
        assertNull(alertFor(re1, Live(false, false, false, emptyList()), 30, emptySet(), now = t0))
    }

    @Test fun placesByOneTrainAreTheQuickestLongEnough() {
        val slow = re1.copy(trip = "T3", departure = t0 + 10 * 60_000, stops = re1.stops.map { it.copy(arrival = it.arrival!! + 30 * 60_000, departure = it.departure!! + 30 * 60_000) })
        val gone = re1.copy(trip = "T4", cancelled = true)
        val r = reachable(listOf(re1, slow, gone), 30)
        assertEquals(listOf("Fürstenwalde (Spree), Bahnhof", "Erkner, Bahnhof", "Frankfurt (Oder), Bahnhof"), r.map { it.name })
        assertEquals(listOf(35, 40, 70), r.map { it.minutes })
        assertEquals("T3", r[1].train.trip)      // only the slower train takes 30 min or more to Erkner
        val geo = JSONObject(reachableGeoJson(r, MapColors("#0f0", "#ff0", "#f00", "#00f", "#fa0")))
        assertEquals(3, geo.getJSONArray("features").length())
        assertEquals("Fürstenwalde (Spree) · 35 min", geo.getJSONArray("features").getJSONObject(0).getJSONObject("properties").getString("label"))
    }

    @Test fun aRidesTrackIsColouredBySignal() {
        fun at(m: Int, level: Int) = Signal(t0 + m * 60_000L, 52.45, 13.6 + m * 0.01, level, "LTE")
        val track = listOf(at(0, 3), at(1, 3), at(2, 0), at(3, 0), at(4, 1), at(10, 3), at(11, 3))   // a gap after 4
        val geo = JSONObject(ridesGeoJson(listOf(ride(track = track)), MapColors("good", "weak", "dead", "dot", "end")))
        val f = geo.getJSONArray("features")
        val lines = (0 until f.length()).map { f.getJSONObject(it) }.filter { it.getJSONObject("geometry").getString("type") == "LineString" }
        assertEquals(listOf("good", "dead", "good"), lines.map { it.getJSONObject("properties").getString("color") })
        assertEquals(listOf(3, 3, 2), lines.map { it.getJSONObject("geometry").getJSONArray("coordinates").length() })
        val end = f.getJSONObject(f.length() - 1).getJSONObject("properties")
        assertEquals("Frankfurt (Oder)", end.getString("label")); assertEquals("r-$t0", end.getString("id"))
    }

    /** A tiny timetable in re_server/offline.py's schema: an RE that starts at A, an S-Bahn loop, a short RB. */
    private fun timetable(): File {
        val f = File(ApplicationProvider.getApplicationContext<ZugApp>().cacheDir, "bb-test.sqlite").apply { delete() }
        val db = SQLiteDatabase.openOrCreateDatabase(f, null)
        db.execSQL("CREATE TABLE stations (num INTEGER PRIMARY KEY, id TEXT NOT NULL UNIQUE, name TEXT NOT NULL, lat REAL NOT NULL, lon REAL NOT NULL)")
        db.execSQL("CREATE TABLE lines (id INTEGER PRIMARY KEY, line TEXT NOT NULL, operator TEXT NOT NULL, mode TEXT NOT NULL)")
        db.execSQL("CREATE TABLE trips (id INTEGER PRIMARY KEY, line INTEGER NOT NULL, service INTEGER NOT NULL, headsign TEXT NOT NULL)")
        db.execSQL("CREATE TABLE times (trip INTEGER NOT NULL, seq INTEGER NOT NULL, station INTEGER NOT NULL, arr INTEGER NOT NULL, dep INTEGER NOT NULL)")
        db.execSQL("CREATE TABLE services (id INTEGER PRIMARY KEY, start TEXT NOT NULL, \"end\" TEXT NOT NULL, days INTEGER NOT NULL)")
        db.execSQL("CREATE TABLE exceptions (service INTEGER NOT NULL, date TEXT NOT NULL, added INTEGER NOT NULL)")
        db.execSQL("CREATE TABLE meta (key TEXT PRIMARY KEY, value TEXT NOT NULL)")
        db.execSQL("INSERT INTO stations VALUES (1,'de:1:1','A Hbf',52.50,13.40),(2,'de:1:2','B',52.60,13.60),(3,'de:1:3','C, Bahnhof',53.00,14.00),(4,'de:1:4','D',52.45,13.45)")
        db.execSQL("INSERT INTO lines VALUES (1,'RE9','ODEG','REGIONAL_RAIL'),(2,'S9','S-Bahn Berlin GmbH','SUBURBAN'),(3,'RB99','DB Regio AG','REGIONAL_RAIL')")
        db.execSQL("INSERT INTO services VALUES (1,'20260101','20271231',127),(2,'20260101','20271231',31)")   // 2: weekdays
        db.execSQL("INSERT INTO exceptions VALUES (1,'20261225',0)")                                              // not on Christmas
        db.execSQL("INSERT INTO trips VALUES (1,1,1,'C'),(2,2,1,'A Hbf'),(3,3,2,'D'),(4,1,1,'C')")
        val h = 3600
        db.execSQL("INSERT INTO times VALUES (1,1,1,${10 * h},${10 * h}),(1,2,2,${10 * h + 1800},${10 * h + 1860}),(1,3,3,${11 * h + 1800},${11 * h + 1800})")
        db.execSQL("INSERT INTO times VALUES (2,1,1,${10 * h},${10 * h}),(2,2,4,${10 * h + 600},${10 * h + 600}),(2,3,1,${10 * h + 1200},${10 * h + 1200})")
        db.execSQL("INSERT INTO times VALUES (3,1,1,${10 * h + 900},${10 * h + 900}),(3,2,4,${10 * h + 1500},${10 * h + 1500})")
        // Yesterday's late train, passing A at 24:30.
        db.execSQL("INSERT INTO times VALUES (4,1,2,${23 * h + 2400},${23 * h + 2400}),(4,2,1,${24 * h + 1800},${24 * h + 1800}),(4,3,3,${26 * h},${26 * h})")
        db.execSQL("INSERT INTO meta VALUES ('valid_to','20271231')")
        db.close()
        return f
    }

    private fun ms(day: String, hh: Int, mm: Int) = LocalDate.parse(day).atTime(hh, mm).atZone(berlin).toInstant().toEpochMilli()

    private fun live(depLate: Int, arrLate: Int, cancelled: Boolean = false, endCancelled: Boolean = false): Live {
        val m = 60_000L
        return Live(true, cancelled, true, re1.stops.mapIndexed { i, s ->
            val planned = s.time!!
            LiveStop(null, s.name, s.lat, s.lon,
                arrival = if (i > 0) planned + (if (i == re1.stops.lastIndex) arrLate else depLate) * m else null,
                scheduledArrival = if (i > 0) planned else null,
                departure = if (i < re1.stops.lastIndex) planned + depLate * m else null,
                scheduledDeparture = if (i < re1.stops.lastIndex) planned else null,
                cancelled = endCancelled && i == re1.stops.lastIndex)
        })
    }

}
