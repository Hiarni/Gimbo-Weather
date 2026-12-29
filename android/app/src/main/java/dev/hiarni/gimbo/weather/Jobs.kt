package dev.hiarni.gimbo.weather

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.os.CancellationSignal
import android.os.Handler
import android.os.Looper
import java.time.LocalDate
import java.time.LocalTime

/** Regelmäßiges Auffrischen: Wetter, Widgets, Hinweise, Sicherung und Update-Prüfung. Android bündelt die Läufe. */
class Jobs : JobService() {
    @Volatile private var stopped = false
    override fun onStartJob(p: JobParameters): Boolean { stopped = false; Thread { runCatching { work(applicationContext) { stopped } }; jobFinished(p, false) }.start(); return true }
    override fun onStopJob(p: JobParameters): Boolean { stopped = true; return false }

    companion object {
        private const val ID = 1
        fun schedule(c: Context) {
            val s = Store.settings.value; val js = c.getSystemService(JobScheduler::class.java)
            val alerts = s.notifyFlash || s.notifyAurora || s.notifyGolden || s.notifyWarn || s.notifyRain || s.notifyMorning || s.notifyStorm
            if (Store.places.value.isEmpty() || (!alerts && s.updates == "off" && s.backupUri.isEmpty() && Widgets.placed(c).isEmpty())) { js.cancel(ID); return }
            val min = if (s.notifyRain || s.notifyFlash) 15 else if (s.notifyMorning || s.notifyGolden) minOf(s.every, 60) else s.every; val every = min * 60_000L
            // Unverändert: laufenden Takt nicht neu beginnen, sonst rückt der nächste Lauf bei jedem Öffnen weiter
            if (js.getPendingJob(ID)?.intervalMillis == every) return
            // Nur in der zweiten Hälfte des Takts: sonst liefe die Aufgabe gleich beim Anmelden, mitten im Start der App
            js.schedule(JobInfo.Builder(ID, ComponentName(c, Jobs::class.java)).setPeriodic(every, every / 2).setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setPersisted(true).build())
        }

        internal fun work(c: Context, stop: () -> Boolean) {
            Store.init(c); Draw.init(c); val s = Store.settings.value; if (s.notifyAurora) Store.loadKp()
            val used = (Store.places.value.take(8) + Widgets.placed(c).mapNotNull { Widgets.place(Widgets.read(c, it.first)) } + listOfNotNull(Store.places.value.getOrNull(Store.current.value))).distinct()
            for (p in used) { if (stop()) return; Store.load(p)?.let { runCatching { Notes.check(c, p, it, s) } } }
            Widgets.placed(c).forEach { (id, k) -> if (stop()) return; runCatching { Widgets.update(c, id, k) } }
            val today = LocalDate.now().toString(); val pr = Store.prefs
            if (s.notifyStorm && pr.getString("stormDay", "") != today + LocalTime.now().hour / 6) runCatching { Notes.storms(c); pr.edit().putString("stormDay", today + LocalTime.now().hour / 6).apply() }
            if (stop()) return
            if (s.backupUri.isNotEmpty() && pr.getString("backupDay", "") != today && Store.backupToFolder()) pr.edit().putString("backupDay", today).apply()
            if (s.updates != "off" && pr.getString("updateDay", "") != today) {
                Updater.check(c); val info = Updater.infoOf(Updater.state)
                if (Updater.state !is UpdateState.Failed) pr.edit().putString("updateDay", today).apply()
                if (info != null && Updater.state is UpdateState.Available) {
                    if (pr.getString("updateNoted", "") != info.version) { Notes.show(c, Notes.INFO, 900, t("Gimbo Weather ${info.version} ist da", "Gimbo Weather ${info.version} is available"), info.notes.joinToString("\n").ifBlank { t("Tippen zum Ansehen", "Tap to view") }, "settings"); pr.edit().putString("updateNoted", info.version).apply() }
                    if (s.updates == "auto" && Build.VERSION.SDK_INT >= 31) Updater.install(c)
                }
            }
        }
    }
}

