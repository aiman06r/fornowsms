package com.dhananjaytech.messages.backup

import com.dhananjaytech.messages.backup.format.hex
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest
import kotlin.concurrent.thread

/** A small web server that answers like Drive's REST interface. Only on this computer. */
internal class FakeDrive : AutoCloseable {
    private val socket = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
    val url = "http://127.0.0.1:${socket.localPort}"
    val files = java.util.Collections.synchronizedMap(linkedMapOf<String, ByteArray>())
    val names = mutableMapOf<String, String>()
    private val devices = mutableMapOf<String, String>()
    val requests = java.util.Collections.synchronizedList(mutableListOf<String>())
    @Volatile var goodToken = "token-1"
    @Volatile var accepts = "token-1"
    @Volatile var refuse: String? = null
    @Volatile var dropAt = Int.MAX_VALUE
    @Volatile var failAfterPieces = Int.MAX_VALUE
    @Volatile var sessionUrl: String? = null
    @Volatile var bytesReceived = 0L
    @Volatile var lastMetadata = ""
    @Volatile var email = "tester@example.com"
    /** File id to the account that opened the upload: Google puts the file there, whoever sends the rest. */
    val owners = java.util.Collections.synchronizedMap(mutableMapOf<String, String>())
    /** Runs before a piece or a download is answered, with its number. */
    @Volatile var onPiece: (Int) -> Unit = {}
    @Volatile var onDownload: () -> Unit = {}
    private var pieces = 0
    private val sessions = mutableMapOf<String, ByteArrayOutputStream>()
    private var number = 0

    init {
        thread(isDaemon = true) { while (!socket.isClosed) runCatching { socket.accept().let { client -> thread(isDaemon = true) { runCatching { client.use(::answer) } } } } }
    }

    fun put(id: String, bytes: ByteArray) { files[id] = bytes }

    private fun answer(client: Socket) {
        val input = BufferedInputStream(client.getInputStream())
        val request = line(input)
        val headers = generateSequence { line(input).takeIf(String::isNotEmpty) }.associate { it.substringBefore(':').lowercase() to it.substringAfter(':').trim() }
        requests += "$request ${headers["authorization"]}"
        val (method, target) = request.split(' ')
        val length = headers["content-length"]?.toInt() ?: 0
        fun reply(code: Int, body: ByteArray = ByteArray(0), vararg extra: String) = client.getOutputStream().run {
            write((listOf("HTTP/1.1 $code X", "Content-Length: ${body.size}", "Connection: close") + extra).joinToString("\r\n", postfix = "\r\n\r\n").toByteArray())
            write(body)
            flush()
        }
        fun reply(code: Int, json: String, vararg extra: String) = reply(code, json.toByteArray(), *extra)
        fun about(id: String, bytes: ByteArray) = """{"id":"$id","name":"${names[id] ?: id}","appProperties":{"device":"${devices[id].orEmpty()}"},"size":"${bytes.size}","sha256Checksum":"${MessageDigest.getInstance("SHA-256").digest(bytes).hex()}"}"""

        if (headers["authorization"] != "Bearer $accepts") { input.skipFully(length); return reply(401, "{}") }
        refuse?.let { input.skipFully(length); return reply(403, """{"error":{"code":403,"errors":[{"reason":"$it"}]}}""") }
        val path = target.substringBefore('?')
        when {
            method == "POST" && path == "/upload/drive/v3/files" -> {
                lastMetadata = String(input.readNBytes(length))
                val id = (++number).toString()
                sessions[id] = ByteArrayOutputStream()
                owners["up-$id"] = email
                reply(200, "", "Location: ${sessionUrl ?: "$url/upload/session/$id"}")
            }
            method == "PUT" && path.startsWith("/upload/session/") -> {
                val session = sessions[path.substringAfterLast('/')] ?: run { input.skipFully(length); return reply(404, "{}") }
                if (length > 0 && ++pieces > failAfterPieces) { input.skipFully(length); return reply(503, "{}") }
                if (pieces > failAfterPieces) return reply(503, "{}")
                val size = headers.getValue("content-range").substringAfter('/').toInt()
                if (length > 0) {
                    val from = headers.getValue("content-range").removePrefix("bytes ").substringBefore('-').toInt()
                    check(from == session.size()) { "Wrong start $from" }
                    if (from + length > dropAt) {
                        val part = dropAt - from
                        session.write(input.readNBytes(part))
                        bytesReceived += part
                        dropAt = Int.MAX_VALUE
                        return // the connection closes without an answer
                    }
                    session.write(input.readNBytes(length))
                    bytesReceived += length
                    onPiece(pieces)
                }
                if (session.size() < size) {
                    if (session.size() == 0) reply(308, "") else reply(308, "", "Range: bytes=0-${session.size() - 1}")
                } else {
                    val id = "up-" + path.substringAfterLast('/')
                    names[id] = lastMetadata.substringAfter("\"name\":\"").substringBefore('"')
                    devices[id] = lastMetadata.substringAfter("\"device\":\"", "").substringBefore('"')
                    files[id] = session.toByteArray()
                    reply(200, about(id, files.getValue(id)))
                }
            }
            path == "/drive/v3/about" -> reply(200, """{"user":{"emailAddress":"$email"}}""")
            path == "/drive/v3/files" -> {
                // Two on one page, to test that the second page is asked for.
                val at = target.substringAfter("pageToken=", "0").toInt()
                val all = files.entries.toList()
                val next = if (at + 2 < all.size) """"nextPageToken":"${at + 2}",""" else ""
                reply(200, "{$next\"files\":[${all.drop(at).take(2).joinToString(",") { about(it.key, it.value) }}]}")
            }
            path.startsWith("/drive/v3/files/") -> {
                val id = path.substringAfterLast('/')
                val bytes = files[id] ?: return reply(404, "{}")
                when {
                    method == "DELETE" -> { files.remove(id); reply(204, "") }
                    target.endsWith("alt=media") -> { onDownload(); reply(200, bytes) }
                    else -> reply(200, about(id, bytes))
                }
            }
            else -> reply(400, "{}")
        }
    }

    private fun InputStream.skipFully(count: Int) { readNBytes(count) }

    private fun line(input: InputStream): String = buildString {
        while (true) { val c = input.read(); if (c < 0 || c == '\n'.code) break; if (c != '\r'.code) append(c.toChar()) }
    }

    override fun close() = socket.close()
}
