package app.couchtv.launcher

import android.app.Activity
import app.couchtv.launcher.home.HomeData
import app.couchtv.launcher.home.HomeView
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.graphics.Color
import android.media.tv.TvInputInfo
import android.media.tv.TvInputManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.widget.FrameLayout
import org.json.JSONObject
import java.util.concurrent.Executors

/**
 * The TV home screen: the native home (HomeView.kt) full screen, drawn by the app itself with no web page.
 * This activity holds it, hands it the remote's keys, and does what only an activity can: open apps, Watch Next
 * items, the TV's settings, inputs and screensaver.
 */
class MainActivity : Activity() {

    private val main = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()

    private lateinit var root: FrameLayout
    /** The native home; null only while a start stands aside for the TV's own home (CrashGuard) and finishes. */
    internal var homeView: HomeView? = null
        private set
    private var resumed = false

    private val prefs by lazy { getSharedPreferences("home", MODE_PRIVATE) }

    /**
     * `home.render_height` (config.json): draw the home this many pixels high in its own hardware layer and
     * scale that layer up to the screen. A weak GPU (a MediaTek projector's Mali-G52) cannot composite a
     * 1080p web home at 60 fps but did at 720p. (FLAG_SCALED does nothing useful on Android 11: it only makes
     * a smaller window.) The density is lowered by the same factor, so the page still lays out on the same
     * dp canvas and only the pixels behind it are fewer. 0 or missing: the screen's own size.
     */
    private fun renderHeight(base: Context): Int = runCatching {
        val cfg = base.getSharedPreferences("home", MODE_PRIVATE).getString("config", null) ?: return 0
        JSONObject(cfg).optJSONObject("home")?.optInt("render_height", 0) ?: 0
    }.getOrDefault(0)

