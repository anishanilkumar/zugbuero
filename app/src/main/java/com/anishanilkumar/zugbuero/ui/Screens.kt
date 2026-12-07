package com.anishanilkumar.zugbuero.ui

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.net.Uri
import android.os.Build
import android.os.CancellationSignal
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.browser.customtabs.CustomTabsIntent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.anishanilkumar.zugbuero.R
import com.anishanilkumar.zugbuero.core.Nav
import com.anishanilkumar.zugbuero.core.Net
import com.anishanilkumar.zugbuero.data.Board
import com.anishanilkumar.zugbuero.data.Borders
import com.anishanilkumar.zugbuero.data.Crowding
import com.anishanilkumar.zugbuero.data.Departure
import com.anishanilkumar.zugbuero.data.Journey
import com.anishanilkumar.zugbuero.data.Passport
import com.anishanilkumar.zugbuero.data.PlugEntry
import com.anishanilkumar.zugbuero.data.PlugSource
import com.anishanilkumar.zugbuero.data.Recorder
import com.anishanilkumar.zugbuero.data.Ride
import com.anishanilkumar.zugbuero.data.Signal
import com.anishanilkumar.zugbuero.data.Station
import com.anishanilkumar.zugbuero.data.Store
import com.anishanilkumar.zugbuero.data.Transitous
import com.anishanilkumar.zugbuero.data.crowding
import com.anishanilkumar.zugbuero.data.deadSpots
import com.anishanilkumar.zugbuero.data.duration
import com.anishanilkumar.zugbuero.data.hm
import com.anishanilkumar.zugbuero.data.indexOf
import com.anishanilkumar.zugbuero.data.whereNow
import com.anishanilkumar.zugbuero.data.km
import com.anishanilkumar.zugbuero.data.passport
import com.anishanilkumar.zugbuero.data.passportNear
import com.anishanilkumar.zugbuero.data.plugs
import com.anishanilkumar.zugbuero.data.shortName
import com.anishanilkumar.zugbuero.data.signal
import com.anishanilkumar.zugbuero.data.strip
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.coroutines.resume

/** Where the app is: the first start's note, finding a train, one train, a place one change away, a ride, the log, settings, home, the map. */
sealed interface Place {
    data object Welcome : Place
    data object Find : Place
    /** One train; [past]: looked up to log a ride you took (Log, add a ride). */
    data class Trip(val train: Departure, val past: Boolean = false) : Place
    data object AddPast : Place
    data class OneChange(val from: Station, val place: com.anishanilkumar.zugbuero.data.Place, val at: Long?) : Place
    data class Ride(val id: String) : Place
    data object Log : Place
    data object Settings : Place
    data object Home : Place
    /** The map: where [board]'s trains go, and your rides; rides only when there's no board. */
    data class Map(val board: Board?) : Place
}

private val zone: ZoneId get() = ZoneId.systemDefault()
internal fun dayOf(ms: Long): String = DateTimeFormatter.ofPattern("EEE d MMM", Locale.getDefault()).format(Instant.ofEpochMilli(ms).atZone(zone))

@Composable
fun Screens(store: Store, nav: Nav<Place>) {
    LaunchedEffect(Unit) { if (store.timetableDue && Net.online.value) store.refreshTimetable() }
    when (val p = nav.top) {
        Place.Welcome -> WelcomeScreen(store, nav)
        Place.Find -> FindScreen(store, nav)
        is Place.Trip -> TripScreen(store, p.train, nav, p.past)
        Place.AddPast -> AddPastScreen(store, nav)
        is Place.OneChange -> OneChangeScreen(store, p, nav)
        is Place.Ride -> RideScreen(store, p.id, nav)
        Place.Log -> LogScreen(store, nav)
        Place.Settings -> SettingsScreen(store, nav)
        Place.Home -> HomeScreen(store, nav)
        is Place.Map -> MapScreen(store, p, nav)
    }
}

@Composable
internal fun Page(back: String?, onBack: () -> Unit, content: @Composable () -> Unit) {
    val p = LocalPalette.current
    Column(
        Modifier.fillMaxSize().background(p.ground).statusBarsPadding().navigationBarsPadding().imePadding()
            .verticalScroll(rememberScrollState()).padding(horizontal = Dim.gap),
        verticalArrangement = Arrangement.spacedBy(Dim.gap),
    ) {
        if (back != null) BackLink(back, onBack) else Gap(8.dp)
        content()
        End()
    }
}

/** A problem from a search, in words. */
@Composable
internal fun say(e: Throwable?): String = stringResource(when ((e as? Transitous.Unavailable)?.kind) {
    Transitous.Unavailable.Kind.Enough -> R.string.err_enough
    Transitous.Unavailable.Kind.Refused -> R.string.err_refused
    Transitous.Unavailable.Kind.Unreadable -> R.string.err_unreadable
    else -> R.string.err_unreachable
})

@Composable
internal fun crowdLabel(c: Crowding): String = stringResource(when (c) {
    Crowding.Low -> R.string.crowd_low; Crowding.Medium -> R.string.crowd_medium
    Crowding.High -> R.string.crowd_high; Crowding.Full -> R.string.crowd_full
})

/** A border country's name in the phone's language. */
internal fun country(name: String): String {
    val code = mapOf("Austria" to "AT", "Belgium" to "BE", "Czech Republic" to "CZ", "Denmark" to "DK", "France" to "FR",
        "Luxembourg" to "LU", "Netherlands" to "NL", "Poland" to "PL", "Switzerland" to "CH")[name] ?: return name
    return Locale("", code).getDisplayCountry(Locale.getDefault())
}

internal fun open(context: Context, url: String) = CustomTabsIntent.Builder().build().launchUrl(context, Uri.parse(url))

// --- where am I ----------------------------------------------------------------------------

internal fun can(context: Context, permission: String) =
    ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

