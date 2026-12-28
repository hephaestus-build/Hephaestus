package de.tum.cit.aet.hephaestus.agentruns.practice.live;

import static de.tum.cit.aet.hephaestus.agentruns.practice.live.PracticeCriteriaCaseFixtures.FIXTURE_DIR;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.fail;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import de.tum.cit.aet.hephaestus.agentruns.practice.PracticeSandboxSpec;
import de.tum.cit.aet.hephaestus.agentruns.runtime.AgentResult;
import de.tum.cit.aet.hephaestus.agentruns.runtime.ProvenanceDigest;
import de.tum.cit.aet.hephaestus.agentruns.runtime.SandboxLayout;
import de.tum.cit.aet.hephaestus.agentruns.sandbox.spi.SandboxResult;
import de.tum.cit.aet.hephaestus.mentor.proxy.dto.AdmissionResponseDTO;
import de.tum.cit.aet.hephaestus.mentor.proxy.dto.PrivateProgressDTO;
import de.tum.cit.aet.hephaestus.reviews.proxy.dto.AdmissionRequestDTO;
import de.tum.cit.aet.hephaestus.reviews.proxy.dto.AdmittedProblemDTO;
import de.tum.cit.aet.hephaestus.reviews.proxy.dto.AdmittedResultDTO;
import de.tum.cit.aet.hephaestus.reviews.proxy.dto.PracticeStartRequestDTO;
import de.tum.cit.aet.hephaestus.reviews.proxy.dto.PracticeStartResponseDTO;
import de.tum.cit.aet.hephaestus.reviews.proxy.dto.ProjectedCitationDTO;
import de.tum.cit.aet.hephaestus.reviews.proxy.dto.ResultCheckResponseDTO;
import de.tum.cit.aet.hephaestus.reviews.runtime.PiResultParser;
import de.tum.cit.aet.hephaestus.reviews.spi.ClaimBasis;
import de.tum.cit.aet.hephaestus.reviews.spi.EvidenceCitation;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultCoverage;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.Severity;
import de.tum.cit.aet.hephaestus.testconfig.LiveLlmCredentials;
import de.tum.cit.aet.hephaestus.testconfig.LiveLlmTest;
import de.tum.cit.aet.hephaestus.testconfig.ServedModels;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.OptionalInt;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.CleanupMode;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

// Pi does not read OPENAI_BASE_URL; the harness must configure its provider extension explicitly.
@LiveLlmTest
@Tag("live")
@Slf4j
class PracticeRunnerLiveLlmTest {

    private static final JsonMapper MAPPER = JsonMapper.builder().build();

    @TempDir(cleanup = CleanupMode.ON_SUCCESS)
    Path workspace;

    private static final String PRACTICE = "avoids-insecure-defaults-and-over-broad-permissions";

    // Read once in configureLiveModel, so every case of this class sends the same settings.
    private static LiveModelSettings modelSettings = LiveModelSettings.DEFAULTS;

    @BeforeAll
    static void configureLiveModel() {
        // An invalid limit or model setting fails before the credentials or any model request.
        ProxyStandIn.requestLimit(System.getProperty(ProxyStandIn.REQUEST_LIMIT_PROPERTY));
        modelSettings = LiveModelSettings.fromSystemProperties();
        LiveRunnerWorkspace.requireImage();
    }

    @Test
    @Timeout(value = LiveRunnerWorkspace.TIMEOUT_SECONDS + 30, unit = TimeUnit.SECONDS)
    void flagsHardcodedSecret_inOneFileDiff() throws Exception {
        LiveLlmCredentials creds = LiveLlmCredentials.fromEnv();
        try (ProxyStandIn proxy = new ProxyStandIn(creds)) {
            runAndVerify(creds, proxy, null);
        }
    }

