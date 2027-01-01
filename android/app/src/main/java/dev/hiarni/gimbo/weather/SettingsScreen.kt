package dev.hiarni.gimbo.weather

import android.Manifest
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings as System
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Date
import kotlin.concurrent.thread
import kotlin.math.roundToInt

private fun set(f: (Settings) -> Settings) = Store.update(f)

private class Block(val id: String, val icon: ImageVector, val title: String, val sub: String, val warn: Boolean = false, val content: @Composable () -> Unit)

@Composable
fun SettingsScreen(bottom: Dp) {
    val s = Store.settings.value; val c = MaterialTheme.colorScheme; var open by rememberSaveable { mutableStateOf("") }; var page by rememberSaveable { mutableStateOf("") }
    BackHandler(page.isNotEmpty()) { page = "" }
    val u = Units(s); val placed = Widgets.placed(LocalContext.current).size
    val ctx = LocalContext.current; var tick by remember { mutableIntStateOf(0) }; androidx.lifecycle.compose.LifecycleResumeEffect(Unit) { tick++; onPauseOrDispose { } }
    val runs = remember(tick, s, open) { Runs.state(ctx) }
    val groups = listOf(
        t("Aussehen", "Appearance") to listOf(
            Block("look", Ic.Palette, t("Darstellung", "Display"), styleName(s.style)) { LookBlock(s) },
            Block("widgets", Ic.Widgets, "Widgets", if (placed == 0) t("Neun Widgets zum Ablegen", "Nine widgets to place") else t("$placed auf dem Startbildschirm", "$placed on the home screen")) { WidgetBlock(s) },
            Block("units", Icons.Rounded.Thermostat, t("Einheiten", "Units"), listOf(if (s.temp == "f") "°F" else "°C", u.windUnit, if (s.rain == "in") "in" else "mm", when (s.pressure) { "inhg" -> "inHg"; "mmhg" -> "mmHg"; else -> "hPa" }).joinToString(", ")) { UnitBlock(s) }),
        t("Wetter", "Weather") to listOf(
            Block("source", Icons.Rounded.CloudQueue, t("Wettermodell", "Weather model"), modelName(s.model)) { ModelBlock(s) },
            Block("map", Icons.Rounded.Map, t("Karte", "Map"), t("Bildqualität, unterwegs, Tempo", "Image quality, on the go, speed")) { MapBlock(s) },
            Block("notes", Ic.Bell, t("Warnungen und Hinweise", "Warnings and notices"), notesText(s)) { NotesBlock(s) },
            Block("runs", Icons.Rounded.MonitorHeart, t("Zuverlässigkeit", "Reliability"), runs.title, runs.bad) { RunsBlock(runs) }),
        "App" to listOf(
            Block("backup", Ic.Folder, t("Sicherung", "Backup"), t("Orte und Einstellungen", "Places and settings")) { BackupBlock(s) },
            Block("privacy", Ic.Shield, t("Datenschutz", "Privacy"), t("Alle Verbindungen, Standort", "All connections, location")) { PrivacyBlock() },
            Block("about", Ic.Info, t("Updates und Info", "Updates and info"), "Version ${BuildConfig.VERSION_NAME}") { AboutBlock(s) { page = "licenses" } }),
    )
    Column(Modifier.fillMaxSize().background(c.background).windowInsetsPadding(WindowInsets.safeBars.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)).verticalScroll(key(page) { rememberScrollState() }).padding(horizontal = 14.dp).padding(bottom = bottom + 20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Column(Modifier.widthIn(max = 720.dp)) {
            if (page == "licenses") { Row(verticalAlignment = Alignment.CenterVertically) { Box(Modifier.size(48.dp).clip(CircleShape).clickable { page = "" }, Alignment.Center) { Icon(Ic.Back, t("Zurück", "Back"), tint = c.onSurface) }; Text(t("Lizenzen", "Licenses"), color = c.onSurface, fontSize = 24.sp, fontWeight = FontWeight.SemiBold) }; Licenses(); return@Column }
            Text(t("Einstellungen", "Settings"), color = c.onSurface, fontSize = 28.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 6.dp, top = 12.dp))
            for ((name, blocks) in groups) {
                Text(name, color = c.primary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 6.dp, top = 20.dp, bottom = 8.dp))
                Column(Modifier.clip(RoundedCornerShape(22.dp)).background(c.surface)) { blocks.forEachIndexed { i, b ->
                    if (i > 0) HorizontalDivider(Modifier.padding(start = 70.dp), .7.dp, c.outlineVariant)
                    val on = open == b.id
                    Row(Modifier.fillMaxWidth().clickable(onClickLabel = if (on) t("Zuklappen", "Collapse") else t("Aufklappen", "Expand")) { open = if (on) "" else b.id }.padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(40.dp).clip(RoundedCornerShape(13.dp)).background(if (b.warn) WarnBack else c.primaryContainer), Alignment.Center) { Icon(b.icon, null, tint = if (b.warn) Warn else c.primary, modifier = Modifier.size(22.dp)) }
                        Column(Modifier.weight(1f).padding(horizontal = 14.dp)) { Text(b.title, color = c.onSurface, fontSize = 16.sp, fontWeight = FontWeight.Medium); Text(b.sub, color = c.onSurfaceVariant, fontSize = 13.sp) }
                        Icon(Ic.Chevron, null, tint = c.onSurfaceVariant, modifier = Modifier.rotate(if (on) 90f else 0f))
                    }
                    AnimatedVisibility(on) { Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 16.dp), Arrangement.spacedBy(12.dp)) { b.content() } }
                } }
            }
        }
    }
}

fun cardName(k: String) = when (k) { "advice" -> t("Kleidung und Fenster", "Clothing and windows"); "slots" -> t("Bestes Zeitfenster", "Best time"); "compare" -> t("Vergleich", "Comparison"); "mountain" -> t("Berg und Schnee", "Mountains and snow"); "aurora" -> t("Polarlicht", "Aurora"); "models" -> t("Wie sicher ist das?", "How certain is this?"); "water" -> t("Meer und Seen", "Sea and lakes"); else -> t("Luft und Pollen", "Air and pollen") }
fun styleName(k: String) = when (k) { "cards" -> t("Ruhige Karten", "Calm cards"); "map" -> t("Live-Karte", "Live map"); else -> "Sonder" }

