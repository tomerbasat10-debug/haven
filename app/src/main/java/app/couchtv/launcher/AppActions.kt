package app.couchtv.launcher

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.Settings

/**
 * What the home does to the TV's apps: open one, its app info, Android's remove dialog, the TV's own Settings.
 * Moved out of MainActivity as it was; every start is posted to the main thread and opens in a new task.
 */
internal object AppActions {

    private val main = Handler(Looper.getMainLooper())

    /** Hold OK on an app, "Uninstall" (the native home's menu): Android's own remove dialog, never ourselves. */
    fun uninstallApp(a: Activity, pkg: String): Boolean {
        if (pkg.isBlank() || pkg == a.packageName) return false
        main.post {
            val del = Intent(Intent.ACTION_DELETE, Uri.parse("package:$pkg")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            try {
                a.startActivity(del)
            } catch (e: Exception) {
                try {
                    a.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$pkg"))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                } catch (e2: Exception) {}
            }
        }
        return true
    }

    /** Hold OK on an app, "App info": Android's app details screen for that package. */
    fun showAppInfo(a: Activity, pkg: String): Boolean {
        if (pkg.isBlank()) return false
        return start(a, Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$pkg")))
    }

    fun launchPackage(a: Activity, pkg: String): Boolean {
        val i = a.packageManager.getLeanbackLaunchIntentForPackage(pkg)
            ?: a.packageManager.getLaunchIntentForPackage(pkg)
            ?: return false
        // Bell's Fibe app is the home on a Bell Streamer and also its live TV: opened on purpose, it stays (#168).
        if (pkg == FireWatch.BELL_FIBE_HOME) FireWatch.fibeOpenedNow()
        if (pkg == "com.android.tv.settings") return startSettings(a, i)
        return start(a, i)
    }

    /**
     * The TV's own Settings, from the native settings. The first of these the TV can open (B6: the gear's "TV settings"
     * did not open on the yes box, so it no longer relies on ACTION_SETTINGS alone).
     */
    fun openAndroidSettings(a: Activity): Boolean {
        val tv = "com.android.tv.settings"
        // the TV's own Settings app before the generic action: on the yes box ACTION_SETTINGS resolves but does not open
        val tries = listOfNotNull(
            Intent().setClassName(tv, "$tv.MainSettings"),
            a.packageManager.getLeanbackLaunchIntentForPackage(tv),
            Intent(Settings.ACTION_SETTINGS),
            a.packageManager.getLaunchIntentForPackage(tv),
        )
        val i = tries.firstOrNull { a.packageManager.resolveActivity(it, 0) != null } ?: return false
        return startSettings(a, i)
    }

    /** Starts a Settings screen. The Settings app keeps one task, so it is cleared: TV settings opens on its main
     *  menu, not on whichever settings page was left open last time (Network, say). */
    private fun startSettings(a: Activity, i: Intent): Boolean = start(a, i.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK))

    fun start(a: Activity, i: Intent): Boolean = try {
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        main.post {
            try {
                a.startActivity(i)
            } catch (_: Exception) {
            }
        }
        true
    } catch (e: Exception) {
        false
    }
}
