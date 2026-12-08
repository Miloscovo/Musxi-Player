package tech.musxi.player.ui.pairing

import android.graphics.Bitmap
import android.graphics.Color
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], manifest = Config.NONE)
class QrCodeDecoderTest {
    private fun renderQrBitmap(content: String, darkColor: Int = Color.BLACK, lightColor: Int = Color.WHITE): Bitmap {
        val size = 280
        val matrix = QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, size, size)
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        for (y in 0 until size) {
            for (x in 0 until size) {
                bitmap.setPixel(x, y, if (matrix.get(x, y)) darkColor else lightColor)
            }
        }
        return bitmap
    }

    @Test
    fun `decodes standard and inverted QR bitmaps with ZXing Core`() {
        val payload = "musxi://pair/v1?h=192.168.1.20&p=51234&s=0123456789abcdef0123456789abcdef&k=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA&c=4829&n=TestPC&m=multi&pl=netease,kugou"
        val standard = renderQrBitmap(payload)
        assertEquals(payload, QrCodeDecoder.decodeBitmap(standard))
        standard.recycle()

        val inverted = renderQrBitmap(payload, darkColor = Color.WHITE, lightColor = Color.BLACK)
        assertEquals(payload, QrCodeDecoder.decodeBitmap(inverted))
        inverted.recycle()
    }

    @Test
    fun `returns null when bitmap has no QR code`() {
        val blank = Bitmap.createBitmap(120, 120, Bitmap.Config.ARGB_8888)
        blank.eraseColor(Color.WHITE)
        assertNull(QrCodeDecoder.decodeBitmap(blank))
        blank.recycle()
    }
}
