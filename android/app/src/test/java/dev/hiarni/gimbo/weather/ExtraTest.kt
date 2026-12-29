package dev.hiarni.gimbo.weather

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.util.Locale

/** Frost, Hitze, Pollen, Regen-Countdown, Modellspanne, Wasser, Wolkenfilm und Strecke. */
class ExtraTest {
    @Before fun german() = Locale.setDefault(Locale.GERMANY)
    private val real = Forecast.parse(JSONObject(javaClass.classLoader!!.getResource("fc.json")!!.readText()))
    private fun hour(i: Int, temp: Double = 5.0, feels: Double = temp, code: Int = 3) = Hour(i * 3600L, temp, feels, code, 0.0, 0.0, 10.0, 20.0, 270.0, 80.0, 0.0, true)
    private fun of(hours: List<Hour>, quarters: List<Pair<Long, Double>> = emptyList()) = Forecast(real.now.copy(time = 0), hours, real.days, quarters, 0, 0.0)
    private fun quarters(vararg mm: Double) = mm.mapIndexed { i, v -> i * 900L to v }

    @Test fun new_settings_survive() { val s = Settings(notifyFrost = true, notifyHeat = true, notifyPollen = true, pollen = listOf("birch", "grass"), notifyShower = true, paperArc = true, hide = listOf("water"))
        assertEquals(s, Settings.of(JSONObject(s.json().toString()))); assertEquals(emptyList<String>(), Settings.of(JSONObject("""{"pollen":["x"]}""")).pollen) }

    @Test fun a_spell_ignores_drops_and_short_breaks() {
        val h = (0..8).map { hour(it) }
        val s = of(h, quarters(0.0, 0.0, .4, .3, 0.0, .3, 0.0, 0.0, 0.0)).spell(100)!!; assertEquals(1800L, s.from); assertEquals(5400L, s.to)
        assertNull(of(h, quarters(0.0, .1, 0.0, 0.0)).spell(100)); assertNull(of(h, quarters(0.0, 0.0)).spell(100)); assertNull(of(h).spell(100))
        assertNull(of(h, quarters(.5, .5, .5)).spell(100)!!.to)
        of(h, quarters(.15, .15, 0.0, 0.0)).spell(1000)!!.let { assertEquals(900L, it.from); assertEquals(1800L, it.to) } // letzte Viertelstunde eines leichten Regens
        of(h, quarters(.4, .3, 0.0, .3, 0.0, 0.0)).let { assertEquals(3600L, it.spell(120)!!.to); assertEquals("Regen bis 01:00", it.rainText(120)) } // Startseite und Countdown nennen dasselbe Ende
        assertEquals("Regen ab 01:00", of(h, quarters(0.0, .1, 0.0, 0.0, 1.0, 1.2, 0.0)).rainText(100)); assertEquals("Regen ab 00:15", of(h, quarters(0.0, .1, 0.0, 0.0)).rainText(100))
        of(h, quarters(0.0, .1, 0.0, 0.0, 1.0, 1.2, 0.0, 0.0)).spell(100)!!.let { assertEquals(3600L, it.from); assertEquals(5400L, it.to) } // Tropfen vorab verdecken den Regen nicht
        assertTrue(of(h.map { it.copy(code = 73) }, quarters(.5, 0.0, 0.0)).spell(100)!!.snow)
    }
    @Test fun countdown_switches_from_coming_to_stopping() {
        val s = Spell(1800, 5400, false, .4); val hm = { t: Long -> "%02d:%02d".format(t / 3600, t / 60 % 60) }
        Shower.view(s, "Wien", 0, hm)!!.let { assertEquals("Regen ab 00:30", it.title); assertEquals("Wien · bis etwa 01:30", it.text); assertEquals(1800L, it.until); assertTrue(it.coming) }
        Shower.view(s, "Wien", 1801, hm)!!.let { assertEquals("Regen hört um 01:30 auf", it.title); assertEquals(5400L, it.until); assertTrue(!it.coming) }
        assertNull(Shower.view(s, "Wien", 5400, hm)); assertNull(Shower.view(Spell(4000, 5400, false, .4), "Wien", 0, hm))
        assertNull(Shower.view(Spell(0, null, false, .4), "Wien", 100, hm)); assertNull(Shower.view(Spell(0, 4 * 3600, false, .4), "Wien", 100, hm))
        assertEquals("Wien · hält länger an", Shower.view(Spell(1800, null, true, .4), "Wien", 0, hm)!!.text)
    }

