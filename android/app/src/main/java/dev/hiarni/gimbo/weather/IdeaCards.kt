package dev.hiarni.gimbo.weather

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.DirectionsBike
import androidx.compose.material.icons.automirrored.rounded.DirectionsRun
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

private const val AHEAD = 72 * 3600L

/** Tagesbogen, an dem man die Zeit verschiebt: eine Bogenbreite sind zwölf Stunden, von heute früh bis drei Tage voraus. [peek] null heißt jetzt. */
@Composable
fun DayArc(f: Forecast, time: Long, peek: Long?, look: Look, modifier: Modifier, onPeek: (Long?) -> Unit) {
    var width by remember { mutableIntStateOf(1) }; var base by remember { mutableLongStateOf(0L) }; var moved by remember { mutableFloatStateOf(0f) }
    val haptic = LocalHapticFeedback.current; val shown = peek ?: time; val n = f.at(shown)
    val first = f.days[f.today(time)].time; val last = minOf(time + AHEAD, f.hours.last().time)
    fun go(x: Long) { val y = (x / 900 * 900).coerceIn(first, last); if (abs(y - time) < 1200) { if (peek != null) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove); onPeek(null) } else { if (y / 3600 != shown / 3600) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove); onPeek(y) } }
    Painted("${kindName(n.code, n.day)}, ${look.units.temp(n.temp)}", modifier.onSizeChanged { width = max(1, it.width) }
        .semantics { stateDescription = if (peek == null) t("Jetzt", "Now") else dayName(f.date(shown), f.date(time), true) + " " + f.hm(shown); progressBarRangeInfo = ProgressBarRangeInfo((shown - first).toFloat(), 0f..(last - first).toFloat(), ((last - first) / 3600).toInt()); setProgress { go(first + it.toLong()); true } }
        .draggable(rememberDraggableState { moved += it; go(base + (moved / width * 43200).toLong()) }, Orientation.Horizontal, onDragStarted = { base = shown; moved = 0f; Store.prefs.edit().putBoolean("arcUsed", true).apply() })) { c, w, h -> Draw.arc(c, w, h, f, shown, look) }
}

/** Zeile unter dem Bogen: gewählte Zeit mit Rückweg, sonst Vergleich mit gestern oder beim ersten Mal der Hinweis aufs Ziehen. */
@Composable
fun ArcLine(f: Forecast, time: Long, peek: Long?, u: Units, ink: Color, onPeek: (Long?) -> Unit) = Box(Modifier.heightIn(min = 44.dp), Alignment.Center) {
    val used = remember(peek == null) { Store.prefs.getBoolean("arcUsed", false) }
    if (peek != null) Row(Modifier.clip(CircleShape).background(ink.copy(alpha = .16f)).clickable(onClickLabel = t("Zurück zu jetzt", "Back to now")) { onPeek(null) }.padding(horizontal = 16.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Rounded.History, null, tint = ink, modifier = Modifier.size(18.dp)); Text(t("${dayName(f.date(peek), f.date(time))} ${f.hm(peek)}, zurück zu jetzt", "${dayName(f.date(peek), f.date(time))} ${f.hm(peek)}, back to now"), color = ink, fontSize = 14.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(start = 8.dp)) }
    else { val d = Ideas.yesterday(f, time); val text = if (!used) t("Am Bogen ziehen zeigt spätere Stunden", "Drag the arc to see later hours") else if (d != null && "compare" !in Store.settings.value.hide) Ideas.yesterdayText(d, u) else ""
        Text(text, color = ink.copy(alpha = .9f), fontSize = 14.sp, textAlign = TextAlign.Center) }
}

