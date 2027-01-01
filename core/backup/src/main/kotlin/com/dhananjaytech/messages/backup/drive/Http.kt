package com.dhananjaytech.messages.backup.drive

import com.dhananjaytech.messages.backup.format.readLimited
import java.io.InputStream
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL

internal class HttpAnswer(val code: Int, val body: String, private val headers: Map<String, String>) {
    fun header(name: String): String? = headers[name.lowercase()]
}

internal class HttpBody(val type: String, val size: Long, val write: (OutputStream) -> Unit) {
    companion object {
        fun json(text: String) = text.toByteArray().let { bytes -> HttpBody("application/json; charset=UTF-8", bytes.size.toLong()) { it.write(bytes) } }
        val EMPTY = HttpBody("application/octet-stream", 0) {}
    }
}

/** The few HTTP calls that Drive needs, with Android's own client. */
internal object Http {
    fun call(method: String, url: String, headers: Map<String, String> = emptyMap(), body: HttpBody? = null): HttpAnswer =
        open(method, url, headers, body) { connection ->
            val code = connection.responseCode
            val stream = if (code >= 400) connection.errorStream else connection.inputStream
            val text = stream?.use { String(it.readLimited(4 * 1024 * 1024)) }.orEmpty()
            HttpAnswer(code, text, connection.headers())
        }

    /** [read] gets the bytes only for a code below 300; otherwise the answer holds the error text. */
    fun download(url: String, headers: Map<String, String>, read: (InputStream) -> Unit): HttpAnswer =
        open("GET", url, headers, null) { connection ->
            val code = connection.responseCode
            if (code < 300) {
                connection.inputStream.use(read)
                HttpAnswer(code, "", connection.headers())
            } else {
                HttpAnswer(code, connection.errorStream?.use { String(it.readLimited(64 * 1024)) }.orEmpty(), connection.headers())
            }
        }

    private fun HttpURLConnection.headers() = headerFields.filterKeys { it != null }.map { (key, value) -> key.lowercase() to value.first() }.toMap()

    private inline fun <T> open(method: String, url: String, headers: Map<String, String>, body: HttpBody?, use: (HttpURLConnection) -> T): T {
        val connection = URL(url).openConnection() as HttpURLConnection
        try {
            connection.requestMethod = method
            connection.connectTimeout = 30_000
            connection.readTimeout = 60_000
            // A redirect could carry the access key to another server. 308 is Drive's "send more".
            connection.instanceFollowRedirects = false
            connection.useCaches = false
            connection.setRequestProperty("User-Agent", "Messages-Android")
            headers.forEach { (name, value) -> connection.setRequestProperty(name, value) }
            if (body != null) {
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", body.type)
                connection.setFixedLengthStreamingMode(body.size)
                connection.outputStream.use(body.write)
            }
            return use(connection)
        } finally {
            connection.disconnect()
        }
    }
}
