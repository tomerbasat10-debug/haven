package app.haven.tv

/**
 * Coming back on when the TV is switched on (AUTOSTART-1204 fix 1, 3 and the step 1 line), as plain decisions
 * with no Android in them, so WakeRulesTest checks them on a computer. WakeReturn does the Android part.
 *
 * The one safe rule (owner, 4 Dec 2026): never cover an HDMI input or live TV at power on. Haven opens
 * itself at a wake or a restart only when Haven, or the TV's own home, was in front when the TV went off,
 * and only when the TV's own home is positively what is in front now. When nothing says what is in front
 * (UNKNOWN: no usage access and no watch event), Haven stays out of the way; the Fix it card's steps (the Home
 * button watch, Usage access) are what let those TVs see. Google's own home is never switched off.
 *
 * The same rules are in the on-TV app (dev.couchtv.ontv.WakeRules); keep the two in step.
 */
object WakeRules {
    /** What was in front. UNKNOWN: nothing says (no usage access, no watch). */
    enum class Front { OURS, STOCK_HOME, INPUT, OTHER, UNKNOWN }

    const val AMAZON_HOME = "com.amazon.tv.launcher"
    const val GOOGLE_TV_HOME = "com.google.android.apps.tv.launcherx"
    const val ANDROID_TV_HOME = "com.google.android.tvlauncher"
    const val PATCHWALL = "com.mitv.tvhome.atv"
    val STOCK_HOMES = setOf(AMAZON_HOME, GOOGLE_TV_HOME, ANDROID_TV_HOME, PATCHWALL, "com.google.android.leanbacklauncher")

    /** Windows that are not a screen the person is looking at. */
    val NOT_SCREENS = setOf("android", "com.android.systemui", "com.google.android.inputmethod.latin")

    /** A screensaver or ambient mode window: see-through, never what was "in front" (Haven is still under it). */
    fun isDream(pkg: String): Boolean {
        val p = pkg.lowercase()
        return p.contains("dream") || p.contains("screensaver") || p.contains("backdrop") || p.contains("ambient")
    }

    /** How far back the usage query looks. At a restart the input or app that came forward is older than the wake (BOOT_COMPLETED can be a minute late). */
    const val BOOT_LOOKBACK_MS = 10 * 60_000L
    fun lookBackMs(boot: Boolean, sinceWakeMs: Long, sinceBootMs: Long): Long =
        if (boot) minOf(maxOf(sinceBootMs, sinceWakeMs) + 3_000, BOOT_LOOKBACK_MS) else sinceWakeMs + 3_000
    /** Haven's own pauses in the first moments after the screen comes on are the wake's resume and pause, not the person leaving. */
    const val QUIET_AFTER_WAKE_MS = 3_000L

    /** Where the wait after the screen comes on is spent: the TV brings its input back first (1.1 s on a Xiaomi). */
    const val WAIT_MS = 2_000L
    /** Opening by hand this soon after a wake is the TV's own return to Haven, not the person. */
    const val CAME_ON_MS = 12_000L
    /** The self check looks at this long after a wake. */
    const val MISS_WINDOW_MS = 5 * 60_000L
    /** The Fix it card shows at most once a day. */
    const val CARD_GAP_MS = 24 * 60 * 60_000L

    fun isInput(pkg: String): Boolean {
        val p = pkg.lowercase()
        return p == "com.android.tv" || p == "com.google.android.tv" || p.contains("tvinput") || p.contains("hdmi") ||
            p.contains(".tv.input") || p.contains("livetv") || p.contains("live.tv") || p.contains("inputsource")
    }

    /** What a package name that came forward is. Null or a system window: UNKNOWN. */
    fun classify(pkg: String?, ours: Set<String>): Front = when {
        pkg == null || pkg in NOT_SCREENS || isDream(pkg) -> Front.UNKNOWN
        pkg in ours -> Front.OURS
        pkg in STOCK_HOMES -> Front.STOCK_HOME
        isInput(pkg) -> Front.INPUT
        else -> Front.OTHER
    }

