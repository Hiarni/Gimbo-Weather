package dev.hiarni.gimbo.weather

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.os.Build
import android.os.Bundle
import android.text.format.DateFormat
import android.util.TypedValue
import android.widget.RemoteViews
import org.json.JSONObject
import java.time.LocalDate
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.math.min
import kotlin.math.sqrt

enum class WidgetKind(val cls: Class<*>, val de: String, val en: String, val w: Int, val h: Int) {
    CLOCK(ClockWidget::class.java, "Uhr mit Wetter", "Clock with weather", 320, 160), ARC(ArcWidget::class.java, "Tagesbogen", "Day arc", 260, 150),
    FIVE(FiveWidget::class.java, "Fünf Tage", "Five days", 320, 120), LIST(ListWidget::class.java, "Tagesliste", "Day list", 320, 230),
    CURVE(CurveWidget::class.java, "24 Stunden", "24 hours", 320, 120), RADAR(RadarWidget::class.java, "Radarbild", "Radar", 320, 220),
    WIND(WindWidget::class.java, "Windrose", "Wind rose", 150, 150), LINE(LineWidget::class.java, "Regen und Warnungen", "Rain and warnings", 320, 70),
    MONTH(MonthWidget::class.java, "Monat", "Month", 300, 250);
    val title get() = t(de, en)
}

/** Aussehen eines Widgets. [place] leer: der in der App gewählte Ort. */
data class WidgetLook(val place: String = "", val ink: String = "white", val ground: String = "none", val opacity: Int = 60, val shadow: Boolean = true, val scale: Int = 100, val color: Boolean = true) {
    fun json() = JSONObject().put("place", place).put("ink", ink).put("ground", ground).put("opacity", opacity).put("shadow", shadow).put("scale", scale).put("color", color).toString()
    fun look(u: Units) = Look(when (ink) { "dark" -> 0xFF14202B.toInt(); "moss" -> 0xFFC9DDB4.toInt(); else -> -1 }, units = u, shadow = shadow && ink != "dark", warm = color)
    companion object {
        fun of(s: String?): WidgetLook = runCatching { val o = JSONObject(s!!); val d = WidgetLook()
            WidgetLook(o.optString("place"), o.optString("ink", d.ink), o.optString("ground", d.ground), o.optInt("opacity", d.opacity).coerceIn(10, 100), o.optBoolean("shadow", true), o.optInt("scale", 100).coerceIn(60, 100), o.optBoolean("color", true)) }.getOrDefault(WidgetLook())
    }
}

object Widgets {
    private val work = Executors.newSingleThreadExecutor()
    private fun prefs(c: Context) = c.getSharedPreferences("widgets", Context.MODE_PRIVATE)
    fun read(c: Context, id: Int) = WidgetLook.of(prefs(c).getString("$id", null))
    fun save(c: Context, id: Int, l: WidgetLook) = prefs(c).edit().putString("$id", l.json()).apply()
    fun forget(c: Context, ids: IntArray) = prefs(c).edit().apply { ids.forEach { remove("$it") } }.apply()

    /** Alle Widgets auf dem Startbildschirm. */
    fun placed(c: Context): List<Pair<Int, WidgetKind>> { val m = AppWidgetManager.getInstance(c) ?: return emptyList(); return WidgetKind.entries.flatMap { k -> m.getAppWidgetIds(ComponentName(c, k.cls)).map { it to k } } }

    private val queued = java.util.concurrent.atomic.AtomicBoolean()
    fun updateAll(c: Context) { if (queued.compareAndSet(false, true)) work.execute { queued.set(false); runCatching { placed(c).forEach { (id, k) -> update(c, id, k) } } } }

