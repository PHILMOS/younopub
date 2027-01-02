package fr.younopub.tv

import android.content.Context
import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import org.json.JSONArray
import org.json.JSONObject
import java.security.SecureRandom

/** Un membre du foyer, avec son historique, ses listes et ses réglages. */
data class Profile(val id: Int, val name: String)

/** Historique, listes et réglages. Tout reste sur l'appareil. À modifier depuis le thread principal. */
object Store {
    private const val MAX_HISTORY = 200
    private const val MAX_SEARCHES = 10
    const val MUSIC_STYLES = "musicStyles"
    const val THEMES = "themes"
    const val SHORTS_THEMES = "shortsThemes"

    /** Listes où une vidéo importée peut être rangée avant que son titre soit connu. */
    private val VIDEOS = listOf("later", "favorites")

    /** Sans les lettres et chiffres qui se ressemblent. */
    private const val KEY_LETTERS = "abcdefghjkmnpqrstuvwxyz23456789"
    val QUALITIES = listOf(480, 720, 1080, 1440, 2160)

    private lateinit var files: (String) -> SharedPreferences

    /** Ce qui vaut pour toute la TV : la liste des profils, la qualité, l'adresse pour le téléphone. */
    private lateinit var device: SharedPreferences

    /** Les données du profil choisi. */
    private lateinit var prefs: SharedPreferences

    fun init(context: Context) {
        files = { context.getSharedPreferences(it, Context.MODE_PRIVATE) }
        device = files("device")
        load()
    }

    // --- Profils ---

    val profiles: List<Profile>
        get() = runCatching {
            val array = JSONArray(device.getString("profiles", null) ?: "[]")
            (0 until array.length()).map { array.getJSONObject(it) }.map { Profile(it.getInt("id"), it.getString("name")) }
        }.getOrElse { emptyList() }.ifEmpty { listOf(Profile(0, "Principal")) }

    val profile: Profile
        get() = profiles.let { all -> all.firstOrNull { it.id == device.getInt("profile", 0) } ?: all.first() }

    /** Le premier profil garde le fichier d'avant les profils : ses données n'ont pas à être déplacées. */
    private fun fileOf(id: Int) = files(if (id == 0) "younopub" else "younopub-$id")

    private fun load() {
        flush()
        lists.clear()
        savedPlaylists = null
        prefs = fileOf(profile.id)
        progress = runCatching { JSONObject(prefs.getString("progress", null) ?: "{}") }.getOrElse { JSONObject() }
    }

    private fun writeProfiles(all: List<Profile>, current: Int) {
        val array = JSONArray()
        all.forEach { array.put(JSONObject().put("id", it.id).put("name", it.name)) }
        device.edit().putString("profiles", array.toString()).putInt("profile", current).commit()
        load()
    }

    fun switchTo(profile: Profile) = writeProfiles(profiles, profile.id)

    fun addProfile(name: String) {
        val new = Profile(profiles.maxOf { it.id } + 1, name)
        // Rien ne doit rester d'un ancien profil de même numéro.
        fileOf(new.id).edit().clear().commit()
        writeProfiles(profiles + new, new.id)
    }

    fun renameProfile(name: String) {
        val current = profile
        writeProfiles(profiles.map { if (it.id == current.id) it.copy(name = name) else it }, current.id)
    }

    /** Efface le profil choisi et ses données, puis passe au premier qui reste. */
    fun deleteProfile() {
        val current = profile
        val others = profiles.filter { it.id != current.id }
        if (others.isEmpty()) return
        maxHeight = maxHeight // peut être encore avec les données du premier profil
        writeProfiles(others, others.first().id)
        fileOf(current.id).edit().clear().commit()
    }

    // --- Sauvegarde ---

    fun export(): Backup {
        flush()
        return Backup(
            maxHeight,
            profiles.indexOf(profile),
            profiles.map { Backup.Entry(it.name, fileOf(it.id).all.filterValues { value -> value != null }) },
        )
    }

    /** Remplace toutes les données par celles de la sauvegarde. */
    fun restore(backup: Backup) {
        flush()
        maxHeight = backup.maxHeight
        val old = profiles
        backup.profiles.forEachIndexed { id, entry ->
            val edit = fileOf(id).edit().clear()
            for ((key, value) in entry.data) when (value) {
                is Boolean -> edit.putBoolean(key, value)
                is String -> edit.putString(key, value)
            }
            edit.commit()
        }
        writeProfiles(backup.profiles.mapIndexed { id, entry -> Profile(id, entry.name) }, backup.current)
        old.filter { it.id >= backup.profiles.size }.forEach { fileOf(it.id).edit().clear().commit() }
    }

