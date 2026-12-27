package app.haven.tv

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent

/**
 * The Home button watch. The TV's own home stays installed and switched on (switching it off can
 * leave a Google TV in a boot loop, see docs/TROUBLESHOOTING.md "If your TV loops after a
 * restart"), so on many TVs
 * the Home key, and the TV at power on, still open that home. This watcher sees the TV's own home
 * come on screen and puts Haven back on top. On a Xiaomi TV it also catches the Home and Mi
 * keys as they are pressed; the window watch stays the fallback when the TV still starts its home.
 *
 * - Google TV and Android TV: the Google home outranks the default-home setting.
 * - Bell's Streamer (Android TV 12): Bell's Fibe TV app is the box's only real home (issue #168).
 *
 * Off until a computer switches it on over ADB (tv-home/tools/apply.sh, or guest-tv's
 * `tools/tv_app.py home`). They also grant WRITE_SECURE_SETTINGS, because Android drops the
 * watcher whenever the app is stopped or updated: with that grant the app puts it back by itself
 * (at start, after an update, after a reboot). The undo takes both away. It only sees which window
 * came forward and reads no screen content. On a TCL with the Google TV home installed it also owns
 * WakeMask, a black overlay over the wake from standby (see docs/TROUBLESHOOTING.md).
 *
 * If Haven itself keeps crashing (CrashGuard), the watch stands aside and leaves the TV's own
 * home on screen, so a broken Haven can never hold the TV in a loop.
 */
class FireWatch : AccessibilityService() {
    private var last = 0L
    private val handler = Handler(Looper.getMainLooper())
    private var wakeMask: WakeMask? = null
    /** True while the latest window change this service saw was the TV's own home (events only, no screen reading). */
    private var stockInFront = false
    private var recheckPending = false
    /** When (elapsedRealtime) the TV's own home last came forward, Haven's own window last did, and any other app's last did. 0 = never. */
    private var stockAt = 0L
    private var ownAt = 0L
    private var otherAt = 0L
    private val recheck = Runnable {
        recheckPending = false
        if (shouldRecheckBringBack(stockInFront, stockAt, ownAt, otherAt) && !CrashGuard.standingAside(this)) bringBack()
    }

    override fun onInterrupt() {}

    /** Xiaomi TVs (issue #54) and KTC/JVC TVs (a double press of Home left the Google home up): every other TV's Home key is left exactly as before. */
    override fun onKeyEvent(event: KeyEvent): Boolean {
        if (!catchesHomeKey()) return false
        val homeKey = event.keyCode == KeyEvent.KEYCODE_HOME ||
            (event.keyCode == KeyEvent.KEYCODE_BUTTON_5 && event.scanCode == XIAOMI_MI_SCAN)
        if (!homeKey || CrashGuard.standingAside(this)) return false
        if (event.action == KeyEvent.ACTION_UP && event.repeatCount == 0) bringBack()
        return true
    }

