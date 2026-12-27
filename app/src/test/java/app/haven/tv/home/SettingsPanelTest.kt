package app.haven.tv.home

import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.KeyEvent
import android.view.View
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
@Config(sdk = [34], application = Application::class, qualifiers = "w1920dp-h1080dp-mdpi")
class SettingsPanelTest {
    private val ctx: Context get() = RuntimeEnvironment.getApplication()
    private var closed = 0

    private class Env : SettingsEnv {
        override fun apps() = emptyList<Pair<String, String>>()
        override fun wakeOn() = true
        override fun setWakeOn(on: Boolean) {}
        override fun updateState() = "{}"
        override fun checkUpdates() {}
        override fun installUpdate() {}
        override fun setUpdatesAuto(on: Boolean) {}
        override fun openAndroidSettings() = true
        override fun version() = "0.13.33"
        override fun changed() {}
    }

    @Before fun clean() {
        ctx.getSharedPreferences("page", Context.MODE_PRIVATE).edit().clear().commit()
        ctx.getSharedPreferences("home", Context.MODE_PRIVATE).edit().clear().commit()
        HomeConfig.resetForTest()
        HomeConfig.bundledText = { null }
    }

    @After fun reset() = HomeConfig.resetForTest()

    private fun panel(): SettingsPanel = SettingsPanel(ctx, homeUnit(ctx)) { SettingsModel(ctx, Env()) }.also {
        it.onClosed = { closed++ }
        it.open()
        lay(it)
    }