    @ParameterizedTest(name = CriteriaCaseSelection.NAME)
    @MethodSource(CriteriaCaseSelection.SOURCE)
    @Timeout(value = LiveRunnerWorkspace.TIMEOUT_SECONDS + 30, unit = TimeUnit.SECONDS)
    void shouldApplyCatalogueBoundaryWhenEvidenceMatchesCase(JsonNode scenario) throws Exception {
        LiveLlmCredentials creds = LiveLlmCredentials.fromEnv();
        try (ProxyStandIn proxy = new ProxyStandIn(creds)) {
            runAndVerify(creds, proxy, scenario);
        }
    }

    private void runAndVerify(LiveLlmCredentials creds, ProxyStandIn proxy, @Nullable JsonNode scenario)
            throws Exception {
        PracticeSandboxSpec spec = stageWorkspace(creds, scenario);
        int exitCode;
        try (var runner = LiveRunnerWorkspace.runner(workspace, spec, proxy.baseUrl(), "live-test-job-token")) {
            exitCode = LiveRunnerWorkspace.run(runner, null);
            // Printed before any assertion, so that a failed case names its model too.
            System.out.printf(
                    "[practice-live] %s: requested model=%s, served models=%s%n",
                    scenario == null ? PRACTICE : scenario.path("id").asString(), creds.model(), proxy.servedModels());
            // A refused model request fails the case even if the final result matches.
            proxy.assertRequestLimitNotSpent();
        }

        // The runner returns 0 on success, 1 on retry-budget exhaustion. Anything else (2 fatal,
        // 3 watchdog kill, 42 envelope mismatch) is a real bug.
        if (exitCode != 0 && exitCode != 1) {
            fail("pi-runner exited with unexpected code " + exitCode
                    + " (0=success, 1=retry-exhausted, 2=fatal, 3=watchdog, 42=envelope mismatch). "
                    + "See [practice-runner *] output above.");
        }

        // Parse via the real production parser. The parser tolerates fallback through review-state.json
        // and swallows malformed JSON — assertions below are what catches a real regression.
        SandboxResult sandboxResult = buildSandboxResult(exitCode);
        AgentResult result = new PiResultParser(MAPPER, new SimpleMeterRegistry()).parse(sandboxResult);

        assertThat(exitCode).as("the review completed within its budget").isZero();
        assertThat(result.success()).isTrue();

        String rawOutput = (String) result.output().get("rawOutput");
        assertThat(rawOutput)
                .as("result.json (or review-state.json fallback) yielded a parsed payload")
                .isNotNull();

        JsonNode parsed = MAPPER.readTree(rawOutput);
        assertThat(parsed.path("contractVersion").asInt())
                .as("result.json is the admission body")
                .isEqualTo(SandboxLayout.PRACTICE_CONTRACT_VERSION);
        JsonNode practiceResults = parsed.path("results");
        assertThat(practiceResults.isArray()).as("results must be a JSON array").isTrue();

        Map<String, String> expected = new LinkedHashMap<>();
        if (scenario == null) {
            expected.put(PRACTICE, "NOT_MET");
        } else {
            scenario.path("expected")
                    .properties()
                    .forEach(entry ->
                            expected.put(entry.getKey(), entry.getValue().asString()));
        }
        Map<String, String> expectedSeverity = new LinkedHashMap<>();
        if (scenario != null) {
            scenario.path("expectedSeverity")
                    .properties()
                    .forEach(entry -> expectedSeverity.put(
                            entry.getKey(), entry.getValue().asString()));
        }
        Map<String, String> actual = new LinkedHashMap<>();
        for (var entry : parsed.path("nonResults")) {
            assertThat(entry.path("reason").asString()).isEqualTo("LINKED_WORK_NOT_ACCESSIBLE");
            assertThat(actual.put(
                            entry.path("practiceSlug").asString(),
                            entry.path("reason").asString()))
                    .as("one answer per practice")
                    .isNull();
        }
        Map<String, String> actualSeverity = new LinkedHashMap<>();
        for (JsonNode entry : practiceResults) {
            String slug = entry.path("practiceSlug").asString();
            JsonNode candidate = entry.path("candidate");
            assertThat(actual.put(slug, candidate.path("outcome").asString()))
                    .as("one result per practice")
                    .isNull();
            String severity = ProxyStandIn.storedSeverity(candidate);
            if (expectedSeverity.containsKey(slug)) {
                actualSeverity.put(slug, String.valueOf(severity));
            }
            if ("NOT_MET".equals(candidate.path("outcome").asString())) {
                assertThat(severity).isIn("CRITICAL", "MAJOR", "MINOR", "TRIVIAL");
                assertThat(candidate.path("problems"))
                        .as("a negative locates its problems")
                        .isNotEmpty();
            } else {
                assertThat(candidate.has("severity")).isFalse();
                assertThat(candidate.has("problems")).isFalse();
            }
            assertThat(candidate.has("confidence")).isFalse();
            assertThat(candidate.path("citations").isArray()).isTrue();
        }
        String releaseFile = System.getenv("RELEASE_FEEDBACK_EVAL_OCCASIONS");
        if (releaseFile != null && scenario != null) {
            Path path = Path.of(releaseFile);
            var evidence = (ObjectNode) MAPPER.readTree(Files.readAllBytes(path));
            var rows = (ArrayNode) evidence.path("cases");
            var row = rows.addObject().put("id", scenario.path("id").asString());
            if (result.usage() != null && result.usage().model() != null)
                row.put("runnerModel", result.usage().model());
            row.set("servedModels", MAPPER.valueToTree(proxy.servedModels()));
            row.set("results", MAPPER.valueToTree(practiceResults));
            row.set("actual", MAPPER.valueToTree(actual));
            row.set("actualSeverity", MAPPER.valueToTree(actualSeverity));
            Files.writeString(path, MAPPER.writerWithDefaultPrettyPrinter().writeValueAsString(evidence));
        }
        assertThat(actual)
                .as(
                        "%s: %s",
                        scenario == null
                                ? "hardcoded secret"
                                : scenario.path("id").asString(),
                        rawOutput)
                .isEqualTo(expected);
        assertThat(actualSeverity)
                .as(
                        "severity in %s: %s",
                        scenario == null
                                ? "hardcoded secret"
                                : scenario.path("id").asString(),
                        rawOutput)
                .isEqualTo(expectedSeverity);

        // Usage diagnostics — surfaces token totals to the console so flakes show whether the call
        // even reached the LLM. Not asserted as the watchdog branch may leave usage=0.
        AgentResult.LlmUsage usage = result.usage();
        if (usage != null) {
            System.out.printf(
                    "[practice-live] usage: model=%s, input=%s, output=%s, totalCalls=%d, cost=$%s%n",
                    usage.model(), usage.inputTokens(), usage.outputTokens(), usage.totalCalls(), usage.costUsd());
        }
        System.out.printf("[practice-live] %d practiceResult(s)%n", practiceResults.size());
    }

