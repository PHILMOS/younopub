package fr.younopub.tv

import android.util.Base64

/** Un filtre de la recherche de YouTube. Un seul par groupe, mais les groupes se cumulent. */
enum class SearchFilter(val group: Group, val label: Int, private val value: Int) {
    VIDEOS(Group.TYPE, R.string.search_videos, 1),
    CHANNELS(Group.TYPE, R.string.search_channels, 2),
    PLAYLISTS(Group.TYPE, R.string.search_playlists, 3),
    TODAY(Group.DATE, R.string.search_today, 2),
    WEEK(Group.DATE, R.string.search_week, 3),
    MONTH(Group.DATE, R.string.search_month, 4),
    YEAR(Group.DATE, R.string.search_year, 5),
    SHORT(Group.DURATION, R.string.search_short, 4),
    MEDIUM(Group.DURATION, R.string.search_medium, 5),
    LONG(Group.DURATION, R.string.search_long, 2),
    POPULAR(Group.ORDER, R.string.search_popular, 3);

    /** [field] : son numéro dans le message que YouTube attend. */
    enum class Group(val field: Int) { DATE(1), TYPE(2), DURATION(3), ORDER(1) }

    companion object {
        /** Ajoute [filter] ou le retire, avec ceux qui ne vont pas avec lui. */
        fun toggle(filters: Set<SearchFilter>, filter: SearchFilter): Set<SearchFilter> {
            if (filter in filters) return filters - filter
            return filters.filter { it.group != filter.group && goTogether(it, filter) && goTogether(filter, it) }
                .toSet() + filter
        }

        /** Une chaîne ou une playlist n'a ni durée ni date. */
        private fun goTogether(a: SearchFilter, b: SearchFilter) =
            a != CHANNELS && a != PLAYLISTS || b.group != Group.DATE && b.group != Group.DURATION

        /** Le paramètre « sp » des adresses de YouTube : un message protobuf en base 64. Null sans filtre. */
        fun params(filters: Set<SearchFilter>): String? {
            if (filters.isEmpty()) return null
            fun fields(chosen: List<SearchFilter>) =
                chosen.sortedBy { it.group.field }.flatMap { listOf(it.group.field shl 3, it.value) }

            // Sans type, les Shorts prennent presque toute la place, et NewPipeExtractor les écarte.
            val typed = if (filters.any { it.group == Group.TYPE }) filters else filters + VIDEOS
            val (order, others) = typed.partition { it.group == Group.ORDER }
            val inner = fields(others)
            val message = fields(order) + listOf(0x12, inner.size) + inner +
                listOf(0xF0, 0x01, 0x01) // comme NewPipeExtractor : sans corriger la recherche
            return Base64.encodeToString(message.map { it.toByte() }.toByteArray(), Base64.URL_SAFE or Base64.NO_WRAP)
                .replace("=", "%3D")
        }
    }
}
