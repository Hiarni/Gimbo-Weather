package dev.hiarni.gimbo.weather

import android.content.Context
import android.graphics.Bitmap
import java.io.File

/** Feste Zeit und eigene Beispieldaten für die README-Bilder; nur in Debug-Bauten einschaltbar. */
object Demo {
    @Volatile var clock: Long = 0
    fun now() = if (clock > 0) clock else nowSec()

    /** Alle Widgets als Bilder nach files/widgets, für Vorschau und README. */
    fun widgets(c: Context) { val d = File(c.filesDir, "widgets").apply { mkdirs() }
        for (k in WidgetKind.entries) runCatching { File(d, "${k.name.lowercase()}.png").outputStream().use { Widgets.preview(c, k, WidgetLook(), 3f).compress(Bitmap.CompressFormat.PNG, 100, it) } } }
}
