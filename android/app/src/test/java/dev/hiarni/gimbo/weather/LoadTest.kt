package dev.hiarni.gimbo.weather

import org.junit.Assert.*
import org.junit.Test
import java.io.File

/** Schneller laden: Blöcke, Plätze je Dienst, voriges Bild, gemerkte Antworten. */
class LoadTest {
    private val now = 1_798_500_000L
    private fun tiles(z: Int, xs: IntRange, ys: IntRange) = ys.flatMap { y -> xs.map { x -> intArrayOf(z, x, y) } }

    @Test fun neighbours_share_one_request_and_nothing_unseen_is_loaded() { val s = Sources.satellite(now)
        for ((xs, ys) in listOf(67..72 to 40..51, 68..73 to 41..52, 70..70 to 44..44, 69..70 to 43..45)) { val want = tiles(7, xs, ys); val g = Tiles.groups(want.map { s to it })
            val got = g.flatMap { (_, k) -> (k[2] until k[2] + k[4]).flatMap { y -> (k[1] until k[1] + k[3]).map { x -> x to y } } }
            assertEquals(want.map { it[1] to it[2] }.toSet(), got.toSet()); assertEquals(got.size, got.toSet().size); assertTrue(g.all { it.second[3] <= 2 && it.second[4] <= 2 }) }
        assertEquals(18, Tiles.groups(tiles(7, 68..73, 40..51).map { s to it }).size) // sonst 72
    }
    @Test fun order_of_importance_survives_grouping() { val s = Sources.satellite(now); val g = Tiles.groups(listOf(intArrayOf(7, 70, 44), intArrayOf(7, 60, 44), intArrayOf(7, 71, 45)).map { s to it }); assertEquals(listOf(70, 60), g.map { it.second[1] }); assertArrayEquals(intArrayOf(7, 70, 44, 2, 2), g[0].second) }
    @Test fun sources_without_blocks_stay_single() { val s = Sources.radar("https://x", "/p"); val k = tiles(6, 30..33, 20..21).map { s to it }; assertEquals(8, Tiles.groups(k + k).size) }
    @Test fun a_block_shows_the_same_area_as_its_tiles() { val s = Sources.satellite(now); val b = s.block!!
        fun box(u: String) = Regex("bbox=([^&]+)").find(u)!!.groupValues[1].split(',').map { it.toDouble() }
        val one = box(s.url(7, 68, 44)); val last = box(s.url(7, 69, 45)); val all = b(7, 68, 44, 2, 2); assertTrue("width=512&height=512" in all); val q = box(all)
        assertEquals(one[0], q[0], 1e-6); assertEquals(last[1], q[1], 1e-6); assertEquals(last[2], q[2], 1e-6); assertEquals(one[3], q[3], 1e-6)
        assertTrue("width=512&height=256" in b(7, 68, 44, 2, 1)); assertEquals("", b(7, 34, 44, 2, 2)); assertEquals("", s.only(5..7).block?.invoke(7, 68, 44, 2, 2).orEmpty()) // Amerika hat keine Blöcke, der Vorrat für unterwegs auch nicht
    }
    @Test fun every_block_stays_with_one_satellite() { val s = Sources.satellite(now); val f = Sources.film(now)
        for (z in 4..7) for (x in 0 until (1 shl z) - 1) for (t in listOf(s, f)) { val u = t.block!!.invoke(z, x, 5, 2, 1); assertEquals(("eumetsat" in t.url(z, x, 5)) && ("eumetsat" in t.url(z, x + 1, 5)), u.isNotEmpty()) } }
    @Test fun lightning_blocks_stay_in_view_of_the_satellite() { val l = Sources.flash(now); for (z in 3..6) for (x in 0 until (1 shl z) - 1) for (y in 0 until (1 shl z) - 1) { val u = l.block!!.invoke(z, x, y, 2, 2); assertEquals((0..3).all { l.url(z, x + it % 2, y + it / 2).isNotEmpty() }, u.isNotEmpty()) } }
    @Test fun last_picture_stays_for_an_hour_at_most() { val t = Sources.satTime(now)
        fun old(shown: Long) = Sources.satellite(t, shown, false).older
        assertEquals("sat${t - 600}", old(t - 600)?.id); assertTrue(old(t - 3600)!!.kept); assertNull(old(t - 3601)); assertNull(old(t)); assertNull(old(t + 600)); assertNull(old(0))
        assertNull(old(t - 600)!!.older); assertEquals(0L, old(t - 600)!!.time); assertEquals(t, Sources.satellite(t, 0, false).time); assertNull(Sources.satellite(t, t - 600, false).only(5..7).older) }
    @Test fun every_service_has_room() { for (h in listOf("view.eumetsat.int", "gibs.earthdata.nasa.gov", "tilecache.rainviewer.com", "maps.dwd.de", "x")) assertTrue(Tiles.room(h) in 1..12) }

    @Test fun answers_are_kept_for_a_while() { val d = File.createTempFile("keep", "").let { it.delete(); it.mkdirs(); it }
        try { val data = "Sturm".repeat(500).toByteArray(); Keep.write(d, "https://x/a", data); val f = d.listFiles()!!.single(); f.setLastModified((now - 100) * 1000)
            val (b, age) = Keep.read(d, "https://x/a", 3600, now)!!; assertArrayEquals(data, b); assertEquals(100L, age); assertNull(Keep.read(d, "https://x/a", 99, now)); assertNull(Keep.read(d, "https://x/b", 3600, now)); assertNull(Keep.read(d, "https://x/a", 3600, now - 200)) // Uhr zurückgestellt
            f.writeBytes(f.readBytes().copyOf(20)); f.setLastModified(now * 1000); assertNull(Keep.read(d, "https://x/a", 3600, now)); assertFalse(f.exists()) // halbe Datei
            for (i in 0 until 60) Keep.write(d, "n$i", data); assertEquals(40, d.listFiles()!!.size); assertNotNull(Keep.read(d, "n59", 3600, nowSec()))
        } finally { d.deleteRecursively() } }
}
