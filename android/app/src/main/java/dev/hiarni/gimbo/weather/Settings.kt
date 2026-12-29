package dev.hiarni.gimbo.weather

import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/** Deutsch auf deutschen Geräten, sonst Englisch. */
/** Uhrzeiten so, wie das Handy sie zeigt: nach Land, oder wie dort eingestellt. */
object Hours {
    /** 24 Stunden; sonst AM und PM. */
    var full by mutableStateOf(true)
    fun read(c: android.content.Context) { full = android.text.format.DateFormat.is24HourFormat(c) }
    /** [min] Minuten nach Mitternacht: „15:05“ oder „3:05 PM“. */
    fun text(min: Int) = if (full) "%02d:%02d".format(Locale.ROOT, min / 60, min % 60) else "%d:%02d\u00A0%s".format(Locale.ROOT, (min / 60 + 11) % 12 + 1, min % 60, if (min < 720) "AM" else "PM")
    /** Volle Stunde, kurz für Achsen: „15“ oder „3 PM“. */
    fun short(h: Int) = if (full) "%02d".format(Locale.ROOT, h) else "${(h + 11) % 12 + 1}\u00A0${if (h < 12) "AM" else "PM"}"
}

fun t(de: String, en: String) = if (Locale.getDefault().language == "de") de else en

/** Ein Ort. [gps]: folgt dem ungefähren Standort des Handys. Koordinaten auf 2 Nachkommastellen (rund 1 km), genauer gehen sie nie ins Netz. */
data class Place(val id: String, val name: String, val lat: Double, val lon: Double, val country: String = "", val region: String = "", val gps: Boolean = false) {
    fun json(): JSONObject = JSONObject().put("id", id).put("name", name).put("lat", lat).put("lon", lon).put("country", country).put("region", region).put("gps", gps)

    companion object {
        fun round(v: Double) = Math.round(v * 100) / 100.0

        fun of(o: JSONObject): Place? {
            val lat = o.optDouble("lat"); val lon = o.optDouble("lon"); val name = o.optString("name").take(80)
            if (lat.isNaN() || lon.isNaN() || lat !in -90.0..90.0 || lon !in -180.0..180.0 || name.isBlank()) return null
            return Place(o.optString("id").ifBlank { "$lat,$lon" }.take(60), name, round(lat), round(lon), o.optString("country").take(2), o.optString("region").take(80), o.optBoolean("gps"))
        }

        fun list(a: JSONArray?): List<Place> = (0 until (a?.length() ?: 0)).mapNotNull { a!!.optJSONObject(it)?.let(::of) }.distinctBy { it.id }.take(30)
    }
}