@Composable
private fun Line(icon: ImageVector, title: String, sub: String?, ink: Color, value: String? = null) = Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
    Icon(icon, null, tint = ink.copy(alpha = .85f), modifier = Modifier.size(22.dp))
    Column(Modifier.weight(1f).padding(start = 12.dp)) { if (value == null) Text(title, color = ink, fontSize = 15.sp) else TitleValue(Modifier.fillMaxWidth(), { Text(title, color = ink, fontSize = 15.sp) }) { Text(value, color = ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold) }; if (sub != null) Text(sub, color = ink.copy(alpha = .72f), fontSize = 13.sp, lineHeight = 18.sp) }
}

@Composable
fun AdviceCard(f: Forecast, time: Long, glass: Boolean, ink: Color) {
    val wear = remember(f, time / 600) { Ideas.wear(f, time) }; val (open, win) = remember(f, time / 600) { Ideas.windows(f, time) }; if (wear.isEmpty()) return
    val c = f.clock(time)
    Card(Modifier.fillMaxWidth(), if (c >= 21) t("Für morgen", "For tomorrow") else t("Was brauche ich?", "What do I need?"), glass) {
        Line(Icons.Rounded.Checkroom, wear[0], wear.drop(1).joinToString("\n").ifEmpty { null }, ink)
        Line(if (open) Icons.Rounded.Air else Icons.Rounded.SensorWindow, win, null, ink)
    }
}

private fun icon(p: Ideas.Plan) = when (p) { Ideas.Plan.RUN -> Icons.AutoMirrored.Rounded.DirectionsRun; Ideas.Plan.BIKE -> Icons.AutoMirrored.Rounded.DirectionsBike; Ideas.Plan.GRILL -> Icons.Rounded.OutdoorGrill; Ideas.Plan.WASH -> Icons.Rounded.DryCleaning; Ideas.Plan.STARS -> Icons.Rounded.AutoAwesome }

@Composable
fun SlotsCard(f: Forecast, time: Long, glass: Boolean, ink: Color) {
    val s = Store.settings.value; val l = remember(f, time / 600, s.temp, s.wind) { Ideas.Plan.entries.map { it to Ideas.best(it, f, time) } }
    Card(Modifier.fillMaxWidth(), t("Bestes Zeitfenster in 48 Stunden", "Best time within 48 hours"), glass) {
        for ((p, b) in l) if (b != null) Line(icon(p), t(p.de, p.en), b.why, ink, dayName(f.date(b.from), f.date(time)) + " " + f.hm(b.from) + "–" + f.hm(b.to))
        val none = l.filter { it.second == null }.map { t(it.first.de, it.first.en) }
        if (none.isNotEmpty()) Text(t("Eher nicht: ", "Better not: ") + none.joinToString(", "), color = ink.copy(alpha = .72f), fontSize = 13.sp, modifier = Modifier.padding(top = 4.dp))
    }
}

@Composable
fun CompareCard(r: Report, time: Long, glass: Boolean, ink: Color, u: Units) {
    val f = r.forecast; val i = f.today(time); val d = f.days[i]; val y = f.days.getOrNull(i - 1); val o = r.year; if (y == null && o == null) return
    Card(Modifier.fillMaxWidth(), t("Im Vergleich", "Compared"), glass) {
        @Composable fun row(name: String, max: Double, min: Double, rain: Double, code: Int) = Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(name, color = ink, fontSize = 15.sp, modifier = Modifier.weight(1f)); Painted(kindName(code), Modifier.size(26.dp)) { c, w, _ -> Draw.icon(c, Kind.of(code), true, 0f, 0f, w, Look(android.graphics.Color.argb(255, (ink.red * 255).toInt(), (ink.green * 255).toInt(), (ink.blue * 255).toInt()), units = u)) }
            Text(u.temp(min) + " / " + u.temp(max), color = ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.End, modifier = Modifier.widthIn(min = 84.dp)); Text(u.rain(rain), color = ink.copy(alpha = .72f), fontSize = 13.sp, textAlign = TextAlign.End, modifier = Modifier.widthIn(min = 62.dp)) }
        row(t("Heute", "Today"), d.max, d.min, d.rain, d.code); if (y != null) row(t("Gestern", "Yesterday"), y.max, y.min, y.rain, y.code); if (o != null) row(t("Vor einem Jahr", "A year ago"), o.max, o.min, o.rain, o.code)
    }
}

