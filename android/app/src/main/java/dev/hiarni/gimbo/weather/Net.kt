package dev.hiarni.gimbo.weather

import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/** Alle Abrufe der App. Blockieren; nur aus Hintergrund-Threads aufrufen. */
object Net {
    /** Wird bei jedem Abruf mitgeschickt; keine Gerätekennung, keine Angaben zur Person. */
    private const val AGENT = "Gimbo-Weather"
    private const val MAX = 12 * 1024 * 1024

    class Http(val code: Int) : Exception("HTTP $code")

    // Android hebt sonst nur fünf offene Verbindungen auf; die Karte lädt mehr nebeneinander und müsste jedes Mal neu anklopfen
    init { System.setProperty("http.maxConnections", "20") }

    fun bytes(url: String, max: Int = MAX, /** So lange darf eine Pause in der Antwort dauern. */ wait: Int = 25_000): ByteArray {
        require(url.startsWith("https://"))
        val c = URL(url).openConnection() as HttpURLConnection; val began = System.nanoTime(); var clean = false
        try {
            c.connectTimeout = 10_000; c.readTimeout = wait
            c.setRequestProperty("User-Agent", AGENT)
            if (c.responseCode != 200) { runCatching { c.errorStream?.use { it.readUpTo(64 * 1024) } }.onSuccess { clean = true }; throw Http(c.responseCode) }
            val out = ByteArrayOutputStream()
            c.inputStream.use { s ->
                val buf = ByteArray(32 * 1024)
                while (true) {
                    val n = s.read(buf); if (n < 0) break
                    out.write(buf, 0, n)
                    check(out.size() <= max) { "zu groß" }
                }
            }
            if (BuildConfig.DEBUG) android.util.Log.d("Net", "${(System.nanoTime() - began) / 1000000} ms ${out.size() / 1024} KB ${url.take(110)}")
            clean = true; return out.toByteArray()
        } finally { if (!clean) c.disconnect() } // ganz gelesen: die Verbindung bleibt für den nächsten Abruf offen
    }

    fun text(url: String) = bytes(url).toString(Charsets.UTF_8)
    fun json(url: String) = JSONObject(text(url))

    fun forecastUrl(p: Place, model: String) = "https://api.open-meteo.com/v1/forecast?latitude=${p.lat}&longitude=${p.lon}&timezone=auto&timeformat=unixtime&forecast_days=15&past_days=1" +
        "&current=temperature_2m,apparent_temperature,relative_humidity_2m,is_day,weather_code,wind_speed_10m,wind_direction_10m,wind_gusts_10m,pressure_msl,cloud_cover,visibility,dew_point_2m" +
        "&minutely_15=precipitation&forecast_minutely_15=25" +
        "&hourly=temperature_2m,apparent_temperature,weather_code,precipitation,precipitation_probability,wind_speed_10m,wind_gusts_10m,wind_direction_10m,relative_humidity_2m,uv_index,is_day,cloud_cover,freezing_level_height,snowfall_height,snow_depth,temperature_850hPa,temperature_700hPa,wind_speed_700hPa" +
        "&daily=weather_code,temperature_2m_max,temperature_2m_min,precipitation_sum,precipitation_probability_max,sunrise,sunset,wind_gusts_10m_max,uv_index_max,sunshine_duration,snowfall_sum" +
        if (model == "auto") "" else "&models=$model"

    /** Wetter am selben Tag vor einem Jahr. */
    fun yearAgo(p: Place, today: java.time.LocalDate): Past? { val day = today.minusYears(1)
        val d = json("https://archive-api.open-meteo.com/v1/archive?latitude=${p.lat}&longitude=${p.lon}&start_date=$day&end_date=$day&timezone=auto&daily=weather_code,temperature_2m_max,temperature_2m_min,precipitation_sum").getJSONObject("daily")
        fun v(k: String) = d.optJSONArray(k)?.optDouble(0) ?: Double.NaN
        return if (v("temperature_2m_max").isNaN()) null else Past(day.toString(), v("temperature_2m_max"), v("temperature_2m_min"), v("precipitation_sum").or(0.0), v("weather_code").or(3.0).toInt()) }

    fun kp() = Ideas.parseKp(JSONArray(text("https://services.swpc.noaa.gov/products/noaa-planetary-k-index-forecast.json")))