@Composable
fun Pick(title: String?, options: List<Pair<String, String>>, value: String, onPick: (String) -> Unit) = Column {
    val c = MaterialTheme.colorScheme
    if (title != null) Text(title, color = c.onSurfaceVariant, fontSize = 13.sp, modifier = Modifier.padding(bottom = 6.dp))
    FlowRow(horizontalArrangement = Arrangement.spacedBy(7.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) { for ((k, name) in options) { val on = k == value
        Box(Modifier.heightIn(min = 44.dp).clip(RoundedCornerShape(14.dp)).background(if (on) c.primary else c.surfaceVariant).selectable(on, role = Role.RadioButton) { onPick(k) }.padding(horizontal = 15.dp, vertical = 11.dp), Alignment.Center) { Text(name, color = if (on) c.onPrimary else c.onSurface, fontSize = 14.sp, fontWeight = FontWeight.Medium) } } }
}
@Composable
fun Switch(title: String, sub: String? = null, value: Boolean, onChange: (Boolean) -> Unit) { val c = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).toggleable(value, role = Role.Switch, onValueChange = onChange).heightIn(min = 48.dp).padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) { Column(Modifier.weight(1f).padding(end = 12.dp)) { Text(title, color = c.onSurface, fontSize = 15.sp); if (sub != null) Text(sub, color = c.onSurfaceVariant, fontSize = 13.sp, lineHeight = 18.sp) }; GimboSwitch(value) } }
/** Mehrere Schalter als Knöpfe. */
@Composable
private fun Checks(title: String, options: List<Pair<String, String>>, on: (String) -> Boolean, change: (String, Boolean) -> Unit) = Column { val c = MaterialTheme.colorScheme
    Text(title, color = c.onSurfaceVariant, fontSize = 13.sp, modifier = Modifier.padding(bottom = 6.dp))
    FlowRow(horizontalArrangement = Arrangement.spacedBy(7.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) { for ((k, name) in options) { val yes = on(k)
        Box(Modifier.heightIn(min = 44.dp).clip(RoundedCornerShape(14.dp)).background(if (yes) c.primary else c.surfaceVariant).toggleable(yes, role = Role.Checkbox) { change(k, it) }.padding(horizontal = 15.dp, vertical = 11.dp), Alignment.Center) { Text(name, color = if (yes) c.onPrimary else c.onSurface, fontSize = 14.sp, fontWeight = FontWeight.Medium) } } }
}
@Composable
fun Hint(text: String) = Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp, lineHeight = 19.sp)
@Composable
private fun Link(text: String, icon: ImageVector? = null, onClick: () -> Unit) = Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable(onClick = onClick).heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) { if (icon != null) Icon(icon, null, tint = Accent, modifier = Modifier.padding(end = 12.dp).size(20.dp)); Text(text, color = MaterialTheme.colorScheme.onSurface, fontSize = 15.sp, modifier = Modifier.weight(1f)); Icon(Ic.Chevron, null, tint = MaterialTheme.colorScheme.onSurfaceVariant) }

@Composable
private fun LookBlock(s: Settings) {
    val ctx = LocalContext.current; var bad by remember { mutableStateOf(false) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) thread { bad = !savePhoto(ctx, uri); if (!bad) { set { it.copy(photo = false) }; set { it.copy(photo = true) } } } }
    Pick(t("Startseite", "Home page"), Settings.STYLES.map { it to styleName(it) }, s.style) { v -> set { it.copy(style = v) } }
    Hint(when (s.style) { "cards" -> t("Alle Werte in ruhigen Karten, am meisten auf einen Blick.", "All values in calm cards, the most at a glance."); "map" -> t("Oben läuft das Radar, darunter das Wetter.", "Radar on top, the weather below."); else -> t("Tagesbogen und dünne Schrift über einer Landschaft, die Uhrzeit und Wetter folgt.", "Day arc and thin type over a landscape that follows time and weather.") })
    Pick(t("Design", "Theme"), listOf("system" to t("Wie das System", "System"), "light" to t("Hell", "Light"), "dark" to t("Dunkel", "Dark")), s.theme) { v -> set { it.copy(theme = v) } }
    Switch(t("Bewegte Bilder", "Moving pictures"), t("Regen, Schnee, Blitz, Windstriche und Radar in der Live-Karte", "Rain, snow, lightning, wind streaks and radar in the live map"), s.motion) { v -> set { it.copy(motion = v) } }
    Checks(t("Karten auf der Startseite", "Cards on the home page"), Settings.CARDS.map { it to cardName(it) }, { it !in s.hide }) { k, v -> set { it.copy(hide = if (v) it.hide - k else it.hide + k) } }
    if (s.style == "sonder") {
        Switch(t("Eigenes Foto als Hintergrund", "Own photo as background"), if (bad) t("Das Bild ließ sich nicht lesen", "Couldn't read the picture") else t("Bleibt auf dem Gerät", "Stays on the device"), s.photo) { v -> if (v && !Store.photoFile.exists()) pick.launch(arrayOf("image/*")) else set { it.copy(photo = v) } }
        if (s.photo) Link(t("Anderes Foto wählen", "Choose another photo"), Ic.Image) { pick.launch(arrayOf("image/*")) }
    }
    Link(t("Als lebendigen Hintergrund verwenden", "Use as live wallpaper"), Icons.Rounded.Wallpaper) { Paper.choose(ctx) }
    Hint(t("Die Landschaft auf dem Startbildschirm, passend zu Uhrzeit und Wetter.", "The landscape on your home screen, following time and weather."))
    Switch(t("Tagesbogen im Hintergrundbild", "Day arc in the wallpaper"), null, s.paperArc) { v -> set { it.copy(paperArc = v) } }
}
private fun savePhoto(c: Context, uri: Uri): Boolean = runCatching {
    val b = if (Build.VERSION.SDK_INT >= 28) android.graphics.ImageDecoder.decodeBitmap(android.graphics.ImageDecoder.createSource(c.contentResolver, uri)) { d, i, _ -> val k = 2200f / maxOf(i.size.width, i.size.height); if (k < 1) d.setTargetSize((i.size.width * k).roundToInt().coerceAtLeast(1), (i.size.height * k).roundToInt().coerceAtLeast(1)); d.allocator = android.graphics.ImageDecoder.ALLOCATOR_SOFTWARE }
        else { val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }; c.contentResolver.openInputStream(uri)!!.use { BitmapFactory.decodeStream(it, null, o) }; o.inJustDecodeBounds = false; o.inSampleSize = maxOf(1, maxOf(o.outWidth, o.outHeight) / 2200); c.contentResolver.openInputStream(uri)!!.use { BitmapFactory.decodeStream(it, null, o) }!! }
    val tmp = java.io.File(c.filesDir, "photo.tmp"); tmp.outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 90, it) }; tmp.renameTo(Store.photoFile)
}.getOrDefault(false)