    @Test fun frost_only_after_a_mild_day() {
        val now = 40 * 3600L; val mild = (0..70).map { hour(it, if (it in 47..52) -2.0 else 4.0) }
        Ideas.frost(of(mild), now)!!.let { assertEquals(47 * 3600L, it.from); assertEquals(-2.0, it.min, 0.0) }
        assertNull(Ideas.frost(of((0..70).map { hour(it, if (it in 47..52 || it in 26..28) -2.0 else 4.0) }), now)); assertNull(Ideas.frost(of((0..70).map { hour(it) }), now))
    }
    @Test fun heat_today_or_tomorrow() {
        val h = (0..47).map { hour(it, if (it == 40) 34.0 else 25.0, if (it == 41) 37.0 else 25.0) }
        assertNull(Ideas.heat(of(h), 8 * 3600)); assertNull(Ideas.heat(of(h), 13 * 3600)); Ideas.heat(of(h), 18 * 3600)!!.let { assertEquals(34.0, it.max, 0.0); assertEquals(37.0, it.feels, 0.0); assertEquals(40 * 3600L, it.at) }
        assertEquals(34.0, Ideas.heat(of(h), 32 * 3600)!!.max, 0.0)
    }
    @Test fun pollen_names_the_strongest_hours() {
        fun air(vararg f: Pair<String, List<Double>>) = Air(1.0, 1.0, 1.0, 1.0, 1.0, emptyList(), f.associate { (k, l) -> k to l.mapIndexed { i, v -> i * 3600L to v } })
        val grass = List(24) { when (it) { in 10..13 -> 80.0; in 14..19 -> 50.0; else -> 5.0 } }; val f = of((0..30).map { hour(it) })
        Ideas.pollen(air("grass" to grass, "birch" to List(24) { 60.0 }), f, 7 * 3600, emptyList())!!.let { assertEquals(listOf("grass", "birch"), it.kinds); assertEquals(10 * 3600L, it.from); assertEquals(14 * 3600L, it.to); assertEquals(20 * 3600L, it.calm) }
        assertNull(Ideas.pollen(air("grass" to grass), f, 7 * 3600, listOf("birch"))); assertNull(Ideas.pollen(air("grass" to List(24) { 10.0 }), f, 7 * 3600, emptyList())); assertNull(Ideas.pollen(air(), f, 7 * 3600, emptyList()))
    }

    private fun spread(vararg width: Double) = width.mapIndexed { i, w -> Spread(i * 86400L, List(11) { it * w / 8 }, List(11) { 0.0 }, 3) }
    @Test fun ensemble_spread() {
        val o = JSONObject().put("daily", JSONObject().put("time", JSONArray(listOf(0, 86400))).apply { for (m in 0..10) { val s = if (m == 0) "" else "_member%02d".format(m)
            put("temperature_2m_max$s", JSONArray(listOf(m, JSONObject.NULL))); put("temperature_2m_min$s", JSONArray(listOf(-m, JSONObject.NULL))); put("precipitation_sum$s", JSONArray(listOf(if (m < 4) 1.0 else .2, JSONObject.NULL))) } })
        val l = Spread.parse(o); assertEquals(1, l.size); assertEquals(11, l[0].runs); assertEquals(4, l[0].wet); assertEquals(8.0, l[0].width, 1e-9); assertEquals(-10.0, l[0].min[0], 0.0); assertEquals(5.0, Spread.at(l[0].max, .5), 1e-9)
        assertEquals(1, Spread.sureUntil(spread(1.0, 3.0, 6.0, 2.0))); assertEquals(-1, Spread.sureUntil(spread(9.0))); assertEquals(1, Spread.sureUntil(spread(1.0, 2.0)))
    }

    @Test fun lakes_near_a_place() {
        val all = Extra.lakes(File("src/main/assets/lakes.tsv").readText()); assertEquals(77, all.size); assertEquals(77, all.map { it.key }.toSet().size)
        fun at(la: Double, lo: Double) = Extra.lake(all, la, lo)?.key
        assertEquals("attersee", at(47.95, 13.58)); assertEquals("upperconstance", at(47.50, 9.75)); assertEquals("lowerzurich", at(47.37, 8.54)); assertEquals("worthersee", at(46.62, 14.31)); assertEquals("upperconstance", at(47.66, 9.18)); assertEquals("lauerz", at(47.04, 8.58)); assertEquals("aegeri", at(47.14, 8.59)); assertEquals("zug", at(47.17, 8.52)); assertNull(at(48.21, 16.37)); assertNull(at(48.31, 14.29))
    }
    @Test fun sea_only_at_the_coast() {
        fun o(la: Double, wave: Any) = JSONObject().put("latitude", la).put("longitude", 13.36).put("current", JSONObject().put("wave_height", wave).put("sea_surface_temperature", 17.0)).put("daily", JSONObject().put("time", JSONArray(listOf(0, 86400))).put("wave_height_max", JSONArray(listOf(1.2, JSONObject.NULL))))
        val p = Place("a", "Palermo", 38.12, 13.36); assertEquals(1, Extra.parseSea(o(38.2, .5), p)!!.days.size); assertNull(Extra.parseSea(o(38.6, .5), p)); assertNull(Extra.parseSea(o(38.2, JSONObject.NULL), p))
    }