    private PracticeSandboxSpec stageWorkspace(LiveLlmCredentials creds, @Nullable JsonNode scenario) throws Exception {
        System.out.printf("[practice-live] model settings: %s%n", modelSettings);
        PracticeSandboxSpec spec = LiveRunnerWorkspace.adapter()
                .buildSandboxSpec(LiveRunnerWorkspace.request(creds.model(), "live-test-job-token", modelSettings));
        LiveRunnerWorkspace.stageSpec(workspace, spec.inputFiles());
        String kind = "scm.pull_request";
        Map<String, JsonNode> definitions;
        if (scenario == null) {
            LiveRunnerWorkspace.stageLoginChange(workspace);
            definitions = Map.of(
                    PRACTICE,
                    LiveRunnerWorkspace.stagePractice(
                            workspace,
                            PRACTICE,
                            "Hardcoded Secrets",
                            Files.readString(FIXTURE_DIR.resolve("practices/" + PRACTICE + ".md")),
                            1L));
            LiveRunnerWorkspace.stageTask(
                    workspace,
                    "Review merge request #1 in test/fixture against " + PRACTICE + ". Follow "
                            + SandboxLayout.ORCHESTRATOR_PATH + ".",
                    UUID.randomUUID(),
                    UUID.randomUUID(),
                    0,
                    1L);
        } else {
            definitions = PracticeCriteriaCaseFixtures.stage(workspace, scenario);
            if (scenario.path("workType").asString().equals("issue")) kind = "scm.issue";
        }
        LiveRunnerWorkspace.stageFixtureInputs(workspace, kind, definitions);
        return spec;
    }