    /** Abstand des nächsten Blitzes der letzten Minuten in km, höchstens 60; −1 ohne Blitz, null außerhalb des Blickfelds oder ohne Antwort. */
    fun flash(p: Place): Double? { if (!Sources.flashCovers(p.lat, p.lon)) return null
        // Kilometer am Ort, in der Mercator-Projektion um 1/cos gestreckt
        val r = 60_000 / kotlin.math.cos(Math.toRadians(p.lat)); val x = Mercator.x(p.lon) * 2 * Mercator.R - Mercator.R; val y = Mercator.R - Mercator.y(p.lat) * 2 * Mercator.R
        val d = bytes(Sources.flashUrl("${x - r},${y - r},${x + r},${y + r}", 60, nowSec())); val b = android.graphics.BitmapFactory.decodeByteArray(d, 0, d.size) ?: return null
        val px = IntArray(b.width * b.height); b.getPixels(px, 0, b.width, 0, 0, b.width, b.height); return Ideas.nearest(px, b.width, 60.0) ?: -1.0 }

    /** Aktuelle Werte an einer Stelle der Karte. */
    fun point(lat: Double, lon: Double): Now {
        val c = json("https://api.open-meteo.com/v1/forecast?latitude=${Place.round(lat)}&longitude=${Place.round(lon)}&timeformat=unixtime&current=temperature_2m,relative_humidity_2m,is_day,weather_code,wind_speed_10m,wind_direction_10m,wind_gusts_10m,pressure_msl").getJSONObject("current")
        return Now(c.getLong("time"), c.getDouble("temperature_2m"), Double.NaN, c.num("relative_humidity_2m"), c.optInt("is_day", 1) == 1, c.optInt("weather_code", 3), c.num("wind_speed_10m"), c.num("wind_direction_10m"), c.num("wind_gusts_10m"), c.num("pressure_msl"), Double.NaN, Double.NaN, Double.NaN)
    }

    fun airUrl(p: Place) = "https://air-quality-api.open-meteo.com/v1/air-quality?latitude=${p.lat}&longitude=${p.lon}&timezone=auto&timeformat=unixtime" +
        "&current=european_aqi,pm10,pm2_5,ozone,nitrogen_dioxide,alder_pollen,birch_pollen,grass_pollen,mugwort_pollen,olive_pollen,ragweed_pollen" +
        "&hourly=alder_pollen,birch_pollen,grass_pollen,mugwort_pollen,olive_pollen,ragweed_pollen&forecast_days=2"

    /** Ein Treffer der Ortssuche mit seiner Einwohnerzahl (0 = unbekannt). */
    class Hit(val place: Place, val people: Long)
    private fun hit(o: JSONObject) = Hit(Place(o.optLong("id").toString(), o.optString("name"), Place.round(o.getDouble("latitude")), Place.round(o.getDouble("longitude")), o.optString("country_code"),
        listOf(o.optString("admin1"), o.optString("country")).filter { s -> s.isNotBlank() }.distinct().joinToString(", ")), o.optLong("population"))

    /** Der Dienst kennt Namen nur in der gefragten Sprache (und Englisch): „Wien“ träfe auf einem englischen Handy nur Orte in den USA. */
    internal fun languages(phone: String) = if (phone == "de") listOf("de") else listOf("en", "de", phone).distinct()

    /** Treffer der App-Sprache, dazu die der anderen Sprachen: größere Orte davor, kleinere dahinter. */
    internal fun merge(own: List<Hit>, more: List<Hit>): List<Hit> {
        val new = more.filter { m -> own.none { it.place.id == m.place.id } }.distinctBy { it.place.id }; if (own.isEmpty()) return new; val top = own.maxOfOrNull { it.people } ?: 0
        val (big, small) = new.partition { it.people > top }
        return big.sortedByDescending { it.people }.take(4) + own + small.take(4)
    }

