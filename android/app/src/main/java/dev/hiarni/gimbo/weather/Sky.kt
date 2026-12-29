package dev.hiarni.gimbo.weather

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import kotlin.math.PI
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** Die gezeichnete Landschaft: Himmel nach Uhrzeit, Bergketten, See und Bäume. Maße in dp, der Canvas ist bereits skaliert. */
object Sky {
    /** Fester Zufall: dieselbe Landschaft bei jedem Zeichnen. */
    private class Rnd(private var s: Long) { fun next(): Float { s = s * 16807 % 2147483647; return s / 2147483647f } }

    private fun hex(v: String) = v.split(' ').map { h -> floatArrayOf(h.substring(0, 2).toInt(16).toFloat(), h.substring(2, 4).toInt(16).toFloat(), h.substring(4, 6).toInt(16).toFloat()) }
    private val NIGHT = hex("04101f 0a2742 1c4a62 123248 020d14")
    private val DAWN = hex("1c4a78 c4849a ffc48a 8b6480 0b2530")
    private val DAY = hex("2579ae 6fb6d2 cfe9e6 6fa3ad 0f3a40")
    private val DUSK = hex("0b3a52 2f8b93 ffb27a c96a68 06222e")

    private fun mix(a: FloatArray, b: FloatArray, t: Float) = FloatArray(3) { a[it] + (b[it] - a[it]) * t }
    private fun rgb(c: FloatArray, a: Float = 1f) =
        ((a.coerceIn(0f, 1f) * 255).toInt() shl 24) or (c[0].toInt().coerceIn(0, 255) shl 16) or (c[1].toInt().coerceIn(0, 255) shl 8) or c[2].toInt().coerceIn(0, 255)

    /** Stunden ab Sonnenaufgang gerechnet, damit Orte mit Sonnenuntergang nach Mitternacht stimmen. */
    internal fun palette(hour: Double, rise: Double, set: Double, k: Kind): List<FloatArray> {
        val (_, day) = arcOf(hour, rise, set)
        fun rel(h: Double) = ((h - rise) % 24 + 24) % 24
        val len = rel(set); val h = rel(hour)
        val p = if (rise == set || set - rise >= 24) (if (day) DAY else NIGHT) else {
            val d = min(1.8, len / 3)
            val keys = listOf(0.0 to DAWN, d to DAY, len - d to DAY, max(len - .3, d) to DUSK, len + .4 to DUSK, len + 1.6 to NIGHT, 24 - 1.3 to NIGHT, 24.0 to DAWN).sortedBy { it.first }
            val i = (keys.indexOfLast { it.first <= h }).coerceIn(0, keys.size - 2)
            val f = ((h - keys[i].first) / max(1e-6, keys[i + 1].first - keys[i].first)).toFloat().coerceIn(0f, 1f)
            keys[i].second.mapIndexed { j, c -> mix(c, keys[i + 1].second[j], f) }
        }
        val g = when (k) { Kind.CLOUD -> .42f; Kind.RAIN, Kind.SLEET -> .58f; Kind.STORM -> .72f; Kind.SNOW -> .45f; Kind.FOG -> .6f; else -> 0f }
        val l = if (day) 1f else .35f
        val grey = when (k) { Kind.SNOW, Kind.FOG -> floatArrayOf(150f, 170f, 182f); Kind.STORM -> floatArrayOf(42f, 52f, 70f); else -> floatArrayOf(84f, 112f, 124f) }
        val w = floatArrayOf(.55f, .85f, 1.15f, .75f, .18f)
        return p.mapIndexed { j, c -> mix(c, FloatArray(3) { grey[it] * l * w[j] }, g) }
    }

    private fun spruce(p: Path, x: Float, y: Float, h: Float, r: Rnd) {
        val w = h * .19f; val n = if (h > 120) 15 else 9
        p.moveTo(x, y - h)
        for (i in 1..n) { val q = i / n.toFloat(); p.lineTo(x + w * q * (.8f + r.next() * .45f), y - h * (1 - q) + h * .035f); p.lineTo(x + w * q * .42f, y - h * (1 - q) - h * .01f) }
        p.lineTo(x + w * .1f, y); p.lineTo(x - w * .1f, y)
        for (i in n downTo 1) { val q = i / n.toFloat(); val z = (i - 1) / n.toFloat(); p.lineTo(x - w * q * (.8f + r.next() * .45f), y - h * (1 - q) + h * .035f); if (z > 0) p.lineTo(x - w * z * .42f, y - h * (1 - z) - h * .01f) }
        p.close()
    }

