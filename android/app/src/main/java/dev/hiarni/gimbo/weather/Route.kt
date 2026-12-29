package dev.hiarni.gimbo.weather

import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import kotlin.math.ceil

/** Was auf der Straße stört, das Schlimmste zuletzt. */
enum class Danger(val de: String, val en: String, val color: Int) {
    NONE("Trocken", "Dry", 0xFF5FCF8C.toInt()), RAIN("Regen", "Rain", 0xFF4FB3EA.toInt()), WIND("Sturmböen", "Strong gusts", 0xFFF4D35E.toInt()), FOG("Nebel", "Fog", 0xFFB9C7CF.toInt()),
    HEAVY("Starker Regen", "Heavy rain", 0xFF2A6FD6.toInt()), SNOW("Schneefall", "Snowfall", 0xFFC9A6FF.toInt()), STORM("Gewitter", "Thunderstorm", 0xFFFF9A2E.toInt()), ICE("Glatteis möglich", "Ice possible", 0xFFE5484D.toInt());
    val title get() = t(de, en)
}

/** Wetter ab [time] für eine Stunde; [off] ist die Abweichung der Ortszeit an dieser Stelle. */
class RoadHour(val time: Long, val temp: Double, val code: Int, val day: Boolean, val rain: Double, val gust: Double, val sight: Double, val ground: Double, val off: Int = 0) {
    val danger: Danger get() { val k = Kind.of(code); val wet = rain >= .1
        return when {
            k == Kind.SLEET || (wet && k != Kind.SNOW && (temp <= .5 || ground <= 0)) -> Danger.ICE
            k == Kind.STORM -> Danger.STORM
            k == Kind.SNOW && wet -> Danger.SNOW
            rain >= 2.5 -> Danger.HEAVY
            sight < 1000 || k == Kind.FOG -> Danger.FOG // Symbol und Sichtweite können aus verschiedenen Modellen stammen
            gust >= 65 -> Danger.WIND
            wet -> Danger.RAIN
            else -> Danger.NONE
        } }
}

/** Strecke mit Linie (Breite, Länge) und Stellen in gleichen Abständen, zu denen es Wetter gibt. */
class Route(val meters: Double, val seconds: Double, val line: List<Pair<Double, Double>>) {
    /** Anteil der Strecke bis zu jedem Punkt der Linie. */
    val parts: DoubleArray by lazy { val d = DoubleArray(line.size); for (i in 1 until line.size) d[i] = d[i - 1] + Storms.km(line[i - 1].first, line[i - 1].second, line[i].first, line[i].second); val all = d.last().coerceAtLeast(1e-9); DoubleArray(d.size) { d[it] / all } }
    fun at(q: Double): Pair<Double, Double> { val i = parts.indexOfFirst { it >= q }.coerceAtLeast(1).coerceAtMost(line.size - 1); val a = parts[i - 1]; val b = parts[i]; val u = if (b > a) ((q - a) / (b - a)).coerceIn(0.0, 1.0) else 0.0
        return line[i - 1].first + (line[i].first - line[i - 1].first) * u to line[i - 1].second + (line[i].second - line[i - 1].second) * u }
    /** Alle 20 Minuten eine Stelle, höchstens 24 Abschnitte. */
    val stops: List<Double> by lazy { val n = ceil(seconds / 1200).toInt().coerceIn(2, 24); (0..n).map { it / n.toDouble() } }

