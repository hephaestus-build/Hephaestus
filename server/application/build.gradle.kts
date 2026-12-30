import java.time.Duration
import net.ltgt.gradle.errorprone.errorprone
import org.gradle.testing.jacoco.plugins.JacocoTaskExtension
import org.gradle.testing.jacoco.tasks.JacocoCoverageVerification
import org.gradle.testing.jacoco.tasks.JacocoReportBase

plugins {
    java
    jacoco
    pmd
    alias(libs.plugins.spring.boot)
    alias(libs.plugins.spotless)
    alias(libs.plugins.errorprone)
    alias(libs.plugins.pitest)
}

dependencies {
    implementation(libs.aws.s3) {
        exclude(group = "software.amazon.awssdk", module = "apache-client")
        exclude(group = "software.amazon.awssdk", module = "apache5-client")
        exclude(group = "software.amazon.awssdk", module = "netty-nio-client")
    }
    implementation(libs.aws.url.connection.client)
    implementation(libs.commons.compress)
    implementation(libs.httpcore5)
    implementation(platform(libs.okhttp.bom))
    implementation(project(":generated-clients"))
    implementation(libs.jspecify)
    implementation(libs.spring.boot.starter.actuator)
    implementation(libs.micrometer.registry.prometheus)
    implementation(libs.context.propagation)
    implementation(libs.spring.boot.starter.opentelemetry)
    implementation(libs.caffeine)
    implementation(libs.spring.boot.starter.data.jpa)
    implementation(libs.shedlock.spring)
    implementation(libs.shedlock.provider.jdbc.template)
    implementation("org.springframework.security:spring-security-webauthn")
    implementation(libs.spring.boot.starter.oauth2.client)
    implementation(libs.spring.boot.starter.oauth2.resource.server)
    implementation(libs.spring.boot.starter.validation)
    implementation(libs.spring.boot.starter.web)
    implementation(libs.spring.boot.restclient)
    implementation(libs.java.jwt)
    implementation(libs.spring.boot.starter.webflux) {
        // No client enables HTTP/3; keep its optional native binaries out of the application.
        exclude(group = "io.netty", module = "netty-codec-native-quic")
    }
    implementation(libs.spring.boot.webclient)
    implementation(libs.springdoc.openapi.starter.webmvc.ui)
    implementation(libs.spring.boot.starter.liquibase)
    developmentOnly(libs.spring.boot.docker.compose)
    implementation(libs.spring.boot.starter.mail)
    implementation(libs.angus.mail)
    implementation(libs.spring.boot.starter.thymeleaf)
    implementation(libs.spring.boot.starter.aspectj)
    // The Hephaestus ledger listens for PostgreSQL notifications through the driver's own API.
    implementation(libs.postgresql)
    runtimeOnly(libs.h2)
    compileOnly(libs.lombok)
    // PostgreSQL driver types carry Checker Framework annotations that javac must resolve.
    compileOnly(libs.checker.qual)
    // Resilience4j's own nullness annotations carry JSR-305 meta-annotations that javac must
    // resolve.
    compileOnly(libs.jsr305)
    implementation(libs.spring.modulith.starter.core)
    // Event publication registry: the durable outbox behind notification listeners (ADR 0044).
    implementation(libs.spring.modulith.starter.jdbc)
    implementation(libs.spring.modulith.events.core)
    testImplementation(libs.spring.modulith.starter.test)
    testImplementation(libs.spring.boot.starter.test) {
        exclude(group = "org.slf4j", module = "slf4j-simple")
    }
    testImplementation(libs.micrometer.tracing.bridge.otel)
    testImplementation(libs.spring.boot.starter.data.jpa.test)
    testImplementation(libs.spring.boot.webtestclient)
    testImplementation(libs.spring.security.test)
    testImplementation(libs.reactor.test)
    testImplementation(libs.testcontainers.postgresql)
    testImplementation(libs.testcontainers)
    testImplementation(libs.assertj.core)
    testImplementation(libs.archunit.junit5)
    implementation(libs.therapi.runtime.javadoc)
    implementation(libs.fabric8.kubernetes.client) {
        exclude(group = "io.fabric8", module = "kubernetes-httpclient-vertx-5")
    }
    implementation(libs.fabric8.httpclient.okhttp) {
        because("the OkHttp transport preserves buffered exec output when the peer closes")
    }
    testImplementation(libs.vertx.core)
    testImplementation(libs.fabric8.kubernetes.server.mock)
    implementation(libs.slack.api.client) {
        exclude(group = "com.squareup.okhttp3", module = "okhttp")
    }
    implementation(libs.okhttp.jvm)
    testImplementation(libs.mockwebserver3)
    implementation(libs.jakarta.annotation.api)
    implementation(libs.hibernate.validator)
    implementation(libs.spring.boot.starter.graphql)
    implementation(libs.resilience4j.spring.boot4)
    implementation(libs.resilience4j.micrometer)
    implementation(libs.org.eclipse.jgit)
    implementation(libs.bucket4j.jdk17.core)
    implementation(libs.mcp.core)
    implementation(libs.mcp.json.jackson3)
    implementation(libs.mcp.spring.webmvc)
    implementation(libs.bucket4j.jdk17.postgresql)
    implementation(libs.commonmark)
    implementation(libs.commonmark.gfm.tables)
    annotationProcessor(libs.lombok)
    annotationProcessor("org.springframework.boot:spring-boot-configuration-processor")
    annotationProcessor(libs.therapi.scribe)
    testCompileOnly(libs.lombok)
    // PostgreSQL test types carry Checker Framework annotations that javac must resolve.
    testCompileOnly(libs.checker.qual)
    // The native Kubernetes transport fixture exposes Vert.x types with these class-file
    // annotations.
    testCompileOnly(libs.vertx.codegen.api)
    testCompileOnly(libs.vertx.codegen.json)
    testAnnotationProcessor(libs.lombok)
    testAnnotationProcessor(libs.therapi.scribe)
    errorprone(libs.errorprone.core)
    errorprone(libs.nullaway)
    testImplementation("org.junit.platform:junit-platform-launcher")
    constraints {
        implementation(libs.archunit.core)
        implementation(libs.bcprov)
        implementation(libs.bouncycastle.lts)
        implementation(libs.bcutil)
        implementation(libs.bcpkix)
        // Error Prone brings its own Guava onto the annotation processor paths.
        implementation(libs.guava) { because("CVE-2026-102554") }
        annotationProcessor(libs.guava) { because("CVE-2026-102554") }
        testAnnotationProcessor(libs.guava) { because("CVE-2026-102554") }
    }
}

