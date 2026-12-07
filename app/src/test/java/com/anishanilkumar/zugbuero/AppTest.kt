package com.anishanilkumar.zugbuero

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.background
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.anishanilkumar.zugbuero.core.Nav
import com.anishanilkumar.zugbuero.R
import com.anishanilkumar.zugbuero.data.Crowding
import com.anishanilkumar.zugbuero.data.Departure
import com.anishanilkumar.zugbuero.data.Home
import com.anishanilkumar.zugbuero.data.LiveStop
import com.anishanilkumar.zugbuero.data.waysBack
import com.anishanilkumar.zugbuero.data.Search
import com.anishanilkumar.zugbuero.data.Signal
import com.anishanilkumar.zugbuero.data.Station
import com.anishanilkumar.zugbuero.data.Stop
import com.anishanilkumar.zugbuero.data.Store
import com.anishanilkumar.zugbuero.data.Transitous
import com.anishanilkumar.zugbuero.ui.Place
import com.anishanilkumar.zugbuero.ui.Screens
import com.anishanilkumar.zugbuero.ui.ZugTheme
import com.github.takahirom.roborazzi.captureRoboImage
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** What's new in Zugbüro: Transitous asked from the phone, nothing kept elsewhere, the switches, both languages. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w360dp-h780dp-xxhdpi", sdk = [35])
class AppTest {
    @get:Rule val compose = createComposeRule()

    // --- Transitous, from the phone ---

    private val here = JSONObject().put("name", "S Ostkreuz Bhf (Berlin)").put("lat", 52.5030).put("lon", 13.4690)

    private fun row(trip: String, to: String, operator: String, realtime: Boolean, cancelled: Boolean = false) = JSONObject()
        .put("place", JSONObject(here.toString()).put("stopId", "x").put("scheduledDeparture", "2026-11-29T09:10:00Z").put("departure", if (realtime) "2026-11-29T09:41:00Z" else "2026-11-29T09:10:00Z"))
        .put("tripId", trip).put("displayName", "RE1").put("agencyName", operator).put("mode", "REGIONAL_RAIL").put("headsign", to)
        .put("tripFrom", JSONObject().put("name", "Magdeburg").put("lat", 52.13).put("lon", 11.63)).put("tripTo", JSONObject().put("name", to))
        .put("realTime", realtime).put("tripCancelled", cancelled)

    private val trip = JSONObject().put("legs", JSONArray().put(JSONObject()
        .put("from", JSONObject(here.toString()).put("stopId", "x").put("scheduledDeparture", "2026-11-29T09:10:00Z").put("departure", "2026-11-29T09:41:00Z"))
        .put("intermediateStops", JSONArray().put(JSONObject().put("name", "Lübben").put("lat", 51.94).put("lon", 13.89).put("stopId", "l")
            .put("arrival", "2026-11-29T10:21:00Z").put("scheduledArrival", "2026-11-29T09:50:00Z")))
        .put("to", JSONObject().put("name", "Cottbus Hbf").put("lat", 51.75).put("lon", 14.33).put("stopId", "c").put("cancelled", true)
            .put("arrival", "2026-11-29T10:55:00Z").put("scheduledArrival", "2026-11-29T10:24:00Z"))
        .put("realTime", true)))

    private class Fake(val answer: (String, Map<String, String>) -> String) : Transitous.Fetch {
        val asked = mutableListOf<Pair<String, Map<String, String>>>()
        override fun get(path: String, query: Map<String, String>): String { asked += path to query; return answer(path, query) }
    }

    @Test fun aBoardFromTransitousOneTrainPerTrainCancelledKept() = runBlocking {
        val fake = Fake { path, q ->
            when {
                path.endsWith("/stoptimes") && q["mode"] == "REGIONAL_RAIL" -> JSONObject().put("place", here)
                    .put("stopTimes", JSONArray().put(row("t-VBB", "Cottbus", "DB Regio AG", false)).put(row("t-DELFI", "Cottbus Hbf", "ODEG", true, cancelled = true))).toString()
                path.endsWith("/stoptimes") -> JSONObject().put("place", here).put("stopTimes", JSONArray()).toString()
                else -> trip.toString()
            }
        }
        val b = Search(Transitous(fake)).departures("de-VBB_de:11000:900120003", null, 60)
        // Two feeds carried one train: the live one is kept, and it's cancelled, so it stays, marked.
        assertEquals(listOf("t-DELFI"), b.departures.map { it.trip })
        val d = b.departures.single()
        assertTrue(d.cancelled); assertTrue(d.realtime); assertEquals(31, d.delayMinutes)
        assertTrue(d.stops.last().cancelled)
        assertEquals("S Ostkreuz Bhf (Berlin)", b.station.name)
    }

