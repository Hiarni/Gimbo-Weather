package dev.hiarni.gimbo.weather

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Bundle
import org.json.JSONObject

/** Laufende Anzeige mit Countdown: bis der Regen kommt, dann bis er aufhört. Ab Android 16 darf das System sie oben in der Leiste hervorheben. */
object Shower {
    const val ID = 906; private const val CHANNEL = "regen"

    /** Was gerade zu zeigen ist; gezählt wird bis [until]. */
    class View(val title: String, val text: String, val until: Long, val coming: Boolean)
    /** Kommt er in der nächsten Stunde oder hört er in den nächsten drei auf? Sonst nichts: ein ganzer Regentag braucht keinen Countdown. */
    fun view(s: Spell, name: String, now: Long, hm: (Long) -> String): View? {
        val what = if (s.snow) t("Schnee", "Snow") else t("Regen", "Rain")
        if (s.from > now + 60) return if (s.from - now > 3600) null else View(t("$what ab ${hm(s.from)}", "$what from ${hm(s.from)}"), "$name · " + if (s.to == null) t("hält länger an", "lasts longer") else t("bis etwa ${hm(s.to)}", "until about ${hm(s.to)}"), s.from, true)
        if (s.to == null || s.to <= now || s.to - now > 3 * 3600) return null
        return View(t("$what hört um ${hm(s.to)} auf", "$what stops at ${hm(s.to)}"), name, s.to, false)
    }

    /** Nach einem Abruf des gewählten Orts: Niederschlag merken und zeigen. */
    fun check(c: Context, p: Place, f: Forecast) {
        if (!Store.settings.value.notifyShower) return; val s = f.spell(nowSec()) ?: return clear(c)
        Store.prefs.edit().putString("shower", JSONObject().put("from", s.from).put("to", s.to ?: 0L).put("snow", s.snow).put("place", p.id).put("name", p.name).put("off", f.off(s.from)).toString()).apply(); show(c)
    }

    fun clear(c: Context) { c.getSystemService(NotificationManager::class.java).cancel(ID); Store.prefs.edit().remove("shower").apply() }

    /** Zeigt den gemerkten Stand; auch zum Umschalten, wenn der Regen beginnt. */
    fun show(c: Context) {
        val m = c.getSystemService(NotificationManager::class.java); val now = nowSec(); val pr = Store.prefs; val o = runCatching { JSONObject(pr.getString("shower", "")!!) }.getOrNull() ?: return
        val s = Spell(o.getLong("from"), o.getLong("to").takeIf { it > 0 }, o.getBoolean("snow"), 0.0); val place = o.getString("place"); val off = o.getInt("off")
        if (!Store.settings.value.notifyShower || Store.places.value.getOrNull(Store.current.value)?.id != place) return clear(c)
        val v = view(s, o.getString("name"), now) { stamp(it, it, off) }
        if (v == null || s.from < pr.getLong("showerOff", 0)) { m.cancel(ID); return }
        m.createNotificationChannel(NotificationChannel(CHANNEL, t("Regen-Countdown", "Rain countdown"), NotificationManager.IMPORTANCE_DEFAULT).apply { setSound(null, null); enableVibration(false) })
        val end = v.until; val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        fun tell(action: String, id: Int) = PendingIntent.getBroadcast(c, id, Intent(c, Receiver::class.java).setAction(action).putExtra("end", end).putExtra("off", s.to ?: (s.from + 6 * 3600)), flags)
        m.notify(ID, Notification.Builder(c, CHANNEL).setSmallIcon(R.drawable.ic_note).setContentTitle(v.title).setContentText(v.text).setOngoing(true).setOnlyAlertOnce(true).setCategory(Notification.CATEGORY_STATUS).setVisibility(Notification.VISIBILITY_PUBLIC)
            .setShowWhen(true).setWhen(v.until * 1000).setUsesChronometer(true).setChronometerCountDown(true).setTimeoutAfter((end - now).coerceAtLeast(1) * 1000)
            .addExtras(Bundle().apply { putBoolean("android.requestPromotedOngoing", true) }).setDeleteIntent(tell("gone", 20_001))
            .setContentIntent(PendingIntent.getActivity(c, 10_000 + ID, Intent(c, MainActivity::class.java).setAction("note$ID").putExtra("tab", "home").putExtra("place", place), flags)).build())
        // Umgeschaltet wird, wenn die Anzeige abläuft: das ist pünktlich. Der Wecker darf zehn Minuten zu spät kommen und ist nur die Absicherung
        if (v.coming) c.getSystemService(AlarmManager::class.java).setWindow(AlarmManager.RTC, v.until * 1000 + 1000, 600_000, tell("turn", 20_002))
    }

    class Receiver : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) { Store.init(c)
            // „gone“ meldet Android beim Wegwischen und beim Ablauf. Weggewischt: für diesen Regen Ruhe
            if (i.action == "turn" || nowSec() >= i.getLongExtra("end", 0) - 3) show(c)
            else Store.prefs.edit().putLong("showerOff", i.getLongExtra("off", 0)).apply() }
    }
}
