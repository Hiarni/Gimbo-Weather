package dev.hiarni.gimbo.weather

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.app.job.JobScheduler
import android.app.usage.UsageStatsManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS
import android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS
import android.provider.Settings.ACTION_BATTERY_SAVER_SETTINGS
import android.provider.Settings.ACTION_IGNORE_BACKGROUND_DATA_RESTRICTIONS_SETTINGS
import android.provider.Settings.EXTRA_APP_PACKAGE

/** Merkt sich, wann Hintergrundläufe kamen. Nur auf dem Gerät, höchstens gut einen Tag lang. */
object Runs {
    /** Ein Lauf ([ran]) oder ein neuer Takt. [every] Minuten bis zum nächsten Lauf, 0: nichts geplant. */
    class Mark(val time: Long, val every: Int, val ran: Boolean)
    /** Halbe Stunde der Übersicht: in Ordnung, zu spät, zu spät in der Nacht (Tiefschlaf ist normal), ohne Netz, vom Handy beendet, nichts bekannt. */
    enum class Slot { OK, LATE, SLEEP, OFF, KILL, NONE }

    internal fun parse(s: String) = s.split(';').mapNotNull { x -> val f = x.split(':'); if (f.size == 3) Mark(f[0].toLongOrNull() ?: return@mapNotNull null, f[1].toIntOrNull() ?: return@mapNotNull null, f[2] == "1") else null }
    internal fun text(l: List<Mark>) = l.joinToString(";") { "${it.time}:${it.every}:${if (it.ran) 1 else 0}" }
    /** Der letzte Eintrag vor dem Fenster bleibt: von ihm aus wird die erste Pause gemessen. Eine zurückgestellte Uhr löscht, was in der Zukunft läge. */
    internal fun add(l: List<Mark>, m: Mark): List<Mark> { val old = l.filter { it.time <= m.time }; val from = m.time - 86400; return (listOfNotNull(old.lastOrNull { it.time < from }) + old.filter { it.time >= from } + m).takeLast(300) }

    fun marks() = parse(Store.prefs.getString("runs", "")!!)
    @Synchronized private fun put(m: Mark) = Store.prefs.edit().putString("runs", text(add(marks(), m))).apply()
    /** Hier auch die Einstufung merken: öffnet man die App, gilt sie sofort wieder als viel benutzt. */
    fun ran(c: Context, every: Int) { put(Mark(nowSec(), every, true)); if (Build.VERSION.SDK_INT >= 28) Store.prefs.edit().putBoolean("runRare", c.getSystemService(UsageStatsManager::class.java).appStandbyBucket >= UsageStatsManager.STANDBY_BUCKET_RARE).apply() }
    fun plan(every: Int) { if (every > 0 || (marks().lastOrNull()?.every ?: 0) > 0) put(Mark(nowSec(), every, false)) }

    /** Warum kein Lauf kam: vom Handy beendet ([kill], [sure]: Uhrzeit bekannt) oder kein Netz. */
    class Gap(val from: Long, val to: Long, val kill: Boolean, val sure: Boolean = true)
    internal fun gaps(s: String) = s.split(';').mapNotNull { x -> val f = x.split(':'); if (f.size == 4) Gap(f[0].toLongOrNull() ?: return@mapNotNull null, f[1].toLongOrNull() ?: return@mapNotNull null, f[2] == "K", f[3] == "1") else null }
    internal fun gapText(l: List<Gap>) = l.joinToString(";") { "${it.from}:${it.to}:${if (it.kill) "K" else "N"}:${if (it.sure) 1 else 0}" }
    /** Derselbe Netzausfall wird bei jedem Nachsehen wieder gemeldet, oft länger: überlappende werden einer. Was einen Tag vorbei ist oder in der Zukunft läge, fällt weg. */
    internal fun join(old: List<Gap>, more: List<Gap>, now: Long): List<Gap> { val (kill, off) = (old + more).filter { it.to >= now - 86400 && it.from <= now && it.to > it.from }.partition { it.kill }
        return (kill + merge(off, 0)).sortedBy { it.from }.takeLast(100) }
    private fun merge(l: List<Gap>, space: Long) = l.sortedBy { it.from }.fold(emptyList<Gap>()) { r, g -> val x = r.lastOrNull(); if (x != null && g.from <= x.to + space) r.dropLast(1) + Gap(x.from, maxOf(x.to, g.to), false) else r + g }
    /** Zeiten ohne Netz aus dem Verlauf von Android: Zeitpunkt in Sekunden und worauf der Auftrag seither wartete. */
    internal fun offline(h: List<Pair<Long, Boolean>>, now: Long, since: Long = 0) = h.mapIndexedNotNull { i, (t, off) -> Gap(maxOf(t, since), h.getOrNull(i + 1)?.first ?: now, false).takeIf { off && it.to - it.from >= 60 } }

