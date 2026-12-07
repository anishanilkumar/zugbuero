package com.anishanilkumar.zugbuero.ui

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.anishanilkumar.zugbuero.R
import com.anishanilkumar.zugbuero.core.Net
import com.anishanilkumar.zugbuero.data.Departure
import com.anishanilkumar.zugbuero.data.Live
import com.anishanilkumar.zugbuero.data.LiveStop
import com.anishanilkumar.zugbuero.data.Store
import com.anishanilkumar.zugbuero.data.TrainAlerts
import com.anishanilkumar.zugbuero.data.TrainAt
import com.anishanilkumar.zugbuero.data.Transitous
import com.anishanilkumar.zugbuero.data.Way
import com.anishanilkumar.zugbuero.data.duration
import com.anishanilkumar.zugbuero.data.hm
import com.anishanilkumar.zugbuero.data.indexOf
import com.anishanilkumar.zugbuero.data.planned
import com.anishanilkumar.zugbuero.data.shortName
import com.anishanilkumar.zugbuero.data.shape
import com.anishanilkumar.zugbuero.data.stopsAhead
import com.anishanilkumar.zugbuero.data.waysBack
import com.anishanilkumar.zugbuero.data.whereNow
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers

/*
 * One train as it runs: its stops on a line that fills as it goes by, where it is
 * now, the train you'll take next, and (on a ride) where to get off to go back.
 */

