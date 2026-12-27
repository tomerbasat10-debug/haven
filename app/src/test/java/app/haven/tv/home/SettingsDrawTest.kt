package app.haven.tv.home

import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.ScrollView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper
import java.util.concurrent.TimeUnit

/** The settings card's real pixels: the focused row is whole, and rows that scrolled away stay inside the list. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = Application::class, qualifiers = "w1920dp-h1080dp-mdpi")
class SettingsDrawTest {
    private val ctx: Context get() = RuntimeEnvironment.getApplication()

    private class Env : SettingsEnv {
        override fun apps() = emptyList<Pair<String, String>>()
        override fun wakeOn() = true
        override fun setWakeOn(on: Boolean) {}
        override fun updateState() = "{}"
        override fun checkUpdates() {}
        override fun installUpdate() {}
        override fun setUpdatesAuto(on: Boolean) {}
        override fun openAndroidSettings() = true
        override fun version() = "0.1.0"
        override fun changed() {}
    }

    @Before fun clean() {
        ctx.getSharedPreferences("page", Context.MODE_PRIVATE).edit().clear().commit()
        ctx.getSharedPreferences("home", Context.MODE_PRIVATE).edit().clear().commit()
        HomeConfig.resetForTest()
        HomeConfig.bundledText = { null }
    }

    private fun panel() = SettingsPanel(ctx, homeUnit(ctx)) { SettingsModel(ctx, Env()) }.also { it.open(); lay(it) }

    private fun lay(v: View) {
        v.measure(View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY))
        v.layout(0, 0, 1920, 1080)
        ShadowLooper.idleMainLooper(2, TimeUnit.SECONDS)
    }

    private fun press(p: SettingsPanel, code: Int) {
        p.handle(KeyEvent(KeyEvent.ACTION_DOWN, code)); p.handle(KeyEvent(KeyEvent.ACTION_UP, code)); lay(p)
    }

    private fun draw(p: SettingsPanel) = Bitmap.createBitmap(1920, 1080, Bitmap.Config.ARGB_8888).also { p.draw(Canvas(it)) }

    private fun place(p: SettingsPanel, v: View): Pair<Int, Int> {
        var x = 0; var y = 0; var w: View = v
        while (w !== p) { x += w.left; y += w.top; w = w.parent as View; x -= w.scrollX; y -= w.scrollY }
        return x to y
    }

    /** The row grows by 1.03, about 9px on each side; the card cut that off and the ends looked square. */
    private fun assertWhole() {
        val p = panel()
        val row = p.rowView(p.focusedId)!!
        val (x, y) = place(p, row)
        val b = draw(p)
        val over = (row.width * 0.015f).toInt() - 2
        assertTrue("the row grows past its place", over >= 5)
        assertEquals("left end", Color.WHITE, b.getPixel(x - over, y + row.height / 2))
        assertEquals("right end", Color.WHITE, b.getPixel(x + row.width + over, y + row.height / 2))
    }

    @Test fun focusedRowIsWhole() = assertWhole()

    @Test fun focusedRowIsWholeInHebrew() {
        HomeSettings.write(ctx, "lang", "he")
        assertWhole()
    }

    /** Scrolled down to, a row stopped flush with the list's end, and its growth and shadow were cut there. */
    @Test fun rowScrolledToHasRoomBelow() {
        val p = SettingsPanel(ctx, homeUnit(ctx)) { SettingsModel(ctx, Env()) }
        // in a window: a view outside one keeps what it posts, and the scroll is posted
        Robolectric.buildActivity(android.app.Activity::class.java).setup().get().setContentView(p)
        p.open(); lay(p)
        repeat(p.rowIds.indexOf("language")) { press(p, KeyEvent.KEYCODE_DPAD_DOWN) }
        press(p, KeyEvent.KEYCODE_DPAD_CENTER)
        val scroll = (0 until p.card.childCount).map { p.card.getChildAt(it) }.first { it is ScrollView } as ScrollView
        repeat(12) {
            press(p, KeyEvent.KEYCODE_DPAD_DOWN)
            repeat(40) { draw(p); ShadowLooper.idleMainLooper(16, TimeUnit.MILLISECONDS) }   // drawing moves the scroll
        }
        assertTrue("it scrolled", scroll.scrollY > 0)
        val row = p.rowView(p.focusedId)!!
        val room = place(p, scroll).second + scroll.height - (place(p, row).second + row.height)
        assertTrue("room below the row: $room", room >= (0.5f * homeUnit(ctx)).toInt())
    }

    /** The language list is longer than the card. */
    @Test fun scrolledRowsStayInTheList() {
        val p = panel()
        repeat(p.rowIds.indexOf("language")) { press(p, KeyEvent.KEYCODE_DPAD_DOWN) }
        press(p, KeyEvent.KEYCODE_DPAD_CENTER)
        val scroll = (0 until p.card.childCount).map { p.card.getChildAt(it) }.first { it is ScrollView } as ScrollView
        val (_, top) = place(p, scroll)
        val bottom = top + scroll.height
        val before = draw(p)
        scroll.scrollTo(0, 300)
        assertTrue("it scrolled", scroll.scrollY > 0)
        assertTrue("rows are left below", scroll.scrollY + scroll.height < (scroll.getChildAt(0) as ViewGroup).height)
        val after = draw(p)
        val outside = (0 until top) + (bottom until 1080)
        assertTrue("the title and the hint are as before", outside.all { yy -> (1200 until 1920 step 3).all { xx -> before.getPixel(xx, yy) == after.getPixel(xx, yy) } })
    }
}
