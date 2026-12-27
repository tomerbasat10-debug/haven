package app.haven.tv.home

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import app.haven.tv.R
import java.util.TimeZone

/**
 * The home's cards, drawn over the whole screen without taking its touches: the Shabbat greeting at the top centre
 * (while the Shabbat look is on), and a column at the top right with the Shabbat times card. Nothing to show draws
 * nothing.
 *
 * The Shabbat card itself is not focusable. Up/Down move between the focusable cards; unhandled keys go to the parent.
 * HomeView calls [sync] about every 15 s so candle lighting and havdalah switch the look on time (a sync inside the
 * same minute with the same data does nothing), and adds [glowView] above BackgroundView and applies the colour
 * [shabbatLook] returns to the date.
 */
class CardsView(
    c: Context,
    internal val u: Float = homeUnit(c),
) : FrameLayout(c) {
    var onKey: (() -> Unit)? = null
    /**
     * The candlelight overlay (the web's .shabbat-glow). HomeView adds it right above BackgroundView, MATCH_PARENT;
     * it is visible whenever [lookOn], by day or night, and takes no touches.
     */
    val glowView = ShabbatGlowView(c)

    private val column = LinearLayout(c).apply {
        orientation = LinearLayout.VERTICAL
        layoutDirection = View.LAYOUT_DIRECTION_LTR
        gravity = Gravity.END
        clipChildren = false
    }
    private val greeting = TextView(c).apply {
        setTextColor(Color.parseColor("#ffe2b0"))
        setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, 1.875f * u)
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        gravity = Gravity.CENTER
        setShadowLayer(1.25f * u, 0f, 0f, Color.argb(140, 255, 170, 60))
        visibility = View.GONE
    }

    private class Item(val key: String, val view: View, val focusable: Boolean, val look: (Boolean) -> Unit, val act: (() -> Unit)?)

    private var items: List<Item> = emptyList()
    private var data: Data? = null
    private data class Data(val shabbat: ShabbatTimes?, val look: Boolean, val lang: String?, val tz: TimeZone)
    private var renderedMinute = Long.MIN_VALUE
    /** How many times the cards were rebuilt (tests: a sync inside the same minute must not rebuild). */
    internal var renders = 0
        private set

    var focusIndex = -1
        private set
    /** What is showing, in order: "shabbat" when the Shabbat card shows. */
    val cardKeys: List<String> get() = items.map { it.key }
    /** The Shabbat look is on now (tint and greeting). */
    var lookOn = false
        private set
    val greetingText: String get() = greeting.text.toString()
    val greetingShown: Boolean get() = greeting.visibility == View.VISIBLE
    internal val shabbatCardView: View? get() = items.firstOrNull { it.key == "shabbat" }?.view

    init {
        clipChildren = false
        clipToPadding = false
        isFocusable = true
        isFocusableInTouchMode = true
        addView(greeting, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, Gravity.TOP).apply { topMargin = (2.25f * u).toInt() })
        addView(column, LayoutParams((32.5f * u).toInt(), LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.END).apply {
            topMargin = (11f * u).toInt(); marginEnd = (4f * u).toInt()
        })
    }

    /**
     * Shows the cards. [shabbat] is Shabbat.load's answer when HomeSettings.shabbat is on (null hides the card and the
     * look); [shabbatLook] is HomeSettings.shabbatLook.
     * [lang] is the language setting; [now] and [tz] are the time and the home's zone. The hours are always 24 hour ones.
     */
    fun bind(
        shabbat: ShabbatTimes?,
        shabbatLook: Boolean,
        lang: String? = null,
        now: Long = System.currentTimeMillis(),
        tz: TimeZone = TimeZone.getDefault(),
    ) {
        val d = Data(shabbat, shabbatLook, lang, tz)
        if (d == data && now / 60_000L == renderedMinute) return   // nothing changed
        data = d
        render(now)
    }

    /** Re-evaluates the Shabbat look and the "when" lines at [now] (HomeView, every ~15 s). */
    fun sync(now: Long = System.currentTimeMillis()) { if (data != null && now / 60_000L != renderedMinute) render(now) }

    /**
     * The Shabbat look (app.css html.shabbat-mode): the glow overlay and the greeting, shown whenever [on], day or
     * night. Returns the colour the date text should take (warm when on, white when off); HomeView applies it.
     * The greeting text is set by bind (it carries havdalah's time).
     */
    fun shabbatLook(on: Boolean): Int {
        lookOn = on
        glowView.visibility = if (on) View.VISIBLE else View.GONE
        greeting.visibility = if (on) View.VISIBLE else View.GONE
        return if (on) SHABBAT_DATE else Color.WHITE
    }

    /** "16:06", whatever the clock setting: Shabbat times are published so, and AM/PM breaks a Hebrew line apart. */
    private fun clock(ms: Long, tz: TimeZone): String = ClockText.format(ms, true, tz)

    private fun render(now: Long) {
        val d = data ?: return
        renderedMinute = now / 60_000L
        renders++
        runCatching {
            val txt = localized(context, d.lang)
            val keepKey = items.getOrNull(focusIndex)?.key
            column.removeAllViews()
            val list = ArrayList<Item>()

            val sh = d.shabbat
            if (sh != null && Shabbat.showCard(now, sh, d.tz.id)) {
                val hebrew = languageOf(txt) in setOf("iw", "he")
                val week = (if (hebrew) sh.hebrew ?: sh.parasha else sh.parasha)?.takeIf { it.isNotEmpty() }
                val sub = listOfNotNull(txt.getString(R.string.shabbat_havdalah, clock(sh.havdalah, d.tz)), week).joinToString(" · ")
                val nap = listOfNotNull(txt.getString(R.string.shabbat_candles), sh.town?.takeIf { hebrew }?.let { txt.getString(R.string.shabbat_by, it) }).joinToString(" · ")
                list += card("shabbat", nap, clock(sh.candles, d.tz), sub, false, tint = true, rtl = txt.resources.configuration.layoutDirection == View.LAYOUT_DIRECTION_RTL, act = null)
            }
            items = list
            for ((i, it) in list.withIndex()) {
                column.addView(it.view, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    if (i > 0) topMargin = (0.75f * u).toInt()
                })
            }
            focusIndex = list.indexOfFirst { it.key == keepKey && it.focusable }.takeIf { it >= 0 } ?: list.indexOfFirst { it.focusable }
            column.visibility = if (list.isEmpty()) View.GONE else View.VISIBLE

            // the look: the same test as app.js shabbatSync (setting on, look on, now between candle lighting and havdalah)
            val on = sh != null && d.look && Shabbat.lookOn(now, sh)
            if (on && sh != null) {
                greeting.text = txt.getString(R.string.shabbat_shalom) + " · " + txt.getString(R.string.shabbat_havdalah, clock(sh.havdalah, d.tz))
            }
            shabbatLook(on)
            paint()
        }
    }

    // ---------------- cards ----------------

    private fun label(s: String, px: Float, alpha: Int, bold: Boolean, lines: Int = 1) = TextView(context).apply {
        text = s
        setTextColor(Color.argb(alpha, 255, 255, 255))
        setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, px * u)
        typeface = Typeface.create("sans-serif-medium", if (bold) Typeface.BOLD else Typeface.NORMAL)
        maxLines = lines
        ellipsize = android.text.TextUtils.TruncateAt.END
    }

    /** The web's .ncard: a small caps line, a big line and a quiet line. */
    private fun card(key: String, nap: String, big: String, quiet: String, focusable: Boolean, tint: Boolean = false, rtl: Boolean = false, act: (() -> Unit)?): Item {
        val base = if (tint) Color.argb(92, 70, 36, 12) else Color.argb(82, 30, 20, 28)   // Shabbat: the web's candlelit glass
        val box = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            val p = (1f * u).toInt()
            setPadding(p, p, p, p)
            background = glass(u, 1.875f * u, base)
        }
        val col = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        col.addView(label(nap.uppercase(), 1.1875f, 148, false))
        col.addView(label(big, 1.8125f, 255, true).apply {
            setPadding(0, (0.375f * u).toInt(), 0, 0)
            if (rtl) gravity = Gravity.RIGHT   // digits alone would stay on the left, away from their Hebrew lines
        })
        if (quiet.isNotEmpty()) col.addView(label(quiet, 1.3125f, 199, false))
        box.addView(col, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        val ring = GradientDrawable().apply { setColor(Color.TRANSPARENT); cornerRadius = 1.875f * u; setStroke((0.1875f * u).toInt().coerceAtLeast(1), Color.WHITE) }
        return Item(key, box, focusable, { on -> box.foreground = if (on) ring else null; box.scaleX = if (on) 1.05f else 1f; box.scaleY = box.scaleX }, act)
    }

    // ---------------- focus and keys ----------------

    private fun paint() {
        val on = hasFocus()
        items.forEachIndexed { i, it -> it.look(on && i == focusIndex) }
    }

    override fun onFocusChanged(gainFocus: Boolean, direction: Int, previouslyFocusedRect: android.graphics.Rect?) {
        super.onFocusChanged(gainFocus, direction, previouslyFocusedRect)
        paint()
    }

    /** True when any card can take the focus. */
    val canFocus: Boolean get() = items.any { it.focusable }

    private fun step(dir: Int): Boolean {
        var i = focusIndex + dir
        while (i in items.indices && !items[i].focusable) i += dir
        if (i !in items.indices) return false
        focusIndex = i
        paint()
        return true
    }

    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        runCatching { onKey?.invoke() }
        return try { handle(e) || super.dispatchKeyEvent(e) } catch (t: Throwable) { false }
    }

    private fun handle(e: KeyEvent): Boolean {
        if (!canFocus) return false
        val down = e.action == KeyEvent.ACTION_DOWN
        val k = e.keyCode
        if (k == KeyEvent.KEYCODE_DPAD_CENTER || k == KeyEvent.KEYCODE_ENTER || k == KeyEvent.KEYCODE_NUMPAD_ENTER) {
            if (down && e.repeatCount == 0) items.getOrNull(focusIndex)?.act?.let { runCatching { it() } }
            return true
        }
        return when (k) {
            KeyEvent.KEYCODE_DPAD_UP -> if (down) step(-1) else true
            KeyEvent.KEYCODE_DPAD_DOWN -> if (down) step(1) else true
            else -> false
        }
    }

    companion object {
        /** The date's colour on Shabbat (app.css html.shabbat-mode .date: #fff1d6). */
        const val SHABBAT_DATE: Int = 0xFFFFF1D6.toInt()
    }
}
