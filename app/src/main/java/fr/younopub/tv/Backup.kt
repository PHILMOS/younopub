package fr.younopub.tv

import org.json.JSONArray
import org.json.JSONObject

/** Tous les profils et la qualité choisie, à garder dans un fichier pour changer de TV. */
class Backup(val maxHeight: Int, val current: Int, val profiles: List<Entry>) {
    /** [data] : les données telles que [Store] les enregistre. */
    class Entry(val name: String, val data: Map<String, Any?>)

    fun toJson(): String {
        val entries = JSONArray()
        for (profile in profiles) {
            val data = JSONObject()
            profile.data.filterKeys { it in KEYS }.forEach { (key, value) -> data.put(key, value) }
            entries.put(JSONObject().put("name", profile.name).put("data", data))
        }
        return JSONObject()
            .put("app", "younopub")
            .put("format", FORMAT)
            .put("maxHeight", maxHeight)
            .put("current", current)
            .put("profiles", entries)
            .toString(1)
    }

    companion object {
        private const val FORMAT = 1
        private val LISTS = setOf("history", "follows", "later", "favorites")
        private val FLAGS = Skip.entries.map { it.key } + "autoplay" + "followsWithThemes" + "followsWithShorts"
        private val KEYS = LISTS + FLAGS + setOf("searches", "progress", "subtitles", "playlists") +
            Choices.keys(Store.MUSIC_STYLES) + Choices.keys(Store.THEMES) + Store.SHORTS_THEMES

        /** Vérifie tout avant de rendre la sauvegarde : un fichier abîmé ne doit rien effacer. */
        fun parse(json: String): Backup {
            val root = JSONObject(json)
            require(root.optString("app") == "younopub") { "ce n'est pas une sauvegarde de YouNoPub" }
            require(root.getInt("format") <= FORMAT) { "elle vient d'une version plus récente de YouNoPub" }
            val array = root.getJSONArray("profiles")
            require(array.length() > 0) { "elle est vide" }
            val profiles = (0 until array.length()).map { array.getJSONObject(it) }.map { profile ->
                val data = profile.getJSONObject("data")
                Entry(profile.getString("name"), data.keys().asSequence().filter { it in KEYS }.associateWith { read(data, it) })
            }
            val quality = root.optInt("maxHeight").takeIf { it in Store.QUALITIES } ?: 1080
            return Backup(quality, root.optInt("current").coerceIn(profiles.indices), profiles)
        }

        private fun read(data: JSONObject, key: String): Any {
            if (key in FLAGS) return data.getBoolean(key)
            val text = data.getString(key)
            when (key) {
                in LISTS -> JSONArray(text).let { list ->
                    (0 until list.length()).forEach { Item.fromJson(list.getJSONObject(it)) }
                }
                "searches" -> JSONArray(text)
                "playlists" -> Store.readPlaylists(text)
                "progress" -> JSONObject(text)
            }
            return text
        }
    }
}
