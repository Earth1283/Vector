plugins {
    kotlin("jvm")
}

kotlin {
    jvmToolchain(25)
}

dependencies {
    compileOnly(project(":vector-api-kotlin"))
    compileOnly(project(":vector-compat"))
    compileOnly("com.velocitypowered:velocity-api:4.3.1")
}
