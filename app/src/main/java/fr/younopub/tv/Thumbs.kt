package fr.younopub.tv

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import android.widget.ImageView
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
        val options = BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.RGB_565 }
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
    }
}

/** Images des chaînes importées : demandées à YouTube quand leur carte s'affiche, puis gardées. */
object Avatars {
    private val pool = Executors.newFixedThreadPool(2)

    /** Une chaîne supprimée n'a plus d'image : elle est notée ici, vide, pour ne pas la redemander. */
    private val known = ConcurrentHashMap<String, String>()

    fun load(channelUrl: String, view: ImageView) {
        Thumbs.load(known[channelUrl].orEmpty(), view)
        if (known.containsKey(channelUrl)) return
        view.tag = channelUrl
        pool.execute {
            if (view.tag != channelUrl) return@execute
            val url = known.getOrPut(channelUrl) {
                runCatching { Item.pickThumb(ChannelInfo.getInfo(ServiceList.YouTube, channelUrl).avatars) }
                    .getOrDefault("")
            }
            Tasks.ui {
                if (url.isNotEmpty()) Store.setChannelThumb(channelUrl, url)
                if (view.tag == channelUrl) Thumbs.load(url, view)
            }
        }
    }
}
