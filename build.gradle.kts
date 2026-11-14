plugins {
    kotlin("jvm") version "2.4.21" apply false
    kotlin("plugin.serialization") version "2.4.21" apply false
    id("com.gradleup.shadow") version "9.6.1" apply false
}

allprojects {
    group = "dev.vector"
    version = "1.0.0-SNAPSHOT"

    repositories {
        mavenCentral()
        maven("https://repo.papermc.io/repository/maven-public/")
    }
}

tasks.register("shadowJar") {
    dependsOn(":vector-proxy:shadowJar")
}

tasks.register("ci") {
    group = "verification"
    description = "Runs the Modrinth CI compatibility harness."
    dependsOn(":vector-proxy:shadowJar")
    dependsOn(":modrinth-ci:run")
}

