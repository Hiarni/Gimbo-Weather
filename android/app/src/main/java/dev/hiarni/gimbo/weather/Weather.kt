package dev.hiarni.gimbo.weather

import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.Locale
import kotlin.math.roundToInt

/** Wetterart für Symbol, Name und Landschaft. */
enum class Kind(val de: String, val en: String) {
    SUN("Klar", "Clear"), PART("Leicht bewölkt", "Partly cloudy"), CLOUD("Bedeckt", "Overcast"), FOG("Nebel", "Fog"),
    RAIN("Regen", "Rain"), SLEET("Gefrierender Regen", "Freezing rain"), SNOW("Schneefall", "Snow"), STORM("Gewitter", "Thunderstorm");

    companion object {
        /** WMO-Wetterschlüssel. */
        fun of(code: Int) = when (code) {
            0 -> SUN
            1, 2 -> PART
            3 -> CLOUD
            in 4..49 -> FOG
            56, 57, 66, 67 -> SLEET
            in 50..69, in 80..82 -> RAIN
            in 70..79, 85, 86 -> SNOW
            in 95..99 -> STORM
            else -> CLOUD
        }
    }
}

fun kindName(code: Int, day: Boolean = true): String = when (code) {
    0 -> if (day) t("Klar", "Clear") else t("Klare Nacht", "Clear night")
    1 -> t("Überwiegend klar", "Mostly clear")
    in 51..55 -> t("Nieselregen", "Drizzle")
    65, 82 -> t("Starker Regen", "Heavy rain")
    80, 81 -> t("Regenschauer", "Rain showers")
    75, 86 -> t("Starker Schneefall", "Heavy snow")
    85 -> t("Schneeschauer", "Snow showers")
    96, 99 -> t("Gewitter mit Hagel", "Thunderstorm with hail")
    else -> Kind.of(code).let { t(it.de, it.en) }
}

data class Now(
    val time: Long, val temp: Double, val feels: Double, val humidity: Double, val day: Boolean, val code: Int, val wind: Double, val dir: Double,
    val gust: Double, val pressure: Double, val cloud: Double, val visibility: Double, val dew: Double,
)
data class Hour(
    val time: Long, val temp: Double, val feels: Double, val code: Int, val rain: Double, val chance: Double, val wind: Double, val gust: Double, val dir: Double,
    val humidity: Double, val uv: Double, val day: Boolean, val cloud: Double = Double.NaN,
    /** Berg: Nullgrad- und Schneefallgrenze in m, Schneehöhe in m, Luft in rund 1500 und 3000 m. */
    val zero: Double = Double.NaN, val snowLine: Double = Double.NaN, val depth: Double = Double.NaN, val t850: Double = Double.NaN, val t700: Double = Double.NaN, val w700: Double = Double.NaN,
)
data class Day(
    val time: Long, val code: Int, val max: Double, val min: Double, val rain: Double, val chance: Double, val sunrise: Long, val sunset: Long, val gust: Double,
    val uv: Double, val sun: Double, val snow: Double = Double.NaN,
)
/** Das Wetter am selben Tag vor einem Jahr. */
data class Past(val date: String, val max: Double, val min: Double, val rain: Double, val code: Int)
data class Air(val aqi: Double, val pm10: Double, val pm25: Double, val ozone: Double, val no2: Double, val pollen: List<Pair<String, Double>>, /** Pollenart → Flug je Stunde. */ val flight: Map<String, List<Pair<Long, Double>>> = emptyMap())

fun pollenName(k: String) = when (k) { "alder" -> t("Erle", "Alder"); "birch" -> t("Birke", "Birch"); "grass" -> t("Gräser", "Grass"); "mugwort" -> t("Beifuß", "Mugwort"); "olive" -> "Olive"; else -> "Ragweed" }

/** Zusammenhängender Niederschlag in Viertelstunden. [to] null: hält über die bekannten Stunden hinaus an. */
class Spell(val from: Long, val to: Long?, val snow: Boolean, val peak: Double)

