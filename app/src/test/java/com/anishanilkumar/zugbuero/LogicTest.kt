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

    @Test fun onlyTrainsTheTicketCoversAndNoCitySBahn() {
        assertFalse(dTicket("European Sleeper", "DRF"))
        assertFalse(dTicket("FlixTrain GmbH", "FLX 1243"))
        assertFalse(dTicket("DB Fernverkehr AG", "IC 2432"))
        assertFalse(dTicket(null, "NJ 40490"))
        assertTrue(dTicket("Ostdeutsche Eisenbahn GmbH", "RE8"))
        assertTrue(dTicket("DB Regio AG Nordost", "RE66"))     // to Szczecin: crosses, still the ticket's
        // Berlin's S-Bahn by its operator, wherever you board; Köln's by where you are; Leipzig's runs like a regional train.
        assertTrue(citySBahn("SUBURBAN", "S-Bahn Berlin GmbH", 52.75, 13.24))
        assertTrue(citySBahn("SUBURBAN", "DB Regio AG NRW", 50.94, 6.96))
        assertFalse(citySBahn("SUBURBAN", "DB Regio AG NRW", 51.96, 7.63))     // Münster
        assertFalse(citySBahn("SUBURBAN", "DB Regio AG Südost", 51.34, 12.38))
        assertFalse(citySBahn("REGIONAL_RAIL", "DB Regio AG NRW", 50.94, 6.96))
    }

    @Test fun offlineWayBackIsTheFirstDirectTrain() {
        val o = Offline(timetable())
        // From near B, after 10:00: the RE9 at 10:31 reaches C at 11:30.
        val j = o.direct(52.6001, 13.6001, 53.00, 14.00, ms("2026-12-01", 10, 0))!!
        assertEquals(ms("2026-12-01", 10, 31), j.departure); assertEquals(ms("2026-12-01", 11, 30), j.arrival)
        assertEquals("RE9", j.trains.single().line)
        assertNull(o.direct(52.60, 13.60, 53.00, 14.00, ms("2026-12-01", 10, 40)))    // the last one has gone; the late one is tonight, past four hours
        assertNull(o.direct(53.00, 14.00, 52.60, 13.60, ms("2026-12-01", 9, 0)))      // nothing the other way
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

    @Test fun whereTheTrainIs() {
        val stops = live(depLate = 5, arrLate = 5).stops
        val m = 60_000L
        assertEquals(TrainAt.Kind.NotYet, whereNow(stops, t0 + 2 * m)!!.kind)            // due t0, 5 late
        val between = whereNow(stops, t0 + 15 * m)!!                                       // left 5, at Erkner 25
        assertEquals(TrainAt.Kind.Between, between.kind); assertEquals(0, between.from); assertEquals(1, between.to)
        assertEquals(0.5f, between.share, 0.01f)
        assertTrue(between.passed(0)); assertFalse(between.passed(1)); assertEquals(1, between.next)
        assertEquals(TrainAt(TrainAt.Kind.At, 1), whereNow(stops, t0 + 25 * m))
        assertEquals(TrainAt.Kind.Arrived, whereNow(stops, t0 + 80 * m)!!.kind)
        // A stop it won't make is passed by: from Erkner straight on to Frankfurt.
        val skip = live(0, 0).stops.mapIndexed { i, s -> if (i == 2) s.copy(cancelled = true) else s }
        val on = whereNow(skip, t0 + 40 * m)!!
        assertEquals(1, on.from); assertEquals(3, on.to)
    }

    @Test fun theTrainNotificationSaysWhereItIs() {
        val c = ApplicationProvider.getApplicationContext<ZugApp>()
        val l = live(depLate = 5, arrLate = 5)
        val (title, text) = TrainAlerts.progress(c, re1, l, now = t0 - 60_000)!!
        assertTrue(title, title.startsWith("RE1 to Frankfurt (Oder) · leaves Ostkreuz "))
        assertTrue(title, title.endsWith("(+5)"))
        assertTrue(text, text.startsWith("Platform 3 · Hasn't left Ostkreuz yet"))
        val (_, riding) = TrainAlerts.progress(c, re1, l, now = t0 + 15 * 60_000)!!
        assertTrue(riding, riding.startsWith("Next: Erkner ") && riding.contains("(+5) · Frankfurt (Oder) at "))
        assertNull(TrainAlerts.progress(c, re1, l, now = t0 + 90 * 60_000))
        assertEquals("Now between Ostkreuz and Erkner.", TrainAlerts.whereWords(c, l.stops, whereNow(l.stops, t0 + 15 * 60_000)!!))
    }

    @Test fun stopsAheadToGetOffAt() {
        val l = live(0, 0).stops.map { it.copy(id = it.name) }
        assertEquals(listOf("Erkner, Bahnhof", "Fürstenwalde (Spree), Bahnhof", "Frankfurt (Oder), Bahnhof"), stopsAhead(re1, l, now = t0).map { it.name })
        assertEquals(listOf("Frankfurt (Oder), Bahnhof"), stopsAhead(re1, l, now = t0 + 40 * 60_000).map { it.name })
    }

    @Test fun offlineFindsAStationOnceUnderSeveralIds() {
        val f = timetable()
        val db = SQLiteDatabase.openDatabase(f.path, null, SQLiteDatabase.OPEN_READWRITE)
        db.execSQL("INSERT INTO stations VALUES (5,'de:1:3:2:3','C, Bahnhof',53.0005,14.0005)")
        db.execSQL("INSERT INTO trips VALUES (5,1,1,'C')")
        db.execSQL("INSERT INTO times VALUES (5,1,1,${12 * 3600},${12 * 3600}),(5,2,5,${13 * 3600},${13 * 3600})")
        db.close()
        assertEquals(listOf("C, Bahnhof"), Offline(f).find("c bahnhof").map { it.name })
    }

    @Test fun theMapShowsWhereTrainsEndTheQuickestLongEnough() {
        val slow = re1.copy(trip = "T3", departure = t0 + 10 * 60_000, stops = re1.stops.map { it.copy(arrival = it.arrival!! + 30 * 60_000, departure = it.departure!! + 30 * 60_000) })
        val gone = re1.copy(trip = "T4", cancelled = true)
        val short = re1.copy(trip = "T5", stops = re1.stops.take(3))                       // ends at Fürstenwalde
        val shortened = re1.copy(trip = "T6", stops = re1.stops.take(2) + re1.stops.drop(2).map { it.copy(cancelled = true) })   // really ends at Erkner
        val r = reachable(listOf(re1, slow, gone, short, shortened), 30)
        // Only where they end: not Erkner as a stop on the way, but Erkner where the shortened train stops.
        assertEquals(listOf("Fürstenwalde (Spree), Bahnhof", "Frankfurt (Oder), Bahnhof"), reachable(listOf(re1, slow, gone, short), 30).map { it.name })
        assertEquals(listOf(35, 70), reachable(listOf(re1, slow, gone, short), 30).map { it.minutes })
        assertEquals("T1", r.first { it.name.startsWith("Frankfurt") }.train.trip)     // the quicker of the two
        assertEquals(listOf("Fürstenwalde (Spree), Bahnhof", "Frankfurt (Oder), Bahnhof"), reachable(listOf(short, re1, shortened), 30).map { it.name })
        assertEquals(listOf("Erkner, Bahnhof"), reachable(listOf(shortened), 0).map { it.name })
        val geo = JSONObject(reachableGeoJson(r, MapColors("#0f0", "#ff0", "#f00", "#00f", "#fa0")))
        assertEquals(r.size, geo.getJSONArray("features").length())
        assertEquals("Fürstenwalde (Spree) · 35 min", geo.getJSONArray("features").getJSONObject(0).getJSONObject("properties").getString("label"))
    }

    @Test fun theMapShowsEachTrainsStopNearestHome() {
        // Home near Fürstenwalde: the RE1 passes Erkner and Fürstenwalde, Fürstenwalde is nearer.
        val home = 52.40 to 13.95      // 9 km from Fürstenwalde, 14 from Erkner, 35 from Ostkreuz
        val r = reachable(listOf(re1), 30, home)
        assertEquals(listOf("Frankfurt (Oder), Bahnhof" to false, "Fürstenwalde (Spree), Bahnhof" to true), r.map { it.name to it.nearHome })
        assertEquals(35, r[1].minutes)
        // A train that only reaches Erkner on the way: Erkner, still its nearest.
        val viaErkner = re1.copy(trip = "T7", stops = re1.stops.take(2) + re1.stops.last())
        assertEquals("Erkner, Bahnhof", reachable(listOf(viaErkner), 30, home).single { it.nearHome }.name)
        // Not when it never comes near (20 km), nor when you board nearer home than it ever gets.
        assertTrue(reachable(listOf(re1), 30, 54.0 to 10.0).none { it.nearHome })
        assertTrue(reachable(listOf(re1), 30, 52.50 to 13.46).none { it.nearHome })
        val geo = JSONObject(reachableGeoJson(r, MapColors("#0f0", "#ff0", "#f00", "#00f", "#fa0"), homeWord = "home"))
        val p = geo.getJSONArray("features").getJSONObject(1).getJSONObject("properties")
        assertEquals("Fürstenwalde (Spree) · 35 min · home", p.getString("label")); assertEquals("#fa0", p.getString("color"))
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

    @Test fun aPolylineDecodesAndIsCutToTheRide() {
        // Google's own example, at precision 5.
        val p = decodePolyline("_p~iF~ps|U_ulLnnqC_mqNvxq`@", 5)
        assertEquals(listOf(38.5 to -120.2, 40.7 to -120.95, 43.252 to -126.453), p)
        val line = (0..100).map { 52.0 + it * 0.001 to 13.0 }            // 11 km north, a point every 111 m
        val part = cut(line, 52.0101 to 13.0, 52.0502 to 13.0)
        assertEquals(52.010, part.first().first, 1e-9); assertEquals(52.050, part.last().first, 1e-9)
        assertTrue(part.zipWithNext().all { (a, b) -> km(a.first, a.second, b.first, b.second) >= 0.05 })
        // Got on at the far end: still from where you got on.
        assertEquals(52.050, cut(line, 52.05 to 13.0, 52.01 to 13.0).first().first, 1e-9)
    }

    @Test fun aRideIsColouredAlongTheRailsByTheNearestReading() {
        val shape = (0..40).map { 52.0 + it * 0.0025 to 13.0 }           // 11 km
        fun at(i: Int, level: Int, offKm: Double = 0.3) = Signal(t0 + i * 60_000L, 52.0 + i * 0.0025, 13.0 + offKm / 68, level, "")
        // Readings off to the side (a network guess), none for the last stretch.
        val track = (0..20).map { at(it, if (it in 8..12) 0 else 3) }
        val kinds = kindsAlong(shape, track)
        assertEquals(2, kinds[0]); assertEquals(0, kinds[10]); assertEquals(-1, kinds[40])
        val geo = JSONObject(ridesGeoJson(listOf(ride(track = track).copy(shape = shape)), MapColors("good", "weak", "dead", "dot", "end", unknown = "none")))
        val f = geo.getJSONArray("features")
        val colors = (0 until f.length()).map { f.getJSONObject(it) }.filter { it.getJSONObject("geometry").getString("type") == "LineString" }
            .map { it.getJSONObject("properties").getString("color") }
        assertEquals(listOf("good", "dead", "good", "none"), colors)
        // The shape is kept with the ride.
        val again = Ride.parse(ride().copy(shape = shape).toJson())
        assertEquals(shape, again.shape)
    }

    @Test fun aTrackWithoutItsRouteLosesItsJumps() {
        fun at(s: Int, lat: Double) = Signal(t0 + s * 5_000L, lat, 13.0, 3, "")
        // Every 5 s about 150 m north (108 km/h), and one guess 2 km off.
        val track = (0..10).map { at(it, 52.0 + it * 0.00135) }.toMutableList().also { it[5] = it[5].copy(lat = 52.025) }
        val clean = cleanTrack(track)
        assertEquals(10, clean.size)
        assertTrue(clean.zipWithNext().all { (a, b) -> b.lat >= a.lat })
    }

    @Test fun theLastWayHomeIsToldAnHourAndAQuarterBefore() {
        val m = 60_000L
        val l = t0 + 5 * 3600_000L
        val a = Away(Station("w", "Wismar Bahnhof", 53.9, 11.46), t0, leaves = l, home = l + 200 * m, lines = "RE8")
        assertEquals(HomeStep(false, null, l - 75 * m), homeStep(a, t0))
        assertTrue(homeStep(a, l - 75 * m).ask)
        assertEquals("tell:60", homeStep(a.copy(said = setOf("ask:75")), l - 59 * m).tell)
        assertEquals("tell:15", homeStep(a.copy(said = setOf("ask:75", "ask:25", "tell:60")), l - 10 * m).tell)
        assertNull(homeStep(a.copy(said = setOf("ask:75", "ask:25", "tell:60", "tell:15")), l - 10 * m).tell)
        // Not found yet: asked again in a quarter of an hour. None tonight, told: done.
        assertTrue(homeStep(a.copy(leaves = null), t0).ask)
        assertEquals(HomeStep(false, null, null), homeStep(a.copy(leaves = null, none = true, said = setOf("asked")), t0))
        assertEquals(a, Away.parse(a.toJson()))
    }

    @Test fun theLastWayHomeIsAskedForByTheSmallHours() {
        val z = berlin
        assertEquals(ms("2026-12-01", 3, 0), lastHomeBy(ms("2026-11-30", 18, 0), z))
        assertEquals(ms("2026-12-01", 3, 0), lastHomeBy(ms("2026-12-01", 1, 30), z))
    }

    @Test fun dayTripsOutOnTheBoardAndBackByTheTime() {
        val m = 60_000L
        // Erkner: there 20 min in, back leaving at +3 h. Fürstenwalde: back at +1 h only. Frankfurt: no way back.
        val backs = mapOf(
            "e1" to Back("Erkner", 52.4228, 13.7526, t0 + 180 * m, 30),
            "e2" to Back("Erkner Gl. 2", 52.4229, 13.7527, t0 + 150 * m, 30),
            "f" to Back("Fürstenwalde", 52.3626, 14.0632, t0 + 60 * m, 45))
        val trips = dayTrips(listOf(re1), backs, minThere = 60, minRide = 10)
        assertEquals(listOf("Erkner, Bahnhof"), trips.map { it.name })
        assertEquals(160, trips[0].thereMinutes); assertEquals(20, trips[0].outMinutes); assertEquals(t0 + 210 * m, trips[0].backAt)
        assertTrue(dayTrips(listOf(re1), backs, minThere = 60, minRide = 30).isEmpty())
    }

    @Test fun aWidgetLineSaysTheTrain() {
        assertEquals("${hm(t0)}  RE1 → Frankfurt (Oder) · 1 h 10", widgetLine(re1))
        assertTrue(widgetLine(re1.copy(departure = t0 + 3 * 60_000L)).contains("(+3)"))
    }

    @Test fun theGridIsTheBundesnetzagenturs() {
        // As tools/coverage.py has it: Wismar station, and Südkreuz (beyond zone 32, as the grid keeps it).
        val (x, y) = utm32(53.89682, 11.469409)
        assertEquals(662253.32, x, 0.05); assertEquals(5974867.67, y, 0.05)
        assertEquals(cellKey(59748, 6622), gridCell(53.89682, 11.469409))
        assertEquals(cellKey(58228, 7964), gridCell(52.475, 13.365))
    }

    @Test fun deadSpotsAlongTheRouteTimedByItsStops() {
        val m = 60_000L
        // 30 km north at 60 km/h: a point every ~110 m, 30 minutes.
        val shape = (0..270).map { 52.0 + it * 0.001 to 13.0 }
        val stops = listOf(LiveStop("a", "A, Bahnhof", 52.0, 13.0, null, null, t0, t0, false),
            LiveStop("b", "B, Bahnhof", 52.27, 13.0, t0 + 30 * m, t0 + 30 * m, null, null, false))
        val times = timesAlong(shape, stops)!!
        assertEquals(t0, times.first()); assertEquals(t0 + 30 * m, times.last()); assertTrue(kotlin.math.abs(times[135] - (t0 + 15 * m)) < 30_000)
        // No network from km 10 to 15 (5 min), one network from 20 to 21 (too short to tell).
        val nets = HashMap<Long, Int>()
        for (k in 90..135) nets[gridCell(shape[k].first, shape[k].second)] = 0
        for (k in 180..189) nets[gridCell(shape[k].first, shape[k].second)] = 1
        val holes = holesAlong(shape, stops, nets)
        assertEquals(1, holes.size)
        val h = holes.single()
        assertTrue(h.dead); assertEquals(5, h.minutes); assertEquals("A", h.after); assertEquals("B", h.before)
        // Your own ride there had signal: it isn't a dead spot after all.
        val own = (90..135 step 5).map { Signal(t0 + it * 1000L, shape[it].first, shape[it].second, 3, "") }
        assertTrue(holesAlong(shape, stops, nets, own).isEmpty())
    }

    @Test fun theNetworkMapIsReadFromTheTimetable() {
        val f = timetable()
        val db = SQLiteDatabase.openDatabase(f.path, null, SQLiteDatabase.OPEN_READWRITE)
        db.execSQL("CREATE TABLE coverage (n INTEGER NOT NULL, e INTEGER NOT NULL, nets INTEGER NOT NULL, PRIMARY KEY (n, e)) WITHOUT ROWID")
        db.execSQL("INSERT INTO coverage VALUES (59748, 6622, 0), (59000, 6000, 1)")
        db.close()
        val o = Offline(f)
        assertTrue(o.hasCoverage())
        assertEquals(mapOf(cellKey(59748, 6622) to 0), o.coverage(listOf(53.89682 to 11.469409)))
        assertFalse(Offline(timetable()).hasCoverage())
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
