package com.liskovsoft.sharedutils.cronet

import android.content.Context
import com.liskovsoft.sharedutils.mylogger.Log
import java.io.File
import org.chromium.net.CronetEngine
import org.chromium.net.ExperimentalCronetEngine
import org.chromium.net.impl.NativeCronetProvider

object CronetManager {
    private val TAG = CronetManager::class.java.simpleName
    @Volatile
    private var engine: CronetEngine? = null

    private val QUIC_HOSTS = arrayOf(
        "www.youtube.com",
        "music.youtube.com",
        "youtubei.googleapis.com",
        "googlevideo.com",
        "i.ytimg.com",
        "lh3.googleusercontent.com"
    )

    @JvmStatic
    fun getEngine(context: Context): CronetEngine? {
        engine?.let { return it }

        synchronized(this) {
            engine?.let { return it }

            val appContext = context.applicationContext ?: context

            try {
                val builder = NativeCronetProvider(appContext).createBuilder()

                builder
                    .enableQuic(true)
                    .enableHttp2(true)
                    .enableBrotli(true)

                // Persist QUIC server configs (0-RTT) without caching HTTP media bodies
                try {
                    val cacheDir = File(appContext.cacheDir, "StCronetQuic")
                    if (cacheDir.exists() || cacheDir.mkdirs()) {
                        builder
                            .setStoragePath(cacheDir.absolutePath)
                            .enableHttpCache(CronetEngine.Builder.HTTP_CACHE_DISK_NO_HTTP, 2 * 1024 * 1024)
                    }
                } catch (e: Throwable) {
                    Log.w(TAG, "Cronet QUIC cache setup skipped: ${e.message}")
                }

                for (host in QUIC_HOSTS) {
                    builder.addQuicHint(host, 443, 443)
                }

                if (builder is ExperimentalCronetEngine.Builder) {
                    try {
                        val experimentalOptions = """
                            {
                                "QUIC": {
                                    "delay_tcp_race": true,
                                    "max_server_configs_stored_in_properties": 16,
                                    "idle_connection_timeout_seconds": 60,
                                    "goaway_sessions_on_ip_change": true
                                }
                            }
                        """.trimIndent()
                        builder.setExperimentalOptions(experimentalOptions)
                    } catch (e: Throwable) {
                        Log.w(TAG, "Cronet experimental options skipped: ${e.message}")
                    }
                }

                engine = builder.build()
            } catch (e: UnsatisfiedLinkError) {
                // Fatal Exception: java.lang.UnsatisfiedLinkError
                // Cannot load library: soinfo_relocate(linker.cpp:982): cannot locate symbol "getauxval" referenced by "libcronet.101.0.4951.41.so".
                e.printStackTrace()
                Log.e(TAG, e.message)
            } catch (e: Throwable) {
                Log.e(TAG, "Cronet init failed: ${e.message}")
            }
        }

        return engine
    }
}