    /**
     * Build a {@link SandboxResult} from the on-disk {@code out/} directory, as a review sandbox
     * uploads it, so the production parser gets the exact map shape it expects.
     */
    private SandboxResult buildSandboxResult(int exitCode) throws IOException {
        Map<String, byte[]> outputFiles = new LinkedHashMap<>();
        Path outputDir = workspace.resolve("out");
        if (Files.isDirectory(outputDir)) {
            try (DirectoryStream<Path> stream = Files.newDirectoryStream(outputDir)) {
                for (Path entry : stream) {
                    if (Files.isRegularFile(entry)) {
                        outputFiles.put(entry.getFileName().toString(), Files.readAllBytes(entry));
                    }
                }
            }
        }
        return new SandboxResult(exitCode, outputFiles, "", false, Duration.ZERO);
    }

    /**
     * Stands in for the server's LLM proxy on one base URL, as production does: model calls are forwarded to
     * the live endpoint with its key, and the result admission the runner posts after measuring admits
     * every result it carries.
     */
    static final class ProxyStandIn implements AutoCloseable {
        /**
         * The whole wait for forwarding work and the upstream client. Their own close() waits for every
         * unfinished response stream, so a stalled upstream would hold a runner assertion in cleanup until
         * the JUnit timeout replaces it.
         */
        private static final Duration CLOSE_TIMEOUT = Duration.ofSeconds(5);

        /**
         * The most upstream model requests one stand-in sends. Absent means no limit. A sent request keeps its slot
         * whatever its outcome, so an error, a dropped connection, a retry or a cancelled call cannot buy another.
         */
        static final String REQUEST_LIMIT_PROPERTY = "hephaestus.live.criteriaRequestLimit";

        /** What a request past the limit receives instead of a model answer: a client error a client does not retry. */
        private static final byte[] REQUEST_LIMIT_SPENT = ("{\"error\":{\"type\":\"request_budget_exhausted\","
                        + "\"message\":\"This live measurement has sent every model request its request limit allows.\"}}")
                .getBytes(StandardCharsets.UTF_8);

        private final OptionalInt requestLimit;
        private final HttpServer server;
        private final ExecutorService executor;
        private final HttpClient client;
        private final Object lifecycle = new Object();
        // Guarded by lifecycle, so close() cannot miss a forwarding that registers concurrently.
        private final Set<Forwarding> active = new HashSet<>();
        private boolean closed;
        // Guarded by lifecycle. Never decremented: a slot stays spent once its request may be sent.
        private int sentRequests;
        // Guarded by lifecycle. Any refusal fails the measurement, whatever result the run then writes.
        private int refusedRequests;

        private final ServedModels servedModels = new ServedModels();

        /** What the runner staged. It seals with no results, as it does with the server. */
        private final List<JsonNode> staged = new ArrayList<>();

