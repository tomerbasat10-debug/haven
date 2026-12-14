package app.haven.tv

import android.app.Application
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Any build without -PupdateRepo (a debug or benchmark build from this repository) looks for updates in Haven's own
 * releases, and takes haven.apk from them. couch-tv's releases are another app (another package, another key), so
 * Android could never install them over this one.
 */
@RunWith(RobolectricTestRunner::class)   // Updater holds a main-thread Handler
@Config(sdk = [34], application = Application::class)
class UpdateRepoTest {
    @Test fun updatesComeFromHaven() {
        assertEquals("tomerbasat10-debug/haven", BuildConfig.UPDATE_REPO)
        assertEquals("app.haven.tv", BuildConfig.APPLICATION_ID)
        assertEquals("haven.apk", Updater.assetNameForTest())
    }
}
