package app.haven.tv.home

import java.net.HttpURLConnection
import java.net.URL
import java.util.Calendar
import java.util.TimeZone

/**
 * The Shabbat times mako.co.il publishes each week for some 110 towns in Israel, each by its own custom (Jerusalem 40
 * minutes before sunset, Haifa 30, most others 18). One article at a fixed address, renewed every week. A place that is
 * not in it (a moshav, a village) takes the nearest town that is, as the article itself advises.
 *
 * Only the hours come from here. Which Shabbat or holiday it is, and the times when Mako does not answer, are Hebcal's
 * ([Shabbat]).
 */
object Mako {
    const val URL_ = "https://www.mako.co.il/spirituality-popular_culture/Article-494842ff06e9431006.htm"
    /** The table opens the article's text; the rest of the page (a megabyte) is not read. */
    private const val TEXT = 30_000
    private const val MOST = 1_500_000
    private const val MARK = "\"articleBody\""
    private const val FAR_KM = 40.0
    private val ZONES = setOf("Asia/Jerusalem", "Asia/Tel_Aviv", "Israel", "Asia/Hebron", "auto", "")
    private val ZONE: TimeZone get() = TimeZone.getTimeZone("Asia/Jerusalem")
    private val DATE_RE = Regex("בערים בארץ.{0,160}?(\\d{2})\\.(\\d{2})\\.(\\d{4})")

    /** A town of the table: [before] is its minutes from candle lighting to sunset; [own]: a custom its neighbours do not share. */
    data class Row(val name: String, val lat: Double, val lon: Double, val before: Int, val english: String, val own: Boolean)
    /** The hours (minutes of the day) for the Friday or holiday eve [day] ("2027-01-01"). */
    data class Hours(val day: String, val candles: Int, val havdalah: Int)

    /** Tests give their own page. */
    internal var fetch: (String) -> String = ::httpGet
    internal fun resetForTest() { fetch = ::httpGet }

    private fun km(p: Place, r: Row): Double =
        Math.hypot((p.lat - r.lat) * 111.2, (p.lon - r.lon) * 111.2 * Math.cos(Math.toRadians(p.lat)))

    /** [p] is the town [r] itself, not a neighbour of it. */
    private fun isIn(p: Place, r: Row): Boolean = km(p, r) <= if (r.name == "ירושלים") 5.0 else 1.5

    /** The towns whose times fit [p], the best first; empty outside Israel. */
    internal fun near(p: Place): List<Row> {
        if (p.tz !in ZONES || !p.lat.isFinite() || !p.lon.isFinite()) return emptyList()
        val all = TOWNS.map { it to km(p, it) }.filter { it.second <= FAR_KM }.sortedBy { it.second }.map { it.first }
        val home = all.firstOrNull { it.name.sameTown(p.name) && km(p, it) <= 10 } ?: all.firstOrNull { isIn(p, it) }
        return listOfNotNull(home) + all.filter { !it.own && it != home }
    }

    /** The town whose times [p] is given when it has none of its own, or null (it is in the table, or abroad). */
    internal fun neighbour(p: Place, r: Row): String? = r.name.takeIf { !it.sameTown(p.name) && !isIn(p, r) }

    private fun String.sameTown(o: String): Boolean = plain(this) == plain(o)
    private fun plain(s: String) = s.replace("קריית", "קרית").replace(Regex("[\\s\"'׳״-]+"), "")

    /** The Friday or holiday eve the text is for, as "2027-01-01". */
    internal fun day(text: String): String? = DATE_RE.find(text)?.let { "${it.groupValues[3]}-${it.groupValues[2]}-${it.groupValues[1]}" }

    /** [r]'s hours in the article's [text], or null. The words around them have changed over the years; the order has not. */
    internal fun hours(text: String, r: Row): Hours? {
        val day = day(text) ?: return null
        val name = Regex.escape(r.name).replace("קריית", "קרית").replace("קרית", "\\E(?:קרית|קריית)\\Q")
        val m = Regex("(?:^|[^א-ת\\s\"'׳״-])\\s*$name:?\\s*כניסת (?:שבת|החג|חג):?\\s*(\\d{1,2}):(\\d{2}),?\\s*יציאת (?:שבת|החג|חג):?\\s*(\\d{1,2}):(\\d{2})").find(text) ?: return null
        val (a, b, c, d) = m.destructured
        val inAt = a.toInt() * 60 + b.toInt(); val outAt = c.toInt() * 60 + d.toInt()
        return if (inAt in 12 * 60 until 24 * 60 && outAt in 12 * 60 until 24 * 60) Hours(day, inAt, outAt) else null
    }

    /**
     * [base] (Hebcal's, by the same custom) with Mako's hours for [p], or null when Mako has none for that day. Hours far
     * from Hebcal's are not believed: a mistake in reading the page must not show a wrong candle lighting.
     */
    fun refine(p: Place, base: ShabbatTimes): ShabbatTimes? = runCatching {
        val rows = near(p)
        if (rows.isEmpty()) return null
        val text = fetch(URL_)
        if (day(text) != dayOf(base.candles)) return null
        for (r in rows.take(6)) {
            val h = hours(text, r) ?: continue
            val from = at(base.candles, h.candles); val to = at(base.havdalah, h.havdalah)
            val expected = base.candles + (rows.first().before - r.before) * 60_000L
            if (Math.abs(from - expected) > CLOSE_MS || Math.abs(to - base.havdalah) > CLOSE_MS) return null
            return base.copy(candles = from, havdalah = to, town = neighbour(p, r))
        }
        null
    }.getOrNull()