@Composable
private fun UnitBlock(s: Settings) {
    Pick(t("Temperatur", "Temperature"), listOf("c" to "°C", "f" to "°F"), s.temp) { v -> set { it.copy(temp = v) } }
    Pick("Wind", listOf("kmh" to "km/h", "ms" to "m/s", "kn" to t("Knoten", "Knots"), "mph" to "mph", "bft" to "Beaufort"), s.wind) { v -> set { it.copy(wind = v) } }
    Pick(t("Niederschlag", "Precipitation"), listOf("mm" to "mm", "in" to t("Zoll", "Inch")), s.rain) { v -> set { it.copy(rain = v) } }
    Pick(t("Luftdruck", "Pressure"), listOf("hpa" to "hPa", "inhg" to "inHg", "mmhg" to "mmHg"), s.pressure) { v -> set { it.copy(pressure = v) } }
}
@Composable
private fun ModelBlock(s: Settings) {
    Pick(null, Settings.MODELS.map { it to modelName(it) }, s.model) { v -> set { it.copy(model = v) } }
    Hint(t("Automatisch nimmt für jeden Ort das passende Modell. GeoSphere deckt nur den Alpenraum fein ab. Einzelne Modelle liefern manchmal weniger Tage. Auf der Startseite zeigt „Modelle vergleichen“ alle nebeneinander.", "Automatic picks the best model for each place. GeoSphere only covers the Alps in detail. Single models sometimes provide fewer days. “Compare models” on the home page shows them side by side."))
}
@Composable
private fun MapBlock(s: Settings) {
    val ctx = LocalContext.current; var size by remember { mutableStateOf(-1L) }; LaunchedEffect(Tiles.version / 20) { size = withContext(Dispatchers.IO) { runCatching { Tiles.size() }.getOrDefault(0) } }
    Pick(t("Bildqualität", "Image quality"), listOf("low" to t("Sparsam", "Low"), "high" to t("Hoch", "High"), "max" to t("Höchste", "Highest")), s.quality) { v -> set { it.copy(quality = v) } }
    Switch(t("Mobil sparsamer laden", "Save mobile data"), t("Volle Schärfe nur im WLAN", "Full sharpness on Wi-Fi only"), s.hdWifi) { v -> set { it.copy(hdWifi = v) } }
    Pick(t("Tempo beim Abspielen", "Playback speed"), listOf("slow" to t("Langsam", "Slow"), "normal" to "Normal", "fast" to t("Schnell", "Fast")), s.mapSpeed) { v -> set { it.copy(mapSpeed = v) } }
    if (size > 0) Link(t("Kartenspeicher leeren (${size / 1048576} MB)", "Clear map cache (${size / 1048576} MB)"), Ic.Trash) { thread { Tiles.clear(); Pocket.dropRadar(ctx); size = 0 } }
    TripPart(s)
}
private fun notesText(s: Settings) = listOfNotNull(if (s.notifyWarn) t("Unwetter", "Severe weather") else null, if (s.notifyRain || s.notifyShower) t("Regen", "Rain") else null, if (s.notifyMorning) t("Morgens", "Morning") else null, if (s.notifyStorm) t("Stürme", "Storms") else null, if (s.notifyFlash) t("Blitze", "Lightning") else null, if (s.notifyAurora) t("Polarlicht", "Aurora") else null, if (s.night) t("Nachtruhe", "Quiet hours") else null, if (s.notifyGolden) t("Goldene Stunde", "Golden hour") else null, if (s.notifyFrost) t("Frost", "Frost") else null, if (s.notifyHeat) t("Hitze", "Heat") else null, if (s.notifyPollen) t("Pollen", "Pollen") else null).joinToString(", ").ifEmpty { t("Alles aus", "All off") }
@Composable
private fun NotesBlock(s: Settings) {
    val ctx = LocalContext.current; var tick by remember { mutableIntStateOf(0) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { tick++; if (!it) ctx.startActivity(Intent(System.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(System.EXTRA_APP_PACKAGE, ctx.packageName)) }
    fun save(f: (Settings) -> Settings) { set(f); Jobs.schedule(ctx) }
    androidx.lifecycle.compose.LifecycleResumeEffect(Unit) { tick++; onPauseOrDispose { } }
    val ok = remember(tick) { Notes.allowed(ctx) }
    if (!ok) { Hint(t("Android lässt Benachrichtigungen dieser App noch nicht zu.", "Android doesn't allow notifications from this app yet.")); GimboButton(t("Benachrichtigungen erlauben", "Allow notifications"), Modifier.fillMaxWidth()) { if (Build.VERSION.SDK_INT >= 33) ask.launch(Manifest.permission.POST_NOTIFICATIONS) else ctx.startActivity(Intent(System.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(System.EXTRA_APP_PACKAGE, ctx.packageName)) } }
    Switch(t("Amtliche Unwetterwarnungen", "Official severe weather warnings"), t("Für alle Orte in Österreich, Deutschland, der Schweiz und den USA", "For all places in Austria, Germany, Switzerland and the USA"), s.notifyWarn) { v -> save { it.copy(notifyWarn = v) } }
    if (s.notifyWarn) Pick(t("Ab Stufe", "From level"), listOf("1" to t("Gelb", "Yellow"), "2" to t("Orange", "Orange"), "3" to t("Rot", "Red")), "${s.warnLevel}") { v -> save { it.copy(warnLevel = v.toInt()) } }
    Switch(t("Regen in der nächsten Stunde", "Rain within the hour"), t("Für den gewählten Ort, prüft alle 15 Minuten, bei sicher trockenem Wetter seltener", "For the selected place, checks every 15 minutes, less often when it's sure to stay dry"), s.notifyRain) { v -> save { it.copy(notifyRain = v) } }
    Switch(t("Regen-Countdown", "Rain countdown"), t("Zählt auf dem Sperrbildschirm, bis der Regen kommt oder aufhört. Ersetzt den einfachen Regenhinweis.", "Counts down on the lock screen until rain starts or stops. Replaces the simple rain notice."), s.notifyShower) { v -> save { it.copy(notifyShower = v) }; if (v) { Shower.wake(); Shower.follow(ctx) } }
    Switch(t("Wetter am Morgen", "Morning weather"), null, s.notifyMorning) { v -> save { it.copy(notifyMorning = v) } }
    if (s.notifyMorning) Pick(t("Ab", "From"), (5..10).map { "$it" to (if (Hours.full) t("$it Uhr", "$it:00") else Hours.short(it)) }, "${s.morningHour}") { v -> save { it.copy(morningHour = v.toInt()) } }
    Switch(t("Frost", "Frost"), t("Am Nachmittag vor der ersten Frostnacht", "In the afternoon before the first frosty night"), s.notifyFrost) { v -> save { it.copy(notifyFrost = v) } }
    Switch(t("Hitze", "Heat"), t("Ab ${Units(s).temp(32.0)} oder gefühlten ${Units(s).temp(35.0)}, schon am Vortag", "From ${Units(s).temp(32.0)} or feels like ${Units(s).temp(35.0)}, the day before"), s.notifyHeat) { v -> save { it.copy(notifyHeat = v) } }
    Switch(t("Starker Pollenflug", "High pollen"), t("Am Morgen, nur in Europa", "In the morning, Europe only"), s.notifyPollen) { v -> save { it.copy(notifyPollen = v) } }
    if (s.notifyPollen) Checks(t("Welche Pollen?", "Which pollen?"), Settings.POLLEN.map { it to pollenName(it) }, { s.pollen.isEmpty() || it in s.pollen }) { k, v -> save { x -> val now = x.pollen.ifEmpty { Settings.POLLEN }; val next = if (v) now + k else now - k; if (next.isEmpty()) x else x.copy(pollen = if (next.size == Settings.POLLEN.size) emptyList() else next) } }
    Switch(t("Wirbelsturm in der Nähe", "Cyclone nearby"), t("Weniger als 1000 km von einem deiner Orte", "Within 1000 km of one of your places"), s.notifyStorm) { v -> save { it.copy(notifyStorm = v) } }
    Switch(t("Blitze in der Nähe", "Lightning nearby"), t("Näher als 40 km, vom Blitzsensor des Wettersatelliten; Europa, Afrika, Nahost", "Closer than 40 km, from the weather satellite's lightning sensor; Europe, Africa, Middle East"), s.notifyFlash) { v -> save { it.copy(notifyFlash = v) } }
    Switch(t("Polarlicht möglich", "Aurora possible"), t("Wenn es am gewählten Ort dunkel genug und der Himmel nicht zu bewölkt ist", "When it's dark enough at the selected place and not too cloudy"), s.notifyAurora) { v -> save { it.copy(notifyAurora = v) } }
    Switch(t("Goldene Stunde", "Golden hour"), t("Kurz vor dem Abendlicht, wenn der Himmel mitspielt", "Shortly before the evening light when the sky plays along"), s.notifyGolden) { v -> save { it.copy(notifyGolden = v) } }
    NightPart(s) { f -> save(f) }
    Hint(t("Android sammelt Hintergrundarbeit, Hinweise können sich verspäten. Verlass dich bei Gefahr nicht allein auf die App.", "Android batches background work, so notices can be late. Don't rely on the app alone when in danger."))
}
private fun hourName(h: Int) = if (Hours.full) t("$h Uhr", "$h:00") else Hours.short(h)
/** Farbiger Punkt mit zwei Zeilen: so steht es gerade. */
@Composable
private fun Now(good: Boolean?, title: String, sub: String) = Row(verticalAlignment = Alignment.CenterVertically) { val c = MaterialTheme.colorScheme
    Box(Modifier.size(12.dp).clip(CircleShape).background(when (good) { true -> Good; false -> Warn; null -> c.onSurfaceVariant })); Column(Modifier.padding(start = 12.dp)) { Text(title, color = c.onSurface, fontSize = 15.sp); Text(sub, color = c.onSurfaceVariant, fontSize = 13.sp, lineHeight = 18.sp) } }
/** Beschriftung unter einem Zeitstreifen, gleichmäßig verteilt. */
@Composable
private fun Axis(vararg names: String) = Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) { for (n in names) Text(n, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp) }

@Composable
private fun NightPart(s: Settings, save: ((Settings) -> Settings) -> Unit) { val c = MaterialTheme.colorScheme
    Switch(t("Nachtruhe", "Quiet hours"), t("Nachts kommen nur Unwetter- und Sturmwarnungen. Zum Aufstehen ist alles frisch.", "At night only severe weather and storm warnings come through. Everything is fresh when you get up."), s.night) { v -> save { it.copy(night = v) } }
    if (!s.night) return
    // Von Mittag bis Mittag, die Nacht in einem Stück
    Row(Modifier.fillMaxWidth().height(16.dp).clearAndSetSemantics { }, Arrangement.spacedBy(2.dp)) { for (i in 0..23) { val h = (12 + i) % 24; Box(Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(2.dp)).background(if (s.asleep(h * 60)) c.primary else if (h == s.nightTo) Color(0xFFF0C25A) else c.primaryContainer)) } }
    Axis(Hours.text(720), Hours.text(1080), Hours.text(0), Hours.text(360), Hours.text(720))
    Pick(t("Von", "From"), Settings.NIGHT_FROM.map { "$it" to hourName(it) }, "${s.nightFrom}") { v -> save { it.copy(nightFrom = v.toInt()) } }
    Pick(t("Bis", "Until"), Settings.NIGHT_TO.map { "$it" to hourName(it) }, "${s.nightTo}") { v -> save { it.copy(nightTo = v.toInt()) } }
    // Nur anbieten, was überhaupt eingeschaltet ist
    val can = listOfNotNull(if (s.notifyRain || s.notifyShower) "rain" to t("Regen", "Rain") else null, if (s.notifyFlash) "flash" to t("Blitze", "Lightning") else null, if (s.notifyAurora) "aurora" to t("Polarlicht", "Aurora") else null)
    if (can.isNotEmpty()) Checks(t("Trotzdem melden", "Still notify"), can, { it in s.nightKeep }) { k, v -> save { it.copy(nightKeep = if (v) it.nightKeep + k else it.nightKeep - k) } }
}

@Composable
private fun RunsBlock(r: Runs.State) { val ctx = LocalContext.current; val c = MaterialTheme.colorScheme; val now = nowSec(); val warn = Warn
    fun at(x: Long) = stamp(x, now, java.util.TimeZone.getDefault().getOffset(x * 1000) / 1000)
    Now(if (r.bad) false else if (r.known) true else null, if (r.last > 0) t("Zuletzt nachgesehen: ${at(r.last)}", "Last check: ${at(r.last)}") else t("Noch kein Lauf im Hintergrund", "No background run yet"), r.note)
    val late = r.slots.count { it == Runs.Slot.LATE }; val hours = Units(Store.settings.value).plain(late / 2.0, if (late % 2 == 0) 0 else 1)
    val sum = (if (r.count == 1) t("1 Lauf", "1 run") else t("${r.count} Läufe", "${r.count} runs")) + t(" in den letzten 24 Stunden.", " in the last 24 hours.") + if (late > 0) t(" Tagsüber $hours Stunden zu spät.", " $hours hours late by day.") else ""
    fun color(x: Runs.Slot) = when (x) { Runs.Slot.OK -> c.primary; Runs.Slot.SLEEP -> c.primary.copy(alpha = .45f); Runs.Slot.OFF -> c.onSurfaceVariant; Runs.Slot.NONE -> c.outlineVariant; else -> warn }
    if (r.slots.any { it != Runs.Slot.NONE }) {
        Row(Modifier.fillMaxWidth().height(34.dp).semantics { contentDescription = sum }, Arrangement.spacedBy(2.dp), Alignment.Bottom) { for (x in r.slots) Box(Modifier.weight(1f).height(when (x) { Runs.Slot.OK -> 34.dp; Runs.Slot.NONE, Runs.Slot.OFF -> 3.dp; else -> 8.dp }).clip(RoundedCornerShape(2.dp)).background(color(x))) }
        Axis(*(4 downTo 1).map { at(now - it * 21600L).substringAfter(' ') }.toTypedArray(), t("Jetzt", "Now"))
        val kill = Runs.Slot.KILL in r.slots
        FlowRow(Modifier.fillMaxWidth(), Arrangement.spacedBy(16.dp), Arrangement.spacedBy(4.dp)) { for ((x, name) in listOf(Runs.Slot.OK to t("im Takt", "on schedule"), Runs.Slot.OFF to t("ohne Netz", "offline"), Runs.Slot.KILL to if (late > 0) t("beendet oder zu spät", "stopped or late") else t("beendet", "stopped"), Runs.Slot.LATE to t("zu spät", "late"), Runs.Slot.SLEEP to t("Nachtschlaf", "night sleep"))) if (x in r.slots && !(x == Runs.Slot.LATE && kill))
            Row(verticalAlignment = Alignment.CenterVertically) { Box(Modifier.width(9.dp).height(if (x == Runs.Slot.OFF) 3.dp else 9.dp).clip(RoundedCornerShape(2.dp)).background(color(x))); Text(name, color = c.onSurfaceVariant, fontSize = 12.sp, modifier = Modifier.padding(start = 6.dp)) } }
        Hint(sum)
    }
    for (x in r.rows) Row(Modifier.fillMaxWidth()) { Text(x.name, color = c.onSurface, fontSize = 15.sp, modifier = Modifier.weight(1f)); Text(x.value, color = if (x.bad) Warn else c.onSurfaceVariant, fontSize = 15.sp, fontWeight = if (x.bad) FontWeight.SemiBold else null) }
    val cause = r.cause ?: return; val auto = cause == Runs.Cause.KILLED && Runs.xiaomi; val own = cause == Runs.Cause.KILLED || cause == Runs.Cause.UNKNOWN
    GimboButton(when { cause == Runs.Cause.NOTES -> t("Benachrichtigungen erlauben", "Allow notifications"); cause == Runs.Cause.DATA -> t("Vom Datensparen ausnehmen", "Exempt from data saver"); cause == Runs.Cause.SAVER -> t("Energiesparmodus öffnen", "Open battery saver"); auto -> t("Autostart öffnen", "Open autostart"); own && r.free -> t("App-Infos öffnen", "Open app info"); else -> t("Akku-Einstellungen öffnen", "Open battery settings") }, Modifier.fillMaxWidth()) { Runs.open(ctx, cause) }
    if (cause == Runs.Cause.BATTERY) Hint(t("Dort „Akku“ wählen und auf „Nicht eingeschränkt“ stellen.", "Choose “Battery” there and set it to “Unrestricted”."))
    // Was schon richtig steht, nicht noch einmal raten
    if (own) Hint((if (r.free) t("Der Akku ist schon richtig eingestellt. ", "Battery is already set correctly. ") else if (auto) t("In den App-Infos „Akku“ auf „Nicht eingeschränkt“ stellen. ", "In the app info, set “Battery” to “Unrestricted”. ") else t("Dort „Akku“ auf „Nicht eingeschränkt“ stellen. ", "Set “Battery” to “Unrestricted” there. ")) +
        (if (auto) t("Bei Xiaomi hilft meist der Autostart: Gimbo Weather dort einschalten.", "On Xiaomi, autostart usually helps: turn on Gimbo Weather there.") else t("Manche Hersteller haben eigene Sperren: in den App-Infos nach „Autostart“ oder „Hintergrundaktivität“ suchen.", "Some manufacturers add limits of their own: look for “Autostart” or “Background activity” in the app info.")) +
        if (cause == Runs.Cause.KILLED) t(" Zusätzlich die App in der Übersicht der letzten Apps mit dem Schloss festhalten", " Also lock the app in the recent apps overview") + (if (auto) "." else t(", falls es dort eines gibt.", ", if there is a lock.")) else "")
}

@Composable
private fun TripPart(s: Settings) { val ctx = LocalContext.current; val u = Units(s); val p = Store.places.value.getOrNull(Store.current.value); var note by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) { withContext(Dispatchers.IO) { Pocket.init(ctx) } }
    fun load(radar: Boolean) { if (p != null && Pocket.busy == null) { note = null; thread { note = Pocket.load(ctx, p, radar) } } }
    Switch(t("Karte für unterwegs", "Map for on the go"), t("Lädt jeden Morgen im WLAN Regen, Wind, Temperatur und Luftdruck für 48 Stunden rund um den gewählten Ort", "Every morning on Wi-Fi, loads rain, wind, temperature and pressure for 48 hours around the selected place"), s.trip) { v -> set { it.copy(trip = v) }; Jobs.schedule(ctx); if (v && p != null && Pocket.pack?.of(p) != true) load(false) }
    if (!s.trip) return
    val k = Pocket.pack; val busy = Pocket.busy; val now = nowSec(); fun at(x: Long) = stamp(x, now, java.util.TimeZone.getDefault().getOffset(x * 1000) / 1000)
    if (k != null) Now(now < k.until, "${k.name}, ${Pocket.area(u)}", if (now < k.until) t("Stand ${at(k.at)}, reicht bis ${at(k.until)}", "From ${at(k.at)}, lasts until ${at(k.until)}") + (if (k.radarAt > 0 && now - k.radarAt < Pocket.RADAR) t(". Radar von ${at(k.radarAt)}", ". Radar from ${at(k.radarAt)}") else "") else t("Abgelaufen", "Expired"))
    note?.let { Hint(it) }
    if (p != null) GimboButton(if (busy != null) t("Lädt … ${(busy * 100).roundToInt()} %", "Loading … ${(busy * 100).roundToInt()}%") else t("${p.name} jetzt mit Radar laden (rund 4 MB)", "Load ${p.name} with radar now (about 4 MB)"), Modifier.fillMaxWidth(), primary = false) { load(true) }
    Hint(t("Radar gilt nur etwa zwei Stunden, danach zeigt die Karte die Vorhersage.", "Radar is only good for about two hours, after that the map shows the forecast."))
}