    override fun onServiceConnected() {
        connected = true
        live = this
        runCatching { clearDeclined(applicationContext) }   // bound again: the person switched it on (we never switch it on against a no)
        // Key filtering is switched on at run time and only on Xiaomi and KTC/JVC, so no other TV sees key presses here.
        if (catchesHomeKey()) runCatching {
            serviceInfo = serviceInfo.also { it.flags = it.flags or AccessibilityServiceInfo.FLAG_REQUEST_FILTER_KEY_EVENTS }
        }
        homeClasses = homeActivitiesOf(this)
        Log.i("haven.firewatch", "the Home button watch is connected")
        // The TV's own home can come up before this service is bound, and then its window event is
        // never seen (issue #44: Amazon's home sat on screen about 30 s at boot). The service has no
        // permission to read windows (that would be reading the screen), so it goes by the clock
        // instead: bound in the first minutes after a restart, nothing but the TV's own home can be
        // in front, so Haven goes on top once. TCL Google TVs (issue #94): TCL's own
        // boot controller opens the Google home at power on before this service is bound, so its
        // window event is never seen, and a Home press then changes nothing (the Google home is
        // already in front). Other Google TVs are left alone: one can start on an HDMI input or
        // live TV, and that must never be covered.
        if (WakeMask.isTcl() &&
            SystemClock.elapsedRealtime() < BOOT_WINDOW_MS && !CrashGuard.standingAside(this) && WakeReturn.enabled(this)) {
            Log.i("haven.firewatch", "bound just after a restart: putting Haven in front")
            runCatching { startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra(WakeRules.EXTRA_OWN_OPEN, true)) }
        }
        UpdateReturn.reopen(this)   // bound again after an update from Home settings: the TV's own home came up before this and was never seen
        wakeMask?.close()
        wakeMask = WakeMask.start(this, handler)
        // Every Android TV: come back when the TV is switched on, if Haven or the TV's own home was in front when it went off (WakeReturn)
        runCatching {
            WakeReturn.ensureReceiver(this)   // one receiver for the process (also started by App), so a wake is known with the watch off
            if (SystemClock.elapsedRealtime() < BOOT_WINDOW_MS) WakeReturn.onWake(this, true)   // bound just after a restart
        }
    }

    override fun onUnbind(intent: Intent?): Boolean {
        connected = false
        live = null
        // Android unbinds the service when the person switches it off in Accessibility (screen on). A force stop or a crash kills the
        // process with no unbind, and a standby kill happens with the screen off, so those are not the person's no (row 24, 4 Dec review).
        val screenOn = runCatching { getSystemService(android.os.PowerManager::class.java)?.isInteractive == true }.getOrDefault(false)
        val nowMs = SystemClock.elapsedRealtime(); val app = applicationContext
        // Only the TV's own Accessibility settings screen, seen just before the unbind, makes it the person's no (a rewrite of the list by the
        // Helper, Setup, another app or a boot tool is not), and only if the entry is still missing a few seconds later.
        val onSettings = lastWindowPkg != null && lastWindowPkg == accessibilitySettingsPackage(app)
        if (unbindMayBeChoice(screenOn, nowMs - ownChangeAt, onSettings, nowMs - lastWindowAt))
            handler.postDelayed({ if (confirmChoice(listed(app))) runCatching { markDeclined(app) } }, CONFIRM_MS)
        handler.removeCallbacks(recheck)
        recheckPending = false
        wakeMask?.close()
        wakeMask = null
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        wakeMask?.close()
        super.onDestroy()
    }

    override fun onAccessibilityEvent(e: AccessibilityEvent) {
        if (e.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        val pkg = e.packageName?.toString()
        lastWindowPkg = pkg; lastWindowAt = SystemClock.elapsedRealtime()   // for onUnbind: was the Accessibility settings screen the last window?
        // Fibe opened from Haven's own tile stays open (see [fibeOpenedNow]). Once any other window
        // comes forward, after the launch has settled, Fibe is only ever replaced again by a new open.
        if (pkg != BELL_FIBE_HOME && pkg != null && fibeOpenedOnPurpose && !fibeInGrace()) fibeOpenedOnPurpose = false
        val cls = e.className?.toString()
        WakeReturn.seen(this, pkg)
        UpdateReturn.seen(this, pkg)
        wakeMask?.windowChanged(pkg, cls)
        stockInFront = isStockHome(pkg, cls) &&
            !(pkg == BELL_FIBE_HOME && fibeOpenedOnPurpose)
        // Kept for the re-check (#175): a window event from an app that is closing arrives after the
        // TV's home has come forward, and must not hide that the home is what is in front.
        val now = SystemClock.elapsedRealtime()
        if (stockInFront) stockAt = now
        else if (pkg == packageName) ownAt = now
        else if (pkg != null) otherAt = now
        if (!stockInFront) return
        if (CrashGuard.standingAside(this)) return
        // "Open Haven when the TV comes on" is Off: the TV's own home coming up right after a wake is the TV waking, not a Home press
        if (WakeReturn.ignoreHomeNow(this)) { Log.i("haven.firewatch", "the TV's own home right after a wake, and the switch is Off: left alone"); return }
        val wait = DEBOUNCE_MS - (System.currentTimeMillis() - last)
        if (wait > 0) {
            // Skipped as a repeat press. Some Google TVs (seen on a Xiaomi) keep the Google home as the
            // resolved home, so quick Home presses can leave it in front with no further window event
            // (issue #54): look once more when the debounce ends. One re-check at most, never a loop.
            if (!recheckPending) {
                recheckPending = true
                handler.postDelayed(recheck, wait + 50)
            }
            return
        }
        bringBack()
    }

    private fun bringBack() {
        last = System.currentTimeMillis()
        // Android 9 and older hold activity starts for 5 s after a Home press on every TV, not only
        // Fire TV (seen on a Xiaomi MiTV-AXSO2: a second press in that time left the Google home up).
        if (Build.VERSION.SDK_INT <= 29 && moveToFront()) {
            // Android 10 only (issue #202): the move can be refused quietly by background start limits,
            // so look again shortly and fall back to the normal start if the home is still not in front.
            if (Build.VERSION.SDK_INT == 29) handler.postDelayed({
                if (!MainActivity.isInFront()) {
                    Log.i("haven.firewatch", "the move to front did not show the home: starting it")
                    startHome()
                }
            }, FRONT_CHECK_MS)
            return
        }
        startHome()
    }

    private fun startHome() {
        runCatching { startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra(WakeRules.EXTRA_OWN_OPEN, true)) }
    }

    /**
     * Any TV on Android 9 and older: Android holds an app's activity starts for 5 s after a Home press
     * (the app-switch delay). Seen with the on-TV app on a Fire TV Cube (3rd gen, Fire OS 7.7.1.7):
     * Amazon's home stayed up for 5 s, and another press in that time buried the held start under
     * Amazon's home for good. Moving Haven's own task to the front is not an activity start and was
     * not held there. False (a normal start, as before) before the home has ever opened and on
     * Android 11 and newer (background start limits).
     *
     * Android 10 (SDK 29) is included since issue #202: a Hisense Android TV 10 still held the start
     * for about 5 s after a Home press (option A) and the on-TV app never came back. There Android may
     * quietly refuse the move, so [bringBack] checks [FRONT_CHECK_MS] later that the home is in front
     * and starts it normally if not. Android 11 and newer are unchanged.
     */
    private fun moveToFront(): Boolean {
        if (Build.VERSION.SDK_INT >= 30) return false
        val task = runCatching {
            getSystemService(android.app.ActivityManager::class.java).appTasks.firstOrNull {
                it.taskInfo.topActivity?.className == MainActivity::class.java.name
            }
        }.getOrNull() ?: return false
        if (runCatching { task.moveToFront() }.isFailure) return false
        Log.i("haven.firewatch", "the TV's own home came forward: moved Haven's task to the front")
        MainActivity.backToFirstTile()
        return true
    }

    /** After an update or a reboot: put the watcher back if it was switched on. */
    class Restore : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            if (i.action == Intent.ACTION_MY_PACKAGE_REPLACED) CrashGuard.reset(c)   // a new version gets a fresh try
            if (i.action == Intent.ACTION_BOOT_COMPLETED) WakeReturn.onWake(c, true)   // restart: Haven comes back if it was in front (a window start needs the watch or Display over other apps)
            runCatching { ensure(c) }
            if (i.action == Intent.ACTION_MY_PACKAGE_REPLACED) UpdateReturn.reopen(live ?: c)
        }
    }

    companion object {
        /** Set while Android has this service bound. */
        @Volatile var connected = false
        /** The bound service, for [turnOff]; null while Android does not have it bound. */
        @Volatile private var live: FireWatch? = null

        /** The sleep timer can turn the TV off through this service (Android 9 and newer). */
        fun canTurnOff(): Boolean = Build.VERSION.SDK_INT >= 28 && connected

        /**
         * Turns the TV's screen off, as its power key does. Unlike a short screen timeout it needs no "modify system
         * settings" (Android TV has no screen to allow that) and it works over a playing video.
         */
        fun turnOff(): Boolean = Build.VERSION.SDK_INT >= 28 &&
            runCatching { live?.performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN) }.getOrNull() == true

        private const val PREFS = "haven_firewatch"
        private const val DECLINED = "watch_declined"
        /** Within this long of our own write to the accessibility list, an unbind is our own rebind, not the person. */
        const val OWN_CHANGE_MS = 15_000L
        @Volatile var ownChangeAt = -1_000_000L
        /** Call right before this app takes the watch out of Android's list and puts it back. */
        fun ownChange() { ownChangeAt = SystemClock.elapsedRealtime() }

        /** The person turned the watch off (unbound with the screen on, or Haven's own switch): it is never switched back on by itself. */
        fun declined(c: Context): Boolean = runCatching { c.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(DECLINED, false) }.getOrDefault(false)
        fun markDeclined(c: Context) { c.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(DECLINED, true).apply() }
        /** The person switched it on again (Haven's own switch, or Accessibility): the watch is wanted again. */
        fun clearDeclined(c: Context) { c.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(DECLINED, false).apply() }

        /** The last window this watch saw (its package) and when: the person switching it off in Accessibility is the last thing on screen before the unbind. */
        @Volatile var lastWindowPkg: String? = null
        @Volatile var lastWindowAt = 0L
        /** The unbind follows the TV's Accessibility settings screen within this long. */
        const val SETTINGS_WINDOW_MS = 30_000L
        /** And the entry must still be missing this long after the unbind (an outside put back is at once). */
        const val CONFIRM_MS = 5_000L

        /** The package the TV's Accessibility settings screen belongs to, found at run time (it differs between TVs). */
        fun accessibilitySettingsPackage(c: Context): String? = runCatching {
            c.packageManager.resolveActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS), 0)?.activityInfo?.packageName
        }.getOrNull()

        /**
         * The watch was unbound: could that be the person switching it off? Only with the screen on, not our own rebind, the TV's Accessibility
         * settings screen the last window seen, and within [SETTINGS_WINDOW_MS] of it. [confirmChoice] decides five seconds later.
         */
        fun unbindMayBeChoice(screenOn: Boolean, sinceOwnChangeMs: Long, lastWindowWasAccessibilitySettings: Boolean, sinceLastWindowMs: Long): Boolean =
            screenOn && sinceOwnChangeMs > OWN_CHANGE_MS && lastWindowWasAccessibilitySettings && sinceLastWindowMs in 0..SETTINGS_WINDOW_MS

        /** Still missing from Android's list a few seconds later: the person's no. Put back by somebody else: not. */
        fun confirmChoice(listedAgain: Boolean): Boolean = !listedAgain

        /** Is the watch in Android's list of switched on accessibility services? */
        fun listed(c: Context): Boolean = runCatching {
            (Settings.Secure.getString(c.contentResolver, "enabled_accessibility_services") ?: "").split(':')
                .any { it == "${c.packageName}/${FireWatch::class.java.name}" || it == "${c.packageName}/.FireWatch" }
        }.getOrDefault(false)

        private const val FRONT_CHECK_MS = 800L   // Android 10: how long to wait before checking the move worked
        private const val DEBOUNCE_MS = 1200L   // one jump per press, not one per event
        private const val BOOT_WINDOW_MS = 2 * 60_000L

        /**
         * The watch listed as on in Settings but not bound (what a force-stop leaves behind, the same
         * blind spot as issue #37): take it out of the list and put it back so Android binds it.
         * Call a few seconds after the app starts, once Android has had its chance to bind it itself.
         */
        fun rebindIfUnbound(c: Context) {
            if (connected) return
            Thread { rebindNow(c) }.start()
        }

        /** [rebindIfUnbound] on the calling thread (it sleeps 2 s between the two writes). */
        fun rebindNow(c: Context) {
            if (connected) return
            if (c.checkSelfPermission("android.permission.WRITE_SECURE_SETTINGS") != PackageManager.PERMISSION_GRANTED) return
            runCatching {
                val cr = c.contentResolver
                val me = "${c.packageName}/${FireWatch::class.java.name}"
                val list = (Settings.Secure.getString(cr, "enabled_accessibility_services") ?: "").split(':').filter { it.isNotEmpty() && it != "null" }
                if (list.none { it == me || it == "${c.packageName}/.FireWatch" } || connected) return@runCatching
                Log.i("haven.firewatch", "listed but not bound: rebinding the Home button watch")
                ownChange()
                val rest = list.filter { it != me && it != "${c.packageName}/.FireWatch" }
                Settings.Secure.putString(cr, "enabled_accessibility_services", rest.joinToString(":"))
                Thread.sleep(2000)
                Settings.Secure.putString(cr, "enabled_accessibility_services", (rest + me).joinToString(":"))
            }
        }

        /**
         * The one re-check after a quick second Home press (#175). Normally the latest window event
         * decides: [stockInFront]. On a Chromecast with Google TV (Android 14) the app that is closing
         * (Jellyfin) sends its window event after the Google home's, so the latest event is no longer the
         * home although the home is what is in front, and later Home presses send no new event at all.
         * So the re-check also brings Haven back when the TV's own home came after Haven's last
         * window, and the only events since were another app's within [CLOSING_SETTLE_MS] of the home's:
         * that is the app closing. An app the user really opened takes longer than that, and keeps the
         * screen. Times are elapsedRealtime; 0 means never.
         */
        fun shouldRecheckBringBack(stockInFront: Boolean, stockAt: Long, ownAt: Long, otherAt: Long): Boolean {
            if (stockInFront) return true
            if (stockAt == 0L || stockAt <= ownAt) return false
            return otherAt <= stockAt || otherAt - stockAt <= CLOSING_SETTLE_MS
        }

        /** How soon after the TV's home an event from another app still counts as that app closing (#175 logged about 1.2 s). */
        private const val CLOSING_SETTLE_MS = 2_000L

        // MiTV-MOOQ1's Mi-logo key reports BUTTON_5 with this scan code, not KEYCODE_HOME.
        private const val XIAOMI_MI_SCAN = 580
        private fun isXiaomi() = Build.MANUFACTURER.equals("Xiaomi", ignoreCase = true)
        /** KTC builds the JVC 4K ISDB TV (Android 11): on it a double Home press opens the Google home and no window event follows. */
        private fun isKtc() = Build.MANUFACTURER.equals("KTC", ignoreCase = true)
        /** Sony BRAVIA (CT1, Google TV, Android 14): a double Home press left the Google home up, the same as KTC (#258). */
        private fun isSony() = Build.MANUFACTURER.equals("Sony", ignoreCase = true)
        /** Nokia Android TV 11 reports its manufacturer as "My": the same double Home race left tvlauncher up (#256). */
        private fun isNokiaMy() = Build.MANUFACTURER.equals("My", ignoreCase = true)
        /** Skyworth 4K Google TV Stick (Android 14): the same quick Home press race left the Google home up (#256). */
        private fun isSkyworth() = Build.MANUFACTURER.equals("SkyworthDigital", ignoreCase = true)
        /** Hisense Google TV (#202): Home from inside an app took ~3-5 s (app exit, Google home, then the swap). */
        private fun isHisense() = Build.MANUFACTURER.equals("Hisense", ignoreCase = true)
        /** Panasonic Android TV 10 (Vestel board, #202): the move to front is refused and the backup start waits out the 5 s app-switch delay. */
        private fun isPanasonic() = Build.MANUFACTURER.equals("Panasonic", ignoreCase = true)
        private fun catchesHomeKey() = isXiaomi() || isKtc() || isSony() || isNokiaMy() || isSkyworth() || isHisense() || isPanasonic()
        const val GOOGLE_TV_HOME = "com.google.android.apps.tv.launcherx"
        const val ANDROID_TV_HOME = "com.google.android.tvlauncher"
        /** Bell's Fibe TV app (Bell Streamer, Canada): its MainTvActivity is the box's HOME, and also its live TV. */
        const val BELL_FIBE_HOME = "com.quickplay.android.bellmediaplayer"
        private const val BELL_FIBE_ACTIVITY = "ca.bell.fiberemote.tv.MainTvActivity"
        private const val FIBE_GRACE_MS = 5_000L
        @Volatile private var fibeOpenedOnPurpose = false
        @Volatile private var fibeSince = 0L

        /**
         * Haven just opened Fibe itself (issue #168): Fibe's home screen is also its live TV, so
         * while it stays in front the watch leaves it alone. It ends when another window comes forward.
         * The limit: Fibe opened from anywhere else (a Fibe button on the remote, say) looks the same as
         * a Home press and is replaced by Haven. That is the trade off, and it is documented.
         */
        fun fibeOpenedNow() { fibeSince = SystemClock.elapsedRealtime(); fibeOpenedOnPurpose = true }
        private fun fibeInGrace(): Boolean = SystemClock.elapsedRealtime() - fibeSince < FIBE_GRACE_MS
        private val STOCK_HOMES = listOf(GOOGLE_TV_HOME, ANDROID_TV_HOME, BELL_FIBE_HOME)

        /** Stock activities that the TV itself lists as a HOME screen (read when the service binds). */
        @Volatile var homeClasses: Set<String> = emptySet()

        /**
         * Google TV's home is not always `.home.HomeActivity`: a TCL on Android TV 11 starts
         * `.home.VanillaModeHomeActivity` (issue #51). Whatever the package declares as a HOME
         * activity is the home; its profile, account and setup screens are not HOME activities.
         */
        fun homeActivitiesOf(c: Context): Set<String> = runCatching {
            val q = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
            c.packageManager.queryIntentActivities(q, 0)
                .filter { it.activityInfo.packageName in STOCK_HOMES }
                .map { it.activityInfo.name }.toSet()
        }.getOrDefault(emptySet())

        /**
         * The TV's own home screen, not its other screens. The Google TV home package holds profile,
         * account and setup screens: only the home itself is replaced.
         */
        fun isStockHome(pkg: String?, cls: String?, homes: Set<String> = homeClasses): Boolean = when (pkg) {
            GOOGLE_TV_HOME -> cls == "$GOOGLE_TV_HOME.home.HomeActivity" || cls == "$GOOGLE_TV_HOME.home.VanillaModeHomeActivity" || (cls != null && cls in homes)
            ANDROID_TV_HOME -> cls == "$ANDROID_TV_HOME.MainActivity" || (cls != null && cls in homes)
            // Fibe's other screens (players, settings) are not its home: only the HOME activity is replaced.
            BELL_FIBE_HOME -> cls == BELL_FIBE_ACTIVITY || (cls != null && cls in homes)
            else -> false
        }

        /** Puts the watcher back on, only where a computer granted secure settings and the TV has a stock home. */
        fun ensure(c: Context) {
            if (declined(c)) return   // the person turned it off: never switched back on by itself
            if (c.checkSelfPermission("android.permission.WRITE_SECURE_SETTINGS") != PackageManager.PERMISSION_GRANTED) return
            if (STOCK_HOMES.none { p -> runCatching { c.packageManager.getPackageInfo(p, 0) }.isSuccess }) return
            runCatching {
                val cr = c.contentResolver
                val me = "${c.packageName}/${FireWatch::class.java.name}"
                val list = (Settings.Secure.getString(cr, "enabled_accessibility_services") ?: "").split(':').filter { it.isNotEmpty() && it != "null" }
                if (list.none { it == me || it == "${c.packageName}/.FireWatch" }) {
                    Settings.Secure.putString(cr, "enabled_accessibility_services", (list + me).joinToString(":"))
                    Log.i("haven.firewatch", "switched the Home button watch back on")
                }
                Settings.Secure.putInt(cr, "accessibility_enabled", 1)
            }.onFailure { Log.w("haven.firewatch", "could not switch the watch on: ${it.message}") }
        }
    }
}