    /** Partie secrète de l'adresse ouverte sur le téléphone. Elle ne change pas, pour rester dans ses favoris. */
    val phoneKey: String
        get() = device.getString("phoneKey", null) ?: newKey().also { device.edit().putString("phoneKey", it).apply() }

    private fun newKey(): String {
        val random = SecureRandom()
        return String(CharArray(10) { KEY_LETTERS[random.nextInt(KEY_LETTERS.length)] })
    }

    // --- Listes et réglages du profil ---

    val history: List<Item> get() = read("history")
    val follows: List<Item> get() = read("follows")

    /** À regarder plus tard, dans l'ordre d'ajout. */
    val later: List<Item> get() = read("later")

    /** Le dernier ajouté d'abord. */
    val favorites: List<Item> get() = read("favorites")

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

    /** Suit chaque chaîne qui ne l'est pas encore. Renvoie le nombre de chaînes ajoutées. */
    fun follow(channels: List<Item>): Int {
        val known = follows
        val urls = known.mapTo(HashSet()) { it.url }
        val new = channels.filter { urls.add(it.url) }
        if (new.isNotEmpty()) write("follows", (known + new).sortedBy { it.title.lowercase() })
        return new.size
    }

    /** Complète une chaîne suivie : l'export de Google ne donne pas son image, ni une vidéo son résumé. */
    fun setChannelDetails(url: String, thumb: String, summary: String) {
        val updated = follows.map {
            if (it.url == url) it.copy(thumb = it.thumb.ifEmpty { thumb }, summary = it.summary.ifEmpty { summary }) else it
        }
        if (updated != follows) write("follows", updated)
    }

    /** Dépend de la TV, pas du profil. Avant les profils, elle était avec le reste. */
    var maxHeight: Int
        get() = device.getInt("maxHeight", fileOf(0).getInt("maxHeight", 1080))
        set(value) = device.edit().putInt("maxHeight", value).apply()

    fun isLater(url: String) = later.any { it.url == url }

    fun toggleLater(video: Item) {
        val others = later.filter { it.url != video.url }
        write("later", if (isLater(video.url)) others else others + video)
    }

    fun isFavorite(url: String) = favorites.any { it.url == url }

    fun toggleFavorite(video: Item) {
        val others = favorites.filter { it.url != video.url }
        write("favorites", if (isFavorite(video.url)) others else listOf(video) + others)
    }

    /** Les playlists importées. */
    val playlists: List<Playlist>
        get() = savedPlaylists ?: runCatching { readPlaylists(prefs.getString("playlists", null) ?: "[]") }
            .getOrElse { emptyList() }.also { savedPlaylists = it }

    fun playlist(title: String): List<Item> = playlists.firstOrNull { it.title == title }?.videos.orEmpty()

    fun deletePlaylist(title: String) = writePlaylists(playlists.filter { it.title != title })

    fun removeFromPlaylist(title: String, video: Item) = writePlaylists(
        playlists.map { list ->
            if (list.title == title) list.copy(videos = list.videos.filter { it.url != video.url }) else list
        },
    )

    /** Ajoute ce qui manque, sans rien retirer : le même export peut être importé deux fois. */
    fun add(takeout: Takeout): Added {
        val channels = follow(takeout.channels)
        val known = later
        val new = missing(known, takeout.later)
        if (new.isNotEmpty()) write("later", known + new)

        val all = playlists.associateByTo(LinkedHashMap()) { it.title }
        val before = all.toMap()
        for (list in takeout.playlists) {
            val old = all[list.title]?.videos.orEmpty()
            all[list.title] = Playlist(list.title, old + missing(old, list.videos))
        }
        val changed = all.values.count { it != before[it.title] }
        if (changed > 0) writePlaylists(all.values.sortedBy { it.title.lowercase() })
        return Added(channels, new.size, changed)
    }

    private fun missing(known: List<Item>, new: List<Item>): List<Item> {
        val urls = known.mapTo(HashSet()) { it.url }
        return new.filter { urls.add(it.url) }
    }

    /** Complète une vidéo importée, partout où elle est rangée. */
    fun setDetails(video: Item) {
        fun isBare(item: Item) = item.url == video.url && item.title.isEmpty()
        fun fill(items: List<Item>) = items.map { if (isBare(it)) video else it }
        for (key in VIDEOS) if (read(key).any(::isBare)) {
            lists[key] = fill(read(key))
            unsaved += key
        }
        if (playlists.any { it.videos.any(::isBare) }) {
            savedPlaylists = playlists.map { it.copy(videos = fill(it.videos)) }
            unsaved += "playlists"
        }
        // Les titres arrivent un par un : une seule écriture pour plusieurs.
        saver.removeCallbacksAndMessages(null)
        saver.postDelayed(::flush, 2000)
    }