    /**
     * Reopen Haven at a wake or a restart?
     * [wentOff]: what was in front when the TV went off (or last known, after a power cut).
     * [now]: what is in front 2 s after the wake. [enabled]: "Open Haven when the TV comes on" (default on).
     * Only a positive STOCK_HOME opens it: UNKNOWN is never a reason to cover what may be an input (owner, 4 Dec 2026).
     */
    fun shouldReopen(wentOff: Front, now: Front, enabled: Boolean): Boolean {
        if (!enabled) return false
        if (wentOff != Front.OURS && wentOff != Front.STOCK_HOME) return false
        return now == Front.STOCK_HOME
    }

    /**
     * N3 (4 Dec review): on a TV with no usage access and no watch nothing can say what is in front, so the rule never
     * opens and no miss would ever be counted. This is the "would have opened if it could see" case: Haven was in
     * front when the TV went off, the front is still unknown, and neither usage access nor the watch is there. It
     * only lets a hand open 12 s to 5 min later count as a miss, so the card gives its steps. It opens nothing.
     */
    fun wouldOpenIfItCouldSee(wentOff: Front, now: Front, enabled: Boolean, usage: Boolean, watch: Boolean): Boolean =
        enabled && wentOff == Front.OURS && now == Front.UNKNOWN && !usage && !watch

    /**
     * N4 (4 Dec review): with this app and the on-TV app on one TV, only the one that holds the home role, or is the configured
     * home, opens at a wake. [otherInstalled]: the on-TV app is on this TV. [iHoldHome] / [otherHoldsHome]:
     * which one Android's home role (or the Home key) goes to. [iAmConfiguredHome]: neither holds it, and this app
     * is the one set up as the home.
     */
    fun ownsWake(iHoldHome: Boolean, otherInstalled: Boolean, otherHoldsHome: Boolean, iAmConfiguredHome: Boolean): Boolean = when {
        !otherInstalled -> true
        iHoldHome -> true
        otherHoldsHome -> false
        else -> iAmConfiguredHome
    }

    /**
     * "Open Haven when the TV comes on" as a Settings.Global key, "1" or "0", for a tool off the TV (an ADB script) to read;
     * nothing in Haven reads it. Written when the person changes the switch and once at app start. With the on-TV app on the TV too
     * only the one that holds the home writes it ([ownsWake]); null means write nothing. Same text in both apps: keep them in step.
     */
    const val OPEN_ON_SWITCH_ON_KEY = "haven_open_on_switch_on"
    fun openOnSwitchOnValue(enabled: Boolean, ownsWake: Boolean): String? = if (!ownsWake) null else if (enabled) "1" else "0"

    /** True when Haven is already where the person left it, so there is nothing to open and it counts as "came on". */
    fun alreadyThere(now: Front) = now == Front.OURS

    /**
     * The self check: the person opened Haven by hand [sinceWake] ms after a wake, and Haven had not come
     * on by itself since that wake ([cameOnSinceWake]). Times are elapsed milliseconds; the first CAME_ON_MS are
     * the TV's own return and the reopen, never a miss. [wantedOpen]: the rule wanted to open Haven at that
     * wake (the feature is on, the TV went off on Haven or its home, and its home was in front): if it
     * rightly left an input or an app alone, opening Haven by hand later is not a miss.
     */
    fun isMiss(sinceWake: Long, cameOnSinceWake: Boolean, wantedOpen: Boolean, handOpenedAfterRestart: Boolean = false): Boolean =
        wantedOpen && !cameOnSinceWake && sinceWake <= MISS_WINDOW_MS && (sinceWake > CAME_ON_MS || handOpenedAfterRestart)

    // ----------------------------------------------------------------------- real TV test 4 Dec 2026 (a real Google TV)

    /**
     * Who started Haven, in order. After a restart, Haven came on by itself when the first start was this app's own reopen ([StartKind.OWN],
     * the extra [EXTRA_OWN_OPEN]) or the TV starting its home role ([StartKind.HOME], the HOME category). It is a miss when the first start was
     * a real hand start ([StartKind.HAND]: a launcher, `am start`) before either: a real Google TV ran its restart path after the person opened
     * Haven by hand, and that reopen counted as coming on, so no card showed. No clock is used: Haven is often the home itself, and a
     * TV's BOOT_COMPLETED can come late.
     */
    enum class StartKind { OWN, HOME, HAND }
    class Start(val at: Long, val kind: StartKind)
    enum class BootVerdict { NONE, CAME_ON, HAND_FIRST }

