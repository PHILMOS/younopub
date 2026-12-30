package fr.younopub.tv

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject

/** Historique, chaînes suivies et réglages. Tout reste sur l'appareil. */
object Store {
    private const val MAX_HISTORY = 200
    val QUALITIES = listOf(480, 720, 1080, 1440, 2160)

    private lateinit var prefs: SharedPreferences

    fun init(context: Context) {
        prefs = context.getSharedPreferences("younopub", Context.MODE_PRIVATE)
    }

    val history: List<Item> get() = read("history")
    val follows: List<Item> get() = read("follows")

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

    var skipSponsors: Boolean
        get() = prefs.getBoolean("skipSponsors", true)
        set(value) = prefs.edit().putBoolean("skipSponsors", value).apply()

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
