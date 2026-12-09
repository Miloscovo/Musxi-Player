package tech.musxi.player.ui.pairing

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import androidx.annotation.RequiresApi
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.InvertedLuminanceSource
import com.google.zxing.LuminanceSource
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.ReaderException
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader

/** Pure open-source ZXing Core QR decoder (Apache-2.0, zero GMS). */
object QrCodeDecoder {
    private const val MAX_GALLERY_EDGE = 1600

    private val hints = mapOf(
        DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE),
        DecodeHintType.TRY_HARDER to true,
        DecodeHintType.CHARACTER_SET to "UTF-8",
    )

    fun decodeYuvPlane(yBytes: ByteArray, width: Int, height: Int, rowStride: Int): String? {
        if (width <= 0 || height <= 0 || rowStride < width || yBytes.size < rowStride * (height - 1) + width) {
            return null
        }
        val compact = if (rowStride == width) {
            yBytes
        } else {
            ByteArray(width * height).also { out ->
                for (row in 0 until height) {
                    System.arraycopy(yBytes, row * rowStride, out, row * width, width)
                }
            }
        }
        val source = PlanarYUVLuminanceSource(compact, width, height, 0, 0, width, height, false)
        return decodeSource(source)
    }

    fun decodeBitmap(bitmap: Bitmap): String? {
        val width = bitmap.width
        val height = bitmap.height
        if (width <= 0 || height <= 0) return null
        val pixels = IntArray(width * height)
        bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
        val source = RGBLuminanceSource(width, height, pixels)
        return decodeSource(source)
    }

    internal fun decodeGalleryBitmap(resolver: ContentResolver, uri: Uri): Bitmap? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            return decodeGalleryBitmap(ImageDecoder.createSource(resolver, uri))
        }

        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        val longest = maxOf(bounds.outWidth, bounds.outHeight).toLong()
        val options = BitmapFactory.Options().apply {
            inSampleSize = 1
            // BitmapFactory expects powers of two. Round up to stay within the edge limit.
            while (longest > MAX_GALLERY_EDGE.toLong() * inSampleSize) inSampleSize *= 2
        }
        return resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
    }

    @RequiresApi(Build.VERSION_CODES.P)
    internal fun decodeGalleryBitmap(source: ImageDecoder.Source): Bitmap =
        ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val width = info.size.width
            val height = info.size.height
            val longest = maxOf(width, height)
            if (longest > MAX_GALLERY_EDGE) {
                decoder.setTargetSize(
                    (width.toLong() * MAX_GALLERY_EDGE / longest).toInt().coerceAtLeast(1),
                    (height.toLong() * MAX_GALLERY_EDGE / longest).toInt().coerceAtLeast(1),
                )
            }
        }

    private fun decodeSource(source: LuminanceSource): String? {
        val reader = QRCodeReader()
        try {
            return reader.decode(BinaryBitmap(HybridBinarizer(source)), hints).text
        } catch (_: ReaderException) {
            // Fall through to inverted-luminance attempt for dark-theme screenshots.
        }
        return try {
            reader.reset()
            reader.decode(BinaryBitmap(HybridBinarizer(InvertedLuminanceSource(source))), hints).text
        } catch (_: ReaderException) {
            null
        }
    }
}
