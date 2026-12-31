package dev.hiarni.gimbo.weather

import android.content.Context
import java.io.File
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

/** Letzte Antworten der Dienste: beim nächsten Öffnen sofort da, während die neuen laden. Android darf den Ordner jederzeit leeren. */
object Keep {
    private const val MAX = 40
    private fun dir(c: Context) = File(c.cacheDir, "net").apply { mkdirs() }

    /** Inhalt und Alter in Sekunden; null, wenn nichts da, unlesbar oder älter als [max] ist. */
    fun read(c: Context, name: String, max: Long): Pair<ByteArray, Long>? = read(dir(c), name, max, nowSec())
    internal fun read(dir: File, name: String, max: Long, now: Long): Pair<ByteArray, Long>? { val f = File(dir, Tiles.sha(name)); val age = now - f.lastModified() / 1000; if (!f.exists() || age !in 0..max) return null
        return runCatching { GZIPInputStream(f.inputStream().buffered()).use { it.readBytes() } to age }.onFailure { f.delete() }.getOrNull() }

    /** Merkt sich eine Antwort. Ohne Platz bleibt es beim alten Stand. */
    fun write(c: Context, name: String, data: ByteArray) { runCatching { write(dir(c), name, data) } }
    internal fun write(dir: File, name: String, data: ByteArray) { val f = File(dir, Tiles.sha(name)); val tmp = File(dir, f.name + "." + Thread.currentThread().id)
        try { GZIPOutputStream(tmp.outputStream()).use { it.write(data) }; check(tmp.renameTo(f)) } finally { tmp.delete() }
        dir.listFiles().orEmpty().sortedByDescending { it.lastModified() }.drop(MAX).forEach { it.delete() } }
}
