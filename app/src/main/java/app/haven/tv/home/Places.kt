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

    /** Israel's larger towns, about by size, so most homes there need no typing. Coordinates: Open-Meteo's. */
    fun israel(hebrew: Boolean): List<Town> = ISRAEL.map { (he, en, at) ->
        Town(if (hebrew) he else en, "", at.first, at.second, "Asia/Jerusalem")
    }

    private val ISRAEL = listOf(
        Triple("ירושלים", "Jerusalem", 31.76904 to 35.21633),
        Triple("תל אביב", "Tel Aviv", 32.08088 to 34.78057),
        Triple("חיפה", "Haifa", 32.81303 to 34.99928),
        Triple("ראשון לציון", "Rishon LeZion", 31.97102 to 34.78939),
        Triple("פתח תקווה", "Petah Tikva", 32.0888 to 34.88666),
        Triple("נתניה", "Netanya", 32.33294 to 34.85917),
        Triple("אשדוד", "Ashdod", 31.79213 to 34.64966),
        Triple("בני ברק", "Bnei Brak", 32.08074 to 34.8338),
        Triple("באר שבע", "Beersheba", 31.25181 to 34.7913),
        Triple("חולון", "Holon", 32.0122 to 34.77826),
        Triple("רמת גן", "Ramat Gan", 32.08227 to 34.81065),
        Triple("בית שמש", "Beit Shemesh", 31.73072 to 34.99293),
        Triple("אשקלון", "Ashkelon", 31.66926 to 34.57149),
        Triple("רחובות", "Rehovot", 31.89415 to 34.8095),
        Triple("בת ים", "Bat Yam", 32.01798 to 34.75003),
        Triple("הרצליה", "Herzliya", 32.16627 to 34.82536),
        Triple("חדרה", "Hadera", 32.44192 to 34.9039),
        Triple("כפר סבא", "Kfar Saba", 32.175 to 34.90694),
        Triple("מודיעין", "Modiin", 31.89385 to 35.01504),
        Triple("רעננה", "Raanana", 32.1836 to 34.87386),
        Triple("נצרת", "Nazareth", 32.70087 to 35.29719),
        Triple("עפולה", "Afula", 32.60907 to 35.2892),
        Triple("נהריה", "Nahariya", 33.0058 to 35.0989),
        Triple("אילת", "Eilat", 29.55805 to 34.94821),
        Triple("טבריה", "Tiberias", 32.79396 to 35.53152),
        Triple("צפת", "Safed", 32.96465 to 35.496),
    )
}
