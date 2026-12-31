package dev.hiarni.gimbo.weather

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.ConnectivityManager
import android.util.LruCache
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import java.io.File
import java.security.MessageDigest
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.PI
import kotlin.math.atan
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.tan

/** Web-Mercator, die Welt ist 1 × 1. */
object Mercator {
    fun x(lon: Double) = (lon + 180) / 360
    fun y(lat: Double) = (1 - ln(tan(PI / 4 + Math.toRadians(lat.coerceIn(-85.05, 85.05)) / 2)) / PI) / 2
    fun lon(x: Double) = x * 360 - 180
    fun lat(y: Double) = Math.toDegrees(2 * atan(exp((1 - 2 * y) * PI)) - PI / 2)
    const val R = 20037508.342789244
    fun bbox(z: Int, x: Int, y: Int, w: Int = 1, h: Int = 1): String { val s = 2 * R / (1 shl z); return "${-R + x * s},${R - (y + h) * s},${-R + (x + w) * s},${R - y * s}" }
}

/** Kachelquelle. [id] enthält die Bildzeit, darum bleibt eine geladene Kachel gültig. */
class TileSource(val id: String, val minZ: Int, val maxZ: Int, val px: Int, val clean: ((Bitmap) -> Bitmap)? = null, val alt: ((String) -> List<String>)? = null, /** Zuschlag auf die Kachelstufe, unter null gröber. */ val coarse: Double = 0.0,
                 /** Adresse eines Bildes für [w] × [h] Kacheln ab der genannten, leer, wo es keines gibt: ein Abruf statt bis zu vier. */ val block: ((z: Int, x: Int, y: Int, w: Int, h: Int) -> String)? = null,
                 /** Aufnahmezeit, wenn sich die App merken soll, dass dieses Bild ganz zu sehen war. */ val time: Long = 0, /** Voriges Bild, das bis zum Eintreffen des neuen stehen bleibt. */ val older: TileSource? = null,
                 /** Nur zeigen, was schon auf dem Gerät liegt. */ val kept: Boolean = false, val url: (z: Int, x: Int, y: Int) -> String) {
    /** Dieselbe Quelle, nur mit den gespeicherten Stufen. */
    fun only(z: IntRange) = TileSource(id, maxOf(minZ, z.first), minOf(maxZ, z.last), px, clean, alt, coarse, url = url)
    /** Um so viele Stufen gröber gibt es die Kachel (GOES endet bei 7, Himawari bei 6), -1: gar nicht. */
    fun coarser(z: Int, x: Int, y: Int): Int { for (u in 0..5) { if (z - u < minZ) return -1; if (url(z - u, x shr u, y shr u).isNotEmpty()) return u }; return -1 }
    /** Die Kacheln, die es für [want] wirklich gibt, jede einmal. */
    fun there(want: List<IntArray>) = want.mapNotNull { (z, x, y) -> val u = coarser(z, x, y); if (u < 0) null else Triple(z - u, x shr u, y shr u) }.distinct().map { (z, x, y) -> intArrayOf(z, x, y) }
    /** Dieselbe Quelle für das Widget: ohne voriges Bild, und die App merkt sich die Aufnahme nicht. */
    fun quiet() = TileSource(id, minZ, maxZ, px, clean, alt, coarse, block, url = url)
}

object Sources {
    private fun iso(t: Long) = Instant.ofEpochSecond(t).toString()

    /** Jüngstes Satellitenbild: rund 35 Minuten nach der Aufnahme überall da. */
    fun satTime(now: Long = nowSec()) = (now - 35 * 60) / 600 * 600

