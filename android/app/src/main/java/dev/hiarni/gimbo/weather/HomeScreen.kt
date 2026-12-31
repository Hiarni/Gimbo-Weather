package dev.hiarni.gimbo.weather

import androidx.compose.ui.draw.drawBehind
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.withContext
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale
import kotlin.math.max

/** Uhrzeit in Sekunden, springt jede halbe Minute weiter. */
@Composable
fun clockNow(): Long { var n by remember { mutableLongStateOf(Demo.now()) }
    // Im Tiefschlaf steht die Wartezeit still: beim Zurückkehren sofort nachstellen
    androidx.lifecycle.compose.LifecycleResumeEffect(Unit) { n = Demo.now(); onPauseOrDispose { } }
    LaunchedEffect(Unit) { while (true) { delay(30_000); n = Demo.now() } }; return n }

/** Energiesparmodus an? Beim Zurückkehren neu gefragt. */
@Composable
private fun saving(): Boolean { val p = androidx.compose.ui.platform.LocalContext.current.getSystemService(android.os.PowerManager::class.java); var on by remember { mutableStateOf(p.isPowerSaveMode) }
    androidx.lifecycle.compose.LifecycleResumeEffect(Unit) { on = p.isPowerSaveMode; onPauseOrDispose { } }; return on }

/** Zeichnung aus [Draw] in Compose. */
@Composable
fun Painted(description: String, modifier: Modifier, draw: (android.graphics.Canvas, Float, Float) -> Unit) =
    Canvas(modifier.semantics { contentDescription = description }) { drawIntoCanvas { draw(it.nativeCanvas, size.width, size.height) } }

@Composable
fun look(shadow: Boolean = false, ink: Color = MaterialTheme.colorScheme.onSurface) = Look(ink.toArgb(), units = Units(Store.settings.value), shadow = shadow)

@Composable
fun HomeScreen(bottom: Dp, openPlaces: () -> Unit, openMap: () -> Unit) {
    val s = Store.settings.value; val places = Store.places.value
    if (places.isEmpty()) return
    val pager = rememberPagerState(Store.current.value.coerceIn(places.indices)) { Store.places.value.size }
    // Nur Wischen wählt einen Ort; der erste Stand nicht, sonst ginge die Wahl aus Widget oder Hinweis verloren
    LaunchedEffect(pager) { androidx.compose.runtime.snapshotFlow { pager.settledPage }.drop(1).collect { if (it != Store.current.value) Store.select(it) } }
    LaunchedEffect(Store.current.value, places.size) { if (pager.settledPage != Store.current.value && Store.current.value in places.indices) pager.scrollToPage(Store.current.value) }
    HorizontalPager(pager, Modifier.fillMaxSize(), key = { Store.places.value.getOrNull(it)?.id ?: it }, userScrollEnabled = places.size > 1) { i ->
        val p = Store.places.value.getOrNull(i) ?: return@HorizontalPager
        val r = Store.reports[p.id]
        PullToRefreshBox(Store.loading[p.id] == true && r != null, { Store.refresh(p, true) }, Modifier.fillMaxSize()) {
            if (r == null) Waiting(p, openPlaces)
            else when (s.style) { "cards" -> CardsHome(p, r, bottom, openPlaces); "map" -> MapHome(p, r, bottom, openPlaces, openMap, pager.settledPage == i); else -> SonderHome(p, r, bottom, openPlaces, pager.settledPage == i) }
        }
    }
}

