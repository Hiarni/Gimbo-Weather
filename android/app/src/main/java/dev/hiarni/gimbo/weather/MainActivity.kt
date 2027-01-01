package dev.hiarni.gimbo.weather

import androidx.activity.compose.LocalActivity
import android.Manifest
import android.app.Application
import android.content.Intent
import android.graphics.Color.TRANSPARENT
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.*
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.concurrent.thread

class App : Application() { override fun onCreate() { super.onCreate(); registerActivityLifecycleCallbacks(Updater.Screens); Store.init(this); Notes.channels(this) }
    override fun onTrimMemory(level: Int) { super.onTrimMemory(level); if (level >= android.content.ComponentCallbacks2.TRIM_MEMORY_BACKGROUND) Tiles.trimMemory() } }

/** Tablet oder Handy quer: Leiste an der Seite, Listen neben der Karte. */
val LocalWide = staticCompositionLocalOf { false }

class MainActivity : ComponentActivity() {
    private val wish = mutableStateOf<Intent?>(null)
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        enableEdgeToEdge(SystemBarStyle.auto(TRANSPARENT, TRANSPARENT), SystemBarStyle.auto(TRANSPARENT, TRANSPARENT))
        if (Build.VERSION.SDK_INT >= 29) window.isNavigationBarContrastEnforced = false
        Draw.init(this)
        // Karte vorbereiten. Nicht in App: die läuft auch für jeden Hintergrundlauf an
        val app = applicationContext; thread { Tiles.init(app); Atlas.load(app); if (b == null) Updater.cleanup(app) }
        // Nur für die README-Bilder: feste Uhrzeit, ausschließlich in Debug-Bauten
        if (BuildConfig.DEBUG) { Demo.clock = intent.getLongExtra("clock", 0); if (intent.hasExtra("widgets")) thread { Demo.widgets(applicationContext) } }
        // Der Ort aus Widget oder Hinweis gilt schon beim ersten Bild
        if (b == null) { intent.getStringExtra("place")?.let { id -> Store.places.value.indexOfFirst { it.id == id }.takeIf { it >= 0 }?.let(Store::select) }; wish.value = intent }
        setContent { WeatherTheme { Main(wish) } }
    }
    override fun onNewIntent(i: Intent) { super.onNewIntent(i); setIntent(i); wish.value = i }
    override fun onStart() { super.onStart(); Store.catchUp(); Hours.read(this); Locate.follow(this)
        Store.refreshAll(); Jobs.schedule(this)
        if (Store.settings.value.updates != "off") thread { Updater.checkIfDue(this) } }
}

@Composable
private fun Main(wish: MutableState<Intent?>) {
    val s = Store.settings.value; val empty = Store.places.value.isEmpty()
    var tab by rememberSaveable { mutableStateOf("home") }; var sheet by rememberSaveable { mutableStateOf(false) }; var route by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(wish.value) { val i = wish.value ?: return@LaunchedEffect; wish.value = null
        i.getStringExtra("tab")?.takeIf { it in listOf("home", "map", "storms", "settings") }?.let { tab = it; sheet = false; route = false }
        when (i.getStringExtra("tab")) { "radar" -> { Store.update { x -> x.copy(mapLayers = Settings.LAYERS.filter { it == "radar" || it in x.mapLayers }) }; tab = "map"; sheet = false; route = false }; "route" -> route = true; "places" -> { route = false; sheet = true } }
        i.getStringExtra("place")?.takeIf { it.isNotEmpty() }?.let { id -> Store.places.value.indexOfFirst { it.id == id }.takeIf { it >= 0 }?.let(Store::select) } }
    val size = androidx.compose.ui.platform.LocalWindowInfo.current.containerSize; val d = LocalDensity.current.density
    val wide = size.width / d >= 840 || (size.height / d < 480 && size.width / d >= 600)
    val glass = (tab == "home" && s.style == "sonder") || tab == "map" || (tab == "storms" && StormMemory.full)
    val view = LocalView.current; val dark = isDark(); val window = LocalActivity.current?.window
    val lightIcons = dark || empty || (!sheet && !route && ((tab == "home" && s.style != "cards") || tab == "map" || (tab == "storms" && StormMemory.full)))
    SideEffect { if (window != null) WindowCompat.getInsetsController(window, view).apply { isAppearanceLightStatusBars = !lightIcons; isAppearanceLightNavigationBars = !lightIcons } }
    BackHandler(sheet || (tab != "home" && !empty)) { if (sheet) sheet = false else tab = "home" }
    // Hier und nicht im Startbild: das verschwindet mit dem ersten Ort, die Frage nach dem Standort kommt erst danach
    var trouble by rememberSaveable { mutableStateOf("") }; val restore = rememberRestore({ text, bad -> if (bad) trouble = text })
    if (trouble.isNotEmpty()) GimboDialog({ trouble = "" }, t("Sicherung laden", "Restore backup"), { DialogButton("OK") { trouble = "" } }) { Text(trouble, color = MaterialTheme.colorScheme.onSurface, fontSize = 15.sp, lineHeight = 21.sp) }
    Ask(restore.asking || trouble.isNotEmpty())
    CompositionLocalProvider(LocalWide provides wide) {
        if (empty) Welcome(restore.load) else Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
            val nav = WindowInsets.safeBars.asPaddingValues().calculateBottomPadding(); val bottom = if (wide) nav else nav + 66.dp
            Row(Modifier.fillMaxSize()) {
                if (wide) Bar(tab, true, glass) { tab = it; sheet = false }
                Box(Modifier.weight(1f).fillMaxHeight().then(if (wide) Modifier.consumeWindowInsets(WindowInsets.safeBars.only(WindowInsetsSides.Left)) else Modifier)) {
                    when (tab) { "map" -> MapScreen(bottom); "storms" -> StormScreen(bottom); "settings" -> SettingsScreen(bottom); else -> HomeScreen(bottom, { sheet = true }) { tab = "map" } }
                }
            }
            if (!wide) Box(Modifier.align(Alignment.BottomCenter)) { Bar(tab, false, glass) { tab = it; sheet = false } }
            if (sheet) Places({ sheet = false }) { route = true }
            if (route) RouteScreen { route = false }
        }
    }
}

