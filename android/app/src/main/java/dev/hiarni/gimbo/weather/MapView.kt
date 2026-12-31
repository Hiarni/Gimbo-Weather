package dev.hiarni.gimbo.weather

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

/** Ausschnitt der Karte: Mitte in Mercator, Zoomstufe wie üblich (256 dp je Kachel). */
class MapState(lat: Double, lon: Double, zoom: Double) {
    var x by mutableDoubleStateOf(Mercator.x(lon)); var y by mutableDoubleStateOf(Mercator.y(lat)); var z by mutableDoubleStateOf(zoom)
    var w by mutableFloatStateOf(0f); var h = 0f; var density = 1f
    /** Sind alle sichtbaren Kacheln einer Quelle geladen? Setzt die Karte. */
    var ready: (TileSource) -> Boolean = { true }
    /** Wartet beim Abspielen kurz auf das nächste Bild, damit kein halbes erscheint. */
    suspend fun await(s: TileSource?) { if (s != null) kotlinx.coroutines.withTimeoutOrNull(4000) { while (!ready(s)) kotlinx.coroutines.delay(60) } }
    val world get() = 256 * 2.0.pow(z) * density
    fun sx(mx: Double): Float { var d = mx - x; if (d > .5) d -= 1 else if (d < -.5) d += 1; return (d * world + w / 2).toFloat() }
    fun sy(my: Double) = ((my - y) * world + h / 2).toFloat()
    fun mx(px: Float) = x + (px - w / 2) / world
    fun my(py: Float) = y + (py - h / 2) / world
    fun go(lat: Double, lon: Double, zoom: Double = z) { x = Mercator.x(lon); y = Mercator.y(lat); z = zoom; clamp() }
    fun zoomBy(f: Double, px: Float = w / 2, py: Float = h / 2) { val a = mx(px); val b = my(py); z = (z + ln(f) / ln(2.0)).coerceIn(2.0, 10.0); x = a - (px - w / 2) / world; y = b - (py - h / 2) / world; clamp() }
    /** Ausschnitt so wählen, dass beide Ecken mit Rand hineinpassen; Orte beiderseits der Datumsgrenze auf dem kurzen Weg. */
    fun fit(points: List<Pair<Double, Double>>) { if (points.isEmpty() || w <= 0) return; val a = Mercator.x(points[0].second); val xs = points.map { Mercator.x(it.second).let { v -> if (v - a > .5) v - 1 else if (v - a < -.5) v + 1 else v } }; val ys = points.map { Mercator.y(it.first) }
        x = (xs.min() + xs.max()) / 2; y = (ys.min() + ys.max()) / 2; z = min(ln(w * .8 / ((xs.max() - xs.min()).coerceAtLeast(1e-6) * 256 * density)), ln(h * .74 / ((ys.max() - ys.min()).coerceAtLeast(1e-6) * 256 * density))).div(ln(2.0)).coerceIn(2.0, 9.0); clamp() }
    fun pan(dx: Float, dy: Float) { x -= dx / world; y -= dy / world; clamp() }
    fun clamp() { x = ((x % 1) + 1) % 1; val e = if (h > 0) h / 2 / world else 0.0; y = if (e >= .5) .5 else y.coerceIn(e, 1 - e) }
}

