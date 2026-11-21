package dev.vector.ci

import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption.APPEND
import java.nio.file.StandardOpenOption.CREATE
import java.time.LocalDate
import kotlin.system.exitProcess

private data class PreparedPlugin(
    val project: PluginInfo,
    val file: VersionFile,
    val jar: Path,
    val metadata: VelocityPluginMetadata,
) {
    val label get() = "${project.title} (${project.slug}) — ${file.filename}"
}

fun main(args: Array<String>) {
    var limit = 20
    var proxyJar = Path.of("vector-proxy/build/libs/vector.jar")
    var timeoutSecs = 45
    for ((option, value) in args.toList().chunked(2)) {
        when (option) {
            "--limit" -> limit = value.toInt()
            "--proxy-jar" -> proxyJar = Path.of(value)
            "--timeout" -> timeoutSecs = value.toInt()
            else -> error("Unknown option: $option")
        }
    }
    require(limit > 0) { "Plugin limit must be positive" }
    require(timeoutSecs > 0) { "Harness timeout must be positive" }
    check(Files.isRegularFile(proxyJar)) {
        "Proxy JAR not found at $proxyJar. Build it with ./gradlew :vector-proxy:shadowJar"
    }

    println("[VecCI] Querying Modrinth for the top $limit Velocity plugins")
    val plugins = searchVelocityPlugins(limit)
    val cacheDir = Files.createDirectories(Path.of("build/ci-plugins"))
    val prepared = mutableListOf<PreparedPlugin>()
    val skipped = mutableListOf<String>()
    val failures = mutableListOf<String>()

    for (plugin in plugins) {
        try {
            val versionFiles = latestVelocityVersionFiles(plugin.id)
            val pluginJar = versionFiles.firstNotNullOfOrNull { file ->
                val jar = fetchJar(file, cacheDir)
                readVelocityMetadata(jar)?.let { PreparedPlugin(plugin, file, jar, it) }
            }
            if (pluginJar == null) {
                val reason = if (versionFiles.isEmpty()) "no Velocity release"
                else "no velocity-plugin.json in ${versionFiles.joinToString { it.filename }}"
                skipped += "${plugin.title} (${plugin.slug}) — $reason"
                println("[VecCI] Skipped ${plugin.slug}: $reason")
                continue
            }

            prepared += pluginJar
            println("[VecCI] Selected ${plugin.slug}: ${pluginJar.file.filename}")
        } catch (e: Exception) {
            failures += "${plugin.title} (${plugin.slug}) — ${e.message}"
            println("[VecCI] Failed to prepare ${plugin.slug}: ${e.message}")
        }
    }

    val blocked = findUnsupportedPlugins(prepared)
    val tested = prepared.filter { it.metadata.id !in blocked }
    for (plugin in prepared) {
        val reason = blocked[plugin.metadata.id] ?: continue
        skipped += "${plugin.label} — $reason"
        println("[VecCI] Skipped ${plugin.project.slug}: $reason")
    }
    val jars = tested.associate { it.project.slug to it.jar }
    val result = if (jars.isNotEmpty()) {
        println("[VecCI] Starting Vector with ${jars.size} plugin(s) and a ${timeoutSecs}s startup timeout")
        runHarness(proxyJar, jars, timeoutSecs)
    } else {
        failures += "No Velocity plugin JARs were available to test"
        null
    }

    if (result != null) {
        if (result.timedOut) failures += "Proxy startup exceeded ${timeoutSecs}s"
        if (!result.started && !result.timedOut) failures += "Proxy exited before reaching its ready state"
        if (result.crashed) failures += "Proxy exited with an error or did not stop within 15s"
        if (result.pluginsLoaded != jars.size) failures += "Proxy loaded ${result.pluginsLoaded} of ${jars.size} supplied plugins"
        if (result.errors.isNotEmpty()) failures += "Proxy logged errors"
    }

    val report = buildReport(tested.map { it.label }, skipped, failures, result)
    println(report)
    System.getenv("GITHUB_STEP_SUMMARY")?.let { Files.writeString(Path.of(it), report, CREATE, APPEND) }

    if (failures.isNotEmpty()) {
        System.getenv("VECTOR_CI_REPORT")?.let { Files.writeString(Path.of(it), report) }
        if (!System.getenv("GITHUB_TOKEN").isNullOrBlank()) {
            createGitHubIssue("[VecCI] Plugin compat failure — " + LocalDate.now(), report)
        }
        exitProcess(1)
    }
}

private fun findUnsupportedPlugins(plugins: List<PreparedPlugin>): Map<String, String> {
    val blocked = mutableMapOf<String, String>()
    for (plugin in plugins) {
        val reason = unsupportedArtifacts[plugin.file.sha512] ?: continue
        blocked[plugin.metadata.id] = reason
    }
    do {
        val previouslyBlocked = blocked.size
        for (plugin in plugins) {
            if (plugin.metadata.id in blocked) continue
            val dependency = plugin.metadata.requiredPlugins.firstOrNull { it in blocked } ?: continue
            blocked[plugin.metadata.id] = "requires unsupported plugin $dependency"
        }
    } while (blocked.size > previouslyBlocked)
    return blocked
}

private fun buildReport(
    tested: List<String>,
    skipped: List<String>,
    failures: List<String>,
    result: HarnessResult?,
): String = buildString {
    appendLine("## Vector Modrinth CI")
    appendLine()
    appendLine("Loaded ${result?.pluginsLoaded ?: 0} of ${tested.size} supplied plugin(s). ${skipped.size} skipped.")
    appendList("Failures", failures)
    appendList("Plugins supplied", tested)
    appendList("Plugins skipped", skipped)
    appendLog("Proxy errors", result?.errors.orEmpty(), 60)
    appendLog("Proxy warnings", result?.warnings.orEmpty(), 20)
}

private fun StringBuilder.appendList(title: String, entries: List<String>) {
    if (entries.isEmpty()) return
    appendLine()
    appendLine("### $title")
    appendLine()
    entries.forEach { appendLine("- $it") }
}

private fun StringBuilder.appendLog(title: String, lines: List<String>, limit: Int) {
    if (lines.isEmpty()) return
    appendLine()
    appendLine("### $title")
    appendLine()
    appendLine("```")
    lines.take(limit).forEach { appendLine(it.replace("```", "<backticks>")) }
    if (lines.size > limit) appendLine("... ${lines.size - limit} more lines")
    appendLine("```")
}
