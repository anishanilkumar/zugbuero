package com.anishanilkumar.zugbuero.ui

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.anishanilkumar.zugbuero.BuildConfig
import com.anishanilkumar.zugbuero.R
import com.anishanilkumar.zugbuero.core.Nav
import com.anishanilkumar.zugbuero.core.Net
import com.anishanilkumar.zugbuero.data.FridayLink
import com.anishanilkumar.zugbuero.data.Home
import com.anishanilkumar.zugbuero.data.Spot
import com.anishanilkumar.zugbuero.data.Station
import com.anishanilkumar.zugbuero.data.Store
import com.anishanilkumar.zugbuero.data.Transitous
import com.anishanilkumar.zugbuero.data.duration
import com.anishanilkumar.zugbuero.data.shortName
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

// --- the first start: what the app keeps and what it sends -------------------------------------

@Composable
internal fun WelcomeScreen(store: Store, nav: Nav<Place>) {
    val p = LocalPalette.current
    val context = LocalContext.current
    Page(null, {}) {
        Text(stringResource(R.string.app_name), style = Type.major, color = p.ink)
        Text(stringResource(R.string.welcome_lead), style = Type.headline, color = p.ink)
        Section(stringResource(R.string.privacy_title)) {
            Help(stringResource(R.string.privacy_stays))
            Help(stringResource(R.string.privacy_sent))
            Help(stringResource(R.string.privacy_location))
            LinkBtn(stringResource(R.string.privacy_policy), { open(context, BuildConfig.PRIVACY_URL) })
        }
        Btn(stringResource(R.string.welcome_go), { store.welcomed = true; nav.reset() }, Modifier.fillMaxWidth(), kind = BtnKind.Primary, minHeight = 56.dp)
    }
}

// --- settings ------------------------------------------------------------------------------------

