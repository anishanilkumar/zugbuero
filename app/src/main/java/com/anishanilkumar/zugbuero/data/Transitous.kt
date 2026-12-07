package com.anishanilkumar.zugbuero.data

import android.content.SharedPreferences
import com.anishanilkumar.zugbuero.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.time.LocalDate
import java.util.concurrent.TimeUnit

/**
 * Transitous (https://transitous.org): the open, volunteer-run journey planner the
 * app asks, straight from the phone. No account, no server of ours in between;
 * what's sent is what a search needs (a station, a time, a place) and nothing about you.
 *
 * Its rules (https://transitous.org/api/) are kept here, in one place:
 * - every request names the app, its version and a contact ([USER_AGENT]);
 * - the heavy searches (plan, one-to-all) are few: answers are cached (in memory, and
 *   those kept five minutes or more on disk, so closing the app doesn't lose them), and past
 *   [HEAVY_PER_DAY] a day on this phone the app stops asking until tomorrow;
 * - every screen with results links to its sources (the app does).
 */
class Transitous(
    private val fetch: Fetch = Http(),
    private val prefs: SharedPreferences? = null,
    /** Where answers kept [DISK_MIN_SEC] or longer are also saved, so they outlive the app being closed. */
    private val dir: File? = null,
) {
    /** One GET: a path with its query, answering JSON text. Replaced in the tests. */
    fun interface Fetch {
        fun get(path: String, query: Map<String, String>): String
    }

    class Unavailable(val kind: Kind, val code: Int = 0) : IOException(kind.name) {
        enum class Kind { Unreachable, Refused, Unreadable, Enough }
    }

    private val cache = HashMap<String, Pair<Long, Any>>()
    private val gate = Semaphore(6)

    /** A JSON object (or array) from [path], fresh within [ttlSec] seconds. */
    suspend fun get(path: String, params: Map<String, Any?>, ttlSec: Int = 120): Any = withContext(Dispatchers.IO) {
        val q = params.filterValues { it != null }.mapValues { it.value.toString() }.toSortedMap()
        val key = path + "?" + q.entries.joinToString("&") { "${it.key}=${it.value}" }
        val now = System.currentTimeMillis()
        synchronized(cache) { cache[key] }?.let { (at, v) -> if (now - at < ttlSec * 1000L) return@withContext v }
        val onDisk = if (ttlSec >= DISK_MIN_SEC) disk(key) else null
        onDisk?.let { (at, text) -> if (now - at < ttlSec * 1000L) parse(text)?.let { v -> synchronized(cache) { cache[key] = at to v }; return@withContext v } }
        if (path in HEAVY) spendHeavy()
        val text = gate.withPermit { fetch.get(path, q) }
        val value: Any = parse(text) ?: throw Unavailable(Unavailable.Kind.Unreadable)
        synchronized(cache) {
            if (cache.size > 1500) cache.entries.removeAll { now - it.value.first > 600_000 }
            cache[key] = now to value
        }
        if (ttlSec >= DISK_MIN_SEC) save(key, now, text)
        value
    }

    private fun parse(text: String): Any? = try {
        if (text.trimStart().startsWith("[")) JSONArray(text) else JSONObject(text)
    } catch (e: Exception) { null }

    // --- kept on disk: one file an answer, its time on the first line; a day at most ----------------

    private fun file(key: String): File? = dir?.let { d ->
        val hash = MessageDigest.getInstance("SHA-256").digest(key.toByteArray()).joinToString("") { "%02x".format(it) }
        File(d, hash.take(32))
    }

    private fun disk(key: String): Pair<Long, String>? = runCatching {
        val f = file(key)?.takeIf { it.exists() } ?: return null
        val text = f.readText()
        val nl = text.indexOf('\n')
        text.substring(0, nl).toLong() to text.substring(nl + 1)
    }.getOrNull()

    private fun save(key: String, at: Long, text: String) {
        val d = dir ?: return
        runCatching {
            d.mkdirs()
            val f = file(key)!!
            val part = File(d, f.name + ".part")
            part.writeText("$at\n$text")
            part.renameTo(f)
            // Now and then, what's older than a day goes.
            if (Math.floorMod(at, 50L) == 0L) d.listFiles()?.filter { at - it.lastModified() > 86_400_000L }?.forEach { it.delete() }
        }
    }

    suspend fun obj(path: String, params: Map<String, Any?>, ttlSec: Int = 120) = get(path, params, ttlSec) as JSONObject
    suspend fun arr(path: String, params: Map<String, Any?>, ttlSec: Int = 120) = get(path, params, ttlSec) as JSONArray

    /** How many heavy searches are left today on this phone. */
    val heavyLeft: Int get() = HEAVY_PER_DAY - heavyToday()

    private fun heavyToday(): Int {
        val p = prefs ?: return memoryHeavy.takeIf { memoryDay == today() }?.second ?: 0
        return if (p.getString("heavy-day", "") == today()) p.getInt("heavy-n", 0) else 0
    }

    private var memoryDay = ""
    private var memoryHeavy: Pair<String, Int>? = null

    @Synchronized
    private fun spendHeavy() {
        val n = heavyToday()
        if (n >= HEAVY_PER_DAY) throw Unavailable(Unavailable.Kind.Enough)
        val p = prefs
        if (p != null) p.edit().putString("heavy-day", today()).putInt("heavy-n", n + 1).apply()
        else { memoryDay = today(); memoryHeavy = today() to n + 1 }
    }

    private fun today() = LocalDate.now().toString()

    /** The real thing: OkHttp, with the User-Agent Transitous asks for. */
    class Http(private val base: String = BASE) : Fetch {
        private val client = OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS).readTimeout(25, TimeUnit.SECONDS).build()

        override fun get(path: String, query: Map<String, String>): String {
            val url = (base + path).toHttpUrl().newBuilder().apply { query.forEach { (k, v) -> addQueryParameter(k, v) } }.build()
            val req = Request.Builder().url(url).header("User-Agent", USER_AGENT).build()
            val res = try { client.newCall(req).execute() } catch (e: IOException) { throw Unavailable(Unavailable.Kind.Unreachable) }
            res.use {
                if (it.code != 200) throw Unavailable(Unavailable.Kind.Refused, it.code)
                return it.body?.string() ?: throw Unavailable(Unavailable.Kind.Unreadable)
            }
        }
    }

    companion object {
        const val BASE = "https://api.transitous.org"
        val USER_AGENT = "Zugbuero/${BuildConfig.VERSION_NAME} (+${BuildConfig.CONTACT})"
        val HEAVY = setOf("/api/v6/plan", "/api/v6/one-to-all")
        /** One phone's share: a day of searching, well under Transitous's limit for the whole app. */
        const val HEAVY_PER_DAY = 40
        /** Answers kept this long or longer are kept on disk too. */
        const val DISK_MIN_SEC = 300
        const val SOURCES = "https://transitous.org/sources/"
    }
}
