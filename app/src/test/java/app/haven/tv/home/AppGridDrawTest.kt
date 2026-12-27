package app.haven.tv.home

import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.view.View
import android.view.ViewGroup
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** More apps, as drawn: the focused tile grows and lifts, and nothing may cut its ring or its name (27 Dec). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w1920dp-h1080dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AppGridDrawTest {
    private val ctx: Context get() = RuntimeEnvironment.getApplication()
    private val u: Float get() = homeUnit(ctx)

    @Before fun fresh() {
        DockIcons.resetForTest()
        DockIcons.executor = java.util.concurrent.Executor { }   // no icon work in these tests
    }

    @After fun after() = DockIcons.resetForTest()

    private fun grid(n: Int) = AppGridView(ctx, u, HomeCache(java.io.File(ctx.cacheDir, "grid")), {}, {}, {}).also { g ->
        g.rebind((1..n).map { AppEntry("app.n$it", "HHHH", false) })
        g.measure(View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY))
        g.layout(0, 0, 1920, 1080)
    }

    private fun tiles(v: View): List<AppTile> = when (v) {
        is AppTile -> listOf(v)
        is ViewGroup -> (0 until v.childCount).flatMap { tiles(v.getChildAt(it)) }
        else -> emptyList()
    }

    /** Where [t] is laid out in [g], before its focus scale and lift. */
    private fun place(g: View, t: View): Pair<Int, Int> {
        var x = 0; var y = 0; var v: View = t
        while (v !== g) { x += v.left; y += v.top; v = v.parent as View; x -= v.scrollX; y -= v.scrollY }
        return x to y
    }

    private fun draw(g: View): Bitmap = Bitmap.createBitmap(1920, 1080, Bitmap.Config.ARGB_8888).also { g.draw(Canvas(it).apply { drawColor(Color.BLACK) }) }
    private fun white(b: Bitmap, x: Int, y: Int) = Color.red(b.getPixel(x, y)) > 200 && Color.green(b.getPixel(x, y)) > 200

    @Test fun focusedTileInTheTopRowIsWhole() {
        val g = grid(11)
        val t = tiles(g).first { it.focused }
        val (x, y) = place(g, t)
        val b = draw(g)
        // scale 1.16 and a 0.625u lift put the ring's top edge about 1.47u above the tile's own place
        assertTrue("the ring's top edge is drawn", white(b, x + t.width / 2, y - (1.4f * u).toInt()))
    }

    @Test fun focusedTileInTheFirstColumnIsWhole() {
        val g = grid(11)
        val t = tiles(g).first { it.focused }
        val (x, y) = place(g, t)
        // scale 1.16 and the ring reach about 0.85u past the tile's own left side
        assertTrue("the ring's left edge is drawn", white(draw(g), x - (0.75f * u).toInt(), y + t.height / 2))
    }

    @Test fun focusedTileInTheLastColumnIsWhole() {
        val g = grid(14)
        repeat(11) { g.dispatchKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_DPAD_RIGHT)) }
        org.robolectric.shadows.ShadowLooper.idleMainLooper(2, java.util.concurrent.TimeUnit.SECONDS)
        val t = tiles(g).first { it.focused }
        assertEquals("the twelfth tile has the focus", 11, tiles(g).indexOf(t))
        val (x, y) = place(g, t)
        assertTrue("the ring's right edge is drawn", white(draw(g), x + t.width + (0.75f * u).toInt(), y + t.height / 2))
    }

    /** The other side of it: rows scrolled out of the panel must stay inside it. */
    @Test fun scrolledRowsStayInThePanel() {
        val g = grid(60)
        repeat(4) { g.dispatchKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_DPAD_DOWN)) }
        org.robolectric.shadows.ShadowLooper.idleMainLooper(2, java.util.concurrent.TimeUnit.SECONDS)
        val t = tiles(g)
        val scroll = generateSequence(t[0] as View) { it.parent as? View }.first { it is android.widget.ScrollView } as android.widget.ScrollView
        scroll.scrollTo(0, Int.MAX_VALUE / 2)
        assertTrue("it scrolled", scroll.scrollY > 0)
        val top = (scroll.parent as View).top
        val b = draw(g)
        assertTrue("nothing is drawn above the panel", (0 until top - 1 step 3).all { yy -> (0 until 1920 step 7).all { xx -> b.getPixel(xx, yy) == Color.BLACK } })
    }

    @Test fun focusedNameInTheLastRowShows() {
        val g = grid(11)
        val t = tiles(g).first { it.focused }
        val (x, y) = place(g, t)
        val b = draw(g)
        val below = (y + t.height + (1.2f * u).toInt()) until (y + t.height + (3.2f * u).toInt())
        assertTrue("the app's name is drawn under its tile", below.any { yy -> (x until x + t.width).any { xx -> white(b, xx, yy) } })
    }
}
