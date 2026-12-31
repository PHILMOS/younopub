package fr.younopub.tv

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.BitmapDrawable
import android.os.Bundle
import android.widget.ImageView
import android.widget.TextView
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter

/** Montre le QR code qui ouvre la page de [Phone] sur le téléphone. */
class PhoneActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_phone)
    }

    override fun onResume() {
        super.onResume()
        show(triesLeft = 10)
    }

    private fun show(triesLeft: Int) {
        val text = findViewById<TextView>(R.id.address)
        val image = findViewById<ImageView>(R.id.code)
        Tasks.run({ Phone.address()?.let { it to qrCode(it) } }) { result ->
            if (isDestroyed) return@run
            val found = result.getOrNull()
            when {
                found != null -> {
                    text.text = getString(R.string.phone_address, found.first)
                    // Agrandi sans flou : un pixel de l'image est un carré du code.
                    image.setImageDrawable(BitmapDrawable(resources, found.second).apply { isFilterBitmap = false })
                }
                triesLeft > 0 -> text.postDelayed({ show(triesLeft - 1) }, 300)
                else -> text.setText(R.string.phone_offline)
            }
        }
    }

    private fun qrCode(text: String): Bitmap {
        val code = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0, mapOf(EncodeHintType.MARGIN to 2))
        val pixels = IntArray(code.width * code.height) {
            if (code[it % code.width, it / code.width]) Color.BLACK else Color.WHITE
        }
        return Bitmap.createBitmap(pixels, code.width, code.height, Bitmap.Config.ARGB_8888)
    }
}