    /**
     * Liest, warum Läufe ausblieben. Muss vor jedem Anmelden geschehen, danach kennt Android den Verlauf nicht mehr. Fehlt der Auftrag, obwohl einer
     * geplant war, hat das Handy die App beendet: nur dabei löscht Android ihn. „Kein Netz“ meldet Android auch, wenn Energie- oder Datensparen das Netz
     * sperrt; geglaubt wird es nur ab da, wo die App von beidem frei war („runOpen“).
     */
    @Synchronized fun learn(c: Context) { runCatching { val id = Jobs.ID; val js = c.getSystemService(JobScheduler::class.java); val now = nowSec(); val last = marks().lastOrNull() ?: return
        val open = free(c) && c.getSystemService(ConnectivityManager::class.java).restrictBackgroundStatus != ConnectivityManager.RESTRICT_BACKGROUND_STATUS_ENABLED
        val old = Store.prefs.getLong("runOpen", 0); val since = since(open, old, now); if (since != old) Store.prefs.edit().putLong("runOpen", since).apply()
        val more = if (js.getPendingJob(id) == null) { if (last.every == 0) return; val at = if (Build.VERSION.SDK_INT >= 30) c.getSystemService(ActivityManager::class.java).getHistoricalProcessExitReasons(null, 0, 10).filter { it.reason == ApplicationExitInfo.REASON_USER_REQUESTED }.map { it.timestamp / 1000 to it.description.orEmpty() }.let { stopped(it, last.time, now) } else null
                listOf(Gap(at ?: last.time, now, true, at != null)) }
            else if (Build.VERSION.SDK_INT >= 36 && open) offline(js.getPendingJobReasonsHistory(id).map { it.timestampMillis / 1000 to (JobScheduler.PENDING_JOB_REASON_CONSTRAINT_CONNECTIVITY in it.pendingJobReasons) }, now, since)
            else return
        if (more.isNotEmpty()) Store.prefs.edit().putString("runGaps", gapText(join(gaps(Store.prefs.getString("runGaps", "")!!), more, now))).apply() } }
    /** Seit wann weder Energie- noch Datensparen die App bremst, 0: gerade gebremst. */
    internal fun since(open: Boolean, old: Long, now: Long) = if (!open) 0 else if (old in 1..now) old else now
    /** Wann das Handy die App beendet hat, falls Android es sagt. Derselbe Grund steht auch für Wegwischen, Aufräumen im Hintergrund und Updates, dabei bleibt der Auftrag. */
    internal fun stopped(l: List<Pair<Long, String>>, last: Long, now: Long) = l.firstOrNull { (t, text) -> t in last..now && text.contains("stop", true) && !text.contains("install", true) }?.first
    /** Der Netzausfall, den der Text nennt: ein noch laufender ab einer Stunde, sonst der mit dem längsten Stück in den letzten 24 Stunden. Kurzes Aufflackern des Netzes zählt nicht. */
    internal fun outage(l: List<Gap>, now: Long): Gap? { val m = merge(l.filter { !it.kill && it.to > now - 86400 && it.from <= now }, 600); return m.lastOrNull { it.to >= now - 60 && it.to - it.from >= 3600 } ?: m.maxByOrNull { it.to - maxOf(it.from, now - 86400) } }
    /** Die jüngste Beendigung, die im Streifen zu sehen ist. */
    internal fun killed(l: List<Gap>, slots: List<Slot>, now: Long): Gap? { val k = slots.lastIndexOf(Slot.KILL); if (k < 0) return null; val end = now - (47 - k) * 1800L; return l.lastOrNull { it.kill && it.from < end && it.to > end - 1800 } }
    private fun free(c: Context) = c.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(c.packageName)