    /** The extra every start made by this app (and the Helper and Setup on its behalf) carries. */
    const val EXTRA_OWN_OPEN = "haven_own_open"
    fun startKind(hasOwnExtra: Boolean, isHomeIntent: Boolean): StartKind =
        if (hasOwnExtra) StartKind.OWN else if (isHomeIntent) StartKind.HOME else StartKind.HAND

    fun bootVerdict(starts: List<Start>): BootVerdict {
        val first = starts.minByOrNull { it.at } ?: return BootVerdict.NONE
        return if (first.kind == StartKind.HAND) BootVerdict.HAND_FIRST else BootVerdict.CAME_ON
    }

    /** At a restart, starts noted before decide only count if Haven stayed on screen: when the TV's own home, an input or another app is in front at decide, they did not. */
    fun startsKept(starts: List<Start>, frontAtBoot: Front): List<Start> =
        if (frontAtBoot == Front.STOCK_HOME || frontAtBoot == Front.INPUT || frontAtBoot == Front.OTHER) emptyList() else starts

    /** A miss counted by the look back for this boot is not counted again when the boot call arrives late. */
    fun keepMissCounted(boot: Boolean, lookBackCountedIt: Boolean): Boolean = boot && lookBackCountedIt

    /** A boot is judged once per process: BOOT_COMPLETED and the watch binding both call it, and the second call must not reset what was seen. */
    fun shouldJudgeBoot(boot: Boolean, alreadyJudged: Boolean): Boolean = !(boot && alreadyJudged)

    /** Show the card now? [misses]: counted so far, including this one. */
    fun showCard(misses: Int, neverAgain: Boolean, sinceLastCardMs: Long?): Boolean =
        misses >= 1 && !neverAgain && (sinceLastCardMs == null || sinceLastCardMs >= CARD_GAP_MS)

    /** Latest MOVE_TO_FOREGROUND package from (timestamp, package) pairs, ignoring system windows. */
    fun lastForeground(events: List<Pair<Long, String>>, sinceMs: Long): String? =
        events.filter { it.first >= sinceMs && it.second !in NOT_SCREENS && !isDream(it.second) }.maxByOrNull { it.first }?.second

    // ----------------------------------------------------------------------- round 3 (emulator report, 4 Dec 2026)

    /**
     * Bug 4: with "Open Haven when the TV comes on" Off, the Home button watch still put Haven back when the TV's own
     * home appeared right after a wake. When it is Off, the watch ignores the TV's own home coming forward in the first
     * WAKE_HOME_QUIET_MS after a wake or a restart. A Home press later, or a Home key the watch catches itself, still works.
     * [sinceWakeMs]: elapsed ms since the last wake (a huge number when there has been none).
     */
    const val WAKE_HOME_QUIET_MS = 30_000L
    fun ignoreHomeAfterWake(enabled: Boolean, sinceWakeMs: Long): Boolean = !enabled && sinceWakeMs in 0..WAKE_HOME_QUIET_MS

    /** One thing the TV's usage log says: the screen coming on or going off, or a screen coming to the front. */
    enum class EvKind { SCREEN_ON, SCREEN_OFF, FOREGROUND }
    class Ev(val at: Long, val kind: EvKind, val pkg: String? = null)

    /** What a look back found: the wake (wall clock ms) it judged, and whether the rule wanted Haven open at it. */
    class LookBack(val wakeAt: Long, val wanted: Boolean)