@Composable
private fun WidgetBlock(s: Settings) {
    val ctx = LocalContext.current; val m = AppWidgetManager.getInstance(ctx); var tick by remember { mutableIntStateOf(0) }; androidx.lifecycle.compose.LifecycleResumeEffect(Unit) { tick++; onPauseOrDispose { } }
    val placed = remember(tick) { Widgets.placed(ctx) }
    for ((id, k) in placed) Link(k.title + (Store.places.value.firstOrNull { it.id == Widgets.read(ctx, id).place }?.let { ", " + it.name } ?: ""), Ic.Edit) { ctx.startActivity(Intent(ctx, WidgetActivity::class.java).putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)) }
    if (m.isRequestPinAppWidgetSupported) { Hint(t("Antippen legt ein Widget auf den Startbildschirm.", "Tap to put a widget on your home screen."))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { for (k in WidgetKind.entries) Column(Modifier.width(148.dp).clip(RoundedCornerShape(18.dp)).clickable(onClickLabel = t("Hinzufügen", "Add")) { m.requestPinAppWidget(ComponentName(ctx, k.cls), null, null) }, horizontalAlignment = Alignment.CenterHorizontally) {
            WidgetPicture(k, WidgetLook(), 0, Modifier.fillMaxWidth().height(96.dp)); Text(k.title, color = MaterialTheme.colorScheme.onSurface, fontSize = 13.sp, textAlign = TextAlign.Center, modifier = Modifier.padding(vertical = 6.dp)) } } }
    else Hint(t("Lange auf den Startbildschirm drücken, dann Widgets wählen.", "Long-press your home screen, then choose Widgets."))
    if (Build.VERSION.SDK_INT >= 33) Link(t("Kachel in die Schnelleinstellungen", "Quick settings tile"), Ic.Widgets) { WeatherTile.add(ctx) }
    else Hint(t("Eine Kachel mit Temperatur und Wetter gibt es auch in den Schnelleinstellungen, dort über den Stift.", "There is also a tile with temperature and weather in quick settings, use the pencil there."))
    Pick(t("Aktualisieren alle", "Update every"), listOf("15" to "15 min", "30" to "30 min", "60" to t("1 Std.", "1 h"), "180" to t("3 Std.", "3 h")), "${s.every}") { v -> set { it.copy(every = v.toInt()) } }
}