@Composable
fun MountainCard(f: Forecast, time: Long, glass: Boolean, ink: Color, u: Units) {
    val m = remember(f, time / 3600) { Ideas.mountain(f, time) } ?: return; val dim = ink.copy(alpha = .72f)
    Card(Modifier.fillMaxWidth(), t("Berg und Schnee", "Mountains and snow"), glass) {
        Value(t("Schneefallgrenze", "Snow line"), u.height(m.snowLine), ink, dim); Value(t("Nullgradgrenze", "Freezing level"), u.height(m.zero), ink, dim)
        if (!m.t1500.isNaN()) Value(t("Auf ${u.height(1500.0)}", "At ${u.height(1500.0)}"), u.temp(m.t1500), ink, dim)
        if (!m.t3000.isNaN()) Value(t("Auf ${u.height(3000.0)}", "At ${u.height(3000.0)}"), u.temp(m.t3000) + ", " + u.wind(m.w3000), ink, dim)
        if (m.depth >= .01) Value(t("Schneehöhe am Ort", "Snow depth here"), u.snow(m.depth * 100), ink, dim); if (m.fresh >= .5) Value(t("Neuschnee in 3 Tagen", "Fresh snow in 3 days"), u.snow(m.fresh), ink, dim)
        Text(t("Modellwerte, kein Lawinenbericht", "Model values, not an avalanche bulletin"), color = dim, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp))
    }
}

/** Meer und nächster See; nur wo es sie gibt. */
@Composable
fun WaterCards(p: Place, f: Forecast, time: Long, glass: Boolean, look: Look) {
    val w = Extra.water[Extra.key(p)] ?: return; val ink = Color(look.ink); val dim = ink.copy(alpha = .72f); val u = look.units; val today = f.date(time)
    @Composable fun big(value: String, side: String) = Row(verticalAlignment = Alignment.CenterVertically) { Text(value, color = ink, fontFamily = Jost, fontSize = 38.sp); Text(side, color = dim, fontSize = 14.sp, lineHeight = 19.sp, textAlign = TextAlign.End, modifier = Modifier.weight(1f).padding(start = 12.dp)) }
    w.sea?.let { s -> Card(Modifier.fillMaxWidth(), t("Meer", "Sea"), glass) {
        val wave = t("Wellen ${u.wave(s.wave)}", "Waves ${u.wave(s.wave)}") + (if (s.dir.isNaN()) "" else t(" aus ${compass(s.dir)}", " from ${compass(s.dir)}")) + if (s.period.isNaN()) "" else t("\nalle ${u.plain(s.period)} Sekunden", "\nevery ${u.plain(s.period)} seconds")
        if (s.temp.isNaN()) Text(wave, color = ink, fontSize = 15.sp) else big(u.water(s.temp), wave)
        val l = s.days.filter { f.day(it.first) >= today }.take(7)
        if (l.size > 1) { Painted(t("Höchste Wellen. ", "Highest waves. ") + l.joinToString(". ") { dayName(f.day(it.first), today, true) + " " + u.wave(it.second) }, Modifier.padding(top = 8.dp).fillMaxWidth().height(110.dp)) { c, x, h -> Draw.waves(c, x, h, l.map { it.second }, l.map { dayName(f.day(it.first), today).let { n -> if (n.length > 5) n.take(2) else n } }, look, h / 110) }
            Text(t("Höchste Wellen je Tag in ${u.wave(0.0).substringAfter(' ')}. Modellwerte, nicht für die Schifffahrt.", "Highest waves per day in ${u.wave(0.0).substringAfter(' ')}. Model values, not for navigation."), color = dim, fontSize = 12.sp, lineHeight = 17.sp) }
    } }
    w.lake?.let { k -> val now = (k.temps.lastOrNull { it.first <= today } ?: k.temps.first()); val end = k.temps.last(); val d = end.second - now.second
        Card(Modifier.fillMaxWidth(), k.info.name, glass) {
            big(u.water(now.second), if (end.first <= today) "" else dayName(end.first, today, true).let { n -> if (abs(d) < .3) t("bleibt bis $n gleich", "stays the same until $n") else if (d > 0) t("steigt bis $n auf ${u.water(end.second)}", "rises to ${u.water(end.second)} by $n") else t("sinkt bis $n auf ${u.water(end.second)}", "drops to ${u.water(end.second)} by $n") })
            Text(t("Wassertemperatur in 1 m Tiefe, berechnet (Eawag)", "Water temperature at 1 m depth, modelled (Eawag)"), color = dim, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp)) } }
}