        ProxyStandIn(LiveLlmCredentials creds) throws IOException {
            // Read before the client and the listener exist, so an invalid limit starts nothing.
            requestLimit = requestLimit(System.getProperty(REQUEST_LIMIT_PROPERTY));
            client = HttpClient.newHttpClient();
            server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
            server.createContext(
                    "/start-practice",
                    exchange -> respond(exchange, start(MAPPER.readTree(exchange.getRequestBody()))));
            // Admission is the server's: the stand-in finds nothing to correct, so the runner keeps each result.
            server.createContext(
                    "/check-result",
                    exchange -> respond(exchange, nothingToCorrect(MAPPER.readTree(exchange.getRequestBody()))));
            server.createContext("/stage-result", exchange -> {
                byte[] sent = exchange.getRequestBody().readAllBytes();
                ObjectNode receipt;
                synchronized (staged) {
                    receipt = stage(MAPPER.readTree(sent), sent, staged);
                }
                respond(exchange, receipt);
            });
            server.createContext("/admit-results", exchange -> {
                ObjectNode answer;
                synchronized (staged) {
                    answer = admit(sealed(MAPPER.readTree(exchange.getRequestBody()), staged));
                }
                respond(exchange, answer);
            });
            // LiveRunnerWorkspace.request sets the runner's protocol: chat completions.
            server.createContext("/chat/completions", exchange -> forward(exchange, creds));
            server.createContext("/", ProxyStandIn::refuseUnknownRoute);
            executor = Executors.newVirtualThreadPerTaskExecutor();
            server.setExecutor(executor);
            server.start();
        }

        String baseUrl() {
            return "http://127.0.0.1:" + server.getAddress().getPort();
        }

        /** The models that the upstream's answers name, sorted; empty when an answer named none. */
        List<String> servedModels() {
            return servedModels.names();
        }

        /** The request limit named by {@code value}, a positive {@code int}; absent when the value is. */
        static OptionalInt requestLimit(@Nullable String value) {
            return LiveProperty.positiveInt(REQUEST_LIMIT_PROPERTY, value);
        }

        /**
         * Fails when the request limit refused any model request. A refused request means the run did not get the
         * model calls it asked for, so a result it wrote anyway does not count as a measurement.
         */
        void assertRequestLimitNotSpent() {
            int sent;
            int refused;
            synchronized (lifecycle) {
                sent = sentRequests;
                refused = refusedRequests;
            }
            assertThat(refused)
                    .as(
                            "model requests refused after the request limit of %s was spent (%d sent)",
                            requestLimit.isPresent() ? String.valueOf(requestLimit.getAsInt()) : "none", sent)
                    .isZero();
        }

        /** A gateway route that the runner calls and this stand-in does not serve fails by name, not upstream. */
        private static void refuseUnknownRoute(HttpExchange exchange) throws IOException {
            try (exchange) {
                exchange.getRequestBody().readAllBytes();
                String route = exchange.getRequestURI().getPath();
                byte[] body = MAPPER.writeValueAsBytes(
                        MAPPER.createObjectNode().put("error", "The live stand-in serves no route " + route));
                exchange.getResponseHeaders().set("content-type", "application/json");
                exchange.sendResponseHeaders(404, body.length);
                exchange.getResponseBody().write(body);
            }
        }

        private static void respond(HttpExchange exchange, ObjectNode answer) throws IOException {
            byte[] body = MAPPER.writeValueAsBytes(answer);
            exchange.getResponseHeaders().set("content-type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            try (var out = exchange.getResponseBody()) {
                out.write(body);
            }
        }

        /** Keeps one practice's staged request and answers the receipt the runner checks: its slug and a digest. */
        static ObjectNode stage(JsonNode request, byte[] sent, List<JsonNode> staged) {
            staged.add(request);
            JsonNode entries = request.path("results").isEmpty() ? request.path("nonResults") : request.path("results");
            var receipt = MAPPER.createObjectNode();
            receipt.put("practiceSlug", entries.path(0).path("practiceSlug").asString());
            try {
                receipt.put(
                        "digest",
                        HexFormat.of()
                                .formatHex(MessageDigest.getInstance("SHA-256").digest(sent)));
            } catch (NoSuchAlgorithmException e) {
                throw new IllegalStateException(e);
            }
            return receipt;
        }

