package fr.younopub.tv

import android.view.View
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.TextView

/**
 * Remplit une carte (`item_card.xml` et ses variantes), dans la grille comme autour du lecteur.
 * [withSummary] : toutes les cartes de la liste ont alors la place d'un résumé, même vide.
 */
fun bindCard(view: View, card: Item, withSummary: Boolean = false) {
    val item = Details.of(card)
    val context = view.context
    val thumb = view.findViewById<ImageView>(R.id.thumb)
    val name = view.findViewById<TextView>(R.id.name)
    name.tag = item.url
    val isWanted = { name.tag == item.url }
    val summary = view.findViewById<TextView>(R.id.summary)
    summary?.visibility = if (withSummary) View.VISIBLE else View.GONE
    if (item.isChannel) {
        ChannelDetails.load(item, thumb, summary.takeIf { withSummary }, isWanted)
    } else {
        Thumbs.load(item.thumb, thumb)
        if (withSummary && summary != null) Summaries.load(item, summary, isWanted)
    }
    if (item.isVideo && item.title.isEmpty()) {
        name.setText(R.string.loading_title)
        Details.load(item, isWanted) { bindCard(view, it, withSummary) }
    } else {
        name.text = item.title
    }
    view.findViewById<TextView>(R.id.author).text = when {
        item.isChannel -> context.getString(R.string.channel)
        else -> listOf(item.author, age(item.publishedMs)).filter { it.isNotEmpty() }.joinToString(" · ")
    }

    // Une chaîne sur une ligne n'a ni durée, ni cœur, ni progression.
    val badge = view.findViewById<TextView>(R.id.badge) ?: return
    badge.text = when {
        item.isPlaylist && item.count > 0 -> count(view, item.count)
        item.isPlaylist -> context.getString(R.string.playlist)
        item.isLive -> context.getString(R.string.live)
        item.durationSec > 0 -> formatDuration(item.durationSec)
        else -> ""
    }
    badge.visibility = if (badge.text.isEmpty()) View.GONE else View.VISIBLE

    view.findViewById<View>(R.id.heart).visibility =
        if (item.isVideo && Store.isFavorite(item.url)) View.VISIBLE else View.GONE

    val percent = if (item.isVideo) Store.percent(item.url) else 0
    val watched = view.findViewById<ProgressBar>(R.id.watched)
    watched.progress = percent
    watched.visibility = if (percent > 0) View.VISIBLE else View.GONE
}

private fun count(view: View, count: Long) =
    view.resources.getQuantityString(R.plurals.playlist_count, count.toInt(), count.toInt())

/** « il y a 3 jours ». YouTube ne donne ce texte qu'en anglais. */
internal fun age(publishedMs: Long, now: Long = System.currentTimeMillis()): String {
    if (publishedMs !in 1..now) return ""
    val minutes = (now - publishedMs) / 60_000
    val days = minutes / 1440
    fun text(n: Long, unit: String) = "il y a $n $unit" + if (n > 1 && !unit.endsWith("s")) "s" else ""
    return when {
        minutes < 1 -> "à l'instant"
        minutes < 60 -> text(minutes, "minute")
        days < 1 -> text(minutes / 60, "heure")
        days < 14 -> text(days, "jour")
        days < 30 -> text(days / 7, "semaine")
        days < 365 -> text(days / 30, "mois")
        else -> text(days / 365, "an")
    }
}

internal fun formatDuration(seconds: Long): String {
    val h = seconds / 3600
    val m = seconds % 3600 / 60
    val s = seconds % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}
