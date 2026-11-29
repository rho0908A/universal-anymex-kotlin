package com.universalruntime.sync

import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

val json = Json {
    ignoreUnknownKeys = true
    prettyPrint = true
    encodeDefaults = true
    explicitNulls = false
}

class GitHubClient(
    private val token: String? = System.getenv("GITHUB_TOKEN") ?: System.getenv("GH_TOKEN"),
) {

    fun latestRelease(): GitHubRelease = get("${UpstreamRepository.API}/releases/latest", GitHubRelease.serializer())

    fun releaseByTag(tag: String): GitHubRelease =
        get("${UpstreamRepository.API}/releases/tags/$tag", GitHubRelease.serializer())

    fun recentCommits(perPage: Int = 20): List<GitHubCommit> =
        getList("${UpstreamRepository.API}/commits?per_page=$perPage", GitHubCommit.serializer())

    private fun <T> get(url: String, serializer: kotlinx.serialization.DeserializationStrategy<T>): T {
        val body = request(url)
        return json.decodeFromString(serializer, body)
    }

    private fun <T> getList(url: String, serializer: kotlinx.serialization.KSerializer<T>): List<T> {
        val body = request(url)
        return json.decodeFromString(kotlinx.serialization.builtins.ListSerializer(serializer), body)
    }

    private fun request(url: String): String {
        val connection = open(url, accept = "application/vnd.github+json")
        try {
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val body = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (code !in 200..299) {
                throw IllegalStateException("GitHub API $url returned HTTP $code: ${body.take(500)}")
            }
            return body
        } finally {
            connection.disconnect()
        }
    }

    private fun open(url: String, accept: String): HttpURLConnection {
        var current = URL(url)
        var redirects = 0
        while (redirects < 6) {
            val connection = (current.openConnection() as HttpURLConnection).apply {
                connectTimeout = 30_000
                readTimeout = 60_000
                instanceFollowRedirects = false
                setRequestProperty("User-Agent", "universal-anymex-runtime-sync")
                setRequestProperty("Accept", accept)
                token?.takeIf { it.isNotBlank() }?.let {
                    setRequestProperty("Authorization", "Bearer $it")
                }
            }
            val code = connection.responseCode
            if (code in 300..399) {
                val location = connection.getHeaderField("Location") ?: return connection
                connection.disconnect()
                current = URL(current, location)
                redirects++
                continue
            }
            return connection
        }
        error("Too many redirects for $url")
    }
}

object Hashing {
    fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(128 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().toHex()
    }

    fun sha256(text: String): String =
        MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8)).toHex()

    private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }
}

object Downloader {
    /** Downloads [url] to [dest], following redirects, and returns the SHA-256 of the bytes. */
    fun download(url: String, dest: File): String {
        dest.parentFile?.mkdirs()
        val tmp = File(dest.parentFile, "${dest.name}.part")
        if (tmp.exists()) tmp.delete()

        var current = URL(url)
        var redirects = 0
        while (redirects < 6) {
            val connection = (current.openConnection() as HttpURLConnection).apply {
                connectTimeout = 30_000
                readTimeout = 120_000
                instanceFollowRedirects = false
                setRequestProperty("User-Agent", "universal-anymex-runtime-sync")
                setRequestProperty("Accept", "application/octet-stream")
            }
            val code = connection.responseCode
            if (code in 300..399) {
                val location = connection.getHeaderField("Location") ?: error("Redirect without Location from $url")
                connection.disconnect()
                current = URL(current, location)
                redirects++
                continue
            }
            if (code != HttpURLConnection.HTTP_OK) {
                connection.disconnect()
                throw IllegalStateException("Download of $url failed with HTTP $code")
            }

            val digest = MessageDigest.getInstance("SHA-256")
            connection.inputStream.use { input ->
                FileOutputStream(tmp).use { output ->
                    val buffer = ByteArray(128 * 1024)
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        digest.update(buffer, 0, read)
                        output.write(buffer, 0, read)
                    }
                }
            }
            connection.disconnect()

            if (dest.exists()) dest.delete()
            if (!tmp.renameTo(dest)) {
                tmp.copyTo(dest, overwrite = true)
                tmp.delete()
            }
            return digest.digest().joinToString("") { "%02x".format(it) }
        }
        error("Too many redirects for $url")
    }
}