val agentJavaScript = layout.buildDirectory.dir("generated/agent-runtime")
val compileAgentRuntime by
    tasks.registering(Exec::class) {
        inputs.files(fileTree("src/main/resources/agent") { include("*.ts") })
        inputs.files(
            rootProject.file("../tsconfig.agent-runtime.json"),
            rootProject.file("../package.json"),
            rootProject.file("../pnpm-lock.yaml"),
            rootProject.file("../scripts/compile-agent-runtime.ts"),
        )
        outputs.dir(agentJavaScript)
        workingDir(rootProject.projectDir.parentFile)
        commandLine(
            "node",
            rootProject.file("../scripts/compile-agent-runtime.ts").absolutePath,
            agentJavaScript.get().asFile.absolutePath,
        )
    }

val workflowTypes = layout.buildDirectory.dir("generated/workflow-types")
val workflowToolkit = rootProject.file("../docker/agents/practice-scripts")
val compileWorkflowTypes by
    tasks.registering(Exec::class) {
        inputs.files(
            fileTree(workflowToolkit) {
                include(
                    "lib/**/*.ts",
                    "kits/**/*.ts",
                    "host/**/*.ts",
                    "child.ts",
                    "tsconfig.build.json",
                )
            }
        )
        inputs.files(rootProject.file("../package.json"), rootProject.file("../pnpm-lock.yaml"))
        outputs.dir(workflowTypes)
        commandLine(
            "node",
            rootProject.file("../node_modules/typescript/bin/tsc").absolutePath,
            "--project",
            workflowToolkit.resolve("tsconfig.build.json").absolutePath,
            "--declaration",
            "--emitDeclarationOnly",
            "--outDir",
            workflowTypes.get().asFile.absolutePath,
        )
    }

val workflowRelease = layout.buildDirectory.file("generated/workflows/release.json")
val compileShippedWorkflows by
    tasks.registering(Exec::class) {
        val runtime = rootProject.file("../runtime")
        inputs.files(
            fileTree(runtime) {
                include(
                    "package.json",
                    "src/converter/server-release.ts",
                    "src/converter/release.ts",
                    "src/converter/conversion.ts",
                    "src/converter/workflows/*.ts",
                    "src/graph/**/*.ts",
                    "src/contract/**/*.ts",
                )
            }
        )
        inputs.files(rootProject.file("../package.json"), rootProject.file("../pnpm-lock.yaml"))
        outputs.file(workflowRelease)
        commandLine(
            "node",
            runtime.resolve("src/converter/server-release.ts").absolutePath,
            workflowRelease.get().asFile.absolutePath,
        )
    }

// agent/work/ holds the toolkit link for editors and tests; the practice runtime creates the real
// one.
tasks.processResources {
    dependsOn(compileAgentRuntime, compileWorkflowTypes, compileShippedWorkflows)
    from(workflowRelease) { into("workflows") }
    from(workflowTypes) {
        include("lib/**/*.d.ts", "kits/**/*.d.ts")
        into("workflows/types")
    }
    from(agentJavaScript) {
        include("*.js")
        into("agent")
    }
    exclude("agent/work/**")
    exclude("agent/*.ts")
    from(rootProject.file("../docs/contributor/practice-feedback-language.mdx")) { into("agent") }
    // One copy of the learning bundle schema: the docs site publishes it, and the JAR carries it.
    from(rootProject.file("../docs/public/schemas/learning-bundle-v1.schema.json")) {
        into("learning-bundle")
    }
    // The spec writes the enums that these operations return as open (ADR 0103 rule 3).
    from(rootProject.file("public-api-operations.json")) { into("openapi") }
    // The built web app, which the server serves (ADR 0100). Run `vp run build:webapp` first; the
    // Server
    // package job of CI does. Without it, the server serves the API only.
    from(rootProject.file("../webapp/dist")) { into("web-app") }
}

tasks.withType<JavaCompile>().configureEach {
    options.compilerArgs.addAll(
        // Spring, JPA and JUnit annotations are runtime metadata, not processor inputs. Javac's
        // processing lint reports every unclaimed runtime annotation despite successful processing.
        listOf("-Werror", "-Xlint:all,-processing")
    )
    options.errorprone {
        // Google Javadoc style only: a doc that is just @param or @return tags is complete here.
        disable("MissingSummary")
        // Misfires on an inline tag in the Javadoc of a field Lombok generates an accessor for:
        // google/error-prone#5855.
        disable("UnrecognisedJavadocTag")
        // Crashes on a literal after a text block once the formatter joins the line:
        // google/error-prone#6103.
        disable("StringConcatToTextBlock")
        // Since 2.54.0 it reports the usual guard here: an empty Map.of() for no input,
        // and otherwise the map that the method filled.
        disable("MixedMutabilityReturnType")
        error(
            "NullAway",
            "RequireExplicitNullMarking",
            "UnnecessarilyFullyQualified",
            "WildcardImport",
        )
        option("NullAway:AnnotatedPackages", "de.tum.cit.aet.hephaestus")
        option("NullAway:JSpecifyMode", "true")
        option("NullAway:TreatGeneratedAsUnannotated", "true")
        option("NullAway:HandleTestAssertionLibraries", "true")
        // Spring sets such a field, as it sets the @MockitoBean fields that NullAway knows.
        option(
            "NullAway:ExcludedFieldAnnotations",
            "org.springframework.test.context.bean.override.convention.TestBean",
        )
        excludedPaths.set(".*/build/generated/.*")
    }
}

// Error Prone and NullAway report findings and leave the bytecode as javac writes it. So CI's
// package job compiles without them (-PcompileAnalysis=false), and the server quality leg compiles
// the same sources with the analysis. docs/contributor/ci-cd.mdx § Build once.
val compileAnalysis =
    providers.gradleProperty("compileAnalysis").map(String::toBoolean).orElse(true)

tasks.withType<JavaCompile>().configureEach { options.errorprone.enabled.set(compileAnalysis) }

// Released changelogs name these classes, so their packages cannot change.
sourceSets.main { java.srcDir("src/migrations/java") }

spotless {
    java {
        target(
            "src/main/java/**/*.java",
            "src/migrations/java/**/*.java",
            "src/test/java/**/*.java",
        )
        palantirJavaFormat(libs.versions.palantir.java.format.get())
    }
}

pmd {
    toolVersion = libs.versions.pmd.get()
    ruleSets = emptyList()
    ruleSetFiles = files(rootProject.file("pmd-ruleset.xml"))
    isConsoleOutput = true
    // The default is one thread. The number is an input of the task, so it is the same everywhere:
    // otherwise CI could not reuse the output of its cache job.
    threads = 4
}

