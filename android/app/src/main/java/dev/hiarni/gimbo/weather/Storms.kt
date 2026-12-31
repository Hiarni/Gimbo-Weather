package dev.hiarni.gimbo.weather

import androidx.compose.ui.platform.LocalConfiguration
import android.content.Context
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/** Punkt einer Zugbahn. [wind] in km/h und [pressure] in hPa, 0 = nicht gemeldet. [cat] −1 Tief, 0 Tropensturm, 1 bis 5 Hurrikan, 9 Hurrikan ohne gemeldete Stufe. */
class Fix(val time: Long, val lat: Double, val lon: Double, val wind: Double, val pressure: Int, val cat: Int, val forecast: Boolean = false)
class Storm(val id: String, val name: String, val track: List<Fix>, val live: Boolean, val wind: Double, val where: String = "", val cone: List<List<DoubleArray>> = emptyList(), val geometry: String = "") {
    /** Letzter gemeldeter Punkt vor der Vorhersage. */
    val now get() = track.indexOfLast { !it.forecast }.coerceAtLeast(0)
}

object Storms {
    fun category(kmh: Double) = when { kmh < 63 -> -1; kmh < 119 -> 0; kmh < 154 -> 1; kmh < 178 -> 2; kmh < 209 -> 3; kmh < 252 -> 4; else -> 5 }
    fun color(c: Int) = when (c) { -1 -> 0xFF7FD4F7; 0 -> 0xFF7FF0C3; 1 -> 0xFFFFF2A8; 2 -> 0xFFFFD166; 3 -> 0xFFFF9F5A; 4 -> 0xFFFF6B6B; 5 -> 0xFFFF7BF0; else -> 0xFFFFB27A }.toInt()
    fun label(c: Int) = when (c) { -1 -> t("Tropisches Tief", "Tropical depression"); 0 -> t("Tropensturm", "Tropical storm"); in 1..5 -> t("Kategorie $c", "Category $c"); else -> t("Hurrikanstärke", "Hurricane strength") }

    /** Aktive und kürzlich abgeklungene Stürme weltweit (GDACS). */
    fun load(ctx: Context): List<Storm> { val b = Net.bytes("https://www.gdacs.org/gdacsapi/api/events/geteventlist/SEARCH?eventlist=TC"); val o = JSONObject(b.toString(Charsets.UTF_8))
        if (o.has("features")) Keep.write(ctx, "storms", b); return parseList(o) }
    /** Lädt die Liste, wenn sie fehlt oder älter als eine halbe Stunde ist; false, wenn das misslang. Zuerst zählt der Stand vom letzten Mal. */
    @Synchronized fun refresh(ctx: Context): Boolean { if (StormMemory.live != null && nowSec() - StormMemory.at in 0..1800) return true
        val x = runCatching { load(ctx) }.getOrNull() ?: return false; StormMemory.at = nowSec(); StormMemory.live = x; return true }
    /** Die Liste vom letzten Mal, höchstens zwei Tage alt. */
    @Synchronized fun recall(ctx: Context) { if (StormMemory.live == null) Keep.read(ctx, "storms", 2 * 86400)?.let { (b, age) -> runCatching { parseList(JSONObject(b.toString(Charsets.UTF_8))) }.getOrNull()?.let { StormMemory.at = nowSec() - age; StormMemory.live = it } } }
    fun parseList(o: JSONObject): List<Storm> = o.optJSONArray("features").objects().mapNotNull { f ->
        val p = f.optJSONObject("properties") ?: return@mapNotNull null; val g = f.optJSONObject("geometry")?.optJSONArray("coordinates") ?: return@mapNotNull null
        val url = p.optJSONObject("url")?.optString("geometry").orEmpty(); if (!url.startsWith("https://www.gdacs.org/")) return@mapNotNull null
        val end = utc(p.optString("todate")); val w = p.optJSONObject("severitydata")?.optDouble("severity") ?: 0.0
        Storm(p.optLong("eventid").toString(), p.optString("eventname").substringBefore('-').lowercase().replaceFirstChar { it.uppercase() }, listOf(Fix(end, g.optDouble(1), g.optDouble(0), w, 0, category(w))), p.optString("iscurrent") == "true", w, p.optString("country"), geometry = url)
    }.sortedWith(compareByDescending<Storm> { it.live }.thenByDescending { it.track[0].time })

