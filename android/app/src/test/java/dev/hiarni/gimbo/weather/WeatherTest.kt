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
import java.io.DataInputStream
import java.io.File
import java.util.Locale
import kotlin.math.abs

/** Prüft das Lesen echter Antworten der Dienste (gespeichert am 2026-12-28) und die Rechnungen darauf. */
class WeatherTest {
    @Before fun german() = Locale.setDefault(Locale.GERMANY)
    private fun res(n: String) = javaClass.classLoader!!.getResource(n)!!.readText()
    private val f get() = Forecast.parse(JSONObject(res("fc.json")))
    private fun hour(time: Long, rain: Double = 0.0, code: Int = 3, temp: Double = 5.0) = Hour(time, temp, temp, code, rain, 0.0, 10.0, 20.0, 270.0, 80.0, 0.0, true)
    private fun of(quarters: List<Pair<Long, Double>>, hours: List<Hour>) = Forecast(f.now.copy(time = 0), hours, f.days, quarters, 0, 0.0)

    @Test fun reads_a_real_forecast() {
        val x = f
        assertEquals(15, x.days.size); assertTrue(x.hours.size >= 24 * 14); assertEquals(3600, x.offset); assertEquals(24, x.quarters.size)
        assertTrue(x.days.all { it.max >= it.min && it.sunrise < it.sunset }); assertEquals(0, x.today(x.now.time)); assertTrue(x.clock(x.days[0].sunrise) in 7.0..8.5)
    }
    @Test fun empty_model_days_are_left_out() {
        val o = JSONObject(res("fc.json")); val max = o.getJSONObject("daily").getJSONArray("temperature_2m_max"); for (i in 7 until 15) max.put(i, JSONObject.NULL)
        val t = o.getJSONObject("hourly").getJSONArray("temperature_2m"); for (i in 168 until t.length()) t.put(i, JSONObject.NULL)
        val x = Forecast.parse(o); assertEquals(7, x.days.size); assertEquals(168, x.hours.size)
    }
    @Test fun old_data_shows_the_matching_hour() {
        val x = f; val later = x.now.time + 6 * 3600; val h = x.hours[x.hourAt(later)]
        assertEquals(x.now.temp, x.at(x.now.time + 600).temp, 0.0); assertEquals(h.temp, x.at(later).temp, 0.0); assertTrue(later - h.time in 0..3600)
    }
    @Test fun rain_line() {
        val dry = (0..30).map { hour(it * 3600L) }
        assertEquals("24 Stunden trocken", of((0..23).map { it * 900L to 0.0 }, dry).rainText(100))
        assertEquals("Regen ab 00:30", of((0..23).map { it * 900L to if (it in 2..5) .4 else 0.0 }, dry).rainText(100))
        assertEquals("Regen bis 00:45", of((0..23).map { it * 900L to if (it < 3) .4 else 0.0 }, dry).rainText(100))
        // Nach den Viertelstunden zählt die Stundenprognose
        assertEquals("Regen ab 09:00", of((0..23).map { it * 900L to 0.0 }, dry.map { if (it.time == 9 * 3600L) hour(it.time, 1.0) else it }).rainText(100))
        val two = dry + dry.map { it.copy(time = it.time + 86400, rain = if (it.time == 15 * 3600L) 1.0 else 0.0) }
        assertEquals("Regen morgen ab 15:00", of(emptyList(), two).rainText(20 * 3600L))
        assertEquals("Regen ab 02:00", of(emptyList(), dry + dry.map { it.copy(time = it.time + 86400, rain = if (it.time == 2 * 3600L) 1.0 else 0.0) }).rainText(20 * 3600L))
        assertEquals("Schnee ab 08:00", of(emptyList(), dry.map { if (it.time == 8 * 3600L) hour(it.time, 1.0, 73) else it }).rainText(100))
        // Regen in der laufenden Stunde, den die feinere Reihe schon ausschließt, zählt nicht
        assertEquals("24 Stunden trocken", of((0..23).map { it * 900L to 0.0 }, dry.map { if (it.time == 3600L) hour(it.time, 1.0) else it }).rainText(100))
    }
    @Test fun nowcast_times_are_starts() {
        val n = Net.parseNowcast(JSONObject(res("nowcast.json")))!!
        assertEquals(12, n.size); assertEquals(isoSec("2026-12-28T21:30:00Z"), n[0].first); assertEquals(900, n[1].first - n[0].first)
    }
    @Test fun sun_position() {
        assertEquals(.5 to true, arcOf(12.0, 6.0, 18.0)); assertEquals(.5 to false, arcOf(0.0, 6.0, 18.0))
        // Mittsommer im Norden: Untergang nach Mitternacht
        val (p, day) = arcOf(23.5, 3.0, 0.5); assertTrue(day); assertTrue(p > .9); assertFalse(arcOf(1.5, 3.0, 0.5).second)
        for (i in 0..239) for (k in Kind.entries) assertEquals(5, Sky.palette(i / 10.0, 3.0, 0.5, k).size)
    }
    @Test fun moon() { assertTrue(abs(moonPhase(isoSec("2026-12-24T01:28:00Z")) - .5) < .03); assertTrue(moonPhase(isoSec("2026-12-09T00:52:00Z")).let { it < .03 || it > .97 }) }
    @Test fun units() {
        val u = Units(Settings()); assertEquals("0°", u.temp(-.3)); assertEquals("−4°", u.temp(-4.2)); assertEquals("–°", u.temp(Double.NaN)); assertEquals("0,4 mm", u.rain(.4)); assertEquals("1013 hPa", u.pressure(1013.2))
        val v = Units(Settings(temp = "f", wind = "bft")); assertEquals("32°", v.temp(0.0)); assertEquals("8 Bft", v.wind(65.0)); assertEquals("0 Bft", v.wind(.4)); assertEquals("12 Bft", v.wind(130.0))
        assertEquals("NW", compass(320.0)); assertEquals("N", compass(359.0)); assertEquals("O", compass(90.0))
    }
    @Test fun settings_survive_and_reject_junk() {
        val s = Settings(style = "map", temp = "f", every = 60, mapLayers = listOf("wind", "press"), warnLevel = 3, updates = "auto"); assertEquals(s, Settings.of(JSONObject(s.json().toString())))
        assertEquals(Settings(), Settings.of(JSONObject("""{"style":"x","every":7,"warnLevel":9,"theme":1,"mapSpeed":null}""")))
        assertEquals(emptyList<String>(), Settings.of(JSONObject("""{"mapLayers":["nix"]}""")).mapLayers)
        val p = Place("1", "Wien", 48.21, 16.37, "AT", "Wien"); assertEquals(listOf(p), Place.list(JSONArray(listOf(p.json(), p.json(), JSONObject().put("name", "x").put("lat", 99).put("lon", 0)))))
    }