internal fun canLocate(context: Context) =
    can(context, Manifest.permission.ACCESS_FINE_LOCATION) || can(context, Manifest.permission.ACCESS_COARSE_LOCATION)

/** Where the phone is now: a fresh fix if one comes within 15 s, else the newest it knows. */
@SuppressLint("MissingPermission")
internal suspend fun locate(context: Context): Location? {
    if (!canLocate(context)) return null
    val lm = context.getSystemService(LocationManager::class.java)
    val known = listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)
        .mapNotNull { runCatching { lm.getLastKnownLocation(it) }.getOrNull() }.maxByOrNull { it.time }
    if (known != null && System.currentTimeMillis() - known.time < 120_000) return known
    if (Build.VERSION.SDK_INT >= 30) {
        val provider = listOf(LocationManager.NETWORK_PROVIDER, LocationManager.GPS_PROVIDER).firstOrNull { lm.isProviderEnabled(it) }
        if (provider != null) {
            val fresh = withTimeoutOrNull(15_000) {
                suspendCancellableCoroutine<Location?> { cont ->
                    val cancel = CancellationSignal()
                    cont.invokeOnCancellation { cancel.cancel() }
                    lm.getCurrentLocation(provider, cancel, context.mainExecutor) { cont.resume(it) }
                }
            }
            if (fresh != null) return fresh
        }
    }
    return known
}

internal val LOCATION = arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)

// --- find ---------------------------------------------------------------------------------

