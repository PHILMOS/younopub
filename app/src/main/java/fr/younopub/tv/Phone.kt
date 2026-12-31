package fr.younopub.tv

import android.app.Activity
import android.app.Application
import android.content.Context
import android.os.Bundle
import android.util.Log
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.stream.StreamInfo
import java.net.Inet4Address
import java.net.NetworkInterface
import java.time.LocalDate
import java.util.concurrent.ConcurrentHashMap

/**
 * La page que le téléphone ouvre sur le même réseau : envoyer une vidéo, importer les abonnements, sauvegarder.
 * Elle ne répond que lorsque l'application est à l'écran, et à qui connaît son adresse secrète.
 */
object Phone : Application.ActivityLifecycleCallbacks {
    private const val TAG = "YouNoPub"
    private const val JSON = "application/json; charset=utf-8"

    private lateinit var context: Context
    private var server: Server? = null

    /** L'écran affiché, null quand l'application est en arrière-plan. */
    private var current: Activity? = null
    private var visible = 0

    /** Nombre d'imports et de restaurations : ce qui est affiché est peut-être à relire. */
    var changes = 0
        private set

    /** Résultats envoyés au téléphone : il ne renvoie que l'adresse de la vidéo choisie. */
    private val found = ConcurrentHashMap<String, Item>()

    fun init(app: Application) {
        context = app
        app.registerActivityLifecycleCallbacks(this)
    }

    /** L'adresse à ouvrir sur le téléphone, ou null si la TV n'a pas de réseau local. Bloquant. */
    fun address(): String? {
        val (port, key) = Tasks.onMain { server?.port to Store.phoneKey }
        // Le port est négatif tant que le serveur n'est pas ouvert.
        if (port == null || port <= 0) return null
        return localAddress()?.let { "http://$it:$port/$key/" }
    }

    private fun localAddress(): String? = NetworkInterface.getNetworkInterfaces().asSequence()
        // Ni VPN ni Wi-Fi Direct : le téléphone n'y est pas.
        .filter { it.isUp && !it.isLoopback && !it.isPointToPoint && !it.name.startsWith("p2p") }
        .flatMap { it.inetAddresses.asSequence() }
        .firstOrNull { it is Inet4Address && it.isSiteLocalAddress }?.hostAddress

    private fun open() {
        // Cette page pilote une TV.
        if (context.isTouch) return
        val new = Server(::answer)
        server = new
        Tasks.run({ new.open() }) { result ->
            result.onFailure { Log.w(TAG, "Page du téléphone indisponible", it) }
        }
    }

    // --- Réponses, hors du thread principal ---

    internal fun answer(request: Server.Request): Server.Response {
        val key = Tasks.onMain { Store.phoneKey }
        if (request.path == "/$key") return Server.Response(301, headers = mapOf("Location" to "/$key/"))
        if (!request.path.startsWith("/$key/")) return Server.Response(404)
        return try {
            route(request.method + " " + request.path.removePrefix("/$key/"), request.body)
        } catch (e: Exception) {
            Log.w(TAG, "Demande du téléphone en échec : ${request.path}", e)
            text(500, "Échec : ${e.message ?: e.javaClass.simpleName}")
        }
    }

    private fun route(route: String, body: ByteArray): Server.Response = when (route) {
        "GET " -> Server.Response(
            200,
            "text/html; charset=utf-8",
            context.assets.open("phone.html").use { it.readBytes() },
            mapOf(
                "Content-Security-Policy" to "default-src 'none'; img-src https:; connect-src 'self'; " +
                    "script-src 'unsafe-inline'; style-src 'unsafe-inline'",
            ),
        )
        "GET info" -> json(
            Tasks.onMain { JSONObject().put("profile", Store.profile.name).put("follows", Store.follows.size) },
        )
        "POST find" -> find(body.decodeToString().trim())
        "POST play" -> video(body)?.let { item ->
            if (Tasks.onMain { play(item) }) text(200, "C'est parti sur la TV.")
            else text(409, "YouNoPub n'est plus à l'écran de la TV.")
        } ?: text(400, "Vidéo inconnue.")
        "POST later" -> video(body)?.let { item ->
            // D'un lien, on ne connaît pas encore le titre.
            val full = if (item.title.isEmpty()) Item.from(StreamInfo.getInfo(ServiceList.YouTube, item.url)) else item
            Tasks.onMain {
                if (!Store.isLater(full.url)) Store.toggleLater(full)
                changed()
            }
            text(200, "Ajoutée à « À regarder ».")
        } ?: text(400, "Vidéo inconnue.")
        "POST subscriptions" -> subscriptions(body)
        "GET backup" -> Server.Response(
            200,
            JSON,
            Tasks.onMain { Store.export() }.toJson().toByteArray(),
            mapOf("Content-Disposition" to "attachment; filename=\"younopub-${LocalDate.now()}.json\""),
        )
        "POST restore" -> restore(body)
        else -> Server.Response(404)
    }

