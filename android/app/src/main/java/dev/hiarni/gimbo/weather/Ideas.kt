package dev.hiarni.gimbo.weather

import org.json.JSONArray
import java.time.LocalDateTime
import java.time.ZoneOffset
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/** Was sich aus der Prognose ableiten lässt: Kleidung, Fenster, Zeitfenster, goldene Stunde, Vergleich, Berg, Polarlicht. Reine Rechnung, ohne Android. */
object Ideas {
    private fun wet(h: Hour) = h.rain >= .1
    private fun storm(h: Hour) = Kind.of(h.code) == Kind.STORM
    fun next(f: Forecast, time: Long, hours: Int) = f.hours.filter { it.time + 3600 > time && it.time < time + hours * 3600L }

    /** Was anziehen: für die nächsten zwölf Stunden, nachts für den kommenden Tag. */
    fun wear(f: Forecast, time: Long): List<String> {
        val c = f.clock(time); val from = if (c >= 21) time + ((31 - c) * 3600).toLong() else if (c < 5) time + ((7 - c) * 3600).toLong() else time
        val l = next(f, from, 12).filter { f.clock(it.time) in 6.0..21.5 }; if (l.isEmpty()) return emptyList()
        val lo = l.minOf { it.feels.or(it.temp) }; val hi = l.maxOf { it.feels.or(it.temp) }; val mid = (lo + hi) / 2
        val out = mutableListOf(when {
            mid < -5 -> t("Dicke Winterjacke, Mütze und Handschuhe", "Heavy winter coat, hat and gloves")
            mid < 3 -> t("Winterjacke und Mütze", "Winter coat and hat")
            mid < 10 -> t("Warme Jacke", "Warm jacket")
            mid < 16 -> t("Leichte Jacke", "Light jacket")
            mid < 22 -> t("Pulli oder langes Shirt", "Sweater or long sleeves")
            else -> t("T-Shirt", "T-shirt")
        } + if (hi - lo >= 9 && mid in 3.0..22.0) t(", am besten in Schichten", ", best in layers") else "")
        val gust = l.maxOf { it.gust }; val rain = l.filter(::wet)
        if (rain.any { Kind.of(it.code) == Kind.SNOW }) out += t("Feste Schuhe, es schneit", "Sturdy shoes, it will snow")
        else if (l.any { Kind.of(it.code) == Kind.SLEET } || (rain.isNotEmpty() && lo < 0 && l.minOf { it.temp } < .5)) out += t("Vorsicht, Glatteis möglich", "Careful, ice is possible")
        else if (rain.sumOf { it.rain } >= .3) out += if (gust >= 50) t("Regenjacke statt Schirm, zu windig", "Rain jacket, too windy for an umbrella") else t("Schirm mitnehmen", "Take an umbrella")
        val uv = l.mapNotNull { it.uv.takeUnless(Double::isNaN) }.maxOrNull() ?: 0.0
        if (uv >= 3) out += t("Sonnenschutz, UV bis ${uv.roundToInt()}", "Sun protection, UV up to ${uv.roundToInt()}")
        return out
    }

    /** Fenster offen oder zu, für die nächsten acht Stunden. */
    fun windows(f: Forecast, time: Long): Pair<Boolean, String> {
        val l = next(f, time, 8); val now = f.at(time)
        fun at(h: Hour) = if (h.time <= time) t("jetzt", "now") else t("ab ${f.hm(h.time)}", "from ${f.hm(h.time)}")
        l.firstOrNull(::storm)?.let { return false to t("Fenster zu ${at(it)}: Gewitter", "Close windows ${at(it)}: thunderstorm") }
        l.firstOrNull { it.gust >= 60 }?.let { return false to t("Fenster zu ${at(it)}: Sturmböen", "Close windows ${at(it)}: strong gusts") }
        l.firstOrNull { it.rain >= .3 }?.let { return false to t("Dachfenster zu ${at(it)}: Regen", "Close skylights ${at(it)}: rain") }
        if (now.temp >= 25) { val cool = next(f, time, 18).firstOrNull { it.temp < 22 }
            return false to if (cool != null) t("Hitze draußen lassen, lüften ab ${f.hm(cool.time)}", "Keep the heat out, air from ${f.hm(cool.time)}") else t("Hitze draußen lassen", "Keep the heat out") }
        if (now.temp < 10) return true to t("Kurz stoßlüften statt kippen", "Air briefly with windows wide open")
        return true to t("Fenster können offen bleiben", "Windows can stay open")
    }