@Composable
private fun FindScreen(store: Store, nav: Nav<Place>) {
    val p = LocalPalette.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val online by Net.online.collectAsState()
    val rides by store.rides.collectAsState()
    val table by store.plugTable.collectAsState()
    val borders by store.borders.collectAsState()
    val minMinutes by store.minMinutes.collectAsState()
    val useLocation by store.useLocation.collectAsState()

    val pins by store.pins.collectAsState()
    var stations by remember { mutableStateOf(if (store.useLocation.value) store.lastStations() else emptyList()) }
    var here by remember { mutableStateOf<Pair<Double, Double>?>(null) }
    var picked by remember { mutableStateOf<Station?>(null) }
    var chosen by rememberSaveable { mutableStateOf<String?>(null) }
    var searching by remember { mutableStateOf(false) }
    // Pinned first, your favourite leading; then one found by name; then the nearest not already there.
    val shown = remember(pins, stations, picked, here) {
        val all = pins + listOfNotNull(picked) + stations
        all.distinctBy { it.id }.filter { s -> all.none { o -> o !== s && o.id != s.id && km(o.lat, o.lon, s.lat, s.lon) < 0.4 && all.indexOf(o) < all.indexOf(s) } }
            .map { s -> here?.let { (lat, lon) -> s.copy(km = Math.round(km(lat, lon, s.lat, s.lon) * 10) / 10.0) } ?: s }
    }
    // The favourite when it's near enough to mean it (30 km), else the nearest.
    val default = pins.firstOrNull { f -> here?.let { (lat, lon) -> km(lat, lon, f.lat, f.lon) <= FAVOURITE_KM } ?: true }
        ?: stations.firstOrNull() ?: pins.firstOrNull()
    val station = shown.firstOrNull { it.id == chosen } ?: shown.firstOrNull { it.id == default?.id } ?: shown.firstOrNull()
    var reach by remember { mutableStateOf<Journey?>(null) }
    var at by rememberSaveable { mutableStateOf<Long?>(null) }       // null: now
    var board by remember { mutableStateOf<Board?>(null) }
    var more by remember { mutableStateOf<List<Departure>>(emptyList()) }
    var next by remember { mutableStateOf<Long?>(null) }
    var places by remember { mutableStateOf<List<com.anishanilkumar.zugbuero.data.Place>?>(null) }
    var problem by remember { mutableStateOf<Throwable?>(null) }
    var locProblem by remember { mutableStateOf<Int?>(null) }
    var busy by remember { mutableStateOf(false) }
    var locating by remember { mutableStateOf(false) }
    var tick by remember { mutableIntStateOf(0) }
    var again by remember { mutableIntStateOf(0) }

    // Back in the app: ask again when the last answer failed or is a few minutes old. A phone
    // that was asleep (its network paused) then gets a live board without a restart.
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    androidx.compose.runtime.DisposableEffect(lifecycle) {
        val watcher = androidx.lifecycle.LifecycleEventObserver { _, e ->
            if (e == androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
                val b = board
                if (problem != null || b == null || b.offline || System.currentTimeMillis() - b.fetchedAt > 3 * 60_000) { problem = null; again++ }
                if (locProblem != null) { locProblem = null; tick++ }
            }
        }
        lifecycle.addObserver(watcher)
        onDispose { lifecycle.removeObserver(watcher) }
    }

    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (canLocate(context)) { store.setUseLocation(true); tick++ } else locProblem = R.string.location_refused
    }

    // Where am I: only when you've turned it on. The nearest stations, online or from the phone's timetable.
    LaunchedEffect(tick, useLocation) {
        if (!useLocation || !canLocate(context)) return@LaunchedEffect
        locating = true
        val fix = locate(context)
        locating = false
        if (fix == null) { locProblem = R.string.no_location; return@LaunchedEffect }
        here = fix.latitude to fix.longitude
        val found = if (Net.online.value) runCatching { store.search.stations(fix.latitude, fix.longitude) }.getOrNull() else null
        val list = found ?: withContext(Dispatchers.IO) { store.offline.stations(fix.latitude, fix.longitude) }
        if (list.isNotEmpty()) {
            stations = list
            store.keepStations(list)
            locProblem = null
        } else if (stations.isEmpty()) {
            locProblem = if (Net.online.value) R.string.no_station_near else R.string.no_station_offline
        }
    }

    // How soon you can be at a station further than a walk: by anything, from where you are. Leaving now only.
    LaunchedEffect(station?.id, here, at, online) {
        reach = null
        val s = station ?: return@LaunchedEffect
        val (lat, lon) = here ?: return@LaunchedEffect
        if (!online || at != null || km(lat, lon, s.lat, s.lon) < WALK_KM) return@LaunchedEffect
        reach = runCatching { store.search.reach(lat, lon, s.id) }.getOrNull()
    }

    // The board, from Transitous, else the phone's timetable, else the last one saved.
    LaunchedEffect(station?.id, at, minMinutes, online, again) {
        val s = station ?: return@LaunchedEffect
        busy = true; more = emptyList(); places = null
        val live = if (online) runCatching { store.search.departures(s.id, at, minMinutes) } else null
        val got = live?.getOrNull()
        board = when {
            got != null -> got.also { store.keep(it); problem = null }
            else -> withContext(Dispatchers.IO) {
                runCatching { store.offline.departures(s.id, at ?: System.currentTimeMillis(), minMinutes) }.getOrNull()
            } ?: store.board(s.id)
        }
        if (got == null && live != null) problem = live.exceptionOrNull()
        next = board?.next
        busy = false
    }

    Page(null, {}) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.app_name), style = Type.major, color = p.ink)
            Grow()
            // The board on screen, else the last one saved for this station (while it reloads).
            LinkBtn(stringResource(R.string.map), { nav.go(Place.Map((board ?: station?.let { store.board(it.id) })?.let { it.copy(departures = it.departures + more) })) })
            Spacer(Modifier.width(16.dp))
            LinkBtn(stringResource(R.string.log), { nav.go(Place.Log) })
            Spacer(Modifier.width(16.dp))
            LinkBtn(stringResource(R.string.settings), { nav.go(Place.Settings) })
        }
        rides.firstOrNull { it.running }?.let { r ->
            Btn(stringResource(R.string.on_the_train_open, r.line, shortName(r.train.end.name)), { nav.go(Place.Ride(r.id)) }, Modifier.fillMaxWidth(), kind = BtnKind.Warm)
        }
        AwayCard(store)
        MyTrainCard(store) { nav.go(Place.Trip(it)) }
        problem?.let { e -> Problem(say(e)) { problem = null } }
        locProblem?.let { Problem(stringResource(it)) { locProblem = null } }

        if (shown.isEmpty()) {
            Empty(stringResource(R.string.which_station), stringResource(if (useLocation) R.string.which_station_located else R.string.which_station_text)) {
                if (!useLocation || !canLocate(context)) Btn(stringResource(R.string.use_my_location), {
                    if (canLocate(context)) { store.setUseLocation(true); tick++ } else ask.launch(LOCATION)
                }, kind = BtnKind.Quiet)
            }
            if (locating) Help(stringResource(R.string.finding_you))
            StationSearch(store, onPick = { picked = it; chosen = it.id; searching = false })
            Attribution(false)
            return@Page
        }

        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (s in shown) {
                val pin = pins.indexOfFirst { it.id == s.id }
                Chip((if (pin == 0) "★ " else if (pin > 0) "• " else "") + shortName(s.name) + (s.km?.let { " · %.1f km".format(it) } ?: ""),
                    s.id == station?.id, { chosen = s.id })
            }
            Chip(stringResource(R.string.other), searching, { searching = !searching })
        }
        if (searching) StationSearch(store, onPick = { picked = it; chosen = it.id; searching = false })
        station?.let { s ->
            val pin = pins.indexOfFirst { it.id == s.id }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                when {
                    pin < 0 -> LinkBtn(stringResource(R.string.pin_station, shortName(s.name)), { store.pin(s) })
                    else -> {
                        if (pin > 0) LinkBtn(stringResource(R.string.make_favourite), { store.favourite(s.id) })
                        LinkBtn(stringResource(R.string.unpin), { store.unpin(s.id) }, color = p.inkDim)
                    }
                }
            }
            // What a pin does, said where it's done.
            when {
                pin == 0 -> Help(stringResource(R.string.favourite_is))
                pin > 0 -> Help(stringResource(R.string.pinned_is))
            }
            reach?.let { j ->
                Help(stringResource(R.string.reach_line, duration(j.minutes),
                    j.trains.joinToString(", ") { it.line ?: it.mode.lowercase() }.ifEmpty { stringResource(R.string.on_foot) },
                    shortName(s.name), hm(j.arrival)))
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Chip(stringResource(R.string.now), at == null, { at = null })
            Stepper(at?.let { (if (LocalDate.now() != Instant.ofEpochMilli(it).atZone(zone).toLocalDate()) dayOf(it) + " " else "") + hm(it) } ?: stringResource(R.string.leave_at),
                // Back too, up to a few hours: a train you got on without searching, to start the ride on.
                onLess = { at = ((at ?: System.currentTimeMillis()) - 30 * 60_000).coerceAtLeast(System.currentTimeMillis() - EARLIEST_MS) },
                onMore = { at = (at ?: System.currentTimeMillis()) + 30 * 60_000 })
            if (useLocation) {
                if (locating) Stamp(stringResource(R.string.locating))
                else LinkBtn(stringResource(R.string.here_question), { tick++ })
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Stamp(stringResource(R.string.rides_of))
            Stepper(duration(minMinutes) + " +", onLess = { store.setMinMinutes(minMinutes - 15) }, onMore = { store.setMinMinutes(minMinutes + 15) })
        }

        val b = board
        when {
            b == null && busy -> Help(stringResource(R.string.looking))
            b == null -> Empty(stringResource(R.string.no_trains), stringResource(if (online) R.string.try_again else R.string.offline_nothing_saved))
            else -> {
                Stamp(when {
                    b.offline -> stringResource(R.string.from_phone_timetable)
                    System.currentTimeMillis() - b.fetchedAt > 5 * 60_000 -> stringResource(R.string.saved_at, "${dayOf(b.fetchedAt)} ${hm(b.fetchedAt)}")
                    else -> stringResource(R.string.live)
                } + if (b.shorter > 0) " · " + pluralStringResource(R.plurals.shorter_left_out, b.shorter, b.shorter) else "")
                val everything = b.departures + more
                // Trains that leave before you could get there aren't shown (leaving now only).
                val canMake = reach?.let { j -> everything.filter { it.departure >= j.arrival } } ?: everything
                val missed = everything.size - canMake.size
                if (missed > 0) Stamp(pluralStringResource(R.plurals.leave_before_you, missed, missed))
                val earliest = System.currentTimeMillis() - EARLIEST_MS
                if ((at ?: System.currentTimeMillis()) > earliest + 60_000) {
                    LinkBtn(stringResource(R.string.earlier), { at = ((at ?: System.currentTimeMillis()) - 60 * 60_000).coerceAtLeast(earliest) })
                }
                if (canMake.isEmpty()) Help(stringResource(R.string.no_direct_soon, duration(minMinutes)))
                Column {
                    canMake.forEachIndexed { i, d ->
                        TrainRow(d, rides, table, borders, first = i == 0) { nav.go(Place.Trip(d)) }
                    }
                }
                val n = next
                if (n != null && online && !b.offline) {
                    Btn(stringResource(R.string.later), {
                        scope.launch {
                            runCatching { store.search.departures(b.station.id, n + 60_000, minMinutes) }
                                .onSuccess { more = more + it.departures; next = it.next }
                                .onFailure { problem = it }
                        }
                    }, Modifier.fillMaxWidth(), kind = BtnKind.Quiet)
                } else if (n != null && b.offline) {
                    Btn(stringResource(R.string.later), {
                        scope.launch {
                            withContext(Dispatchers.IO) { store.offline.departures(b.station.id, n, minMinutes) }?.let {
                                more = more + it.departures; next = it.next
                            }
                        }
                    }, Modifier.fillMaxWidth(), kind = BtnKind.Quiet)
                }

                Section(stringResource(R.string.with_one_change)) {
                    val pl = places
                    when {
                        !online -> Help(stringResource(R.string.one_change_needs_signal))
                        pl == null -> Btn(stringResource(R.string.show_one_change), {
                            scope.launch {
                                runCatching { store.search.oneChange(b.station.id, at, minMinutes) }
                                    .onSuccess { places = it }.onFailure { problem = it }
                            }
                        }, Modifier.fillMaxWidth())
                        pl.isEmpty() -> Help(stringResource(R.string.nowhere_new))
                        else -> Column {
                            pl.forEachIndexed { i, place ->
                                PlaceRow(place, borders, i == 0) { nav.go(Place.OneChange(b.station, place, at)) }
                            }
                        }
                    }
                }
                if (!b.offline) DayTrips(store, b.station, b.departures + more, minMinutes) { nav.go(Place.Trip(it)) }
            }
        }
        Attribution(b?.offline == true)
    }
}