/** Vorschau eines Widgets auf einem Hintergrund: 0 bunt, 1 hell, 2 dunkel. */
@Composable
fun WidgetPicture(k: WidgetKind, l: WidgetLook, ground: Int, modifier: Modifier) {
    val ctx = LocalContext.current; val s = Store.settings.value; val r = Widgets.place(l)?.let { Store.reports[it.id] }
    val b by produceState<Bitmap?>(null, k, l, s, r) { value = withContext(Dispatchers.IO) { runCatching { Widgets.preview(ctx, k, l) }.getOrNull() } }
    Box(modifier.clip(RoundedCornerShape(18.dp)).background(when (ground) { 1 -> Brush.linearGradient(listOf(Color(0xFFF3F1EC), Color(0xFFDDE5EA))); 2 -> Brush.linearGradient(listOf(Color(0xFF11151C), Color(0xFF05070A))); else -> Brush.linearGradient(listOf(Color(0xFF2B6C86), Color(0xFF8A6B86), Color(0xFFD98F6C))) }).padding(8.dp), Alignment.Center) { b?.let { Image(it.asImageBitmap(), k.title, Modifier.fillMaxSize()) } }
}

/** [load] öffnet die Dateiauswahl, [take] übernimmt den Text einer Sicherung. [asking]: Android fragt gerade nach dem Standort. */
internal class Restore(val asking: Boolean, val load: () -> Unit, val take: (String) -> Boolean)