@Composable
private fun Waiting(p: Place, openPlaces: () -> Unit) {
    val dark = Store.settings.value.style != "cards"; val c = MaterialTheme.colorScheme; val ink = if (dark) Color.White else c.onSurface
    Column(Modifier.fillMaxSize().background(if (dark) Color(0xFF06222E) else c.background).windowInsetsPadding(WindowInsets.safeBars).padding(28.dp), Arrangement.Center, Alignment.CenterHorizontally) {
        Text(p.name, color = ink, fontSize = 26.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
        val e = Store.errors[p.id]
        Text(e ?: t("Wetter wird geladen …", "Loading weather …"), color = ink.copy(alpha = .75f), fontSize = 16.sp, textAlign = TextAlign.Center, modifier = Modifier.padding(vertical = 12.dp))
        if (e != null) GimboButton(t("Nochmal versuchen", "Try again")) { Store.refresh(p, true) }
        Spacer(Modifier.height(10.dp)); GimboButton(t("Orte", "Places"), primary = false, onClick = openPlaces)
    }
}

/** Landschaft hinter dem Sonder-Stil, neu gezeichnet bei Größe, Wetter und alle zehn Minuten. */
@Composable
fun Landscape(f: Forecast, time: Long, active: Boolean, modifier: Modifier = Modifier, quick: Boolean = false) {
    val s = Store.settings.value; val d = LocalDensity.current.density
    val (up, down) = f.sun(f.days[f.today(time)]); val n = f.at(time); val kind = Kind.of(n.code); val slot = if (quick) time / 1800 * 3 else time / 600
    BoxWithConstraints(modifier) {
        val w = constraints.maxWidth; val h = constraints.maxHeight
        var image by remember { mutableStateOf<Bitmap?>(null) }
        LaunchedEffect(w, h, slot, kind, s.photo, f, quick) {
            image = withContext(Dispatchers.Default) {
                (if (s.photo) runCatching { BitmapFactory.decodeFile(Store.photoFile.path) }.getOrNull() else null)
                    ?: Sky.bitmap(if (quick) w / 2 else w, if (quick) h / 2 else h, if (quick) d / 2 else d, f.clock(slot * 600), up, down, kind)
            }
        }
        image?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
        if (s.motion && active && !s.photo && Sky.moves(kind) && !saving()) {
            var tick by remember { mutableFloatStateOf(0f) }
            LaunchedEffect(kind) { val start = System.nanoTime(); while (true) { withFrameNanos { tick = (System.nanoTime() - start) / 1e9f }; delay(26) } } // rund 30 Bilder, auch bei 120 Hz dazwischen Ruhe
            Canvas(Modifier.fillMaxSize()) { val now = tick; drawIntoCanvas { c -> c.nativeCanvas.save(); c.nativeCanvas.scale(density, density); Sky.weather(c.nativeCanvas, size.width / density, size.height / density, kind, now + 1); c.nativeCanvas.restore() } }
        }
    }
}

private val Halo = TextStyle(shadow = Shadow(Color(0x99000000), blurRadius = 8f))

@Composable
private fun SonderHome(p: Place, r: Report, bottom: Dp, openPlaces: () -> Unit, active: Boolean) {
    val time = clockNow(); val f = r.forecast; val n = f.at(time); val look = look(true, Color.White); val scroll = rememberScrollState()
    var more by rememberSaveable { mutableStateOf(false) }; var peek by remember(p.id) { mutableStateOf<Long?>(null) }; val shown = peek ?: time; val v = f.at(shown)
    val low = isLow()
    // Nach oben wischen klappt die Einzelheiten auf wie der Knopf
    val pull = remember { object : NestedScrollConnection { override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset { if (available.y < -6 && source == NestedScrollSource.UserInput) more = true; return Offset.Zero } } }
    Box(Modifier.fillMaxSize().background(Color(0xFF06222E))) {
        Landscape(f, shown, active, Modifier.fillMaxSize(), peek != null)
        Box(Modifier.fillMaxSize().drawBehind { drawRect(Color.Black, alpha = ((if (more) .42f else .06f) + scroll.value / 2600f).coerceAtMost(.62f)) })
        BoxWithConstraints(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeBars.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))) {
            val room = maxHeight; val wide = maxWidth >= 720.dp || low
            CompositionLocalProvider(androidx.compose.material3.LocalContentColor provides Color.White) {
                Column(Modifier.fillMaxSize().nestedScroll(pull).verticalScroll(scroll).padding(horizontal = 18.dp).padding(bottom = bottom + 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    val top = @Composable { Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        PlaceTitle(p, f, time, openPlaces, true)
                        DayArc(f, time, peek, look, Modifier.padding(top = 6.dp).widthIn(max = 330.dp).fillMaxWidth(.86f).aspectRatio(200 / 112f)) { peek = it }
                        Text(kindName(v.code, v.day), fontFamily = Jost, fontSize = 23.sp, style = Halo, textAlign = TextAlign.Center)
                        Text(t("Gefühlt ${look.units.temp(v.feels)}, Wind ${look.units.wind(v.wind)}", "Feels like ${look.units.temp(v.feels)}, wind ${look.units.wind(v.wind)}"), fontFamily = Jost, fontSize = 16.sp, style = Halo, textAlign = TextAlign.Center)
                        ArcLine(f, time, peek, look.units, Color.White) { peek = it }; Warned(r, time, true); FlashLine(r, time, true)
                    } }
                    val low5 = @Composable { Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        if (!more) Painted(daysText(f, time, 5, look.units), Modifier.widthIn(max = 460.dp).fillMaxWidth().aspectRatio(320 / 108f)) { c, w, h -> Draw.five(c, w, h, f, time, look) }
                        Text(f.rainText(time), fontFamily = Jost, fontSize = 19.sp, style = Halo, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 12.dp))
                        Text(status(p, r, time), fontSize = 12.sp, style = Halo, textAlign = TextAlign.Center, color = Color.White.copy(alpha = .85f))
                        Row(Modifier.padding(top = 10.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                            Row(Modifier.clip(CircleShape).background(Color.White.copy(alpha = .16f)).clickable { more = !more }.padding(horizontal = 20.dp, vertical = 12.dp)) {
                                Text(if (more) t("Weniger", "Less") else t("Alles anzeigen", "Show everything"), fontSize = 15.sp, fontWeight = FontWeight.Medium) }
                            ShareButton(p, r, time, Color.White) }
                    } }
                    if (wide) Row(Modifier.widthIn(max = 1000.dp).heightIn(min = room - bottom - 20.dp), verticalAlignment = Alignment.CenterVertically) { Box(Modifier.weight(1f), Alignment.Center) { top() }; Box(Modifier.weight(1f), Alignment.Center) { low5() } }
                    // Oben der Bogen, unten die Tage, dazwischen freie Landschaft
                    else Column(Modifier.heightIn(min = if (more) 0.dp else room - bottom - 20.dp), Arrangement.SpaceBetween, Alignment.CenterHorizontally) { top(); Spacer(Modifier.height(26.dp)); low5() }
                    if (more) { Spacer(Modifier.height(18.dp)); Details(p, r, time, glass = true, look = look) }
                }
            }
        }
    }
}

