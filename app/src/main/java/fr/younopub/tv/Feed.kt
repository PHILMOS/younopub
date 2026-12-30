package fr.younopub.tv

import org.schabi.newpipe.extractor.InfoItem
import org.schabi.newpipe.extractor.Page
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.channel.ChannelInfo
import org.schabi.newpipe.extractor.channel.tabs.ChannelTabInfo
import org.schabi.newpipe.extractor.channel.tabs.ChannelTabs
import org.schabi.newpipe.extractor.linkhandler.ListLinkHandler
import org.schabi.newpipe.extractor.search.SearchInfo

class FeedPage(val items: List<Item>, val next: Page?)

/** Une source de cartes, paginée. Les méthodes bloquent : à appeler via [Tasks]. */
abstract class Feed {
    abstract fun first(): FeedPage
    open fun more(page: Page): FeedPage = FeedPage(emptyList(), null)

    protected fun page(items: List<InfoItem>, next: Page?) =
        FeedPage(items.mapNotNull { Item.from(it) }, next.takeIf { Page.isValid(it) })
}

class LocalFeed(private val read: () -> List<Item>) : Feed() {
    override fun first() = FeedPage(read(), null)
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

/** Sélections publiques de YouTube : musique, jeux, bandes-annonces, directs. */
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

class ChannelFeed(private val channel: Item) : Feed() {
    private val service = ServiceList.YouTube
    private var tab: ListLinkHandler? = null

    override fun first(): FeedPage {
        val info = ChannelInfo.getInfo(service, channel.url)
        val videos = info.tabs.firstOrNull { ChannelTabs.VIDEOS in it.contentFilters }
            ?: info.tabs.firstOrNull()
            ?: return FeedPage(emptyList(), null)
        tab = videos
        val result = ChannelTabInfo.getInfo(service, videos)
        return complete(page(result.relatedItems, result.nextPage))
    }

    override fun more(page: Page): FeedPage {
        val videos = tab ?: return FeedPage(emptyList(), null)
        val result = ChannelTabInfo.getMoreItems(service, videos, page)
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
