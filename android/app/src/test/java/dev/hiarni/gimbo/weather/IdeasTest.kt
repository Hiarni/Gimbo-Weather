package dev.hiarni.gimbo.weather

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.Locale
import kotlin.math.abs

/** Kleidung, Fenster, Zeitfenster, goldene Stunde, Vergleich, Berg, Polarlicht, Blitze. */
class IdeasTest {
    @Before fun german() = Locale.setDefault(Locale.GERMANY)
    private fun res(n: String) = javaClass.classLoader!!.getResource(n)!!.readText()
    private val real get() = Forecast.parse(JSONObject(res("berg.json")))
    private val day0 = isoSec("2026-07-01T00:00:00Z")
    /** Drei Tage ab Mitternacht UTC, je Stunde aus [make]. */
    private fun fc(make: (Int, Hour) -> Hour = { _, h -> h }): Forecast {
        val hours = (0 until 72).map { i -> val c = i % 24; make(i, Hour(day0 + i * 3600L, 20.0, 20.0, 1, 0.0, 0.0, 8.0, 15.0, 270.0, 50.0, if (c in 9..16) 4.0 else 0.0, c in 5..20, 10.0)) }
        return Forecast(real.now.copy(time = 0), hours, real.days, emptyList(), 0, 200.0)
    }
    private fun at(h: Int) = day0 + h * 3600L

