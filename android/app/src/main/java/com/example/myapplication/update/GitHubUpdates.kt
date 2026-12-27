package com.example.myapplication.update

import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.pm.PackageInfoCompat
import kotlinx.coroutines.ensureActive
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import javax.net.ssl.HttpsURLConnection
import kotlin.coroutines.coroutineContext

internal class GitHubUpdates(private val context: Context) {
    private val cache = context.getSharedPreferences("github_updates", Context.MODE_PRIVATE)
    private val directory = File(context.cacheDir, "updates")
    private val apk = File(directory, "update.apk")

    @Suppress("DEPRECATION")
    val installedVersion = PackageInfoCompat.getLongVersionCode(
        context.packageManager.getPackageInfo(context.packageName, 0)
    )

    fun cachedRelease(): UpdateRelease? = runCatching {
        val json = JSONObject(cache.getString("release", null) ?: return null)
        UpdateRelease.parse(json, json.getString("tag"), json.getString("notes"))
    }.getOrNull()

    fun saveRelease(release: UpdateRelease) {
        cache.edit().putString("release", release.toCache()).apply()
    }

    suspend fun fetchRelease(): UpdateRelease {
        val release = get("https://api.github.com/repos/${UpdateRelease.REPOSITORY}/releases/latest") {
            JSONObject(it.inputStream.use { stream -> readText(stream, 512 * 1024) })
        }

        val tag = release.getString("tag_name")
        if (!Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,99}").matches(tag) ||
            release.getBoolean("draft") || release.getBoolean("prerelease")
        ) throw IOException("Unexpected release")
        val listed = release.getJSONArray("assets")
        val assets = (0 until listed.length()).map { listed.getJSONObject(it) }

        fun asset(name: String): JSONObject = assets.single {
            it.optString("name") == name && it.optString("state") == "uploaded" &&
                it.optString("browser_download_url") == UpdateRelease.assetUrl(tag, name)
        }

        val metadata = get(asset("update.json").getString("browser_download_url")) {
            JSONObject(it.inputStream.use { stream -> readText(stream, 16 * 1024) })
        }
        val notes = release.opt("body") as? String ?: ""
        return UpdateRelease.parse(metadata, tag, notes).also { asset(it.apkFileName) }
    }

    suspend fun download(release: UpdateRelease, onProgress: (Int?) -> Unit): File {
        if (apk.isFile && verify(apk, release)) return apk
        if (!directory.isDirectory && !directory.mkdirs()) throw IOException("Could not create update directory")
        val partial = File(directory, "download.apk")
        try {
            get(release.apkUrl) { connection ->
                val expected = connection.contentLengthLong
                if (expected > MAX_APK_BYTES) throw IOException("APK too large")
                connection.inputStream.use { input ->
                    partial.outputStream().use { output ->
                        val buffer = ByteArray(64 * 1024)
                        var bytes = 0L
                        var lastPercent: Int? = null
                        while (true) {
                            coroutineContext.ensureActive()
                            val count = input.read(buffer)
                            if (count < 0) break
                            bytes += count
                            if (bytes > MAX_APK_BYTES) throw IOException("APK too large")
                            output.write(buffer, 0, count)
                            val percent = if (expected > 0) (100 * bytes / expected).toInt().coerceAtMost(100) else null
                            if (percent != lastPercent) {
                                lastPercent = percent
                                onProgress(percent)
                            }
                        }
                        if (expected >= 0 && bytes != expected) throw IOException("Incomplete APK")
                    }
                }
            }
            coroutineContext.ensureActive()
            if (!verify(partial, release)) throw InvalidUpdateException()
            coroutineContext.ensureActive()
            if (!partial.renameTo(apk)) throw IOException("Could not store verified APK")
            return apk
        } finally {
            partial.delete()
        }
    }

    @Suppress("DEPRECATION")
    @SuppressLint("PackageManagerGetSignatures")
    private fun verify(file: File, release: UpdateRelease): Boolean {
        val manager = context.packageManager
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            // Older framework builds only collect archive certificates when the legacy flag is also set.
            PackageManager.GET_SIGNING_CERTIFICATES or PackageManager.GET_SIGNATURES
        } else PackageManager.GET_SIGNATURES
        val archive = manager.getPackageArchiveInfo(file.absolutePath, flags) ?: return false
        if (archive.packageName != context.packageName ||
            PackageInfoCompat.getLongVersionCode(archive) != release.versionCode ||
            release.versionCode <= installedVersion
        ) return false
        val installed = manager.getPackageInfo(context.packageName, flags)

        fun signers(info: PackageInfo) = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            info.signingInfo?.apkContentsSigners?.toSet().orEmpty()
        } else info.signatures?.toSet().orEmpty()

        val installedSigners = signers(installed)
        return installedSigners.isNotEmpty() && installedSigners == signers(archive)
    }

    private suspend fun <T> get(url: String, read: suspend (HttpsURLConnection) -> T): T {
        var next = URL(url)
        repeat(5) {
            coroutineContext.ensureActive()
            if (next.protocol != "https" || next.port !in listOf(-1, 443) ||
                next.userInfo != null || next.host !in ALLOWED_HOSTS
            ) throw IOException("Unexpected update host")
            val connection = next.openConnection() as HttpsURLConnection
            try {
                connection.instanceFollowRedirects = false
                connection.connectTimeout = 5_000
                connection.readTimeout = 5_000
                connection.setRequestProperty("User-Agent", "LMS-Joiner-Android")
                if (next.host == "api.github.com") {
                    connection.setRequestProperty("Accept", "application/vnd.github+json")
                    connection.setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
                }
                when (val status = connection.responseCode) {
                    HttpURLConnection.HTTP_OK -> return read(connection)
                    301, 302, 303, 307, 308 -> next = URL(next,
                        connection.getHeaderField("Location") ?: throw IOException("Missing redirect"))
                    else -> throw IOException("GitHub HTTP $status")
                }
            } finally {
                connection.disconnect()
            }
        }
        throw IOException("Too many redirects")
    }

    private suspend fun readText(input: InputStream, limit: Int): String {
        val bytes = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (true) {
            coroutineContext.ensureActive()
            val count = input.read(buffer)
            if (count < 0) break
            if (bytes.size() + count > limit) throw IOException("GitHub response too large")
            bytes.write(buffer, 0, count)
        }
        return bytes.toString(Charsets.UTF_8.name())
    }

    class InvalidUpdateException : IOException()

    private companion object {
        const val MAX_APK_BYTES = 250L * 1024 * 1024
        val ALLOWED_HOSTS = setOf(
            "api.github.com", "github.com", "release-assets.githubusercontent.com",
            "objects.githubusercontent.com"
        )
    }
}