    /** Zeichnet ein Widget neu (im Hintergrund aufrufen). */
    fun update(c: Context, id: Int, k: WidgetKind) {
        Store.init(c); Draw.init(c)
        val m = AppWidgetManager.getInstance(c); val o = m.getAppWidgetOptions(id); val l = read(c, id)
        val d = c.resources.displayMetrics.density
        val land = c.resources.configuration.screenWidthDp > c.resources.configuration.screenHeightDp
        val w = (o.getInt(if (land) AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH else AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH).takeIf { it > 0 } ?: k.w).coerceIn(40, 900)
        val h = (o.getInt(if (land) AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT else AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT).takeIf { it > 0 } ?: k.h).coerceIn(40, 900)
        m.updateAppWidget(id, views(c, k, l, w, h, d, id))
    }

    fun views(c: Context, k: WidgetKind, l: WidgetLook, w: Int, h: Int, d: Float, id: Int): RemoteViews {
        // Android begrenzt die Bildgröße je Widget: höchstens rund 1,3 Millionen Punkte
        val s = min(d, sqrt(1_300_000f / (w * h)))
        val open = PendingIntent.getActivity(c, id, Intent(c, MainActivity::class.java).setAction("open$id").putExtra("tab", if (k == WidgetKind.RADAR) "map" else "home").putExtra("place", l.place), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val r = RemoteViews(c.packageName, if (k != WidgetKind.CLOCK) R.layout.widget_image else if (l.look(Units(Store.settings.value)).shadow) R.layout.widget_clock else R.layout.widget_clock_plain)
        r.setImageViewBitmap(R.id.image, render(c, k, l, w, h, s))
        if (k == WidgetKind.CLOCK) {
            val rep = report(l); val look = l.look(Units(Store.settings.value)); val f = l.scale / 100f; val size = min(h * .62f, w * .34f) * f; val small = min(size * .24f, w * .068f * f)
            for (v in listOf(R.id.hours, R.id.minutes)) r.setTextViewTextSize(v, TypedValue.COMPLEX_UNIT_DIP, size)
            r.setTextColor(R.id.hours, look.ink); r.setTextColor(R.id.minutes, if (l.color) (if (l.ink == "dark") 0xFF5E8A3C.toInt() else Look.MOSS) else look.dim(.75f))
            r.setTextViewTextSize(R.id.date, TypedValue.COMPLEX_UNIT_DIP, small); r.setTextColor(R.id.date, look.ink); r.setTextViewTextSize(R.id.weather, TypedValue.COMPLEX_UNIT_DIP, small); r.setTextColor(R.id.weather, look.ink)
            // Die Wörter setzt der Startbildschirm in der Handysprache, also muss auch die Reihenfolge von dort kommen, nicht aus der Sprache der App
            val phone = if (Build.VERSION.SDK_INT >= 33) c.getSystemService(android.app.LocaleManager::class.java).systemLocales[0] ?: Locale.getDefault() else Locale.getDefault()
            val pat = DateFormat.getBestDateTimePattern(phone, "EEEEdMMMM"); r.setCharSequence(R.id.date, "setFormat24Hour", pat); r.setCharSequence(R.id.date, "setFormat12Hour", pat)
            val n = rep?.forecast?.at(Demo.now()); r.setTextViewText(R.id.weather, if (n == null) "" else "  ·  " + look.units.temp(n.temp))
        }
        r.setContentDescription(R.id.image, k.title); r.setOnClickPendingIntent(R.id.root, open)
        return r
    }

    /** Bild für Vorschauen; die Uhr, sonst eine echte Android-Uhr, wird hier mitgezeichnet. */
    fun preview(c: Context, k: WidgetKind, l: WidgetLook, s: Float = 2.4f): Bitmap { Draw.init(c)
        val b = render(c, k, l, k.w, k.h, s); if (k != WidgetKind.CLOCK) return b
        val g = Canvas(b); g.scale(s, s); val look = l.look(Units(Store.settings.value)); val f = l.scale / 100f; val size = min(k.h * .62f, k.w * .34f) * f; val x = k.w / 2f; val y = k.h / 2f + size * .22f
        val z = java.time.LocalDateTime.ofInstant(java.time.Instant.ofEpochSecond(Demo.now()), java.time.ZoneId.systemDefault())
        g.drawText("%02d".format(Locale.ROOT, if (Hours.full) z.hour else (z.hour + 11) % 12 + 1), x, y, Draw.ink(look, size, look.ink, Draw.thin, Paint.Align.RIGHT)); g.drawText("%02d".format(Locale.ROOT, z.minute), x, y, Draw.ink(look, size, if (l.color) (if (l.ink == "dark") 0xFF5E8A3C.toInt() else Look.MOSS) else look.dim(.75f), Draw.thin))
        val temp = report(l)?.forecast?.at(Demo.now())?.let { "  ·  " + look.units.temp(it.temp) }.orEmpty()
        Draw.text(g, z.format(java.time.format.DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(Locale.getDefault(), "EEEEdMMMM"), Locale.getDefault())) + temp, x, y + size * .36f, Draw.ink(look, min(size * .24f, k.w * .068f * f), align = Paint.Align.CENTER), k.w - 20f)
        return b }

