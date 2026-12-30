package fr.younopub.tv

import org.json.JSONArray
import org.schabi.newpipe.extractor.ServiceList
import java.security.MessageDigest

/** Un passage à sauter, en millisecondes. */
data class Segment(val startMs: Long, val endMs: Long)

/** Passages sponsorisés signalés par la communauté SponsorBlock (https://sponsor.ajay.app). */
object Sponsors {
    private const val API = "https://sponsor.ajay.app/api/skipSegments/"

    /** Bloquant (réseau) : à appeler via [Tasks]. */
    fun fetch(videoUrl: String): List<Segment> {
        val id = ServiceList.YouTube.streamLHFactory.fromUrl(videoUrl).id
        val response = Http.get("$API${hashPrefix(id)}?category=sponsor&actionType=skip")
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
                (0 until segments.length()).map {
                    val bounds = segments.getJSONObject(it).getJSONArray("segment")
                    Segment(
                        (bounds.getDouble(0) * 1000).toLong(),
                        (bounds.getDouble(1) * 1000).toLong(),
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
