package yos.music.player.ui.pages.settings.account

import android.graphics.Bitmap
import android.graphics.Color
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter

/** 用 ZXing 在本地生成登录二维码，避免额外请求二维码图片接口。 */
internal fun generateNeteaseQrBitmap(content: String, size: Int = 640): Bitmap? = runCatching {
    val matrix = QRCodeWriter().encode(
        content,
        BarcodeFormat.QR_CODE,
        size,
        size,
        mapOf(
            EncodeHintType.CHARACTER_SET to "UTF-8",
            EncodeHintType.MARGIN to 1
        )
    )
    val pixels = IntArray(size * size) { index ->
        val x = index % size
        val y = index / size
        if (matrix[x, y]) Color.BLACK else Color.WHITE
    }
    Bitmap.createBitmap(pixels, size, size, Bitmap.Config.ARGB_8888)
}.getOrNull()
