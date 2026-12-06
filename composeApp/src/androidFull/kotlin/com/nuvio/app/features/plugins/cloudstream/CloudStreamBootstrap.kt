package com.nuvio.app.features.plugins.cloudstream

import android.content.Context
import android.util.Log
import com.lagradost.cloudstream3.AcraApplication
import com.lagradost.cloudstream3.app
import com.lagradost.nicehttp.ignoreAllSSLErrors
import com.nuvio.app.core.network.dpi.SmartDpiManager
import okhttp3.Cache
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import java.io.File
import java.util.concurrent.ConcurrentHashMap

private const val TAG = "CloudStreamBootstrap"

internal object CloudStreamBootstrap {
    @Volatile
    private var initialized = false

    private val cookieStore = ConcurrentHashMap<String, MutableList<Cookie>>()

    val extensionCookieJar: CookieJar = object : CookieJar {
        override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
            val host = url.host
            val existing = cookieStore.getOrPut(host) { mutableListOf() }
            synchronized(existing) {
                for (cookie in cookies) {
                    existing.removeAll { it.name == cookie.name && it.path == cookie.path }
                    existing.add(cookie)
                }
            }
        }

        override fun loadForRequest(url: HttpUrl): List<Cookie> {
            val now = System.currentTimeMillis()
            val list = cookieStore[url.host] ?: return emptyList()
            return synchronized(list) {
                list.removeAll { it.expiresAt < now }
                list.filter { it.matches(url) }
            }
        }
    }

    fun ensureInitialized(context: Context?) {
        if (initialized) return
        val appContext = context?.applicationContext ?: return
        synchronized(this) {
            if (initialized) return
            AcraApplication.context = appContext
            try {
                SmartDpiManager.init(appContext)
                app.baseClient = OkHttpClient.Builder()
                    .dns(SmartDpiManager.dns)
                    .addInterceptor(SmartDpiManager.interceptor(extensionCookieJar))
                    .cookieJar(extensionCookieJar)
                    .followRedirects(true)
                    .followSslRedirects(true)
                    .ignoreAllSSLErrors()
                    .cache(
                        Cache(
                            directory = File(appContext.cacheDir, "cs_http_cache"),
                            maxSize = 50L * 1024L * 1024L,
                        ),
                    )
                    .build()
            } catch (e: Throwable) {
                Log.w(TAG, "Failed to initialize CloudStream NiceHttp client: ${e.message}")
            }
            initialized = true
        }
    }
}