private const val FAVOURITE_KM = 30.0
/** How far back the board goes: trains you may already be on. */
private const val EARLIEST_MS = 3 * 3600_000L
private const val WALK_KM = 0.8

/** Find a station by name: Transitous when there's signal, the phone's timetable when not. */
@Composable
internal fun StationSearch(store: Store, onPick: (Station) -> Unit, pinnable: Boolean = true) {
    val p = LocalPalette.current
    val online by Net.online.collectAsState()
    var q by remember { mutableStateOf("") }
    var found by remember { mutableStateOf<List<Station>?>(null) }
    var problem by remember { mutableStateOf<Throwable?>(null) }
    LaunchedEffect(q, online) {
        val text = q.trim()
        if (text.length < 2) { found = null; return@LaunchedEffect }
        kotlinx.coroutines.delay(350)     // while typing
        val live = if (online) runCatching { store.search.find(text) } else null
        found = live?.getOrNull() ?: withContext(Dispatchers.IO) { runCatching { store.offline.find(text) }.getOrDefault(emptyList()) }
        problem = live?.exceptionOrNull()
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Field(null, q, { q = it }, placeholder = stringResource(R.string.station_placeholder))
        if (!online) Help(stringResource(R.string.offline_bb_only))
        problem?.let { Stamp(stringResource(R.string.searching_phone, say(it)), color = p.gold, maxLines = 2) }
        val list = found
        if (list != null && list.isEmpty()) Help(stringResource(R.string.no_station_by_name))
        list?.forEachIndexed { i, s ->
            Row(Modifier.fillMaxWidth().then(if (i == 0) Modifier else Modifier.ruleAbove(p.engrave)).heightIn(min = 52.dp)
                .clickable(role = Role.Button) { onPick(s) }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(s.name, Modifier.weight(1f), style = Type.body, color = p.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (pinnable) LinkBtn(stringResource(R.string.pin), { store.pin(s); onPick(s) })
            }
        }
    }
}

@Composable
internal fun Attribution(offline: Boolean) {
    val context = LocalContext.current
    Column {
        LinkBtn(stringResource(R.string.attribution), { open(context, Transitous.SOURCES) }, color = LocalPalette.current.inkDim)
        if (offline) Stamp(stringResource(R.string.vbb_credit))
    }
}

/** One train in the list: when, which, where to and how long, and its marks. */
@Composable
internal fun TrainRow(d: Departure, rides: List<Ride>, table: List<PlugEntry>, borders: Borders?, first: Boolean, onClick: () -> Unit) {
    val p = LocalPalette.current
    Row(
        Modifier.fillMaxWidth().then(if (first) Modifier else Modifier.ruleAbove(p.engrave)).heightIn(min = 72.dp)
            .clickable(role = Role.Button, onClick = onClick).padding(vertical = 10.dp),
        verticalAlignment = Alignment.Top,
    ) {
        // A cancelled train stays in the list, struck through, so it isn't only missing.
        val struck = if (d.cancelled) TextStyle(textDecoration = TextDecoration.LineThrough) else TextStyle()
        Column(Modifier.width(64.dp)) {
            Text(hm(d.departure), style = Type.rowTitle.merge(struck), color = if (d.cancelled) p.inkDim else if (d.delayMinutes >= 3) p.gold else p.ink)
            if (d.delayMinutes >= 3 && !d.cancelled) Stamp("+${d.delayMinutes}", color = p.gold)
            d.track?.let { Stamp(stringResource(R.string.platform_short, it)) }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("${d.line} → ${shortName(d.end.name)}", style = Type.rowTitle.merge(struck), color = if (d.cancelled) p.inkDim else p.ink,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (d.cancelled) Stamp(stringResource(R.string.cancelled), color = p.alert, upper = true)
            else {
                d.endsEarlyAt?.let { Stamp(stringResource(R.string.ends_early_at, shortName(it.name)), color = p.gold, upper = true) }
                Marks(d, rides, table, borders)
            }
        }
        Text(duration(d.minutes), style = Type.bodyStrong.merge(struck), color = if (d.cancelled) p.inkDim else p.arc)
    }
}

/** The marks under a train: starts here, plugs, crowding, dead spots, passport. They wrap; none is cut off. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Marks(d: Departure, rides: List<Ride>, table: List<PlugEntry>, borders: Borders?) {
    val p = LocalPalette.current
    val plug = plugs(d, rides, table)
    val crowd = crowding(d, rides)
    val sig = signal(d, rides)
    val pass = passport(d.stops, borders)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (d.startsHere) Stamp(stringResource(R.string.starts_here), color = p.go, upper = true)
        when (plug.value) {
            "yes" -> Mark(Icons.Plug, stringResource(if (plug.source == PlugSource.Rides) R.string.mark_plugs else R.string.mark_plugs_maybe), p.go)
            "some" -> Mark(Icons.Plug, stringResource(R.string.mark_some), p.gold)
            "no" -> Mark(Icons.Plug, stringResource(R.string.mark_none), p.alert)
        }
        crowd?.let { Stamp(crowdLabel(it.latest), color = if (it.latest >= Crowding.High) p.gold else p.inkDim, upper = true) }
        sig?.takeIf { it.minutes > 0 }?.let { Stamp(stringResource(R.string.min_no_signal, it.minutes), color = p.gold) }
        pass?.let { Mark(Icons.Passport, country(it.country), p.arc) }
    }
}

@Composable
internal fun Mark(icon: ImageVector, text: String, color: Color) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, Modifier.size(16.dp), tint = color)
        Spacer(Modifier.width(4.dp))
        Stamp(text, color = color, upper = true)
    }
}

@Composable
private fun PlaceRow(place: com.anishanilkumar.zugbuero.data.Place, borders: Borders?, first: Boolean, onClick: () -> Unit) {
    val p = LocalPalette.current
    Row(
        Modifier.fillMaxWidth().then(if (first) Modifier else Modifier.ruleAbove(p.engrave)).heightIn(min = 56.dp)
            .clickable(role = Role.Button, onClick = onClick).padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(shortName(place.name), Modifier.weight(1f), style = Type.body, color = p.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
        passportNear(place.lat, place.lon, borders)?.let { Mark(Icons.Passport, country(it.country), p.arc); Spacer(Modifier.width(12.dp)) }
        Text(duration(place.minutes), style = Type.bodyStrong, color = p.arc)
    }
}

// --- one train ------------------------------------------------------------------------------

@Composable
private fun TripScreen(store: Store, d: Departure, nav: Nav<Place>, past: Boolean = false) {
    val p = LocalPalette.current
    val context = LocalContext.current
    val online by Net.online.collectAsState()
    val rides by store.rides.collectAsState()
    val table by store.plugTable.collectAsState()
    val borders by store.borders.collectAsState()
    val home by store.home.collectAsState()
    val recordSignal by store.recordSignal.collectAsState()
    val ctx = LocalContext.current
    var homeBy by remember { mutableStateOf<Result<Journey?>?>(null) }
    var asking by remember { mutableStateOf(false) }
    val (live, now) = rememberLive(store, d)
    val stops = stopsOf(d, live)
    val at = whereNow(stops, now)

    LaunchedEffect(d.trip, home, online) {
        val h = home ?: return@LaunchedEffect
        if (!online) return@LaunchedEffect
        val from = d.end.id ?: "%.5f,%.5f".format(Locale.ROOT, d.end.lat, d.end.lon)
        homeBy = runCatching { store.search.homeBy(from, h, d.arrival) }
    }

    Page(stringResource(R.string.trains), { nav.back() }) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("${d.line} → ${shortName(d.end.name)}", style = Type.major, color = p.ink)
            Stamp(listOfNotNull(d.track?.let { stringResource(R.string.platform, it) }, d.operator.takeIf { it.isNotBlank() }).joinToString(" · "), maxLines = 2)
        }
        Row(verticalAlignment = Alignment.Bottom) {
            Column {
                Label(stringResource(R.string.leaves))
                Text(hm(d.departure), style = Type.readout, color = p.ink)
            }
            Spacer(Modifier.width(24.dp))
            Column {
                Label(stringResource(R.string.arrives))
                Text(hm(d.arrival), style = Type.readout, color = p.ink)
            }
            Grow()
            Text(duration(d.minutes), style = Type.readout, color = p.arc)
        }
        if (d.offline) Help(stringResource(R.string.offline_no_live))
        when {
            d.cancelled -> Text(stringResource(R.string.cancelled), style = Type.bodyStrong, color = p.alert)
            d.endsEarlyAt != null -> Text(stringResource(R.string.ends_early_long, shortName(d.endsEarlyAt!!.name), shortName(d.end.name)),
                style = Type.bodyStrong, color = p.gold)
            d.delayMinutes >= 3 -> Text(stringResource(R.string.late_planned, d.delayMinutes, hm(d.scheduledDeparture)), style = Type.bodyStrong, color = p.gold)
            d.realtime -> Stamp(stringResource(R.string.on_time_live))
        }
        if (!d.cancelled) WhereLine(stops, at, live, d.offline)
        if (!past && !d.offline && !d.cancelled) MyTrain(store, d)
        // Looked up to log a ride you took: that comes first.
        if (past) LogPast(store, d) { nav.replace(Place.Ride(it.id)) }

        Section(stringResource(R.string.stops)) {
            StopLine(stops, indexOf(stops, d.stops.first()).coerceAtLeast(0), indexOf(stops, d.end).takeIf { it >= 0 } ?: stops.lastIndex,
                if (d.cancelled) null else at)
        }

        if (!past && !d.cancelled) HolesSection(store, d, live)
        Section(stringResource(R.string.on_board)) {
            Fact(stringResource(R.string.seats), if (d.startsHere) stringResource(R.string.seats_starts_here)
                else d.origin?.let { stringResource(R.string.comes_from, shortName(it)) } ?: stringResource(R.string.comes_from_elsewhere))
            val plug = plugs(d, rides, table)
            Fact(stringResource(R.string.plugs), when (plug.source) {
                PlugSource.Rides -> stringResource(R.string.plugs_rides,
                    stringResource(when (plug.value) { "yes" -> R.string.yes; "some" -> R.string.sometimes; else -> R.string.no }), plug.rides, d.line)
                PlugSource.Table -> stringResource(R.string.plugs_table,
                    stringResource(when (plug.value) { "yes" -> R.string.probably; "some" -> R.string.on_some_trains; else -> R.string.probably_not }),
                    plug.trains?.let { " ($it)" } ?: "")
                PlugSource.Unknown -> stringResource(R.string.plugs_unknown)
            })
            val crowd = crowding(d, rides)
            Fact(stringResource(R.string.crowding), crowd?.let {
                stringResource(R.string.crowding_seen, crowdLabel(it.latest), pluralStringResource(R.plurals.rides, it.rides, it.rides), crowdLabel(it.worst).lowercase())
            } ?: stringResource(R.string.not_known_yet))
            val sig = signal(d, rides)
            Fact(stringResource(R.string.signal), when {
                sig == null -> stringResource(R.string.signal_none_recorded, d.line)
                sig.spots.isEmpty() -> stringResource(R.string.signal_no_dead)
                else -> sig.spots.joinToString("\n") { ctx.getString(R.string.dead_spot, it.minutes, shortName(it.from), shortName(it.to)) }
            })
            // Where the train really ends: a shortened run stops before its planned end.
            passport(d.stops, borders)?.let { PassportLine(it, (d.endsEarlyAt ?: d.end).name) }
        }

        if (!past) Section(stringResource(R.string.home_by)) {
            val h = home
            val r = homeBy
            when {
                h == null -> { Help(stringResource(R.string.home_by_set)); LinkBtn(stringResource(R.string.choose_home), { nav.go(Place.Home) }) }
                !online -> Help(stringResource(R.string.needs_signal))
                r == null -> Help(stringResource(R.string.looking))
                r.isFailure -> Help(say(r.exceptionOrNull()))
                r.getOrNull() == null -> Help(stringResource(R.string.home_none, shortName(d.end.name)))
                else -> {
                    val j = r.getOrNull()!!
                    val nextDay = Instant.ofEpochMilli(j.arrival).atZone(zone).toLocalDate() != Instant.ofEpochMilli(d.arrival).atZone(zone).toLocalDate()
                    Text(hm(j.arrival) + if (nextDay) " " + stringResource(R.string.next_day) else "", style = Type.readout, color = p.ink)
                    Help(stringResource(R.string.turning_back, shortName(d.end.name), j.trains.joinToString(", ") { it.line ?: it.mode.lowercase() }))
                }
            }
        }

        // A train that has arrived (or one looked up to log): log the ride you took on it.
        if (past) {}
        else if (System.currentTimeMillis() > d.arrival) LogPast(store, d) { nav.replace(Place.Ride(it.id)) }
        else if (asking) Ask(onStart = { crowd, plug ->
            val r = store.start(d, crowd, plug)
            if (r.tracked) Recorder.start(context)
            asking = false
            nav.replace(Place.Ride(r.id))
        }, onCancel = { asking = false })
        else StartRide(recordSignal) { asking = true }

        Attribution(d.offline)
    }
}

@Composable
private fun PassportLine(it: Passport, end: String) {
    val p = LocalPalette.current
    val context = LocalContext.current
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Passport, null, Modifier.size(20.dp), tint = p.arc)
            Spacer(Modifier.width(8.dp))
            Text(if (it.crosses) stringResource(R.string.passport_crosses, country(it.country))
                else stringResource(R.string.passport_near, shortName(end), it.km.coerceAtLeast(1.0).toInt(), country(it.country)),
                style = Type.body, color = p.ink)
        }
        // The official word on what to carry, as Play's Misleading Claims policy asks.
        LinkBtn(stringResource(R.string.passport_rules), { open(context, context.getString(R.string.src_travel_docs_url)) })
    }
}

@Composable
internal fun Fact(label: String, text: String) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Stamp(label, upper = true)
        Text(text, style = Type.body, color = LocalPalette.current.ink)
    }
}

/** Start ride, asking first for what it needs: notifications (delays), and the location only when signal is recorded. */
@Composable
private fun StartRide(recordSignal: Boolean, onGo: () -> Unit) {
    val context = LocalContext.current
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { onGo() }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Btn(stringResource(R.string.start_ride), {
            val want = buildList {
                if (recordSignal) add(Manifest.permission.ACCESS_FINE_LOCATION)
                if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
            }.filter { !can(context, it) }
            if (want.isEmpty()) onGo() else ask.launch(want.toTypedArray())
        }, Modifier.fillMaxWidth(), kind = BtnKind.Primary, icon = Icons.Train, minHeight = 56.dp)
        Help(stringResource(if (recordSignal) R.string.ride_records_signal else R.string.ride_no_signal))
    }
}

/** The two questions as the ride begins: how crowded, and is there a plug. Both may be skipped. */
@Composable
private fun Ask(onStart: (Crowding?, Boolean?) -> Unit, onCancel: () -> Unit) {
    var crowd by remember { mutableStateOf<Crowding?>(null) }
    var plug by remember { mutableStateOf<Boolean?>(null) }
    Section(stringResource(R.string.starting_ride)) {
        Stamp(stringResource(R.string.how_crowded_q), upper = true)
        CrowdingChips(crowd) { crowd = it }
        Stamp(stringResource(R.string.plug_q), upper = true)
        PlugChips(plug) { plug = it }
        Help(stringResource(R.string.answers_stay))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Btn(stringResource(R.string.start), { onStart(crowd, plug) }, Modifier.weight(1f), kind = BtnKind.Primary)
            Btn(stringResource(R.string.cancel), onCancel, kind = BtnKind.Quiet)
        }
    }
}