tasks.withType<Pmd>().configureEach {
    // Resolve platform types against the same JDK as the analysis task, not an implicit host JDK.
    classpath =
        files(classpath, javaLauncher.map { it.metadata.installationPath.file("lib/jrt-fs.jar") })
    reports.xml.required.set(true)
    val reportFile = reports.xml.outputLocation
    // Gradle counts rule violations, but PMD's recoverable analysis errors do not fail its task.
    doLast {
        val document =
            javax.xml.parsers.DocumentBuilderFactory.newInstance()
                .apply { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
                .newDocumentBuilder()
                .parse(reportFile.get().asFile)
        check(
            document.getElementsByTagName("error").length == 0 &&
                document.getElementsByTagName("configerror").length == 0
        ) {
            "PMD could not analyze all sources. See ${reportFile.get().asFile}"
        }
    }
}

// Tests get their own rules: the main rules judge production code.
tasks.named<Pmd>("pmdTest") { ruleSetFiles = files(rootProject.file("pmd-test-ruleset.xml")) }

tasks.named("dependencies") {
    // PMD creates its auxiliary configurations lazily; lock updates must include those graphs too.
    tasks.named("pmdMain").get()
    tasks.named("pmdTest").get()
}

jacoco { toolVersion = libs.versions.jacoco.get() }

val profileTests = providers.gradleProperty("profileTests").map(String::toBoolean).orElse(false)

require(!providers.gradleProperty("testSelection").isPresent) {
    "-PtestSelection is no longer supported. Use 'vp run test:server:selection' to discover tests without executing them."
}

val testJvmArgs = providers.gradleProperty("testJvmArgs").orElse("")
val releaseVersion = providers.gradleProperty("hephaestus.releaseVersion")
val integrationShard = providers.environmentVariable("HEPHAESTUS_INTEGRATION_SHARD").orElse("")
// One of the numbered database jobs, or empty for the whole tier.
val databaseShard = providers.environmentVariable("HEPHAESTUS_DATABASE_SHARD").orElse("")
// The comma-separated classes of the `affected` shard.
// scripts/affected-integration-tests.ts selects them for a ready pull request.
val affectedIntegrationTests =
    providers.environmentVariable("HEPHAESTUS_INTEGRATION_AFFECTED").orElse("").map { names ->
        names.split(',').map(String::trim).filter(String::isNotEmpty).onEach {
            require(Regex("[A-Za-z_][\\w.]*").matches(it)) { "Not a class name: '$it'" }
        }
    }
val testPostgresImage = providers.environmentVariable("HEPHAESTUS_TEST_POSTGRES_IMAGE").orElse("")
val packagedServer = providers.gradleProperty("packagedServer").map(String::toBoolean).orElse(false)
// Stable catalogue case IDs for live checks and their credential-free staging proof.
val criteriaCases = providers.gradleProperty("criteriaCases")
// Optional ceiling on the upstream model requests that each selected live case sends.
val criteriaRequestLimit = providers.gradleProperty("criteriaRequestLimit")
// Optional model settings for selected live cases; an absent one keeps the harness default.
val criteriaTokenSettings = listOf("criteriaContextWindow", "criteriaMaxOutputTokens")
val criteriaReasoningEffort = providers.gradleProperty("criteriaReasoningEffort")

// Fails at configuration, before any test JVM starts. The live test checks the same values again
// when it runs.
fun requirePositiveInt(name: String, value: String) =
    require((value.toIntOrNull() ?: 0) > 0) { "$name must be a positive integer, not '$value'" }

val testTiers =
    mapOf(
        "test" to "unit",
        "architectureTest" to "architecture",
        "integrationTest" to "integration",
        "databaseTest" to "database",
        "liveTest" to "live",
    )

// The integration shards: `review` runs on every pull request that selects the server suites.
// It holds one review from its request to its admitted results, and the contract tests. Each
// contract test checks the code against a file that ships beside it, such as the migrated schema
// or the alert rules, or bounds the statements of one request. It also proves scheduler locks
// with two replicas. A numbered shard would first run
// them in the merge queue. A test opts in by its name. The numbered shards split every other class
// by the seconds it took, as integration-test-durations.json records them
// (docs/contributor/ci-cd.mdx § Integration shards).
val reviewShardTests =
    listOf(
        "de.tum.cit.aet.hephaestus.reviews.review.ReviewEndToEndIntegrationTest",
        "de.tum.cit.aet.hephaestus.architecture.*",
        "de.tum.cit.aet.hephaestus.Schema*IntegrationTest",
        "de.tum.cit.aet.hephaestus.platform.runtime.ScheduledWorkAcrossReplicasIntegrationTest",
        "de.tum.cit.aet.hephaestus.platform.logging.ScrapeContractIntegrationTest",
        "*CostIntegrationTest",
    )

// Gradle's test filter reads `*` as any characters, matched against the whole class name.
fun inReviewShard(className: String) = reviewShardTests.any { pattern ->
    Regex(pattern.split("*").joinToString(".*") { Regex.escape(it) }).matches(className)
}

/** Each class's numbered shard, from a longest-first greedy fit; a class without seconds hashes. */
class IntegrationShards(val count: Int, private val assignment: Map<String, Int>) :
    java.io.Serializable {
    fun of(className: String, stride: Int = 1) =
        assignment[className]
            ?: (Math.floorMod(Math.floorDiv(className.hashCode(), stride), count) + 1)
}

/**
 * The classes of one test context share it in a JVM, so a unit of the fit is one context's classes:
 * their seconds plus one boot. Split large groups by class. A shard that holds pieces of a group
 * pays its boot once. A class without a context, or one that closes its context, is a unit of its
 * own.
 */
fun integrationShards(
    document: Map<*, *>,
    count: Int,
    selected: (String) -> Boolean,
): IntegrationShards {
    require(count > 0) { "The test durations need at least one shard" }
    fun <T> entries(field: String, value: (Any?) -> T): Map<String, T> =
        (document[field] as Map<*, *>? ?: emptyMap<String, Any>()).entries.associate {
            it.key as String to value(it.value)
        }
    val seconds = entries("seconds") { (it as Number).toDouble() }.filterKeys(selected)
    val contexts = entries("contexts") { it as String }
    val boots = entries("boots") { (it as Number).toDouble() }
    val dirties = (document["dirties"] as List<*>? ?: emptyList<String>()).map { it as String }
    fun boot(className: String) = contexts[className]?.let { boots[it] } ?: 0.0

    class Piece(
        val classes: List<String>,
        val context: String?,
        val seconds: Double,
        val boot: Double,
    )

    val (shared, own) = seconds.keys.sorted().partition { contexts[it] != null && it !in dirties }
    val groups: List<Pair<String?, List<String>>> =
        shared.groupBy { contexts.getValue(it) }.toList() + own.map { null to listOf(it) }
    val fairShare =
        (seconds.values.sum() + groups.sumOf { (_, classes) -> boot(classes.first()) }) / count
    val pieces = groups.flatMap { (context, classes) ->
        val work = classes.sumOf { seconds.getValue(it) }
        // With two JVMs, keep a context that fits on one of them to avoid a second boot.
        val parts =
            if (count == 2 && work + boot(classes.first()) <= fairShare) 1
            else Math.ceil(work / (fairShare / 2)).toInt().coerceIn(1, classes.size)
        val partSeconds = DoubleArray(parts)
        val partClasses = List(parts) { mutableListOf<String>() }
        for (name in classes.sortedByDescending { seconds.getValue(it) }) {
            val part = partSeconds.indices.minBy { partSeconds[it] }
            partSeconds[part] += seconds.getValue(name)
            partClasses[part] += name
        }
        partClasses.mapIndexed { part, names ->
            Piece(names, context, partSeconds[part], boot(names.first()))
        }
    }
    val load = DoubleArray(count)
    val booted = List(count) { mutableSetOf<String>() }
    val assignment = mutableMapOf<String, Int>()
    val longestFirst =
        compareByDescending<Piece> { it.seconds + it.boot }.thenBy { it.classes.first() }
    for (piece in pieces.sortedWith(longestFirst)) {
        val shard = load.indices.minBy { load[it] }
        val context = piece.context
        val paysBoot = context == null || booted[shard].add(context)
        load[shard] += piece.seconds + if (paysBoot) piece.boot else 0.0
        piece.classes.forEach { assignment[it] = shard + 1 }
    }
    return IntegrationShards(count, assignment)
}

/** The part filter must narrow a shard. Gradle combines two include specs with OR. */
class OutsideShard(
    private val shard: Int,
    private val shards: IntegrationShards,
    private val stride: Int = 1,
) : Spec<FileTreeElement>, java.io.Serializable {
    override fun isSatisfiedBy(element: FileTreeElement): Boolean {
        if (element.isDirectory) return false
        val name =
            element.relativePath.pathString
                .removeSuffix(".class")
                .substringBefore('$')
                .replace('/', '.')
        return shards.of(name, stride) != shard
    }
}

fun testDurations(file: String) =
    groovy.json
        .JsonSlurper()
        .parseText(providers.fileContents(layout.projectDirectory.file(file)).asText.get())
        as Map<*, *>

val integrationDurations = testDurations("integration-test-durations.json")
val integrationPartition =
    integrationShards(integrationDurations, (integrationDurations["shards"] as Number).toInt()) {
        !inReviewShard(it)
    }
val integrationParts = mapOf("integrationTestPart1" to 1, "integrationTestPart2" to 2)
val integrationInventories =
    (mapOf("Review" to "review") +
            (1..integrationPartition.count).associate { "Shard$it" to "$it" })
        .flatMap { (label, shard) ->
            integrationParts.values.map { part ->
                "integration${label}Part${part}Inventory" to (shard to part)
            }
        }
        .toMap()

val databaseDurations = testDurations("database-test-durations.json")
val databasePartition =
    integrationShards(databaseDurations, (databaseDurations["shards"] as Number).toInt()) { true }
val databaseInventories =
    (1..databasePartition.count).associate { "databaseShard${it}Inventory" to "$it" }

// The limit of one test task. The integration tier sets its own.
val testTaskTimeout: Duration = Duration.ofMinutes(20)
val testInventories =
    mapOf("testInventory" to "") +
        testTiers.values.filter { it != "live" }.associateBy { "${it}Inventory" } +
        integrationInventories.mapValues { "integration" } +
        databaseInventories.mapValues { "database" }

tasks.withType<Test>().configureEach {
    testClassesDirs = sourceSets.test.get().output.classesDirs
    classpath = sourceSets.test.get().runtimeClasspath
    useJUnitPlatform()
    if (name in testInventories) {
        dryRun.set(true)
        val selectionDirectory = layout.buildDirectory.dir("test-selection/$name")
        reports.junitXml.outputLocation.set(selectionDirectory.map { it.dir("xml") })
        reports.html.outputLocation.set(selectionDirectory.map { it.dir("html") })
        binaryResultsDirectory.set(selectionDirectory.map { it.dir("binary") })
    }
    maxHeapSize = "4g"
    maxParallelForks = 1
    timeout.set(testTaskTimeout)
    systemProperty("spring.profiles.active", "test")
    systemProperty("file.encoding", "UTF-8")
    // Application.main sets this zone for the whole process. Starting the JVM in it keeps a
    // test that runs main from changing the zone for later classes.
    systemProperty("user.timezone", "Europe/Berlin")
    systemProperty("hephaestus.test.postgres-image", testPostgresImage.get())
    // The cached test contexts end with the JVM. Spring's exit hook would close each one after
    // Testcontainers has
    // removed PostgreSQL, when CI runs without Ryuk, and each close then waits 10 s for a
    // connection.
    systemProperty("spring.main.register-shutdown-hook", "false")
    releaseVersion.orNull?.let { systemProperty("hephaestus.releaseVersion", it) }
    // PersonalDataLogScan: a record with personal data or a credential fails the run.
    systemProperty("hephaestus.test.personal-data-scan", "fail")
    // The launcher selects Node through PATH. Track it when the test configuration is cached.
    environment("PATH", providers.environmentVariable("PATH").get())
    environment("MANAGEMENT_PORT", "0")
    environment("SERVER_PORT", "0")
    jvmArgs(
        "-XX:+EnableDynamicAgentLoading",
        "-XX:+ExitOnOutOfMemoryError",
        // Less processor time than the default collector, for longer pauses.
        "-XX:+UseParallelGC",
        // Netty loads its native transport; from Java 24 on, that warns unless native access is on.
        "--enable-native-access=ALL-UNNAMED",
    )
    // No cached lookup bypasses OfflineNetwork: each attempt is recorded, and a declared name ends
    // with its class.
    jvmArgs(
        "-Djava.security.properties=" +
            file("src/test/resources/offline-network.security").absolutePath
    )
    if (profileTests.get()) {
        jvmArgs(
            "-XX:StartFlightRecording=filename=${layout.buildDirectory.file("$name-profile.jfr").get().asFile},settings=profile,dumponexit=true",
            "-Xlog:jfr+startup=off",
        )
        systemProperty("logging.level.org.springframework.test.context.cache", "DEBUG")
    }
    jvmArgs(testJvmArgs.get().split(" ").filter(String::isNotBlank))
    testLogging {
        showStandardStreams = profileTests.get()
        events("failed")
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
    }
    doNotTrackState("Tests depend on containers, environment and mutable service state")
    extensions.configure<JacocoTaskExtension> { isEnabled = name == "test" }
}

fun Test.selectTestTier(tag: String) {
    useJUnitPlatform {
        if (tag.isNotEmpty()) includeTags(tag)
        if (tag != "live") excludeTags("live")
    }
}

tasks.test {
    selectTestTier(testTiers.getValue("test"))
    // The unit tier is the longest chain after packaging. Unit tests share no container or port, so
    // four JVMs split it. org.gradle.workers.max caps them at two; the CI job raises it to its four
    // cores. A profile keeps one JVM: all forks would dump to the one recording file, and its
    // history compares one JVM's runs.
    maxParallelForks = if (profileTests.get()) 1 else 4
    // Four JVMs share the runner's memory. The one JVM of a profile keeps the default.
    if (!profileTests.get()) {
        maxHeapSize = "2g"
        // Most unit test code runs too briefly to repay the optimizing compiler. The integration
        // tier is slower without it.
        jvmArgs("-XX:TieredStopAtLevel=1")
    }
    finalizedBy("jacocoTestReport")
}

fun Test.selectIntegrationShard(shard: String, shards: IntegrationShards, part: Int? = null) {
    when (shard) {
        "" -> Unit
        "review" -> filter { reviewShardTests.forEach(::includeTestsMatching) }
        "affected" -> {
            val names = affectedIntegrationTests.get()
            require(names.isNotEmpty()) {
                "The affected shard needs HEPHAESTUS_INTEGRATION_AFFECTED"
            }
            filter { names.forEach(::includeTestsMatching) }
        }
        else -> {
            val index =
                shard.toIntOrNull()?.takeIf { it in 1..shards.count }
                    ?: error(
                        "Unknown integration shard: $shard (review, affected or 1 to ${shards.count})"
                    )
            filter { reviewShardTests.forEach(::excludeTestsMatching) }
            exclude(OutsideShard(index, shards))
        }
    }
    if (part != null) {
        require(shard != "" && shard != "affected") { "A part needs review or a numbered shard" }
        val parts =
            integrationShards(integrationDurations, integrationParts.size) { name ->
                if (shard == "review") inReviewShard(name)
                else !inReviewShard(name) && shards.of(name) == shard.toInt()
            }
        // A numbered shard already used the remainder of the hash of each unrecorded class.
        val stride = if (shard == "review") 1 else shards.count
        exclude(OutsideShard(part, parts, stride))
    }
}

fun Test.selectDatabaseShard(shard: String) {
    if (shard.isEmpty()) return
    val index =
        shard.toIntOrNull()?.takeIf { it in 1..databasePartition.count }
            ?: error("Unknown database shard: $shard (1 to ${databasePartition.count})")
    exclude(OutsideShard(index, databasePartition))
}

val splitTasks =
    if (integrationShard.get() in setOf("", "affected")) emptyMap()
    else integrationParts.mapValues { "integration" }

for ((taskName, tag) in testTiers.filterKeys { it != "test" } + splitTasks) {
    tasks.register<Test>(taskName) {
        description = "Runs the $tag test tier."
        group = "verification"
        selectTestTier(tag)
        shouldRunAfter(tasks.test)
        if (tag == "database") {
            // Each JVM starts its own PostgreSQL, so its classes share no database with another
            // JVM.
            // org.gradle.workers.max caps the JVMs at two; the CI job raises it to its four cores.
            maxParallelForks = if (profileTests.get()) 1 else 4
            maxHeapSize = "2g"
            selectDatabaseShard(databaseShard.get())
        }
        if (tag == "live") {
            // Real provider records carry real names, which only the report may count.
            systemProperty("hephaestus.test.personal-data-scan", "report")
            // Live tests call real providers; every other tier resolves no real host
            // (OfflineNetwork).
            systemProperty("hephaestus.test.network.open", "true")
            listOf(
                    "PI_RUNNER_CWD",
                    "COMPOSITION_EVAL_CHECKED",
                    "COMPOSITION_EVAL_CASES",
                    "COMPOSITION_EVAL_REASONING_EFFORT",
                    "COMPOSITION_EVAL_MAX_OUTPUT_TOKENS",
                    "RELEASE_FEEDBACK_EVAL_OCCASIONS",
                    "HEPHAESTUS_LIVE_LLM_BASE_URL",
                    "HEPHAESTUS_LIVE_LLM_API_KEY",
                    "HEPHAESTUS_LIVE_LLM_MODEL",
                )
                .forEach { name ->
                    val value = providers.environmentVariable(name).orNull
                    if (value == null) {
                        environment.remove(name)
                    } else {
                        environment(name, value)
                    }
                }
        }
        if (tag == "integration") {
            // A test that stalls fails under its own name after 5 minutes, about three times the
            // slowest test. Without it, the stall uses up the task timeout and the shard fails with
            // no test named. JUnit interrupts the test thread; a call that ignores the interrupt
            // still ends the test as failed when it returns. The separate-thread mode would end it
            // sooner, but Spring binds a test's transaction and context to the test thread.
            systemProperty("junit.jupiter.execution.timeout.testable.method.default", "5m")
            // A virtual thread that parks in a native frame or a class initializer keeps its
            // carrier (since JDK 24 a monitor no longer pins, JEP 491). A few of them stall every
            // virtual thread, a pool's waiters among them. The JDK records each such park of 20 ms
            // or more, and the tier fails on any, with its call path.
            val pinnedParks =
                layout.buildDirectory.file("$name-pinned-virtual-threads.jfr").get().asFile
            val pinnedSettings = file("src/test/resources/pinned-virtual-threads.jfc")
            jvmArgs(
                // The frame that causes the pin sits far below the park; JFR keeps 64 frames by
                // default.
                "-XX:FlightRecorderOptions=stackdepth=256",
                "-XX:StartFlightRecording=filename=$pinnedParks,settings=${pinnedSettings.absolutePath},dumponexit=true",
                "-Xlog:jfr+startup=off",
            )
            doFirst { pinnedParks.delete() }
            doLast {
                if (!pinnedParks.isFile) return@doLast
                // A virtual thread that resolves a class calls the class loader through a VM
                // upcall. While another thread loads the same class, it waits pinned for the
                // loader's lock of that class, for one class load. The JDK causes that wait, so
                // it is left out. A park in a class initializer fails. A short wait for another
                // thread's initializer of a library class is left out: it lasts one computation,
                // once per JVM. A wait of 100 ms or more, or for one of our classes, still fails
                // (PinnedParks.shortLibraryInitializationWait is the tested form of this rule).
                // JDK 25 reports freeze result 2 on a contended monitor enter while the VM pins the
                // thread for one of its own locks, as it does to link or load a class. A wait under
                // 100 ms for such a JDK lock is left out; a longer one still fails
                // (PinnedParks.shortVmLockWait is the tested form of this rule).
                // On Linux, JDK 25 runs its socket sub-pollers as virtual threads, and JFR reports
                // their loop as a pinned park. That park is the JDK's own too
                // (PinnedParks.ownedByJdk leaves it out as well).
                val initializationWait =
                    Regex("Waited for initialization of (\\S+) by another thread")
                val shortWaitLimit = Duration.ofMillis(100)
                val pinned =
                    jdk.jfr.consumer.RecordingFile.readAllEvents(pinnedParks.toPath()).filter {
                        val frames = it.stackTrace?.frames.orEmpty()
                        val top = frames.firstOrNull()?.method
                        val pinnedReason =
                            if (it.hasField("pinnedReason")) it.getString("pinnedReason") else null
                        val blockingOperation =
                            if (it.hasField("blockingOperation")) {
                                it.getString("blockingOperation")
                            } else {
                                null
                            }
                        val waitedFor = pinnedReason?.let { reason ->
                            initializationWait.matchEntire(reason)?.groupValues?.get(1)
                        }
                        it.eventType.name == "jdk.VirtualThreadPinned" &&
                            !(top?.type?.name == "jdk.internal.loader.BuiltinClassLoader" &&
                                top.name == "loadClassOrNull") &&
                            !(waitedFor != null &&
                                !waitedFor.startsWith("de.tum.cit.aet.hephaestus.") &&
                                it.duration < shortWaitLimit) &&
                            !(pinnedReason == "Freeze or preempt failed (2)" &&
                                blockingOperation == "Contended monitor enter" &&
                                it.duration < shortWaitLimit) &&
                            frames.none { frame ->
                                frame.method.type.name == "sun.nio.ch.Poller" &&
                                    frame.method.name == "subPollerLoop"
                            }
                    }
                if (pinned.isNotEmpty()) {
                    val parks =
                        pinned.joinToString("\n\n") { park ->
                            // JDK 25 records why the park pinned and what blocked; the stack alone
                            // often cannot say.
                            val reason =
                                listOf("pinnedReason", "blockingOperation")
                                    .filter { park.hasField(it) }
                                    .mapNotNull { field ->
                                        park.getString(field)?.let { "$field: $it" }
                                    }
                                    .joinToString("; ")
                            "${park.duration.toMillis()} ms on ${park.thread?.javaName?.ifBlank { null } ?: "an unnamed virtual thread"}" +
                                (if (reason.isEmpty()) "" else " ($reason)") +
                                ":\n" +
                                park.stackTrace?.frames.orEmpty().joinToString("\n") {
                                    "    at ${it.method.type.name}.${it.method.name}:${it.lineNumber}"
                                }
                        }
                    throw GradleException(
                        "${pinned.size} park(s) of 20 ms or more pinned a virtual thread to its carrier. Do not " +
                            "block in a native call or a class initializer.\n\n$parks"
                    )
                }
            }
            require(!criteriaCases.isPresent || integrationShard.get().isEmpty()) {
                "criteriaCases cannot be combined with HEPHAESTUS_INTEGRATION_SHARD"
            }
            val part = integrationParts[taskName]
            selectIntegrationShard(integrationShard.get(), integrationPartition, part)
            if (part != null) {
                reports.junitXml.outputLocation.set(
                    layout.buildDirectory.dir("test-results/integrationTest/part$part")
                )
                maxHeapSize = "4g"
                val scratch = temporaryDir
                systemProperty("java.io.tmpdir", scratch.absolutePath)
                environment("TMPDIR", scratch.absolutePath)
            }
            // The slowest shard on a slow runner needs more than another test task.
            // Its CI job stops after 30 minutes.
            // An unsharded run holds every shard, so it gets a limit for each.
            timeout.set(
                if (integrationShard.get().isEmpty()) {
                    testTaskTimeout.multipliedBy(integrationPartition.count + 1L)
                } else {
                    Duration.ofMinutes(25)
                }
            )
        }
        if (tag in setOf("live", "integration") && criteriaCases.isPresent) {
            // Validate the selected inputs before live credentials or model setup are reached.
            if (tag == "live") dependsOn("integrationTest")
            systemProperty("hephaestus.live.criteriaCases", criteriaCases.get())
            val criteriaMethod =
                if (tag == "live") {
                    "PracticeRunnerLiveLlmTest.shouldApplyCatalogueBoundaryWhenEvidenceMatchesCase"
                } else {
                    "PracticeCriteriaCaseStagingIntegrationTest.shouldStageCompleteSourcesAndShippedCriteriaWithoutReferenceAnswers"
                }
            filter {
                includeTestsMatching(
                    "de.tum.cit.aet.hephaestus.agentruns.practice.live.$criteriaMethod"
                )
            }
        }
        if (tag == "live" && criteriaRequestLimit.isPresent) {
            val limit = criteriaRequestLimit.get()
            require(criteriaCases.isPresent) { "criteriaRequestLimit needs criteriaCases" }
            requirePositiveInt("criteriaRequestLimit", limit)
            systemProperty("hephaestus.live.criteriaRequestLimit", limit)
        }
        if (tag == "live") {
            for (name in criteriaTokenSettings) {
                val value = providers.gradleProperty(name).orNull ?: continue
                require(criteriaCases.isPresent) { "$name needs criteriaCases" }
                requirePositiveInt(name, value)
                systemProperty("hephaestus.live.$name", value)
            }
            if (criteriaReasoningEffort.isPresent) {
                require(criteriaCases.isPresent) { "criteriaReasoningEffort needs criteriaCases" }
                systemProperty(
                    "hephaestus.live.criteriaReasoningEffort",
                    criteriaReasoningEffort.get(),
                )
            }
        }
    }
}

// Stable promotion keeps the candidate manifest. This task must use the planned release version.
tasks.register<Test>("releaseRatchetTest") {
    description = "Requires empty architecture ratchets for the planned stable release."
    group = "verification"
    selectTestTier("architecture & release-ratchet")
    failOnNoDiscoveredTests.set(true)
    val plannedVersion = releaseVersion.orNull
    doFirst {
        require(!plannedVersion.isNullOrBlank()) {
            "releaseRatchetTest requires -Phephaestus.releaseVersion=<planned stable version>"
        }
    }
}

tasks.jacocoTestReport {
    dependsOn(tasks.test)
    reports {
        xml.required.set(true)
        html.required.set(true)
    }
}

// One floor for the classes of a package that a move split. It counts all parts together, so the
// split hides no class and adds no floor of its own.
fun joinedCoverage(taskName: String, floor: String, classes: List<String>) =
    tasks.register<JacocoCoverageVerification>(taskName) {
        dependsOn(tasks.test)
        executionData(tasks.test.get())
        // The source set output brings compileJava with it. A packaged run must not compile, so it
        // reads the restored classes in the same directory.
        val root = layout.buildDirectory.dir("classes/java/main").get()
        val mainClasses =
            if (packagedServer.get()) files(root) else sourceSets.main.get().output.classesDirs
        val patterns = classes.map { "de/tum/cit/aet/hephaestus/$it.class" }
        val packages = patterns.map { it.substringBeforeLast('/') }.toSet()
        classDirectories.setFrom(mainClasses.asFileTree.matching { include(patterns) })
        // Local variables: the action may not capture the script, which the configuration cache
        // cannot store.
        val rootDirectory = root.asFile
        val counted = classDirectories
        doFirst {
            val found =
                counted.asFileTree.files
                    .map { it.parentFile.relativeTo(rootDirectory).invariantSeparatorsPath }
                    .toSet()
            require(found == packages) {
                "The floor must count exactly $packages, but it counts ${found.size} packages: ${found.sorted().take(5)}"
            }
        }
        violationRules {
            rule {
                limit {
                    counter = "BRANCH"
                    value = "COVEREDRATIO"
                    minimum = floor.toBigDecimal()
                }
            }
        }
    }

val joinedFloors =
    listOf(
        // When the Mentor's part reaches 0.73, give each part this floor below and delete this one.
        joinedCoverage(
            "splitHandlerCoverage",
            "0.73",
            listOf("mentor/handler/*", "reviews/handler/*"),
        ),
        joinedCoverage(
            "outlineConnectionCoverage",
            "0.70",
            listOf(
                "connections/provider/outline/*",
                "connections/provider/outline/client/*",
                "connections/provider/outline/connection/*",
                "connections/provider/outline/credential/*",
                "connections/provider/outline/webhook/*",
            ),
        ),
        joinedCoverage(
            "gitLabConnectionCoverage",
            "0.70",
            listOf(
                "connections/provider/gitlab/*",
                "connections/provider/gitlab/client/*",
                "connections/provider/gitlab/connection/*",
                "connections/provider/gitlab/credential/*",
                "connections/provider/gitlab/webhook/*",
            ),
        ),
        joinedCoverage(
            "webhookReceiverCoverage",
            "0.70",
            listOf("connections/webhook/*", "connections/inbox/ProviderEventReceiver*"),
        ),
    )

tasks.jacocoTestCoverageVerification {
    dependsOn(tasks.test, joinedFloors)
    violationRules {
        rule {
            element = "PACKAGE"
            includes =
                listOf(
                    "de.tum.cit.aet.hephaestus.work.outline.webhook",
                    "de.tum.cit.aet.hephaestus.connections.provider.outline.webhook",
                    "de.tum.cit.aet.hephaestus.agentruns.context",
                    "de.tum.cit.aet.hephaestus.mentor.context",
                    "de.tum.cit.aet.hephaestus.reviews.context",
                    "de.tum.cit.aet.hephaestus.work.context",
                    "de.tum.cit.aet.hephaestus.mentor.context.providers",
                )
            limit {
                counter = "BRANCH"
                value = "COVEREDRATIO"
                minimum = "0.70".toBigDecimal()
            }
        }
        // The floor of a whole package also counts the classes beside these.
        // This one names the classes that receive, parse or verify a delivery.
        rule {
            element = "CLASS"
            includes =
                listOf(
                    "de.tum.cit.aet.hephaestus.connections.provider.github.webhook.GitHubSubject*",
                    "de.tum.cit.aet.hephaestus.connections.provider.github.webhook.GitHubWebhook*",
                    "de.tum.cit.aet.hephaestus.connections.provider.gitlab.webhook.GitLabWebhookSignatureVerifier*",
                    "de.tum.cit.aet.hephaestus.connections.provider.gitlab.webhook.GitLabWebhookSecretToken*",
                    "de.tum.cit.aet.hephaestus.connections.provider.gitlab.webhook.GitLabSubject*",
                )
            limit {
                counter = "BRANCH"
                value = "COVEREDRATIO"
                minimum = "0.70".toBigDecimal()
            }
        }
        rule {
            element = "PACKAGE"
            includes =
                listOf(
                    "de.tum.cit.aet.hephaestus.mentor.slack.webhook",
                    "de.tum.cit.aet.hephaestus.connections.provider.slack.webhook",
                    "de.tum.cit.aet.hephaestus.work.evidence",
                )
            limit {
                counter = "BRANCH"
                value = "COVEREDRATIO"
                minimum = "0.60".toBigDecimal()
            }
        }
        mapOf(
                "reviews.review.admission" to "0.81",
                "reviews.review.admission.candidate" to "0.83",
                "mentor.feedback.text" to "0.85",
            )
            .forEach { (packageName, floor) ->
                rule {
                    element = "PACKAGE"
                    includes = listOf("de.tum.cit.aet.hephaestus.$packageName")
                    limit {
                        counter = "BRANCH"
                        value = "COVEREDRATIO"
                        minimum = floor.toBigDecimal()
                    }
                }
            }
    }
}

tasks.register("verification") {
    group = "verification"
    dependsOn(tasks.test, "architectureTest", tasks.jacocoTestCoverageVerification)
}

tasks.check { dependsOn("verification") }

tasks.bootJar { archiveBaseName.set("hephaestus-application") }

tasks.jar { enabled = false }

tasks.bootRun {
    args("--spring.profiles.active=${providers.gradleProperty("profiles").getOrElse("local")}")
    jvmArgs("-XX:+EnableDynamicAgentLoading", "--enable-native-access=ALL-UNNAMED")
}

pitest {
    pitestVersion.set(libs.versions.pitest.asProvider().get())
    junit5PluginVersion.set(libs.versions.pitest.junit5.get())
    threads.set(1)
    timeoutConstInMillis.set(30000)
    jvmArgs.set(listOf("-Xmx1g", "-XX:+EnableDynamicAgentLoading"))
    outputFormats.set(setOf("HTML", "XML"))
    timestampedReports.set(false)
    failWhenNoMutations.set(true)
    targetClasses.set(
        setOf(
            "de.tum.cit.aet.hephaestus.platform.security.ServerUrlValidator",
            "de.tum.cit.aet.hephaestus.platform.security.PrivateAddressGuard",
            "de.tum.cit.aet.hephaestus.platform.security.OutlineOriginPolicy",
            "de.tum.cit.aet.hephaestus.connections.connection.oauth.HmacOAuthStateService",
            "de.tum.cit.aet.hephaestus.accounts.auth.oauth.AdminBootstrapPolicy",
            "de.tum.cit.aet.hephaestus.accounts.auth.oauth.ReturnToValidator",
            "de.tum.cit.aet.hephaestus.accounts.auth.oauth.AuthIntentCookie",
            "de.tum.cit.aet.hephaestus.accounts.auth.oauth.CookieOAuth2AuthorizationRequestRepository",
            "de.tum.cit.aet.hephaestus.connections.connection.encryption.EncryptionContext",
            "de.tum.cit.aet.hephaestus.connections.provider.gitlab.webhook.GitLabWebhookSecretToken",
        )
    )
    targetTests.set(
        setOf(
            "de.tum.cit.aet.hephaestus.platform.security.ServerUrlValidatorTest",
            "de.tum.cit.aet.hephaestus.platform.security.PrivateAddressGuardTest",
            "de.tum.cit.aet.hephaestus.platform.security.OutlineOriginPolicyTest",
            "de.tum.cit.aet.hephaestus.connections.connection.oauth.HmacOAuthStateServiceTest",
            "de.tum.cit.aet.hephaestus.accounts.auth.oauth.AdminBootstrapPolicyTest",
            "de.tum.cit.aet.hephaestus.accounts.auth.oauth.ReturnToValidatorTest",
            "de.tum.cit.aet.hephaestus.accounts.auth.oauth.AuthIntentCookieTest",
            "de.tum.cit.aet.hephaestus.accounts.auth.oauth.CookieOAuth2AuthorizationRequestRepositoryTest",
            "de.tum.cit.aet.hephaestus.connections.connection.encryption.EncryptionContextTest",
            "de.tum.cit.aet.hephaestus.connections.provider.gitlab.webhook.GitLabWebhookSecretTokenTest",
        )
    )
}

val liquibaseTools = configurations.create("liquibaseTools")
val compiledMain =
    files(
        layout.buildDirectory.dir("classes/java/main"),
        layout.buildDirectory.dir("resources/main"),
    )

dependencies {
    add(
        liquibaseTools.name,
        libs.liquibase.core,
    )
    add(
        liquibaseTools.name,
        libs.liquibase.hibernate7,
    )
    add(liquibaseTools.name, libs.picocli)
}

val databaseHost = providers.environmentVariable("POSTGRES_HOST").orElse("localhost")
val databasePort =
    providers
        .gradleProperty("postgresPort")
        .orElse(providers.environmentVariable("POSTGRES_PORT"))
        .orElse("5432")
val databaseName = providers.environmentVariable("POSTGRES_DB").orElse("hephaestus")
val databaseUser = providers.environmentVariable("POSTGRES_USER").orElse("hephaestus_owner")
val databasePassword = providers.environmentVariable("SPRING_LIQUIBASE_PASSWORD")

for ((taskName, command) in
    mapOf("liquibaseUpdate" to "update", "liquibaseDiff" to "diff-changelog")) {
    tasks.register<JavaExec>(taskName) {
        group = "database"
        description = "Runs Liquibase $command against PostgreSQL."
        mainClass.set("liquibase.integration.commandline.LiquibaseCommandLine")
        javaLauncher.set(javaToolchains.launcherFor(java.toolchain))
        if (packagedServer.get()) {
            classpath =
                files(compiledMain, configurations.runtimeClasspath.get().files, liquibaseTools)
        } else {
            classpath =
                files(sourceSets.main.get().output, configurations.runtimeClasspath, liquibaseTools)
        }
        // A local variable: the action may not capture the script, which the configuration cache
        // cannot store.
        val password = databasePassword
        doFirst {
            environment(
                "LIQUIBASE_COMMAND_PASSWORD",
                password.orNull
                    ?: throw GradleException(
                        "Set SPRING_LIQUIBASE_PASSWORD to the password of the database migration role."
                    ),
            )
        }
        args(
            "--search-path=${file("src/main/resources")}",
            command,
            "--url=jdbc:postgresql://${databaseHost.get()}:${databasePort.get()}/${databaseName.get()}",
            "--username=${databaseUser.get()}",
        )
        if (command == "update") {
            args("--changelog-file=db/master.xml")
        } else {
            mustRunAfter("liquibaseUpdate")
            args(
                "--changelog-file=${layout.buildDirectory.file("changelog_new.xml").get().asFile}",
                "--reference-url=hibernate:spring:de.tum.cit.aet.hephaestus?dialect=org.hibernate.dialect.PostgreSQLDialect&hibernate.physical_naming_strategy=org.hibernate.boot.model.naming.CamelCaseToUnderscoresNamingStrategy&hibernate.implicit_naming_strategy=org.springframework.boot.hibernate.SpringImplicitNamingStrategy",
                // Hibernate cannot emit unmapped tables, partitions, or scalar-id foreign keys.
                // Pending contractions are listed in docs/contributor/database-migration.mdx.
                // event_publication is the JDBC registry.
                // card_command keeps the commands that people confirmed on a feedback card, for
                // their export and erasure. Only an earlier release wrote it.
                // INCLUDE columns are native index metadata; database contracts verify the covering
                // index. Partial successor uniqueness is also native;
                // ClientSessionMigratedSchemaTest
                // verifies it.
                // The mentor's partial uniques (uk_mentor_*) are native too; their integration
                // tests insert the duplicate that each one refuses.
                // review_history records when a review became context. review_person records who
                // holds a role in it. Neither table has an entity.
                // Work uses JDBC for artifact and artifact_dependency. The unique target indexes
                // cover pending subjects and accepted results. Hibernate cannot describe their predicates.
                // workspace_source_provider is the view that Connections offers to the SQL of
                // other modules.
                // active_connection_access lets Work lock the source of a repository answer.
                // repository_proof is the view of Work that says which proofs of repository access
                // count.
                // Workspaces offers workspace_standing and member_view to the SQL of other modules.
                // person_view, account_view, identity_provider_view and standing_link_view are the
                // views that Accounts offers to the SQL of other modules.
                // Delivery uses thread_actor_receipt for export and erasure.
                "--exclude-objects=view:workspace_source_provider,view:active_connection_access,view:repository_proof,view:workspace_standing,view:member_view,view:person_view,view:account_view,view:identity_provider_view,view:standing_link_view,view:thread_actor_receipt,table:shedlock,table:restore_barrier,table:review_history,table:review_person,table:artifact,table:artifact_dependency,index:uk_review_target_subject,index:uk_review_target_result,table:account_public_activity_hidden_by_default,table:event_publication,table:card_command,table:auth_rate_limit_bucket,table:auth_event_default,table:auth_event_p\\d+,foreignkey:sfk_.*,index:idx_activity_event_workspace_covering,index:uq_issued_jwt_live_successor,index:uk_mentor_request_review,index:uk_mentor_attempt_team_version",
            )
        }
    }
}

// Consumer jobs execute the package job's compiled test artifact; no compilation is scheduled.
if (packagedServer.get()) {
    tasks.withType<Test>().configureEach {
        testClassesDirs = files(layout.buildDirectory.dir("classes/java/test"))
        classpath =
            files(
                testClassesDirs,
                compiledMain,
                layout.buildDirectory.dir("resources/test"),
                configurations.testRuntimeClasspath.get().files,
            )
    }
    // The coverage floors read the restored main classes; the default source set output would
    // schedule compileJava.
    // The joined floors already read them, and only their own packages.
    tasks.withType<JacocoReportBase>().configureEach {
        if (joinedFloors.none { it.name == name }) {
            classDirectories.setFrom(layout.buildDirectory.dir("classes/java/main"))
        }
    }
}

// Mockito's inline maker rewrites the mocked class and each class above it, java.lang.Object
// included, and each rewrite stops all threads. So the mocks of this tier are subclasses
// (src/integrationTest). Without an agent, a test that selects the inline maker fails.
tasks.withType<Test>().configureEach {
    if (name != "integrationTest" && name !in integrationParts) return@configureEach
    classpath += files("src/integrationTest/resources")
    jvmArgs("-XX:-EnableDynamicAgentLoading")
}

// Separate reports let one invocation prove tier coverage and disjoint shards without overwriting
// results.
for ((taskName, tag) in testInventories) {
    tasks.register<Test>(taskName) {
        group = "verification"
        description = "Discovers ${tag.ifEmpty { "all non-live" }} tests without executing them."
        selectTestTier(tag)
        integrationInventories[taskName]?.let { (shard, part) ->
            selectIntegrationShard(shard, integrationPartition, part)
        }
        databaseInventories[taskName]?.let { selectDatabaseShard(it) }
    }
}
