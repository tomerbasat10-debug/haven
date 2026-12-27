package app.haven.tv.home

import android.app.Application
import android.content.Context
import android.view.KeyEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** B1 (walkthrough 11 Dec): the OK release that opened the menu used to pick "Off" and close it at once. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w1920dp-h1080dp-mdpi")
class SleepMenuTest {
    private val ctx: Context get() = RuntimeEnvironment.getApplication()

    private fun key(action: Int, code: Int, repeat: Int = 0) = KeyEvent(0L, 0L, action, code, repeat)

    @Test fun upWithoutDownDoesNotPick() {
        val picked = ArrayList<Int>()
        val m = HomeView.SleepMenu(ctx, 16f) { picked.add(it) }
        m.show(0)
        m.handle(key(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DPAD_CENTER))
        assertTrue(m.isShowing)
        assertTrue(picked.isEmpty())
    }

    @Test fun fullPressPicks() {
        val picked = ArrayList<Int>()
        val m = HomeView.SleepMenu(ctx, 16f) { picked.add(it) }
        m.show(0)
        m.handle(key(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_DOWN))
        m.handle(key(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_CENTER))
        m.handle(key(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DPAD_CENTER))
        assertEquals(listOf(15), picked)
        assertFalse(m.isShowing)
    }

    @Test fun reopenedMenuNeedsAFreshPress() {
        val picked = ArrayList<Int>()
        val m = HomeView.SleepMenu(ctx, 16f) { picked.add(it) }
        m.show(0)
        m.handle(key(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_CENTER))
        m.hide()
        m.show(0)
        m.handle(key(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DPAD_CENTER))
        assertTrue(m.isShowing)
        assertTrue(picked.isEmpty())
    }

    private fun shownTexts(m: HomeView.SleepMenu): List<String> {
        val col = m.getChildAt(0) as android.view.ViewGroup
        return (0 until col.childCount).map { col.getChildAt(it) as android.widget.TextView }
            .filter { it.visibility == android.view.View.VISIBLE }.map { it.text.toString() }
    }

    private fun ok(m: HomeView.SleepMenu) {
        m.handle(key(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_CENTER))
        m.handle(key(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DPAD_CENTER))
    }

    @Test fun speaksHavensLanguage() {
        val m = HomeView.SleepMenu(ctx, 16f) { }
        m.show(0, localized(ctx, "he"))
        assertEquals(listOf("כבוי", "15 דקות", "30 דקות", "60 דקות", "90 דקות"), shownTexts(m))
        m.show(0, localized(ctx, "en"))
        assertEquals(listOf("Off", "15 minutes", "30 minutes", "60 minutes", "90 minutes"), shownTexts(m))
    }

    /** The timer ran out and nothing happened: without the permission it now says so, and OK opens its screen. */
    @Test fun withoutThePermissionItAsksInsteadOfOfferingTimes() {
        val picked = ArrayList<Int>(); var opened = 0
        val m = HomeView.SleepMenu(ctx, 16f, onFix = { opened++ }) { picked.add(it) }
        m.show(0, ctx, app.haven.tv.SleepAccess.ASK)
        assertEquals(2, shownTexts(m).size)
        assertTrue(shownTexts(m)[0], shownTexts(m)[0].contains("permission"))
        ok(m)
        assertEquals(1, opened)
        assertTrue("no time is set", picked.isEmpty())
        assertFalse(m.isShowing)
        // allowed now: the times again
        m.show(0, ctx, app.haven.tv.SleepAccess.OK)
        assertEquals(5, shownTexts(m).size)
    }

    @Test fun whereNothingCanTurnTheTvOffItSaysSo() {
        val picked = ArrayList<Int>(); var opened = 0
        val m = HomeView.SleepMenu(ctx, 16f, onFix = { opened++ }) { picked.add(it) }
        m.show(30, ctx, app.haven.tv.SleepAccess.NONE)
        assertEquals(listOf("This TV does not let Haven turn it off"), shownTexts(m))
        ok(m)
        assertEquals(0, opened)
        assertTrue(picked.isEmpty())
    }
}