    override fun attachBaseContext(base: Context) {
        val h = renderHeight(base)
        val screen = base.resources.displayMetrics.heightPixels
        if (h in 360 until screen) {
            val c = Configuration(base.resources.configuration)
            c.densityDpi = Math.round(c.densityDpi * h.toFloat() / screen)
            super.attachBaseContext(base.createConfigurationContext(c))
        } else super.attachBaseContext(base)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        shown = java.lang.ref.WeakReference(this)
        runCatching { WakeReturn.noteStart(this, intent) }   // a start the person made (Home, a launcher, am start) is told apart from our own reopen
        CrashGuard.install(this)
        restoreTimeout()   // a press left the screen timeout short: put it back
        // Crashed twice in the last few minutes: stand aside for the TV's own home rather than
        // crash again, so the TV is never stuck going round (CrashGuard.kt). It tries again later.
        if (CrashGuard.standingAside(this) && CrashGuard.openStockHome(this)) {
            finish()
            return
        }
        CrashGuard.started(this)
        main.postDelayed({ CrashGuard.settled(this) }, CrashGuard.SETTLE_MS)
        root = FrameLayout(this).apply { setBackgroundColor(GROUND) }
        val screenSize = android.graphics.Point().also { runCatching { @Suppress("DEPRECATION") windowManager.defaultDisplay.getRealSize(it) } }
        val renderH = renderHeight(this)
        if (renderH in 360 until screenSize.y) {
            // The whole home is laid out and drawn at renderH pixels high in its own hardware layer, and that
            // layer is scaled up to the screen: the home rasterises at the lower size, the GPU only blits it.
            val k = screenSize.y.toFloat() / renderH
            setContentView(root, android.view.ViewGroup.LayoutParams(Math.round(screenSize.x / k), renderH))
            root.pivotX = 0f; root.pivotY = 0f; root.scaleX = k; root.scaleY = k
            root.setLayerType(View.LAYER_TYPE_HARDWARE, null)
        } else setContentView(root)
        hideSystemBars()
        // drawn from HomeCache and the saved still only: no package, network or Watch Next query before the first frame
        val h = HomeView(this)
        homeView = h
        root.addView(h, MATCH)
        h.focusHome()
        root.post { if (!isFinishing && !isDestroyed) h.refresh() }
        // An app installed, removed or renamed (or the TV's language changed): the list is read again,
        // in the background, instead of on every return to the home.
        listenForChanges(android.content.IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED); addAction(Intent.ACTION_PACKAGE_REMOVED)
            addAction(Intent.ACTION_PACKAGE_REPLACED); addAction(Intent.ACTION_PACKAGE_CHANGED)
            addDataScheme("package")
        })
        listenForChanges(android.content.IntentFilter(Intent.ACTION_LOCALE_CHANGED))
        askWatchNextPermission()
        FireWatch.ensure(this)   // only once a computer has granted secure settings
        main.postDelayed({ FireWatch.rebindIfUnbound(applicationContext) }, 10_000L)   // listed but not bound after a force-stop
        // At power-on the network is often not up yet: the weather and Shabbat times are asked for the moment it is.
        val netBack = object : android.net.ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: android.net.Network) {
                main.post { homeView?.networkBack() }
            }
        }
        val cm = getSystemService(android.net.ConnectivityManager::class.java)
        if (Build.VERSION.SDK_INT >= 24) cm?.registerDefaultNetworkCallback(netBack)
        else cm?.registerNetworkCallback(   // Android 6: no "default network" call, ask for any network with internet
            android.net.NetworkRequest.Builder().addCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET).build(), netBack)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        runCatching { WakeReturn.noteStart(this, intent) }
        // tv-home/tools/app-icons.sh after it copies your own app icons: the home reads everything again
        if (intent.getBooleanExtra("restart", false)) {
            homeView?.refresh()
            return
        }
        // HOME pressed while we are already in front: back to the first tile.
        homePressed()
    }

    /** Home (a HOME intent while in front, or FireWatch bringing the home back): More apps, the settings and the menus close, and the first Dock tile has the focus. */
    internal fun homePressed() {
        homeView?.home()
    }

    override fun onResume() {
        super.onResume()
        resumed = true
        WakeReturn.oursResumed(this)
        WakeMask.homeChanged()
        homeView?.resume()
        restoreTimeout(resume = true)   // back in front: the normal screen timeout goes back (not for the first moments of a press, see ambientAt)
        hideSystemBars()
        // Back within a moment of opening a channel card: the app crashed on the way in (see
        // openWatchNextItem). Open it once more; this time it starts cold.
        channelOpened?.let { (at, i) ->
            channelOpened = null
            if (android.os.SystemClock.elapsedRealtime() - at < CHANNEL_RETRY_MS) start(i)
        }
        Updater.resumed(this)   // the daily look for a new release (Home settings, Updates)
    }

    override fun onDestroy() {
        homeView?.release()
        runCatching { unregisterReceiver(packageChanged) }
        super.onDestroy()
    }

    /** Android asks for memory back: the native home's picture caches shrink or go (HomeMemory, issue #11). */
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        app.couchtv.launcher.home.HomeMemory.trim(level)
    }

    override fun onPause() {
        super.onPause()
        resumed = false
        WakeReturn.oursPaused(this)
        try {
            val lp = window.attributes
            if (lp.screenBrightness == 0.0f) {
                lp.screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
                window.attributes = lp
            }
        } catch (_: Exception) {}
        restoreTimeout(dream = true)   // the screensaver covered the home: timeout goes back
        homeView?.pause()   // the aerial stops and frees its decoder, the minute and 15 s ticks stop
    }

    /** The native home draws at once from what it has: ready as soon as it is on screen. */
    private fun wakeContentReady(token: Any, ownDialog: Boolean): Boolean {
        if (!resumed || isFinishing || isDestroyed) return false
        if (ownDialog) return true
        return homeView?.isShown == true
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        // Every kind of remote: game controller A, Select and the number pad's Enter count as OK,
        // controller B and Escape as BACK. The home then only has to know OK and BACK.
        val same = when (event.keyCode) {
            KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_BUTTON_SELECT, KeyEvent.KEYCODE_NUMPAD_ENTER -> KeyEvent.KEYCODE_DPAD_CENTER
            KeyEvent.KEYCODE_BUTTON_B, KeyEvent.KEYCODE_ESCAPE -> KeyEvent.KEYCODE_BACK
            else -> null
        }
        if (same != null) {
            return dispatchKeyEvent(KeyEvent(event.downTime, event.eventTime, event.action, same, event.repeatCount,
                event.metaState, event.deviceId, event.scanCode, event.flags, event.source))
        }
        // The remote's Settings/gear key: the native settings over the home.
        if (event.keyCode == KeyEvent.KEYCODE_SETTINGS) {
            if (event.action == KeyEvent.ACTION_UP && event.repeatCount == 0) homeView?.openSettings()
            return true
        }
        // The TV's own keys (TV/channels, guide, channel up and down, last channel, input): the home
        // uses none of them. Hand them back unhandled so the TV's own system gets them (Philips handles
        // TV as an unhandled key fallback), for #90.
        when (event.keyCode) {
            KeyEvent.KEYCODE_TV, KeyEvent.KEYCODE_GUIDE, KeyEvent.KEYCODE_CHANNEL_UP,
            KeyEvent.KEYCODE_CHANNEL_DOWN, KeyEvent.KEYCODE_LAST_CHANNEL, KeyEvent.KEYCODE_TV_INPUT -> return false
        }
        // The native home: its own views take every key (HomeView), Back included, and it never exits on Back.
        homeView?.let { h ->
            h.noteKey()
            if (event.keyCode == KeyEvent.KEYCODE_BACK) {
                // never Activity's own Back (it would finish the home): the views have it, or nobody does
                runCatching { window.superDispatchKeyEvent(event) }
                return true
            }
            if (super.dispatchKeyEvent(event)) return true
            if (!h.hasFocus() && event.action == KeyEvent.ACTION_DOWN) { h.focusHome(); return true }   // the keys always find the home
            return false
        }
        // The home screen never exits on BACK.
        if (event.keyCode == KeyEvent.KEYCODE_BACK) return true
        return super.dispatchKeyEvent(event)
    }

    // ---------------------------------------------------------------- the quick buttons (HomeView)

    /** The Input quick button: only where the TV has an input list screen or lists HDMI and other inputs. */
    internal fun canOpenInputs(): Boolean = inputsIntent() != null || passthroughInputs().isNotEmpty()

    /** The TV's own input list (HDMI and the rest). */
    internal fun openInputs(): Boolean = inputsIntent()?.let { start(it) } ?: false

    /**
     * The TV's screensaver: Google TV's Ambient mode, where the source and the Google Photos albums are chosen.
     * The dream service only lets the system start a dream, so the TV is asked to nap in a few seconds instead and
     * brings its own screensaver up.
     */
    internal fun canStartScreensaver(): Boolean = screensaverReady()

    internal fun startScreensaver(): Boolean = startAmbientNow() || openAmbientSettings()

    /** Google TV's Ambient mode settings: the source, and the Google Photos albums. */
    private fun openAmbientSettings(): Boolean {
        val i = Intent(AMBIENT_SETTINGS)
        if (packageManager.resolveActivity(i, 0) == null) return false
        return start(i)
    }

    /** Screen off: the window's backlight override drops to 0 while sound (soundscapes, background media) goes on. */
    internal fun setScreenOff(off: Boolean): Boolean {
        main.post {
            try {
                val lp = window.attributes
                lp.screenBrightness = if (off) 0.0f else WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
                window.attributes = lp
            } catch (e: Exception) {
                android.util.Log.w("couch-tv", "setScreenOff failed: $e")
            }
        }
        return true
    }

    /**
     * An input list screen, if this TV has one. Makers name it differently, so each guess is checked
     * with resolveActivity: a wrong guess is skipped and, with none left, the Input button is hidden.
     */
    private fun inputsIntent(): Intent? = INPUT_ACTIONS.asSequence()
        .map { Intent(it) }
        .firstOrNull { packageManager.resolveActivity(it, 0) != null }

    /** HDMI and the other passthrough inputs Android lists, minus any the TV's owner hid. */
    private fun passthroughInputs(): List<TvInputInfo> = try {
        val tim = getSystemService(TV_INPUT_SERVICE) as? TvInputManager
        tim?.tvInputList.orEmpty().filter { it.isPassthroughInput && (Build.VERSION.SDK_INT < 24 || !it.isHidden(this)) }
    } catch (e: Exception) {
        emptyList()
    }


    /**
     * Resets the TV's idle timer, so the short screen timeout just set is the one that counts: the
     * power manager only re-reads it when user activity comes in. userActivity() is hidden from
     * the SDK, so it is called by reflection.
     */
    private fun resetIdleTimer() {
        val pm = getSystemService(android.os.PowerManager::class.java) ?: return
        try {
            pm.javaClass.getMethod("userActivity", java.lang.Long.TYPE, java.lang.Boolean.TYPE)
                .invoke(pm, android.os.SystemClock.uptimeMillis(), false)
        } catch (e: Exception) {
            android.util.Log.w("couch-tv", "userActivity refused: " + e)
        }
    }

    /**
     * Whether the button can work here: apply.sh granted "modify system settings", and the TV has a
     * screensaver switched on whose app is installed and enabled. Without one, a short timeout
     * only puts the TV to sleep (apply.sh switches Google TV's ambient mode off unless KEEP_AMBIENT=1).
     */
    private fun screensaverReady(): Boolean {
        if (!Settings.System.canWrite(this)) return false
        val cr = contentResolver
        if (Settings.Secure.getInt(cr, "screensaver_enabled", 1) == 0) return false
        val dream = Settings.Secure.getString(cr, "screensaver_components")
            ?.split(",")?.firstOrNull()?.let { android.content.ComponentName.unflattenFromString(it) }
            ?: return false
        return try {
            packageManager.getApplicationInfo(dream.packageName, 0).enabled
        } catch (e: Exception) {
            false
        }
    }

    /**
     * Asks the TV to start its own screensaver. Only the system may start a dream on this build
     * (WRITE_DREAM_STATE is signature only, and even `cmd dreams` wants root), so the screen
     * timeout is cut to a few seconds for a moment and the idle timer reset again and again: the
     * TV then naps by itself and Ambient mode (the Google Photos albums) comes up. The timeout goes
     * back the moment this activity pauses, which is what the screensaver covering it does.
     *
     * The timeout kept to put back is the one the TV had before the first press: a second press
     * while the TV is already napping must never save the five seconds it is set to, or the TV
     * would keep five seconds for good (seen on a Thomson).
     */
    private fun startAmbientNow(): Boolean {
        val now = try {
            Settings.System.getInt(contentResolver, Settings.System.SCREEN_OFF_TIMEOUT)
        } catch (e: Exception) {
            return false
        }
        if (prefs.getInt("timeout_saved", -1) <= 0) {
            prefs.edit().putInt("timeout_saved", if (now > SHORT_MS) now else AMBIENT_RESTORE_MS).apply()
        }
        return try {
            Settings.System.putInt(contentResolver, Settings.System.SCREEN_OFF_TIMEOUT, AMBIENT_DELAY_MS)
            android.util.Log.i("couch-tv", "screensaver: timeout " + now + " -> " + AMBIENT_DELAY_MS)
            main.removeCallbacks(idleTick)
            idleShots = 0
            main.postDelayed(idleTick, 700)
            ambientAt = android.os.SystemClock.elapsedRealtime()
            main.removeCallbacks(ambientDeadline)   // a deadline left by an earlier press must not cut this one short
            main.postDelayed(ambientDeadline, AMBIENT_WINDOW_MS)
            true
        } catch (e: Exception) {
            android.util.Log.w("couch-tv", "screensaver refused: " + e)
            restoreTimeout()
            false
        }
    }

    /** Puts back the screen timeout the TV had before the screensaver button shortened it. */
    private fun restoreTimeout(dream: Boolean = false, resume: Boolean = false) {
        val saved = prefs.getInt("timeout_saved", -1)
        if (saved <= 0) return
        // Some TVs (a Philips 43PUS8546, #146) bring this activity back to the front a moment after the
        // timeout is cut, which used to put it straight back (about 0.5 s in) and report the TV as
        // refusing. A resume that early is not the screensaver ending, so it is left alone: the
        // screensaver ending (onPause), the deadline and a restart still restore it, so a TV is never
        // left on five seconds.
        if (resume && ambientAt > 0 && android.os.SystemClock.elapsedRealtime() - ambientAt < AMBIENT_EARLY_MS) {
            android.util.Log.i("couch-tv", "screensaver: resume too soon after the press, timeout kept")
            return
        }
        prefs.edit().remove("timeout_saved").apply()
        main.removeCallbacks(idleTick)
        val back = if (saved > SHORT_MS) saved else AMBIENT_RESTORE_MS
        android.util.Log.i("couch-tv", "screensaver: timeout back to " + back + (if (dream) " (dream up)" else " (deadline)"))
        try { Settings.System.putInt(contentResolver, Settings.System.SCREEN_OFF_TIMEOUT, back) } catch (e: Exception) {}
    }

    // Holds the short timeout in place and nudges the idle timer until the TV naps by itself: the
    // power manager may keep the old value for a moment, and it only re-reads it on user activity.
    private var ambientAt = 0L   // when the last press cut the timeout (elapsedRealtime), 0 for none
    private val ambientDeadline = Runnable { restoreTimeout() }
    private var idleShots = 0
    private val idleTick = object : Runnable {
        override fun run() {
            if (prefs.getInt("timeout_saved", -1) <= 0) return
            try {
                if (Settings.System.getInt(contentResolver, Settings.System.SCREEN_OFF_TIMEOUT) != AMBIENT_DELAY_MS) {
                    Settings.System.putInt(contentResolver, Settings.System.SCREEN_OFF_TIMEOUT, AMBIENT_DELAY_MS)
                }
            } catch (e: Exception) {}
            resetIdleTimer()
            if (++idleShots < 40) main.postDelayed(this, 600)
        }
    }

    /** System broadcasts only; Android 13 and newer insist on saying whether other apps may send them (they may not). */
    private fun listenForChanges(filter: android.content.IntentFilter) {
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(packageChanged, filter, android.content.Context.RECEIVER_NOT_EXPORTED)
        else registerReceiver(packageChanged, filter)
    }
    private val packageChanged = object : android.content.BroadcastReceiver() {
        override fun onReceive(c: android.content.Context, i: Intent) {
            io.execute { runCatching { HomeData.refreshApps(this@MainActivity) }; main.post { homeView?.refreshApps() } }
        }
    }

    /** The TV's apps with their labels. Cached: reading labels for 30 apps is slow on this TV. */
    private fun tvApps(): List<ResolveInfo> = appList().map { it.first }

    /** What the native settings (home.SettingsPanel) do outside the stored settings. */
    internal val settingsEnv: app.couchtv.launcher.home.SettingsEnv = object : app.couchtv.launcher.home.SettingsEnv {
        override fun apps(): List<Pair<String, String>> = runCatching {
            tvApps().map { it.activityInfo.packageName to (it.loadLabel(packageManager)?.toString() ?: it.activityInfo.packageName) }
        }.getOrDefault(emptyList())
        override fun wakeOn(): Boolean = WakeReturn.enabled(this@MainActivity)
        override fun setWakeOn(on: Boolean) = WakeReturn.setEnabled(this@MainActivity, on)
        override fun updateState(): String = Updater.state(this@MainActivity)
        override fun checkUpdates() = Updater.check(this@MainActivity, true)
        override fun installUpdate() = Updater.install(this@MainActivity)
        override fun setUpdatesAuto(on: Boolean) = Updater.setAuto(this@MainActivity, on)
        override fun openAndroidSettings(): Boolean = openAndroidSettingsNow()
        override fun version(): String = BuildConfig.VERSION_NAME
        override fun changed() { homeView?.refresh() }
    }

    /**
     * The TV's own Settings, from the native settings. The first of these the TV can open (B6: the gear's "TV settings"
     * did not open on the yes box, so it no longer relies on ACTION_SETTINGS alone).
     */
    private fun openAndroidSettingsNow(): Boolean {
        val tv = "com.android.tv.settings"
        // the TV's own Settings app before the generic action: on the yes box ACTION_SETTINGS resolves but does not open
        val tries = listOfNotNull(
            Intent().setClassName(tv, "$tv.MainSettings"),
            packageManager.getLeanbackLaunchIntentForPackage(tv),
            Intent(Settings.ACTION_SETTINGS),
            packageManager.getLaunchIntentForPackage(tv),
        )
        val i = tries.firstOrNull { packageManager.resolveActivity(it, 0) != null } ?: return false
        return startSettings(i)
    }

    private fun appList(): List<Pair<ResolveInfo, String>> = HomeData.appList(this)

    // ------------------------------------------------------------ Watch Next (keep watching with no computer)

    private val WATCH_NEXT = HomeData.WATCH_NEXT
    private val READ_TV = HomeData.READ_TV
    /** The channel card opened last and when, for one retry if the app crashes on the way in. */
    @Volatile private var channelOpened: Pair<Long, Intent>? = null
    private val CHANNEL_RETRY_MS = 3000L

    /** Asks once. Without it Android answers the Watch Next query with nothing. */
    private fun askWatchNextPermission() {
        if (checkSelfPermission(READ_TV) == PackageManager.PERMISSION_GRANTED) return
        if (prefs.getBoolean("askedWatchNext", false)) return
        prefs.edit().putBoolean("askedWatchNext", true).apply()
        try { requestPermissions(arrayOf(READ_TV), 77) } catch (e: Exception) {}
    }

    internal fun openWatchNextItem(id: String): Boolean {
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
                    // start is a cold one, which opens the link cleanly (onResume).
                    if (fromChannel) i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
                    if (i.resolveActivity(packageManager) != null && start(i)) {
                        if (fromChannel) channelOpened = android.os.SystemClock.elapsedRealtime() to Intent(i)
                        return true
                    }
                } catch (e: Exception) {}
            }
            return launchPackage(pkg)
        } catch (e: Exception) {}
        return false
    }

    /** A Watch Next row's app and link, by its row id. */
    private fun watchNextRow(id: String): Pair<String, String?>? {
        if (!Regex("[0-9]{1,18}").matches(id)) return null
        val uri = android.content.ContentUris.withAppendedId(WATCH_NEXT, id.toLong())
        contentResolver.query(uri, arrayOf("package_name", "intent_uri"), null, null, null)?.use { c ->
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
        for ((channel, pkg) in HomeData.continueChannels(this)) {
            contentResolver.query(HomeData.programsOf(channel), arrayOf("internal_provider_id", "intent_uri"), null, null, null)?.use { c ->
                while (c.moveToNext()) if (c.getString(0) == item) return pkg to c.getString(1)
            }
        }
        return null
    }

    private var nativeSleepTimer: Runnable? = null
    private var nativeSleepEndMs: Long = 0L

    internal fun dismissWatchNextItem(id: String, pkg: String, title: String): Boolean {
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

    internal fun setNativeSleepTimer(minutes: Int): Boolean {
        nativeSleepTimer?.let { main.removeCallbacks(it) }
        nativeSleepTimer = null
        if (minutes <= 0) {
            nativeSleepEndMs = 0L
            return true
        }
        nativeSleepEndMs = System.currentTimeMillis() + (minutes * 60 * 1000L)
        val runnable = Runnable {
            nativeSleepEndMs = 0L
            main.post {
                if (!startAmbientNow()) {
                    val i = Intent(AMBIENT_SETTINGS)
                    if (packageManager.resolveActivity(i, 0) != null) start(i)
                }
            }
        }
        nativeSleepTimer = runnable
        main.postDelayed(runnable, minutes * 60 * 1000L)
        return true
    }

    internal fun getNativeSleepMinutes(): Int {
        if (nativeSleepEndMs <= 0L) return 0
        val diff = nativeSleepEndMs - System.currentTimeMillis()
        if (diff <= 0L) return 0
        return ((diff + 59999L) / 60000L).toInt()
    }

    /** Hold OK on an app, "Uninstall" (the native home's menu): Android's own remove dialog, never ourselves. */
    internal fun uninstallApp(pkg: String): Boolean {
        if (pkg.isBlank() || pkg == packageName) return false
        main.post {
            val del = Intent(Intent.ACTION_DELETE, Uri.parse("package:$pkg")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            try {
                startActivity(del)
            } catch (e: Exception) {
                try {
                    startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$pkg"))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                } catch (e2: Exception) {}
            }
        }
        return true
    }

    /** Hold OK on an app, "App info": Android's app details screen for that package. */
    internal fun showAppInfo(pkg: String): Boolean {
        if (pkg.isBlank()) return false
        return start(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$pkg")))
    }

    internal fun launchPackage(pkg: String): Boolean {
        val i = packageManager.getLeanbackLaunchIntentForPackage(pkg)
            ?: packageManager.getLaunchIntentForPackage(pkg)
            ?: return false
        // Bell's Fibe app is the home on a Bell Streamer and also its live TV: opened on purpose, it stays (#168).
        if (pkg == FireWatch.BELL_FIBE_HOME) FireWatch.fibeOpenedNow()
        if (pkg == "com.android.tv.settings") return startSettings(i)
        return start(i)
    }

    /** Starts a Settings screen. The Settings app keeps one task, so it is cleared: TV settings opens on its main
     *  menu, not on whichever settings page was left open last time (Network, say). */
    private fun startSettings(i: Intent): Boolean = start(i.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK))

    private fun start(i: Intent): Boolean = try {
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        main.post {
            try {
                startActivity(i)
            } catch (_: Exception) {
            }
        }
        true
    } catch (e: Exception) {
        false
    }

    private fun hideSystemBars() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            window.decorView.windowInsetsController?.let {
                it.hide(WindowInsets.Type.systemBars())
                it.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        } else {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility = (
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or
                View.SYSTEM_UI_FLAG_FULLSCREEN or
                View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
                View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
            )
        }
    }

    companion object {
        @Volatile private var shown: java.lang.ref.WeakReference<MainActivity>? = null

        /** True while the home is resumed (in front). FireWatch checks this after a move to front on Android 10 (issue #202). */
        fun isInFront(): Boolean = shown?.get()?.resumed == true

        internal fun wakeContentReady(token: Any, ownDialog: Boolean): Boolean =
            shown?.get()?.wakeContentReady(token, ownDialog) == true

        /** What onNewIntent does for a Home press, for when FireWatch brought the home back without a new intent. */
        fun backToFirstTile() {
            val a = shown?.get() ?: return
            a.main.post { if (!a.isFinishing && !a.isDestroyed) a.homePressed() }
        }


        private val INPUT_ACTIONS = listOf(
            "android.settings.TV_INPUT_SETTINGS",           // some Android TV builds
            "com.android.tv.action.VIEW_INPUTS",            // the Live Channels input picker
            "com.google.android.tv.action.VIEW_INPUTS",
            "android.media.tv.action.SETUP_INPUTS"          // the system list of TV inputs
        )
        // The screensaver: Google TV's Ambient mode settings (source and the Google Photos albums),
        // the short screen timeout the home sets for a moment, and what to put back afterwards.
        private const val AMBIENT_SETTINGS = "dreamx.two.panel.SETTINGS"
        private const val AMBIENT_DELAY_MS = 5000
        private const val SHORT_MS = 15_000
        private const val AMBIENT_RESTORE_MS = 600_000
        private const val AMBIENT_WINDOW_MS = 25_000L
        private const val AMBIENT_EARLY_MS = 4_000L   // a resume inside this long after a press is not the screensaver ending
        private const val MATCH_W = ViewGroup.LayoutParams.MATCH_PARENT
        private val MATCH = FrameLayout.LayoutParams(MATCH_W, MATCH_W)
        private val GROUND = Color.parseColor("#0D1E19")
    }
}
