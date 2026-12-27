package app.haven.tv.home

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

enum class Background { AERIALS, SILK }

/** The quick buttons the native home draws. The web's other ids (look, picture, ...) have no native twin and are dropped. */
enum class Quick { SLEEP, INPUTS, SCREENSAVER, SCREEN_OFF }

/** Someone who watches this TV: [id] stays when the name changes. */
data class Person(val id: String, val name: String)

data class Place(val lat: Double, val lon: Double, val name: String, val tz: String)

/**
 * What the web page keeps, read natively. Sources: SharedPreferences "page" (the web's TV.keep) and the
 * "home" file's "config" key (config.json from apply.sh). Settings (ST) override config, as app.js does.
 * Every read tolerates missing or garbled JSON and gives defaults.
 */
data class HomeSettings(
    val clock24: Boolean,
    val background: Background,
    val quick: List<Quick>,
    val shabbat: Boolean,
    val shabbatLook: Boolean,
    val hidden: Set<String>,
    val language: String?,
    val weather: Place?,
    /** app.js WX_F: ST.wx_unit, else config home.wx_unit, is "f". */
    val fahrenheit: Boolean = false,
    /** ST.aerial_4k: the aerials in 4K HEVC rather than 1080p H.264 (more memory on the box; off unless chosen). */
    val aerials4k: Boolean = false,
    /** ST.lighter / home.lighter: quieter Dock (no elevation beat); matches the web's Lighter home flag. */
    val lighter: Boolean = false,
    /** The Lighter choice made, or null: nobody chose, and the web decides by itself (low end TV). */
    val lighterChosen: Boolean? = null,
) {
    companion object {
        val DEFAULT = HomeSettings(
            clock24 = false, background = Background.AERIALS, quick = listOf(Quick.SLEEP),
            shabbat = false, shabbatLook = true, hidden = emptySet(), language = null, weather = null,
        )

        private const val PAGE = "page"
        private const val HOME = "home"

        private fun pageRaw(c: Context, key: String): String? =
            runCatching { c.getSharedPreferences(PAGE, Context.MODE_PRIVATE).getString(key, null) }.getOrNull()

        /** A page value as the web's keep() stored it: a JSON string, parsed as an object, or null. */
        private fun pageObj(c: Context, key: String): JSONObject? =
            runCatching { JSONObject(pageRaw(c, key) ?: return null) }.getOrNull()

        /** app.js loadSettings: the "s" object of tvhome.settings, else empty. */
        private fun st(c: Context): JSONObject = pageObj(c, "tvhome.settings")?.optJSONObject("s") ?: JSONObject()

        private fun config(c: Context): JSONObject = HomeConfig.json(c)

        private fun strings(a: JSONArray?): List<String> =
            if (a == null) emptyList() else (0 until a.length()).mapNotNull { (a.opt(it) as? String)?.takeIf { s -> s.isNotEmpty() } }

        private fun bool(o: JSONObject, key: String): Boolean? = (o.opt(key) as? Boolean)

        private fun nonEmpty(o: JSONObject?, key: String): String? = (o?.opt(key) as? String)?.takeIf { it.isNotEmpty() }

        fun read(c: Context): HomeSettings = runCatching {
            val st = st(c)
            val cfg = config(c)
            val home = cfg.optJSONObject("home") ?: JSONObject()

            // app.js clock24(): ST.clock || HOME.clock, else the system's own
            val clock = nonEmpty(st, "clock") ?: nonEmpty(home, "clock")
            val clock24 = if (clock != null) clock == "24h"
            else runCatching { android.text.format.DateFormat.is24HourFormat(c) }.getOrDefault(false)

            // chosen by this port: ST.background "silk" = scenes/silk; anything else (or nothing) = aerials
            val background = if (st.opt("background") == "silk") Background.SILK else Background.AERIALS

            // app.js: QUICK = ST.quick if an array, else TVCFG.quick, else ["sleep", "picture"]
            val tvs = cfg.optJSONArray("tvs")
            val mine = nonEmpty(cfg, "default_tv")
            var tv: JSONObject? = null
            if (tvs != null) {
                for (i in 0 until tvs.length()) {
                    val t = tvs.optJSONObject(i) ?: continue
                    if (tv == null) tv = t
                    if (mine != null && t.opt("id") == mine) { tv = t; break }
                }
            }
            val quickIds = st.optJSONArray("quick") ?: tv?.optJSONArray("quick")
            val quick = if (quickIds == null) DEFAULT.quick else strings(quickIds).mapNotNull {
                when (it) {
                    "sleep" -> Quick.SLEEP
                    "input" -> Quick.INPUTS
                    "screensaver" -> Quick.SCREENSAVER
                    "screen_off" -> Quick.SCREEN_OFF
                    else -> null
                }
            }.distinct()

            val hidden = (strings(home.optJSONArray("hide_packages")) + strings(st.optJSONArray("hidden_apps"))).toSet()

            val place = st.optJSONObject("place")
            val weather = if (place != null && place.opt("lat") is Number && place.opt("lon") is Number) {
                Place(
                    place.getDouble("lat"), place.getDouble("lon"),
                    listOfNotNull(nonEmpty(place, "name"), nonEmpty(place, "area")).joinToString(", "),
                    nonEmpty(place, "timezone") ?: "auto",
                )
            } else cfg.optJSONObject("weather")?.takeIf { it.opt("lat") is Number && it.opt("lon") is Number }?.let {
                Place(it.getDouble("lat"), it.getDouble("lon"), nonEmpty(it, "place") ?: "", nonEmpty(it, "timezone") ?: "auto")
            }

            HomeSettings(
                clock24 = clock24,
                background = background,
                quick = quick,
                shabbat = bool(st, "shabbat") ?: (home.opt("shabbat") == true),
                shabbatLook = bool(st, "shabbat_look") ?: (home.opt("shabbat_look") != false),
                hidden = hidden,
                language = nonEmpty(st, "lang") ?: nonEmpty(home, "language"),
                weather = weather,
                fahrenheit = (nonEmpty(st, "wx_unit") ?: nonEmpty(home, "wx_unit")) == "f",
                aerials4k = bool(st, "aerial_4k") == true,
                lighter = (bool(st, "lighter") ?: (home.opt("lighter") as? Boolean)) == true,
                lighterChosen = bool(st, "lighter") ?: (home.opt("lighter") as? Boolean),
            )
        }.getOrDefault(DEFAULT)

        /** The Dock's package order the person saved (tvhome.order.tv: {"packages": [...]}); empty when none. */
        fun dockOrder(c: Context): List<String> =
            runCatching { strings(pageObj(c, "tvhome.order.tv")?.optJSONArray("packages")) }.getOrDefault(emptyList())

        /**
         * People's names, in the web's precedence (app.js ~1149): config.json's people, unless the list kept on
         * this TV (tvhome.people.list) is pending or there is no bridge (alone). Then tvhome.people.order
         * reorders them, always when alone, else only while pending (localPeopleOrder). With no bridge any more
         * the app is always alone; [alone] false is the old bridge case, kept for its tests.
         */
        fun people(c: Context, alone: Boolean = true): List<String> = persons(c, alone).map { it.name }

        /** The list [people] reads: the one kept on this TV, or config.json's. */
        private fun peopleArray(c: Context, alone: Boolean): JSONArray? {
            val kept = pageObj(c, "tvhome.people.list")
            val keptArr = kept?.optJSONArray("people")
            return if (keptArr != null && (kept.optBoolean("pending", false) || alone)) keptArr
            else config(c).optJSONArray("people") ?: keptArr
        }

        private fun person(o: JSONObject?): Person? = nonEmpty(o, "name")?.let { Person(o?.opt("id") as? String ?: it, it) }

        /** [people] with their ids, for the settings to change one. */
        fun persons(c: Context, alone: Boolean = true): List<Person> = runCatching {
            val arr = peopleArray(c, alone)
            val list = if (arr == null) emptyList() else (0 until arr.length()).mapNotNull { i -> person(arr.optJSONObject(i))?.let { it.id to it.name } }
            val lo = pageObj(c, "tvhome.people.order")
            val ids = if (lo != null && (alone || lo.optBoolean("pending", false))) strings(lo.optJSONArray("ids")) else emptyList()
            val ordered = if (ids.isEmpty()) list else {
                val by = list.toMap()
                ids.filter { by.containsKey(it) }.map { it to by.getValue(it) } + list.filter { it.first !in ids }
            }
            ordered.map { Person(it.first, it.second) }
        }.getOrDefault(emptyList())

        /** The people list with [change] applied, kept on this TV in the web's format; whatever else an entry holds stays. */
        private fun changePeople(c: Context, change: (MutableList<JSONObject>) -> Unit) {
            runCatching {
                val arr = peopleArray(c, alone = true)
                val list = if (arr == null) mutableListOf() else (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }.toMutableList()
                change(list)
                val rec = (pageObj(c, "tvhome.people.list") ?: JSONObject()).put("people", JSONArray(list)).put("pending", true)
                c.getSharedPreferences(PAGE, Context.MODE_PRIVATE).edit().putString("tvhome.people.list", rec.toString()).apply()
            }
        }

        /** One line, no spaces around it: the top bar tells people apart by name. */
        private fun clean(name: String) = name.replace(Regex("\\s+"), " ").trim()

        /** Adds [name]. False, and nothing changes, when it is empty or already there. */
        fun addPerson(c: Context, name: String): Boolean {
            val n = clean(name)
            if (n.isEmpty() || persons(c).any { it.name.equals(n, ignoreCase = true) }) return false
            changePeople(c) { it.add(JSONObject().put("id", java.util.UUID.randomUUID().toString()).put("name", n)) }
            return true
        }

        /** Renames the person [id], who stays the one watching. False when the name is empty or someone else's. */
        fun renamePerson(c: Context, id: String, name: String): Boolean {
            val n = clean(name)
            val all = persons(c)
            val old = all.firstOrNull { it.id == id } ?: return false
            if (n.isEmpty() || all.any { it.id != id && it.name.equals(n, ignoreCase = true) }) return false
            // an entry with no id went by its name: it gets that as its id, so an order kept by it still holds
            changePeople(c) { l -> l.firstOrNull { person(it)?.id == id }?.put("id", id)?.put("name", n) }
            if (who(c) == old.name) setWho(c, n)
            return true
        }

        fun removePerson(c: Context, id: String) {
            val old = persons(c).firstOrNull { it.id == id } ?: return
            changePeople(c) { l -> l.removeAll { person(it)?.id == id } }
            if (who(c) == old.name) setWho(c, "")
        }

        /** The home's place (weather, Shabbat times); null: none, or config.json's. */
        fun setPlace(c: Context, t: Town?) = write(c, "place",
            t?.let { JSONObject().put("lat", it.lat).put("lon", it.lon).put("name", it.name).put("timezone", it.tz) })

        /**
         * Sets [key] of the web's settings (tvhome.settings's "s") to [value]: a String, Boolean or List<String>, or null
         * to remove it. Every other key is kept; the record is the web's keepSettings(true) one, so the bridge picks it up.
         */
        fun write(c: Context, key: String, value: Any?) {
            runCatching {
                val rec = runCatching { JSONObject(pageRaw(c, "tvhome.settings") ?: "") }.getOrNull() ?: JSONObject()
                val s = rec.optJSONObject("s") ?: JSONObject()
                when (value) {
                    null -> s.remove(key)
                    is List<*> -> s.put(key, JSONArray(value))
                    else -> s.put(key, value)
                }
                rec.put("s", s).put("updated", System.currentTimeMillis()).put("pending", true)
                c.getSharedPreferences(PAGE, Context.MODE_PRIVATE).edit().putString("tvhome.settings", rec.toString()).apply()
            }
        }

        /** A string list kept by this TV in tvhome.settings ("s"), e.g. hidden_apps; empty when none. */
        fun stList(c: Context, key: String): List<String> = runCatching { strings(st(c).optJSONArray(key)) }.getOrDefault(emptyList())

        /** Who is watching: tvhome.who is a plain name (the web keeps the same plain string in localStorage). */
        fun who(c: Context): String? = pageRaw(c, "tvhome.who")?.takeIf { it.isNotEmpty() }

        fun setWho(c: Context, name: String) {
            runCatching { c.getSharedPreferences(PAGE, Context.MODE_PRIVATE).edit().putString("tvhome.who", name).apply() }
        }
    }
}
