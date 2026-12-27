package app.haven.tv.home

import android.content.Context
import app.haven.tv.R
import org.json.JSONObject

enum class Topic { LOOK, WEATHER, APPS, QUICK, SHABBAT, PEOPLE, LANGUAGE, TV }

/** OPTION: a row of a CHOICE or CHECK list (its id is the option's id). */
enum class Kind { TOPIC, TOGGLE, CHOICE, CHECK, ACTION, INFO, OPTION }

data class Row(val id: String, val kind: Kind, val label: String, val value: String = "", val checked: Boolean = false, val topic: Topic? = null)

sealed class Nav {
    object Stay : Nav()
    data class Page(val topic: Topic) : Nav()
    data class Sub(val rowId: String) : Nav()
    object Close : Nav()
    /** [levels] up: a choice that ends its list. */
    data class Back(val levels: Int = 1) : Nav()
    /** The page [id] where something is typed ([SettingsModel.input]). */
    data class Input(val id: String) : Nav()
    /** Stay, and say [text] under what was typed. */
    data class Say(val text: String) : Nav()
}

/**
 * A page with a text field. [typeNow]: the keyboard opens with it. [rows]: ready answers under the field.
 * [search]: what is typed is a town to look for ([Places]), rather than an answer.
 */
data class InputPage(val hint: String, val text: String = "", val typeNow: Boolean = true, val rows: List<Row> = emptyList(), val search: Boolean = false)

/** What the settings do outside the stored settings: MainActivity's, faked in tests. */
interface SettingsEnv {
    fun apps(): List<Pair<String, String>>
    fun wakeOn(): Boolean
    fun setWakeOn(on: Boolean)
    fun updateState(): String
    fun checkUpdates()
    /** Updater.install: download the offered version, check it, and hand it to Android's installer. */
    fun installUpdate()
    fun setUpdatesAuto(on: Boolean)
    fun openAndroidSettings(): Boolean
    fun version(): String
    fun changed()
    /** A top button this TV cannot offer, so the home leaves it out even when it is ticked. */
    fun missing(q: Quick): Boolean = false
}

/**
 * The native settings (spec 2026-12-11-native-settings-design.md): pages of rows over the settings the web keeps
 * (HomeSettings.read / write, tvhome.settings), plus the few things only MainActivity can do ([SettingsEnv]).
 * Every write is followed by env.changed(), so the home behind redraws.
 */
class SettingsModel(private val c: Context, private val env: SettingsEnv) {
    private val st: HomeSettings get() = HomeSettings.read(c)
    private val t: Context get() = localized(c, st.language)
    private fun s(id: Int, vararg a: Any): String = t.getString(id, *a)
    private fun onOff(b: Boolean) = s(if (b) R.string.set_on else R.string.set_off)

    /**
     * Updates: "Check for updates", or "Update to X" once a version is on offer, with what the Updater is doing
     * (checking, the download's percent, Android's installer asking) or why the last try did not work.
     */
    private fun updatesRow(u: JSONObject): Row {
        val available = u.optBoolean("available")
        val latest = u.optString("latest")
        val title = if (available) s(R.string.set_update_install, latest) else s(R.string.set_updates)
        val value = when (u.optString("busy")) {
            "checking" -> s(R.string.set_update_checking)
            "downloading" -> s(R.string.set_update_downloading, u.optInt("progress"))
            "installing" -> s(R.string.set_update_confirm)
            else -> when (u.optString("error")) {
                "", "cancelled" -> if (!available && u.optLong("checked") > 0L) s(R.string.set_update_latest) else ""
                "allow" -> s(R.string.set_update_allow)
                "net" -> s(R.string.set_update_net)
                else -> s(R.string.set_update_failed)
            }
        }
        return Row("updates", Kind.ACTION, title, value)
    }

    private fun upd(): JSONObject = runCatching { JSONObject(env.updateState()) }.getOrDefault(JSONObject())
    private fun hiddenCount(n: Int) = if (n == 0) s(R.string.set_none) else s(R.string.set_hidden_count, n)
    private fun placeName(h: HomeSettings) = h.weather?.name?.takeIf { it.isNotEmpty() } ?: s(R.string.set_place_none)

    private fun placeRow(h: HomeSettings) = Row("place", Kind.CHOICE, s(R.string.set_place), placeName(h))

    private val hebrew: Boolean get() = languageOf(t) in setOf("iw", "he")

    /** Israel's towns, for a home that is there or speaks Hebrew; anywhere else the search is the way. */
    private fun towns(): List<Town> =
        if (hebrew || java.util.TimeZone.getDefault().id in setOf("Asia/Jerusalem", "Asia/Tel_Aviv", "Israel")) Places.israel(hebrew) else emptyList()

