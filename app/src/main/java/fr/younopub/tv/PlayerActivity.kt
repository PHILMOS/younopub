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
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionParameters
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.ui.PlayerView
import org.json.JSONArray
import org.json.JSONObject
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamInfoItem

@OptIn(UnstableApi::class)
class PlayerActivity : Activity() {
    private lateinit var item: Item
    private lateinit var view: PlayerView
    private lateinit var title: TextView
    private lateinit var error: TextView
    private lateinit var loading: View
    private lateinit var upNext: View
    private lateinit var upNextTitle: TextView
    private lateinit var upNextCards: LinearLayout

    private var player: ExoPlayer? = null
    private var sources: List<() -> MediaSource> = emptyList()
    private var subtitles: (() -> MediaSource)? = null
    private var sourceIndex = 0
    private var generation = 0

    /** Suite de la playlist ou de la liste d'où vient la vidéo. */
    private var queue: List<Item> = emptyList()
    private var related: List<Item> = emptyList()

    /** Vidéos déjà lues ici : ne pas les reproposer évite de tourner en rond. */
    private val played = HashSet<String>()

    /** Vidéos enchaînées depuis la dernière touche pressée. */
    private var unattended = 0
    private var secondsLeft = 0
    private val countdown = object : Runnable {
        override fun run() {
            if (secondsLeft == 0) {
                unattended++
                suggestions().firstOrNull()?.let { open(it) }
                return
            }
            upNextTitle.text = getString(R.string.up_next_countdown, secondsLeft)
            secondsLeft--
            handler.postDelayed(this, 1000)
        }
    }

    /** Passages pas encore sautés. */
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
        item = Item.fromJson(JSONObject(intent.getStringExtra(EXTRA_ITEM)!!))
        view = findViewById(R.id.player)
        title = findViewById(R.id.video_title)
        error = findViewById(R.id.error)
        loading = findViewById(R.id.loading)
        upNext = findViewById(R.id.up_next)
        upNextTitle = findViewById(R.id.up_next_title)
        upNextCards = findViewById(R.id.up_next_cards)
        queue = readItems(intent.getStringExtra(EXTRA_QUEUE))

