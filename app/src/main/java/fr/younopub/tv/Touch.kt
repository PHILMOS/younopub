package fr.younopub.tv

import android.app.Activity
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.os.Build
import android.util.AttributeSet
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.widget.FrameLayout

/** Téléphone ou tablette. Une TV garde l'interface à la télécommande, même si son écran est tactile. */
val Context.isTouch: Boolean
    get() {
        val config = resources.configuration
        return config.touchscreen == Configuration.TOUCHSCREEN_FINGER &&
            config.uiMode and Configuration.UI_MODE_TYPE_MASK != Configuration.UI_MODE_TYPE_TELEVISION &&
            !packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK)
    }

/** À la place de setContentView : sur un téléphone, l'écran laisse la place des barres d'Android. */
fun Activity.setScreen(layout: Int, touchLayout: Int = layout) {
    if (!isTouch) return setContentView(layout)
    setTheme(R.style.AppTheme_Touch)
    setContentView(touchLayout)
    fitBars(findViewById<ViewGroup>(android.R.id.content).getChildAt(0))
}

/** Depuis Android 15, l'application s'étend sous les barres. Avant, ces marges sont déjà déduites : elles valent zéro. */
private fun fitBars(root: View) {
    val (left, top, right, bottom) = listOf(root.paddingLeft, root.paddingTop, root.paddingRight, root.paddingBottom)
    root.setOnApplyWindowInsetsListener { _, insets ->
        if (Build.VERSION.SDK_INT >= 30) {
            val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            root.setPadding(left + bars.left, top + bars.top, right + bars.right, bottom + bars.bottom)
        }
        insets
    }
}

fun Context.dp(value: Int) = (value * resources.displayMetrics.density).toInt()

/** Aussi haut que l'exige une image 16:9, ou 9:16 si [isTall]. */
class WideFrame(context: Context, attrs: AttributeSet?) : FrameLayout(context, attrs) {
    var isTall = false
        set(value) {
            field = value
            requestLayout()
        }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = MeasureSpec.getSize(widthMeasureSpec)
        val height = if (isTall) width * 16 / 9 else width * 9 / 16
        super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY))
    }
}
