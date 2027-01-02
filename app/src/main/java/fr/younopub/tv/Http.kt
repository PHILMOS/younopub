package fr.younopub.tv

import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.downloader.Request
import org.schabi.newpipe.extractor.downloader.Response
import org.schabi.newpipe.extractor.exceptions.ReCaptchaException
import java.net.HttpURLConnection
import java.net.URL

/** Client HTTP fourni à NewPipeExtractor. */
object Http : Downloader() {
    /** Ce que NewPipeExtractor envoie sans filtre. */
    private const val NO_FILTER = "\"params\":\"8AEB\""
    private const val USER_AGENT =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:153.0) Gecko/20100101 Firefox/153.0"

    private val searchParams = ThreadLocal<String>()

    /**
     * NewPipeExtractor ne connaît que les filtres par type : les autres remplacent son paramètre dans la requête
     * envoyée par [search]. Sans effet si [params] est null.
     */
    fun <T> withSearchParams(params: String?, search: () -> T): T {
        searchParams.set(params)
        try {
            return search()
        } finally {
            searchParams.remove()
        }
    }

    private fun bodyOf(request: Request): ByteArray? {
        val body = request.dataToSend() ?: return null
        val params = searchParams.get() ?: return body
        if ("/youtubei/v1/search" !in request.url()) return body
        val text = body.toString(Charsets.UTF_8)
        // Mieux vaut une erreur que des résultats non filtrés.
        check(NO_FILTER in text) { "Les filtres de recherche ne marchent plus" }
        return text.replace(NO_FILTER, "\"params\":\"$params\"").toByteArray()
    }

    override fun execute(request: Request): Response {
        val connection = URL(request.url()).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 15_000
            connection.readTimeout = 30_000
            connection.requestMethod = request.httpMethod()
            connection.setRequestProperty("User-Agent", USER_AGENT)
            for ((name, values) in request.headers()) {
                values.forEachIndexed { i, value ->
                    if (i == 0) connection.setRequestProperty(name, value)
                    else connection.addRequestProperty(name, value)
                }
            }

            bodyOf(request)?.let { body ->
                connection.doOutput = true
                connection.setFixedLengthStreamingMode(body.size)
                connection.outputStream.use { it.write(body) }
            }

            val code = connection.responseCode
            if (code == 429) {
                throw ReCaptchaException("YouTube limite temporairement cette connexion", request.url())
            }
            val stream = if (code >= 400) connection.errorStream else connection.inputStream
            val text = stream?.use { it.readBytes().toString(Charsets.UTF_8) }.orEmpty()
            // La ligne de statut HTTP apparaît sous la clé null : on l'écarte.
            val headers = HashMap<String, List<String>>()
            for ((name, values) in connection.headerFields) {
                if (name != null) headers[name] = values
            }
            return Response(
                code,
                connection.responseMessage.orEmpty(),
                headers,
                text,
                connection.url.toString(),
            )
        } finally {
            connection.disconnect()
        }
    }
}