/** Nach dem ersten Ort einmal nach Benachrichtigungen fragen; danach nur noch in den Einstellungen. [wait]: Android zeigt schon eine andere Frage, zwei zugleich gehen nicht. */
@Composable
private fun Ask(wait: Boolean) {
    val ctx = LocalContext.current; val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    // Zwei kleine Listen (rund 3 KB) schon holen: Karte und Stürme sind dann beim Antippen da
    LaunchedEffect(Unit) { if (Demo.clock == 0L) { delay(3000); withContext(Dispatchers.IO) { runCatching { Radar.recent() }; Storms.recall(ctx); Storms.refresh(ctx) } } }
    LaunchedEffect(Store.places.value.isEmpty(), wait) { if (!wait && Build.VERSION.SDK_INT >= 33 && Store.places.value.isNotEmpty() && Demo.clock == 0L && !Notes.allowed(ctx) && !Store.prefs.getBoolean("askedNotes", false)) { delay(2500); Store.prefs.edit().putBoolean("askedNotes", true).apply(); ask.launch(Manifest.permission.POST_NOTIFICATIONS) } }
}

@Composable
private fun Bar(tab: String, side: Boolean, glass: Boolean, go: (String) -> Unit) {
    val c = MaterialTheme.colorScheme; val dark = glass; val bg = if (dark) Color(0xFF061620) else c.surface; val ink = if (dark) Color.White else c.onSurface
    val items = @Composable { mod: Modifier -> for ((k, icon, name) in listOf(Triple("home", Icons.Rounded.WbTwilight, t("Heute", "Today")), Triple("map", Icons.Rounded.Map, t("Karte", "Map")), Triple("storms", Icons.Rounded.Cyclone, t("Stürme", "Storms")), Triple("settings", Icons.Rounded.Tune, t("Einstellungen", "Settings"))))
        Column(mod.clip(RoundedCornerShape(16.dp)).selectable(tab == k, role = Role.Tab) { go(k) }.padding(vertical = 6.dp), Arrangement.Center, Alignment.CenterHorizontally) {
            Box(Modifier.clip(CircleShape).background(if (tab == k) ink.copy(alpha = .14f) else Color.Transparent).padding(horizontal = 18.dp, vertical = 3.dp)) { Icon(icon, null, tint = if (tab == k) ink else ink.copy(alpha = .66f), modifier = Modifier.size(24.dp)) }
            // Beschriftung wächst nur wenig mit, sonst bricht „Einstellungen“ auf kleinen Handys; die Zeilenhöhe ebenso, sonst fehlen unten die Unterlängen
            val scale = LocalDensity.current.fontScale; val grow = scale.coerceAtMost(1.1f) / scale; Text(name, color = if (tab == k) ink else ink.copy(alpha = .75f), fontSize = (12 * grow).sp, lineHeight = (24 * grow).sp, letterSpacing = 0.sp, maxLines = 1, softWrap = false, fontWeight = if (tab == k) FontWeight.SemiBold else FontWeight.Medium)
        } }
    if (side) Column(Modifier.fillMaxHeight().background(bg).windowInsetsPadding(WindowInsets.safeBars.only(WindowInsetsSides.Left + WindowInsetsSides.Vertical)).width(96.dp).padding(horizontal = 6.dp).verticalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp, Alignment.CenterVertically)) { items(Modifier.fillMaxWidth()) }
    else Row(Modifier.fillMaxWidth().background(bg).windowInsetsPadding(WindowInsets.safeBars.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal)).height(66.dp).padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) { items(Modifier.weight(1f)) }
}

