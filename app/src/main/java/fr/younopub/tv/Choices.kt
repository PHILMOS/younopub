package fr.younopub.tv

import android.content.SharedPreferences

/** Un bouton à cocher au-dessus des vidéos : un style de musique ou un thème. */
interface Choice {
    val name: String
    val label: Int
}

/**
 * Les choix d'une rangée, gardés dans le profil : ceux qui sont cochés, leur ordre et ceux qu'on masque.
 * [row] : la clé de l'ordre et des boutons masqués, que deux rangées peuvent partager.
 */
class Choices<T : Choice>(
    private val key: String,
    private val all: List<T>,
    private val row: String = key,
    private val prefs: () -> SharedPreferences,
) {
    /** Dans l'ordre où ils ont été cochés. Sans son bouton, on ne pourrait plus en décocher un. */
    var chosen: List<T>
        get() = read(key) - hidden.toSet()
        set(value) = save(key, value)

    /** Tous, dans l'ordre voulu. Ceux d'une nouvelle version arrivent à la fin. */
    var order: List<T>
        get() = (read(row + ORDER) + all).distinct()
        set(value) = save(row + ORDER, value)

    val hidden get() = read(row + HIDDEN)
    val shown get() = order - hidden.toSet()

    fun toggle(choice: T) {
        chosen = if (choice in chosen) chosen - choice else chosen + choice
    }

    fun setHidden(choice: T, isHidden: Boolean) {
        save(row + HIDDEN, if (isHidden) hidden + choice else hidden - choice)
        if (isHidden) chosen -= choice
    }

    private fun read(key: String) = prefs().getString(key, null).orEmpty().split(',')
        .mapNotNull { name -> all.find { it.name == name } }

    private fun save(key: String, choices: List<T>) =
        prefs().edit().putString(key, choices.joinToString(",") { it.name }).apply()

    companion object {
        private const val ORDER = "Order"
        private const val HIDDEN = "Hidden"

        /** Ce qu'une sauvegarde doit contenir. */
        fun keys(key: String) = setOf(key, key + ORDER, key + HIDDEN)
    }
}