    /**
     * Bug 3: the self check only knew a wake when the watch's screen receiver was running. When Haven is opened by hand and
     * no wake is known, look back in the usage log (usage access granted) for the last screen on. Judge it the same way the
     * live rule does: Haven (or the TV's own home) was in front at the screen off before it, and the TV's own home
     * came forward in the first CAME_ON_MS after it with Haven not among them. Null when there is nothing to judge:
     * the switch is Off, no wake in the last 12 s to 5 min (a hand open earlier than that is the TV's own return), or that
     * wake was judged already ([countedWakeAt]). Times are wall clock ms. The usage log's own newest events (the hand open)
     * come after the window, so they cannot count as the wake's.
     */
    fun lookBack(events: List<Ev>, nowMs: Long, countedWakeAt: Long, ours: Set<String>, enabled: Boolean): LookBack? {
        if (!enabled) return null
        val wake = events.filter { it.kind == EvKind.SCREEN_ON }.maxByOrNull { it.at } ?: return null
        val since = nowMs - wake.at
        if (since <= CAME_ON_MS || since > MISS_WINDOW_MS || wake.at <= countedWakeAt) return null
        val off = events.filter { it.kind == EvKind.SCREEN_OFF && it.at < wake.at }.maxByOrNull { it.at } ?: return LookBack(wake.at, false)
        val before = events.filter { it.kind == EvKind.FOREGROUND && it.pkg != null && it.at <= off.at }.map { it.at to it.pkg!! }
        val wentOff = classify(lastForeground(before, 0L), ours)
        val after = events.filter { it.kind == EvKind.FOREGROUND && it.pkg != null && it.at >= wake.at && it.at <= wake.at + CAME_ON_MS }.map { it.at to it.pkg!! }
        val now = if (after.any { classify(it.second, ours) == Front.OURS }) Front.OURS else classify(lastForeground(after, 0L), ours)
        return LookBack(wake.at, shouldReopen(wentOff, now, true))
    }

    // ------------------------------------------------------------------------------------ brands and words

    enum class Brand { SONY, TCL, HISENSE, XIAOMI, PHILIPS, GOOGLE, FIRE, OTHER }

    fun brand(maker: String?, model: String? = null, fireHome: Boolean = false): Brand {
        val m = (maker ?: "").lowercase()
        return when {
            fireHome || m == "amazon" -> Brand.FIRE
            m == "sony" -> Brand.SONY
            m == "tcl" || m.contains("tcl") -> Brand.TCL
            m == "hisense" -> Brand.HISENSE
            m == "xiaomi" -> Brand.XIAOMI
            m.contains("philips") || m == "tp vision" || m == "tpvision" -> Brand.PHILIPS
            m == "google" -> Brand.GOOGLE
            else -> Brand.OTHER
        }
    }

    /** Which of the ways Android allows an app to open a screen from the background this TV has. */
    class Means(val overlay: Boolean, val watch: Boolean, val watchBuild: Boolean, val usage: Boolean, val sdk: Int,
                /** The Play build: it opens at power on through Home presses only, and has no overlay or usage permission to ask for. */
                val play: Boolean = false,
                /** Whether this TV has the Settings screen for each (an intent that resolves), so the card lists a path only where it exists. */
                val overlayScreen: Boolean = true, val usageScreen: Boolean = true, val accessScreen: Boolean = true,
                /** The TV's Settings screen resolves, for the Power settings button. */
                val settingsScreen: Boolean = true,
                /** Android 13 and newer, installed by hand (not from the store): Accessibility and Display over other apps stay greyed out until "Allow restricted settings" is on (row 16, 4 Dec review). */
                val restricted: Boolean = false,
                /** This TV has the App info screen, for the Open App info button. */
                val appInfoScreen: Boolean = true,
                /** Google TV (the Google TV home is installed): its Power on menu reads "Power-on behaviour" and "Google TV home screen". */
                val googleTv: Boolean = false) {
        /** Android 9 and older let any app start a screen; newer ones need a running watch or "Display over other apps". */
        /**
         * Haven opens at switch on only when it can start a screen (Android 9 and older, "Display over other apps", or the
         * watch) AND can tell the TV's own home from an input or an app (Usage access, or the watch, which sees the windows).
         * With the screen permission alone the front is never known, so the rule never opens: it is not counted as able.
         */
        val canOpen: Boolean get() = (sdk <= 28 || overlay || watch) && (usage || watch)
    }

    const val PATH_RESTRICTED = "Settings, Apps, Haven, the three dots menu at the top, Allow restricted settings. If the three dots are not there, try to switch the next step on once, then come back."
    const val PATH_OVERLAY = "Settings, Apps, Special app access, Display over other apps, Haven, On."
    const val PATH_WATCH = "Settings, Accessibility, Home button watch, On."
    const val PATH_USAGE = "Settings, Apps, Special app access, Usage access, Haven, On."
    const val NOTHING_POSSIBLE = "This TV always switches on to its own home. Press Home, or open Haven from your apps."