/** Amtliche Warnung. [level] 1 gelb, 2 orange, 3 rot. */
data class Warning(val id: String, val title: String, val level: Int, val from: Long, val to: Long, val text: String, val source: String)

/** [covered] false: für diese Gegend lassen sich amtliche Warnungen nicht auf den Ort genau zuordnen. */
data class Warnings(val list: List<Warning>, val covered: Boolean, val source: String = "", val community: String = "")

/** Ende einer Warnung, zu der der Dienst keines nennt. */
const val OPEN = 4_102_444_800L

/** Prognose eines Orts. Zeiten in Sekunden UTC, [offset] ist die Abweichung der Ortszeit beim Abruf, [zone] kennt auch die nächste Zeitumstellung. */
class Forecast(val now: Now, val hours: List<Hour>, val days: List<Day>, val quarters: List<Pair<Long, Double>>, val offset: Int, val elevation: Double, val zone: ZoneId = ZoneOffset.ofTotalSeconds(offset)) {
    fun off(time: Long): Int = zone.rules.getOffset(Instant.ofEpochSecond(time)).totalSeconds
    /** Ortszeit als Stunde mit Bruchteil, 0 bis 24. */
    fun clock(time: Long): Double = Math.floorMod(time + off(time), 86400L) / 3600.0
    fun date(time: Long): LocalDate = LocalDate.ofEpochDay(Math.floorDiv(time + off(time), 86400L))
    /** Datum eines Tageswerts: Open-Meteo zählt alle Tage ab Mitternacht im Versatz des Abrufs, auch hinter der Zeitumstellung. */
    fun day(time: Long): LocalDate = LocalDate.ofEpochDay(Math.floorDiv(time + offset, 86400L))
    fun hm(time: Long): String = (Math.floorMod(time + off(time), 86400L) / 60).toInt().let(Hours::text)

    /** Auf- und Untergang als Stunden für [arcOf]: 0 bis 0 in der Polarnacht, 0 bis 24 am Polartag. */
    fun sun(d: Day): Pair<Double, Double> = if (d.sunrise == 0L || d.sunset == 0L) 6.0 to 18.0 else if (d.sunset <= d.sunrise) 0.0 to 0.0 else if (d.sunset - d.sunrise >= 86400) 0.0 to 24.0 else clock(d.sunrise) to clock(d.sunset)
    /** Auf- und Untergang als Text; ohne beides ein einziger Eintrag. */
    fun sunText(d: Day): List<String> = if (d.sunrise == 0L || d.sunset == 0L) listOf("–") else when (sun(d)) { 0.0 to 0.0 -> listOf(t("Polarnacht", "Polar night")); 0.0 to 24.0 -> listOf(t("Polartag", "Midnight sun")); else -> listOf(hm(d.sunrise), hm(d.sunset)) }

    fun hourAt(time: Long): Int = hours.indexOfLast { it.time <= time }.coerceAtLeast(0)
    fun today(time: Long): Int = date(time).let { d -> days.indexOfFirst { day(it.time) == d }.coerceAtLeast(0) }

    /** Stand zur Zeit [time]: solange die Messung frisch ist sie selbst, danach die passende Stunde (Widget ohne Netz). */
    fun at(time: Long): Now {
        if (time - now.time in -900..3599 || hours.isEmpty()) return now
        val h = hours[hourAt(time)]
        return now.copy(time = time, temp = h.temp, feels = h.feels, humidity = h.humidity, day = h.day, code = h.code, wind = h.wind, dir = h.dir, gust = h.gust)
    }

    /** Erste Viertelstunde mit Niederschlag in der nächsten Zeit: Beginn oder null. Danach stundenweise bis 24 Stunden. */
    fun nextRain(time: Long): Long? {
        spell(time)?.let { return maxOf(it.from, time) } // dieselben Zeiten wie der Countdown
        val q = quarters.filter { it.first + 900 > time }
        q.firstOrNull { it.second >= 0.1 }?.let { return maxOf(it.first, time) }
        val from = q.lastOrNull()?.let { it.first + 900 } ?: time
        return hours.firstOrNull { it.time + 3600 > from && it.time < time + 86400 && it.rain >= 0.1 }?.let { maxOf(it.time, from) }
    }

