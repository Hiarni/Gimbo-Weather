package dev.hiarni.gimbo.weather

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.SwapVert
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/** Start, Ziel und die geladene Strecke, solange die App lebt. */
object RouteMemory { /** Start von Hand gewählt; sonst folgt er dem Ort der Startseite. */ var own = false; var from by mutableStateOf<Place?>(null); var to by mutableStateOf<Place?>(null); var route by mutableStateOf<Route?>(null); var weather by mutableStateOf<List<List<RoadHour>>?>(null); var key = ""; var at = 0L }

/** Farbige Abschnitte: jede Stelle färbt die Strecke bis zur Mitte zu ihren Nachbarn. */
fun Trip.colored(): List<Pair<Int, DoubleArray>> = stops.indices.map { i -> val a = if (i == 0) 0.0 else (stops[i - 1].part + stops[i].part) / 2; val b = if (i == stops.size - 1) 1.0 else (stops[i].part + stops[i + 1].part) / 2
    val l = listOf(route.at(a)) + route.line.indices.filter { route.parts[it] > a && route.parts[it] < b }.map { route.line[it] } + route.at(b)
    stops[i].hour.danger.color to DoubleArray(l.size * 2) { k -> if (k % 2 == 0) Mercator.x(l[k / 2].second) else Mercator.y(l[k / 2].first) } }