    @Test fun theBoardLeavesOutWhatTheTicketDoesntCoverAndTheCitySBahn() = runBlocking {
        val sleeper = row("t-ES", "Praha", "European Sleeper", false).put("displayName", "DRF (453)")
        val sBahn = row("t-S", "Wannsee", "S-Bahn Berlin GmbH", false).put("displayName", "S1").put("mode", "SUBURBAN")
        val fake = Fake { path, q ->
            when {
                path.endsWith("/stoptimes") && q["mode"] == "REGIONAL_RAIL" -> JSONObject().put("place", here)
                    .put("stopTimes", JSONArray().put(row("t-RE", "Cottbus", "DB Regio AG", false)).put(sleeper)).toString()
                path.endsWith("/stoptimes") -> JSONObject().put("place", here).put("stopTimes", JSONArray().put(sBahn)).toString()
                else -> trip.toString()
            }
        }
        val b = Search(Transitous(fake)).departures("de-VBB_de:11000:900120003", null, 60)
        assertEquals(listOf("t-RE"), b.departures.map { it.trip })
        // Their stops weren't even asked for.
        assertEquals(1, fake.asked.count { it.first.endsWith("/trip") })
    }

    @Test fun journeysKeptOnDiskOutliveTheApp() = runBlocking {
        val dir = File(ApplicationProvider.getApplicationContext<ZugApp>().cacheDir, "transitous-test").apply { deleteRecursively() }
        val fake = Fake { _, _ -> JSONObject().put("itineraries", JSONArray()).toString() }
        val home = Home("Home", 52.5, 13.4, null)
        Search(Transitous(fake, dir = dir)).homeBy("de-x", home, 1_795_000_000_000L)
        // The app closed and opened again: a new Transitous, the same answer, nothing asked or spent.
        val again = Transitous(fake, dir = dir)
        Search(again).homeBy("de-x", home, 1_795_000_000_000L)
        assertEquals(1, fake.asked.size)
        assertEquals(Transitous.HEAVY_PER_DAY, again.heavyLeft)
        // A board (kept a minute) isn't put on disk.
        Search(Transitous(fake, dir = dir)).let { runCatching { it.departures("x", null, 60) } }
        assertEquals(1, dir.listFiles()!!.size)
    }

    @Test fun everyRequestSaysWhoAsksAndBigSearchesAreRationed() = runBlocking {
        assertTrue(Transitous.USER_AGENT.startsWith("Zugbuero/") && Transitous.USER_AGENT.contains("anishanilkumar.com"))
        val fake = Fake { _, _ -> JSONObject().put("itineraries", JSONArray()).toString() }
        val t = Transitous(fake)
        val s = Search(t)
        repeat(Transitous.HEAVY_PER_DAY) { i -> s.plan("a$i", "b", null) }
        assertEquals(0, t.heavyLeft)
        val refused = runCatching { s.plan("again", "b", null) }.exceptionOrNull() as Transitous.Unavailable
        assertEquals(Transitous.Unavailable.Kind.Enough, refused.kind)
        // The same search again is answered from what's kept, at no cost.
        s.plan("a0", "b", null)
        assertEquals(Transitous.HEAVY_PER_DAY, fake.asked.size)
    }

    @Test fun nearbyStationsAskForAnAreaNotTheSpot() = runBlocking {
        val (lat, lon) = 52.48712 to 13.43951
        val near = JSONObject().put("stopId", "de-VBB_de:11000:900120003").put("name", "S Ostkreuz Bhf (Berlin)")
            .put("lat", 52.5030).put("lon", 13.4690).put("modes", JSONArray().put("REGIONAL_RAIL"))
        val fake = Fake { _, _ -> JSONArray().put(near).toString() }
        val found = Search(Transitous(fake)).stations(lat, lon, count = 1)
        assertEquals("S Ostkreuz Bhf (Berlin)", found.single().name)
        val (min, max) = fake.asked.first().second.let { q -> q["min"]!!.split(",").map { it.toDouble() } to q["max"]!!.split(",").map { it.toDouble() } }
        // The box's centre is a grid point, not where you are, and it still covers you with room to spare.
        assertEquals(Search.snap(lat), (min[0] + max[0]) / 2, 1e-4); assertEquals(Search.snap(lon), (min[1] + max[1]) / 2, 1e-4)
        assertTrue(Math.abs((min[0] + max[0]) / 2 - lat) > 1e-3)
        assertTrue(min[0] < lat - 3 / 110.57 && max[0] > lat + 3 / 110.57)
        assertFalse(fake.asked.toString().contains("52.48712"))
    }