    fun rainText(time: Long): String {
        // Manche Modelle melden Regen ohne messbare Menge
        val r = nextRain(time) ?: return if (hours.any { it.time + 3600 > time && it.time < time + 86400 && Kind.of(it.code) >= Kind.RAIN }) (if (hours.none { it.time + 3600 > time && it.time < time + 86400 && Kind.of(it.code).let { k -> k >= Kind.RAIN && k != Kind.SNOW } }) t("Höchstens ein paar Flocken", "A few flakes at most") else t("Höchstens ein paar Tropfen", "A few drops at most")) else t("24 Stunden trocken", "Dry for 24 hours")
        val snow = hours.getOrNull(hourAt(r))?.let { Kind.of(it.code) == Kind.SNOW } == true
        val what = if (snow) t("Schnee", "Snow") else t("Regen", "Rain")
        return if (r - time < 300) {
            val s = spell(time)?.takeIf { it.from <= r }; val dry = if (s != null) s.to else quarters.firstOrNull { it.first > time && it.second < 0.1 }?.first
            if (dry != null) t("$what bis ${hm(dry)}", "$what until ${hm(dry)}") else t("Gerade $what", "$what right now")
        } else if (date(r) != date(time) && clock(r) >= 5) t("$what morgen ab ${hm(r)}", "$what tomorrow from ${hm(r)}") // abends sonst mit heute zu verwechseln
        else t("$what ab ${hm(r)}", "$what from ${hm(r)}")
    }

    /** In den nächsten drei Stunden sicher trocken: dann genügt es, seltener nachzusehen. Fehlt eine Angabe, gilt es nicht als sicher. */
    fun calm(time: Long): Boolean { val end = time + 3 * 3600; val q = quarters.filter { it.first + 900 > time && it.first < end }; val h = hours.filter { it.time + 3600 > time && it.time < end }
        return q.size >= 12 && h.size >= 3 && q.none { it.second > 0 } && h.all { it.rain < .1 && it.chance < 20 && Kind.of(it.code) < Kind.RAIN } }

    /** Laufender oder nächster Niederschlag aus den Viertelstunden. Eine einzelne trockene Viertelstunde unterbricht ihn nicht, ein paar Tropfen zählen nicht. */
    fun spell(time: Long): Spell? {
        val q = quarters.filter { it.first + 900 > time }; var j = 0
        while (true) { val i = (j until q.size).firstOrNull { q[it].second >= .1 } ?: return null
            j = i; while (j < q.size && (q[j].second >= .1 || (j + 1 < q.size && q[j + 1].second >= .1))) j++
            val part = q.subList(i, j); if (q[i].first > time && part.sumOf { it.second } < .2) continue // nur Tropfen: der nächste Abschnitt zählt. Läuft er schon, fehlt der vergangene Teil in der Summe
            return Spell(q[i].first, if (j < q.size) q[j].first else null, hours.getOrNull(hourAt(q[i].first))?.let { Kind.of(it.code) == Kind.SNOW } == true, part.maxOf { it.second }) }
    }

    /** Geltungszeit einer Warnung: läuft sie schon, nur das Ende, sonst auch der Beginn; an anderen Tagen mit Wochentag. */
    fun span(w: Warning, now: Long): String { fun at(s: Long) = (if (date(s) == date(now)) "" else dayName(date(s), date(now)) + " ") + hm(s)
        if (w.to >= OPEN) return if (w.from <= now) t("bis auf Weiteres", "until further notice") else t("ab ${at(w.from)}", "from ${at(w.from)}")
        return if (w.from <= now) t("bis ${at(w.to)}", "until ${at(w.to)}") else t("${at(w.from)} bis ${at(w.to)}", "${at(w.from)} to ${at(w.to)}") }

