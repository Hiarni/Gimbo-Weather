package dev.hiarni.gimbo.weather

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.util.AtomicFile
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/** Alles zu einem Ort, zuletzt geladen um [loaded] (Sekunden), die Warnungen um [warned]. [flash] Abstand des nächsten Blitzes in km, −1 keiner, null unbekannt. */
class Report(val forecast: Forecast, val air: Air?, val warnings: Warnings?, val loaded: Long, val year: Past? = null, val flash: Double? = null, val lat: Double = Double.NaN, val lon: Double = Double.NaN, val warned: Long = loaded) {
    /** Genau für diesen Punkt geladen. „Mein Standort“ behält seine Kennung an jedem Ort, sie allein genügt nicht. */
    fun of(p: Place) = lat == p.lat && lon == p.lon
    /** Noch dieselbe Gegend (rund 5 km): taugt, bis der neue Stand da ist. */
    fun near(p: Place) = kotlin.math.abs(lat - p.lat) < .05 && kotlin.math.abs(lon - p.lon) < .07
}

/** Zustand der App: Einstellungen, Orte, geladenes Wetter. Dateien werden unteilbar geschrieben. */
object Store {
    lateinit var app: Context private set
    val settings = mutableStateOf(Settings())
    val places = mutableStateOf(listOf<Place>())
    val current = mutableStateOf(0)
    val reports = mutableStateMapOf<String, Report>()
    /** Orte, deren letzter Abruf fehlschlug, mit Grund. */
    val errors = mutableStateMapOf<String, String>()
    val loading = mutableStateMapOf<String, Boolean>()

    private val io: ExecutorService = Executors.newSingleThreadExecutor()
    private val net: ExecutorService = Executors.newCachedThreadPool() // höchstens fünf je ladendem Ort; feste Plätze würde eine hängende Quelle allen wegnehmen
    private val locks = ConcurrentHashMap<String, Any>()
    @Volatile private var ready = false

    val prefs get() = app.getSharedPreferences("weather", Context.MODE_PRIVATE)

    fun init(ctx: Context) { Hours.read(ctx); if (!ready) start(ctx) }
    @Synchronized private fun start(ctx: Context) {
        if (ready) return
        app = ctx.applicationContext
        runCatching { settings.value = Settings.of(JSONObject(read("settings.json"))) }
        runCatching { places.value = Place.list(JSONArray(read("places.json"))) }
        Tiles.shown = prefs.getLong("satShown", 0)
        current.value = prefs.getInt("current", 0).coerceIn(0, maxOf(0, places.value.size - 1))
        // Nur der gezeigte Ort sofort, die anderen nebenbei: hält den Start kurz
        val list = places.value; list.getOrNull(current.value)?.let { p -> cached(p)?.let { reports[p.id] = it } }
        io.execute { for (p in list) if (reports[p.id] == null) cached(p)?.let { r -> synchronized(locks.getOrPut(p.id) { Any() }) { if (reports[p.id] == null && places.value.any { it.id == p.id }) reports[p.id] = r } } }
        ready = true
    }

    private fun file(name: String) = File(app.filesDir, name)
    private fun read(name: String) = AtomicFile(file(name)).readFully().toString(Charsets.UTF_8)
    private val unsaved = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private fun write(name: String, text: String) {
        val f = AtomicFile(file(name)); val b = text.toByteArray(); var out: java.io.FileOutputStream? = null
        try { out = f.startWrite(); out.write(b); f.finishWrite(out); if (file(name).length() == b.size.toLong()) unsaved -= name else unsaved += name } catch (e: Exception) { f.failWrite(out); unsaved += name }
    }
    /** Liegen Orte und Einstellungen auf dem Gerät? Wartet auf laufende Schreibvorgänge; nicht im Oberflächen-Thread aufrufen. */
    fun saved(): Boolean = io.submit(java.util.concurrent.Callable { unsaved.isEmpty() }).get()
    /** Was wegen vollem Speicher nicht geschrieben wurde, noch einmal versuchen: Vielleicht hat der Benutzer inzwischen Platz geschaffen. */
    fun catchUp() { if (unsaved.isNotEmpty()) io.execute { if ("settings.json" in unsaved) write("settings.json", settings.value.json().toString()); if ("places.json" in unsaved) write("places.json", JSONArray(places.value.map { it.json() }).toString()) } }

