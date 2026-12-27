package app.haven.tv.home

import android.graphics.Bitmap
import android.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

@RunWith(RobolectricTestRunner::class)
class HomeCacheTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun cacheRoundTripsAndSurvivesCorruptFile() {
        val dir = File(tmp.root, "home")
        val c = HomeCache(dir)
        assertNull(c.get("apps"))
        c.put("apps", "[{\"package\":\"a\"}]")
        assertEquals("[{\"package\":\"a\"}]", c.get("apps"))
        File(dir, "apps.json").writeText("{not json")
        assertNull(HomeCache(dir).get("apps"))   // the next start reads the file
        assertNull(c.icon("a"))
        val b = Bitmap.createBitmap(300, 200, Bitmap.Config.ARGB_8888).also { it.eraseColor(Color.RED) }
        c.putIcon("a", b)
        val back = c.icon("a")
        assertNotNull(back)
        assertEquals(HomeCache.ICON_PX, back!!.width)
        File(dir, "icons/a.png").writeText("garbage")
        assertNull(c.icon("a"))
    }

    @Test fun aSnapshotIsReadFromDiskOnce() {
        val dir = File(tmp.root, "home")
        HomeCache(dir).put("weather", "{\"at\":1}")
        val c = HomeCache(dir)
        assertEquals("{\"at\":1}", c.get("weather"))
        File(dir, "weather.json").delete()
        assertEquals("from memory", "{\"at\":1}", c.get("weather"))
        c.put("weather", "{\"at\":2}")
        assertEquals("{\"at\":2}", c.get("weather"))
        c.put("weather", "{broken")
        assertNull(c.get("weather"))
    }
}