    private fun lay(v: View) {
        v.measure(View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY))
        v.layout(0, 0, 1920, 1080)
        v.draw(Canvas(Bitmap.createBitmap(1920, 1080, Bitmap.Config.ARGB_8888)))
    }

    private fun key(p: SettingsPanel, action: Int, code: Int, repeat: Int = 0) = p.handle(KeyEvent(0L, 0L, action, code, repeat))
    private fun press(p: SettingsPanel, code: Int) { key(p, KeyEvent.ACTION_DOWN, code); key(p, KeyEvent.ACTION_UP, code) }

    private fun texts(v: View?): List<String> = when (v) {
        is android.widget.TextView -> listOf(v.text.toString())
        is android.view.ViewGroup -> (0 until v.childCount).flatMap { texts(v.getChildAt(it)) }
        else -> emptyList()
    }

    /** Review 13 Dec: Check for updates ran, but the answer showed only after leaving the page and coming back. */
    @Test fun updateResultRedrawsWhileOpen() {
        var state = "{}"
        val env = object : SettingsEnv by Env() { override fun updateState() = state }
        val p = SettingsPanel(ctx, homeUnit(ctx)) { SettingsModel(ctx, env) }.also { it.open(); lay(it) }
        repeat(7) { press(p, KeyEvent.KEYCODE_DPAD_DOWN) }
        assertEquals("tv", p.focusedId)
        press(p, KeyEvent.KEYCODE_DPAD_CENTER)
        press(p, KeyEvent.KEYCODE_DPAD_DOWN)
        assertEquals("updates", p.focusedId)
        state = """{"available":true,"latest":"0.13.33.5"}"""
        app.haven.tv.Updater.nativeListener!!.invoke(state)   // the check finished on its thread
        assertTrue(texts(p.rowView("updates")).any { "0.13.33.5" in it })
        assertEquals("updates", p.focusedId)
        p.close()
        assertEquals("closing lets go of the panel", null, app.haven.tv.Updater.nativeListener)
    }

    @Test fun opensOnRoot() {
        val p = panel()
        assertTrue(p.isShowing)
        assertEquals("Settings", p.title)
        assertEquals("look", p.focusedId)
        assertEquals(8, p.rowIds.size)
        assertEquals("the card sits 40px from the right", 1920 - 40, p.card.right)
        assertEquals(660, p.card.width)
    }

    @Test fun okDrillsAndBackReturns() {
        val p = panel()
        press(p, KeyEvent.KEYCODE_DPAD_DOWN)
        press(p, KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals("Weather", p.title)
        assertEquals(listOf("place", "units"), p.rowIds)
        press(p, KeyEvent.KEYCODE_BACK)
        assertEquals("Settings", p.title)
        assertEquals("weather", p.focusedId)
        press(p, KeyEvent.KEYCODE_BACK)
        assertFalse(p.isShowing)
        assertEquals(1, closed)
    }

    @Test fun strayUpIgnored() {
        val p = panel()
        key(p, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals("Settings", p.title)
    }

    @Test fun heldOkActsOnce() {
        val p = panel()
        press(p, KeyEvent.KEYCODE_DPAD_CENTER)          // Look
        press(p, KeyEvent.KEYCODE_DPAD_DOWN)            // Video quality
        press(p, KeyEvent.KEYCODE_DPAD_DOWN)            // Clock
        assertEquals("clock", p.focusedId)
        val before = HomeSettings.read(ctx).clock24
        key(p, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_CENTER, 0)
        key(p, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_CENTER, 1)
        key(p, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_CENTER, 2)
        key(p, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals(!before, HomeSettings.read(ctx).clock24)
    }

    @Test fun languageRedraws() {
        val p = panel()
        repeat(6) { press(p, KeyEvent.KEYCODE_DPAD_DOWN) }
        assertEquals("language", p.focusedId)
        press(p, KeyEvent.KEYCODE_DPAD_CENTER)
        val he = p.rowIds.indexOf("he")
        repeat(he) { press(p, KeyEvent.KEYCODE_DPAD_DOWN) }
        press(p, KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals("he", HomeSettings.read(ctx).language)
        assertEquals("שפה", p.title)
        assertEquals("he", p.focusedId)
    }

    /** QA 11 Dec: in an English panel, "עברית" and "العربية" were pushed to the right edge of their rows. */
    @Test fun rightToLeftNamesLineUpWithTheOthers() {
        val p = panel()
        repeat(6) { press(p, KeyEvent.KEYCODE_DPAD_DOWN) }
        press(p, KeyEvent.KEYCODE_DPAD_CENTER)
        lay(p)
        fun labelLeft(id: String): Float {
            val row = p.rowView(id) as android.view.ViewGroup
            val label = (0 until row.childCount).map { row.getChildAt(it) }.filterIsInstance<android.widget.TextView>().first()
            return label.left + label.layout.getLineLeft(0)
        }
        assertEquals(labelLeft("en"), labelLeft("he"), 1f)
        assertEquals(labelLeft("en"), labelLeft("ar"), 1f)
    }

    /** QA 11 Dec: "Open Haven when the TV comes on" was cut to "...the TV come…". Long labels wrap to a second line. */
    @Test fun longLabelsAreNotCut() {
        val p = panel()
        repeat(7) { press(p, KeyEvent.KEYCODE_DPAD_DOWN) }
        press(p, KeyEvent.KEYCODE_DPAD_CENTER)   // This TV
        lay(p)
        val row = p.rowView("wake") as android.view.ViewGroup
        val label = (0 until row.childCount).map { row.getChildAt(it) }.filterIsInstance<android.widget.TextView>().first()
        val l = label.layout
        assertEquals("nothing cut", 0, (0 until l.lineCount).sumOf { l.getEllipsisCount(it) })
        // Robolectric measures text narrower than the TV's fonts, so the cut itself does not show here: the label must
        // be allowed a second line
        assertTrue("maxLines ${label.maxLines}", label.maxLines >= 2)
        assertTrue("the whole label is in the row", label.height <= row.height)
    }

    /** 27 Dec: supportsRtl was off, so Android ignored the card's direction: in Hebrew the icons stayed on the left and the arrows on the right. */
    @Test fun hebrewRowsRunFromTheRight() {
        HomeSettings.write(ctx, "lang", "he")
        val p = panel()
        val row = p.rowView("look") as android.view.ViewGroup
        val lefts = (0 until row.childCount).map { row.getChildAt(it).left }   // icon, label, value, arrow
        assertEquals(4, lefts.size)
        assertEquals("icon, label, value, arrow go from right to left: $lefts", lefts.sortedDescending(), lefts)
        assertEquals("the card itself stays on the right of the screen", 1920 - 40, p.card.right)
    }

    /** The hint starts with "OK", so by its own first letter it ran left to right; the TV itself is in English here. */
    @Test fun hebrewTitleAndHintSitOnTheRight() {
        HomeSettings.write(ctx, "lang", "he")
        val p = panel()
        val all = (0 until p.card.childCount).map { p.card.getChildAt(it) }.filterIsInstance<android.widget.TextView>().filter { it !== p.field }
        assertEquals("title and hint", 2, all.size)
        for (v in all) assertEquals("\"${v.text}\" ends at the right", (v.width - v.paddingLeft - v.paddingRight).toFloat(), v.layout.getLineRight(0), 1.5f)
    }

    @Test fun englishRowsRunFromTheLeft() {
        HomeSettings.write(ctx, "lang", "en")
        val row = panel().rowView("look") as android.view.ViewGroup
        val lefts = (0 until row.childCount).map { row.getChildAt(it).left }
        assertEquals(lefts.sorted(), lefts)
    }

    @Test fun focusedRowStaysOnScreen() {
        val p = panel()
        press(p, KeyEvent.KEYCODE_DPAD_UP)   // already at the top: nothing breaks
        assertEquals("look", p.focusedId)
        repeat(20) { press(p, KeyEvent.KEYCODE_DPAD_DOWN) }
        assertEquals("tv", p.focusedId)
    }

    private fun ok(p: SettingsPanel) = press(p, KeyEvent.KEYCODE_DPAD_CENTER)
    private fun down(p: SettingsPanel, n: Int = 1) = repeat(n) { press(p, KeyEvent.KEYCODE_DPAD_DOWN) }
    private fun idle() = org.robolectric.shadows.ShadowLooper.idleMainLooper()

    /** The panel on a real screen: posted work and the focus need a window. */
    private fun onScreen(): SettingsPanel {
        val a = org.robolectric.Robolectric.buildActivity(android.app.Activity::class.java).setup().get()
        return SettingsPanel(a, homeUnit(ctx)) { SettingsModel(ctx, Env()) }.also { a.setContentView(it); it.open(); idle() }
    }

    private val answer = """{"results":[
        {"name":"Leeds","latitude":53.79648,"longitude":-1.54785,"feature_code":"PPLA2","timezone":"Europe/London","admin1":"England","country":"United Kingdom"},
        {"name":"Leeds Airport","latitude":53.8,"longitude":-1.6,"feature_code":"AIRP","timezone":"Europe/London"},
        {"name":"Leeds","latitude":33.5,"longitude":-86.5,"feature_code":"PPL","timezone":"America/Chicago","admin1":"Alabama","country":"United States"}]}"""

    @Test fun aTownIsTypedFoundAndChosen() {
        val asked = ArrayList<String>()
        Places.executor = java.util.concurrent.Executor { it.run() }
        Places.fetch = { asked += it; answer }
        try {
            val p = onScreen()
            down(p); ok(p); ok(p); ok(p); idle()   // Weather, Place, Search
            assertEquals("Search for a city", p.title)
            assertEquals("the field has the keys", "", p.focusedId)
            assertTrue(p.field.hasFocus())
            p.field.setText("leeds")
            p.field.onEditorAction(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH); idle()
            assertTrue(asked.single(), "name=leeds" in asked.single())
            assertEquals("towns only", listOf("f:0", "f:1"), p.rowIds)
            assertEquals("f:0", p.focusedId)
            assertFalse("OK is the row's now", p.field.hasFocus())
            down(p); ok(p)
            assertEquals("back on Weather", "Weather", p.title)
            assertEquals(Place(33.5, -86.5, "Leeds", "America/Chicago"), HomeSettings.read(ctx).weather)
        } finally { Places.resetForTest() }
    }

    /** Shoham has times on Mako's page but was not in the list. */
    @Test fun everyTownIsInTheListAndAHeldKeyGoesThroughItFaster() {
        HomeSettings.write(ctx, "lang", "he")
        val p = onScreen()
        down(p); ok(p); ok(p)   // Weather, Place
        assertEquals("Search, the towns, Not set", Mako.TOWNS.size + 2, p.rowIds.size)
        val at = p.rowIds.indexOfFirst { "שוהם" in texts(p.rowView(it)) }
        var held = 0
        while (p.rowIds.indexOf(p.focusedId) + 3 <= at) p.handle(KeyEvent(0L, 0L, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_DOWN, held++))
        assertTrue("$held for $at rows", held < at / 2)
        down(p, at - p.rowIds.indexOf(p.focusedId)); idle()
        val lit = p.rowIds.filter { p.rowView(it)?.background != null }
        assertEquals("one row has the focus", listOf(p.focusedId), lit)
        ok(p)
        assertEquals(Place(31.9987, 34.9462, "שוהם", "Asia/Jerusalem"), HomeSettings.read(ctx).weather)
    }

    @Test fun aSearchWithNoAnswerSaysWhyAndCanBeTriedAgain() {
        Places.executor = java.util.concurrent.Executor { it.run() }
        try {
            for ((reply, said) in listOf<Pair<(String) -> String, String>>(
                { _: String -> """{"generationtime_ms":0.05}""" } to "No city with that name",
                { _: String -> throw java.io.IOException("offline") } to "No answer from the internet. Try again")) {
                Places.fetch = reply
                val p = onScreen()
                down(p); ok(p); ok(p); ok(p); idle()
                p.field.setText("zzz")
                press(p, KeyEvent.KEYCODE_ENTER); idle()   // a real keyboard
                assertEquals(listOf(said), texts(p.rowView("note")).filter { it.isNotEmpty() })
                assertTrue("still typing", p.field.hasFocus())
                p.close()
            }
        } finally { Places.resetForTest() }
    }

    /** An answer that comes after Back must not open over another page. */
    @Test fun aLateAnswerIsDropped() {
        var run: Runnable? = null
        Places.executor = java.util.concurrent.Executor { run = it }
        Places.fetch = { answer }
        try {
            val p = onScreen()
            down(p); ok(p); ok(p); ok(p); idle()
            p.field.setText("leeds"); press(p, KeyEvent.KEYCODE_ENTER)
            press(p, KeyEvent.KEYCODE_BACK)
            press(p, KeyEvent.KEYCODE_BACK)
            run!!.run(); idle()
            assertEquals("Weather", p.title)
            assertEquals(listOf("place", "units"), p.rowIds)
        } finally { Places.resetForTest() }
    }

    @Test fun aPersonIsAddedWithNoTypingOrTyped() {
        val p = onScreen()
        down(p, 5); ok(p); ok(p); idle()
        assertEquals("Add a person", p.title)
        assertTrue(p.field.hasFocus())
        down(p); ok(p)                               // the first ready name
        assertEquals("People", p.title)
        assertEquals(listOf("Dad"), HomeSettings.people(ctx))
        down(p); if (p.focusedId != "person_add") press(p, KeyEvent.KEYCODE_DPAD_UP)
        assertEquals("person_add", p.focusedId)
        ok(p); idle()
        assertEquals("the field starts empty", "", p.field.text.toString())
        key(p, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_N); key(p, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_N)
        assertEquals("letters reach the field", "n", p.field.text.toString())
        p.field.setText("dad"); press(p, KeyEvent.KEYCODE_ENTER); idle()
        assertTrue(texts(p.rowView("note")).contains("This name is already on the list"))
        p.field.setText("Noa"); press(p, KeyEvent.KEYCODE_ENTER); idle()
        assertEquals(listOf("Dad", "Noa"), HomeSettings.people(ctx))
        assertEquals(View.GONE, p.field.visibility)
        assertTrue("the panel has the keys again", p.isFocused)
    }
}
