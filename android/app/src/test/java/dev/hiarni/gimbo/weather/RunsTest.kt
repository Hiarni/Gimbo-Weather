package dev.hiarni.gimbo.weather

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

/** Zuverlässigkeit, Nachtruhe und Karte für unterwegs. */
class RunsTest {
    private val now = 1_798_545_600L // 29.12.2026, 12:00 UTC
    private val hour = { t: Long -> (t / 3600 % 24).toInt() }
    private fun runs(vararg minutesAgo: Int, every: Int = 30) = minutesAgo.sortedDescending().map { Runs.Mark(now - it * 60L, every, true) }
    private fun each(step: Int, from: Int = 1500, to: Int = 0) = (from downTo to step step).toList().toIntArray()

    @Test fun punctual_runs_are_all_fine() { for (e in listOf(15, 30, 60, 180)) { val s = Runs.slots(runs(*each(e), every = e), now, 0, hour = hour); assertEquals(48, s.size); assertTrue("$e", s.all { it == Runs.Slot.OK }) } }
    @Test fun android_may_shift_by_half_a_period() { val s = Runs.slots(runs(*each(45)), now, 0, hour = hour); assertTrue(s.all { it == Runs.Slot.OK }) }
    @Test fun a_gap_by_day_is_late_and_by_night_sleep() {
        val day = Runs.slots(runs(*each(30, 1500, 240)), now, 0, hour = hour) // seit 8 Uhr kein Lauf
        assertEquals(7, day.count { it == Runs.Slot.LATE }); assertEquals(Runs.Slot.LATE, day.last()); assertEquals(0, day.count { it == Runs.Slot.SLEEP })
        val night = Runs.slots(runs(*each(30, 1500, 780), *each(30, 330, 0)), now, 0, hour = hour) // 23:00 bis 6:30
        assertEquals(0, night.count { it == Runs.Slot.LATE }); assertTrue(night.count { it == Runs.Slot.SLEEP } >= 10) }
    @Test fun nothing_known_and_nothing_planned_is_no_reproach() {
        assertTrue(Runs.slots(emptyList(), now, 0, hour = hour).all { it == Runs.Slot.NONE })
        assertTrue(Runs.slots(listOf(Runs.Mark(now - 90_000, 0, false)), now, 0, hour = hour).all { it == Runs.Slot.NONE })
        val fresh = Runs.slots(runs(60, 30, 0), now, 0, hour = hour); assertEquals(45, fresh.count { it == Runs.Slot.NONE }) }
    @Test fun switched_off_phone_does_not_count() { val s = Runs.slots(runs(*each(30, 1500, 300), 10), now, now - 20 * 60, hour = hour)
        assertEquals(0, s.count { it == Runs.Slot.LATE }); assertTrue(s.count { it == Runs.Slot.NONE } >= 8) }
    @Test fun a_restart_excuses_only_its_own_gap() { val s = Runs.slots(runs(*each(30, 1500, 240), *each(30, 60, 0)), now, now - 30 * 60, hour = hour)
        assertTrue(s.count { it == Runs.Slot.LATE } >= 4); assertEquals(0, s.count { it == Runs.Slot.NONE }) }
    @Test fun marks_survive_and_stay_short() { var l = emptyList<Runs.Mark>(); for (i in 0..400) l = Runs.add(l, Runs.Mark(now + i * 900L, 15, i % 2 == 0))
        assertTrue(l.size in 97..99); assertTrue(l.first().time < l.last().time - 86400); assertEquals(Runs.text(l), Runs.text(Runs.parse(Runs.text(l)))); assertEquals(1, Runs.parse("x;5:3;7:15:1;").size)
        assertEquals(listOf(now), Runs.add(l, Runs.Mark(now, 15, true)).map { it.time }.distinct()) } // Uhr zurückgestellt

