package com.nuvio.app.core.network

import com.nuvio.app.core.network.dpi.SmartDpiManager
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.HttpTimeout

internal actual fun createApiHttpClient(): HttpClient = HttpClient(OkHttp) {
    followRedirects = false
    expectSuccess = false
    install(HttpTimeout) {
        requestTimeoutMillis = 30_000
        connectTimeoutMillis = 15_000
        socketTimeoutMillis = 30_000
    }
    engine {
        config {
            dns(SmartDpiManager.dns)
            followRedirects(false)
            followSslRedirects(false)
            retryOnConnectionFailure(false)
        }
        addInterceptor(SmartDpiManager.interceptor())
        addInterceptor(NetworkErrorInterceptor())
    }
}
