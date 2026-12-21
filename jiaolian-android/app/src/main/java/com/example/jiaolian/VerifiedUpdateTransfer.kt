package com.example.jiaolian

import java.io.File
import java.io.IOException
import java.net.URI
import java.security.MessageDigest
import java.util.Locale
import javax.net.ssl.HttpsURLConnection

/** Stores an update in a private, caller-owned folder. Never publishes a partial APK. */
internal object VerifiedUpdateTransfer {
    private const val MAX_BYTES = 128L * 1024 * 1024
    private const val MAX_NANOS = 180_000_000_000L
    private val HEX = Regex("[0-9a-fA-F]{64}")
    private val REDIRECT = setOf(301, 302, 303, 307, 308)

    class Failure(val reason: Reason) : IOException()
    enum class Reason { AUTH, NETWORK, CHECKSUM, SIZE, CANCELLED, INVALID_SOURCE, PACKAGE }

    internal fun cleanUri(raw: String, allowed: Set<String>): URI {
        val checked = AppUpdate.https(raw) ?: throw Failure(Reason.INVALID_SOURCE)
        if (checked.host.lowercase(Locale.ROOT) !in allowed) throw Failure(Reason.INVALID_SOURCE)
        return checked
    }

    /** A credential is sent only to the original URL, never even on same-host redirects. */
    fun download(
        origin: URI,
        allowRedirectHost: (String) -> Boolean,
        authorization: String?,
        expectedSha256: String,
        directory: File,
        cancelled: () -> Boolean,
        progress: (received: Long, total: Long?) -> Unit,
        accept: (File) -> Boolean
    ): File {
        if (!HEX.matches(expectedSha256)) throw Failure(Reason.CHECKSUM)
        if (!directory.isDirectory && !directory.mkdirs()) throw Failure(Reason.NETWORK)
        val originHost = origin.host?.lowercase(Locale.ROOT) ?: throw Failure(Reason.INVALID_SOURCE)
        var next = cleanUri(origin.toASCIIString(), setOf(originHost))
        if (authorization != null && originHost != "api.cnb.cool") throw Failure(Reason.INVALID_SOURCE)
        val started = System.nanoTime()
        fun checkDeadline() {
            if (cancelled()) throw Failure(Reason.CANCELLED)
            if (System.nanoTime() - started > MAX_NANOS) throw Failure(Reason.NETWORK)
        }
        val jobDir = File.createTempFile("update-", ".tmp", directory)
        if (!jobDir.delete() || !jobDir.mkdir()) throw Failure(Reason.NETWORK)
        val partial = File(jobDir, "download.part")
        // The staging name ends in .apk for PackageManager archive verification. It is private.
        val staging = File(jobDir, "candidate.apk")
        var complete = false
        try {
            for (hop in 0..4) {
                checkDeadline()
                val connection = (next.toURL().openConnection() as HttpsURLConnection).apply {
                    instanceFollowRedirects = false
                    useCaches = false
                    connectTimeout = 10000
                    readTimeout = 15000
                    setRequestProperty("Accept", "application/octet-stream")
                    setRequestProperty("Accept-Encoding", "identity")
                    if (hop == 0 && authorization != null) setRequestProperty("Authorization", authorization)
                }
                try {
                    val status = connection.responseCode
                    if (status in REDIRECT) {
                        val location = connection.getHeaderField("Location") ?: throw Failure(Reason.INVALID_SOURCE)
                        val resolved = AppUpdate.https(next.resolve(location).toASCIIString())
                            ?: throw Failure(Reason.INVALID_SOURCE)
                        if (!allowRedirectHost(resolved.host.lowercase(Locale.ROOT))) throw Failure(Reason.INVALID_SOURCE)
                        next = resolved
                        continue
                    }
                    if (status == 401 || status == 403 || (status == 404 && hop == 0 && authorization != null)) {
                        throw Failure(Reason.AUTH)
                    }
                    if (status != 200) throw Failure(Reason.NETWORK)
                    val total = connection.getHeaderField("Content-Length")?.toLongOrNull()
                    if (total != null && total !in 1..MAX_BYTES) throw Failure(Reason.SIZE)
                    val digest = MessageDigest.getInstance("SHA-256")
                    var received = 0L
                    var lastReport = 0L
                    progress(0, total)
                    connection.inputStream.use { input ->
                        partial.outputStream().buffered().use { output ->
                            val buffer = ByteArray(64 * 1024)
                            while (true) {
                                checkDeadline()
                                val count = input.read(buffer)
                                if (count < 0) break
                                received += count
                                if (received > MAX_BYTES || (total != null && received > total)) throw Failure(Reason.SIZE)
                                digest.update(buffer, 0, count)
                                output.write(buffer, 0, count)
                                val now = System.nanoTime()
                                if (now - lastReport >= 200_000_000L) {
                                    progress(received, total)
                                    lastReport = now
                                }
                            }
                        }
                    }
                    checkDeadline()
                    if (received == 0L || (total != null && received != total)) throw Failure(Reason.SIZE)
                    val actual = digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
                    if (!actual.equals(expectedSha256, ignoreCase = true)) throw Failure(Reason.CHECKSUM)
                    progress(received, total)
                    if (!partial.renameTo(staging)) throw Failure(Reason.NETWORK)
                    if (!accept(staging)) throw Failure(Reason.PACKAGE)
                    checkDeadline()
                    complete = true
                    return staging
                } finally {
                    connection.disconnect()
                }
            }
            throw Failure(Reason.INVALID_SOURCE)
        } finally {
            if (!complete) jobDir.deleteRecursively()
        }
    }
}