object Notes {
    const val INFO = "hinweise"; const val WARN = "unwetter"
    fun channels(c: Context) { val m = c.getSystemService(NotificationManager::class.java)
        m.createNotificationChannel(NotificationChannel(INFO, t("Hinweise", "Notices"), NotificationManager.IMPORTANCE_LOW))
        m.createNotificationChannel(NotificationChannel(WARN, t("Unwetterwarnungen", "Severe weather warnings"), NotificationManager.IMPORTANCE_DEFAULT)) }
    fun allowed(c: Context) = c.getSystemService(NotificationManager::class.java).areNotificationsEnabled()

    fun show(c: Context, channel: String, id: Int, title: String, text: String, tab: String, place: String = "") {
        channels(c)
        val open = PendingIntent.getActivity(c, 10_000 + id, Intent(c, MainActivity::class.java).setAction("note$id").putExtra("tab", tab).putExtra("place", place), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        c.getSystemService(NotificationManager::class.java).notify(id, Notification.Builder(c, channel).setSmallIcon(R.drawable.ic_note).setContentTitle(title).setContentText(text.lineSequence().first()).setStyle(Notification.BigTextStyle().bigText(text)).setContentIntent(open).setAutoCancel(true).build())
    }

    /** Neue Warnungen ab der gewählten Stufe; [seen] sind die schon gemeldeten. */
    fun fresh(w: Warnings?, level: Int, seen: Set<String>, now: Long) = w?.list.orEmpty().filter { it.level >= level && it.to > now && it.id !in seen }

    fun check(c: Context, p: Place, r: Report, s: Settings) {
        val now = nowSec(); val pr = Store.prefs; val f = r.forecast; val u = Units(s)
        if (s.notifyWarn) { val key = "warned" + p.id; val seen = pr.getStringSet(key, emptySet())!!; val new = fresh(r.warnings, s.warnLevel, seen, now)
            for (w in new) show(c, WARN, (p.id + w.id).hashCode(), "${w.title}: ${p.name}", t("Von ${stamp(w.from, now, f.off(w.from))} bis ${stamp(w.to, now, f.off(w.to))}", "From ${stamp(w.from, now, f.off(w.from))} to ${stamp(w.to, now, f.off(w.to))}") + "\n" + w.text.take(600), "home", p.id)
            // Nur noch gültige merken, damit die Liste nicht wächst; ohne Auskunft bleibt sie
            if (r.warnings != null) { val valid = r.warnings.list.map { it.id }.toSet(); pr.edit().putStringSet(key, (seen + new.map { it.id }).filter { it in valid }.toSet()).apply() } }
        val main = p.id == Store.places.value.getOrNull(Store.current.value)?.id; if (!main) return
        if (s.notifyRain) { val at = f.nextRain(now); val last = pr.getLong("rainNoted", 0)
            if (at != null && at - now in 300..3600 && now - last > 3 * 3600) { show(c, INFO, 901, f.rainText(now), p.name, "home", p.id); pr.edit().putLong("rainNoted", now).apply() } }
        val km = r.flash
        if (s.notifyFlash && km != null && km in 0.0..40.0 && now - r.loaded < 900 && now - pr.getLong("flashNoted", 0) > 2 * 3600) { show(c, WARN, 903, if (km < 5) t("Blitze ganz in der Nähe", "Lightning very close") else t("Blitze ${u.distance(km * 1000)} entfernt", "Lightning ${u.distance(km * 1000)} away"), p.name, "home", p.id); pr.edit().putLong("flashNoted", now).apply() }
        if (s.notifyAurora) Ideas.aurora(Store.kp.value, f, now, p.lat, p.lon)?.let { a -> val night = f.date(a.time - 43200).toString()
            if (a.level > 0 && !(a.cloud > 70) && a.time - now < 12 * 3600 && pr.getString("aurora", "") != night) { show(c, INFO, 904, t("Polarlicht möglich ab ${f.hm(a.time)}", "Aurora possible from ${f.hm(a.time)}"), if (a.level == 2) t("Mit freiem Auge, Kp ${u.plain(a.kp, 1)}", "To the naked eye, Kp ${u.plain(a.kp, 1)}") else t("Tief am Horizont, am besten mit der Kamera, Kp ${u.plain(a.kp, 1)}", "Low on the horizon, best with a camera, Kp ${u.plain(a.kp, 1)}"), "home", p.id); pr.edit().putString("aurora", night).apply() } }
        if (s.notifyGolden) Ideas.golden(f, now, p.lat, p.lon).firstOrNull { !it.morning }?.let { g -> val day = f.date(g.from).toString()
            if (g.from - now in -600..4500 && g.cloud in 0.0..75.0 && pr.getString("golden", "") != day) { show(c, INFO, 905, t("Goldene Stunde ${f.hm(g.from)}–${f.hm(g.to)}", "Golden hour ${f.hm(g.from)}–${f.hm(g.to)}"), "${p.name}: ${Ideas.colors(g)}", "home", p.id); pr.edit().putString("golden", day).apply() } }
        if (s.notifyMorning) { val h = f.clock(now); val day = f.date(now).toString()
            if (h >= s.morningHour && h < s.morningHour + 3 && pr.getString("morning", "") != day) { val d = f.days[f.today(now)]
                show(c, INFO, 902, "${p.name}: ${u.temp(d.min)} / ${u.temp(d.max)}", "${kindName(d.code)}. ${f.rainText(now)}. " + t("Böen bis ${u.wind(d.gust)}", "Gusts up to ${u.wind(d.gust)}") + "\n" + Ideas.wear(f, now).joinToString(". "), "home", p.id); pr.edit().putString("morning", day).apply() } }
    }

    fun storms(c: Context) { val pr = Store.prefs; val seen = pr.getStringSet("storms", emptySet())!!; val live = Storms.load().filter { it.live }; val told = mutableSetOf<String>()
        for (s in live) { val a = s.track[0]; val p = Store.places.value.minByOrNull { Storms.km(it.lat, it.lon, a.lat, a.lon) } ?: continue; val km = Storms.km(p.lat, p.lon, a.lat, a.lon)
            if (km < 1000) { told += s.id; if (s.id !in seen) show(c, WARN, s.id.hashCode(), t("Sturm ${s.name}", "Storm ${s.name}"), t("${Units(Store.settings.value).distance(km * 1000)} von ${p.name} entfernt", "${Units(Store.settings.value).distance(km * 1000)} from ${p.name}"), "storms") } }
        pr.edit().putStringSet("storms", (seen.filter { id -> live.any { it.id == id } } + told).toSet()).apply() }
}

/** Ungefährer Standort über Android selbst, ohne Google-Bibliothek; nur solange die App offen ist. */
object Locate {
    fun allowed(c: Context) = c.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    @Suppress("DEPRECATION", "MissingPermission")
    fun find(c: Context, done: (Location?) -> Unit) {
        val m = c.getSystemService(LocationManager::class.java); if (!allowed(c)) return done(null)
        val list = m.getProviders(true).filter { it != LocationManager.GPS_PROVIDER || Build.VERSION.SDK_INT < 31 }
        val known = list.mapNotNull { runCatching { m.getLastKnownLocation(it) }.getOrNull() }.maxByOrNull { it.time }
        if (known != null && System.currentTimeMillis() - known.time < 30 * 60_000) return done(known)
        val by = list.firstOrNull { it == LocationManager.NETWORK_PROVIDER } ?: list.firstOrNull { it == "fused" } ?: list.firstOrNull { it != LocationManager.PASSIVE_PROVIDER } ?: return done(known)
        var told = false; val main = Handler(Looper.getMainLooper()); fun end(l: Location?) { if (!told) { told = true; done(l ?: known) } }
        val stop = CancellationSignal(); main.postDelayed({ stop.cancel(); end(null) }, 20_000)
        runCatching { if (Build.VERSION.SDK_INT >= 30) m.getCurrentLocation(by, stop, c.mainExecutor) { end(it) } else m.requestSingleUpdate(by, { end(it) }, Looper.getMainLooper()) }.onFailure { end(null) }
    }

    /** Aus einem Standort einen Ort machen, auf rund 1 km gerundet; der Name kommt aus der eingebauten Ortsliste. */
    fun place(c: Context, l: Location): Place { Atlas.load(c); val n = Atlas.near(l.latitude, l.longitude)
        return Place("gps", n?.let { t("Bei ${it.name}", "Near ${it.name}") } ?: t("Mein Standort", "My location"), Place.round(l.latitude), Place.round(l.longitude), n?.country.orEmpty(), t("Mein Standort", "My location"), true) }
}
