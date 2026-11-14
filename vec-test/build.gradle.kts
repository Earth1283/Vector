plugins {
    kotlin("jvm")
}

kotlin {
    jvmToolchain(25)
}

dependencies {
    testImplementation(project(":vector-compat"))
    testImplementation(project(":vector-api"))
    testImplementation("org.junit.jupiter:junit-jupiter:5.10.3")
    // Gradle 9 no longer puts the JUnit Platform launcher on the test classpath by itself.
    testRuntimeOnly("org.junit.platform:junit-platform-launcher:1.10.3")
    testImplementation("org.mockito.kotlin:mockito-kotlin:5.3.1")
}

tasks.test {
    useJUnitPlatform()
}
