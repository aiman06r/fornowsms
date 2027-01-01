package com.dhananjaytech.messages.backup.drive

import com.dhananjaytech.messages.backup.BackupException
import com.dhananjaytech.messages.backup.BackupProblem
import com.dhananjaytech.messages.backup.format.backupJson
import com.dhananjaytech.messages.backup.format.hex
import com.dhananjaytech.messages.backup.toProblem
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.RandomAccessFile
import java.net.URI
import java.net.URLEncoder
import java.security.DigestOutputStream
import java.security.MessageDigest

/** Gives a short-lived key for the user's Drive. */
internal interface DriveAccess {
    /** Fails with SIGN_IN_NEEDED when Google must ask the user again. */
    suspend fun token(): String
    /** The server refused this key: do not give it again. */
    suspend fun forget(token: String)
}

@Serializable
data class DriveFile(val id: String, val name: String = "", val size: Long = 0, val sha256Checksum: String? = null, val appProperties: Map<String, String> = emptyMap())

/** An upload that can go on after the app was closed. Google keeps the session for one week. */
@Serializable
internal data class UploadJob(val name: String, val mime: String, val size: Long, val sha256: String, val session: String? = null, val device: String = "")

/**
 * Drive's REST interface, version 3, for the hidden app folder only.
 * https://developers.google.com/workspace/drive/api/guides/manage-uploads#resumable
 */
