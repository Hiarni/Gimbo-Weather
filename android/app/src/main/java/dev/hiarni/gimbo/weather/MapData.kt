package dev.hiarni.gimbo.weather

import android.content.Context
import android.graphics.Bitmap
import org.json.JSONArray
import org.json.JSONObject
import java.io.DataInputStream
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin

/** Eingebaute Kartendaten: Grenzlinien und Orte (Natural Earth, gemeinfrei). */
class City(val de: String, val en: String, val lat: Double, val lon: Double, val zoom: Float, val country: String) { val x = Mercator.x(lon); val y = Mercator.y(lat); val name get() = t(de, en) }
class Ring(val p: FloatArray) { val l: Float; val t: Float; val r: Float; val b: Float
    init { var a = 9f; var c = 9f; var d = -9f; var e = -9f; for (i in p.indices step 2) { a = minOf(a, p[i]); d = maxOf(d, p[i]); c = minOf(c, p[i + 1]); e = maxOf(e, p[i + 1]) }; l = a; t = c; r = d; b = e } }

object Atlas {
    @Volatile var rings: List<Ring> = emptyList(); private set
    @Volatile var cities: List<City> = emptyList(); private set

    @Synchronized fun load(ctx: Context) {
        if (rings.isNotEmpty()) return
        cities = ctx.assets.open("cities.tsv").bufferedReader().useLines { l -> l.mapNotNull(::city).toList() }
        rings = ctx.assets.open("borders.bin").use { s -> read(DataInputStream(s.buffered(1 shl 16))) }
    }
    fun city(line: String): City? { val f = line.split('\t'); if (f.size < 6) return null
        return City(f[0], f[1].ifEmpty { f[0] }, f[2].toDouble(), f[3].toDouble(), f[4].toFloat(), f[5]) }
    fun read(d: DataInputStream): List<Ring> { val out = mutableListOf<Ring>()
        while (true) { val n = try { d.readUnsignedShort() } catch (e: java.io.EOFException) { break }; out += Ring(FloatArray(n * 2) { d.readUnsignedShort() / 65535f }) }
        return out }
    /** Nächster größerer Ort, für „Mein Standort“. */
    fun near(lat: Double, lon: Double): City? { val k = cos(Math.toRadians(lat)); return cities.minByOrNull { (it.lat - lat) * (it.lat - lat) + (it.lon - lon) * (it.lon - lon) * k * k } }
}

/** Modellwerte auf einem Gitter, gleichmäßig in Mercator, damit sie ohne Verzerrung auf der Karte liegen. */
class Grid(val x0: Double, val y0: Double, val x1: Double, val y1: Double, val times: List<Long>, val fields: Map<String, Array<FloatArray>>) {
    fun covers(l: Double, t: Double, r: Double, b: Double) = l >= x0 - 1e-9 && r <= x1 + 1e-9 && t >= maxOf(y0, 0.0) - 1e-9 && b <= minOf(y1, 1.0) + 1e-9
    fun has(x: Double, y: Double) = y in y0..y1 && x - Math.round(x - (x0 + x1) / 2) in x0..x1
    fun index(time: Long) = times.indices.minByOrNull { kotlin.math.abs(times[it] - time) } ?: 0
    fun sample(f: FloatArray, at: Double, y: Double): Float {
        val x = at - Math.round(at - (x0 + x1) / 2) // über die Datumsgrenze hinweg dieselbe Welt
        val a = ((x - x0) / (x1 - x0) * (N - 1)).coerceIn(0.0, N - 1.001); val b = ((y - y0) / (y1 - y0) * (N - 1)).coerceIn(0.0, N - 1.001)
        val i = a.toInt(); val j = b.toInt(); val u = (a - i).toFloat(); val v = (b - j).toFloat()
        fun g(p: Int, q: Int) = f[q * N + p]
        return (g(i, j) * (1 - u) + g(i + 1, j) * u) * (1 - v) + (g(i, j + 1) * (1 - u) + g(i + 1, j + 1) * u) * v
    }

    class Point(val temp: Double, val rain: Double, val press: Double, val wind: Double, val dir: Double)
    /** Werte an einer Stelle zur vollen Stunde; außerhalb des Gitters und nach seinem Ende null. */
    fun at(lat: Double, lon: Double, time: Long): Point? { val y = Mercator.y(lat); val x = Mercator.x(lon).let { it - Math.round(it - (x0 + x1) / 2) }; if (x !in x0..x1 || y !in y0..y1 || time >= times.last() + 3600) return null
        val i = times.indexOfLast { it <= time }.coerceAtLeast(0); fun v(k: String): Double { return sample(fields.getValue(k)[i], x, y).toDouble() }; val u = v("u"); val w = v("v")
        // u nach Osten, v nach Süden; genannt wird die Richtung, aus der es weht
        return Point(v("temp"), v("rain").coerceAtLeast(.0), v("press"), kotlin.math.hypot(u, w), (Math.toDegrees(kotlin.math.atan2(-u, w)) + 360) % 360) }

