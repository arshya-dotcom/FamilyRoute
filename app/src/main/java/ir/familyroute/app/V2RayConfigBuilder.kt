package ir.familyroute.app

import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLDecoder

/**
 * Turns a user-supplied V2Ray share link (vless / vmess / trojan / ss) or a full V2Ray client
 * JSON into the JSON config the embedded V2Ray core understands, with one local HTTP inbound
 * per iPhone and per-device routing: Instagram (and its CDN) through the tunnel, everything
 * else (including Eitaa) directly.
 */
object V2RayConfigBuilder {
    const val INBOUND_PORT_BASE = 10810
    const val GATE_PORT = 8080
    const val PAC_PORT = 8081

    val TUNNEL_DOMAINS = listOf("instagram.com", "cdninstagram.com", "fbcdn.net")
    val DIRECT_DOMAINS = listOf("eitaa.com", "eitaa.ir")

    class BuildException(message: String) : Exception(message)

    fun inboundPort(index: Int): Int = INBOUND_PORT_BASE + index

    fun isValidIpv4(ip: String): Boolean {
        val parts = ip.trim().split(".")
        if (parts.size != 4) return false
        return parts.all { p -> p.isNotEmpty() && p.length <= 3 && p.all { it.isDigit() } && (p.toIntOrNull() ?: 999) in 0..255 }
    }

    fun buildCoreConfig(input: String, devices: List<ConfigStore.Device>): String {
        val proxy = buildProxyOutbound(input)
        val inbounds = JSONArray()
        val rules = JSONArray()
        var active = 0
        for (d in devices) {
            if (!d.enabled) continue
            val ip = d.ip.trim()
            if (!isValidIpv4(ip)) continue
            val tag = "in-${d.index}"
            inbounds.put(httpInbound(tag, inboundPort(d.index)))
            rules.put(domainRule(tag, TUNNEL_DOMAINS, "proxy"))
            rules.put(domainRule(tag, DIRECT_DOMAINS, "direct"))
            active++
        }
        if (active == 0) throw BuildException("حداقل یک گوشی را با اتصال آسان آیفون وصل کن")

        val root = JSONObject()
        root.put("log", JSONObject().put("loglevel", "warning"))
        root.put("inbounds", inbounds)
        root.put("outbounds", JSONArray().put(freedomOutbound()).put(proxy).put(blackholeOutbound()))
        root.put("routing", JSONObject().put("domainStrategy", "AsIs").put("rules", rules))
        return root.toString(2)
    }

    fun buildTestConfig(input: String): String = buildTestConfig(buildProxyOutbound(input))

    fun buildTestConfig(outbound: JSONObject): String {
        val proxy = JSONObject(outbound.toString())
        proxy.put("tag", "proxy")
        val root = JSONObject()
        root.put("log", JSONObject().put("loglevel", "warning"))
        root.put("inbounds", JSONArray())
        root.put("outbounds", JSONArray().put(proxy).put(freedomOutbound()).put(blackholeOutbound()))
        return root.toString()
    }

    /** Display name of a share link: its #fragment, vmess "ps", or the server host. */
    fun candidateName(link: String): String {
        val fragment = link.substringAfter("#", "")
        if (fragment.isNotEmpty()) return pctDecode(fragment)
        return try {
            if (link.startsWith("vmess://", true)) {
                val body = link.substringAfter("://").substringBefore("#").trim()
                val name = JSONObject(String(b64decode(body), Charsets.UTF_8)).optString("ps")
                name.ifEmpty { "vmess" }
            } else {
                parseLink(link).host
            }
        } catch (e: Exception) {
            "سرور"
        }
    }

    private fun httpInbound(tag: String, port: Int): JSONObject {
        return JSONObject()
            .put("tag", tag)
            .put("listen", "127.0.0.1")
            .put("port", port)
            .put("protocol", "http")
            .put("settings", JSONObject().put("timeout", 600).put("allowTransparent", false))
            .put(
                "sniffing",
                JSONObject()
                    .put("enabled", true)
                    .put("destOverride", JSONArray().put("http").put("tls"))
                    .put("routeOnly", false)
            )
    }

    private fun freedomOutbound(): JSONObject {
        return JSONObject()
            .put("tag", "direct")
            .put("protocol", "freedom")
            .put("settings", JSONObject().put("domainStrategy", "UseIP"))
    }

