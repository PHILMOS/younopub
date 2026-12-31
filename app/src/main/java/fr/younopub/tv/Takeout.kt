package fr.younopub.tv

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.text.Normalizer
import java.util.zip.ZipInputStream

/** Une playlist importée, gardée sur l'appareil. */
data class Playlist(val title: String, val videos: List<Item>)

/** Ce que contient un export Google Takeout. [later] est « À regarder plus tard », dans l'ordre d'ajout. */
class Takeout(val channels: List<Item>, val later: List<Item>, val playlists: List<Playlist>) {
    val isEmpty get() = channels.isEmpty() && later.isEmpty() && playlists.isEmpty()

    companion object {
        // Les noms des colonnes et des fichiers dépendent de la langue du compte : on reconnaît la forme des lignes.

        /** « identifiant,adresse,nom ». */
        private val CHANNEL = Regex("""^"?(UC[\w-]{22})"?,"?https?://www\.youtube\.com/channel/[^,]*,(.*)$""")

        /** « identifiant,date d'ajout ». */
        private val VIDEO = Regex("""^"?([\w-]{11})"?,\s*"?(\d{4}-\d\d-\d\d[T ][^,"]*)"?$""")

        /** « Musique-vidéos.csv », « Musique videos(1).csv »… */
        private val SUFFIX = Regex("""[-\s]+v[ií]d[eé]os?\s*(\(\d+\))?$""", RegexOption.IGNORE_CASE)
        private val LATER = Regex(
            """watch.?later|(\S{1,2}\s)?regarder plus tard|später ansehen|ver más tarde|guarda più tardi|assistir mais tarde""",
            RegexOption.IGNORE_CASE,
        )
        private const val MAX_CSV = 5_000_000

        /** [file] : le ZIP reçu de Google, ou un des CSV qu'il contient. [name] dit de quelle playlist est un CSV. */
        fun parse(file: ByteArray, name: String): Takeout {
            val lists = ArrayList<Pair<String, List<String>>>()
            val isZip = file.size > 2 && file[0] == 'P'.code.toByte() && file[1] == 'K'.code.toByte()
            if (isZip) {
                ZipInputStream(ByteArrayInputStream(file)).use { zip ->
                    while (true) {
                        val entry = zip.nextEntry ?: break
                        if (entry.name.endsWith(".csv", ignoreCase = true)) lists += entry.name to lines(zip)
                    }
                }
            } else {
                lists += name to lines(file.inputStream())
            }

            val later = ArrayList<Item>()
            val playlists = ArrayList<Playlist>()
            for ((path, lines) in lists) {
                val rows = lines.mapNotNull { VIDEO.find(it)?.destructured }
                if (rows.isEmpty()) continue
                val title = titleOf(path)
                if (LATER.matches(title)) {
                    later += rows.sortedBy { (_, added) -> added }.map { (id) -> video(id) }
                } else {
                    playlists += Playlist(title, rows.map { (id) -> video(id) }.distinctBy { it.url })
                }
            }
            return Takeout(lists.flatMap { channels(it.second) }.distinctBy { it.url }, later.distinctBy { it.url }, playlists)
        }

        private fun titleOf(path: String): String {
            // Un iPhone écrit « é » en deux caractères.
            val file = Normalizer.normalize(path.substringAfterLast('/'), Normalizer.Form.NFC)
            val title = file.replace(Regex("""\.csv$""", RegexOption.IGNORE_CASE), "").replace(SUFFIX, "").trim()
            return title.ifEmpty { "Playlist importée" }
        }

        /** L'export ne donne ni le titre ni la chaîne : [Details] les demande quand la carte s'affiche. */
        private fun video(id: String) =
            Item("https://www.youtube.com/watch?v=$id", "", "", "", "https://i.ytimg.com/vi/$id/mqdefault.jpg", 0)

        private fun lines(input: InputStream): List<String> {
            val bytes = ByteArray(8192)
            val text = ByteArrayOutputStream()
            while (text.size() < MAX_CSV) {
                val read = input.read(bytes)
                if (read < 0) break
                text.write(bytes, 0, read)
            }
            return text.toString("UTF-8").removePrefix("\uFEFF").lines().map { it.trim() }
        }

        private fun channels(lines: List<String>): List<Item> = lines.mapNotNull { CHANNEL.find(it) }.map {
            val (id, title) = it.destructured
            val name = if (title.startsWith('"')) title.removeSurrounding("\"").replace("\"\"", "\"") else title
            Item.channel("https://www.youtube.com/channel/$id", name.ifBlank { id }, "")
        }
    }
}

/** Ce qu'un import a ajouté, sans ce qui était déjà là. */
class Added(private val channels: Int, private val later: Int, private val playlists: Int) {
    override fun toString(): String {
        fun count(n: Int, one: String, many: String) = if (n == 0) null else "$n " + if (n == 1) one else many
        val parts = listOfNotNull(
            count(channels, "chaîne", "chaînes"),
            count(later, "vidéo dans « À regarder »", "vidéos dans « À regarder »"),
            count(playlists, "playlist", "playlists"),
        )
        return if (parts.isEmpty()) "Rien de nouveau : tout y était déjà." else "Import réussi : ${parts.joinToString(", ")}."
    }
}
