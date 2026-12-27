package app.haven.tv

import android.app.Application
import android.content.Context
import android.content.pm.PackageInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSettings

/** Haven comes back by itself after its own update, once, and never over another app. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class UpdateReturnTest {
    private val ctx: Context get() = RuntimeEnvironment.getApplication()
    private val watch by lazy { Robolectric.buildService(FireWatch::class.java).create().get() }
    private fun opened() = shadowOf(ctx as Application).nextStartedActivity?.component?.className

    private fun installed(version: Long, agoMs: Long) = shadowOf(ctx.packageManager).installPackage(PackageInfo().apply {
        packageName = ctx.packageName; longVersionCode = version; lastUpdateTime = System.currentTimeMillis() - agoMs
        applicationInfo = ctx.applicationInfo
    })

    @Before fun clean() { UpdateReturn.forget(ctx); CrashGuard.reset(ctx); ShadowSettings.setCanDrawOverlays(false) }

    @Test fun theWatchOpensHavenOnceAfterItsOwnUpdate() {
        UpdateReturn.started(ctx, 9)
        installed(9, 3_000)
        UpdateReturn.reopen(watch, inFront = false)
        assertEquals(MainActivity::class.java.name, opened())
        UpdateReturn.reopen(watch, inFront = false)
        assertNull("once", opened())
    }

    @Test fun theUpdateBroadcastLeavesItToTheWatchUnlessItMayOpen() {
        UpdateReturn.started(ctx, 9)
        installed(9, 1_000)
        UpdateReturn.reopen(ctx, inFront = false)
        assertNull("Android would refuse this start", opened())
        ShadowSettings.setCanDrawOverlays(true)
        UpdateReturn.reopen(ctx, inFront = false)
        assertEquals(MainActivity::class.java.name, opened())
    }

    @Test fun havenAlreadyInFrontIsLeftAlone() {
        UpdateReturn.started(ctx, 9)
        installed(9, 1_000)
        UpdateReturn.reopen(watch, inFront = true)
        UpdateReturn.reopen(watch, inFront = false)
        assertNull("done with", opened())
    }

    @Test fun anUpdateFromAComputerOpensNothing() {
        installed(9, 1_000)
        UpdateReturn.reopen(watch, inFront = false)
        assertNull(opened())
    }

    @Test fun theOldVersionKeepsWaitingForItsUpdate() {
        UpdateReturn.started(ctx, 9)
        installed(8, 1_000)
        UpdateReturn.reopen(watch, inFront = false)
        assertNull(opened())
        installed(9, 1_000)
        UpdateReturn.reopen(watch, inFront = false)
        assertEquals(MainActivity::class.java.name, opened())
    }

    @Test fun anotherAppOrAnInputForgetsIt() {
        for (pkg in listOf("com.netflix.ninja", "com.google.android.tv")) {
            UpdateReturn.started(ctx, 9)
            installed(9, 1_000)
            UpdateReturn.seen(ctx, pkg)
            UpdateReturn.reopen(watch, inFront = false)
            assertNull(pkg, opened())
        }
    }

    @Test fun theInstallerTheTvsHomeAndHavenAreNotElsewhere() {
        for (pkg in listOf("com.google.android.packageinstaller", "com.android.vending", FireWatch.ANDROID_TV_HOME, FireWatch.GOOGLE_TV_HOME, "com.android.systemui", "app.haven.tv", null))
            assertFalse("$pkg", UpdateReturn.elsewhere(pkg, "app.haven.tv"))
    }

    @Test fun onlyRightAfterTheUpdate() {
        assertTrue(UpdateReturn.due(9, 9, 0))
        assertTrue(UpdateReturn.due(9, 9, UpdateReturn.FRESH_MS))
        assertFalse("long after", UpdateReturn.due(9, 9, UpdateReturn.FRESH_MS + 1))
        assertFalse("another version", UpdateReturn.due(9, 10, 1_000))
        assertFalse("the clock went back", UpdateReturn.due(9, 9, -5_000))
    }
}
