package fr.younopub.tv

import android.annotation.TargetApi
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.media.tv.TvContract
import android.media.tv.TvContract.WatchNextPrograms
import android.os.Build
import android.util.Log
import java.util.concurrent.Executors

/** Les vidéos commencées, dans la ligne « Regarder la suite » de l'accueil de la TV. */
object WatchNext {
    private const val EXTRA_URL = "resume"
    private const val MAX = 10
    private val pool = Executors.newSingleThreadExecutor()

    private class Video(val item: Item, val positionMs: Long, val durationMs: Long, val watchedMs: Long)

    /** Aligne l'accueil sur le profil choisi. À appeler depuis le thread principal. */
    fun sync(context: Context) {
        if (Build.VERSION.SDK_INT < 26) return
        val app = context.applicationContext
        val videos = Store.history.filter { Store.positionMs(it.url) > 0 }.take(MAX).map {
            Video(it, Store.positionMs(it.url), Store.durationMs(it.url), Store.watchedMs(it.url))
        }
        pool.execute {
            // Tous les appareils n'ont pas cet accueil.
            runCatching { write(app, videos) }.onFailure { Log.d("YouNoPub", "Accueil de la TV indisponible", it) }
        }
    }

    /** La vidéo choisie sur l'accueil, si l'application a été ouverte ainsi. */
    fun chosen(intent: Intent): Item? {
        val url = intent.getStringExtra(EXTRA_URL) ?: return null
        intent.removeExtra(EXTRA_URL)
        return Store.history.firstOrNull { it.url == url }
    }

    @TargetApi(26)
    private fun write(context: Context, videos: List<Video>) {
        val resolver = context.contentResolver
        val missing = videos.associateByTo(LinkedHashMap()) { it.item.url }
        val columns = arrayOf(
            WatchNextPrograms._ID,
            WatchNextPrograms.COLUMN_INTERNAL_PROVIDER_ID,
            WatchNextPrograms.COLUMN_BROWSABLE,
            WatchNextPrograms.COLUMN_LAST_ENGAGEMENT_TIME_UTC_MILLIS,
        )
        // L'accueil ne montre à chaque application que ses propres lignes.
        resolver.query(WatchNextPrograms.CONTENT_URI, columns, null, null, null)?.use { rows ->
            while (rows.moveToNext()) {
                val uri = TvContract.buildWatchNextProgramUri(rows.getLong(0))
                val video = missing.remove(rows.getString(1))
                val hidden = rows.getInt(2) == 0
                when {
                    video == null -> resolver.delete(uri, null, null)
                    // Retirée de l'accueil par l'utilisateur : elle n'y revient que s'il la regarde encore.
                    hidden && video.watchedMs <= rows.getLong(3) -> Unit
                    hidden -> {
                        resolver.delete(uri, null, null)
                        resolver.insert(WatchNextPrograms.CONTENT_URI, values(context, video))
                    }
                    else -> resolver.update(uri, values(context, video), null, null)
                }
            }
        }
        missing.values.forEach { resolver.insert(WatchNextPrograms.CONTENT_URI, values(context, it)) }
    }

    @TargetApi(26)
    private fun values(context: Context, video: Video) = ContentValues().apply {
        val intent = Intent(context, MainActivity::class.java)
            .setAction(Intent.ACTION_VIEW)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .putExtra(EXTRA_URL, video.item.url)
        put(WatchNextPrograms.COLUMN_TYPE, WatchNextPrograms.TYPE_CLIP)
        put(WatchNextPrograms.COLUMN_WATCH_NEXT_TYPE, WatchNextPrograms.WATCH_NEXT_TYPE_CONTINUE)
        put(WatchNextPrograms.COLUMN_LAST_ENGAGEMENT_TIME_UTC_MILLIS, video.watchedMs)
        put(WatchNextPrograms.COLUMN_TITLE, video.item.title)
        put(WatchNextPrograms.COLUMN_SHORT_DESCRIPTION, video.item.author)
        put(WatchNextPrograms.COLUMN_POSTER_ART_URI, video.item.thumb)
        put(WatchNextPrograms.COLUMN_POSTER_ART_ASPECT_RATIO, WatchNextPrograms.ASPECT_RATIO_16_9)
        put(WatchNextPrograms.COLUMN_LAST_PLAYBACK_POSITION_MILLIS, video.positionMs.toInt())
        put(WatchNextPrograms.COLUMN_DURATION_MILLIS, video.durationMs.toInt())
        put(WatchNextPrograms.COLUMN_INTENT_URI, intent.toUri(Intent.URI_INTENT_SCHEME))
        put(WatchNextPrograms.COLUMN_INTERNAL_PROVIDER_ID, video.item.url)
    }
}
