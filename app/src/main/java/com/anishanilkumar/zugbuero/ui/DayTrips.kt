package com.anishanilkumar.zugbuero.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.anishanilkumar.zugbuero.R
import com.anishanilkumar.zugbuero.core.Net
import com.anishanilkumar.zugbuero.data.DayTrip
import com.anishanilkumar.zugbuero.data.Departure
import com.anishanilkumar.zugbuero.data.Station
import com.anishanilkumar.zugbuero.data.Store
import com.anishanilkumar.zugbuero.data.dayTrips
import com.anishanilkumar.zugbuero.data.duration
import com.anishanilkumar.zugbuero.data.hm
import com.anishanilkumar.zugbuero.data.shortName
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/**
 * On the board: day trips from here. Back home (or here, without a home) by a time,
 * with at least so long there; out on the board's trains. One search when asked.
 */
@Composable
internal fun DayTrips(store: Store, from: Station, trains: List<Departure>, minRide: Int, onOpen: (Departure) -> Unit) {
    val p = LocalPalette.current
    val scope = rememberCoroutineScope()
    val online by Net.online.collectAsState()
    val home by store.home.collectAsState()
    val zone = ZoneId.systemDefault()
    var backBy by rememberSaveable { mutableIntStateOf(20 * 60) }          // minutes of the day
    var there by rememberSaveable { mutableIntStateOf(120) }
    var trips by remember(from.id) { mutableStateOf<List<DayTrip>?>(null) }
    var busy by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<Throwable?>(null) }
    // Back by today, or tomorrow when that time has gone (from the board's first train).
    val start = trains.minOfOrNull { it.departure } ?: System.currentTimeMillis()
    val day = java.time.Instant.ofEpochMilli(start).atZone(zone).toLocalDate()
    val byToday = day.atTime(LocalTime.of(backBy / 60, backBy % 60)).atZone(zone).toInstant().toEpochMilli()
    val by = if (byToday > start) byToday else byToday + 86_400_000L
    Section(stringResource(R.string.day_trips)) {
        if (!online) { Help(stringResource(R.string.needs_signal)); return@Section }
        Help(stringResource(if (home != null) R.string.day_trips_help_home else R.string.day_trips_help_here, shortName(from.name)))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Stamp(stringResource(R.string.back_by))
            Stepper(hm(by), onLess = { backBy = (backBy - 30).coerceAtLeast(10 * 60); trips = null }, onMore = { backBy = (backBy + 30).coerceAtMost(23 * 60 + 30); trips = null })
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Stamp(stringResource(R.string.at_least_there))
            Stepper(duration(there), onLess = { there = (there - 30).coerceAtLeast(30); trips = null }, onMore = { there = (there + 30).coerceAtMost(8 * 60); trips = null })
        }
        val list = trips
        when {
            busy -> Help(stringResource(R.string.looking))
            list == null -> Btn(stringResource(R.string.find_day_trips), {
                busy = true; problem = null
                scope.launch {
                    runCatching { store.search.backBy(home?.place ?: from.id, by) }
                        .onSuccess { trips = dayTrips(trains, it, there, minRide) }
                        .onFailure { problem = it }
                    busy = false
                }
            }, Modifier.fillMaxWidth())
            list.isEmpty() -> Help(stringResource(R.string.no_day_trips, duration(there), hm(by)))
            else -> Column {
                list.forEachIndexed { i, t ->
                    Column(Modifier.fillMaxWidth().then(if (i == 0) Modifier else Modifier.ruleAbove(p.engrave))
                        .clickable(role = Role.Button) { onOpen(t.out) }.padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(stringResource(R.string.day_trip_title, shortName(t.name), duration(t.thereMinutes)), style = Type.bodyStrong, color = p.ink)
                        Stamp(stringResource(R.string.day_trip_out, t.out.line, hm(t.out.departure), hm(t.arrive), duration(t.outMinutes)), maxLines = 2)
                        Stamp(stringResource(if (home != null) R.string.day_trip_back_home else R.string.day_trip_back_here,
                            hm(t.leave), hm(t.backAt), shortName(from.name)), maxLines = 2)
                    }
                }
            }
        }
        problem?.let { Help(say(it), color = p.gold) }
    }
}
