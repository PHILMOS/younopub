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
import java.net.URLDecoder
import java.time.LocalDate
import java.util.concurrent.ConcurrentHashMap

/**
 * La page que le téléphone ouvre sur le même réseau : envoyer une vidéo, piloter la lecture, importer les listes de YouTube, sauvegarder.
 * Elle ne répond que lorsque l'application est à l'écran, et à qui connaît son adresse secrète.
 */
object Phone : Application.ActivityLifecycleCallbacks {
    private const val TAG = "YouNoPub"
    private const val IMPORT = "POST import/"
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
            val route = request.method + " " + request.path.removePrefix("/$key/")
            if (route.startsWith(IMPORT)) {
                import(URLDecoder.decode(route.removePrefix(IMPORT), "UTF-8"), request.body)
            } else {
                route(route, request.body)
            }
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
        // {} si aucune vidéo n'est à l'écran.
        "GET state" -> json(Tasks.onMain { player?.state() ?: JSONObject() })
        "POST control" -> {
            val (name, value) = body.decodeToString().trim().split(' ', limit = 2) + ""
            if (Tasks.onMain { player?.command(name, value) } == true) text(200, "")
            else text(409, "Impossible pour le moment.")
        }
        "POST next" -> video(body)?.let { item ->
            val full = complete(item)
            if (Tasks.onMain { player?.playAfter(full) } != null) text(200, "Ajoutée à la suite.")
            else text(409, "Aucune vidéo n'est en cours sur la TV.")
        } ?: text(400, "Vidéo inconnue.")
        "POST find" -> find(body.decodeToString().trim())
        "POST play" -> video(body)?.let { item ->
            if (Tasks.onMain { play(item) }) text(200, "C'est parti sur la TV.")
            else text(409, "YouNoPub n'est plus à l'écran de la TV.")
        } ?: text(400, "Vidéo inconnue.")
        "POST later" -> video(body)?.let { item ->
            val full = complete(item)
            Tasks.onMain {
                if (!Store.isLater(full.url)) Store.toggleLater(full)
                changed()
            }
            text(200, "Ajoutée à « À regarder ».")
        } ?: text(400, "Vidéo inconnue.")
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

    /** D'un lien, on ne connaît pas encore le titre. Bloquant (réseau). */
    private fun complete(item: Item): Item =
        if (item.title.isEmpty()) Item.from(StreamInfo.getInfo(ServiceList.YouTube, item.url)) else item

    /** [name] : le nom du fichier, qui dit de quelle playlist est un CSV. */
    private fun import(name: String, body: ByteArray): Server.Response {
        val takeout = runCatching { Takeout.parse(body, name) }.getOrNull()
        if (takeout == null || takeout.isEmpty) {
            return text(400, "Rien à importer dans ce fichier. Il faut le ZIP reçu de Google, avec « abonnements » ou « playlists ».")
        }
        val message = Tasks.onMain {
            val added = Store.add(takeout).toString()
            changed()
            toast(added)
            added
        }
        return text(200, message)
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

    private val player get() = (current as? PlayerActivity)?.takeIf { !it.isFinishing }

    private fun play(item: Item): Boolean {
        val screen = current ?: return false
        player?.playNow(item) ?: PlayerActivity.start(screen, item)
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