@Composable
private fun CardsHome(p: Place, r: Report, bottom: Dp, openPlaces: () -> Unit) {
    val time = clockNow(); val f = r.forecast; val c = MaterialTheme.colorScheme; val look = look(); var peek by remember(p.id) { mutableStateOf<Long?>(null) }; val shown = peek ?: time; val n = f.at(shown); val d = f.days[f.today(shown)]
    Column(Modifier.fillMaxSize().background(c.background).windowInsetsPadding(WindowInsets.safeBars.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)).verticalScroll(rememberScrollState()).padding(horizontal = 14.dp).padding(bottom = bottom + 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        PlaceTitle(p, f, time, openPlaces, false); Warned(r, time, false); FlashLine(r, time, false)
        Card(Modifier.widthIn(max = 1000.dp).fillMaxWidth().padding(top = 8.dp)) {
            FlowRow(Modifier.fillMaxWidth(), Arrangement.SpaceEvenly, itemVerticalAlignment = Alignment.CenterVertically) {
                DayArc(f, time, peek, look, Modifier.width(200.dp).aspectRatio(200 / 112f)) { peek = it }
                Column(Modifier.widthIn(min = 120.dp).padding(8.dp)) {
                    Text(kindName(n.code, n.day), color = c.onSurface, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                    Text(t("${look.units.temp(d.min)} bis ${look.units.temp(d.max)}", "${look.units.temp(d.min)} to ${look.units.temp(d.max)}"), color = c.onSurface, fontSize = 15.sp)
                    Text(f.rainText(time), color = c.onSurfaceVariant, fontSize = 14.sp)
                }
            }
            Box(Modifier.fillMaxWidth(), Alignment.Center) { ArcLine(f, time, peek, look.units, c.onSurface) { peek = it } }
        }
        Spacer(Modifier.height(10.dp)); Details(p, r, time, false, look)
        Row(Modifier.padding(top = 10.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) { Text(status(p, r, time), color = c.onSurfaceVariant, fontSize = 12.sp, modifier = Modifier.weight(1f, false)); ShareButton(p, r, time, c.onSurface) }
    }
}

@Composable
private fun MapHome(p: Place, r: Report, bottom: Dp, openPlaces: () -> Unit, openMap: () -> Unit, active: Boolean) {
    val time = clockNow(); val f = r.forecast; val c = MaterialTheme.colorScheme; val look = look(); val n = f.at(time)
    val m = remember(p.lat, p.lon) { MapState(p.lat - .6, p.lon, 5.6) } // nicht p.id: „Mein Standort“ behält sie an jedem Ort
    val life = LocalLifecycleOwner.current.lifecycle
    val frames by produceState(emptyList<Frame>()) { life.repeatOnLifecycle(Lifecycle.State.STARTED) { while (true) { withContext(Dispatchers.IO) { runCatching { Radar.recent() }.getOrNull() }?.let { value = it }; delay(300_000) } } }
    var at by remember { mutableIntStateOf(0) }
    LaunchedEffect(frames, active) { if (active && Store.settings.value.motion) while (frames.isNotEmpty()) { life.seen(); ((at + 1) % frames.size).let { k -> m.await(frames[k].source); at = k }; delay(if (at == frames.size - 1) 1600 else 420) } else at = (frames.size - 1).coerceAtLeast(0) }
    Box(Modifier.fillMaxSize().background(c.background)) {
        val head = if (isLow()) 170.dp else 380.dp; val scroll = rememberScrollState(); val edge = with(androidx.compose.ui.platform.LocalDensity.current) { (head - 60.dp).toPx() }; val over by remember(edge) { derivedStateOf { scroll.value > edge } }
        Column(Modifier.fillMaxSize().verticalScroll(scroll).padding(bottom = bottom)) {
            Box(Modifier.fillMaxWidth().height(head)) {
                val sat = remember(Sources.satTime(time)) { Sources.satellite(time) }
                WeatherMap(m, MapLook(listOf(sat), frames.getOrNull(at)?.source, Radar.ahead(frames, at)), Modifier.fillMaxSize(), look.units, still = true, description = t("Radar um ${p.name}, öffnet die Karte", "Radar around ${p.name}, opens the map"), mark = p)
                Box(Modifier.fillMaxSize().clickable(onClickLabel = t("Karte öffnen", "Open map"), onClick = openMap))
                frames.getOrNull(at)?.let { Text("Radar " + f.hm(it.time), color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Medium, modifier = Modifier.align(Alignment.TopEnd).windowInsetsPadding(WindowInsets.safeBars).padding(12.dp).clip(CircleShape).background(Color(0xB3041822)).padding(horizontal = 12.dp, vertical = 6.dp)) }
            }
            Column(Modifier.offset(y = (-26).dp).clip(RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)).background(c.background).fillMaxWidth().padding(14.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Row(Modifier.widthIn(max = 1000.dp).fillMaxWidth().padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f).clip(RoundedCornerShape(14.dp)).clickable(onClick = openPlaces).padding(4.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) { Text(p.name, color = c.onSurface, fontSize = 22.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f, false)); Icon(Icons.Rounded.KeyboardArrowDown, t("Orte", "Places"), tint = c.onSurfaceVariant) }
                        Text(kindName(n.code, n.day) + ", " + f.rainText(time), color = c.onSurfaceVariant, fontSize = 14.sp)
                    }
                    Text(look.units.temp(n.temp), color = c.onSurface, fontFamily = Jost, fontSize = 54.sp)
                }
                Warned(r, time, false); FlashLine(r, time, false); Spacer(Modifier.height(10.dp)); Details(p, r, time, false, look)
                Row(Modifier.padding(top = 10.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) { Text(status(p, r, time), color = c.onSurfaceVariant, fontSize = 12.sp, modifier = Modifier.weight(1f, false)); ShareButton(p, r, time, c.onSurface) }
            }
        }
        // Die hellen Zeichen der Statusleiste brauchen auch über den Karten dunklen Grund
        if (over) Box(Modifier.fillMaxWidth().windowInsetsTopHeight(WindowInsets.statusBars).background(Color(0xE0041822)))
    }
}

