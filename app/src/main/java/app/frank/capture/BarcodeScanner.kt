package app.frank.capture

import android.graphics.BitmapFactory
import app.frank.nutrition.normalizeBarcode
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

object BarcodeScanner {

    // Same product-code formats the previous ML Kit scanner accepted; no 2D
    // formats on purpose, so behaviour for users is unchanged.
    private val formats = listOf(
        BarcodeFormat.EAN_13,
        BarcodeFormat.EAN_8,
        BarcodeFormat.UPC_A,
        BarcodeFormat.UPC_E,
    )

    suspend fun detect(jpegBytes: ByteArray): String? = withContext(Dispatchers.Default) {
        val bmp =
            BitmapFactory.decodeByteArray(jpegBytes, 0, jpegBytes.size) ?: return@withContext null
        try {
            val pixels = IntArray(bmp.width * bmp.height)
            bmp.getPixels(pixels, 0, bmp.width, 0, 0, bmp.width, bmp.height)
            val source = RGBLuminanceSource(bmp.width, bmp.height, pixels)
            val bitmap = BinaryBitmap(HybridBinarizer(source))
            // MultiFormatReader is not thread-safe: a fresh reader per call on
            // the Default dispatcher avoids sharing it across coroutines.
            val reader = MultiFormatReader()
            val hints = mapOf(DecodeHintType.POSSIBLE_FORMATS to formats)
            runCatching { reader.decode(bitmap, hints) }
                .getOrNull()
                ?.let { normalizeBarcode(it.text) }
        } finally {
            bmp.recycle()
        }
    }
}
