plugins {
    // Downloads a Java 25 toolchain when the machine running Gradle doesn't have one.
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}

rootProject.name = "vector"

include(
    "vector-api",
    "vector-api-kotlin",
    "vector-compat",
    "vector-proxy",
    "hello-world-plugin",
    "vec-test",
    "vectest-plugin",
    "modrinth-ci"
)