    fun place(l: WidgetLook): Place? = Store.places.value.firstOrNull { it.id == l.place } ?: Store.places.value.getOrNull(Store.current.value)
    private fun report(l: WidgetLook): Report? = place(l)?.let { Store.reports[it.id] ?: Store.cached(it) }

    /** Bild eines Widgets in dp-Größe [w] × [h] mit [s] Pixeln je dp; auch für die Vorschau in den Einstellungen. */
    fun render(c: Context, k: WidgetKind, l: WidgetLook, w: Int, h: Int, s: Float, demo: Report? = null): Bitmap {
        val b = Bitmap.createBitmap((w * s).toInt().coerceAtLeast(1), (h * s).toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888); val g = Canvas(b); g.scale(s, s)
        val u = Units(Store.settings.value); val look = l.look(u); val r = demo ?: report(l); val now = Demo.now(); val fw = w.toFloat(); val fh = h.toFloat()
        val round = Path().apply { addRoundRect(RectF(0f, 0f, fw, fh), 24f, 24f, Path.Direction.CW) }
        if (k == WidgetKind.RADAR) { g.save(); g.clipPath(round); place(l)?.let { radar(c, g, it, fw, fh, s, u) } ?: g.drawColor(0xFF0A1F2C.toInt()); g.restore(); return smooth(b, round, s) }
        when (l.ground) {
            "dark", "light" -> g.drawPath(round, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = ((l.opacity * 255 / 100) shl 24) or if (l.ground == "dark") 0x0B1A24 else 0xFFFFFF })
            "sky" -> { g.save(); g.clipPath(round); val f = r?.forecast; if (f != null) { val x = f.days[f.today(now)]; val (up, down) = f.sun(x); Sky.paint(g, fw, fh, f.clock(now), up, down, Kind.of(f.at(now).code)) } else g.drawColor(0xFF0A2742.toInt()); g.restore() }
        }
        if (k == WidgetKind.CLOCK) return if (l.ground == "sky") smooth(b, round, s) else b
        val pad = if (l.ground == "none") 4f else 12f; val f = l.scale / 100f; val iw = (fw - 2 * pad) * f; val ih = (fh - 2 * pad) * f
        g.save(); g.translate((fw - iw) / 2, (fh - ih) / 2)
        if (k == WidgetKind.MONTH) Draw.month(g, iw, ih, r?.forecast?.date(now) ?: LocalDate.now(), look)
        else if (r == null) Draw.text(g, if (Store.places.value.isEmpty()) t("Tippen und Ort wählen", "Tap to choose a place") else t("Noch kein Wetter geladen", "No weather loaded yet"), iw / 2, ih / 2 + 5, Draw.ink(look, 16f, align = Paint.Align.CENTER), iw)
        else when (k) {
            WidgetKind.ARC -> Draw.arc(g, iw, ih, r.forecast, now, look)
            WidgetKind.FIVE -> Draw.five(g, iw, ih, r.forecast, now, look, (iw / ih * 1.75f).toInt().coerceIn(3, 8))
            WidgetKind.LIST -> Draw.list(g, iw, ih, r.forecast, now, look)
            WidgetKind.CURVE -> Draw.curve(g, iw, ih, r.forecast, r.forecast.hourAt(now), look)
            WidgetKind.WIND -> r.forecast.at(now).let { Draw.wind(g, iw, ih, it.dir, it.wind, look) }
            else -> Draw.line(g, iw, ih, r, now, look)
        }
        g.restore()
        return if (l.ground == "sky") smooth(b, round, s) else b
    }

    /** clipPath schneidet ohne Kantenglättung: die Ecken weich nachschneiden. */
    private fun smooth(b: Bitmap, p: Path, s: Float): Bitmap { val o = Bitmap.createBitmap(b.width, b.height, Bitmap.Config.ARGB_8888); val c = Canvas(o); val m = Path(p); m.transform(android.graphics.Matrix().apply { setScale(s, s) })
        c.drawPath(m, Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = android.graphics.BitmapShader(b, android.graphics.Shader.TileMode.CLAMP, android.graphics.Shader.TileMode.CLAMP) }); return o }

    private fun radar(c: Context, g: Canvas, p: Place, w: Float, h: Float, s: Float, u: Units) {
        Tiles.init(c); Atlas.load(c)
        val m = MapState(p.lat, p.lon, 6.0); m.w = w; m.h = h
        val last = runCatching { Radar.past().lastOrNull() }.getOrNull(); val sat = Sources.satellite().quiet(); val paint = MapPainter()
        // Im Widget wartet niemand auf Kacheln: erst laden, dann zeichnen
        Tiles.loadNow(paint.wanted(m, sat, 1.0) + last?.source?.let { paint.wanted(m, it, 0.0) }.orEmpty())
        paint.draw(g, m, MapLook(listOf(sat), last?.source), 1.0, u, null, null, emptyList()); paint.cities(g, m, p, null, android.graphics.RectF(0f, h - 30, 130f, h)); paint.mark(g, m, p) // unten links steht die Zeit
        val f = (Store.reports[p.id] ?: Store.cached(p))?.forecast; val label = if (last == null) t("Kein Radar", "No radar") else "Radar " + stamp(last.time, last.time, f?.off(last.time) ?: (java.util.TimeZone.getDefault().getOffset(last.time * 1000) / 1000)).ifEmpty { "" }
        val look = Look(-1, shadow = true, units = u); Draw.text(g, label, 12f, h - 12, Draw.ink(look, 13f))
    }
}

