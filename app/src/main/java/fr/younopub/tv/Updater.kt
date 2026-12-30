package fr.younopub.tv

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import android.os.SystemClock
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL

/** [previous] va de la version la plus récente à la plus ancienne. */
data class AppVersion(val code: Int, val name: String, val notes: String, val previous: List<AppVersion> = emptyList()) {
    /** Cette version et les précédentes, sans celles que [installed] contient déjà. */
    fun since(installed: Int): List<AppVersion> = (listOf(this) + previous).filter { it.code > installed }

    companion object {
        fun parse(json: String): AppVersion {
            val latest = JSONObject(json)
            val history = latest.optJSONArray("history") ?: JSONArray()
            return read(latest).copy(previous = (0 until history.length()).map { read(history.getJSONObject(it)) })
        }

        private fun read(json: JSONObject) =
            AppVersion(json.getInt("versionCode"), json.getString("versionName"), json.optString("notes"))
    }
}

/**
 * Cherche une version plus récente sur la branche `apk` du dépôt et la remet à l'installateur d'Android,
 * qui demande confirmation. À utiliser depuis le thread principal.
 */
object Updater {
    sealed interface State {
        data object Ready : State
        data class Downloading(val percent: Int) : State
        data object Confirming : State

        /** [reason] est null quand c'est le réseau qui a manqué. */
        data class Failed(val reason: String?) : State
    }

    private const val TAG = "YouNoPub"
    private const val PERIOD_MS = 6 * 3_600_000L

    internal var base = "https://raw.githubusercontent.com/PHILMOS/younopub/apk"

    /** Appelés à chaque changement. */
    val listeners = LinkedHashSet<() -> Unit>()

    var state: State = State.Ready
        set(value) {
            field = value
            changed()
        }

    /** La dernière version publiée, même si c'est celle-ci. */
    var latest: AppVersion? = null
        private set

    /** La version à proposer, ou null si l'application est à jour. */
    val available: AppVersion? get() = latest?.takeIf { it.code > BuildConfig.VERSION_CODE }

    var checking = false
        private set
    private var checkedAt: Long? = null

    private fun changed() = listeners.toList().forEach { it() }

    /** Ne redemande à GitHub que toutes les six heures, sauf avec [force]. */
    fun check(force: Boolean = false) {
        val now = SystemClock.elapsedRealtime()
        if (checking || (!force && checkedAt?.let { now - it < PERIOD_MS } == true)) return
        checking = true
        changed()
        Tasks.run({
            open("version.json") { input, _ -> AppVersion.parse(input.readBytes().toString(Charsets.UTF_8)) }
        }) { result ->
            checking = false
            result.onSuccess {
                latest = it
                checkedAt = now
            }.onFailure { Log.w(TAG, "Recherche de mise à jour impossible", it) }
            changed()
        }
    }

    fun install(context: Context) {
        if (state is State.Downloading) return
        state = State.Downloading(0)
        val app = context.applicationContext
        Tasks.run({ send(app) }) { result ->
            result.onSuccess {
                // La réponse d'Android peut être arrivée la première.
                if (state is State.Downloading) state = State.Confirming
            }.onFailure {
                Log.w(TAG, "Mise à jour impossible", it)
                state = State.Failed(if (it is IOException) null else it.message.orEmpty())
            }
        }
    }

    private fun send(app: Context) {
        val installer = app.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        params.setAppPackageName(app.packageName)
        val id = installer.createSession(params)
        try {
            installer.openSession(id).use { session ->
                open("younopub.apk") { input, size -> copy(input, size, session) }
                // Android complète cette intention avec le résultat : elle doit rester modifiable.
                val mutable = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
                val result = PendingIntent.getBroadcast(
                    app, 0, Intent(app, InstallReceiver::class.java), PendingIntent.FLAG_UPDATE_CURRENT or mutable,
                )
                session.commit(result.intentSender)
            }
        } catch (e: Exception) {
            runCatching { installer.abandonSession(id) }
            throw e
        }
    }

    private fun copy(input: InputStream, size: Long, session: PackageInstaller.Session) {
        session.openWrite("app", 0, size).use { output ->
            val buffer = ByteArray(1 shl 16)
            var done = 0L
            var shown = 0
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                output.write(buffer, 0, read)
                done += read
                val percent = if (size > 0) (done * 100 / size).toInt() else 0
                if (percent != shown) {
                    shown = percent
                    Tasks.ui { if (state is State.Downloading) state = State.Downloading(percent) }
                }
            }
            session.fsync(output)
        }
    }

    /** Donne le fichier à [read] avec sa taille, ou -1 si elle est inconnue. */
    private fun <T> open(file: String, read: (InputStream, Long) -> T): T {
        val connection = URL("$base/$file").openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 15_000
            connection.readTimeout = 30_000
            // Sans compression, la taille annoncée est celle du fichier.
            connection.setRequestProperty("Accept-Encoding", "identity")
            if (connection.responseCode != 200) throw IOException("HTTP ${connection.responseCode}")
            val size = connection.getHeaderField("Content-Length")?.toLongOrNull() ?: -1
            return connection.inputStream.use { read(it, size) }
        } finally {
            connection.disconnect()
        }
    }
}

/** Reçoit les réponses de l'installateur d'Android. */
class InstallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                Updater.state = Updater.State.Confirming
                @Suppress("DEPRECATION") // La variante typée est défaillante sur Android 13.
                intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
                    ?.let { context.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            }
            PackageInstaller.STATUS_SUCCESS, PackageInstaller.STATUS_FAILURE_ABORTED ->
                Updater.state = Updater.State.Ready
            else -> Updater.state =
                Updater.State.Failed(intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE).orEmpty())
        }
    }
}
