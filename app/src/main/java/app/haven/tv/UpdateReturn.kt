package app.haven.tv

import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import android.util.Log

/**
 * Haven back on screen after an update started from its own settings. Android stops the app to replace it, and on a
 * TV whose own home outranks Haven that home comes up before the Home button watch is bound again, so the watch never
 * sees it (a "yes" box, 27 Dec 2026: 16 s on the Google home, until Haven was opened again).
 *
 * The version handed to Android's installer is written down ([started]). The new version looks for it as it starts
 * ([reopen], from FireWatch: the update broadcast, and the watch being bound) and opens Haven once. Never over
 * something else: any other app or input seen since then forgets it ([seen]), and so does [FRESH_MS]. An update that
 * came another way (a computer, another store) opens nothing.
 */
object UpdateReturn {
    private const val PREFS = "update_return"
    private const val TAG = "haven.update"
    private const val VERSION = "version"
    /** Only right after the update: later the person may be somewhere no window event told of. */
    const val FRESH_MS = 30_000L
    /** Android's "update this app?" screen, and Play Protect's question about an app from outside the store. */
    private val INSTALLERS = setOf("com.google.android.packageinstaller", "com.android.packageinstaller", "com.android.vending")

    private fun prefs(c: Context) = c.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** This version goes to Android's installer now. Written at once: the process is about to be stopped. */
    fun started(c: Context, versionCode: Long) { prefs(c).edit().putLong(VERSION, versionCode).commit() }

    fun forget(c: Context) { if (prefs(c).contains(VERSION)) prefs(c).edit().remove(VERSION).apply() }

    /** The watch saw this screen come forward: another app or an input means the person went elsewhere. */
    fun seen(c: Context, pkg: String?) {
        if (!prefs(c).contains(VERSION) || !elsewhere(pkg, c.packageName)) return
        Log.i(TAG, "$pkg came forward: not opening after the update")
        forget(c)
    }

    fun elsewhere(pkg: String?, own: String): Boolean = pkg !in INSTALLERS &&
        WakeRules.classify(pkg, setOf(own)).let { it == WakeRules.Front.OTHER || it == WakeRules.Front.INPUT }

    fun due(asked: Long, running: Long, sinceUpdateMs: Long): Boolean = asked == running && sinceUpdateMs in 0..FRESH_MS

    /** Opens Haven if this is the version the person just updated to. [c] is the bound watch, or any context where Haven may show over other apps. */
    fun reopen(c: Context, inFront: Boolean = MainActivity.isInFront()) {
        val asked = prefs(c).getLong(VERSION, -1L)
        if (asked < 0) return
        val info = runCatching { c.packageManager.getPackageInfo(c.packageName, 0) }.getOrNull() ?: return
        val running = if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else @Suppress("DEPRECATION") info.versionCode.toLong()
        if (running < asked) return   // still the old version: the update has not happened yet
        val since = System.currentTimeMillis() - info.lastUpdateTime
        if (inFront || !due(asked, running, since)) { forget(c); Log.i(TAG, "updated $since ms ago, in front $inFront: nothing to open"); return }
        // Android 10 and newer refuse a start from the background unless the watch is bound or Haven may show over other apps
        if (Build.VERSION.SDK_INT >= 29 && c !is FireWatch && !Settings.canDrawOverlays(c)) return
        forget(c)
        if (CrashGuard.standingAside(c)) { Log.i(TAG, "updated, but standing aside after crashes"); return }
        Log.i(TAG, "updated from Home settings: putting Haven back in front")
        runCatching { c.startActivity(Intent(c, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra(WakeRules.EXTRA_OWN_OPEN, true)) }
    }
}