/** Standort abfragen und als Ort ablegen. */
@Composable
private fun rememberLocate(done: () -> Unit): Pair<Boolean, () -> Unit> {
    val ctx = LocalContext.current; var busy by remember { mutableStateOf(false) }; var none by remember { mutableStateOf(false) }
    // Kommt der Standort erst, wenn schon ein anderer Ort gewählt oder die Suche zu ist, zählt er nicht mehr
    val gone = remember { java.util.concurrent.atomic.AtomicBoolean() }; DisposableEffect(Unit) { gone.set(false); onDispose { gone.set(true) } }
    fun find() { busy = true; Locate.find(ctx) { l -> if (gone.get()) return@find; if (l == null) { busy = false; none = true } else thread { val p = Locate.place(ctx, l); (ctx as ComponentActivity).runOnUiThread { if (!gone.get()) { busy = false; Store.add(p); done() } } } } }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { if (it) find() else none = true }
    if (none) GimboDialog({ none = false }, t("Kein Standort", "No location"), { DialogButton("OK") { none = false } }) { Text(if (Locate.allowed(ctx)) t("Android hat gerade keinen Standort. Ist er in den Schnelleinstellungen eingeschaltet?", "Android has no location right now. Is it turned on in quick settings?") else t("Ohne die Erlaubnis geht es auch: Such deinen Ort einfach nach Namen.", "It works without permission too: just search for your place by name."), color = MaterialTheme.colorScheme.onSurface, fontSize = 15.sp, lineHeight = 21.sp) }
    return busy to { if (Locate.allowed(ctx)) find() else ask.launch(Manifest.permission.ACCESS_COARSE_LOCATION) }
}

@Composable
private fun Welcome(restore: () -> Unit) {
    val hour = java.time.LocalTime.now().let { it.hour + it.minute / 60.0 }; val d = LocalDensity.current.density
    BoxWithConstraints(Modifier.fillMaxSize().background(Color(0xFF06222E))) {
        val w = constraints.maxWidth; val h = constraints.maxHeight
        val sky by produceState<android.graphics.Bitmap?>(null, w, h) { value = withContext(Dispatchers.Default) { Sky.bitmap(w, h, d, hour, 6.5, 19.0, Kind.SUN) } }
        sky?.let { androidx.compose.foundation.Image(it.asImageBitmap(), null, Modifier.fillMaxSize()) }
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(0x66000000), Color(0x22000000), Color(0xB3000000)))))
        Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeBars.union(WindowInsets.ime)).padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text("Gimbo Weather", color = Color.White, fontFamily = Jost, fontSize = if (isLow()) 26.sp else 34.sp, modifier = Modifier.padding(top = if (isLow()) 0.dp else 20.dp), textAlign = TextAlign.Center)
            Text(t("Für welchen Ort?", "For which place?"), color = Color.White.copy(alpha = .9f), fontSize = 17.sp, modifier = Modifier.padding(bottom = if (isLow()) 8.dp else 18.dp))
            Column(Modifier.widthIn(max = 560.dp).weight(1f)) { Finder(true, restore = restore) { } }
        }
    }
}