    /** Wetterbild der geostationären Satelliten, je Längengrad der passende. Ab Stufe 4, damit keine Kachel zwei Satelliten braucht. */
    fun satellite(now: Long = nowSec()) = satellite(satTime(now), Tiles.shown, false)
    /** [shown]: Aufnahmezeit des zuletzt ganz gezeigten Bildes, höchstens eine Stunde älter bleibt es solange stehen. */
    internal fun satellite(time: Long, shown: Long, kept: Boolean): TileSource {
        val gibs = "https://gibs.earthdata.nasa.gov/wmts/epsg3857/best"
        return TileSource("sat$time", 4, 8, 256, block = cloudBlock(iso(time)), time = if (kept) 0 else time, older = if (!kept && shown in time - 3600 until time) satellite(shown, 0, true) else null, kept = kept) { z, x, y ->
            val lon = (x + .5) / (1 shl z) * 360 - 180
            when {
                lon in -30.0..67.5 -> wms("https://view.eumetsat.int/geoserver/wms", "mtg_fd:rgb_geocolour", z, x, y, 256, "image/jpeg", iso(time))
                lon in -112.5..-30.0 -> tile("$gibs/GOES-East_ABI_GeoColor/default/default/GoogleMapsCompatible_Level7", z, x, y, 7)
                lon < -112.5 -> tile("$gibs/GOES-West_ABI_GeoColor/default/default/GoogleMapsCompatible_Level7", z, x, y, 7)
                else -> tile("$gibs/Himawari_AHI_Band13_Clean_Infrared/default/default/GoogleMapsCompatible_Level6", z, x, y, 6)
            }
        }
    }
    private fun mid(z: Int, x: Int) = (x + .5) / (1 shl z) * 360 - 180
    /** Mehrere Kacheln des europäischen Satelliten in einem Bild; an der Grenze zum Nachbarn einzeln. */
    private fun cloudBlock(at: String) = { z: Int, x: Int, y: Int, w: Int, h: Int -> if ((x until x + w).all { mid(z, it) in -30.0..67.5 }) wms("https://view.eumetsat.int/geoserver/wms", "mtg_fd:rgb_geocolour", z, x, y, 256, "image/jpeg", at, w, h) else "" }

    /** So alt ist das letzte Bild des Wolkenfilms: Amerika liefert ältere Bilder erst nach gut zwei Stunden, Ostasien nach einer. */
    // Auf Stufe 4 reicht die Kachel des amerikanischen Satelliten bis 22,5° West
    fun filmLag(lon: Double) = when { lon in -22.5..67.5 -> 35 * 60L; lon < -22.5 -> 150 * 60L; else -> 70 * 60L }
    /** Sechs Stunden, in Europa alle 20 Minuten, sonst alle 40: dort sind die Bilder zehnmal so groß. */
    fun filmTimes(lag: Long, now: Long = nowSec()): List<Long> { val step = if (lag == 35 * 60L) 1200L else 2400L; val e = (now - lag) / step * step; return (21600 / step downTo 0L).map { e - it * step } }
    /** Ein Bild des Wolkenfilms, eine Stufe gröber als das stehende, damit alle in den Speicher passen. */
    fun film(time: Long): TileSource { val gibs = "https://gibs.earthdata.nasa.gov/wmts/epsg3857/best"; val at = iso(time)
        return TileSource("film$time", 4, 6, 256, coarse = -1.0, block = cloudBlock(at)) { z, x, y ->
            val lon = (x + .5) / (1 shl z) * 360 - 180
            when {
                lon in -30.0..67.5 -> wms("https://view.eumetsat.int/geoserver/wms", "mtg_fd:rgb_geocolour", z, x, y, 256, "image/jpeg", at)
                lon in -112.5..-30.0 -> tile("$gibs/GOES-East_ABI_GeoColor/default/$at/GoogleMapsCompatible_Level7", z, x, y, 7)
                lon < -112.5 -> tile("$gibs/GOES-West_ABI_GeoColor/default/$at/GoogleMapsCompatible_Level7", z, x, y, 7)
                else -> tile("$gibs/Himawari_AHI_Band13_Clean_Infrared/default/$at/GoogleMapsCompatible_Level6", z, x, y, 6)
            }
        } }
    private fun tile(base: String, z: Int, x: Int, y: Int, max: Int) = if (z > max) "" else "$base/$z/$y/$x.png"

