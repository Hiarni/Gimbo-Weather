package dev.hiarni.gimbo.weather

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.fail
import org.junit.Assert.assertSame
import org.junit.Assert.assertNotEquals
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
    @Test fun sums_belong_to_the_hour_before_their_stamp() {
        // Regen zwischen 14 und 15 Uhr steht beim Dienst unter 15 Uhr
        val o = JSONObject(res("fc.json")); val h = o.getJSONObject("hourly"); val n = h.getJSONArray("time").length()
        fun only(k: String, at: Int, v: Any, rest: Any) = h.put(k, JSONArray((0 until n).map { if (it == at) v else rest }))
        only("precipitation", 15, 1.5, 0.0); only("weather_code", 15, 63, 1); only("wind_gusts_10m", 15, 70.0, 10.0); only("precipitation_probability", 15, 90, 5)
        val q = o.getJSONObject("minutely_15"); val t = q.getJSONArray("time").getLong(4); q.put("precipitation", JSONArray((0 until 24).map { if (it == 4) .5 else 0.0 }))
        val x = Forecast.parse(o); val i = x.hours.indexOfFirst { it.rain > 0 }; assertEquals(h.getJSONArray("time").getLong(14), x.hours[i].time); assertEquals(63, x.hours[i].code); assertEquals(70.0, x.hours[i].gust, 0.0); assertEquals(90.0, x.hours[i].chance, 0.0); assertEquals(1, x.hours.count { it.rain > 0 || it.code == 63 || it.gust > 60 })
        assertEquals(t - 900, x.quarters.single { it.second > 0 }.first)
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
    @Test fun warnings_notify_once_and_are_withdrawn() {
        val h = 3600L; fun w(id: String, title: String, level: Int, from: Long, to: Long) = Warning(id, title, level, from, to, "", "")
        val a = w("a", "Wind", 2, 0, 10 * h); val (show, told, gone) = Notes.compare(listOf(a, w("b", "Schnee", 1, 0, 10 * h)), emptyList(), 2, "x", h)
        assertEquals(listOf(a), show.map { it.first }); assertTrue(gone.isEmpty()); val back = told.map { Notes.Told.of(it.toString())!! }; assertEquals(told.toString(), back.toString())
        // Fortgeschrieben mit neuer Kennung und etwas anderer Zeit: kein neuer Hinweis
        Notes.compare(listOf(w("a2", "Wind", 2, 0, 12 * h)), back, 2, "x", 2 * h).let { (s, k, g) -> assertTrue(s.isEmpty()); assertEquals(1, k.size); assertTrue(g.isEmpty()) }
        // Höhere Stufe und deutlich länger melden, unter derselben Nummer
        for (x in listOf(w("a3", "Wind", 3, 0, 10 * h), w("a4", "Wind", 2, 0, 14 * h))) Notes.compare(listOf(x), back, 2, "x", 2 * h).let { (s, k, g) -> assertEquals(show[0].second, s.single().second); assertEquals(1, k.size); assertTrue(g.isEmpty()) }
        // Aufgehoben oder abgelaufen: Hinweis weg. Ein späterer eigener Sturm zählt neu, auch an einem anderen Ort
        Notes.compare(emptyList(), back, 2, "x", 2 * h).let { (s, k, g) -> assertTrue(s.isEmpty() && k.isEmpty()); assertEquals(listOf(show[0].second), g) }
        Notes.compare(listOf(w("c", "Wind", 2, 40 * h, 50 * h)), back, 2, "x", 11 * h).let { (s, _, g) -> assertEquals(1, s.size); assertNotEquals(show[0].second, s[0].second); assertEquals(1, g.size) }
        assertNotEquals(show[0].second, Notes.compare(listOf(a), emptyList(), 2, "y", h).first[0].second); assertNull(Notes.Told.of("urn:alt"))
    }
    @Test fun the_right_service_answers() {
        fun p(lat: Double, lon: Double, c: String, gps: Boolean = true) = Place("gps", "x", lat, lon, c, "", gps)
        val none = Warnings(emptyList(), false); val some = Warnings(emptyList(), true)
        val davos = p(46.8, 9.83, "CH"); assertEquals(listOf(Net.Service.ZAMG, Net.Service.METEOALARM), Net.services(davos)); assertEquals(listOf(Net.Service.ZAMG, Net.Service.DWD), Net.services(p(48.14, 11.58, "DE")))
        // Lörrach: nächster größerer Ort ist Basel, zuständig ist der DWD. Umgekehrt ebenso
        assertEquals(listOf(Net.Service.DWD, Net.Service.METEOALARM), Net.services(p(47.61, 7.66, "CH"))); assertEquals(listOf(Net.Service.DWD, Net.Service.METEOALARM), Net.services(p(47.56, 7.7, "DE"))); assertEquals(listOf(Net.Service.DWD, Net.Service.METEOALARM), Net.services(Place("m47.61,7.66", "x", 47.61, 7.66, "CH")))
        assertEquals(listOf(Net.Service.ZAMG), Net.services(p(48.2, 16.37, "AT", false))); assertEquals(listOf(Net.Service.METEOALARM), Net.services(p(46.8, 9.83, "CH", false))); assertTrue(Net.services(p(35.0, 139.0, "JP")).isEmpty())
        assertSame(some, Net.warnings(davos) { if (it == Net.Service.ZAMG) throw Net.Http(404) else some }); val storm = Warnings(listOf(Warning("a", "Wind", 2, 0, 9, "", "")), true)
        assertSame(storm, Net.warnings(davos) { if (it == Net.Service.ZAMG) throw Net.Http(503) else storm })
        assertFalse(Net.warnings(davos) { throw Net.Http(404) }.covered)
        try { Net.warnings(davos) { if (it == Net.Service.ZAMG) throw Net.Http(503) else some }; fail() } catch (e: Net.Http) { assertEquals(503, e.code) }
    }
    @Test fun missing_times_are_not_1970() {
        val now = nowSec(); val b = Net.parseBright(JSONObject("""{"alerts":[{"id":1,"severity":"moderate","event_de":"frost","event_en":"frost","headline_de":"h","headline_en":"h","description_de":"d","description_en":"d","onset":null,"effective":"2026-12-28T10:00:00+00:00","expires":null}]}""")).list.single()
        assertEquals(isoSec("2026-12-28T10:00:00Z"), b.from); assertEquals(OPEN, b.to); assertEquals("bis auf Weiteres", f.span(b, now))
        val n = Net.parseNws(JSONObject("""{"features":[{"id":"a","properties":{"id":"a","event":"Wind Advisory","status":"Actual","severity":"Moderate","onset":null,"effective":"2026-12-28T10:00:00+00:00","ends":null,"expires":"2026-12-29T10:00:00+00:00"}}]}""")).list.single()
        assertEquals(isoSec("2026-12-28T10:00:00Z"), n.from); assertEquals(isoSec("2026-12-29T10:00:00Z"), n.to)
    }
    @Test fun a_report_belongs_to_its_coordinates() {
        val r = Report(f, null, null, 0, lat = 48.2, lon = 16.37); fun p(lat: Double) = Place("gps", "x", lat, 16.37, gps = true)
        assertTrue(r.of(p(48.2))); assertFalse(r.of(p(48.21))); assertTrue(r.near(p(48.21))); assertFalse(r.near(p(47.8))); assertFalse(Report(f, null, null, 0).near(p(48.2)))
        assertTrue(Store.stillGood(1000, 1000 + 3 * 3600 - 1)); assertFalse(Store.stillGood(1000, 1000 + 3 * 3600)); assertFalse(Store.stillGood(0, 1_800_000_000))
    }
    @Test fun every_place_is_watched() {
        val all = (1..12).map { Place("$it", "$it", it.toDouble(), 0.0, "AT") }; val (full, rest) = Jobs.split(all, all[9], listOf(all[10], all[0]))
        assertEquals(listOf(all[9], all[10], all[0]), full); assertEquals(all.toSet(), (full + rest).toSet()); assertEquals(12, full.size + rest.size)
        assertEquals(listOf(all[0]) to emptyList<Place>(), Jobs.split(all.take(1), all[0], listOf(all[0])))
    }
    @Test fun looks_less_often_only_when_it_surely_stays_dry() {
        fun hours(chance: Double = 5.0, rain: Double = 0.0, code: Int = 3) = (0..6).map { hour(it * 3600L, if (it == 2) rain else 0.0, if (it == 2) code else 3).copy(chance = if (it == 2) chance else 5.0) }
        fun q(wet: Int = -1, n: Int = 24) = (0 until n).map { it * 900L to if (it == wet) .1 else 0.0 }
        assertTrue(of(q(), hours()).calm(0)); assertFalse(of(q(), hours(chance = 20.0)).calm(0)); assertFalse(of(q(), hours(chance = Double.NaN)).calm(0)); assertFalse(of(q(), hours(rain = .2)).calm(0)); assertFalse(of(q(), hours(code = 95)).calm(0))
        assertFalse(of(q(wet = 11), hours()).calm(0)); assertTrue(of(q(wet = 13), hours()).calm(0)); assertFalse(of(q(wet = 13), hours()).calm(1800)) // rückt der Regen näher, wird wieder öfter nachgesehen
        assertFalse(of(q(n = 8), hours()).calm(0)); assertFalse(of(q(), hours()).calm(5 * 3600)) // Vorhersage reicht nicht weit genug
        val dry = of(q(), hours()); val wet = of(q(wet = 2), hours()); val rain = Settings(notifyRain = true)
        assertEquals(1500, Jobs.young(rain, dry, true, 0)); assertEquals(600, Jobs.young(rain, wet, true, 0)); assertEquals(600, Jobs.young(rain, null, true, 0)); assertEquals(600, Jobs.young(Settings(notifyShower = true), wet, true, 0))
        assertEquals(1500, Jobs.young(rain, wet, false, 0)); assertEquals(600, Jobs.young(Settings(notifyFlash = true), dry, true, 0)); assertEquals(3300, Jobs.young(rain.copy(every = 180), dry, true, 0)); assertEquals(600, Jobs.young(rain.copy(every = 15), dry, true, 0))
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
    private fun grid(v: (Int, Int) -> Double): Grid { val p = (0 until Grid.N * Grid.N).map { i -> val a = v(i % Grid.N, i / Grid.N); JSONObject("""{"hourly":{"time":[0,3600],"temperature_2m":[$a,$a],"precipitation":[null,2],"wind_speed_10m":[10,10],"wind_direction_10m":[270,0],"pressure_msl":[$a,$a]}}""") }; return Grid.parse(p, .4, .3, .6, .5) }
    @Test fun grid_samples_and_smooths() {
        val g = grid { x, y -> x + 2.0 * y }; val f = g.fields["temp"]!![0]
        assertEquals(2f, g.fields["rain"]!![0][0], 0f) // Regen der ersten Stunde steht beim Dienst unter der zweiten
        assertEquals(15f, g.sample(f, .5, .4), .01f); val s = g.smooth(f); assertEquals(0f, s[0], .001f); assertEquals(30f, s.last(), .001f); assertEquals(15f, s[30 * Grid.M + 30], .001f)
        // Westwind weht nach Osten, Nordwind nach unten
        assertTrue(g.fields["u"]!![0][5] > 9.9); assertTrue(g.fields["v"]!![1][5] > 9.9); assertEquals(1, g.index(3000)); assertTrue(g.covers(.45, .35, .55, .45)); assertFalse(g.covers(.35, .35, .55, .45))
    }
    /** Auf der Farbskala steht jede Temperatur unter der Farbe, die die Karte für sie zeichnet. */
    @Test fun temperature_scale_matches_the_map() { val s = Grid.tempScale; assertEquals(0f, s.first().first, 0f); assertEquals(1f, s.last().first, 0f)
        for (v in listOf(-30f, -20f, -5f, 0f, 4f, 9f, 12f, 22f, 38f)) { val at = Grid.tempAt(v); val i = s.indexOfLast { it.first <= at }.coerceAtMost(s.size - 2); val (p, a) = s[i]; val (q, b) = s[i + 1]; val c = Grid.tempColor(v)
            for (h in listOf(16, 8, 0)) assertEquals("$v", (a shr h and 255) + ((b shr h and 255) - (a shr h and 255)) * (at - p) / (q - p), (c shr h and 255).toFloat(), 1.5f) }
        assertEquals(listOf(-30f, 0f, 38f), Grid.tempMarks) }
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
    @Test fun changelogs_match() { val a = Changelog.parse(File("../../CHANGELOG.md").readText()); val b = Changelog.parse(File("../../CHANGELOG.en.md").readText()); assertEquals(a.map { Triple(it.version, it.points.size, it.fixes.size) }, b.map { Triple(it.version, it.points.size, it.fixes.size) }); assertEquals(BuildConfig.VERSION_NAME, a[0].version) }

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

    @Test fun a_new_dwd_run_is_loaded_again() {
        val now = 1_798_459_200L; fun ids(n: Long) = Radar.timeline(emptyList(), n, true).filter { it.source != null }.associate { it.time to it.source!!.id }
        val a = ids(now + 47); val b = ids(now + 47 + 5400); assertTrue(a.keys.all { it % 600 == 0L }); val both = a.keys intersect b.keys
        assertTrue(both.isNotEmpty()); for (t in both) assertNotEquals(a[t], b[t]); assertEquals(a, ids(now + 100))
    }
    @Test fun grid_values_reach_across_the_date_line() {
        val n = Grid.N; val row = FloatArray(n * n) { (it % n).toFloat() }; val g = Grid(-.1, .3, .1, .5, listOf(0L), emptyMap())
        assertEquals(g.sample(row, -.05, .4), g.sample(row, .95, .4), 1e-4f); assertEquals(g.sample(row, .05, .4), g.sample(row, 1.05, .4), 1e-4f); assertTrue(g.sample(row, .95, .4) < g.sample(row, .05, .4))
    }
    @Test fun only_own_backups_count() {
        assertTrue(Store.isBackup("""{"app":"Gimbo Weather","places":[]}""")); for (x in listOf("", "{", "{}", """{"app":"Gimbo Weather"}""", """{"app":"Andere","places":[]}""")) assertFalse(Store.isBackup(x))
    }
    @Test fun a_replaced_backup_is_never_lost() {
        val files = mutableMapOf<String, String>(); fun b(n: Int) = """{"app":"Gimbo Weather","places":[],"n":$n}"""
        val now = "Gimbo-Weather-Sicherung.json"
        fun go(n: Int, replaced: String? = null) = Store.rotate(b(n), replaced, "2026-12-29", files::get) { k, v -> files[k] = v }
        files[now] = b(0); go(1, b(0)); assertEquals(b(1), files[now]); for (n in 2..5) go(n)
        assertTrue(b(0) in files.values); assertEquals(b(5), files[now]); assertTrue(b(4) in files.values); assertEquals(3, files.size)
        go(5); assertTrue(b(4) in files.values) // unverändert: die vorige Fassung bleibt
        // Scheitert schon die Kopie, bleibt die Sicherung unberührt
        try { Store.rotate(b(6), null, "", files::get) { k, _ -> if (k != now) error("voll") else files.remove(now) }; fail() } catch (e: IllegalStateException) { assertEquals(b(5), files[now]) }
    }
    @Test fun a_backup_with_many_more_places_stays() {
        val files = mutableMapOf<String, String>(); fun b(ids: IntRange, lat: Double = 48.0) = org.json.JSONObject().put("app", "Gimbo Weather").put("places", org.json.JSONArray(ids.map { Place("p$it", "O$it", lat, 16.0).json() })).toString()
        fun go(text: String, day: String) = Store.rotate(text, null, day, files::get) { k, v -> files[k] = v }
        go(b(1..8), "1"); go(b(1..1), "2"); go(b(1..1, 47.0), "3"); go(b(1..1, 46.0), "4"); assertTrue("acht Orte bleiben auffindbar", b(1..8) in files.values); assertEquals(3, files.size)
        assertFalse("ein Ort weniger ist kein Verlust", Store.lost(b(1..8), b(1..7))); assertFalse(Store.lost(b(1..1), b(2..2))); assertTrue(Store.lost(b(1..4), b(5..9)))
    }
    @Test fun two_phones_may_share_a_backup_folder() {
        val files = mutableMapOf<String, String>(); val last = mutableMapOf<String, String>(); var day = 0
        fun b(ids: IntRange, n: Int) = org.json.JSONObject().put("app", "Gimbo Weather").put("n", n).put("places", org.json.JSONArray(ids.map { Place("p$it", "O$it", 48.0, 16.0).json() })).toString()
        fun go(phone: String, text: String) { Store.rotate(text, null, "${day++}", files::get, { last[phone].let { l -> l == null || l == it } }) { k, v -> files[k] = v }; last[phone] = text }
        repeat(10) { go("a", b(1..4, it)); go("b", b(11..14, it)) }
        assertTrue("höchstens einmal je Handy, nicht täglich: ${files.keys}", files.size <= 4); val before = files.size
        go("a", b(1..1, 99)); go("b", b(11..14, 99)); go("a", b(1..1, 100)); go("b", b(11..14, 100))
        assertTrue("die vier Orte des ersten Handys bleiben auffindbar", b(1..4, 9) in files.values); assertEquals(before + 1, files.size)
    }
    @Test fun parts_of_one_storm_keep_their_own_notes() {
        val h = 3600L; fun w(n: String, level: Int, a: Long, b: Long) = Warning(n, "Wind", level, a * h, b * h, "", "")
        val parts = listOf(w("1", 2, 12, 18), w("2", 3, 18, 20), w("3", 2, 20, 24)); val (show, told, _) = Notes.compare(parts, emptyList(), 2, "x", 11 * h)
        assertEquals(3, show.map { it.second }.toSet().size); assertEquals(3, told.size)
        // Neue Kennungen, kleine Verschiebung: Ruhe. Abschnitt vorbei: nur sein Hinweis geht
        val later = listOf(w("4", 2, 12, 18), w("5", 3, 18, 21), w("6", 2, 21, 24)); Notes.compare(later, told, 2, "x", 12 * h).let { (s, k, g) -> assertTrue(s.isEmpty() && g.isEmpty()); assertEquals(3, k.size) }
        Notes.compare(later.drop(1), told, 2, "x", 19 * h).let { (s, k, g) -> assertTrue(s.isEmpty()); assertEquals(2, k.size); assertEquals(listOf(show[0].second), g) }
        // Zwei gleichzeitig mit gleichem Beginn, und eine ohne Ende bleibt still
        assertEquals(2, Notes.compare(listOf(w("7", 2, 1, 5), w("8", 2, 1, 9)), emptyList(), 2, "x", h).first.map { it.second }.toSet().size)
        val open = listOf(Warning("o", "Frost", 2, 0, OPEN, "", "")); val t = Notes.compare(open, emptyList(), 2, "x", h).second; assertTrue(Notes.compare(open, t, 2, "x", 9 * h).first.isEmpty())
    }
    @Test fun hours_follow_the_phone() {
        try { Hours.full = false; val u = Forecast(f.now, f.hours, f.days, emptyList(), 0, 0.0)
            assertEquals(listOf("12:00 AM", "9:05 AM", "12:00 PM", "3:05 PM", "11:59 PM"), listOf(0L, 545, 720, 905, 1439).map { u.hm(it * 60).replace('\u00A0', ' ') }); assertEquals(listOf("12 AM", "11 AM", "12 PM", "10 PM"), listOf(0, 11, 12, 22).map { Hours.short(it).replace('\u00A0', ' ') })
            assertEquals("3:05 PM", stamp(905 * 60, 0, 0).replace('\u00A0', ' '))
        } finally { Hours.full = true }
        assertEquals("15:05", stamp(905 * 60, 0, 0)); assertEquals("03", Hours.short(3))
    }
    @Test fun widgets_wake_right_after_midnight() {
        fun wait(s: String) = Jobs.untilTomorrow(java.time.ZonedDateTime.parse(s)) / 1000
        assertEquals(65L, wait("2026-12-29T23:59:00+01:00[Europe/Vienna]")); assertEquals(86405L, wait("2026-12-29T00:00:00+01:00[Europe/Vienna]"))
        assertEquals(23 * 3600 + 5L, wait("2027-03-28T00:00:00+01:00[Europe/Vienna]")) // Tag der Zeitumstellung
    }
    @Test fun places_are_found_by_their_german_name() {
        fun hit(id: Int, name: String, people: Long) = Net.Hit(Place("$id", name, 0.0, 0.0, "", ""), people)
        val own = listOf(hit(1, "Wien, Missouri", 0), hit(2, "Wiene", 520)); val german = listOf(hit(3, "Wien", 1_691_468), hit(1, "Wien", 0), hit(4, "Wienau", 65))
        assertEquals(listOf("3", "1", "2", "4"), Net.merge(own, german).map { it.place.id })
        assertEquals(listOf("3", "1", "4"), Net.merge(emptyList(), german).map { it.place.id }) // Kopenhagen: englisch gar kein Treffer
        assertEquals(own, Net.merge(own, emptyList()))
        assertEquals(listOf("de"), Net.languages("de")); assertEquals(listOf("en", "de"), Net.languages("en")); assertEquals(listOf("en", "de", "fr"), Net.languages("fr"))
    }
    @Test fun light_snow_falls_in_flakes() {
        val base = (0..30).map { hour(it * 3600L) }; fun with(code: Int, vararg at: Int) = of((0..23).map { it * 900L to 0.0 }, base.mapIndexed { i, h -> if (i in at) h.copy(code = code) else h })
        assertEquals("Höchstens ein paar Flocken", with(71, 3, 4).rainText(100)); assertEquals("Höchstens ein paar Tropfen", with(61, 3).rainText(100))
    }
    @Test fun storm_track_stays_in_one_world() {
        val world = 1000.0
        assertEquals(-20f, Storms.sameWorld(10f, 980f, world), .01f); assertEquals(1010f, Storms.sameWorld(990f, 10f, world), .01f); assertEquals(300f, Storms.sameWorld(250f, 300f, world), 0f)
        assertEquals(5020f, Storms.sameWorld(5000f, 20f, world), .01f)
    }
    @Test fun storm_photo_shows_its_own_date() {
        val now = isoSec("2026-09-10T15:00:00Z")
        assertEquals("2026-09-09", Storms.photoDay(now - 3600, now).toString()); assertEquals("2026-09-04", Storms.photoDay(isoSec("2026-09-04T18:00:00Z"), now).toString())
    }
}
