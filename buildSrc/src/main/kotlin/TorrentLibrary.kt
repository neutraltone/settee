/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.Properties
import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.CacheableTask
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.TaskAction

private const val ATTEMPTS = 3
private const val TIMEOUT_MILLIS = 60_000
private const val RELEASES = "https://github.com/neutraltone/settee/releases/download"

class TorrentLibraryPin(val url: String, val sha256: String)

/** Reads torrentlib.properties: which build of the torrent library the app uses (docs/RELEASING.md). */
fun torrentLibraryPin(text: String): TorrentLibraryPin {
    val properties = Properties().apply { load(text.reader()) }
    fun value(name: String, format: Regex) = properties.getProperty(name).orEmpty().trim().also {
        if (!format.matches(it)) throw GradleException("torrentlib.properties: $name should match $format, but is '$it'.")
    }
    val version = value("version", Regex("[0-9a-f]{12}"))
    return TorrentLibraryPin("$RELEASES/torrentlib-$version/torrentlib.aar", value("sha256", Regex("[0-9a-f]{64}")))
}

/**
 * Downloads the torrent library to [file] and stops the build unless its SHA-256 is [sha256]. Only a
 * checked file is ever put at [file], and one already there isn't downloaded again.
 */
fun fetchTorrentLibrary(url: String, sha256: String, file: File, retryMillis: Long = 5_000) {
    if (file.isFile && sha256Of(file) == sha256) return
    file.parentFile.mkdirs()
    val partial = File(file.path + ".part")
    try {
        for (attempt in 1..ATTEMPTS) {
            val failure = download(url, partial) ?: break
            if (attempt == ATTEMPTS) throw GradleException("Couldn't download $url: $failure")
            Thread.sleep(retryMillis)
        }
        val actual = sha256Of(partial)
        if (actual != sha256) {
            throw GradleException("$url has the wrong SHA-256: expected $sha256, got $actual. It was not kept.")
        }
        Files.move(partial.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
    } finally {
        partial.delete()
    }
}

/** Null when it worked, or why it didn't when it's worth another try. */
private fun download(url: String, to: File): String? {
    val connection = URI(url).toURL().openConnection() as HttpURLConnection
    connection.connectTimeout = TIMEOUT_MILLIS
    connection.readTimeout = TIMEOUT_MILLIS
    return try {
        when (val code = connection.responseCode) {
            HttpURLConnection.HTTP_OK -> {
                connection.inputStream.use { input -> to.outputStream().use { input.copyTo(it) } }
                null
            }
            HttpURLConnection.HTTP_NOT_FOUND ->
                throw GradleException("$url doesn't exist. Check the version in torrentlib.properties (docs/RELEASING.md).")
            else -> "HTTP $code"
        }
    } catch (e: IOException) {
        e.toString()
    } finally {
        connection.disconnect()
    }
}

private fun sha256Of(file: File): String =
    MessageDigest.getInstance("SHA-256").digest(file.readBytes()).joinToString("") { "%02x".format(it) }

/** Cacheable, so `clean` or another checkout takes it from Gradle's build cache, not from GitHub. */
@CacheableTask
abstract class FetchTorrentLibrary : DefaultTask() {
    @get:Input
    abstract val url: Property<String>

    @get:Input
    abstract val sha256: Property<String>

    @get:OutputFile
    abstract val aar: RegularFileProperty

    @TaskAction
    fun fetch() = fetchTorrentLibrary(url.get(), sha256.get(), aar.get().asFile)
}
