package dev.hiarni.gimbo.weather

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.DownloadDone
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.MyLocation
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAbsoluteAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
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
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.ZoneOffset
import kotlin.math.roundToInt

/** Dunkle Fläche über der Karte; die Karte ist in beiden Designs dunkel. */
val MapPanel = Color(0xE0071A25)

@Composable
fun MapButton(icon: ImageVector, name: String, onClick: () -> Unit) = Box(Modifier.size(48.dp).clip(CircleShape).background(MapPanel).clickable(onClickLabel = name, role = Role.Button, onClick = onClick), Alignment.Center) { Icon(icon, name, tint = Color.White) }

@Composable
fun MapChip(text: String, on: Boolean, onChange: (Boolean) -> Unit) = Box(Modifier.heightIn(min = 44.dp).clip(CircleShape).background(if (on) Color.White else MapPanel).toggleable(on, role = Role.Switch, onValueChange = onChange).padding(horizontal = 16.dp, vertical = 11.dp), Alignment.Center) {
    Text(text, color = if (on) Color(0xFF0B2030) else Color.White, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1)
}

/** Die Karte merkt sich Ausschnitt und Daten, solange die App lebt. */
object MapMemory { var state: MapState? = null; var place: String? = null; var grid: Grid? = null; var gridAt = 0L; var past: List<Frame> = emptyList(); var pastAt = 0L }

/** Wartet, bis die App zu sehen ist: im Hintergrund wird weder abgespielt noch geladen. */
suspend fun Lifecycle.seen() { currentStateFlow.first { it.isAtLeast(Lifecycle.State.STARTED) } }

class Spot(val lat: Double, val lon: Double, val now: Now?, val failed: Boolean = false)

