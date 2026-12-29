package ir.familyroute.app

import android.Manifest
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

class MainActivity : Activity() {

    private lateinit var tvStatus: TextView
    private lateinit var tvTabletIp: TextView
    private lateinit var tvActiveServer: TextView
    private lateinit var etConfig: EditText
    private lateinit var tvTestResult: TextView
    private lateinit var etSubUrl: EditText
    private lateinit var btnSubFetch: Button
    private lateinit var btnSubBest: Button
    private lateinit var tvSubStatus: TextView

    private lateinit var etD1Name: EditText
    private lateinit var etD1Ip: EditText
    private lateinit var cbD1: CheckBox
    private lateinit var tvD1Pac: TextView

    private lateinit var etD2Name: EditText
    private lateinit var etD2Ip: EditText
    private lateinit var cbD2: CheckBox
    private lateinit var tvD2Pac: TextView

    private val handler = Handler(Looper.getMainLooper())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        tvStatus = findViewById(R.id.tvStatus)
        tvTabletIp = findViewById(R.id.tvTabletIp)
        tvActiveServer = findViewById(R.id.tvActiveServer)
        etConfig = findViewById(R.id.etConfig)
        tvTestResult = findViewById(R.id.tvTestResult)
        etSubUrl = findViewById(R.id.etSubUrl)
        btnSubFetch = findViewById(R.id.btnSubFetch)
        btnSubBest = findViewById(R.id.btnSubBest)
        tvSubStatus = findViewById(R.id.tvSubStatus)
        etD1Name = findViewById(R.id.etD1Name)
        etD1Ip = findViewById(R.id.etD1Ip)
        cbD1 = findViewById(R.id.cbD1)
        tvD1Pac = findViewById(R.id.tvD1Pac)
        etD2Name = findViewById(R.id.etD2Name)
        etD2Ip = findViewById(R.id.etD2Ip)
        cbD2 = findViewById(R.id.cbD2)
        tvD2Pac = findViewById(R.id.tvD2Pac)

        findViewById<Button>(R.id.btnSave).setOnClickListener {
            saveAll()
            ConfigStore.clearActive(this)
            toast("کانفیگ دستی ذخیره و فعال شد")
            updateSubStatus()
            refreshStatus()
        }
        findViewById<Button>(R.id.btnTest).setOnClickListener { testConnection() }
        findViewById<Button>(R.id.btnSubFetch).setOnClickListener { fetchSubscription() }
        findViewById<Button>(R.id.btnSubBest).setOnClickListener { selectBestServer() }
        findViewById<Button>(R.id.btnD1Copy).setOnClickListener { copyText(tvD1Pac) }
        findViewById<Button>(R.id.btnD2Copy).setOnClickListener { copyText(tvD2Pac) }
        findViewById<Button>(R.id.btnStart).setOnClickListener { startRoute() }
        findViewById<Button>(R.id.btnStop).setOnClickListener { stopRoute() }

