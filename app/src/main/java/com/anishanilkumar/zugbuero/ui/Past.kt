package com.anishanilkumar.zugbuero.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.anishanilkumar.zugbuero.R
import com.anishanilkumar.zugbuero.core.Nav
import com.anishanilkumar.zugbuero.core.Net
import com.anishanilkumar.zugbuero.data.Board
import com.anishanilkumar.zugbuero.data.Crowding
import com.anishanilkumar.zugbuero.data.Departure
import com.anishanilkumar.zugbuero.data.Ride
import com.anishanilkumar.zugbuero.data.Station
import com.anishanilkumar.zugbuero.data.Store
import com.anishanilkumar.zugbuero.data.hm
import com.anishanilkumar.zugbuero.data.shortName
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/*
 * Rides you took without starting them here: find the train (the station you got
 * on at, the day, about when), then log it on its page: where you got off, the
 * answers, a note.
 */

/** How many days back a ride can be added: Transitous and the phone's timetable know about that far. */
private const val DAYS_BACK = 7

@Composable
internal fun AddPastScreen(store: Store, nav: Nav<Place>) {
    val p = LocalPalette.current
    val online by Net.online.collectAsState()
    val pins by store.pins.collectAsState()
    val rides by store.rides.collectAsState()
    val table by store.plugTable.collectAsState()
    val borders by store.borders.collectAsState()
    val zone = ZoneId.systemDefault()
    // The stations you're likely to have got on at: pinned, the nearest last found, where your rides began.
    val known = remember(pins, rides) {
        (pins + store.lastStations() + rides.mapNotNull { r -> r.train.stops.first().let { s -> s.id?.let { Station(it, s.name, s.lat, s.lon) } } })
            .distinctBy { shortName(it.name).lowercase() }.take(8)
    }
    var picked by remember { mutableStateOf<Station?>(null) }
    var searching by remember { mutableStateOf(false) }
    val station = picked ?: known.firstOrNull()
    var daysAgo by rememberSaveable { mutableIntStateOf(0) }
    val day = LocalDate.now(zone).minusDays(daysAgo.toLong())
    // About when: two hours ago today, eight in the morning on another day; moved in half hours, within the day.
    var minuteOfDay by rememberSaveable { mutableIntStateOf((LocalTime.now(zone).toSecondOfDay() / 60 - 120).coerceAtLeast(0) / 30 * 30) }
    val at = day.atStartOfDay(zone).toInstant().toEpochMilli() + minuteOfDay * 60_000L
    var board by remember { mutableStateOf<Board?>(null) }
    var busy by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<Throwable?>(null) }

    LaunchedEffect(station?.id, at, online) {
        val s = station ?: return@LaunchedEffect
        busy = true; problem = null
        val live = if (online) runCatching { store.search.departures(s.id, at, 0) } else null
        board = live?.getOrNull() ?: withContext(Dispatchers.IO) { runCatching { store.offline.departures(s.id, at, 0) }.getOrNull() }
        if (board == null) problem = live?.exceptionOrNull()
        busy = false
    }

    Page(stringResource(R.string.log), { nav.back() }) {
        Text(stringResource(R.string.add_past_title), style = Type.major, color = p.ink)
        Help(stringResource(R.string.add_past_help, DAYS_BACK))
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (s in known) Chip(shortName(s.name), s.id == station?.id && !searching, { picked = s; searching = false })
            picked?.takeIf { p0 -> known.none { it.id == p0.id } }?.let { Chip(shortName(it.name), !searching, { searching = false }) }
            Chip(stringResource(R.string.other), searching, { searching = !searching })
        }
        if (searching || station == null) StationSearch(store, onPick = { picked = it; searching = false }, pinnable = false)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (n in 0 until DAYS_BACK) {
                val label = when (n) { 0 -> stringResource(R.string.today); 1 -> stringResource(R.string.yesterday)
                    else -> dayOf(day.plusDays((daysAgo - n).toLong()).atStartOfDay(zone).toInstant().toEpochMilli()) }
                Chip(label, n == daysAgo, { if (daysAgo == 0 && n > 0) minuteOfDay = 8 * 60; daysAgo = n })
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Stamp(stringResource(R.string.from_about))
            Stepper(hm(at), onLess = { minuteOfDay = (minuteOfDay - 30).coerceAtLeast(0) }, onMore = { minuteOfDay = (minuteOfDay + 30).coerceAtMost(23 * 60 + 30) })
        }
        val b = board
        when {
            station == null -> {}
            busy && b == null -> Help(stringResource(R.string.looking))
            b == null -> Help(problem?.let { say(it) } ?: stringResource(R.string.past_none))
            b.departures.isEmpty() -> Help(stringResource(R.string.past_none))
            else -> {
                if (b.offline) Stamp(stringResource(R.string.from_phone_timetable))
                Column {
                    b.departures.forEachIndexed { i, d ->
                        TrainRow(d, rides, table, borders, first = i == 0) { nav.go(Place.Trip(d, past = true)) }
                    }
                }
            }
        }
        Attribution(b?.offline == true)
    }
}

/**
 * On a train's page, for a ride you took on it: where you got off (its end, unless
 * you say), how crowded, a plug, a note. Saved as finished, as the timetable had it.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun LogPast(store: Store, d: Departure, onSaved: (Ride) -> Unit) {
    var off by remember(d.trip) { mutableIntStateOf(d.stops.lastIndex) }
    var crowd by remember { mutableStateOf<Crowding?>(null) }
    var plug by remember { mutableStateOf<Boolean?>(null) }
    var note by remember { mutableStateOf("") }
    if (d.stops.size < 2) return
    Section(stringResource(R.string.log_ride)) {
        Stamp(stringResource(R.string.got_off), upper = true)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            for (i in 1..d.stops.lastIndex) {
                val s = d.stops[i]
                if (s.cancelled) continue
                Chip(shortName(s.name) + (s.time?.let { " " + hm(it) } ?: ""), i == off, { off = i })
            }
        }
        Stamp(stringResource(R.string.how_crowded), upper = true)
        CrowdingChips(crowd) { crowd = it }
        Stamp(stringResource(R.string.plug_at_seat), upper = true)
        PlugChips(plug) { plug = it }
        Field(null, note, { note = it }, placeholder = stringResource(R.string.note_placeholder), minLines = 2, onPanel = true)
        Btn(stringResource(R.string.save_ride), { onSaved(store.addPast(d, off, crowd, plug, note)) }, Modifier.fillMaxWidth(), kind = BtnKind.Primary)
        Help(stringResource(R.string.log_ride_help))
    }
}