@Composable
internal fun CrowdingChips(value: Crowding?, onChange: (Crowding?) -> Unit) {
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (c in Crowding.entries) Chip(crowdLabel(c), value == c, { onChange(if (value == c) null else c) })
    }
}

@Composable
internal fun PlugChips(value: Boolean?, onChange: (Boolean?) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Chip(stringResource(R.string.yes), value == true, { onChange(if (value == true) null else true) })
        Chip(stringResource(R.string.no), value == false, { onChange(if (value == false) null else false) })
    }
}

// --- one change -----------------------------------------------------------------------------

@Composable
private fun OneChangeScreen(store: Store, place: Place.OneChange, nav: Nav<Place>) {
    val p = LocalPalette.current
    val borders by store.borders.collectAsState()
    var journeys by remember { mutableStateOf<Result<List<Journey>>?>(null) }
    LaunchedEffect(place) { journeys = runCatching { store.search.plan(place.from.id, place.place.id, place.at) } }
    Page(stringResource(R.string.trains), { nav.back() }) {
        Text(shortName(place.place.name), style = Type.major, color = p.ink)
        Stamp(stringResource(R.string.one_change_from, shortName(place.from.name), duration(place.place.minutes)))
        passportNear(place.place.lat, place.place.lon, borders)?.let {
            Mark(Icons.Passport, if (it.crosses) stringResource(R.string.in_country, country(it.country))
                else stringResource(R.string.km_from_country, it.km.coerceAtLeast(1.0).toInt(), country(it.country)), p.arc)
        }
        val r = journeys
        when {
            r == null -> Help(stringResource(R.string.looking))
            r.isFailure -> Problem(say(r.exceptionOrNull()))
            r.getOrNull()!!.isEmpty() -> Empty(stringResource(R.string.no_journey), stringResource(R.string.no_journey_text))
            else -> for (j in r.getOrNull()!!) {
                Section("${hm(j.departure)} → ${hm(j.arrival)} · ${duration(j.minutes)}") {
                    val trains = j.trains
                    trains.forEachIndexed { i, leg ->
                        Row(Modifier.fillMaxWidth().clickable(role = Role.Button) {
                            leg.asDeparture()?.let { nav.go(Place.Trip(it)) }
                        }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("${leg.line ?: leg.mode} → ${shortName(leg.stops.last().name)}", style = Type.bodyStrong, color = p.ink)
                                Stamp("${hm(leg.departure)} ${shortName(leg.stops.first().name)} · ${duration(leg.minutes)}")
                            }
                            Stamp("›", color = p.arc)
                        }
                        if (i < trains.lastIndex) {
                            val wait = ((trains[i + 1].departure - leg.arrival) / 60_000).toInt()
                            Stamp(stringResource(R.string.change_at, shortName(leg.stops.last().name), wait), color = if (wait < 5) p.gold else p.inkDim)
                        }
                    }
                }
            }
        }
        Attribution(false)
    }
}