    /** Unterschied zu gestern um dieselbe Zeit in Grad Celsius. */
    fun yesterday(f: Forecast, time: Long): Double? { val h = f.hours.lastOrNull { it.time <= time - 86400 } ?: return null; if (time - 86400 - h.time >= 3600) return null; return f.at(time).temp - h.temp }
    fun yesterdayText(d: Double, u: Units): String { val x = (u.tempValue(d) - u.tempValue(0.0)).roundToInt()
        return if (x == 0) t("So warm wie gestern um diese Zeit", "As warm as this time yesterday") else if (x > 0) t("$x° wärmer als gestern um diese Zeit", "$x° warmer than this time yesterday") else t("${-x}° kälter als gestern um diese Zeit", "${-x}° colder than this time yesterday") }

    // Bestes Zeitfenster

    enum class Plan(val de: String, val en: String, val hours: Int) { RUN("Laufen", "Running", 1), BIKE("Radfahren", "Cycling", 2), GRILL("Grillen", "Barbecue", 3), WASH("Wäsche draußen", "Drying laundry", 4), STARS("Sterne schauen", "Stargazing", 2) }
    class Slot(val plan: Plan, val from: Long, val to: Long, val score: Int, val why: String)

    private fun fall(v: Double, good: Double, bad: Double) = ((bad - v) / (bad - good)).coerceIn(0.0, 1.0)
    private fun hill(v: Double, a: Double, b: Double, soft: Double) = if (v in a..b) 1.0 else (1 - (if (v < a) a - v else v - b) / soft).coerceIn(0.0, 1.0)

    /** Eignung einer Stunde, 0 bis 1. Regen und Gewitter schließen fast alles aus. */
    fun score(p: Plan, h: Hour, clock: Double, moon: Double): Double {
        val feels = h.feels.or(h.temp); val dry = if (storm(h)) 0.0 else fall(h.rain, 0.0, .5) * fall(h.chance.or(0.0), 25.0, 90.0).coerceAtLeast(.15)
        return when (p) {
            Plan.RUN -> if (clock < 6 || clock > 21) 0.0 else dry * hill(feels, 4.0, 18.0, 16.0) * fall(h.wind, 18.0, 55.0) * (if (h.day) 1.0 else .8) * fall(h.uv.or(0.0), 5.0, 11.0).coerceAtLeast(.3)
            Plan.BIKE -> if (!h.day || clock < 7) 0.0 else dry * hill(feels, 10.0, 25.0, 16.0) * fall(h.wind, 14.0, 42.0)
            Plan.GRILL -> if (clock < 11 || clock > 20.5) 0.0 else dry * hill(feels, 17.0, 29.0, 14.0) * fall(h.gust, 25.0, 60.0)
            Plan.WASH -> if (!h.day || clock < 8) 0.0 else dry * fall(h.humidity.or(70.0), 55.0, 95.0) * hill(h.temp, 14.0, 40.0, 16.0) * fall(h.gust, 35.0, 65.0)
            Plan.STARS -> if (h.day || (clock > 4 && clock < 18)) 0.0 else dry * fall(h.cloud.or(100.0), 10.0, 65.0) * (1 - .45 * (1 - abs(moon - .5) * 2)) // Vollmond stört
        }
    }

    /** Bestes zusammenhängendes Fenster der nächsten 48 Stunden; null, wenn nichts taugt. */
    fun best(p: Plan, f: Forecast, time: Long): Slot? {
        val l = next(f, time, 48); var top: Slot? = null
        for (i in 0..l.size - p.hours) { val part = l.subList(i, i + p.hours); if (part.last().time - part[0].time != (p.hours - 1) * 3600L) continue
            if (part.last().time + 3600 - max(part[0].time, time) < p.hours * 3600L - 1800) continue // von der laufenden Stunde ist zu wenig übrig
            val s = part.map { score(p, it, f.clock(it.time), moonPhase(it.time)) }; val v = ((min(s.min() * 1.2, s.average()) - i * .001) * 100).roundToInt()
            if (v > (top?.score ?: 34)) top = Slot(p, max(part[0].time, time), part.last().time + 3600, v, why(p, part)) }
        return top
    }
    private fun why(p: Plan, l: List<Hour>): String { val u = Units(Store.settings.value)
        return if (p == Plan.STARS) t("${u.percent(l.map { it.cloud }.average())} Wolken", "${u.percent(l.map { it.cloud }.average())} clouds")
        else u.temp(l.map { it.temp }.average()) + ", " + (if (l.any(::wet)) t("etwas Regen", "some rain") else t("trocken", "dry")) + t(", Wind ", ", wind ") + u.wind(l.maxOf { it.wind }) }

    // Goldene Stunde