/** Suchfeld mit Treffern und „Mein Standort“. [restore]: darunter auch „Sicherung laden“. */
@Composable
fun Finder(glass: Boolean, /** Statt den Ort zu speichern; dann stehen vor der Suche die gemerkten Orte da. */ pick: ((Place) -> Unit)? = null, restore: (() -> Unit)? = null, done: () -> Unit) {
    val c = MaterialTheme.colorScheme; val ink = if (glass) Color.White else c.onSurface; val panel = if (glass) Color(0xB3061A24) else c.surface
    val field = rememberTextFieldState(); val q = field.text.toString(); var hits by remember { mutableStateOf<List<Place>?>(null) }; var bad by remember { mutableStateOf(false) }
    val (busy, locate) = rememberLocate(done)
    val focus = remember { FocusRequester() }; if (!glass) LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    LaunchedEffect(q) { bad = false; if (q.trim().length < 2) { hits = null; return@LaunchedEffect }; delay(350); val r = withContext(Dispatchers.IO) { runCatching { Net.search(q) }.getOrNull() }; bad = r == null; hits = r.orEmpty() }
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(panel).border(1.dp, ink.copy(alpha = .16f), RoundedCornerShape(20.dp)).padding(start = 16.dp).heightIn(min = 54.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(Ic.Search, null, tint = ink.copy(alpha = .7f))
        Box(Modifier.weight(1f).padding(horizontal = 12.dp, vertical = 14.dp)) { if (q.isEmpty()) Text(t("Ort oder Postleitzahl", "Place or postal code"), color = ink.copy(alpha = .65f), fontSize = 16.sp)
            BasicTextField(field, Modifier.fillMaxWidth().focusRequester(focus).semantics { contentDescription = t("Ort oder Postleitzahl", "Place or postal code") }, inputTransformation = InputTransformation.maxLength(80), textStyle = TextStyle(color = ink, fontSize = 16.sp), lineLimits = TextFieldLineLimits.SingleLine, cursorBrush = SolidColor(ink), keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search)) }
        if (q.isNotEmpty()) Box(Modifier.size(48.dp).clip(CircleShape).clickable { field.clearText() }, Alignment.Center) { Icon(Ic.Close, t("Leeren", "Clear"), tint = ink.copy(alpha = .8f)) }
    }
    val list = hits
    if (list == null && pick != null) LazyColumn(Modifier.padding(top = 10.dp).clip(RoundedCornerShape(20.dp)).background(panel)) { itemsIndexed(Store.places.value) { _, p -> Row(Modifier.fillMaxWidth().clickable { pick(p) }.heightIn(min = 52.dp).padding(horizontal = 18.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) { if (p.gps) Icon(Icons.Rounded.MyLocation, t("Mein Standort", "My location"), tint = c.primary, modifier = Modifier.padding(end = 8.dp).size(16.dp)); Text(p.name, color = ink, fontSize = 16.sp, fontWeight = FontWeight.Medium) } } }
    else if (list == null) Column(Modifier.padding(top = 10.dp).clip(RoundedCornerShape(20.dp)).verticalScroll(rememberScrollState()), Arrangement.spacedBy(3.dp)) {
        @Composable fun entry(icon: androidx.compose.ui.graphics.vector.ImageVector, title: String, text: String, shape: RoundedCornerShape, on: Boolean = true, go: () -> Unit) = Row(Modifier.fillMaxWidth().clip(shape).background(panel).clickable(enabled = on, onClick = go).padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, tint = ink); Column(Modifier.padding(start = 14.dp)) { Text(title, color = ink, fontSize = 16.sp, fontWeight = FontWeight.Medium); Text(text, color = ink.copy(alpha = .75f), fontSize = 13.sp) } }
        entry(Icons.Rounded.MyLocation, if (busy) t("Standort wird gesucht …", "Finding location …") else t("Mein Standort", "My location"), t("Nur ungefähr und nur bei geöffneter App", "Approximate only, and only while the app is open"), if (restore == null) RoundedCornerShape(20.dp) else RoundedCornerShape(20.dp, 20.dp, 6.dp, 6.dp), !busy, locate)
        if (restore != null) entry(Ic.Download, t("Sicherung laden", "Restore backup"), t("Orte und Einstellungen von früher", "Your earlier places and settings"), RoundedCornerShape(6.dp, 6.dp, 20.dp, 20.dp), go = restore)
    }
    else if (list.isEmpty()) Text(if (bad) t("Keine Verbindung", "No connection") else t("Nichts gefunden", "Nothing found"), color = ink, fontSize = 15.sp, modifier = Modifier.padding(16.dp))
    else LazyColumn(Modifier.padding(top = 10.dp).clip(RoundedCornerShape(20.dp)).background(panel)) { itemsIndexed(list) { _, p ->
        Column(Modifier.fillMaxWidth().clickable { if (pick != null) pick(p) else { Store.add(p); field.clearText(); done() } }.padding(horizontal = 18.dp, vertical = 12.dp)) { Text(p.name, color = ink, fontSize = 16.sp, fontWeight = FontWeight.Medium); if (p.region.isNotBlank()) Text(p.region, color = ink.copy(alpha = .75f), fontSize = 13.sp) } } }
}