    private fun utc(s: String) = runCatching { LocalDateTime.parse(s).toEpochSecond(ZoneOffset.UTC) }.getOrDefault(0L)

    /** Zugbahn, Vorhersage und Kegel eines GDACS-Sturms. */
    fun detail(ctx: Context, s: Storm): Storm { val b = Net.bytes(s.geometry); val x = parseDetail(s, JSONObject(b.toString(Charsets.UTF_8))); if (x !== s) Keep.write(ctx, s.geometry, b); return x }
    /** Zugbahn vom letzten Mal. Jeder neue Stand hat eine eigene Adresse; bei laufenden Stürmen wird sie trotzdem stündlich neu geholt. */
    fun kept(ctx: Context, s: Storm, max: Long = if (s.live) 3600 else 30 * 86400L): Storm? = Keep.read(ctx, s.geometry, max)?.let { (b, _) -> runCatching { parseDetail(s, JSONObject(b.toString(Charsets.UTF_8))) }.getOrNull()?.takeIf { it !== s } }
    fun parseDetail(s: Storm, o: JSONObject): Storm {
        val f = o.optJSONArray("features").objects(); val ref = s.track[0].time
        fun num(c: String) = c.substringAfterLast('_').toIntOrNull() ?: 0
        // Die Jahreszahl fehlt in den Beschriftungen („03/11 06:00 UTC“): das Jahr nehmen, das dem Sturm am nächsten liegt
        fun time(l: String): Long { val m = Regex("""(\d\d)/(\d\d) (\d\d):(\d\d)""").find(l) ?: return 0; val (d, mo, h, mi) = m.destructured; val y = Instant.ofEpochSecond(ref).atOffset(ZoneOffset.UTC).year
            return (y - 1..y + 1).mapNotNull { runCatching { LocalDateTime.of(it, mo.toInt(), d.toInt(), h.toInt(), mi.toInt()).toEpochSecond(ZoneOffset.UTC) }.getOrNull() }.minByOrNull { kotlin.math.abs(it - ref) } ?: 0 }
        class P(val n: Int, val time: Long, val lat: Double, val lon: Double)
        val pts = f.mapNotNull { x -> val p = x.optJSONObject("properties") ?: return@mapNotNull null; val c = p.optString("Class"); if (!c.startsWith("Point_Polygon_Point_")) return@mapNotNull null
            // Kreis um den Punkt: seine Mitte
            val r = x.getJSONObject("geometry").getJSONArray("coordinates").getJSONArray(0); val n = r.length() - 1; var a = 0.0; var b = 0.0; val l0 = r.getJSONArray(0).getDouble(0)
            for (i in 0 until n) { val q = r.getJSONArray(i); a += (q.getDouble(0) - l0 + 540) % 360 - 180; b += q.getDouble(1) }
            P(num(c), time(p.optString("polygonlabel")), b / n, l0 + a / n) }.filter { it.time > 0 }.sortedBy { it.n }
        // Die Nummern der Teilstrecken folgen nicht denen der Punkte: über die Koordinaten zuordnen
        class L(val label: String, val from: JSONArray, val to: JSONArray)
        val lines = f.mapNotNull { x -> val p = x.optJSONObject("properties") ?: return@mapNotNull null; if (!p.optString("Class").startsWith("Line_Line_")) return@mapNotNull null
            val c = x.getJSONObject("geometry").getJSONArray("coordinates"); if (c.length() < 2) null else L(p.optString("polygonlabel"), c.getJSONArray(0), c.getJSONArray(c.length() - 1)) }
        fun near(p: P, q: JSONArray) = km(p.lat, p.lon, q.getDouble(1), q.getDouble(0)) < 12
        val track = pts.map { p -> val l = lines.firstOrNull { near(p, it.to) } ?: lines.firstOrNull { near(p, it.from) }; Fix(p.time, p.lat, p.lon, 0.0, 0, when (l?.label) { "TD" -> -1; "TS" -> 0; else -> 9 }, p.time > ref) }
        val cone = f.filter { it.optJSONObject("properties")?.optString("Class") == "Poly_Cones" }.flatMap { val g = it.getJSONObject("geometry"); val c = g.getJSONArray("coordinates"); if (g.optString("type") == "MultiPolygon") (0 until c.length()).map { i -> ring(c.getJSONArray(i).getJSONArray(0)) } else listOf(ring(c.getJSONArray(0))) }
        return if (track.size < 2) s else Storm(s.id, s.name, track, s.live, s.wind, s.where, cone, s.geometry)
    }
    private fun ring(a: JSONArray) = (0 until a.length()).map { val q = a.getJSONArray(it); doubleArrayOf(q.getDouble(0), q.getDouble(1)) }

