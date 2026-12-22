package com.agelectronica.doctor4assistant.ui

import android.graphics.Bitmap
import android.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter

object QrCodeGenerator {
    internal fun matrix(content: String, sizePx: Int) = QRCodeWriter().encode(
        content, BarcodeFormat.QR_CODE, sizePx, sizePx, mapOf(EncodeHintType.MARGIN to 4)
    )

    fun generate(content: String, sizePx: Int = 220): ImageBitmap? {
        return runCatching {
            val bits = matrix(content, sizePx)
            val pixels = IntArray(bits.width * bits.height) { i ->
                if (bits[i % bits.width, i / bits.width]) Color.BLACK else Color.WHITE
            }
            val bmp = Bitmap.createBitmap(pixels, bits.width, bits.height, Bitmap.Config.RGB_565)
            bmp.asImageBitmap()
        }.getOrNull()
    }
}
