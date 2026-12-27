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
import org.json.JSONArray
import org.json.JSONObject

/** The hold-OK menu's items, in the web's order (app.js openAppMenu; Restart and Quit need the bridge and are web-only). */
enum class Act { MOVE, HIDE, INFO, UNINSTALL }

/** The saved arrangement: every app's package (Dock first) and how many of them are the Dock. [line] is null when none was saved. */
data class SavedOrder(val packages: List<String>, val line: Int?)

/** Where an app was when it was hidden: its index, the app after it ([before]), and whether that was in the Dock. */
data class HiddenPlace(val at: Int, val before: String?, val inDock: Boolean)

/**
 * What the web keeps in SharedPreferences "page" (values are JSON strings, as app.js keep() writes them), read and
 * written here in exactly its format so the web home and the native home agree:
 *  - tvhome.order.tv = {"line":N,"packages":[...],"pending":true}   (persistOrder)
 *  - tvhome.settings = {"s":{..."hidden_apps":[...]},"updated":ms,"pending":true}   (setHidden + saveSettings)
 * One key is only this app's:
 *  - haven.hidden_places = {"pkg":{"at":N,"before":"pkg","dock":true}}   ([hide], [unhide])
 */
object DockPrefs {
    private const val PAGE = "page"
    const val ORDER_KEY = "tvhome.order.tv"
    const val SETTINGS_KEY = "tvhome.settings"
    private const val PLACES_KEY = "haven.hidden_places"
    const val MAX_DOCK = 10

    private fun obj(c: Context, key: String): JSONObject? =
        runCatching { JSONObject(c.getSharedPreferences(PAGE, Context.MODE_PRIVATE).getString(key, null) ?: return null) }.getOrNull()

    fun readOrder(c: Context): SavedOrder {
        val o = obj(c, ORDER_KEY) ?: return SavedOrder(emptyList(), null)
        val a = o.optJSONArray("packages")
        val pk = if (a == null) emptyList() else (0 until a.length()).mapNotNull { (a.opt(it) as? String)?.takeIf { s -> s.isNotEmpty() } }
        return SavedOrder(pk, (o.opt("line") as? Number)?.toInt())
    }

    /** app.js persistOrder(): the arrangement as it is on screen, marked pending so the bridge picks it up. */
    fun writeOrder(c: Context, packages: List<String>, line: Int) {
        runCatching {
            val o = JSONObject()
            o.put("line", line)
            o.put("packages", JSONArray(packages))
            o.put("pending", true)
            c.getSharedPreferences(PAGE, Context.MODE_PRIVATE).edit().putString(ORDER_KEY, o.toString()).apply()
        }
    }

    private fun savePlaces(c: Context, places: JSONObject) =
        c.getSharedPreferences(PAGE, Context.MODE_PRIVATE).edit().putString(PLACES_KEY, places.toString()).apply()

    /**
     * [pkg] is no longer hidden: back into the saved order where it was, before the app that followed it (else at its
     * old index). A full Dock sends its last app behind More apps. Hidden with no place kept: the end of More apps.
     */
    fun unhide(c: Context, pkg: String) {
        runCatching {
            val places = obj(c, PLACES_KEY) ?: return
            val p = places.optJSONObject(pkg) ?: return
            places.remove(pkg)
            savePlaces(c, places)
            val saved = readOrder(c)
            val line = saved.line ?: return
            val order = saved.packages.filter { it != pkg }.toMutableList()
            val room = if (p.optBoolean("dock")) 0..minOf(line, order.size) else minOf(line, order.size)..order.size
            val at = order.indexOf(p.optString("before")).takeIf { it in room } ?: p.optInt("at").coerceIn(room)
            order.add(at, pkg)
            writeOrder(c, order, if (p.optBoolean("dock")) minOf(line + 1, MAX_DOCK) else line)
        }
    }