    private val night = Settings(night = true, notifyRain = true, notifyFlash = true, notifyAurora = true, notifyMorning = true, notifyWarn = true)
    @Test fun night_spans_midnight_and_ends_early_for_loading() {
        for ((m, on) in listOf(21 * 60 + 59 to false, 22 * 60 to true, 0 to true, 359 to true, 360 to false)) assertEquals("$m", on, night.asleep(m))
        assertTrue(night.asleep(329, 30)); assertFalse(night.asleep(330, 30)); assertFalse(night.copy(night = false).asleep(0))
        val late = night.copy(nightFrom = 0); assertFalse(late.asleep(23 * 60)); assertTrue(late.asleep(0)); assertFalse(late.asleep(360)) }
    @Test fun night_keeps_warnings_and_what_was_chosen() { val n = night.night(); assertTrue(n.notifyWarn && n.notifyAurora); assertFalse(n.notifyRain || n.notifyFlash || n.notifyMorning)
        assertTrue(night.copy(nightKeep = listOf("rain")).night().notifyRain); assertFalse(night.copy(notifyAurora = false).night().notifyAurora) }
    @Test fun night_runs_less_often() { fun t(s: Settings, q: Boolean) = Jobs.takt(s, false, q)
        assertEquals(15, t(night, false)); assertEquals(30, t(night, true)); assertEquals(60, t(night.copy(notifyWarn = false), true)); assertEquals(30, t(night.copy(nightKeep = emptyList()), true)); assertEquals(15, t(night.copy(nightKeep = listOf("flash")), true))
        val none = Settings(notifyWarn = false, updates = "off"); assertEquals(0, t(none, true)); assertEquals(0, t(none, false)); assertEquals(30, t(none.copy(trip = true), false)); assertEquals(180, t(none.copy(trip = true), true))
        assertEquals(30, Jobs.takt(none, true, false)); assertEquals(180, Jobs.takt(none, true, true)) // nur Widgets
        assertEquals(60, t(none.copy(notifyMorning = true, every = 180), false)); assertEquals(180, t(none.copy(backupUri = "x", every = 180), false)) }
    @Test fun only_the_chosen_notices_come_at_night() { val all = Settings(night = true, notifyWarn = true, notifyStorm = true, notifyRain = true, notifyShower = true, notifyFlash = true, notifyAurora = true, notifyGolden = true, notifyMorning = true, notifyFrost = true, notifyHeat = true, notifyPollen = true, nightKeep = emptyList())
        val rest = Settings(night = true, notifyWarn = true, notifyStorm = true, nightKeep = emptyList()); assertEquals(rest, all.at(23 * 60)); assertEquals(all, all.at(12 * 60)); assertEquals(rest, all.at(359)); assertEquals(all, all.at(360))
        assertEquals(rest.copy(notifyRain = true, notifyShower = true, nightKeep = listOf("rain")), all.copy(nightKeep = listOf("rain")).at(0)) }
    @Test fun work_is_due_with_some_slack() { assertTrue(Jobs.due(0, now, 60)); assertFalse(Jobs.due(now - 3299, now, 60)); assertTrue(Jobs.due(now - 3300, now, 60)); assertTrue(Jobs.due(now + 10, now, 60)) }
    @Test fun the_weightiest_cause_is_named() { fun c(idle: Boolean = false, battery: Boolean = false, mute: Boolean = false, killed: Boolean = false, saver: Boolean = false, data: Boolean = false, late: Int = 0): Runs.Cause? { return Runs.cause(idle, battery, mute, killed, saver, data, late) }
        assertEquals(Runs.Cause.BATTERY, c(battery = true, mute = true, late = 9)); assertEquals(Runs.Cause.NOTES, c(mute = true, saver = true)); assertEquals(Runs.Cause.SAVER, c(saver = true, data = true)); assertEquals(Runs.Cause.DATA, c(data = true))
        assertEquals(Runs.Cause.BATTERY, c(battery = true, killed = true)); assertEquals(Runs.Cause.NOTES, c(mute = true, killed = true)); assertEquals(Runs.Cause.KILLED, c(killed = true, saver = true, late = 9))
        assertNull(c(idle = true, saver = true, late = 9)); assertNull(c(late = 3)); assertEquals(Runs.Cause.UNKNOWN, c(late = 4)) }
    @Test fun dawn_comes_before_getting_up() { val z = ZoneId.of("Europe/Vienna"); fun at(h: Int, m: Int) = ZonedDateTime.of(2026, 12, 29, h, m, 0, 0, z)
        assertEquals((7 * 60 + 35) * 60_000L, Jobs.untilDawn(at(22, 0), 6)); assertEquals(5 * 60_000L, Jobs.untilDawn(at(5, 30), 6)); assertEquals(24 * 3600_000L, Jobs.untilDawn(at(5, 35), 6)) }
    @Test fun night_settings_survive() { val s = night.copy(nightFrom = 23, nightTo = 7, nightKeep = listOf("rain", "flash"), trip = true); assertEquals(s, Settings.of(JSONObject(s.json().toString())))
        assertEquals(emptyList<String>(), Settings.of(JSONObject(night.copy(nightKeep = emptyList()).json().toString())).nightKeep)
        val odd = Settings.of(JSONObject("""{"nightFrom":12,"nightTo":99,"nightKeep":["x"]}""")); assertEquals(22, odd.nightFrom); assertEquals(6, odd.nightTo); assertFalse(odd.night || odd.trip) }

