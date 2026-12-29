package dev.hiarni.gimbo.weather

import android.app.ActivityManager
import android.app.usage.UsageStatsManager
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
    /** Halbe Stunde der Übersicht: in Ordnung, zu spät, zu spät in der Nacht (Tiefschlaf ist normal), nichts bekannt. */
    enum class Slot { OK, LATE, SLEEP, NONE }

    internal fun parse(s: String) = s.split(';').mapNotNull { x -> val f = x.split(':'); if (f.size == 3) Mark(f[0].toLongOrNull() ?: return@mapNotNull null, f[1].toIntOrNull() ?: return@mapNotNull null, f[2] == "1") else null }
    internal fun text(l: List<Mark>) = l.joinToString(";") { "${it.time}:${it.every}:${if (it.ran) 1 else 0}" }
    /** Der letzte Eintrag vor dem Fenster bleibt: von ihm aus wird die erste Pause gemessen. Eine zurückgestellte Uhr löscht, was in der Zukunft läge. */
    internal fun add(l: List<Mark>, m: Mark): List<Mark> { val old = l.filter { it.time <= m.time }; val from = m.time - 86400; return (listOfNotNull(old.lastOrNull { it.time < from }) + old.filter { it.time >= from } + m).takeLast(300) }

    fun marks() = parse(Store.prefs.getString("runs", "")!!)
    @Synchronized private fun put(m: Mark) = Store.prefs.edit().putString("runs", text(add(marks(), m))).apply()
    /** Hier auch die Einstufung merken: öffnet man die App, gilt sie sofort wieder als viel benutzt. */
    fun ran(c: Context, every: Int) { put(Mark(nowSec(), every, true)); if (Build.VERSION.SDK_INT >= 28) Store.prefs.edit().putBoolean("runRare", c.getSystemService(UsageStatsManager::class.java).appStandbyBucket >= UsageStatsManager.STANDBY_BUCKET_RARE).apply() }
    fun plan(every: Int) { if (every > 0 || (marks().lastOrNull()?.every ?: 0) > 0) put(Mark(nowSec(), every, false)) }

    /**
     * Die letzten 24 Stunden in halben Stunden. Android darf einen Lauf um den halben Takt verschieben; erst was darüber und über zehn Minuten Spiel
     * hinausgeht, ist zu spät. War das Handy aus ([boot] liegt in der Pause), zählt erst die Zeit seit dem Einschalten.
     */
    internal fun slots(l: List<Mark>, now: Long, boot: Long, hour: (Long) -> Int): List<Slot> = (0 until 48).map { k ->
        val end = now - (47 - k) * 1800L; val start = end - 1800
        if (l.any { it.ran && it.time > start && it.time <= end }) return@map Slot.OK
        val m = l.lastOrNull { it.time <= end } ?: return@map Slot.NONE
        val off = boot > m.time && boot <= (l.firstOrNull { it.time > end }?.time ?: now) // in genau dieser Pause eingeschaltet
        if (m.every == 0 || off && end <= boot) return@map Slot.NONE
        if (end - (if (off) boot else m.time) <= m.every * 90L + 600) Slot.OK else if (hour(start).let { it >= 22 || it < 7 }) Slot.SLEEP else Slot.LATE
    }

    enum class Cause { BATTERY, DATA, SAVER, NOTES, UNKNOWN }
    class Row(val name: String, val value: String, val bad: Boolean)
    class State(val title: String, val note: String, val bad: Boolean, val known: Boolean, val slots: List<Slot>, val count: Int, val last: Long, val every: Int, val rows: List<Row>, val cause: Cause?)

    /** Der wichtigste Grund, warum Hinweise ausbleiben. [late]: halbe Stunden ohne Lauf. */
    internal fun cause(idle: Boolean, battery: Boolean, mute: Boolean, saver: Boolean, data: Boolean, late: Int) = when { idle -> null; battery -> Cause.BATTERY; mute -> Cause.NOTES; saver -> Cause.SAVER; data -> Cause.DATA; late >= 4 -> Cause.UNKNOWN; else -> null }

    fun state(c: Context): State {
        val s = Store.settings.value; val now = nowSec(); val l = marks(); val boot = now - SystemClock.elapsedRealtime() / 1000
        val slots = slots(l, now, boot) { java.time.Instant.ofEpochSecond(it).atZone(java.time.ZoneId.systemDefault()).hour }
        val every = l.lastOrNull()?.every ?: 0; val late = slots.count { it == Slot.LATE }
        val power = c.getSystemService(PowerManager::class.java); val net = c.getSystemService(ConnectivityManager::class.java)
        val free = power.isIgnoringBatteryOptimizations(c.packageName)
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
        val cause = cause(every == 0 && l.isNotEmpty(), shut || rare, !notes && alerts, saver, dataBad, late)
        val title = when (cause) {
            Cause.BATTERY -> t("Android bremst die App", "Android is holding the app back"); Cause.NOTES -> t("Hinweise sind nicht erlaubt", "Notices aren't allowed")
            Cause.SAVER -> t("Energiesparmodus bremst", "Battery saver holds it back"); Cause.DATA -> t("Datensparmodus bremst", "Data saver holds it back"); Cause.UNKNOWN -> t("Läufe kommen zu spät", "Runs come late")
            null -> if (every == 0 && l.isNotEmpty()) t("Nichts geplant", "Nothing planned") else if (l.none { it.ran }) t("Wird noch beobachtet", "Still observing") else t("Läuft wie geplant", "Running as planned") }
        val note = when (cause) {
            null -> if (l.isEmpty()) t("Hier steht mehr nach dem ersten Lauf im Hintergrund", "More to see here after the first background run") else if (every == 0) t("Ohne Widgets und Hinweise ruht die App im Hintergrund", "Without widgets and notices the app rests in the background") else t("Geplant ist etwa alle $every Minuten ein Lauf", "A run is planned about every $every minutes")
            Cause.NOTES -> t("Die App läuft, darf aber nichts melden", "The app runs but may not notify you")
            Cause.DATA -> t("Unterwegs lädt die App im Hintergrund nichts", "On mobile data the app loads nothing in the background")
            else -> t("Hinweise können Stunden zu spät kommen", "Notices can be hours late") }
        return State(title, note, cause != null, l.any { it.ran }, slots, l.count { it.ran && it.time > now - 86400 }, l.lastOrNull { it.ran }?.time ?: 0, every, rows, cause)
    }

    /** Öffnet die passende Seite der Android-Einstellungen; gibt es sie nicht, die der App. */
    fun open(c: Context, cause: Cause) {
        val app = Uri.parse("package:${c.packageName}"); val details = Intent(ACTION_APPLICATION_DETAILS_SETTINGS, app)
        val i = when (cause) { Cause.SAVER -> Intent(ACTION_BATTERY_SAVER_SETTINGS); Cause.DATA -> Intent(ACTION_IGNORE_BACKGROUND_DATA_RESTRICTIONS_SETTINGS, app); Cause.NOTES -> Intent(ACTION_APP_NOTIFICATION_SETTINGS).putExtra(EXTRA_APP_PACKAGE, c.packageName); else -> details }
        if (runCatching { c.startActivity(i) }.isFailure) runCatching { c.startActivity(details) }
    }
}