    private fun blackholeOutbound(): JSONObject {
        return JSONObject().put("tag", "block").put("protocol", "blackhole")
    }

    private fun domainRule(inboundTag: String, domains: List<String>, outboundTag: String): JSONObject {
        val list = JSONArray()
        for (d in domains) list.put("domain:$d")
        return JSONObject()
            .put("type", "field")
            .put("inboundTag", JSONArray().put(inboundTag))
            .put("domain", list)
            .put("outboundTag", outboundTag)
    }

    // ---------------------------------------------------------------------------------------
    // Share link / JSON parsing
    // ---------------------------------------------------------------------------------------

    fun buildProxyOutbound(input: String): JSONObject {
        val text = input.trim()
        if (text.isEmpty()) throw BuildException("کانفیگ V2Ray خالی است")
        if (text.startsWith("{")) return fromFullJson(text)
        val link = text.lineSequence().map { it.trim() }.firstOrNull {
            it.startsWith("vless://", true) || it.startsWith("vmess://", true) ||
                it.startsWith("trojan://", true) || it.startsWith("ss://", true)
        } ?: throw BuildException("کانفیگ باید لینک vless/vmess/trojan/ss یا JSON کامل V2Ray باشد")
        return when {
            link.startsWith("vless://", true) -> fromVless(link)
            link.startsWith("vmess://", true) -> fromVmess(link)
            link.startsWith("trojan://", true) -> fromTrojan(link)
            else -> fromShadowsocks(link)
        }
    }

