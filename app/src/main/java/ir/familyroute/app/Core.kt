package ir.familyroute.app

import android.content.Context
import go.Seq
import libv2ray.CoreCallbackHandler
import libv2ray.CoreController
import libv2ray.Libv2ray
import java.util.UUID
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors

object Core {
    private var controller: CoreController? = null
    private var initialized = false

    /** All core lifecycle calls run in order on this one thread, so a queued stop can never
     *  overtake a later start. */
    private val worker = Executors.newSingleThreadExecutor { r ->
        Thread(r, "family-route-core").apply { isDaemon = true }
    }

    @Synchronized
    private fun initInternal(context: Context) {
        if (initialized) return
        val app = context.applicationContext
        Seq.setContext(app)
        var key = ConfigStore.prefs(app).getString("core_key", null)
        if (key.isNullOrEmpty()) {
            key = UUID.randomUUID().toString().replace("-", "")
            ConfigStore.prefs(app).edit().putString("core_key", key).apply()
        }
        Libv2ray.initCoreEnv("", key)
        initialized = true
    }

    fun init(context: Context) {
        try {
            worker.submit { initInternal(context) }.get()
        } catch (e: ExecutionException) {
            throw (e.cause as? Exception) ?: e
        }
    }

    fun start(context: Context, configJson: String) {
        val future = worker.submit {
            initInternal(context)
            val callback = object : CoreCallbackHandler {
                override fun startup(): Long = 0
                override fun shutdown(): Long = 0
                override fun onEmitStatus(l: Long, s: String?): Long = 0
            }
            val c = controller ?: Libv2ray.newCoreController(callback).also { controller = it }
            c.startLoop(configJson)
        }
        try {
            future.get()
        } catch (e: ExecutionException) {
            throw (e.cause as? Exception) ?: e
        }
    }

    fun stop() {
        worker.execute {
            try {
                controller?.stopLoop()
            } catch (_: Exception) {
            }
        }
    }

    fun measureDelay(context: Context, configJson: String, url: String): Long {
        init(context)
        return Libv2ray.measureOutboundDelay(configJson, url)
    }

    fun version(): String = try {
        Libv2ray.checkVersionX()
    } catch (_: Exception) {
        "?"
    }
}
