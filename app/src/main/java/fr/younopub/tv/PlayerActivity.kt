package fr.younopub.tv

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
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
import org.schabi.newpipe.extractor.stream.StreamSegment
import java.text.NumberFormat
import java.util.Locale

@OptIn(UnstableApi::class)
class PlayerActivity : Activity() {
    private lateinit var item: Item
    private lateinit var view: PlayerView
    private lateinit var title: TextView
    private lateinit var topBar: View
    private lateinit var chaptersButton: View
    private lateinit var speedButton: TextView

    /** Sur un téléphone, il y en a un autre sous la vidéo. */
    private lateinit var hearts: List<View>
    private lateinit var error: TextView
    private lateinit var loading: View
    private lateinit var upNext: View
    private lateinit var upNextTitle: TextView
    private lateinit var upNextCards: LinearLayout

    /** Seulement sur un téléphone. */
    private var touch: TouchPlayer? = null

    private var player: ExoPlayer? = null
    private var sources: List<() -> MediaSource> = emptyList()
    private var subtitles: (() -> MediaSource)? = null
    private var sourceIndex = 0
    private var generation = 0

    /** Suite de la playlist ou de la liste d'où vient la vidéo. */
    private var queue: List<Item> = emptyList()
    private var related: List<Item> = emptyList()
    private var chapters: List<StreamSegment> = emptyList()

    /** Gardée pour les vidéos enchaînées, mais pas pour celles qu'on ouvre ensuite. */
    private var speed = 1f

    /** Vidéos déjà lues ici : ne pas les reproposer évite de tourner en rond. */
    private val played = HashSet<String>()

    /** Vidéos ajoutées à la suite depuis le téléphone : elles passent avant le reste de la liste, dans l'ordre d'ajout. */
    private val requested = HashSet<String>()

    /** Vidéos importées dont le titre a déjà été demandé pour le téléphone. */
    private val titled = HashSet<String>()

    /** Les Shorts quittés pour le suivant, pour y revenir. */
    private val before = ArrayList<Item>()
    private val hideTitle = Runnable { if (!view.isControllerFullyVisible) topBar.visibility = View.GONE }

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
        setScreen(R.layout.activity_player, R.layout.activity_player_touch)
        item = Item.fromJson(JSONObject(intent.getStringExtra(EXTRA_ITEM)!!))
        view = findViewById(R.id.player)
        title = findViewById(R.id.video_title)
        error = findViewById(R.id.error)
        loading = findViewById(R.id.loading)
        upNext = findViewById(R.id.up_next)
        upNextTitle = findViewById(R.id.up_next_title)
        if (!isTouch) upNextCards = findViewById(R.id.up_next_cards)
        queue = readItems(intent.getStringExtra(EXTRA_QUEUE))

        title.text = item.title
        topBar = findViewById(R.id.top_bar)
        chaptersButton = findViewById(R.id.chapters)
        speedButton = findViewById(R.id.speed)
        chaptersButton.setOnClickListener { showChapters() }
        speedButton.setOnClickListener { showSpeeds() }
        hearts = listOfNotNull(findViewById(R.id.favorite), findViewById(R.id.details_favorite))
        hearts.forEach { heart ->
            heart.setOnClickListener {
                Store.toggleFavorite(item)
                refreshButtons()
            }
        }
        view.setShowSubtitleButton(true)
        view.setShowNextButton(false)
        view.setShowPreviousButton(false)
        view.setControllerVisibilityListener(
            PlayerView.ControllerVisibilityListener { topBar.visibility = it },
        )
        if (isTouch) {
            touch = TouchPlayer(this, view, ::playNow, ::changeShort)
            findViewById<View>(R.id.up_next_play).setOnClickListener { suggestions().firstOrNull()?.let(::playNow) }
            findViewById<View>(R.id.up_next_cancel).setOnClickListener { stopCountdown() }
        }
        if (item.isShort && queue.isNotEmpty() && Store.firstShort()) {
            Toast.makeText(this, if (isTouch) R.string.shorts_hint_touch else R.string.shorts_hint, Toast.LENGTH_LONG).show()
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        touch?.fit()
    }

    override fun onStart() {
        super.onStart()
        touch?.start()
        // De retour sur l'écran de fin : il attend un choix, sans relancer la vidéo.
        if (upNext.visibility != View.VISIBLE) load()
    }

