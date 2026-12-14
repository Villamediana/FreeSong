package com.villamediana.sound.cast

import java.io.BufferedInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.security.SecureRandom
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/**
 * What the TV asks for: its type and a way to read it from a byte on (with how many bytes are left
 * from there, when known). The TV reads songs in ranges (to start fast and to seek), so every
 * source opens at any byte.
 */
class LanBody(val mime: String, val open: (from: Long) -> Opened) {
    class Opened(val stream: InputStream, val remaining: Long?)
}

/**
 * A tiny web server on this phone, only on the home network and only while a TV plays: the TV
 * (a Chromecast plays what it fetches itself) reads the songs through it — the files on the phone
 * and the songs streamed, which the phone fetches the way it always does. Every address carries a
 * secret made now ([token]), so nobody else on the network reaches anything; it serves nothing but
 * what [route] gives (GET and HEAD, with byte ranges).
 */
class LanServer(
    private val address: InetAddress,
    private val route: (List<String>) -> LanBody?,
) {
    val token: String = ByteArray(16).also(SecureRandom()::nextBytes).joinToString("") { "%02x".format(it) }
    private var socket: ServerSocket? = null
    private val open = AtomicInteger()
    private val pool: ExecutorService = Executors.newCachedThreadPool { r -> Thread(r, "tv-server").apply { isDaemon = true } }

    /** Where the TV finds [path] ("s/<videoId>", "f/<trackId>"…). */
    fun url(path: String): String {
        val s = socket ?: error("not started")
        val host = address.hostAddress
        return "http://$host:${s.localPort}/$token/$path"
    }

    @Synchronized
    fun start(): LanServer {
        if (socket != null) return this
        val s = ServerSocket(0, 16, address)
        socket = s
        pool.execute {
            while (!s.isClosed) {
                val client = try {
                    s.accept()
                } catch (e: IOException) {
                    break
                }
                if (open.incrementAndGet() > MAX_OPEN) {
                    open.decrementAndGet()
                    runCatching { client.close() }
                    continue
                }
                pool.execute {
                    try {
                        client.use { serve(it) }
                    } catch (e: IOException) {
                        // The TV closed it (a seek, the next song): nothing to do.
                    } finally {
                        open.decrementAndGet()
                    }
                }
            }
        }
        return this
    }

    @Synchronized
    fun stop() {
        runCatching { socket?.close() }
        socket = null
        pool.shutdownNow()
    }

    private fun serve(client: Socket) {
        client.soTimeout = READ_TIMEOUT_MS
        val input = BufferedInputStream(client.getInputStream())
        val out = client.getOutputStream()
        val request = readHead(input) ?: return
        val (method, target) = request.line.split(' ').let { if (it.size < 2) return else it[0] to it[1] }
        if (method != "GET" && method != "HEAD") return reply(out, 405, "Method Not Allowed")
        val parts = target.substringBefore('?').trim('/').split('/')
        if (parts.size < 2 || !same(parts[0], token)) return reply(out, 404, "Not Found")
        val body = try {
            route(parts.drop(1))
        } catch (e: Exception) {
            null
        } ?: return reply(out, 404, "Not Found")

        val range = request.headers["range"]?.let(::parseRange)
        val from = range?.first ?: 0L
        val opened = try {
            body.open(from)
        } catch (e: Exception) {
            return reply(out, if (from > 0) 416 else 502, if (from > 0) "Range Not Satisfiable" else "Bad Gateway")
        }
        opened.stream.use { stream -> send(out, method, body.mime, range, from, opened.remaining, stream) }
    }

    private fun send(out: OutputStream, method: String, mime: String, range: Pair<Long, Long?>?, from: Long, remaining: Long?, stream: InputStream) {
        val length = remaining?.let { from + it }
        val to = range?.second?.let { e -> length?.let { minOf(e, it - 1) } ?: e }
        val partial = range != null
        val head = StringBuilder()
        head.append(if (partial) "HTTP/1.1 206 Partial Content\r\n" else "HTTP/1.1 200 OK\r\n")
        head.append("Content-Type: ").append(mime).append("\r\n")
        head.append("Accept-Ranges: bytes\r\n")
        head.append("Access-Control-Allow-Origin: *\r\n")
        head.append("Connection: close\r\n")
        val count = when {
            to != null -> to - from + 1
            length != null -> length - from
            else -> null
        }
        if (count != null) head.append("Content-Length: ").append(count).append("\r\n")
        if (partial && length != null) head.append("Content-Range: bytes ").append(from).append('-').append(to ?: (length - 1)).append('/').append(length).append("\r\n")
        head.append("\r\n")
        out.write(head.toString().toByteArray(Charsets.ISO_8859_1))
        if (method == "HEAD") return out.flush()
        copy(stream, out, count)
        out.flush()
    }

    private class Head(val line: String, val headers: Map<String, String>)

    private fun readHead(input: InputStream): Head? {
        val lines = ArrayList<String>()
        val line = StringBuilder()
        var total = 0
        while (true) {
            val b = input.read()
            if (b < 0) return null
            if (++total > MAX_HEAD) return null
            if (b == '\n'.code) {
                val text = line.toString().trimEnd('\r')
                line.setLength(0)
                if (text.isEmpty()) break
                lines += text
            } else {
                line.append(b.toChar())
            }
        }
        if (lines.isEmpty()) return null
        val headers = lines.drop(1).mapNotNull { h ->
            val i = h.indexOf(':')
            if (i <= 0) null else h.substring(0, i).trim().lowercase() to h.substring(i + 1).trim()
        }.toMap()
        return Head(lines[0], headers)
    }

    private fun reply(out: OutputStream, code: Int, text: String, extra: String = "") {
        out.write("HTTP/1.1 $code $text\r\nContent-Length: 0\r\n${extra}Connection: close\r\n\r\n".toByteArray(Charsets.ISO_8859_1))
        out.flush()
    }

    private fun copy(input: InputStream, out: OutputStream, count: Long?) {
        val buffer = ByteArray(64 * 1024)
        var left = count ?: Long.MAX_VALUE
        while (left > 0) {
            val n = input.read(buffer, 0, minOf(buffer.size.toLong(), left).toInt())
            if (n < 0) break
            try {
                out.write(buffer, 0, n)
            } catch (e: SocketException) {
                return
            }
            left -= n
        }
    }

    /** The secret compared without telling by its time how much of it was right. */
    private fun same(a: String, b: String): Boolean = java.security.MessageDigest.isEqual(a.toByteArray(), b.toByteArray())

    companion object {
        private const val MAX_OPEN = 8
        private const val MAX_HEAD = 8 * 1024
        private const val READ_TIMEOUT_MS = 30_000

        /** "bytes=100-" → 100 to null; "bytes=100-199" → 100 to 199; a suffix or several ranges: none (the whole file). */
        fun parseRange(header: String): Pair<Long, Long?>? {
            val m = Regex("""bytes=(\d+)-(\d*)""").matchEntire(header.trim()) ?: return null
            val from = m.groupValues[1].toLongOrNull() ?: return null
            val to = m.groupValues[2].takeIf { it.isNotEmpty() }?.toLongOrNull()
            if (to != null && to < from) return null
            return from to to
        }
    }
}
