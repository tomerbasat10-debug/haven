package app.couchtv.launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Which home a crashing home stands aside for. couch-tv and Haven can both be installed, each with its own guard:
 * Haven must never hand the screen to couch-tv, even when couch-tv is the only other home on the TV.
 */
class CrashGuardStockHomeTest {
    private val self = "app.haven.tv"
    private val couchTv = "app.couchtv.launcher" to "app.couchtv.launcher.MainActivity"
    private val googleTv = FireWatch.GOOGLE_TV_HOME to "${FireWatch.GOOGLE_TV_HOME}.home.HomeActivity"
    private val androidTv = FireWatch.ANDROID_TV_HOME to "${FireWatch.ANDROID_TV_HOME}.MainActivity"
    private val maker = "com.maker.home" to "com.maker.home.Launcher"

    @Test fun googleTvFirstThenAndroidTv() {
        assertEquals(googleTv, CrashGuard.pickStockHome(listOf(couchTv, maker, androidTv, googleTv), self))
        assertEquals(androidTv, CrashGuard.pickStockHome(listOf(couchTv, maker, androidTv), self))
    }

    @Test fun aMakersHomeBeforeNothing() {
        assertEquals(maker, CrashGuard.pickStockHome(listOf(couchTv, maker), self))
    }

    @Test fun neverCouchTv() {
        assertNull(CrashGuard.pickStockHome(listOf(couchTv), self))
    }

    @Test fun neverItselfNorAndroidsStandIns() {
        assertNull(CrashGuard.pickStockHome(listOf(
            self to "$self.MainActivity",
            "com.android.settings" to "com.android.settings.FallbackHome",
            "com.android.tv.settings" to "com.android.tv.settings.RecoveryActivity",
            "android" to "com.android.internal.app.ResolverActivity",
        ), self))
    }
}