    /** Tagesfoto der polaren Satelliten, 250 m je Bildpunkt. Vollständig ist erst das Bild von gestern. Fällt ein Satellit an einem Tag aus, springt der nächste ein. */
    fun photo(day: LocalDate = LocalDate.now(ZoneOffset.UTC).minusDays(1)) = TileSource("photo$day", 1, 9, 256, alt = { u -> listOf("VIIRS_SNPP", "MODIS_Terra").map { u.replace("VIIRS_NOAA20", it) } }) { z, x, y ->
        "https://gibs.earthdata.nasa.gov/wmts/epsg3857/best/VIIRS_NOAA20_CorrectedReflectance_TrueColor/default/$day/GoogleMapsCompatible_Level9/$z/$y/$x.jpg"
    }

    fun radar(host: String, path: String) = TileSource("rv$path", 1, 7, 512) { z, x, y -> "$host$path/512/$z/$x/$y/2/1_1.webp" }

    /** Blitze der letzten Minuten vom Blitzsensor des europäischen Wettersatelliten: Europa, Afrika, Nahost, Atlantik. */
    fun flashTime(now: Long = nowSec()) = (now - 15 * 60) / 300 * 300
    fun flashCovers(lat: Double, lon: Double) = kotlin.math.hypot(lat, lon) < 68
    fun flashUrl(bbox: String, px: Int, now: Long, high: Int = px) = "https://view.eumetsat.int/geoserver/wms?service=WMS&version=1.1.1&request=GetMap&layers=mtg_fd:li_afa&styles=&srs=EPSG:3857&bbox=$bbox&width=$px&height=$high&format=image/png&transparent=true&time=${iso(flashTime(now))}"
    private fun flashAt(z: Int, x: Int, y: Int) = flashCovers(Mercator.lat((y + .5) / (1 shl z)), mid(z, x))
    fun flash(now: Long = nowSec()) = TileSource("li${flashTime(now)}", 2, 7, 256, ::glow, block = { z, x, y, w, h -> if ((x until x + w).all { a -> (y until y + h).all { flashAt(z, a, it) } }) flashUrl(Mercator.bbox(z, x, y, w, h), 256 * w, now, 256 * h) else "" }) { z, x, y -> if (!flashAt(z, x, y)) "" else flashUrl(Mercator.bbox(z, x, y), 256, now) }

    /** Auf der dunklen Karte kräftiger: die blassen Gelbtöne werden hell und deckend. */
    private fun glow(b: Bitmap): Bitmap { val p = IntArray(b.width * b.height); b.getPixels(p, 0, b.width, 0, 0, b.width, b.height)
        for (i in p.indices) { val a = p[i] ushr 24; if (a > 40) { val g = p[i] shr 8 and 255; p[i] = if (g > 200) 0xE6FFE45C.toInt() else if (g > 120) 0xF0FFA63D.toInt() else 0xFFFF5A5A.toInt() } else p[i] = 0 }
        return Bitmap.createBitmap(p, b.width, b.height, Bitmap.Config.ARGB_8888) }

    /** Radarvorhersage des DWD bis zwei Stunden, alle zehn Minuten neu gerechnet (darum der Stand in der Kennung), ohne die graue Fläche außerhalb der Reichweite. */
    fun dwd(time: Long, now: Long = nowSec()) = TileSource("dwd$time-${now / 600}", 4, 9, 512, ::noFrame) { z, x, y ->
        wms("https://maps.dwd.de/geoserver/dwd/wms", "dwd:Niederschlagsradar", z, x, y, 512, "image/png", iso(time)) + "&transparent=true"
    }

    private fun wms(base: String, layer: String, z: Int, x: Int, y: Int, px: Int, format: String, time: String, w: Int = 1, h: Int = 1) =
        "$base?service=WMS&version=1.1.1&request=GetMap&layers=$layer&styles=&srs=EPSG:3857&bbox=${Mercator.bbox(z, x, y, w, h)}&width=${px * w}&height=${px * h}&format=$format&time=$time"

    private fun noFrame(b: Bitmap): Bitmap {
        val p = IntArray(b.width * b.height); b.getPixels(p, 0, b.width, 0, 0, b.width, b.height)
        for (i in p.indices) { val c = p[i]; val r = c shr 16 and 255; val g = c shr 8 and 255; val l = c and 255
            if ((r == g && g == l) || (r > 180 && l > 180 && g < 60)) p[i] = 0 }
        return Bitmap.createBitmap(p, b.width, b.height, Bitmap.Config.ARGB_8888)
    }
}

