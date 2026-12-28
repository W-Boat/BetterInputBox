package dev.wboat.betterinputbox.media

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.graphics.PorterDuff
import android.media.ExifInterface
import android.os.Build
import android.util.Base64
import android.util.Base64OutputStream
import java.io.ByteArrayOutputStream
import java.io.File
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

private fun previewLimit(large: Boolean) = if (large) 1280 else 384

/** Check the decoder's own header, independently of file name, reported MIME and byte count. */
internal fun previewSample(width: Int, height: Int, large: Boolean): Int {
    if (width <= 0 || height <= 0) throw MediaFailure("图片损坏或格式不支持。")
    if (maxOf(width, height) > 32_768 || width.toLong() * height > 200_000_000L) {
        throw MediaFailure("图片尺寸过大，请用其他应用打开。")
    }
    var sample = 1
    while (maxOf(width, height) > previewLimit(large) * sample) sample *= 2
    return sample
}

internal suspend fun previewJpeg(file: File, large: Boolean): String {
    val context = currentCoroutineContext()
    context.ensureActive()
    try {
        val bitmap = if (Build.VERSION.SDK_INT >= 28) {
            // ImageDecoder honors EXIF orientation and rejects partial images by default.
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(file)) { decoder, info, _ ->
                val sample = previewSample(info.size.width, info.size.height, large)
                context.ensureActive()
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                decoder.isMutableRequired = true
                decoder.setTargetSampleSize(sample)
            }
        } else {
            decodeLegacy(file, large)
        }
        try {
            context.ensureActive()
            if (maxOf(bitmap.width, bitmap.height) > previewLimit(large)) {
                throw MediaFailure("图片尺寸过大，请用其他应用打开。")
            }
            if (bitmap.hasAlpha()) Canvas(bitmap).drawColor(Color.WHITE, PorterDuff.Mode.DST_OVER)
            // Re-encode only pixels. The WebView never receives the original file or its metadata.
            val bytes = ByteArrayOutputStream()
            bytes.write("data:image/jpeg;base64,".toByteArray(Charsets.US_ASCII))
            Base64OutputStream(bytes, Base64.NO_WRAP).use { out ->
                if (!bitmap.compress(Bitmap.CompressFormat.JPEG, if (large) 85 else 76, out)) {
                    throw MediaFailure("无法生成图片预览。")
                }
            }
            context.ensureActive()
            return bytes.toString("US-ASCII")
        } finally {
            bitmap.recycle()
        }
    } catch (_: OutOfMemoryError) {
        context.ensureActive()
        throw MediaFailure("内存不足，请用其他应用打开图片。")
    }
}

private suspend fun decodeLegacy(file: File, large: Boolean): Bitmap {
    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.path, options)
    options.inSampleSize = previewSample(options.outWidth, options.outHeight, large)
    options.inJustDecodeBounds = false
    options.inMutable = true
    options.inScaled = false
    val rotation = if (options.outMimeType == "image/jpeg") {
        ExifInterface(file.path).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
    } else ExifInterface.ORIENTATION_NORMAL
    currentCoroutineContext().ensureActive()
    val source = BitmapFactory.decodeFile(file.path, options) ?: throw MediaFailure("图片损坏或格式不支持。")
    if (rotation !in ExifInterface.ORIENTATION_FLIP_HORIZONTAL..ExifInterface.ORIENTATION_ROTATE_270) return source
    try {
        val matrix = Matrix().apply {
            when (rotation) {
                ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> setScale(-1f, 1f)
                ExifInterface.ORIENTATION_ROTATE_180 -> setRotate(180f)
                ExifInterface.ORIENTATION_FLIP_VERTICAL -> setScale(1f, -1f)
                ExifInterface.ORIENTATION_TRANSPOSE -> { setRotate(90f); postScale(-1f, 1f) }
                ExifInterface.ORIENTATION_ROTATE_90 -> setRotate(90f)
                ExifInterface.ORIENTATION_TRANSVERSE -> { setRotate(270f); postScale(-1f, 1f) }
                ExifInterface.ORIENTATION_ROTATE_270 -> setRotate(270f)
            }
        }
        return Bitmap.createBitmap(source, 0, 0, source.width, source.height, matrix, true)
    } finally {
        source.recycle()
    }
}