    fun update(f: (Settings) -> Settings) {
        val before = settings.value; val s = f(before)
        if (s == before) return
        settings.value = s
        io.execute { write("settings.json", s.json().toString()) }
        if (s.model != before.model) refreshAll(true)
        if (s.every != before.every) Jobs.schedule(app)
        if (before.notifyShower && !s.notifyShower) Shower.clear(app)
        if (before.trip && !s.trip) kotlin.concurrent.thread { Pocket.off(app) }
        if (s.temp != before.temp || s.wind != before.wind || s.rain != before.rain) Widgets.updateAll(app)
    }

    private val swap = Any() // Ortswechsel und Ablegen eines Abrufs nie zugleich
    fun setPlaces(list: List<Place>) {
        val before = places.value; val keep = before.getOrNull(current.value)?.id
        synchronized(swap) { places.value = list
            for ((id, r) in reports.toMap()) if (list.none { it.id == id && r.near(it) }) { reports.remove(id); errors.remove(id) } }
        // Gemeldete Warnungen gehören zum alten Punkt: Hinweise weg, Merkstand leer
        for (p in before) if (list.none { it.id == p.id && Math.abs(it.lat - p.lat) < .05 && Math.abs(it.lon - p.lon) < .07 }) Notes.forget(app, p.id)
        select(list.indexOfFirst { it.id == keep }.coerceAtLeast(0))
        // Nachgerückt auf dieselbe Nummer: select() merkt davon nichts
        list.getOrNull(current.value)?.takeIf { keep != null && it.id != keep }?.let { refresh(it) }
        if (settings.value.trip) kotlin.concurrent.thread { Pocket.moved(app, before, list) }
        val text = JSONArray(list.map { it.json() }).toString()
        io.execute { write("places.json", text); val ids = list.map { cacheFile(it).name }; File(app.filesDir, "cache").listFiles()?.filter { it.name !in ids }?.forEach { it.delete() } }
        Widgets.updateAll(app)
    }

    fun select(i: Int) {
        val before = current.value; current.value = i.coerceIn(0, maxOf(0, places.value.size - 1))
        if (current.value != before) { Widgets.updateAll(app); places.value.getOrNull(current.value)?.let { refresh(it) } } // Widgets ohne festen Ort folgen
        Shower.follow(app)
        prefs.edit().putInt("current", current.value).apply()
    }

    const val MAX = 30
    fun add(p: Place) {
        val at = places.value.indexOfFirst { it.id == p.id || (it.gps && p.gps) }
        if (at >= 0) { setPlaces(places.value.toMutableList().also { it[at] = p }); select(at) }
        else if (places.value.size < MAX) { setPlaces(if (p.gps) listOf(p) + places.value else places.value + p); select(places.value.indexOf(p)) }
        else { android.widget.Toast.makeText(app, t("Mehr als $MAX Orte gehen nicht. Entferne zuerst einen.", "$MAX places is the limit. Remove one first."), android.widget.Toast.LENGTH_LONG).show(); return }
        refresh(p, true)
        Jobs.schedule(app)
    }

    // Wetter

    private fun cacheFile(p: Place) = File(File(app.filesDir, "cache").apply { mkdirs() }, p.id.hashCode().toUInt().toString(16) + ".json")

    private fun build(o: JSONObject): Report {
        val f = Forecast.parse(o.getJSONObject("fc"))
        val near = o.optJSONArray("near")?.let { a -> (0 until a.length()).map { a.getJSONArray(it).let { x -> x.getLong(0) to x.getDouble(1) } } }
        val fc = if (near.isNullOrEmpty()) f else Forecast(f.now, f.hours, f.days, near + f.quarters.filter { it.first >= near.last().first + 900 }, f.offset, f.elevation, f.zone)
        return Report(fc, runCatching { Forecast.parseAir(o.getJSONObject("air")) }.getOrNull(), o.optJSONObject("warn")?.let(::warningsOf), o.getLong("at"),
            o.optJSONObject("year")?.let { Past(it.optString("date"), it.optDouble("max"), it.optDouble("min"), it.optDouble("rain"), it.optInt("code")) }, if (o.has("flash")) o.getDouble("flash") else null,
            o.optDouble("lat"), o.optDouble("lon"), o.optLong("warned", o.getLong("at")))
    }