/** A train as it runs now, asked again every minute while it's on screen; null until the first answer (or offline). */
@Composable
internal fun rememberLive(store: Store, d: Departure): Pair<Live?, Long> {
    val online by Net.online.collectAsState()
    var live by remember(d.trip) { mutableStateOf<Live?>(null) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(d.trip, online) {
        while (true) {
            if (online && !d.offline && System.currentTimeMillis() < d.arrival + 30 * 60_000) {
                runCatching { store.search.live(d.trip) }.getOrNull()?.takeIf { it.found && it.stops.size >= 2 }?.let { live = it }
            }
            now = System.currentTimeMillis()
            delay(60_000)
        }
    }
    return live to now
}

/** The stops to draw for [d]: the whole train when it's known live, else your part of it as planned. */
internal fun stopsOf(d: Departure, live: Live?): List<LiveStop> = live?.stops ?: d.planned()

/** "Now between Blankenfelde and Südkreuz." */
@Composable
internal fun WhereLine(stops: List<LiveStop>, at: TrainAt?, live: Live?, offline: Boolean) {
    val p = LocalPalette.current
    if (at == null) return
    when {
        live?.realtime == true -> Text(TrainAlerts.whereWords(LocalContext.current, stops, at), style = Type.bodyStrong, color = p.arc)
        // No live times to be had: say so, rather than guess where it is. Still asking: nothing yet.
        offline || live != null -> Help(stringResource(R.string.by_timetable))
    }
}

/**
 * The stops on a vertical line, as the DB app draws them: filled up to where the
 * train is, the dots of the stops it has passed filled. Your stop ([board]) and the
 * end of your ride ([end]) are bold; stops before yours are dim and folded away
 * but for the last two, so you see it coming.
 */
@Composable
internal fun StopLine(stops: List<LiveStop>, board: Int, end: Int, at: TrainAt?) {
    val p = LocalPalette.current
    var earlier by remember { mutableStateOf(false) }
    val first = if (earlier) 0 else (board - 2).coerceAtLeast(0)
    Column {
        if (first > 0) LinkBtn(pluralStringResource(R.plurals.earlier_stops, first, first), { earlier = true }, color = p.inkDim)
        for (i in first..stops.lastIndex) {
            val s = stops[i]
            val mine = i == board || i == end
            val outside = i < board || i > end
            // How much of the line is filled above and below this stop's dot.
            val above = when {
                i == first || at == null -> 0f
                at.kind == TrainAt.Kind.Between && i in (at.from + 1)..at.to -> if (i == at.to) ((at.share - 0.5f) * 2).coerceIn(0f, 1f) else 1f
                else -> if (at.passed(i)) 1f else 0f
            }
            val below = when {
                i == stops.lastIndex || at == null -> 0f
                at.kind == TrainAt.Kind.Arrived -> 1f
                at.kind == TrainAt.Kind.Between && i == at.from -> (at.share * 2).coerceIn(0f, 1f)
                at.kind == TrainAt.Kind.Between && i in (at.from + 1) until at.to -> 1f
                else -> if (at.passed(i) && i < at.from) 1f else 0f
            }
            val passed = at?.passed(i) == true
            val here = at?.kind == TrainAt.Kind.At && at.from == i
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min).heightIn(min = 40.dp)) {
                Box(Modifier.width(24.dp).fillMaxHeight().drawBehind {
                    val x = size.width / 2
                    val dotY = 11.dp.toPx()
                    val w = 3.dp.toPx()
                    if (i > first) {
                        drawLine(p.engrave, Offset(x, 0f), Offset(x, dotY), w)
                        if (above > 0f) drawLine(p.arc, Offset(x, 0f), Offset(x, dotY * above), w)
                    }
                    if (i < stops.lastIndex) {
                        drawLine(p.engrave, Offset(x, dotY), Offset(x, size.height), w)
                        if (below > 0f) drawLine(p.arc, Offset(x, dotY), Offset(x, dotY + (size.height - dotY) * below), w)
                    }
                    val r = (if (here) 7 else if (mine) 6 else 4).dp.toPx()
                    if (s.cancelled) drawCircle(p.ground, r, Offset(x, dotY)).also { drawCircle(p.alert, r, Offset(x, dotY), style = Stroke(2.dp.toPx())) }
                    else if (passed) drawCircle(if (here) p.gold else p.arc, r, Offset(x, dotY))
                    else { drawCircle(p.ground, r, Offset(x, dotY)); drawCircle(if (mine) p.ink else p.slate, r, Offset(x, dotY), style = Stroke(2.dp.toPx())) }
                })
                // Times: as planned, and live below when it differs.
                val leaving = i == board || i == 0
                val plan = if (leaving) s.scheduledDeparture ?: s.scheduledArrival else s.scheduledArrival ?: s.scheduledDeparture
                val real = if (leaving) s.departure ?: s.arrival else s.arrival ?: s.departure
                val late = if (plan != null && real != null) ((real - plan) / 60_000).toInt() else 0
                Column(Modifier.width(64.dp).padding(start = 6.dp, bottom = 8.dp)) {
                    Stamp(plan?.let { hm(it) } ?: real?.let { hm(it) } ?: "", color = if (mine) p.ink else p.inkDim)
                    if (real != null && plan != null && late != 0 && !s.cancelled) Stamp(hm(real), color = if (late >= 3) p.gold else p.go)
                }
                Column(Modifier.weight(1f).padding(bottom = 8.dp)) {
                    Text(s.name, maxLines = 2, overflow = TextOverflow.Ellipsis,
                        style = (if (mine) Type.bodyStrong else Type.small).merge(
                            if (s.cancelled) TextStyle(textDecoration = TextDecoration.LineThrough) else TextStyle()),
                        color = if (s.cancelled || outside) p.inkDim else p.ink)
                    if (s.cancelled) Stamp(stringResource(R.string.not_stopping), color = p.alert)
                }
            }
        }
    }
}

/**
 * Choose this train as the one you'll take: it's watched for delays, and the train
 * notification says where it is. One at a time; the ride's train is watched anyway.
 */
