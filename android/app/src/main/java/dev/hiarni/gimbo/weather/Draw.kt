package dev.hiarni.gimbo.weather

import android.content.Context
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import androidx.core.content.res.ResourcesCompat
import androidx.core.graphics.PathParser
import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.WeekFields
import java.util.Locale
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** Schriftfarben und Schatten einer Anzeige; dieselben Zeichnungen stehen in der App und in den Widgets. */
class Look(val ink: Int, val accent: Int = MOSS, val shadow: Boolean = false, val units: Units, val warm: Boolean = true) {
    /** Auf hellem Grund dunkler, sonst ist der Mond nicht zu sehen. */
    val moon get() = if ((ink shr 8 and 255) < 110) 0xFF8090CC.toInt() else 0xFFE6EEFF.toInt()
    fun dim(a: Float = .72f) = (ink and 0xFFFFFF) or (((ink ushr 24) * a).toInt() shl 24)
    companion object { const val MOSS = 0xFFA5C687.toInt() }
}

object Draw {
    lateinit var thin: Typeface private set
    lateinit var light: Typeface private set
    lateinit var script: Typeface private set

    fun init(ctx: Context) {
        if (::thin.isInitialized) return
        script = ResourcesCompat.getFont(ctx, R.font.allura)!!
        light = ResourcesCompat.getFont(ctx, R.font.jost_light)!!
        thin = ResourcesCompat.getFont(ctx, R.font.jost_thin)!!
    }

    const val BLUE = 0xFF6CC3EF.toInt()
    const val SUN = 0xFFFFC21A.toInt()

    private fun path(s: String): Path = PathParser.createPathFromPathData(s)!!
    private val cloud by lazy { path("M9 25h15a6 6 0 0 0 1-11.9A8.5 8.5 0 0 0 8.8 12.5 6.3 6.3 0 0 0 9 25z") }
    private val sun by lazy { path("M10.5 16a5.5 5.5 0 1 0 11 0a5.500 5.500 0 1 0-11 0M16 5v3M16 24v3M5 16h3M24 16h3M8.200 8.200l2.100 2.100M21.700 21.700l2.100 2.100M8.200 23.800l2.100-2.100M21.700 10.300l2.100-2.100") }
    private val moon by lazy { path("M21 19.500A8.500 8.500 0 0 1 12.500 8a8.500 8.500 0 1 0 8.500 11.500z") }
    private val fog by lazy { path("M6 11h17M9 15h17M5 19h18M10 23h14") }
    private val rain by lazy { path("M11 24l-1.500 4M17 24l-1.500 4M23 24l-1.500 4") }
    private val snow by lazy { path("M11 23v5M8.800 24.300l4.400 2.500M13.200 24.300l-4.400 2.500M20 23v5M17.800 24.300l4.400 2.500M22.200 24.300l-4.400 2.500") }
    private val sleet by lazy { path("M10 24l-1.500 4M22 24l-1.500 4") }
    private val flake by lazy { path("M16 23v5M13.800 24.300l4.400 2.500M18.200 24.300l-4.400 2.500") }
    private val bolt by lazy { path("M17 22l-3 4h4l-3 4") }