/** Kacheln laden und merken (Speicher und Festplatte). Was nicht mehr zu sehen ist, wird nicht mehr geladen. */
object Tiles {
    /** Ein Bild mit [w] × [h] Kacheln ab [x], [y]. [key] ist sein Name auf der Festplatte, [parts] sind die Kacheln in Leserichtung. */
    internal class Cut(val s: TileSource, val z: Int, val x: Int, val y: Int, val w: Int = 1, val h: Int = 1) { val key = "${s.id}/$z/$x/$y" + if (w * h == 1) "" else "/$w/$h"
        val parts get() = (y until y + h).flatMap { b -> (x until x + w).map { "${s.id}/$z/$it/$b" } } }
    /** Alle Bilder, in denen eine Kachel liegen kann: Je nach Ausschnitt wurde derselbe Block anders geschnitten. */
    internal fun cuts(s: TileSource, z: Int, x: Int, y: Int): List<Cut> { if (s.block == null) return listOf(Cut(s, z, x, y)); val a = x shr 1 shl 1; val b = y shr 1 shl 1; return listOf(Cut(s, z, a, b, 2, 2), Cut(s, z, a, y, 2, 1), Cut(s, z, x, b, 1, 2), Cut(s, z, x, y)) }
    /** Ein Abruf. [net]: hält einen Platz bei seinem Dienst. */
    private class Job(val cut: Cut, val url: String) { val key = cut.key; val s = cut.s; val parts = cut.parts; val host = url.substringAfter("//").substringBefore('/'); var net = false }
    /** So viele Abrufe zugleich verträgt ein Dienst. Jeder hat eigene Plätze, damit das Radar nicht hinter dem Satellitenbild wartet. */
    internal fun room(host: String) = when { "nasa.gov" in host -> 12; "eumetsat" in host -> 8; "rainviewer" in host -> 6; else -> 4 }
    // Getrennt, damit vorgeladene Radarbilder nicht das Satellitenbild verdrängen. Bildpunkte liegen seit Android 8 außerhalb des Java-Speichers, darum zählt der RAM des Geräts.
    private class Memory(max: Int) : LruCache<String, Bitmap>(max) { override fun sizeOf(k: String, v: Bitmap) = v.byteCount }
    private var ground = Memory(48 shl 20)
    private var radar = Memory(96 shl 20)
    private fun memory(key: String) = if (key.startsWith("rv") || key.startsWith("dwd") || key.startsWith("film")) radar else ground
    /** So viele Radarkacheln (512 Punkte, je 1 MB) passen gleichzeitig hinein. */
    val radarRoom get() = radar.maxSize() shr 20
    private class Fail(val count: Int, val next: Long)
    private val failed = ConcurrentHashMap<String, Fail>()
    private val timer = java.util.Timer("tilesRetry", true)
    private val lock = Object() // schützt Warteschlange, laufende Kacheln, belegte Plätze und missing
    private var queue = ArrayDeque<Job>(); private val running = HashSet<String>(); private val busy = HashMap<String, Int>()
    /** Liegen nicht auf der Festplatte und müssen aus dem Netz. */
    private val missing = HashSet<String>()
    /** Vom vorigen Bild nicht vorhanden. */
    private val absent = ConcurrentHashMap.newKeySet<String>()
    /** Aufnahmezeit des Satellitenbilds, das zuletzt ganz zu sehen war. */
    @Volatile var shown = 0L; internal set
    /** Ein Satellitenbild ist (fast) ganz zu sehen. */
    fun shown(time: Long) { if (time > 0 && time != shown) { shown = time; Store.prefs.edit().putLong("satShown", time).apply() } }
    private lateinit var dir: File
    /** Zählt fertige Kacheln; wer das beim Zeichnen liest, zeichnet neu. */
    var version by mutableIntStateOf(0)
        private set

