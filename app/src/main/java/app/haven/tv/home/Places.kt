package app.haven.tv.home

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.Executor
import java.util.concurrent.Executors

/** A town to choose as the home's place: its name, where it is ([detail]: district, country) and its time zone. */
data class Town(val name: String, val detail: String, val lat: Double, val lon: Double, val tz: String)

/** The towns the settings offer: a ready list for Israel, and a search by name (Open-Meteo, as the weather). */
object Places {
    private const val MAX_JSON = 262144
    private val io: Executor = Executors.newSingleThreadExecutor { r -> Thread(r, "places").apply { isDaemon = true } }
    /** Tests swap in a direct executor and their own answers. */
    internal var executor: Executor = io
    internal var fetch: (String) -> String = ::httpGet

    internal fun resetForTest() { executor = io; fetch = ::httpGet }

    /** A name in the language [lang] ("he", "zh-CN"); any script finds a town, "Haifa" as well as its Hebrew name. */
    fun url(name: String, lang: String): String =
        "https://geocoding-api.open-meteo.com/v1/search?name=" + URLEncoder.encode(name.trim(), "UTF-8") +
            "&count=8&format=json&language=" + URLEncoder.encode(lang.substringBefore('-').let { if (it == "iw") "he" else it }, "UTF-8")

    /** The answer's towns (no airports, parks or mountains), or null when it is not Open-Meteo's shape. No match: empty. */
    fun parse(json: String): List<Town>? = runCatching {
        if (json.length > MAX_JSON) return null
        val o = JSONObject(json)
        if (o.optBoolean("error")) return null
        val a = o.optJSONArray("results") ?: return emptyList()
        (0 until a.length()).mapNotNull { i ->
            val r = a.optJSONObject(i) ?: return@mapNotNull null
            fun s(k: String) = (r.opt(k) as? String)?.trim()?.takeIf { it.isNotEmpty() }
            val lat = r.optDouble("latitude"); val lon = r.optDouble("longitude")
            if (s("feature_code")?.startsWith("PPL") != true || lat !in -90.0..90.0 || lon !in -180.0..180.0) return@mapNotNull null
            Town(s("name") ?: return@mapNotNull null, listOfNotNull(s("admin1"), s("country")).joinToString(", "), lat, lon, s("timezone") ?: "auto")
        }
    }.getOrNull()

    /** Looks [name] up off the main thread and hands [done] the towns, or null when there was no answer, on that thread. */
    fun search(name: String, lang: String, done: (List<Town>?) -> Unit) {
        val get = fetch
        executor.execute {
            val found = runCatching { parse(get(url(name, lang))) }.getOrNull()
            runCatching { done(found) }
        }
    }

    private fun httpGet(u: String): String {
        val cn = URL(u).openConnection() as HttpURLConnection
        try {
            cn.connectTimeout = 5000
            cn.readTimeout = 5000
            if (cn.responseCode != 200) throw java.io.IOException("HTTP ${cn.responseCode}")
            return cn.inputStream.bufferedReader().use { it.readText() }
        } finally { cn.disconnect() }
    }

    /** Every town Mako has Shabbat times for, by name: one missing here looked as if it had no times. */
    fun israel(hebrew: Boolean): List<Town> = Mako.TOWNS
        .map { Town(if (hebrew) it.name else it.english, "", it.lat, it.lon, "Asia/Jerusalem") }.sortedBy { it.name }
}