    @Test fun homeIsSearchedByItsStationNotTheAddress() = runBlocking {
        val fake = Fake { _, _ -> JSONObject().put("itineraries", JSONArray()).toString() }
        val home = Home("Musterstraße 12, Berlin", 52.48712, 13.43951, Station("de-VBB_de:11000:900120003", "S Ostkreuz", 52.50, 13.47))
        Search(Transitous(fake)).homeBy("de-x", home, 1_795_000_000_000L)
        assertEquals("de-VBB_de:11000:900120003", fake.asked.single().second["toPlace"])
        assertFalse(fake.asked.toString().contains("Musterstraße") || fake.asked.toString().contains("52.48712"))
        // Without a station, the place itself, rounded to about 100 m.
        assertEquals("52.487,13.440", home.copy(stop = null).place)
    }

    @Test fun stationsMergedAndNamesPlain() {
        assertEquals("ostkreuz", Search.plain("S Ostkreuz Bhf (Berlin)"))
        assertEquals("de-DELFI_de:11000:900120003", Search.stationId("de-DELFI_de:11000:900120003:2:51"))
        // The line as people say it, without the train number Transitous adds.
        assertEquals("RE3", Search.line(JSONObject().put("displayName", "RE3 (3350)").put("routeShortName", "RE3")))
        assertEquals("RE4", Search.line(JSONObject().put("displayName", "RE4 (3175)")))
        assertEquals("S2", Search.line(JSONObject().put("displayName", "S2")))
    }

    @Test fun aStationFoundByNameWithoutItsPlatform() {
        assertEquals("Wismar", Search.stationName("Wismar Gl. 3"))
        assertEquals("Berlin Südkreuz", Search.stationName("Berlin Südkreuz Gleis 5a"))
        assertEquals("Gleisdreieck", Search.stationName("Gleisdreieck"))
    }

    @Test fun waysBackLeaveSoonestAndNotOnTheSameTrain() = runBlocking {
        fun leg(trip: String?, line: String, from: String, to: String, dep: String, arr: String) = JSONObject()
            .put("mode", if (trip == null) "WALK" else "REGIONAL_RAIL").put("routeShortName", line).put("tripId", trip ?: JSONObject.NULL)
            .put("startTime", dep).put("endTime", arr)
            .put("from", JSONObject().put("name", from).put("lat", 53.6).put("lon", 11.4).put("stopId", from))
            .put("to", JSONObject().put("name", to).put("lat", 52.47).put("lon", 13.36).put("stopId", to))
        fun it(vararg legs: JSONObject) = JSONObject().put("startTime", legs.first().getString("startTime")).put("endTime", legs.last().getString("endTime"))
            .put("transfers", legs.size - 1).put("legs", JSONArray(legs.toList()))
        val fake = Fake { _, q ->
            val its = if (q["fromPlace"] == "schwerin") listOf(
                it(leg("RIDE", "RE8", "schwerin", "wismar", "2026-11-29T13:00:00Z", "2026-11-29T13:30:00Z")),     // riding on: not back
                it(leg("B1", "RE8", "schwerin", "home", "2026-11-29T13:20:00Z", "2026-11-29T15:30:00Z")),
                it(leg("B2", "RE1", "schwerin", "home", "2026-11-29T13:40:00Z", "2026-11-29T15:10:00Z")))
            else emptyList()
            JSONObject().put("itineraries", JSONArray(its)).toString()
        }
        val at = java.time.Instant.parse("2026-11-29T12:55:00Z").toEpochMilli()
        val stop = LiveStop("schwerin", "Schwerin Hbf", 53.6, 11.4, at, at, at + 60_000, at + 60_000, false)
        val ways = Search(Transitous(fake)).waysBack("RIDE", listOf(stop, stop.copy(id = "nowhere")), "home")
        val w = ways.single()
        assertEquals("B1", w.first.trains.first().trip); assertEquals(25, w.wait)
        assertEquals("B2", w.soonest.trains.first().trip)
        assertEquals("2026-11-29T12:58:00Z", fake.asked.first { it.second["fromPlace"] == "schwerin" }.second["time"])   // 3 min to change
    }