    /** Eingebautes Archiv der stärksten Stürme (IBTrACS der NOAA). */
    fun archive(ctx: Context) = parseArchive(JSONArray(ctx.assets.open("storms.json").bufferedReader().use { it.readText() }))
    fun parseArchive(a: JSONArray): List<Storm> = a.objects().map { o ->
        val t = o.getJSONArray("p"); val fixes = (0 until t.length()).map { i -> val p = t.getJSONArray(i); val w = p.getInt(3) * 1.852
            Fix(LocalDateTime.parse(p.getString(0).replace(' ', 'T') + ":00").toEpochSecond(ZoneOffset.UTC), p.getDouble(1), p.getDouble(2), w, p.getInt(4), category(w)) }
        Storm(o.getString("n") + fixes[0].time, o.getString("n"), fixes, false, fixes.maxOf { it.wind }) }

    fun km(a: Double, b: Double, c: Double, d: Double): Double { val p = Math.toRadians(c - a) / 2; val q = Math.toRadians(d - b) / 2
        return 12742 * asin(sqrt((sin(p).pow(2) + cos(Math.toRadians(a)) * cos(Math.toRadians(c)) * sin(q).pow(2)).coerceAtMost(1.0))) }
    /** Zuggeschwindigkeit in km/h und Richtung bis zum Punkt [i]. */
    fun motion(s: Storm, i: Int): Pair<Double, Double>? { if (s.track.size < 2) return null; val b = s.track[i.coerceAtLeast(1)]; val a = s.track[i.coerceAtLeast(1) - 1]; val h = (b.time - a.time) / 3600.0; if (h <= 0) return null
        val dl = Math.toRadians(b.lon - a.lon); val y = sin(dl) * cos(Math.toRadians(b.lat)); val x = cos(Math.toRadians(a.lat)) * sin(Math.toRadians(b.lat)) - sin(Math.toRadians(a.lat)) * cos(Math.toRadians(b.lat)) * cos(dl)
        return km(a.lat, a.lon, b.lat, b.lon) / h to (Math.toDegrees(atan2(y, x)) + 360) % 360 }

