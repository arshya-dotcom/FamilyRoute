package ir.familyroute.app

import java.io.BufferedInputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket

object Pac {
    /**
     * Proxy auto-config script. Only the listed Instagram domains go through the tablet proxy;
     * every other host (Eitaa and the rest) resolves DIRECT, so the iPhone never sends it to us.
     */
    fun script(proxyHost: String, proxyPort: Int, domains: List<String>): String {
        val conditions = domains.joinToString(" || ") { d ->
            "dnsDomainIs(host, \".$d\") || host == \"$d\""
        }
        return "function FindProxyForURL(url, host) {\n" +
            "  host = host.toLowerCase();\n" +
            "  if ($conditions) return \"PROXY $proxyHost:$proxyPort\";\n" +
            "  return \"DIRECT\";\n" +
            "}\n"
    }
}

/**
 * Serves one PAC file per iPhone over HTTP on the tablet. The URL carries a random per-device
 * token and is only answered for the IP reserved for that phone, so another device on the same
 * Wi-Fi cannot pull someone else's PAC or proxy through the tablet.
 */
class PacServer(
    private val port: Int,
    private val allowedIps: Set<String>,
    private val tokenToName: Map<String, String>,
    private val proxyHost: String,
    private val proxyPort: Int,
    private val tunnelDomains: List<String>
) {
    @Volatile
    private var running = false
    private var server: ServerSocket? = null

    fun start() {
        running = true
        val s = ServerSocket()
        s.reuseAddress = true
        s.bind(InetSocketAddress("0.0.0.0", port))
        server = s
        Thread({ acceptLoop() }, "family-route-pac-accept").start()
    }

    fun stop() {
        running = false
        try {
            server?.close()
        } catch (_: Exception) {
        }
        server = null
    }

    private fun acceptLoop() {
        while (running) {
            val socket = try {
                server?.accept() ?: break
            } catch (e: Exception) {
                if (!running) break else continue
            }
            Thread({ handle(socket) }, "family-route-pac-conn").apply { isDaemon = true }.start()
        }
    }

    private fun handle(socket: Socket) {
        try {
            socket.soTimeout = 5000
            val ip = socket.inetAddress?.hostAddress ?: ""
            val input = BufferedInputStream(socket.getInputStream())
            val line = readLine(input)
            val out = socket.getOutputStream()
            if (line == null) return
            // Consume all headers before closing so unread bytes cannot reset the response.
            var end = 1 // readLine already consumed the first newline
            var remaining = 32 * 1024
            while (end != 2) {
                if (remaining-- <= 0) return
                when (input.read()) {
                    -1 -> return
                    '\n'.code -> end++
                    '\r'.code -> Unit
                    else -> end = 0
                }
            }
            if (ip !in allowedIps) {
                respond(out, 403, "Forbidden", "text/plain; charset=utf-8")
                return
            }
            val parts = line.split(" ")
            if (parts.size < 2) {
                respond(out, 400, "Bad Request", "text/plain; charset=utf-8")
                return
            }
            val path = parts[1].substringBefore("?")
            val token = if (path.startsWith("/pac/")) path.removePrefix("/pac/") else ""
            if (!tokenToName.containsKey(token)) {
                respond(out, 404, "Not Found", "text/plain; charset=utf-8")
                return
            }
            respond(out, 200, Pac.script(proxyHost, proxyPort, tunnelDomains), "application/x-ns-proxy-autoconfig")
        } catch (_: Exception) {
        } finally {
            try {
                socket.close()
            } catch (_: Exception) {
            }
        }
    }

    private fun readLine(input: InputStream): String? {
        val buf = StringBuilder()
        while (buf.length < 4096) {
            val b = input.read()
            if (b < 0) break
            if (b == '\n'.code) break
            if (b != '\r'.code) buf.append(b.toChar())
        }
        return if (buf.isEmpty()) null else buf.toString()
    }

    private fun respond(out: OutputStream, code: Int, body: String, contentType: String) {
        val reason = when (code) {
            200 -> "OK"
            400 -> "Bad Request"
            403 -> "Forbidden"
            404 -> "Not Found"
            else -> "Error"
        }
        val bytes = body.toByteArray(Charsets.UTF_8)
        val header = "HTTP/1.1 $code $reason\r\n" +
            "Content-Type: $contentType\r\n" +
            "Content-Length: ${bytes.size}\r\n" +
            "Cache-Control: no-store\r\n" +
            "Connection: close\r\n\r\n"
        out.write(header.toByteArray(Charsets.US_ASCII))
        out.write(bytes)
        out.flush()
    }
}