data class Settings(
    val theme: String = "system",
    val style: String = "sonder",
    val motion: Boolean = true,
    val photo: Boolean = false,
    val temp: String = "c",
    val wind: String = "kmh",
    val rain: String = "mm",
    val pressure: String = "hpa",
    val model: String = "auto",
    val quality: String = "high",
    val hdWifi: Boolean = true,
    val mapSpeed: String = "normal",
    val mapLayers: List<String> = listOf("sat", "radar"),
    val every: Int = 30,
    val notifyWarn: Boolean = true,
    val warnLevel: Int = 2,
    val notifyRain: Boolean = false,
    val notifyMorning: Boolean = false,
    val morningHour: Int = 7,
    val notifyStorm: Boolean = false,
    val notifyFlash: Boolean = false,
    val notifyAurora: Boolean = false,
    val notifyGolden: Boolean = false,
    val notifyFrost: Boolean = false,
    val notifyHeat: Boolean = false,
    val notifyPollen: Boolean = false,
    /** Pollenarten für den Hinweis; leer heißt alle. */
    val pollen: List<String> = emptyList(),
    /** Laufende Anzeige, solange Regen kommt oder fällt. */
    val notifyShower: Boolean = false,
    /** Tagesbogen auf dem lebendigen Hintergrund. */
    val paperArc: Boolean = false,
    /** Ausgeblendete Karten der Startseite. */
    val hide: List<String> = emptyList(),
    val updates: String = "notify",
    val backupUri: String = "",
    /** Nachtruhe: von [nightFrom] bis [nightTo] Uhr nur Unwetter und was in [nightKeep] steht. */
    val night: Boolean = false,
    val nightFrom: Int = 22,
    val nightTo: Int = 6,
    val nightKeep: List<String> = listOf("aurora"),
    /** Kartenvorhersage jeden Morgen im WLAN für unterwegs laden. */
    val trip: Boolean = false,
) {
    /** Die Hinweise, die nachts übrig bleiben. */
    fun night() = copy(notifyRain = notifyRain && "rain" in nightKeep, notifyShower = notifyShower && "rain" in nightKeep, notifyFlash = notifyFlash && "flash" in nightKeep, notifyAurora = notifyAurora && "aurora" in nightKeep,
        notifyMorning = false, notifyGolden = false, notifyFrost = false, notifyHeat = false, notifyPollen = false)
    /** Was zur Minute [m] des Tages gilt. */
    fun at(m: Int) = if (asleep(m)) night() else this
    fun alerts() = notifyFlash || notifyAurora || notifyGolden || notifyWarn || notifyRain || notifyMorning || notifyStorm || notifyShower || notifyFrost || notifyHeat || notifyPollen
    /** Ist zur Minute [m] des Tages Nachtruhe? Sie endet um [early] Minuten früher, damit zum Aufstehen alles geladen ist. */
    fun asleep(m: Int, early: Int = 0): Boolean { if (!night) return false; val a = nightFrom * 60; val b = nightTo * 60 - early; return if (a > b) m >= a || m < b else m in a until b }

    fun json(): JSONObject = JSONObject().put("theme", theme).put("style", style).put("motion", motion).put("photo", photo).put("temp", temp).put("wind", wind)
        .put("rain", rain).put("pressure", pressure).put("model", model).put("quality", quality).put("hdWifi", hdWifi).put("mapSpeed", mapSpeed)
        .put("mapLayers", JSONArray(mapLayers)).put("every", every).put("notifyWarn", notifyWarn).put("warnLevel", warnLevel).put("notifyRain", notifyRain)
        .put("notifyMorning", notifyMorning).put("morningHour", morningHour).put("notifyStorm", notifyStorm).put("notifyFlash", notifyFlash).put("notifyAurora", notifyAurora).put("notifyGolden", notifyGolden).put("notifyFrost", notifyFrost).put("notifyHeat", notifyHeat).put("notifyPollen", notifyPollen).put("pollen", JSONArray(pollen)).put("notifyShower", notifyShower).put("paperArc", paperArc).put("hide", JSONArray(hide)).put("updates", updates).put("backupUri", backupUri)
        .put("night", night).put("nightFrom", nightFrom).put("nightTo", nightTo).put("nightKeep", JSONArray(nightKeep)).put("trip", trip)

    companion object {
        val STYLES = listOf("sonder", "cards", "map")
        val MODELS = listOf("auto", "geosphere_seamless", "icon_seamless", "ecmwf_ifs025", "metno_seamless", "gfs_seamless")
        val LAYERS = listOf("radar", "sat", "photo", "flash", "wind", "temp", "press")
        val CARDS = listOf("advice", "slots", "compare", "mountain", "aurora", "models", "air", "water")
        val NIGHT_FROM = listOf(21, 22, 23, 0); val NIGHT_TO = listOf(5, 6, 7, 8); val NIGHT_KEEP = listOf("rain", "flash", "aurora")
        val POLLEN = listOf("alder", "birch", "grass", "mugwort", "olive", "ragweed")

        /** Unbekannte oder kaputte Werte fallen auf den Standard zurück (fremde oder alte Sicherung). */
        fun of(o: JSONObject): Settings {
            val d = Settings()
            fun s(k: String, v: String, ok: List<String>) = o.optString(k, v).takeIf { it in ok } ?: v
            fun n(k: String, v: Int, ok: Iterable<Int>) = o.optInt(k, v).takeIf { it in ok } ?: v
            val layers = o.optJSONArray("mapLayers")
            return Settings(
                s("theme", d.theme, listOf("system", "light", "dark")), s("style", d.style, STYLES), o.optBoolean("motion", d.motion), o.optBoolean("photo", d.photo),
                s("temp", d.temp, listOf("c", "f")), s("wind", d.wind, listOf("kmh", "ms", "kn", "mph", "bft")), s("rain", d.rain, listOf("mm", "in")),
                s("pressure", d.pressure, listOf("hpa", "inhg", "mmhg")), s("model", d.model, MODELS), s("quality", d.quality, listOf("low", "high", "max")),
                o.optBoolean("hdWifi", d.hdWifi), s("mapSpeed", d.mapSpeed, listOf("slow", "normal", "fast")),
                if (layers == null) d.mapLayers else (0 until layers.length()).map { layers.optString(it) }.filter { it in LAYERS }.distinct(),
                n("every", d.every, listOf(15, 30, 60, 180)), o.optBoolean("notifyWarn", d.notifyWarn), n("warnLevel", d.warnLevel, 1..3), o.optBoolean("notifyRain", d.notifyRain),
                o.optBoolean("notifyMorning", d.notifyMorning), n("morningHour", d.morningHour, 4..11), o.optBoolean("notifyStorm", d.notifyStorm), o.optBoolean("notifyFlash"), o.optBoolean("notifyAurora"), o.optBoolean("notifyGolden"),
                o.optBoolean("notifyFrost"), o.optBoolean("notifyHeat"), o.optBoolean("notifyPollen"), o.optJSONArray("pollen")?.let { a -> (0 until a.length()).map { a.optString(it) }.filter { it in POLLEN }.distinct() } ?: emptyList(), o.optBoolean("notifyShower"), o.optBoolean("paperArc"),
                o.optJSONArray("hide")?.let { a -> (0 until a.length()).map { a.optString(it) }.filter { it in CARDS }.distinct() } ?: emptyList(),
                s("updates", d.updates, listOf("auto", "notify", "off")), o.optString("backupUri", ""),
                o.optBoolean("night"), n("nightFrom", d.nightFrom, NIGHT_FROM), n("nightTo", d.nightTo, NIGHT_TO), o.optJSONArray("nightKeep")?.let { a -> (0 until a.length()).map { a.optString(it) }.filter { it in NIGHT_KEEP }.distinct() } ?: d.nightKeep, o.optBoolean("trip"),
            )
        }
    }
}