    // Warnungen
    @Test fun austria_reads_community_and_warnings() {
        assertEquals("Wien-Wieden", Net.parseZamg(JSONObject(res("zamg.json"))).community)
        val w = Net.parseZamg(JSONObject("""{"properties":{"location":{"properties":{"name":"Linz"}},"warnings":[{"type":1,"properties":{"warnid":77,"text":"Sturm","auswirkungen":"Äste","empfehlungen":null,"rawinfo":{"wtype":1,"wlevel":2,"start":"1798500000","end":"1798540000"}}}]}}""")).list.single()
        assertEquals("Wind", w.title); assertEquals(2, w.level); assertEquals(1798500000L, w.from); assertEquals("Sturm\n\nÄste", w.text)
    }
    @Test fun germany_reads_real_alerts() { val w = Net.parseBright(JSONObject(res("bright.json"))).list; assertEquals(3, w.size); assertTrue(w.all { it.level in 1..3 && it.to > it.from && it.from > 1_700_000_000 && it.title[0].isUpperCase() && it.title.drop(1).any { c -> c.isLowerCase() } && it.text.length > 20 }) }
    @Test fun meteoalarm_only_inside_the_area() {
        val o = """{"warnings":[{"alert":{"identifier":"a","msgType":"Alert","info":[{"language":"de-CH","event":"Wind","onset":"2026-12-28T10:00:00+01:00","expires":"2026-12-29T10:00:00+01:00","description":"d","parameter":[{"valueName":"awareness_level","value":"3; orange; Severe"}],"area":[{"polygon":["46.0,7.0 47.0,7.0 47.0,8.0 46.0,8.0 46.0,7.0"]}]}]}}]}"""
        fun at(lat: Double, now: String = "2026-12-28T12:00:00Z") = Net.parseMeteoAlarm(JSONObject(o), Place("x", "x", lat, 7.5, "CH"), isoSec(now)).list
        assertEquals(2, at(46.5).single().level); assertTrue(at(47.5).isEmpty()); assertTrue(at(46.5, "2026-12-30T00:00:00Z").isEmpty())
    }
    @Test fun only_new_warnings_notify() {
        val a = Warning("a", "Wind", 2, 0, 100, "", ""); val b = Warning("b", "Schnee", 1, 0, 100, "", ""); val w = Warnings(listOf(a, b), true)
        assertEquals(listOf(a), Notes.fresh(w, 2, emptySet(), 50)); assertTrue(Notes.fresh(w, 2, setOf("a"), 50).isEmpty()); assertTrue(Notes.fresh(w, 1, emptySet(), 200).isEmpty()); assertTrue(Notes.fresh(null, 1, emptySet(), 0).isEmpty())
    }

