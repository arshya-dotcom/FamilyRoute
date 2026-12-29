package ir.familyroute.app

import android.util.Base64
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/**
 * Reads a Hiddify-style subscription URL. The body is usually a base64 blob of share links, but
 * plain text lists are accepted too. Only links the embedded V2Ray core can run are kept
 * (vless / vmess / trojan / ss); hysteria2 and tuic links are skipped.
 */
object Subscription {
    private val SCHEMES = listOf("vless://", "vmess://", "trojan://", "ss://")

    data class Result(val links: List<String>, val skipped: Int)

    fun fetch(urlText: String): Result {
        val url = try {
            URL(urlText.trim())
        } catch (e: Exception) {
            throw IllegalArgumentException("نشانی سابسکریپشن نامعتبر است")
        }
        if (url.protocol != "https" && url.protocol != "http") {
            throw IllegalArgumentException("نشانی سابسکریپشن باید http یا https باشد")
        }
        val connection = try {
            url.openConnection() as HttpURLConnection
        } catch (e: Exception) {
            throw IOException("اتصال به سرور سابسکریپشن ممکن نشد")
        }
        try {
            connection.connectTimeout = 15_000
            connection.readTimeout = 25_000
            connection.instanceFollowRedirects = true
            connection.requestMethod = "GET"
            connection.setRequestProperty("User-Agent", "FamilyRoute/1.0 (Android)")
            connection.setRequestProperty("Accept", "*/*")
            val code = connection.responseCode
            if (code !in 200..299) throw IOException("سرور سابسکریپشن کد $code داد")
            val body = connection.inputStream.use { it.readBytes() }
            return linksFromBody(String(body, Charsets.UTF_8))
        } finally {
            connection.disconnect()
        }
    }

    fun linksFromBody(body: String): Result {
        val text = body.trim()
        if (text.isEmpty()) return Result(emptyList(), 0)
        val plain = if (text.contains("://")) text else decodeBase64(text) ?: text
        val supported = ArrayList<String>()
        var skipped = 0
        for (rawLine in plain.lineSequence()) {
            val line = rawLine.trim()
            if (line.isEmpty()) continue
            if (SCHEMES.any { line.startsWith(it, true) }) {
                if (line !in supported) supported.add(line)
            } else if (line.contains("://")) {
                skipped++
            }
        }
        return Result(supported, skipped)
    }

    private fun decodeBase64(text: String): String? {
        return try {
            var t = text.filterNot { it.isWhitespace() }
            t = t.replace('-', '+').replace('_', '/')
            while (t.length % 4 != 0) t += "="
            val decoded = String(Base64.decode(t, Base64.DEFAULT), Charsets.UTF_8)
            if (decoded.contains("://")) decoded else null
        } catch (e: Exception) {
            null
        }
    }
}
