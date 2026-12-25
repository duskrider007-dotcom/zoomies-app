package com.example.zoomies.data.fuel.receipts

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/**
 * Fetches the Shell receipts feed from the owner's Apps Script web app.
 *
 * Apps Script answers with a 302 to `script.googleusercontent.com`, so redirects are followed.
 * The URL holds the script's secret key, so it is never logged — only a failure's HTTP status.
 */
class ShellReceiptClient(
    private val connectTimeoutMs: Int = 20_000,
    private val readTimeoutMs: Int = 60_000
) {

    /** @throws IOException on a non-2xx answer or a network failure; the worker retries those. */
    suspend fun fetch(url: String, sinceMs: Long): ShellFeed = withContext(Dispatchers.IO) {
        val separator = if (url.contains('?')) '&' else '?'
        val requestUrl = "$url${separator}since=$sinceMs"
        var connection: HttpURLConnection? = null
        try {
            connection = (URL(requestUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                instanceFollowRedirects = true
                connectTimeout = connectTimeoutMs
                readTimeout = readTimeoutMs
                setRequestProperty("Accept", "application/json")
            }
            val code = connection.responseCode
            if (code !in 200..299) throw IOException("HTTP $code")
            val body = connection.inputStream.bufferedReader().use { it.readText() }
            ShellReceiptParser.parseFeed(body)
        } finally {
            connection?.disconnect()
        }
    }
}
