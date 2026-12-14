package app.couchtv.launcher

import android.content.Context
import android.content.Intent
import android.util.Log

/**
 * A home screen that crashes as it opens must never hold the TV in a loop. Two things are written
 * down, synchronously, so they survive the process dying:
 *
 * - every start of the home that never settled (ran for SETTLE_MS without dying). This catches any
 *   kind of crash at start, including native ones, which end the process before a Java handler
 *   runs;
 * - every uncaught Java exception, at any time.
 *
 * A start that never settled is struck off again when Android says its process was killed rather than crashed
 * (Android 11+, ApplicationExitInfo: the memory killer, a force-stop): on a 2 GB TV the memory killer ends the home
 * behind an app all the time, and that must never hand the screen to the TV's own home (issue #6).
 * Below Android 11 there are no exit reasons to tell the two apart, so there unsettled starts count only when they
 * follow each other within QUICK_MS: a crash loop restarts the home within seconds, a memory kill behind an app
 * waits for the next Home press.
 *
 * Two of either within a few minutes and couch-tv stands aside: the home opens the TV's own home
 * screen instead of itself, and the Home button watch stops bringing couch-tv back, until the
 * last one is ASIDE_MS old. Then it tries again by itself.
 *
 * The TV's own home stays installed and switched on (nothing here switches it off), so there is
 * always one to stand aside to.
 *
 * There is no other home inside the app to fall back to: standing aside always hands the screen to the TV's own
 * home ([openStockHome]). A new version of the app starts with a clean count ([reset]).
 */
object CrashGuard {
    private const val PREFS = "crash_guard"
    private const val WINDOW_MS = 3 * 60_000L      // two crashes or unsettled starts within this ...
    private const val ASIDE_MS = 5 * 60_000L       // ... and couch-tv stands aside this long after the last
    const val SETTLE_MS = 20_000L                  // a start that runs this long counts as healthy
    private const val LIMIT = 2
    private const val QUICK_MS = 60_000L           // below Android 11: unsettled starts this close are a crash loop

    @Volatile private var recorded = false   // one crash is one record, however many recorders are in the chain

    private class Recorder(val app: Context, val before: Thread.UncaughtExceptionHandler?) : Thread.UncaughtExceptionHandler {
        override fun uncaughtException(t: Thread, e: Throwable) {
            if (!recorded) {
                recorded = true
                runCatching { add(app, "crashes") }
            }
            before?.uncaughtException(t, e)
        }
    }

    /** Puts the crash recorder first in line (App.onCreate, and MainActivity.onCreate in case another handler went in front). */
    fun install(c: Context) {
        val current = Thread.getDefaultUncaughtExceptionHandler()
        if (current is Recorder) return
        Thread.setDefaultUncaughtExceptionHandler(Recorder(c.applicationContext, current))
    }

    /** A fresh try: a new version of the app was installed (FireWatch.Restore). */
    fun reset(c: Context) {
        runCatching { prefs(c).edit().remove("starts").remove("crashes").remove("exit_seen").commit() }
    }

    /** The home is starting fresh: written down until settled() says it lived. */
    fun started(c: Context) { runCatching { add(c, "starts") } }

    /** The home has run SETTLE_MS without dying: its start was a good one. */
    fun settled(c: Context) {
        runCatching { prefs(c).edit().remove("starts").apply() }
    }

    /** True while couch-tv has crashed too often lately, so the TV's own home should be on screen. */
    fun standingAside(c: Context): Boolean = runCatching {
        forgetKills(c)
        val now = System.currentTimeMillis()
        // Below Android 11 a memory kill cannot be told from a crash (no exit reasons): there only unsettled starts
        // that follow each other fast count, which a crash loop does and memory kills behind an app do not.
        val noReasons = android.os.Build.VERSION.SDK_INT < 30
        listOf("crashes", "starts").any { key ->
            val w = if (key == "starts" && noReasons) QUICK_MS else WINDOW_MS
            val recent = times(prefs(c).getString(key, "")).filter { it <= now && now - it < w + ASIDE_MS }
            val burst = recent.filter { t -> recent.count { kotlin.math.abs(it - t) < w } >= LIMIT }
            burst.size >= LIMIT && now - (burst.maxOrNull() ?: 0L) < ASIDE_MS
        }
    }.getOrDefault(false)

