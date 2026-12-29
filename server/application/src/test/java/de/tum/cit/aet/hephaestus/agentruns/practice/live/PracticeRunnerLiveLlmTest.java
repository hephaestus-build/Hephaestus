package de.tum.cit.aet.hephaestus.agentruns.practice.live;

import static de.tum.cit.aet.hephaestus.agentruns.practice.live.PracticeCriteriaCaseFixtures.FIXTURE_DIR;
import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import de.tum.cit.aet.hephaestus.agentruns.practice.PracticeSandboxSpec;
import de.tum.cit.aet.hephaestus.agentruns.runtime.SandboxLayout;
import de.tum.cit.aet.hephaestus.testconfig.LiveLlmCredentials;
import de.tum.cit.aet.hephaestus.testconfig.LiveLlmTest;
import de.tum.cit.aet.hephaestus.testconfig.ServedModels;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.OptionalInt;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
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
        proxy.workspace(workspace);
        int exitCode;
        try (var runner = LiveRunnerWorkspace.runner(workspace, spec, proxy.baseUrl(), "live-test-job-token")) {
            exitCode = LiveRunnerWorkspace.run(runner, null);
            // Printed before any assertion, so that a failed case names its model and its answers too.
            System.out.printf(
                    "[practice-live] %s: requested model=%s, served models=%s, answers=%s%n",
                    scenario == null ? PRACTICE : scenario.path("id").asString(),
                    creds.model(),
                    proxy.servedModels(),
                    proxy.results());
            // A refused model request fails the case even if the final result matches.
            proxy.assertRequestLimitNotSpent();
        }

        assertThat(exitCode).as("the review completed within its budget").isZero();
        JsonNode practiceResults = proxy.results();
        String rawOutput = MAPPER.writeValueAsString(practiceResults);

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
        Map<String, String> actualSeverity = new LinkedHashMap<>();
        for (var entry : practiceResults.properties()) {
            String slug = entry.getKey();
            var end = entry.getValue();
            if (end.hasNonNull("failedStepId")) {
                String reason = Objects.requireNonNull(
                        proxy.failures.get(end.path("failedStepId").asString()));
                actual.put(slug, reason.equals("NO_ACCESS") ? "LINKED_WORK_NOT_ACCESSIBLE" : reason);
                continue;
            }
            assertThat(end.path("results")).as("one result for each practice").hasSize(1);
            JsonNode candidate = end.path("results").path(0);
            actual.put(slug, candidate.path("outcome").asString());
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
        }
        String releaseFile = System.getenv("RELEASE_FEEDBACK_EVAL_OCCASIONS");
        if (releaseFile != null && scenario != null) {
            Path path = Path.of(releaseFile);
            var evidence = (ObjectNode) MAPPER.readTree(Files.readAllBytes(path));
            var rows = (ArrayNode) evidence.path("cases");
            var row = rows.addObject().put("id", scenario.path("id").asString());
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

        System.out.printf("[practice-live] %d practices returned an answer%n", practiceResults.size());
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
        } else {
            definitions = PracticeCriteriaCaseFixtures.stage(workspace, scenario);
            if (scenario.path("workType").asString().equals("issue")) kind = "scm.issue";
        }
        LiveRunnerWorkspace.stageFixtureInputs(workspace, kind, definitions);
        return spec;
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

        private static final String REVIEW = "/internal/agent/runs/live-review/review";
        private final Map<String, String> failures = new ConcurrentHashMap<>();
        private final Map<String, JsonNode> saved = new ConcurrentHashMap<>();
        private @Nullable Path workspace;

        void workspace(Path folder) {
            workspace = folder;
        }

        JsonNode results() {
            return MAPPER.valueToTree(saved);
        }

        ProxyStandIn(LiveLlmCredentials creds) throws IOException {
            // Read before the client and the listener exist, so an invalid limit starts nothing.
            requestLimit = requestLimit(System.getProperty(REQUEST_LIMIT_PROPERTY));
            client = HttpClient.newHttpClient();
            server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
            server.createContext(REVIEW + "/calls", exchange -> {
                if (exchange.getRequestMethod().equals("POST"))
                    respond(
                            exchange,
                            MAPPER.createObjectNode()
                                    .put("id", UUID.randomUUID().toString()));
                else if (exchange.getRequestURI().getPath().matches(".*/calls/[^/]+")) {
                    var end = MAPPER.readTree(exchange.getRequestBody().readAllBytes());
                    if (end.has("answer")) {
                        var stored = MAPPER.createObjectNode()
                                .put("tokens", end.path("tokens").asInt(0));
                        stored.set("value", end.get("answer"));
                        if (end.has("facts")) stored.set("facts", end.get("facts"));
                        if (end.has("did")) stored.set("did", end.get("did"));
                        respond(exchange, stored);
                    } else {
                        String path = exchange.getRequestURI().getPath();
                        failures.put(
                                path.substring(path.lastIndexOf('/') + 1),
                                end.path("failure").path("reason").asString());
                        empty(exchange);
                    }
                } else empty(exchange);
            });
            server.createContext(
                    REVIEW + "/evidence",
                    exchange -> respond(
                            exchange,
                            evidence(MAPPER.readTree(exchange.getRequestBody().readAllBytes())
                                    .path("values"))));
            server.createContext(REVIEW + "/results/", exchange -> {
                var route = exchange.getRequestURI().getPath();
                saved.put(
                        route.substring(route.lastIndexOf('/') + 1),
                        MAPPER.readTree(exchange.getRequestBody().readAllBytes()));
                empty(exchange);
            });
            server.createContext(REVIEW + "/end", ProxyStandIn::empty);
            server.createContext("/internal/llm/chat/completions", exchange -> forward(exchange, creds));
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

        private static void respond(HttpExchange exchange, JsonNode answer) throws IOException {
            byte[] body = MAPPER.writeValueAsBytes(answer);
            exchange.getResponseHeaders().set("content-type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            try (var out = exchange.getResponseBody()) {
                out.write(body);
            }
        }

        private static void empty(HttpExchange exchange) throws IOException {
            try (exchange) {
                exchange.getRequestBody().readAllBytes();
                exchange.sendResponseHeaders(204, -1);
            }
        }

        private ArrayNode evidence(JsonNode values) throws IOException {
            var places = MAPPER.createArrayNode();
            Path folder = workspace;
            if (folder == null) return places;
            var manifest = MAPPER.readTree(folder.resolve(SandboxLayout.MANIFEST_PATH));
            for (var value : values) {
                var place = places.addObject();
                String path = value.path("path").asString();
                String quote = value.path("quote").asString();
                boolean located = false;
                for (var text : manifest.path("citableTexts")) {
                    if (!path.equals(text.path("path").asString())) continue;
                    Path file =
                            folder.resolve(text.path("stagedPath").asString()).normalize();
                    if (!file.startsWith(folder) || !Files.isRegularFile(file)) continue;
                    String contents = Files.readString(file);
                    int start = contents.indexOf(quote);
                    if (start < 0) continue;
                    int line = 1
                            + (int) contents.substring(0, start)
                                    .chars()
                                    .filter(c -> c == '\n')
                                    .count();
                    int last = line + (int) quote.chars().filter(c -> c == '\n').count();
                    var found = place.putObject("place")
                            .put("path", path)
                            .put("quote", quote)
                            .put("line", line)
                            .put("endLine", last)
                            .put("source", text.path("source").asString());
                    if (value.path("removed").asBoolean()) found.put("removed", true);
                    located = true;
                    break;
                }
                if (!located) place.put("refused", "Quote an exact place in the captured work.");
            }
            return places;
        }

        static @Nullable String storedSeverity(JsonNode result) {
            return result.path("problems").path(0).path("severity").asString(null);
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
