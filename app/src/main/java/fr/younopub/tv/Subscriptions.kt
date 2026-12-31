package fr.younopub.tv

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.util.zip.ZipInputStream

/** Lit les abonnements dans un export Google Takeout : le fichier ZIP reçu, ou le CSV qu'il contient. */
object Subscriptions {
    /** « identifiant,adresse,nom ». Le nom des colonnes et du fichier dépend de la langue du compte. */
    private val LINE = Regex("""^\uFEFF?"?(UC[\w-]{22})"?,"?https?://www\.youtube\.com/channel/[^,]*,(.*)$""")
    private const val MAX_CSV = 5_000_000

    fun parse(file: ByteArray): List<Item> {
        val isZip = file.size > 2 && file[0] == 'P'.code.toByte() && file[1] == 'K'.code.toByte()
        if (!isZip) return channels(file.inputStream())
        ZipInputStream(ByteArrayInputStream(file)).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: return emptyList()
                if (!entry.name.endsWith(".csv", ignoreCase = true)) continue
                // Les autres listes de l'export (commentaires, playlists) n'ont aucune ligne de cette forme.
                channels(zip).takeIf { it.isNotEmpty() }?.let { return it }
            }
        }
    }

    private fun channels(input: InputStream): List<Item> {
        val bytes = ByteArray(8192)
        val text = ByteArrayOutputStream()
        while (text.size() < MAX_CSV) {
            val read = input.read(bytes)
            if (read < 0) break
            text.write(bytes, 0, read)
        }
        return text.toString("UTF-8").lineSequence().mapNotNull { LINE.find(it.trim()) }.map {
            val (id, title) = it.destructured
            val name = if (title.startsWith('"')) title.removeSurrounding("\"").replace("\"\"", "\"") else title
            Item.channel("https://www.youtube.com/channel/$id", name.ifBlank { id }, "")
        }.distinctBy { it.url }.toList()
    }
}
