package app.haven.tv.home

import android.app.Application
import android.content.Context
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class SettingsModelTest {
    private val ctx: Context get() = RuntimeEnvironment.getApplication()

    private class FakeEnv : SettingsEnv {
        val calls = ArrayList<String>()
        var wake = true
        var state = """{"current":"0.13.33","available":false,"latest":"","auto":false}"""
        var apps = listOf<Pair<String, String>>()
        override fun apps() = apps
        override fun wakeOn() = wake
        override fun setWakeOn(on: Boolean) { wake = on; calls.add("wake:$on") }
        override fun updateState() = state
        override fun checkUpdates() { calls.add("check") }
        override fun installUpdate() { calls.add("install") }
        override fun setUpdatesAuto(on: Boolean) { calls.add("auto:$on") }
        override fun openAndroidSettings(): Boolean { calls.add("android"); return true }
        override fun version() = "0.13.33"
        override fun changed() { calls.add("changed") }
    }

    private val env = FakeEnv()
    private fun model() = SettingsModel(ctx, env)

    @Before fun clean() {
        ctx.getSharedPreferences("page", Context.MODE_PRIVATE).edit().clear().commit()
        ctx.getSharedPreferences("home", Context.MODE_PRIVATE).edit().clear().commit()
        HomeConfig.resetForTest()
        HomeConfig.bundledText = { null }
    }

    @After fun reset() = HomeConfig.resetForTest()

    private fun st(s: String) = ctx.getSharedPreferences("page", Context.MODE_PRIVATE).edit()
        .putString("tvhome.settings", """{"s":$s,"updated":1,"pending":false}""").commit()

    private fun stored(): JSONObject = JSONObject(ctx.getSharedPreferences("page", Context.MODE_PRIVATE).getString("tvhome.settings", null)!!).getJSONObject("s")

    @Test fun noRowLeadsToTheWeb() {
        val model = model()
        val ids = (model.root() + Topic.values().flatMap { model.page(it) } + listOf("quick", "lang", "background", "hidden").flatMap { model.sub(it) }).map { it.id }
        assertTrue(ids.none { it in setOf("edit", "phone", "help", "designs", "advanced") })
    }

    @Test fun rootHasEightTopicsInOrder() {
        val root = model().root()
        assertEquals(listOf("look", "weather", "apps", "quick", "shabbat", "people", "language", "tv"), root.map { it.id })
        assertTrue(root.all { it.kind == Kind.TOPIC })
    }

    @Test fun clockToggleWrites() {
        st("""{"clock":"12h"}""")
        assertEquals(Nav.Stay, model().press("clock"))
        assertTrue(HomeSettings.read(ctx).clock24)
        assertEquals(listOf("changed"), env.calls)
    }

    @Test fun backgroundChoice() {
        val m = model()
        assertEquals(Nav.Page(Topic.LOOK), m.pick("background", "silk"))
        assertEquals(Background.SILK, HomeSettings.read(ctx).background)
        m.pick("background", "aerials")
        assertFalse(stored().has("background"))
        assertEquals(listOf(true, false), m.sub("background").map { it.checked })
    }

    @Test fun androidSixOffersOnlySilk() {
        BackgroundView.aerialsSupported = { false }
        try {
            assertEquals(listOf("silk"), model().sub("background").map { it.id })
            assertEquals(listOf(true), model().sub("background").map { it.checked })
        } finally { BackgroundView.aerialsSupported = { true } }
    }

    @Test fun quickChecksToggleInOrder() {
        st("""{"quick":["sleep"]}""")
        val m = model()
        assertEquals(Nav.Sub("quick"), m.press("quick"))
        m.pick("quick", "screen_off"); m.pick("quick", "input")
        assertEquals(listOf(Quick.SLEEP, Quick.INPUTS, Quick.SCREEN_OFF), HomeSettings.read(ctx).quick)
        assertEquals(Nav.Stay, m.pick("quick", "input"))
        assertEquals(listOf(Quick.SLEEP, Quick.SCREEN_OFF), HomeSettings.read(ctx).quick)
    }

    /** Ticked but not on the home, with nothing to say why. */
    @Test fun aTopButtonTheTvCannotOfferSaysSo() {
        val e = object : SettingsEnv by env { override fun missing(q: Quick) = q == Quick.SCREENSAVER }
        val rows = SettingsModel(ctx, e).sub("quick").associate { it.id to it.value }
        assertEquals("Not available on this TV", rows["screensaver"])
        assertEquals("", rows["sleep"])
    }

    @Test fun uninstalledHiddenAppStillListed() {
        st("""{"hidden_apps":["gone.pkg"]}""")
        val m = model()
        val rows = m.sub("hidden")
        assertEquals(listOf("gone.pkg"), rows.map { it.id })
        assertEquals("gone.pkg", rows[0].label)
        m.pick("hidden", "gone.pkg")
        assertTrue(HomeSettings.read(ctx).hidden.isEmpty())
    }

    @Test fun hiddenAppShowsItsLabel() {
        st("""{"hidden_apps":["a.pkg"]}""")
        env.apps = listOf("a.pkg" to "Netflix")
        assertEquals("Netflix", model().sub("hidden")[0].label)
    }

    @Test fun languagePickStaysOnTheList() {
        val m = model()
        assertEquals(Nav.Sub("lang"), m.press("language"))
        assertEquals(17, m.sub("lang").size)
        assertEquals(Nav.Stay, m.pick("lang", "he"))
        assertEquals("he", HomeSettings.read(ctx).language)
        assertEquals("שפה", m.root().first { it.id == "language" }.label)
    }

    @Test fun wakeUpdatesAndAndroidSettingsUseEnv() {
        val m = model()
        m.press("wake"); m.press("updates"); m.press("updates_auto"); m.press("android")
        assertEquals(listOf("wake:false", "check", "auto:true", "android"), env.calls.filter { it != "changed" })
    }

    @Test fun anOfferedVersionIsInstalledFromTheRow() {
        val m = model()
        fun row() = m.page(Topic.TV).first { it.id == "updates" }
        env.state = """{"available":true,"latest":"0.13.33.5","busy":"","error":""}"""
        assertEquals("Update to 0.13.33.5", row().label)
        m.press("updates")
        assertEquals(listOf("install"), env.calls.filter { it != "changed" })
        env.state = """{"available":true,"latest":"0.13.33.5","busy":"downloading","progress":40}"""
        assertEquals("Downloading 40%", row().value)
        m.press("updates")   // busy: nothing more
        assertEquals(listOf("install"), env.calls.filter { it != "changed" })
        env.state = """{"available":true,"latest":"0.13.33.5","busy":"","error":"allow"}"""
        assertEquals("Allow installing apps, then press again", row().value)
        env.state = """{"available":false,"latest":"0.13.33.5","busy":"","error":"","checked":5}"""
        assertEquals("Check for updates", row().label)
        assertEquals("This is the latest version", row().value)
    }

    @Test fun videoQualityTogglesAndHidesWithSilk() {
        val m = model()
        fun row() = m.page(Topic.LOOK).firstOrNull { it.id == "quality" }
        assertEquals("1080p", row()?.value)
        assertFalse(HomeSettings.read(ctx).aerials4k)
        m.press("quality")
        assertTrue(HomeSettings.read(ctx).aerials4k)
        assertEquals(true, stored().getBoolean("aerial_4k"))
        assertEquals("4K, uses more memory", row()?.value)
        m.pick("background", "silk")
        assertEquals(null, row())   // silk has no video to choose a quality for
    }

    @Test fun lighterCyclesAutomaticOnOff() {
        val m = model()
        fun value() = m.page(Topic.LOOK).first { it.id == "lighter" }.value
        assertEquals(null, HomeSettings.read(ctx).lighterChosen)
        assertEquals("Automatic", value())            // nobody chose: the web decides
        m.press("lighter")
        assertTrue(HomeSettings.read(ctx).lighter)
        assertEquals(true, stored().getBoolean("lighter"))
        m.press("lighter")
        assertEquals(false, HomeSettings.read(ctx).lighterChosen)
        assertEquals(false, stored().getBoolean("lighter"))
        m.press("lighter")
        assertEquals(null, HomeSettings.read(ctx).lighterChosen)
        assertFalse(stored().has("lighter"))          // back to Automatic, not a forced Off
    }

    @Test fun shabbatToggles() {
        val m = model()
        assertEquals(Nav.Page(Topic.SHABBAT), m.press("shabbat"))   // the root topic
        m.press("shabbat_mode")
        assertTrue(HomeSettings.read(ctx).shabbat)
        m.press("shabbat_look")
        assertFalse(HomeSettings.read(ctx).shabbatLook)
    }

    @Test fun pagesHaveTheirRows() {
        val m = model()
        assertEquals(listOf("background", "quality", "clock", "lighter"), m.page(Topic.LOOK).map { it.id })
        assertEquals(listOf("place", "units"), m.page(Topic.WEATHER).map { it.id })
        assertEquals(listOf("hidden", "howto"), m.page(Topic.APPS).map { it.id })
        assertEquals(listOf("wake", "updates", "updates_auto", "android", "version"), m.page(Topic.TV).map { it.id })
    }

    // ---- the place and the people (27 Dec) ----

    @Test fun aReadyTownIsOnePress() {
        st("""{"lang":"he","shabbat":true}""")
        val m = model()
        assertEquals(Nav.Sub("place"), m.press("place"))
        val haifa = m.sub("place").first { it.label == "חיפה" }
        assertEquals(Nav.Back(1), m.pick("place", haifa.id))
        assertEquals(Place(32.8130, 34.9993, "חיפה", "Asia/Jerusalem"), HomeSettings.read(ctx).weather)
        assertTrue("other settings stay", HomeSettings.read(ctx).shabbat)
        assertEquals(listOf(haifa.id), m.sub("place").filter { it.checked }.map { it.id })
        assertEquals("חיפה", m.page(Topic.SHABBAT).first { it.id == "place" }.value)
        assertTrue("changed" in env.calls)
        assertEquals(Nav.Back(1), m.pick("place", "none"))
        assertEquals(null, HomeSettings.read(ctx).weather)
        assertEquals(listOf("none"), m.sub("place").filter { it.checked }.map { it.id })
    }

    /** Some towns are under a kilometre apart: only the chosen one is ticked. */
    @Test fun everyTownTicksOnlyItself() {
        st("""{"lang":"he"}""")
        val m = model()
        val towns = m.sub("place").filter { it.id.startsWith("t:") }
        assertEquals(Mako.TOWNS.size, towns.size)
        for (t in towns) {
            m.pick("place", t.id)
            assertEquals(t.label, HomeSettings.read(ctx).weather?.name)
            assertEquals(listOf(t.label), m.sub("place").filter { it.checked }.map { it.label })
        }
    }

    /** Elsewhere the ready list is no help: the search, what is chosen, and nothing. */
    @Test fun outsideIsraelOnlyTheSearchIsOffered() {
        val zone = java.util.TimeZone.getDefault()
        try {
            java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone("Europe/London"))
            st("""{"lang":"en"}""")
            val m = model()
            assertEquals(listOf("find", "none"), m.sub("place").map { it.id })
            assertEquals(Nav.Input("find"), m.pick("place", "find"))
            m.chooseTown(Town("Leeds", "England", 53.79648, -1.54785, "Europe/London"), 2)
            assertEquals(listOf("find", "now", "none"), m.sub("place").map { it.id })
            assertEquals("Leeds", m.sub("place")[1].label)
        } finally { java.util.TimeZone.setDefault(zone) }
    }

    @Test fun peopleAreAddedRenamedAndRemoved() {
        val m = model()
        assertEquals(listOf("person_add", "people_two"), m.page(Topic.PEOPLE).map { it.id })
        assertEquals(Nav.Input("person_add"), m.press("person_add"))
        assertEquals(Nav.Back(1), m.submit("person_add", "  Dad "))
        assertEquals(Nav.Back(1), m.submit("person_add", "Noa"))
        assertEquals("the same name again", Nav.Say("This name is already on the list"), m.submit("person_add", "dad"))
        assertEquals(listOf("Dad", "Noa"), HomeSettings.people(ctx))
        assertFalse("Dad is not offered again", m.input("person_add").rows.any { it.label == "Dad" })
        HomeSettings.setWho(ctx, "Noa")
        val noa = m.page(Topic.PEOPLE).first { it.label == "Noa" }.id
        assertEquals(Nav.Sub(noa), m.press(noa))
        val rename = m.pick(noa, "rename") as Nav.Input
        assertEquals("Noa", m.input(rename.id).text)
        assertEquals(Nav.Back(2), m.submit(rename.id, "Noa B"))
        assertEquals(listOf("Dad", "Noa B"), HomeSettings.people(ctx))
        assertEquals("still the one watching", "Noa B", HomeSettings.who(ctx))
        assertEquals(Nav.Back(1), m.pick(noa, "remove"))
        assertEquals(listOf("Dad"), HomeSettings.people(ctx))
        assertEquals(null, HomeSettings.who(ctx))
    }

    /** People from before (the web's list, some with no id, an order kept): a change keeps the rest as it was. */
    @Test fun aChangeKeepsTheOtherPeopleAsTheyWere() {
        val page = ctx.getSharedPreferences("page", Context.MODE_PRIVATE)
        page.edit().putString("tvhome.people.list", """{"people":[{"id":"p1","name":"A","colour":"red"},{"name":"B"}],"pending":false}""")
            .putString("tvhome.people.order", """{"ids":["B","p1"]}""").commit()
        assertEquals(listOf("B", "A"), HomeSettings.people(ctx))
        assertTrue(HomeSettings.renamePerson(ctx, "B", "Beth"))
        assertTrue(HomeSettings.addPerson(ctx, "C"))
        assertEquals(listOf("Beth", "A", "C"), HomeSettings.people(ctx))
        assertTrue(page.getString("tvhome.people.list", "")!!.contains("\"colour\":\"red\""))
    }
}