    @Synchronized fun init(ctx: Context) {
        if (::dir.isInitialized) return
        val ram = android.app.ActivityManager.MemoryInfo().also { ctx.getSystemService(android.app.ActivityManager::class.java).getMemoryInfo(it) }.totalMem
        val mb = (ram / 20 / 1048576).coerceIn(90, 330).toInt(); ground.resize(mb / 3 shl 20); radar.resize(mb * 2 / 3 shl 20)
        dir = File(ctx.cacheDir, "tiles").apply { mkdirs() }
        repeat(34) { Thread({ work() }, "tiles$it").apply { isDaemon = true; priority = Thread.NORM_PRIORITY - 1 }.start() }
        Thread { trim(LIMIT) }.start()
    }

    private const val LIMIT = 120L * 1024 * 1024; private val saved = java.util.concurrent.atomic.AtomicInteger()
    @Synchronized private fun trim(max: Long) { var sum = 0L; for (f in dir.listFiles().orEmpty().sortedByDescending { it.lastModified() }) { sum += f.length(); if (sum > max || System.currentTimeMillis() - f.lastModified() > 3 * 86400_000L) f.delete() } }
    fun clear() { ground.evictAll(); radar.evictAll(); failed.clear(); absent.clear(); dir.listFiles()?.forEach { it.delete() }; version++ }
    /** App im Hintergrund oder Speicher knapp. */
    fun trimMemory() { radar.evictAll(); ground.trimToSize(ground.maxSize() / 3) }
    fun size() = dir.listFiles().orEmpty().sumOf { it.length() }

    fun get(s: TileSource, z: Int, x: Int, y: Int): Bitmap? = "${s.id}/$z/$x/$y".let { memory(it).get(it) }

    /** Der letzte Versuch ging schief. */
    fun missed(s: TileSource, z: Int, x: Int, y: Int) = failed.isNotEmpty() && failed.containsKey("${s.id}/$z/$x/$y")
    /** Geladen oder vorerst nicht zu haben. */
    fun settled(s: TileSource, z: Int, x: Int, y: Int) = get(s, z, x, y) != null || missed(s, z, x, y)
    /** Steht fest, dass diese Kachel des vorigen Bildes nicht auf dem Gerät liegt? */
    fun gone(s: TileSource, z: Int, x: Int, y: Int) = "${s.id}/$z/$x/$y" in absent

    /** Fasst gewünschte Nachbarn zu höchstens 2 × 2 Kacheln zusammen, ohne Unsichtbares mitzuladen. Je Gruppe: Quelle, Stufe, x, y, Breite, Höhe; Reihenfolge bleibt. */
    internal fun groups(list: List<Pair<TileSource, IntArray>>): List<Pair<TileSource, IntArray>> { val out = LinkedHashMap<String, Pair<TileSource, IntArray>>()
        for ((s, k) in list) { val (z, x, y) = k; if (s.block == null) { out.putIfAbsent("${s.id}/$z/$x/$y", s to intArrayOf(z, x, y, 1, 1)); continue }
            val name = "${s.id}/b$z/${x shr 1}/${y shr 1}"; val g = out[name]?.second; if (g == null) { out[name] = s to intArrayOf(z, x, y, 1, 1); continue }
            val l = minOf(g[1], x); val t = minOf(g[2], y); g[3] = maxOf(g[1] + g[3], x + 1) - l; g[4] = maxOf(g[2] + g[4], y + 1) - t; g[1] = l; g[2] = t }
        return out.values.toList() }
    private fun jobs(list: List<Pair<TileSource, IntArray>>): List<Job> = groups(list).flatMap { (s, g) -> val (z, x, y, w, h) = g; val u = if (w * h > 1) s.block!!(z, x, y, w, h) else ""
        if (u.isNotEmpty()) listOf(Job(Cut(s, z, x, y, w, h), u))
        else (y until y + h).flatMap { b -> (x until x + w).mapNotNull { a -> s.url(z, a, b).takeIf { it.isNotEmpty() }?.let { Job(Cut(s, z, a, b), it) } } } }

