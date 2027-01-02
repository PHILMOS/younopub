package fr.younopub.tv

import android.util.Log
import android.widget.TextView
import org.json.JSONObject
import org.schabi.newpipe.extractor.services.youtube.YoutubeParsingHelper
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/** Résumé des vidéos d'une chaîne, que sa page ne donne pas. Demandé quand la carte s'affiche. */
object Summaries {
    private const val PAGE = "https://www.youtube.com/youtubei/v1/next?prettyPrint=false"
    private const val PAUSE_NS = 60 * 1_000_000_000L

    /** Une demande à la fois : le flux d'une chaîne répond souvent pour les cartes suivantes. */
    private val pool = Executors.newSingleThreadExecutor()
    private val known = ConcurrentHashMap<String, String>()

    /** Chaînes dont le flux a été lu. Seulement depuis [pool]. */
    private val read = HashSet<String>()

    /** Seulement depuis [pool]. */
    private var failedAt: Long? = null

    fun load(video: Item, view: TextView, isWanted: () -> Boolean) {
        val summary = video.summary.ifEmpty { known[video.url] }
        view.text = summary.orEmpty()
        if (summary != null) return
        pool.execute {
            if (!isWanted()) return@execute
            val found = known[video.url] ?: fetch(video) ?: return@execute
            Tasks.ui { if (isWanted()) view.text = found }
        }
    }

    /** Bloquant (réseau). Null si YouTube ne répond pas. */
    private fun fetch(video: Item): String? {
        // Un seul flux décrit les 15 dernières vidéos de la chaîne.
        if (video.authorUrl.isNotEmpty() && read.add(video.authorUrl)) {
            val channel = Item.channel(video.authorUrl, video.author, "")
            runCatching { ChannelNews.fetch(channel) }.getOrNull()?.forEach { known[it.url] = it.summary }
            known[video.url]?.let { return it }
        }
        // Après un échec, on laisse YouTube tranquille un moment.
        if (failedAt?.let { System.nanoTime() - it < PAUSE_NS } == true) return null
        return try {
            summarize(describe(video), video.title).also { known[video.url] = it }
        } catch (e: Exception) {
            Log.w("YouNoPub", "Description inconnue : ${video.url}", e)
            failedAt = System.nanoTime()
            null
        }
    }

    /** La description, telle que la donne la page de la vidéo. Rien à voir avec la demande qui sert à la lire. */
    internal fun describe(video: Item): String {
        val client = JSONObject().put("clientName", "WEB").put("clientVersion", YoutubeParsingHelper.getClientVersion())
            .put("hl", "fr").put("gl", "FR")
        val body = JSONObject()
            .put("context", JSONObject().put("client", client))
            .put("videoId", video.url.substringAfter("v="))
        val response = Http.postWithContentTypeJson(PAGE, emptyMap(), body.toString().toByteArray())
        if (response.responseCode() != 200) throw IOException("YouTube a répondu ${response.responseCode()}")
        val parts = JSONObject(response.responseBody()).optJSONObject("contents")
            ?.optJSONObject("twoColumnWatchNextResults")?.optJSONObject("results")?.optJSONObject("results")
            ?.optJSONArray("contents") ?: return ""
        return (0 until parts.length())
            .firstNotNullOfOrNull { parts.optJSONObject(it)?.optJSONObject("videoSecondaryInfoRenderer") }
            ?.optJSONObject("attributedDescription")?.optString("content").orEmpty()
    }
}

private val TIMESTAMP = Regex("""^\W*\d{1,2}:\d{2}.*""")

/** Code promo, appel à s'abonner : pas plus leur place ici que les sponsors dans la vidéo. */
private val PROMOTION = Regex(
    """code promo|avec le code|abonne[zr]-|-\s?\d+ ?%|% de (remise|réduction)|sponsor""",
    RegexOption.IGNORE_CASE,
)
private const val MAX_SUMMARY = 200

/** Le début utile d'une description : sans les liens, les intertitres, les chapitres, les promotions ni le titre répété. */
internal fun summarize(description: String, title: String): String = description.lineSequence()
    .map { it.trim() }
    .filter { line ->
        line.any { it.isLetter() } && "http" !in line && "www." !in line && !line.startsWith("#") && !line.endsWith(":") &&
            !TIMESTAMP.matches(line) && !PROMOTION.containsMatchIn(line) && !line.equals(title.trim(), ignoreCase = true)
    }
    .joinToString(" ")
    .take(MAX_SUMMARY)