        /** The seal names no results: it stands for every staged practice, as the server reads it. */
        static JsonNode sealed(JsonNode seal, List<JsonNode> staged) {
            var request = (ObjectNode) seal.deepCopy();
            var results = request.putArray("results");
            var nonResults = request.putArray("nonResults");
            for (JsonNode practice : staged) {
                practice.path("results").forEach(results::add);
                practice.path("nonResults").forEach(nonResults::add);
            }
            return request;
        }

        /** Admission's check of one result: the stand-in finds nothing to correct. */
        private static ObjectNode nothingToCorrect(JsonNode request) {
            var checked = MAPPER.treeToValue(request, AdmissionRequestDTO.class);
            return MAPPER.valueToTree(
                    new ResultCheckResponseDTO(checked.results().getFirst().practiceSlug(), false, List.of()));
        }

        /** Every practice starts current: the fixture's sources never move and no other review takes it over. */
        private static ObjectNode start(JsonNode request) {
            var start = MAPPER.treeToValue(request, PracticeStartRequestDTO.class);
            return MAPPER.valueToTree(new PracticeStartResponseDTO(start.practiceSlug(), true));
        }

        /**
         * Every candidate admitted as sent, projected as the server answers it: the result and each of its problems
         * under the ids the server assigns, every citation indexed, nothing withheld and no line anchorable.
         */
        static ObjectNode admit(JsonNode request) {
            var submitted = MAPPER.treeToValue(request, AdmissionRequestDTO.class);
            var rows = new ArrayList<AdmittedResultDTO>();
            for (var entry : submitted.results()) {
                JsonNode candidate = entry.candidate();
                UUID resultId = UUID.randomUUID();
                var problems = new ArrayList<AdmittedProblemDTO>();
                for (JsonNode problem : candidate.path("problems")) {
                    problems.add(new AdmittedProblemDTO(
                            UUID.randomUUID(),
                            Severity.valueOf(problem.path("severity").asString()),
                            problem.path("summary").asString(),
                            resultId,
                            problems.size(),
                            null,
                            problem.path("explanation").asString(),
                            projected(problem.path("citations")),
                            MAPPER.treeToValue(problem.path("basis"), ClaimBasis.class),
                            problem.has("nextStep") ? problem.path("nextStep").asString() : null,
                            false,
                            null));
                }
                ObjectNode evidence = (ObjectNode) candidate.path("evidence").deepCopy();
                evidence.set("citations", MAPPER.valueToTree(projected(candidate.path("citations"))));
                rows.add(new AdmittedResultDTO(
                        entry.practiceSlug(),
                        entry.itemId(),
                        resultId,
                        ResultOutcome.valueOf(outcomeOf(candidate)),
                        candidate.path("summary").asString(),
                        candidate.path("explanation").asString(),
                        evidence,
                        candidate.has("example") ? candidate.get("example") : null,
                        MAPPER.treeToValue(candidate.path("coverage"), ResultCoverage.class),
                        problems,
                        false,
                        false));
            }
            return MAPPER.valueToTree(new AdmissionResponseDTO(
                    AdmissionResponseDTO.CONTRACT_VERSION,
                    submitted.reviewId(),
                    submitted.jobId(),
                    submitted.attempt(),
                    ProvenanceDigest.sha256Hex(MAPPER.writeValueAsBytes(request)),
                    rows,
                    List.of(),
                    null,
                    null,
                    null,
                    false,
                    new PrivateProgressDTO(List.of(), 0, 0)));
        }

        private static String outcomeOf(JsonNode candidate) {
            JsonNode outcome = candidate.path("outcome");
            if (!outcome.isString()) {
                throw new IllegalArgumentException("An admitted result needs a string outcome");
            }
            return ResultOutcome.valueOf(outcome.asString()).name();
        }