    private fun Place.near(t: Town) = Math.abs(lat - t.lat) < 0.01 && Math.abs(lon - t.lon) < 0.01

    private fun places(h: HomeSettings): List<Row> {
        val now = h.weather
        val list = towns()
        // the nearest: two neighbouring towns can both be within reach of one place
        val mine = now?.let { p -> list.filter { p.near(it) }.minByOrNull { Math.hypot(p.lat - it.lat, p.lon - it.lon) } }
        return listOfNotNull(
            Row("find", Kind.CHOICE, s(R.string.set_place_find)),
            // one found by the search, or set some other way
            now?.takeIf { mine == null }?.let { Row("now", Kind.OPTION, it.name, checked = true) },
        ) + list.mapIndexed { i, x -> Row("t:$i", Kind.OPTION, x.name, checked = x == mine) } +
            Row("none", Kind.OPTION, s(R.string.set_place_none), checked = now == null)
    }

    /** The page [id] opened by [Nav.Input]. */
    fun input(id: String): InputPage = when {
        id == "find" -> InputPage(s(R.string.set_place_type), search = true)
        id == "person_add" -> {
            val there = HomeSettings.people(c)
            InputPage(s(R.string.set_person_name), typeNow = false,
                rows = PERSONS.map { s(it) }.filter { it !in there }.map { Row("say:$it", Kind.OPTION, it) })
        }
        id.startsWith("rename:") -> InputPage(s(R.string.set_person_name), text = personName(id.substringAfter(':')))
        else -> InputPage("")
    }

    private fun personName(id: String) = HomeSettings.persons(c).firstOrNull { it.id == id }?.name ?: ""

    /** [text] was typed on the page [id] (or picked from its ready answers). */
    fun submit(id: String, text: String): Nav {
        if (text.isBlank()) return Nav.Stay
        val done = when {
            id == "person_add" -> HomeSettings.addPerson(c, text)
            id.startsWith("rename:") -> HomeSettings.renamePerson(c, id.substringAfter(':'), text)
            else -> return Nav.Stay
        }
        if (!done) return Nav.Say(s(R.string.set_person_taken))
        env.changed()
        return Nav.Back(if (id == "person_add") 1 else 2)   // a new name: past the person's own page, to the list
    }

    /** Looks for the town [name]; [done] gets the towns and what to say when there are none. Not on the main thread. */
    fun findTown(name: String, done: (List<Town>, String) -> Unit) {
        val none = s(R.string.set_place_nothing); val net = s(R.string.set_place_net)
        Places.search(name, languageOf(t)) { l -> done(l ?: emptyList(), if (l == null) net else if (l.isEmpty()) none else "") }
    }
    fun searching(): String = s(R.string.set_place_searching)

    fun chooseTown(town: Town?, levels: Int): Nav {
        HomeSettings.setPlace(c, town)
        env.changed()
        return Nav.Back(levels)
    }

    fun root(): List<Row> {
        val h = st
        val quickOn = QUICK.filter { it.second in h.quick }.map { s(quickLabel(it.second)) }
        return listOf(
            Row("look", Kind.TOPIC, s(R.string.set_look), bgLabel(shown(h.background)), topic = Topic.LOOK),
            Row("weather", Kind.TOPIC, s(R.string.set_weather), placeName(h), topic = Topic.WEATHER),
            Row("apps", Kind.TOPIC, s(R.string.set_apps), hiddenCount(HomeSettings.stList(c, "hidden_apps").size), topic = Topic.APPS),
            Row("quick", Kind.TOPIC, s(R.string.set_quick),
                quickOn.firstOrNull()?.let { if (quickOn.size > 1) "$it +${quickOn.size - 1}" else it } ?: s(R.string.set_none), topic = Topic.QUICK),
            Row("shabbat", Kind.TOPIC, s(R.string.set_shabbat), onOff(h.shabbat), topic = Topic.SHABBAT),
            Row("people", Kind.TOPIC, s(R.string.set_people), HomeSettings.people(c).size.toString(), topic = Topic.PEOPLE),
            Row("language", Kind.TOPIC, s(R.string.set_language), LANGS.firstOrNull { it.first == h.language }?.second ?: "", topic = Topic.LANGUAGE),
            Row("tv", Kind.TOPIC, s(R.string.set_tv), env.version(), topic = Topic.TV),
        )
    }