    fun pen(look: Look, color: Int = look.ink, width: Float = 1.5f) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = width; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND; this.color = color; shade(look)
    }
    fun ink(look: Look, size: Float, color: Int = look.ink, face: Typeface = light, align: Paint.Align = Paint.Align.LEFT) = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
        textSize = size; typeface = face; textAlign = align; this.color = color; shade(look)
    }
    private fun Paint.shade(look: Look) { if (look.shadow) setShadowLayer(2.4f, 0f, .8f, 0x99000000.toInt()) }

    /** Text, bei Bedarf schmaler gesetzt, damit er in [max] passt. */
    fun text(c: Canvas, s: String, x: Float, y: Float, p: Paint, max: Float = 0f) {
        if (max > 0) { p.textScaleX = 1f; val w = p.measureText(s); if (w > max) { val size = p.textSize; p.textSize = size * max(.6f, max / w); if (p.measureText(s) > max) p.textScaleX = max / p.measureText(s); c.drawText(s, x, y, p); p.textSize = size; p.textScaleX = 1f; return } }
        c.drawText(s, x, y, p)
    }

    /** Liniensymbol 32 × 32, auf [size] gebracht. */
    fun icon(c: Canvas, k: Kind, day: Boolean, x: Float, y: Float, size: Float, look: Look, width: Float = 1.5f) {
        val dark = (look.ink shr 8 and 255) < 110 // dunkle Schrift, also heller Grund: kräftigere Farben
        val gold = if (!look.warm) look.ink else if (dark) 0xFFEFA91A.toInt() else 0xFFFFD15C.toInt(); val pale = if (!look.warm) look.ink else if (dark) look.moon else 0xFFDFE8FF.toInt(); val wet = if (!look.warm) look.ink else if (dark) 0xFF2F8FCB.toInt() else 0xFF7FD0F5.toInt()
        c.save(); c.translate(x, y); c.scale(size / 32, size / 32)
        fun draw(p: Path, col: Int = look.ink, dx: Float = 0f, dy: Float = 0f, s: Float = 1f) { c.save(); c.translate(dx, dy); c.scale(s, s); c.drawPath(p, pen(look, col, width / s)); c.restore() }
        when (k) {
            Kind.SUN -> if (day) draw(sun, gold) else draw(moon, pale)
            Kind.PART -> {
                // Die Wolke deckt die Sonne ab, sonst kreuzen sich die Linien
                c.save(); c.clipOutPath(Path(cloud).apply { offset(-1f, 3f) })
                if (day) draw(sun, gold, 9f, -3f, .72f) else draw(moon, pale, 9f, -4f, .68f)
                c.restore(); draw(cloud, dx = -1f, dy = 3f)
            }
            Kind.CLOUD -> draw(cloud)
            Kind.FOG -> draw(fog)
            Kind.RAIN -> { draw(cloud, dy = -5f); draw(rain, wet) }
            Kind.SNOW -> { draw(cloud, dy = -5f); draw(snow) }
            Kind.SLEET -> { draw(cloud, dy = -5f); draw(sleet, wet); draw(flake) }
            Kind.STORM -> { draw(cloud, dy = -5f); draw(bolt, gold) }
        }
        c.restore()
    }

    /** Zeichnung mit fester Größe mittig in die Fläche einpassen. */
    private inline fun fit(c: Canvas, w: Float, h: Float, vw: Float, vh: Float, draw: () -> Unit) {
        val s = min(w / vw, h / vh); c.save(); c.translate((w - vw * s) / 2, (h - vh * s) / 2); c.scale(s, s); draw(); c.restore()
    }

    /** Tagesbogen: Sonne oder Mond wandert, links das Symbol, rechts Temperatur und Regenwahrscheinlichkeit. 200 × 118. */
    fun arc(c: Canvas, w: Float, h: Float, f: Forecast, time: Long, look: Look) = fit(c, w, h, 200f, 112f) {
        val n = f.at(time); val d = f.days[f.today(time)]; val hour = f.hours[f.hourAt(time)]
        val (q, day) = f.sun(d).let { (a, b) -> arcOf(f.clock(time), a, b) }
        val a = Math.PI * (1 - q)
        c.drawArc(RectF(18f, 14f, 182f, 178f), 180f, 180f, false, pen(look, look.dim(.85f), 2f))
        c.drawCircle(100 + 82 * cos(a).toFloat(), 96 - 82 * sin(a).toFloat(), 7.5f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = if (day) (if (look.warm) SUN else look.ink) else if (look.warm) look.moon else look.ink; if (look.shadow) setShadowLayer(3f, 0f, 1f, 0x66000000) })
        icon(c, Kind.of(n.code), day, 38f, 48f, 52f, look, 1.3f)
        c.drawLine(100f, 50f, 100f, 100f, pen(look, look.dim(.7f), 1f))
        text(c, look.units.temp(n.temp), 109f, 81f, ink(look, 38f), 62f)
        // Fällt gerade etwas, zählt die Menge; „8 % Regen“ neben einer Regenwolke wäre Unsinn
        val falling = Kind.of(n.code) >= Kind.RAIN
        text(c, if (falling) (if (hour.rain >= .1) look.units.rain(hour.rain) else if (Kind.of(n.code) == Kind.SNOW) t("Flocken", "Flakes") else t("Tropfen", "Drops")) else if (hour.chance.isNaN()) look.units.wind(n.wind) else t("${look.units.plain(hour.chance)} % Regen", "${look.units.plain(hour.chance)} % rain"), 109f, 99f, ink(look, 12.5f), 62f)
    }

    fun five(c: Canvas, w: Float, h: Float, f: Forecast, time: Long, look: Look, n: Int = 5) = fit(c, w, h, 64f * n, 108f) {
        val from = f.today(time); val today = f.date(time)
        for (i in 0 until n) {
            val d = f.days.getOrNull(from + i) ?: break; val x = 64f * i + 32; val date = f.day(d.time)
            text(c, dayName(date, today), x, 14f, ink(look, 15f, align = Paint.Align.CENTER), 60f)
            text(c, dayNumber(date), x, 29f, ink(look, 12f, look.dim(), align = Paint.Align.CENTER))
            icon(c, Kind.of(d.code), true, x - 17, 35f, 34f, look)
            text(c, look.units.temp(d.max), x + 2, 87f, ink(look, 17f, align = Paint.Align.CENTER)); text(c, look.units.temp(d.min), x + 2, 104f, ink(look, 13f, look.dim(), align = Paint.Align.CENTER))
        }
    }

    /** Temperaturverlauf ab [from] über [n] Stunden mit Niederschlag. 336 × 118. */
    fun curve(c: Canvas, w: Float, h: Float, f: Forecast, from: Int, look: Look, n: Int = 24) = fit(c, w, h, 340f, 118f) {
        val hs = f.hours.drop(from).take(n); if (hs.size < 2) return@fit
        val lo = hs.minOf { it.temp }; val hi = hs.maxOf { it.temp }; val m = max(1.0, hs.maxOf { it.rain })
        fun x(i: Int) = 14 + i * 312f / (n - 1)
        fun y(v: Double) = (68 - (v - lo) / max(1.0, hi - lo) * 22).toFloat()
        val p = Path(); hs.forEachIndexed { i, v -> if (i == 0) p.moveTo(x(0), y(v.temp)) else p.lineTo(x(i), y(v.temp)) }
        c.drawPath(p, pen(look, look.ink, 2f))
        val bar = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = BLUE }
        hs.forEachIndexed { i, v -> if (v.rain >= .05) { val b = max(1.5f, (v.rain / m * 20).toFloat()); c.drawRoundRect(x(i) - 4, 98 - b, x(i) + 4, 98f, 1.5f, 1.5f, bar) } }
        val k = ink(look, 13f); val s = ink(look, 12f, look.dim(.85f), align = Paint.Align.CENTER)
        for (i in hs.indices step 4) {
            icon(c, Kind.of(hs[i].code), hs[i].day, x(i) - 9, 0f, 20f, look, 1.9f)
            text(c, look.units.temp(hs[i].temp), x(i) - 7, y(hs[i].temp) - 7, k); text(c, Hours.short(f.clock(hs[i].time).toInt()), x(i), 113f, s)
        }
    }

    /** Balken vom Tiefst- zum Höchstwert; [far] blass dahinter: so weit streuen die Modellläufe. */
    fun range(c: Canvas, x: Float, y: Float, w: Float, h: Float, a: Float, b: Float, look: Look, far: Pair<Float, Float>? = null) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG); p.color = look.dim(.16f); c.drawRoundRect(x, y, x + w, y + h, h / 2, h / 2, p)
        if (far != null) { p.color = look.dim(if ((look.ink shr 8 and 255) < 110) .24f else .34f); c.drawRoundRect(x + w * far.first.coerceIn(0f, 1f), y, x + w * far.second.coerceIn(0f, 1f), y + h, h / 2, h / 2, p) }
        p.color = -1; p.shader = LinearGradient(x, 0f, x + w, 0f, 0xFF74C8EE.toInt(), 0xFFF5D060.toInt(), Shader.TileMode.CLAMP)
        c.drawRoundRect(x + w * a, y, max(x + w * b, x + w * a + h), y + h, h / 2, h / 2, p)
    }

    fun list(c: Canvas, w: Float, h: Float, f: Forecast, time: Long, look: Look) {
        val rows = (h / w * 330 / 28).toInt().coerceIn(2, 14)
        fit(c, w, h, 330f, rows * 28f) {
            val from = f.today(time); val ds = f.days.drop(from).take(rows); val lo = ds.minOf { it.min }; val hi = ds.maxOf { it.max }
            ds.forEachIndexed { i, d ->
                val y = i * 28f; val date = f.day(d.time); val span = max(1.0, hi - lo)
                text(c, dayName(date, f.date(time)) + if (i > 0) " ${dayNumber(date)}" else "", 4f, y + 20, ink(look, 16f), 74f)
                icon(c, Kind.of(d.code), true, 84f, y + 2, 24f, look)
                text(c, look.units.temp(d.min), 152f, y + 20, ink(look, 16f, look.dim(), align = Paint.Align.RIGHT)); text(c, look.units.temp(d.max), 326f, y + 20, ink(look, 16f, align = Paint.Align.RIGHT))
                range(c, 164f, y + 12, 118f, 5f, ((d.min - lo) / span).toFloat(), ((d.max - lo) / span).toFloat(), look)
            }
        }
    }

    /** Fächer der Höchstwerte über die Tage: außen 80, innen 50 Prozent der Läufe, die Linie ist die Mitte. */
    fun fan(c: Canvas, w: Float, h: Float, l: List<Spread>, names: List<String>, look: Look, d: Float) {
        if (l.size < 2) return; val lo = l.minOf { Spread.at(it.max, .1) }; val hi = l.maxOf { Spread.at(it.max, .9) }; val left = 34 * d; val right = w - 6 * d; val top = 10 * d; val low = h - 26 * d
        fun x(i: Int) = left + i * (right - left) / (l.size - 1)
        fun y(v: Double) = (low - (v - lo) / max(1.0, hi - lo) * (low - top)).toFloat()
        for (v in listOf(lo, (lo + hi) / 2, hi)) { c.drawLine(left, y(v), right, y(v), pen(look, look.dim(.16f), d)); text(c, look.units.temp(v), left - 6 * d, y(v) + 4 * d, ink(look, 12 * d, look.dim(.85f), align = Paint.Align.RIGHT)) }
        for ((q, a) in listOf(.1 to 70, .25 to 120)) { val p = Path(); for (i in l.indices) { val v = y(Spread.at(l[i].max, 1 - q)); if (i == 0) p.moveTo(x(i), v) else p.lineTo(x(i), v) }; for (i in l.indices.reversed()) p.lineTo(x(i), y(Spread.at(l[i].max, q))); p.close()
            c.drawPath(p, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xF5B04C or (a shl 24) }) }
        val p = Path(); for (i in l.indices) { val v = y(Spread.at(l[i].max, .5)); if (i == 0) p.moveTo(x(i), v) else p.lineTo(x(i), v) }; c.drawPath(p, pen(look, look.ink, 2 * d))
        for (i in l.indices step 3) text(c, names[i], x(i), h - 5 * d, ink(look, 12 * d, look.dim(.85f), align = if (i == 0) Paint.Align.LEFT else if (i == l.size - 1) Paint.Align.RIGHT else Paint.Align.CENTER))
    }

    /** Höchste Wellen je Tag. */
    fun waves(c: Canvas, w: Float, h: Float, l: List<Double>, names: List<String>, look: Look, d: Float) {
        val top = max(1.0, l.maxOrNull() ?: 1.0); val step = w / l.size; val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = BLUE }; val k = ink(look, 12 * d, align = Paint.Align.CENTER); val s = ink(look, 12 * d, look.dim(.85f), align = Paint.Align.CENTER)
        l.forEachIndexed { i, v -> val x = step * (i + .5f); val b = max(3 * d, (v / top * (h - 44 * d)).toFloat()); c.drawRoundRect(x - min(13 * d, step * .36f), h - 22 * d - b, x + min(13 * d, step * .36f), h - 22 * d, 4 * d, 4 * d, p)
            text(c, look.units.waveValue(v), x, h - 27 * d - b, k); text(c, names[i], x, h - 5 * d, s, step) }
    }

    fun wind(c: Canvas, w: Float, h: Float, dir: Double, speed: Double, look: Look) = fit(c, w, h, 120f, 120f) {
        c.drawCircle(60f, 60f, 48f, pen(look, look.dim(.85f), 1.5f).apply { strokeCap = Paint.Cap.BUTT; pathEffect = DashPathEffect(floatArrayOf(1.5f, 6.04f), 0f) })
        c.save(); c.rotate((if (dir.isNaN()) 0.0 else dir).toFloat() + 180, 60f, 60f)
        val p = pen(look, if (look.warm) 0xFFFF9478.toInt() else look.ink, 2.5f); c.drawLine(60f, 7f, 60f, 20f, p); c.drawLine(54f, 14f, 60f, 7f, p); c.drawLine(66f, 14f, 60f, 7f, p); c.restore()
        text(c, look.units.windValue(speed), 60f, 66f, ink(look, 28f, align = Paint.Align.CENTER)); text(c, "${compass(dir)} · ${look.units.windUnit}", 60f, 82f, ink(look, 11.5f, look.dim(.9f), align = Paint.Align.CENTER))
    }

    /** Monatsblatt mit handschriftlichem Namen. */
    fun month(c: Canvas, w: Float, h: Float, today: LocalDate, look: Look) = fit(c, w, h, 300f, 252f) {
        val name = today.month.getDisplayName(java.time.format.TextStyle.FULL_STANDALONE, words())
        text(c, name, 150f, 52f, ink(look, 58f, look.accent, script, Paint.Align.CENTER), 280f)
        val first = WeekFields.of(Locale.getDefault()).firstDayOfWeek; val ym = YearMonth.from(today)
        val skip = Math.floorMod(ym.atDay(1).dayOfWeek.value - first.value, 7); val p = ink(look, 16f, align = Paint.Align.CENTER); val s = ink(look, 12f, look.dim(), align = Paint.Align.CENTER)
        val rows = (skip + ym.lengthOfMonth() + 6) / 7; val step = 160f / rows
        for (i in 0 until 7) text(c, first.plus(i.toLong()).getDisplayName(java.time.format.TextStyle.SHORT, words()).take(2), 24f + i * 42, 82f, s)
        for (d in 1..ym.lengthOfMonth()) {
            val i = skip + d - 1; val x = 24f + (i % 7) * 42; val y = 88 + (i / 7) * step + step * .68f
            if (d == today.dayOfMonth) { c.drawCircle(x, y - 5.5f, 13f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = look.accent }); text(c, "$d", x, y, ink(Look(0xFF10201A.toInt(), units = look.units), 16f, align = Paint.Align.CENTER)) }
            else text(c, "$d", x, y, p)
        }
    }

    /** Eine Zeile: nächste Regenzeit oder die stärkste Warnung. */
    fun line(c: Canvas, w: Float, h: Float, r: Report, time: Long, look: Look) {
        val vw = (w / h * 64).coerceIn(180f, 420f)
        fit(c, w, h, vw, 64f) {
            val f = r.forecast; val n = f.at(time); val warn = r.warnings?.list?.filter { it.to > time }?.maxByOrNull { it.level }
            val rain = f.nextRain(time); val kind = if (rain != null) Kind.of(f.hours[f.hourAt(rain)].code).let { if (it.ordinal < Kind.RAIN.ordinal) Kind.RAIN else it } else Kind.of(n.code)
            if (warn != null) triangle(c, 8f, 10f, 40f, warnColor(warn.level)) else icon(c, kind, n.day, 4f, 6f, 50f, look)
            text(c, warn?.title ?: f.rainText(time), 62f, 29f, ink(look, 20f), vw - 66)
            text(c, if (warn != null) f.span(warn, time) + ", " + f.rainText(time) else t("Böen bis ${look.units.wind(f.days[f.today(time)].gust)}", "Gusts up to ${look.units.wind(f.days[f.today(time)].gust)}"), 62f, 49f, ink(look, 14f, look.dim(.85f)), vw - 66)
        }
    }

    fun warnColor(level: Int) = when (level) { 1 -> 0xFFF6CF45.toInt(); 2 -> 0xFFF7923A.toInt(); else -> 0xFFE5484D.toInt() }
    fun triangle(c: Canvas, x: Float, y: Float, s: Float, color: Int) {
        val p = Path(); p.moveTo(x + s / 2, y + s * .08f); p.lineTo(x + s * .96f, y + s * .9f); p.lineTo(x + s * .04f, y + s * .9f); p.close()
        c.drawPath(p, Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color; style = Paint.Style.FILL_AND_STROKE; strokeWidth = s * .08f; strokeJoin = Paint.Join.ROUND })
        val k = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = 0xFF241400.toInt(); strokeWidth = s * .08f; strokeCap = Paint.Cap.ROUND }
        c.drawLine(x + s / 2, y + s * .38f, x + s / 2, y + s * .6f, k); c.drawPoint(x + s / 2, y + s * .76f, k)
    }

    fun moon(c: Canvas, w: Float, h: Float, phase: Double, look: Look, south: Boolean = false) = fit(c, w, h, 40f, 40f) {
        if (south) c.scale(-1f, 1f, 20f, 20f) // dort nimmt er von links zu
        c.drawCircle(20f, 20f, 17f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = look.dim(.16f) })
        // Beleuchteter Teil: Halbkreis plus oder minus halbe Ellipse
        val r = 17f; val k = cos(2 * Math.PI * phase).toFloat(); val p = Path(); val right = phase < .5
        p.arcTo(RectF(20 - r, 20 - r, 20 + r, 20 + r), -90f, if (right) 180f else -180f, true)
        val e = r * kotlin.math.abs(k); val back = if (right) k > 0 else k <= 0
        if (e > .01f) p.arcTo(RectF(20 - e, 20 - r, 20 + e, 20 + r), 90f, if (back) -180f else 180f, false)
        p.close(); c.drawPath(p, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = look.moon })
        c.drawCircle(20f, 20f, 17f, pen(Look(look.dim(.4f), units = look.units), width = .8f))
    }
}