    /**
     * Die letzten 24 Stunden in halben Stunden. Android darf einen Lauf um den halben Takt verschieben; erst was darüber und über zehn Minuten Spiel
     * hinausgeht, ist zu spät. War das Handy aus ([boot] liegt in der Pause), zählt erst die Zeit seit dem Einschalten. Nach einer Lücke nur neu zu planen
     * oder einzuschalten ist noch kein Lauf: bis zum nächsten bleibt es offen.
     */
    internal fun slots(l: List<Mark>, now: Long, boot: Long, gaps: List<Gap> = emptyList(), hour: (Long) -> Int): List<Slot> {
        fun late(m: Mark, end: Long, from: Long = if (boot > m.time && boot <= end) boot else m.time) = m.every > 0 && end - from > m.every * 90L + 600
        val fresh = BooleanArray(l.size); for (i in 1 until l.size) fresh[i] = !l[i].ran && (fresh[i - 1] || late(l[i - 1], l[i].time, l[i - 1].time))
        return (0 until 48).map { k -> var end = now - (47 - k) * 1800L; val start = end - 1800
            if (l.any { it.ran && it.time > start && it.time <= end }) return@map Slot.OK
            var i = l.indexOfLast { it.time <= end }; if (i < 0) return@map Slot.NONE
            while (fresh[i] && l[i].time > start) end = l[i--].time
            fun inside(g: Gap) = minOf(g.to, end) - maxOf(g.from, start)
            val m = l[i]; if (gaps.any { it.kill && it.sure && inside(it) > 0 } && late(m, end, m.time)) return@map Slot.KILL // auch wenn das Handy danach neu gestartet hat
            if (m.every == 0 || boot > m.time && end <= boot && boot <= (l.getOrNull(i + 1)?.time ?: now)) return@map Slot.NONE // in genau dieser Pause eingeschaltet
            if (!late(m, end)) return@map if (fresh[i] || late(m, end, m.time)) Slot.NONE else Slot.OK
            if (gaps.any { it.kill && inside(it) > 0 }) Slot.KILL else if (gaps.sumOf { if (it.kill) 0L else maxOf(inside(it), 0) } >= (end - start) / 2) Slot.OFF
            else if (hour(start).let { it >= 22 || it < 7 }) Slot.SLEEP else Slot.LATE
        }
    }

    enum class Cause { BATTERY, DATA, SAVER, NOTES, KILLED, UNKNOWN }
    class Row(val name: String, val value: String, val bad: Boolean)
    class State(val title: String, val note: String, val bad: Boolean, val known: Boolean, val slots: List<Slot>, val count: Int, val last: Long, val every: Int, val rows: List<Row>, val cause: Cause?, val free: Boolean)

    /** Der wichtigste Grund, warum Hinweise ausbleiben. [late]: halbe Stunden ohne Lauf. */
    internal fun cause(idle: Boolean, battery: Boolean, mute: Boolean, killed: Boolean, saver: Boolean, data: Boolean, late: Int) = when { idle -> null; battery -> Cause.BATTERY; mute -> Cause.NOTES; killed -> Cause.KILLED; saver -> Cause.SAVER; data -> Cause.DATA; late >= 4 -> Cause.UNKNOWN; else -> null }