@Composable
fun MapScreen(bottom: Dp) {
    val s = Store.settings.value; val u = Units(s); val place = Store.places.value.getOrNull(Store.current.value)
    val m = remember { MapMemory.state ?: MapState(place?.lat ?: 48.0, place?.lon ?: 12.0, 5.4).also { MapMemory.state = it } }
    val spotId = place?.run { "$id $lat $lon" }
    LaunchedEffect(spotId) { if (place != null && MapMemory.place != spotId) { MapMemory.place = spotId; m.go(place.lat, place.lon, 5.4) } }
    val on = s.mapLayers.toSet(); val gridOn = on.any { it in setOf("wind", "temp", "press") }
    // Gemerkt wird die Zeit, nicht die Nummer: neue Bilder schieben die Leiste sonst weiter
    var time by rememberSaveable { mutableLongStateOf(0L) }; var play by rememberSaveable { mutableStateOf(false) }
    fun toggle(k: String, v: Boolean) { if (k == "radar" || k == "sat" || k == "photo") { time = 0; play = false }; Store.update { x -> x.copy(mapLayers = Settings.LAYERS.filter { if (it == k) v else it in x.mapLayers && !(v && k == "sat" && it == "photo") && !(v && k == "photo" && it == "sat") }) } }

    var now by remember { mutableLongStateOf(nowSec()) }
    var past by remember { mutableStateOf(MapMemory.past) }; var offline by remember { mutableStateOf(false) }; var online by remember { mutableStateOf(true) }; val ctx = androidx.compose.ui.platform.LocalContext.current; val life = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(life) { life.repeatOnLifecycle(Lifecycle.State.STARTED) { while (true) { now = nowSec()
        if (Radar.stale(past, offline, now)) { val x = withContext(Dispatchers.IO) { runCatching { Radar.recent() }.getOrNull() }; online = x != null || Pocket.online(ctx); if (x == null) withContext(Dispatchers.IO) { Pocket.init(ctx) }; offline = x == null; if (x != null) past = x }
        delay(if (offline) 10_000 else 60_000) } } }
    val dwd by remember { derivedStateOf { m.z >= 4 && Radar.dwdCovers(Mercator.lat(m.y), Mercator.lon(m.x)) } }
    val radarOn = "radar" in on
    // Satellit allein: die Zeitleiste zeigt die Wolken der letzten Stunden
    // Ohne Netz: was für unterwegs gespeichert ist. Das Radar daraus nur zwei Stunden lang, danach zeigt die Karte die Vorhersage
    val trip = Pocket.pack?.takeIf { offline && !online && now < it.until }; val shots = trip?.takeIf { it.radarAt > 0 && now - it.radarAt in 0 until Pocket.RADAR }
    val film = trip == null && !radarOn && !gridOn && "sat" in on
    val lag by remember { derivedStateOf { val h = if (m.w > 0) (m.w / m.world / 2).coerceAtMost(.5) else .0; listOf(-h, .0, h).maxOf { Sources.filmLag((Mercator.lon(m.x + it) + 540) % 360 - 180) } } }
    val frames = remember(past, now / 600, dwd, radarOn, film, lag, trip, shots) { val all = if (film) Sources.filmTimes(lag, now).map { Frame(it, Sources.film(it), t("Wolken der letzten sechs Stunden", "Clouds of the last six hours")) } else if (radarOn && shots != null) Radar.timeline(shots.past, now, shots.dwd, shots.radarAt).map { f -> Frame(f.time, f.source?.only(Pocket.RAIN), f.origin) }
        else if (radarOn) Radar.timeline(if (trip != null) past.filter { now - it.time < Pocket.RADAR } else past, now, dwd && trip == null) else (0..47).map { Frame(now / 3600 * 3600 + it * 3600L, null, t("Modell", "Model")) }
        if (trip != null) all.filter { it.time <= trip.until } else all }
    val nowIndex = frames.indexOfLast { it.time <= now }.coerceAtLeast(0)
    val i = if (time == 0L || frames.isEmpty()) nowIndex else frames.indices.minBy { kotlin.math.abs(frames[it].time - time) }
    val frame = frames.getOrNull(i)
    val loop = if (radarOn || film) frames.indices.filter { frames[it].source != null }.ifEmpty { frames.indices.toList().take(25) } else frames.indices.toList().take(25)
    val latest by rememberUpdatedState(Triple(frames, loop, i)) // beim Abspielen kommen neue Bilder dazu
    LaunchedEffect(play, s.mapSpeed) { if (play) { val wait = when (s.mapSpeed) { "slow" -> 750L; "fast" -> 220L; else -> 420L }
        while (true) { life.seen(); val (all, run, at) = latest; val k = run.indexOf(at).coerceAtLeast(0); delay(if (k == run.size - 1) wait * 3 else wait); if (run.isEmpty()) continue
            val next = all[run[(k + 1) % run.size]]; m.await(next.source); time = next.time } } }

    // Modellgitter: laden, sobald gebraucht und der Ausschnitt kurz steht
    var kept by remember { mutableStateOf<Pair<Grid, Long>?>(null) }
    var grid by remember { mutableStateOf(MapMemory.grid) }; var gridBusy by remember { mutableStateOf(false) }; var gridBad by remember { mutableStateOf(false) }
    val needGrid = gridOn || (radarOn && frame != null && frame.source == null)
    // Vom letzten Mal: gleich zeigen, das neue kommt nach. Eigener Schritt, sonst läse jede Bewegung der Karte die Datei neu
    LaunchedEffect(needGrid) { if (needGrid && grid == null && kept == null) kept = withContext(Dispatchers.IO) { Grid.kept(ctx) } }
    LaunchedEffect(needGrid, m.x, m.y, m.z, now / 3600, kept) {
        if (!needGrid) { gridBad = false; return@LaunchedEffect }
        if (grid == null) kept?.takeIf { (k, _) -> k.has(m.x, m.y) }?.let { (k, at) -> grid = k; MapMemory.grid = k; MapMemory.gridAt = at }
        delay(350); if (m.w == 0f) return@LaunchedEffect
        val hw = m.w / m.world / 2; val hh = m.h / m.world / 2; val g = grid
        val fine = g != null && g.x1 - g.x0 < hw * 2 * 3.2
        if (g != null && fine && nowSec() - MapMemory.gridAt < 3600 && g.covers(m.x - hw, m.y - hh, m.x + hw, m.y + hh)) { gridBad = false; return@LaunchedEffect }
        val rw = (hw * 1.45).coerceAtMost(.5)
        while (true) { life.seen(); gridBusy = true
            val x = try { withContext(Dispatchers.IO) { runCatching { Grid.load(m.x - rw, (m.y - hh * 1.35).coerceAtLeast(.0), m.x + rw, (m.y + hh * 1.35).coerceAtMost(1.0)) }.getOrNull() } } finally { gridBusy = false }
            val stored = if (x == null && !Pocket.online(ctx)) withContext(Dispatchers.IO) { Pocket.init(ctx); Pocket.pack }?.takeIf { nowSec() < it.until } else null
            if (stored != null && stored.beats(grid, MapMemory.gridAt, m.x, m.y)) { grid = stored.grid; MapMemory.grid = stored.grid; MapMemory.gridAt = stored.at }
            gridBad = x == null && stored == null; if (x != null) { grid = x; MapMemory.grid = x; MapMemory.gridAt = nowSec(); withContext(Dispatchers.IO) { Grid.keep(ctx, x, MapMemory.gridAt) }; break }
            delay(30_000) }
    }
    var spot by remember { mutableStateOf<Spot?>(null) }
    LaunchedEffect(spot?.lat, spot?.lon) { val q = spot ?: return@LaunchedEffect; if (q.now != null) return@LaunchedEffect
        val r = withContext(Dispatchers.IO) { runCatching { Net.point(q.lat, q.lon) }.getOrNull() }; if (spot === q) spot = Spot(q.lat, q.lon, r, r == null) }

    // Ohne Netz das gespeicherte Satellitenbild, aber keine stundenalten Wolken
    val sat = remember(Sources.satTime(now), trip, shots) { if (shots != null) Sources.satellite(shots.radarAt).only(Pocket.SAT) else if (trip != null) null else Sources.satellite(now) }; val photo = remember(now / 3600) { Sources.photo() }; val flash = remember(now / 300) { Sources.flash(now) }
    val base = if ("photo" in on) listOf(photo) else if ("sat" in on) listOfNotNull(sat, frame?.source?.takeIf { film && (play || i < frames.size - 1) }) else emptyList()
    val useGrid = grid.takeIf { needGrid }
    Box(Modifier.fillMaxSize().background(Color(0xFF0A1F2C))) {
        WeatherMap(m, MapLook(base, frame?.source?.takeIf { radarOn }, if (play && (radarOn || film)) loop.indexOf(i).coerceAtLeast(0).let { loop.drop(it + 1) + loop.take(it) }.mapNotNull { frames[it].source } else emptyList(), useGrid, frame?.time ?: now, "wind" in on, "temp" in on, "press" in on, radarOn && frame?.source == null, flash = if ("flash" in on) flash else null), Modifier.fillMaxSize(), u, mark = place,
            description = t("Wetterkarte. Tippen zeigt die Werte an einer Stelle.", "Weather map. Tap for the values at a spot."), onTap = { a, b -> spot = if (spot != null) null else Spot(a, b, null) })
        val low = isLow()
        // Alle Zeiten auf der Karte gehören zum gewählten Ort, ohne Ort zum Handy
        val zone = Store.reports[place?.id]?.forecast; fun at(x: Long) = stamp(x, now, zone?.off(x) ?: (java.util.TimeZone.getDefault().getOffset(x * 1000L) / 1000))
        TopShade()
        Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeBars.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)).padding(bottom = bottom)) {
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 8.dp), Arrangement.spacedBy(8.dp)) {
                for ((k, name) in listOf("radar" to "Radar", "sat" to t("Satellit", "Satellite"), "photo" to t("Tagesfoto", "Day photo"), "flash" to t("Blitze", "Lightning"), "wind" to "Wind", "temp" to t("Temperatur", "Temperature"), "press" to t("Luftdruck", "Pressure"))) MapChip(name, k in on) { toggle(k, it) }
            }
            if (trip != null) Note(t("Ohne Netz · Vorhersage von ${at(trip.at)}", "Offline · forecast from ${at(trip.at)}"), Icons.Rounded.CloudOff)
            else if (offline && past.isEmpty() && radarOn) Note(t("Radar nicht erreichbar", "Radar unreachable")) else if (gridBad) Note(t("Modellwerte nicht erreichbar", "Model values unreachable")) else if (gridBusy && grid == null) Note(t("Modellwerte werden geladen …", "Loading model values …"))
            Row(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.Bottom) {
                Box(Modifier.weight(1f)) { spot?.let { SpotCard(it, u, trip?.let { k -> val x = frame?.time ?: now; k.grid.at(it.lat, it.lon, x)?.let { v -> v to at(x) } }, trip != null) { spot = null } } }
                Column(Modifier.padding(start = 10.dp), Arrangement.spacedBy(8.dp)) {
                    if (place != null) MapButton(Icons.Rounded.MyLocation, t("Zu ${place.name}", "To ${place.name}")) { m.go(place.lat, place.lon, maxOf(m.z, 5.4)) }
                    if (!low) { MapButton(Icons.Rounded.Add, t("Näher", "Zoom in")) { m.zoomBy(1.8) }; MapButton(Icons.Rounded.Remove, t("Weiter weg", "Zoom out")) { m.zoomBy(1 / 1.8) } }
                }
            }
            if (on.isNotEmpty()) Column(Modifier.padding(12.dp).align(Alignment.CenterHorizontally).widthIn(max = 640.dp).fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(MapPanel).padding(start = 8.dp, end = 16.dp, top = 8.dp, bottom = 12.dp)) {
                if (radarOn || gridOn || film) Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(48.dp).clip(CircleShape).clickable { play = !play; if (play && time == 0L && loop.isNotEmpty()) time = frames[loop.first()].time }, Alignment.Center) { Icon(if (play) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, if (play) t("Anhalten", "Pause") else t("Abspielen", "Play"), tint = Color.White) }
                    Column(Modifier.weight(1f)) {
                        val label = frame?.let { at(if (film && !play && i == frames.size - 1) Sources.satTime(now) else it.time) }.orEmpty(); val origin = frame?.origin.orEmpty()
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(label, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                            Text(when { frame == null -> ""; film -> origin; frame.time > now + 300 -> t("Vorhersage, $origin", "Forecast, $origin"); radarOn -> origin; else -> t("Jetzt, $origin", "Now, $origin") }, color = Color.White.copy(alpha = .72f), fontSize = 13.sp)
                        }
                        if (frames.size > 1) Slider(i.toFloat(), { play = false; time = frames[it.roundToInt().coerceIn(frames.indices)].time }, valueRange = 0f..(frames.size - 1f), modifier = Modifier.height(32.dp).semantics { contentDescription = t("Zeit", "Time"); stateDescription = label },
                            colors = SliderDefaults.colors(thumbColor = Color.White, activeTrackColor = Color(0xFF8FD3F0), inactiveTrackColor = Color.White.copy(alpha = .22f)))
                    }
                    if (time != 0L && i != nowIndex) Text(t("Jetzt", "Now"), color = Color(0xFF9ADBFA), fontSize = 14.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.clip(CircleShape).clickable { play = false; time = 0 }.padding(horizontal = 12.dp, vertical = 12.dp))
                }
                if (!low) {
                    if (radarOn) Legend(listOf(0xFF8FD3F0, 0xFF2A8FD0, 0xFF0A5FA8, 0xFFFFE04A, 0xFFFF9A2E, 0xFFE0262E).mapIndexed { i, x -> i / 5f to Color(x) }, listOf(0f to t("Leicht", "Light"), .5f to t("Mäßig", "Moderate"), 1f to t("Stark", "Heavy")))
                    if ("flash" in on) Text(t("Blitze um ${at(Sources.flashTime(now))}: Europa, Afrika, Nahost (EUMETSAT)", "Lightning at ${at(Sources.flashTime(now))}: Europe, Africa, Middle East (EUMETSAT)"), color = Color(0xFFFFE45C), fontSize = 11.sp, modifier = Modifier.padding(start = 12.dp, top = 6.dp))
                    if ("temp" in on) Legend(Grid.tempScale.map { it.first to Color(it.second) }, Grid.tempMarks.map { Grid.tempAt(it) to u.temp(it.toDouble()) })
                    val credit = listOfNotNull(if ("photo" in on) t("Foto: NASA, ${LocalDate.now(ZoneOffset.UTC).minusDays(1).let { "${it.dayOfMonth}.${it.monthValue}." }}", "Photo: NASA, yesterday") else if (sat != null && "sat" in on) t("Satellit: EUMETSAT, NASA", "Satellite: EUMETSAT, NASA") + if (film) "" else ", ${at(Sources.satTime(shots?.radarAt ?: now))}" else null, if (needGrid) t("Modell: Open-Meteo", "Model: Open-Meteo") else null).joinToString(" · ")
                    if (credit.isNotEmpty()) Row(verticalAlignment = Alignment.CenterVertically) { Text(credit, color = Color.White.copy(alpha = .62f), fontSize = 11.sp, modifier = Modifier.weight(1f).padding(start = 12.dp, top = 6.dp))
                        if (trip == null && radarOn && !gridOn && "sat" in on) Text(t("Wolkenfilm", "Cloud film"), color = Color(0xFF9ADBFA), fontSize = 14.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.clip(CircleShape).clickable(role = Role.Button) { toggle("radar", false); time = 1; play = true }.padding(horizontal = 12.dp, vertical = 12.dp)) }
                    if (trip != null) Row(Modifier.padding(start = 12.dp, top = 10.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) { Icon(Icons.Rounded.DownloadDone, null, tint = Color(0xFF9ADBFA), modifier = Modifier.size(20.dp))
                        Column { Text(t("Für unterwegs gespeichert", "Saved for on the go"), color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Medium); Text("${trip.name}, ${Pocket.area(u)}, " + t("bis ${at(trip.until)}", "until ${at(trip.until)}"), color = Color.White.copy(alpha = .72f), fontSize = 13.sp) } }
                }
            }
        }
    }
}