    private val line by lazy { Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND } }
    private val fill by lazy { Paint(Paint.ANTI_ALIAS_FLAG) }

    /** Rückt [v] um ganze Weltbreiten so nah wie möglich an [prev]. */
    internal fun sameWorld(prev: Float, v: Float, world: Double): Float = v + (Math.round((prev - v) / world) * world).toFloat()
    /** Tag des Tagesfotos zu einem Zeitpunkt: das von heute gibt es erst morgen. */
    internal fun photoDay(time: Long, now: Long): LocalDate = minOf(LocalDate.ofEpochDay(Math.floorDiv(time, 86400L)), LocalDate.ofEpochDay(Math.floorDiv(now, 86400L) - 1))

    fun draw(c: Canvas, m: MapState, s: Storm, i: Int, seconds: Float, still: Boolean) {
        val d = m.density; fun x(lon: Double) = m.sx(Mercator.x(lon))
        fun y(lat: Double) = m.sy(Mercator.y(lat))
        // Jeder Punkt in derselben Welt wie der vorige, sonst zieht ein Strich quer durchs Bild
        fun near(prev: Float, lon: Double) = sameWorld(prev, x(lon), m.world.toDouble())
        for (r in s.cone) { val p = Path(); var last = 0f; r.forEachIndexed { k, q -> if (k == 0) { last = x(q[0]); p.moveTo(last, y(q[1])) } else { last = near(last, q[0]); p.lineTo(last, y(q[1])) } }; p.close(); fill.color = 0x55FFFFFF; c.drawPath(p, fill); line.color = 0x99FFFFFF.toInt(); line.strokeWidth = d; line.pathEffect = null; c.drawPath(p, line) }
        line.strokeWidth = 2.6f * d
        for (k in 1 until s.track.size) { val a = s.track[k - 1]; val b = s.track[k]; line.color = if (b.forecast) -1 else color(b.cat); line.pathEffect = if (b.forecast) DashPathEffect(floatArrayOf(4 * d, 6 * d), 0f) else null; val from = x(a.lon); c.drawLine(from, y(a.lat), near(from, b.lon), y(b.lat), line) }
        line.pathEffect = null
        s.track.forEachIndexed { k, f -> fill.color = 0xC0061420.toInt(); c.drawCircle(x(f.lon), y(f.lat), (if (k <= i) 5f else 4f) * d, fill); fill.color = color(f.cat); c.drawCircle(x(f.lon), y(f.lat), (if (k <= i) 3.8f else 2.8f) * d, fill) }
        s.track.getOrNull(i)?.let { symbol(c, x(it.lon), y(it.lat), d, color(it.cat), if (still) 0f else seconds, it.lat < 0) }
    }
    /** Wirbelzeichen; dreht auf der Südhalbkugel andersherum. */
    fun symbol(c: Canvas, x: Float, y: Float, d: Float, color: Int, seconds: Float, south: Boolean) {
        c.save(); c.translate(x, y); c.scale(if (south) -d else d, d); c.rotate(-seconds * 60)
        val p = Path(); p.addCircle(0f, 0f, 11f, Path.Direction.CW)
        val q = Path(); q.moveTo(11f, 0f); q.quadTo(11f, -16f, -6f, -21f); q.quadTo(4f, -14f, 0f, -11f); q.close(); q.moveTo(-11f, 0f); q.quadTo(-11f, 16f, 6f, 21f); q.quadTo(-4f, 14f, 0f, 11f); q.close(); p.op(q, Path.Op.UNION)
        line.color = 0xFF1B0D18.toInt(); line.strokeWidth = 2f; c.drawPath(p, line); fill.color = color; c.drawPath(p, fill); fill.color = 0xFF1B0D18.toInt(); c.drawCircle(0f, 0f, 4.5f, fill); c.restore()
    }
}

object StormMemory { /** Sturmkarte bildfüllend offen: Leisten dunkel. */ var full by mutableStateOf(false); @Volatile var live: List<Storm>? = null; @Volatile var at = 0L
    /** Offene Zugbahn: gewählter Zeitpunkt (−1 noch keiner) und Ausschnitt. Bleibt beim Drehen, obwohl das Querformat anders aufgebaut ist. */
    class View(val id: String, val m: MapState) { var pick by mutableIntStateOf(-1); var seen = 0 }
    var view: View? = null }

@Composable
fun StormScreen(bottom: Dp) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    var live by remember { mutableStateOf(StormMemory.live) }; var bad by remember { mutableStateOf(false) }; var again by remember { mutableIntStateOf(0) }
    val life = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(again) { life.repeatOnLifecycle(Lifecycle.State.STARTED) { if (live == null) { withContext(Dispatchers.IO) { Storms.recall(ctx) }; live = StormMemory.live }; while (true) {
        bad = !withContext(Dispatchers.IO) { Storms.refresh(ctx) }; live = StormMemory.live
        delay(if (bad) 120_000 else 600_000) } } }
    val archive by produceState(emptyList<Storm>()) { value = withContext(Dispatchers.IO) { runCatching { Storms.archive(ctx) }.getOrDefault(emptyList()) } }
    // Bahnen der laufenden Stürme schon holen, solange die Liste offen ist
    LaunchedEffect(live) { for (s in live.orEmpty().filter { it.live && it.geometry.isNotEmpty() }.take(4)) withContext(Dispatchers.IO) { if (Storms.kept(ctx, s) == null) runCatching { Storms.detail(ctx, s) } } }
    var picked by rememberSaveable { mutableStateOf<String?>(null) }
    val storm = picked?.let { id -> live?.firstOrNull { it.id == id } ?: archive.firstOrNull { it.id == id } }
    val full = storm != null && !LocalWide.current; DisposableEffect(full) { StormMemory.full = full; onDispose { StormMemory.full = false } }
    androidx.activity.compose.BackHandler(storm != null && !LocalWide.current) { StormMemory.view = null; picked = null }
    val active = live.orEmpty().filter { it.live }; val list = @Composable { mod: Modifier -> StormList(live, active, archive, bad, storm?.id, mod, bottom, { bad = false; again++ }) { if (StormMemory.view?.id != it) StormMemory.view = null; picked = it } }
    if (LocalWide.current) Row(Modifier.fillMaxSize()) { list(Modifier.width(340.dp)); Box(Modifier.weight(1f)) { val s = storm ?: if (picked == null || (live != null && archive.isNotEmpty())) active.firstOrNull() ?: archive.firstOrNull() else null // gewählter lädt noch: keinen anderen dazwischen
        if (s != null) key(s.id) { StormMap(s, bottom, null) } } }
    else if (storm != null) key(storm.id) { StormMap(storm, bottom) { StormMemory.view = null; picked = null } } else list(Modifier.fillMaxSize())
}

