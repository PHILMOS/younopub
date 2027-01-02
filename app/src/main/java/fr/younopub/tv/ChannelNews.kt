package fr.younopub.tv

import android.util.Xml
import org.schabi.newpipe.extractor.downloader.Response
import org.xmlpull.v1.XmlPullParser
import java.io.StringReader
import java.time.OffsetDateTime

/** Les 15 dernières vidéos d'une chaîne, par son flux RSS : bien plus rapide que sa page, mais sans les durées. */
object ChannelNews {
    /** Bloquant (réseau). Échoue si la chaîne n'a pas de flux. */
    fun fetch(channel: Item): List<Item> {
        // Cette playlist est celle des vidéos de la chaîne, sans les Shorts ni les directs.
        val response = request(channel, "UULF")
        check(response.responseCode() == 200) { "Le flux a répondu ${response.responseCode()}" }
        return parse(response.responseBody(), channel)
    }

    /** Ses 15 derniers Shorts, avec leur image verticale. Bloquant (réseau). */
    fun shorts(channel: Item): List<Item> {
        val response = request(channel, "UUSH")
        // YouTube répond 404 pour une chaîne qui n'en a jamais publié.
        if (response.responseCode() == 404) return emptyList()
        check(response.responseCode() == 200) { "Le flux a répondu ${response.responseCode()}" }
        return parse(response.responseBody(), channel).map {
            // « oardefault » manque pour la moitié des Shorts, pas celle-ci.
            it.copy(thumb = it.thumb.replace("mqdefault", "oar2"), isShort = true)
        }
    }

    private fun request(channel: Item, playlist: String): Response {
        val id = channel.url.substringAfter("/channel/UC", "")
        require(id.isNotEmpty()) { "Adresse de chaîne sans identifiant" }
        return Http.get("https://www.youtube.com/feeds/videos.xml?playlist_id=$playlist$id")
    }

    internal fun parse(xml: String, channel: Item): List<Item> {
        val parser = Xml.newPullParser()
        parser.setInput(StringReader(xml))
        val items = ArrayList<Item>()
        var id = ""
        var title = ""
        var published = 0L
        var description = ""
        while (parser.next() != XmlPullParser.END_DOCUMENT) {
            if (parser.eventType == XmlPullParser.START_TAG) {
                when (parser.name) {
                    "entry" -> { id = ""; title = ""; published = 0; description = "" }
                    "videoId" -> id = parser.nextText()
                    "title" -> title = parser.nextText()
                    "description" -> description = parser.nextText()
                    "published" -> published = OffsetDateTime.parse(parser.nextText()).toInstant().toEpochMilli()
                }
            } else if (parser.eventType == XmlPullParser.END_TAG && parser.name == "entry" && id.isNotEmpty()) {
                items += Item(
                    url = "https://www.youtube.com/watch?v=$id",
                    title = title,
                    author = channel.title,
                    authorUrl = channel.url,
                    thumb = "https://i.ytimg.com/vi/$id/mqdefault.jpg",
                    durationSec = 0,
                    publishedMs = published,
                    summary = summarize(description, title),
                )
            }
        }
        return items
    }
}
