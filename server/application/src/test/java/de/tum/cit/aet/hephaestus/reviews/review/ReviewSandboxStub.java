package de.tum.cit.aet.hephaestus.reviews.review;

import static org.awaitility.Awaitility.await;

import de.tum.cit.aet.hephaestus.agentruns.practice.ReviewEngineBuild;
import de.tum.cit.aet.hephaestus.agentruns.runtime.SandboxLayout;
import de.tum.cit.aet.hephaestus.agentruns.sandbox.claim.SandboxClaims;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.zip.GZIPInputStream;
import org.apache.commons.compress.archivers.tar.TarArchiveEntry;
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream;
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * A review's sandbox, as its driver and a stub of the Pi runner would act. It is the claims API that the server
 * requests sandboxes through, so it holds each sandbox's token and gateway; {@link #drive} then pulls each sandbox's run
 * and measures it over HTTP, as the container does: it reads its workspace from the gateway, starts each assigned
 * practice, asks the review model once through the proxy, stages a result for each practice that started, seals them,
 * uploads its output, and ends its run. Only the model's judgement is a stub: each started practice is MET, citing the
 * pull request's title, or the first element of a board unless a test names the lines ({@link #citeBoardLines}). In
 * a scan, {@link #judgeFiles} decides each file for each practice, and the sandbox pulls each file's run in turn.
 */
final class ReviewSandboxStub implements SandboxClaims {

    /** What the runner did, in order; a test reads it to see what reached the gateway. */
    record Call(String path, int status, String body) {}

    /**
     * The model's judgement of one file, or of the repository, for one practice: met, not met with one problem, or
     * could not determine with one open question. Each cites the first line of the judged text in {@code source}.
     */
    record Judgement(String outcome, @Nullable String problem, String source) {
        static Judgement met() {
            return new Judgement("MET", null, TREE);
        }

        static Judgement notMet(String problem) {
            return new Judgement("NOT_MET", problem, TREE);
        }

        static Judgement couldNotDetermine(String question) {
            return new Judgement("COULD_NOT_DETERMINE", question, TREE);
        }

        /** Not met, with its problem cited in {@code source}, which the practice may not have read. */
        static Judgement notMetCiting(String problem, String source) {
            return new Judgement("NOT_MET", problem, source);
        }
    }

    /** A file that a scan's sandbox judged for a practice. */
    record Judged(String practiceSlug, String path) {}

    private static final String TREE = "scm.repository.tree";
    /** The source whose text is the whole work: a captured board. */
    private static final String SNAPSHOT_ELEMENTS = "design.work.elements";

    private final ObjectMapper mapper;
    private final HttpClient http =
            HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();

    private volatile @Nullable String words;

    final List<Call> calls = new CopyOnWriteArrayList<>();
    private final Map<String, Claim> claims = new ConcurrentHashMap<>();
    private final Set<String> measured = ConcurrentHashMap.newKeySet();
    /** The review that each sandbox measured, by its claim's name. */
    private final Map<String, String> served = new ConcurrentHashMap<>();

    /** How much of the work the captured version's folder index says that it holds, by review. */
    private final Map<String, String> extents = new ConcurrentHashMap<>();

    private volatile Runnable beforeStart = () -> {};
    /** Where the next measurement loses its server. */
    private enum Loss {
        AFTER_FIRST_START,
        BEFORE_SEAL,
        /** The sandbox stops after its first staged result, with no upload and no end, as a crashed replica leaves it. */
        AFTER_FIRST_STAGE,
        /** The runner reaches its work limit with practices still open and uploads its partial measurement. */
        AFTER_FIRST_STAGE_AT_DEADLINE
    }

    /** The server refused a call with a 409, because it ended the run. */
    private static final class RunEnded extends IllegalStateException {
        private static final long serialVersionUID = 1L;

        RunEnded(String message) {
            super(message);
        }
    }

    private final AtomicReference<@Nullable Loss> loss = new AtomicReference<>();
    private volatile Consumer<String> afterLostAttempt = runId -> {};
    private volatile Runnable beforePartialUpload = () -> {};
    private volatile @Nullable BiFunction<String, String, Judgement> files;
    private volatile Function<String, Judgement> repository = slug -> Judgement.met();
    final List<Judged> judged = new CopyOnWriteArrayList<>();
    /** The lines of the board version that each judgement cites; empty for the first element's. */
    private volatile List<String> boardLines = List.of();

    ReviewSandboxStub(ObjectMapper mapper) {
        this.mapper = mapper;
    }

    /** What the folder index of the review's capture says about its extent; null when it says nothing. */
    @Nullable
    String extentOf(UUID reviewId) {
        return extents.get(reviewId.toString());
    }

    private record Unmet(String problem, String criterion) {}

    private volatile @Nullable Unmet title;
    private volatile boolean programsFail;

    /** The model finds {@code problem} in the title of the pull request, where the practice asks for {@code criterion}. */
    void pointOutTitle(String problem, String criterion) {
        title = new Unmet(problem, criterion);
    }

    /**
     * Each practice fails, and fails again in its retry in the same attempt. The runner stages why each has no result,
     * writes no result file and exits with 1.
     */
    void failPrograms() {
        programsFail = true;
    }

    void prepare(Runnable betweenCaptureAndStart) {
        title = null;
        programsFail = false;
        calls.clear();
        beforeStart = betweenCaptureAndStart;
    }

    /** Each later judgement of a board version cites these lines of it, one citation each, in this order. */
    void citeBoardLines(List<String> quotes) {
        boardLines = List.copyOf(quotes);
    }

    /** Forgets the sandboxes and judgements of earlier tests, whose rows the workspace fixture has deleted. */
    void resetScan() {
        words = null;
        claims.clear();
        measured.clear();
        served.clear();
        calls.clear();
        judged.clear();
        files = null;
        repository = slug -> Judgement.met();
    }

    /** The sandbox meets each practice and cites the line {@code quoted}. */
    void quote(String quoted) {
        words = quoted;
    }

    /**
     * The sandbox measures scans: it judges each assigned file with {@code judgement}, given the practice's slug and
     * the file's path, and reads the pinned file completely, as a scan's MET needs.
     */
    void judgeFiles(BiFunction<String, String, Judgement> judgement) {
        calls.clear();
        judged.clear();
        files = judgement;
        repository = slug -> Judgement.met();
    }

    /**
     * In a scan, the sandbox judges the repository's own pair of each practice of the repository with {@code
     * judgement}, given the practice's slug; it cites the first line of the first file it captured. Until a test says
     * otherwise, the repository meets each practice. Call it after {@link #judgeFiles}.
     */
    void judgeRepository(Function<String, Judgement> judgement) {
        repository = judgement;
    }

    /**
     * The next measurement loses its server after its first practice starts, as a hard restart of the only replica
     * does: the runner waits out the refused gateway until its work ends, exits retryable, and uploads that exit once
     * the server is back. The sandbox then pulls the review's next attempt.
     *
     * @param afterUpload reads what the lost attempt left, given its run's id
     */
    void loseGatewayDuringNextMeasurement(Consumer<String> afterUpload) {
        afterLostAttempt = afterUpload;
        loss.set(Loss.AFTER_FIRST_START);
    }

    /**
     * The next measurement loses its server after its practice starts and before it seals, as a hard restart of the
     * only replica does. Unlike {@link #loseGatewayDuringNextMeasurement}, this holds also when every start was withheld.
     *
     * @param afterUpload reads what the lost attempt left, given its run's id
     */
    void loseGatewayBeforeNextSeal(Consumer<String> afterUpload) {
        afterLostAttempt = afterUpload;
        loss.set(Loss.BEFORE_SEAL);
    }

    /**
     * The next measurement stops after its first staged result. It uploads nothing and does not end its run, so the
     * run keeps its lease until it expires, as when the replica that held the sandbox crashes.
     *
     * @param afterCrash ends what the crash left, given its run's id
     */
    void crashAfterNextStage(Consumer<String> afterCrash) {
        afterLostAttempt = afterCrash;
        loss.set(Loss.AFTER_FIRST_STAGE);
    }

    void reachDeadlineAfterNextStage(Runnable beforeUpload) {
        beforePartialUpload = beforeUpload;
        loss.set(Loss.AFTER_FIRST_STAGE_AT_DEADLINE);
    }

    @Override
    public void create(Claim claim) {
        claims.put(claim.name(), claim);
    }

    @Override
    public void delete(String name) {
        claims.remove(name);
    }

    @Override
    public List<ListedClaim> list() {
        return claims.keySet().stream()
                .map(name -> new ListedClaim(name, false))
                .toList();
    }

    @Override
    public Optional<PodEnd> podEnd(String name) {
        return Optional.empty();
    }

    /**
     * Pulls the due run of each sandbox, as its driver does, and measures its review once. The composition that follows
     * runs on the composer's own kind, which its own test drives; this sandbox pulls no more.
     */
    void drive() throws IOException, InterruptedException {
        drive(null);
    }

    /**
     * As {@link #drive()}, for {@code review} only: a sandbox that measured another review is not pulled, since its pull
     * would wait out the gateway's wait for a run that never comes.
     */
    void drive(@Nullable UUID review) throws IOException, InterruptedException {
        for (Claim claim : claims.values()) {
            String other = served.get(claim.name());
            if (review != null && other != null && !other.equals(review.toString())) continue;
            if (!measured.add(claim.name())) continue;
            String gateway = Objects.requireNonNull(claim.env().get("HEPHAESTUS_GATEWAY_URL"));
            String token = Objects.requireNonNull(claim.env().get("HEPHAESTUS_SANDBOX_TOKEN"));
            var offered = http.send(
                    HttpRequest.newBuilder(URI.create(gateway + "/internal/agent/next"))
                            .header("Authorization", "Bearer " + token)
                            .header("X-Review-Engine", ReviewEngineBuild.CURRENT.digest())
                            .POST(HttpRequest.BodyPublishers.noBody())
                            .build(),
                    HttpResponse.BodyHandlers.ofString());
            if (offered.statusCode() != 200) {
                measured.remove(claim.name());
                continue;
            }
            JsonNode run = mapper.readTree(offered.body());
            if (!run.path("kind").asString().equals("REVIEW"))
                throw new IllegalStateException("A review's sandbox first measures its review: " + run);
            String runId = run.path("runId").asString();
            Map<String, String> headers = Map.of(
                    "Authorization",
                    "Bearer " + token,
                    "X-Agent-Run",
                    runId,
                    "X-Agent-Epoch",
                    Integer.toString(run.path("epoch").asInt()));
            String base = gateway + "/internal/agent/runs/" + runId;
            var context = send(base + "/context", headers, null);
            if (context.statusCode() == 409) {
                // The attempt ended while it prepared, with nothing left to measure. The runner stops on a 409.
                calls.add(new Call("context", 409, new String(context.body(), StandardCharsets.UTF_8)));
                continue;
            }
            Loss lost;
            try {
                lost = measure(claim.name(), gateway + "/internal/llm", base, headers);
            } catch (RunEnded ended) {
                // The server ended the run. The runner stops on a 409, and nothing is left to upload or to end.
                continue;
            }
            if (lost != Loss.AFTER_FIRST_STAGE) {
                var ended = send(
                        base + "/end",
                        headers,
                        mapper.writeValueAsBytes(mapper.createObjectNode().put("outcome", "completed")));
                calls.add(new Call("end", ended.statusCode(), new String(ended.body(), StandardCharsets.UTF_8)));
            }
            if (lost != null) {
                measured.remove(claim.name());
                if (lost != Loss.AFTER_FIRST_STAGE_AT_DEADLINE) afterLostAttempt.accept(runId);
            } else if (files != null) measured.remove(claim.name());
        }
    }

    /**
     * The runner's review: {@code runReviewJob} in {@code pi-runner.ts}, with a fixed judgement.
     *
     * @return where it lost its server, or null when it measured
     */
    private @Nullable Loss measure(String name, String proxy, String base, Map<String, String> token)
            throws IOException, InterruptedException {
        String runtime = base + "/runtime";
        Map<String, byte[]> workspace =
                untar(send(runtime + "/workspace", token, null).body());
        JsonNode task = mapper.readTree(workspace.get(SandboxLayout.TASK_ENVELOPE_FILENAME));
        served.put(name, task.path("reviewId").asString());
        JsonNode manifest = mapper.readTree(workspace.get(SandboxLayout.MANIFEST_PATH));
        for (var source : manifest.path("sources")) {
            var extent = source.path("state").path("extent");
            if (extent.isString()) extents.put(task.path("reviewId").asString(), extent.asString());
        }
        var scan = files;
        List<JsonNode> assigned = new ArrayList<>();
        workspace.forEach((path, bytes) -> {
            if (path.startsWith(SandboxLayout.PRACTICE_SCRIPT_PRACTICES_PREFIX)
                    && path.endsWith(SandboxLayout.PRACTICE_SCRIPT_INPUTS_SUFFIX)) assigned.add(mapper.readTree(bytes));
        });
        beforeStart.run();

        var results = mapper.createArrayNode();
        var nonResults = mapper.createArrayNode();
        var programs = programs(workspace);
        var roots = new LinkedHashMap<String, String>();
        var read = new HashSet<String>();
        for (JsonNode inputs : assigned) {
            String slug = inputs.path("practice").path("slug").asString();
            var started = post(
                    proxy + "/start-practice", token, mapper.createObjectNode().put("practiceSlug", slug));
            if (!mapper.readTree(started).path("current").asBoolean()) continue;
            if (loss.compareAndSet(Loss.AFTER_FIRST_START, null)) {
                upload(runtime, token, Map.of(), SandboxLayout.EXIT_SERVER_UNREACHABLE);
                return Loss.AFTER_FIRST_START;
            }
            var program = programs.get(slug);
            if (program != null && !roots.containsKey(program.root()))
                roots.put(program.root(), begin(base, token, program.rootStep()));
            if (program != null && program.agent() != null) {
                if (program.read() != null && read.add(program.root()))
                    finish(base, token, begin(base, token, program.readStep()), mapper.createObjectNode());
                String agent = begin(base, token, program.agentStep());
                var session = new HashMap<>(token);
                session.put("X-Agent-Practice", practiceId(workspace, slug));
                session.put("X-Agent-Step", agent);
                complete(proxy, session, slug);
                finish(base, token, agent, mapper.createObjectNode().put("answer", "MET"));
            } else if (workspace.containsKey(SandboxLayout.PROVIDER_CONFIG_FILENAME)) complete(proxy, token, slug);
            if (programsFail) {
                var ended = mapper.createArrayNode();
                ended.addObject().put("practiceSlug", slug).put("reason", "EXECUTION_FAILED");
                post(
                        proxy + "/stage-result",
                        token,
                        admission(task, mapper.createArrayNode()).set("nonResults", ended));
                continue;
            }
            var result = results.addObject()
                    .put("practiceSlug", slug)
                    .put("itemId", inputs.path("scope").path("item").path("id").asString())
                    .put("itemVersion", inputs.path("scope").path("version").asString());
            var receipts = result.putArray("readReceipts");
            if (words != null) {
                result.set("candidate", quoting(manifest, workspace, Objects.requireNonNull(words)));
            } else if (scan == null) {
                result.set("candidate", judge(manifest, workspace));
            } else {
                var item = inputs.path("scope").path("item").path("path");
                // The repository's own pair has no path: it cites the first file that its capture holds.
                @Nullable String path = item.isString() && !item.asString().isEmpty() ? item.asString() : null;
                judged.add(new Judged(slug, path == null ? "" : path));
                result.set(
                        "candidate",
                        file(
                                manifest,
                                workspace,
                                path,
                                path == null ? repository.apply(slug) : scan.apply(slug, path),
                                receipts));
            }
            if (program != null) {
                String check = begin(base, token, program.check(result.path("candidate")));
                finish(base, token, check, mapper.createObjectNode().set("candidate", result.path("candidate")));
                result.put("stepPath", program.checkPath());
            }
            post(
                    proxy + "/stage-result",
                    token,
                    admission(task, mapper.createArrayNode().add(result.deepCopy())));
            if (loss.compareAndSet(Loss.AFTER_FIRST_STAGE, null)) return Loss.AFTER_FIRST_STAGE;
            if (loss.compareAndSet(Loss.AFTER_FIRST_STAGE_AT_DEADLINE, null)) {
                beforePartialUpload.run();
                upload(
                        runtime,
                        token,
                        Map.of("result.json", mapper.writeValueAsBytes(admission(task, results))),
                        SandboxLayout.EXIT_PARTIAL_REVIEW);
                return Loss.AFTER_FIRST_STAGE_AT_DEADLINE;
            }
        }
        if (programsFail) {
            upload(runtime, token, Map.of(), 1);
            return null;
        }
        for (String root : roots.values()) finish(base, token, root, mapper.createObjectNode());
        if (loss.compareAndSet(Loss.BEFORE_SEAL, null)) {
            upload(runtime, token, Map.of(), SandboxLayout.EXIT_SERVER_UNREACHABLE);
            return Loss.BEFORE_SEAL;
        }
        post(proxy + "/admit-results", token, envelope(task));

        // As the runner does, a review whose practices each started or were withheld at their start writes its result,
        // which is empty when every start was withheld.
        var written = admission(task, results).set("nonResults", nonResults);
        upload(runtime, token, Map.of("result.json", mapper.writeValueAsBytes(written)), 0);
        return null;
    }

    /** As the runner's model calls do: the proxy serves only streamed chat calls. */
    private void complete(String proxy, Map<String, String> headers, String slug)
            throws IOException, InterruptedException {
        var completion = mapper.createObjectNode()
                .put("model", "review")
                .put("max_tokens", 16)
                .put("stream", true);
        completion.putArray("messages").addObject().put("role", "user").put("content", "Review " + slug);
        post(proxy + "/chat/completions", headers, completion);
    }

    private String practiceId(Map<String, byte[]> workspace, String slug) {
        for (JsonNode listed : mapper.readTree(workspace.get(SandboxLayout.PRACTICES_PREFIX + "index.json")))
            if (listed.path("slug").asString().equals(slug))
                return listed.path("practiceId").asString();
        throw new IllegalStateException("The index names no practice " + slug);
    }

    /**
     * The staged run of a workflow package for one practice, with the step of the package that checks the practice. The
     * paths and digests are those of {@code review-steps.ts}.
     */
    private record Program(
            ObjectMapper mapper,
            String packageKey,
            String digest,
            String identity,
            @Nullable String read,
            @Nullable String agent,
            String step,
            String practice) {
        String root() {
            return packageKey + round(identity);
        }

        String checkPath() {
            return root() + "/" + step + round(practice);
        }

        ObjectNode rootStep() {
            return step(
                    root(),
                    "WORKFLOW",
                    identity,
                    mapper.createObjectNode().put("identity", identity).put("package", digest));
        }

        ObjectNode check(JsonNode decided) {
            return step(checkPath(), "CODE", practice, mapper.createObjectNode().set("value", decided));
        }

        ObjectNode readStep() {
            return step(root() + "/" + read, "READ", null, mapper.createObjectNode());
        }

        ObjectNode agentStep() {
            return step(root() + "/" + agent + round(practice), "AGENT", practice, mapper.createObjectNode());
        }

        private ObjectNode step(String path, String kind, @Nullable String loopKey, JsonNode input) {
            return mapper.createObjectNode()
                    .put("path", path)
                    .put("kind", kind)
                    .put("loopKey", loopKey)
                    .put("workflowDigest", digest)
                    .put("inputDigest", HexFormat.of().formatHex(sha256(mapper.writeValueAsBytes(input))));
        }

        private static String round(String key) {
            String hex = HexFormat.of().formatHex(sha256(key.getBytes(StandardCharsets.UTF_8)));
            return "[" + hex.substring(0, 32) + "]";
        }
    }

    /** The practices that a workflow package checks, by slug, as {@code readWorkflowRuns} finds them. */
    private Map<String, Program> programs(Map<String, byte[]> workspace) {
        var programs = new LinkedHashMap<String, Program>();
        workspace.forEach((path, bytes) -> {
            if (!path.startsWith(SandboxLayout.WORKFLOWS_PREFIX)
                    || !path.endsWith("/" + SandboxLayout.WORKFLOW_RUN_FILENAME)) return;
            String folder = path.substring(0, path.length() - SandboxLayout.WORKFLOW_RUN_FILENAME.length());
            var names = new HashMap<String, String>();
            for (JsonNode listed :
                    mapper.readTree(workspace.get(folder + "workflow.json")).path("steps"))
                names.putIfAbsent(
                        listed.path("kind").asString(), listed.path("name").asString());
            String step = names.get("CODE");
            if (step == null) throw new IllegalStateException("The stub decides only in a code step: " + folder);
            var run = mapper.readTree(bytes);
            for (JsonNode open : run.path("assignments"))
                programs.put(
                        open.path("slug").asString(),
                        new Program(
                                mapper,
                                run.path("packageKey").asString(),
                                run.path("packageDigest").asString(),
                                run.path("identity").asString(),
                                names.get("READ"),
                                names.get("AGENT"),
                                step,
                                open.path("practice").asString()));
        });
        return programs;
    }

    /** Begins a step, and returns the id of its try. */
    private String begin(String base, Map<String, String> token, ObjectNode step)
            throws IOException, InterruptedException {
        var begun = mapper.readTree(post(base + "/steps/begin", token, step));
        if (begun.path("done").asBoolean()) throw new IllegalStateException("The stub repeats no ended step: " + begun);
        return begun.path("stepId").asString();
    }

    private void finish(String base, Map<String, String> token, String step, JsonNode output)
            throws IOException, InterruptedException {
        var end = mapper.createObjectNode().put("status", "SUCCEEDED");
        end.set("output", output);
        post(base + "/steps/" + step + "/finish", token, end);
    }

    /** What gateway-run does after the runner exits: it uploads the output with the runner's exit. */
    private void upload(String runtime, Map<String, String> token, Map<String, byte[]> files, int exitCode)
            throws IOException, InterruptedException {
        byte[] output = tar(files);
        var upload = HttpRequest.newBuilder(URI.create(runtime + "/result"));
        token.forEach(upload::header);
        var uploaded = http.send(
                upload.header("Content-Type", "application/x-tar")
                        .header("x-sandbox-exit-code", Integer.toString(exitCode))
                        .header("x-sandbox-timed-out", "false")
                        .header(
                                "Content-Digest",
                                "sha-256=:" + Base64.getEncoder().encodeToString(sha256(output)) + ":")
                        .POST(HttpRequest.BodyPublishers.ofByteArray(output))
                        .build(),
                HttpResponse.BodyHandlers.ofString());
        calls.add(new Call("result", uploaded.statusCode(), uploaded.body()));
        if (uploaded.statusCode() != 204) throw new IllegalStateException("The result upload failed: " + uploaded);
    }

    private ObjectNode envelope(JsonNode task) {
        return mapper.createObjectNode()
                .put("contractVersion", 3)
                .put("reviewId", task.path("reviewId").asString())
                .put("jobId", task.path("jobId").asString())
                .put("attempt", task.path("attempt").asInt());
    }

    private ObjectNode admission(JsonNode task, ArrayNode results) {
        var request = envelope(task);
        request.set("results", results);
        request.putArray("nonResults");
        return request;
    }

    /** Met, with a citation of the first captured line that holds the words, whatever kind of work it is. */
    private ObjectNode quoting(JsonNode manifest, Map<String, byte[]> workspace, String quoted) {
        for (var text : manifest.path("citableTexts")) {
            String staged = text.path("stagedPath").asString();
            var lines = List.of(
                    new String(Objects.requireNonNull(workspace.get(staged)), StandardCharsets.UTF_8).split("\n"));
            int line = lines.indexOf(quoted);
            if (line < 0) continue;
            var candidate = candidate("The work names its decision", "The cited words name the decision.");
            cite(
                    candidate,
                    text.path("source").asString(),
                    staged,
                    text.path("path").asString(),
                    line + 1,
                    quoted);
            return candidate;
        }
        throw new IllegalStateException("The capture has no line: " + quoted + " in " + manifest);
    }

    private ObjectNode judge(JsonNode manifest, Map<String, byte[]> workspace) {
        for (var text : manifest.path("citableTexts")) {
            String source = text.path("source").asString();
            if (!SNAPSHOT_ELEMENTS.equals(source)) continue;
            String staged = text.path("stagedPath").asString();
            var bytes = Objects.requireNonNull(workspace.get(staged));
            var lines = List.of(new String(bytes, StandardCharsets.UTF_8).split("\n"));
            var candidate =
                    candidate("The board names where cups go", "The cited elements give the place for returns.");
            for (String quote : boardLines.isEmpty() ? List.of(lines.getFirst()) : boardLines) {
                int line = lines.indexOf(quote);
                if (line < 0) throw new IllegalStateException("The captured version has no line: " + quote);
                cite(candidate, source, staged, text.path("path").asString(), line + 1, quote);
            }
            return candidate;
        }
        String path = coreRecordPath(manifest, workspace);
        var record = Objects.requireNonNull(workspace.get(path));
        String[] lines = new String(record, StandardCharsets.UTF_8).split("\n", -1);
        int line = 0;
        while (!lines[line].contains("\"title\"")) line++;
        var unmet = title;
        if (unmet != null) {
            var candidate = candidate(unmet.problem(), "The title leaves the change unnamed.")
                    .put("outcome", "NOT_MET");
            var problem = candidate
                    .putArray("problems")
                    .addObject()
                    .put("severity", "MAJOR")
                    .put("summary", unmet.problem())
                    .put("explanation", "The title does not say which part of the project changes.");
            problem.putObject("basis")
                    .put("type", "duty")
                    .put("criterionQuote", unmet.criterion())
                    .put("event", 0)
                    .put("explanation", "The title does not name the change.");
            cite(problem, "scm.pull-request.core", path, path, line + 1, lines[line]);
            return candidate;
        }
        var candidate = candidate(
                "The pull request states what it changes",
                "The pull request's title names the change, so a reader knows what it does.");
        cite(candidate, "scm.pull-request.core", path, path, line + 1, lines[line]);
        return candidate;
    }

    private static void cite(
            ObjectNode candidate, String source, String sourcePath, String path, int line, String quote) {
        candidate
                .withArray("citations")
                .addObject()
                .put("sourceKind", source)
                .put("sourcePath", sourcePath)
                .put("path", path)
                .put("startLine", line)
                .put("endLine", line)
                .put("quote", quote);
    }

    /** A candidate that meets its practice and cites nothing yet. */
    private ObjectNode candidate(String summary, String explanation) {
        var candidate = mapper.createObjectNode()
                .put("outcome", "MET")
                .put("summary", summary)
                .put("explanation", explanation);
        candidate.putArray("citations");
        candidate.putObject("evidence");
        candidate
                .putObject("coverage")
                .put("source", "host")
                .put("reads", 1)
                .put("truncatedReads", 0)
                .put("failedReads", 0)
                .put("complete", true)
                .putArray("receipts");
        return candidate;
    }

    /**
     * A scan's judgement of its assigned file, or of the repository when {@code assigned} is null, as the runner stages
     * it: one complete read of the pinned file, and a citation of its first line, on the result when it is met or
     * undetermined and on its problem when it is not met.
     */
    private ObjectNode file(
            JsonNode manifest,
            Map<String, byte[]> workspace,
            @Nullable String assigned,
            Judgement judgement,
            ArrayNode receipts) {
        @Nullable String witness = null;
        for (JsonNode file : manifest.path("files"))
            if (witness == null && file.path("kind").asString().equals(TREE))
                witness = file.path("file").path("path").asString();
        @Nullable JsonNode text = null;
        for (JsonNode captured : manifest.path("citableTexts"))
            if (text == null
                    && captured.path("source").asString().equals(TREE)
                    && (assigned == null || captured.path("path").asString().equals(assigned))
                    && captured.path("commit").isString()) text = captured;
        if (witness == null || text == null)
            throw new IllegalStateException("The capture holds no pinned text of " + assigned + ": " + manifest);
        String path = text.path("path").asString();
        String commit = text.path("commit").asString();
        byte[] bytes = Objects.requireNonNull(
                workspace.get(text.path("stagedPath").asString()), "The workspace holds no copy of " + path);
        String quote = new String(bytes, StandardCharsets.UTF_8).split("\n", 2)[0];
        receipts.addObject()
                .put("sourceKind", TREE)
                .put("sourcePath", witness)
                .put("path", path)
                .put("version", commit)
                .put("status", "COMPLETE")
                .put("contentDigest", text.path("sha256").asString());
        boolean notMet = judgement.outcome().equals("NOT_MET");
        var candidate = mapper.createObjectNode()
                .put("outcome", judgement.outcome())
                .put(
                        "summary",
                        notMet
                                ? Objects.requireNonNull(judgement.problem())
                                : judgement.outcome().equals("MET")
                                        ? "The file meets the practice"
                                        : "The file leaves the practice open")
                .put("explanation", "The file's first line shows it.");
        var citations = candidate.putArray("citations");
        var citation = mapper.createObjectNode()
                .put("sourceKind", judgement.source())
                .put("sourcePath", witness)
                .put("path", path)
                .put("commit", commit)
                .put("startLine", 1)
                .put("endLine", 1)
                .put("quote", quote);
        var evidence = candidate.putObject("evidence");
        if (!notMet) citations.add(citation);
        else {
            var problem = candidate
                    .putArray("problems")
                    .addObject()
                    .put("severity", "MAJOR")
                    .put("summary", Objects.requireNonNull(judgement.problem()))
                    .put("explanation", "The file's first line does not meet the criterion.");
            problem.putArray("citations").add(citation);
            problem.putObject("basis").put("type", "state").put("explanation", "The file is in this state now.");
        }
        if (judgement.outcome().equals("COULD_NOT_DETERMINE"))
            evidence.putArray("openQuestions")
                    .addObject()
                    .put("openQuestion", Objects.requireNonNull(judgement.problem()))
                    .put("wouldSettleIt", "The rule that the repository's default branch enforces.");
        var coverage = candidate
                .putObject("coverage")
                .put("source", "host")
                .put("reads", receipts.size())
                .put("truncatedReads", 0)
                .put("failedReads", 0)
                .put("complete", true);
        coverage.set("receipts", receipts.deepCopy());
        return candidate;
    }

    /** The captured pull request record: the file of the core source that names the title. */
    private static String coreRecordPath(JsonNode manifest, Map<String, byte[]> workspace) {
        for (JsonNode source : manifest.path("sources"))
            if (source.path("kind").asString().equals("scm.pull-request.core"))
                for (JsonNode file : source.path("files")) {
                    String path = file.path("path").asString();
                    byte[] bytes = workspace.get(path);
                    if (bytes != null && new String(bytes, StandardCharsets.UTF_8).contains("\"title\"")) return path;
                }
        throw new IllegalStateException("The capture holds no pull request record: " + manifest);
    }

    private String post(String url, Map<String, String> token, JsonNode body) throws IOException, InterruptedException {
        byte[] request = mapper.writeValueAsBytes(body);
        // As the runtime does (untilGatewayDecides): another transaction held what the proxy reads, so the call asks
        // again. A proxy that stays busy fails the test.
        var response = await("a decision of the model proxy at " + url)
                .atMost(Duration.ofSeconds(40))
                .pollDelay(Duration.ZERO)
                .pollInterval(Duration.ofSeconds(1))
                .until(() -> send(url, token, request), answer -> !isBusy(answer));
        String text = new String(response.body(), StandardCharsets.UTF_8);
        calls.add(new Call(url.substring(url.lastIndexOf('/') + 1), response.statusCode(), text));
        if (response.statusCode() == 409) throw new RunEnded(url + " answered " + text);
        if (response.statusCode() != 200 && response.statusCode() != 204)
            throw new IllegalStateException(url + " answered " + response + ": " + text);
        return text;
    }

    private static boolean isBusy(HttpResponse<byte[]> response) {
        return response.statusCode() == 503
                && response.headers()
                        .firstValue("Hephaestus-Proxy-Refusal")
                        .filter("CONTEXT_BUSY"::equals)
                        .isPresent();
    }

    private HttpResponse<byte[]> send(String url, Map<String, String> headers, byte @Nullable [] body)
            throws IOException, InterruptedException {
        var request = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(30));
        headers.forEach(request::header);
        request = body == null
                ? request.GET()
                : request.header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofByteArray(body));
        return http.send(request.build(), HttpResponse.BodyHandlers.ofByteArray());
    }

    private static Map<String, byte[]> untar(byte[] archive) throws IOException {
        var files = new LinkedHashMap<String, byte[]>();
        try (var tar = new TarArchiveInputStream(new GZIPInputStream(new ByteArrayInputStream(archive)))) {
            for (TarArchiveEntry entry = tar.getNextEntry(); entry != null; entry = tar.getNextEntry())
                if (entry.isFile()) files.put(entry.getName().replaceFirst("^\\./", ""), tar.readAllBytes());
        }
        return files;
    }

    private static byte[] tar(Map<String, byte[]> files) throws IOException {
        var bytes = new ByteArrayOutputStream();
        try (var tar = new TarArchiveOutputStream(bytes)) {
            for (var file : files.entrySet()) {
                var entry = new TarArchiveEntry("out/" + file.getKey());
                entry.setSize(file.getValue().length);
                tar.putArchiveEntry(entry);
                tar.write(file.getValue());
                tar.closeArchiveEntry();
            }
        }
        return bytes.toByteArray();
    }

    private static byte[] sha256(byte[] bytes) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(bytes);
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException(exception);
        }
    }
}