    private const val CLOSE_MS = 8 * 60_000L

    private fun dayOf(ms: Long): String = Calendar.getInstance(ZONE).run {
        timeInMillis = ms
        String.format(java.util.Locale.ROOT, "%04d-%02d-%02d", get(Calendar.YEAR), get(Calendar.MONTH) + 1, get(Calendar.DAY_OF_MONTH))
    }

    /** The day of [ms] in Israel, at [minutes]. */
    private fun at(ms: Long, minutes: Int): Long = Calendar.getInstance(ZONE).run {
        timeInMillis = ms
        set(Calendar.HOUR_OF_DAY, minutes / 60); set(Calendar.MINUTE, minutes % 60); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        timeInMillis
    }

    /** The start of the article's text in the page [r], reading no further than needed. */
    internal fun text(r: java.io.Reader): String {
        val s = StringBuilder()
        val buf = CharArray(8192)
        var from = -1
        while (s.length < MOST && (from < 0 || s.length < from + TEXT)) {
            val n = r.read(buf)
            if (n < 0) break
            val seen = maxOf(0, s.length - MARK.length)
            s.append(buf, 0, n)
            if (from < 0) from = s.indexOf(MARK, seen)
        }
        return if (from < 0) "" else s.substring(from + MARK.length, minOf(s.length, from + TEXT)).trimStart(':', ' ', '"')
    }

    private fun httpGet(u: String): String {
        val cn = URL(u).openConnection() as HttpURLConnection
        try {
            cn.connectTimeout = 5000
            cn.readTimeout = 5000
            if (cn.responseCode != 200) throw java.io.IOException("HTTP ${cn.responseCode}")
            return cn.inputStream.bufferedReader().use { text(it) }
        } finally { cn.disconnect() }
    }

    /** Mako's towns: name, place, minutes before sunset (its table of 1 Jan 2027 against that day's sunset), English name.
     *  The settings offer the same towns ([Places.israel]). */
    internal val TOWNS: List<Row> by lazy {
        TABLE.trim().lines().map { l -> l.trim().split('|').let { Row(it[0], it[1].toDouble(), it[2].toDouble(), it[3].toInt(), it[4], it.size > 5) } }
    }