/** Routenwetter: was unterwegs wann zu erwarten ist. */
@Composable
fun RouteScreen(close: () -> Unit) {
    val c = MaterialTheme.colorScheme; val look = look(); val u = look.units; val now = clockNow(); val m = RouteMemory; val uri = LocalUriHandler.current
    var pick by rememberSaveable { mutableStateOf("") }; var start by rememberSaveable { mutableLongStateOf(0L) }; var bad by remember { mutableStateOf<String?>(null) }; var again by remember { mutableIntStateOf(0) }
    BackHandler { if (pick.isNotEmpty()) pick = "" else close() }
    // „Mein Standort“ wandert mit
    fun live(p: Place?) = if (p?.gps == true) Store.places.value.firstOrNull { it.gps } ?: p else p
    (if (m.own) live(m.from) else Store.places.value.getOrNull(Store.current.value) ?: m.from).let { if (it != m.from) m.from = it }; live(m.to).let { if (it != m.to) m.to = it }
    val from = m.from; val to = m.to; val key = if (from == null || to == null || (from.lat == to.lat && from.lon == to.lon)) "" else "${from.lat},${from.lon};${to.lat},${to.lon}"
    LaunchedEffect(key, again, now / 900) { if (key.isEmpty() || (key == m.key && m.weather != null && nowSec() - m.at < 1800)) return@LaunchedEffect
        if (key != m.key) { m.route = null; m.weather = null; m.key = key }; bad = null
        val r = m.route ?: withContext(Dispatchers.IO) { runCatching { Route.load(from!!, to!!) } }.let { x -> x.getOrNull() ?: run { bad = if ((x.exceptionOrNull() as? Net.Http)?.code == 400) t("Dorthin führt keine Straße.", "There is no road to that place.") else t("Die Strecke ließ sich nicht laden.", "Couldn't load the route."); return@LaunchedEffect } }
        // Über das Meer endet der Weg am Ufer: dann nicht so tun, als käme man hin
        if (listOf(r.line.first() to from!!, r.line.last() to to!!).any { (a, p) -> Storms.km(a.first, a.second, p.lat, p.lon) > 25 }) { bad = t("Dorthin führt keine Straße.", "There is no road to that place."); return@LaunchedEffect }
        m.route = r; var w: List<List<RoadHour>>? = null
        for (i in 0..2) { if (i > 0) delay(3000L * i); w = withContext(Dispatchers.IO) { runCatching { Route.weather(r) }.onFailure { if (BuildConfig.DEBUG) android.util.Log.w("Route", it) }.getOrNull() }; if (w != null) break }
        if (w == null) bad = t("Das Wetter der Strecke ließ sich nicht laden.", "Couldn't load the weather along the route.") else { m.weather = w; m.at = nowSec() } }
    Column(Modifier.fillMaxSize().background(c.background).clickable(remember { MutableInteractionSource() }, null) { }.windowInsetsPadding(WindowInsets.safeBars.union(WindowInsets.ime)).padding(horizontal = 14.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(Modifier.widthIn(max = 1000.dp).fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) { Box(Modifier.size(48.dp).clip(CircleShape).clickable { if (pick.isNotEmpty()) pick = "" else close() }, Alignment.Center) { Icon(Ic.Back, t("Zurück", "Back"), tint = c.onSurface) }
            Text(when (pick) { "from" -> t("Start wählen", "Choose start"); "to" -> t("Ziel wählen", "Choose destination"); else -> t("Routenwetter", "Route weather") }, color = c.onSurface, fontSize = 24.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 4.dp)) }
        if (pick.isNotEmpty()) { Column(Modifier.widthIn(max = 720.dp).weight(1f)) { Finder(false, { p -> if (pick == "from") { m.from = p; m.own = true } else m.to = p; pick = "" }) { } }; return@Column }

        val r = if (key.isEmpty()) null else m.route; val w = m.weather; val trip = if (r == null || w == null) null else { val end = w.minOf { it.last().time }; Trip(r, w, (if (start < now) now else start).coerceAtMost((end - r.seconds.toLong()).coerceAtLeast(now))) }
        fun at(s: Trip.Stop) = stamp(s.time, now, s.hour.off)
        fun leave(t: Trip) = at(t.stops.first())
        fun name(s: Trip.Stop) = if (s.part == 0.0) from!!.name else if (s.part == 1.0) to!!.name else r!!.at(s.part).let { (a, b) -> Atlas.near(a, b)?.name }.orEmpty()
        /** Nur größere Städte haben einen Namen; dazwischen zählt die gefahrene Strecke. */
        fun place(s: Trip.Stop) = r!!.at(s.part).let { (a, b) -> if (s.part == 0.0 || s.part == 1.0 || (Atlas.near(a, b)?.let { Storms.km(a, b, it.lat, it.lon) } ?: 99.0) < 15) name(s) else t("Nach ${u.distance(s.part * r.meters)}", "After ${u.distance(s.part * r.meters)}") }
        val ends = @Composable { Row(Modifier.clip(RoundedCornerShape(22.dp)).background(c.surface).padding(end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) { for ((k, p, tone) in listOf(Triple("from", from, c.onSurface), Triple("to", to, Color(0xFFFF7D5E)))) { if (k == "to") HorizontalDivider(Modifier.padding(start = 44.dp), .7.dp, c.outlineVariant)
                Row(Modifier.fillMaxWidth().clickable { pick = k }.heightIn(min = 54.dp).padding(horizontal = 18.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) { Box(Modifier.size(10.dp).clip(CircleShape).background(tone))
                    Column(Modifier.padding(start = 16.dp)) { Text(if (k == "from") t("Start", "Start") else t("Ziel", "Destination"), color = c.onSurfaceVariant, fontSize = 12.sp); Text(p?.name ?: t("Ort wählen", "Choose a place"), color = if (p == null) c.primary else c.onSurface, fontSize = 16.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis) } } } }
            if (to != null) Box(Modifier.size(48.dp).clip(CircleShape).clickable { val x = m.from; m.from = m.to; m.to = x; m.own = true }, Alignment.Center) { Icon(Icons.Rounded.SwapVert, t("Start und Ziel tauschen", "Swap start and destination"), tint = c.onSurfaceVariant) } } }
        val map = @Composable { h: androidx.compose.ui.unit.Dp -> if (r != null) { val state = remember(r) { MapState(r.line[0].first, r.line[0].second, 6.0) }
            BoxWithConstraints(Modifier.fillMaxWidth().height(h).clip(RoundedCornerShape(22.dp))) { LaunchedEffect(r, maxWidth, maxHeight) { while (state.w == 0f) delay(16); delay(50); state.fit(r.line) }
                val parts = remember(trip?.start, w) { trip?.colored() ?: listOf(0xFF8FA3AE.toInt() to DoubleArray(r.line.size * 2) { k -> if (k % 2 == 0) Mercator.x(r.line[k / 2].second) else Mercator.y(r.line[k / 2].first) }) }
                WeatherMap(state, MapLook(emptyList(), null, route = parts), Modifier.fillMaxSize(), u, still = true, description = t("Karte der Strecke", "Map of the route")) } } }
        val control = @Composable { if (trip != null) { val steps = ((minOf(48 * 3600L, w!!.minOf { it.last().time } - now - trip.route.seconds.toLong())) / 1800).toInt().coerceAtLeast(1); val base = now / 1800 * 1800; val i = if (trip.start <= now) 0 else ((trip.start - base) / 1800.0).roundToInt().coerceIn(1, steps); val label = if (trip.start <= now) t("Jetzt", "Now") else leave(trip)
            Column { TitleValue(Modifier.fillMaxWidth().padding(horizontal = 6.dp), { Text(t("Abfahrt", "Departure"), color = c.onSurface, fontSize = 15.sp) }) { Text(label + t(", an ${at(trip.stops.last())}", ", arrive ${at(trip.stops.last())}"), color = c.primary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold) }
                Slider(i.toFloat(), { x -> start = if (x.roundToInt() == 0) 0 else base + x.roundToInt() * 1800L }, valueRange = 0f..steps.toFloat(), modifier = Modifier.semantics { contentDescription = t("Abfahrt", "Departure"); stateDescription = label }) } } }
        val result = @Composable { if (trip != null) { val s = trip.first; val d = trip.worst; val best = remember(trip.start, w, now) { Trip.better(trip, now) }
            Column(Modifier.clip(RoundedCornerShape(22.dp)).background(c.surface).padding(vertical = 14.dp)) { Column(Modifier.padding(horizontal = 18.dp)) {
                Text(if (d == Danger.NONE) t("Trockene Fahrt ohne Störung", "Dry trip, nothing in the way") else place(s).let { x -> if (x.startsWith(t("Nach ", "After "))) t("${d.title} ${x.replaceFirst('N', 'n')} gegen ${at(s)}", "${d.title} ${x.replaceFirst('A', 'a')} around ${at(s)}") else t("${d.title} bei $x gegen ${at(s)}", "${d.title} near $x around ${at(s)}") }, color = c.onSurface, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                Text("${u.distance(trip.route.meters)}, ${(trip.route.seconds / 60).roundToInt().let { "${it / 60}:%02d h".format(java.util.Locale.ROOT, it % 60) }} " + t("ohne Verkehr", "without traffic"), color = c.onSurfaceVariant, fontSize = 13.sp)
                if (trip.stops.any { it.hour.off != java.util.TimeZone.getDefault().getOffset(it.time * 1000) / 1000 }) Text(t("Alle Zeiten in der Ortszeit der jeweiligen Stelle", "All times in the local time of each stop"), color = c.onSurfaceVariant, fontSize = 13.sp)
                if (best != null) Text(t("Besser: Abfahrt ${leave(best)}, ", "Better: leave ${leave(best)}, ") + if (best.worst == Danger.NONE) t("dann bleibt es trocken", "then it stays dry") else t("dann nur ${best.worst.title}", "then only ${best.worst.title.lowercase()}"), color = c.primary, fontSize = 15.sp, fontWeight = FontWeight.Medium, modifier = Modifier.clip(RoundedCornerShape(10.dp)).clickable { start = best.start }.padding(vertical = 12.dp)) }
                Spacer(Modifier.height(6.dp))
                val wide = trip.stops.any { ' ' in at(it) } // mit Wochentag; vor AM und PM steht ein geschütztes Leerzeichen
                for (x in trip.stops) Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) { val g = x.hour.danger; val code = if (g == Danger.FOG) 45 else x.hour.code // Nebel aus der Sichtweite bekommt auch sein Symbol
                    Box(Modifier.size(9.dp).clip(CircleShape).background(Color(g.color))); Text(at(x), color = c.onSurface, fontSize = 14.sp, maxLines = 1, modifier = Modifier.padding(start = 10.dp).widthIn(min = if (Hours.full) (if (wide) 76.dp else 48.dp) else if (wide) 98.dp else 64.dp))
                    Painted(kindName(code, x.hour.day), Modifier.padding(horizontal = 8.dp).size(28.dp)) { k, z, _ -> Draw.icon(k, Kind.of(code), x.hour.day, 0f, 0f, z, look) }
                    Column(Modifier.weight(1f)) { Text(place(x), color = c.onSurface, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis); if (g != Danger.NONE) Text(g.title + when (g) { Danger.RAIN, Danger.HEAVY, Danger.SNOW -> ", " + u.rain(x.hour.rain) + "/h"; Danger.WIND -> ", " + u.wind(x.hour.gust); else -> "" }, color = c.onSurfaceVariant, fontSize = 13.sp) }
                    Text(u.temp(x.hour.temp), color = c.onSurface, fontSize = 16.sp, fontWeight = FontWeight.SemiBold) } } } }
        val foot = @Composable { if (r != null) Column { Text(t("Modellwerte für jede volle Stunde, keine Auskunft über den Straßenzustand. Wetter: Open-Meteo. Strecke: © OpenStreetMap-Mitwirkende, FOSSGIS.", "Model values for every full hour, not a road condition report. Weather: Open-Meteo. Route: © OpenStreetMap contributors, FOSSGIS."), color = c.onSurfaceVariant, fontSize = 12.sp, lineHeight = 17.sp, modifier = Modifier.padding(horizontal = 6.dp))
            Text(t("Fehler in der Karte melden", "Report a map error"), color = c.primary, fontSize = 13.sp, modifier = Modifier.clip(CircleShape).clickable { runCatching { uri.openUri("https://www.openstreetmap.org/fixthemap") } }.padding(horizontal = 6.dp, vertical = 12.dp)) } }
        val state = @Composable { if (to == null) Hint(t("Wähle ein Ziel. Die App zeigt dann, wo du unterwegs wann in Regen, Schnee, Glätte oder Sturm kommst.", "Choose a destination. The app then shows where and when you'll meet rain, snow, ice or gusts on the way."))
            else if (key.isEmpty()) Hint(t("Start und Ziel sind derselbe Ort.", "Start and destination are the same place."))
            else if (bad != null) Column(verticalArrangement = Arrangement.spacedBy(10.dp)) { Hint(bad!!); if (bad != t("Dorthin führt keine Straße.", "There is no road to that place.")) GimboButton(t("Nochmal versuchen", "Try again"), primary = false) { m.at = 0; again++ } } else if (trip == null) Hint(t("Strecke und Wetter werden geladen …", "Loading route and weather …")) }
        BoxWithConstraints(Modifier.widthIn(max = 1000.dp).weight(1f)) { val gap = Arrangement.spacedBy(12.dp)
            if (maxWidth >= 640.dp) Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) { Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), gap) { ends(); state(); map(if (isLow()) 190.dp else 380.dp); control(); foot() }; Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(bottom = 16.dp), gap) { result() } }
            else Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 16.dp), gap) { ends(); state(); map(210.dp); control(); result(); foot() } }
    }
}