private fun status(p: Place, r: Report, time: Long): String {
    val e = Store.errors[p.id]; val at = r.forecast.hm(r.loaded); val old = time - r.loaded > 86400
    val day = if (old) r.forecast.date(r.loaded).format(DateTimeFormatter.ofLocalizedDate(FormatStyle.SHORT)) + " " else ""
    return (if (e != null) "$e. " else "") + t("Open-Meteo, Stand $day$at", "Open-Meteo, as of $day$at")
}
private fun daysText(f: Forecast, time: Long, n: Int, u: Units) = f.days.drop(f.today(time)).take(n).joinToString(". ") { dayName(f.day(it.time), f.date(time), true) + ": " + kindName(it.code) + ", " + u.temp(it.min) + " / " + u.temp(it.max) }

@Composable
private fun PlaceTitle(p: Place, f: Forecast, time: Long, open: () -> Unit, light: Boolean) {
    val c = if (light) Color.White else MaterialTheme.colorScheme.onSurface
    Column(Modifier.padding(top = 6.dp).clip(RoundedCornerShape(16.dp)).clickable(onClickLabel = t("Orte öffnen", "Open places"), onClick = open).padding(horizontal = 16.dp, vertical = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(p.name, color = c, fontSize = if (light) 27.sp else 24.sp, fontFamily = if (light) Jost else null, fontWeight = if (light) FontWeight.Light else FontWeight.SemiBold, style = if (light) Halo else TextStyle(), textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, false))
            Icon(Icons.Rounded.KeyboardArrowDown, null, tint = c.copy(alpha = .8f))
        }
        val date = f.date(time).format(DateTimeFormatter.ofPattern(t("EEEE, d. MMMM", "EEEE, MMMM d"), words()))
        Text(if (kotlin.math.abs(f.off(time) - java.util.TimeZone.getDefault().getOffset(time * 1000) / 1000) >= 900) "$date, ${f.hm(time)}" else date, color = c.copy(alpha = .9f), fontSize = 15.sp, style = if (light) Halo else TextStyle())
        if (Store.places.value.size > 1) Row(Modifier.padding(top = 6.dp), Arrangement.spacedBy(5.dp)) { Store.places.value.forEach { q -> Box(Modifier.size(5.dp).clip(CircleShape).background(c.copy(alpha = if (q.id == p.id) 1f else .35f))) } }
    }
}

