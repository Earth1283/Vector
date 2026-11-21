package dev.vector.ci

import java.net.DatagramSocket
import java.net.InetAddress
import java.net.ServerSocket
import java.nio.file.Files
import java.nio.file.Path
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import kotlin.io.path.writeText

data class HarnessResult(
    val errors: List<String>,
    val warnings: List<String>,
    val pluginsLoaded: Int,
    val started: Boolean,
    val crashed: Boolean,
    val timedOut: Boolean,
)

private data class ProxyOutput(
    val errors: List<String>,
    val warnings: List<String>,
    val pluginsLoaded: Int,
)

fun runHarness(proxyJar: Path, plugins: Map<String, Path>, timeoutSecs: Int): HarnessResult {
    val workDir = Files.createTempDirectory("vector-ci-")
    try {
        val loopback = InetAddress.getByName("127.0.0.1")
        val port = ServerSocket(0, 1, loopback).use { it.localPort }
        workDir.resolve("vector.toml").writeText(
            """
            bind = "127.0.0.1:$port"

            [routing]
            try = []

            [limbo]
            unclaimed-action = "hold"
            max-hold-duration = 0
            """.trimIndent()
        )
        val pluginsDir = Files.createDirectory(workDir.resolve("plugins"))
        for ((slug, jar) in plugins) {
            Files.copy(jar, pluginsDir.resolve("$slug.jar"))
        }
        // Smoke-test runs do not submit metrics. Some plugin copies leave this executor running.
        Files.createDirectory(pluginsDir.resolve("bStats")).resolve("config.txt")
            .writeText("enabled=false\nserver-uuid=${UUID.randomUUID()}\n")
        configureVoicePorts(pluginsDir, plugins.keys, loopback)

        val java = Path.of(System.getProperty("java.home"), "bin", "java")
        val process = ProcessBuilder(java.toString(), "-jar", proxyJar.toAbsolutePath().toString())
            .directory(workDir.toFile())
            .redirectErrorStream(true)
            .apply {
                environment().keys.removeIf {
                    it == "VECTOR_CI_REPORT" || it.startsWith("GITHUB_") || it.startsWith("GH_") ||
                        it.startsWith("ACTIONS_")
                }
                if ("geyser" in plugins) {
                    // Geyser's direct transport depends on Velocity's internal channel setup.
                    environment()["GEYSER_ADVANCED_JAVA_USE_DIRECT_CONNECTION"] = "false"
                    environment()["GEYSER_BEDROCK_ADDRESS"] = loopback.hostAddress
                    environment()["GEYSER_BEDROCK_PORT"] = ServerSocket(0, 1, loopback).use { it.localPort.toString() }
                    environment()["GEYSER_BEDROCK_SIGNALING_STUN_DISCOVERY"] = "false"
                }
            }
            .start()

        try {
            val ready = CountDownLatch(1)
            val output = FutureTask { readProxyOutput(process, ready) }
            Thread.ofVirtual().name("vector-ci-output").start(output)

            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(timeoutSecs.toLong())
            while (process.isAlive && ready.count != 0L) {
                val remaining = deadline - System.nanoTime()
                if (remaining <= 0) break
                ready.await(minOf(remaining, TimeUnit.MILLISECONDS.toNanos(100)), TimeUnit.NANOSECONDS)
            }

            val started = ready.count == 0L
            val timedOut = !started && process.isAlive
            val crashed = when {
                timedOut -> {
                    // The startup event may still be running. A graceful stop here can race it.
                    process.destroyForcibly()
                    check(process.waitFor(5, TimeUnit.SECONDS)) { "Timed-out proxy did not terminate" }
                    false
                }
                started -> {
                    runCatching {
                        process.outputWriter().use { it.write("stop\n") }
                    }
                    !process.waitFor(15, TimeUnit.SECONDS) || process.exitValue() != 0
                }
                else -> process.exitValue() != 0
            }

            if (process.isAlive) {
                process.destroyForcibly()
                check(process.waitFor(5, TimeUnit.SECONDS)) { "Proxy did not terminate after stop" }
            }
            val log = output.get(5, TimeUnit.SECONDS)
            return HarnessResult(log.errors, log.warnings, log.pluginsLoaded, started, crashed, timedOut)
        } finally {
            if (process.isAlive) process.destroyForcibly()
        }
    } finally {
        workDir.toFile().deleteRecursively()
    }
}

private fun configureVoicePorts(pluginsDir: Path, slugs: Set<String>, loopback: InetAddress) {
    // Both plugins default to the proxy's port for UDP. Reserve distinct ports for the smoke test.
    DatagramSocket(0, loopback).use { simpleVoice ->
        DatagramSocket(0, loopback).use { plasmoVoice ->
            if ("simple-voice-chat" in slugs) {
                Files.createDirectory(pluginsDir.resolve("voicechat"))
                    .resolve("voicechat-proxy.properties")
                    .writeText("port=${simpleVoice.localPort}\nbind_address=127.0.0.1\n")
            }
            if ("plasmo-voice" in slugs) {
                Files.createDirectory(pluginsDir.resolve("plasmovoice"))
                    .resolve("config.toml")
                    .writeText("[host]\nip = \"127.0.0.1\"\nport = ${plasmoVoice.localPort}\n")
            }
        }
    }
}

private fun readProxyOutput(process: Process, ready: CountDownLatch): ProxyOutput {
    val errors = mutableListOf<String>()
    val warnings = mutableListOf<String>()
    var loaded = 0
    process.inputReader().useLines { lines ->
        for (raw in lines) {
            val line = ansi.replace(raw, "").trim()
            println("[Proxy] $line")
            val entry = logLine.find(line)
            val level = entry?.groupValues?.get(1)
            val logger = entry?.groupValues?.get(2)
            val message = entry?.groupValues?.get(3)
            if (logger == "VectorServer" && level == "INFO" && message != null) {
                if (message.startsWith("Vector is ready (")) ready.countDown()
                loaded = loadedLine.matchEntire(message)?.groupValues?.get(1)?.toInt() ?: loaded
            }
            when {
                level == "ERROR" || level == "FATAL" || line.startsWith("SEVERE: ") ||
                    throwableLine.containsMatchIn(line) -> errors += line
                level == "WARN" -> warnings += line
            }
        }
    }
    return ProxyOutput(errors.distinct(), warnings.distinct(), loaded)
}

private val ansi = Regex("""\x1B\[[0-?]*[ -/]*[@-~]""")
private val logLine = Regex("""^(?:>\s*)?\[\d{2}:\d{2}:\d{2}]\s+(\w+)\s+(\S+)\s+›\s*(.*)$""")
private val loadedLine = Regex("""Loaded (\d+) plugin\(s\)""")
private val throwableLine = Regex("""^(?:(?:Caused by:|Suppressed:|at)\s|(?:Exception in thread "[^"]+" )?[\w.$]+(?:Exception|Error)(?::|$))""")
