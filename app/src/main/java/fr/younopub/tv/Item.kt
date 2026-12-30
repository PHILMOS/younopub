package fr.younopub.tv

import org.json.JSONObject
import org.schabi.newpipe.extractor.Image
import org.schabi.newpipe.extractor.InfoItem
import org.schabi.newpipe.extractor.channel.ChannelInfoItem
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.extractor.stream.StreamType

/** Une carte de la grille : une vidéo ou une chaîne. */
data class Item(
    val url: String,
    val title: String,
    val author: String,
    val authorUrl: String,
    val thumb: String,
    val durationSec: Long,
    val isLive: Boolean = false,
    val isChannel: Boolean = false,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("url", url)
        .put("title", title)
        .put("author", author)
        .put("authorUrl", authorUrl)
        .put("thumb", thumb)
        .put("duration", durationSec)
        .put("live", isLive)
        .put("channel", isChannel)

    companion object {
        fun fromJson(o: JSONObject) = Item(
            url = o.getString("url"),
            title = o.optString("title"),
            author = o.optString("author"),
            authorUrl = o.optString("authorUrl"),
            thumb = o.optString("thumb"),
            durationSec = o.optLong("duration"),
            isLive = o.optBoolean("live"),
            isChannel = o.optBoolean("channel"),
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
            )
            is ChannelInfoItem -> channel(info.url, info.name, pickThumb(info.thumbnails))
            else -> null
        }

        fun channel(url: String, name: String, thumb: String) = Item(
            url = url,
            title = name,
            author = name,
            authorUrl = url,
            thumb = thumb,
            durationSec = 0,
            isChannel = true,
        )

        /** La plus petite miniature d'au moins 320 px, sinon la plus grande. */
        private fun pickThumb(images: List<Image>): String {
            val sorted = images.sortedBy { it.width }
            return (sorted.firstOrNull { it.width >= 320 } ?: sorted.lastOrNull())?.url.orEmpty()
        }
    }
}