    fun search(q: String): List<Place> {
        val base = "https://geocoding-api.open-meteo.com/v1/"
        fun ask(lang: String) = json("${base}search?name=${URLEncoder.encode(q.trim(), "UTF-8")}&count=12&language=$lang").optJSONArray("results").objects().map(::hit)
        val langs = languages(java.util.Locale.getDefault().language); val more = langs.drop(1).map { l -> java.util.concurrent.CompletableFuture.supplyAsync { runCatching { ask(l) }.getOrDefault(emptyList()) } }
        val own = ask(langs[0]); val all = merge(own, more.flatMap { it.get() })
        // Namen und Land der Zusatztreffer in der Sprache der App
        return all.map { h -> if (own.any { it === h }) java.util.concurrent.CompletableFuture.completedFuture(h.place)
            else java.util.concurrent.CompletableFuture.supplyAsync { runCatching { hit(json("${base}get?id=${h.place.id}&language=${langs[0]}")).place }.getOrDefault(h.place) } }.map { it.get() }
    }

    /** Nowcast der GeoSphere Austria (1 km, 15 Minuten) für den Alpenraum; null, wo es ihn nicht gibt. */
    fun nowcast(p: Place): List<Pair<Long, Double>>? {
        if (p.lat !in 45.6..49.4 || p.lon !in 8.2..17.6) return null
        return runCatching {
            parseNowcast(json("https://dataset.api.hub.geosphere.at/v1/timeseries/forecast/nowcast-v1-15min-1km?parameters=rr&lat_lon=${p.lat},${p.lon}"))
        }.getOrNull()
    }

    /** Die Zeitstempel nennen das Ende der Viertelstunde, unsere Reihe den Beginn. */
    fun parseNowcast(o: JSONObject): List<Pair<Long, Double>>? {
        val ts = o.getJSONArray("timestamps")
        val v = o.getJSONArray("features").getJSONObject(0).getJSONObject("properties").getJSONObject("parameters").getJSONObject("rr").getJSONArray("data")
        if (v.length() < ts.length() || (0 until ts.length()).any { v.isNull(it) }) return null
        return (0 until ts.length()).map { isoSec(ts.getString(it)) - 900 to v.getDouble(it) }
    }

    /** Tageshöchst- und Tiefstwerte mehrerer Modelle zum Vergleich: Modell -> (Tag, max, min). */
    fun compare(p: Place): Map<String, List<Triple<Long, Double, Double>>> {
        val models = Settings.MODELS.drop(1).filter { it != "geosphere_seamless" || (p.lat in 42.0..51.5 && p.lon in 5.0..22.0) }
        val d = json("https://api.open-meteo.com/v1/forecast?latitude=${p.lat}&longitude=${p.lon}&timezone=auto&timeformat=unixtime&forecast_days=10&daily=temperature_2m_max,temperature_2m_min&models=${models.joinToString(",")}")
            .getJSONObject("daily")
        val time = d.getJSONArray("time")
        return models.associateWith { m ->
            val a = d.optJSONArray("temperature_2m_max_$m"); val b = d.optJSONArray("temperature_2m_min_$m")
            (0 until time.length()).filter { a != null && b != null && !a.isNull(it) && !b.isNull(it) }.map { Triple(time.getLong(it), a!!.getDouble(it), b!!.getDouble(it)) }
        }.filterValues { it.isNotEmpty() }
    }

    // Amtliche Warnungen

    /** Länder mit Warnflächen bei MeteoAlarm; Österreich, Deutschland und USA haben eigene, genauere Dienste. */
    private val METEOALARM = mapOf("CH" to "switzerland")

    internal enum class Service { ZAMG, DWD, NWS, METEOALARM }

    /** Zuständige Dienste, der wahrscheinlichste zuerst. Das Land eines Standorts oder Kartenpunkts stammt vom nächsten größeren Ort und kann an der Grenze falsch sein. */
    internal fun services(p: Place): List<Service> {
        // „m…“ ist ein auf der Karte gewählter Punkt, auch sein Land ist nur vermutet
        val alps = p.lat in 46.3..49.1 && p.lon in 9.4..17.3; val unsure = p.gps || p.country.isEmpty() || p.id.startsWith("m"); val out = mutableListOf<Service>()
        if (alps && (p.country == "AT" || unsure)) out += Service.ZAMG
        if (p.country == "DE" || (unsure && p.lat in 47.2..55.1 && p.lon in 5.8..15.1)) out += Service.DWD
        if (p.country in METEOALARM || (unsure && p.lat in 45.8..47.9 && p.lon in 5.9..10.6)) out += Service.METEOALARM
        if (p.country in listOf("US", "PR")) out += Service.NWS
        return out
    }