@Composable
internal fun SettingsScreen(store: Store, nav: Nav<Place>) {
    val p = LocalPalette.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val minMinutes by store.minMinutes.collectAsState()
    val lateBy by store.lateBy.collectAsState()
    val home by store.home.collectAsState()
    val pins by store.pins.collectAsState()
    val useLocation by store.useLocation.collectAsState()
    val recordSignal by store.recordSignal.collectAsState()
    val tellFriday by store.tellFriday.collectAsState()
    val timetable by store.timetable.collectAsState()
    val downloading by store.downloading.collectAsState()
    val ttProblem by store.timetableProblem.collectAsState()
    val online by Net.online.collectAsState()
    var said by remember { mutableStateOf<String?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }

    val askWhere = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (canLocate(context)) store.setUseLocation(true) else problem = context.getString(R.string.location_refused)
    }
    val askRecord = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (can(context, Manifest.permission.ACCESS_FINE_LOCATION)) store.setRecordSignal(true) else problem = context.getString(R.string.location_refused)
    }
    val exportTo = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        scope.launch {
            val ok = withContext(Dispatchers.IO) { runCatching { context.contentResolver.openOutputStream(uri)!!.use { it.write(store.export().toByteArray()) } }.isSuccess }
            if (ok) said = context.getString(R.string.exported) else problem = context.getString(R.string.export_failed)
        }
    }
    val importFrom = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        scope.launch {
            val n = withContext(Dispatchers.IO) { runCatching { store.import(context.contentResolver.openInputStream(uri)!!.bufferedReader().use { it.readText() }) } }
            n.onSuccess { said = context.resources.getQuantityString(R.plurals.imported, it, it) }
                .onFailure { problem = context.getString(R.string.import_failed) }
        }
    }

    Page(stringResource(R.string.app_name), { nav.back() }) {
        Text(stringResource(R.string.settings), style = Type.major, color = p.ink)
        Problem(problem) { problem = null }
        said?.let { Help(it, color = p.go) }

        Section(stringResource(R.string.home)) {
            val h = home
            if (h == null) Help(stringResource(R.string.home_none_set))
            else {
                Text(h.name, style = Type.bodyStrong, color = p.ink)
                h.stop?.let { Stamp(stringResource(R.string.home_searched_as, shortName(it.name))) }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Btn(stringResource(if (h == null) R.string.choose_home else R.string.change_home), { nav.go(Place.Home) }, kind = BtnKind.Primary)
                if (h != null) Btn(stringResource(R.string.clear), { store.setHome(null) }, kind = BtnKind.Quiet)
            }
        }
        Section(stringResource(R.string.pinned)) {
            Help(stringResource(R.string.pinned_help))
            if (pins.isEmpty()) Help(stringResource(R.string.pinned_none))
            pins.forEachIndexed { i, s ->
                Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    Text((if (i == 0) "★ " else "• ") + shortName(s.name), style = if (i == 0) Type.bodyStrong else Type.body,
                        color = p.ink, modifier = Modifier.weight(1f))
                    if (i > 0) LinkBtn(stringResource(R.string.make_favourite), { store.favourite(s.id) })
                    LinkBtn(stringResource(R.string.unpin), { store.unpin(s.id) }, color = p.inkDim)
                }
            }
        }
        Section(stringResource(R.string.long_rides)) {
            Help(stringResource(R.string.long_rides_help))
            Stepper(duration(minMinutes) + " +", onLess = { store.setMinMinutes(minMinutes - 15) }, onMore = { store.setMinMinutes(minMinutes + 15) })
        }
        Section(stringResource(R.string.delays)) {
            Help(stringResource(R.string.delays_help))
            Stepper(stringResource(R.string.min_late, lateBy), onLess = { store.setLateBy(lateBy - 5) }, onMore = { store.setLateBy(lateBy + 5) })
        }
        Section(stringResource(R.string.location)) {
            Toggle(stringResource(R.string.use_my_location), stringResource(R.string.use_my_location_help), useLocation) { on ->
                if (!on) store.setUseLocation(false) else if (canLocate(context)) store.setUseLocation(true) else askWhere.launch(LOCATION)
            }
            Toggle(stringResource(R.string.record_signal), stringResource(R.string.record_signal_help), recordSignal) { on ->
                if (!on) store.setRecordSignal(false)
                else if (can(context, Manifest.permission.ACCESS_FINE_LOCATION)) store.setRecordSignal(true)
                else askRecord.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION))
            }
        }
        // Only when Friday is on this phone (data/FridayLink.kt); everyone else never sees it.
        if (remember { FridayLink.installed(context) }) {
            Section(stringResource(R.string.friday)) {
                Toggle(stringResource(R.string.tell_friday), stringResource(R.string.tell_friday_help), tellFriday) { store.setTellFriday(it) }
            }
        }
        Section(stringResource(R.string.offline_timetable)) {
            Help(if (timetable.isEmpty()) stringResource(R.string.timetable_none)
                else stringResource(R.string.timetable_have, ymd(timetable["valid_from"]), ymd(timetable["valid_to"]), timetable["built"]?.take(10) ?: "?"))
            if (ttProblem) Problem(stringResource(R.string.timetable_failed))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Btn(stringResource(if (downloading) R.string.fetching else if (timetable.isEmpty()) R.string.fetch_now else R.string.check_now),
                    { scope.launch { store.refreshTimetable() } }, enabled = online && !downloading)
                if (timetable.isNotEmpty() && !downloading) Btn(stringResource(R.string.remove), { store.removeTimetable() }, kind = BtnKind.Quiet)
            }
            Stamp(stringResource(R.string.vbb_credit))
        }
        Section(stringResource(R.string.your_rides)) {
            Help(stringResource(R.string.your_rides_help))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Btn(stringResource(R.string.export), { exportTo.launch("zugbuero-${java.time.LocalDate.now()}.json") })
                Btn(stringResource(R.string.import_), { importFrom.launch(arrayOf("application/json", "text/plain", "application/octet-stream")) })
            }
        }
        Section(stringResource(R.string.privacy_title)) {
            Help(stringResource(R.string.privacy_stays))
            Help(stringResource(R.string.privacy_sent))
            LinkBtn(stringResource(R.string.privacy_policy), { open(context, BuildConfig.PRIVACY_URL) })
        }
        // Play's Misleading Claims policy: what comes from government bodies (travel
        // documents at borders, the Deutschlandticket, the Bundesnetzagentur's map,
        // VBB's timetable) links its official source, and the app says it isn't one.
        Section(stringResource(R.string.official_sources)) {
            Help(stringResource(R.string.not_government))
            LinkBtn(stringResource(R.string.src_travel_docs), { open(context, context.getString(R.string.src_travel_docs_url)) })
            LinkBtn(stringResource(R.string.src_dticket), { open(context, OFFICIAL_DTICKET) })
            LinkBtn(stringResource(R.string.src_coverage), { open(context, OFFICIAL_COVERAGE) })
            LinkBtn(stringResource(R.string.src_vbb), { open(context, OFFICIAL_VBB) })
        }
        Section(stringResource(R.string.about)) {
            Help(stringResource(R.string.about_text, BuildConfig.VERSION_NAME))
            Help(stringResource(R.string.data_sources))
            LinkBtn(stringResource(R.string.transitous_sources), { open(context, Transitous.SOURCES) })
            LinkBtn(stringResource(R.string.source_code), { open(context, BuildConfig.SOURCE_URL) })
            LinkBtn(stringResource(R.string.report_problem), {
                val mail = Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:")).apply {
                    putExtra(Intent.EXTRA_EMAIL, arrayOf(BuildConfig.SUPPORT_EMAIL))
                    putExtra(Intent.EXTRA_SUBJECT, "Zugbüro ${BuildConfig.VERSION_NAME}")
                    putExtra(Intent.EXTRA_TEXT, "\n\n—\nAndroid ${Build.VERSION.RELEASE}, ${Build.MANUFACTURER} ${Build.MODEL}")
                }
                runCatching { context.startActivity(mail) }.onFailure { problem = context.getString(R.string.no_mail_app, BuildConfig.SUPPORT_EMAIL) }
            })
            Stamp(stringResource(R.string.licences), maxLines = Int.MAX_VALUE)
        }
    }
}

