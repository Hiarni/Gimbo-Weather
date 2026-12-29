package dev.hiarni.gimbo.weather

import androidx.compose.runtime.mutableStateMapOf
import org.json.JSONObject
import java.io.File
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import kotlin.math.sqrt

/** Ein Tag in allen Läufen des Ensembles: Höchst- und Tiefstwerte aufsteigend, [wet] Läufe mit mindestens 0,5 mm. */
class Spread(val time: Long, val max: List<Double>, val min: List<Double>, val wet: Int) {
    val runs get() = max.size
    /** Spanne der mittleren 80 Prozent der Höchstwerte. */
    val width get() = at(max, .9) - at(max, .1)
    companion object {
        /** Wert, unter dem der Anteil [q] liegt. */
        fun at(l: List<Double>, q: Double): Double { if (l.isEmpty()) return Double.NaN; val x = q * (l.size - 1); val i = x.toInt(); return l[i] + (l[minOf(i + 1, l.size - 1)] - l[i]) * (x - i) }
        fun parse(o: JSONObject): List<Spread> {
            val d = o.getJSONObject("daily"); val t = d.getJSONArray("time")
            fun all(k: String) = d.keys().asSequence().filter { it == k || it.startsWith("${k}_member") }.map { d.getJSONArray(it) }.toList()
            val a = all("temperature_2m_max"); val b = all("temperature_2m_min"); val r = all("precipitation_sum")
            return (0 until t.length()).map { i -> fun v(l: List<org.json.JSONArray>) = l.mapNotNull { x -> if (x.isNull(i)) null else x.getDouble(i) }.sorted()
                Spread(t.getLong(i), v(a), v(b), v(r).count { it >= .5 }) }.filter { it.max.size >= 10 && it.min.size >= 10 }
        }
        /** Letzter Tag, bis zu dem die Läufe eng beisammen bleiben; −1, wenn schon der erste offen ist. */
        fun sureUntil(l: List<Spread>): Int = l.indexOfFirst { it.width > 5 }.let { if (it < 0) l.size - 1 else it - 1 }
    }
}

class Sea(val temp: Double, val wave: Double, val dir: Double, val period: Double, val days: List<Pair<Long, Double>>)
class LakeInfo(val key: String, val de: String, val en: String, val lat: Double, val lon: Double, val area: Double) { val name get() = t(de, en) }
class Lake(val info: LakeInfo, val temps: List<Pair<LocalDate, Double>>)
class Water(val sea: Sea?, val lake: Lake?)

/** Was nur beim Ansehen gebraucht wird: Ensemble und Wasser. Höchstens alle drei Stunden geladen, der letzte Stand liegt im Zwischenspeicher. */
object Extra {
    val sure = mutableStateMapOf<String, List<Spread>>()
    val water = mutableStateMapOf<String, Water>()
    fun key(p: Place) = "${p.lat},${p.lon}"

    /** Seen nahe am Ort: je größer der See, desto weiter reicht sein Ufer von der Mitte. */
    fun lake(all: List<LakeInfo>, lat: Double, lon: Double): LakeInfo? { val l = all.map { Triple(it, Storms.km(lat, lon, it.lat, it.lon), 1.6 * sqrt(it.area)) }.filter { it.second - it.third < 9 }
        // Mitten unter mehreren Seen gewinnt nicht einfach der größte: Lauerz liegt am Lauerzersee, nicht am Vierwaldstättersee
        return (l.filter { it.second < it.third }.minByOrNull { it.second - it.third / 2 } ?: l.minByOrNull { it.second - it.third })?.first }
    fun lakes(text: String) = text.lineSequence().mapNotNull { l -> val f = l.split('\t'); if (f.size < 6) null else LakeInfo(f[0], f[1], f[2], f[3].toDouble(), f[4].toDouble(), f[5].toDouble()) }.toList()
    private val known by lazy { runCatching { lakes(Store.app.assets.open("lakes.tsv").bufferedReader().use { it.readText() }) }.getOrDefault(emptyList()) }