    /** Fragt der Reihe nach. Kennt ein Dienst den Ort nicht, zählt der nächste; war einer nur gestört, gilt eine leere Antwort des nächsten nicht als Entwarnung. */
    internal fun warnings(p: Place, ask: (Service) -> Warnings): Warnings {
        var broken: Exception? = null
        for (s in services(p)) try { val w = ask(s); if (w.list.isNotEmpty() || (w.covered && broken == null)) return w } catch (e: Exception) { if ((e as? Http)?.code != 404) broken = e }
        broken?.let { throw it }
        return Warnings(emptyList(), false)
    }

    fun warnings(p: Place): Warnings = warnings(p) { when (it) {
        Service.ZAMG -> parseZamg(json("https://warnungen.zamg.at/wsapp/api/getWarningsForCoords?lon=${p.lon}&lat=${p.lat}&lang=${t("de", "en")}"))
        Service.DWD -> parseBright(json("https://api.brightsky.dev/alerts?lat=${p.lat}&lon=${p.lon}"))
        Service.NWS -> parseNws(json("https://api.weather.gov/alerts/active?point=${p.lat},${p.lon}"))
        // Nur vermutet in der Schweiz: Treffer gelten, eine leere Liste sagt nichts
        Service.METEOALARM -> parseMeteoAlarm(country(METEOALARM[p.country] ?: "switzerland"), p).let { w -> if (p.country in METEOALARM) w else Warnings(w.list, w.list.isNotEmpty(), w.source) }
    } }

    /** Die Landesliste ist einige MB groß: für mehrere Orte nur einmal in zehn Minuten laden. */
    private var listOf: Triple<String, Long, JSONObject>? = null
    @Synchronized private fun country(c: String): JSONObject = listOf?.takeIf { it.first == c && nowSec() - it.second in 0 until 600 }?.third
        ?: json("https://feeds.meteoalarm.org/api/v1/warnings/feeds-$c").also { listOf = Triple(c, nowSec(), it) }

    /** Text eines Felds; null auch bei JSON-null, das optString sonst als „null“ liefert. */
    private fun JSONObject.str(vararg keys: String): String? = keys.firstNotNullOfOrNull { k -> if (isNull(k)) null else optString(k).takeIf { it.isNotBlank() && it != "null" } }

    fun parseZamg(o: JSONObject): Warnings {
        val pr = o.getJSONObject("properties")
        val name = pr.optJSONObject("location")?.optJSONObject("properties")?.optString("name").orEmpty()
        val types = mapOf(1 to t("Wind", "Wind"), 2 to t("Regen", "Rain"), 3 to t("Schnee", "Snow"), 4 to t("Glatteis", "Black ice"), 5 to t("Gewitter", "Thunderstorm"), 6 to t("Hitze", "Heat"), 7 to t("Kälte", "Cold"))
        return Warnings(pr.optJSONArray("warnings").objects().mapNotNull { w ->
            val q = w.optJSONObject("properties") ?: w
            val raw = q.optJSONObject("rawinfo") ?: q
            val type = raw.optInt("wtype", q.optInt("warntypid", w.optInt("type")))
            val level = raw.optInt("wlevel", q.optInt("warnstufeid", 1))
            if (level < 1) return@mapNotNull null
            Warning("zamg-" + q.optString("warnid", "$type-${raw.optLong("start")}"), types[type] ?: t("Unwetter", "Severe weather"), level.coerceIn(1, 3), raw.optLong("start"), raw.optLong("end"),
                listOf(q.optString("text"), q.optString("auswirkungen"), q.optString("empfehlungen")).filter { it.isNotBlank() && it != "null" }.joinToString("\n\n"), "GeoSphere Austria")
        }, true, "GeoSphere Austria", name)
    }

    /** Die Dienste schicken auch Probe- und Überwachungsmeldungen. */
    private fun real(o: JSONObject) = o.optString("status").let { it.isBlank() || it == "null" || it.equals("actual", true) }

    /** „SCHWERE STURMBÖEN“ → „Schwere Sturmböen“, „GEWITTER mit HAGEL“ → „Gewitter mit Hagel“. */
    internal fun calm(name: String, german: Boolean): String {
        val small = Regex("(schwer|stark|leicht|extrem|heftig|streng|dicht|orkanartig|ergiebig|länger|gefrierend|überfrierend|markant)(e|er|es|em|en)?|und|mit|vor|oberhalb|von|durch")
        return name.lowercase().split(" ").joinToString(" ") { if (german && !small.matches(it)) it.replaceFirstChar { c -> c.uppercase() } else it }.replaceFirstChar { it.uppercase() }
    }