abstract class BaseWidget(private val kind: WidgetKind) : AppWidgetProvider() {
    private fun run(c: Context, ids: IntArray) {
        val done = goAsync(); val app = c.applicationContext
        // Hier nur aus dem Speicher zeichnen, Android gibt dem Empfänger wenig Zeit. Netz und Radarbild folgen in der Aufgabe; ohne Netz käme sie nicht, dann gleich ohne Radar.
        Thread { try { Store.init(app); if (kind != WidgetKind.RADAR || app.getSystemService(android.net.ConnectivityManager::class.java).activeNetwork == null) ids.forEach { runCatching { Widgets.update(app, it, kind) } }; Jobs.schedule(app); Jobs.once(app) } finally { done.finish() } }.start()
    }
    override fun onUpdate(c: Context, m: AppWidgetManager, ids: IntArray) = run(c, ids)
    override fun onAppWidgetOptionsChanged(c: Context, m: AppWidgetManager, id: Int, o: Bundle) = run(c, intArrayOf(id))
    override fun onDeleted(c: Context, ids: IntArray) = Widgets.forget(c, ids)
}
class ClockWidget : BaseWidget(WidgetKind.CLOCK)
class ArcWidget : BaseWidget(WidgetKind.ARC)
class FiveWidget : BaseWidget(WidgetKind.FIVE)
class ListWidget : BaseWidget(WidgetKind.LIST)
class CurveWidget : BaseWidget(WidgetKind.CURVE)
class RadarWidget : BaseWidget(WidgetKind.RADAR)
class WindWidget : BaseWidget(WidgetKind.WIND)
class LineWidget : BaseWidget(WidgetKind.LINE)
class MonthWidget : BaseWidget(WidgetKind.MONTH)