    @Test fun trip_is_due_once_every_morning() { val z = ZoneId.of("Europe/Vienna"); fun at(d: Int, h: Int, m: Int = 0) = ZonedDateTime.of(2026, 12, d, h, m, 0, 0, z)
        val pack = at(28, 14).toEpochSecond(); assertFalse(Pocket.due(pack, at(29, 2), 6)); assertFalse(Pocket.due(pack, at(29, 5, 29), 6)); assertTrue(Pocket.due(pack, at(29, 5, 30), 6))
        assertFalse(Pocket.due(at(29, 5, 40).toEpochSecond(), at(29, 23), 6)); assertTrue(Pocket.due(0, at(29, 12), 6)); assertTrue(Pocket.due(at(31, 12).toEpochSecond(), at(29, 12), 6)) } // Uhr war vorgestellt
    private fun pack(at: Long) = Pocket.box(47.26, 11.39).let { b -> Pocket.Pack("Innsbruck", 47.26, 11.39, at, Grid(b[0], b[1], b[2], b[3], listOf(now, now + 3600), emptyMap())) }
    @Test fun trip_belongs_to_a_place_that_may_wobble() { val p = { lat: Double, lon: Double -> Place("gps", "x", lat, lon) }; assertTrue(pack(now).of(p(47.27, 11.38))); assertFalse(pack(now).of(p(48.21, 16.37))); assertFalse(pack(now).of(p(47.26, 11.6))); assertFalse(pack(now).of(p(47.45, 11.39))) }
    @Test fun trip_goes_with_its_place() { val k = pack(now); val here = Place("1", "Innsbruck", 47.26, 11.39); val vienna = Place("2", "Wien", 48.21, 16.37); val me = Place("gps", "Bei Innsbruck", 47.27, 11.38, gps = true); val away = me.copy(lat = 46.6, lon = 14.3)
        assertTrue(k.orphan(listOf(here, vienna), listOf(vienna))); assertTrue(k.orphan(listOf(away, here), listOf(away))); assertTrue(k.orphan(listOf(me, vienna), listOf(vienna))); assertTrue(k.orphan(listOf(here), emptyList()))
        assertFalse(k.orphan(listOf(me, vienna), listOf(away, vienna))); assertFalse(k.orphan(listOf(here, vienna), listOf(here))); assertFalse(k.orphan(listOf(me, here), listOf(here))) }
    @Test fun trip_loads_by_itself_only_on_wifi() { assertTrue(Pocket.may(true, false, 0, now)); assertFalse(Pocket.may(true, true, 0, now)); assertFalse(Pocket.may(false, false, 0, now)); assertFalse(Pocket.may(true, false, now - 3299, now)); assertTrue(Pocket.may(true, false, now - 3300, now)) }
    @Test fun saved_tiles_are_the_ones_the_map_asks_for() { fun same(s: TileSource, z: IntRange) { val o = s.only(z); assertEquals(s.id, o.id); assertEquals(z.first, o.minZ); assertEquals(z.last, o.maxZ); assertEquals(s.url(6, 33, 22), o.url(6, 33, 22)) }
        same(Sources.radar("https://x", "/p"), Pocket.RAIN); same(Sources.dwd(now, now), Pocket.RAIN); same(Sources.satellite(now), Pocket.SAT) }
    @Test fun nothing_is_reported_after_the_time_is_up() { val open = java.util.concurrent.CountDownLatch(1); val steps = java.util.concurrent.atomic.AtomicInteger(); val left = java.util.concurrent.CountDownLatch(2)
        // Zwei hängen und lassen sich nicht abbrechen, wie ein Abruf ohne Antwort
        val ok = Tiles.each(listOf(1, 2, 3, 4, 5), 300, { steps.incrementAndGet() }) { n -> if (n > 3) { while (true) try { open.await(); break } catch (_: InterruptedException) { }; left.countDown() } else if (n == 3) error("kaputt") }
        assertEquals(2, ok); assertEquals(3, steps.get()); open.countDown(); assertTrue(left.await(5, java.util.concurrent.TimeUnit.SECONDS)); Thread.sleep(100); assertEquals(3, steps.get()) }
    @Test fun trip_fills_what_the_newer_map_lacks() { val k = pack(now); val x = Mercator.x(11.39); val y = Mercator.y(47.26); val vx = Mercator.x(16.37); val vy = Mercator.y(48.21)
        val vienna = Grid(vx - .001, vy - .001, vx + .001, vy + .001, listOf(now), emptyMap()); val here = Grid(x - .001, y - .001, x + .001, y + .001, listOf(now), emptyMap())
        assertTrue(k.beats(null, 0, vx, vy)); assertTrue(k.beats(vienna, now + 3600, x, y)); assertFalse(k.beats(here, now + 3600, x, y)); assertTrue(k.beats(here, now - 3600, x, y)); assertFalse(k.beats(vienna, now - 3600, vx, vy)) }
    @Test fun trip_box_and_tiles() { val b = Pocket.box(47.26, 11.39); val km = (b[2] - b[0]) * 40075 * Math.cos(Math.toRadians(47.26)); assertEquals(500.0, km, 1.0); assertTrue(Pocket.tiles(b, 5).size in 1..4); assertTrue(Pocket.tiles(b, 6).size in 4..9)
        val east = Pocket.tiles(Pocket.box(-17.0, 179.9), 6); assertTrue(east.all { it[1] in 0..63 }); assertTrue(east.any { it[1] == 63 } && east.any { it[1] == 0 }); assertTrue(Pocket.tiles(Pocket.box(89.0, 0.0), 5).all { it[2] in 0..31 }) }
    @Test fun trip_pack_survives() { val t = (0..48).map { now + it * 3600L }; val f = listOf("temp", "rain", "press", "u", "v").withIndex().associate { (n, k) -> k to Array(49) { h -> FloatArray(121) { n * 1000f + h + it / 121f } } }
        val p = Pocket.Pack("Innsbruck", 47.26, 11.39, now, Grid(.1, .2, .3, .4, t, f), now - 60, """{"host":"https://x","radar":{"past":[{"time":5,"path":"/a"}]}}""", true); val q = Pocket.decode(Pocket.encode(p))
        assertEquals(p.name, q.name); assertEquals(listOf(47.26, 11.39, .1, .2, .3), listOf(q.lat, q.lon, q.grid.x0, q.grid.y0, q.grid.x1)); assertEquals(p.radar, q.radar); assertEquals(p.at, q.at); assertEquals(p.radarAt, q.radarAt); assertTrue(q.dwd); assertEquals(t, q.grid.times); assertEquals(.4, q.grid.y1, 0.0); assertEquals(1, q.past.size)
        for (k in f.keys) for (h in 0..48) assertArrayEquals(f[k]!![h], q.grid.fields[k]!![h], 0f)
        assertTrue(runCatching { Pocket.decode(byteArrayOf(1, 2, 3)) }.isFailure)
        val good = Pocket.encode(p); assertTrue(runCatching { Pocket.decode(good.copyOf(good.size / 2)) }.isFailure)
        val plain = java.util.zip.GZIPInputStream(good.inputStream()).readBytes().also { it[3] = 2 }; val b = java.io.ByteArrayOutputStream(); java.util.zip.GZIPOutputStream(b).use { it.write(plain) }; assertTrue(runCatching { Pocket.decode(b.toByteArray()) }.isFailure) // fremder Aufbau
        // Unbrauchbares gar nicht erst speichern
        fun bad(times: List<Long>, radar: String) = runCatching { Pocket.encode(Pocket.Pack("x", 1.0, 1.0, now, Grid(.1, .2, .3, .4, times, f), 0, radar)) }.isFailure
        assertTrue(bad(emptyList(), "")); assertTrue(bad(t, "x".repeat(60_000))) }
    @Test fun saved_radar_keeps_its_names() { val past = (12 downTo 0).map { Frame(now - it * 600L, Sources.radar("https://x", "/$it"), "RainViewer") }; val later = now + 3000
        fun ids(l: List<Frame>) = l.filter { it.origin == "DWD" }.associate { it.time to it.source!!.id }
        val saved = ids(Radar.timeline(past, now, true)); val used = ids(Radar.timeline(past, later, true, now))
        assertTrue(used.size >= 5); for ((t, id) in used) assertEquals(saved[t], id) }
    @Test fun saved_values_at_a_spot() { val b = Pocket.box(47.26, 11.39); fun all(v: Double) = Array(3) { h -> FloatArray(121) { (v + h).toFloat() } }
        // Westwind mit 20 km/h: u zeigt nach Osten
        val g = Grid(b[0], b[1], b[2], b[3], listOf(now, now + 3600, now + 7200), mapOf("temp" to all(5.0), "rain" to all(.0), "press" to all(1010.0), "u" to Array(3) { FloatArray(121) { 20f } }, "v" to Array(3) { FloatArray(121) }))
        val p = g.at(47.0, 11.0, now + 3700)!!; assertEquals(6.0, p.temp, .01); assertEquals(1.0, p.rain, .01); assertEquals(20.0, p.wind, .01); assertEquals(270.0, p.dir, .01); assertNull(g.at(52.5, 13.4, now))
        assertEquals(7.0, g.at(47.0, 11.0, now + 10_799)!!.temp, .01); assertNull(g.at(47.0, 11.0, now + 10_800)) // hinter dem Ende
        fun dir(v: Float) = Grid(b[0], b[1], b[2], b[3], g.times, g.fields + ("u" to Array(3) { FloatArray(121) }) + ("v" to Array(3) { FloatArray(121) { v } })).at(47.0, 11.0, now)!!.dir
        assertEquals(0.0, dir(20f) % 360, .01); assertEquals(180.0, dir(-20f), .01) }
    @Test fun map_without_any_picture_starts_now() { val t = Radar.timeline(emptyList(), now + 1500, false); assertEquals(now, t.first().time); assertTrue(t.all { it.source == null }) }