    fun parseSea(o: JSONObject, p: Place): Sea? {
        val c = o.optJSONObject("current") ?: return null; val wave = c.num("wave_height"); val temp = c.num("sea_surface_temperature")
        // Der Dienst nimmt das nächste Meer: weiter im Land ist es nicht mehr „am Meer“
        if (wave.isNaN() || Storms.km(p.lat, p.lon, o.getDouble("latitude"), o.getDouble("longitude")) > 25) return null
        val d = o.optJSONObject("daily"); val t = d?.optJSONArray("time"); val w = d?.optJSONArray("wave_height_max")
        return Sea(temp, wave, c.num("wave_direction"), c.num("wave_period"), (0 until (t?.length() ?: 0)).filter { w != null && !w.isNull(it) }.map { t!!.getLong(it) to w!!.getDouble(it) })
    }
    fun parseLake(o: JSONObject, info: LakeInfo): Lake? {
        val t = o.optJSONArray("time") ?: return null; val v = o.optJSONObject("variables")?.optJSONObject("T")?.optJSONArray("data") ?: return null
        return Lake(info, (0 until minOf(t.length(), v.length())).filter { !v.isNull(it) }.map { LocalDate.parse(t.getString(it).take(10)) to v.getDouble(it) }).takeIf { it.temps.isNotEmpty() }
    }

    private val locks = java.util.concurrent.ConcurrentHashMap<String, Any>()
    private fun file(name: String) = File(File(Store.app.cacheDir, "extra").apply { mkdirs() }, name.replace(Regex("[^A-Za-z0-9.-]"), "_") + ".json")
    /** Frisch genug aus der Datei, sonst aus dem Netz; ohne Netz der alte Stand bis zu einem Tag. */
    private fun get(name: String, url: String): JSONObject? = synchronized(locks.getOrPut(name) { Any() }) {
        val f = file(name); val age = nowSec() - f.lastModified() / 1000; val had = if (f.exists()) runCatching { JSONObject(f.readText()) }.getOrNull() else null
        if (had != null && (Demo.clock > 0 || age in 0 until 3 * 3600)) return had; if (Demo.clock > 0) return null
        runCatching { Net.json(url).also { runCatching { f.writeText(it.toString()) } } }.getOrNull() ?: had?.takeIf { age in 0 until 86400 }
    }

    /** Blockiert; nur aus Hintergrund-Threads. Ausgeblendete Karten fragen nichts ab. */
    fun load(p: Place, models: Boolean, wet: Boolean) {
        val k = key(p)
        if (models) get("ens$k", "https://ensemble-api.open-meteo.com/v1/ensemble?latitude=${p.lat}&longitude=${p.lon}&timezone=auto&timeformat=unixtime&forecast_days=15&models=ecmwf_ifs025&daily=temperature_2m_max,temperature_2m_min,precipitation_sum")
            ?.let { o -> runCatching { Spread.parse(o) }.getOrNull() }?.takeIf { it.isNotEmpty() }?.let { sure[k] = it }
        if (!wet) return
        val sea = get("sea$k", "https://marine-api.open-meteo.com/v1/marine?latitude=${p.lat}&longitude=${p.lon}&timezone=auto&timeformat=unixtime&forecast_days=7&current=wave_height,wave_direction,wave_period,sea_surface_temperature&daily=wave_height_max")
            ?.let { o -> runCatching { parseSea(o, p) }.getOrNull() }
        val lake = lake(known, p.lat, p.lon)?.let { i -> val day = DateTimeFormatter.ofPattern("yyyyMMdd"); val now = LocalDate.now(ZoneOffset.UTC)
            get("lake-${i.key}", "https://alplakes-api.eawag.ch/simulations/1d/point/simstrat/${i.key}/${now.minusDays(1).format(day)}0000/${now.plusDays(4).format(day)}0000/1?variables=T&resample=daily")?.let { o -> runCatching { parseLake(o, i) }.getOrNull() } }
        water[k] = Water(sea, lake)
        File(Store.app.cacheDir, "extra").listFiles()?.filter { nowSec() - it.lastModified() / 1000 > 3 * 86400 }?.forEach { it.delete() }
    }
}