    // Karte
    @Test fun mercator_round_trip() { for (la in listOf(-80.0, -33.3, 0.0, 48.2, 84.0)) assertEquals(la, Mercator.lat(Mercator.y(la)), 1e-9); assertEquals("0.0,0.0,2.0037508342789244E7,2.0037508342789244E7", Mercator.bbox(1, 1, 0)) }
    @Test fun map_zooms_around_the_finger_and_stays_on_earth() {
        val m = MapState(48.0, 16.0, 5.0); m.w = 1000f; m.h = 2000f; m.density = 2.5f; val x = m.mx(200f); val y = m.my(300f); m.zoomBy(2.0, 200f, 300f)
        assertEquals(x, m.mx(200f), 1e-9); assertEquals(y, m.my(300f), 1e-9)
        repeat(400) { m.pan(700f, 900f) }; assertTrue(m.x in 0.0..1.0); assertEquals(m.h / 2 / m.world, m.y, 1e-9)
        m.go(0.0, 179.9); assertTrue(abs(m.sx(Mercator.x(-179.9)) - m.w / 2) < 25)
    }
    @Test fun every_satellite_tile_has_one_source() {
        val s = Sources.satellite(1_798_500_000)
        for (z in 4..8) for (x in 0 until (1 shl z)) { val u = s.url(z, x, 5); if (u.isEmpty()) assertTrue(z > 6) else assertTrue(u.startsWith("https://")) }
        assertTrue(s.url(5, 17, 11).contains("eumetsat")); assertTrue(s.url(5, 8, 12).contains("GOES-East")); assertTrue(s.url(5, 28, 12).contains("Himawari"))
    }
    @Test fun radar_timeline_is_ordered() {
        val past = Radar.parse(JSONObject(res("radar.json"))); assertEquals(13, past.size); val now = past.last().time + 400
        for (dwd in listOf(true, false)) { val t = Radar.timeline(past, now, dwd); assertTrue(t.zipWithNext().all { (a, b) -> a.time < b.time }); assertTrue(t.last().time - now > 40 * 3600); assertEquals(dwd, t.any { it.origin == "DWD" }) }
    }
    private fun grid(v: (Int, Int) -> Double): Grid { val p = (0 until Grid.N * Grid.N).map { i -> val a = v(i % Grid.N, i / Grid.N); JSONObject("""{"hourly":{"time":[0,3600],"temperature_2m":[$a,$a],"precipitation":[0,null],"wind_speed_10m":[10,10],"wind_direction_10m":[270,0],"pressure_msl":[$a,$a]}}""") }; return Grid.parse(p, .4, .3, .6, .5) }
    @Test fun grid_samples_and_smooths() {
        val g = grid { x, y -> x + 2.0 * y }; val f = g.fields["temp"]!![0]
        assertEquals(15f, g.sample(f, .5, .4), .01f); val s = g.smooth(f); assertEquals(0f, s[0], .001f); assertEquals(30f, s.last(), .001f); assertEquals(15f, s[30 * Grid.M + 30], .001f)
        // Westwind weht nach Osten, Nordwind nach unten
        assertTrue(g.fields["u"]!![0][5] > 9.9); assertTrue(g.fields["v"]!![1][5] > 9.9); assertEquals(1, g.index(3000)); assertTrue(g.covers(.45, .35, .55, .45)); assertFalse(g.covers(.35, .35, .55, .45))
    }
    @Test fun contour_lies_on_the_level() { val g = grid { x, _ -> x.toDouble() }; val c = Grid.contour(g.smooth(g.fields["temp"]!![0]), 5.02f); assertTrue(c.size >= 4 * 60); for (i in c.indices step 2) assertEquals(.502f, c[i], .004f) }
    @Test fun atlas() {
        val dir = File("src/main/assets"); val r = Atlas.read(DataInputStream(File(dir, "borders.bin").inputStream().buffered())); assertTrue(r.size > 1000); assertTrue(r.all { it.l >= 0 && it.r <= 1 })
        val c = File(dir, "cities.tsv").readLines().mapNotNull(Atlas::city); assertTrue(c.size > 7000); assertEquals("Wien", c.first { it.en == "Vienna" }.de); assertTrue(c.zipWithNext().all { (a, b) -> a.zoom <= b.zoom })
    }