/** Amtliche Warnungen, antippbar mit vollem Text. */
@Composable
private fun Warned(r: Report, time: Long, glass: Boolean) {
    val list = r.warnings?.list.orEmpty().filter { it.to > time }.sortedByDescending { it.level }; if (list.isEmpty()) return
    var open by remember { mutableStateOf(false) }; val f = r.forecast; val c = MaterialTheme.colorScheme
    val w = list.first(); val tone = Color(Draw.warnColor(w.level))
    Row(Modifier.padding(top = 10.dp).widthIn(max = 560.dp).clip(RoundedCornerShape(18.dp)).background(if (glass) Color(0xB3061A24) else c.surface).border(1.dp, tone, RoundedCornerShape(18.dp)).clickable { open = true }.padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Painted("", Modifier.size(26.dp)) { k, x, _ -> Draw.triangle(k, 0f, 0f, x, tone.toArgb()) }
        Column(Modifier.padding(start = 12.dp)) {
            Text(w.title + if (list.size > 1) t(" und ${list.size - 1} weitere", " and ${list.size - 1} more") else "", color = if (glass) Color.White else c.onSurface, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            Text(f.span(w, time), color = (if (glass) Color.White else c.onSurface).copy(alpha = .8f), fontSize = 13.sp)
        }
    }
    if (open) GimboDialog({ open = false }, t("Amtliche Warnungen", "Official warnings"), { DialogButton(t("Schließen", "Close")) { open = false } }) {
        for (x in list) Column(Modifier.padding(bottom = 18.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) { Box(Modifier.size(12.dp).clip(CircleShape).background(Color(Draw.warnColor(x.level)))); Text(x.title, Modifier.padding(start = 10.dp), color = c.onSurface, fontSize = 17.sp, fontWeight = FontWeight.SemiBold) }
            Text(f.span(x, time), color = c.onSurfaceVariant, fontSize = 14.sp); Text(x.text, color = c.onSurface, fontSize = 15.sp, lineHeight = 21.sp, modifier = Modifier.padding(vertical = 6.dp)); Text(x.source + r.warnings?.community?.takeIf { it.isNotBlank() }?.let { ", $it" }.orEmpty(), color = c.onSurfaceVariant, fontSize = 12.sp)
        }
    }
}
@Composable
fun Card(modifier: Modifier = Modifier, title: String? = null, glass: Boolean = false, content: @Composable ColumnScope.() -> Unit) {
    val c = MaterialTheme.colorScheme
    Column(modifier.clip(RoundedCornerShape(24.dp)).background(if (glass) Color(0x73061A24) else c.surface).border(1.dp, if (glass) Color(0x1FFFFFFF) else c.outlineVariant, RoundedCornerShape(24.dp)).padding(16.dp)) {
        if (title != null) Text(title, color = if (glass) Color.White.copy(alpha = .82f) else c.onSurfaceVariant, fontSize = 13.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(bottom = 10.dp))
        content()
    }
}

/** Alle weiteren Werte: Verlauf, Tage, Wind, Sonne, Luft, Pollen, Modelle. Schmal eine Spalte, breit zwei. */
@Composable
private fun Details(p: Place, r: Report, time: Long, glass: Boolean, look: Look) {
    val f = r.forecast; val u = look.units; val n = f.at(time); val today = f.today(time); val d = f.days[today]; val ink = Color(look.ink); val dim = ink.copy(alpha = .72f)
    var day by rememberSaveable(p.id) { mutableIntStateOf(-1) }
    // Mit jeder neuen Prognose: hat es beim ersten Mal nicht geklappt, kommt es so nach. Frisches liegt drei Stunden im Zwischenspeicher
    val models = "models" !in Store.settings.value.hide; val wet = "water" !in Store.settings.value.hide
    LaunchedEffect(p.lat, p.lon, r.loaded, models, wet) { withContext(Dispatchers.IO) { runCatching { Extra.load(p, models, wet) } } }
    val sure = if ("models" in Store.settings.value.hide) emptyList() else Extra.sure[Extra.key(p)].orEmpty()
    BoxWithConstraints(Modifier.widthIn(max = 1000.dp).fillMaxWidth()) {
        val two = maxWidth >= 640.dp
        val hide = Store.settings.value.hide; fun show(k: String) = k !in hide
        val left = @Composable {
            if (show("advice")) AdviceCard(f, time, glass, ink)
            Card(Modifier.fillMaxWidth(), t("Nächste 24 Stunden", "Next 24 hours"), glass) { Painted(curveText(f, f.hourAt(time), u), Modifier.fillMaxWidth().aspectRatio(340 / 118f)) { c, w, h -> Draw.curve(c, w, h, f, f.hourAt(time), look) } }
            val ds = f.days.drop(today)
            Card(Modifier.fillMaxWidth(), t("${ds.size} Tage", "${ds.size} days"), glass) {
                val far = ds.map { x -> sure.firstOrNull { f.day(it.time) == f.day(x.time) } }
                val lo = minOf(ds.minOf { it.min }, far.filterNotNull().minOfOrNull { Spread.at(it.min, .1) } ?: 99.0); val hi = maxOf(ds.maxOf { it.max }, far.filterNotNull().maxOfOrNull { Spread.at(it.max, .9) } ?: -99.0); val s = max(1.0, hi - lo)
                ds.forEachIndexed { i, x ->
                    val date = f.day(x.time)
                    Column(Modifier.animateContentSize()) {
                        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable(onClickLabel = t("Tagesverlauf", "Hourly")) { day = if (day == i) -1 else i }.heightIn(min = 44.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(dayName(date, f.date(time)) + if (i > 0) " ${dayNumber(date)}" else "", color = ink, fontSize = 15.sp, maxLines = 1, modifier = Modifier.weight(1f))
                            Painted(kindName(x.code), Modifier.size(28.dp)) { c, w, _ -> Draw.icon(c, Kind.of(x.code), true, 0f, 0f, w, look) }
                            Text(if (x.chance >= 20) u.percent(x.chance) else "", color = if (glass) Color(0xFF9ADBFA) else MaterialTheme.colorScheme.primary, fontSize = 12.sp, maxLines = 1, textAlign = TextAlign.End, modifier = Modifier.widthIn(min = 42.dp).padding(end = 6.dp))
                            Text(u.temp(x.min), color = dim, fontSize = 15.sp, maxLines = 1, textAlign = TextAlign.End, modifier = Modifier.widthIn(min = 36.dp))
                            Painted("", Modifier.padding(horizontal = 10.dp).weight(1.3f).height(6.dp)) { c, w, h -> Draw.range(c, 0f, 0f, w, h, ((x.min - lo) / s).toFloat(), ((x.max - lo) / s).toFloat(), look, far[i]?.let { ((minOf(x.min, Spread.at(it.min, .1)) - lo) / s).toFloat() to ((maxOf(x.max, Spread.at(it.max, .9)) - lo) / s).toFloat() }) }
                            Text(u.temp(x.max), color = ink, fontSize = 15.sp, maxLines = 1, modifier = Modifier.widthIn(min = 34.dp))
                        }
                        if (day == i) Column(Modifier.padding(horizontal = 4.dp, vertical = 8.dp)) {
                            val from = if (i == 0) f.hourAt(time) else f.hours.indexOfFirst { f.date(it.time) == date }
                            val left24 = if (from < 0) 0 else f.hours.drop(from).takeWhile { f.date(it.time) == date }.size
                            if (left24 >= 6) Painted(curveText(f, from, u), Modifier.fillMaxWidth().aspectRatio(340 / 118f)) { c, w, h -> Draw.curve(c, w, h, f, from, look, left24) }
                            Text(listOf(kindName(x.code), t("Niederschlag ${u.rain(x.rain)}", "Precipitation ${u.rain(x.rain)}"), t("Böen ${u.wind(x.gust)}", "Gusts ${u.wind(x.gust)}"), t("Sonne ${u.hours(x.sun)}", "Sunshine ${u.hours(x.sun)}"), "UV ${u.plain(x.uv)}", f.sunText(x).joinToString(" – ")).joinToString(" · "), color = dim, fontSize = 13.sp, lineHeight = 19.sp)
                            far[i]?.let { Text(spreadText(it, u), color = dim, fontSize = 13.sp, lineHeight = 19.sp) }
                        }
                    }
                }
            }
            if (show("models")) Models(p, f, time, sure, glass, look)
        }
        val right = @Composable {
            if (show("slots")) SlotsCard(f, time, glass, ink); if (show("compare")) CompareCard(r, time, glass, ink, u)
            Row(Modifier.height(IntrinsicSize.Min), Arrangement.spacedBy(10.dp)) {
                Card(Modifier.weight(1f).fillMaxHeight(), "Wind", glass) {
                    Painted(t("Wind ${u.wind(n.wind)} aus ${compass(n.dir)}", "Wind ${u.wind(n.wind)} from ${compass(n.dir)}"), Modifier.fillMaxWidth().height(140.dp)) { c, w, h -> Draw.wind(c, w, h, n.dir, n.wind, look) }
                    Text(t("Böen heute bis ${u.wind(d.gust)}", "Gusts today up to ${u.wind(d.gust)}"), color = dim, fontSize = 13.sp, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
                }
                Card(Modifier.weight(1f).fillMaxHeight(), t("Luft", "Air"), glass) {
                    Value(t("Luftdruck", "Pressure"), u.pressure(n.pressure), ink, dim); Value(t("Feuchte", "Humidity"), u.percent(n.humidity), ink, dim); Value(t("Taupunkt", "Dew point"), u.temp(n.dew), ink, dim); Value(t("Sicht", "Visibility"), u.distance(n.visibility), ink, dim)
                }
            }
            Card(Modifier.fillMaxWidth(), t("Sonne und Mond", "Sun and moon"), glass) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) { val s = f.sunText(d); if (s.size == 2) { Value(t("Aufgang", "Sunrise"), s[0], ink, dim); Value(t("Untergang", "Sunset"), s[1], ink, dim) } else Value(t("Sonne", "Sun"), s[0], ink, dim); Value(t("Sonnenschein", "Sunshine"), u.hours(d.sun), ink, dim); Value(t("UV heute", "UV today"), "${u.plain(d.uv)}, ${uvName(d.uv)}", ink, dim) }
                    val m = moonPhase(time)
                    Column(Modifier.padding(start = 16.dp).widthIn(max = 110.dp), horizontalAlignment = Alignment.CenterHorizontally) { Painted("", Modifier.size(64.dp)) { c, w, h -> Draw.moon(c, w, h, m, look, p.lat < 0) }; Text(moonName(m), color = dim, fontSize = 13.sp, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 6.dp)) }
                }
                GoldenLines(p, f, time, ink)
            }
            if (show("mountain")) MountainCard(f, time, glass, ink, u); if (show("water")) WaterCards(p, f, time, glass, look); if (show("aurora")) AuroraCard(p, f, time, glass, ink)
            r.air?.takeIf { show("air") && !it.aqi.isNaN() }?.let { a ->
                Card(Modifier.fillMaxWidth(), t("Luftqualität und Pollen", "Air quality and pollen"), glass) {
                    Value(t("Europäischer Index", "European index"), "${u.plain(a.aqi)}, ${aqiName(a.aqi)}", ink, dim)
                    Value(t("Feinstaub PM2,5", "Fine dust PM2.5"), u.plain(a.pm25) + " µg/m³", ink, dim); Value(t("Ozon", "Ozone"), u.plain(a.ozone) + " µg/m³", ink, dim)
                    val fly = a.pollen.filter { it.second >= 1 }
                    if (a.pollen.isNotEmpty()) Value(t("Pollen", "Pollen"), if (fly.isEmpty()) t("keine", "none") else fly.sortedByDescending { it.second }.take(3).joinToString { "${it.first} ${u.plain(it.second)}" }, ink, dim)
                }
            }
            Rain(f, time, glass, look)
            if (r.warnings?.covered == false) Text(t("Für diesen Ort kann die App amtliche Warnungen nicht genau zuordnen. Bitte beim nationalen Wetterdienst nachsehen.", "The app can't match official warnings to this place. Please check your national weather service."), color = dim, fontSize = 13.sp, modifier = Modifier.padding(horizontal = 8.dp))
            else if (r.warnings == null) Text(t("Amtliche Warnungen sind gerade nicht abrufbar.", "Official warnings are currently unavailable."), color = dim, fontSize = 13.sp, modifier = Modifier.padding(horizontal = 8.dp))
        }
        if (two) Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { Column(Modifier.weight(1.15f), Arrangement.spacedBy(10.dp)) { left() }; Column(Modifier.weight(1f), Arrangement.spacedBy(10.dp)) { right() } }
        else Column(verticalArrangement = Arrangement.spacedBy(10.dp)) { left(); right() }
    }
}