    fun parseBright(o: JSONObject): Warnings = Warnings(o.optJSONArray("alerts").objects().filter(::real).map { a ->
        val l = t("de", "en")
        Warning("dwd-" + a.optString("alert_id", a.optString("id")), calm(a.optString("event_$l").ifBlank { a.optString("headline_$l") }, l == "de"),
            when (a.optString("severity")) { "minor" -> 1; "moderate" -> 2; else -> 3 }, isoSec(a.str("onset", "effective")), a.str("expires")?.let(::isoSec) ?: OPEN,
            listOf(a.optString("description_$l"), a.optString("instruction_$l")).filter { it.isNotBlank() && it != "null" }.joinToString("\n\n"), "Deutscher Wetterdienst")
    }, true, "Deutscher Wetterdienst", o.optJSONObject("location")?.optString("name").orEmpty())

    fun parseNws(o: JSONObject): Warnings = Warnings(o.optJSONArray("features").objects().mapNotNull { f ->
        val a = f.optJSONObject("properties") ?: return@mapNotNull null; if (!real(a) || a.optString("event").startsWith("Test")) return@mapNotNull null
        Warning("nws-" + a.optString("id"), a.optString("event"), when (a.optString("severity")) { "Extreme" -> 3; "Severe" -> 2; else -> 1 }, isoSec(a.str("onset", "effective")),
            isoSec(a.str("ends", "expires")), listOf(a.optString("description"), a.optString("instruction")).filter { it.isNotBlank() && it != "null" }.joinToString("\n\n"), "National Weather Service")
    }, true, "National Weather Service")

    fun parseMeteoAlarm(o: JSONObject, p: Place, now: Long = nowSec()): Warnings {
        val out = mutableListOf<Warning>()
        for (w in o.optJSONArray("warnings").objects()) {
            val alert = w.optJSONObject("alert") ?: continue
            if (alert.optString("msgType") == "Cancel" || !real(alert)) continue
            val infos = alert.optJSONArray("info").objects()
            val info = infos.firstOrNull { it.optString("language").startsWith(t("de", "en")) } ?: infos.firstOrNull() ?: continue
            if ((infos.firstNotNullOfOrNull { it.optJSONArray("area") } ?: continue).objects().none { a -> a.optJSONArray("polygon").strings().any { inside(it, p.lat, p.lon) } }) continue
            val level = info.optJSONArray("parameter").objects().firstOrNull { it.optString("valueName") == "awareness_level" }?.optString("value")?.trim()?.take(1)?.toIntOrNull() ?: 2
            val end = isoSec(info.optString("expires"))
            if (level < 2 || end < now) continue
            out += Warning("ma-" + alert.optString("identifier"), info.optString("event"), (level - 1).coerceIn(1, 3), isoSec(info.optString("onset")), end,
                listOf(info.optString("description"), info.optString("instruction")).filter { it.isNotBlank() }.joinToString("\n\n"), info.optString("senderName", "MeteoAlarm"))
        }
        return Warnings(out.distinctBy { it.title to it.from }, true, "MeteoAlarm")
    }

    /** CAP-Fläche „lat,lon lat,lon …“. */
    fun inside(poly: String, lat: Double, lon: Double): Boolean {
        val q = poly.trim().split(' ').mapNotNull { s -> s.split(',').mapNotNull { it.toDoubleOrNull() }.takeIf { it.size == 2 } }
        var on = false
        var j = q.size - 1
        for (i in q.indices) {
            val (ya, xa) = q[i]; val (yb, xb) = q[j]
            if ((ya > lat) != (yb > lat) && lon < (xb - xa) * (lat - ya) / (yb - ya) + xa) on = !on
            j = i
        }
        return on
    }
}

fun JSONArray?.objects(): List<JSONObject> = (0 until (this?.length() ?: 0)).mapNotNull { this!!.optJSONObject(it) }
fun JSONArray?.strings(): List<String> = (0 until (this?.length() ?: 0)).map { this!!.optString(it) }