    private fun flush() {
        saver.removeCallbacksAndMessages(null)
        for (key in VIDEOS) if (key in unsaved) write(key, read(key))
        if ("playlists" in unsaved) writePlaylists(playlists)
    }

    private fun writePlaylists(all: List<Playlist>) {
        savedPlaylists = all
        unsaved -= "playlists"
        val array = JSONArray()
        all.forEach { array.put(JSONObject().put("title", it.title).put("videos", toJson(it.videos))) }
        prefs.edit().putString("playlists", array.toString()).apply()
    }

    internal fun readPlaylists(json: String): List<Playlist> {
        val array = JSONArray(json)
        return (0 until array.length()).map { array.getJSONObject(it) }
            .map { Playlist(it.getString("title"), fromJson(it.getJSONArray("videos"))) }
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

    val musicStyles = Choices(MUSIC_STYLES, MusicStyle.entries) { prefs }
    val themes = Choices(THEMES, Theme.entries) { prefs }

    /** Cochés à part, mais dans le même ordre et avec les mêmes boutons que dans « Nouveautés ». */
    val shortsThemes = Choices(SHORTS_THEMES, Theme.entries, row = THEMES) { prefs }

    /** Comme [followsWithThemes], pour les Shorts. */
    var followsWithShorts: Boolean
        get() = prefs.getBoolean("followsWithShorts", false)
        set(value) = prefs.edit().putBoolean("followsWithShorts", value).apply()

    /** Vrai la première fois : comment changer de Short n'est expliqué qu'une fois. */
    fun firstShort(): Boolean {
        if (device.getBoolean("shortsHint", false)) return false
        device.edit().putBoolean("shortsHint", true).apply()
        return true
    }

    /** Les chaînes suivies, en plus des thèmes cochés dans « Nouveautés ». */
    var followsWithThemes: Boolean
        get() = prefs.getBoolean("followsWithThemes", false)
        set(value) = prefs.edit().putBoolean("followsWithThemes", value).apply()

    fun skips(kind: Skip) = prefs.getBoolean(kind.key, true)

    fun setSkips(kind: Skip, value: Boolean) = prefs.edit().putBoolean(kind.key, value).apply()

    var autoplay: Boolean
        get() = prefs.getBoolean("autoplay", true)
        set(value) = prefs.edit().putBoolean("autoplay", value).apply()

    /** Langue des sous-titres à afficher, ou null s'ils sont masqués. */
    var subtitles: String?
        get() = prefs.getString("subtitles", null)
        set(value) = prefs.edit().putString("subtitles", value).apply()

    // Positions de lecture : url -> [position en ms, durée en ms, date en ms]

    /** Gardées en mémoire : chaque carte affichée les consulte. */
    private var progress = JSONObject()

    fun positionMs(url: String): Long = progress.optJSONArray(url)?.optLong(0) ?: 0

    fun durationMs(url: String): Long = progress.optJSONArray(url)?.optLong(1) ?: 0

    /** Quand la vidéo a été regardée, 0 si elle l'a été avec une version qui ne le notait pas. */
    fun watchedMs(url: String): Long = progress.optJSONArray(url)?.optLong(2) ?: 0

    fun percent(url: String): Int {
        val entry = progress.optJSONArray(url) ?: return 0
        val duration = entry.optLong(1)
        return if (duration > 0) (entry.optLong(0) * 100 / duration).toInt() else 0
    }

    fun saveProgress(url: String, positionMs: Long, durationMs: Long) {
        progress.put(url, JSONArray().put(positionMs).put(durationMs).put(System.currentTimeMillis()))
        writeProgress()
    }

    fun clearProgress(url: String) {
        if (progress.remove(url) != null) writeProgress()
    }

    private fun writeProgress() =
        prefs.edit().putString("progress", progress.toString()).apply()

    /** Listes déjà lues : celles d'un import peuvent contenir des milliers de vidéos. */
    private val lists = HashMap<String, List<Item>>()
    private var savedPlaylists: List<Playlist>? = null

    /** Listes complétées par [setDetails], pas encore enregistrées. */
    private val unsaved = HashSet<String>()
    private val saver = Handler(Looper.getMainLooper())

    private fun read(key: String): List<Item> = lists.getOrPut(key) {
        runCatching { fromJson(JSONArray(prefs.getString(key, null) ?: "[]")) }.getOrElse { emptyList() }
    }

    private fun write(key: String, items: List<Item>) {
        lists[key] = items
        unsaved -= key
        prefs.edit().putString(key, toJson(items).toString()).apply()
    }

    private fun fromJson(array: JSONArray) = (0 until array.length()).map { Item.fromJson(array.getJSONObject(it)) }

    private fun toJson(items: List<Item>) = JSONArray().apply { items.forEach { put(it.toJson()) } }
}
