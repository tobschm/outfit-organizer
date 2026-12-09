package de.schmelzle.outfitorganizer.util

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.RectF
import android.net.Uri
import android.util.Log
import androidx.exifinterface.media.ExifInterface
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.util.UUID
import kotlin.math.max

/**
 * Ablage der Outfit-Fotos im internen Speicher:
 * - Original: filesDir/outfits/<uuid>.jpg (Pfad steht in der DB)
 * - Thumbnail: filesDir/outfits/thumbs_v2/<uuid>.jpg (aus dem Originalpfad abgeleitet, nicht in der DB)
 */
object ImageStorage {

    private const val TAG = "ImageStorage"
    // Bei geaenderter Erzeugung den Namen hochzaehlen, damit der Backfill alles neu schreibt
    private const val THUMB_DIR = "thumbs_v2"
    private const val OLD_THUMB_DIR = "thumbs"
    // Das Thumbnail soll eine 3:4-Karte ohne Hochskalieren fuellen
    private const val THUMB_MIN_WIDTH = 720
    private const val THUMB_MIN_HEIGHT = 960
    // Obergrenze fuer die lange Kante, damit Panoramen nicht riesig werden
    private const val THUMB_MAX_EDGE = 2000
    private const val THUMB_QUALITY = 85

    // Schuetzt Schreiben und Loeschen von Thumbnails gegeneinander (Import, Backfill, Loeschen)
    private val thumbLock = Any()

    suspend fun copyToAppStorage(context: Context, uri: Uri): String = withContext(Dispatchers.IO) {
        val destFile = File(outfitsDir(context), "${UUID.randomUUID()}.jpg")
        // Erst unter anderem Namen kopieren, damit der Backfill nie ein halbes Original sieht
        val partFile = File(destFile.parentFile, "${destFile.name}.part")
        try {
            val source = context.contentResolver.openInputStream(uri)
                ?: throw IOException("Foto kann nicht geoeffnet werden")
            source.use { input ->
                partFile.outputStream().use { output ->
                    input.copyTo(output)
                }
            }
            if (!partFile.renameTo(destFile)) throw IOException("Foto kann nicht gespeichert werden")
        } catch (e: Exception) {
            partFile.delete() // keine Teildatei zuruecklassen
            throw e
        }
        createThumbnail(destFile)
        destFile.absolutePath
    }

    suspend fun delete(path: String) = withContext(Dispatchers.IO) {
        synchronized(thumbLock) {
            File(path).delete()
            File(thumbPathFor(path)).delete()
        }
    }

    /** Reine String-Operation, kein Dateizugriff: darf auf dem Main-Thread aufgerufen werden. */
    fun thumbPathFor(imagePath: String): String {
        val original = File(imagePath)
        return File(File(original.parentFile, THUMB_DIR), original.name).path
    }

    /** Erzeugt fehlende Thumbnails fuer bereits vorhandene Fotos (Bestand vor Version 1.2). */
    suspend fun ensureThumbnails(context: Context) = withContext(Dispatchers.IO) {
        File(outfitsDir(context), OLD_THUMB_DIR).deleteRecursively()
        outfitsDir(context).listFiles { f -> f.isFile && f.extension == "jpg" }?.forEach { original ->
            if (!File(thumbPathFor(original.path)).exists()) createThumbnail(original)
        }
    }

    private fun outfitsDir(context: Context): File =
        File(context.filesDir, "outfits").also { it.mkdirs() }

    private fun createThumbnail(original: File) {
        try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(original.path, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return

            // Masse so betrachten, wie das Bild nach der EXIF-Drehung angezeigt wird
            val matrix = exifMatrix(original)
            val oriented = RectF(0f, 0f, bounds.outWidth.toFloat(), bounds.outHeight.toFloat())
            matrix.mapRect(oriented)
            val scale = minOf(
                max(THUMB_MIN_WIDTH / oriented.width(), THUMB_MIN_HEIGHT / oriented.height()),
                THUMB_MAX_EDGE / max(oriented.width(), oriented.height()),
                1f
            )

            // Groesste Zweierpotenz, bei der das dekodierte Bild noch nicht kleiner als das Ziel ist
            var sampleSize = 1
            while (sampleSize * 2 * scale <= 1f) sampleSize *= 2
            val decoded = BitmapFactory.decodeFile(
                original.path,
                BitmapFactory.Options().apply { inSampleSize = sampleSize }
            ) ?: return

            val remaining = scale * sampleSize
            if (remaining < 1f) matrix.postScale(remaining, remaining)
            val scaled = Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, matrix, true)
            val thumb = onWhite(scaled)

            val thumbFile = File(thumbPathFor(original.path))
            thumbFile.parentFile?.mkdirs()
            // Erst in eine temporaere Datei schreiben und nur bei Erfolg umbenennen,
            // damit nie ein halb geschriebenes Thumbnail liegen bleibt.
            val tmp = File(thumbFile.parentFile, "${thumbFile.name}.tmp")
            synchronized(thumbLock) {
                // Wurde das Foto waehrend der Erzeugung geloescht, nichts mehr schreiben
                if (original.exists()) {
                    try {
                        val written = tmp.outputStream().use {
                            thumb.compress(Bitmap.CompressFormat.JPEG, THUMB_QUALITY, it)
                        }
                        if (written) tmp.renameTo(thumbFile)
                    } finally {
                        tmp.delete() // nach erfolgreichem Umbenennen wirkungslos
                    }
                }
            }

            setOf(decoded, scaled, thumb).forEach { it.recycle() }
        } catch (e: Exception) {
            // Ohne Thumbnail laedt die Karte das Original: kein Grund, den Import scheitern zu lassen
            Log.w(TAG, "Thumbnail fuer ${original.name} fehlgeschlagen", e)
        } catch (e: OutOfMemoryError) {
            Log.w(TAG, "Thumbnail fuer ${original.name}: zu wenig Speicher", e)
        }
    }

    /** JPEG kennt keine Transparenz: ohne weissen Untergrund wuerde sie schwarz. */
    private fun onWhite(source: Bitmap): Bitmap {
        if (!source.hasAlpha()) return source
        val result = Bitmap.createBitmap(source.width, source.height, Bitmap.Config.ARGB_8888)
        Canvas(result).apply {
            drawColor(Color.WHITE)
            drawBitmap(source, 0f, 0f, null)
        }
        return result
    }

    /** Uebernimmt die EXIF-Ausrichtung, da Hochformat-Fotos sonst gedreht im Thumbnail landen. */
    private fun exifMatrix(file: File): Matrix {
        val matrix = Matrix()
        val orientation = try {
            ExifInterface(file.path).getAttributeInt(
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_NORMAL
            )
        } catch (e: Exception) {
            ExifInterface.ORIENTATION_NORMAL
        }
        when (orientation) {
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.setScale(-1f, 1f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.setRotate(180f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.setScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> { matrix.setRotate(90f); matrix.postScale(-1f, 1f) }
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.setRotate(90f)
            ExifInterface.ORIENTATION_TRANSVERSE -> { matrix.setRotate(-90f); matrix.postScale(-1f, 1f) }
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.setRotate(-90f)
        }
        return matrix
    }
}
