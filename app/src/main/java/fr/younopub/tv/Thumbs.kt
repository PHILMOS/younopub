package fr.younopub.tv

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import android.widget.ImageView
import android.widget.TextView
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.channel.ChannelInfo
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/** Chargement des miniatures avec cache mémoire. */
object Thumbs {
    private val pool = Executors.newFixedThreadPool(4)
    private val main = Handler(Looper.getMainLooper())
    private val cache = object : LruCache<String, Bitmap>(24 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }

    fun load(url: String, view: ImageView) {
        view.tag = url
        val cached = cache.get(url)
        view.setImageBitmap(cached)
        if (cached != null || url.isEmpty()) return

        pool.execute {
            // La carte a pu être recyclée pour une autre vidéo entre-temps.
            if (view.tag != url) return@execute
            val bitmap = runCatching { download(url) }.getOrNull() ?: return@execute
            cache.put(url, bitmap)
            main.post { if (view.tag == url) view.setImageBitmap(bitmap) }
        }
    }

    private fun download(url: String): Bitmap? {
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.connectTimeout = 10_000
        connection.readTimeout = 10_000
        val bytes = try {
            connection.inputStream.use { it.readBytes() }
        } finally {
            connection.disconnect()
        }
        val options = BitmapFactory.Options()
        options.inJustDecodeBounds = true
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
        // L'image d'un Short n'existe qu'en grand, jusqu'à 1080 × 1920 : réduite, elle tient dans le cache.
        if (options.outHeight > options.outWidth) options.inSampleSize = (options.outWidth / 270).coerceAtLeast(1)
        options.inJustDecodeBounds = false
        options.inPreferredConfig = Bitmap.Config.RGB_565
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
    }
}

/** Image et résumé des chaînes suivies : demandés à YouTube quand leur carte s'affiche, puis gardés. */
object ChannelDetails {
    private class Info(val thumb: String, val summary: String)

    private val pool = Executors.newFixedThreadPool(2)

    /** Une chaîne supprimée n'a plus rien : elle est notée ici, vide, pour ne pas la redemander. */
    private val known = ConcurrentHashMap<String, Info>()

    /** [summary] est null si l'écran ne montre pas les résumés. [isWanted] : faux si la carte a changé entre-temps. */
    fun load(channel: Item, thumb: ImageView, summary: TextView?, isWanted: () -> Boolean) {
        fun fill(info: Info?) {
            Thumbs.load(channel.thumb.ifEmpty { info?.thumb.orEmpty() }, thumb)
            summary?.text = channel.summary.ifEmpty { info?.summary.orEmpty() }
        }
        fill(known[channel.url])
        val isComplete = channel.thumb.isNotEmpty() && (summary == null || channel.summary.isNotEmpty())
        if (isComplete || known.containsKey(channel.url)) return
        pool.execute {
            if (!isWanted()) return@execute
            val info = known.getOrPut(channel.url) {
                runCatching { ChannelInfo.getInfo(ServiceList.YouTube, channel.url) }
                    .map { Info(Item.pickThumb(it.avatars), summarize(it.description.orEmpty(), it.name)) }
                    .getOrDefault(Info("", ""))
            }
            Tasks.ui {
                Store.setChannelDetails(channel.url, info.thumb, info.summary)
                if (isWanted()) fill(info)
            }
        }
    }
}