private fun curveText(f: Forecast, from: Int, u: Units) = t("Verlauf: ", "Course: ") + f.hours.drop(from).take(24).filterIndexed { i, _ -> i % 4 == 0 }.joinToString { "${f.hm(it.time)} ${u.temp(it.temp)}" }

@Composable
fun Value(name: String, value: String, ink: Color, dim: Color) = TitleValue(Modifier.fillMaxWidth().padding(vertical = 4.dp), { Text(name, color = dim, fontSize = 14.sp) }) { Text(value, color = ink, fontSize = 15.sp, fontWeight = FontWeight.Medium) }

/** Niederschlag der nächsten sechs Stunden in Viertelstunden; nur wenn etwas kommt. */
@Composable
private fun Rain(f: Forecast, time: Long, glass: Boolean, look: Look) {
    val q = f.quarters.filter { it.first + 900 > time }.take(24); if (q.none { it.second >= .1 }) return
    Card(Modifier.fillMaxWidth(), t("Niederschlag in Viertelstunden", "Precipitation by quarter hour"), glass) {
        Painted(f.rainText(time), Modifier.fillMaxWidth().height(86.dp)) { c, w, h ->
            val d = h / 86; val m = max(.6, q.maxOf { it.second }); val step = w / q.size; val p = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color = Draw.BLUE }; val k = Draw.ink(look, 12f * d, look.dim(.85f))
            q.forEachIndexed { i, v -> val b = (v.second / m * 58 * d).toFloat(); c.drawRoundRect(i * step + step * .15f, 62 * d - b, (i + 1) * step - step * .15f, 62 * d, 3 * d, 3 * d, p); if (i % 6 == 0) c.drawText(f.hm(v.first), i * step, 80 * d, k) }
        }
    }
}