    companion object {
        fun parse(o: JSONObject): Forecast {
            val c = o.getJSONObject("current"); val h = o.getJSONObject("hourly"); val d = o.getJSONObject("daily")
            fun JSONObject.a(k: String) = Series(optJSONArray(k))
            val now = Now(c.getLong("time"), c.getDouble("temperature_2m"), c.num("apparent_temperature"), c.num("relative_humidity_2m"), c.optInt("is_day", 1) == 1,
                c.optInt("weather_code", 3), c.num("wind_speed_10m"), c.num("wind_direction_10m"), c.num("wind_gusts_10m"), c.num("pressure_msl"), c.num("cloud_cover"),
                c.num("visibility"), c.num("dew_point_2m"))
            val ht = h.getJSONArray("time")
            val T = h.a("temperature_2m"); val F = h.a("apparent_temperature"); val C = h.a("weather_code"); val P = h.a("precipitation"); val Q = h.a("precipitation_probability")
            val W = h.a("wind_speed_10m"); val G = h.a("wind_gusts_10m"); val R = h.a("wind_direction_10m"); val U = h.a("relative_humidity_2m"); val V = h.a("uv_index"); val D = h.a("is_day")
            val N = h.a("cloud_cover"); val Z = h.a("freezing_level_height"); val S = h.a("snowfall_height"); val E = h.a("snow_depth"); val T8 = h.a("temperature_850hPa"); val T7 = h.a("temperature_700hPa"); val W7 = h.a("wind_speed_700hPa")
            // Niederschlag, Böen und Wettersymbol nennt der Dienst unter dem Ende der Stunde, unsere Stunde zählt ab ihrem Beginn: jeweils der nächste Wert
            // Kürzere Modelle liefern am Ende leere Stunden und Tage: weglassen statt 0 Grad zu zeigen
            val hours = (0 until ht.length()).filter { !T[it].isNaN() }.map { i ->
                Hour(ht.getLong(i), T[i], F[i], C.next(i).orInt(3), P.next(i).or(0.0), Q.next(i), W.or0(i), G.next(i).or(0.0), R.or0(i), U[i], V[i], D[i] != 0.0, N[i], Z[i], S[i], E[i], T8[i], T7[i], W7[i])
            }
            val dt = d.getJSONArray("time")
            val dc = d.a("weather_code"); val mx = d.a("temperature_2m_max"); val mn = d.a("temperature_2m_min"); val dp = d.a("precipitation_sum"); val dq = d.a("precipitation_probability_max")
            val sr = d.a("sunrise"); val ss = d.a("sunset"); val dg = d.a("wind_gusts_10m_max"); val du = d.a("uv_index_max"); val sd = d.a("sunshine_duration"); val sf = d.a("snowfall_sum")
            val days = (0 until dt.length()).filter { !mx[it].isNaN() && !mn[it].isNaN() }.map { i ->
                Day(dt.getLong(i), dc[i].orInt(3), mx[i], mn[i], dp.or0(i), dq[i], sr.or0(i).toLong(), ss.or0(i).toLong(), dg.or0(i), du[i], sd[i], sf[i])
            }
            check(hours.isNotEmpty() && days.isNotEmpty()) { "leer" }
            val m = o.optJSONObject("minutely_15")
            val mt = m?.optJSONArray("time"); val mp = m?.a("precipitation")
            val quarters = (0 until (mt?.length() ?: 0)).map { mt!!.getLong(it) - 900 to mp!!.or0(it) } // auch hier nennt der Dienst das Ende
            val off = o.optInt("utc_offset_seconds"); val zone = runCatching { ZoneId.of(o.getString("timezone")) }.getOrDefault(ZoneOffset.ofTotalSeconds(off))
            return Forecast(now, hours, days, quarters, off, o.num("elevation"), zone)
        }

        fun parseAir(o: JSONObject): Air {
            val c = o.getJSONObject("current")
            val pollen = Settings.POLLEN.map { k -> pollenName(k) to c.num("${k}_pollen") }.filter { !it.second.isNaN() }
            val h = o.optJSONObject("hourly"); val time = h?.optJSONArray("time")
            val flight = if (time == null) emptyMap() else Settings.POLLEN.associateWith { k -> val a = Series(h.optJSONArray("${k}_pollen")); (0 until time.length()).filter { !a[it].isNaN() }.map { time.getLong(it) to a[it] } }.filterValues { it.isNotEmpty() }
            return Air(c.num("european_aqi"), c.num("pm10"), c.num("pm2_5"), c.num("ozone"), c.num("nitrogen_dioxide"), pollen, flight)
        }
    }
}