    private fun ago(from: Int, to: Int, kill: Boolean = false) = Runs.Gap(now - from * 60L, now - to * 60L, kill)
    private fun plan(minutesAgo: Int, every: Int = 30) = Runs.Mark(now - minutesAgo * 60L, every, false)

    @Test fun planning_again_is_not_a_run() { val old = runs(*each(30, 1500, 300))
        val s = Runs.slots(old + plan(0), now, 0, hour = hour); assertEquals(Runs.Slot.LATE, s.last()); assertEquals(9, s.count { it == Runs.Slot.LATE })
        // Danach offen, bis wirklich einer kommt, auch nach zweimal Planen
        val open = Runs.slots(old + plan(70, 60) + plan(40), now, 0, hour = hour); assertEquals(Runs.Slot.NONE, open.last()); assertEquals(Runs.Slot.LATE, open[45])
        assertEquals(Runs.Slot.OK, Runs.slots(old + plan(40) + runs(5), now, 0, hour = hour).last())
        assertEquals(Runs.Slot.NONE, Runs.slots(old, now, now - 20 * 60, hour = hour).last()) // eben erst eingeschaltet
        // Bleibt auch danach alles aus, ist es wieder zu spät
        assertEquals(Runs.Slot.LATE, Runs.slots(old + plan(120), now, 0, hour = hour).last())
        // Ein neuer Takt ohne Lücke davor und frisch Eingeschaltetes gelten wie bisher
        assertTrue(Runs.slots(runs(*each(30, 1500, 30)) + plan(10, 180), now, 0, hour = hour).all { it == Runs.Slot.OK })
        assertEquals(Runs.Slot.OK, Runs.slots(old + plan(290, 0) + plan(20), now, 0, hour = hour).last()) }