@Composable
private fun StormList(live: List<Storm>?, active: List<Storm>, archive: List<Storm>, bad: Boolean, picked: String?, modifier: Modifier, bottom: Dp, retry: () -> Unit, pick: (String) -> Unit) {
    val c = MaterialTheme.colorScheme; val u = Units(Store.settings.value)
    val recent = live.orEmpty().filter { !it.live && nowSec() - it.track[0].time < 60 * 86400L }
    LazyColumn(modifier.background(c.background).windowInsetsPadding(WindowInsets.safeBars.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)), contentPadding = PaddingValues(start = 14.dp, end = 14.dp, bottom = bottom + 20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        item { Text(t("Stürme", "Storms"), color = c.onSurface, fontSize = 28.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.widthIn(max = 720.dp).fillMaxWidth().padding(start = 6.dp, top = 12.dp)) }
        head(t("Jetzt aktiv", "Active now"))
        if (bad && live != null) item { Text(t("Gerade nicht erreichbar, Stand ${stamp(StormMemory.at, nowSec(), java.util.TimeZone.getDefault().getOffset(StormMemory.at * 1000) / 1000)}.", "Currently unreachable, as of ${stamp(StormMemory.at, nowSec(), java.util.TimeZone.getDefault().getOffset(StormMemory.at * 1000) / 1000)}."), color = c.onSurfaceVariant, fontSize = 13.sp, modifier = Modifier.widthIn(max = 720.dp).fillMaxWidth().padding(start = 6.dp, bottom = 8.dp)) }
        if (active.isEmpty()) item { Card(Modifier.widthIn(max = 720.dp).fillMaxWidth()) {
            Text(if (bad) t("Die Sturmdaten sind gerade nicht erreichbar.", "Storm data is currently unreachable.") else if (live == null) t("Wird geladen …", "Loading …") else t("Zurzeit gibt es weltweit keinen tropischen Wirbelsturm.", "There is currently no tropical cyclone anywhere in the world."), color = c.onSurface, fontSize = 15.sp, lineHeight = 21.sp)
            if (bad) { Spacer(Modifier.height(10.dp)); GimboPill(t("Nochmal versuchen", "Try again"), c.onSurface, retry) } } }
        rows(active, picked, u, pick)
        if (recent.isNotEmpty()) { head(t("Letzte 60 Tage", "Last 60 days")); rows(recent, picked, u, pick) }
        head(t("Archiv der stärksten Stürme", "Archive of the strongest storms")); rows(archive, picked, u, pick)
        item { Text(t("Quellen: GDACS (EU und UN), Archiv IBTrACS der NOAA. Für Entscheidungen zählen immer die Warnungen der Behörden vor Ort.", "Sources: GDACS (EU and UN), archive NOAA IBTrACS. For decisions always follow local authorities."), color = c.onSurfaceVariant, fontSize = 12.sp, modifier = Modifier.widthIn(max = 720.dp).padding(8.dp)) }
    }
}
private fun androidx.compose.foundation.lazy.LazyListScope.head(s: String) = item { Text(s, color = MaterialTheme.colorScheme.primary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.widthIn(max = 720.dp).fillMaxWidth().padding(start = 6.dp, top = 20.dp, bottom = 8.dp)) }
private fun androidx.compose.foundation.lazy.LazyListScope.rows(l: List<Storm>, picked: String?, u: Units, pick: (String) -> Unit) = items(l, key = { it.id }) { s ->
    val c = MaterialTheme.colorScheme; val i = l.indexOf(s); val r = 22.dp; val shape = RoundedCornerShape(if (i == 0) r else 6.dp, if (i == 0) r else 6.dp, if (i == l.size - 1) r else 6.dp, if (i == l.size - 1) r else 6.dp)
    val cat = Storms.category(s.wind)
    Row(Modifier.padding(bottom = 3.dp).widthIn(max = 720.dp).fillMaxWidth().clip(shape).background(if (s.id == picked) c.primaryContainer else c.surface).clickable { pick(s.id) }.padding(horizontal = 14.dp, vertical = 11.dp), verticalAlignment = Alignment.CenterVertically) {
        androidx.compose.foundation.Canvas(Modifier.size(38.dp)) { drawIntoCanvas { k -> Storms.symbol(k.nativeCanvas, size.width / 2, size.height / 2, density * .8f, Storms.color(cat), 0f, s.track[0].lat < 0) } }
        Column(Modifier.weight(1f).padding(start = 12.dp)) {
            Text(s.name, color = c.onSurface, fontSize = 16.sp, fontWeight = FontWeight.Medium)
            Text(listOf(Storms.label(cat), t("bis ${u.wind(s.wind)}", "up to ${u.wind(s.wind)}"), Instant.ofEpochSecond(s.track.last().time).atOffset(ZoneOffset.UTC).toLocalDate().format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM))).joinToString(" · "), color = c.onSurfaceVariant, fontSize = 13.sp)
        }
        Icon(Ic.Chevron, null, tint = c.onSurfaceVariant)
    }
}