    private const val TABLE = """
        ירושלים|31.7690|35.2163|40|Jerusalem|own
        נתניה|32.3329|34.8592|18|Netanya
        תל אביב|32.0809|34.7806|18|Tel Aviv
        חדרה|32.4419|34.9039|18|Hadera
        חיפה|32.8130|34.9993|30|Haifa
        טבריה|32.7940|35.5315|18|Tiberias
        באר שבע|31.2518|34.7913|18|Beersheba
        אשקלון|31.6693|34.5715|18|Ashkelon
        רחובות|31.8941|34.8095|18|Rehovot
        אילת|29.5581|34.9482|18|Eilat
        אשדוד|31.7921|34.6497|18|Ashdod
        מודיעין|31.8939|35.0150|18|Modiin
        עפולה|32.6091|35.2892|18|Afula
        פתח תקווה|32.0888|34.8867|18|Petah Tikva
        נהריה|33.0089|35.0981|18|Nahariya
        קרית גת|31.6100|34.7642|18|Kiryat Gat
        בית שמש|31.7307|34.9929|18|Beit Shemesh
        צפת|32.9646|35.4960|18|Safed
        כפר סבא|32.1750|34.9069|18|Kfar Saba
        אופקים|31.3141|34.6202|18|Ofakim
        חולון|32.0122|34.7783|18|Holon
        ראשון לציון|31.9710|34.7894|18|Rishon LeZion
        דימונה|31.0708|35.0327|18|Dimona
        עכו|32.9281|35.0765|18|Acre
        רמלה|31.9262|34.8635|18|Ramla
        בית שאן|32.4966|35.4965|18|Beit She'an
        רעננה|32.1836|34.8739|18|Raanana
        ערד|31.2588|35.2128|18|Arad
        כרמיאל|32.9095|35.2977|18|Karmiel
        בני ברק|32.0807|34.8338|21|Bnei Brak|own
        לוד|31.9526|34.8917|18|Lod
        מודיעין עילית|31.9320|35.0430|27|Modiin Illit|own
        ראש העין|32.0955|34.9544|18|Rosh HaAyin
        נתיבות|31.4230|34.5891|18|Netivot
        מעלה אדומים|31.7770|35.2980|17|Maale Adumim
        שדרות|31.5250|34.5969|18|Sderot
        רמת גן|32.0823|34.8107|18|Ramat Gan
        יבנה|31.8781|34.7398|17|Yavne
        גבעת שמואל|32.0782|34.8486|17|Givat Shmuel
        קריית שמונה|33.2120|35.5704|18|Kiryat Shmona
        בת ים|32.0180|34.7500|18|Bat Yam
        הרצליה|32.1663|34.8254|18|Herzliya
        אריאל|32.1065|35.1845|18|Ariel
        קצרין|32.9920|35.6910|18|Katzrin
        גן יבנה|31.7874|34.7066|18|Gan Yavne
        חריש|32.4618|35.0455|18|Harish
        כפר חבד|31.9895|34.8501|18|Kfar Chabad
        קרית יערים|31.8030|35.1020|27|Kiryat Yearim|own
        עמנואל|32.1610|35.1370|27|Immanuel|own
        רכסים|32.7496|35.1006|30|Rekhasim
        חצור הגלילית|32.9823|35.5449|17|Hatzor HaGlilit
        נוף הגליל|32.7082|35.3247|20|Nof HaGalil
        ביתר עילית|31.6980|35.1160|27|Beitar Illit|own
        גבעתיים|32.0722|34.8125|18|Givatayim
        קריית אונו|32.0612|34.8562|17|Kiryat Ono
        רמת השרון|32.1459|34.8386|18|Ramat HaSharon
        הוד השרון|32.1591|34.8928|18|Hod HaSharon
        אור יהודה|32.0294|34.8528|17|Or Yehuda
        יהוד|32.0325|34.8884|17|Yehud
        נס ציונה|31.9293|34.7987|18|Ness Ziona
        זכרון יעקב|32.5688|34.9543|18|Zikhron Yaakov
        פרדס חנה-כרכור|32.4741|34.9778|18|Pardes Hanna-Karkur
        נשר|32.7662|35.0442|30|Nesher
        טירת כרמל|32.7602|34.9687|30|Tirat Carmel
        מגדל העמק|32.6779|35.2416|17|Migdal HaEmek
        יקנעם|32.6550|35.1138|30|Yokneam
        מעלות-תרשיחא|33.0167|35.2667|17|Maalot-Tarshiha
        נצרת|32.7009|35.2972|18|Nazareth
        ראש פינה|32.9689|35.5418|17|Rosh Pinna
        קריית מלאכי|31.7289|34.7463|18|Kiryat Malakhi
        קריית ביאליק|32.8275|35.0858|30|Kiryat Bialik
        קריית מוצקין|32.8371|35.0776|30|Kiryat Motzkin
        קריית ים|32.8497|35.0697|30|Kiryat Yam
        קריית אתא|32.8115|35.1132|30|Kiryat Ata
        טבעון|32.7122|35.1251|18|Tivon
        שוהם|31.9987|34.9462|18|Shoham
        גדרה|31.8146|34.7800|17|Gedera
        באר יעקב|31.9443|34.8390|18|Be'er Yaakov
        מצפה רמון|30.6094|34.8011|18|Mitzpe Ramon
        ירוחם|30.9882|34.9318|18|Yeruham
        אבן יהודה|32.2716|34.8856|18|Even Yehuda
        כפר יונה|32.3152|34.9357|17|Kfar Yona
        קדימה-צורן|32.2778|34.9194|18|Kadima-Zoran
        תל מונד|32.2532|34.9182|18|Tel Mond
        פרדסיה|32.3071|34.9109|18|Pardesiya
        מזכרת בתיה|31.8536|34.8465|18|Mazkeret Batya
        קרית עקרון|31.8612|34.8227|18|Kiryat Ekron
        אור עקיבא|32.5064|34.9209|18|Or Akiva
        בנימינה-גבעת עדה|32.5182|34.9540|18|Binyamina-Givat Ada
        רמת ישי|32.7010|35.1643|18|Ramat Yishai
        כפר תבור|32.6877|35.4200|18|Kfar Tavor
        יבנאל|32.7060|35.5041|18|Yavne'el
        מיתר|31.3273|34.9385|18|Meitar
        להבים|31.3728|34.8162|18|Lehavim
        עומר|31.2649|34.8477|17|Omer
        כפר ורדים|32.9939|35.2779|17|Kfar Vradim
        מטולה|33.2793|35.5787|18|Metula
        שלומי|33.0719|35.1453|18|Shlomi
        אזור|32.0245|34.8060|18|Azor
        סביון|32.0468|34.8773|17|Savyon
        גני תקווה|32.0597|34.8732|17|Ganei Tikva
        כוכב יאיר-צור יגאל|32.2263|35.0008|17|Kochav Yair-Tzur Yigal
        אלפי מנשה|32.1720|35.0130|17|Alfei Menashe
        אלעד|32.0511|34.9570|20|Elad|own
        קרית ארבע|31.5284|35.1190|20|Kiryat Arba
        מבשרת ציון|31.8019|35.1507|20|Mevaseret Zion
        בית אל|31.9430|35.2220|20|Beit El
        אלון שבות|31.6550|35.1270|19|Alon Shvut
        בית דגן|32.0010|34.8297|20|Beit Dagan
        אורנית|32.1317|34.9909|20|Oranit
        אפרת|31.6530|35.1500|20|Efrat
        יד בנימין|31.7974|34.8208|20|Yad Binyamin
    """
}