    @Test fun film_steps_and_sources() {
        val now = isoSec("2026-12-29T12:07:00Z"); val t = Sources.filmTimes(Sources.filmLag(15.0), now); assertEquals(19, t.size); assertEquals(isoSec("2026-12-29T11:20:00Z"), t.last()); assertTrue(t.all { it % 1200 == 0L }); assertEquals(6 * 3600L, t.last() - t.first())
        Sources.filmTimes(Sources.filmLag(-80.0), now).let { assertEquals(10, it.size); assertTrue(now - it.last() in 9000..11400) }; Sources.filmTimes(Sources.filmLag(140.0), now).let { assertTrue(now - it.last() in 4200..6600) }
        assertEquals(150 * 60L, Sources.filmLag(-25.0)); assertTrue(Sources.film(t.last()).url(4, 6, 5).contains("GOES-East")) // Kachel von 45° bis 22,5° West
        val s = Sources.film(t.last()); assertTrue(s.url(5, 17, 11).contains("eumetsat")); assertTrue(s.url(5, 9, 11).contains("GOES-East") && s.url(5, 9, 11).contains("/2026-12-29T11:20:00Z/")); assertTrue(s.url(5, 28, 12).contains("Himawari"))
    }

    @Test fun route_line_and_stops() {
        val l = Route.decode("_p~iF~ps|U_ulLnnqC_mqNvxq`@"); assertEquals(listOf(38.5 to -120.2, 40.7 to -120.95, 43.252 to -126.453), l)
        val r = Route(100_000.0, 3600.0, listOf(48.0 to 14.0, 48.0 to 15.0, 48.0 to 16.0)); assertEquals(15.0, r.at(.5).second, .001); assertEquals(14.5, r.at(.25).second, .001); assertEquals(16.0, r.at(1.0).second, .001); assertEquals(4, r.stops.size)
        assertEquals(25, Route(1e6, 86400.0, r.line).stops.size)
    }
    private fun road(i: Int, temp: Double = 5.0, code: Int = 3, rain: Double = 0.0, gust: Double = 10.0, sight: Double = 20000.0, ground: Double = 5.0) = RoadHour(i * 3600L, temp, code, true, rain, gust, sight, ground)
    @Test fun dangers() {
        assertEquals(Danger.NONE, road(0).danger); assertEquals(Danger.RAIN, road(0, code = 61, rain = .5).danger); assertEquals(Danger.HEAVY, road(0, code = 65, rain = 4.0).danger); assertEquals(Danger.SNOW, road(0, temp = -2.0, code = 73, rain = .5, ground = -1.0).danger)
        assertEquals(Danger.ICE, road(0, temp = 1.0, code = 61, rain = .3, ground = -1.0).danger); assertEquals(Danger.ICE, road(0, code = 66, rain = .2).danger); assertEquals(Danger.FOG, road(0, code = 45, sight = 200.0).danger); assertEquals(Danger.WIND, road(0, gust = 80.0).danger); assertEquals(Danger.STORM, road(0, code = 95, rain = 5.0).danger)
        assertEquals(Danger.NONE, road(0, temp = -5.0, ground = -5.0).danger); assertEquals(Danger.FOG, road(0, code = 45, sight = 5000.0).danger)
    }
    @Test fun better_departure() {
        val r = Route(100_000.0, 3600.0, listOf(48.0 to 14.0, 48.0 to 16.0)); val w = r.stops.map { (0..30).map { h -> if (h in 8..11) road(h, temp = -1.0, code = 73, rain = 1.0) else road(h) } }
        val t = Trip(r, w, 10 * 3600L); assertEquals(Danger.SNOW, t.worst); assertEquals(0.0, t.first.part, 0.0); val b = Trip.better(t, 9 * 3600L)!!; assertEquals(Danger.NONE, b.worst); assertEquals(12 * 3600L, b.start)
        assertEquals(6 * 3600L + 1800, Trip.better(Trip(r, w, 8 * 3600L), 0)!!.start); assertNull(Trip.better(Trip(r, w, 15 * 3600L), 0)); assertNotNull(Trip(r, w, 29 * 3600L).worst)
        val h = Route.hours(JSONArray("""[{"hourly":{"time":[0,3600],"temperature_2m":[1.0,null],"weather_code":[3,61],"is_day":[0,1],"precipitation":[0,0.4],"wind_gusts_10m":[20,20],"visibility":[null,5],"soil_temperature_0cm":[2,2]}}]""")); assertEquals(1, h[0].size); assertEquals(Danger.RAIN, h[0][0].danger); assertTrue(!h[0][0].day)
        val z = Route.hours(JSONArray("""[{"timezone":"America/Los_Angeles","hourly":{"time":[1798531200],"temperature_2m":[1.0]}}]""")); assertEquals(-8 * 3600, z[0][0].off)
    }
    @Test fun long_trips_ask_for_more_days() { assertEquals(5, Route.days(3600.0)); assertEquals(5, Route.days(1.5 * 86400)); assertEquals(9, Route.days(5.2 * 86400)); assertEquals(16, Route.days(40.0 * 86400)) }
    @Test fun dismissed_rain_stays_quiet_until_it_is_over() {
        fun s(from: Long, to: Long?) = Spell(from, to, false, 1.0)
        assertEquals(5400L, Shower.hush(s(1800, 5400), 5400)); assertEquals(9000L, Shower.hush(s(1800, 9000), 5400)); assertEquals(9000L, Shower.hush(s(7200, 9000), 5400)) // verschoben oder verlängert
        assertNull(Shower.hush(s(7201, 9000), 5400)); assertNull(Shower.hush(s(100_000, null), 0)) // ein neuer Regen, nie weggewischt
    }

