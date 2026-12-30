package ir.familyroute.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import java.net.Inet4Address
import java.net.NetworkInterface
import java.util.Collections

class RouteService : Service() {

    companion object {
        const val ACTION_START = "ir.familyroute.app.START"
        const val ACTION_STOP = "ir.familyroute.app.STOP"
        const val CHANNEL_ID = "family_route"
        const val NOTIFICATION_ID = 1

        @Volatile
        var running: Boolean = false
            private set

        @Volatile
        var lastError: String? = null

        fun resetError() {
            lastError = null
        }

        /** IPv4 address of the Wi-Fi interface, used in the PAC URL shown to the iPhones. */
        fun tabletIp(): String {
            try {
                var preferred = ""
                var fallback = ""
                val interfaces = NetworkInterface.getNetworkInterfaces() ?: return ""
                for (nif in Collections.list(interfaces)) {
                    if (!nif.isUp || nif.isLoopback) continue
                    val name = nif.name ?: ""
                    if (name.startsWith("rmnet") || name.startsWith("ccmni") ||
                        name.startsWith("tun") || name.startsWith("ppp")
                    ) continue
                    for (ia in nif.interfaceAddresses) {
                        val addr = ia.address ?: continue
                        if (addr !is Inet4Address) continue
                        if (addr.isLoopbackAddress || addr.isLinkLocalAddress) continue
                        val host = addr.hostAddress ?: continue
                        if ((name.startsWith("wlan") || name.startsWith("ap")) && preferred.isEmpty()) {
                            preferred = host
                        } else if (fallback.isEmpty() && addr.isSiteLocalAddress) {
                            fallback = host
                        }
                    }
                }
                if (preferred.isNotEmpty()) return preferred
                if (fallback.isNotEmpty()) return fallback
            } catch (_: Exception) {
            }
            return ""
        }
    }

    private var gate: HttpProxyGate? = null
    private var pac: PacServer? = null
    private var worker: Thread? = null

    @Volatile
    private var starting = false

    @Volatile
    private var cancelled = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopRouting()
            stopSelf()
            return START_NOT_STICKY
        }
        createChannel()
        startForeground(NOTIFICATION_ID, buildNotification("در حال آماده‌سازی…"))
        if (running && !starting && intent?.getBooleanExtra("applyPair", false) == true) {
            gate?.stop()
            pac?.stop()
            gate = null
            pac = null
            running = false
        }
        if (running) {
            val ip = tabletIp()
            updateNotification(if (ip.isEmpty()) "فعال" else "فعال — $ip")
            return START_NOT_STICKY
        }
        if (starting) return START_NOT_STICKY
        cancelled = false
        lastError = null
        starting = true
        worker = Thread({ startRouting() }, "family-route-start").also { it.start() }
        return START_NOT_STICKY
    }

    private fun startRouting() {
        try {
            val configText = ConfigStore.effectiveConfigText(this)
            if (configText.isBlank()) throw V2RayConfigBuilder.BuildException("کانفیگ V2Ray یا سرور انتخاب‌شده لازم است")
            val devices = ConfigStore.devices(this)
            val coreConfig = V2RayConfigBuilder.buildCoreConfig(configText, devices)

            val ipToUpstream = HashMap<String, Int>()
            val allowed = HashSet<String>()
            var validCount = 0
            for (d in devices) {
                if (!d.enabled) continue
                val ip = d.ip.trim()
                if (!V2RayConfigBuilder.isValidIpv4(ip)) continue
                validCount++
                allowed.add(ip)
                ipToUpstream[ip] = V2RayConfigBuilder.inboundPort(d.index)
            }
            if (allowed.isEmpty()) throw V2RayConfigBuilder.BuildException("هیچ گوشی‌ای با اتصال آسان وصل نشده")
            if (ipToUpstream.size != validCount) throw V2RayConfigBuilder.BuildException("IP دو گوشی نباید یکی باشد")

            val hostIp = tabletIp()
            if (hostIp.isEmpty()) throw V2RayConfigBuilder.BuildException("تبلت به وای‌فای وصل نیست")

            Core.stop()
            Core.start(this, coreConfig)
            if (cancelled) {
                Core.stop()
                return
            }

            gate = HttpProxyGate(V2RayConfigBuilder.GATE_PORT, ipToUpstream).also { it.start() }
            pac = PacServer(
                V2RayConfigBuilder.PAC_PORT,
                allowed,
                devices.filter { it.enabled && V2RayConfigBuilder.isValidIpv4(it.ip) }.associate { it.token to it.name },
                hostIp,
                V2RayConfigBuilder.GATE_PORT,
                V2RayConfigBuilder.TUNNEL_DOMAINS
            ).also { it.start() }
            if (cancelled) {
                stopRouting()
                return
            }

            running = true
            starting = false
            updateNotification("فعال — $hostIp")
        } catch (t: Throwable) {
            starting = false
            if (!cancelled) lastError = t.message ?: t.javaClass.simpleName
            stopRouting()
            if (lastError != null) {
                try {
                    updateNotification("خطا: $lastError")
                } catch (_: Exception) {
                }
            }
            stopSelf()
        }
    }

    private fun stopRouting() {
        cancelled = true
        starting = false
        try {
            gate?.stop()
        } catch (_: Exception) {
        }
        gate = null
        try {
            pac?.stop()
        } catch (_: Exception) {
        }
        pac = null
        running = false
        Thread {
            Core.stop()
        }.start()
    }

    override fun onDestroy() {
        stopRouting()
        super.onDestroy()
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (nm.getNotificationChannel(CHANNEL_ID) == null) {
                val channel = NotificationChannel(
                    CHANNEL_ID,
                    "Family Route",
                    NotificationManager.IMPORTANCE_LOW
                )
                nm.createNotificationChannel(channel)
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun buildNotification(text: String): Notification {
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            Notification.Builder(this)
        }
        val intent = Intent(this, MainActivity::class.java)
        val immutableFlag = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            PendingIntent.FLAG_IMMUTABLE
        } else {
            0
        }
        val pending = PendingIntent.getActivity(
            this,
            0,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or immutableFlag
        )
        return builder
            .setContentTitle("Family Route")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentIntent(pending)
            .setOngoing(true)
            .build()
    }

    private fun updateNotification(text: String) {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(NOTIFICATION_ID, buildNotification(text))
    }
}