    /**
     * app.js setHidden(): adds [pkg] to ST.hidden_apps, keeping every other setting, and marks the settings pending.
     * [place] is kept for [unhide].
     */
    fun hide(c: Context, pkg: String, place: HiddenPlace) {
        runCatching {
            val places = obj(c, PLACES_KEY) ?: JSONObject()
            places.put(pkg, JSONObject().put("at", place.at).put("before", place.before ?: "").put("dock", place.inDock))
            savePlaces(c, places)
        }
        runCatching {
            val rec = obj(c, SETTINGS_KEY) ?: JSONObject()
            val s = rec.optJSONObject("s") ?: JSONObject()
            val list = s.optJSONArray("hidden_apps") ?: JSONArray()
            if ((0 until list.length()).none { list.opt(it) == pkg }) list.put(pkg)
            s.put("hidden_apps", list)
            val out = JSONObject()
            out.put("s", s)
            out.put("updated", System.currentTimeMillis())
            out.put("pending", true)
            c.getSharedPreferences(PAGE, Context.MODE_PRIVATE).edit().putString(SETTINGS_KEY, out.toString()).apply()
        }
    }
}

/**
 * The small menu above an app (the web's #app-pop): rows of Move, Hide from home, App info, Uninstall; Up/Down choose,
 * OK picks, Back closes. Shown by the Dock and the More apps grid; the owner routes keys here while [isShowing].
 */
class AppMenu(c: Context, private val u: Float) : FrameLayout(c) {
    private val col = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
    private val rows = ArrayList<TextView>()
    private val acts = listOf(Act.MOVE, Act.HIDE, Act.INFO, Act.UNINSTALL)
    private val names = intArrayOf(R.string.menu_move, R.string.menu_hide, R.string.menu_info, R.string.menu_uninstall)
    var index = 0
        private set
    var onPick: ((Act) -> Unit)? = null
    var onClose: (() -> Unit)? = null
    val isShowing: Boolean get() = visibility == View.VISIBLE
    /** OK was pressed down while shown: ignore an UP that belongs to the hold that opened the menu. */
    private var armed = false

    init {
        visibility = View.GONE
        background = GradientDrawable().apply {
            setColor(Color.argb(166, 30, 20, 28))
            cornerRadius = 2f * u
            setStroke(maxOf(1, (0.0625f * u).toInt()), Color.argb(41, 255, 210, 220))
        }
        val pad = (0.75f * u).toInt()
        setPadding(pad, pad, pad, pad)
        addView(col, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        for (n in names) {
            val t = TextView(c).apply {
                setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, 1.5f * u)
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                gravity = Gravity.CENTER_VERTICAL
                setPadding((1.25f * u).toInt(), 0, (1.25f * u).toInt(), 0)
                maxLines = 1
            }
            rows.add(t)
            col.addView(t, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, (4.25f * u).toInt()))
        }
        paint()
    }

    private fun paint() {
        rows.forEachIndexed { i, t ->
            val on = i == index
            t.setTextColor(if (on) Color.parseColor("#111111") else Color.WHITE)
            t.background = if (on) GradientDrawable().apply { setColor(Color.WHITE); cornerRadius = 1.25f * u } else null
        }
    }

    fun show() {
        // read each time: Haven's own language can differ from the TV's, and can change while this view lives
        val words = localized(context, HomeSettings.read(context).language)
        rows.forEachIndexed { i, t -> t.text = words.getString(names[i]) }
        index = 0; armed = false; paint(); visibility = View.VISIBLE
    }
    fun hide() { visibility = View.GONE; armed = false }

    /** Width and height this menu needs, for placing it before it is laid out. */
    fun wantedWidth() = (20f * u).toInt()
    fun wantedHeight() = (rows.size * 4.25f * u + 1.5f * u).toInt()

    /** Keys while shown. Everything is consumed so nothing reaches the Dock underneath. Returns true. */
    fun handle(e: KeyEvent): Boolean {
        if (e.action == KeyEvent.ACTION_DOWN) {
            when (e.keyCode) {
                KeyEvent.KEYCODE_DPAD_UP -> { if (index > 0) { index--; paint() } }
                KeyEvent.KEYCODE_DPAD_DOWN -> { if (index < acts.size - 1) { index++; paint() } }
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> armed = true
                KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE -> close()
            }
        } else if (e.action == KeyEvent.ACTION_UP) {
            when (e.keyCode) {
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                    if (!armed) return true
                    armed = false
                    val a = acts[index]
                    close()
                    runCatching { onPick?.invoke(a) }
                }
            }
        }
        return true
    }

    fun close() {
        hide()
        runCatching { onClose?.invoke() }
    }
}