@Composable
fun AuroraCard(p: Place, f: Forecast, time: Long, glass: Boolean, ink: Color) {
    val kp = Store.kp.value; val a = remember(kp, f, time / 1800) { Ideas.aurora(kp, f, time, p.lat, p.lon) } ?: return
    // Weit im Süden nur zeigen, wenn wirklich etwas möglich ist
    if (a.level == 0 && abs(Ideas.magLat(p.lat, p.lon)) < 54) return; val u = Units(Store.settings.value)
    Card(Modifier.fillMaxWidth(), t("Polarlicht", "Aurora"), glass) {
        Line(Icons.Rounded.AutoAwesome, when (a.level) { 2 -> t("Mit freiem Auge möglich", "Visible to the naked eye"); 1 -> t("Tief am Horizont möglich", "Possible low on the horizon"); else -> t("Kaum Chance", "Little chance") },
            t("Kp bis ${u.plain(a.kp, 1)}, ab ${u.plain(Ideas.kpNeeded(p.lat, p.lon), 0)} lohnt der Blick nach ${if (p.lat < 0) "Süden" else "Norden"}", "Kp up to ${u.plain(a.kp, 1)}, look ${if (p.lat < 0) "south" else "north"} from ${u.plain(Ideas.kpNeeded(p.lat, p.lon), 0)}") + if (a.cloud.isNaN()) "" else t(", ${u.percent(a.cloud)} Wolken", ", ${u.percent(a.cloud)} clouds"), ink, dayName(f.date(a.time), f.date(time)) + " " + f.hm(a.time))
    }
}

/** Goldene Stunden in der Karte „Sonne und Mond“. */
@Composable
fun GoldenLines(p: Place, f: Forecast, time: Long, ink: Color) {
    val l = remember(f, time / 600) { Ideas.golden(f, time, p.lat, p.lon) }
    for (g in l) Line(Icons.Rounded.PhotoCamera, if (g.morning) t("Goldene Stunde früh", "Golden hour, morning") else t("Goldene Stunde abends", "Golden hour, evening"), Ideas.colors(g).ifEmpty { null }, ink, (if (f.date(g.from) == f.date(time)) "" else dayName(f.date(g.from), f.date(time)) + " ") + f.hm(g.from) + "–" + f.hm(g.to))
}

/** Blitz in der Nähe, solange die Meldung frisch ist. */
@Composable
fun FlashLine(r: Report, time: Long, glass: Boolean) {
    val km = r.flash ?: return; if (km < 0 || time - r.loaded > 1800) return; val u = Units(Store.settings.value)
    Row(Modifier.padding(top = 10.dp).clip(RoundedCornerShape(18.dp)).background(if (glass) Color(0xB3061A24) else MaterialTheme.colorScheme.surface).padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Rounded.Bolt, null, tint = Color(0xFFFFC53D)); Text(if (km < 5) t("Blitze ganz in der Nähe", "Lightning very close") else t("Blitze ${u.distance(km * 1000)} entfernt", "Lightning ${u.distance(km * 1000)} away"), color = if (glass) Color.White else MaterialTheme.colorScheme.onSurface, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 8.dp)) }
}

