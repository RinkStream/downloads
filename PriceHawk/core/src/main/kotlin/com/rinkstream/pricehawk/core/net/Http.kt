package com.rinkstream.pricehawk.core.net

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

class HttpException(val code: Int, message: String) : IOException(message)

/** Thrown when a store answers with a bot check instead of results. */
class BlockedException(message: String) : IOException(message)

class Http(client: OkHttpClient? = null) {
    val client: OkHttpClient = client ?: OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .followRedirects(true)
        .retryOnConnectionFailure(true)
        .build()

    suspend fun get(url: String, headers: Map<String, String> = emptyMap(), json: Boolean = false): String =
        withContext(Dispatchers.IO) {
            val builder = Request.Builder().url(url)
            val base = if (json) JSON_HEADERS else BROWSER_HEADERS
            (base + headers).forEach { (k, v) -> builder.header(k, v) }
            client.newCall(builder.build()).await().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    if (resp.code == 403 || resp.code == 503 && looksBlocked(body)) {
                        throw BlockedException("The store blocked the request (HTTP ${resp.code}).")
                    }
                    throw HttpException(resp.code, "HTTP ${resp.code}")
                }
                body
            }
        }

    companion object {
        const val USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"

        val BROWSER_HEADERS = mapOf(
            "User-Agent" to USER_AGENT,
            "Accept" to "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8",
            "Accept-Language" to "en-CA,en;q=0.9",
        )
        val JSON_HEADERS = mapOf(
            "User-Agent" to USER_AGENT,
            "Accept" to "application/json, text/plain, */*",
            "Accept-Language" to "en-CA,en;q=0.9",
        )

        fun looksBlocked(body: String): Boolean {
            val b = body.take(20000).lowercase()
            return "captcha" in b || "robot check" in b || "are you a robot" in b ||
                "access denied" in b || "pardon our interruption" in b || "verify you are a human" in b
        }
    }
}

private suspend fun Call.await(): Response = suspendCancellableCoroutine { cont ->
    enqueue(object : Callback {
        override fun onResponse(call: Call, response: Response) = cont.resume(response)
        override fun onFailure(call: Call, e: IOException) {
            if (!cont.isCancelled) cont.resumeWithException(e)
        }
    })
    cont.invokeOnCancellation { runCatching { cancel() } }
}
