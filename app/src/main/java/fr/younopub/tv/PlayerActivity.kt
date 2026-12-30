package fr.younopub.tv

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.widget.TextView
import android.widget.Toast
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.ui.PlayerView
import org.json.JSONObject
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.stream.StreamInfo

@OptIn(UnstableApi::class)
class PlayerActivity : Activity() {
    private lateinit var item: Item
    private lateinit var view: PlayerView
    private lateinit var title: TextView
    private lateinit var error: TextView
    private lateinit var loading: View

    private var player: ExoPlayer? = null
    private var sources: List<() -> MediaSource> = emptyList()
    private var sourceIndex = 0
    private var generation = 0

    /** Passages sponsorisés pas encore sautés. */
    private val sponsors = ArrayList<Segment>()
    private val handler = Handler(Looper.getMainLooper())
    private val sponsorCheck = object : Runnable {
        override fun run() {
            skipSponsor()
            if (sponsors.isNotEmpty()) handler.postDelayed(this, SPONSOR_CHECK_MS)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_player)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        item = Item.fromJson(JSONObject(intent.getStringExtra(EXTRA_ITEM)!!))
        view = findViewById(R.id.player)
        title = findViewById(R.id.video_title)
        error = findViewById(R.id.error)
        loading = findViewById(R.id.loading)

        title.text = item.title
        view.setShowNextButton(false)
        view.setShowPreviousButton(false)
        view.setControllerVisibilityListener(
            PlayerView.ControllerVisibilityListener { title.visibility = it },
        )
    }

    override fun onStart() {
        super.onStart()
        load()
    }

    override fun onStop() {
        super.onStop()
        generation++
        handler.removeCallbacks(sponsorCheck)
        saveProgress()
        player?.release()
        player = null
        view.player = null
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        // Retour masque d'abord les commandes, puis quitte la vidéo.
        if (event.keyCode == KeyEvent.KEYCODE_BACK && view.isControllerFullyVisible) {
            if (event.action == KeyEvent.ACTION_UP) view.hideController()
            return true
        }
        // Commandes masquées : gauche / droite avancent ou reculent de 10 s.
        val current = player
        if (current != null && !view.isControllerFullyVisible && event.action == KeyEvent.ACTION_DOWN) {
            when (event.keyCode) {
                KeyEvent.KEYCODE_DPAD_LEFT -> { current.seekBack(); return true }
                KeyEvent.KEYCODE_DPAD_RIGHT -> { current.seekForward(); return true }
            }
        }
        return view.dispatchKeyEvent(event) || super.dispatchKeyEvent(event)
    }

    private fun load() {
        val request = ++generation
        loading.visibility = View.VISIBLE
        error.visibility = View.GONE
        loadSponsors(request)
        // Les adresses des flux expirent : on les redemande à chaque ouverture.
        Tasks.run({
            Streams.candidates(StreamInfo.getInfo(ServiceList.YouTube, item.url), Store.maxHeight)
        }) { result ->
            if (request != generation || isDestroyed) return@run
            loading.visibility = View.GONE
            result.onSuccess {
                if (it.isEmpty()) {
                    showError(getString(R.string.no_stream))
                } else {
                    sources = it
                    sourceIndex = 0
                    Store.addToHistory(item)
                    play()
                }
            }.onFailure {
                Log.e(TAG, "Extraction impossible : ${item.url}", it)
                showError(it.message ?: it.javaClass.simpleName)
            }
        }
    }

    /** En parallèle de la vidéo : une panne de SponsorBlock ne doit ni la retarder ni la bloquer. */
    private fun loadSponsors(request: Int) {
        sponsors.clear()
        if (item.isLive || !Store.skipSponsors) return
        Tasks.run({ Sponsors.fetch(item.url) }) { result ->
            if (request != generation || isDestroyed) return@run
            result.onSuccess {
                sponsors += it
                handler.post(sponsorCheck)
            }.onFailure { Log.w(TAG, "Sponsors inconnus : ${item.url}", it) }
        }
    }

    private fun skipSponsor() {
        val current = player ?: return
        if (!current.isPlaying || current.duration <= 0) return
        val position = current.currentPosition
        val segment = sponsors.firstOrNull { position >= it.startMs && position < it.endMs } ?: return
        // Sauté une seule fois : revenir en arrière permet de regarder le passage.
        sponsors -= segment
        current.seekTo(segment.endMs.coerceAtMost(current.duration))
        Toast.makeText(this, R.string.sponsor_skipped, Toast.LENGTH_SHORT).show()
    }

    private fun play() {
        val new = ExoPlayer.Builder(this)
            .setSeekBackIncrementMs(10_000)
            .setSeekForwardIncrementMs(10_000)
            .build()
        val attributes = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
            .build()
        new.setAudioAttributes(attributes, true)
        new.addListener(listener)
        player = new
        view.player = new
        prepare(if (item.isLive) 0 else Store.positionMs(item.url))
    }

    private fun prepare(positionMs: Long) {
        val current = player ?: return
        val source = sources[sourceIndex]()
        if (positionMs > 0) current.setMediaSource(source, positionMs)
        else current.setMediaSource(source)
        current.prepare()
        current.playWhenReady = true
    }

    private val listener = object : Player.Listener {
        override fun onPlaybackStateChanged(playbackState: Int) {
            if (playbackState == Player.STATE_ENDED) finish()
        }

        override fun onPlayerError(error: PlaybackException) {
            Log.w(TAG, "Source $sourceIndex en échec", error)
            if (sourceIndex + 1 < sources.size) {
                // Avant la première image, la position du lecteur vaut encore celle demandée.
                val position = if (item.isLive) 0 else player?.currentPosition ?: 0
                sourceIndex++
                prepare(position)
            } else {
                showError("${error.errorCodeName}\n${error.cause?.message.orEmpty()}")
            }
        }
    }

    private fun saveProgress() {
        val current = player ?: return
        val position = current.currentPosition
        val duration = current.duration
        if (item.isLive || duration <= 0) return
        // Presque au début ou presque à la fin : on repartira de zéro.
        if (position < 10_000 || current.playbackState == Player.STATE_ENDED ||
            position > duration * 95 / 100
        ) {
            Store.clearProgress(item.url)
        } else {
            Store.saveProgress(item.url, position, duration)
        }
    }

    private fun showError(text: String) {
        loading.visibility = View.GONE
        error.text = text
        error.visibility = View.VISIBLE
    }

    companion object {
        private const val TAG = "YouNoPub"
        private const val EXTRA_ITEM = "item"
        private const val SPONSOR_CHECK_MS = 250L

        fun start(context: Context, item: Item) {
            context.startActivity(
                Intent(context, PlayerActivity::class.java)
                    .putExtra(EXTRA_ITEM, item.toJson().toString()),
            )
        }
    }
}
