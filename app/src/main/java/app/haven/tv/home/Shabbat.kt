package app.haven.tv.home

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.GregorianCalendar
import java.util.TimeZone
import java.util.concurrent.Executor
import java.util.concurrent.Executors

/**
 * This week's Shabbat as instants (epoch ms): candle lighting, havdalah, and the parasha name
 * (or the major holiday's name when the week has no parasha; null when neither), also in Hebrew. [town] is the nearby
 * town the times are for, when the place has none of its own.
 */
data class ShabbatTimes(val candles: Long, val havdalah: Long, val parasha: String?, val hebrew: String? = null, val town: String? = null)

/** Port of tv-home/web/shabbat.js (Hebcal's Shabbat API) and app.js shabbatSync(); in Israel the hours are Mako's ([Mako]). Data only: the view draws the words. */
object Shabbat {
    /** Asked again this often while the hours are not final (Mako did not answer), or have ended. */
    const val EVERY_MS = 60 * 60_000L
    /** Final hours change once a week: twice a day is enough to follow a correction. */
    const val FINAL_MS = 12 * 60 * 60_000L
    /** After a request that failed. */
    const val RETRY_MS = 5 * 60_000L
    @Volatile private var failed: Pair<Place, Long>? = null

    /** The network is back: a failure before it no longer holds the next request. */
    fun retryNow() { failed = null }
    private const val KEY = "shabbat"
    private const val MAX_JSON = 262144
    private const val DAY_MS = 86_400_000L
    private val TZ_RE = Regex("^([A-Z][A-Za-z_]{1,30}(/[A-Z][A-Za-z_-]{1,30}){1,2}|Etc/GMT[+-]\\d{1,2}|UTC|GMT)$")
    private val ISO_RE = Regex("^(\\d{4})-(\\d{2})-(\\d{2})T(\\d{2}):(\\d{2})(?::(\\d{2}))?(Z|[+-]\\d{2}:\\d{2})$")
    private val CTRL_RE = Regex("[\\x00-\\x1f\\x7f]+")

    private val io: Executor = Executors.newSingleThreadExecutor { r -> Thread(r, "shabbat").apply { isDaemon = true } }
    @Volatile private var inFlight = false
    /** Tests swap in a direct executor so refreshes finish before load() returns. */
    internal var executor: Executor = io

    internal fun resetForTest() { executor = io; inFlight = false; failed = null; Mako.resetForTest() }

    private fun num(d: Double): String =
        java.math.BigDecimal.valueOf(Math.round(d * 10000) / 10000.0).stripTrailingZeros().toPlainString()

    /**
     * Hebcal's Shabbat link for the place, or "" when the place is off the map. Candle lighting 18 minutes before sunset,
     * as the web asks. In Israel it asks for [ASKED] and [custom] moves it: asked for 18 there, Hebcal answers 20.
     */
    fun url(p: Place): String {
        if (!p.lat.isFinite() || !p.lon.isFinite() || Math.abs(p.lat) > 90 || Math.abs(p.lon) > 180) return ""
        var q = "cfg=json&latitude=${num(p.lat)}&longitude=${num(p.lon)}&M=on"
        if (TZ_RE.matches(p.tz)) q += "&tzid=" + java.net.URLEncoder.encode(p.tz, "UTF-8")
        return "https://www.hebcal.com/shabbat?$q&b=" + if (Mako.near(p).isEmpty()) 18 else ASKED
    }

    private const val ASKED = 40

    /** Hebcal's times for [p] by the custom of its town: 40 minutes in Jerusalem, 30 in Haifa, about 18 elsewhere. */
    private fun custom(p: Place, t: ShabbatTimes): ShabbatTimes {
        val r = Mako.near(p).firstOrNull() ?: return t
        return t.copy(candles = t.candles + (ASKED - r.before) * 60_000L, town = Mako.neighbour(p, r))
    }