/** Sicherung laden, für die Einstellungen und das Startbild. [say] bekommt die Meldung und ob sie ein Problem nennt, [got] die gelesene Datei zum Nachfragen; ohne [got] gilt sie sofort. */
@Composable
internal fun rememberRestore(say: (String, Boolean) -> Unit, got: ((String) -> Unit)? = null): Restore {
    val act = androidx.activity.compose.LocalActivity.current; var asking by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    fun full() = say(t("Geladen, aber nicht gespeichert. Ist der Speicher voll?", "Restored, but not saved. Is the storage full?"), true)
    // Nicht gespeichert wiegt schwerer als der Standort: diese Meldung bleibt stehen
    val here = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { asking = false; if (it) act?.let(Locate::follow) else thread { if (!Store.saved()) full() else say(t("Ohne die Erlaubnis bleibt „Mein Standort“, wo er in der Sicherung war", "Without permission, “My location” stays where it was in the backup"), true) } }
    // „Mein Standort“ gilt danach für hier, nicht für den Ort der Sicherung
    fun take(x: String): Boolean { if (runCatching { Store.restore(x) }.isFailure) { say(t("Die Sicherung ist beschädigt", "The backup is damaged"), true); return false }
        val list = Store.places.value; if (list.isEmpty()) say(t("Einstellungen geladen. Orte enthält die Sicherung keine.", "Settings restored. The backup contains no places."), true) else say(t("Geladen", "Restored"), false)
        thread { if (!Store.saved()) full() }
        if (act != null && list.any { it.gps }) { if (Locate.allowed(act)) Locate.follow(act) else { asking = true; here.launch(android.Manifest.permission.ACCESS_COARSE_LOCATION) } }
        return true }
    val file = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { u -> if (u != null && act != null) thread { val x = runCatching { act.contentResolver.openInputStream(u)!!.use { it.readUpTo(1_000_000) }.toString(Charsets.UTF_8) }.getOrNull()
        act.runOnUiThread { if (x == null || !Store.isBackup(x)) say(t("Das ist keine Sicherung von Gimbo Weather", "This isn't a Gimbo Weather backup"), true) else if (got != null) got(x) else take(x) } } }
    return Restore(asking, { runCatching { file.launch(arrayOf("application/json", "text/*", "application/octet-stream")) } }, ::take)
}

@Composable
private fun BackupBlock(s: Settings) {
    val ctx = LocalContext.current; var note by remember { mutableStateOf("") }; var ask by remember { mutableStateOf<String?>(null) }
    /** Gewählter Ordner, in dem schon eine Sicherung liegt: die Adresse und ihr Inhalt. */
    var found by remember { mutableStateOf<Pair<String, String>?>(null) }
    val restore = rememberRestore({ text, _ -> note = text }) { ask = it }
    fun use(u: String, replaced: String? = null) { set { it.copy(backupUri = u) }; Jobs.schedule(ctx); thread { val ok = Store.backupToFolder(replaced); if (!Store.saved()) return@thread; note = if (ok) t("In den Ordner gesichert", "Saved to the folder") else t("Der Ordner lässt sich nicht beschreiben", "Can't write to that folder") } }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { u -> if (u != null) thread { note = if (runCatching { ctx.contentResolver.openOutputStream(u, "wt")!!.use { it.write(Store.backup().toByteArray()) } }.isSuccess) t("Gesichert", "Saved") else t("Sichern fehlgeschlagen", "Saving failed") } }
    val tree = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { u -> if (u != null) { runCatching { ctx.contentResolver.takePersistableUriPermission(u, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION) }
        thread { runCatching { Store.backupIn(u.toString()) }.onSuccess { x -> if (x == null || x == Store.backup()) use(u.toString()) else found = u.toString() to x }.onFailure { note = t("Der Ordner lässt sich nicht lesen", "Can't read that folder") } } } }
    val folder = Uri.decode(s.backupUri).substringAfterLast(':').ifEmpty { "/" }; val last = remember(note, s.backupUri) { Store.prefs.getLong("backupAt", 0) }; val failed = remember(note, s.backupUri) { Store.prefs.getBoolean("backupFailed", false) }
    val state = when { failed -> t("Letzter Versuch fehlgeschlagen, bitte den Ordner neu wählen", "Last attempt failed, please choose the folder again"); last > 0 -> t("zuletzt ", "last ") + stamp(last, nowSec(), java.util.TimeZone.getDefault().getOffset(last * 1000) / 1000).let { x -> if (nowSec() - last < 6 * 86400) x else java.time.Instant.ofEpochSecond(last).atZone(java.time.ZoneId.systemDefault()).toLocalDate().format(java.time.format.DateTimeFormatter.ofLocalizedDate(java.time.format.FormatStyle.MEDIUM)) }; else -> "" }
    Link(t("Jetzt sichern", "Back up now"), Ic.Upload) { save.launch("Gimbo-Weather-${java.time.LocalDate.now()}.json") }
    Link(t("Sicherung laden", "Restore backup"), Ic.Download) { restore.load() }
    Switch(t("Täglich in einen Ordner sichern", "Daily backup to a folder"), if (s.backupUri.isEmpty()) t("Du wählst den Ordner", "You choose the folder") else listOf(folder, state).filter { it.isNotEmpty() }.joinToString(" · "), s.backupUri.isNotEmpty()) { v -> if (v) tree.launch(null) else set { it.copy(backupUri = "") } }
    if (note.isNotEmpty()) Hint(note)
    found?.let { (u, x) -> val n = runCatching { org.json.JSONObject(x).getJSONArray("places").length() }.getOrDefault(0)
        GimboDialog({ found = null }, t("Hier liegt schon eine Sicherung", "There is already a backup here"), { DialogButton(t("Ersetzen", "Replace")) { found = null; use(u, x) }; DialogButton(t("Laden", "Restore")) { found = null; if (restore.take(x)) use(u) } }) {
            Text(t("Sie enthält ${if (n == 1) "einen Ort" else "$n Orte"}. Laden übernimmt sie in die App. Ersetzen schreibt den jetzigen Stand hinein, die alte Sicherung bleibt mit Datum im Namen liegen.", "It contains ${if (n == 1) "one place" else "$n places"}. Restore brings it into the app. Replace writes the current state, and the old backup stays with the date in its name."), color = MaterialTheme.colorScheme.onSurface, fontSize = 15.sp, lineHeight = 21.sp) } }
    ask?.let { x -> GimboDialog({ ask = null }, t("Sicherung laden?", "Restore backup?"), { DialogButton(t("Abbrechen", "Cancel")) { ask = null }; DialogButton(t("Laden", "Restore")) { restore.take(x); ask = null } }) { Text(t("Deine jetzigen Orte und Einstellungen werden ersetzt.", "Your current places and settings will be replaced."), color = MaterialTheme.colorScheme.onSurface, fontSize = 15.sp) } }
}
internal fun java.io.InputStream.readUpTo(max: Int): ByteArray { val o = java.io.ByteArrayOutputStream(); val b = ByteArray(16384); while (true) { val n = read(b); if (n < 0) break; o.write(b, 0, n); require(o.size() <= max) }; return o.toByteArray() }