        static @Nullable String storedSeverity(JsonNode candidate) {
            Severity worst = null;
            for (JsonNode problem : candidate.path("problems")) {
                Severity severity = Severity.valueOf(problem.path("severity").asString());
                if (worst == null || severity.rank() < worst.rank()) worst = severity;
            }
            return worst == null ? null : worst.name();
        }

        private static List<ProjectedCitationDTO> projected(JsonNode citations) {
            var projected = new ArrayList<ProjectedCitationDTO>();
            for (JsonNode value : citations) {
                var citation = MAPPER.treeToValue(value, EvidenceCitation.class);
                projected.add(new ProjectedCitationDTO(
                        citation.sourceKind().value(),
                        citation.sourcePath(),
                        citation.path(),
                        citation.side(),
                        citation.commit(),
                        citation.startLine(),
                        citation.endLine(),
                        citation.quote(),
                        citation.verification(),
                        projected.size(),
                        false));
            }
            return List.copyOf(projected);
        }

        private void forward(HttpExchange exchange, LiveLlmCredentials creds) throws IOException {
            Forwarding forwarding = new Forwarding();
            if (!register(forwarding)) {
                exchange.close();
                return;
            }
            int requestId = System.identityHashCode(exchange);
            long started = System.nanoTime();
            log.info("Live upstream request {} started", requestId);
            try (exchange) {
                byte[] body = exchange.getRequestBody().readAllBytes();
                // The slot is taken once the whole request is here and just before the one upstream send.
                Admission admission = reserve();
                if (admission == Admission.CLOSED) {
                    return;
                }
                if (admission == Admission.REFUSED) {
                    log.info("Live upstream request {} refused: the request limit is spent", requestId);
                    exchange.getResponseHeaders().set("content-type", "application/json");
                    exchange.sendResponseHeaders(400, REQUEST_LIMIT_SPENT.length);
                    try (var out = exchange.getResponseBody()) {
                        out.write(REQUEST_LIMIT_SPENT);
                    }
                    return;
                }
                HttpRequest request = HttpRequest.newBuilder(creds.chatCompletions())
                        .header("authorization", "Bearer " + creds.apiKey())
                        .header("content-type", "application/json")
                        .method(exchange.getRequestMethod(), HttpRequest.BodyPublishers.ofByteArray(body))
                        .build();
                try {
                    HttpResponse<InputStream> response =
                            client.send(request, HttpResponse.BodyHandlers.ofInputStream());
                    log.info(
                            "Live upstream request {} headers: status={}, elapsedMs={}",
                            requestId,
                            response.statusCode(),
                            TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started));
                    try (InputStream upstream = response.body()) {
                        if (!attach(forwarding, upstream)) {
                            // close() took its snapshot before this stream arrived.
                            return;
                        }
                        response.headers()
                                .firstValue("content-type")
                                .ifPresent(type -> exchange.getResponseHeaders().set("content-type", type));
                        // Forward the response with chunked transfer encoding.
                        exchange.sendResponseHeaders(response.statusCode(), 0);
                        // An error is no answer, so it misses no model.
                        ServedModels.@Nullable Answer answer = response.statusCode() / 100 == 2
                                ? servedModels.answer(response.headers()
                                        .firstValue("content-type")
                                        .orElse("")
                                        .toLowerCase(Locale.ROOT)
                                        .startsWith("text/event-stream"))
                                : null;
                        try (var out = exchange.getResponseBody()) {
                            stream(upstream, out, answer);
                        }
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    exchange.sendResponseHeaders(502, -1);
                }
            } finally {
                log.info(
                        "Live upstream request {} ended: elapsedMs={}",
                        requestId,
                        TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started));
                synchronized (lifecycle) {
                    active.remove(forwarding);
                }
            }
        }

