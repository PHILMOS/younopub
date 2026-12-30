package fr.younopub.tv

import org.json.JSONArray
import org.schabi.newpipe.extractor.ServiceList
import java.security.MessageDigest

/** Un genre de passage, avec son réglage et ses catégories SponsorBlock. */
enum class Skip(val key: String, val setting: Int, val message: Int, vararg val categories: String) {
    SPONSOR("skipSponsors", R.string.setting_sponsors, R.string.skipped_sponsor, "sponsor"),
    INTRO("skipIntros", R.string.setting_intros, R.string.skipped_intro, "intro", "outro"),
    CALL("skipCalls", R.string.setting_calls, R.string.skipped_call, "interaction", "selfpromo"),
}

/** Un passage à sauter, en millisecondes. */
data class Segment(val startMs: Long, val endMs: Long, val kind: Skip)

/** Passages signalés par la communauté SponsorBlock (https://sponsor.ajay.app). */
object Sponsors {
    private const val API = "https://sponsor.ajay.app/api/skipSegments/"

    /** Bloquant (réseau) : à appeler via [Tasks]. */
    fun fetch(videoUrl: String, kinds: List<Skip>): List<Segment> {
        if (kinds.isEmpty()) return emptyList()
        val id = ServiceList.YouTube.streamLHFactory.fromUrl(videoUrl).id
        val categories = kinds.flatMap { it.categories.asList() }.joinToString("&") { "category=$it" }
        val response = Http.get("$API${hashPrefix(id)}?$categories&actionType=skip")
        return when (val code = response.responseCode()) {
            200 -> parse(response.responseBody(), id)
            404 -> emptyList() // aucun passage signalé
            else -> error("SponsorBlock a répondu $code")
        }
    }

    /** Seul le début de l'empreinte est envoyé : le service ne sait pas quelle vidéo est lue. */
    internal fun hashPrefix(videoId: String): String =
        MessageDigest.getInstance("SHA-256").digest(videoId.toByteArray())
            .take(2).joinToString("") { "%02x".format(it) }

    /** La réponse couvre toutes les vidéos de même préfixe : on ne garde que la nôtre. */
    internal fun parse(json: String, videoId: String): List<Segment> {
        val videos = JSONArray(json)
        val found = (0 until videos.length()).map { videos.getJSONObject(it) }
            .filter { it.getString("videoID") == videoId }
            .flatMap { video ->
                val segments = video.getJSONArray("segments")
                (0 until segments.length()).mapNotNull { index ->
                    val segment = segments.getJSONObject(index)
                    val category = segment.getString("category")
                    val kind = Skip.entries.firstOrNull { category in it.categories } ?: return@mapNotNull null
                    val bounds = segment.getJSONArray("segment")
                    Segment(
                        (bounds.getDouble(0) * 1000).toLong(),
                        (bounds.getDouble(1) * 1000).toLong(),
                        kind,
                    )
                }
            }
        return merge(found)
    }

    /** Réunit les passages qui se chevauchent, pour ne sauter qu'une fois. */
    private fun merge(segments: List<Segment>): List<Segment> {
        val result = ArrayList<Segment>()
        for (segment in segments.filter { it.endMs > it.startMs }.sortedBy { it.startMs }) {
            val last = result.lastOrNull()
            if (last != null && segment.startMs <= last.endMs) {
                result[result.lastIndex] = last.copy(endMs = maxOf(last.endMs, segment.endMs))
            } else {
                result += segment
            }
        }
        return result
    }
}
