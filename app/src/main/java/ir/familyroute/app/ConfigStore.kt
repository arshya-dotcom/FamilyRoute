package ir.familyroute.app

import android.content.Context
import java.util.UUID

object ConfigStore {
    const val PREFS = "family_route"

    data class Device(
        val index: Int,
        val name: String,
        val ip: String,
        val enabled: Boolean,
        val token: String
    )

    fun prefs(c: Context) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun configText(c: Context): String = prefs(c).getString("config", "") ?: ""

    fun saveConfigText(c: Context, text: String) {
        prefs(c).edit().putString("config", text).apply()
    }

    fun subscriptionUrl(c: Context): String = prefs(c).getString("sub_url", "") ?: ""

    fun saveSubscriptionUrl(c: Context, url: String) {
        prefs(c).edit().putString("sub_url", url).apply()
    }

    fun subscriptionLinks(c: Context): List<String> =
        (prefs(c).getString("sub_links", "") ?: "").split("\n").filter { it.isNotBlank() }

    fun saveSubscriptionLinks(c: Context, links: List<String>) {
        prefs(c).edit().putString("sub_links", links.joinToString("\n")).apply()
    }

    fun activeOutbound(c: Context): String = prefs(c).getString("active_outbound", "") ?: ""

    fun activeName(c: Context): String = prefs(c).getString("active_name", "") ?: ""

    fun activeDelay(c: Context): Long = prefs(c).getLong("active_delay", -1L)

    fun setActive(c: Context, outboundJson: String, name: String, delayMillis: Long) {
        prefs(c).edit()
            .putString("active_outbound", outboundJson)
            .putString("active_name", name)
            .putLong("active_delay", delayMillis)
            .apply()
    }

    fun clearActive(c: Context) {
        prefs(c).edit()
            .remove("active_outbound")
            .remove("active_name")
            .remove("active_delay")
            .apply()
    }

    /** The config the service runs: the auto-picked best server, else the typed config. */
    fun effectiveConfigText(c: Context): String {
        val active = activeOutbound(c)
        return if (active.isNotBlank()) active else configText(c)
    }

    /** Manual IP entry was removed; forget IPs saved by older versions so only easy pairing connects. */
    fun clearLegacyManualIps(c: Context) {
        val p = prefs(c)
        if (p.getBoolean("pairing_only_migrated", false)) return
        p.edit()
            .remove("d1_ip")
            .remove("d2_ip")
            .putBoolean("d1_enabled", false)
            .putBoolean("d2_enabled", false)
            .putBoolean("pairing_only_migrated", true)
            .apply()
    }

    fun devices(c: Context) = (1..prefs(c).getInt("device_count", 2)).map { device(c, it) }

    fun device(c: Context, index: Int): Device {
        val p = prefs(c)
        val prefix = "d$index"
        val defaultName = when (index) { 1 -> "گوشی من"; 2 -> "گوشی مادر"; else -> "گوشی $index" }
        val defaultIp = ""
        val name = p.getString(prefix + "_name", defaultName) ?: defaultName
        val ip = p.getString(prefix + "_ip", defaultIp) ?: defaultIp
        val enabled = p.getBoolean(prefix + "_enabled", false)
        var token = p.getString(prefix + "_token", null)
        if (token.isNullOrEmpty()) {
            token = UUID.randomUUID().toString().replace("-", "").take(16)
            p.edit().putString(prefix + "_token", token).apply()
        }
        return Device(index, name, ip, enabled, token)
    }

    fun saveDevice(c: Context, index: Int, name: String, ip: String, enabled: Boolean) {
        val p = prefs(c)
        val prefix = "d$index"
        val existing = p.getString(prefix + "_token", null)
        val editor = p.edit()
            .putString(prefix + "_name", name)
            .putString(prefix + "_ip", ip)
            .putBoolean(prefix + "_enabled", enabled)
        if (existing.isNullOrEmpty()) {
            editor.putString(prefix + "_token", UUID.randomUUID().toString().replace("-", "").take(16))
        }
        if (enabled && index > p.getInt("device_count", 2)) editor.putInt("device_count", index)
        editor.apply()
    }
}
