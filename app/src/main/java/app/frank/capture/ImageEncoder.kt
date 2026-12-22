package app.frank.capture

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.net.Uri
import android.util.Base64
import androidx.core.graphics.createBitmap
import androidx.core.graphics.scale
import androidx.exifinterface.media.ExifInterface
import java.io.ByteArrayOutputStream

object ImageEncoder {

    class EncodedPhoto(
        val attachment: PhotoAttachment,
        val jpegBytes: ByteArray,
    )

    fun encode(
        ctx: Context,
        uri: Uri,
        maxLongSide: Int = 1568,
        quality: Int = 85,
    ): Result<PhotoAttachment> =
        encodeWithBytes(ctx, uri, maxLongSide, quality).map { it.attachment }

    fun encodeWithBytes(
        ctx: Context,
        uri: Uri,
        maxLongSide: Int = 1568,
        quality: Int = 85,
    ): Result<EncodedPhoto> = runCatching {
        val orientation = ctx.contentResolver.openInputStream(uri)?.use {
            ExifInterface(it).getAttributeInt(
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_NORMAL,
            )
        } ?: ExifInterface.ORIENTATION_NORMAL
        val srcOpts = ctx.contentResolver.openInputStream(uri)?.use { stream ->
            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeStream(stream, null, opts)
            if (opts.outWidth <= 0 || opts.outHeight <= 0) error("undecodable image")
            opts
        } ?: throw IllegalArgumentException("unreadable uri: $uri")
        var sample = 1
        while (maxOf(srcOpts.outWidth, srcOpts.outHeight) / sample > maxLongSide * 2) sample *= 2
        val src = ctx.contentResolver.openInputStream(uri)?.use { stream ->
            BitmapFactory.decodeStream(
                stream,
                null,
                BitmapFactory.Options().apply { inSampleSize = sample })
        } ?: error("undecodable image")
        val out = ByteArrayOutputStream()
        val (w, h) = normalizeAndCompress(src, orientation, maxLongSide, quality, out)
        val bytes = out.toByteArray()
        val attachment = PhotoAttachment(
            uri = uri.toString(),
            width = w,
            height = h,
            sizeBytes = bytes.size.toLong(),
            dataUrl = "data:image/jpeg;base64," + Base64.encodeToString(bytes, Base64.NO_WRAP),
        )
        EncodedPhoto(attachment, bytes)
    }

    private fun normalizeAndCompress(
        src: Bitmap,
        orientation: Int,
        maxLongSide: Int,
        quality: Int,
        out: ByteArrayOutputStream,
    ): Pair<Int, Int> {
        val oriented = applyOrientation(src, orientation)
        val scaled = scaledTo(oriented, maxLongSide)
        if (scaled !== oriented) oriented.recycle()
        val flat = flattenOnWhite(scaled)
        val w = flat.width
        val h = flat.height
        try {
            if (!flat.compress(Bitmap.CompressFormat.JPEG, quality, out)) {
                throw IllegalStateException("jpeg compress failed")
            }
        } finally {
            flat.recycle()
        }
        return w to h
    }

    internal fun applyOrientation(b: Bitmap, orientation: Int): Bitmap {
        if (orientation == ExifInterface.ORIENTATION_NORMAL ||
            orientation == ExifInterface.ORIENTATION_UNDEFINED
        ) {
            return b
        }
        val matrix = Matrix().apply {
            when (orientation) {
                ExifInterface.ORIENTATION_ROTATE_90 -> postRotate(90f)
                ExifInterface.ORIENTATION_ROTATE_180 -> postRotate(180f)
                ExifInterface.ORIENTATION_ROTATE_270 -> postRotate(270f)
                ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> postScale(-1f, 1f)
                ExifInterface.ORIENTATION_FLIP_VERTICAL -> postScale(1f, -1f)
                ExifInterface.ORIENTATION_TRANSPOSE -> {
                    postRotate(90f); postScale(-1f, 1f)
                }

                else -> { // ORIENTATION_TRANSVERSE
                    postRotate(270f); postScale(-1f, 1f)
                }
            }
        }
        val out = Bitmap.createBitmap(b, 0, 0, b.width, b.height, matrix, true)
        if (out !== b) b.recycle()
        return out
    }

    internal fun flattenOnWhite(b: Bitmap): Bitmap {
        if (!b.hasAlpha()) return b
        val out = createBitmap(b.width, b.height, Bitmap.Config.ARGB_8888)
        Canvas(out).apply {
            drawColor(Color.WHITE)
            drawBitmap(b, 0f, 0f, null)
        }
        b.recycle()
        return out
    }

    private fun scaledTo(b: Bitmap, maxLongSide: Int): Bitmap {
        val long = maxOf(b.width, b.height)
        if (long <= maxLongSide) return b
        val scale = maxLongSide.toFloat() / long
        return b.scale(
            (b.width * scale).toInt().coerceAtLeast(1),
            (b.height * scale).toInt().coerceAtLeast(1),
        )
    }
}