    // Stürme
    @Test fun storm_list_and_track() {
        val l = Storms.parseList(JSONObject(res("gd.json"))); assertEquals(15, l.size); val s = l.first { it.id == "1001346" }; assertEquals("Murasu", s.name)
        val d = Storms.parseDetail(s, JSONObject(res("gdgeo.json"))); assertEquals(12, d.track.size); assertTrue(d.track.zipWithNext().all { (a, b) -> a.time < b.time })
        assertEquals(isoSec("2026-11-01T00:00:00Z"), d.track[0].time); assertEquals(86.6, d.track[0].lon, .05); assertEquals(listOf(0, 0, 0, 0, 0, 9, 9, 9, 9, 9, 0, -1), d.track.map { it.cat }); assertEquals(2, d.track.count { it.forecast }); assertTrue(d.cone.isNotEmpty()); assertTrue(d.track.last().forecast); assertEquals(isoSec("2026-11-03T06:00:00Z"), d.track[d.now].time)
    }
    @Test fun storm_archive() {
        val a = Storms.parseArchive(JSONArray(File("src/main/assets/storms.json").readText())); assertTrue(a.size > 60); val m = a.first { it.name == "Melissa" }; assertEquals(5, Storms.category(m.wind)); assertTrue(m.track.size > 20)
        assertEquals(a.size, a.map { it.id }.distinct().size); assertNotNull(Storms.motion(m, 5)); assertNull(Storms.motion(Storm("", "", m.track.take(1), false, 0.0), 0))
    }
    @Test fun distance() { assertEquals(1034.0, Storms.km(48.21, 16.37, 48.86, 2.35), 8.0); assertEquals(20015.0, Storms.km(0.0, 0.0, 0.0, 180.0), 5.0) }
    @Test fun changelogs_match() { val a = Changelog.parse(File("../../CHANGELOG.md").readText()); val b = Changelog.parse(File("../../CHANGELOG.en.md").readText()); assertEquals(a.map { Triple(it.version, it.points.size, it.fixes.size) }, b.map { Triple(it.version, it.points.size, it.fixes.size) }); assertEquals("0.1.0", a[0].version) }