        /**
         * Passes each upstream read on at once. Since JDK 23 the server buffers the headers of a chunked response
         * with its body until a flush (JDK-6968351, release note JDK-8331847), and {@code transferTo} never flushes,
         * so a streamed model answer would reach the runner only when the upstream ends. {@code answer} reads each part
         * first, so the model is known when the runner has its answer.
         */
        private static void stream(InputStream upstream, OutputStream out, ServedModels.@Nullable Answer answer)
                throws IOException {
            out.flush();
            byte[] buffer = new byte[8192];
            for (int read = upstream.read(buffer); read != -1; read = upstream.read(buffer)) {
                if (answer != null) answer.accept(buffer, read);
                out.write(buffer, 0, read);
                out.flush();
            }
            if (answer != null) answer.end();
        }

        private boolean register(Forwarding forwarding) {
            synchronized (lifecycle) {
                return !closed && active.add(forwarding);
            }
        }

        /** Takes a slot for one upstream send. Nothing ever returns it. */
        private Admission reserve() {
            synchronized (lifecycle) {
                if (closed) {
                    return Admission.CLOSED;
                }
                if (requestLimit.isPresent() && sentRequests >= requestLimit.getAsInt()) {
                    refusedRequests++;
                    return Admission.REFUSED;
                }
                sentRequests++;
                return Admission.SEND;
            }
        }

        private boolean attach(Forwarding forwarding, InputStream upstream) {
            synchronized (lifecycle) {
                if (closed) {
                    return false;
                }
                forwarding.upstream = upstream;
                return true;
            }
        }

        /**
         * Stops forwarding within {@link #CLOSE_TIMEOUT}. Every cancellation stage runs even when an earlier one
         * fails, and blocking work stays outside the lifecycle lock. A resource that has not terminated by the
         * deadline fails the close; under try-with-resources an earlier assertion stays primary.
         */
        @Override
        public void close() {
            List<InputStream> streams = new ArrayList<>();
            synchronized (lifecycle) {
                if (closed) {
                    return;
                }
                closed = true;
                for (Forwarding forwarding : active) {
                    if (forwarding.upstream != null) {
                        streams.add(forwarding.upstream);
                    }
                }
            }
            long deadline = System.nanoTime() + CLOSE_TIMEOUT.toNanos();
            List<Exception> failures = new ArrayList<>();
            try {
                // Stop closes connections; the handler alone closes each response body and exchange.
                server.stop(0);
            } catch (RuntimeException e) {
                failures.add(e);
            }
            try {
                executor.shutdownNow();
            } catch (RuntimeException e) {
                failures.add(e);
            }
            for (InputStream stream : streams) {
                try {
                    stream.close();
                } catch (IOException | RuntimeException e) {
                    failures.add(e);
                }
            }
            try {
                client.shutdownNow();
            } catch (RuntimeException e) {
                failures.add(e);
            }
            try {
                if (!executor.awaitTermination(remaining(deadline).toNanos(), TimeUnit.NANOSECONDS)) {
                    failures.add(new IllegalStateException("forwarding work did not stop within " + CLOSE_TIMEOUT));
                }
                if (!client.awaitTermination(remaining(deadline))) {
                    failures.add(new IllegalStateException("the upstream client did not stop within " + CLOSE_TIMEOUT));
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                failures.add(e);
            }
            if (!failures.isEmpty()) {
                IllegalStateException failure = new IllegalStateException("The proxy stand-in did not shut down");
                failures.forEach(failure::addSuppressed);
                throw failure;
            }
        }

        private static Duration remaining(long deadline) {
            return Duration.ofNanos(Math.max(0, deadline - System.nanoTime()));
        }

        private enum Admission {
            SEND,
            REFUSED,
            CLOSED
        }

        /** Once the upstream answers, the response stream transferred by one forwarding handler. */
        private static final class Forwarding {
            // Guarded by the stand-in's lifecycle lock.
            private @Nullable InputStream upstream;
        }
    }
}