@Composable
internal fun MyTrain(store: Store, d: Departure) {
    val p = LocalPalette.current
    val context = LocalContext.current
    val watches by store.watches.collectAsState()
    val rides by store.rides.collectAsState()
    val lateBy by store.lateBy.collectAsState()
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { store.watch(d) }
    if (System.currentTimeMillis() > d.arrival) return
    val ride = rides.firstOrNull { it.running }
    when {
        ride?.train?.trip == d.trip -> Help(stringResource(R.string.on_this_train, lateBy), color = p.go)
        d.trip in watches -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Text(stringResource(R.string.my_next_train_on, lateBy), Modifier.weight(1f), style = Type.small, color = p.go)
            LinkBtn(stringResource(R.string.stop_watching), { store.unwatch(d.trip) }, color = p.inkDim)
        }
        else -> Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Btn(stringResource(R.string.my_next_train), {
                if (Build.VERSION.SDK_INT >= 33 && !can(context, Manifest.permission.POST_NOTIFICATIONS)) ask.launch(Manifest.permission.POST_NOTIFICATIONS)
                else store.watch(d)
            }, Modifier.fillMaxWidth(), kind = BtnKind.Quiet)
            watches.values.firstOrNull { it.train.trip != ride?.train?.trip }?.let { other ->
                Help(stringResource(R.string.my_next_train_replaces, other.train.line, hm(other.train.departure)))
            }
        }
    }
}

/** At the top of the board: the train you'll take next, live, as the train notification says it. */
@Composable
internal fun MyTrainCard(store: Store, onOpen: (Departure) -> Unit) {
    val p = LocalPalette.current
    val context = LocalContext.current
    val watches by store.watches.collectAsState()
    val rides by store.rides.collectAsState()
    val ride = rides.firstOrNull { it.running }
    val next = watches.values.firstOrNull { it.train.trip != ride?.train?.trip }?.train ?: return
    val (live, now) = rememberLive(store, next)
    val stops = stopsOf(next, live)
    val words = TrainAlerts.progress(context, next, Live(true, false, live?.realtime == true, stops), now) ?: return
    Column(Modifier.fillMaxWidth().instrument(p, lit = true).clickable(role = Role.Button) { onOpen(next) }.padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Stamp(stringResource(R.string.your_train), upper = true, color = p.arc)
        Text(words.first, style = Type.bodyStrong, color = p.ink)
        // Without a live answer yet, only what the board said (where it is would be a guess).
        val text = if (live != null) words.second else next.track?.let { stringResource(R.string.platform, it) }
        text?.let { Text(it, style = Type.small, color = p.inkDim) }
    }
}

/**
 * On a ride: where to get off to go back. Asked only when you want it: each stop
 * ahead is one journey search, to the station nearest home (else where you got on).
 */