        title.text = item.title
        view.setShowSubtitleButton(true)
        view.setShowNextButton(false)
        view.setShowPreviousButton(false)
        view.setControllerVisibilityListener(
            PlayerView.ControllerVisibilityListener { title.visibility = it },
        )
    }

    override fun onStart() {
        super.onStart()
        // De retour sur l'écran de fin : il attend un choix, sans relancer la vidéo.
        if (upNext.visibility != View.VISIBLE) load()
    }

    override fun onStop() {
        super.onStop()
        generation++
        stopCountdown()
        release()
    }

    private fun release() {
        handler.removeCallbacks(sponsorCheck)
        saveProgress()
        player?.release()
        player = null
        view.player = null
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        unattended = 0
        if (upNext.visibility == View.VISIBLE) {
            // Choisir une autre carte prend son temps : on n'enchaîne plus tout seul.
            if (event.keyCode in DIRECTIONS) stopCountdown()
            return super.dispatchKeyEvent(event)
        }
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
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        loading.visibility = View.VISIBLE
        error.visibility = View.GONE
        played += item.url
        related = emptyList()
        loadSponsors(request)
        // Les adresses des flux expirent : on les redemande à chaque ouverture.
        Tasks.run({
            val info = StreamInfo.getInfo(ServiceList.YouTube, item.url)
            Loaded(
                Streams.candidates(info, Store.maxHeight),
                runCatching { Streams.subtitles(info) }
                    .onFailure { Log.w(TAG, "Sous-titres inutilisables", it) }.getOrNull(),
                info.relatedItems.filter { it is StreamInfoItem && !it.isShortFormContent }
                    .mapNotNull { Item.from(it) }.filter { !it.isLive },
            )
        }) { result ->
            if (request != generation || isDestroyed) return@run
            loading.visibility = View.GONE
            result.onSuccess {
                if (it.sources.isEmpty()) {
                    showError(getString(R.string.no_stream))
                } else {
                    sources = it.sources
                    subtitles = it.subtitles.takeIf { !item.isLive }
                    related = it.related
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
        val kinds = Skip.entries.filter { Store.skips(it) }
        if (item.isLive || kinds.isEmpty()) return
        val url = item.url
        Tasks.run({ Sponsors.fetch(url, kinds) }) { result ->
            if (request != generation || isDestroyed) return@run
            result.onSuccess {
                sponsors += it
                handler.post(sponsorCheck)
            }.onFailure { Log.w(TAG, "Passages inconnus : $url", it) }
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
        Toast.makeText(this, segment.kind.message, Toast.LENGTH_SHORT).show()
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
        // Le menu des sous-titres du lecteur modifie ces choix ; on part de ceux de la dernière fois.
        val language = Store.subtitles
        new.trackSelectionParameters = new.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, language == null)
            .setPreferredTextLanguages(*listOfNotNull(language, "fr").distinct().toTypedArray())
            .build()
        new.addListener(listener)
        player = new
        view.player = new
        prepare(if (item.isLive) 0 else Store.positionMs(item.url))
    }

    private fun prepare(positionMs: Long) {
        val current = player ?: return
        val video = sources[sourceIndex]()
        val source = subtitles?.let { MergingMediaSource(video, it()) } ?: video
        if (positionMs > 0) current.setMediaSource(source, positionMs)
        else current.setMediaSource(source)
        current.prepare()
        current.playWhenReady = true
    }

    private val listener = object : Player.Listener {
        override fun onPlaybackStateChanged(playbackState: Int) {
            if (playbackState == Player.STATE_ENDED) showUpNext()
        }

        override fun onTrackSelectionParametersChanged(parameters: TrackSelectionParameters) {
            val chosen = parameters.overrides.values
                .firstOrNull { it.type == C.TRACK_TYPE_TEXT && it.trackIndices.isNotEmpty() }
                ?.let { it.mediaTrackGroup.getFormat(it.trackIndices.first()).language }
            Store.subtitles = when {
                C.TRACK_TYPE_TEXT in parameters.disabledTrackTypes -> null
                else -> chosen ?: Store.subtitles ?: "fr"
            }
        }

        override fun onPlayerError(error: PlaybackException) {
            Log.w(TAG, "Source $sourceIndex en échec", error)
            // Avant la première image, la position du lecteur vaut encore celle demandée.
            val position = if (item.isLive) 0 else player?.currentPosition ?: 0
            if (subtitles != null && Store.subtitles != null) {
                // Les sous-titres sont peut-être en cause : même qualité, sans eux.
                subtitles = null
                prepare(position)
            } else if (sourceIndex + 1 < sources.size) {
                sourceIndex++
                prepare(position)
            } else {
                showError("${error.errorCodeName}\n${error.cause?.message.orEmpty()}")
            }
        }
    }

    // --- Vidéo suivante ---

    private class Loaded(
        val sources: List<() -> MediaSource>,
        val subtitles: (() -> MediaSource)?,
        val related: List<Item>,
    )

    private fun suggestions(): List<Item> =
        (queue.take(1) + related).filter { it.url !in played }.distinctBy { it.url }.take(MAX_SUGGESTIONS)

    private fun showUpNext() {
        val items = suggestions()
        if (items.isEmpty()) return finish()
        view.hideController()
        view.useController = false
        title.visibility = View.GONE
        upNextCards.removeAllViews()
        for (item in items) {
            val card = layoutInflater.inflate(R.layout.item_card, upNextCards, false)
            bindCard(card, item)
            card.isFocusable = true
            card.foreground = getDrawable(R.drawable.card_focus)
            card.setOnClickListener { open(item) }
            val params = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            params.marginEnd = (16 * resources.displayMetrics.density).toInt()
            upNextCards.addView(card, params)
        }
        // Les cartes gardent la même largeur quand il y en a peu.
        upNextCards.weightSum = MAX_SUGGESTIONS.toFloat()
        upNext.visibility = View.VISIBLE
        upNextCards.getChildAt(0).requestFocus()
        if (Store.autoplay && unattended < MAX_UNATTENDED) {
            secondsLeft = COUNTDOWN_SECONDS
            countdown.run()
        } else {
            stopCountdown()
        }
    }

    private fun stopCountdown() {
        handler.removeCallbacks(countdown)
        if (upNext.visibility != View.VISIBLE) return
        upNextTitle.setText(R.string.up_next)
        // Plus rien ne bouge : la TV peut se mettre en veille.
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    private fun open(next: Item) {
        handler.removeCallbacks(countdown)
        release()
        if (next.url == queue.firstOrNull()?.url) queue = queue.drop(1)
        item = next
        intent.putExtra(EXTRA_ITEM, next.toJson().toString()).putExtra(EXTRA_QUEUE, writeItems(queue))
        upNext.visibility = View.GONE
        view.useController = true
        title.text = next.title
        load()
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
        private const val EXTRA_QUEUE = "queue"
        private const val MAX_QUEUE = 50
        private const val MAX_SUGGESTIONS = 4
        private const val COUNTDOWN_SECONDS = 8

        /** Au-delà, on suppose que plus personne ne regarde. */
        private const val MAX_UNATTENDED = 5
        private val DIRECTIONS = KeyEvent.KEYCODE_DPAD_UP..KeyEvent.KEYCODE_DPAD_RIGHT
        private const val SPONSOR_CHECK_MS = 250L

        /** [queue] : les vidéos à lire ensuite. */
        fun start(context: Context, item: Item, queue: List<Item> = emptyList()) {
            context.startActivity(
                Intent(context, PlayerActivity::class.java)
                    .putExtra(EXTRA_ITEM, item.toJson().toString())
                    .putExtra(EXTRA_QUEUE, writeItems(queue.take(MAX_QUEUE))),
            )
        }

        private fun writeItems(items: List<Item>) =
            JSONArray().apply { items.forEach { put(it.toJson()) } }.toString()

        private fun readItems(json: String?): List<Item> {
            val array = JSONArray(json ?: "[]")
            return (0 until array.length()).map { Item.fromJson(array.getJSONObject(it)) }
        }
    }
}
