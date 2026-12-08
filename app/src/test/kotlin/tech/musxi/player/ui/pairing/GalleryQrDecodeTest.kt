package tech.musxi.player.ui.pairing

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.Paint
import android.net.Uri
import android.os.Build
import androidx.test.core.app.ApplicationProvider
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import java.nio.ByteBuffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, manifest = Config.NONE)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class GalleryQrDecodeTest {
    @get:Rule val temporary = TemporaryFolder()
    private val resolver get() = ApplicationProvider.getApplicationContext<Application>().contentResolver
    private val payload = "Musxi gallery QR test"

    @Test fun imageDecoderKeepsQrReadableAtTheTargetEdge() {
        checkGalleryQr(width = 2000, height = 1000, expectedWidth = 1600, expectedHeight = 800)
    }

    @Test fun imageDecoderDoesNotUpscaleSmallImages() {
        checkGalleryQr(width = 400, height = 500, expectedWidth = 400, expectedHeight = 500)
    }

    @Test @Config(sdk = [27])
    fun bitmapFactorySamplesPortraitImageToStayUnderTheTargetEdge() {
        checkGalleryQr(width = 1000, height = 2000, expectedWidth = 500, expectedHeight = 1000)
    }

    @Test @Config(sdk = [27])
    fun bitmapFactoryRejectsAnUnreadableImageHeader() {
        val file = temporary.newFile().apply { writeText("not an image") }
        assertNull(QrCodeDecoder.decodeGalleryBitmap(resolver, Uri.fromFile(file)))
    }

    private fun checkGalleryQr(width: Int, height: Int, expectedWidth: Int, expectedHeight: Int) {
        val file = temporary.newFile()
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        try {
            val canvas = Canvas(bitmap)
            canvas.drawColor(Color.WHITE)
            val paint = Paint().apply { color = Color.BLACK }
            val matrix = QRCodeWriter().encode(payload, BarcodeFormat.QR_CODE, 1, 1)
            val scale = minOf(width, height) / (matrix.width * 2)
            val left = (width - matrix.width * scale) / 2f
            val top = (height - matrix.height * scale) / 2f
            for (y in 0 until matrix.height) {
                for (x in 0 until matrix.width) {
                    if (matrix.get(x, y)) {
                        canvas.drawRect(left + x * scale, top + y * scale,
                            left + (x + 1) * scale, top + (y + 1) * scale, paint)
                    }
                }
            }
            file.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        } finally {
            bitmap.recycle()
        }

        val decoded = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            // Robolectric's native ImageDecoder accepts buffers but cannot decode file descriptors on this host.
            QrCodeDecoder.decodeGalleryBitmap(ImageDecoder.createSource(ByteBuffer.wrap(file.readBytes())))
        } else {
            checkNotNull(QrCodeDecoder.decodeGalleryBitmap(resolver, Uri.fromFile(file)))
        }
        try {
            assertEquals(expectedWidth, decoded.width)
            assertEquals(expectedHeight, decoded.height)
            assertEquals(payload, QrCodeDecoder.decodeBitmap(decoded))
        } finally {
            decoded.recycle()
        }
    }
}