@Composable
internal fun GoBack(store: Store, d: Departure, live: Live?) {
    val p = LocalPalette.current
    val scope = rememberCoroutineScope()
    val online by Net.online.collectAsState()
    val home by store.home.collectAsState()
    var ways by remember(d.trip) { mutableStateOf<List<Way>?>(null) }
    var asked by remember(d.trip) { mutableStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<Throwable?>(null) }
    var byHome by remember { mutableStateOf(false) }
    var fromTimetable by remember(d.trip) { mutableStateOf(false) }
    val start = d.stops.first()
    val to = home?.place ?: start.id
    // Where the way back goes, as a place: for the phone's timetable, which knows stations by where they are.
    val toLat = home?.stop?.lat ?: home?.lat ?: start.lat
    val toLon = home?.stop?.lon ?: home?.lon ?: start.lon
    val timetable = store.offline.present
    Section(stringResource(R.string.go_back)) {
        // Transitous when it can be asked; else (no signal, down, today's searches used up) the
        // phone's timetable: direct trains only, without live times.
        val canAsk = online && to != null && store.search.heavyLeft > 0
        if (!canAsk && !timetable) { Help(stringResource(if (online) R.string.err_enough else R.string.needs_signal)); return@Section }
        val ahead = stopsAhead(d, stopsOf(d, live))
        fun offline(batch: List<com.anishanilkumar.zugbuero.data.LiveStop>) =
            store.offline.waysBack(batch, toLat, toLon).filter { it.first.trains.first().trip != d.trip }
        fun more() {
            val batch = ahead.drop(asked).take(BACK_STOPS)
            if (batch.isEmpty()) return
            busy = true; problem = null
            scope.launch {
                val n = if (canAsk) batch.size.coerceAtMost(store.search.heavyLeft) else 0
                val asking = if (n > 0) runCatching { store.search.waysBack(d.trip, batch.take(n), to!!) } else null
                val found = asking?.getOrNull()
                if (found != null) { ways = (ways ?: emptyList()) + found; asked += n }
                else if (timetable) {
                    val got = withContext(Dispatchers.IO) { offline(batch) }
                    ways = (ways ?: emptyList()) + got; asked += batch.size; fromTimetable = true
                } else problem = asking?.exceptionOrNull()
                busy = false
            }
        }
        val list = ways
        if (list == null) {
            Help(if (home != null) stringResource(R.string.go_back_help_home, store.search.heavyLeft)
                else stringResource(R.string.go_back_help_start, shortName(start.name), store.search.heavyLeft))
            if (busy) Help(stringResource(R.string.searching_back))
            else Btn(stringResource(R.string.go_back_find), { more() }, Modifier.fillMaxWidth())
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Chip(stringResource(R.string.by_wait), !byHome, { byHome = false })
                Chip(stringResource(if (home != null) R.string.by_home else R.string.by_back), byHome, { byHome = true })
            }
            if (fromTimetable) Help(stringResource(R.string.way_from_timetable), color = p.gold)
            if (list.isEmpty()) Help(stringResource(R.string.way_none))
            val sorted = if (byHome) list.sortedBy { it.soonest.arrival } else list.sortedBy { it.wait }
            Column {
                sorted.forEachIndexed { i, w ->
                    val j = if (byHome) w.soonest else w.first
                    val leaves = w.leaves(j)
                    val wait = ((leaves - w.arrive) / 60_000).toInt().coerceAtLeast(0)
                    Column(Modifier.fillMaxWidth().then(if (i == 0) Modifier else Modifier.ruleAbove(p.engrave)).padding(vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(stringResource(R.string.way_get_off, shortName(w.stop.name), hm(w.arrive)), style = Type.bodyStrong, color = p.ink)
                        Text(stringResource(R.string.way_then, j.trains.first().line ?: j.trains.first().mode.lowercase(), hm(leaves), duration(wait)),
                            style = Type.body, color = if (wait <= 15) p.go else p.ink)
                        val changes = (j.trains.size - 1).coerceAtLeast(0)
                        Stamp(listOfNotNull(
                            if (home != null) stringResource(R.string.way_home_at, hm(j.arrival)) else stringResource(R.string.way_back_at, shortName(start.name), hm(j.arrival)),
                            j.trains.joinToString(", ") { it.line ?: it.mode.lowercase() },
                            if (changes > 0) pluralStringResource(R.plurals.changes, changes, changes) else null,
                        ).joinToString(" · "), maxLines = 2)
                    }
                }
            }
            if (busy) Help(stringResource(R.string.searching_back))
            else if (asked < ahead.size && (online && store.search.heavyLeft > 0 || timetable)) Btn(stringResource(R.string.further_stops), { more() }, Modifier.fillMaxWidth(), kind = BtnKind.Quiet)
        }
        problem?.let { Help(say(it), color = p.gold) }
    }
}

/** How many stops ahead are asked about at a time. */
private const val BACK_STOPS = 5

