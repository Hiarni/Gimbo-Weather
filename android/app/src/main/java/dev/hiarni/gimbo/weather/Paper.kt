package dev.hiarni.gimbo.weather

import android.app.PendingIntent
import android.app.StatusBarManager
import android.app.WallpaperColors
import android.app.WallpaperManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.service.wallpaper.WallpaperService
import android.view.SurfaceHolder
import java.util.concurrent.Executors

/** Der in der App gewählte Ort mit Wetter; veraltet lädt [fresh] nach. */
private fun chosen(): Pair<Place, Report>? = Store.places.value.getOrNull(Store.current.value)?.let { p -> (Store.reports[p.id] ?: Store.cached(p))?.let { p to it } }
private fun stale(): Place? = Store.places.value.getOrNull(Store.current.value)?.takeIf { nowSec() - (Store.reports[it.id]?.loaded ?: 0) > maxOf(30, Store.settings.value.every) * 60 }
private val loader = Executors.newSingleThreadExecutor(); private var tried = "" to 0L // nur im loader benutzt
/** Hintergrund und Kachel warten auf denselben Abruf; misslingt er, folgt der nächste frühestens nach zwei Minuten. */
private fun fresh(done: () -> Unit) { if (stale() != null) loader.execute { stale()?.let { p -> if (tried.first != p.id || nowSec() - tried.second !in 0 until 120) { tried = p.id to nowSec(); runCatching { Store.load(p) } } }; done() } }

/** Die Landschaft als lebendiger Hintergrund. Gezeichnet wird nur, solange er zu sehen ist; bewegt nur bei Regen, Schnee und Nebel. */
class Paper : WallpaperService() {
    override fun onCreateEngine(): Engine = Scene()

    private inner class Scene : Engine() {
        private val main = Handler(Looper.getMainLooper()); private val work = Executors.newSingleThreadExecutor()
        private var image: Bitmap? = null; private var bow: Bitmap? = null; private var bowKey = ""; private var key = ""; private var w = 0; private var h = 0; private var gone = false; private val begin = System.nanoTime()
        private val next = Runnable { draw() }

        override fun onCreate(s: SurfaceHolder) { super.onCreate(s); Store.init(this@Paper); Draw.init(this@Paper) }
        override fun onSurfaceChanged(s: SurfaceHolder, format: Int, width: Int, height: Int) { w = width; h = height; draw() }
        override fun onSurfaceRedrawNeeded(s: SurfaceHolder) = draw()
        override fun onSurfaceDestroyed(s: SurfaceHolder) { main.removeCallbacks(next); w = 0 }
        override fun onVisibilityChanged(on: Boolean) { main.removeCallbacks(next); if (on) { draw(); fresh { main.post { if (!gone) draw() } } } }
        override fun onDestroy() { gone = true; main.removeCallbacks(next); work.shutdown(); super.onDestroy() }
        override fun onComputeColors(): WallpaperColors? = if (Build.VERSION.SDK_INT >= 27) image?.let { WallpaperColors.fromBitmap(Bitmap.createScaledBitmap(it, 90, 160, true)) } else null

        private fun draw() {
            main.removeCallbacks(next); if (w <= 0 || h <= 0 || gone) return
            val now = nowSec(); val x = chosen(); val f = x?.second?.forecast; val kind = f?.let { Kind.of(it.at(now).code) } ?: Kind.PART; val slot = now / 600; val d = resources.displayMetrics.density; val s = Store.settings.value
            val want = "$w $h $slot $kind ${f?.now?.time} ${x?.first?.run { "$id $lat $lon" }}"
            if (want != key) { key = want; val width = w; val height = h
                work.execute { val (up, down) = f?.let { it.sun(it.days[it.today(now)]) } ?: (6.5 to 19.0); val hour = f?.clock(slot * 600) ?: java.time.LocalTime.now().let { it.hour + it.minute / 60.0 }
                    val b = runCatching { Sky.bitmap(width, height, d, hour, up, down, kind) }.getOrNull() ?: return@execute
                    main.post { if (!gone) { val first = image == null; image = b; draw()
                        // Nur einmal: sonst färbte Android alle zehn Minuten das ganze Handy um
                        if (first && Build.VERSION.SDK_INT >= 27) notifyColorsChanged() } } } }
            val moves = s.motion && Sky.moves(kind) && !getSystemService(PowerManager::class.java).isPowerSaveMode
            val b = image
            if (b != null) runCatching { val c = surfaceHolder.lockHardwareCanvas() ?: return@runCatching
                try { c.drawBitmap(b, null, android.graphics.Rect(0, 0, w, h), null)
                    c.save(); c.scale(d, d); if (Sky.moves(kind)) Sky.weather(c, w / d, h / d, kind, if (moves) (System.nanoTime() - begin) / 1e9f else 4f); c.restore()
                    if (s.paperArc && f != null) { val a = minOf(w * .62f, h * .5f); val rim = a * .08f // Platz für Schatten
                        // Einmal je Stand zeichnen: bei Regen läuft das Bild 20-mal in der Sekunde
                        val k = "$want ${s.temp} ${s.rain} ${s.wind} ${java.util.Locale.getDefault()}"; if (k != bowKey) { bowKey = k; bow = Bitmap.createBitmap((a + 2 * rim).toInt(), (a * .56f + 2 * rim).toInt(), Bitmap.Config.ARGB_8888).also { val g = android.graphics.Canvas(it); g.translate(rim, rim); Draw.arc(g, a, a * .56f, f, now, Look(-1, units = Units(s), shadow = true)) } }
                        c.drawBitmap(bow!!, (w - a) / 2 - rim, h * (if (h > w) .26f else .12f) - rim, null) }
                } finally { surfaceHolder.unlockCanvasAndPost(c) } }
            if (isVisible) main.postDelayed(next, if (moves && b != null) 50 else ((slot + 1) * 600 - now) * 1000 + 500)
        }
    }

