package com.bufferbrowser

import java.io.BufferedInputStream
import java.io.InputStream
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.Executors

/**
 * 태블릿이 보낸 페이지 주소를 받는 작은 HTTP 서버.
 * POST /pair  pin=...            -> 200 토큰
 * POST /open  token=...&url=...  -> 200
 * POST /log   token=...          -> 200 기록
 */
class PageServer(
    private val tokens: TokenStore,
    private val onPin: (String) -> Unit,
    private val onOpen: (String) -> Unit,
    private val onLog: () -> String,
    private val onLogSent: (String) -> Unit,
) {
    interface TokenStore {
        fun all(): Set<String>
        fun add(token: String)
    }

    private val random = SecureRandom()
    private val pool = Executors.newFixedThreadPool(4)
    private val socket = ServerSocket(0)
    private var pin = ""
    private var failures = 0
    private var lockedUntil = 0L

    val port get() = socket.localPort

    fun start() {
        newPin()
        Thread {
            while (true) {
                val client = try { socket.accept() } catch (e: Exception) { break }
                try { pool.execute { client.use { runCatching { handle(it) } } } } catch (e: Exception) { client.close() }
            }
        }.start()
    }

    fun stop() {
        socket.close()
        pool.shutdown()
    }

    private fun newPin() {
        pin = "%06d".format(random.nextInt(1_000_000))
        failures = 0
        onPin(pin)
    }

    private fun handle(client: Socket) {
        client.soTimeout = 5_000
        val input = BufferedInputStream(client.getInputStream())
        val request = readLine(input).split(" ")
        val headers = HashMap<String, String>()
        while (true) {
            val line = readLine(input)
            if (line.isEmpty()) break
            if (headers.size >= 50) return
            headers[line.substringBefore(':').trim().lowercase()] = line.substringAfter(':').trim()
        }
        val length = headers["content-length"]?.toIntOrNull() ?: 0
        // Origin이 있으면 브라우저 속 웹페이지가 보낸 요청이므로 거부한다.
        val (code, body) =
            if (request.size < 2 || request[0] != "POST" || "origin" in headers || length !in 1..MAX_BODY) {
                403 to ""
            } else {
                val bytes = ByteArray(length)
                var read = 0
                while (read < length) {
                    val n = input.read(bytes, read, length - read)
                    if (n < 0) return
                    read += n
                }
                route(request[1], parse(String(bytes)))
            }
        client.getOutputStream().run {
            val bytes = body.toByteArray()
            write("HTTP/1.1 $code X\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n".toByteArray())
            write(bytes)
            flush()
        }
        if (code == 200 && request[1] == "/log") onLogSent(body)
    }

    private fun route(path: String, form: Map<String, String>): Pair<Int, String> = when (path) {
        "/pair" -> pair(form["pin"].orEmpty())
        "/open" -> {
            val url = form["url"].orEmpty()
            if (!allowed(form)) 401 to ""
            else if (!url.startsWith("http://") && !url.startsWith("https://")) 400 to ""
            else { onOpen(url); 200 to "" }
        }
        "/log" -> if (allowed(form)) 200 to onLog() else 401 to ""
        else -> 404 to ""
    }

    private fun allowed(form: Map<String, String>) = tokens.all().any { same(it, form["token"].orEmpty()) }

    @Synchronized private fun pair(given: String): Pair<Int, String> {
        if (System.currentTimeMillis() < lockedUntil) return 429 to ""
        if (!same(pin, given)) {
            if (++failures >= 5) {
                lockedUntil = System.currentTimeMillis() + 30_000
                newPin()
            }
            return 401 to ""
        }
        val token = ByteArray(24).also(random::nextBytes).joinToString("") { "%02x".format(it) }
        tokens.add(token)
        newPin()
        return 200 to token
    }

    private fun same(a: String, b: String) = MessageDigest.isEqual(a.toByteArray(), b.toByteArray())

    private fun parse(body: String) = body.split("&").associate {
        it.substringBefore("=") to URLDecoder.decode(it.substringAfter("=", ""), "UTF-8")
    }

    private fun readLine(input: InputStream): String {
        val sb = StringBuilder()
        while (true) {
            val c = input.read()
            if (c < 0 || c == '\n'.code) return sb.toString().trimEnd('\r')
            check(sb.length < 8_192)
            sb.append(c.toChar())
        }
    }

    companion object {
        const val SERVICE_TYPE = "_tvpage._tcp"
        private const val MAX_BODY = 16_384
    }
}