/** At the top of the board while you're away: tonight's last way home, and "I'm home". */
@Composable
internal fun AwayCard(store: Store) {
    val p = LocalPalette.current
    val away by store.away.collectAsState()
    val a = away ?: return
    Column(Modifier.fillMaxWidth().instrument(p, lit = true).padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Stamp(stringResource(R.string.away_label), upper = true, color = p.gold)
        val l = a.leaves
        when {
            l != null -> {
                Text(stringResource(R.string.away_line, hm(l), shortName(a.from.name), a.lines, a.home?.let { hm(it) } ?: ""), style = Type.bodyStrong, color = p.ink)
                val left = ((l - System.currentTimeMillis()) / 60_000).toInt()
                if (left > 0) Stamp(stringResource(R.string.leaves_in, duration(left)), color = if (left <= 30) p.gold else p.inkDim)
            }
            a.none -> Text(stringResource(R.string.away_none, shortName(a.from.name)), style = Type.body, color = p.ink)
            else -> Help(stringResource(R.string.away_looking, shortName(a.from.name)))
        }
        LinkBtn(stringResource(R.string.im_home), { store.imHome() }, color = p.inkDim)
    }
}

/**
 * Where a train (or your ride on it) has no signal: by the network map in the offline
 * timetable and your rides on the line, along its route, timed by its stops (live where
 * known). The route is the ride's own, else asked of Transitous (the same trip answer the
 * board had).
 */
@Composable
internal fun HolesSection(store: Store, d: Departure, live: Live?, rideShape: List<Pair<Double, Double>> = emptyList(), rideId: String? = null) {
    val p = LocalPalette.current
    val online by Net.online.collectAsState()
    val rides by store.rides.collectAsState()
    val timetable by store.timetable.collectAsState()
    var shape by remember(d.trip, rideShape.size) { mutableStateOf(rideShape.takeIf { it.size >= 2 }) }
    var holes by remember(d.trip) { mutableStateOf<List<com.anishanilkumar.zugbuero.data.Hole>?>(null) }
    val hasMap = remember(timetable) { store.offline.hasCoverage() }
    LaunchedEffect(d.trip, online, rideShape.size) {
        if (shape == null && online && !d.offline) shape = runCatching { store.search.shape(d.trip, d) }.getOrNull()?.takeIf { it.size >= 2 }
    }
    LaunchedEffect(shape, live, hasMap) {
        val s = shape ?: return@LaunchedEffect
        if (!hasMap) return@LaunchedEffect
        val nets = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { store.offline.coverage(s) }
        val own = rides.filter { it.id != rideId && it.line == d.line && it.track.isNotEmpty() }.take(10).flatMap { it.track } +
            (rides.firstOrNull { it.id == rideId }?.track ?: emptyList())
        val all = live?.stops
        val a = all?.let { indexOf(it, d.stops.first()) } ?: -1
        val b = all?.let { indexOf(it, d.end) } ?: -1
        val stops = if (all != null && a >= 0 && b > a) all.subList(a, b + 1) else d.planned()
        holes = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { com.anishanilkumar.zugbuero.data.holesAlong(s, stops, nets, own) }
    }
    Section(stringResource(R.string.holes_ahead)) {
        val list = holes
        when {
            !hasMap -> Help(stringResource(R.string.holes_need_timetable))
            shape == null -> Help(stringResource(if (online) R.string.holes_no_route else R.string.needs_signal))
            list == null -> Help(stringResource(R.string.looking))
            list.isEmpty() -> Text(stringResource(R.string.holes_clear), style = Type.body, color = p.go)
            else -> Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                val now = System.currentTimeMillis()
                for (h in list) {
                    val past = h.endAt < now
                    Column {
                        Text(stringResource(R.string.hole_row, hm(h.startAt), hm(h.endAt), h.after, h.before), style = Type.bodyStrong,
                            color = if (past) p.inkDim else p.ink)
                        Stamp(stringResource(if (h.dead) R.string.hole_none_kind else R.string.hole_weak_kind) + " · " + duration(h.minutes),
                            color = if (past) p.inkDim else if (h.dead) p.alert else p.gold)
                    }
                }
            }
        }
        if (hasMap) Help(stringResource(R.string.holes_by_map))
    }
}