    /** Neue Wunschliste eines Bildes, wichtigste zuerst. */
    fun want(list: List<Pair<TileSource, IntArray>>) {
        val now = System.currentTimeMillis()
        synchronized(lock) { if (missing.size > 5000) missing.clear()
            queue = ArrayDeque(if (list.isEmpty()) emptyList() else jobs(list.filter { (s, k) -> val key = "${s.id}/${k[0]}/${k[1]}/${k[2]}"; memory(key).get(key) == null && key !in running && now >= (failed[key]?.next ?: 0) && !(s.kept && key in absent) }))
            if (queue.isNotEmpty()) lock.notifyAll() }
    }

    private fun load(j: Job): ByteArray {
        var miss: Net.Http? = null
        for (u in listOf(j.url) + j.s.alt?.invoke(j.url).orEmpty()) try { return Net.bytes(u, 4 * 1024 * 1024, 12_000) } catch (e: Net.Http) { if (e.code != 404) throw e; miss = e }
        throw miss!!
    }

    internal fun sha(key: String): String { val hex = "0123456789abcdef"; val o = StringBuilder(40); for (b in MessageDigest.getInstance("SHA-1").digest(key.toByteArray())) o.append(hex[b.toInt() shr 4 and 15]).append(hex[b.toInt() and 15]); return o.toString() }
    private fun disk(key: String) = File(dir, sha(key))
    /** Wirft, wenn kein Platz ist. Den Ordner kann Android beim Leeren des Caches mitgenommen haben. */
    private fun store(f: File, data: ByteArray) { dir.mkdirs(); val tmp = File(dir, f.name + "." + Thread.currentThread().id)
        try { tmp.writeBytes(data); check(tmp.renameTo(f)) } catch (e: Exception) { tmp.delete(); throw e }; if (saved.incrementAndGet() % 400 == 0) trim(LIMIT) }