    /** Sonnenhöhe in Grad (auf rund ein Zehntel genau). */
    fun sunHeight(time: Long, lat: Double, lon: Double): Double {
        val n = time / 86400.0 - 10957.5; val g = Math.toRadians((357.528 + .9856003 * n) % 360); val l = (280.460 + .9856474 * n) % 360
        val e = Math.toRadians(l + 1.915 * sin(g) + .020 * sin(2 * g)); val tilt = Math.toRadians(23.439 - 4e-7 * n)
        val ra = Math.toDegrees(kotlin.math.atan2(cos(tilt) * sin(e), cos(e))); val dec = asin(sin(tilt) * sin(e))
        val ha = Math.toRadians(((280.46061837 + 360.98564736629 * n + lon - ra) % 360 + 540) % 360 - 180); val p = Math.toRadians(lat)
        return Math.toDegrees(asin(sin(p) * sin(dec) + cos(p) * cos(dec) * cos(ha)))
    }
    class Golden(val from: Long, val to: Long, val morning: Boolean, val cloud: Double)

    /** Nächste zwei goldene Stunden (Sonne zwischen −4 und 6 Grad). */
    fun golden(f: Forecast, time: Long, lat: Double, lon: Double): List<Golden> {
        val out = mutableListOf<Golden>(); var start = 0L; var a = sunHeight(time - 7200, lat, lon); var up = false
        for (x in (time - 7200 + 300)..(time + 40 * 3600) step 300) { val b = sunHeight(x, lat, lon); val inside = b in -4.0..6.0
            if (inside && start == 0L) { start = x; up = b > a }
            if (!inside && start != 0L) { if (x > time && x - start < 5 * 3600) { val mid = (start + x) / 2; out += Golden(start, x, up, f.hours.minByOrNull { abs(it.time - mid) }?.cloud ?: Double.NaN) }; start = 0 }
            a = b; if (out.size == 2) break }
        return out
    }
    fun colors(g: Golden) = when { g.cloud.isNaN() -> ""; g.cloud < 15 -> t("klarer Himmel, ruhiges Licht", "clear sky, calm light"); g.cloud < 75 -> t("Wolken für kräftige Farben", "clouds for vivid colors"); else -> t("meist zu bewölkt", "mostly too cloudy") }

    // Berg

    class Mountain(val snowLine: Double, val zero: Double, val t1500: Double, val t3000: Double, val w3000: Double, val depth: Double, val fresh: Double)
    /** Bergwerte; null, wenn das Modell keine Nullgradgrenze liefert oder der Ort im Flachland liegt und kein Schnee in der Nähe ist. */
    fun mountain(f: Forecast, time: Long): Mountain? {
        val h = f.hours[f.hourAt(time)]; if (h.zero.isNaN()) return null
        val line = h.snowLine.or(max(0.0, h.zero - 300)); val fresh = f.days.drop(f.today(time)).take(3).sumOf { it.snow.or(0.0) }; val depth = h.depth.or(0.0)
        if (f.elevation < 300 && line > 1500 && fresh < .5 && depth < .01) return null
        return Mountain(line, h.zero, h.t850, h.t700, h.w700, depth, fresh)
    }

    // Polarlicht

    /** Geomagnetische Breite in Grad (Dipol, Pol 2025). */
    fun magLat(lat: Double, lon: Double): Double { val a = Math.toRadians(80.8); val p = Math.toRadians(lat); return Math.toDegrees(asin(sin(p) * sin(a) + cos(p) * cos(a) * cos(Math.toRadians(lon + 72.8)))) }
    fun parseKp(a: JSONArray): List<Pair<Long, Double>> = a.objects().mapNotNull { o -> val time = runCatching { LocalDateTime.parse(o.optString("time_tag").replace(' ', 'T')).toEpochSecond(ZoneOffset.UTC) }.getOrNull() ?: return@mapNotNull null; o.num("kp").takeUnless { it.isNaN() }?.let { time to it } }.sortedBy { it.first }

    /** [level] 0 keine Chance, 1 am Horizont (Kamera), 2 mit freiem Auge. */
    class Aurora(val level: Int, val time: Long, val kp: Double, val cloud: Double)
    /** Beste dunkle Zeit der nächsten drei Nächte. Das Oval reicht bei Kp 0 bis rund 66,5 Grad und wandert je Stufe zwei Grad südwärts; am Horizont sieht man es etwa fünf Grad weiter. */
    fun aurora(kp: List<Pair<Long, Double>>, f: Forecast, time: Long, lat: Double, lon: Double): Aurora? {
        val m = abs(magLat(lat, lon))
        return kp.filter { it.first + 10800 > time && it.first < time + 3 * 86400 }.mapNotNull { (at, k) ->
            val dark = (0..2).map { max(at + it * 3600L, time) }.firstOrNull { sunHeight(it, lat, lon) < -9 } ?: return@mapNotNull null
            val edge = 66.5 - 2 * k; Aurora(if (m >= edge) 2 else if (m >= edge - 5) 1 else 0, dark, k, f.hours.minByOrNull { h -> abs(h.time - dark) }?.takeIf { h -> abs(h.time - dark) < 5400 }?.cloud ?: Double.NaN)
        }.maxWithOrNull(compareBy<Aurora> { it.level }.thenBy { it.cloud.isNaN() || it.cloud < 60 }.thenBy { it.kp }.thenByDescending { it.time })
    }
    /** Nur die kommende Nacht: eine stärkere übermorgen soll die von heute nicht verdrängen. */
    fun tonight(kp: List<Pair<Long, Double>>, f: Forecast, now: Long, lat: Double, lon: Double) = aurora(kp.filter { it.first < now + 12 * 3600 }, f, now, lat, lon)?.takeIf { it.time - now < 12 * 3600 }
    /** So hoch muss Kp steigen, damit man am Ort etwas sieht. */
    fun kpNeeded(lat: Double, lon: Double) = ((66.5 - 5 - abs(magLat(lat, lon))) / 2).coerceIn(0.0, 9.0)

