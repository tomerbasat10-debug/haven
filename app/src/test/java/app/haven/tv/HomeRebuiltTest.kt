package app.haven.tv

import android.app.Application
import android.content.Context
import android.net.ConnectivityManager
import app.haven.tv.home.AerialPlayer
import app.haven.tv.home.DockIcons
import app.haven.tv.home.HomeView
import app.haven.tv.home.Posters
import app.haven.tv.home.Shabbat
import app.haven.tv.home.Weather
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper
import java.util.concurrent.Executor
import java.util.concurrent.TimeUnit

/**
 * A switch to or from Hebrew builds the home again in the same process: the old one must go (27 Dec: each kept 4.4 MB
 * for good), and it is not a new start (two quick ones looked like a crash loop, and the TV's own home came up).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [23, 34], application = Application::class, qualifiers = "w1920dp-h1080dp-mdpi")
class HomeRebuiltTest {
    private val ctx: Context get() = RuntimeEnvironment.getApplication()

    @Before fun quiet() {
        HomeView.executor = Executor { it.run() }
        DockIcons.executor = Executor { }
        Posters.resetForTest(); Posters.executor = Executor { }; Posters.topExecutor = Executor { }
        Weather.executor = Executor { }
        Shabbat.executor = Executor { }
        AerialPlayer.resetForTest()
        AerialPlayer.executor = Executor { }
        AerialPlayer.online = { false }
        AerialPlayer.cachedProbe = { _, _ -> false }
        CrashGuard.reset(ctx)
    }

    @After fun reset() {
        CrashGuard.reset(ctx)
        Weather.resetForTest(); Shabbat.resetForTest(); AerialPlayer.resetForTest(); DockIcons.resetForTest()
    }

    @Test fun networkCallbackGoesWithTheHome() {
        val net = shadowOf(ctx.getSystemService(ConnectivityManager::class.java))
        val c = Robolectric.buildActivity(MainActivity::class.java).setup()
        assertEquals("listens while it is there", 1, net.networkCallbacks.size)
        c.pause().stop().destroy()
        assertEquals("and not after", 0, net.networkCallbacks.size)
    }

    private fun starts() = ctx.getSharedPreferences("crash_guard", Context.MODE_PRIVATE).getString("starts", "")!!.split(",").filter { it.isNotBlank() }.size

    @Test fun rebuiltHomeIsNotANewStart() {
        val c = Robolectric.buildActivity(MainActivity::class.java).setup()
        val first = c.get()
        assertEquals(1, starts())
        repeat(3) { c.recreate() }
        assertTrue("it was built again", c.get() !== first)
        assertEquals("still one start", 1, starts())
        assertFalse("Haven stays", CrashGuard.standingAside(ctx))
        assertTrue("with its home on screen", !c.get().isFinishing && c.get().homeView != null)
    }

    /** What the guard is for: starts that never settle, each in a new process, are counted as before. */
    @Test fun startsThatDieAreStillCounted() {
        repeat(2) { Robolectric.buildActivity(MainActivity::class.java).setup() }
        assertEquals(2, starts())
        assertTrue("the TV's own home takes over", CrashGuard.standingAside(ctx))
    }

    /** The start still counts as a good one when the home was built again within its first 20 s. */
    @Test fun startSettlesAfterTheHomeIsGone() {
        val c = Robolectric.buildActivity(MainActivity::class.java).setup()
        val p = ctx.getSharedPreferences("crash_guard", Context.MODE_PRIVATE)
        assertTrue("the start is written down", p.contains("starts"))
        c.pause().stop().destroy()
        ShadowLooper.idleMainLooper(CrashGuard.SETTLE_MS + 1_000, TimeUnit.MILLISECONDS)
        assertTrue("and struck off", !p.contains("starts"))
    }
}