/** Fliegende Windstriche: Spuren in Kartenkoordinaten, sie wandern beim Verschieben richtig mit. */
private class Wind {
    val n = 320; val len = 10
    val px = Array(n) { FloatArray(len) }; val py = Array(n) { FloatArray(len) }; val age = IntArray(n) { (Math.random() * 70).toInt() + 100 }
    var head = 0
    val lines = Array(len) { FloatArray(n * 4) }
    fun step(m: MapState, g: Grid, u: FloatArray, v: FloatArray) {
        val prev = head; head = (head + 1) % len
        val k = (.055 * m.density / m.world).toFloat()
        for (i in 0 until n) {
            if (++age[i] > 90) { val x = m.mx((Math.random() * m.w).toFloat()).toFloat(); val y = m.my((Math.random() * m.h).toFloat()).toFloat(); px[i].fill(x); py[i].fill(y); age[i] = (Math.random() * 45).toInt(); continue }
            val x = px[i][prev]; val y = py[i][prev]
            if (!g.has(x.toDouble(), y.toDouble())) { py[i].fill(-9f); continue } // außerhalb der Daten: aus dem Bild, bis er neu beginnt
            px[i][head] = x + g.sample(u, x.toDouble(), y.toDouble()) * k; py[i][head] = y + g.sample(v, x.toDouble(), y.toDouble()) * k
        }
    }
    fun draw(c: Canvas, m: MapState, p: Paint) {
        for (s in 0 until len - 1) {
            val a = (head + 1 + s) % len; val b = (a + 1) % len; val l = lines[s]
            for (i in 0 until n) { l[i * 4] = m.sx(px[i][a].toDouble()); l[i * 4 + 1] = m.sy(py[i][a].toDouble()); l[i * 4 + 2] = m.sx(px[i][b].toDouble()); l[i * 4 + 3] = m.sy(py[i][b].toDouble()) }
            p.alpha = 230 * (s + 1) / len; c.drawLines(l, p)
        }
    }
}

/** Fertige Zeichnungen eines Zeitpunkts aus dem Gitter. */
private class Baked(val grid: Grid, val i: Int, want: Set<String>) {
    val temp: Bitmap? = if ("temp" in want) Grid.image(grid.smooth(grid.fields["temp"]!![i]), Grid::tempColor) else null
    val rain: Bitmap? = if ("rain" in want) Grid.image(grid.smooth(grid.fields["rain"]!![i]), Grid::rainColor) else null
    val press: List<Pair<Int, FloatArray>> = if ("press" in want) grid.smooth(grid.fields["press"]!![i]).let { f ->
        val lo = f.min(); val hi = f.max(); val step = if (hi - lo < 12) 1 else if (hi - lo < 26) 2 else 4
        ((lo / step).toInt()..(hi / step).toInt() + 1).map { it * step }.map { it to Grid.contour(f, it.toFloat()) }.filter { it.second.isNotEmpty() } } else emptyList()
}

class MapLook(val base: List<TileSource>, val radar: TileSource?, val ahead: List<TileSource> = emptyList(), val grid: Grid? = null, val time: Long = 0, val wind: Boolean = false, val temp: Boolean = false, val press: Boolean = false, val rain: Boolean = false, val labels: Boolean = true, val flash: TileSource? = null, /** Strecke: Farbe und Punkte in Mercator (x, y, x, y …). */ val route: List<Pair<Int, DoubleArray>> = emptyList())

