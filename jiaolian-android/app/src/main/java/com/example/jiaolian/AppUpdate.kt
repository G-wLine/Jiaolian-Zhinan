package com.example.jiaolian

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.io.ByteArrayOutputStream
import java.net.URI
import java.util.Locale
import javax.net.ssl.HttpsURLConnection

/** Only offer updates for the installed package, signing certificate, and build channel. */
internal object AppUpdate {
    data class Installed(
        val channel: String, val packageName: String, val versionCode: Long,
        val signer: String, val sdk: Int, val abis: List<String>
    )
    data class Change(val versionCode: Long, val versionName: String, val notes: String)
    data class Offer(
        val versionName: String, val notes: String, val download: URI,
        val changes: List<Change>,
        val nativeDownload: CnbTestUpdate.Download? = null
    )
    private const val maxResponseBytes = 48 * 1024
    private val sha256 = Regex("[0-9a-fA-F]{64}")

    internal fun https(raw: String): URI? = runCatching {
        URI(raw).takeIf {
            it.scheme.equals("https", ignoreCase = true) && !it.host.isNullOrBlank() &&
                it.rawUserInfo == null && it.rawFragment == null && (it.port == -1 || it.port == 443)
        }
    }.getOrNull()

    private fun JsonObject.string(name: String): String? =
        get(name)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString
    private fun JsonObject.integer(name: String): Long? =
        get(name)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.asString?.toLongOrNull()

    private fun JsonObject.versionLabel(): String? = string("versionName")?.trim()?.takeIf {
        it.isNotEmpty() && it.length <= 64 && it.none { ch -> ch.isISOControl() }
    }

    private fun JsonObject.releaseNotes(): String? = string("notes")?.trim()?.takeIf {
        it.isNotEmpty() && it.length <= 6000
    }

    /** History inherits the validated feed channel and can never change the install target. */
    private fun history(obj: JsonObject, installedVersion: Long, latest: Change): List<Change> {
        val shown = linkedMapOf(latest.versionCode to latest)
        val entries = obj.get("history")?.takeIf { it.isJsonArray }?.asJsonArray
        entries?.forEach { e ->
            if (!e.isJsonObject) return@forEach
            val row = e.asJsonObject
            val code = row.integer("versionCode") ?: return@forEach
            if (code <= installedVersion || code >= latest.versionCode || code in shown) return@forEach
            val name = row.versionLabel() ?: return@forEach
            val notes = row.releaseNotes() ?: return@forEach
            shown[code] = Change(code, name, notes)
        }
        return shown.values.sortedByDescending { it.versionCode }
    }

    private fun manifest(body: String, source: URI, installed: Installed): JsonObject? {
        if (body.length > maxResponseBytes || !sha256.matches(installed.signer) || https(source.toString()) == null) return null
        val obj = JsonParser.parseString(body).asJsonObject
        if (obj.integer("schema") != 1L || obj.string("channel") != installed.channel ||
            obj.string("packageName") != installed.packageName) return null
        val signer = obj.string("signerSha256") ?: return null
        if (!sha256.matches(signer) || !signer.equals(installed.signer, ignoreCase = true)) return null
        val version = obj.integer("versionCode") ?: return null
        val minSdk = obj.integer("minSdk") ?: return null
        if (version !in 1..Int.MAX_VALUE.toLong() || minSdk !in 1..Int.MAX_VALUE.toLong() ||
            obj.versionLabel() == null || obj.releaseNotes() == null ||
            obj.get("files")?.isJsonObject != true) return null
        return obj
    }

    data class CheckResult(val offer: Offer? = null, val upToDate: Boolean = false)

    internal fun parse(body: String, source: URI, downloadHosts: Set<String>, installed: Installed): Offer? = runCatching {
        val obj = manifest(body, source, installed) ?: return null
        val version = obj.integer("versionCode") ?: return null
        val minSdk = obj.integer("minSdk") ?: return null
        if (version <= installed.versionCode || minSdk > installed.sdk.toLong()) return null
        val name = obj.versionLabel() ?: return null
        val notes = obj.releaseNotes() ?: return null
        val changes = history(obj, installed.versionCode, Change(version, name, notes))
        val files = obj.get("files")?.takeIf { it.isJsonObject }?.asJsonObject ?: return null
        val allowed = downloadHosts.map { it.lowercase(Locale.ROOT) }.toSet() + source.host.lowercase(Locale.ROOT)
        for (abi in installed.abis.distinct().filter { it != "universal" } + "universal") {
            val raw = files.string(abi) ?: continue
            val url = raw.takeIf { it.length <= 2048 }?.let(::https) ?: continue
            if (url.host.lowercase(Locale.ROOT) in allowed) {
                val metadata = obj.get("nativeArtifacts")?.takeIf { it.isJsonObject }?.asJsonObject
                    ?.get(abi)?.takeIf { it.isJsonObject }?.asJsonObject
                val nativeDownload = if (installed.channel == "release") {
                    // The top-level hash in the public feed belongs only to the universal APK.
                    val digest = metadata?.string("sha256") ?: obj.string("sha256")?.takeIf { abi == "universal" }
                    if (digest == null || !sha256.matches(digest) || !url.path.endsWith(".apk")) continue
                    CnbTestUpdate.Download(url, version, digest)
                } else {
                    CnbTestUpdate.prepare(url, name, version, metadata?.string("fileName"), metadata?.string("sha256"))
                }
                return Offer(name, notes, url, changes, nativeDownload)
            }
        }
        null
    }.getOrNull()

    internal fun result(body: String, source: URI, downloadHosts: Set<String>, installed: Installed): CheckResult = runCatching {
        val verified = manifest(body, source, installed) ?: return CheckResult()
        val version = verified.integer("versionCode") ?: return CheckResult()
        if (version <= installed.versionCode) CheckResult(upToDate = true)
        else CheckResult(offer = parse(body, source, downloadHosts, installed))
    }.getOrDefault(CheckResult())

    fun checkForNewVersion(url: String, downloadHosts: Set<String>, installed: Installed): CheckResult {
        val source = https(url) ?: return CheckResult()
        return result(fetch(source) ?: return CheckResult(), source, downloadHosts, installed)
    }

    private fun fetch(source: URI): String? = runCatching {
        val connection = (source.toURL().openConnection() as HttpsURLConnection).apply {
            instanceFollowRedirects = false
            useCaches = false
            connectTimeout = 5000
            readTimeout = 5000
            setRequestProperty("Accept", "application/json")
            setRequestProperty("Accept-Encoding", "identity")
        }
        try {
            if (connection.responseCode != 200 || connection.contentLength > maxResponseBytes) return null
            val body = ByteArrayOutputStream()
            connection.inputStream.use { input ->
                val bytes = ByteArray(4096)
                val start = System.nanoTime()
                while (true) {
                    if (System.nanoTime() - start > 8_000_000_000L) return null
                    val count = input.read(bytes)
                    if (count < 0) break
                    if (body.size() + count > maxResponseBytes) return null
                    body.write(bytes, 0, count)
                }
            }
            body.toString("UTF-8")
        } finally {
            connection.disconnect()
        }
    }.getOrNull()
}