@Composable
private fun StormMap(base: Storm, bottom: Dp, close: (() -> Unit)?) {
    val u = Units(Store.settings.value); val ctx = androidx.compose.ui.platform.LocalContext.current
    var bad by remember { mutableStateOf(false) }
    val s by produceState(base, base.geometry) { if (base.geometry.isNotEmpty()) { val x = withContext(Dispatchers.IO) { Storms.kept(ctx, base) ?: runCatching { Storms.detail(ctx, base) }.getOrNull() }; bad = x == null; (x ?: withContext(Dispatchers.IO) { Storms.kept(ctx, base, 2 * 86400) })?.let { value = it } } }
    val first = base.track.maxBy { it.wind }; val view = remember { StormMemory.view?.takeIf { it.id == base.id } ?: StormMemory.View(base.id, MapState(first.lat, first.lon, 4.6)).also { StormMemory.view = it } }; val m = view.m
    val i = (if (view.pick >= 0) view.pick else if (s.geometry.isNotEmpty()) s.now else s.track.indices.maxBy { s.track[it].wind }).coerceIn(s.track.indices)
    val a = s.track[i]
    LaunchedEffect(s) { if (s.track.size > view.seen) { view.seen = s.track.size; m.go(a.lat, a.lon, m.z) } }
    val life = LocalLifecycleOwner.current.lifecycle; var now by remember { mutableLongStateOf(nowSec()) }
    LaunchedEffect(life) { life.repeatOnLifecycle(Lifecycle.State.STARTED) { while (true) { now = nowSec(); delay(60_000) } } }
    val fresh = now - a.time < 12 * 3600; val shot = Storms.photoDay(a.time, now)
    // Laufende Stürme im Wetterbild von jetzt, vergangene im Tagesfoto ihres Tages
    val look = remember(shot, fresh, a.forecast, Sources.satTime(now)) { listOf(if (fresh || a.forecast) Sources.satellite() else Sources.photo(shot)) }
    val still = !Store.settings.value.motion
    Box(Modifier.fillMaxSize().background(Color(0xFF0A1F2C))) {
        WeatherMap(m, MapLook(look, null), Modifier.fillMaxSize(), u, description = t("Zugbahn von ${s.name}", "Track of ${s.name}")) { c, st, time -> Storms.draw(c, st, s, i, time, still) }
        TopShade()
        Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeBars.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)).padding(bottom = bottom)) {
            Row(Modifier.fillMaxWidth().padding(12.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                if (close != null) MapButton(Ic.Back, t("Zurück", "Back"), close)
                Column(Modifier.weight(1f, false).clip(RoundedCornerShape(24.dp)).background(MapPanel).padding(horizontal = 18.dp, vertical = 8.dp)) { Text(s.name, color = Color.White, fontSize = 19.sp, fontWeight = FontWeight.SemiBold); if (s.where.isNotBlank() && s.where != "null") Text(s.where, color = Color.White.copy(alpha = .75f), fontSize = 12.sp, maxLines = 2) }
            }
            Column(Modifier.weight(1f).align(Alignment.End).padding(horizontal = 12.dp), Arrangement.spacedBy(8.dp, Alignment.Bottom)) { if (!isLow()) { MapButton(Icons.Rounded.Add, t("Näher", "Zoom in")) { m.zoomBy(1.8) }; MapButton(Icons.Rounded.Remove, t("Weiter weg", "Zoom out")) { m.zoomBy(1 / 1.8) } } }
            Column(Modifier.padding(12.dp).align(Alignment.CenterHorizontally).widthIn(max = 640.dp).fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(MapPanel).padding(horizontal = 18.dp, vertical = 14.dp)) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp), itemVerticalAlignment = Alignment.CenterVertically) {
                    Text(Storms.label(a.cat), color = Color(0xFF14202B), fontSize = 14.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.clip(CircleShape).background(Color(Storms.color(a.cat))).padding(horizontal = 12.dp, vertical = 5.dp))
                    if (a.forecast) Text(t("Vorhersage", "Forecast"), color = Color.White, fontSize = 13.sp, modifier = Modifier.border(1.dp, Color.White.copy(alpha = .5f), CircleShape).padding(horizontal = 10.dp, vertical = 4.dp))
                }
                FlowRow(Modifier.fillMaxWidth().padding(vertical = 10.dp), Arrangement.SpaceBetween, Arrangement.spacedBy(8.dp)) {
                    val mo = Storms.motion(s, i)
                    if (a.wind > 0) Stat(u.wind(a.wind), "Wind") else Stat(u.wind(s.wind), t("Wind höchstens", "Peak wind"))
                    if (a.pressure > 0) Stat(u.pressure(a.pressure.toDouble()), t("Druck", "Pressure"))
                    if (mo != null) Stat(u.wind(mo.first) + if (mo.first >= 1) " ${compass(mo.second)}" else "", t("Zieht", "Moving"))
                    Store.places.value.getOrNull(Store.current.value)?.let { p -> Stat(Units(Store.settings.value).distance(Storms.km(a.lat, a.lon, p.lat, p.lon) * 1000), t("bis ${p.name}", "to ${p.name}")) }
                }
                val label = Instant.ofEpochSecond(a.time).atOffset(ZoneOffset.UTC).format(DateTimeFormatter.ofPattern(t("d. MMMM yyyy", "MMMM d, yyyy"), words())) + ", " + Hours.text((Math.floorMod(a.time, 86400L) / 60).toInt()) + " UTC"
                if (s.track.size > 1) Slider(i.toFloat(), { view.pick = it.roundToInt().coerceIn(s.track.indices) }, valueRange = 0f..(s.track.size - 1f), modifier = Modifier.height(34.dp).semantics { contentDescription = t("Zeit", "Time"); stateDescription = label },
                    colors = SliderDefaults.colors(thumbColor = Color.White, activeTrackColor = Color(Storms.color(a.cat)), inactiveTrackColor = Color.White.copy(alpha = .22f)))
                Text(label, color = Color.White, fontSize = 14.sp)
                Text(if (bad && s.track.size > 1) t("Gerade nicht erreichbar, Zugbahn vom letzten Abruf.", "Currently unreachable, track from the last update.") else if (bad) t("Die Zugbahn ist gerade nicht erreichbar.", "The track is currently unreachable.") else if (look[0].id.startsWith("photo")) t("Tagesfoto: NASA, ${shot.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.SHORT))}, aufgenommen mittags. Bahn: ${if (s.geometry.isEmpty()) "IBTrACS" else "GDACS"}", "Day photo: NASA, ${shot.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.SHORT))}, taken around noon. Track: ${if (s.geometry.isEmpty()) "IBTrACS" else "GDACS"}") else t("Satellit: EUMETSAT, NASA. Bahn und Kegel: GDACS", "Satellite: EUMETSAT, NASA. Track and cone: GDACS"), color = Color.White.copy(alpha = .62f), fontSize = 11.sp)
            }
        }
    }
}
@Composable private fun Stat(v: String, n: String) = Column { Text(v, color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.SemiBold); Text(n, color = Color.White.copy(alpha = .7f), fontSize = 12.sp) }