    private fun fromFullJson(text: String): JSONObject {
        val root = try {
            JSONObject(text)
        } catch (e: Exception) {
            throw BuildException("JSON کانفیگ خوانده نشد")
        }
        if (root.has("outbounds")) {
            val arr = root.optJSONArray("outbounds") ?: JSONArray()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val p = o.optString("protocol", "")
                if (p.isNotEmpty() && p != "freedom" && p != "blackhole" && p != "dns") {
                    val copy = JSONObject(o.toString())
                    copy.put("tag", "proxy")
                    return copy
                }
            }
            throw BuildException("در JSON کانفیگ هیچ خروجی سرور (outbound) پیدا نشد")
        }
        if (root.has("protocol") && root.has("settings")) {
            val copy = JSONObject(root.toString())
            copy.put("tag", "proxy")
            return copy
        }
        throw BuildException("JSON باید کانفیگ کامل V2Ray با outbounds باشد")
    }

    private class Parts(
        val userInfo: String,
        val host: String,
        val port: Int,
        val query: Map<String, String>
    )

    private fun parseLink(link: String): Parts {
        val noFragment = link.substringBefore("#")
        val rest = noFragment.substringAfter("://")
        val qIndex = rest.indexOf('?')
        val authority = if (qIndex >= 0) rest.substring(0, qIndex) else rest
        val queryPart = if (qIndex >= 0) rest.substring(qIndex + 1) else ""
        val at = authority.lastIndexOf('@')
        val rawUser = if (at >= 0) authority.substring(0, at) else ""
        val hostPort = (if (at >= 0) authority.substring(at + 1) else authority).trimEnd('/')
        val host: String
        val portStr: String
        if (hostPort.startsWith("[")) {
            val end = hostPort.indexOf(']')
            if (end < 0) throw BuildException("آدرس سرور در لینک نامعتبر است")
            host = hostPort.substring(1, end)
            portStr = hostPort.substring(end + 1).trimStart(':')
        } else {
            val c = hostPort.lastIndexOf(':')
            if (c < 0) throw BuildException("پورت در لینک کانفیگ پیدا نشد")
            host = hostPort.substring(0, c)
            portStr = hostPort.substring(c + 1)
        }
        val port = portStr.takeWhile { it.isDigit() }.toIntOrNull()
            ?: throw BuildException("پورت کانفیگ نامعتبر است")
        if (host.isEmpty()) throw BuildException("آدرس سرور در لینک کانفیگ نیست")
        return Parts(pctDecode(rawUser), host, port, parseQuery(queryPart))
    }

    private fun parseQuery(q: String): Map<String, String> {
        val map = HashMap<String, String>()
        if (q.isEmpty()) return map
        for (pair in q.split("&")) {
            if (pair.isEmpty()) continue
            val i = pair.indexOf('=')
            val k = if (i >= 0) pair.substring(0, i) else pair
            val v = if (i >= 0) pair.substring(i + 1) else ""
            map[pctDecode(k)] = pctDecode(v)
        }
        return map
    }

    private fun pctDecode(s: String): String {
        if (!s.contains('%')) return s
        return try {
            URLDecoder.decode(s.replace("+", "%2B"), "UTF-8")
        } catch (e: Exception) {
            s
        }
    }

    private fun b64decode(s: String): ByteArray {
        var t = s.trim().replace("\r", "").replace("\n", "").replace(' ', '+')
            .replace('-', '+').replace('_', '/')
        while (t.length % 4 != 0) t += "="
        return Base64.decode(t, Base64.DEFAULT)
    }

    private fun fromVless(link: String): JSONObject {
        val p = parseLink(link)
        val q = p.query
        if (p.userInfo.isEmpty()) throw BuildException("شناسه کاربر (uuid) در لینک vless نیست")
        val security = q["security"] ?: "none"
        val net = q["type"] ?: "tcp"
        val user = JSONObject().put("id", p.userInfo).put("encryption", "none")
        val flow = q["flow"]
        if (!flow.isNullOrEmpty()) user.put("flow", flow)
        return JSONObject()
            .put("tag", "proxy")
            .put("protocol", "vless")
            .put(
                "settings",
                JSONObject().put(
                    "vnext",
                    JSONArray().put(
                        JSONObject()
                            .put("address", p.host)
                            .put("port", p.port)
                            .put("users", JSONArray().put(user))
                    )
                )
            )
            .put("streamSettings", streamSettings(net, security, q, p.host))
    }

    private fun fromVmess(link: String): JSONObject {
        val body = link.substringAfter("://").substringBefore("#").trim()
        val json = try {
            JSONObject(String(b64decode(body), Charsets.UTF_8))
        } catch (e: Exception) {
            throw BuildException("لینک vmess خوانده نشد")
        }
        val host = json.optString("add")
        val port = json.optString("port").toIntOrNull() ?: throw BuildException("پورت vmess نامعتبر است")
        val id = json.optString("id")
        if (host.isEmpty() || id.isEmpty()) throw BuildException("لینک vmess ناقص است")
        val aid = json.optString("aid", "0").toIntOrNull() ?: 0
        val scy = json.optString("scy", "auto").ifEmpty { "auto" }
        val net = json.optString("net", "tcp").ifEmpty { "tcp" }
        val headerType = json.optString("type", "none").ifEmpty { "none" }
        val q = HashMap<String, String>()
        if (json.optString("path").isNotEmpty()) q["path"] = json.optString("path")
        if (json.optString("host").isNotEmpty()) q["host"] = json.optString("host")
        if (headerType != "none" && net == "tcp") q["headerType"] = headerType
        if (json.optString("sni").isNotEmpty()) q["sni"] = json.optString("sni")
        if (json.optString("alpn").isNotEmpty()) q["alpn"] = json.optString("alpn")
        if (json.optString("fp").isNotEmpty()) q["fp"] = json.optString("fp")
        val security = if (json.optString("tls") == "tls") "tls" else "none"
        val user = JSONObject().put("id", id).put("alterId", aid).put("security", scy)
        return JSONObject()
            .put("tag", "proxy")
            .put("protocol", "vmess")
            .put(
                "settings",
                JSONObject().put(
                    "vnext",
                    JSONArray().put(
                        JSONObject()
                            .put("address", host)
                            .put("port", port)
                            .put("users", JSONArray().put(user))
                    )
                )
            )
            .put("streamSettings", streamSettings(net, security, q, host))
    }

    private fun fromTrojan(link: String): JSONObject {
        val p = parseLink(link)
        val q = p.query
        if (p.userInfo.isEmpty()) throw BuildException("رمز در لینک trojan نیست")
        val security = q["security"] ?: "tls"
        val net = q["type"] ?: "tcp"
        return JSONObject()
            .put("tag", "proxy")
            .put("protocol", "trojan")
            .put(
                "settings",
                JSONObject().put(
                    "servers",
                    JSONArray().put(
                        JSONObject()
                            .put("address", p.host)
                            .put("port", p.port)
                            .put("password", p.userInfo)
                    )
                )
            )
            .put("streamSettings", streamSettings(net, security, q, p.host))
    }

    private fun fromShadowsocks(link: String): JSONObject {
        val raw = link.substringAfter("://").substringBefore("#")
        val main = raw.substringBefore("?").trimEnd('/')
        val at = main.lastIndexOf('@')
        val method: String
        val password: String
        val hostPort: String
        if (at >= 0) {
            val ui = main.substring(0, at)
            val cred = if (ui.contains(':')) {
                pctDecode(ui)
            } else {
                try {
                    String(b64decode(ui), Charsets.UTF_8)
                } catch (e: Exception) {
                    pctDecode(ui)
                }
            }
            method = cred.substringBefore(':')
            password = cred.substringAfter(':')
            hostPort = main.substring(at + 1)
        } else {
            val decoded = try {
                String(b64decode(main), Charsets.UTF_8)
            } catch (e: Exception) {
                throw BuildException("لینک ss خوانده نشد")
            }
            val innerAt = decoded.lastIndexOf('@')
            if (innerAt < 0) throw BuildException("لینک ss نامعتبر است")
            val cred = decoded.substring(0, innerAt)
            method = cred.substringBefore(':')
            password = cred.substringAfter(':')
            hostPort = decoded.substring(innerAt + 1)
        }
        val c = hostPort.lastIndexOf(':')
        if (c < 0) throw BuildException("پورت لینک ss پیدا نشد")
        val host = hostPort.substring(0, c)
        val port = hostPort.substring(c + 1).takeWhile { it.isDigit() }.toIntOrNull()
            ?: throw BuildException("پورت لینک ss نامعتبر است")
        if (host.isEmpty() || method.isEmpty()) throw BuildException("لینک ss ناقص است")
        return JSONObject()
            .put("tag", "proxy")
            .put("protocol", "shadowsocks")
            .put(
                "settings",
                JSONObject().put(
                    "servers",
                    JSONArray().put(
                        JSONObject()
                            .put("address", host)
                            .put("port", port)
                            .put("method", method)
                            .put("password", password)
                    )
                )
            )
    }

    private fun streamSettings(
        net: String,
        security: String,
        q: Map<String, String>,
        serverHost: String
    ): JSONObject {
        val s = JSONObject()
        s.put("network", net)
        when (net) {
            "ws" -> {
                val ws = JSONObject().put("path", q["path"] ?: "/")
                val host = q["host"]
                if (!host.isNullOrEmpty()) ws.put("headers", JSONObject().put("Host", host))
                s.put("wsSettings", ws)
            }
            "grpc", "gun" -> s.put("grpcSettings", JSONObject().put("serviceName", q["serviceName"] ?: ""))
            "h2", "http" -> {
                val h = JSONObject().put("path", q["path"] ?: "/")
                val host = q["host"]
                if (!host.isNullOrEmpty()) h.put("host", JSONArray().put(host))
                s.put("httpSettings", h)
            }
            "tcp" -> {
                val headerType = q["headerType"] ?: "none"
                if (headerType == "http") {
                    val req = JSONObject()
                        .put("version", "1.1")
                        .put("method", "GET")
                        .put("path", JSONArray().put(q["path"] ?: "/"))
                    val host = q["host"]
                    if (!host.isNullOrEmpty()) req.put("headers", JSONObject().put("Host", JSONArray().put(host)))
                    s.put(
                        "tcpSettings",
                        JSONObject().put("header", JSONObject().put("type", "http").put("request", req))
                    )
                }
            }
        }
        when (security) {
            "tls" -> {
                val tls = JSONObject()
                    .put("serverName", q["sni"] ?: q["peer"] ?: serverHost)
                    .put("allowInsecure", false)
                val fp = q["fp"]
                if (!fp.isNullOrEmpty()) tls.put("fingerprint", fp)
                val alpn = q["alpn"]
                if (!alpn.isNullOrEmpty()) {
                    val arr = JSONArray()
                    for (item in alpn.split(",")) if (item.isNotBlank()) arr.put(item.trim())
                    if (arr.length() > 0) tls.put("alpn", arr)
                }
                s.put("security", "tls")
                s.put("tlsSettings", tls)
            }
            "reality" -> {
                val r = JSONObject()
                    .put("serverName", q["sni"] ?: serverHost)
                    .put("publicKey", q["pbk"] ?: "")
                    .put("shortId", q["sid"] ?: "")
                    .put("fingerprint", q["fp"] ?: "chrome")
                s.put("security", "reality")
                s.put("realitySettings", r)
            }
            else -> s.put("security", "none")
        }
        return s
    }
}
