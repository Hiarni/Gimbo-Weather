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
    fun bbox(z: Int, x: Int, y: Int): String { val s = 2 * R / (1 shl z); return "${-R + x * s},${R - (y + 1) * s},${-R + (x + 1) * s},${R - y * s}" }
}

/** Kachelquelle. [id] enthält die Bildzeit, darum bleibt eine geladene Kachel gültig. */
class TileSource(val id: String, val minZ: Int, val maxZ: Int, val px: Int, val clean: ((Bitmap) -> Bitmap)? = null, val alt: ((String) -> List<String>)? = null, /** Zuschlag auf die Kachelstufe, unter null gröber. */ val coarse: Double = 0.0, val url: (z: Int, x: Int, y: Int) -> String) {
    /** Dieselbe Quelle, nur mit den gespeicherten Stufen. */
    fun only(z: IntRange) = TileSource(id, maxOf(minZ, z.first), minOf(maxZ, z.last), px, clean, alt, coarse, url)
}

object Sources {
    private fun iso(t: Long) = Instant.ofEpochSecond(t).toString()

    /** Jüngstes Satellitenbild: rund 35 Minuten nach der Aufnahme überall da. */
    fun satTime(now: Long = nowSec()) = (now - 35 * 60) / 600 * 600

    /** Wetterbild der geostationären Satelliten, je Längengrad der passende. Ab Stufe 4, damit keine Kachel zwei Satelliten braucht. */
    fun satellite(now: Long = nowSec()): TileSource {
        val time = satTime(now); val gibs = "https://gibs.earthdata.nasa.gov/wmts/epsg3857/best"
        return TileSource("sat$time", 4, 8, 256) { z, x, y ->
            val lon = (x + .5) / (1 shl z) * 360 - 180
            when {
                lon in -30.0..67.5 -> wms("https://view.eumetsat.int/geoserver/wms", "mtg_fd:rgb_geocolour", z, x, y, 256, "image/jpeg", iso(time))
                lon in -112.5..-30.0 -> tile("$gibs/GOES-East_ABI_GeoColor/default/default/GoogleMapsCompatible_Level7", z, x, y, 7)
                lon < -112.5 -> tile("$gibs/GOES-West_ABI_GeoColor/default/default/GoogleMapsCompatible_Level7", z, x, y, 7)
                else -> tile("$gibs/Himawari_AHI_Band13_Clean_Infrared/default/default/GoogleMapsCompatible_Level6", z, x, y, 6)
            }
        }
    }
    /** So alt ist das letzte Bild des Wolkenfilms: Amerika liefert ältere Bilder erst nach gut zwei Stunden, Ostasien nach einer. */
    // Auf Stufe 4 reicht die Kachel des amerikanischen Satelliten bis 22,5° West
    fun filmLag(lon: Double) = when { lon in -22.5..67.5 -> 35 * 60L; lon < -22.5 -> 150 * 60L; else -> 70 * 60L }
    /** Sechs Stunden, in Europa alle 20 Minuten, sonst alle 40: dort sind die Bilder zehnmal so groß. */
    fun filmTimes(lag: Long, now: Long = nowSec()): List<Long> { val step = if (lag == 35 * 60L) 1200L else 2400L; val e = (now - lag) / step * step; return (21600 / step downTo 0L).map { e - it * step } }
    /** Ein Bild des Wolkenfilms, eine Stufe gröber als das stehende, damit alle in den Speicher passen. */
    fun film(time: Long): TileSource { val gibs = "https://gibs.earthdata.nasa.gov/wmts/epsg3857/best"; val at = iso(time)
        return TileSource("film$time", 4, 6, 256, coarse = -1.0) { z, x, y ->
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

    fun radar(host: String, path: String) = TileSource("rv$path", 1, 7, 512) { z, x, y -> "$host$path/512/$z/$x/$y/2/1_1.png" }

    /** Blitze der letzten Minuten vom Blitzsensor des europäischen Wettersatelliten: Europa, Afrika, Nahost, Atlantik. */
    fun flashTime(now: Long = nowSec()) = (now - 15 * 60) / 300 * 300
    fun flashCovers(lat: Double, lon: Double) = kotlin.math.hypot(lat, lon) < 68
    fun flashUrl(bbox: String, px: Int, now: Long) = "https://view.eumetsat.int/geoserver/wms?service=WMS&version=1.1.1&request=GetMap&layers=mtg_fd:li_afa&styles=&srs=EPSG:3857&bbox=$bbox&width=$px&height=$px&format=image/png&transparent=true&time=${iso(flashTime(now))}"
    fun flash(now: Long = nowSec()) = TileSource("li${flashTime(now)}", 2, 7, 256, ::glow) { z, x, y -> val n = 1 shl z; if (!flashCovers(Mercator.lat((y + .5) / n), (x + .5) / n * 360 - 180)) "" else flashUrl(Mercator.bbox(z, x, y), 256, now) }

    /** Auf der dunklen Karte kräftiger: die blassen Gelbtöne werden hell und deckend. */
    private fun glow(b: Bitmap): Bitmap { val p = IntArray(b.width * b.height); b.getPixels(p, 0, b.width, 0, 0, b.width, b.height)
        for (i in p.indices) { val a = p[i] ushr 24; if (a > 40) { val g = p[i] shr 8 and 255; p[i] = if (g > 200) 0xE6FFE45C.toInt() else if (g > 120) 0xF0FFA63D.toInt() else 0xFFFF5A5A.toInt() } else p[i] = 0 }
        return Bitmap.createBitmap(p, b.width, b.height, Bitmap.Config.ARGB_8888) }

    /** Radarvorhersage des DWD bis zwei Stunden, alle zehn Minuten neu gerechnet (darum der Stand in der Kennung), ohne die graue Fläche außerhalb der Reichweite. */
    fun dwd(time: Long, now: Long = nowSec()) = TileSource("dwd$time-${now / 600}", 4, 9, 512, ::noFrame) { z, x, y ->
        wms("https://maps.dwd.de/geoserver/dwd/wms", "dwd:Niederschlagsradar", z, x, y, 512, "image/png", iso(time)) + "&transparent=true"
    }

    private fun wms(base: String, layer: String, z: Int, x: Int, y: Int, px: Int, format: String, time: String) =
        "$base?service=WMS&version=1.1.1&request=GetMap&layers=$layer&styles=&srs=EPSG:3857&bbox=${Mercator.bbox(z, x, y)}&width=$px&height=$px&format=$format&time=$time"

    private fun noFrame(b: Bitmap): Bitmap {
        val p = IntArray(b.width * b.height); b.getPixels(p, 0, b.width, 0, 0, b.width, b.height)
        for (i in p.indices) { val c = p[i]; val r = c shr 16 and 255; val g = c shr 8 and 255; val l = c and 255
            if ((r == g && g == l) || (r > 180 && l > 180 && g < 60)) p[i] = 0 }
        return Bitmap.createBitmap(p, b.width, b.height, Bitmap.Config.ARGB_8888)
    }
}

/** Kacheln laden und merken (Speicher und Festplatte). Was nicht mehr zu sehen ist, wird nicht mehr geladen. */
object Tiles {
    private class Job(val key: String, val url: String, val s: TileSource) { val clean get() = s.clean }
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
    private val running = ConcurrentHashMap.newKeySet<String>()
    private val lock = Object()
    private var queue = ArrayDeque<Job>()
    private lateinit var dir: File
    /** Zählt fertige Kacheln; wer das beim Zeichnen liest, zeichnet neu. */
    var version by mutableIntStateOf(0)
        private set

    @Synchronized fun init(ctx: Context) {
        if (::dir.isInitialized) return
        val ram = android.app.ActivityManager.MemoryInfo().also { ctx.getSystemService(android.app.ActivityManager::class.java).getMemoryInfo(it) }.totalMem
        val mb = (ram / 20 / 1048576).coerceIn(90, 330).toInt(); ground.resize(mb / 3 shl 20); radar.resize(mb * 2 / 3 shl 20)
        dir = File(ctx.cacheDir, "tiles").apply { mkdirs() }
        repeat(6) { Thread({ work() }, "tiles$it").apply { isDaemon = true; priority = Thread.NORM_PRIORITY - 1 }.start() }
        Thread { trim(LIMIT) }.start()
    }

    private const val LIMIT = 120L * 1024 * 1024; private val saved = java.util.concurrent.atomic.AtomicInteger()
    @Synchronized private fun trim(max: Long) { var sum = 0L; for (f in dir.listFiles().orEmpty().sortedByDescending { it.lastModified() }) { sum += f.length(); if (sum > max || System.currentTimeMillis() - f.lastModified() > 3 * 86400_000L) f.delete() } }
    fun clear() { ground.evictAll(); radar.evictAll(); failed.clear(); dir.listFiles()?.forEach { it.delete() }; version++ }
    /** App im Hintergrund oder Speicher knapp. */
    fun trimMemory() { radar.evictAll(); ground.trimToSize(ground.maxSize() / 3) }
    fun size() = dir.listFiles().orEmpty().sumOf { it.length() }

    fun get(s: TileSource, z: Int, x: Int, y: Int): Bitmap? = "${s.id}/$z/$x/$y".let { memory(it).get(it) }

    /** Geladen oder vorerst nicht zu haben. */
    fun settled(s: TileSource, z: Int, x: Int, y: Int) = "${s.id}/$z/$x/$y".let { memory(it).get(it) != null || failed.containsKey(it) }

    /** Neue Wunschliste eines Bildes, wichtigste zuerst. */
    fun want(list: List<Pair<TileSource, IntArray>>) {
        val now = System.currentTimeMillis(); val q = ArrayDeque<Job>()
        for ((s, k) in list) {
            val key = "${s.id}/${k[0]}/${k[1]}/${k[2]}"
            if (memory(key).get(key) != null || key in running || now < (failed[key]?.next ?: 0)) continue
            val url = s.url(k[0], k[1], k[2]); if (url.isNotEmpty()) q += Job(key, url, s)
        }
        synchronized(lock) { queue = q; if (q.isNotEmpty()) lock.notifyAll() }
    }

    private fun load(j: Job): ByteArray {
        var miss: Net.Http? = null
        for (u in listOf(j.url) + j.s.alt?.invoke(j.url).orEmpty()) try { return Net.bytes(u, 4 * 1024 * 1024) } catch (e: Net.Http) { if (e.code != 404) throw e; miss = e }
        throw miss!!
    }

    private fun disk(key: String) = File(dir, MessageDigest.getInstance("SHA-1").digest(key.toByteArray()).joinToString("") { "%02x".format(it) })
    /** Wirft, wenn kein Platz ist. Den Ordner kann Android beim Leeren des Caches mitgenommen haben. */
    private fun store(f: File, data: ByteArray) { dir.mkdirs(); val tmp = File(dir, f.name + "." + Thread.currentThread().id)
        try { tmp.writeBytes(data); check(tmp.renameTo(f)) } catch (e: Exception) { tmp.delete(); throw e }; if (saved.incrementAndGet() % 400 == 0) trim(LIMIT) }

    /** Legt Kacheln nur auf die Festplatte und wartet darauf, höchstens zwei Minuten. Ergebnis: wie viele da sind. */
    fun save(list: List<Pair<TileSource, IntArray>>, step: (Int) -> Unit): Int = each(list, 120_000, step) { (s, k) -> val key = "${s.id}/${k[0]}/${k[1]}/${k[2]}"; val url = s.url(k[0], k[1], k[2]); val f = disk(key)
            if (url.isNotEmpty() && !f.exists()) { val data = load(Job(key, url, s)); val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }; BitmapFactory.decodeByteArray(data, 0, data.size, o); check(o.outWidth > 0); store(f, data) } }

    /** Fünf zugleich, höchstens [limit] Millisekunden. Danach meldet [step] nichts mehr, auch wenn noch etwas ausläuft. Ergebnis: wie viele gelangen. */
    internal fun <T> each(list: List<T>, limit: Long, step: (Int) -> Unit, job: (T) -> Unit): Int {
        val pool = java.util.concurrent.Executors.newFixedThreadPool(5); val gate = Any(); var over = false; var ok = 0; var done = 0
        for (x in list) pool.execute { val good = runCatching { job(x) }.isSuccess; synchronized(gate) { if (!over) { if (good) ok++; step(++done) } } }
        pool.shutdown(); pool.awaitTermination(limit, java.util.concurrent.TimeUnit.MILLISECONDS); synchronized(gate) { over = true }; pool.shutdownNow(); return ok
    }

    private fun fetch(j: Job) {
        val f = disk(j.key)
        val data = if (f.exists()) f.readBytes() else load(j)
        val b = BitmapFactory.decodeByteArray(data, 0, data.size)
        if (b == null) { f.delete(); error("kein Bild") }
        if (!f.exists()) runCatching { store(f, data) } // zeigen geht auch ohne Platz auf der Festplatte
        memory(j.key).put(j.key, j.clean?.invoke(b) ?: b); failed.remove(j.key)
    }

    /** Lädt alle Kacheln und wartet höchstens 25 Sekunden darauf (Widget). */
    fun loadNow(list: List<Pair<TileSource, IntArray>>) {
        val pool = java.util.concurrent.Executors.newFixedThreadPool(4)
        for ((s, k) in list) { val key = "${s.id}/${k[0]}/${k[1]}/${k[2]}"; val url = s.url(k[0], k[1], k[2]); if (url.isNotEmpty() && memory(key).get(key) == null) pool.execute { runCatching { fetch(Job(key, url, s)) } } }
        pool.shutdown(); pool.awaitTermination(25, java.util.concurrent.TimeUnit.SECONDS); pool.shutdownNow()
    }

    /** Nach 2, 8, 32 … Sekunden noch einmal versuchen, höchstens alle zwei Minuten; dann neu zeichnen, damit keine Lücke bleibt. */
    private fun fail(j: Job, e: Throwable) {
        val n = (failed[j.key]?.count ?: 0) + 1; val wait = minOf(500L shl (2 * n).coerceAtMost(10), 120_000L)
        failed[j.key] = Fail(n, System.currentTimeMillis() + wait); timer.schedule(object : java.util.TimerTask() { override fun run() { version++ } }, wait + 50)
        if (BuildConfig.DEBUG) android.util.Log.w("Tiles", "${j.key}: $e")
    }

    private fun work() {
        while (true) {
            val j = synchronized(lock) { while (queue.isEmpty()) lock.wait(); queue.removeFirst().takeIf { running.add(it.key) } } ?: continue
            try { fetch(j) } catch (e: Exception) { fail(j, e) }
            catch (e: OutOfMemoryError) { radar.trimToSize(radar.maxSize() / 3); ground.trimToSize(ground.maxSize() / 2); fail(j, e) }
            finally { running.remove(j.key) }
            version++
        }
    }

    /** Zuschlag auf die Kachelstufe: höhere Qualität lädt feinere Kacheln. Mobil auf Wunsch sparsamer. */
    fun bias(ctx: Context, s: Settings): Double {
        val metered = s.hdWifi && runCatching { ctx.getSystemService(ConnectivityManager::class.java).isActiveNetworkMetered }.getOrDefault(false)
        return when (if (metered && s.quality == "max") "high" else s.quality) { "low" -> -1.2; "max" -> .5; else -> if (metered) -.7 else -.2 }
    }
}