    companion object {
        /** Vorschau von Android öffnen; dort bestätigt man den Hintergrund. */
        fun choose(c: Context) { runCatching { c.startActivity(Intent(WallpaperManager.ACTION_CHANGE_LIVE_WALLPAPER).putExtra(WallpaperManager.EXTRA_LIVE_WALLPAPER_COMPONENT, ComponentName(c, Paper::class.java))) }.onFailure { runCatching { c.startActivity(Intent(WallpaperManager.ACTION_LIVE_WALLPAPER_CHOOSER)) }
            .onFailure { android.widget.Toast.makeText(c, t("Dieses Gerät kann keine lebendigen Hintergründe.", "This device doesn't support live wallpapers."), android.widget.Toast.LENGTH_LONG).show() } } }
    }
}

/** Kachel in den Schnelleinstellungen: Temperatur, Wetter und nächster Regen; hell, wenn es regnet oder in der nächsten Stunde anfängt. */
class WeatherTile : TileService() {
    override fun onStartListening() { Store.init(this); Draw.init(this); show(); fresh { Handler(Looper.getMainLooper()).post { show() } } }
    private fun show() { val q = qsTile ?: return; val now = Demo.now(); val x = chosen(); if (x == null) { q.state = Tile.STATE_INACTIVE; q.label = t("Wetter", "Weather"); q.icon = Icon.createWithResource(this, R.drawable.ic_note); q.contentDescription = null; if (Build.VERSION.SDK_INT >= 29) q.subtitle = null; q.updateTile(); return }
        val (p, r) = x; val f = r.forecast; val n = f.at(now); val rain = f.nextRain(now)
        q.label = Units(Store.settings.value).temp(n.temp) + " " + kindName(n.code, n.day); if (Build.VERSION.SDK_INT >= 29) q.subtitle = if (rain != null || Kind.of(n.code) >= Kind.RAIN) f.rainText(now) else p.name
        q.icon = icon(n.code, n.day); q.contentDescription = "${p.name}: ${q.label}. ${f.rainText(now)}"
        q.state = if (Kind.of(n.code) >= Kind.RAIN || (rain != null && rain - now < 3600)) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE; q.updateTile() }
    override fun onClick() { val go = { val i = Intent(this, MainActivity::class.java).setAction("tile").putExtra("tab", "home").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (Build.VERSION.SDK_INT >= 34) startActivityAndCollapse(PendingIntent.getActivity(this, 30_001, i, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)) else { @Suppress("DEPRECATION", "StartActivityAndCollapseDeprecated") startActivityAndCollapse(i) } }
        if (isLocked) unlockAndRun { go() } else go() }

    companion object {
        private fun icon(code: Int, day: Boolean): Icon { val b = Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888); Draw.icon(android.graphics.Canvas(b), Kind.of(code), day, 0f, 0f, 96f, Look(-1, units = Units(Store.settings.value), warm = false), 2.2f); return Icon.createWithBitmap(b) }
        /** Android fragt nach und legt die Kachel ab. */
        fun add(c: Context) { if (Build.VERSION.SDK_INT >= 33) c.getSystemService(StatusBarManager::class.java).requestAddTileService(ComponentName(c, WeatherTile::class.java), t("Wetter", "Weather"), Icon.createWithResource(c, R.drawable.ic_note), c.mainExecutor) { r ->
            if (r == StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED) android.widget.Toast.makeText(c, t("Die Kachel ist schon da.", "The tile is already there."), android.widget.Toast.LENGTH_SHORT).show() } }
    }
}
