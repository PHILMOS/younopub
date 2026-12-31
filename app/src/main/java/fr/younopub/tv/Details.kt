package fr.younopub.tv

import android.util.Log
import org.json.JSONObject
import org.schabi.newpipe.extractor.services.youtube.YoutubeParsingHelper
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/**
 * Titre, chaîne et durée des vidéos importées, que l'export de Google ne donne pas. Ils sont demandés à YouTube
 * quand la carte s'affiche, puis gardés : tout demander d'un coup pourrait faire bloquer la connexion par YouTube.
 */
object Details {
    /** Titre donné à une vidéo supprimée ou privée. */
    const val UNAVAILABLE = "Vidéo indisponible"
    private const val PLAYER = "https://www.youtube.com/youtubei/v1/player?prettyPrint=false"
    private const val PAUSE_NS = 60 * 1_000_000_000L

    private val pool = Executors.newFixedThreadPool(2)
    private val known = ConcurrentHashMap<String, Item>()

    /** Après un échec, on laisse YouTube tranquille un moment. */
    @Volatile
    private var failedAt: Long? = null

    /** La vidéo avec son titre, s'il est connu. */
    fun of(item: Item): Item = if (item.isVideo && item.title.isEmpty()) known[item.url] ?: item else item

    /** [isWanted] : faux si la carte montre autre chose entre-temps. [done] est appelé sur le thread principal. */
    fun load(item: Item, isWanted: () -> Boolean, done: (Item) -> Unit) {
        pool.execute {
            val paused = failedAt?.let { System.nanoTime() - it < PAUSE_NS } ?: false
            if (!isWanted() || paused) return@execute
            val full = try {
                known.getOrPut(item.url) { fetch(item) }
            } catch (e: Exception) {
                Log.w("YouNoPub", "Titre inconnu : ${item.url}", e)
                failedAt = System.nanoTime()
                return@execute
            }
            // Rappeler la carte sans titre la ferait redemander sans fin.
            if (full.title.isEmpty()) return@execute
            Tasks.ui {
                Store.setDetails(full)
                if (isWanted()) done(full)
            }
        }
    }

    /** Bloquant (réseau). Échoue si YouTube ne répond pas. */
    internal fun fetch(item: Item): Item {
        val client = JSONObject().put("clientName", "WEB").put("clientVersion", YoutubeParsingHelper.getClientVersion())
            .put("hl", "fr").put("gl", "FR")
        val body = JSONObject()
            .put("context", JSONObject().put("client", client))
            .put("videoId", item.url.substringAfter("v="))
        val response = Http.postWithContentTypeJson(PLAYER, emptyMap(), body.toString().toByteArray())
        if (response.responseCode() != 200) throw IOException("YouTube a répondu ${response.responseCode()}")
        // Même quand YouTube refuse la lecture sans compte, cette réponse décrit la vidéo.
        val video = JSONObject(response.responseBody()).optJSONObject("videoDetails")
        val title = video?.optString("title").orEmpty()
        if (video == null || title.isEmpty()) return fromEmbed(item)
        val channel = video.optString("channelId")
        return item.copy(
            title = title,
            author = video.optString("author"),
            authorUrl = if (channel.isEmpty()) "" else "https://www.youtube.com/channel/$channel",
            durationSec = video.optLong("lengthSeconds"),
        )
    }

    /**
     * Vidéo absente, ou YouTube refuse-t-il de répondre à cet appareil ? Le service des lecteurs intégrés le dit, et
     * donne le titre. Son adresse de chaîne n'est pas celle qu'utilise l'application, on s'en passe.
     */
    private fun fromEmbed(item: Item): Item {
        val response = Http.get("https://www.youtube.com/oembed?format=json&url=${item.url}")
        return when (val code = response.responseCode()) {
            200 -> JSONObject(response.responseBody()).let {
                item.copy(title = it.getString("title"), author = it.optString("author_name"))
            }
            // Elle n'existe plus, ou elle est privée.
            400, 403, 404 -> item.copy(title = UNAVAILABLE)
            // Elle existe, mais son auteur interdit de l'intégrer : pas de titre cette fois.
            401 -> item
            else -> throw IOException("YouTube a répondu $code")
        }
    }
}