    fun warningsJson(w: Warnings): JSONObject = JSONObject().put("covered", w.covered).put("source", w.source).put("community", w.community)
        .put("list", JSONArray(w.list.map { JSONObject().put("id", it.id).put("title", it.title).put("level", it.level).put("from", it.from).put("to", it.to).put("text", it.text).put("source", it.source) }))
    fun warningsOf(o: JSONObject) = Warnings(o.optJSONArray("list").objects().map {
        Warning(it.optString("id"), it.optString("title"), it.optInt("level", 1), it.optLong("from"), it.optLong("to"), it.optString("text"), it.optString("source")) },
        o.optBoolean("covered"), o.optString("source"), o.optString("community"))

    fun cached(p: Place): Report? = runCatching { build(JSONObject(cacheFile(p).readText())) }.getOrNull()?.takeIf { it.near(p) }
    /** Der Ort ist inzwischen woanders (Standort): dieser Abruf hat sich erledigt. */
    private fun moved(p: Place) = places.value.any { it.id == p.id && (it.lat != p.lat || it.lon != p.lon) }

    /** Lädt einen Ort (blockiert). Jünger als [young] Sekunden: nichts tun. Scheitern nur die Nebenquellen, bleibt deren letzter Stand. */
    fun load(p: Place, force: Boolean = false, young: Int = 600): Report? = synchronized(locks.getOrPut(p.id) { Any() }) {
        if (moved(p)) return null
        val old = reports[p.id]?.takeIf { it.near(p) } ?: cached(p)
        val age = nowSec() - (old?.loaded ?: 0)
        if (old != null && old.of(p) && (Demo.clock > 0 || age in 0 until if (force) 20 else young)) return old
        loading[p.id] = true
        try {
            val o = JSONObject().put("at", nowSec()).put("lat", p.lat).put("lon", p.lon)
            // Luft und Pollen rechnet der Dienst nur stündlich neu: ein junger Stand genügt, außer beim Ziehen
            val had = if (force || old?.of(p) != true) null else runCatching { JSONObject(cacheFile(p).readText()) }.getOrNull()?.takeIf { nowSec() - it.optLong("airAt") in 0 until 2700 && it.has("air") }
            val air = if (had != null) java.util.concurrent.CompletableFuture.completedFuture<JSONObject?>(had.getJSONObject("air")) else net.submit<JSONObject?> { runCatching { Net.json(Net.airUrl(p)) }.getOrNull() }
            val warn = net.submit<Warnings?> { runCatching { Net.warnings(p) }.getOrNull() }
            val flash = net.submit<Double?> { runCatching { Net.flash(p) }.getOrNull() }
            // Der Rückblick ändert sich nur einmal am Tag
            val today = java.time.LocalDate.now(); val year = old?.year?.takeIf { it.date == today.minusYears(1).toString() }?.let { java.util.concurrent.CompletableFuture.completedFuture<Past?>(it) } ?: net.submit<Past?> { runCatching { Net.yearAgo(p, today) }.getOrNull() }
            val near = net.submit<List<Pair<Long, Double>>?> { Net.nowcast(p) }
            o.put("fc", Net.json(Net.forecastUrl(p, settings.value.model)))
            // Bleibt eine Nebenquelle hängen, die Vorhersage schon zeigen und den Rest nachtragen
            val until = System.nanoTime() + if (old == null) 300_000_000L else 3_000_000_000L // noch nichts zu sehen: nicht warten
            if (listOf(air, warn, near, flash, year).any { f -> runCatching { f.get(maxOf(0, until - System.nanoTime()), java.util.concurrent.TimeUnit.NANOSECONDS) }.isFailure }) {
                val early = keep(JSONObject(o.toString()), p, old); old?.year?.takeIf { it.date == today.minusYears(1).toString() }?.let { early.put("year", yearJson(it)) }
                synchronized(swap) { if (moved(p)) return null; if (places.value.any { it.id == p.id }) reports[p.id] = build(early) }
            }
            air.get()?.let { o.put("air", it).put("airAt", had?.optLong("airAt") ?: nowSec()) }
            warn.get()?.let { o.put("warn", warningsJson(it)).put("warned", nowSec()) }
            keep(o, p, old)
            near.get()?.let { o.put("near", JSONArray(it.map { (a, b) -> JSONArray().put(a).put(b) })) }
            flash.get()?.let { o.put("flash", it) }
            year.get()?.let { o.put("year", yearJson(it)) }
            val r = build(o)
            synchronized(swap) { if (moved(p)) return null
                runCatching { cacheFile(p).writeText(o.toString()) }
                if (places.value.any { it.id == p.id }) reports[p.id] = r
                errors.remove(p.id) }
            r
        } catch (e: Exception) {
            if (moved(p)) return null
            errors[p.id] = if (e is Net.Http) t("Der Wetterdienst antwortet nicht (${e.code})", "The weather service isn't responding (${e.code})") else t("Keine Verbindung", "No connection")
            old
        } finally { loading.remove(p.id) }
    }