/** Dunkler Verlauf unter der Statusleiste, damit Uhr und Symbole auch über hellen Wolken lesbar sind. */
@Composable
fun TopShade() = Box(Modifier.fillMaxWidth().height(WindowInsets.safeBars.asPaddingValues().calculateTopPadding() + 26.dp).background(Brush.verticalGradient(listOf(Color(0xB3061620), Color(0x73061620), Color.Transparent))))

/** „21:40“, an anderen Tagen mit Wochentag. */
fun stamp(time: Long, now: Long, offset: Int): String {
    fun day(x: Long) = LocalDate.ofEpochDay(Math.floorDiv(x + offset, 86400L))
    val m = Math.floorMod(time + offset, 86400L) / 60
    return (if (day(time) == day(now)) "" else dayName(day(time), day(now)) + " ") + Hours.text(m.toInt())
}

@Composable
private fun Note(text: String, icon: androidx.compose.ui.graphics.vector.ImageVector? = null) = Row(Modifier.padding(horizontal = 14.dp).clip(CircleShape).background(MapPanel).padding(horizontal = 14.dp, vertical = 8.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
    if (icon != null) Icon(icon, null, tint = Color.White, modifier = Modifier.size(18.dp)); Text(text, color = Color.White, fontSize = 13.sp) }

/** Farben und Beschriftung jeweils mit ihrer Stelle auf der Skala, 0 bis 1. */
@Composable
private fun Legend(colors: List<Pair<Float, Color>>, labels: List<Pair<Float, String>>) = Column(Modifier.padding(start = 12.dp, top = 6.dp)) {
    Box(Modifier.fillMaxWidth().height(6.dp).clip(CircleShape).background(Brush.horizontalGradient(*colors.toTypedArray())))
    Box(Modifier.fillMaxWidth()) { for ((at, l) in labels) Text(l, color = Color.White.copy(alpha = .8f), fontSize = 11.sp, modifier = Modifier.align(BiasAbsoluteAlignment(at * 2 - 1, 0f))) }
}

@Composable
private fun SpotCard(s: Spot, u: Units, /** Ohne Netz: Werte aus der gespeicherten Vorhersage und deren Uhrzeit. */ kept: Pair<Grid.Point, String>?, away: Boolean, close: () -> Unit) {
    val near = remember(s.lat, s.lon) { Atlas.near(s.lat, s.lon) }; var saved by remember(s.lat, s.lon) { mutableStateOf(false) }
    Column(Modifier.widthIn(max = 300.dp).clip(RoundedCornerShape(20.dp)).background(MapPanel).padding(start = 16.dp, bottom = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) { Text(near?.let { t("Bei ${it.name}", "Near ${it.name}") } ?: "%.2f, %.2f".format(s.lat, s.lon), color = Color.White.copy(alpha = .8f), fontSize = 13.sp, modifier = Modifier.weight(1f)); Box(Modifier.size(44.dp).clip(CircleShape).clickable(onClick = close), Alignment.Center) { Icon(Icons.Rounded.Close, t("Schließen", "Close"), tint = Color.White, modifier = Modifier.size(20.dp)) } }
        val n = s.now
        if (n == null && s.failed && kept != null) { val (v, time) = kept
            Text(u.tempFull(v.temp) + ", " + if (v.rain < .1) t("trocken", "dry") else t("Regen ${u.rain(v.rain)}", "Rain ${u.rain(v.rain)}"), color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
            Text(t("Wind ${u.wind(v.wind)} aus ${compass(v.dir)}\nLuftdruck ${u.pressure(v.press)}\nGespeicherte Vorhersage für $time", "Wind ${u.wind(v.wind)} from ${compass(v.dir)}\nPressure ${u.pressure(v.press)}\nSaved forecast for $time"), color = Color.White.copy(alpha = .85f), fontSize = 13.sp, lineHeight = 19.sp)
        } else if (n == null) Text(if (s.failed && away) t("Außerhalb der gespeicherten Karte", "Outside the saved map") else if (s.failed) t("Keine Verbindung", "No connection") else t("Wird geladen …", "Loading …"), color = Color.White, fontSize = 15.sp)
        else {
            Text("${u.tempFull(n.temp)}, ${kindName(n.code, n.day)}", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
            Text(t("Wind ${u.wind(n.wind)} aus ${compass(n.dir)}, Böen ${u.wind(n.gust)}\nLuftdruck ${u.pressure(n.pressure)}, Feuchte ${u.percent(n.humidity)}", "Wind ${u.wind(n.wind)} from ${compass(n.dir)}, gusts ${u.wind(n.gust)}\nPressure ${u.pressure(n.pressure)}, humidity ${u.percent(n.humidity)}"), color = Color.White.copy(alpha = .85f), fontSize = 13.sp, lineHeight = 19.sp)
            if (Store.places.value.size < Store.MAX) Text(if (saved) t("Gespeichert", "Saved") else t("Als Ort speichern", "Save as place"), color = Color(0xFF9ADBFA), fontSize = 14.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.clip(CircleShape).clickable(enabled = !saved) {
                saved = true; val a = Place.round(s.lat); val b = Place.round(s.lon); val near1 = near?.takeIf { kotlin.math.abs(it.lat - a) + kotlin.math.abs(it.lon - b) < .6 }
                val p = Place("m$a,$b", near1?.name ?: "$a, $b", a, b, near1?.country.orEmpty()); MapMemory.place = "${p.id} ${p.lat} ${p.lon}"; Store.add(p) }.padding(vertical = 12.dp))
        }
    }
}