    fun state(c: Context): State { learn(c) // sonst endete ein laufender Ausfall beim Öffnen der App
        val s = Store.settings.value; val now = nowSec(); val l = marks(); val boot = now - SystemClock.elapsedRealtime() / 1000
        val gaps = gaps(Store.prefs.getString("runGaps", "")!!)
        val slots = slots(l, now, boot, gaps) { java.time.Instant.ofEpochSecond(it).atZone(java.time.ZoneId.systemDefault()).hour }
        val every = l.lastOrNull()?.every ?: 0; val late = slots.count { it == Slot.LATE }
        val power = c.getSystemService(PowerManager::class.java); val net = c.getSystemService(ConnectivityManager::class.java)
        val free = free(c)
        val shut = Build.VERSION.SDK_INT >= 28 && c.getSystemService(ActivityManager::class.java).isBackgroundRestricted
        // Selten benutzte Apps lässt Android höchstens alle paar Stunden bis einmal am Tag laufen
        val rare = !free && Store.prefs.getBoolean("runRare", false)
        val saver = power.isPowerSaveMode; val data = net.restrictBackgroundStatus; val dataBad = data == ConnectivityManager.RESTRICT_BACKGROUND_STATUS_ENABLED
        val alerts = s.night().alerts() || s.alerts(); val notes = Notes.allowed(c)
        val rows = listOf(
            Row(t("Akku", "Battery"), if (shut) t("Eingeschränkt", "Restricted") else if (free) t("Nicht eingeschränkt", "Unrestricted") else if (rare) t("Stark gebremst", "Heavily limited") else t("Optimiert", "Optimised"), shut || rare),
            Row(t("Benachrichtigungen", "Notifications"), if (notes) t("Erlaubt", "Allowed") else t("Nicht erlaubt", "Not allowed"), !notes && alerts),
            Row(t("Datensparmodus", "Data saver"), if (dataBad) t("An", "On") else if (data == ConnectivityManager.RESTRICT_BACKGROUND_STATUS_WHITELISTED) t("Ausgenommen", "Exempt") else t("Aus", "Off"), dataBad),
            Row(t("Energiesparmodus", "Battery saver"), if (saver) t("An", "On") else t("Aus", "Off"), saver))
        val cause = cause(every == 0 && l.isNotEmpty(), shut || rare, !notes && alerts, Slot.KILL in slots, saver, dataBad, late)
        val off = if (slots.count { it == Slot.OFF } >= 4) outage(gaps, now) else null
        fun at(x: Long) = stamp(x, now, java.util.TimeZone.getDefault().getOffset(x * 1000) / 1000)
        val title = when (cause) {
            Cause.BATTERY -> t("Android bremst die App", "Android is holding the app back"); Cause.NOTES -> t("Hinweise sind nicht erlaubt", "Notices aren't allowed")
            Cause.SAVER -> t("Energiesparmodus bremst", "Battery saver holds it back"); Cause.DATA -> t("Datensparmodus bremst", "Data saver holds it back"); Cause.KILLED -> t("Vom Handy beendet", "Stopped by the phone"); Cause.UNKNOWN -> t("Läufe kommen zu spät", "Runs come late")
            null -> if (every == 0 && l.isNotEmpty()) t("Nichts geplant", "Nothing planned") else if (l.none { it.ran }) t("Wird noch beobachtet", "Still observing") else if (off != null) t("War lange ohne Netz", "Was offline for long") else t("Läuft wie geplant", "Running as planned") }
        val note = when (cause) {
            null -> if (l.isEmpty()) t("Hier steht mehr nach dem ersten Lauf im Hintergrund", "More to see here after the first background run") else if (every == 0) t("Ohne Widgets und Hinweise ruht die App im Hintergrund", "Without widgets and notices the app rests in the background")
                else if (off != null) { if (off.to >= now - 60) t("Kein Netz seit ${at(off.from)}. Sobald wieder Netz da ist, geht es weiter.", "Offline since ${at(off.from)}. It continues once you're back online.")
                    else t("Kein Netz von ${at(off.from)} bis ${at(off.to)}. ", "Offline from ${at(off.from)} to ${at(off.to)}. ") + if (l.any { it.ran && it.time >= off.to - 60 }) t("Seither läuft wieder alles.", "Running again since.") else t("Der nächste Lauf holt alles nach.", "The next run catches up.") }
                else t("Geplant ist etwa alle $every Minuten ein Lauf", "A run is planned about every $every minutes")
            Cause.KILLED -> { val g = killed(gaps, slots, now)!!
                (if (g.sure) t("${at(g.from)} vom Handy beendet. ", "Stopped by the phone ${at(g.from)}. ") else t("Nach ${at(g.from)} vom Handy beendet. ", "Stopped by the phone after ${at(g.from)}. ")) +
                    if (alerts) t("Bis zum Öffnen der App kamen keine Hinweise.", "No notices until you opened the app.") else t("Bis zum Öffnen der App wurde nichts aufgefrischt.", "Nothing was refreshed until you opened the app.") }
            Cause.NOTES -> t("Die App läuft, darf aber nichts melden", "The app runs but may not notify you")
            Cause.DATA -> t("Unterwegs lädt die App im Hintergrund nichts", "On mobile data the app loads nothing in the background")
            else -> t("Hinweise können Stunden zu spät kommen", "Notices can be hours late") }
        return State(title, note, cause != null, l.any { it.ran }, slots, l.count { it.ran && it.time > now - 86400 }, l.lastOrNull { it.ran }?.time ?: 0, every, rows, cause, free)
    }

    /** Auch Redmi und Poco. Diese Handys beenden Apps ohne Autostart trotz „Nicht eingeschränkt“. */
    val xiaomi get() = Build.MANUFACTURER.equals("Xiaomi", ignoreCase = true)

    /** Öffnet die passende Seite der Android-Einstellungen; gibt es sie nicht, die der App. */
    fun open(c: Context, cause: Cause) {
        val app = Uri.parse("package:${c.packageName}"); val details = Intent(ACTION_APPLICATION_DETAILS_SETTINGS, app)
        val i = when (cause) { Cause.SAVER -> Intent(ACTION_BATTERY_SAVER_SETTINGS); Cause.DATA -> Intent(ACTION_IGNORE_BACKGROUND_DATA_RESTRICTIONS_SETTINGS, app); Cause.NOTES -> Intent(ACTION_APP_NOTIFICATION_SETTINGS).putExtra(EXTRA_APP_PACKAGE, c.packageName)
            Cause.KILLED -> if (xiaomi) Intent().setComponent(ComponentName("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity")) else details; else -> details }
        if (runCatching { c.startActivity(i) }.isFailure) runCatching { c.startActivity(details) }
    }
}
