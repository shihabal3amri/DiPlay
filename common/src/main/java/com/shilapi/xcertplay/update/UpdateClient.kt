package com.shilapi.xcertplay.update

import com.shilapi.xcertplay.host.BuildConfig
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLConnection

internal class HttpStatusException(val statusCode: Int, message: String) : IOException(message)

internal object UpdateClient {
    private const val CONNECT_TIMEOUT_MILLIS = 10_000
    private const val READ_TIMEOUT_MILLIS = 30_000
    // Bound disk usage even for chunked responses without a Content-Length.
    internal const val MAXIMUM_DOWNLOAD_BYTES = 64L * 1024 * 1024
    internal const val MAXIMUM_TEXT_BYTES = 4 * 1024 * 1024
    private const val BUFFER_BYTES = 64 * 1024

    internal fun securityCheckUrl(channel: UpdateChannel): String =
        "${apiBaseUrl()}/api/v2/apps/diplay/android/${channel.apiName}/check"

    private fun apiBaseUrl(): String {
        val base = BuildConfig.UPDATE_API_BASE_URL.trimEnd('/')
        if (!BuildConfig.DEBUG && !base.startsWith("https://")) {
            throw IllegalStateException("Release update API must use HTTPS")
        }
        return base
    }

    internal fun fetchText(
        url: String,
        accept: String?,
        userAgent: String,
        openConnection: (URL) -> URLConnection = { it.openConnection() },
    ): String = requestText(url, "GET", null, accept, userAgent, openConnection)

    internal fun postJson(
        url: String,
        body: String,
        userAgent: String,
        openConnection: (URL) -> URLConnection = { it.openConnection() },
    ): String = requestText(
        url,
        "POST",
        body,
        "application/json",
        userAgent,
        openConnection,
    )

    private fun requestText(
        url: String,
        method: String,
        body: String?,
        accept: String?,
        userAgent: String,
        openConnection: (URL) -> URLConnection,
    ): String {
        val connection = openConnection(URL(url)) as? HttpURLConnection
            ?: throw IOException("Request to $url did not open an HTTP connection")
        try {
            connection.requestMethod = method
            connection.connectTimeout = CONNECT_TIMEOUT_MILLIS
            connection.readTimeout = READ_TIMEOUT_MILLIS
            connection.useCaches = false
            accept?.let { connection.setRequestProperty("Accept", it) }
            connection.setRequestProperty("User-Agent", userAgent)
            if (body != null) {
                val bytes = body.toByteArray(Charsets.UTF_8)
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                connection.setFixedLengthStreamingMode(bytes.size)
                connection.outputStream.use { it.write(bytes) }
            }
            val statusCode = connection.responseCode
            val stream = if (statusCode in 200..299) connection.inputStream else connection.errorStream
            val body = stream?.use { readUtf8Limited(url, it) }.orEmpty()
            if (statusCode !in 200..299) {
                throw HttpStatusException(statusCode, "Request to $url failed: $statusCode")
            }
            return body
        } finally {
            connection.disconnect()
        }
    }

    internal fun download(
        url: String,
        destination: File,
        openConnection: (URL) -> HttpURLConnection = { it.openConnection() as HttpURLConnection },
        maxBytes: Long = MAXIMUM_DOWNLOAD_BYTES,
        onProgress: (Long, Long?) -> Unit,
    ) {
        destination.parentFile?.mkdirs()
        val connection = openConnection(URL(url))
        try {
            connection.connectTimeout = CONNECT_TIMEOUT_MILLIS
            connection.readTimeout = READ_TIMEOUT_MILLIS
            connection.useCaches = false
            val statusCode = connection.responseCode
            if (statusCode !in 200..299) throw IOException("Download from $url failed: $statusCode")
            val total = connection.getHeaderField("Content-Length")?.toLongOrNull()?.takeIf { it > 0 }
            if (total != null && total > maxBytes) throw IOException("Download from $url is too large")
            var written = 0L
            connection.inputStream.use { input ->
                destination.outputStream().use { output ->
                    val buffer = ByteArray(BUFFER_BYTES)
                    while (true) {
                        val read = input.read(buffer)
                        if (read <= 0) break
                        output.write(buffer, 0, read)
                        written += read
                        if (written > maxBytes) throw IOException("Download from $url is too large")
                        onProgress(written, total)
                    }
                }
            }
            if (total != null && written != total) throw IOException("Incomplete download from $url")
        } catch (failure: Throwable) {
            destination.delete()
            throw failure
        } finally {
            connection.disconnect()
        }
    }

    private fun readUtf8Limited(url: String, stream: InputStream): String {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(8 * 1024)
        var total = 0
        while (true) {
            val read = stream.read(buffer)
            if (read <= 0) break
            total += read
            if (total > MAXIMUM_TEXT_BYTES) throw IOException("Response from $url is too large")
            output.write(buffer, 0, read)
        }
        return output.toString("UTF-8")
    }
}
