plugins {
    kotlin("jvm") version "2.2.20"
}

group = "org.ranjan.remuxer"
version = "1.0-SNAPSHOT"

repositories {
    mavenCentral()
}

dependencies {
    testImplementation(kotlin("test"))
    implementation("com.squareup.okhttp3:okhttp:5.0.0-alpha.11")
    implementation("org.json:json:20231013") // For JSON parsing
}

tasks.test {
    useJUnitPlatform()
}
kotlin {
    jvmToolchain(11)
}