internal class DriveClient(
    private val access: DriveAccess,
    private val server: String = "https://www.googleapis.com",
    /** Drive wants multiples of 256 KB. */
    private val chunk: Int = 4 * 1024 * 1024,
    private val pause: suspend (attempt: Int) -> Unit = { delay(1_000L shl it) },
) {
    /** Newest first. */
    suspend fun list(): List<DriveFile> {
        val files = mutableListOf<DriveFile>()
        var page: String? = null
        do {
            val next = page?.let { "&pageToken=" + URLEncoder.encode(it, "UTF-8") }.orEmpty()
            val answer = call("GET", "$server/drive/v3/files?spaces=appDataFolder&orderBy=createdTime%20desc&pageSize=100&fields=nextPageToken,files(id,name,size,sha256Checksum,appProperties)$next")
            val json = backupJson.parseToJsonElement(answer.body).jsonObject
            files += backupJson.decodeFromJsonElement(kotlinx.serialization.builtins.ListSerializer(DriveFile.serializer()), json["files"] ?: JsonArray(emptyList()))
            page = json["nextPageToken"]?.jsonPrimitive?.content
        } while (page != null)
        return files
    }

    /** The email address of the signed-in account. */
    suspend fun account(): String? {
        val answer = call("GET", "$server/drive/v3/about?fields=user(emailAddress)")
        return backupJson.parseToJsonElement(answer.body).jsonObject["user"]?.jsonObject?.get("emailAddress")?.jsonPrimitive?.content
    }

    suspend fun delete(id: String) {
        call("DELETE", "$server/drive/v3/files/${URLEncoder.encode(id, "UTF-8")}", accept = { it < 300 || it == 404 })
    }

    /**
     * Sends [file] in pieces. [save] keeps the session, so that a later call with the same job goes on where this one
     * stopped. Fails when Google's checksum of what arrived is not the checksum of the file.
     */
    suspend fun upload(file: File, start: UploadJob, save: (UploadJob) -> Unit, onBytes: (Long) -> Unit): DriveFile {
        var job = start
        var restarts = 0
        while (true) {
            var at = 0L
            if (job.session == null) {
                job = job.copy(session = newSession(job))
                save(job)
            } else {
                val status = put(job, null, 0, 0)
                when {
                    status.code < 300 -> return checked(status, job)
                    status.code == 308 -> at = status.received()
                    else -> { job = job.expired(restarts++, save); continue }
                }
            }
            onBytes(at)
            while (true) {
                currentCoroutineContext().ensureActive()
                // Else a missing file looks like a lost connection, and that is tried again and again.
                if (file.length() != job.size) throw BackupException(BackupProblem.OTHER, "The file to send is gone")
                val answer = put(job, file, at, minOf(chunk.toLong(), job.size - at).toInt())
                if (answer.code < 300) { onBytes(job.size); return checked(answer, job) }
                if (answer.code != 308) break
                at = answer.received()
                onBytes(at)
            }
            job = job.expired(restarts++, save)
        }
    }

    /** Google's rule for every 4xx answer during an upload: start again with a new session. */
    private fun UploadJob.expired(restarts: Int, save: (UploadJob) -> Unit): UploadJob {
        if (restarts >= 2) throw BackupException(BackupProblem.OTHER, "The upload does not start")
        return copy(session = null).also(save)
    }

    private suspend fun newSession(job: UploadJob): String {
        val about = buildJsonObject {
            put("name", job.name)
            put("mimeType", job.mime)
            put("parents", JsonArray(listOf(JsonPrimitive("appDataFolder"))))
            // So that the user can tell the copies of two phones apart. Drive allows 124 bytes.
            put("appProperties", buildJsonObject { put(DEVICE, job.device.take(30)) })
        }
        val headers = mapOf("X-Upload-Content-Type" to job.mime, "X-Upload-Content-Length" to job.size.toString())
        val url = "$server/upload/drive/v3/files?uploadType=resumable&fields=id,name,size,sha256Checksum"
        val session = call("POST", url, headers, HttpBody.json(about.toString())).header("Location")
        // The messages go to this address, so it must be Google's.
        if (session == null || !sameServer(session)) throw BackupException(BackupProblem.OTHER, "Drive gave no upload address")
        return session
    }

    private fun sameServer(url: String): Boolean {
        val wanted = URI(server)
        val given = runCatching { URI(url) }.getOrNull() ?: return false
        val host = given.host ?: return false
        return given.scheme == wanted.scheme && (host == wanted.host || wanted.host == "www.googleapis.com" && host.endsWith(".googleapis.com"))
    }

    /** With no bytes to send this asks how much has arrived. */
    private suspend fun put(job: UploadJob, file: File?, at: Long, size: Int): HttpAnswer {
        val range = if (size == 0) "bytes */${job.size}" else "bytes $at-${at + size - 1}/${job.size}"
        val body = if (file == null || size == 0) HttpBody.EMPTY else HttpBody("application/octet-stream", size.toLong()) { out ->
            RandomAccessFile(file, "r").use { input ->
                input.seek(at)
                val buffer = ByteArray(64 * 1024)
                var left = size
                while (left > 0) {
                    val read = input.read(buffer, 0, minOf(buffer.size, left))
                    if (read < 0) throw IOException("The file got shorter")
                    out.write(buffer, 0, read)
                    left -= read
                }
            }
        }
        // After a lost connection nobody knows how much arrived, so ask instead of sending again.
        var failed = 0
        while (true) {
            val answer = try {
                if (failed == 0) call("PUT", job.session!!, mapOf("Content-Range" to range), body, tries = 1, accept = { true })
                else call("PUT", job.session!!, mapOf("Content-Range" to "bytes */${job.size}"), HttpBody.EMPTY, tries = 1, accept = { true })
            } catch (e: BackupException) {
                if (e.problem != BackupProblem.NO_NETWORK || ++failed >= TRIES) throw e
                pause(failed)
                continue
            }
            if (answer.code == 403) refuse(answer)
            if (answer.code < 500 && answer.code != 429) return answer
            if (++failed >= TRIES) throw BackupException(BackupProblem.NO_NETWORK, "Drive answers ${answer.code}")
            pause(failed)
        }
    }

    private fun HttpAnswer.received(): Long = header("Range")?.substringAfterLast('-')?.toLongOrNull()?.plus(1) ?: 0L

    private suspend fun checked(answer: HttpAnswer, job: UploadJob): DriveFile {
        var file = backupJson.decodeFromString(DriveFile.serializer(), answer.body)
        if (file.sha256Checksum == null) {
            val again = call("GET", "$server/drive/v3/files/${URLEncoder.encode(file.id, "UTF-8")}?fields=id,name,size,sha256Checksum")
            file = backupJson.decodeFromString(DriveFile.serializer(), again.body)
        }
        if (file.size != job.size || !file.sha256Checksum.equals(job.sha256, ignoreCase = true)) {
            delete(file.id)
            throw BackupException(BackupProblem.OTHER, "The copy on Drive is not the same")
        }
        return file
    }

    /** Saves [file] in [to] and checks it. */
    suspend fun download(file: DriveFile, to: File, onBytes: (Long) -> Unit) {
        val context = currentCoroutineContext()
        retrying(TRIES, { it < 300 }) { headers ->
            val digest = MessageDigest.getInstance("SHA-256")
            val answer = Http.download("$server/drive/v3/files/${URLEncoder.encode(file.id, "UTF-8")}?alt=media", headers) { input ->
                DigestOutputStream(FileOutputStream(to), digest).use { out ->
                    val buffer = ByteArray(64 * 1024)
                    var done = 0L
                    while (true) {
                        context.ensureActive()
                        val read = input.read(buffer)
                        if (read < 0) break
                        out.write(buffer, 0, read)
                        done += read
                        onBytes(done)
                    }
                }
            }
            if (answer.code < 300 && file.sha256Checksum != null && !digest.digest().hex().equals(file.sha256Checksum, ignoreCase = true)) throw IOException("The download is damaged")
            answer
        }
    }

    private suspend fun call(
        method: String, url: String, headers: Map<String, String> = emptyMap(), body: HttpBody? = null, tries: Int = TRIES, accept: (Int) -> Boolean = { it < 300 },
    ): HttpAnswer = retrying(tries, accept) { Http.call(method, url, headers + it, body) }

    private suspend fun retrying(tries: Int, accept: (Int) -> Boolean, send: (Map<String, String>) -> HttpAnswer): HttpAnswer {
        var attempt = 0
        var newToken = false
        while (true) {
            currentCoroutineContext().ensureActive()
            val token = access.token()
            val answer = try {
                send(mapOf("Authorization" to "Bearer $token"))
            } catch (e: IOException) {
                if (e.toProblem() != BackupProblem.OTHER) throw e // the phone is full, not the network
                if (++attempt >= tries) throw BackupException(BackupProblem.NO_NETWORK, cause = e)
                pause(attempt)
                continue
            }
            if (answer.code == 401) {
                access.forget(token)
                if (newToken) throw BackupException(BackupProblem.SIGN_IN_NEEDED)
                newToken = true
                continue
            }
            if (accept(answer.code)) return answer
            if (answer.code < 500 && answer.code != 429 && !answer.isTooFast()) refuse(answer)
            if (++attempt >= tries) throw BackupException(BackupProblem.NO_NETWORK, "Drive answers ${answer.code}")
            pause(attempt)
        }
    }

    private fun HttpAnswer.reason(): String = runCatching {
        backupJson.parseToJsonElement(body).jsonObject["error"]!!.jsonObject["errors"]!!.jsonArray.first().jsonObject["reason"]!!.jsonPrimitive.content
    }.getOrDefault("")

    private fun HttpAnswer.isTooFast() = code == 403 && reason() in setOf("rateLimitExceeded", "userRateLimitExceeded")

    private fun refuse(answer: HttpAnswer): Nothing {
        val reason = answer.reason()
        throw BackupException(
            when {
                reason == "storageQuotaExceeded" -> BackupProblem.NO_SPACE
                reason in setOf("rateLimitExceeded", "userRateLimitExceeded", "dailyLimitExceeded") -> BackupProblem.NO_NETWORK
                reason in setOf("insufficientPermissions", "insufficientFilePermissions") -> BackupProblem.SIGN_IN_NEEDED
                else -> BackupProblem.OTHER
            },
            "Drive answers ${answer.code} $reason",
        )
    }

    internal companion object {
        const val DEVICE = "device"
        private const val TRIES = 5
    }
}