    @Test fun test_messages_are_no_warnings() {
        fun f(event: String, status: String) = """{"properties":{"id":"$event","event":"$event","severity":"Severe","status":"$status","onset":"2026-12-28T18:00:00-05:00","ends":"2026-12-29T18:00:00-05:00"}}"""
        val w = Net.parseNws(org.json.JSONObject("""{"features":[${f("Test Message", "Actual")},${f("Flood Warning", "Test")},${f("Wind Advisory", "Actual")}]}"""))
        assertEquals(listOf("Wind Advisory"), w.list.map { it.title })
    }

    @Test fun shouting_names_become_readable() {
        assertEquals("Schwere Sturmböen", Net.calm("SCHWERE STURMBÖEN", true)); assertEquals("Schweres Gewitter mit Hagel", Net.calm("SCHWERES GEWITTER mit HAGEL", true))
        assertEquals("Severe gale-force gusts", Net.calm("SEVERE GALE-FORCE GUSTS", false))
    }

    @Test fun preloading_survives_an_empty_radar_list() {
        assertTrue(Radar.ahead(emptyList(), -1).isEmpty()); assertTrue(Radar.ahead(emptyList(), 0).isEmpty())
        val l = (0L..3L).map { Frame(it, Sources.dwd(it), "DWD") }
        assertEquals(listOf(l[3], l[0], l[1]).map { it.source }, Radar.ahead(l, 2)); assertEquals(3, Radar.ahead(l, -1).size)
    }

    private fun zoned(offset: Int, zone: String) = Forecast(f.now, f.hours, f.days, emptyList(), offset, 0.0, java.time.ZoneId.of(zone))
    @Test fun clock_change_keeps_times_and_days_right() {
        val spring = zoned(3600, "Europe/Vienna") // Abruf vor der Umstellung am 28.3.2027
        assertEquals("06:40", spring.hm(isoSec("2027-03-29T04:40:00Z"))); assertEquals("13:00", spring.hm(isoSec("2027-03-27T12:00:00Z")))
        val autumn = zoned(7200, "Europe/Vienna") // Tage zählt der Dienst weiter ab 22:00Z, auch nach dem 31.10.2027
        assertEquals(java.time.LocalDate.of(2027, 11, 2), autumn.day(isoSec("2027-11-01T22:00:00Z"))); assertEquals("15:00", autumn.hm(isoSec("2027-11-02T14:00:00Z")))
    }
    @Test fun every_minute_reads_exactly() { val u = Forecast(f.now, f.hours, f.days, emptyList(), 0, 0.0); for (m in 0L until 1440) assertEquals("%02d:%02d".format(m / 60, m % 60), u.hm(m * 60)) }
    @Test fun polar_day_and_night() {
        val u = Forecast(f.now, f.hours, f.days, emptyList(), 0, 0.0); fun d(a: Long, b: Long) = f.days[0].copy(sunrise = a, sunset = b)
        fun at(h: Double, x: Day) = u.sun(x).let { (a, b) -> arcOf(h, a, b) }
        val night = d(864000, 864000); val day = d(864000, 950400)
        for (h in listOf(0.0, 12.0, 22.0)) { assertFalse(at(h, night).second); assertTrue(at(h, day).second); assertTrue(at(h, day).first in 0.0..1.0 && at(h, night).first in 0.0..1.0) }
        assertEquals(1, u.sunText(night).size); assertEquals(1, u.sunText(day).size); assertEquals(listOf("06:00", "18:00"), u.sunText(d(864000 + 21600, 864000 + 64800))); assertEquals(listOf("–"), u.sunText(d(0, 0)))
        for (k in Kind.entries) assertEquals(Sky.palette(12.0, 0.0, 24.0, k)[0].toList(), Sky.palette(23.0, 0.0, 24.0, k)[0].toList())
    }
    @Test fun a_coming_warning_names_its_start() {
        val u = Forecast(f.now, f.hours, f.days, emptyList(), 0, 0.0); val now = 20 * 3600L; fun w(a: Long, b: Long) = Warning("x", "Sturm", 2, a, b, "", "")
        assertEquals("bis 22:00", u.span(w(0, 22 * 3600), now)); assertEquals("Fr 12:00 bis Fr 22:00", u.span(w(36 * 3600, 46 * 3600), now))
    }
}