        requestNotificationPermission()
        loadAll()
    }

    override fun onResume() {
        super.onResume()
        refreshStatus()
        loadPacUrls()
    }

    private fun requestNotificationPermission() {
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }
    }

    private fun loadAll() {
        etConfig.setText(ConfigStore.configText(this))
        etSubUrl.setText(ConfigStore.subscriptionUrl(this))
        val d1 = ConfigStore.device(this, 1)
        etD1Name.setText(d1.name)
        etD1Ip.setText(d1.ip)
        cbD1.isChecked = d1.enabled
        val d2 = ConfigStore.device(this, 2)
        etD2Name.setText(d2.name)
        etD2Ip.setText(d2.ip)
        cbD2.isChecked = d2.enabled
        loadPacUrls()
        updateSubStatus()
        refreshStatus()
    }

    private fun saveAll() {
        ConfigStore.saveConfigText(this, etConfig.text.toString().trim())
        ConfigStore.saveDevice(
            this, 1,
            etD1Name.text.toString().trim().ifEmpty { "گوشی من" },
            etD1Ip.text.toString().trim(),
            cbD1.isChecked
        )
        ConfigStore.saveDevice(
            this, 2,
            etD2Name.text.toString().trim().ifEmpty { "گوشی مادر" },
            etD2Ip.text.toString().trim(),
            cbD2.isChecked
        )
        loadPacUrls()
    }

    private fun loadPacUrls() {
        val d1 = ConfigStore.device(this, 1)
        val d2 = ConfigStore.device(this, 2)
        tvD1Pac.text = if (d1.enabled) pacUrl(d1.token) else "این گوشی غیرفعال است"
        tvD2Pac.text = if (d2.enabled) pacUrl(d2.token) else "این گوشی غیرفعال است"
    }

    private fun pacUrl(token: String): String {
        val ip = RouteService.tabletIp()
        return if (ip.isEmpty()) {
            "به وای‌فای وصل نیست"
        } else {
            "http://$ip:${V2RayConfigBuilder.PAC_PORT}/pac/$token"
        }
    }

    private fun refreshStatus() {
        val ip = RouteService.tabletIp()
        tvStatus.text = when {
            RouteService.running -> "سرویس روشن است"
            RouteService.lastError != null -> "سرویس خاموش — ${RouteService.lastError}"
            else -> "سرویس خاموش است"
        }
        tvStatus.setTextColor(if (RouteService.running) 0xFF0B6B57.toInt() else 0xFF7A2020.toInt())
        tvTabletIp.text = "IP تبلت در وای‌فای: ${if (ip.isEmpty()) "—" else ip}"
        showActiveServer()
    }

    private fun startRoute() {
        saveAll()
        if (ConfigStore.effectiveConfigText(this).isBlank()) {
            toast("اول کانفیگ V2Ray را وارد کنید یا از سابسکریپشن سرور انتخاب کنید")
            return
        }
        val d1 = ConfigStore.device(this, 1)
        val d2 = ConfigStore.device(this, 2)
        val anyValid = (d1.enabled && V2RayConfigBuilder.isValidIpv4(d1.ip)) ||
            (d2.enabled && V2RayConfigBuilder.isValidIpv4(d2.ip))
        if (!anyValid) {
            toast("IP یک گوشی فعال را درست وارد کنید")
            return
        }
        RouteService.resetError()
        val intent = Intent(this, RouteService::class.java).setAction(RouteService.ACTION_START)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(intent)
        } else {
            startService(intent)
        }
        handler.postDelayed({ refreshStatus() }, 2000)
    }

    private fun stopRoute() {
        stopService(Intent(this, RouteService::class.java))
        handler.postDelayed({ refreshStatus() }, 600)
    }

    private fun testConnection() {
        saveAll()
        val configText = ConfigStore.effectiveConfigText(this)
        if (configText.isBlank()) {
            toast("اول کانفیگ V2Ray را وارد کنید یا از سابسکریپشن سرور انتخاب کنید")
            return
        }
        tvTestResult.text = "در حال آزمون…"
        Thread {
            val message = try {
                val json = V2RayConfigBuilder.buildTestConfig(configText)
                val ms = Core.measureDelay(applicationContext, json, "https://www.google.com/generate_204")
                if (ms >= 0) "اتصال تونل برقرار است — ${ms} میلی‌ثانیه" else "اتصال تونل برقرار نشد"
            } catch (e: Exception) {
                "خطا: ${e.message ?: "کانفیگ یا شبکه نامعتبر است"}"
            }
            runOnUiThread { tvTestResult.text = message }
        }.start()
    }

    private fun updateSubStatus() {
        val links = ConfigStore.subscriptionLinks(this)
        val name = ConfigStore.activeName(this)
        val delay = ConfigStore.activeDelay(this)
        tvSubStatus.text = when {
            links.isEmpty() -> ""
            name.isNotBlank() && delay >= 0 -> "${links.size} سرور دریافت شده — سرور فعال: $name"
            else -> "${links.size} سرور دریافت شده؛ هنوز بهترین پینگ انتخاب نشده"
        }
    }

    private fun showActiveServer() {
        val name = ConfigStore.activeName(this)
        val delay = ConfigStore.activeDelay(this)
        tvActiveServer.text = when {
            name.isBlank() -> "سرور فعال: کانفیگ دستی"
            delay >= 0 -> "سرور فعال: $name — ${delay} میلی‌ثانیه"
            else -> "سرور فعال: $name"
        }
    }

    private fun fetchSubscription() {
        val url = etSubUrl.text.toString().trim()
        if (url.isEmpty()) {
            toast("نشانی سابسکریپشن را وارد کنید")
            return
        }
        btnSubFetch.isEnabled = false
        btnSubBest.isEnabled = false
        tvSubStatus.text = "در حال دریافت سابسکریپشن…"
        Thread {
            var count = -1
            var skipped = 0
            val message = try {
                val result = Subscription.fetch(url)
                if (result.links.isEmpty()) {
                    throw IllegalArgumentException(
                        if (result.skipped > 0) "فقط لینک‌های hysteria2/tuic بود که پشتیبانی نمی‌شود"
                        else "هیچ کانفیگ vless/vmess/trojan/ss در پاسخ نبود"
                    )
                }
                ConfigStore.saveSubscriptionUrl(this, url)
                ConfigStore.saveSubscriptionLinks(this, result.links)
                count = result.links.size
                skipped = result.skipped
                ""
            } catch (e: Exception) {
                "خطا: ${e.message ?: "دریافت ناموفق بود"}"
            }
            runOnUiThread {
                if (count > 0) {
                    val skippedNote = if (skipped > 0) " ($skipped لینک hysteria2/tuic نادیده)" else ""
                    tvSubStatus.text = "$count سرور دریافت شد$skippedNote — آزمون پینگ…"
                    selectBestServer()
                } else {
                    tvSubStatus.text = message
                    btnSubFetch.isEnabled = true
                    btnSubBest.isEnabled = true
                }
            }
        }.start()
    }

    private fun selectBestServer() {
        val links = ConfigStore.subscriptionLinks(this)
        if (links.isEmpty()) {
            btnSubFetch.isEnabled = true
            btnSubBest.isEnabled = true
            toast("اول سابسکریپشن را دریافت کنید")
            return
        }
        val total = links.size
        btnSubFetch.isEnabled = false
        btnSubBest.isEnabled = false
        tvSubStatus.text = "آزمون پینگ ۰ از $total…"

        Thread {
            val done = AtomicInteger(0)
            val best = AtomicReference<Pair<String, Long>?>(null)
            val pool = Executors.newFixedThreadPool(3)
            for (link in links) {
                pool.execute {
                    val ms = try {
                        val outbound = V2RayConfigBuilder.buildProxyOutbound(link)
                        val json = V2RayConfigBuilder.buildTestConfig(outbound)
                        Core.measureDelay(applicationContext, json, "https://www.google.com/generate_204")
                    } catch (e: Exception) {
                        -1L
                    }
                    if (ms >= 0) {
                        val current = best.get()
                        if (current == null || ms < current.second) best.set(link to ms)
                    }
                    val finished = done.incrementAndGet()
                    runOnUiThread { tvSubStatus.text = "آزمون پینگ $finished از $total…" }
                }
            }
            pool.shutdown()
            try {
                pool.awaitTermination(30, TimeUnit.MINUTES)
            } catch (_: InterruptedException) {
            }
            val winner = best.get()
            runOnUiThread {
                btnSubFetch.isEnabled = true
                btnSubBest.isEnabled = true
                if (winner == null) {
                    tvSubStatus.text = "هیچ سروری جواب نداد؛ کانفیگ یا اینترنت تبلت را بررسی کنید"
                } else {
                    try {
                        val name = V2RayConfigBuilder.candidateName(winner.first)
                        val outbound = V2RayConfigBuilder.buildProxyOutbound(winner.first).toString()
                        ConfigStore.setActive(this, outbound, name, winner.second)
                        updateSubStatus()
                        showActiveServer()
                    } catch (e: Exception) {
                        tvSubStatus.text = "خطا در ذخیره سرور منتخب: ${e.message}"
                    }
                }
            }
        }.start()
    }

    private fun copyText(view: TextView) {
        val text = view.text.toString()
        if (text.isEmpty() || text == "—") return
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("PAC", text))
        toast("نشانی PAC کپی شد")
    }

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }
}