// --- a ride ------------------------------------------------------------------------------------

@Composable
private fun RideScreen(store: Store, id: String, nav: Nav<Place>) {
    val p = LocalPalette.current
    val context = LocalContext.current
    val rides by store.rides.collectAsState()
    val ride = rides.firstOrNull { it.id == id }
    if (ride == null) {
        Page(stringResource(R.string.app_name), { nav.reset() }) { Empty(stringResource(R.string.no_such_ride), stringResource(R.string.no_such_ride_text)) }
        return
    }
    val ctx = LocalContext.current
    var note by remember(id) { mutableStateOf(ride.note) }
    // A ride that has ended is drawn as it was planned: no asking how it runs.
    val (live, now) = if (ride.running) rememberLive(store, ride.train) else null to System.currentTimeMillis()
    val stops = stopsOf(ride.train, live)
    val at = whereNow(stops, now)
    var deleting by remember { mutableStateOf(false) }
    Page(stringResource(if (nav.stack.size > 1 && nav.stack[nav.stack.size - 2] == Place.Log) R.string.log else R.string.app_name), { nav.back() }) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("${ride.line} → ${shortName(ride.train.end.name)}", style = Type.major, color = p.ink)
            Stamp(listOf(dayOf(ride.startedAt), "${hm(ride.startedAt)}–${ride.endedAt?.let { hm(it) } ?: stringResource(R.string.now_lower)}",
                ride.endedAt?.let { duration(((it - ride.startedAt) / 60_000).toInt()) } ?: stringResource(R.string.running)).joinToString(" · "))
        }
        if (ride.running) WhereLine(stops, at, live, ride.train.offline)
        if (ride.running) {
            Btn(stringResource(R.string.end_ride), { if (ride.tracked) Recorder.end(context); store.end(ride.id) }, Modifier.fillMaxWidth(), kind = BtnKind.Warm, minHeight = 56.dp)
            Help(stringResource(if (ride.tracked) R.string.recording_help else R.string.not_recording_help))
        }
        // On a ride, where the train is comes first; once it's over, the stops are a record at the end.
        if (ride.running) Section(stringResource(R.string.stops)) {
            StopLine(stops, indexOf(stops, ride.train.stops.first()).coerceAtLeast(0),
                indexOf(stops, ride.train.end).takeIf { it >= 0 } ?: stops.lastIndex, if (ride.running) at else null)
        }
        if (ride.running) HolesSection(store, ride.train, live, ride.shape, ride.id)
        if (ride.running && !ride.train.offline) GoBack(store, ride.train, live)
        Section(stringResource(R.string.how_crowded)) { CrowdingChips(ride.crowding) { c -> store.edit(ride.id) { it.copy(crowding = c) } } }
        Section(stringResource(R.string.plug_at_seat)) { PlugChips(ride.plugs) { v -> store.edit(ride.id) { it.copy(plugs = v) } } }
        Section(stringResource(R.string.signal)) {
            val track = ride.track
            if (track.size < 2) Help(stringResource(when {
                !ride.tracked -> R.string.signal_off_for_ride
                ride.running -> R.string.first_readings
                else -> R.string.no_signal_recorded
            }))
            else {
                SignalStrip(track)
                val spots = deadSpots(ride)
                Help(if (spots.isEmpty()) stringResource(R.string.no_dead_spots)
                    else spots.joinToString("\n") { ctx.getString(R.string.dead_spot, it.minutes, shortName(it.from), shortName(it.to)) })
                track.map { it.net }.filter { it.isNotBlank() && it != "none" }.groupingBy { it }.eachCount().maxByOrNull { it.value }?.let {
                    Stamp(stringResource(R.string.mostly, it.key))
                }
            }
        }
        Section(stringResource(R.string.note)) {
            Field(null, note, { note = it }, placeholder = stringResource(R.string.note_placeholder), minLines = 2)
            if (note != ride.note) Btn(stringResource(R.string.save_note), { store.edit(ride.id) { it.copy(note = note.trim()) } }, kind = BtnKind.Primary)
        }
        if (!ride.running) Section(stringResource(R.string.stops)) {
            StopLine(stops, indexOf(stops, ride.train.stops.first()).coerceAtLeast(0), indexOf(stops, ride.train.end).takeIf { it >= 0 } ?: stops.lastIndex, null)
        }
        if (!ride.running) {
            if (deleting) Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.delete_ride_q), Modifier.weight(1f), style = Type.body, color = p.ink)
                Btn(stringResource(R.string.delete), { store.delete(ride.id); nav.back() }, kind = BtnKind.Danger)
                Btn(stringResource(R.string.keep), { deleting = false }, kind = BtnKind.Quiet)
            } else LinkBtn(stringResource(R.string.delete_ride), { deleting = true }, color = p.alert)
        }
    }
}