    /** Feiner und glatt (Catmull-Rom), [M] × [M] Werte. */
    fun smooth(f: FloatArray): FloatArray {
        fun w(t: Float) = floatArrayOf(((-t + 2) * t - 1) * t / 2, ((3 * t - 5) * t * t + 2) / 2, ((-3 * t + 4) * t + 1) * t / 2, (t - 1) * t * t / 2)
        val out = FloatArray(M * M)
        for (j in 0 until M) { val b = j * (N - 1f) / (M - 1); val q = floor(b).toInt().coerceAtMost(N - 2); val wy = w(b - q)
            for (i in 0 until M) { val a = i * (N - 1f) / (M - 1); val p = floor(a).toInt().coerceAtMost(N - 2); val wx = w(a - p); var s = 0f
                for (m in 0..3) for (n in 0..3) s += f[(q + m - 1).coerceIn(0, N - 1) * N + (p + n - 1).coerceIn(0, N - 1)] * wy[m] * wx[n]
                out[j * M + i] = s } }
        return out
    }

    companion object {
        const val N = 11
        const val M = 61
        private const val VARS = "temperature_2m,precipitation,wind_speed_10m,wind_direction_10m,pressure_msl"

        /** Lädt die nächsten 48 Stunden (und eine mehr für den Regen der letzten) für den Ausschnitt (drei Abrufe zu höchstens 44 Punkten, nebeneinander). */
        fun load(l: Double, t: Double, r: Double, b: Double): Grid {
            val pts = (0 until N * N).map { i -> Mercator.lat((t + (b - t) * (i / N) / (N - 1)).coerceIn(.001, .999)) to ((Mercator.lon(l + (r - l) * (i % N) / (N - 1)) + 540) % 360 - 180) }
            val parts = pts.chunked(44).map { c -> java.util.concurrent.CompletableFuture.supplyAsync { JSONArray(Net.text("https://api.open-meteo.com/v1/forecast?latitude=${c.joinToString(",") { "%.2f".format(java.util.Locale.ROOT, it.first) }}" +
                "&longitude=${c.joinToString(",") { "%.2f".format(java.util.Locale.ROOT, it.second) }}&hourly=$VARS&forecast_hours=49&timeformat=unixtime&timezone=GMT")) } }
            return parse(parts.flatMap { p -> (try { p.get() } catch (e: java.util.concurrent.ExecutionException) { throw e.cause ?: e }).objects() }, l, t, r, b)
        }

        /** Das zuletzt geladene Gitter und seine Zeit, höchstens drei Stunden alt: steht beim Öffnen sofort da. */
        fun kept(c: Context): Pair<Grid, Long>? = Keep.read(c, "grid", 3 * 3600)?.let { (b, _) -> runCatching { Pocket.decode(b) }.getOrNull()?.let { it.grid to it.at } }
        fun keep(c: Context, g: Grid, at: Long) = Keep.write(c, "grid", Pocket.encode(Pocket.Pack("", .0, .0, at, g)))

        fun parse(points: List<JSONObject>, l: Double, t: Double, r: Double, b: Double): Grid {
            check(points.size == N * N)
            val tm = points[0].getJSONObject("hourly").getJSONArray("time"); val times = (0 until tm.length()).map { tm.getLong(it) }; check(times.size > 1)
            val hourly = points.map { it.getJSONObject("hourly") }
            fun arr(k: String) = hourly.map { it.optJSONArray(k) }.let { all -> Array(times.size) { h -> FloatArray(N * N) { i -> all[i]?.let { if (it.isNull(h)) null else it.optDouble(h).toFloat() } ?: 0f } } }
            val s = arr("wind_speed_10m"); val d = arr("wind_direction_10m")
            // Windrichtung als Vektor mitteln, sonst ergibt 350° und 10° Südwind
            val u = Array(times.size) { h -> FloatArray(N * N) { i -> (-sin(Math.toRadians(d[h][i].toDouble())) * s[h][i]).toFloat() } }
            val v = Array(times.size) { h -> FloatArray(N * N) { i -> (cos(Math.toRadians(d[h][i].toDouble())) * s[h][i]).toFloat() } }
            return Grid(l, t, r, b, times, mapOf("temp" to arr("temperature_2m"), "rain" to arr("precipitation").let { a -> Array(a.size) { a[minOf(it + 1, a.size - 1)] } } /* der Dienst nennt das Ende der Stunde */, "press" to arr("pressure_msl"), "u" to u, "v" to v))
        }

        private val TEMP = listOf(-30f to 0x7B4FC9, -12f to 0x3D6BE0, 0f to 0x4FC3E8, 9f to 0x5FCF8C, 17f to 0xF4D35E, 27f to 0xF08A3C, 38f to 0xD43D4F)
        private val RAIN = listOf(.05f to 0x8FD3F0, .5f to 0x2A8FD0, 2f to 0x0A5FA8, 5f to 0xFFE04A, 10f to 0xFF9A2E, 25f to 0xE0262E)
        private fun ramp(k: List<Pair<Float, Int>>, v: Float): Int { var i = 0; while (i < k.size - 2 && v > k[i + 1].first) i++; val t = ((v - k[i].first) / (k[i + 1].first - k[i].first)).coerceIn(0f, 1f)
            fun ch(s: Int) = ((k[i].second shr s and 255) * (1 - t) + (k[i + 1].second shr s and 255) * t).toInt()
            return (ch(16) shl 16) or (ch(8) shl 8) or ch(0) }
        /** Stelle einer Temperatur auf der Farbskala, 0 bis 1. Die Skala nimmt dieselben Stufen wie die Karte. */
        fun tempAt(v: Float) = (v - TEMP.first().first) / (TEMP.last().first - TEMP.first().first)
        val tempScale get() = TEMP.map { tempAt(it.first) to tempColor(it.first) }
        val tempMarks get() = listOf(TEMP.first().first, 0f, TEMP.last().first)
        fun tempColor(v: Float) = 0xFF000000.toInt() or ramp(TEMP, v)
        fun rainColor(v: Float) = if (v < .05f) 0 else ((130 + 100 * (v / 3).coerceAtMost(1f)).toInt() shl 24) or ramp(RAIN, v)

        fun image(f: FloatArray, color: (Float) -> Int): Bitmap = Bitmap.createBitmap(IntArray(M * M) { color(f[it]) }, M, M, Bitmap.Config.ARGB_8888)

        /** Höhenlinien (Marching Squares): je Linie x0,y0,x1,y1 in Gitteranteilen 0 bis 1. */
        fun contour(f: FloatArray, level: Float): FloatArray {
            val out = ArrayList<Float>()
            for (j in 0 until M - 1) for (i in 0 until M - 1) {
                val v = floatArrayOf(f[j * M + i], f[j * M + i + 1], f[(j + 1) * M + i + 1], f[(j + 1) * M + i]); val px = floatArrayOf(i + 0f, i + 1f, i + 1f, i + 0f); val py = floatArrayOf(j + 0f, j + 0f, j + 1f, j + 1f)
                val cut = ArrayList<Float>(4)
                for (e in 0..3) { val a = v[e]; val b = v[(e + 1) % 4]; if ((a < level) != (b < level)) { val t = (level - a) / (b - a); cut += (px[e] + (px[(e + 1) % 4] - px[e]) * t) / (M - 1); cut += (py[e] + (py[(e + 1) % 4] - py[e]) * t) / (M - 1) } }
                if (cut.size >= 4) out += cut.subList(0, 4); if (cut.size == 8) out += cut.subList(4, 8)
            }
            return out.toFloatArray()
        }
    }
}