/** „Höchstwert 3° bis 9°, Regen in 34 von 51 Läufen“. */
private fun spreadText(s: Spread, u: Units): String { val a = u.temp(Spread.at(s.max, .1)); val b = u.temp(Spread.at(s.max, .9))
    return (if (a == b) t("Höchstwert $a", "High $a") else t("Höchstwert $a bis $b", "High $a to $b")) + t(", Niederschlag in ${s.wet} von ${s.runs} Läufen", ", precipitation in ${s.wet} of ${s.runs} runs") }

/** Spanne der Ensemble-Läufe, darunter auf Wunsch mehrere Wettermodelle nebeneinander: je weiter die Punkte auseinander liegen, desto unsicherer der Tag. Lädt erst beim Öffnen. */
@Composable
private fun Models(p: Place, f: Forecast, time: Long, all: List<Spread>, glass: Boolean, look: Look) {
    var on by rememberSaveable(p.id) { mutableStateOf(false) }; val ink = Color(look.ink); val dim = ink.copy(alpha = .72f)
    var data by remember(p.lat, p.lon) { mutableStateOf<Map<String, List<Triple<Long, Double, Double>>>?>(null) }; var bad by remember(p.lat, p.lon) { mutableStateOf(false) }
    if (on && data == null && !bad) LaunchedEffect(p.lat, p.lon) { val x = withContext(Dispatchers.IO) { runCatching { Net.compare(p) }.getOrNull() }; if (x.isNullOrEmpty()) bad = true else data = x }
    Card(Modifier.fillMaxWidth(), t("Wie sicher ist das?", "How certain is this?"), glass) {
        val l = all.filter { f.day(it.time) >= f.date(time) }
        if (l.size >= 2) { val i = Spread.sureUntil(l); val today = f.date(time)
            Text(when (i) { -1 -> t("Schon heute gehen die Rechnungen auseinander", "The runs already disagree today"); 0 -> t("Heute recht sicher, danach offener", "Fairly certain today, less so after"); l.size - 1 -> t("Alle ${l.size} Tage recht sicher", "Fairly certain for all ${l.size} days"); else -> f.day(l[i].time).let { x -> if (i < 7) dayName(x, today, true).let { n -> t("Bis $n recht sicher, danach offener", "Fairly certain until $n, less so after") } else x.format(DateTimeFormatter.ofPattern(t("d. MMMM", "MMMM d"), words())).let { n -> t("Bis $n recht sicher, danach offener", "Fairly certain until $n, less so after") } } }, color = ink, fontSize = 15.sp, fontWeight = FontWeight.Medium)
            Painted(t("Höchstwerte je Tag. ", "Highs per day. ") + l.joinToString(". ") { dayName(f.day(it.time), today, true) + ": " + look.units.temp(Spread.at(it.max, .1)) + " – " + look.units.temp(Spread.at(it.max, .9)) }, Modifier.padding(top = 10.dp).fillMaxWidth().height(150.dp)) { c, w, h -> Draw.fan(c, w, h, l, l.map { x -> val q = f.day(x.time); if (q == today) t("Heute", "Today") else dayName(q, today).take(2) + " " + dayNumber(q) }, look, h / 150) }
            Text(t("Höchstwerte aus ${l[0].runs} Rechnungen mit leicht veränderten Startwerten (ECMWF): je schmaler, desto sicherer.", "Highs from ${l[0].runs} runs with slightly changed starting values (ECMWF): the narrower, the more certain."), color = dim, fontSize = 12.sp, lineHeight = 17.sp, modifier = Modifier.padding(top = 4.dp, bottom = 12.dp)) }
        if (!on) GimboPill(t("Modelle vergleichen", "Compare models"), ink) { bad = false; on = true }
        else if (bad) { Text(t("Der Vergleich ließ sich nicht laden.", "Couldn't load the comparison."), color = dim, fontSize = 14.sp); Spacer(Modifier.height(8.dp)); GimboPill(t("Nochmal versuchen", "Try again"), ink) { bad = false } }
        else data?.let { m ->
            val colors = listOf(0xFFFFC21A, 0xFF6CC3EF, 0xFFFF8A65, 0xFFA5C687, 0xFFC7A6FF).map { it.toInt() }; val all = m.values.flatten(); val lo = all.minOf { it.third }; val hi = all.maxOf { it.second }; val times = all.map { it.first }.distinct().sorted()
            val text = times.joinToString(". ") { x -> val v = all.filter { it.first == x }.map { it.second }; dayName(f.day(x), f.date(nowSec())) + " " + look.units.temp(v.min()) + " / " + look.units.temp(v.max()) }
            Painted(t("Höchstwerte der Modelle, von bis. ", "Range of model highs. ") + text, Modifier.fillMaxWidth().height(150.dp)) { c, w, h ->
                val d = h / 150; fun y(v: Double) = (12 * d + (hi - v) / max(1.0, hi - lo) * 100 * d).toFloat()
                val step = w / times.size; val k = Draw.ink(look, 12f * d, look.dim(.85f), align = android.graphics.Paint.Align.CENTER)
                times.forEachIndexed { i, x -> val cx = step * (i + .5f); c.drawText(dayName(f.day(x), f.date(Demo.now())).take(if (step < 44 * d) 2 else 9), cx, 143 * d, k)
                    m.values.forEachIndexed { j, l -> l.firstOrNull { it.first == x }?.let { v -> val px = cx + (j - (m.size - 1) / 2f) * 5.5f * d; c.drawLine(px, y(v.second), px, y(v.third), Draw.pen(look, colors[j % 5], 3.6f * d)) } } }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(14.dp)) { m.keys.forEachIndexed { j, k -> Row(verticalAlignment = Alignment.CenterVertically) { Box(Modifier.size(9.dp).clip(CircleShape).background(Color(colors[j % 5]))); Text(modelName(k), color = dim, fontSize = 13.sp, modifier = Modifier.padding(start = 6.dp)) } } }
            Text(t("Je Tag ein Strich je Modell, vom Tiefst- zum Höchstwert.", "One line per model and day, from low to high."), color = dim, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp))
        } ?: Text(t("Wird geladen …", "Loading …"), color = dim, fontSize = 14.sp)
    }
}

fun modelName(k: String) = when (k) { "geosphere_seamless" -> "GeoSphere"; "icon_seamless" -> "ICON (DWD)"; "ecmwf_ifs025" -> "ECMWF"; "metno_seamless" -> "MET Norway"; "gfs_seamless" -> "GFS (NOAA)"; else -> t("Automatisch", "Automatic") }

@Composable
fun GimboPill(text: String, ink: Color, onClick: () -> Unit) = Box(Modifier.clip(CircleShape).background(ink.copy(alpha = .12f)).clickable(onClick = onClick).padding(horizontal = 18.dp, vertical = 12.dp)) { Text(text, color = ink, fontSize = 14.sp, fontWeight = FontWeight.Medium) }