    fun page(topic: Topic): List<Row> {
        val h = st
        return when (topic) {
            Topic.LOOK -> listOfNotNull(
                Row("background", Kind.CHOICE, s(R.string.set_background), bgLabel(shown(h.background))),
                // only with the aerials on: silk has no video
                Row("quality", Kind.TOGGLE, s(R.string.set_quality), s(if (h.aerials4k) R.string.set_quality_4k else R.string.set_quality_1080))
                    .takeIf { shown(h.background) == Background.AERIALS },
                Row("clock", Kind.TOGGLE, s(R.string.set_clock), s(if (h.clock24) R.string.set_clock_24 else R.string.set_clock_12)),
                Row("lighter", Kind.TOGGLE, s(R.string.set_lighter), h.lighterChosen?.let { onOff(it) } ?: s(R.string.set_auto)),
            )
            Topic.WEATHER -> listOf(
                placeRow(h),
                Row("units", Kind.TOGGLE, s(R.string.set_units), s(if (h.fahrenheit) R.string.set_fahrenheit else R.string.set_celsius)),
            )
            Topic.APPS -> listOf(
                Row("hidden", Kind.CHECK, s(R.string.set_hidden), hiddenCount(HomeSettings.stList(c, "hidden_apps").size)),
                Row("howto", Kind.INFO, s(R.string.set_howto)),
            )
            Topic.QUICK -> sub("quick")
            Topic.SHABBAT -> listOf(
                Row("shabbat_mode", Kind.TOGGLE, s(R.string.set_shabbat_mode), onOff(h.shabbat)),
                Row("shabbat_look", Kind.TOGGLE, s(R.string.set_shabbat_look), onOff(h.shabbatLook)),
                placeRow(h),   // the times are this place's: without one there is no card
            )
            Topic.PEOPLE -> {
                val all = HomeSettings.persons(c)
                all.map { Row("p:${it.id}", Kind.CHOICE, it.name) } + listOfNotNull(
                    Row("person_add", Kind.ACTION, s(R.string.set_person_add)),
                    Row("people_two", Kind.INFO, s(R.string.set_people_two)).takeIf { all.size < 2 },
                )
            }
            Topic.LANGUAGE -> sub("lang")
            Topic.TV -> {
                val u = upd()
                listOf(
                    Row("wake", Kind.TOGGLE, s(R.string.set_wake), onOff(env.wakeOn())),
                    updatesRow(u),
                    Row("updates_auto", Kind.TOGGLE, s(R.string.set_updates_auto), onOff(u.optBoolean("auto"))),
                    Row("android", Kind.ACTION, s(R.string.set_android)),
                    Row("version", Kind.INFO, s(R.string.set_version), env.version()),
                )
            }
        }
    }

    /** The options of a CHOICE / CHECK row (or a topic that is one list), checked = current. */
    fun sub(rowId: String): List<Row> {
        val h = st
        return when (rowId) {
            "background" -> listOfNotNull(
                Row("aerials", Kind.OPTION, s(R.string.set_bg_aerials), checked = shown(h.background) == Background.AERIALS)
                    .takeIf { BackgroundView.aerialsSupported() },   // Android 6: aerials cannot play there
                Row("silk", Kind.OPTION, s(R.string.set_bg_silk), checked = shown(h.background) == Background.SILK),
            )
            "quick" -> QUICK.map { (id, q) -> Row(id, Kind.OPTION, s(quickLabel(q)), if (env.missing(q)) s(R.string.set_not_here) else "", checked = q in h.quick) }
            "hidden" -> {
                val labels = env.apps().toMap()
                HomeSettings.stList(c, "hidden_apps").map { Row(it, Kind.OPTION, labels[it] ?: it, checked = true) }
            }
            "lang" -> LANGS.map { (id, name) -> Row(id, Kind.OPTION, name, checked = id == h.language) }
            "place" -> places(h)
            else -> if (rowId.startsWith("p:")) listOf(
                Row("rename", Kind.CHOICE, s(R.string.set_person_rename)),
                Row("remove", Kind.ACTION, s(R.string.set_person_remove)),
            ) else emptyList()
        }
    }