/** Reiseansicht: alle Orte nebeneinander, je Tag der schönste markiert. */
@Composable
fun Travel(close: () -> Unit) {
    val c = MaterialTheme.colorScheme; val look = look(); val u = look.units; val now = clockNow(); BackHandler(onBack = close)
    val list = Store.places.value.mapNotNull { p -> Store.reports[p.id]?.let { p to it.forecast } }
    Column(Modifier.fillMaxSize().background(c.background).clickable(remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, null) { }.windowInsetsPadding(WindowInsets.safeBars).padding(horizontal = 14.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(Modifier.widthIn(max = 1000.dp).fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) { Box(Modifier.size(48.dp).clip(CircleShape).clickable(onClick = close), Alignment.Center) { Icon(Ic.Back, t("Zurück", "Back"), tint = c.onSurface) }; Text(t("Reiseansicht", "Travel view"), color = c.onSurface, fontSize = 24.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 4.dp)) }
        if (list.isEmpty()) return@Column
        // Nach Datum ausrichten: Orte in anderen Zeitzonen können schon einen Tag weiter sein
        val start = list.minOf { (_, f) -> f.date(now) }; val dates = (0L..9L).map { start.plusDays(it) }; val days = list.map { (_, f) -> dates.map { d -> f.days.firstOrNull { f.day(it.time) == d } } }
        val top = dates.indices.map { i -> days.indices.filter { days[it][i] != null }.maxByOrNull { Ideas.travel(days[it][i]!!) } }
        Text(t("Markiert ist je Tag der Ort mit dem schönsten Wetter: warm, trocken, sonnig.", "Each day the place with the nicest weather is marked: warm, dry, sunny."), color = c.onSurfaceVariant, fontSize = 13.sp, modifier = Modifier.widthIn(max = 1000.dp).fillMaxWidth().padding(start = 6.dp, bottom = 10.dp))
        val across = rememberScrollState()
        Column(Modifier.widthIn(max = 1000.dp).clip(RoundedCornerShape(22.dp)).background(c.surface).verticalScroll(rememberScrollState())) {
            Row(Modifier.padding(start = 16.dp, top = 12.dp)) { Spacer(Modifier.width(96.dp)); Row(Modifier.horizontalScroll(across)) { for (d in dates) Text(dayName(d, start) + "\n" + dayNumber(d), color = c.onSurfaceVariant, fontSize = 13.sp, textAlign = TextAlign.Center, modifier = Modifier.width(66.dp)) } }
            list.forEachIndexed { k, (p, _) -> if (k > 0) HorizontalDivider(Modifier.padding(start = 16.dp), .7.dp, c.outlineVariant)
                Row(Modifier.padding(start = 16.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) { Text(p.name, color = c.onSurface, fontSize = 15.sp, fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.width(96.dp).padding(end = 8.dp))
                    Row(Modifier.horizontalScroll(across)) { days[k].forEachIndexed { i, d -> val best = top[i] == k && list.size > 1
                        Column(Modifier.width(66.dp).padding(2.dp).clip(RoundedCornerShape(14.dp)).background(if (best) c.primaryContainer else Color.Transparent).padding(vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) { if (d != null) {
                            Painted(kindName(d.code) + if (best) t(", schönstes Wetter", ", nicest weather") else "", Modifier.size(30.dp)) { g, w, _ -> Draw.icon(g, Kind.of(d.code), true, 0f, 0f, w, look) }
                            Text(u.temp(d.max), color = c.onSurface, fontSize = 16.sp, fontWeight = FontWeight.SemiBold); Text(u.temp(d.min), color = c.onSurfaceVariant, fontSize = 13.sp); Text(if (d.rain >= .1) u.rain(d.rain) else "–", color = c.primary, fontSize = 11.sp, maxLines = 1) } } } }
                } }
        }
    }
}