    override fun onStop() {
        super.onStop()
        generation++
        stopCountdown()
        release()
        touch?.stop()
    }

    private fun release() {
        handler.removeCallbacks(sponsorCheck)
        handler.removeCallbacks(hideTitle)
        saveProgress()
        player?.release()
        player = null
        view.player = null
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        unattended = 0
        return super.dispatchTouchEvent(event)
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        @Suppress("DEPRECATION")
        if (touch?.back() != true) super.onBackPressed()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        unattended = 0
        // Un geste sur un téléphone, pas une touche : le lecteur n'a pas à l'intercepter.
        if (isTouch && event.keyCode == KeyEvent.KEYCODE_BACK) return super.dispatchKeyEvent(event)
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
        // Un Short, commandes masquées : haut / bas passent au précédent ou au suivant.
        if (item.isShort && !view.isControllerFullyVisible) {
            val step = when (event.keyCode) {
                KeyEvent.KEYCODE_DPAD_UP -> -1
                KeyEvent.KEYCODE_DPAD_DOWN -> 1
                else -> 0
            }
            if (step != 0) {
                if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) changeShort(step)
                return true
            }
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
        chapters = emptyList()
        refreshButtons()
        // Les commandes restent masquées au début d'un Short : seul son titre s'affiche un moment.
        view.controllerAutoShow = !item.isShort
        if (item.isShort) {
            view.hideController()
            topBar.visibility = View.VISIBLE
        }
        touch?.show(item, following(MAX_LISTED))
        loadSponsors(request)
        // Les adresses des flux expirent : on les redemande à chaque ouverture.
        Tasks.run({
            val info = StreamInfo.getInfo(ServiceList.YouTube, item.url)
            Loaded(
                Item.from(info),
                Streams.candidates(info, Store.maxHeight),
                runCatching { Streams.subtitles(info) }
                    .onFailure { Log.w(TAG, "Sous-titres inutilisables", it) }.getOrNull(),
                info.relatedItems.filter { it is StreamInfoItem && !it.isShortFormContent }
                    .mapNotNull { Item.from(it) }.filter { !it.isLive },
                info.streamSegments.orEmpty(),
            )
        }) { result ->
            if (request != generation || isDestroyed) return@run
            loading.visibility = View.GONE
            result.onSuccess {
                // Envoyée par un lien depuis le téléphone, elle arrive sans titre.
                if (item.title.isEmpty()) {
                    item = it.item.copy(url = item.url)
                    intent.putExtra(EXTRA_ITEM, item.toJson().toString())
                    title.text = item.title
                    refreshButtons()
                }
                if (it.sources.isEmpty()) {
                    showError(getString(R.string.no_stream))
                } else {
                    sources = it.sources
                    subtitles = it.subtitles.takeIf { !item.isLive }
                    // Après les Shorts, retour à la liste.
                    related = if (item.isShort) emptyList() else it.related
                    chapters = it.chapters
                    refreshButtons()
                    touch?.show(item, following(MAX_LISTED))
                    sourceIndex = 0
                    // Les Shorts défilent vite : ils chasseraient les autres vidéos de l'historique.
                    if (item.isShort) handler.postDelayed(hideTitle, TITLE_MS) else Store.addToHistory(item)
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
        // Débrancher un casque met en pause, au lieu de passer sur le haut-parleur.
        new.setHandleAudioBecomingNoisy(isTouch)
        // Le menu des sous-titres du lecteur modifie ces choix ; on part de ceux de la dernière fois.
        val language = Store.subtitles
        new.trackSelectionParameters = new.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, language == null)
            .setPreferredTextLanguages(*listOfNotNull(language, "fr").distinct().toTypedArray())
            .build()
        if (!item.isLive) new.setPlaybackSpeed(speed)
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
            if (playbackState != Player.STATE_ENDED) return
            if (!item.isShort || !Store.autoplay || queue.firstOrNull()?.isShort != true) return showUpNext()
            // Un Short suit l'autre sans attendre, une fois cet appel terminé : il ferme le lecteur.
            val ended = player
            handler.post { if (ended != null && player === ended) changeShort(1) }
        }

        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            touch?.keepAwake(playWhenReady)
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

        /** Le menu du lecteur la règle aussi. */
        override fun onPlaybackParametersChanged(playbackParameters: PlaybackParameters) {
            if (item.isLive) return
            speed = playbackParameters.speed
            refreshButtons()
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

    // --- Favori, chapitres et vitesse ---

    private fun refreshButtons() {
        chaptersButton.visibility = if (chapters.isEmpty()) View.GONE else View.VISIBLE
        speedButton.visibility = if (item.isLive) View.GONE else View.VISIBLE
        speedButton.text = getString(R.string.speed_button, speedName(speed))
        val isFavorite = Store.isFavorite(item.url)
        for (heart in hearts) {
            // D'un lien, le titre n'est pas encore connu.
            heart.visibility = if (item.title.isEmpty()) View.GONE else View.VISIBLE
            heart.isActivated = isFavorite
            heart.contentDescription = getString(if (isFavorite) R.string.menu_not_favorite else R.string.menu_favorite)
        }
    }

    private fun speedName(speed: Float) = NumberFormat.getInstance(Locale.FRENCH).format(speed)

    private fun showChapters() {
        val position = player?.currentPosition ?: return
        val names = chapters.map { "${formatDuration(it.startTimeSeconds.toLong())}   ${it.title}" }
        val now = chapters.indexOfLast { it.startTimeSeconds * 1000L <= position }
        AlertDialog.Builder(this)
            .setTitle(R.string.chapters)
            .setSingleChoiceItems(names.toTypedArray(), now) { dialog, which ->
                player?.seekTo(chapters[which].startTimeSeconds * 1000L)
                view.hideController()
                dialog.dismiss()
            }
            .show()
    }

    private fun showSpeeds() {
        AlertDialog.Builder(this)
            .setTitle(R.string.speed)
            .setSingleChoiceItems(
                SPEEDS.map { getString(R.string.speed_value, speedName(it)) }.toTypedArray(),
                SPEEDS.indexOf(speed),
            ) { dialog, which ->
                player?.setPlaybackSpeed(SPEEDS[which])
                view.hideController()
                dialog.dismiss()
            }
            .show()
    }

    // --- Vidéo suivante ---

    /** Envoyée depuis le téléphone : elle remplace celle en cours. */
    fun playNow(new: Item) {
        unattended = 0
        open(new)
    }

    // --- Télécommande du téléphone ---

    /** Ce que la page du téléphone affiche. */
    fun state(): JSONObject {
        val current = player
        val next = upcoming().take(MAX_QUEUE).map(Details::of)
        next.filter { it.title.isEmpty() && titled.add(it.url) }.forEach { Details.load(it, { !isDestroyed }) {} }
        val marks = JSONArray()
        chapters.forEach { marks.put(JSONObject().put("title", it.title).put("at", it.startTimeSeconds * 1000L)) }
        return JSONObject()
            .put("url", item.url)
            .put("favorite", Store.isFavorite(item.url))
            .put("title", item.title)
            .put("author", item.author)
            .put("live", item.isLive)
            .put("ended", isEnded)
            .put("playing", current != null && !isEnded && current.playWhenReady)
            .put("position", current?.currentPosition ?: 0)
            .put("duration", current?.duration?.coerceAtLeast(0) ?: 0)
            .put("next", suggestions().firstOrNull()?.let { Details.of(it).title } ?: JSONObject.NULL)
            .put("chapters", marks)
            .put("queue", JSONArray(next.map { it.toJson() }))
    }

    private val isEnded get() = upNext.visibility == View.VISIBLE

    /** La suite de la liste, sans les vidéos suggérées. */
    private fun upcoming() = queue.filter { it.isShort || it.url !in played }

    /** Renvoie faux si la demande n'a pas de sens pour ce qui est à l'écran. */
    fun command(name: String, value: String): Boolean {
        unattended = 0
        val current = player
        when (name) {
            "toggle" -> when {
                isEnded -> return command("next", "")
                current == null -> return false
                else -> current.playWhenReady = !current.playWhenReady
            }
            "seek", "goto" -> {
                val amount = value.toLongOrNull()
                if (amount == null || current == null || isEnded || item.isLive || current.duration <= 0) return false
                val target = if (name == "seek") current.currentPosition + amount else amount
                current.seekTo(target.coerceIn(0, current.duration))
            }
            "next" -> open(suggestions().firstOrNull() ?: return false)
            "pick" -> open(upcoming().firstOrNull { it.url == value } ?: return false)
            // L'adresse évite de toucher à la vidéo suivante si elle vient de commencer.
            "favorite", "unfavorite" -> {
                if (value != item.url || item.title.isEmpty()) return false
                if (Store.isFavorite(value) != (name == "favorite")) Store.toggleFavorite(item)
                refreshButtons()
            }
            "remove" -> changeQueue(queue.filter { it.url != value })
            else -> return false
        }
        return true
    }

    /** Lit la vidéo après celle en cours et celles déjà demandées. */
    fun playAfter(new: Item) {
        unattended = 0
        played -= new.url
        val others = queue.filter { it.url != new.url }
        val index = others.indexOfLast { it.url in requested } + 1
        requested += new.url
        changeQueue(others.take(index) + new + others.drop(index))
    }

    private fun changeQueue(new: List<Item>) {
        queue = new
        intent.putExtra(EXTRA_QUEUE, writeItems(queue))
        // La suite est à l'écran : elle change aussi.
        if (isEnded) showUpNext() else touch?.show(item, following(MAX_LISTED))
    }

    private class Loaded(
        val item: Item,
        val sources: List<() -> MediaSource>,
        val subtitles: (() -> MediaSource)?,
        val related: List<Item>,
        val chapters: List<StreamSegment>,
    )

    private fun suggestions(): List<Item> =
        (upcoming().take(1) + related).filter { it.isShort || it.url !in played }.distinctBy { it.url }.take(MAX_SUGGESTIONS)

    /** Sous la vidéo, sur un téléphone : toute la liste en cours, puis les vidéos suggérées. */
    private fun following(max: Int): List<Item> =
        (queue + related).filter { it.url !in played }.distinctBy { it.url }.take(max)

    private fun showUpNext() {
        val items = suggestions()
        if (items.isEmpty()) return finish()
        view.hideController()
        view.useController = false
        topBar.visibility = View.GONE
        upNext.visibility = View.VISIBLE
        if (isTouch) findViewById<TextView>(R.id.up_next_name).text = Details.of(items.first()).title else showCards(items)
        if (Store.autoplay && unattended < MAX_UNATTENDED) {
            secondsLeft = COUNTDOWN_SECONDS
            countdown.run()
        } else {
            stopCountdown()
        }
    }

    private fun showCards(items: List<Item>) {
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
        upNextCards.getChildAt(0).requestFocus()
    }

    private fun stopCountdown() {
        handler.removeCallbacks(countdown)
        if (upNext.visibility != View.VISIBLE) return
        upNextTitle.setText(R.string.up_next)
        // Plus rien ne bouge : la TV peut se mettre en veille.
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    /** Passe au Short suivant de la liste ([step] = 1) ou revient au précédent (-1). */
    private fun changeShort(step: Int) {
        unattended = 0
        if (step > 0) {
            open(queue.firstOrNull() ?: return)
        } else {
            val previous = before.removeLastOrNull() ?: return
            queue = listOf(item) + queue
            open(previous, isBack = true)
        }
    }

    private fun open(next: Item, isBack: Boolean = false) {
        if (item.isShort && !isBack) before += item
        handler.removeCallbacks(countdown)
        release()
        // Choisie plus loin dans la liste, elle continue à partir de là. Sinon, la liste reste entière.
        queue = queue.drop(queue.indexOfFirst { it.url == next.url } + 1)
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
        if (item.isLive || item.isShort || duration <= 0) return
        // Presque au début ou presque à la fin : on repartira de zéro.
        if (position < 10_000 || current.playbackState == Player.STATE_ENDED ||
            position > duration * 95 / 100
        ) {
            Store.clearProgress(item.url)
        } else {
            Store.saveProgress(item.url, position, duration)
        }
        WatchNext.sync(this)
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
        private const val MAX_LISTED = 20
        private const val COUNTDOWN_SECONDS = 8

        /** Durée d'affichage du titre d'un Short. */
        private const val TITLE_MS = 3000L

        /** Au-delà, on suppose que plus personne ne regarde. */
        private const val MAX_UNATTENDED = 5
        private val DIRECTIONS = KeyEvent.KEYCODE_DPAD_UP..KeyEvent.KEYCODE_DPAD_RIGHT
        private val SPEEDS = listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f)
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