@Composable
private fun PrivacyBlock() {
    val c = MaterialTheme.colorScheme; val ctx = LocalContext.current
    Hint(t("Kein Konto, keine Werbung, keine Statistik. Zum Laden gehen die Koordinaten deiner Orte, auf rund 1 km gerundet, an diese Dienste; wie bei jedem Abruf sehen sie auch deine IP-Adresse:", "No account, no ads, no analytics. To load data, your places' coordinates, rounded to about 1 km, go to these services; as with any request they also see your IP address:"))
    for ((n, w) in listOf("Open-Meteo" to t("Prognose, Luftqualität, Meer, Rückblick, Ortssuche, Modellwerte der Karte, Wetter entlang einer Route", "Forecast, air quality, sea, history, place search, map model values, weather along a route"), "GeoSphere Austria" to t("Regen in Viertelstunden und Warnungen im Alpenraum", "Quarter-hour rain and warnings in the Alps"), "Bright Sky (DWD)" to t("Warnungen für Deutschland", "Warnings for Germany"), "National Weather Service" to t("Warnungen für die USA", "Warnings for the USA"), "MeteoAlarm" to t("Warnungen für die Schweiz, ohne Ort", "Warnings for Switzerland, without your place"), "Eawag (Alplakes)" to t("Wassertemperatur der Alpenseen, nur der Name des Sees", "Alpine lake temperatures, only the lake's name"), "OpenStreetMap (FOSSGIS)" to t("Nur im Routenwetter: Start und Ziel", "Only for route weather: start and destination"),
        "RainViewer, DWD" to t("Radarbilder des gezeigten Ausschnitts und der Karte für unterwegs", "Radar images of the visible area and of the map for on the go"), "EUMETSAT, NASA" to t("Satellitenbilder des gezeigten Ausschnitts und der Karte für unterwegs, Blitze rund um deine Orte", "Satellite images of the visible area and of the map for on the go, lightning around your places"), "NOAA" to t("Polarlicht-Vorhersage, ohne Ort", "Aurora forecast, without your place"), "GDACS" to t("Wirbelstürme", "Cyclones"), "GitHub" to t("Updates der App", "App updates")))
        Column { Text(n, color = c.onSurface, fontSize = 14.sp, fontWeight = FontWeight.Medium); Text(w, color = c.onSurfaceVariant, fontSize = 13.sp) }
    Hint(t("Den Standort fragt die App nur ungefähr ab und nur, solange sie offen ist. Grenzen, Ortsnamen und das Sturmarchiv sind eingebaut.", "The app only asks for your approximate location, and only while it is open. Borders, place names and the storm archive are built in."))
    Link(t("Berechtigungen in Android", "Android permissions")) { ctx.startActivity(Intent(System.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", ctx.packageName, null))) }
}

@Composable
private fun AboutBlock(s: Settings, licenses: () -> Unit) {
    val ctx = LocalContext.current; val uri = LocalUriHandler.current; val c = MaterialTheme.colorScheme; val state = Updater.state; val info = Updater.infoOf(state); val busy = state == UpdateState.Checking || state is UpdateState.Downloading || state is UpdateState.Installing
    Text(when (state) { UpdateState.Idle -> if (s.updates == "off") t("Die Suche nach Updates ist aus.", "Checking for updates is off.") else t("Noch nicht nach Updates gesucht.", "Not checked for updates yet."); UpdateState.Checking -> t("Suche nach Updates …", "Checking for updates …"); UpdateState.UpToDate -> t("Du hast die neueste Version.", "You have the latest version."); is UpdateState.Available -> t("Version ${state.info.version} ist da.", "Version ${state.info.version} is available."); is UpdateState.Downloading -> t("Lädt … ${(state.progress * 100).toInt()} %", "Downloading … ${(state.progress * 100).toInt()} %"); is UpdateState.Installing -> t("Wird installiert …", "Installing …"); is UpdateState.Failed -> state.message }, color = if (state is UpdateState.Failed) c.error else c.onSurface, fontSize = 15.sp)
    if (state is UpdateState.Downloading) LinearProgressIndicator({ state.progress }, Modifier.fillMaxWidth()) else if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
    val checked = remember(state) { Store.prefs.getLong("updateChecked", 0) }; if (checked > 0) Hint(t("Zuletzt geprüft: ", "Last checked: ") + DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(checked)))
    info?.notes?.forEach { Text("✓  $it", color = c.onSurface, fontSize = 13.sp, lineHeight = 18.sp) }
    // Erst die Erlaubnis, dann laden: fragt Android mitten in der Installation, bricht sie beim Zurückgehen ab
    val allow = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { if (Updater.allowed(ctx)) thread { Updater.install(ctx) } else Updater.denied() }
    if (info != null && !busy && !Updater.allowed(ctx)) Hint(t("Beim ersten Mal fragt Android nach der Erlaubnis. Einschalten, zurückgehen, dann läuft das Update von selbst weiter.", "The first time, Android asks for permission. Turn it on, go back, and the update continues by itself."))
    if (info != null && !busy) GimboButton(t("Installieren", "Install"), Modifier.fillMaxWidth()) {
        if (Updater.allowed(ctx)) thread { Updater.install(ctx) } else runCatching { allow.launch(Intent(System.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.fromParts("package", ctx.packageName, null))) }.onFailure { thread { Updater.install(ctx) } }
    } else if (!busy) GimboButton(t("Jetzt prüfen", "Check now"), Modifier.fillMaxWidth(), primary = false) { thread { Updater.check(ctx) } }
    Pick(t("Neue Versionen", "New versions"), listOf("auto" to t("Automatisch", "Automatic"), "notify" to t("Nur Hinweis", "Notify only"), "off" to t("Aus", "Off")), s.updates) { v -> set { it.copy(updates = v) }; Jobs.schedule(ctx) }
    if (s.updates == "auto" && Build.VERSION.SDK_INT < 31) Hint(t("Vor Android 12 fragt das System bei jeder Installation nach.", "Before Android 12 the system asks for every installation."))
    WhatsNew()
    Link("GitHub", Ic.Code) { runCatching { uri.openUri("https://github.com/Hiarni/Gimbo-Weather") } }
    Link(t("Lizenzen", "Licenses"), Ic.Info, licenses)
    Hint(t("Updates sind mit dem Gimbo-Schlüssel signiert; ohne gültige Signatur installiert die App nichts.", "Updates are signed with the Gimbo key; without a valid signature the app installs nothing."))
}

@Composable
private fun WhatsNew() {
    val ctx = LocalContext.current; val c = MaterialTheme.colorScheme; var on by rememberSaveable { mutableStateOf(false) }; val log by produceState(emptyList<ChangelogEntry>()) { value = withContext(Dispatchers.IO) { Changelog.load(ctx) } }; if (log.isEmpty()) return
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { on = !on }.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) { Icon(Ic.History, null, tint = Accent, modifier = Modifier.padding(end = 12.dp).size(20.dp)); Text(t("Was ist neu", "What's new"), color = c.onSurface, fontSize = 15.sp, modifier = Modifier.weight(1f)); Icon(Ic.Chevron, null, tint = c.onSurfaceVariant, modifier = Modifier.rotate(if (on) 90f else 0f)) }
    if (on) for (e in log) Column(verticalArrangement = Arrangement.spacedBy(4.dp)) { Text(e.version, color = c.onSurface, fontSize = 15.sp, fontWeight = FontWeight.SemiBold); for (p in e.points) Text("✓  $p", color = c.onSurface, fontSize = 13.sp, lineHeight = 18.sp); for (p in e.fixes) Text("•  $p", color = c.onSurfaceVariant, fontSize = 13.sp, lineHeight = 18.sp) }
}

/** Lizenztexte sind auf 80 Zeichen umbrochen: Absätze zu einer Zeile zusammenziehen (Folgezeilen sind oft weniger eingerückt), Überschriften und Aufzählungen behalten ihre Zeile. */
internal fun reflowLicense(text: String): String {
    val marker = Regex("""^(\d+\.|\(?[a-z0-9]{1,3}\)|[-*=]).*""")
    val out = mutableListOf<StringBuilder>()
    var previous = ""
    for (raw in text.replace("\r\n", "\n").trimEnd().lines()) {
        val content = raw.trim()
        if (content.isEmpty()) out += StringBuilder()
        else if (out.isNotEmpty() && out.last().isNotEmpty() && previous.length >= 45 && !marker.matches(content)) out.last().append(' ').append(content)
        else out += StringBuilder(content)
        previous = raw.trimEnd()
    }
    return out.joinToString("\n").replace(Regex("\n{3,}"), "\n\n").trim()
}

@Composable
private fun Licenses() {
    val ctx = LocalContext.current; val c = MaterialTheme.colorScheme; var open by remember { mutableStateOf("") }
    Hint(t("Gimbo Weather ist freie Software unter der GNU General Public License 3.0. Ohne Gewähr.", "Gimbo Weather is free software under the GNU General Public License 3.0. No warranty."))
    Text(t("Daten", "Data"), color = c.primary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 18.dp, bottom = 6.dp))
    for (x in listOf("Weather data by Open-Meteo.com (CC BY 4.0)", "GeoSphere Austria (CC BY 4.0)", "Deutscher Wetterdienst, Bright Sky", "Radar: RainViewer.com", "Contains modified EUMETSAT Meteosat data", "NASA EOSDIS GIBS, NOAA GOES, JMA Himawari", "GDACS (European Union, United Nations)", "NOAA NCEI IBTrACS, NOAA SWPC", "MeteoAlarm (EUMETNET)", "Alplakes, Eawag (CC BY 4.0)", "Routes: © OpenStreetMap contributors (ODbL), OSRM, FOSSGIS", "Made with Natural Earth")) Text(x, color = c.onSurface, fontSize = 14.sp, modifier = Modifier.padding(vertical = 2.dp))
    Text(t("Bibliotheken und Schriften", "Libraries and fonts"), color = c.primary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 18.dp, bottom = 6.dp))
    for (x in listOf("AndroidX, Jetpack Compose · Apache-2.0 · The Android Open Source Project", "Kotlin, kotlinx.coroutines · Apache-2.0 · JetBrains s.r.o.", "Jost* · OFL-1.1 · The Jost Project Authors", "Allura · OFL-1.1 · The Allura Project Authors")) Text(x, color = c.onSurface, fontSize = 14.sp, modifier = Modifier.padding(vertical = 2.dp))
    for ((f, n) in listOf("GPL-3.0.txt" to "GNU General Public License 3.0", "Apache-2.0.txt" to "Apache License 2.0", "OFL-1.1.txt" to "SIL Open Font License 1.1")) {
        Link(n) { open = if (open == f) "" else f }
        if (open == f) { val text = remember(f) { runCatching { reflowLicense(ctx.assets.open("licenses/$f").bufferedReader().use { it.readText() }) }.getOrDefault("") }; SelectionContainer { Text(text, color = c.onSurfaceVariant, fontSize = 12.sp, lineHeight = 17.sp) } }
    }
}

