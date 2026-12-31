package fr.younopub.tv

import android.util.Log
import java.io.IOException
import java.io.InputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.Executors

/** Petit serveur HTTP, juste ce qu'il faut pour la page du téléphone. */
class Server(private val answer: (Request) -> Response) {
    class Request(val method: String, val path: String, val body: ByteArray)

    class Response(
        val code: Int,
        val type: String = "text/plain; charset=utf-8",
        val body: ByteArray = ByteArray(0),
        val headers: Map<String, String> = emptyMap(),
    )

    // Un navigateur ouvre souvent des connexions d'avance, qui occupent une place sans rien demander.
    private val pool = Executors.newFixedThreadPool(8)
    private val socket = ServerSocket()

    val port get() = socket.localPort

    /** Bloquant. Garde le même port d'une fois à l'autre quand il est libre. */
    fun open(address: InetAddress? = null) {
        socket.reuseAddress = true
        val bound = PORTS.any { runCatching { socket.bind(InetSocketAddress(address, it)) }.isSuccess }
        if (!bound) throw IOException("Aucun port libre")
        pool.execute {
            while (true) {
                val client = try {
                    socket.accept()
                } catch (_: IOException) {
                    break // fermé
                }
                runCatching { pool.execute { client.use(::serve) } }.onFailure { client.close() }
            }
        }
    }

    fun close() {
        runCatching { socket.close() }
        pool.shutdown()
    }

    private fun serve(client: Socket) {
        try {
            client.soTimeout = 10_000
            val request = read(client.getInputStream().buffered())
            val response = when (request) {
                null -> return
                is Response -> request
                else -> answer(request as Request)
            }
            val head = StringBuilder("HTTP/1.1 ${response.code} \r\n")
            val headers = mapOf(
                "Content-Type" to response.type,
                "Content-Length" to "${response.body.size}",
                "Connection" to "close",
                "Cache-Control" to "no-store",
                "Referrer-Policy" to "no-referrer",
                "X-Content-Type-Options" to "nosniff",
            ) + response.headers
            headers.forEach { (name, value) -> head.append(name).append(": ").append(value).append("\r\n") }
            val output = client.getOutputStream()
            output.write(head.append("\r\n").toString().toByteArray())
            output.write(response.body)
            output.flush()
        } catch (e: IOException) {
            Log.d("YouNoPub", "Connexion du téléphone interrompue", e)
        }
    }

    /** Une [Request], une [Response] si la demande est refusée, ou null si le client n'a rien envoyé. */
    private fun read(input: InputStream): Any? {
        var room = MAX_HEAD
        fun line(): String? {
            val text = StringBuilder()
            while (true) {
                val byte = input.read()
                if (byte < 0 || --room < 0) return null
                if (byte == '\n'.code) return text.toString().trimEnd('\r')
                text.append(byte.toChar())
            }
        }

        val first = line()?.split(' ') ?: return null
        if (first.size != 3) return Response(400)
        var length = 0L
        while (true) {
            val header = line() ?: return null
            if (header.isEmpty()) break
            if (header.startsWith("Content-Length:", ignoreCase = true)) {
                length = header.substringAfter(':').trim().toLongOrNull() ?: return Response(400)
            }
        }
        if (length !in 0..MAX_BODY) return Response(413)
        val body = ByteArray(length.toInt())
        var count = 0
        while (count < body.size) {
            val read = input.read(body, count, body.size - count)
            if (read < 0) return null
            count += read
        }
        return Request(first[0], first[1].substringBefore('?'), body)
    }

    private companion object {
        val PORTS = 8765..8775
        const val MAX_HEAD = 16_384
        const val MAX_BODY = 10_000_000L
    }
}