    @Test fun journeysAreDeutschlandticketOnlyAndTheWayBackIsOneSearch() = runBlocking {
        val fake = Fake { path, _ ->
            if (path.endsWith("/one-to-all")) JSONObject().put("all", JSONArray()
                .put(JSONObject().put("place", JSONObject().put("name", "Wismar Bahnhof").put("stopId", "w").put("lat", 53.9).put("lon", 11.47)
                    .put("departure", "2026-11-30T15:18:00Z")).put("duration", 222))
                .put(JSONObject().put("place", JSONObject().put("name", "Nowhere").put("stopId", "n").put("lat", 1.0).put("lon", 1.0)).put("duration", 5))).toString()
            else JSONObject().put("itineraries", JSONArray()).toString()
        }
        val s = Search(Transitous(fake))
        val home = Home("Home", 52.47, 13.36, Station("de-h", "Südkreuz", 52.47, 13.36))
        s.homeBy("de-x", home, 1_795_000_000_000L)
        s.lastHome("de-x", home, 1_795_000_000_000L)
        val back = s.backBy("de-h", 1_795_000_000_000L)
        for ((_, q) in fake.asked) {
            assertEquals(Search.LOCAL, q["transitModes"])
            assertFalse(q["transitModes"]!!.contains("HIGHSPEED") || q["transitModes"]!!.contains("LONG_DISTANCE"))
        }
        assertEquals("true", fake.asked[1].second["arriveBy"]); assertNull(fake.asked[0].second["arriveBy"])
        assertEquals(setOf("w"), back.keys)
        assertEquals(java.time.Instant.parse("2026-11-30T15:18:00Z").toEpochMilli(), back["w"]!!.leave)
    }

    // --- everything on the phone ---

    private fun store(): Store {
        val app = ApplicationProvider.getApplicationContext<ZugApp>()
        File(app.filesDir, "zug").deleteRecursively()
        app.getSharedPreferences("zug", android.content.Context.MODE_PRIVATE).edit().clear().commit()
        return Store(app)
    }

    private val t0 = 1_795_000_000_000L
    private val re1 = Departure("T1", "RE1", "ODEG", "REGIONAL_RAIL", "Frankfurt (Oder)", "Brandenburg Hbf", false, t0, t0, "3", true, t0 + 70 * 60_000,
        listOf(Stop(null, "S Ostkreuz Bhf (Berlin)", 52.5029, 13.4686, t0, t0), Stop(null, "Frankfurt (Oder), Bahnhof", 52.3367, 14.5470, t0 + 70 * 60_000, null)))

    @Test fun oneNextTrainAtATimeAndOnlyYourTrainsWatched() {
        val s = store()
        val soon = System.currentTimeMillis() + 3_600_000
        fun train(trip: String) = re1.copy(trip = trip, departure = soon, scheduledDeparture = soon, arrival = soon + 3_600_000)
        s.watch(train("A")); s.watch(train("B"))
        assertEquals(setOf("B"), s.watches.value.keys)                 // B replaced A
        val r = s.start(train("C"), null, null)
        assertEquals(setOf("C"), s.watches.value.keys)                 // on C now: B let go
        s.watch(train("D"))
        assertEquals(setOf("C", "D"), s.watches.value.keys)            // the ride's train, and the one to change to
        assertEquals("C", s.mainTrip()); assertEquals("D", s.nextTrain!!.train.trip)
        s.end(r.id)
        assertEquals(setOf("D"), s.watches.value.keys)
        assertEquals("D", s.mainTrip())
    }

