package ir.familyroute.app

import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * Local HTTP proxy that sits on the tablet's Wi-Fi address. Only the iPhones whose reserved IPs
 * are configured here are served; every other client gets 403. Each allowed IP is forwarded to
 * its own V2Ray local inbound port, so the two phones can have separate routing rules inside
 * one V2Ray core.
 */
class HttpProxyGate(
    private val port: Int,
    private val ipToUpstreamPort: Map<String, Int>
) {
    @Volatile
    private var running = false
    private var server: ServerSocket? = null
    private var pool: ExecutorService? = null

    fun start() {
        running = true
        val s = ServerSocket()
        s.reuseAddress = true
        s.bind(InetSocketAddress(port))
        server = s
        pool = Executors.newCachedThreadPool()
        Thread({ acceptLoop() }, "family-route-proxy-accept").start()
    }

    fun stop() {
        running = false
        try {
            server?.close()
        } catch (_: Exception) {
        }
        server = null
        pool?.shutdownNow()
        pool = null
    }

    private fun acceptLoop() {
        while (running) {
            val socket = try {
                server?.accept() ?: break
            } catch (e: Exception) {
                if (!running) break else continue
            }
            try {
                pool?.execute { handle(socket) }
            } catch (_: Exception) {
                try {
                    socket.close()
                } catch (_: Exception) {
                }
            }
        }
    }

    private fun handle(client: Socket) {
        var upstream: Socket? = null
        try {
            val ip = client.inetAddress?.hostAddress ?: ""
            val upstreamPort = ipToUpstreamPort[ip]
            if (upstreamPort == null) {
                reject(client, 403, "Forbidden")
                return
            }
            client.soTimeout = 30_000
            val input = BufferedInputStream(client.getInputStream())
            val header = readHeader(input)
            if (header == null || header.isEmpty()) return

            val up = Socket()
            upstream = up
            up.connect(InetSocketAddress("127.0.0.1", upstreamPort), 8000)
            up.soTimeout = 0
            up.getOutputStream().write(header)
            up.getOutputStream().flush()
            client.soTimeout = 0

            val down = Thread({ pump(up, client) }, "family-route-proxy-down")
            down.isDaemon = true
            down.start()
            pump(client, up)
            try {
                down.join(10_000)
            } catch (_: InterruptedException) {
            }
        } catch (_: Exception) {
        } finally {
            try {
                upstream?.close()
            } catch (_: Exception) {
            }
            try {
                client.close()
            } catch (_: Exception) {
            }
        }
    }

    private fun pump(from: Socket, to: Socket) {
        try {
            val buf = ByteArray(16 * 1024)
            val ins = from.getInputStream()
            val outs = to.getOutputStream()
            while (true) {
                val n = ins.read(buf)
                if (n < 0) break
                if (n == 0) continue
                outs.write(buf, 0, n)
                outs.flush()
            }
        } catch (_: Exception) {
        } finally {
            try {
                to.shutdownOutput()
            } catch (_: Exception) {
            }
        }
    }

    private fun readHeader(input: InputStream): ByteArray? {
        val out = ByteArrayOutputStream()
        val tail = StringBuilder()
        while (out.size() < 32 * 1024) {
            val b = input.read()
            if (b < 0) return if (out.size() == 0) null else out.toByteArray()
            out.write(b)
            tail.append(b.toChar())
            if (tail.length > 4) tail.deleteCharAt(0)
            if (tail.toString() == "\r\n\r\n") return out.toByteArray()
        }
        return out.toByteArray()
    }

    private fun reject(socket: Socket, code: Int, text: String) {
        try {
            val body = text.toByteArray(Charsets.UTF_8)
            val head = "HTTP/1.1 $code $text\r\nContent-Type: text/plain; charset=utf-8\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n"
            val out = socket.getOutputStream()
            out.write(head.toByteArray(Charsets.US_ASCII))
            out.write(body)
            out.flush()
        } catch (_: Exception) {
        }
    }
}