@Composable
fun WeatherMap(m: MapState, look: MapLook, modifier: Modifier = Modifier, units: Units, still: Boolean = false, description: String = t("Karte", "Map"), mark: Place? = null,
               onTap: ((Double, Double) -> Unit)? = null, onMove: (() -> Unit)? = null, over: ((Canvas, MapState, Float) -> Unit)? = null) {
    val ctx = LocalContext.current
    val bias = remember(Store.settings.value) { Tiles.bias(ctx, Store.settings.value) }
    LaunchedEffect(Unit) { withContext(Dispatchers.IO) { Tiles.init(ctx); Atlas.load(ctx) }; tick.longValue++ }
    var baked by remember { mutableStateOf<Baked?>(null) }
    val g = look.grid; val gi = g?.index(look.time) ?: 0
    LaunchedEffect(g, gi, look.temp, look.press, look.rain) {
        baked = if (g == null) null else withContext(Dispatchers.Default) { Baked(g, gi, buildSet { if (look.temp) add("temp"); if (look.press) add("press"); if (look.rain) add("rain") }) }
    }
    val wind = remember { Wind() }; val painter = remember { MapPainter() }
    SideEffect { m.ready = { s -> m.w > 0 && painter.wanted(m, s, min(bias, 0.0)).all { (_, k) -> Tiles.settled(s, k[0], k[1], k[2]) } } }
    var clock by remember { mutableLongStateOf(0L) }
    if (Store.settings.value.motion && ((look.wind && g != null) || over != null)) LaunchedEffect(look.wind, g, gi) {
        while (true) { withFrameNanos { if (look.wind && g != null) wind.step(m, g, g.fields["u"]!![gi], g.fields["v"]!![gi]); clock = it }; kotlinx.coroutines.delay(26) }
    }
    // Ohne Bewegung: einmal vorrechnen, dann stehen die Striche
    if (look.wind && g != null && !Store.settings.value.motion) LaunchedEffect(g, gi, m.x, m.y, m.z) { repeat(40) { wind.step(m, g, g.fields["u"]!![gi], g.fields["v"]!![gi]) }; clock++ }
    val gestures = if (still) Modifier else Modifier.pointerInput(m) {
        var lastTap = 0L; var tapAt = Offset.Zero
        awaitEachGesture {
            val first = awaitFirstDown(requireUnconsumed = false); var moved = 0f; var up = first.uptimeMillis; var many = false
            while (true) {
                val e = awaitPointerEvent(); if (e.changes.any { it.isConsumed }) break
                val pan = e.calculatePan(); val zoom = e.calculateZoom(); moved += pan.getDistance(); if (e.changes.count { it.pressed } > 1) many = true
                if (moved > viewConfiguration.touchSlop || many) { m.pan(pan.x, pan.y); if (zoom != 1f) e.calculateCentroid(false).let { c -> if (c != Offset.Unspecified) m.zoomBy(zoom.toDouble(), c.x, c.y) }; onMove?.invoke(); e.changes.forEach { if (it.positionChanged()) it.consume() } }
                up = e.changes[0].uptimeMillis
                if (e.changes.none { it.pressed }) {
                    if (moved <= viewConfiguration.touchSlop && !many && up - first.uptimeMillis < 400) {
                        if (up - lastTap < 300 && (first.position - tapAt).getDistance() < 60 * density) { m.zoomBy(2.0, first.position.x, first.position.y); onMove?.invoke(); lastTap = 0 }
                        else { lastTap = up; tapAt = first.position; onTap?.invoke(Mercator.lat(m.my(first.position.y)), (Mercator.lon(m.mx(first.position.x)) + 540) % 360 - 180) }
                    }
                    break
                }
            }
        }
    }
    // Begrenzen: drawColor füllt sonst auch die Leiste daneben
    Canvas(modifier.clipToBounds().semantics { contentDescription = description }.then(gestures)) {
        Tiles.version; tick.longValue; clock
        val first = m.w == 0f; m.w = size.width; m.h = size.height; m.density = density
        if (first || m.h / 2 / m.world > .5) m.clamp()
        drawIntoCanvas { c ->
            painter.draw(c.nativeCanvas, m, look, bias, units, baked?.temp, baked?.rain, baked?.press.orEmpty(), if (look.temp && g != null) { a, b -> units.temp(g.sample(g.fields["temp"]!![gi], a, b).toDouble()) } else null)
            if (look.wind && g != null) { painter.line.color = -1; painter.line.strokeWidth = 1.5f * density; painter.line.strokeCap = Paint.Cap.ROUND; wind.draw(c.nativeCanvas, m, painter.line) }
            over?.invoke(c.nativeCanvas, m, (clock / 1e9 % 86400).toFloat())
            if (look.labels) painter.cities(c.nativeCanvas, m, mark, if (look.temp && g != null) { a, b -> units.temp(g.sample(g.fields["temp"]!![gi], a, b).toDouble()) } else null)
            if (mark != null) painter.mark(c.nativeCanvas, m, mark)
        }
    }
}
private val tick = mutableLongStateOf(0L)

