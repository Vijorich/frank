package app.frank.capture

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import androidx.exifinterface.media.ExifInterface
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayOutputStream
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE) // real raster: Matrix/Canvas transforms must produce real pixels
class ImageEncoderTest {

    private val context: Context = ApplicationProvider.getApplicationContext()

    private fun jpegBytes(w: Int, h: Int): ByteArray {
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.rgb(120, 80, 40))
        }
        val out = ByteArrayOutputStream()
        b.compress(Bitmap.CompressFormat.JPEG, 95, out)
        return out.toByteArray()
    }

    @Test
    fun `orientation rotate 90 swaps dims and normal is identity`() {
        val b = Bitmap.createBitmap(200, 100, Bitmap.Config.ARGB_8888)
        val r = ImageEncoder.applyOrientation(b, ExifInterface.ORIENTATION_ROTATE_90)
        assertEquals(100, r.width)
        assertEquals(200, r.height)
        val same = ImageEncoder.applyOrientation(b, ExifInterface.ORIENTATION_NORMAL)
        assertEquals(200, same.width)
        assertEquals(100, same.height)
    }

    @Test
    fun `mirrored selfie orientation flips horizontally`() {
        val b = Bitmap.createBitmap(2, 1, Bitmap.Config.ARGB_8888).apply {
            setPixel(0, 0, Color.RED)
            setPixel(1, 0, Color.BLUE)
        }
        val flipped = ImageEncoder.applyOrientation(b, ExifInterface.ORIENTATION_FLIP_HORIZONTAL)
        assertEquals(Color.BLUE, flipped.getPixel(0, 0))
        assertEquals(Color.RED, flipped.getPixel(1, 0))
    }

    /** Stored 2×2 grid: [R G / B W] — transpose and anti-transpose produce different
     *  rasterizations, so these pin the two flip+rotate branches against each other. */
    private fun fourColors(): Bitmap = Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888).apply {
        setPixel(0, 0, Color.RED)
        setPixel(1, 0, Color.GREEN)
        setPixel(0, 1, Color.BLUE)
        setPixel(1, 1, Color.WHITE)
    }

    @Test
    fun `exif transpose mirrors across the main diagonal`() {
        val out = ImageEncoder.applyOrientation(fourColors(), ExifInterface.ORIENTATION_TRANSPOSE)
        assertEquals(Color.RED, out.getPixel(0, 0))
        assertEquals(Color.BLUE, out.getPixel(1, 0))
        assertEquals(Color.GREEN, out.getPixel(0, 1))
        assertEquals(Color.WHITE, out.getPixel(1, 1))
    }

    @Test
    fun `exif transverse mirrors across the anti-diagonal`() {
        val out = ImageEncoder.applyOrientation(fourColors(), ExifInterface.ORIENTATION_TRANSVERSE)
        assertEquals(Color.WHITE, out.getPixel(0, 0))
        assertEquals(Color.GREEN, out.getPixel(1, 0))
        assertEquals(Color.BLUE, out.getPixel(0, 1))
        assertEquals(Color.RED, out.getPixel(1, 1))
    }

    @Test
    fun `transparent pixels flatten onto white not black`() {
        val b = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.TRANSPARENT)
            setHasAlpha(true)
        }
        val flat = ImageEncoder.flattenOnWhite(b)
        assertEquals(Color.WHITE, flat.getPixel(0, 0))
    }

    @Test
    fun `opaque bitmap without alpha channel passes through flattening`() {
        val b = Bitmap.createBitmap(1, 1, Bitmap.Config.RGB_565).apply { eraseColor(Color.RED) }
        assertTrue("same instance expected", ImageEncoder.flattenOnWhite(b) === b)
    }

    @Test
    fun `re-encoded jpeg strips gps and other exif metadata`() {
        val src = File.createTempFile("exif-src", ".jpg")
        try {
            src.writeBytes(jpegBytes(1200, 900))
            ExifInterface(src.absolutePath).apply {
                setLatLong(52.5200, 13.4050)
                setAttribute(ExifInterface.TAG_DATETIME_ORIGINAL, "2026:08:22 12:00:00")
                setAttribute(ExifInterface.TAG_MAKE, "TestCamera")
                setAttribute(ExifInterface.TAG_MODEL, "Pixel 999")
                saveAttributes()
            }
            val withExif = src.readBytes()
            val seeded = ExifInterface(withExif.inputStream())
            assertTrue("test precondition: source carries GPS", seeded.latLong != null)

            val enc =
                ImageEncoder.encodeWithBytes(context, Uri.fromFile(src), 1568, 85).getOrThrow()
            val out = ExifInterface(enc.jpegBytes.inputStream())
            assertNull("GPS must be stripped", out.latLong)
            assertNull(out.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL))
            assertNull(out.getAttribute(ExifInterface.TAG_MAKE))
            assertNull(out.getAttribute(ExifInterface.TAG_MODEL))
        } finally {
            src.delete()
        }
    }
}