private class Series(private val a: JSONArray?) {
    operator fun get(i: Int): Double = if (a == null || i >= a.length() || a.isNull(i)) Double.NaN else a.optDouble(i)
    fun next(i: Int) = this[i + 1].or(this[i])
    fun or0(i: Int) = this[i].let { if (it.isNaN()) 0.0 else it }
}
private fun Double.orInt(d: Int) = if (isNaN()) d else toInt()
fun JSONObject.num(k: String): Double = if (isNull(k)) Double.NaN else optDouble(k)

/** Lage von Sonne oder Mond auf dem Tagesbogen: Anteil 0 bis 1 und ob Tag ist. */
fun arcOf(hour: Double, rise: Double, set: Double): Pair<Double, Boolean> {
    if (set - rise >= 24) return hour / 24 to true // Polartag
    if (rise == set) return (hour + 12) % 24 / 24 to false // Polarnacht
    val day = if (rise < set) hour > rise && hour < set else hour > rise || hour < set
    fun span(a: Double, b: Double) = ((b - a) % 24 + 24) % 24
    return (if (day) span(rise, hour) / span(rise, set) else span(set, hour) / span(set, rise)).coerceIn(0.0, 1.0) to day
}

/** Mondalter 0 bis 1 (0 Neumond, 0,5 Vollmond), mittlere Umlaufzeit, auf rund einen halben Tag genau. */
fun moonPhase(time: Long): Double = (((time - 947182440L) / 86400.0 / 29.530588853) % 1.0 + 1.0) % 1.0
fun moonName(p: Double) = when {
    p < 0.03 || p > 0.97 -> t("Neumond", "New moon")
    p < 0.22 -> t("Zunehmende Sichel", "Waxing crescent")
    p < 0.28 -> t("Erstes Viertel", "First quarter")
    p < 0.47 -> t("Zunehmender Mond", "Waxing gibbous")
    p < 0.53 -> t("Vollmond", "Full moon")
    p < 0.72 -> t("Abnehmender Mond", "Waning gibbous")
    p < 0.78 -> t("Letztes Viertel", "Last quarter")
    else -> t("Abnehmende Sichel", "Waning crescent")
}

