package app.lyfra.util

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import app.lyfra.core.data.DatabaseKeyStore
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * The URL to paste into Claude (Settings → Connectors → Add custom connector). Its key is
 * HMAC-SHA256(device token, "lyfra-connector-v1"), which the relay recomputes, so nothing new is stored anywhere.
 */
object Connector {
    fun key(deviceToken: String): String {
        val mac = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(deviceToken.toByteArray(), "HmacSHA256")) }
        return mac.doFinal("lyfra-connector-v1".toByteArray()).joinToString("") { "%02x".format(it) }
    }

    /** Null until the relay URL and device token are set (Settings → AI connection). */
    fun url(ctx: Context): String? {
        val keys = DatabaseKeyStore(ctx)
        val relay = keys.getSecret("relay_url")?.trimEnd('/') ?: return null
        val token = keys.getSecret("device_token") ?: return null
        return "$relay/mcp/${key(token)}"
    }

    fun qr(text: String, size: Int = 640): Bitmap {
        val m = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, size, size, mapOf(EncodeHintType.MARGIN to 1))
        val px = IntArray(size * size) { i -> if (m[i % size, i / size]) Color.BLACK else Color.WHITE }
        return Bitmap.createBitmap(px, size, size, Bitmap.Config.ARGB_8888)
    }
}
