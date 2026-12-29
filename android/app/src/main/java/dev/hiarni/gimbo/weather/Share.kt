package dev.hiarni.gimbo.weather

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import java.io.File
import java.time.format.DateTimeFormatter
import kotlin.concurrent.thread

/** Das Wetter als Bild zum Verschicken, 1080 × 1350 Punkte: Landschaft, Tagesbogen, fünf Tage. */
object Share {
    fun image(p: Place, f: Forecast, time: Long): Bitmap {
        val b = Bitmap.createBitmap(1080, 1350, Bitmap.Config.ARGB_8888); val c = Canvas(b); val (up, down) = f.sun(f.days[f.today(time)]); val n = f.at(time); val kind = Kind.of(n.code); val u = Units(Store.settings.value); val look = Look(-1, shadow = true, units = u)
        c.drawBitmap(Sky.bitmap(1080, 1350, 3f, f.clock(time), up, down, kind), 0f, 0f, null); c.scale(3f, 3f); if (Sky.moves(kind)) Sky.weather(c, 360f, 450f, kind, 4f)
        c.drawColor(0x1A000000); fun mid(s: String, y: Float, size: Float, dim: Float = 1f) = Draw.text(c, s, 180f, y, Draw.ink(look, size, look.dim(dim), align = Paint.Align.CENTER), 324f)
        fun box(y: Float, w: Float, h: Float, draw: () -> Unit) { c.save(); c.translate(180 - w / 2, y); draw(); c.restore() }
        mid(p.name, 46f, 29f); mid(f.date(time).format(DateTimeFormatter.ofPattern(t("EEEE, d. MMMM", "EEEE, MMMM d"), words())) + ", " + f.hm(time), 67f, 14.5f, .9f)
        box(80f, 256f, 143f) { Draw.arc(c, 256f, 143f, f, time, look) }
        mid(kindName(n.code, n.day), 252f, 22f); mid(t("Gefühlt ${u.temp(n.feels)}, Wind ${u.wind(n.wind)}", "Feels like ${u.temp(n.feels)}, wind ${u.wind(n.wind)}"), 272f, 14.5f, .9f)
        box(300f, 324f, 109f) { Draw.five(c, 324f, 109f, f, time, look) }
        mid("Gimbo Weather · " + t("Daten: Open-Meteo", "Data: Open-Meteo"), 438f, 11f, .8f); return b
    }

    private val busy = java.util.concurrent.atomic.AtomicBoolean()
    /** Legt das Bild in den Zwischenspeicher und öffnet die Auswahl von Android. */
    fun send(c: Context, p: Place, f: Forecast, time: Long) { if (busy.compareAndSet(false, true)) thread { runCatching {
        Draw.init(c); val dir = File(c.cacheDir, "share").apply { mkdirs() }; dir.listFiles()?.filter { System.currentTimeMillis() - it.lastModified() > 3600_000 }?.forEach { it.delete() }
        val file = File(dir, "${t("Wetter", "Weather")}-$time.jpg"); file.outputStream().use { image(p, f, time).compress(Bitmap.CompressFormat.JPEG, 93, it) }
        val uri = FileProvider.getUriForFile(c, "${c.packageName}.files", file)
        val send = Intent(Intent.ACTION_SEND).setType("image/jpeg").putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION).apply { clipData = ClipData.newRawUri("", uri) }
        c.startActivity(Intent.createChooser(send, t("Wetterbild teilen", "Share weather picture")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }.onFailure { android.os.Handler(android.os.Looper.getMainLooper()).post { android.widget.Toast.makeText(c, t("Das Bild ließ sich nicht erstellen.", "Couldn't create the picture."), android.widget.Toast.LENGTH_LONG).show() } }
        Thread.sleep(700); busy.set(false) } } // bis die Auswahl offen ist, zählt ein zweites Tippen nicht
}

@Composable
fun ShareButton(p: Place, r: Report, time: Long, ink: Color) { val ctx = LocalContext.current
    Box(Modifier.size(44.dp).clip(CircleShape).background(ink.copy(alpha = if (ink == Color.White) .16f else .08f)).clickable { Share.send(ctx, p, r.forecast, time) }, Alignment.Center) { Icon(Icons.Rounded.Share, t("Wetterbild teilen", "Share weather picture"), tint = ink, modifier = Modifier.size(20.dp)) } }