    /** The power on setting's menu path, where the maker is known to have one. */
    const val GOOGLE_TV_POWER_PATH = "Settings, System, Power and energy, Power-on behaviour."
    fun powerOnPath(b: Brand, googleTv: Boolean = false): String? = if (googleTv) GOOGLE_TV_POWER_PATH else when (b) {
        Brand.SONY, Brand.TCL, Brand.PHILIPS, Brand.GOOGLE -> "Settings, System, Power and energy, Power on behaviour."
        Brand.HISENSE, Brand.XIAOMI, Brand.OTHER -> "Settings, Device preferences, Power, or Settings, System, Power."
        Brand.FIRE -> null
    }

    /** The Fix it card: a heading and one step per line. Plain words, Australian spelling, sentence case, no dashes. */
    class FixPlan(val title: String, val lines: List<String>)

    fun fixPlan(b: Brand, m: Means): FixPlan {
        val lines = ArrayList<String>()
        val title = "Let's make Haven open every time"
        var n = 0
        powerOnPath(b, m.googleTv)?.let { p ->
            n++; lines.add("Step $n. On the TV, open $p")
            n++; lines.add(if (m.googleTv) "Step $n. Set Power-on behaviour to Google TV home screen, not Last used input."
                           else "Step $n. Set Power on behaviour to Home screen, not Last input.")
        }
        // Android 13 and newer greys out the watch and overlay switches for an app installed by hand, until this is allowed
        val needsWatch = m.watchBuild && !m.watch && m.accessScreen
        val needsOverlay = !m.play && !m.overlay && m.sdk > 28 && m.overlayScreen
        if (m.restricted && m.sdk >= 33 && (needsWatch || needsOverlay)) { n++; lines.add("Step $n. Allow restricted settings: $PATH_RESTRICTED") }
        // the Home button watch is a normal step on every Android TV and Google TV (owner, 4 Dec 2026)
        if (m.watchBuild && !m.watch && m.accessScreen) { n++; lines.add("Step $n. Turn on Home button watch: $PATH_WATCH") }
        // the Play build has neither permission, and a TV without the screen has no path to it
        if (!m.play && !m.overlay && m.sdk > 28 && m.overlayScreen) { n++; lines.add("Step $n. Turn on Display over other apps: $PATH_OVERLAY") }
        if (!m.play && !m.usage && m.usageScreen) { n++; lines.add("Step $n. " + (if (m.watch) "Optional, so Haven can see what was open: " else "Turn on Usage access, so Haven can see what was open: ") + PATH_USAGE) }
        // no step this TV can take (every permission on and no Power on menu): say so, never only a title and a note
        if (n == 0) lines.add(NOTHING_POSSIBLE)
        if (b == Brand.GOOGLE || b == Brand.FIRE) lines.add("Google's or Amazon's own home may show for a moment first. Haven then comes back on top.")
        return FixPlan(title, lines)
    }

    /** Step 1's plain "When you switch the TV on" line, matching what this TV will really do. */
    const val PLAY_SWITCH_ON = "When you switch the TV on: your TV's own home shows first. Open Haven from your apps."
    fun switchOnLine(m: Means, googleTv: Boolean, enabled: Boolean = true): String = when {
        m.play -> PLAY_SWITCH_ON
        !enabled -> "When you switch the TV on: Haven stays out of the way. Open it from your apps."
        m.canOpen -> "When you switch the TV on: Haven opens again if it was open when the TV went off. If the TV starts on an input or live TV, Haven stays out of the way."
        m.watchBuild -> "When you switch the TV on: " + (if (googleTv) "Google TV" else "your TV's own home") + " shows first. Turn on Home button watch (" + PATH_WATCH.trimEnd('.') + ") and Haven comes on by itself."
        else -> "When you switch the TV on: " + (if (googleTv) "Google TV" else "your TV's own home") + " shows first. Open Haven from your apps."
    }

    /** Step 1's walk through for the Home button watch, a normal step on every TV that has it in this APK. Null when it is on already or this APK has none. */
    fun watchStepLine(m: Means): String? =
        if (m.watchBuild && !m.watch && m.accessScreen) "Turn on Home button watch: $PATH_WATCH" else null

    /** The Fix it card's button for the Power on step: the TV's own Settings. */
    const val OPEN_SETTINGS = "Open Settings"
}
