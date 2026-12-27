import io.spring.gradle.dependencymanagement.dsl.DependencyManagementExtension

// Keep build plugins' transitive security fixes within the API lines they use.
// These dependencies run at build time and do not reach the application image.
buildscript {
    dependencies {
        classpath(platform("com.fasterxml.jackson:jackson-bom:2.23.1"))
        classpath(platform("tools.jackson:jackson-bom:3.3.1"))
        constraints {
            classpath("com.google.guava:guava:33.7.2-jre") { because("CVE-2026-102554") }
        }
    }
    dependencyLocking { lockMode.set(LockMode.STRICT) }
    configurations.classpath {
        resolutionStrategy {
            activateDependencyLocking()
            force("com.graphql-java:graphql-java:20.9")
            force("com.github.jknack:handlebars:4.6.1")
            force("org.freemarker:freemarker:2.3.35")
        }
        // 4.5.2 offers a Nashorn-backed helper and the ASM tree it needs. The generation configured
        // here renders Mustache and FreeMarker templates, registers no JavaScript helper and
        // precompiles nothing, so the patch is taken without the engine: ten artifacts would
        // otherwise join the build classpath to fix one advisory.
        exclude(group = "org.openjdk.nashorn")
        exclude(group = "org.ow2.asm")
    }
}

plugins {
    base
    alias(libs.plugins.spring.boot) apply false
    alias(libs.plugins.dependency.management) apply false
    alias(libs.plugins.spotless)
    alias(libs.plugins.errorprone) apply false
    alias(libs.plugins.graphql.codegen) apply false
    alias(libs.plugins.openapi.generator) apply false
    alias(libs.plugins.pitest) apply false
}

val javaVersion = file("../.java-version").readText().trim().toInt()
val bootVersion = libs.versions.spring.boot.get()
val managedOverrides =
    mapOf(
        // Every graphql-java release shades Guava 32.1.2-jre. The vulnerability policy's reviewed
        // CVE-2026-102554 disposition names the 25.0 jar. Boot's 26.2 is a new jar, same Guava.
        "graphql-java.version" to libs.versions.graphql.java.get(),
        // Boot 4.1 manages 1.62.0, which GHSA-ccrj-gw8r-854m affects (tracestate parsing). Boot 4.2
        // manages
        // 1.68.0, so this pin only keeps a later fix from waiting for the BOM.
        "opentelemetry.version" to libs.versions.opentelemetry.get(),
        "spring-modulith.version" to libs.versions.spring.modulith.get(),
        "liquibase.version" to libs.versions.liquibase.asProvider().get(),
    )

subprojects {
    group = "de.tum.cit.aet"
    version = "0.0.0-development"
    apply(plugin = "java")
    apply(plugin = "io.spring.dependency-management")
    managedOverrides.forEach { (key, value) -> extra[key] = value }
    extensions.configure<JavaPluginExtension> {
        toolchain.languageVersion.set(JavaLanguageVersion.of(javaVersion))
    }
    extensions.configure<DependencyManagementExtension> {
        imports {
            mavenBom("org.springframework.boot:spring-boot-dependencies:$bootVersion") {
                // Keep Boot's coordinated families together, including ahead-of-BOM security fixes.
                bomProperties(managedOverrides)
            }
        }
    }
    tasks.withType<JavaCompile>().configureEach {
        options.encoding = "UTF-8"
        options.isFork = true
        options.forkOptions.memoryMaximumSize = "4g"
        // Less processor time than the default collector, for longer pauses.
        options.forkOptions.jvmArgs = listOf("-XX:+UseParallelGC")
        options.release.set(javaVersion)
    }
    dependencyLocking {
        lockAllConfigurations()
        lockMode.set(LockMode.STRICT)
    }
    // The CI cache producer runs this, so a dependency that only one CI job uses is in the
    // Gradle cache rather than downloaded in that job: the JaCoCo agent, the Liquibase tools, PIT.
    tasks.register("resolveDependencies") {
        description = "Resolves every resolvable configuration."
        inputs.files(configurations.matching { it.isCanBeResolved })
        doLast {}
    }
}

tasks.named("check") { dependsOn(":application:check") }

// Renovate uses the root dependency report to refresh verification metadata.
tasks.named("dependencies") { dependsOn(subprojects.map { "${it.path}:dependencies" }) }

spotless {
    kotlinGradle {
        target("*.gradle.kts", "application/*.gradle.kts", "generated-clients/*.gradle.kts")
        ktfmt(libs.versions.ktfmt.get()).kotlinlangStyle()
    }
}
