package app.haven.tv

import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import app.haven.tv.home.HomeData

/** The sleep timer: it works, it needs a permission this TV has a screen for, or it cannot work here. */
internal enum class SleepAccess { OK, ASK, NONE }

/**
 * Keep watching with no computer: opening and hiding Watch Next items and the apps' Continue Watching cards, asking
 * for the permission to read them, and the sleep timer. Moved out of MainActivity as it was.
 * [sleepNow] is what the sleep timer does when it runs out: the TV off, else its screensaver.
 */
internal class WatchNextActions(private val a: Activity, private val sleepNow: () -> Boolean) {

    private val main = Handler(Looper.getMainLooper())
    private val prefs by lazy { a.getSharedPreferences("home", Activity.MODE_PRIVATE) }

    private val WATCH_NEXT = HomeData.WATCH_NEXT
    private val READ_TV = HomeData.READ_TV
    /** The channel card opened last and when, for one retry if the app crashes on the way in. */
    @Volatile private var channelOpened: Pair<Long, Intent>? = null
    private val CHANNEL_RETRY_MS = 3000L

    /** Asks once. Without it Android answers the Watch Next query with nothing. */
    fun askPermission() {
        if (a.checkSelfPermission(READ_TV) == PackageManager.PERMISSION_GRANTED) return
        if (prefs.getBoolean("askedWatchNext", false)) return
        prefs.edit().putBoolean("askedWatchNext", true).apply()
        try { a.requestPermissions(arrayOf(READ_TV), 77) } catch (e: Exception) {}
    }

    /**
     * The home is back in front (MainActivity.onResume). Back within a moment of opening a channel card: the app
     * crashed on the way in (see [openItem]). Open it once more; this time it starts cold.
     */
    fun resumed() {
        channelOpened?.let { (at, i) ->
            channelOpened = null
            if (android.os.SystemClock.elapsedRealtime() - at < CHANNEL_RETRY_MS) AppActions.start(a, i)
        }
    }

    fun openItem(id: String): Boolean {
        try {
            // a card from an app's own Continue Watching channel (channelCards), or a Watch Next row
            val fromChannel = id.startsWith(HomeData.CHANNEL_CARD)
            val (pkg, raw) = (if (fromChannel) channelItem(id.removePrefix(HomeData.CHANNEL_CARD)) else watchNextRow(id)) ?: return false
            if (raw != null) {
                try {
                    val i = Intent.parseUri(raw, Intent.URI_INTENT_SCHEME)
                    // only ever open something in the app that owns the item
                    if (i.component != null && i.component!!.packageName != pkg) i.component = null
                    i.`package` = pkg
                    i.selector = null
                    // A channel card opens in a fresh task, and is remembered for one retry: Stremio
                    // already running with a show open swaps its old screen out for a link, and on
                    // an onn 4K Pro (Android 14, with the Home button watch on) that swap can crash
                    // it in Android's accessibility code, which lands back here at once. Its next
                    // start is a cold one, which opens the link cleanly (resumed).
                    if (fromChannel) i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
                    if (i.resolveActivity(a.packageManager) != null && AppActions.start(a, i)) {
                        if (fromChannel) channelOpened = android.os.SystemClock.elapsedRealtime() to Intent(i)
                        return true
                    }
                } catch (e: Exception) {}
            }
            return AppActions.launchPackage(a, pkg)
        } catch (e: Exception) {}
        return false
    }

    /** A Watch Next row's app and link, by its row id. */
    private fun watchNextRow(id: String): Pair<String, String?>? {
        if (!Regex("[0-9]{1,18}").matches(id)) return null
        val uri = android.content.ContentUris.withAppendedId(WATCH_NEXT, id.toLong())
        a.contentResolver.query(uri, arrayOf("package_name", "intent_uri"), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0)?.let { return it to c.getString(1) }
        }
        return null
    }

    /**
     * A channel card's app and link, by the app's own id for the item. The app rewrites its channel
     * whenever it changes, so the item is looked up again as it opens, and the link is the app's
     * current one for it (Stremio's resumes the episode where it stopped).
     */
    private fun channelItem(item: String): Pair<String, String?>? {
        if (!HomeData.CHANNEL_ITEM.matches(item)) return null
        for ((channel, pkg) in HomeData.continueChannels(a)) {
            a.contentResolver.query(HomeData.programsOf(channel), arrayOf("internal_provider_id", "intent_uri"), null, null, null)?.use { c ->
                while (c.moveToNext()) if (c.getString(0) == item) return pkg to c.getString(1)
            }
        }
        return null
    }

    private var sleepTimer: Runnable? = null
    private var sleepEndMs: Long = 0L

    fun dismissItem(id: String, pkg: String, title: String): Boolean {
        if (id.isBlank() && pkg.isBlank()) return false
        return try {
            val hidden = prefs.getStringSet("hidden_watch_next_ids", emptySet())?.toMutableSet() ?: mutableSetOf()
            if (id.isNotBlank()) hidden.add(id)
            if (pkg.isNotBlank() && title.isNotBlank()) hidden.add("$pkg|$title")
            prefs.edit().putStringSet("hidden_watch_next_ids", hidden).apply()
            true
        } catch (e: Exception) {
            false
        }
    }

    /** The sleep menu: in [minutes] the TV goes off (or its screensaver comes up); 0 cancels. */
    fun setSleepTimer(minutes: Int): Boolean {
        sleepTimer?.let { main.removeCallbacks(it) }
        sleepTimer = null
        if (minutes <= 0) {
            sleepEndMs = 0L
            return true
        }
        sleepEndMs = System.currentTimeMillis() + (minutes * 60 * 1000L)
        val runnable = Runnable {
            sleepEndMs = 0L
            main.post { sleepNow() }
        }
        sleepTimer = runnable
        main.postDelayed(runnable, minutes * 60 * 1000L)
        return true
    }

    fun sleepMinutes(): Int {
        if (sleepEndMs <= 0L) return 0
        val diff = sleepEndMs - System.currentTimeMillis()
        if (diff <= 0L) return 0
        return ((diff + 59999L) / 60000L).toInt()
    }
}
