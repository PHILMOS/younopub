package fr.younopub.tv

import android.annotation.SuppressLint
import android.app.Activity
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.provider.Settings
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.OrientationEventListener
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.PlayerView
import kotlin.math.abs

/** Le lecteur sur un téléphone : rotation, plein écran, double appui, et la suite sous la vidéo. */
@OptIn(UnstableApi::class)
class TouchPlayer(
    private val activity: Activity,
    private val view: PlayerView,
    private val open: (Item) -> Unit,
    /** 1 pour le Short suivant, -1 pour le précédent. */
    private val changeShort: (Int) -> Unit,
) {
    private val stage = activity.findViewById<View>(R.id.stage)
    private val details = activity.findViewById<View>(R.id.details)
    private val title = activity.findViewById<TextView>(R.id.details_title)
    private val author = activity.findViewById<TextView>(R.id.details_author)
    private val later = activity.findViewById<TextView>(R.id.details_later)
    private val videos = activity.findViewById<LinearLayout>(R.id.details_videos)
    private val seekHint = activity.findViewById<TextView>(R.id.seek_hint)
    private val hideHint = Runnable { seekHint.visibility = View.GONE }

    /** Un Short prend tout l'écran, même à la verticale. */
    private var isShort = false

    private val isWide get() = activity.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE

    /** Le bouton plein écran impose un sens, jusqu'à ce que le téléphone soit tenu dans ce sens. */
    private val tilt = object : OrientationEventListener(activity) {
        override fun onOrientationChanged(degrees: Int) {
            if (degrees == ORIENTATION_UNKNOWN || !follows()) return
            val side = (degrees + 45) / 90 % 4
            // Sur une tablette, le sens naturel peut être l'horizontale : on se fie à celui de l'écran.
            @Suppress("DEPRECATION")
            val shown = (4 - activity.windowManager.defaultDisplay.rotation) % 4
            if (side == shown) release()
        }
    }

    init {
        view.setFullscreenButtonClickListener { turn(wide = !isWide) }
        setUpGestures()
        fit()
    }

    /** Vrai si la rotation automatique est activée. Sinon, seul le bouton plein écran tourne la vidéo. */
    private fun follows() =
        Settings.System.getInt(activity.contentResolver, Settings.System.ACCELEROMETER_ROTATION, 0) == 1

    private fun turn(wide: Boolean) {
        activity.requestedOrientation =
            if (wide) ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE else ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
        tilt.enable()
    }

    private fun release() {
        activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        tilt.disable()
    }

    fun stop() = tilt.disable()

    fun start() {
        if (activity.requestedOrientation != ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED) tilt.enable()
    }

    /** Retour quitte d'abord le plein écran. */
    fun back(): Boolean {
        if (!isWide) return false
        turn(wide = false)
        return true
    }

    /** À chaque rotation. */
    fun fit() {
        val wide = isWide
        val full = wide || isShort
        details.visibility = if (full) View.GONE else View.VISIBLE
        // À la verticale, le titre est sous la vidéo.
        activity.findViewById<View>(R.id.video_title).visibility = if (full) View.VISIBLE else View.INVISIBLE
        val config = activity.resources.configuration
        val height = if (full) ViewGroup.LayoutParams.MATCH_PARENT else activity.dp(config.screenWidthDp * 9 / 16)
        stage.layoutParams = stage.layoutParams.apply { this.height = height }
        view.setFullscreenButtonState(wide)

        // Toujours pris en charge par les versions récentes, et le même code pour toutes.
        @Suppress("DEPRECATION")
        activity.window.decorView.systemUiVisibility = if (!wide) 0 else {
            View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
        }
    }

    /** Un appui montre les commandes, deux appuis à gauche ou à droite avancent ou reculent de 10 s. */
    @SuppressLint("ClickableViewAccessibility") // Le simple appui passe par performClick.
    private fun setUpGestures() {
        val detector = GestureDetector(
            activity,
            object : GestureDetector.SimpleOnGestureListener() {
                override fun onDown(e: MotionEvent) = true

                override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                    if (view.useController) view.performClick()
                    return true
                }

                /** Comme dans YouTube : vers le haut pour le suivant. */
                override fun onFling(e1: MotionEvent?, e2: MotionEvent, velocityX: Float, velocityY: Float): Boolean {
                    val move = e2.y - (e1 ?: return false).y
                    if (!isShort || abs(move) < activity.dp(60) || abs(move) < abs(e2.x - e1.x)) return false
                    changeShort(if (move < 0) 1 else -1)
                    return true
                }

                override fun onDoubleTap(e: MotionEvent): Boolean {
                    val player = view.player ?: return true
                    when {
                        e.x < view.width / 3f -> {
                            player.seekBack()
                            hint("−10 s", Gravity.START)
                        }
                        e.x > view.width * 2 / 3f -> {
                            player.seekForward()
                            hint("+10 s", Gravity.END)
                        }
                        else -> player.playWhenReady = !player.playWhenReady
                    }
                    return true
                }
            },
        )
        view.setOnTouchListener { _, event -> detector.onTouchEvent(event) }
    }

    private fun hint(text: String, side: Int) {
        seekHint.text = text
        (seekHint.layoutParams as FrameLayout.LayoutParams).gravity = side or Gravity.CENTER_VERTICAL
        seekHint.visibility = View.VISIBLE
        seekHint.requestLayout()
        seekHint.removeCallbacks(hideHint)
        seekHint.postDelayed(hideHint, 600)
    }

    fun show(item: Item, next: List<Item>) {
        if (isShort != item.isShort) {
            isShort = item.isShort
            fit()
        }
        title.text = item.title
        author.text = item.author
        // D'un lien, le titre n'est pas encore connu.
        later.visibility = if (item.title.isEmpty()) View.GONE else View.VISIBLE
        fun name() = later.setText(if (Store.isLater(item.url)) R.string.menu_not_later else R.string.menu_later)
        name()
        later.setOnClickListener {
            Store.toggleLater(item)
            name()
        }
        videos.removeAllViews()
        for (video in next) {
            val row = activity.layoutInflater.inflate(R.layout.item_row_touch, videos, false)
            bindCard(row, video)
            row.setOnClickListener { open(video) }
            videos.addView(row)
        }
        details.scrollTo(0, 0)
    }

    /** En pause, le téléphone peut s'éteindre. */
    fun keepAwake(playing: Boolean) {
        val flag = WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
        if (playing) activity.window.addFlags(flag) else activity.window.clearFlags(flag)
    }
}
