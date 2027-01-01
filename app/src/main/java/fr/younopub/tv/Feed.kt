package fr.younopub.tv

import android.util.Log
import org.schabi.newpipe.extractor.InfoItem
import org.schabi.newpipe.extractor.Page
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.channel.ChannelInfo
import org.schabi.newpipe.extractor.channel.tabs.ChannelTabInfo
import org.schabi.newpipe.extractor.channel.tabs.ChannelTabs
import org.schabi.newpipe.extractor.linkhandler.ListLinkHandler
import org.schabi.newpipe.extractor.playlist.PlaylistInfo
import org.schabi.newpipe.extractor.search.SearchInfo
import java.util.concurrent.Executors

class FeedPage(val items: List<Item>, val next: Page?)

/** Une source de cartes, paginée. Les méthodes bloquent : à appeler via [Tasks]. */
abstract class Feed {
    abstract fun first(): FeedPage
    open fun more(page: Page): FeedPage = FeedPage(emptyList(), null)

    protected fun page(items: List<InfoItem>, next: Page?) =
        FeedPage(items.mapNotNull { Item.from(it) }, next.takeIf { Page.isValid(it) })
}

class LocalFeed(private val read: () -> List<Item>) : Feed() {
    override fun first() = FeedPage(Tasks.onMain(read), null)
}

class SearchFeed(query: String) : Feed() {
    private val service = ServiceList.YouTube
    private val handler = service.searchQHFactory.fromQuery(query)

    override fun first(): FeedPage {
        val info = SearchInfo.getInfo(service, handler)
        return page(info.relatedItems, info.nextPage)
    }

    override fun more(page: Page): FeedPage {
        val result = SearchInfo.getMoreItems(service, handler, page)
        return page(result.items, result.nextPage)
    }
}

/** Sélections publiques de YouTube : jeux, directs. */
class KioskFeed(private val id: String) : Feed() {
    private val kiosks get() = ServiceList.YouTube.kioskList

    override fun first(): FeedPage {
        val extractor = kiosks.getExtractorById(id, null)
        extractor.fetchPage()
        val result = extractor.initialPage
        return page(result.items, result.nextPage)
    }

    override fun more(page: Page): FeedPage {
        val result = kiosks.getExtractorById(id, page).getPage(page)
        return page(result.items, result.nextPage)
    }
}

/** Un onglet d'une chaîne : ses vidéos ou ses playlists. */
class ChannelFeed(private val channel: Item, private val filter: String = ChannelTabs.VIDEOS) : Feed() {
    private val service = ServiceList.YouTube
    private var tab: ListLinkHandler? = null

    override fun first(): FeedPage {
        val tabs = ChannelInfo.getInfo(service, channel.url).tabs
        val found = tabs.firstOrNull { filter in it.contentFilters }
            ?: tabs.firstOrNull().takeIf { filter == ChannelTabs.VIDEOS }
            ?: return FeedPage(emptyList(), null)
        tab = found
        val result = ChannelTabInfo.getInfo(service, found)
        return complete(page(result.relatedItems, result.nextPage))
    }

    override fun more(page: Page): FeedPage {
        val current = tab ?: return FeedPage(emptyList(), null)
        val result = ChannelTabInfo.getMoreItems(service, current, page)
        return complete(page(result.items, result.nextPage))
    }

    /** L'onglet d'une chaîne n'indique pas toujours l'auteur de chaque vidéo. */
    private fun complete(page: FeedPage) = FeedPage(
        page.items.map {
            if (it.authorUrl.isEmpty()) it.copy(author = channel.title, authorUrl = channel.url) else it
        },
        page.next,
    )
}

class PlaylistFeed(private val playlist: Item) : Feed() {
    private val service = ServiceList.YouTube

    override fun first(): FeedPage {
        val info = PlaylistInfo.getInfo(service, playlist.url)
        return page(info.relatedItems, info.nextPage)
    }

    override fun more(page: Page): FeedPage {
        val result = PlaylistInfo.getMoreItems(service, playlist.url, page)
        return page(result.items, result.nextPage)
    }
}

// Les sélections « trending_music » et « trending_movies_and_shows » de l'extracteur passent par
// charts.youtube.com, qui refuse leurs requêtes (403) : une playlist et une chaîne les remplacent.

/** « Top 100 des clips musicaux France », tenu à jour chaque semaine par YouTube. */
fun musicFeed(): Feed = PlaylistFeed(
    source("https://www.youtube.com/playlist?list=PL4fGSI1pDJn50iCQRUVmgUjOrCggCQ9nR", "YouTube").copy(isPlaylist = true),
)

/** Les dernières vidéos de FilmsActu, surtout des bandes-annonces en français. */
fun trailersFeed(): Feed = ChannelFeed(
    source("https://www.youtube.com/channel/UC_i8X3p8oZNaik8X513Zn1Q", "FilmsActu").copy(isChannel = true),
)

private fun source(url: String, title: String) =
    Item(url = url, title = title, author = "", authorUrl = "", thumb = "", durationSec = 0)

/** Les dernières vidéos de toutes les chaînes suivies, de la plus récente à la plus ancienne. */
class NewsFeed(
    private val channels: List<Item>,
    private val videos: (Item) -> List<Item> = if (channels.size > MANY) ::latest else ::complete,
) : Feed() {
    override fun first(): FeedPage {
        val urls = channels.map { it.url }
        cached?.takeIf { it.urls == urls && System.nanoTime() - it.at < CACHE_NS }?.let { return it.page }

        val results = channels
            .map { channel -> pool.submit<Result<List<Item>>> { runCatching { videos(channel) } } }
            .map { it.get() }
        results.forEach { result -> result.onFailure { Log.w("YouNoPub", "Chaîne illisible", it) } }
        // Une chaîne en panne ne cache pas les autres ; si toutes le sont, on montre l'erreur.
        if (results.isNotEmpty() && results.all { it.isFailure }) results.first().getOrThrow()

        val page = FeedPage(merge(results.map { it.getOrDefault(emptyList()) }), null)
        // Dans une longue liste, il y a souvent une chaîne supprimée.
        if (results.count { it.isFailure } * 10 <= results.size) cached = Cached(urls, System.nanoTime(), page)
        return page
    }

    private class Cached(val urls: List<String>, val at: Long, val page: FeedPage)

    companion object {
        private const val MAX = 200

        /** Au-delà, la page complète de chaque chaîne serait trop longue à attendre. */
        private const val MANY = 20
        private const val CACHE_NS = 10 * 60 * 1_000_000_000L

        // À part : attendre ces requêtes depuis Tasks pourrait occuper toutes ses places.
        private val pool = Executors.newFixedThreadPool(8)

        /** Revenir sur l'onglet ne redemande pas toutes les chaînes. */
        @Volatile
        private var cached: Cached? = null

        private fun complete(channel: Item) = ChannelFeed(channel).first().items

        private fun latest(channel: Item) =
            runCatching { ChannelNews.fetch(channel) }.getOrElse { complete(channel) }

        /** Les vidéos sans date vont à la fin, les annonces de vidéos à venir sont écartées. */
        internal fun merge(lists: List<List<Item>>, now: Long = System.currentTimeMillis()): List<Item> =
            lists.flatten()
                .filter { it.isVideo && it.publishedMs <= now }
                .distinctBy { it.url }
                .sortedByDescending { it.publishedMs }
                .take(MAX)
    }
}