    @Test fun hours_offline_are_not_late() { val l = runs(*each(30, 1500, 480), *each(30, 30, 0))
        val s = Runs.slots(l, now, 0, listOf(ago(470, 40)), hour); assertEquals(0, s.count { it == Runs.Slot.LATE }); assertTrue(s.count { it == Runs.Slot.OFF } >= 13); assertEquals(Runs.Slot.OK, s.last())
        assertEquals(0, Runs.slots(l, now, 0, listOf(ago(470, 455), ago(300, 290)), hour).count { it == Runs.Slot.OFF }) // kurz weg erklärt keine Lücke
        assertEquals(s.size, Runs.slots(runs(*each(30)), now, 0, listOf(ago(1400, 0)), hour).count { it == Runs.Slot.OK }) } // ein Lauf zählt immer

    @Test fun a_stopped_app_is_named_even_at_night() { val l = runs(*each(30, 1500, 780)) + plan(0)
        val s = Runs.slots(l, now, 0, listOf(ago(778, 0, true), ago(700, 600)), hour); assertEquals(0, s.count { it in listOf(Runs.Slot.SLEEP, Runs.Slot.LATE, Runs.Slot.OFF) }); assertTrue(s.count { it == Runs.Slot.KILL } >= 24)
        assertEquals(0, Runs.slots(runs(*each(30)), now, 0, listOf(ago(20, 18, true)), hour).count { it == Runs.Slot.KILL }) } // gleich wieder geöffnet

