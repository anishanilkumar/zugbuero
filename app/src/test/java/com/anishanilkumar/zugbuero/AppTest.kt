package com.anishanilkumar.zugbuero

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.anishanilkumar.zugbuero.core.Nav
import com.anishanilkumar.zugbuero.data.Crowding
import com.anishanilkumar.zugbuero.data.Departure
import com.anishanilkumar.zugbuero.data.Home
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
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/trip.png")
        nav.go(Place.Settings)
        compose.waitForIdle()
        compose.onNodeWithText("Record signal on rides").assertExists()
        compose.onNodeWithText("EXPORT").assertExists()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/settings.png")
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