    private fun yearJson(y: Past) = JSONObject().put("date", y.date).put("max", y.max).put("min", y.min).put("rain", y.rain).put("code", y.code)
    /** Füllt Lücken aus dem letzten Stand: Luftwerte bis sechs, Warnungen bis drei Stunden alt, danach lieber keine. */
    private fun keep(o: JSONObject, p: Place, old: Report?): JSONObject { if (old == null) return o
        if (!o.has("air")) runCatching { JSONObject(cacheFile(p).readText()) }.getOrNull()?.let { b -> if (nowSec() - b.optLong("airAt") < 6 * 3600) b.optJSONObject("air")?.let { o.put("air", it).put("airAt", b.optLong("airAt")) } }
        if (!o.has("warn") && stillGood(old.warned, nowSec())) old.warnings?.let { o.put("warn", warningsJson(it)).put("warned", old.warned) }
        return o }

    /** Alte Warnungen gelten höchstens drei Stunden weiter, gemessen an ihrem eigenen Abruf. */
    internal fun stillGood(warned: Long, now: Long) = now - warned in 0 until 3 * 3600

    private val ui = Executors.newFixedThreadPool(3)
    fun refresh(p: Place, force: Boolean = false, young: Int = 600) = ui.execute { load(p, force, young)?.let { r -> if (places.value.getOrNull(current.value)?.id == p.id && nowSec() - r.loaded < 3600) runCatching { Shower.check(app, p, r.forecast) } }; Widgets.updateAll(app) }
    /** Beim Öffnen zuerst der gezeigte Ort; die anderen dürfen so alt sein wie eingestellt und laden nach, sobald man zu ihnen blättert. */
    fun refreshAll(force: Boolean = false) = places.value.getOrNull(current.value).let { c -> places.value.sortedBy { it != c }.forEach { p -> refresh(p, force, if (p == c) 600 else settings.value.every * 60) } }.also { ui.execute { loadKp(); Widgets.updateAll(app) } }

    /** Kp-Vorhersage für Polarlichter, weltweit gleich, höchstens alle drei Stunden geladen. */
    val kp = mutableStateOf<List<Pair<Long, Double>>>(emptyList()); @Volatile private var kpAt = 0L; private val kpLock = Any() // eigene Sperre: sonst wartet init() auf das Netz
    fun loadKp() = synchronized(kpLock) { if (nowSec() - kpAt !in 0 until 3 * 3600) runCatching { Net.kp() }.getOrNull()?.takeIf { it.isNotEmpty() }?.let { kp.value = it; kpAt = nowSec() } }

    // Sicherung

    fun backup(): String = JSONObject().put("app", "Gimbo Weather").put("version", BuildConfig.VERSION_NAME)
        .put("settings", settings.value.json().apply { remove("backupUri"); remove("photo") }).put("places", JSONArray(places.value.map { it.json() })).toString(2)

    /** Liest eine Sicherung; wirft bei fremden Dateien. Ordner und eigenes Foto gelten nur auf diesem Gerät. */
    fun restore(text: String) {
        val o = JSONObject(text)
        require(o.optString("app") == "Gimbo Weather")
        val p = Place.list(o.getJSONArray("places"))
        update { Settings.of(o.getJSONObject("settings")).copy(backupUri = it.backupUri, photo = it.photo) }
        setPlaces(p); refreshAll(true); Jobs.schedule(app)
    }