    /** Hebcal's ISO time with its offset to epoch ms, or null (the offset is required, as on the web). */
    private fun msOf(iso: Any?): Long? {
        val m = ISO_RE.matchEntire(iso as? String ?: return null) ?: return null
        val g = m.groupValues
        val cal = GregorianCalendar(TimeZone.getTimeZone("UTC"))
        cal.isLenient = false
        cal.clear()
        val t = runCatching {
            cal.set(g[1].toInt(), g[2].toInt() - 1, g[3].toInt(), g[4].toInt(), g[5].toInt(), g[6].ifEmpty { "0" }.toInt())
            cal.timeInMillis
        }.getOrNull() ?: return null
        val off = g[7]
        if (off == "Z") return t
        val sign = if (off[0] == '-') -1 else 1
        return t - sign * (off.substring(1, 3).toLong() * 60 + off.substring(4, 6).toLong()) * 60_000L
    }

    private fun text(v: Any?, most: Int): String? {
        val s = (v as? String ?: return null).replace(CTRL_RE, " ").trim().take(most).trim()
        return s.ifEmpty { null }
    }

    /**
     * Hebcal's answer as [ShabbatTimes], or null when it is not Hebcal's shape or has no candle lighting
     * followed by a havdalah within four days (the web's span() rule). Deviation from the web card, which
     * still showed candles alone: the native model needs both instants.
     */
    fun read(json: String): ShabbatTimes? = runCatching {
        if (json.length > MAX_JSON) return null
        val items = JSONObject(json).getJSONArray("items")
        var from: Long? = null
        var to: Long? = null
        var parasha: String? = null
        var holiday: String? = null
        var hebrew: String? = null
        var holidayHebrew: String? = null
        for (i in 0 until minOf(items.length(), 60)) {
            val it = items.optJSONObject(i) ?: continue
            when (it.opt("category")) {
                "candles" -> if (from == null) from = msOf(it.opt("date")) ?: Long.MIN_VALUE
                "havdalah" -> if (from != null && to == null) to = msOf(it.opt("date")) ?: Long.MIN_VALUE
                "parashat" -> if (parasha == null) { parasha = text(it.opt("title"), 40); hebrew = text(it.opt("hebrew"), 40) }
                "holiday" -> if (it.opt("subcat") == "major" && holiday == null) { holiday = text(it.opt("title"), 40); holidayHebrew = text(it.opt("hebrew"), 40) }
            }
        }
        val f = from ?: return null
        val t = to ?: return null
        if (f == Long.MIN_VALUE || t == Long.MIN_VALUE || t <= f || t - f > 4 * DAY_MS) return null
        ShabbatTimes(f, t, parasha ?: holiday, if (parasha != null) hebrew else holidayHebrew)
    }.getOrNull()

    /**
     * Whether the Shabbat card shows: from Wednesday evening to the end of Saturday, 00:00 in the home's zone [tz]
     * (Tomer, 27 Dec 2026). For a holiday the same: from two evenings before candle lighting's day to the end of havdalah's.
     */
    fun showCard(now: Long, t: ShabbatTimes, tz: String): Boolean = now >= dayAt(t.candles, tz, -2, EVENING) && now < cardEnd(t, tz)

    private const val EVENING = 18
    private fun cardEnd(t: ShabbatTimes, tz: String): Long = dayAt(t.havdalah, tz, 1, 0)

    /** [hour] o'clock, [days] after the day of [ms] in [tz]. */
    private fun dayAt(ms: Long, tz: String, days: Int, hour: Int): Long =
        java.util.Calendar.getInstance(if (tz.isEmpty() || tz == "auto") TimeZone.getDefault() else TimeZone.getTimeZone(tz)).run {
            timeInMillis = ms
            add(java.util.Calendar.DAY_OF_MONTH, days)
            set(java.util.Calendar.HOUR_OF_DAY, hour); set(java.util.Calendar.MINUTE, 0); set(java.util.Calendar.SECOND, 0); set(java.util.Calendar.MILLISECOND, 0)
            timeInMillis
        }