/** The ride's signal as one bar: green where it was good, gold at one bar, red with none. */
@Composable
private fun SignalStrip(track: List<Signal>) {
    val p = LocalPalette.current
    Row(Modifier.fillMaxWidth().height(14.dp)) {
        for (s in strip(track)) {
            if (s.share <= 0f) continue
            Box(Modifier.weight(s.share).height(14.dp).background(when (s.kind) { 0 -> p.alert; 1 -> p.gold; else -> p.go }))
        }
    }
    Row {
        Stamp(hm(track.first().at))
        Grow()
        Stamp(hm(track.last().at))
    }
}

// --- the log ------------------------------------------------------------------------------------

@Composable
private fun LogScreen(store: Store, nav: Nav<Place>) {
    val p = LocalPalette.current
    val rides by store.rides.collectAsState()
    Page(stringResource(R.string.app_name), { nav.back() }) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.rides_title), style = Type.major, color = p.ink)
            Grow()
            if (rides.isNotEmpty()) LinkBtn(stringResource(R.string.map), { nav.go(Place.Map(null)) })
        }
        Btn(stringResource(R.string.add_past), { nav.go(Place.AddPast) }, Modifier.fillMaxWidth(), kind = BtnKind.Quiet)
        if (rides.isEmpty()) { Empty(stringResource(R.string.no_rides), stringResource(R.string.no_rides_text)); return@Page }
        val minutes = rides.mapNotNull { r -> r.endedAt?.let { ((it - r.startedAt) / 60_000).toInt() } }.sum()
        val places = rides.map { shortName(it.train.end.name) }.toSet().size
        Stamp(pluralStringResource(R.plurals.rides, rides.size, rides.size) + " · " + stringResource(R.string.on_trains, duration(minutes)) +
            " · " + pluralStringResource(R.plurals.places, places, places))
        Column {
            rides.forEachIndexed { i, r ->
                val dead = deadSpots(r).sumOf { it.minutes }
                val meta = listOfNotNull(
                    dayOf(r.startedAt),
                    r.endedAt?.let { duration(((it - r.startedAt) / 60_000).toInt()) } ?: stringResource(R.string.running),
                    r.crowding?.let { stringResource(R.string.crowding_x, crowdLabel(it).lowercase()) },
                    r.plugs?.let { stringResource(if (it) R.string.plug else R.string.no_plug) },
                    dead.takeIf { it > 0 }?.let { stringResource(R.string.min_no_signal, it) },
                ).joinToString(" · ")
                Row(Modifier.fillMaxWidth().then(if (i == 0) Modifier else Modifier.ruleAbove(p.engrave)).heightIn(min = 64.dp)
                    .clickable(role = Role.Button) { nav.go(Place.Ride(r.id)) }.padding(vertical = 10.dp)) {
                    Column(Modifier.weight(1f)) {
                        Text("${r.line} ${shortName(r.train.stops.first().name)} → ${shortName(r.train.end.name)}", style = Type.rowTitle, color = p.ink,
                            maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Stamp(meta, maxLines = 2)
                        if (r.note.isNotBlank()) Text(r.note, style = Type.small, color = p.inkDim, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}