    @Test fun aRideYouTookIsAddedFinishedToWhereYouGotOff() {
        val s = store()
        val m = 60_000L
        val three = re1.copy(stops = listOf(re1.stops[0], Stop("e", "Erkner, Bahnhof", 52.42, 13.75, t0 + 20 * m, t0 + 21 * m), re1.stops[1]))
        val r = s.addPast(three, 1, Crowding.High, false, " busy ")
        assertFalse(r.running)
        assertEquals(t0, r.startedAt); assertEquals(t0 + 20 * m, r.endedAt)
        assertEquals("Erkner, Bahnhof", r.train.end.name); assertEquals(2, r.train.stops.size)
        assertEquals(Crowding.High, r.crowding); assertEquals(false, r.plugs); assertEquals("busy", r.note)
        assertTrue(s.watches.value.isEmpty())
        assertEquals(listOf(r.id), s.rides.value.map { it.id })
    }

    @Test fun aPastTrainIsLoggedFromItsPage() {
        val s = store()
        val nav = Nav<Place>(Place.Find).apply { go(Place.Log); go(Place.Trip(re1, past = true)) }
        compose.setContent { ZugTheme(offline = false) { Screens(s, nav) } }
        compose.onNodeWithText("Log this ride", ignoreCase = true).performScrollTo()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/log_past.png")
        compose.onNodeWithText("SAVE RIDE").performScrollTo().performClick()
        compose.waitForIdle()
        assertEquals(1, s.rides.value.size)
        assertTrue(nav.top is Place.Ride)
    }

    @Test fun aRideEndingFarFromHomeLooksAfterTheLastWayHome() {
        val s = store()
        s.setHome(Home("Home", 52.47, 13.36, Station("de-h", "Südkreuz", 52.47, 13.36)))
        val m = 60_000L
        val now = System.currentTimeMillis()
        val far = re1.copy(trip = "F", departure = now - 90 * m, scheduledDeparture = now - 90 * m, arrival = now - 5 * m, stops = listOf(
            Stop("o", "S Ostkreuz Bhf (Berlin)", 52.5029, 13.4686, now - 90 * m, now - 90 * m),
            Stop("ff", "Frankfurt (Oder), Bahnhof", 52.3367, 14.5470, now - 5 * m, null)))
        val r = s.start(far, null, null)
        s.end(r.id)
        assertEquals("Frankfurt (Oder), Bahnhof", s.away.value!!.from.name)
        s.imHome()
        assertNull(s.away.value)
        // Ending near home: not away.
        val near = far.copy(trip = "N", stops = far.stops.map { it.copy(lat = 52.48, lon = 13.37) })
        s.end(s.start(near, null, null).id)
        assertNull(s.away.value)
        // Starting a ride lets it go.
        s.end(s.start(far.copy(trip = "F2"), null, null).id)
        assertNotNull(s.away.value)
        s.start(re1, null, null)
        assertNull(s.away.value)
    }

