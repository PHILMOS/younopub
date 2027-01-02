package fr.younopub.tv

import org.json.JSONObject
import org.schabi.newpipe.extractor.Image
import org.schabi.newpipe.extractor.InfoItem
import org.schabi.newpipe.extractor.channel.ChannelInfoItem
import org.schabi.newpipe.extractor.playlist.PlaylistInfoItem
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.extractor.stream.StreamType

/** Une carte de la grille : une vidéo, une chaîne ou une playlist. */
data class Item(
    val url: String,
    val title: String,
    val author: String,
    val authorUrl: String,
    val thumb: String,
    val durationSec: Long,
    val isLive: Boolean = false,
    val isChannel: Boolean = false,
    val isPlaylist: Boolean = false,
    /** Nombre de vidéos d'une playlist, 0 s'il est inconnu. */
    val count: Long = 0,
    /** Date de publication en millisecondes, souvent approximative, 0 si elle est inconnue. Pas enregistrée. */
    val publishedMs: Long = 0,
    /** Le début de la description, vide s'il est inconnu. Enregistré pour une chaîne seulement. */
    val summary: String = "",
    /** Une courte vidéo verticale. */
    val isShort: Boolean = false,
) {
    val isVideo get() = !isChannel && !isPlaylist

    /** Une playlist importée, à lire dans [Store] et non sur YouTube. */
    val isImported get() = isPlaylist && url.startsWith(IMPORTED)

    fun toJson(): JSONObject = JSONObject()
        .put("url", url)
        .put("title", title)
        .put("author", author)
        .put("authorUrl", authorUrl)
        .put("thumb", thumb)
        .put("duration", durationSec)
        .put("live", isLive)
        .put("channel", isChannel)
        .apply { if (isShort) put("short", true) }
        .apply { if (isChannel && summary.isNotEmpty()) put("summary", summary) }

    companion object {
        private const val IMPORTED = "playlist:"

        fun from(playlist: Playlist) = Item(
            url = IMPORTED + playlist.title,
            title = playlist.title,
            author = "",
            authorUrl = "",
            thumb = playlist.videos.firstOrNull()?.thumb.orEmpty(),
            durationSec = 0,
            isPlaylist = true,
            count = playlist.videos.size.toLong(),
        )

        fun fromJson(o: JSONObject) = Item(
            url = o.getString("url"),
            title = o.optString("title"),
            author = o.optString("author"),
            authorUrl = o.optString("authorUrl"),
            thumb = o.optString("thumb"),
            durationSec = o.optLong("duration"),
            isLive = o.optBoolean("live"),
            isChannel = o.optBoolean("channel"),
            summary = o.optString("summary"),
            isShort = o.optBoolean("short"),
        )

        fun from(info: InfoItem): Item? = when (info) {
            is StreamInfoItem -> Item(
                url = info.url,
                title = info.name,
                author = info.uploaderName.orEmpty(),
                authorUrl = info.uploaderUrl.orEmpty(),
                thumb = pickThumb(info.thumbnails),
                durationSec = info.duration,
                isLive = info.streamType == StreamType.LIVE_STREAM,
                publishedMs = info.uploadDate?.instant?.toEpochMilli() ?: 0,
                summary = summarize(info.shortDescription.orEmpty(), info.name),
                isShort = info.isShortFormContent,
            )
            is PlaylistInfoItem -> Item(
                url = info.url,
                title = info.name,
                author = info.uploaderName.orEmpty(),
                authorUrl = info.uploaderUrl.orEmpty(),
                thumb = pickThumb(info.thumbnails),
                durationSec = 0,
                isPlaylist = true,
                count = info.streamCount.coerceAtLeast(0),
            )
            is ChannelInfoItem -> channel(info.url, info.name, pickThumb(info.thumbnails))
                .copy(summary = summarize(info.description.orEmpty(), info.name))
            else -> null
        }

        fun from(info: StreamInfo) = Item(
            url = info.url,
            title = info.name,
            author = info.uploaderName.orEmpty(),
            authorUrl = info.uploaderUrl.orEmpty(),
            thumb = pickThumb(info.thumbnails),
            durationSec = info.duration.coerceAtLeast(0),
            isLive = info.streamType == StreamType.LIVE_STREAM,
        )

        fun channel(url: String, name: String, thumb: String) = Item(
            url = url,
            title = name,
            author = name,
            authorUrl = url,
            thumb = thumb,
            durationSec = 0,
            isChannel = true,
        )

        /** Largeur utile d'une miniature. Sur un téléphone, elle occupe toute la largeur. */
        var thumbWidth = 320

        /** La plus petite miniature assez large, sinon la plus grande. */
        fun pickThumb(images: List<Image>): String {
            val sorted = images.sortedBy { it.width }
            return (sorted.firstOrNull { it.width >= thumbWidth } ?: sorted.lastOrNull())?.url.orEmpty()
        }
    }
}
