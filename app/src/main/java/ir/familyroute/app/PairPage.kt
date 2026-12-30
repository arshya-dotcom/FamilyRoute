package ir.familyroute.app

import java.net.InetSocketAddress
import java.net.ServerSocket
import java.security.SecureRandom
import android.os.SystemClock

/** Short-lived setup page. No proxy access is granted by opening the page. */
class PairPage(private val host: String, private val pac: String) : java.io.Closeable {
    private val listener = ServerSocket().apply { reuseAddress = true }
    private val random = SecureRandom()
    private val path = "/${100000 + random.nextInt(900000)}"
    private val deadline = SystemClock.elapsedRealtime() + 120000L

    override fun close() = listener.close()

    fun serve(ready: (String) -> Unit, found: (String, Int) -> Unit) {
        listener.bind(InetSocketAddress("0.0.0.0", 8082))
        ready("http://$host:8082$path")
        while (!listener.isClosed) {
            val left = deadline - SystemClock.elapsedRealtime()
            if (left <= 0) throw java.net.SocketTimeoutException()
            listener.soTimeout = left.toInt()
            listener.accept().use { client ->
                try {
                    client.soTimeout = 2000
                    val input = client.getInputStream().buffered()
                    val request = StringBuilder()
                    var lines = 0
                    var first = true
                    for (i in 1..16384) {
                        val b = input.read()
                        if (b < 0) return@use
                        if (b == 13) continue
                        if (b == 10) {
                            first = false
                            if (++lines == 2) break
                        } else {
                            lines = 0
                            if (first) request.append(b.toChar())
                        }
                    }
                    val ip = client.inetAddress.hostAddress ?: return@use
                    if (lines != 2 || !request.startsWith("GET $path HTTP/") ||
                        ip == host || !V2RayConfigBuilder.isValidIpv4(ip)) return@use
                    val pin = 1000 + random.nextInt(9000)
                    val body = """<!doctype html><html dir="rtl" lang="fa"><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
                        <style>body{font:18px/1.8 system-ui;margin:8%;color:#0b3b33}textarea{width:100%;font-size:17px;padding:10px}</style>
                        <h2>آیفون به تبلت رسید</h2>کد <b>$pin</b> را روی تبلت تأیید کن. بعد از روشن شدن سرویس، روی نشانی بزن و Copy را انتخاب کن.
                        <p><textarea dir="ltr" rows="3" readonly onclick="this.select()">$pac</textarea></p>
                        در تنظیمات Wi-Fi کنار شبکه روی ⓘ بزن. در Configure Proxy حالت Automatic را انتخاب کن، نشانی را در URL بچسبان و Save را بزن. برای لغو، Off را انتخاب کن.</html>""".toByteArray()
                    val out = client.getOutputStream()
                    out.write("HTTP/1.1 200 OK\r\nContent-Type: text/html; charset=utf-8\r\nCache-Control: no-store\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n".toByteArray())
                    out.write(body)
                    out.flush()
                    found(ip, pin)
                    return
                } catch (_: java.io.IOException) { /* Ignore abandoned browser connections. */ }
            }
        }
    }
}