    @Test fun route_hours_move_code_and_gusts_too() {
        val h = Route.hours(JSONArray("""[{"hourly":{"time":[0,3600,7200],"temperature_2m":[1,2,3],"weather_code":[3,95,3],"wind_gusts_10m":[10,80,null]}}]"""))[0]
        assertEquals(listOf(95, 3, 3), h.map { it.code }); assertEquals(listOf(80.0, 80.0, 0.0), h.map { it.gust }); assertEquals(listOf(1.0, 2.0, 3.0), h.map { it.temp })
    }
    @Test fun pollen_flight_skips_gaps() {
        val o = JSONObject("""{"current":{"european_aqi":20,"grass_pollen":3},"hourly":{"time":[0,3600,7200],"grass_pollen":[1,null,3],"birch_pollen":[null,null,null]}}""")
        assertEquals(mapOf("grass" to listOf(0L to 1.0, 7200L to 3.0)), Forecast.parseAir(o).flight); o.remove("hourly"); assertTrue(Forecast.parseAir(o).flight.isEmpty())
    }
    @Test fun lake_values_keep_their_day() {
        val i = LakeInfo("attersee", "Attersee", "Lake Attersee", 47.9, 13.5, 46.0); fun o(v: String) = JSONObject("""{"time":["2026-12-28T00:00:00+00:00","2026-12-29T00:00:00+00:00","2026-12-30T00:00:00+00:00"],"variables":{"T":{"data":$v}}}""")
        assertEquals(listOf(java.time.LocalDate.of(2026, 12, 29) to 6.5), Extra.parseLake(o("[null,6.5]"), i)!!.temps); assertNull(Extra.parseLake(o("[null,null,null]"), i))
    }
    @Test fun colored_route_has_no_gaps() {
        val r = Route(100_000.0, 3600.0, listOf(48.0 to 14.0, 48.0 to 15.0, 48.0 to 16.0)); val w = r.stops.indices.map { listOf(if (it == 1) road(0, temp = -2.0, code = 73, rain = 1.0, ground = -1.0) else road(0)) }
        val l = Trip(r, w, 0).colored(); assertEquals(listOf(Danger.NONE, Danger.SNOW, Danger.NONE, Danger.NONE).map { it.color }, l.map { it.first })
        assertEquals(Mercator.x(14.0), l.first().second[0], 1e-9); assertEquals(Mercator.x(16.0), l.last().second.let { it[it.size - 2] }, 1e-9); for ((a, b) in l.zipWithNext()) assertEquals(a.second[a.second.size - 2], b.second[0], 1e-9)
    }
    @Test fun map_fits_across_the_date_line() { val m = MapState(0.0, 0.0, 3.0); m.w = 1000f; m.h = 800f; m.fit(listOf(-17.0 to 179.0, -17.0 to -179.0)); assertTrue(minOf(m.x, 1 - m.x) < .001); assertTrue(m.z > 6) }
    @Test fun film_tiles_on_both_sides_of_each_border() {
        val s = Sources.film(0); fun of(lon: Double) = s.url(6, ((lon + 180) / 360 * 64).toInt(), 24).let { u -> listOf("GOES-West", "GOES-East", "eumetsat", "Himawari").first { it in u } }
        assertEquals(listOf("GOES-West", "GOES-East", "GOES-East", "eumetsat", "eumetsat", "Himawari"), listOf(-115.0, -110.0, -35.0, -25.0, 65.0, 70.0).map(::of)); assertEquals("", s.url(8, 10, 10))
    }
}
