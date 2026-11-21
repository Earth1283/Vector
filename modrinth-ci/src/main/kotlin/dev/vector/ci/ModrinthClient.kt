package dev.vector.ci

import com.google.gson.Gson
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import java.net.URI
import java.net.URLEncoder
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.time.Duration
import java.util.HexFormat
import java.util.jar.JarFile

private const val BASE = "https://api.modrinth.com/v2"
private const val UA = "vector-modrinth-ci/1.0 (github.com/Earth1283/Vector)"

private val http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(15)).build()
private val gson = Gson()
private val sha512Pattern = Regex("[0-9a-f]{128}")

data class PluginInfo(
    val id: String,
    val slug: String,
    val title: String,
    val follows: Int,
)

data class VersionFile(
    val url: String,
    val filename: String,
    val sha512: String,
)

data class VelocityPluginMetadata(val id: String, val requiredPlugins: List<String>)

fun searchVelocityPlugins(limit: Int): List<PluginInfo> {
    val facets = URLEncoder.encode(
        """[["project_type:plugin"],["categories:velocity"]]""",
        StandardCharsets.UTF_8,
    )
    val req = get("$BASE/search?query=&facets=$facets&limit=$limit&index=follows")
    check(req.statusCode() == 200) { "Modrinth search failed: " + req.statusCode() }

    return gson.fromJson(req.body(), JsonObject::class.java)
        .getAsJsonArray("hits")
        .map { el ->
            val o = el.asJsonObject
            PluginInfo(
                id = o.get("project_id").asString,
                slug = o.get("slug").asString,
                title = o.get("title").asString,
                follows = o.get("follows").asInt,
            )
        }
}

fun latestVelocityVersionFiles(projectId: String): List<VersionFile> {
    val loaders = URLEncoder.encode("""["velocity"]""", StandardCharsets.UTF_8)
    val resp = get("$BASE/project/$projectId/version?loaders=$loaders")
    check(resp.statusCode() == 200) { "Modrinth version query failed: " + resp.statusCode() }

    val versions = gson.fromJson(resp.body(), JsonArray::class.java)
    val version = versions.firstOrNull() ?: return emptyList()
    return version.asJsonObject.getAsJsonArray("files")
        .map { it.asJsonObject }
        .filter { it.get("filename").asString.endsWith(".jar", ignoreCase = true) }
        .sortedByDescending { it.get("primary").asBoolean }
        .map {
            VersionFile(
                url = it.get("url").asString,
                filename = it.get("filename").asString,
                sha512 = it.getAsJsonObject("hashes").get("sha512").asString,
            )
        }
}

fun fetchJar(file: VersionFile, cacheDir: Path): Path {
    val (url, filename, hash) = file
    require(hash.matches(sha512Pattern)) { "Invalid SHA-512 for $filename" }
    val dest = cacheDir.resolve("$hash.jar")
    if (Files.isRegularFile(dest) && sha512(dest) == hash) return dest

    val temp = Files.createTempFile(cacheDir, "download-", ".tmp")
    try {
        val response = http.send(request(url), HttpResponse.BodyHandlers.ofFile(temp))
        check(response.statusCode() == 200) { "Download failed for $filename: " + response.statusCode() }
        check(sha512(temp) == hash) { "SHA-512 mismatch for $filename" }
        return Files.move(temp, dest, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
    } finally {
        Files.deleteIfExists(temp)
    }
}

fun readVelocityMetadata(jar: Path): VelocityPluginMetadata? = JarFile(jar.toFile()).use { archive ->
    val entry = archive.getJarEntry("velocity-plugin.json") ?: return null
    val manifest = archive.getInputStream(entry).bufferedReader().use { gson.fromJson(it, JsonObject::class.java) }
    val requiredPlugins = manifest.getAsJsonArray("dependencies")
        ?.map { it.asJsonObject }.orEmpty()
        .filter { it.get("optional")?.asBoolean != true }
        .map { it.get("id").asString }
    VelocityPluginMetadata(manifest.get("id").asString, requiredPlugins)
}

private fun sha512(path: Path): String {
    val digest = MessageDigest.getInstance("SHA-512")
    Files.newInputStream(path).use { stream ->
        val buffer = ByteArray(16 * 1024)
        while (true) {
            val count = stream.read(buffer)
            if (count == -1) break
            digest.update(buffer, 0, count)
        }
    }
    return HexFormat.of().formatHex(digest.digest())
}

private fun request(url: String): HttpRequest = HttpRequest.newBuilder(URI.create(url))
    .timeout(Duration.ofSeconds(60))
    .header("User-Agent", UA)
    .GET()
    .build()

private fun get(url: String) = http.send(request(url), HttpResponse.BodyHandlers.ofString())