/** Zeichnet Kacheln, Grenzen, Flächen und Beschriftung; auch ohne Compose nutzbar (Radar-Widget). */
class MapPainter {
    private val image = Paint(Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG)
    val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeJoin = Paint.Join.ROUND }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL) }
    private val src = Rect(); private val dst = RectF()

    fun level(m: MapState, s: TileSource, bias: Double) = (m.z + ln(256 * m.density / s.px.toDouble()) / ln(2.0) + bias + s.coarse).roundToInt().coerceIn(s.minZ, s.maxZ)

    fun visible(m: MapState, z: Int): List<IntArray> {
        val n = 1 shl z; val s = m.world / n
        val x0 = floor((m.x * m.world - m.w / 2) / s).toInt(); val x1 = floor((m.x * m.world + m.w / 2) / s).toInt(); val y0 = max(0, floor((m.y * m.world - m.h / 2) / s).toInt()); val y1 = min(n - 1, floor((m.y * m.world + m.h / 2) / s).toInt())
        val out = ArrayList<IntArray>(); for (y in y0..y1) for (x in x0..x1) out += intArrayOf(z, x, y)
        val cx = (x0 + x1) / 2.0; val cy = (y0 + y1) / 2.0; out.sortBy { (it[1] - cx) * (it[1] - cx) + (it[2] - cy) * (it[2] - cy) }
        return out
    }

    private fun wrap(k: IntArray) = intArrayOf(k[0], Math.floorMod(k[1], 1 shl k[0]), k[2])

    /** Kacheln einer Ebene; fehlt eine, dient solange der Ausschnitt einer gröberen. */
    private fun layer(c: Canvas, m: MapState, s: TileSource, bias: Double, alpha: Int, want: MutableList<Pair<TileSource, IntArray>>) {
        val z = level(m, s, bias); image.alpha = alpha; var open = 0; val at = want.size; val old = ArrayList<Pair<TileSource, IntArray>>(); val rough = LinkedHashMap<Int, IntArray>()
        val all = visible(m, z)
        for (k in all) {
            val q = wrap(k); val size = m.world / (1 shl z); val left = (k[1] * size - m.x * m.world + m.w / 2).toFloat(); val top = (k[2] * size - m.y * m.world + m.h / 2).toFloat()
            dst.set(left, top, (left + size).toFloat() + .6f, (top + size).toFloat() + .6f)
            var b = Tiles.get(s, z, q[1], q[2])
            if (b != null) { c.drawBitmap(b, null, dst, image); continue }
            // Die Quelle endet bei einer gröberen Stufe (GOES 7, Himawari 6): deren Kachel nehmen
            fun part(b: Bitmap, up: Int) { val n = b.width shr up; if (n > 0) { val sx = (q[1] and (1 shl up) - 1) * n; val sy = (q[2] and (1 shl up) - 1) * n; src.set(sx, sy, sx + n, sy + n); c.drawBitmap(b, src, dst, image) } }
            var up0 = 0; while (up0 <= 5 && z - up0 >= s.minZ && s.url(z - up0, q[1] shr up0, q[2] shr up0).isEmpty()) up0++
            if (up0 > 5 || z - up0 < s.minZ) continue
            val e = z - up0; val ex = q[1] shr up0; val ey = q[2] shr up0; if (up0 > 0) { b = Tiles.get(s, e, ex, ey); if (b != null) { part(b, up0); continue } }
            open++; want += s to intArrayOf(e, ex, ey)
            // Bis das neue Bild da ist, das vorige zeigen; kommt keines, lieber nichts als alte Wolken unter neuer Uhrzeit
            val o = s.older?.takeIf { !Tiles.missed(s, e, ex, ey) }; val past = o?.let { Tiles.get(it, e, ex, ey) }
            if (past != null) { part(past, up0); continue }
            var up = up0 + 1; var some = false; val hope = o != null && !Tiles.gone(o, e, ex, ey); if (hope) old += o!! to intArrayOf(e, ex, ey)
            while (z - up >= s.minZ && up <= 5) { b = Tiles.get(s, z - up, q[1] shr up, q[2] shr up)
                if (b != null) { part(b, up); some = true; break }
                up++ }
            if (!some && !hope && e - 2 >= s.minZ) rough[(ex shr 2 shl 12) + (ey shr 2)] = intArrayOf(e - 2, ex shr 2, ey shr 2)
        }
        // Viele kleine Kacheln fehlen noch: erst eine grobe Übersicht, dann die feinen
        if (s.px == 256 && open > 32) want.addAll(at, rough.values.filter { s.url(it[0], it[1], it[2]).isNotEmpty() && !Tiles.missed(s, it[0], it[1], it[2]) }.map { s to it })
        // Eine einzelne Lücke am Rand zählt nicht, sonst stünde beim nächsten Wechsel ein noch älteres Bild da
        want.addAll(at, old); if (s.time > 0 && open * 10 <= all.size) Tiles.shown(s.time)
        image.alpha = 255
    }

    fun wanted(m: MapState, s: TileSource, bias: Double) = visible(m, level(m, s, bias)).map { s to wrap(it) }

    fun draw(c: Canvas, m: MapState, look: MapLook, bias: Double, units: Units, temp: Bitmap?, rain: Bitmap?, press: List<Pair<Int, FloatArray>>, label: ((Double, Double) -> String)? = null) {
        val want = ArrayList<Pair<TileSource, IntArray>>()
        c.drawColor(if (look.base.isEmpty()) 0xFF0E2F3F.toInt() else 0xFF0A1F2C.toInt())
        if (look.base.isEmpty()) land(c, m)
        for (s in look.base) layer(c, m, s, if (s.coarse != 0.0) min(bias, 0.0) else bias, 255, want)
        // Regen liegt oft auf weißen Wolken: das Satellitenbild etwas abdunkeln
        if (look.base.isNotEmpty() && (look.radar != null || look.rain || look.wind)) c.drawColor(0x66041822)
        look.grid?.let { g ->
            fun put(b: Bitmap?, a: Int) { if (b == null) return; image.alpha = a; val hx = (g.x1 - g.x0) / (Grid.M - 1) / 2; val hy = (g.y1 - g.y0) / (Grid.M - 1) / 2
                val l = ((g.x0 - hx - m.x).let { d -> d - Math.round(((g.x0 + g.x1) / 2 - m.x)) } * m.world + m.w / 2).toFloat()
                dst.set(l, m.sy(g.y0 - hy), (l + (g.x1 - g.x0 + 2 * hx) * m.world).toFloat(), m.sy(g.y1 + hy)); c.drawBitmap(b, null, dst, image); image.alpha = 255 }
            put(temp, 175); put(rain, 235)
        }
        borders(c, m, if (temp != null) 0xB0FFFFFF.toInt() else 0x80FFFFFF.toInt())
        if (look.route.isNotEmpty()) route(c, m, look.route)
        look.radar?.let { layer(c, m, it, min(bias, 0.0), 230, want) }
        look.flash?.let { layer(c, m, it, min(bias, 0.0), 255, want) }
        look.grid?.let { g -> if (press.isNotEmpty()) isobars(c, m, g, press) }
        // Nur so weit voraus, wie in den Speicher passt; sonst verdrängen sich die Bilder gegenseitig
        var room = Tiles.radarRoom * 7 / 10 - (look.radar?.let { wanted(m, it, min(bias, 0.0)).size } ?: 0)
        for (s in look.ahead) { val w = wanted(m, s, min(bias, 0.0)); room -= (w.size * s.px / 512 * s.px + 511) / 512; if (room < 0) break; want += w }
        Tiles.want(want)
    }

    private var seg = FloatArray(4096)
    private var still: Bitmap? = null; private var stillKey = ""; private var lastKey = ""
    /** Steht die Karte (Abspielen, Wind), werden die Grenzen einmal als Bild gemerkt statt je Bild neu gezeichnet. */
    private fun borders(c: Canvas, m: MapState, color: Int) {
        val key = "${m.x},${m.y},${m.z},${m.w},${m.h},$color,${Atlas.rings.size}"
        if (key == lastKey && c.isHardwareAccelerated) {
            if (stillKey != key) { val b = still?.takeIf { it.width == m.w.toInt() && it.height == m.h.toInt() }?.also { it.eraseColor(0) } ?: Bitmap.createBitmap(m.w.toInt().coerceAtLeast(1), m.h.toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888).also { still = it }
                bordersNow(Canvas(b), m, color); stillKey = key }
            c.drawBitmap(still!!, 0f, 0f, null); return
        }
        lastKey = key; bordersNow(c, m, color)
    }
    private fun bordersNow(c: Canvas, m: MapState, color: Int) {
        line.color = color; line.strokeWidth = .8f * m.density; line.strokeCap = Paint.Cap.BUTT
        var n = 0; val min = 2.2f * m.density; val w = m.world
        for (shift in -1..1) for (r in Atlas.rings) {
            val ox = m.w / 2 + (shift - m.x) * w; val oy = m.h / 2 - m.y * w
            if (r.r * w + ox < 0 || r.l * w + ox > m.w || r.b * w + oy < 0 || r.t * w + oy > m.h) continue
            val p = r.p; var lx = (p[0] * w + ox).toFloat(); var ly = (p[1] * w + oy).toFloat(); var i = 2
            while (i < p.size) { val x = (p[i] * w + ox).toFloat(); val y = (p[i + 1] * w + oy).toFloat()
                if (kotlin.math.abs(x - lx) + kotlin.math.abs(y - ly) >= min || i == p.size - 2) {
                    if (max(x, lx) >= 0 && min(x, lx) <= m.w && max(y, ly) >= 0 && min(y, ly) <= m.h) { if (n + 4 > seg.size) seg = seg.copyOf(seg.size * 2); seg[n++] = lx; seg[n++] = ly; seg[n++] = x; seg[n++] = y }
                    lx = x; ly = y }
                i += 2 }
        }
        c.drawLines(seg, 0, n, line)
    }

    private fun route(c: Canvas, m: MapState, parts: List<Pair<Int, DoubleArray>>) {
        line.strokeCap = Paint.Cap.ROUND
        for (edge in listOf(true, false)) for ((color, p) in parts) { if (p.size < 4) continue
            path.rewind(); for (i in p.indices step 2) if (i == 0) path.moveTo(m.sx(p[0]), m.sy(p[1])) else path.lineTo(m.sx(p[i]), m.sy(p[i + 1]))
            line.color = if (edge) 0xE0061620.toInt() else color; line.strokeWidth = (if (edge) 8f else 5f) * m.density; c.drawPath(path, line) }
        val ends = parts.filter { it.second.size >= 4 }; if (ends.isEmpty()) return
        for ((p, i, color) in listOf(Triple(ends.first().second, 0, -1), Triple(ends.last().second, ends.last().second.size - 2, 0xFFFF7D5E.toInt()))) { fill.color = 0xE0061620.toInt(); c.drawCircle(m.sx(p[i]), m.sy(p[i + 1]), 8f * m.density, fill); fill.color = color; c.drawCircle(m.sx(p[i]), m.sy(p[i + 1]), 5.5f * m.density, fill) }
    }

    private val path = Path()
    private fun land(c: Canvas, m: MapState) {
        fill.color = 0xFF1D4650.toInt(); val w = m.world; val min = 2.5f * m.density
        for (shift in -1..1) for (r in Atlas.rings) {
            val ox = m.w / 2 + (shift - m.x) * w; val oy = m.h / 2 - m.y * w
            if (r.r * w + ox < 0 || r.l * w + ox > m.w || r.b * w + oy < 0 || r.t * w + oy > m.h) continue
            path.rewind(); var lx = 0f; var ly = 0f
            for (i in r.p.indices step 2) { val x = (r.p[i] * w + ox).toFloat(); val y = (r.p[i + 1] * w + oy).toFloat(); if (i == 0) path.moveTo(x, y) else if (kotlin.math.abs(x - lx) + kotlin.math.abs(y - ly) < min) continue else path.lineTo(x, y); lx = x; ly = y }
            path.close(); c.drawPath(path, fill)
        }
    }

    private fun isobars(c: Canvas, m: MapState, g: Grid, press: List<Pair<Int, FloatArray>>) {
        line.strokeCap = Paint.Cap.ROUND; text.textAlign = Paint.Align.CENTER; text.textSize = 11f * m.density
        for ((v, l) in press) {
            val o = FloatArray(l.size); val dx = (g.x1 - g.x0); val dy = (g.y1 - g.y0); val sh = Math.round((g.x0 + g.x1) / 2 - m.x)
            for (i in l.indices step 2) { o[i] = ((g.x0 + l[i] * dx - m.x - sh) * m.world + m.w / 2).toFloat(); o[i + 1] = m.sy(g.y0 + l[i + 1] * dy) }
            line.color = 0xD0FFFFFF.toInt(); line.strokeWidth = (if (v % 20 == 0) 2f else 1.2f) * m.density; c.drawLines(o, line)
            var at = -1; var i = o.size / 8 * 4; repeat(o.size / 4) { if (at < 0 && o[i] in m.w * .12f..m.w * .88f && o[i + 1] in m.h * .15f..m.h * .75f) at = i; i = (i + 4) % o.size }
            if (at >= 0) halo(c, "$v", o[at], o[at + 1] + 4 * m.density, m.density)
        }
    }

    private fun halo(c: Canvas, s: String, x: Float, y: Float, d: Float) {
        text.style = Paint.Style.STROKE; text.strokeWidth = 3 * d; text.strokeJoin = Paint.Join.ROUND; text.color = 0xD003141B.toInt(); c.drawText(s, x, y, text); text.style = Paint.Style.FILL; text.color = -1; c.drawText(s, x, y, text)
    }

    fun cities(c: Canvas, m: MapState, mark: Place?, label: ((Double, Double) -> String)?, keep: RectF? = null) {
        val d = m.density; val boxes = ArrayList<RectF>(); if (keep != null) boxes += keep; text.textAlign = Paint.Align.LEFT; text.textSize = 12.5f * d; var n = 0
        if (mark != null) { val x = m.sx(Mercator.x(mark.lon)); val y = m.sy(Mercator.y(mark.lat)); if (x in 0f..m.w && y in 0f..m.h) put(c, m, mark.name + label?.let { " " + it(Mercator.x(mark.lon), Mercator.y(mark.lat)) }.orEmpty(), x, y, 9f, boxes) }
        for (k in Atlas.cities) {
            if (k.zoom > m.z + .6 || n >= 34) break
            val x = m.sx(k.x); val y = m.sy(k.y); if (x < 0 || y < 0 || x > m.w || y > m.h) continue
            val s = if (label != null) k.name + " " + label(k.x, k.y) else k.name
            if (put(c, m, s, x, y, 6f, boxes)) { fill.color = 0xD003141B.toInt(); c.drawCircle(x, y, 3.6f * d, fill); fill.color = -1; c.drawCircle(x, y, 2.4f * d, fill); n++ }
        }
    }
    private fun put(c: Canvas, m: MapState, s: String, x: Float, y: Float, gap: Float, boxes: ArrayList<RectF>): Boolean {
        val d = m.density; val w = text.measureText(s); val left = if (x + gap * d + w > m.w - 4 * d) x - gap * d - w else x + gap * d
        val b = RectF(min(left, x - 5 * d), y - 9 * d, max(left + w, x + 5 * d) + 4 * d, y + 9 * d); if (boxes.any { RectF.intersects(it, b) }) return false
        boxes += b; halo(c, s, left, y + 4.4f * d, d); return true
    }
    fun mark(c: Canvas, m: MapState, p: Place) {
        val x = m.sx(Mercator.x(p.lon)); val y = m.sy(Mercator.y(p.lat)); val d = m.density; fill.color = -1; c.drawCircle(x, y, 6.5f * d, fill); fill.color = 0xFFFF7D5E.toInt(); c.drawCircle(x, y, 4f * d, fill)
    }
}
