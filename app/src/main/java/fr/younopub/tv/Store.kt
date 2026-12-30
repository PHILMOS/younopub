package fr.younopub.tv

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject

/** Historique, listes et réglages. Tout reste sur l'appareil. */
object Store {
    private const val MAX_HISTORY = 200
    private const val MAX_SEARCHES = 10
    val QUALITIES = listOf(480, 720, 1080, 1440, 2160)

    private lateinit var prefs: SharedPreferences

    fun init(context: Context) {
        prefs = context.getSharedPreferences("younopub", Context.MODE_PRIVATE)
    }

    val history: List<Item> get() = read("history")
    val follows: List<Item> get() = read("follows")

    /** À regarder plus tard, dans l'ordre d'ajout. */
    val later: List<Item> get() = read("later")

    fun addToHistory(item: Item) {
        val all = listOf(item) + history.filter { it.url != item.url }
        all.drop(MAX_HISTORY).forEach { clearProgress(it.url) }
        write("history", all.take(MAX_HISTORY))
    }

    fun removeFromHistory(item: Item) {
        write("history", history.filter { it.url != item.url })
        clearProgress(item.url)
    }

    fun clearHistory() {
        history.forEach { progress.remove(it.url) }
        writeProgress()
        write("history", emptyList())
    }

    fun isFollowed(url: String) = follows.any { it.url == url }

    fun toggleFollow(channel: Item) {
        val others = follows.filter { it.url != channel.url }
        val updated = if (isFollowed(channel.url)) others else others + channel
        write("follows", updated.sortedBy { it.title.lowercase() })
    }

    var maxHeight: Int
        get() = prefs.getInt("maxHeight", 1080)
        set(value) = prefs.edit().putInt("maxHeight", value).apply()

    fun isLater(url: String) = later.any { it.url == url }

    fun toggleLater(video: Item) {
        val others = later.filter { it.url != video.url }
        write("later", if (isLater(video.url)) others else others + video)
    }

    /** Dernières recherches, la plus récente d'abord. */
    val searches: List<String>
        get() = runCatching {
            val array = JSONArray(prefs.getString("searches", null) ?: "[]")
            (0 until array.length()).map { array.getString(it) }
        }.getOrElse { emptyList() }

    fun addSearch(query: String) {
        val all = listOf(query) + searches.filter { !it.equals(query, ignoreCase = true) }
        prefs.edit().putString("searches", JSONArray(all.take(MAX_SEARCHES)).toString()).apply()
    }

    fun clearSearches() = prefs.edit().remove("searches").apply()

    fun skips(kind: Skip) = prefs.getBoolean(kind.key, true)

    fun setSkips(kind: Skip, value: Boolean) = prefs.edit().putBoolean(kind.key, value).apply()

    var autoplay: Boolean
        get() = prefs.getBoolean("autoplay", true)
        set(value) = prefs.edit().putBoolean("autoplay", value).apply()

    /** Langue des sous-titres à afficher, ou null s'ils sont masqués. */
    var subtitles: String?
        get() = prefs.getString("subtitles", null)
        set(value) = prefs.edit().putString("subtitles", value).apply()

    // Positions de lecture : url -> [position en ms, durée en ms]

    /** Gardées en mémoire : chaque carte affichée les consulte. */
    private val progress: JSONObject by lazy {
        runCatching { JSONObject(prefs.getString("progress", null) ?: "{}") }.getOrElse { JSONObject() }
    }

    fun positionMs(url: String): Long = progress.optJSONArray(url)?.optLong(0) ?: 0

    fun percent(url: String): Int {
        val entry = progress.optJSONArray(url) ?: return 0
        val duration = entry.optLong(1)
        return if (duration > 0) (entry.optLong(0) * 100 / duration).toInt() else 0
    }

    fun saveProgress(url: String, positionMs: Long, durationMs: Long) {
        progress.put(url, JSONArray().put(positionMs).put(durationMs))
        writeProgress()
    }

    fun clearProgress(url: String) {
        if (progress.remove(url) != null) writeProgress()
    }

    private fun writeProgress() =
        prefs.edit().putString("progress", progress.toString()).apply()

    private fun read(key: String): List<Item> = runCatching {
        val array = JSONArray(prefs.getString(key, null) ?: "[]")
        (0 until array.length()).map { Item.fromJson(array.getJSONObject(it)) }
    }.getOrElse { emptyList() }

    private fun write(key: String, items: List<Item>) {
        val array = JSONArray()
        items.forEach { array.put(it.toJson()) }
        prefs.edit().putString(key, array.toString()).apply()
    }
}
