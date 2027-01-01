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
    private val stops = java.util.concurrent.ConcurrentHashMap<Int, Boolean>() // je Aufgabe, beide können zugleich laufen
    override fun onStartJob(p: JobParameters): Boolean { val id = p.jobId; stops.remove(id); Thread { val c = applicationContext; runCatching { if (id == ONCE) widgets(c) { stops.containsKey(id) } else if (id == DAY) day(c) else synchronized(turn) { if (!stops.containsKey(id)) try { if (id == ID) { Store.init(c); Runs.learn(c, ID) }; work(c) { stops.containsKey(id) } } finally { if (!stops.containsKey(id)) Runs.ran(c, minutes(c)); schedule(c) } } }; jobFinished(p, false) }.start(); return true }
    override fun onStopJob(p: JobParameters): Boolean { stops[p.jobId] = true; return false }

    companion object {
        private const val ID = 1; private const val ONCE = 2; private const val DAY = 3; private const val DAWN = 4
        private val turn = Any() // regelmäßiger Lauf und Morgenlauf nacheinander, nie zugleich
        /** Kurz nach Mitternacht stellen alle Widgets auf den neuen Tag um, ohne Netz. */
        fun midnight(c: Context) { val js = c.getSystemService(JobScheduler::class.java); if (Widgets.placed(c).isEmpty()) { js.cancel(DAY); return }
            val wait = untilTomorrow(java.time.ZonedDateTime.now()); js.schedule(JobInfo.Builder(DAY, ComponentName(c, Jobs::class.java)).setMinimumLatency(wait).setOverrideDeadline(wait + 300_000).setPersisted(true).build()) }
        /** Erst zeichnen, dann neu anmelden: dieselbe Nummer anzumelden beendet die laufende Aufgabe. */
        private fun day(c: Context) { Store.init(c); Widgets.placed(c).forEach { (w, k) -> if (k != WidgetKind.RADAR) runCatching { Widgets.update(c, w, k) } }; midnight(c) }
        internal fun untilTomorrow(now: java.time.ZonedDateTime) = java.time.Duration.between(now, now.toLocalDate().plusDays(1).atStartOfDay(now.zone)).toMillis() + 5_000
        /** Wunsch, der kam, während die Aufgabe schon lief: sie macht dann noch eine Runde. */
        private val again = java.util.concurrent.atomic.AtomicBoolean()
        /** Widgets einmal bald mit Netz auffrischen. Ein Widget-Empfänger selbst darf nicht auf das Netz warten. */
        fun once(c: Context) { again.set(true); val js = c.getSystemService(JobScheduler::class.java); if (js.getPendingJob(ONCE) != null) return
            fun job(fast: Boolean) = JobInfo.Builder(ONCE, ComponentName(c, Jobs::class.java)).setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).apply { if (fast && Build.VERSION.SDK_INT >= 31) setExpedited(true) }.build()
            if (js.schedule(job(true)) != JobScheduler.RESULT_SUCCESS) js.schedule(job(false)) }

        private fun widgets(c: Context, stop: () -> Boolean) { Store.init(c); do { again.set(false)
            for (p in Widgets.placed(c).mapNotNull { Widgets.place(Widgets.read(c, it.first)) }.distinct()) { if (stop()) return; if ((Store.reports[p.id]?.loaded ?: 0) < nowSec() - 1500) Store.load(p) }
            Widgets.placed(c).forEach { (id, k) -> if (stop()) return; runCatching { Widgets.update(c, id, k) } } } while (again.get()) }

        /** Orte mit vollem Abruf (gewählt oder in einem Widget) und die übrigen, für die meist nur die Warnungen geholt werden. */
        internal fun split(all: List<Place>, current: Place?, placed: List<Place>): Pair<List<Place>, List<Place>> { val used = (listOfNotNull(current) + placed).distinct(); return used to all - used.toSet() }
        /** Wie alt die Vorhersage in Sekunden sein darf. Der kurze Takt lohnt nur, wenn Regen oder Blitze drohen; ist es sicher trocken, genügt der eingestellte. Fünf Minuten Spiel, weil Android die Läufe verschiebt. */
        internal fun young(s: Settings, f: Forecast?, main: Boolean, now: Long) = if (main && (s.notifyFlash || ((s.notifyRain || s.notifyShower) && f?.calm(now) != true))) 600 else minOf(s.every, 60) * 60 - 300

        fun schedule(c: Context) {
            val s = Store.settings.value; val js = c.getSystemService(JobScheduler::class.java)
            Runs.learn(c, ID); midnight(c); val min = minutes(c); val every = min * 60_000L
            if (min == 0) { js.cancel(ID); js.cancel(DAWN); Runs.plan(0); return }
            dawn(c, s, js)
            // Unverändert: laufenden Takt nicht neu beginnen, sonst rückt der nächste Lauf bei jedem Öffnen weiter
            if (js.getPendingJob(ID)?.intervalMillis == every) { if (Runs.marks().isEmpty()) Runs.plan(min); return }
            // Nur in der zweiten Hälfte des Takts: sonst liefe die Aufgabe gleich beim Anmelden, mitten im Start der App
            js.schedule(JobInfo.Builder(ID, ComponentName(c, Jobs::class.java)).setPeriodic(every, every / 2).setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setPersisted(true).build()); Runs.plan(min)
        }

        /** Minute des Tages. */
        internal fun minute() = LocalTime.now().let { it.hour * 60 + it.minute }
        /** Minuten zwischen zwei Läufen, 0: nichts zu tun. */
        private fun minutes(c: Context): Int { val s = Store.settings.value; return if (Store.places.value.isEmpty()) 0 else takt(s, Widgets.placed(c).isNotEmpty(), s.asleep(minute(), EARLY)) }
        internal fun takt(s: Settings, widgets: Boolean, night: Boolean): Int = when {
            !s.alerts() && s.updates == "off" && s.backupUri.isEmpty() && !s.trip && !widgets -> 0
            night -> s.night().let { n -> if (n.notifyRain || n.notifyFlash || n.notifyShower) 15 else minOf(if (n.notifyAurora) 60 else 180, if (n.notifyWarn) maxOf(s.every, 30) else 180) }
            s.notifyRain || s.notifyFlash || s.notifyShower -> 15
            s.notifyMorning || s.notifyGolden || s.notifyFrost || s.notifyHeat || s.notifyPollen -> minOf(s.every, 60)
            else -> s.every
        }
        /** So viele Minuten vor dem Ende der Nachtruhe wird wieder geladen. */
        private const val EARLY = 30
        /** Lauf kurz vor dem Aufstehen: lädt alles frisch und stellt den Takt auf Tag. */
        private fun dawn(c: Context, s: Settings, js: JobScheduler) { if (!s.night) { js.cancel(DAWN); return }
            js.schedule(JobInfo.Builder(DAWN, ComponentName(c, Jobs::class.java)).setMinimumLatency(untilDawn(java.time.ZonedDateTime.now(), s.nightTo)).setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setPersisted(true).build()) }
        internal fun untilDawn(now: java.time.ZonedDateTime, to: Int): Long {
            fun at(d: LocalDate) = d.atTime(to, 0).atZone(now.zone).minusMinutes(EARLY - 5L)
            val a = at(now.toLocalDate())
            return java.time.Duration.between(now, if (a.isAfter(now)) a else at(now.toLocalDate().plusDays(1))).toMillis()
        }

        /** Ist seit [last] der Takt von [min] Minuten um? Fünf Minuten Spiel; eine zurückgestellte Uhr hält nichts auf. */
        internal fun due(last: Long, now: Long, min: Int) = now - last !in 0 until min * 60 - 300

        internal fun work(c: Context, stop: () -> Boolean) {
            Store.init(c); Draw.init(c); val all = Store.settings.value; val time = minute()
            // Nachtruhe: gemeldet wird bis zum Ende nur das Erlaubte, geladen wird schon kurz davor wieder alles
            val s = all.at(time); val quiet = all.asleep(time, EARLY); val keep = s.notifyRain || s.notifyShower || s.notifyFlash || s.notifyAurora
            if (s.notifyAurora) Store.loadKp(); if (all.notifyShower && !s.notifyShower) Shower.clear(c)
            val (used, rest) = split(Store.places.value, Store.places.value.getOrNull(Store.current.value).takeIf { !quiet || keep }, if (quiet) emptyList() else Widgets.placed(c).mapNotNull { Widgets.place(Widgets.read(c, it.first)) })
            val now = nowSec(); val pr = Store.prefs; val main = Store.places.value.getOrNull(Store.current.value); fun due(k: String, min: Int) = due(pr.getLong(k, 0), now, min)
            for (p in used) { if (stop()) return; Store.load(p, young = young(s, (Store.reports[p.id] ?: Store.cached(p))?.forecast, p == main, now))?.let { runCatching { Notes.check(c, p, it, s) } } }
            // Die anderen Orte: alle sechs Stunden ein Stand für unterwegs ohne Netz, dazwischen nur Warnungen
            if (!quiet) for (p in rest.take(8)) { if (stop()) return; Store.load(p, young = 6 * 3600) }
            if (s.notifyWarn && due("warnAt", minOf(s.every, 60))) { var all = true; for (p in rest) { if (stop()) return; runCatching { Notes.warn(c, p, Store.reports[p.id]?.takeIf { it.of(p) && nowSec() - it.warned in 0 until 600 }?.warnings ?: Net.warnings(p), s) { x -> Store.cached(p)?.forecast?.off(x) ?: (java.util.TimeZone.getDefault().getOffset(x * 1000) / 1000) } }.onFailure { all = false } }; if (all) pr.edit().putLong("warnAt", now).apply() } // sonst gleich beim nächsten Lauf wieder
            // Das Radarbild lädt Kacheln: nur im eingestellten Takt, auch wenn Regenhinweise öfter nachsehen
            val radar = !quiet && due("radarAt", s.every); if (radar) pr.edit().putLong("radarAt", now).apply()
            Widgets.placed(c).forEach { (id, k) -> if (stop()) return; if (k != WidgetKind.RADAR || radar) runCatching { Widgets.update(c, id, k) } }
            val today = LocalDate.now().toString()
            if (s.notifyStorm && pr.getString("stormDay", "") != today + LocalTime.now().hour / 6) runCatching { Notes.storms(c); pr.edit().putString("stormDay", today + LocalTime.now().hour / 6).apply() }
            if (stop() || quiet) return
            if (s.trip) runCatching { Pocket.auto(c) }
            if (s.backupUri.isNotEmpty() && pr.getString("backupDay", "") != today && Store.backupToFolder()) pr.edit().putString("backupDay", today).apply()
            if (s.updates != "off" && !all.asleep(time) && pr.getString("updateDay", "") != today) {
                Updater.check(c); val info = Updater.infoOf(Updater.state); val auto = s.updates == "auto" && Build.VERSION.SDK_INT >= 31 && Updater.allowed(c)
                var tries = pr.getString("updateTries", "").orEmpty().split(' ').let { if (it[0] == today) it.getOrNull(1)?.toIntOrNull() ?: 0 else 0 }
                if (info != null && Updater.state is UpdateState.Available) {
                    if (pr.getString("updateNoted", "") != info.version) { Notes.show(c, Notes.INFO, 900, t("Gimbo Weather ${info.version} ist da", "Gimbo Weather ${info.version} is available"), info.notes.joinToString("\n").ifBlank { t("Tippen zum Ansehen", "Tap to view") }, "settings"); pr.edit().putString("updateNoted", info.version).apply() }
                    // Nie, während die App offen ist: Android beendet sie dabei. Dann beim nächsten Lauf
                    val go = { !Updater.Screens.visible && Store.settings.value.updates == "auto" }
                    if (auto && tries < Updater.TRIES && go()) { tries++; pr.edit().putString("updateTries", "$today $tries").apply(); Updater.install(c, go) }
                }
                if (Updater.settled(Updater.state, auto, tries)) pr.edit().putString("updateDay", today).apply()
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

    fun show(c: Context, channel: String, id: Int, title: String, text: String, tab: String, place: String = "", until: Long = 0) {
        channels(c)
        val open = PendingIntent.getActivity(c, 10_000 + id, Intent(c, MainActivity::class.java).setAction("note$id").putExtra("tab", tab).putExtra("place", place), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        c.getSystemService(NotificationManager::class.java).notify(id, Notification.Builder(c, channel).setSmallIcon(R.drawable.ic_note).setContentTitle(title).setContentText(text.lineSequence().first()).setStyle(Notification.BigTextStyle().bigText(text)).setContentIntent(open).setAutoCancel(true).addExtras(android.os.Bundle().apply { putString("place", place) }).apply { if (until > 0) setTimeoutAfter((until - nowSec()).coerceAtLeast(60) * 1000) }.build())
    }

    /** Eine schon gemeldete Warnung. [note] ist die Nummer ihres Hinweises. */
    class Told(val note: Int, val level: Int, val to: Long, val title: String) {
        override fun toString() = "$note|$level|$to|$title"
        companion object { fun of(s: String): Told? { val f = s.split('|', limit = 4); return if (f.size < 4) null else Told(f[0].toIntOrNull() ?: return null, f[1].toIntOrNull() ?: return null, f[2].toLongOrNull() ?: return null, f[3]) } }
    }

    /**
     * Gleicht gültige Warnungen mit den gemeldeten ab. Die Dienste vergeben beim Fortschreiben neue Kennungen, darum zählen Titel und Zeit: neu melden nur bei
     * höherer Stufe oder wenn sie mehr als drei Stunden länger gilt. Ergebnis: zu zeigende Warnungen mit Nummer, neuer Merkstand, zu löschende Nummern.
     */
    fun compare(list: List<Warning>, told: List<Told>, level: Int, place: String, now: Long): Triple<List<Pair<Warning, Int>>, List<Told>, List<Int>> {
        val show = mutableListOf<Pair<Warning, Int>>(); val keep = told.toMutableList(); val alive = mutableSetOf<Int>()
        for (w in list.filter { it.level >= level && it.to > now }.sortedBy { it.from }) {
            // Ein Dienst meldet einen Sturm oft in mehreren Abschnitten: jeder behält seinen Hinweis, verglichen wird mit dem zeitlich nächsten von früher
            val t = told.filter { it.title == w.title && w.from <= it.to && it.note !in alive }.minByOrNull { Math.abs(it.to - w.to) }
            if (t == null || w.level > t.level || w.to > t.to + 3 * 3600) { var note = t?.note ?: "$place|${w.title}|${w.from}".hashCode(); while (t == null && keep.any { it.note == note }) note++; show += w to note; keep.remove(t); keep += Told(note, maxOf(w.level, t?.level ?: 0), maxOf(w.to, t?.to ?: 0), w.title); alive += note } else alive += t.note
        }
        return Triple(show, keep.filter { it.note in alive }, keep.map { it.note }.filter { it !in alive })
    }

    /** Der Ort ist weg oder woanders: seine Hinweise löschen und nichts mehr davon wissen. */
    fun forget(c: Context, id: String) { val m = c.getSystemService(NotificationManager::class.java); Store.prefs.getStringSet("warned$id", null)?.mapNotNull(Told::of)?.forEach { m.cancel(it.note) }
        for (n in m.activeNotifications) if (n.notification.extras.getString("place") == id) m.cancel(n.id)
        Store.prefs.edit().apply { remove("warned$id"); for (k in Store.prefs.all.keys) if (k.endsWith("@$id")) remove(k) }.apply(); Shower.forget(c, id) }

    /** Meldet Neues und nimmt Aufgehobenes zurück. Ohne Auskunft bleibt alles, wie es ist. */
    fun warn(c: Context, p: Place, w: Warnings?, s: Settings, off: (Long) -> Int) { if (w == null) return
        val now = nowSec(); val key = "warned" + p.id; val (show, keep, gone) = compare(w.list, Store.prefs.getStringSet(key, emptySet())!!.mapNotNull(Told::of), s.warnLevel, p.id, now)
        for ((x, note) in show) show(c, WARN, note, "${x.title}: ${p.name}", (if (x.to >= OPEN) t("Ab ${stamp(x.from, now, off(x.from))} bis auf Weiteres", "From ${stamp(x.from, now, off(x.from))} until further notice") else t("Von ${stamp(x.from, now, off(x.from))} bis ${stamp(x.to, now, off(x.to))}", "From ${stamp(x.from, now, off(x.from))} to ${stamp(x.to, now, off(x.to))}")) + "\n" + x.text.take(600), "home", p.id, if (x.to >= OPEN) 0 else x.to)
        val m = c.getSystemService(NotificationManager::class.java); for (n in gone) m.cancel(n)
        Store.prefs.edit().putStringSet(key, keep.map { it.toString() }.toSet()).apply() }

    fun check(c: Context, p: Place, r: Report, s: Settings) {
        val now = nowSec(); val pr = Store.prefs; val f = r.forecast; val u = Units(s); val mine = "@${p.id}" // gemerkt wird je Ort
        if (s.notifyWarn) warn(c, p, r.warnings, s, f::off)
        if (now - r.loaded > 2 * 3600) return // Abruf misslungen: aus einer alten Prognose keine Hinweise ableiten
        val main = p.id == Store.places.value.getOrNull(Store.current.value)?.id; if (!main) return
        if (s.notifyShower) Shower.check(c, p, f) // zeigt mehr als der einfache Hinweis und ersetzt ihn
        else if (s.notifyRain) { val at = f.nextRain(now); val last = pr.getLong("rainNoted$mine", 0)
            if (at != null && at - now in 300..3600 && now - last > 3 * 3600) { show(c, INFO, 901, f.rainText(now), p.name, "home", p.id); pr.edit().putLong("rainNoted$mine", now).apply() } }
        val km = r.flash
        if (s.notifyFlash && km != null && km in 0.0..40.0 && now - r.loaded < 900 && now - pr.getLong("flashNoted$mine", 0) > 2 * 3600) { show(c, WARN, 903, if (km < 5) t("Blitze ganz in der Nähe", "Lightning very close") else t("Blitze ${u.distance(km * 1000)} entfernt", "Lightning ${u.distance(km * 1000)} away"), p.name, "home", p.id); pr.edit().putLong("flashNoted$mine", now).apply() }
        if (s.notifyAurora) Ideas.tonight(Store.kp.value, f, now, p.lat, p.lon)?.let { a -> val night = f.date(a.time - 43200).toString()
            if (a.level > 0 && !(a.cloud > 70) && pr.getString("aurora$mine", "") != night) { show(c, INFO, 904, t("Polarlicht möglich ab ${f.hm(a.time)}", "Aurora possible from ${f.hm(a.time)}"), if (a.level == 2) t("Mit freiem Auge, Kp ${u.plain(a.kp, 1)}", "To the naked eye, Kp ${u.plain(a.kp, 1)}") else t("Tief am Horizont, am besten mit der Kamera, Kp ${u.plain(a.kp, 1)}", "Low on the horizon, best with a camera, Kp ${u.plain(a.kp, 1)}"), "home", p.id); pr.edit().putString("aurora$mine", night).apply() } }
        if (s.notifyGolden) Ideas.golden(f, now, p.lat, p.lon).firstOrNull { !it.morning }?.let { g -> val day = f.date(g.from).toString()
            if (g.from - now in -600..4500 && g.cloud in 0.0..75.0 && pr.getString("golden$mine", "") != day) { show(c, INFO, 905, t("Goldene Stunde ${f.hm(g.from)}–${f.hm(g.to)}", "Golden hour ${f.hm(g.from)}–${f.hm(g.to)}"), "${p.name}: ${Ideas.colors(g)}", "home", p.id); pr.edit().putString("golden$mine", day).apply() } }
        val h = f.clock(now); val today = f.date(now).toString()
        if (s.notifyFrost && h in 15.0..22.0 && pr.getString("frost$mine", "") != today) Ideas.frost(f, now)?.let { x ->
            show(c, INFO, 907, t("Frost heute Nacht: ${u.temp(x.min)}", "Frost tonight: ${u.temp(x.min)}"), t("${p.name}: ab ${f.hm(x.from)} friert es. Pflanzen schützen, Scheiben abdecken.", "${p.name}: freezing from ${f.hm(x.from)}. Protect plants, cover the windscreen."), "home", p.id, x.from + 6 * 3600); pr.edit().putString("frost$mine", today).apply() }
        if (s.notifyHeat) Ideas.heat(f, now)?.let { x -> if (pr.getString("heat$mine", "") != "${x.day}") { val feels = if (x.feels >= x.max + 1) t(", gefühlt ${u.temp(x.feels)}", ", feels like ${u.temp(x.feels)}") else ""
            show(c, INFO, 908, (if ("${x.day}" == today) t("Heute Hitze: ", "Heat today: ") else t("Morgen Hitze: ", "Heat tomorrow: ")) + u.temp(x.max) + feels, t("${p.name}: am heißesten um ${f.hm(x.at)}. Früh lüften, viel trinken.", "${p.name}: hottest at ${f.hm(x.at)}. Air rooms early, drink plenty."), "home", p.id, x.at + 6 * 3600); pr.edit().putString("heat$mine", "${x.day}").apply() } }
        if (s.notifyPollen && h in 5.0..12.0 && pr.getString("pollen$mine", "") != today) r.air?.let { Ideas.pollen(it, f, now, s.pollen) }?.let { x ->
            show(c, INFO, 909, t("Starker Pollenflug: ", "High pollen: ") + x.kinds.joinToString(", ") { pollenName(it) }, p.name + ": " + t("am stärksten ${f.hm(x.from)}–${f.hm(x.to)}", "strongest ${f.hm(x.from)}–${f.hm(x.to)}") + (x.calm?.let { t(", ab ${f.hm(it)} deutlich weniger", ", much less from ${f.hm(it)}") } ?: ""), "home", p.id, now + 14 * 3600); pr.edit().putString("pollen$mine", today).apply() }
        if (s.notifyMorning) { val day = today
            if (h >= s.morningHour && h < s.morningHour + 3 && pr.getString("morning", "") != day) { val d = f.days[f.today(now)]
                show(c, INFO, 902, "${p.name}: ${u.temp(d.min)} / ${u.temp(d.max)}", "${kindName(d.code)}. ${f.rainText(now)}. " + t("Böen bis ${u.wind(d.gust)}", "Gusts up to ${u.wind(d.gust)}") + "\n" + Ideas.wear(f, now).joinToString(". "), "home", p.id); pr.edit().putString("morning", day).apply() } }
    }

    fun storms(c: Context) { val pr = Store.prefs; val seen = pr.getStringSet("storms", emptySet())!!; val live = Storms.load(c).filter { it.live }; val told = mutableSetOf<String>()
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

    /** Bringt „Mein Standort“ auf den jetzigen Punkt, wenn es ihn in der Liste gibt. */
    fun follow(a: android.app.Activity) { val old = Store.places.value.firstOrNull { it.gps } ?: return
        find(a) { l -> if (l != null) kotlin.concurrent.thread { val p = place(a, l)
            if (p.lat != old.lat || p.lon != old.lon) a.runOnUiThread { val at = Store.places.value.indexOfFirst { it.gps }; if (at >= 0) { Store.setPlaces(Store.places.value.toMutableList().also { it[at] = p }); Store.refresh(p, true) } } } } }

    /** Aus einem Standort einen Ort machen, auf rund 1 km gerundet; der Name kommt aus der eingebauten Ortsliste. */
    fun place(c: Context, l: Location): Place { Atlas.load(c); val n = Atlas.near(l.latitude, l.longitude)
        return Place("gps", n?.let { t("Bei ${it.name}", "Near ${it.name}") } ?: t("Mein Standort", "My location"), Place.round(l.latitude), Place.round(l.longitude), n?.country.orEmpty(), t("Mein Standort", "My location"), true) }
}