    /** Legt Kacheln nur auf die Festplatte und wartet darauf, höchstens zwei Minuten. Ergebnis: wie viele da sind. */
    fun save(list: List<Pair<TileSource, IntArray>>, step: (Int) -> Unit): Int = each(list, 120_000, step) { (s, k) -> val key = "${s.id}/${k[0]}/${k[1]}/${k[2]}"; val url = s.url(k[0], k[1], k[2]); val f = disk(key)
            if (url.isNotEmpty() && !f.exists()) { val data = load(Job(Cut(s, k[0], k[1], k[2]), url)); val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }; BitmapFactory.decodeByteArray(data, 0, data.size, o); check(o.outWidth > 0); store(f, data) } }

    /** Fünf zugleich, höchstens [limit] Millisekunden. Danach meldet [step] nichts mehr, auch wenn noch etwas ausläuft. Ergebnis: wie viele gelangen. */
    internal fun <T> each(list: List<T>, limit: Long, step: (Int) -> Unit, job: (T) -> Unit): Int {
        val pool = java.util.concurrent.Executors.newFixedThreadPool(5); val gate = Any(); var over = false; var ok = 0; var done = 0
        for (x in list) pool.execute { val good = runCatching { job(x) }.isSuccess; synchronized(gate) { if (!over) { if (good) ok++; step(++done) } } }
        pool.shutdown(); pool.awaitTermination(limit, java.util.concurrent.TimeUnit.MILLISECONDS); synchronized(gate) { over = true }; pool.shutdownNow(); return ok
    }

    /** Zeigt, was davon auf der Festplatte liegt, auch aus anders geschnittenen Blöcken. Ergebnis: die Kacheln, die dort fehlen. */
    private fun local(j: Job): List<String> { val got = HashSet<String>()
        for (y in j.cut.y until j.cut.y + j.cut.h) for (x in j.cut.x until j.cut.x + j.cut.w) { if ("${j.s.id}/${j.cut.z}/$x/$y" in got) continue
            for (c in cuts(j.s, j.cut.z, x, y)) { val f = disk(c.key); if (!f.exists()) continue
                val b = runCatching { f.readBytes() }.getOrNull()?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }; if (b == null) { f.delete(); continue }
                put(c, b); got += c.parts; break } }
        return j.parts.filter { it !in got } }

    private fun remote(j: Job) {
        val data = load(j); val b = BitmapFactory.decodeByteArray(data, 0, data.size) ?: error("kein Bild")
        runCatching { store(disk(j.key), data) } // zeigen geht auch ohne Platz auf der Festplatte
        put(j.cut, b)
    }

    private fun put(c: Cut, b: Bitmap) {
        val done = c.s.clean?.invoke(b) ?: b; val m = memory(c.key); val w = done.width / c.w; val h = done.height / c.h; val parts = c.parts
        if (parts.size == 1) m.put(parts[0], done) else parts.forEachIndexed { i, k -> m.put(k, Bitmap.createBitmap(done, i % c.w * w, i / c.w * h, w, h)) }
        for (k in parts) failed.remove(k)
    }

    /** Lädt alle Kacheln und wartet höchstens 25 Sekunden darauf (Widget). */
    fun loadNow(list: List<Pair<TileSource, IntArray>>) {
        val pool = java.util.concurrent.Executors.newFixedThreadPool(4)
        for (j in jobs(list.filter { (s, k) -> get(s, k[0], k[1], k[2]) == null })) pool.execute { runCatching { if (local(j).isNotEmpty()) remote(j) } }
        pool.shutdown(); pool.awaitTermination(25, java.util.concurrent.TimeUnit.SECONDS); pool.shutdownNow()
    }

    /** Nach 2, 8, 32 … Sekunden noch einmal versuchen, höchstens alle zwei Minuten; dann neu zeichnen, damit keine Lücke bleibt. */
    private fun fail(j: Job, e: Throwable) {
        val n = (failed[j.parts[0]]?.count ?: 0) + 1; val wait = minOf(500L shl (2 * n).coerceAtMost(10), 120_000L)
        for (k in j.parts) failed[k] = Fail(n, System.currentTimeMillis() + wait); timer.schedule(object : java.util.TimerTask() { override fun run() { version++ } }, wait + 50)
        if (BuildConfig.DEBUG) android.util.Log.w("Tiles", "${j.key}: $e")
    }

    /** Der wichtigste Auftrag, der gerade gehen darf: was auf der Festplatte liegen könnte sofort, sonst nur mit freiem Platz beim Dienst. */
    private fun next(): Job = synchronized(lock) {
        while (true) { val i = queue.indexOfFirst { it.s.kept || it.key !in missing || (busy[it.host] ?: 0) < room(it.host) }
            if (i >= 0) return queue.removeAt(i).also { running += it.parts; it.net = !it.s.kept && it.key in missing; if (it.net) busy[it.host] = (busy[it.host] ?: 0) + 1 }
            lock.wait() }
        @Suppress("UNREACHABLE_CODE") error("") }

    private fun work() {
        while (true) {
            val j = next(); var again = false; var same = false
            try { if (j.net) remote(j) else { val left = local(j); if (j.s.kept) absent += left else { again = left.isNotEmpty(); same = left.size == j.parts.size } } }
            catch (e: Exception) { if (j.s.kept) absent += j.parts else fail(j, e) }
            catch (e: OutOfMemoryError) { radar.trimToSize(radar.maxSize() / 3); ground.trimToSize(ground.maxSize() / 2); fail(j, e) }
            finally { synchronized(lock) { running -= j.parts.toSet(); if (j.net) { missing -= j.key; busy[j.host] = (busy[j.host] ?: 1) - 1 }
                // Nicht auf der Festplatte: zurück an den Anfang, bis beim Dienst ein Platz frei ist
                if (again) { missing += j.key; if (queue.none { it.key == j.key }) queue.addFirst(j) }; lock.notifyAll() } }
            if (same) continue // nichts Neues zu zeichnen
            version++
        }
    }

    /** Zuschlag auf die Kachelstufe: höhere Qualität lädt feinere Kacheln. Mobil auf Wunsch sparsamer. */
    fun bias(ctx: Context, s: Settings): Double {
        val metered = s.hdWifi && runCatching { ctx.getSystemService(ConnectivityManager::class.java).isActiveNetworkMetered }.getOrDefault(false)
        return when (if (metered && s.quality == "max") "high" else s.quality) { "low" -> -1.2; "max" -> .5; else -> if (metered) -.7 else -.2 }
    }
}
