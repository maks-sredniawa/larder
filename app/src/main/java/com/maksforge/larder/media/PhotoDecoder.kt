package com.maksforge.larder.media

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.media.ExifInterface
import android.os.Build
import androidx.annotation.RequiresApi
import java.io.File
import java.io.IOException

private const val LONGEST_SIDE = 4096

/** The photo upright and at most [LONGEST_SIDE] pixels long, or null when this phone cannot read its format. */
fun decodePhoto(file: File): Bitmap? =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) decodeModern(file) else decodeOld(file)

@RequiresApi(Build.VERSION_CODES.P)
private fun decodeModern(file: File): Bitmap? =
    try {
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(file)) { decoder, info, _ ->
            val longest = maxOf(info.size.width, info.size.height)
            if (longest > LONGEST_SIDE) {
                val scale = LONGEST_SIDE.toFloat() / longest
                decoder.setTargetSize(
                    (info.size.width * scale).toInt().coerceAtLeast(1),
                    (info.size.height * scale).toInt().coerceAtLeast(1),
                )
            }
        }
    } catch (e: IOException) {
        null
    }

private fun decodeOld(file: File): Bitmap? {
    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.path, options)
    options.inJustDecodeBounds = false
    options.inSampleSize = sampleSize(maxOf(options.outWidth, options.outHeight))
    val bitmap = BitmapFactory.decodeFile(file.path, options) ?: return null
    val turn = turnOf(file) ?: return bitmap
    return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, turn, true)
}

internal fun sampleSize(longest: Int): Int {
    var size = 1
    while (longest / size > LONGEST_SIDE) size *= 2
    return size
}

/** Cameras store the picture as the sensor lay and note how to turn it; BitmapFactory ignores the note. */
private fun turnOf(file: File): Matrix? {
    val orientation =
        try {
            ExifInterface(file.path).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
        } catch (e: IOException) {
            return null
        }
    val matrix = Matrix()
    when (orientation) {
        ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.setScale(-1f, 1f)
        ExifInterface.ORIENTATION_ROTATE_180 -> matrix.setRotate(180f)
        ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.setScale(1f, -1f)
        ExifInterface.ORIENTATION_TRANSPOSE -> {
            matrix.setRotate(90f)
            matrix.postScale(-1f, 1f)
        }
        ExifInterface.ORIENTATION_ROTATE_90 -> matrix.setRotate(90f)
        ExifInterface.ORIENTATION_TRANSVERSE -> {
            matrix.setRotate(-90f)
            matrix.postScale(-1f, 1f)
        }
        ExifInterface.ORIENTATION_ROTATE_270 -> matrix.setRotate(-90f)
        else -> return null
    }
    return matrix
}