/** Ein Punkt der Zeitleiste. */
class Frame(val time: Long, val source: TileSource?, val origin: String)

object Radar {
    /** Bilder der letzten zwei Stunden weltweit; danach Vorhersage: DWD, wo er reicht, sonst das Modell. */
    fun past(): List<Frame> = parse(Net.json("https://api.rainviewer.com/public/weather-maps.json"))
    /** Dieselbe Liste für Startseite und Karte, höchstens vier Minuten alt. */
    @Synchronized fun recent(): List<Frame> { val now = nowSec(); return MapMemory.past.takeIf { it.isNotEmpty() && now - MapMemory.pastAt in 0..240 } ?: past().also { MapMemory.past = it; MapMemory.pastAt = now } }
    /** Muss die Karte nachsehen? Auch dann, wenn inzwischen jemand anderes neue Bilder geholt hat oder zuletzt das Netz fehlte. */
    internal fun stale(mine: List<Frame>, offline: Boolean, now: Long) = offline || mine.isEmpty() || mine !== MapMemory.past || now - MapMemory.pastAt !in 0..240
    fun parse(o: JSONObject): List<Frame> { val host = o.getString("host"); require(host.startsWith("https://"))
        return o.getJSONObject("radar").optJSONArray("past").objects().map { Frame(it.getLong("time"), Sources.radar(host, it.getString("path")), "RainViewer") } }

    /** Zum Vorladen: erst die Bilder nach [at], dann die davor. */
    fun ahead(l: List<Frame>, at: Int): List<TileSource> { val i = at.coerceIn(0, maxOf(0, l.size - 1)); return (l.drop(i + 1) + l.take(i)).mapNotNull { it.source } }

    fun dwdCovers(lat: Double, lon: Double) = lat in 46.2..55.5 && lon in 3.5..15.6
    /** [ref]: Zeit, zu der die Bilder der Radarvorhersage geladen wurden oder werden. */
    fun timeline(past: List<Frame>, now: Long, dwd: Boolean, ref: Long = now): List<Frame> {
        val last = past.lastOrNull()?.time ?: (now / 600 * 600) // der DWD kennt nur volle zehn Minuten
        val near = if (dwd) (1..11).map { last + it * 600L }.filter { it > now - 600 && it < ref + 6600 }.map { Frame(it, Sources.dwd(it, ref), "DWD") } else emptyList()
        val from = near.lastOrNull()?.time ?: if (past.isEmpty()) now - 3600 else maxOf(last, now) // ohne jedes Bild beginnt die Leiste mit der laufenden Stunde
        return past + near + (0..47).map { now / 3600 * 3600 + it * 3600L }.filter { it > from }.map { Frame(it, null, t("Modell", "Model")) }
    }
}