@Composable
private fun Places(close: () -> Unit, openRoute: () -> Unit) {
    val c = MaterialTheme.colorScheme; var edit by remember { mutableStateOf(false) }; var add by remember { mutableStateOf(false) }; var travel by remember { mutableStateOf(false) }; val u = Units(Store.settings.value)
    BackHandler(add || edit) { add = false; edit = false }
    Column(Modifier.fillMaxSize().background(c.background).clickable(remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, null) { }.windowInsetsPadding(WindowInsets.safeBars.union(WindowInsets.ime)).padding(horizontal = 14.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(Modifier.widthIn(max = 720.dp).fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(48.dp).clip(CircleShape).clickable { if (add) add = false else close() }, Alignment.Center) { Icon(Ic.Back, t("Zurück", "Back"), tint = c.onSurface) }
            Text(if (add) t("Ort hinzufügen", "Add place") else t("Orte", "Places"), color = c.onSurface, fontSize = 24.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f).padding(start = 4.dp))
            if (!add) Box(Modifier.size(48.dp).clip(CircleShape).clickable { edit = !edit }, Alignment.Center) { Icon(if (edit) Ic.Check else Ic.Edit, if (edit) t("Fertig", "Done") else t("Bearbeiten", "Edit"), tint = c.onSurface) }
        }
        Column(Modifier.widthIn(max = 720.dp).weight(1f)) {
            if (add) Finder(false) { add = false; close() } else {
                val list = Store.places.value
                LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) { itemsIndexed(list, key = { _, p -> p.id }) { i, p ->
                    val r = Store.reports[p.id]; val n = r?.forecast?.at(Demo.now()); val big = 22.dp; val k = look()
                    Row(Modifier.animateItem().fillMaxWidth().clip(RoundedCornerShape(if (i == 0) big else 6.dp, if (i == 0) big else 6.dp, if (i == list.size - 1) big else 6.dp, if (i == list.size - 1) big else 6.dp)).background(c.surface).clickable(enabled = !edit) { Store.select(i); close() }.heightIn(min = 66.dp).padding(start = 16.dp, end = 10.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) { Row(verticalAlignment = Alignment.CenterVertically) { if (p.gps) Icon(Icons.Rounded.MyLocation, t("Mein Standort", "My location"), tint = c.primary, modifier = Modifier.padding(end = 6.dp).size(16.dp)); Text(p.name, color = c.onSurface, fontSize = 16.sp, fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis) }
                            Text(if (n != null) kindName(n.code, n.day) else p.region, color = c.onSurfaceVariant, fontSize = 13.sp) }
                        if (edit) { Tool(Icons.Rounded.KeyboardArrowUp, t("${p.name} nach oben", "Move ${p.name} up"), i > 0) { Store.setPlaces(list.toMutableList().also { it.add(i - 1, it.removeAt(i)) }) }; Tool(Icons.Rounded.KeyboardArrowDown, t("${p.name} nach unten", "Move ${p.name} down"), i < list.size - 1) { Store.setPlaces(list.toMutableList().also { it.add(i + 1, it.removeAt(i)) }) }; Tool(Ic.Trash, t("${p.name} entfernen", "Remove ${p.name}"), true) { Store.setPlaces(list - p); if (list.size == 1) close() } }
                        else if (n != null) { Painted("", Modifier.size(34.dp)) { g, w, _ -> Draw.icon(g, Kind.of(n.code), n.day, 0f, 0f, w, k) }; Text(u.temp(n.temp), color = c.onSurface, fontFamily = Jost, fontSize = 30.sp, modifier = Modifier.padding(start = 10.dp, end = 6.dp)) }
                    } } }
                if (list.size > 1) GimboButton(t("Reiseansicht: Orte vergleichen", "Travel view: compare places"), Modifier.fillMaxWidth().padding(top = 12.dp), primary = false) { travel = true }
                GimboButton(t("Routenwetter", "Route weather"), Modifier.fillMaxWidth().padding(top = 12.dp), primary = false, onClick = openRoute)
                GimboButton(t("Ort hinzufügen", "Add place"), Modifier.fillMaxWidth().padding(vertical = 12.dp)) { add = true }
            }
        }
    }
    if (travel) Travel { travel = false }
}
@Composable private fun Tool(i: ImageVector, name: String, on: Boolean, go: () -> Unit) = Box(Modifier.size(46.dp).clip(CircleShape).clickable(enabled = on, onClick = go), Alignment.Center) { Icon(i, name, tint = MaterialTheme.colorScheme.onSurface.copy(alpha = if (on) .85f else .25f)) }
