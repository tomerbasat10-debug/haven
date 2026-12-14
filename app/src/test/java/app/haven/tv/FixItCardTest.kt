package app.haven.tv

import android.app.Application
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The Fix it card at a 1080p TV (960 x 540 dp): it opens, its steps and Done are on it and Done is whole on the screen,
 * and it has no computer route (no Setup QR, no "Fix it for me", nothing about Couch TV).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = Application::class)
class FixItCardTest {
    private fun texts(v: View): List<TextView> =
        if (v is TextView) listOf(v) else if (v is ViewGroup) (0 until v.childCount).flatMap { texts(v.getChildAt(it)) } else emptyList()
    private fun find(v: View, tag: String): View? {
        if (tag == v.tag) return v
        if (v is ViewGroup) for (i in 0 until v.childCount) find(v.getChildAt(i), tag)?.let { return it }
        return null
    }

    @Test @Config(qualifiers = "w960dp-h540dp-land-xhdpi")
    fun theCardHasTheStepsAndDoneAndNoComputerRoute() {
        val a = Robolectric.buildActivity(FixItActivity::class.java).create().start().resume().visible().get()
        val root = a.window.decorView
        root.measure(View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY))
        root.layout(0, 0, 1920, 1080)
        val words = texts(root).map { it.text.toString() }
        assertTrue(words.toString(), words.contains("Let's make Haven open every time"))
        val done = texts(root).firstOrNull { it.text == "Done" }
        assertNotNull("Done is on the card", done)
        var x = 0; var y = 0; var p: View? = done
        while (p != null && p !== root) { x += p.left; y += p.top; p = p.parent as? View }
        assertTrue("Done is whole on the screen ($x, $y)", x >= 0 && y >= 0 && x + done!!.width <= 1920 && y + done.height <= 1080)
        assertNull("no Setup QR", find(root, "get-setup"))
        for (w in words) assertFalse(w, w.contains("Couch TV") || w.contains("Setup") || w.contains("Fix it for me") || w.contains("computer"))
    }
}