    @Test fun reads_mountain_values_and_yesterday() {
        val f = real; assertEquals(16, f.days.size); assertEquals(1, f.today(f.now.time)); assertNotNull(Ideas.yesterday(f, f.now.time))
        val m = Ideas.mountain(f, f.now.time)!!; assertTrue(m.zero in 0.0..5000.0); assertTrue(m.snowLine <= m.zero + 1); assertTrue(m.t3000 < m.t1500); assertTrue(m.fresh >= 0)
        assertNull(Ideas.mountain(Forecast(f.now, f.hours.map { it.copy(zero = Double.NaN) }, f.days, emptyList(), 0, 2000.0), f.now.time))
    }
    @Test fun clothing() {
        assertEquals(listOf("Pulli oder langes Shirt", "Sonnenschutz, UV bis 4"), Ideas.wear(fc(), at(8)))
        assertTrue("Schirm mitnehmen" in Ideas.wear(fc { i, h -> if (i == 12) h.copy(rain = 2.0, code = 61) else h }, at(8)))
        assertTrue("Regenjacke statt Schirm, zu windig" in Ideas.wear(fc { i, h -> if (i == 12) h.copy(rain = 2.0, code = 61, gust = 60.0) else h }, at(8)))
        val cold = Ideas.wear(fc { i, h -> h.copy(temp = -2.0, feels = -8.0, uv = 0.0, code = if (i == 10) 61 else 3, rain = if (i == 10) .5 else 0.0) }, at(8)); assertEquals("Dicke Winterjacke, Mütze und Handschuhe", cold[0]); assertEquals("Vorsicht, Glatteis möglich", cold[1])
        // Spätabends zählt schon der nächste Tag
        assertTrue("Schirm mitnehmen" in Ideas.wear(fc { i, h -> if (i == 34) h.copy(rain = 2.0, code = 61) else h }, at(22)))
    }
    @Test fun windows() {
        assertTrue(Ideas.windows(fc(), at(8)).first)
        assertEquals(false to "Dachfenster zu ab 12:00: Regen", Ideas.windows(fc { i, h -> if (i == 12) h.copy(rain = 2.0) else h }, at(8)))
        assertEquals(false to "Fenster zu jetzt: Gewitter", Ideas.windows(fc { i, h -> if (i == 8) h.copy(code = 95) else h }, at(8)))
        assertEquals(false to "Hitze draußen lassen, lüften ab 22:00", Ideas.windows(fc { i, h -> h.copy(temp = if (i < 22) 31.0 else 20.0) }, at(12)))
    }
    @Test fun yesterday_text() { val u = Units(Settings()); assertEquals("3° wärmer als gestern um diese Zeit", Ideas.yesterdayText(3.2, u)); assertEquals("2° kälter als gestern um diese Zeit", Ideas.yesterdayText(-1.6, u)); assertEquals("So warm wie gestern um diese Zeit", Ideas.yesterdayText(.3, u))
        assertEquals("5° wärmer als gestern um diese Zeit", Ideas.yesterdayText(3.0, Units(Settings(temp = "f")))) }
    @Test fun best_slot_avoids_rain_and_stays_together() {
        val f = fc { i, h -> if (i in 10..15 || i >= 40) h.copy(rain = 1.5, chance = 90.0, code = 63) else h }; val g = Ideas.best(Ideas.Plan.GRILL, f, at(9))!!
        assertEquals(3 * 3600L, g.to - g.from); assertTrue(f.hours.filter { it.time >= g.from && it.time < g.to }.all { it.rain == 0.0 }); assertTrue(f.clock(g.from) >= 11)
        assertNull(Ideas.best(Ideas.Plan.WASH, fc { _, h -> h.copy(rain = 2.0, chance = 95.0) }, at(9)))
        val s = Ideas.best(Ideas.Plan.STARS, fc(), at(9))!!; assertTrue(f.clock(s.from) >= 18 || f.clock(s.from) <= 4); assertTrue(s.why.contains("Wolken"))
        // Läuft das beste Fenster schon, beginnt es jetzt und nicht in der Vergangenheit
        // Fünf Minuten Rest einer Stunde sind kein Zeitfenster
        for (p in Ideas.Plan.entries) Ideas.best(p, fc(), at(9) + 3300)?.let { assertTrue(it.to - it.from >= p.hours * 3600 - 1800) }
        for (p in Ideas.Plan.entries) Ideas.best(p, fc(), at(9) + 1500)?.let { assertTrue(it.from >= at(9) + 1500) }
    }
    @Test fun sun_and_golden_hour() {
        // Wien, Sonnenhöchststand 21. Juni rund 65,2 Grad, 21. Dezember rund 18,4 Grad
        val june = (0..287).maxOf { Ideas.sunHeight(isoSec("2026-06-21T00:00:00Z") + it * 300, 48.21, 16.37) }; assertEquals(65.2, june, .3)
        val dec = (0..287).maxOf { Ideas.sunHeight(isoSec("2026-12-21T00:00:00Z") + it * 300, 48.21, 16.37) }; assertEquals(18.4, dec, .3)
        val f = Forecast.parse(JSONObject(res("fc.json"))); val d = f.days[0]; assertEquals(-.83, Ideas.sunHeight(d.sunset, 48.21, 16.37), .5); assertEquals(-.83, Ideas.sunHeight(d.sunrise, 48.21, 16.37), .5)
        val g = Ideas.golden(f, d.sunrise + 3 * 3600, 48.21, 16.37); assertEquals(2, g.size); assertFalse(g[0].morning); assertTrue(g[1].morning); assertTrue(d.sunset in g[0].from..g[0].to)
        assertTrue(Ideas.golden(f, isoSec("2026-06-21T10:00:00Z"), 89.0, 0.0).isEmpty()) // Polartag
    }
    @Test fun aurora() {
        assertTrue(abs(Ideas.magLat(48.21, 16.37) - 47.5) < 1.5); assertTrue(Ideas.magLat(69.65, 18.96) in 65.0..69.0)
        assertTrue(Ideas.parseKp(JSONArray(res("kp.json"))).size > 40)
        val f = Forecast.parse(JSONObject(res("fc.json"))); val now = f.now.time; val quiet = (0..23).map { now + it * 10800 to 2.0 }
        assertEquals(0, Ideas.aurora(quiet, f, now, 48.21, 16.37)!!.level); assertEquals(2, Ideas.aurora(quiet, f, now, 69.65, 18.96)!!.level)
        val storm = quiet.map { it.first to 8.0 }; val a = Ideas.aurora(storm, f, now, 48.21, 16.37)!!; assertEquals(1, a.level); assertTrue(Ideas.sunHeight(a.time, 48.21, 16.37) < -9)
        assertTrue(Ideas.kpNeeded(48.21, 16.37) in 6.0..8.0); assertEquals(0.0, Ideas.kpNeeded(69.65, 18.96), 0.0)
    }
    @Test fun nearest_flash() {
        val p = IntArray(3600); assertNull(Ideas.nearest(p, 60, 60.0)); p[30 * 60 + 50] = -1; assertEquals(41.0, Ideas.nearest(p, 60, 60.0)!!, .5); p[30 * 60 + 30] = -1; assertTrue(Ideas.nearest(p, 60, 60.0)!! < 2)
        // Ecke des Bildes liegt außerhalb des Kreises
        assertNull(Ideas.nearest(IntArray(3600).also { it[0] = -1 }, 60, 60.0))
    }
    @Test fun travel_prefers_warm_and_dry() { val d = real.days[1]; assertTrue(Ideas.travel(d.copy(max = 25.0, rain = 0.0, sun = 36000.0)) > Ideas.travel(d.copy(max = 25.0, rain = 9.0, sun = 3600.0))); assertTrue(Ideas.travel(d.copy(max = 2.0, rain = 0.0, sun = 36000.0)) < Ideas.travel(d.copy(max = 25.0, rain = 2.0, sun = 18000.0))) }
    @Test fun units_height() { assertEquals("1650 m", Units(Settings()).height(1648.0)); assertEquals("0 m", Units(Settings()).height(0.0)); assertEquals("5400 ft", Units(Settings(wind = "mph")).height(1648.0)) }
    @Test fun hidden_cards_survive() { val s = Settings(hide = listOf("aurora", "air"), notifyFlash = true); assertEquals(s, Settings.of(JSONObject(s.json().toString()))) }
    @Test fun aurora_tonight_is_not_hidden_by_a_stronger_night() {
        val f = Forecast.parse(JSONObject(res("fc.json"))); val now = f.days[0].sunset
        val kp = (0..23).map { now + it * 10800 to if (it < 4) 7.5 else if (it in 8..12) 9.0 else 2.0 }
        assertTrue(Ideas.aurora(kp, f, now, 48.21, 16.37)!!.time > now + 12 * 3600) // die ganze Vorhersage nennt morgen
        val a = Ideas.tonight(kp, f, now, 48.21, 16.37)!!; assertEquals(1, a.level); assertTrue(a.time - now < 12 * 3600)
    }
}
