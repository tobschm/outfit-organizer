package de.schmelzle.outfitorganizer.util

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import android.util.Log
import androidx.exifinterface.media.ExifInterface
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID
import kotlin.math.max

/**
 * Ablage der Outfit-Fotos im internen Speicher:
 * - Original: filesDir/outfits/<uuid>.jpg (Pfad steht in der DB)
 * - Thumbnail: filesDir/outfits/thumbs/<uuid>.jpg (aus dem Originalpfad abgeleitet, nicht in der DB)
 */
object ImageStorage {

    private const val TAG = "ImageStorage"
    private const val THUMB_DIR = "thumbs"
    private const val THUMB_MAX_EDGE = 600
    private const val THUMB_QUALITY = 85

    suspend fun copyToAppStorage(context: Context, uri: Uri): String = withContext(Dispatchers.IO) {
        val destFile = File(outfitsDir(context), "${UUID.randomUUID()}.jpg")
        context.contentResolver.openInputStream(uri)?.use { input ->
            destFile.outputStream().use { output ->
                input.copyTo(output)
            }
        }
        createThumbnail(destFile)
        destFile.absolutePath
    }

    suspend fun delete(path: String) = withContext(Dispatchers.IO) {
        File(path).delete()
        File(thumbPathFor(path)).delete()
    }

    /** Reine String-Operation, kein Dateizugriff: darf auf dem Main-Thread aufgerufen werden. */
    fun thumbPathFor(imagePath: String): String {
        val original = File(imagePath)
        return File(File(original.parentFile, THUMB_DIR), original.name).path
    }

    /** Erzeugt fehlende Thumbnails fuer bereits vorhandene Fotos (Bestand vor Version 1.2). */
    suspend fun ensureThumbnails(context: Context) = withContext(Dispatchers.IO) {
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

            // Groesste Zweierpotenz waehlen, bei der die lange Kante noch >= THUMB_MAX_EDGE bleibt
            var sampleSize = 1
            while (max(bounds.outWidth, bounds.outHeight) / (sampleSize * 2) >= THUMB_MAX_EDGE) {
                sampleSize *= 2
            }
            val decoded = BitmapFactory.decodeFile(
                original.path,
                BitmapFactory.Options().apply { inSampleSize = sampleSize }
            ) ?: return

            val scale = THUMB_MAX_EDGE.toFloat() / max(decoded.width, decoded.height)
            val matrix = exifMatrix(original).apply { if (scale < 1f) postScale(scale, scale) }
            val thumb = Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, matrix, true)

            val thumbFile = File(thumbPathFor(original.path))
            thumbFile.parentFile?.mkdirs()
            // Erst in eine temporaere Datei schreiben und dann umbenennen,
            // damit Coil nie ein halb geschriebenes Thumbnail liest.
            val tmp = File(thumbFile.parentFile, "${thumbFile.name}.tmp")
            tmp.outputStream().use { thumb.compress(Bitmap.CompressFormat.JPEG, THUMB_QUALITY, it) }
            if (!tmp.renameTo(thumbFile)) tmp.delete()

            if (thumb !== decoded) thumb.recycle()
            decoded.recycle()
        } catch (e: Exception) {
            // Ohne Thumbnail laedt die Karte das Original: kein Grund, den Import scheitern zu lassen
            Log.w(TAG, "Thumbnail fuer ${original.name} fehlgeschlagen", e)
        } catch (e: OutOfMemoryError) {
            Log.w(TAG, "Thumbnail fuer ${original.name}: zu wenig Speicher", e)
        }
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
