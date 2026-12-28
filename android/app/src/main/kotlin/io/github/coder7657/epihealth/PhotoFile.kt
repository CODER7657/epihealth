package io.github.coder7657.epihealth

import android.content.ContentResolver
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.core.content.FileProvider
import io.github.coder7657.epihealth.core.GreyPicture
import java.io.File
import java.io.IOException

/** About as long as this, because a whole label then still has readable small print. */
private const val LONGEST_SIDE = 2_400
private const val SHORTEST_LONG_SIDE = 1_000

/** The one file that the phone's camera app writes for us. */
class CameraFile(
    private val context: Context,
) {
    private val file = File(context.cacheDir, "label/photo.jpg")

    fun address(): Uri {
        file.parentFile?.mkdirs()
        return FileProvider.getUriForFile(context, "${context.packageName}.photos", file)
    }

    fun delete() {
        file.delete()
    }
}

/** Null when there is no picture, or a broken one. */
fun ContentResolver.greyPicture(address: Uri): GreyPicture? =
    try {
        (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) decoded(address) else sampled(address))?.grey()
    } catch (_: IOException) {
        null
    } catch (_: SecurityException) {
        // The person took the photo away again, or another app no longer shares it.
        null
    } catch (_: IllegalArgumentException) {
        null
    }

/** It also turns the photo upright. */
@RequiresApi(Build.VERSION_CODES.P)
private fun ContentResolver.decoded(address: Uri): Bitmap =
    ImageDecoder.decodeBitmap(ImageDecoder.createSource(this, address)) { decoder, info, _ ->
        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        decoder.setTargetSampleSize(sampleOf(info.size.width, info.size.height))
    }

private fun ContentResolver.sampled(address: Uri): Bitmap? {
    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    openInputStream(address)?.use { BitmapFactory.decodeStream(it, null, options) }
    if (options.outWidth <= 0 || options.outHeight <= 0) return null
    options.inSampleSize = sampleOf(options.outWidth, options.outHeight)
    options.inJustDecodeBounds = false
    return openInputStream(address)?.use { BitmapFactory.decodeStream(it, null, options) }
}

private fun sampleOf(
    width: Int,
    height: Int,
) = maxOf(1, (maxOf(width, height) + LONGEST_SIDE - SHORTEST_LONG_SIDE) / LONGEST_SIDE)

private fun Bitmap.grey(): GreyPicture {
    val grey = ByteArray(width * height)
    val row = IntArray(width)
    for (y in 0 until height) {
        getPixels(row, 0, width, 0, y, width, 1)
        for (x in 0 until width) {
            val pixel = row[x]
            // As bright as the eye sees them.
            val light = (Color.red(pixel) * 299 + Color.green(pixel) * 587 + Color.blue(pixel) * 114) / 1000
            grey[y * width + x] = light.toByte()
        }
    }
    val picture = GreyPicture(width, height, grey)
    recycle()
    return picture
}