    @Test fun a_restart_does_not_hide_a_stopped_app() { val l = runs(*each(30, 1500, 360)) + plan(0); val gap = ago(350, 0, true)
        val s = Runs.slots(l, now, now - 600, listOf(gap), hour); assertTrue(s.count { it == Runs.Slot.KILL } >= 9); assertNotEquals(Runs.Slot.OK, s.last())
        // Uhrzeit unbekannt: war das Handy aus, kann es auch daran liegen
        assertEquals(0, Runs.slots(l, now, now - 600, listOf(Runs.Gap(gap.from, gap.to, true, false)), hour).count { it == Runs.Slot.KILL }) }

    @Test fun only_a_real_stop_gives_the_time() { val t = now - 9000
        assertEquals(t + 50, Runs.stopped(listOf(t + 90 to "remove task", t + 80 to "kill background", t + 70 to "stop x due to installPackageLI", t + 50 to "[FORCE STOP] stop x due to from pid 1", t + 10 to "stop x"), t, now))
        assertNull(Runs.stopped(listOf(t - 1 to "stop x", now + 5 to "stop x", t + 5 to ""), t, now)); assertNull(Runs.stopped(emptyList(), t, now)) }

    @Test fun savings_start_the_trust_anew() { assertEquals(0, Runs.since(false, now - 500, now)); assertEquals(now, Runs.since(true, 0, now)); assertEquals(now - 500, Runs.since(true, now - 500, now)); assertEquals(now, Runs.since(true, now + 500, now)) }

    @Test fun the_text_names_what_the_strip_shows() { fun o(vararg g: Runs.Gap) = Runs.outage(g.toList(), now)?.let { (now - it.from) / 60 to (now - it.to) / 60 }
        assertEquals(420L to 180L, o(ago(2580, 1500), ago(420, 180))) // der längere ist über einen Tag her
        assertEquals(400L to 180L, o(ago(1900, 1430), ago(400, 180))) // ragt nur noch zehn Minuten herein
        assertEquals(180L to 0L, o(ago(660, 300), ago(180, 0))); assertEquals(660L to 300L, o(ago(660, 300), ago(5, 0))) // gerade offline, aber erst seit Kurzem
        assertEquals(300L to 100L, o(ago(300, 200), ago(195, 100))); assertNull(o(ago(300, 200, true)))
        val l = runs(*each(30, 1500, 1200), *each(30, 900, 600), *each(30, 200, 0)); val a = ago(1190, 905, true); val b = ago(590, 205, true); val late = ago(20, 18, true)
        val s = Runs.slots(l, now, 0, listOf(a, b, late), hour); assertEquals(b, Runs.killed(listOf(a, b, late), s, now)); assertNull(Runs.killed(listOf(a), List(48) { Runs.Slot.OK }, now)) }

    @Test fun the_history_of_android_becomes_spans() { val t = now - 9000
        val g = Runs.offline(listOf(t to false, t + 600 to true, t + 4000 to false, t + 5000 to true, t + 5030 to false, t + 8000 to true), now)
        assertEquals(listOf(t + 600 to t + 4000, t + 8000 to now), g.map { it.from to it.to }); assertTrue(Runs.offline(emptyList(), now).isEmpty())
        // Davor kann auch ein Sparmodus das Netz gesperrt haben
        assertEquals(listOf(t + 3000 to t + 4000), Runs.offline(listOf(t to true, t + 1000 to false, t + 2000 to true, t + 4000 to false), now, t + 3000).map { it.from to it.to }) }

    @Test fun gaps_join_age_and_survive() { val a = Runs.join(listOf(ago(300, 200), ago(2000, 1500)), listOf(ago(250, 100), ago(90, 80, true), ago(-10, -20)), now)
        assertEquals(listOf(now - 18000 to now - 6000, now - 5400 to now - 4800), a.map { it.from to it.to }); assertEquals(listOf(false, true), a.map { it.kill })
        assertEquals(Runs.gapText(a), Runs.gapText(Runs.gaps(Runs.gapText(a)))); assertEquals(1, Runs.gaps("x;5:3;7:15:K:0;").size); assertFalse(Runs.gaps("7:15:K:0")[0].sure)
        assertEquals(1, Runs.join(a, listOf(ago(300, 100)), now).count { !it.kill }) } // zweimal gelesen bleibt einmal
}