    /** OK on [rowId] of a root or topic page. */
    fun press(rowId: String): Nav {
        val h = st
        return when (rowId) {
            "look" -> Nav.Page(Topic.LOOK)
            "weather" -> Nav.Page(Topic.WEATHER)
            "apps" -> Nav.Page(Topic.APPS)
            "quick" -> Nav.Sub("quick")
            "shabbat" -> Nav.Page(Topic.SHABBAT)
            "people" -> Nav.Page(Topic.PEOPLE)
            "language" -> Nav.Sub("lang")
            "tv" -> Nav.Page(Topic.TV)
            "background", "hidden", "place" -> Nav.Sub(rowId)
            "person_add" -> Nav.Input(rowId)
            "clock" -> write("clock", if (h.clock24) "12h" else "24h")
            "quality" -> write("aerial_4k", !h.aerials4k)
            // Automatic (the web decides) -> On -> Off -> Automatic: a press never silently drops the web's own choice
            "lighter" -> write("lighter", when (h.lighterChosen) { null -> true; true -> false; false -> null })
            "units" -> write("wx_unit", if (h.fahrenheit) "c" else "f")
            "shabbat_mode" -> write("shabbat", !h.shabbat)
            "shabbat_look" -> write("shabbat_look", !h.shabbatLook)
            "wake" -> { env.setWakeOn(!env.wakeOn()); env.changed(); Nav.Stay }
            "updates" -> {
                val u = upd()
                // a version on offer: OK installs it (as the web's "Update to"); otherwise OK looks again
                if (u.optString("busy").isEmpty()) { if (u.optBoolean("available")) env.installUpdate() else env.checkUpdates() }
                Nav.Stay
            }
            "updates_auto" -> { env.setUpdatesAuto(!upd().optBoolean("auto")); Nav.Stay }
            "android" -> { env.openAndroidSettings(); Nav.Stay }
            else -> if (rowId.startsWith("p:")) Nav.Sub(rowId) else Nav.Stay
        }
    }

    /** OK on option [optionId] of the list [rowId] opened. */
    fun pick(rowId: String, optionId: String): Nav = when (rowId) {
        "background" -> { write("background", if (optionId == "silk") "silk" else null); Nav.Page(Topic.LOOK) }
        "quick" -> {
            val on = st.quick.mapNotNull { q -> QUICK.firstOrNull { it.second == q }?.first }.toMutableSet()
            if (!on.add(optionId)) on.remove(optionId)
            write("quick", QUICK.map { it.first }.filter { it in on })
        }
        "hidden" -> { DockPrefs.unhide(c, optionId); write("hidden_apps", HomeSettings.stList(c, "hidden_apps").filter { it != optionId }) }
        "lang" -> write("lang", optionId)
        "place" -> when (optionId) {
            "find" -> Nav.Input("find")
            "now" -> Nav.Back()
            "none" -> chooseTown(null, 1)
            else -> optionId.removePrefix("t:").toIntOrNull()?.let { towns().getOrNull(it) }?.let { chooseTown(it, 1) } ?: Nav.Stay
        }
        else -> if (!rowId.startsWith("p:")) Nav.Stay else rowId.substringAfter(':').let { id ->
            if (optionId == "rename") Nav.Input("rename:$id")
            else { HomeSettings.removePerson(c, id); env.changed(); Nav.Back() }
        }
    }

    private fun write(key: String, value: Any?): Nav {
        HomeSettings.write(c, key, value)
        env.changed()
        return Nav.Stay
    }

    /** What the TV really shows: silk where aerials cannot play (Android 6, BackgroundView.aerialsSupported). */
    private fun shown(b: Background) = if (BackgroundView.aerialsSupported()) b else Background.SILK
    private fun bgLabel(b: Background) = s(if (b == Background.SILK) R.string.set_bg_silk else R.string.set_bg_aerials)

    private fun quickLabel(q: Quick) = when (q) {
        Quick.SLEEP -> R.string.q_sleep
        Quick.INPUTS -> R.string.q_input
        Quick.SCREENSAVER -> R.string.q_screensaver
        Quick.SCREEN_OFF -> R.string.q_screen_off
    }

    companion object {
        /** Ready names, so a TV whose keyboard has no Hebrew (or a tired thumb) needs no typing. */
        private val PERSONS = listOf(R.string.person_dad, R.string.person_mom, R.string.person_kids, R.string.person_guests)

        /** The web's quick-button ids, in the order the top bar draws them. */
        val QUICK = listOf("sleep" to Quick.SLEEP, "input" to Quick.INPUTS, "screensaver" to Quick.SCREENSAVER, "screen_off" to Quick.SCREEN_OFF)

        /** web/i18n.js LANGS: the web's language ids and their own names. */
        val LANGS = listOf(
            "en" to "English", "es" to "Español", "es-MX" to "Español (México)", "it" to "Italiano", "de" to "Deutsch",
            "fr" to "Français", "tr" to "Türkçe", "sr-Latn-RS" to "Srpski (latinica)", "pl" to "Polski", "nl" to "Nederlands",
            "cs" to "Čeština", "he" to "עברית", "ar" to "العربية", "pt" to "Português (Brasil)", "ro" to "Română",
            "zh-CN" to "简体中文", "ko" to "한국어",
        )
    }
}