/** Aussehen eines Widgets einstellen, mit Vorschau; beim Ablegen und später über langes Drücken oder die Einstellungen. */
class WidgetActivity : ComponentActivity() {
    override fun onCreate(b: Bundle?) {
        super.onCreate(b); enableEdgeToEdge(); Store.init(this); Draw.init(this)
        val id = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID); setResult(RESULT_CANCELED, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id))
        val cls = AppWidgetManager.getInstance(this).getAppWidgetInfo(id)?.provider?.className; val kind = WidgetKind.entries.firstOrNull { it.cls.name == cls }; if (kind == null) { finish(); return }
        setContent { WeatherTheme { WidgetPage(kind, id, { finish() }) { l -> Widgets.save(this, id, l); thread { runCatching { Widgets.update(applicationContext, id, kind) }; Widgets.place(l)?.let { Store.load(it); runCatching { Widgets.update(applicationContext, id, kind) } } }; Jobs.schedule(this); setResult(RESULT_OK, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)); finish() } } }
    }
}

@Composable
private fun WidgetPage(k: WidgetKind, id: Int, close: () -> Unit, save: (WidgetLook) -> Unit) {
    val ctx = LocalContext.current; val c = MaterialTheme.colorScheme; var l by remember { mutableStateOf(Widgets.read(ctx, id)) }; var ground by rememberSaveable { mutableIntStateOf(0) }
    val others = remember { Widgets.placed(ctx).filter { it.first != id } }
    Column(Modifier.fillMaxSize().background(c.background).windowInsetsPadding(WindowInsets.safeBars).padding(horizontal = 14.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Column(Modifier.widthIn(max = 720.dp).weight(1f).verticalScroll(rememberScrollState()), Arrangement.spacedBy(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) { Box(Modifier.size(48.dp).clip(CircleShape).clickable(onClick = close), Alignment.Center) { Icon(Ic.Close, t("Schließen", "Close"), tint = c.onSurface) }; Text(k.title, color = c.onSurface, fontSize = 22.sp, fontWeight = FontWeight.SemiBold) }
            WidgetPicture(k, l, ground, Modifier.fillMaxWidth().height(if (isLow()) 130.dp else 220.dp))
            Pick(null, listOf("0" to t("Bunt", "Colorful"), "1" to t("Hell", "Light"), "2" to t("Dunkel", "Dark")), "$ground") { ground = it.toInt() }
            Column(Modifier.clip(RoundedCornerShape(22.dp)).background(c.surface).padding(16.dp), Arrangement.spacedBy(14.dp)) {
                Pick(t("Ort", "Place"), listOf("" to t("Wie in der App", "Same as the app")) + Store.places.value.map { it.id to it.name }, l.place) { l = l.copy(place = it) }
                if (k != WidgetKind.RADAR) {
                    Pick(t("Schrift", "Text"), listOf("white" to t("Weiß", "White"), "moss" to t("Moos", "Moss"), "dark" to t("Dunkel", "Dark")), l.ink) { l = l.copy(ink = it) }
                    Pick(t("Hintergrund", "Background"), listOf("none" to t("Ohne", "None"), "dark" to t("Dunkel", "Dark"), "light" to t("Hell", "Light"), "sky" to t("Landschaft", "Landscape")), l.ground) { l = l.copy(ground = it) }
                    if (l.ground == "dark" || l.ground == "light") Range(t("Deckkraft", "Opacity"), l.opacity, 10, 100) { l = l.copy(opacity = it) }
                    Range(t("Größe des Inhalts", "Content size"), l.scale, 60, 100) { l = l.copy(scale = it) }
                    if (l.ink != "dark") Switch(t("Schatten unter der Schrift", "Shadow under the text"), null, l.shadow) { l = l.copy(shadow = it) }
                    if (k != WidgetKind.MONTH) Switch(t("Farbige Akzente", "Colored accents"), null, l.color) { l = l.copy(color = it) }
                }
                if (others.isNotEmpty()) Pick(t("Von anderem Widget übernehmen", "Copy from another widget"), others.take(8).map { (i, x) -> "$i" to x.title }, "") { l = Widgets.read(ctx, it.toInt()).copy(place = l.place) }
                Link(t("Zurücksetzen", "Reset"), Ic.Refresh) { l = WidgetLook(place = l.place) }
            }
        }
        GimboButton(t("Fertig", "Done"), Modifier.widthIn(max = 720.dp).fillMaxWidth().padding(vertical = 12.dp)) { save(l) }
    }
}
@Composable
private fun Range(title: String, value: Int, lo: Int, hi: Int, onChange: (Int) -> Unit) = Column { TitleValue(Modifier.fillMaxWidth(), { Text(title, color = MaterialTheme.colorScheme.onSurface, fontSize = 15.sp) }) { Text("$value %", color = Accent, fontSize = 14.sp, fontWeight = FontWeight.SemiBold) }
    Slider(value.toFloat(), { onChange((it / 5).roundToInt() * 5) }, valueRange = lo.toFloat()..hi.toFloat(), modifier = Modifier.semantics { contentDescription = title; stateDescription = "$value %" }) }