    /** The Shabbat look: candle lighting up to, not including, havdalah (the web's during()). Combine with settings.shabbat && shabbatLook. */
    fun lookOn(now: Long, t: ShabbatTimes): Boolean = now >= t.candles && now < t.havdalah

    internal fun toCache(p: Place, t: ShabbatTimes, at: Long, final: Boolean = false): String =
        JSONObject().put("lat", p.lat).put("lon", p.lon).put("candles", t.candles).put("havdalah", t.havdalah)
            .put("parasha", t.parasha ?: JSONObject.NULL).put("hebrew", t.hebrew ?: JSONObject.NULL).put("town", t.town ?: JSONObject.NULL)
            .put("v", SAVED).put("at", at).put("final", final).toString()

    /** Times saved before Mako's hours (no "v") are not shown again. */
    private const val SAVED = 2

    /** The saved times for [p] only, never a refresh (the native home's first frame). */
    fun cached(p: Place, cache: HomeCache): ShabbatTimes? = fromCache(p, cache.get(KEY))?.times

    private class Saved(val times: ShabbatTimes, val at: Long, val final: Boolean) {
        /** After havdalah the hours stay as they are to the end of the day: Hebcal has no others until then, and the card still shows them. */
        fun fresh(now: Long, tz: String): Boolean {
            val end = cardEnd(times, tz)
            return when {
                now >= end -> at >= end && now - at in 0 until EVERY_MS
                now >= times.havdalah -> true
                else -> now - at in 0 until if (final) FINAL_MS else EVERY_MS
            }
        }
    }

    private fun fromCache(p: Place, json: String?): Saved? = runCatching {
        val o = JSONObject(json ?: return null)
        fun s(k: String) = if (o.isNull(k)) null else o.getString(k)
        if (o.optInt("v") != SAVED || o.getDouble("lat") != p.lat || o.getDouble("lon") != p.lon) null
        else Saved(ShabbatTimes(o.getLong("candles"), o.getLong("havdalah"), s("parasha"), s("hebrew"), s("town")), o.getLong("at"), o.optBoolean("final"))
    }.getOrNull()

    private fun httpGet(u: String): String {
        val cn = URL(u).openConnection() as HttpURLConnection
        try {
            cn.connectTimeout = 5000
            cn.readTimeout = 5000
            if (cn.responseCode != 200) throw java.io.IOException("HTTP ${cn.responseCode}")
            return cn.inputStream.bufferedReader().use { it.readText() }
        } finally { cn.disconnect() }
    }

    /**
     * Never blocks on the network: returns the cached times at once (null if none for this place) and, when
     * they are missing or due ([Saved.fresh]), refreshes in the background, saves,
     * and calls [onFresh] from that thread. A failed or unusable refresh keeps the cache and calls nothing.
     */
    fun load(
        p: Place, cache: HomeCache,
        onFresh: ((ShabbatTimes) -> Unit)? = null,
        fetch: (String) -> String = ::httpGet,
        now: () -> Long = System::currentTimeMillis,
    ): ShabbatTimes? {
        val hit = fromCache(p, cache.get(KEY))
        val cached = hit?.times
        if (hit != null && hit.fresh(now(), p.tz)) return cached
        failed?.let { (q, at) -> if (q == p && now() - at in 0 until RETRY_MS) return cached }
        val u = url(p)
        if (u.isEmpty()) return cached
        synchronized(this) { if (inFlight) return cached; inFlight = true }
        executor.execute {
            try {
                val hebcal = runCatching { read(fetch(u)) }.getOrNull()?.let { custom(p, it) }
                val mako = hebcal?.let { Mako.refine(p, it) }
                val fresh = mako ?: hebcal
                failed = if (fresh == null) p to now() else null
                if (fresh != null) {
                    cache.put(KEY, toCache(p, fresh, now(), final = mako != null || Mako.near(p).isEmpty()))
                    runCatching { onFresh?.invoke(fresh) }
                }
            } finally { inFlight = false }
        }
        return cached
    }
}