/** Zahlen und Einheiten nach den Einstellungen. */
class Units(private val s: Settings) {
    private fun n(v: Double, digits: Int = 0): String {
        if (v.isNaN()) return "–"
        val f = String.format(if (Locale.getDefault().language == "de") Locale.GERMANY else Locale.US, "%.${digits}f", v)
        // „−0“ gibt es nicht
        return if (f.none { it in '1'..'9' }) f.removePrefix("-") else f.replace('-', '−')
    }
    fun tempValue(c: Double) = if (s.temp == "f") c * 9 / 5 + 32 else c
    fun temp(c: Double) = n(tempValue(c)) + "°"
    /** Wassertemperatur, eine Nachkommastelle. */
    fun water(c: Double) = n(tempValue(c), 1) + "°"
    fun waveValue(m: Double) = n(if (s.wind == "mph") m * 3.28084 else m, 1)
    fun wave(m: Double) = waveValue(m) + if (s.wind == "mph") " ft" else " m"
    fun tempFull(c: Double) = n(tempValue(c), 1) + if (s.temp == "f") " °F" else " °C"
    val windUnit get() = when (s.wind) { "ms" -> "m/s"; "kn" -> t("kn", "kn"); "mph" -> "mph"; "bft" -> "Bft"; else -> "km/h" }
    fun windValue(kmh: Double) = when (s.wind) {
        "ms" -> n(kmh / 3.6)
        "kn" -> n(kmh / 1.852)
        "mph" -> n(kmh / 1.609344)
        "bft" -> if (kmh.isNaN()) "–" else beaufort(kmh).toString()
        else -> n(kmh)
    }
    fun wind(kmh: Double) = windValue(kmh) + " " + windUnit
    fun rain(mm: Double) = if (s.rain == "in") n(mm / 25.4, 2) + " in" else n(mm, if (mm < 10) 1 else 0) + " mm"
    fun pressure(h: Double) = when (s.pressure) { "inhg" -> n(h * 0.02953, 2) + " inHg"; "mmhg" -> n(h * 0.750062) + " mmHg"; else -> n(h) + " hPa" }
    fun percent(v: Double) = n(v) + " %"
    fun distance(m: Double) = if (s.wind == "mph") n(m / 1609.344) + " mi" else n(m / 1000) + " km"
    fun height(m: Double) = if (s.wind == "mph") n((m * 3.28084 / 100).roundToInt() * 100.0) + " ft" else n((m / 10).roundToInt() * 10.0) + " m"
    fun snow(cm: Double) = if (s.rain == "in") n(cm / 2.54, 1) + " in" else n(cm) + " cm"
    fun plain(v: Double, digits: Int = 0) = n(v, digits)
    fun hours(sec: Double) = if (sec.isNaN()) "–" else n(sec / 3600, 1) + " h"
}

fun beaufort(kmh: Double): Int = listOf(1, 6, 12, 20, 29, 39, 50, 62, 75, 89, 103, 118).count { kmh.roundToInt() >= it }
fun compass(deg: Double): String = if (deg.isNaN()) "" else
    (if (Locale.getDefault().language == "de") listOf("N", "NO", "O", "SO", "S", "SW", "W", "NW") else listOf("N", "NE", "E", "SE", "S", "SW", "W", "NW"))[Math.floorMod((deg / 45).roundToInt(), 8)]

/** Sprache für Wochentage und Monate, passend zu [t]: die Texte gibt es nur auf Deutsch und Englisch. */
fun words(): Locale = Locale.getDefault().let { if (it.language == "de" || it.language == "en") it else Locale.ENGLISH }
/** „17.“, englisch „17“. */
fun dayNumber(d: LocalDate) = t("${d.dayOfMonth}.", "${d.dayOfMonth}")
fun dayName(d: LocalDate, today: LocalDate, long: Boolean = false): String = when (d) {
    today -> t("Heute", "Today")
    else -> d.dayOfWeek.getDisplayName(if (long) java.time.format.TextStyle.FULL else java.time.format.TextStyle.SHORT, words()).removeSuffix(".")
}
fun aqiName(v: Double) = when { v.isNaN() -> "–"; v < 20 -> t("Sehr gut", "Good"); v < 40 -> t("Gut", "Fair"); v < 60 -> t("Mäßig", "Moderate"); v < 80 -> t("Schlecht", "Poor"); v < 100 -> t("Sehr schlecht", "Very poor"); else -> t("Extrem schlecht", "Extremely poor") }
fun uvName(v: Double) = when { v.isNaN() -> "–"; v < 3 -> t("Niedrig", "Low"); v < 6 -> t("Mäßig", "Moderate"); v < 8 -> t("Hoch", "High"); v < 11 -> t("Sehr hoch", "Very high"); else -> t("Extrem", "Extreme") }
fun nowSec() = System.currentTimeMillis() / 1000
fun isoSec(s: String?): Long = runCatching { java.time.OffsetDateTime.parse(s).toEpochSecond() }.getOrElse { runCatching { Instant.parse(s).epochSecond }.getOrDefault(0L) }
