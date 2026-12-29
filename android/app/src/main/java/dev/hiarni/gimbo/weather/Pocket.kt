package dev.hiarni.gimbo.weather

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.util.AtomicFile
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.time.ZonedDateTime
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import kotlin.math.cos

/** Karte für unterwegs: Modellvorhersage für 48 Stunden rund um einen Ort, auf Wunsch mit Radar und Satellit. */
object Pocket {
    const val KM = 250
    /** So lange zeigt die Karte ohne Netz das gespeicherte Radar; danach nur noch die Vorhersage. */
    const val RADAR = 2 * 3600L

    /** [at] Stand der Vorhersage. [radarAt] Stand der Bilder, 0 ohne; [radar] die Bilderliste des Dienstes, [dwd] ob die Radarvorhersage dabei ist. */
    class Pack(val name: String, val lat: Double, val lon: Double, val at: Long, val grid: Grid, val radarAt: Long = 0, val radar: String = "", val dwd: Boolean = false) {
        val until get() = grid.times.last()
        val past: List<Frame> by lazy { if (radar.isEmpty()) emptyList() else runCatching { shots(radar) }.getOrDefault(emptyList()) }
        /** Derselbe Ort. Der eigene Standort springt oft um einen Kilometer, bei 250 km Umkreis zählt das nicht. */
        fun of(p: Place) = kotlin.math.abs(lat - p.lat) < .1 && kotlin.math.abs(lon - p.lon) < .15
        /** Zeigt dieser Vorrat an der Stelle [x], [y] mehr als [g], geladen um [at]? */
        fun beats(g: Grid?, at: Long, x: Double, y: Double) = g == null || grid.has(x, y) && (at <= this.at || !g.has(x, y))
        /** Ist der Ort dazu weg? Der eigene Standort darf sich bewegen, unterwegs ist der Vorrat gerade dann nützlich. */
        fun orphan(before: List<Place>, after: List<Place>) = after.none(::of) && (after.none { it.gps } || before.any { !it.gps && of(it) })
        /** Dieselbe Karte mit neuen Bildern. */
        fun with(at: Long, list: String, dwd: Boolean) = Pack(name, lat, lon, this.at, grid, at, list, dwd)
    }

    /** Die Radarbilder der letzten Stunde. */
    private fun shots(list: String) = Radar.parse(org.json.JSONObject(list)).takeLast(7)

    var pack by mutableStateOf<Pack?>(null); private set
    /** Anteil beim Laden, null: es lädt nichts. */
    var busy by mutableStateOf<Float?>(null); private set
    @Volatile private var read = false; private val lock = Any()
    private fun file(c: Context) = AtomicFile(File(c.filesDir, "trip.bin"))

    /** Liest den gespeicherten Stand (blockiert). */
    fun init(c: Context) { if (!read) synchronized(lock) { if (!read) { pack = runCatching { decode(file(c).readFully()) }.getOrNull(); read = true } } }
    private class Full : Exception()
    private fun save(c: Context, p: Pack) { val b = encode(p); val f = file(c); var o: java.io.FileOutputStream? = null; try { o = f.startWrite(); o.write(b); f.finishWrite(o); pack = p } catch (e: java.io.IOException) { o?.let(f::failWrite); throw Full() } }
    fun clear(c: Context) = synchronized(lock) { read = true; file(c).delete(); pack = null }
    /** Ausgeschaltet; wer inzwischen wieder eingeschaltet hat, behält den Vorrat. */
    fun off(c: Context) = synchronized(lock) { if (!Store.settings.value.trip) clear(c) }
    /** Orte geändert: ohne seinen Ort geht auch der Vorrat. */
    fun moved(c: Context, before: List<Place>, after: List<Place>) = synchronized(lock) { init(c); if (pack?.orphan(before, after) == true) clear(c) }
    /** Der Kartenspeicher ist leer: Bilder sind keine mehr da. */
    fun dropRadar(c: Context) = synchronized(lock) { pack?.takeIf { it.radarAt > 0 }?.let { runCatching { save(c, it.with(0, "", false)) } }; Unit }

    private const val VERSION = 1; private val FIELDS = listOf("temp", "rain", "press", "u", "v")
    internal fun encode(p: Pack): ByteArray { require(p.grid.times.size in 2..100 && p.radar.length < 60_000); val b = ByteArrayOutputStream(); DataOutputStream(GZIPOutputStream(b)).use { o ->
        o.writeInt(VERSION); o.writeUTF(p.name); o.writeDouble(p.lat); o.writeDouble(p.lon); o.writeLong(p.at); o.writeLong(p.radarAt); o.writeBoolean(p.dwd); p.radar.toByteArray().let { o.writeInt(it.size); o.write(it) }
        val g = p.grid; for (x in listOf(g.x0, g.y0, g.x1, g.y1)) o.writeDouble(x); o.writeInt(g.times.size); g.times.forEach(o::writeLong)
        for (k in FIELDS) for (a in g.fields.getValue(k)) a.forEach(o::writeFloat) }; return b.toByteArray() }
    internal fun decode(b: ByteArray): Pack = DataInputStream(GZIPInputStream(ByteArrayInputStream(b)).buffered()).use { i ->
        require(i.readInt() == VERSION); val name = i.readUTF(); val lat = i.readDouble(); val lon = i.readDouble(); val at = i.readLong(); val radarAt = i.readLong(); val dwd = i.readBoolean()
        val size = i.readInt(); require(size in 0..200_000); val radar = ByteArray(size).also(i::readFully).toString(Charsets.UTF_8)
        val e = List(4) { i.readDouble() }; val n = i.readInt(); require(n in 2..100); val times = List(n) { i.readLong() }
        Pack(name, lat, lon, at, Grid(e[0], e[1], e[2], e[3], times, FIELDS.associateWith { Array(n) { FloatArray(Grid.N * Grid.N) { i.readFloat() } } }), radarAt, radar, dwd) }