    /** Un lien, même au milieu d'un texte partagé, ou des mots à chercher. */
    private fun find(query: String): Server.Response {
        if (query.isEmpty()) return text(400, "Écrivez des mots ou collez un lien.")
        val link = Regex("""https?://\S+""").find(query)?.value
        if (link != null) {
            val url = videoUrl(link) ?: return text(400, "Ce lien n'est pas celui d'une vidéo YouTube.")
            return json(JSONObject().put("video", url))
        }
        val items = SearchFeed(query).first().items.filter { it.isVideo }
        if (found.size > 1000) found.clear()
        val array = JSONArray()
        for (item in items) {
            found[item.url] = item
            array.put(item.toJson())
        }
        return json(JSONObject().put("items", array))
    }

    internal fun videoUrl(link: String): String? = runCatching {
        val factory = ServiceList.YouTube.streamLHFactory
        factory.fromId(factory.fromUrl(link).id).url
    }.getOrNull()

    private fun video(body: ByteArray): Item? {
        val url = videoUrl(body.decodeToString().trim()) ?: return null
        return found[url] ?: Item(url, "", "", "", "", 0)
    }

    private fun subscriptions(body: ByteArray): Server.Response {
        val channels = runCatching { Subscriptions.parse(body) }.getOrElse { emptyList() }
        if (channels.isEmpty()) {
            return text(400, "Aucun abonnement dans ce fichier. Il faut le fichier ZIP reçu de Google, ou abonnements.csv.")
        }
        return text(
            200,
            Tasks.onMain {
                val added = Store.follow(channels)
                changed()
                val known = channels.size - added
                val message = when (added) {
                    0 -> "Ces chaînes étaient déjà toutes suivies."
                    1 -> "1 chaîne ajoutée."
                    else -> "$added chaînes ajoutées."
                } + if (added > 0 && known > 0) " Déjà suivies : $known." else ""
                toast(message)
                message
            },
        )
    }

    private fun restore(body: ByteArray): Server.Response {
        val backup = try {
            Backup.parse(body.decodeToString())
        } catch (e: IllegalArgumentException) {
            return text(400, "Sauvegarde refusée : ${e.message}.")
        } catch (_: JSONException) {
            return text(400, "Ce fichier n'est pas une sauvegarde lisible. Rien n'a été changé.")
        }
        Tasks.onMain {
            Store.restore(backup)
            changed()
            toast("Sauvegarde restaurée")
        }
        return text(200, "Sauvegarde restaurée sur la TV.")
    }

    private fun json(value: JSONObject) = Server.Response(200, JSON, value.toString().toByteArray())

    private fun text(code: Int, text: String) = Server.Response(code, body = text.toByteArray())

    // --- Sur le thread principal ---

    private fun play(item: Item): Boolean {
        val screen = current ?: return false
        if (screen is PlayerActivity && !screen.isFinishing) screen.playNow(item) else PlayerActivity.start(screen, item)
        return true
    }

    /** Les autres écrans se mettent à jour quand on y revient. */
    fun changed() {
        changes++
        WatchNext.sync(context)
        (current as? MainActivity)?.refresh()
    }

    private fun toast(message: String) = Toast.makeText(context, message, Toast.LENGTH_LONG).show()

    override fun onActivityStarted(activity: Activity) {
        current = activity
        if (visible++ == 0) open()
    }

    override fun onActivityStopped(activity: Activity) {
        if (current === activity) current = null
        if (--visible == 0) {
            server?.close()
            server = null
        }
    }

    override fun onActivityCreated(activity: Activity, state: Bundle?) = Unit
    override fun onActivityResumed(activity: Activity) {
        current = activity
    }
    override fun onActivityPaused(activity: Activity) = Unit
    override fun onActivitySaveInstanceState(activity: Activity, state: Bundle) = Unit
    override fun onActivityDestroyed(activity: Activity) = Unit
}
