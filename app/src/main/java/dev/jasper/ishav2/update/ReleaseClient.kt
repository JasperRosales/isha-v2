package dev.jasper.ishav2.update

import dev.jasper.ishav2.net.Http
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/** A published isha version, with the hash GitHub computed for its APK. */
data class AppRelease(val version: String, val apkUrl: String, val sha256: String, val size: Long)

/** Reads isha's GitHub Releases, which .github/workflows/release.yml publishes. */
class ReleaseClient(
    private val http: OkHttpClient = Http.client.newBuilder().readTimeout(30, TimeUnit.SECONDS).build()
) {
    fun latest(): AppRelease {
        val request = Request.Builder().url(LATEST_URL).header("Accept", "application/vnd.github+json").build()
        return http.newCall(request).execute().use { response ->
            response.requireSuccess()
            parse(response.body?.string().orEmpty())
        }
    }

    /** Saves the APK to [target], which only ever holds a complete file with the right hash. */
    fun download(release: AppRelease, target: File, onProgress: (percent: Int) -> Unit) {
        if (target.exists() && sha256(target) == release.sha256) return
        val part = File(target.path + ".part")
        val request = Request.Builder().url(release.apkUrl).build()
        http.newCall(request).execute().use { response ->
            response.requireSuccess()
            val input = response.body?.byteStream() ?: throw IOException("The update was empty.")
            part.outputStream().use { output ->
                val buffer = ByteArray(1 shl 16)
                var done = 0L
                var lastPercent = -1
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    output.write(buffer, 0, read)
                    done += read
                    val percent = (done * 100 / release.size.coerceAtLeast(1)).toInt().coerceAtMost(100)
                    if (percent != lastPercent) onProgress(percent)
                    lastPercent = percent
                }
            }
        }
        if (sha256(part) != release.sha256) {
            part.delete()
            throw IOException("The download was damaged. Try again.")
        }
        if (!part.renameTo(target)) throw IOException("Could not save the update.")
    }

    private fun Response.requireSuccess() {
        if (!isSuccessful) throw IOException("GitHub returned $code. Try again later.")
    }

    companion object {
        private const val LATEST_URL = "https://api.github.com/repos/JasperRosales/isha-v2/releases/latest"

        fun parse(body: String): AppRelease {
            val release = Http.json.parseToJsonElement(body).jsonObject
            val apk = release["assets"]?.jsonArray.orEmpty()
                .map { it.jsonObject }
                .firstOrNull { it.text("name").endsWith(".apk") }
                ?: throw IOException("The latest release has no APK.")
            val digest = apk.text("digest")
            if (!digest.startsWith("sha256:")) throw IOException("The latest release has no checksum.")
            return AppRelease(
                version = release.text("tag_name").removePrefix("v"),
                apkUrl = apk.text("browser_download_url"),
                sha256 = digest.removePrefix("sha256:"),
                size = apk["size"]?.jsonPrimitive?.long ?: 0
            )
        }

        /** Compares by number, so 0.10.0 is newer than 0.9.0. */
        fun isNewer(candidate: String, current: String): Boolean {
            val a = candidate.split('.').map { it.toIntOrNull() ?: 0 }
            val b = current.split('.').map { it.toIntOrNull() ?: 0 }
            for (i in 0 until maxOf(a.size, b.size)) {
                val difference = a.getOrElse(i) { 0 } - b.getOrElse(i) { 0 }
                if (difference != 0) return difference > 0
            }
            return false
        }

        private fun JsonObject.text(key: String): String = this[key]?.jsonPrimitive?.content.orEmpty()

        private fun sha256(file: File): String {
            val digest = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { input ->
                val buffer = ByteArray(1 shl 16)
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    digest.update(buffer, 0, read)
                }
            }
            return digest.digest().joinToString("") { "%02x".format(it) }
        }
    }
}