    fun area(u: Units) = u.distance(KM * 1000.0).let { t("$it Umkreis", "$it around") }

    /** Ausschnitt in Mercator: links, oben, rechts, unten. */
    internal fun box(lat: Double, lon: Double): DoubleArray { val h = KM / (40075.0 * cos(Math.toRadians(lat.coerceIn(-80.0, 80.0)))); val x = Mercator.x(lon); val y = Mercator.y(lat); return doubleArrayOf(x - h, (y - h).coerceAtLeast(.0), x + h, (y + h).coerceAtMost(1.0)) }
    /** Alle Kacheln einer Stufe im Ausschnitt. */
    internal fun tiles(b: DoubleArray, z: Int): List<IntArray> { val n = 1 shl z; return ((b[1] * n).toInt()..(b[3] * n).toInt().coerceAtMost(n - 1)).flatMap { y -> (Math.floor(b[0] * n).toInt()..Math.floor(b[2] * n).toInt()).map { x -> intArrayOf(z, Math.floorMod(x, n), y) } } }

    /** Fällig ist einmal je Morgen, ab einer halben Stunde vor dem Aufstehen ([hour]), und bei einem anderen Ort. */
    internal fun due(at: Long, now: ZonedDateTime, hour: Int): Boolean { val m = now.toLocalDate().atTime(hour, 0).atZone(now.zone).minusMinutes(30); val last = if (m.isAfter(now)) m.minusDays(1) else m; return at < last.toEpochSecond() || at > now.toEpochSecond() }

    fun online(c: Context) = c.getSystemService(ConnectivityManager::class.java).let { m -> m.getNetworkCapabilities(m.activeNetwork)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true }

    internal fun may(net: Boolean, metered: Boolean, last: Long, now: Long) = net && !metered && now - last !in 0 until 3300

    /** Im Hintergrund: nur im WLAN und nur, wenn fällig; nach einem Fehlschlag frühestens in einer Stunde wieder. */
    fun auto(c: Context) { val p = Store.places.value.getOrNull(Store.current.value) ?: return; val s = Store.settings.value; init(c)
        if (pack?.takeIf { it.of(p) }?.let { !due(it.at, ZonedDateTime.now(), if (s.night) s.nightTo else 6) } == true) return
        val m = c.getSystemService(ConnectivityManager::class.java); if (!may(m.activeNetwork != null, m.isActiveNetworkMetered, Store.prefs.getLong("tripTry", 0), nowSec())) return
        Store.prefs.edit().putLong("tripTry", nowSec()).apply(); load(c, p, false) }

    /** Lädt die Vorhersage, mit [radar] auch die Bilder (blockiert). Ergebnis: null in Ordnung, sonst der Grund. */
    fun load(c: Context, p: Place, radar: Boolean): String? = synchronized(lock) {
        init(c); if (!Store.settings.value.trip) return null; busy = 0f // eben ausgeschaltet
        try {
            val b = box(p.lat, p.lon); val grid = Grid.load(b[0], b[1], b[2], b[3]); val old = pack?.takeIf { it.of(p) }
            val next = Pack(p.name, p.lat, p.lon, nowSec(), grid, old?.radarAt ?: 0, old?.radar.orEmpty(), old?.dwd ?: false); save(c, next); busy = .06f
            if (!radar) return null
            Tiles.init(c); val now = nowSec(); val list = Net.text("https://api.rainviewer.com/public/weather-maps.json"); val dwd = Radar.dwdCovers(p.lat, p.lon)
            val want = Radar.timeline(shots(list), now, dwd).mapNotNull { it.source }.flatMap { s -> RAIN.flatMap { z -> if (z < s.minZ) emptyList() else tiles(b, z).map { s to it } } } +
                Sources.satellite(now).let { s -> SAT.flatMap { z -> tiles(b, z).map { s to it } } }
            val got = Tiles.save(want) { busy = .06f + .94f * it / want.size }
            // Einzelne Lücken schaden nicht, mit vielen wäre die Karte unterwegs löchrig
            if (got < want.size * .95) return t("Radar nur zum Teil geladen, bitte noch einmal versuchen", "Radar only partly loaded, please try again")
            save(c, next.with(now, list, dwd)); null
        } catch (e: Exception) { if (e is Full) t("Auf dem Handy ist zu wenig Platz", "Not enough space on the phone") else if (e is Net.Http) t("Der Wetterdienst antwortet nicht (${e.code})", "The weather service isn't responding (${e.code})") else t("Keine Verbindung", "No connection") }
        finally { busy = null }
    }
    // Feiner als ein Kilometer löst das Radar nicht auf: Stufe 6 mit 512 Punkten genügt
    val RAIN = 5..6; val SAT = 5..7
}