    @Test fun theWidgetsLayout() {
        compose.setContent {
            androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.background(androidx.compose.ui.graphics.Color(0xFF203040)).padding(24.dp)) {
                androidx.compose.ui.viewinterop.AndroidView({ c ->
                    android.view.LayoutInflater.from(c).inflate(R.layout.widget_train, null).apply {
                        findViewById<android.widget.TextView>(R.id.widget_title).text = "RE8 to Wismar · leaves Südkreuz 13:05 (+3)"
                        findViewById<android.widget.TextView>(R.id.widget_text).text = "Platform 5 · Now between Blankenfelde and Südkreuz."
                    }
                }, androidx.compose.ui.Modifier.fillMaxWidth().height(150.dp))
            }
        }
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/widget.png")
    }

    @Test fun ridesExportAndImportTheNewerEditWinning() {
        val a = store()
        val r = a.start(re1, Crowding.Medium, true)
        assertFalse(r.tracked)                               // the switch is off to start with
        a.end(r.id)
        a.edit(r.id) { it.copy(note = "Table seat") }
        a.pin(Station("de-VBB_de:1:2", "B", 52.6, 13.6))
        val file = a.export()
        assertTrue(file.contains("\"app\": \"zugbuero\""))

        val b = store()
        assertEquals(1, b.import(file))
        assertEquals("Table seat", b.rides.value.single().note)
        assertEquals(listOf("B"), b.pins.value.map { it.name })
        assertEquals(0, b.import(file))                      // again: nothing new
        assertTrue(runCatching { b.import("{}") }.isFailure)
        b.delete(r.id)
        assertTrue(b.rides.value.isEmpty())
    }

    @Test fun aRecordedRideIsMarkedTracked() {
        val s = store()
        s.setRecordSignal(true)
        val r = s.start(re1, null, null)
        assertTrue(r.tracked)
        s.record(r.id, Signal(t0, 52.5, 13.5, 3, "LTE"))
        assertEquals(1, s.ride(r.id)!!.track.size)
        assertTrue(s.watching("T1"))                         // its train is watched for delays
    }

    // --- screens ---

    @Test fun theFirstStartSaysWhatStaysOnThePhone() {
        val s = store()
        val nav = Nav<Place>(Place.Find).apply { go(Place.Welcome) }
        compose.setContent { ZugTheme(offline = false) { Screens(s, nav) } }
        compose.onNodeWithText("nothing is sent to us", substring = true).assertExists()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/welcome.png")
        compose.onNodeWithText("FIND A TRAIN").performClick()
        assertTrue(s.welcomed)
        assertEquals(Place.Find, nav.top)
    }

    @Test fun withoutLocationItAsksForAStationAndNeverLocates() {
        val s = store()
        val nav = Nav<Place>(Place.Find)
        compose.setContent { ZugTheme(offline = false) { Screens(s, nav) } }
        compose.onNodeWithText("Which station?", substring = true, ignoreCase = true).assertExists()
        compose.onNodeWithText("USE MY LOCATION").assertExists()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/find_empty.png")
        assertFalse(s.useLocation.value)
    }

    @Test fun aTrainsPageAndSettings() {
        val s = store()
        val nav = Nav<Place>(Place.Find).apply { go(Place.Trip(re1.copy(departure = System.currentTimeMillis() + 3_600_000, scheduledDeparture = System.currentTimeMillis() + 3_600_000, arrival = System.currentTimeMillis() + 7_800_000))) }
        compose.setContent { ZugTheme(offline = false) { Screens(s, nav) } }
        compose.onNodeWithText("RE1 → Frankfurt (Oder)").assertExists()
        compose.onNodeWithText("Take the passport", substring = true).assertExists()
        compose.onNodeWithText("logs the train and your answers", substring = true).assertExists()
        compose.onNodeWithText("This is my next train", ignoreCase = true).assertExists()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/trip.png")
        nav.go(Place.Settings)
        compose.waitForIdle()
        compose.onNodeWithText("Record signal on rides").assertExists()
        compose.onNodeWithText("EXPORT").assertExists()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/settings.png")
    }

    @Test fun aRideItsStopsAndTheWayBack() {
        val s = store()
        val now = System.currentTimeMillis()
        val m = 60_000L
        fun at(name: String, lat: Double, lon: Double, min: Int) = Stop(name, name, lat, lon, now + min * m, now + min * m + m)
        val re8 = Departure("T8", "RE8", "DB Regio AG", "REGIONAL_RAIL", "Wismar", "BER", false, now - 40 * m, now - 40 * m, "5", true, now + 150 * m,
            listOf(at("Berlin Südkreuz", 52.475, 13.365, -40), at("Berlin Hbf", 52.525, 13.369, -30), at("Nauen", 52.607, 12.881, -5),
                at("Wittenberge", 53.0, 11.75, 35), at("Ludwigslust", 53.335, 11.494, 60), at("Schwerin Hbf", 53.635, 11.407, 95), at("Wismar", 53.9, 11.46, 150)))
        val r = s.start(re8, null, null)
        val nav = Nav<Place>(Place.Find).apply { go(Place.Ride(r.id)) }
        compose.setContent { ZugTheme(offline = false) { Screens(s, nav) } }
        compose.onNodeWithText("RE8 → Wismar").assertExists()
        compose.onNodeWithText("Wittenberge").assertExists()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/ride.png")
    }

    @Config(qualifiers = "de-w360dp-h780dp-xxhdpi")
    @Test fun inGerman() {
        val s = store()
        val nav = Nav<Place>(Place.Find).apply { go(Place.Welcome) }
        compose.setContent { ZugTheme(offline = false) { Screens(s, nav) } }
        compose.onNodeWithText("Was auf deinem Handy bleibt", substring = true, ignoreCase = true).assertExists()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/welcome_de.png")
        nav.reset()
        compose.waitForIdle()
        assertTrue(compose.onAllNodesWithText("Welcher Bahnhof?", ignoreCase = true).fetchSemanticsNodes().isNotEmpty())
    }

}