    fun paint(c: Canvas, w: Float, h: Float, hour: Double, rise: Double, set: Double, k: Kind) {
        val p = palette(hour, rise, set, k)
        val u = min(h, w * 1.7f); val hz = h * .62f
        val (f, day) = arcOf(hour, rise, set)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG)
        fun fill(s: Shader?, col: Int = -1) { paint.shader = s; paint.color = col }
        fill(LinearGradient(0f, 0f, 0f, hz * 1.08f, intArrayOf(rgb(p[0]), rgb(p[1]), rgb(p[2])), floatArrayOf(0f, .55f, 1f), Shader.TileMode.CLAMP)); c.drawRect(0f, 0f, w, h, paint)
        val r = Rnd(77); val clear = k == Kind.SUN || k == Kind.PART
        val fromSun = min(((hour - set) % 24 + 24) % 24, ((rise - hour) % 24 + 24) % 24)
        val dark = if (day) 0f else if (rise == set) 1f else (min(fromSun, 1.5) / 1.5).toFloat()
        if (clear && dark > .1f) for (i in 0 until 150) {
            fill(null, rgb(floatArrayOf(255f, 255f, 255f), dark * (.2f + r.next() * .7f)))
            val s = r.next() * 1.5f + .3f; val x = r.next() * w; val y = r.next() * hz * .85f; c.drawRect(x, y, x + s, y + s, paint)
        }
        val sx = w * (.12f + .76f * f.toFloat()); val sy = hz - (sin(f * PI) * h * .2).toFloat()
        val lamp = if (day) floatArrayOf(255f, 236f, 190f) else floatArrayOf(225f, 236f, 255f)
        if (clear || k == Kind.CLOUD) {
            val al = if (clear) 1f else .35f
            fill(RadialGradient(sx, sy, u * .42f, rgb(lamp, .5f * al), rgb(lamp, 0f), Shader.TileMode.CLAMP)); c.drawRect(0f, 0f, w, h, paint)
            fill(null, rgb(lamp, al)); c.drawCircle(sx, sy, if (day) u * .03f else u * .024f, paint)
        }
        val n = when (k) { Kind.SUN -> 4; Kind.PART -> 12; Kind.CLOUD -> 26; Kind.RAIN, Kind.SLEET -> 30; Kind.STORM -> 34; Kind.SNOW -> 24; Kind.FOG -> 14 }
        val path = Path()
        fill(null, rgb(mix(p[1], if (k == Kind.STORM) floatArrayOf(16f, 20f, 32f) else floatArrayOf(255f, 240f, 232f), if (k == Kind.STORM) .5f else .3f * if (day) 1f else .5f), .28f))
        for (i in 0 until n) {
            val y = hz * (.12f + r.next() * .75f); val x = r.next() * w; val l = u * (.12f + r.next() * .36f); val t = u * (.004f + r.next() * if (n > 20) .045f else .012f)
            path.rewind(); path.moveTo(x - l, y); path.quadTo(x - l * .2f, y - t * 2, x + l * .3f, y - t * .6f); path.quadTo(x + l * .7f, y - t, x + l, y + t * .2f); path.quadTo(x, y + t, x - l, y); c.drawPath(path, paint)
        }
        fun ridge(b: Float, amp: Float, fr: Float, t: Float, tree: Float, seed: Long) {
            val q = Rnd(seed); val a = FloatArray(3) { q.next() * 9 }
            fun yy(x: Float) = b - amp * (.5f + .5f * sin(x / u * fr + a[0])) - amp * .35f * sin(x / u * fr * 2.7f + a[1]) - amp * .12f * sin(x / u * fr * 7 + a[2])
            val g = LinearGradient(0f, b - amp * 2, 0f, b + u * .3f, rgb(mix(p[3], p[4], t)), rgb(mix(p[3], p[4], max(0f, t - .24f))), Shader.TileMode.CLAMP)
            path.rewind(); path.moveTo(0f, h); var x = 0f; while (x <= w + 6) { path.lineTo(x, yy(x)); x += 6 }; path.lineTo(w, h); path.close(); fill(g); c.drawPath(path, paint)
            if (tree > 0) { path.rewind(); x = -10f; while (x < w + 10) { spruce(path, x, yy(x) + 3, tree * (.5f + q.next() * .75f), q); x += tree * (.16f + q.next() * .3f) }; c.drawPath(path, paint) }
        }
        ridge(hz, u * .1f, 4f, 0f, 0f, 5); ridge(hz + u * .03f, u * .075f, 5f, .25f, u * .035f, 12); ridge(hz + u * .075f, u * .07f, 4.5f, .48f, u * .07f, 31)
        val ly = hz + u * .115f
        fill(LinearGradient(0f, ly, 0f, h, intArrayOf(rgb(mix(mix(p[2], p[1], .62f), p[4], .12f)), rgb(mix(p[1], p[4], .5f)), rgb(p[4])), floatArrayOf(0f, .35f, 1f), Shader.TileMode.CLAMP))
        path.rewind(); path.moveTo(0f, ly + u * .03f); path.quadTo(w * .5f, ly - u * .012f, w, ly + u * .02f); path.lineTo(w, h); path.lineTo(0f, h); path.close(); c.drawPath(path, paint)
        if (clear) for (i in 0 until 20) {
            fill(null, rgb(if (day || dark < .6f) floatArrayOf(255f, 225f, 180f) else floatArrayOf(215f, 230f, 255f), .32f * (1 - i / 20f)))
            val a = u * (.02f + r.next() * .07f); val x = sx - a / 2 + (r.next() - .5f) * u * .05f; val y = ly + u * .012f + i * u * .012f; c.drawRect(x, y, x + a, y + 1.6f, paint)
        }
        fill(null, rgb(p[4]))
        for ((x0, dir, seed) in listOf(Triple(0f, 1f, 9L), Triple(w, -1f, 21L))) {
            val q = Rnd(seed); path.rewind()
            for (i in 0 until 7) spruce(path, x0 + dir * u * (i * .052f - .02f), h - u * (.02f - i * .004f) + u * .05f, u * (.62f - i * .075f) * (.85f + q.next() * .3f), q)
            c.drawPath(path, paint)
        }
        path.rewind(); path.moveTo(0f, h); path.lineTo(0f, h - u * .09f); path.quadTo(w * .5f, h - u * .02f, w, h - u * .1f); path.lineTo(w, h); path.close(); c.drawPath(path, paint)
    }

    fun bitmap(w: Int, h: Int, density: Float, hour: Double, rise: Double, set: Double, k: Kind): Bitmap {
        val b = Bitmap.createBitmap(max(1, w), max(1, h), Bitmap.Config.ARGB_8888)
        val c = Canvas(b); c.scale(density, density); paint(c, w / density, h / density, hour, rise, set, k)
        return b
    }

    fun moves(k: Kind) = k == Kind.RAIN || k == Kind.SLEET || k == Kind.SNOW || k == Kind.STORM || k == Kind.FOG

    private val drops = Rnd(4711).let { r -> Array(150) { floatArrayOf(r.next(), r.next(), r.next()) } }
    private val moving = ThreadLocal.withInitial { Paint(Paint.ANTI_ALIAS_FLAG) } // Teilen zeichnet neben der bewegten Landschaft

    /** Regen, Schnee, Blitz oder Nebelschwaden zur Zeit [t] in Sekunden. */
    fun weather(c: Canvas, w: Float, h: Float, k: Kind, t: Float) {
        val p = moving.get()!!; p.shader = null
        when (k) {
            Kind.RAIN, Kind.SLEET, Kind.STORM -> {
                p.style = Paint.Style.STROKE; p.strokeWidth = 1.1f; p.color = 0x55CFEAF8
                for ((a, b, z) in drops) { val y = ((b + t * (1 + z * .7f)) % 1f) * h * 1.1f - 20; val x = (a * 1.2f * w - y * .12f + w) % w; c.drawLine(x, y, x - 2.5f - z * 2, y + 12 + z * 14, p) }
                val q = t % 7
                if (k == Kind.STORM && q < .28f) {
                    // Ein weiches Aufhellen, kein Flackern (Lichtempfindlichkeit)
                    p.style = Paint.Style.FILL; p.color = ((sin(q / .28f * PI) * 60).toInt() shl 24) or 0xD2DCFF; c.drawRect(0f, 0f, w, h, p)
                    val r = Rnd(floor(t / 7).toLong() * 91 + 7); var x = w * (.3f + r.next() * .4f); var y = 0f
                    p.style = Paint.Style.STROKE; p.color = 0xFFF4F2FF.toInt(); p.strokeWidth = 2f
                    while (y < h * .55f) { val nx = x + (r.next() - .5f) * 36; val ny = y + 14 + r.next() * 22; c.drawLine(x, y, nx, ny, p); x = nx; y = ny }
                }
                p.style = Paint.Style.FILL
            }
            Kind.SNOW -> { p.style = Paint.Style.FILL; p.color = 0xD0FFFFFF.toInt(); for ((a, b, z) in drops) c.drawCircle((a * w + sin(t * .7f + a * 30) * 14 + w) % w, ((b + t * (.05f + z * .07f)) % 1f) * h, .8f + z * 2.2f, p) }
            Kind.FOG -> { p.style = Paint.Style.FILL; for (i in 0 until 5) { val y = h * (.42f + i * .09f) + sin(t * .25f + i) * 12
                p.color = -1; p.shader = LinearGradient(0f, y - 50, 0f, y + 50, intArrayOf(0x00DFE9EC, 0x38DFE9EC, 0x00DFE9EC), null, Shader.TileMode.CLAMP); c.drawRect(0f, y - 50, w, y + 50, p) } }
            else -> Unit
        }
    }
}
