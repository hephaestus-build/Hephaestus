// The versions are those that OpenAPI Generator writes into the build of a `jvm-okhttp4` client.
plugins {
    kotlin("jvm") version "2.5.0"
    kotlin("plugin.serialization") version "2.5.0"
}

repositories {
    // The Maven Central mirror of server/settings.gradle.kts, for the same reason.
    maven("https://maven-central.storage-download.googleapis.com/maven2/") {
        name = "MavenCentralMirror"
    }
    mavenCentral()
}

sourceSets {
    main {
        kotlin.srcDir("generated/src/main/kotlin")
    }
}

dependencies {
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.13.0")
    implementation("com.squareup.okhttp3:okhttp:5.5.1")
    testImplementation(kotlin("test"))
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

// cache-gradle.yml runs it, so the jobs that run this build restore its plugins and dependencies.
tasks.register("resolveDependencies") {
    description = "Resolves every resolvable configuration."
    inputs.files(configurations.matching { it.isCanBeResolved })
    doLast {}
}

tasks.test {
    useJUnitPlatform()
    testLogging {
        events("passed", "skipped", "failed")
    }
}