    fun isBackup(text: String) = runCatching { JSONObject(text).run { optString("app") == "Gimbo Weather" && has("places") } }.getOrDefault(false)

    private const val NOW = "Gimbo-Weather-Sicherung.json"; private const val BEFORE = "Gimbo-Weather-Sicherung-vorher.json"

    /** Dateien direkt in einem vom Benutzer gewählten Ordner. */
    private class Folder(uri: String) {
        val tree: Uri = Uri.parse(uri); val r = app.contentResolver; val root = DocumentsContract.getTreeDocumentId(tree)!!
        val docs = mutableMapOf<String, Uri>().also { m -> r.query(DocumentsContract.buildChildDocumentsUriUsingTree(tree, root), arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)!!
            .use { c -> while (c.moveToNext()) m[c.getString(1)] = DocumentsContract.buildDocumentUriUsingTree(tree, c.getString(0)) } }
        fun read(name: String): String? = docs[name]?.let { d -> r.openInputStream(d)!!.use { it.readUpTo(1_000_000) }.toString(Charsets.UTF_8) }
        fun write(name: String, text: String) { val d = docs.getOrPut(name) { DocumentsContract.createDocument(r, DocumentsContract.buildDocumentUriUsingTree(tree, root), "application/json", name)!! }
            r.openOutputStream(d, "wt")!!.use { it.write(text.toByteArray()) }; check(read(name) == text) }
    }

    /** Sicherung, die in diesem Ordner schon liegt. Wirft, wenn er sich nicht lesen lässt. */
    fun backupIn(uri: String): String? = Folder(uri).let { f -> listOf(NOW, BEFORE).firstNotNullOfOrNull { n -> f.read(n)?.takeIf(::isBackup) } }

    /** Fehlt in [text] mehr als die Hälfte der Orte aus [had]? Dann war es vielleicht ein Versehen. */
    internal fun lost(had: String, text: String): Boolean {
        fun ids(x: String) = Place.list(JSONObject(x).getJSONArray("places")).map { it.id }.toSet()
        val a = ids(had); return a.size > 1 && (a intersect ids(text)).size * 2 < a.size }

    /** Schreibt [text] als neue Sicherung. Die vorige bleibt als zweite Datei; dauerhaft unter eigenem Namen bleibt eine beim Einschalten ersetzte und eine, aus der die meisten Orte verschwunden sind.
     *  [mine]: hat dieses Gerät die Datei geschrieben? Sichern zwei in denselben Ordner, zählt nur der eigene vorige Stand, der dann oft in der zweiten Datei liegt. */
    internal fun rotate(text: String, replaced: String?, day: String, read: (String) -> String?, mine: (String) -> Boolean = { true }, write: (String, String) -> Unit) {
        if (replaced != null) write("Gimbo-Weather-Sicherung-ersetzt-$day.json", replaced)
        val had = read(NOW); if (had != null && had != text && had != replaced && isBackup(had)) {
            val own = if (mine(had)) had else read(BEFORE)?.takeIf { isBackup(it) && mine(it) }
            if (own != null && runCatching { lost(own, text) }.getOrDefault(false)) write("Gimbo-Weather-Sicherung-ersetzt-$day.json", own)
            write(BEFORE, had) }
        write(NOW, text)
    }

    private fun mark(text: String) = "${text.length}:${text.hashCode()}"

    /** Tägliche Kopie in den gewählten Ordner; true, wenn geschrieben und nachgelesen. */
    @Synchronized fun backupToFolder(replaced: String? = null): Boolean {
        val ok = runCatching { val f = Folder(settings.value.backupUri.ifBlank { return false }); val text = backup(); val last = prefs.getString("backupMark", null)
            rotate(text, replaced, java.time.LocalDateTime.now().format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd-HHmm")), f::read, { last == null || mark(it) == last }, f::write); prefs.edit().putString("backupMark", mark(text)).apply() }.isSuccess
        prefs.edit().putBoolean("backupFailed", !ok).apply { if (ok) putLong("backupAt", nowSec()) }.apply()
        return ok
    }

    /** Eigenes Foto, auf Bildschirmgröße verkleinert in der App abgelegt. */
    val photoFile get() = File(app.filesDir, "photo.jpg")
}
