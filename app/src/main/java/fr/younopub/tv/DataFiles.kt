package fr.younopub.tv

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import android.widget.Toast
import org.json.JSONException
import java.io.IOException
import java.time.LocalDate

/** Sur un téléphone : importer les listes de YouTube, sauvegarder et restaurer avec les fichiers de l'appareil. */
class DataFiles(private val activity: Activity) {
    fun showMenu() {
        AlertDialog.Builder(activity)
            .setTitle(R.string.data)
            .setItems(
                arrayOf(
                    activity.getString(R.string.data_import),
                    activity.getString(R.string.data_save),
                    activity.getString(R.string.data_restore),
                ),
            ) { _, which ->
                when (which) {
                    0 -> explainImport()
                    1 -> ask(
                        SAVE,
                        Intent(Intent.ACTION_CREATE_DOCUMENT).setType("application/json")
                            .putExtra(Intent.EXTRA_TITLE, "younopub-${LocalDate.now()}.json"),
                    )
                    else -> askFile(RESTORE)
                }
            }
            .show()
    }

    private fun explainImport() {
        AlertDialog.Builder(activity)
            .setTitle(R.string.data_import)
            .setMessage(R.string.data_import_help)
            .setPositiveButton(R.string.data_choose) { _, _ -> askFile(IMPORT) }
            .setNeutralButton(R.string.data_takeout) { _, _ ->
                runCatching { activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(TAKEOUT))) }
                    .onFailure { say(TAKEOUT) }
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    /** Tous les types de fichiers : celui d'un ZIP ou d'un JSON téléchargé est souvent mal indiqué. */
    private fun askFile(request: Int) = ask(request, Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*"))

    @Suppress("DEPRECATION")
    private fun ask(request: Int, intent: Intent) {
        runCatching { activity.startActivityForResult(intent.addCategory(Intent.CATEGORY_OPENABLE), request) }
            .onFailure { say(activity.getString(R.string.data_no_files)) }
    }

    fun onResult(request: Int, uri: Uri) {
        when (request) {
            SAVE -> {
                val json = Store.export().toJson()
                Tasks.run({ write(uri, json) }) { result -> tell(result.map { activity.getString(R.string.data_saved) }) }
            }
            IMPORT -> Tasks.run({ Takeout.parse(read(uri), nameOf(uri)) }) { result ->
                tell(
                    result.mapCatching { takeout ->
                        require(!takeout.isEmpty) { activity.getString(R.string.data_nothing) }
                        val added = Store.add(takeout)
                        Phone.changed()
                        added.toString()
                    },
                )
            }
            RESTORE -> Tasks.run({ Backup.parse(read(uri).decodeToString()) }) { result ->
                result.onSuccess { confirmRestore(it) }.onFailure { tell(result.map { "" }) }
            }
        }
    }

    private fun confirmRestore(backup: Backup) {
        if (activity.isDestroyed) return
        AlertDialog.Builder(activity)
            .setTitle(R.string.data_restore)
            .setMessage(R.string.data_restore_help)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.data_replace) { _, _ ->
                Store.restore(backup)
                Phone.changed()
                say(activity.getString(R.string.data_restored))
            }
            .show()
    }

    private fun nameOf(uri: Uri): String =
        activity.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { if (it.moveToFirst()) it.getString(0) else null }.orEmpty()

    private fun read(uri: Uri): ByteArray =
        activity.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: throw IOException()

    /** « wt » : sans vider le fichier, la fin d'une sauvegarde plus longue y resterait. */
    private fun write(uri: Uri, text: String) =
        activity.contentResolver.openOutputStream(uri, "wt")?.use { it.write(text.toByteArray()) } ?: throw IOException()

    private fun tell(result: Result<String>) = say(
        result.getOrElse {
            when (it) {
                is JSONException -> activity.getString(R.string.data_unreadable)
                is IllegalArgumentException -> activity.getString(R.string.data_refused, it.message)
                else -> activity.getString(R.string.data_failed)
            }
        },
    )

    private fun say(text: String) = Toast.makeText(activity.applicationContext, text, Toast.LENGTH_LONG).show()

    companion object {
        private const val TAKEOUT = "https://takeout.google.com/takeout/custom/youtube"
        const val IMPORT = 10
        const val SAVE = 11
        const val RESTORE = 12
    }
}