    /**
     * Opens the TV's own home screen (Google TV, Android TV or a maker's own), never this
     * app. False when the TV has no other home, then the caller carries on as the home.
     */
    fun openStockHome(c: Context): Boolean {
        val homes = runCatching {
            c.packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0)
        }.getOrDefault(emptyList())
            .map { it.activityInfo.packageName to it.activityInfo.name }
        val (pkg, cls) = pickStockHome(homes, c.packageName)
            ?: run { Log.w("couchtv.guard", "couch-tv keeps crashing, but the TV has no other home to hand over to"); return false }
        return runCatching {
            c.startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
                .setClassName(pkg, cls).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            Log.w("couchtv.guard", "couch-tv crashed twice lately: the TV's own home ($pkg) is on screen for a few minutes")
            true
        }.getOrDefault(false)
    }

    /** couch-tv, which can be installed beside this app with a guard of its own: never the home to stand aside for. */
    private const val COUCH_TV = "app.couchtv.launcher"

    /**
     * Which of the TV's homes ([candidates]: package and class) to hand the screen to: Google TV's, else Android TV's,
     * else any other. Never this app ([self]), never couch-tv, never Android's stand-ins (FallbackHome while the TV
     * starts, recovery, the chooser). Null when none is left.
     */
    internal fun pickStockHome(candidates: List<Pair<String, String>>, self: String): Pair<String, String>? {
        val homes = candidates.filter { (pkg, cls) ->
            pkg != self && pkg != COUCH_TV && !cls.endsWith("FallbackHome") &&
                !cls.endsWith("RecoveryActivity") && !cls.endsWith("ResolverActivity")
        }
        return homes.firstOrNull { it.first == FireWatch.GOOGLE_TV_HOME }
            ?: homes.firstOrNull { it.first == FireWatch.ANDROID_TV_HOME }
            ?: homes.firstOrNull()
    }

    /** How a process of this app ended, per Android: when (wall clock), why, its status (the signal), its name. */
    internal data class Exit(val at: Long, val reason: Int, val status: Int, val process: String)

    /** Android 11+: this app's recent process ends, newest first; empty below that. Tests swap it. */
    internal val realExits: (Context) -> List<Exit> = { c ->
        if (android.os.Build.VERSION.SDK_INT < 30) emptyList() else runCatching {
            c.getSystemService(android.app.ActivityManager::class.java)
                .getHistoricalProcessExitReasons(c.packageName, 0, 8)
                .map { Exit(it.timestamp, it.reason, it.status, it.processName) }
        }.getOrDefault(emptyList())
    }
    internal var exits: (Context) -> List<Exit> = realExits

    /** A crash, a native crash, an ANR, a failed start, or an end Android could not name: these count. */
    internal fun crashLike(e: Exit): Boolean = e.reason in CRASH_LIKE

    // ApplicationExitInfo: REASON_UNKNOWN 0, REASON_CRASH 4, REASON_CRASH_NATIVE 5, REASON_ANR 6, REASON_INITIALIZATION_FAILURE 7.
    // Unknown stays in: some builds report a native start crash that way, and missing a crash loop is worse.
    private val CRASH_LIKE = setOf(0, 4, 5, 6, 7)

    /**
     * Strikes off the unsettled start of each process that Android says was killed, not crashed: for every end of the
     * main process not read before, newest start at or before that end. Each end is read once ("exit_seen").
     */
    private fun forgetKills(c: Context) {
        val p = prefs(c)
        val seen = p.getLong("exit_seen", 0L)
        val fresh = exits(c).filter { it.at > seen && it.process == c.packageName }
        if (fresh.isEmpty()) return
        var starts = times(p.getString("starts", ""))
        for (e in fresh.sortedBy { it.at }) {
            if (crashLike(e)) continue
            val start = starts.filter { it <= e.at }.maxOrNull() ?: continue
            starts = starts.filter { it != start }
        }
        p.edit().putString("starts", starts.joinToString(",")).putLong("exit_seen", fresh.maxOf { it.at }).commit()
    }

    private fun prefs(c: Context) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun add(c: Context, key: String) {
        val now = System.currentTimeMillis()
        // Fire OS starts about 12 days behind until network time syncs: a stamp from the future was
        // written before the clock jumped forward (issue #44) and tells nothing, so it is dropped.
        val kept = times(prefs(c).getString(key, "")).filter { it <= now && now - it < WINDOW_MS + ASIDE_MS } + now
        prefs(c).edit().putString(key, kept.takeLast(6).joinToString(",")).commit()
    }

    private fun times(s: String?) = s.orEmpty().split(',').mapNotNull { it.toLongOrNull() }
}
