package app.haven.tv.home

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.OffsetDateTime

/** The article's own openings are in test/resources/mako, by the Friday they were for. */
@RunWith(RobolectricTestRunner::class)
class MakoTest {
    private val tz = "Asia/Jerusalem"
    private fun ms(s: String) = OffsetDateTime.parse(s).toInstant().toEpochMilli()
    private fun page(day: String) = javaClass.getResource("/mako/$day.txt")!!.readText()
    private fun town(n: String) = Mako.TOWNS.first { it.name == n }
    private fun hm(m: Int) = "%02d:%02d".format(m / 60, m % 60)
    private fun hours(day: String, n: String) = Mako.hours(page(day), town(n))?.let { it.day + " " + hm(it.candles) + " " + hm(it.havdalah) }

    /** Hebcal's answer for this week: candles at 40 minutes before sunset. */
    private fun hebcal(candles: String, havdalah: String = "17:26") = """{"items":[
      {"title":"Candle lighting","date":"2027-01-01T$candles:00+02:00","category":"candles"},
      {"title":"Parashat Shemot","hebrew":"פרשת שמות","date":"2027-01-02","category":"parashat"},
      {"title":"Havdalah","date":"2027-01-02T$havdalah:00+02:00","category":"havdalah"}]}"""

    private fun load(p: Place, candles: String, havdalah: String = "17:26", mako: () -> String): ShabbatTimes {
        Shabbat.executor = java.util.concurrent.Executor { it.run() }
        Mako.fetch = { mako() }
        var got: ShabbatTimes? = null
        val dir = java.io.File.createTempFile("mako", "").also { it.delete() }
        val c = HomeCache(dir)
        val now = { ms("2026-12-28T10:00:00+02:00") }
        Shabbat.load(p, c, { got = it }, { hebcal(candles, havdalah) }, now)
        assertEquals("the saved times are the same", got, Shabbat.cached(p, c))
        dir.deleteRecursively()
        return got!!
    }
    private fun at(day: Int, hm: String) = ms("2027-01-0${day}T$hm:00+02:00")

    @After fun reset() = Shabbat.resetForTest()

    @Test fun everyTownOfTheTableIsRead() {
        val text = page("2027-01-01")
        assertEquals(112, Mako.TOWNS.size)
        assertEquals(emptyList<String>(), Mako.TOWNS.filter { Mako.hours(text, it) == null }.map { it.name })
        assertEquals("2027-01-01 16:06 17:26", hours("2027-01-01", "ירושלים"))
        assertEquals("2027-01-01 16:14 17:25", hours("2027-01-01", "חיפה"))
        assertEquals("2027-01-01 16:28 17:27", hours("2027-01-01", "מודיעין"))
        assertEquals("2027-01-01 16:19 17:27", hours("2027-01-01", "מודיעין עילית"))
    }

    @Test fun olderLayoutsAndHolidaysAreRead() {
        assertEquals("2026-03-06 17:00 18:18", hours("2026-03-06", "ירושלים"))
        assertEquals("2026-09-11 18:10 19:24", hours("2026-09-11", "ירושלים"))     // Rosh Hashana: until Sunday
        assertEquals("2026-10-16 17:26 18:41", hours("2026-10-16", "ירושלים"))     // "updated 14.10.2026" comes first
        assertEquals("2026-11-20 15:57 17:16", hours("2026-11-20", "ירושלים"))
        assertEquals("2026-11-20 16:06 17:15", hours("2026-11-20", "חיפה"))
    }

    @Test fun everyListedTownHasItsOwnTimes() {
        for (he in listOf(true, false)) {
            val list = Places.israel(he)
            assertEquals("all of Mako's towns can be chosen", Mako.TOWNS.size, list.map { it.name }.toSet().size)
            assertEquals("by name", list.map { it.name }.sorted(), list.map { it.name })
            for (t in list) {
                val own = Mako.TOWNS.single { t.name == if (he) it.name else it.english }
                assertEquals(t.name, own, Mako.near(Place(t.lat, t.lon, t.name, t.tz)).first())
                assertNull(t.name, Mako.neighbour(Place(t.lat, t.lon, t.name, t.tz), own))
            }
        }
        assertEquals("2027-01-01 16:28 17:27", hours("2027-01-01", "שוהם"))
        // as the search finds it
        assertEquals("שוהם", Mako.near(Place(31.9990, 34.9470, "Shoham", tz)).first().name)
        val en = Places.israel(false).first { it.name == "Bnei Brak" }
        assertEquals("בני ברק", Mako.near(Place(en.lat, en.lon, en.name, en.tz)).first().name)
    }

    @Test fun aMoshavTakesTheNearestTown() {
        val nahalal = Place(32.6905, 35.1964, "נהלל", tz)
        assertEquals("רמת ישי", Mako.near(nahalal).first().name)
        val t = load(nahalal, "16:04", "17:25") { page("2027-01-01") }
        assertEquals("רמת ישי", t.town)
        assertEquals(at(1, "16:26"), t.candles)
        // the customs of Jerusalem and of the haredi towns are their own
        val azarya = Place(32.09, 34.945, "x", tz)
        assertTrue(Mako.near(azarya).none { it.own })
        assertTrue(Mako.near(Place(31.75, 35.13, "עמינדב", tz)).none { it.name == "ירושלים" })
    }

    @Test fun makoHoursAreShown() {
        val j = Place(31.76904, 35.21633, "ירושלים", tz)
        val t = load(j, "16:05") { page("2027-01-01") }
        assertEquals(ShabbatTimes(at(1, "16:06"), at(2, "17:26"), "Parashat Shemot", "פרשת שמות", null), t)
    }

    @Test fun withoutMakoTheCustomStillHolds() {
        val haifa = Place(32.81303, 34.99928, "חיפה", tz)
        val off = load(haifa, "16:04", "17:25") { throw java.io.IOException("offline") }
        assertEquals(at(1, "16:14"), off.candles)
        assertEquals(at(1, "16:14"), load(haifa, "16:04", "17:25") { "<html>something else</html>" }.candles)
        assertEquals("last week's page", at(1, "16:14"), load(haifa, "16:04", "17:25") { page("2026-11-20") }.candles)
    }

    @Test fun aMisreadHourIsNotBelieved() {
        val j = Place(31.76904, 35.21633, "ירושלים", tz)
        assertEquals(at(1, "16:06"), load(j, "16:06") { page("2027-01-01").replace("16:06", "17:06") }.candles)
    }

    @Test fun abroadStaysWithHebcal() {
        val rome = Place(41.89, 12.51, "רומא", "Europe/Rome")
        assertTrue(Mako.near(rome).isEmpty())
        assertTrue(Shabbat.url(rome).endsWith("&b=18"))
        val irbid = Place(32.55, 35.85, "Irbid", "Asia/Amman")
        assertTrue(Mako.near(irbid).isEmpty())
    }

    @Test fun onlyTheStartOfThePageIsRead() {
        var read = 0
        val html = "x".repeat(20_000) + "\"articleBody\": \"" + page("2027-01-01") + "y".repeat(900_000)
        val r = object : java.io.FilterReader(html.reader()) {
            override fun read(b: CharArray, o: Int, l: Int) = super.read(b, o, l).also { read += it }
        }
        assertNotNull(Mako.hours(Mako.text(r), town("יד בנימין")))
        assertTrue("$read", read < 80_000)
        assertEquals("", Mako.text("no article".reader()))
    }
}