    // Blitze

    /** Abstand des nächsten Blitzes in km aus einem quadratischen Bild um den Ort; null ohne Blitz. [half] ist die halbe Seite in km. */
    fun nearest(pixels: IntArray, size: Int, half: Double): Double? { var d = Double.MAX_VALUE
        for (y in 0 until size) for (x in 0 until size) if (pixels[y * size + x] ushr 24 > 60) d = min(d, kotlin.math.hypot(x + .5 - size / 2.0, y + .5 - size / 2.0) * 2 * half / size)
        return d.takeIf { it <= half } }

    // Frost, Hitze, Pollen

    class Frost(val from: Long, val min: Double)
    /** Frost in den nächsten 16 Stunden nach einem frostfreien Tag; wer schon mitten im Winter steckt, braucht keinen Hinweis. */
    fun frost(f: Forecast, time: Long): Frost? {
        if (f.hours.any { it.time in time - 20 * 3600..time && it.temp <= 0 }) return null
        val l = next(f, time, 16).filter { it.temp <= 0 }; return l.firstOrNull()?.let { a -> Frost(max(a.time, time), l.minOf { it.temp }) }
    }

    class Heat(val day: java.time.LocalDate, val max: Double, val feels: Double, val at: Long)
    /** Heiß ab 32 Grad oder gefühlten 35: morgens für heute, ab 16 Uhr für morgen. */
    fun heat(f: Forecast, time: Long): Heat? {
        val c = f.clock(time); val day = if (c >= 16) f.date(time).plusDays(1) else if (c in 6.0..11.0) f.date(time) else return null
        val l = f.hours.filter { f.date(it.time) == day }; val top = l.maxByOrNull { it.temp } ?: return null; val feels = l.maxOf { it.feels.or(it.temp) }
        return if (top.temp >= 32 || feels >= 35) Heat(day, top.temp, feels, top.time) else null
    }

    /** Ab dieser Menge (Körner je m³) gilt der Flug als stark. */
    private val STRONG = mapOf("alder" to 50.0, "birch" to 50.0, "grass" to 30.0, "mugwort" to 10.0, "olive" to 50.0, "ragweed" to 10.0)
    class Pollen(val kinds: List<String>, val from: Long, val to: Long, val calm: Long?)
    /** Starker Pollenflug heute. Die Zeiten gehören zur stärksten Art: [from] bis [to] am meisten, ab [calm] weniger als die Hälfte. */
    fun pollen(a: Air, f: Forecast, time: Long, only: List<String>): Pollen? {
        val today = a.flight.filterKeys { only.isEmpty() || it in only }.mapValues { (_, l) -> l.filter { f.date(it.first) == f.date(time) && it.first + 3600 > time } }.filter { (k, l) -> l.isNotEmpty() && l.maxOf { it.second } >= STRONG.getValue(k) }
        if (today.isEmpty()) return null; val order = today.entries.sortedByDescending { (k, l) -> l.maxOf { it.second } / STRONG.getValue(k) }; val l = order[0].value; val top = l.indices.maxByOrNull { l[it].second }!!; val peak = l[top].second
        var i = top; while (i > 0 && l[i - 1].second >= peak * .8) i--; var j = top; while (j < l.size - 1 && l[j + 1].second >= peak * .8) j++
        return Pollen(order.map { it.key }, max(l[i].first, time), l[j].first + 3600, l.drop(j + 1).firstOrNull { it.second < peak / 2 }?.first)
    }

    // Reise

    /** Tauglichkeit eines Reisetags: warm, trocken, sonnig. */
    fun travel(d: Day) = hill(d.max, 24.0, 30.0, 22.0) * .4 + fall(d.rain, 0.0, 8.0) * .35 + (d.sun.or(0.0) / 3600 / 10).coerceIn(0.0, 1.0) * .25
}
fun Double.or(d: Double) = if (isNaN()) d else this