    companion object {
        fun parse(o: JSONObject): Route { val r = o.getJSONArray("routes").getJSONObject(0); val l = decode(r.getString("geometry")); check(l.size >= 2)
            return Route(r.getDouble("distance"), r.getDouble("duration"), thin(l, 900)) }
        /** Kodierte Linie mit fünf Nachkommastellen. */
        fun decode(s: String): List<Pair<Double, Double>> { val out = ArrayList<Pair<Double, Double>>(); var i = 0; var a = 0; var b = 0
            fun next(): Int { var r = 0; var shift = 0; while (true) { val c = s[i++].code - 63; r = r or ((c and 31) shl shift); shift += 5; if (c < 32) break }; return if (r and 1 == 1) (r shr 1).inv() else r shr 1 }
            while (i < s.length) { a += next(); b += next(); out += a / 1e5 to b / 1e5 }
            return out }
        private fun thin(l: List<Pair<Double, Double>>, max: Int) = if (l.size <= max) l else (0 until max).map { l[(it * (l.size - 1L) / (max - 1)).toInt()] }

        /** Strecke mit dem Auto; Koordinaten wie überall auf rund 1 km gerundet. */
        fun load(a: Place, b: Place): Route = parse(Net.json("https://routing.openstreetmap.de/routed-car/route/v1/driving/${a.lon},${a.lat};${b.lon},${b.lat}?overview=full&geometries=polyline"))
        fun weather(r: Route): List<List<RoadHour>> { val p = r.stops.map(r::at)
            val s = Net.text("https://api.open-meteo.com/v1/forecast?latitude=${p.joinToString(",") { "%.2f".format(java.util.Locale.ROOT, it.first) }}&longitude=${p.joinToString(",") { "%.2f".format(java.util.Locale.ROOT, it.second) }}" +
                "&timeformat=unixtime&timezone=auto&forecast_days=${days(r.seconds)}&hourly=temperature_2m,weather_code,is_day,precipitation,wind_gusts_10m,visibility,soil_temperature_0cm")
            return hours(JSONArray(s)).also { check(it.size == p.size && it.all { h -> h.isNotEmpty() }) } }
        /** So viele Tage Vorhersage braucht eine Fahrt, die bis zu zwei Tage später beginnt. */
        fun days(seconds: Double) = ((seconds / 86400).toInt() + 4).coerceIn(5, 16)
        fun hours(a: JSONArray): List<List<RoadHour>> = a.objects().map { o -> val h = o.getJSONObject("hourly"); val t = h.getJSONArray("time")
            fun v(k: String, i: Int) = h.optJSONArray(k)?.let { if (it.isNull(i)) Double.NaN else it.optDouble(i) } ?: Double.NaN
            fun next(k: String, i: Int) = (if (i + 1 < t.length()) v(k, i + 1) else Double.NaN).or(v(k, i)) // wie in Forecast.parse: der Dienst nennt das Ende der Stunde
            val zone = runCatching { ZoneId.of(o.getString("timezone")) }.getOrDefault(ZoneOffset.ofTotalSeconds(o.optInt("utc_offset_seconds")))
            (0 until t.length()).filter { !v("temperature_2m", it).isNaN() }.map { i -> RoadHour(t.getLong(i), v("temperature_2m", i), next("weather_code", i).or(3.0).toInt(), v("is_day", i) != 0.0, next("precipitation", i).or(0.0), next("wind_gusts_10m", i).or(0.0), v("visibility", i), v("soil_temperature_0cm", i).or(5.0), zone.rules.getOffset(Instant.ofEpochSecond(t.getLong(i))).totalSeconds) } }
    }
}

/** Fahrt zu einer Abfahrtszeit: je Stelle Ankunft und Wetter. */
class Trip(val route: Route, val weather: List<List<RoadHour>>, val start: Long) {
    class Stop(val part: Double, val time: Long, val hour: RoadHour)
    val stops: List<Stop> = route.stops.mapIndexed { i, q -> val at = start + (q * route.seconds).toLong(); Stop(q, at, weather[i].lastOrNull { it.time <= at } ?: weather[i].first()) }
    val worst: Danger = stops.maxOf { it.hour.danger }
    /** Erste Stelle mit dem Schlimmsten. */
    val first: Stop = stops.first { it.hour.danger == worst }

    companion object {
        /** Bessere Abfahrt in den sechs Stunden davor und danach; null, wenn keine deutlich besser ist. Bei gleichem Wetter die nächstliegende. */
        fun better(t: Trip, now: Long): Trip? { val end = t.weather.minOf { it.last().time }
            return (-12..12).filter { it != 0 }.map { t.start + it * 1800L }.filter { it >= now && it + t.route.seconds < end }.map { Trip(t.route, t.weather, it) }
                .filter { it.worst < t.worst }.minWithOrNull(compareBy<Trip> { it.worst }.thenBy { kotlin.math.abs(it.start - t.start) }) }
    }
}