/** A setting that's on or off: a tick, its name, and what it means. */
@Composable
private fun Toggle(title: String, help: String, on: Boolean, onChange: (Boolean) -> Unit) {
    val p = LocalPalette.current
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable(role = Role.Checkbox) { onChange(!on) }.padding(vertical = 4.dp),
        verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        TickBox(on, Modifier.padding(top = 2.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = Type.bodyStrong, color = p.ink)
            Text(help, style = Type.small, color = p.inkDim)
        }
    }
}

private const val OFFICIAL_DTICKET = "https://www.bundesregierung.de/breg-de/aktuelles/deutschlandticket-2134074"
private const val OFFICIAL_COVERAGE = "https://gigabitgrundbuch.bund.de/GIGA/DE/MobilfunkMonitoring/start.html"
private const val OFFICIAL_VBB = "https://unternehmen.vbb.de/digitale-services/datensaetze/"

private fun ymd(s: String?): String = s?.takeIf { it.length == 8 }?.let { "${it.substring(6, 8)}.${it.substring(4, 6)}.${it.substring(0, 4)}" } ?: "?"

// --- home: a stop or an address you pick, or where you are ------------------------------------

/**
 * Choosing home. You type a stop or an address (or use where you are); the app
 * keeps it on the phone, with the station nearest it. Searches for the way home are
 * sent with that station, not your address.
 */
@Composable
internal fun HomeScreen(store: Store, nav: Nav<Place>) {
    val p = LocalPalette.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val online by Net.online.collectAsState()
    var q by remember { mutableStateOf("") }
    var found by remember { mutableStateOf<List<Spot>?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }

    LaunchedEffect(q, online) {
        val text = q.trim()
        if (text.length < 3 || !online) { found = null; return@LaunchedEffect }
        kotlinx.coroutines.delay(400)
        runCatching { store.search.places(text) }.onSuccess { found = it; problem = null }.onFailure { problem = context.getString(R.string.err_unreachable) }
    }

    /** Keep [name] at [lat], [lon] as home, with its nearest station (online, else from the phone's timetable). */
    fun keep(name: String, lat: Double, lon: Double, stop: Station? = null) {
        busy = true
        scope.launch {
            val near = stop ?: (if (Net.online.value) runCatching { store.search.stations(lat, lon, 1) }.getOrNull() else null)?.firstOrNull()
                ?: withContext(Dispatchers.IO) { runCatching { store.offline.stations(lat, lon, 1) }.getOrNull() }?.firstOrNull()
            store.setHome(Home(name, lat, lon, near?.copy(km = null)))
            busy = false
            nav.back()
        }
    }

    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (canLocate(context)) scope.launch { here(context, ::keep) { problem = it } } else problem = context.getString(R.string.location_refused)
    }

    Page(stringResource(R.string.settings), { nav.back() }) {
        Text(stringResource(R.string.home), style = Type.major, color = p.ink)
        Help(stringResource(R.string.home_explain))
        Problem(problem) { problem = null }
        if (busy) Help(stringResource(R.string.looking))
        Field(null, q, { q = it }, placeholder = stringResource(R.string.home_placeholder))
        if (!online) Help(stringResource(R.string.home_offline))
        val list = found
        if (list != null && list.isEmpty()) Help(stringResource(R.string.nothing_by_name))
        list?.forEachIndexed { i, s ->
            Row(Modifier.fillMaxWidth().then(if (i == 0) Modifier else Modifier.ruleAbove(p.engrave)).heightIn(min = 52.dp)
                .clickable(role = Role.Button, enabled = !busy) { keep(s.name, s.lat, s.lon) }.padding(vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text(s.name, Modifier.weight(1f), style = Type.body, color = p.ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
        if (!online) StationSearch(store, onPick = { keep(it.name, it.lat, it.lon, it) }, pinnable = false)
        Btn(stringResource(R.string.home_is_here), {
            if (canLocate(context)) scope.launch { here(context, ::keep) { problem = it } } else ask.launch(LOCATION)
        }, kind = BtnKind.Quiet, enabled = !busy)
        Help(stringResource(R.string.home_here_help))
    }
}

/** Where the phone is, as home: named by its nearest station when there's one. */
private suspend fun here(context: android.content.Context, keep: (String, Double, Double, Station?) -> Unit, fail: (String) -> Unit) {
    val fix = locate(context) ?: return fail(context.getString(R.string.no_location))
    keep(context.getString(R.string.home_here_name, "%.4f, %.4f".format(Locale.ROOT, fix.latitude, fix.longitude)), fix.latitude, fix.longitude, null)
}

