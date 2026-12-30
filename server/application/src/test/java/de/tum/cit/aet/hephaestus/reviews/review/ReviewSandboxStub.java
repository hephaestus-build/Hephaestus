package de.tum.cit.aet.hephaestus.reviews.review;

import static org.awaitility.Awaitility.await;

import com.auth0.jwt.JWT;
import de.tum.cit.aet.hephaestus.agentruns.practice.ReviewEngineBuild;
import de.tum.cit.aet.hephaestus.agentruns.runtime.ProvenanceDigest;
import de.tum.cit.aet.hephaestus.agentruns.runtime.SandboxLayout;
import de.tum.cit.aet.hephaestus.agentruns.sandbox.claim.SandboxClaims;
import de.tum.cit.aet.hephaestus.reviews.spi.WorkflowFacts;
import de.tum.cit.aet.hephaestus.testconfig.ReviewAnswerFixtures;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.HashMap;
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
 * and ends its run. Only the model's judgement is a stub: each started practice is MET, citing the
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

    private volatile Consumer<Map<String, byte[]>> observer = workspace -> {};

    void observeWorkspace(Consumer<Map<String, byte[]>> observer) {
        this.observer = observer;
    }

    private record MeasuringClaim(String base, Map<String, String> headers) {}

    private volatile boolean checkHandoff;
    private volatile @Nullable MeasuringClaim measuringClaim;

    void checkHandoff() {
        checkHandoff = true;
    }

    private volatile Runnable beforeStart = () -> {};
    /** Where the next measurement loses its server. */
    private enum Loss {
        AFTER_FIRST_START,
        BEFORE_SEAL,
        /** The sandbox stops after its first staged result, without ending its run, as a crashed replica leaves it. */
        AFTER_FIRST_STAGE,
        AFTER_FEEDBACK,
        /** The runner reaches its work limit with practices still open and hands the run on. */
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
    private volatile Runnable beforeDeadline = () -> {};
    private volatile @Nullable BiFunction<String, String, Judgement> files;
    private volatile Function<String, Judgement> repository = slug -> Judgement.met();
    final List<Judged> judged = new CopyOnWriteArrayList<>();
    /** The lines of the board version that each judgement cites; empty for the first element's. */
    private volatile List<String> boardLines = List.of();

    private record Comment(String text, @Nullable Consumer<String> afterSaved) {}

    private final Map<UUID, Comment> comments = new ConcurrentHashMap<>();
    private final Map<UUID, Map<Long, String>> privateCards = new ConcurrentHashMap<>();

    void writeCards(UUID review, Map<Long, String> cards) {
        privateCards.put(review, Map.copyOf(cards));
    }

    void writeComment(UUID review, String text, @Nullable Consumer<String> afterSaved) {
        comments.put(review, new Comment(text, afterSaved));
    }

    void clearComment(UUID review) {
        comments.remove(review);
    }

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
        checkHandoff = false;
        measuringClaim = null;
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
        observer = workspace -> {};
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
     * does. The driver reports SERVER_UNAVAILABLE when the server is back. The sandbox then pulls the review's next attempt.
     *
     * @param afterHandOn reads what the lost attempt left, given its run's id
     */
    void loseGatewayDuringNextMeasurement(Consumer<String> afterHandOn) {
        afterLostAttempt = afterHandOn;
        loss.set(Loss.AFTER_FIRST_START);
    }

    /**
     * The next measurement loses its server after its practice starts and before it seals, as a hard restart of the
     * only replica does. Unlike {@link #loseGatewayDuringNextMeasurement}, this holds also when every start was withheld.
     *
     * @param afterHandOn reads what the lost attempt left, given its run's id
     */
    void loseGatewayBeforeNextSeal(Consumer<String> afterHandOn) {
        afterLostAttempt = afterHandOn;
        loss.set(Loss.BEFORE_SEAL);
    }

    /**
     * The next measurement stops after its first staged result. It does not end its run, so the
     * run keeps its lease until it expires, as when the replica that held the sandbox crashes.
     *
     * @param afterCrash ends what the crash left, given its run's id
     */
    void crashAfterNextStage(Consumer<String> afterCrash) {
        afterLostAttempt = afterCrash;
        loss.set(Loss.AFTER_FIRST_STAGE);
    }

    void reachDeadlineAfterNextStage(Runnable beforeHandOn) {
        beforeDeadline = beforeHandOn;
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
     * Pulls the due run of each sandbox and measures its review and writes its feedback, as the driver does.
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
            var runtime = send(base + "/runtime", headers, null);
            if (runtime.statusCode() == 409) {
                // The attempt ended while it prepared, with nothing left to measure. The runner stops on a 409.
                calls.add(new Call("runtime", 409, new String(runtime.body(), StandardCharsets.UTF_8)));
                continue;
            }
            Loss lost;
            try {
                lost = measure(claim.name(), gateway + "/internal/llm", base, headers, token);
            } catch (RunEnded ended) {
                // The runner stops on a 409. The sandbox then pulls the review's next attempt.
                measured.remove(claim.name());
                continue;
            }
            if (lost == null) {
                var ended = send(
                        base + "/end",
                        headers,
                        mapper.writeValueAsBytes(mapper.createObjectNode().put("outcome", "completed")));
                calls.add(new Call("end", ended.statusCode(), new String(ended.body(), StandardCharsets.UTF_8)));
            }
            if (lost != null) {
                measured.remove(claim.name());
                if (lost != Loss.AFTER_FIRST_STAGE_AT_DEADLINE && lost != Loss.AFTER_FEEDBACK)
                    afterLostAttempt.accept(runId);
            } else if (files != null) measured.remove(claim.name());
        }
    }

    /** Measures the frozen practices from the archive and saves the answers through the gateway. */
    private @Nullable Loss measure(String name, String proxy, String base, Map<String, String> token, String credential)
            throws IOException, InterruptedException {
        var workspace = untar(send(base + "/runtime/workspace", token, null).body());
        observer.accept(workspace);
        JsonNode input = mapper.readTree(workspace.get("review.json"));
        if (checkHandoff)
            checkHandoff(base, token, input.path("feedback").path("measuring").asBoolean());
        String reviewId =
                JWT.decode(credential).getClaim("subject_key").asString().substring("review:".length());
        served.put(name, reviewId);
        var manifestBytes = workspace.get(SandboxLayout.MANIFEST_PATH);
        JsonNode manifest = manifestBytes == null ? mapper.createObjectNode() : mapper.readTree(manifestBytes);
        for (var source : manifest.path("sources")) {
            var extent = source.path("state").path("extent");
            if (extent.isString()) extents.put(reviewId, extent.asString());
        }
        var scan = files;
        beforeStart.run();
        for (var practice : input.path("practices")) {
            String slug = practice.path("key").asString();
            if (loss.compareAndSet(Loss.AFTER_FIRST_START, null)) {
                handOn(base, token, "SERVER_UNAVAILABLE");
                return Loss.AFTER_FIRST_START;
            }
            String evidenceCall = slug;
            if (programsFail || workspace.containsKey(SandboxLayout.PROVIDER_CONFIG_FILENAME)) {
                var callBase = base + "/review/calls";
                var root = mapper.createObjectNode()
                        .put("key", callDigest("workflow:" + slug))
                        .put("kind", "WORKFLOW");
                var asked = root.putObject("asked")
                        .put("workflow", practice.path("workflow").asString());
                asked.putArray("practices").add(slug);
                var people = asked.putArray("people");
                for (var person : practice.path("people"))
                    people.add(person.path("id").asString());
                String parent =
                        mapper.readTree(post(callBase, token, root)).path("id").asString();
                put(callBase + "/" + parent + "/start", token, mapper.createObjectNode());
                if (programsFail) {
                    var failure = mapper.createObjectNode();
                    failure.putObject("failure")
                            .put("reason", "WORKFLOW_FAILED")
                            .put("message", "The practice failed.");
                    put(callBase + "/" + parent, token, failure);
                    put(
                            base + "/review/results/" + slug,
                            token,
                            mapper.createObjectNode().put("failedStepId", parent));
                    continue;
                }
                var call = mapper.createObjectNode()
                        .put("key", callDigest("agent:" + slug))
                        .put("kind", "AGENT")
                        .put("parent", parent)
                        .put("model", "strong");
                call.putObject("asked").put("prompt", "Review " + slug).putArray("parts");
                var started = mapper.readTree(post(callBase, token, call));
                String id = started.path("id").asString();
                evidenceCall = id;
                if (!started.has("answer")) {
                    put(callBase + "/" + id + "/start", token, mapper.createObjectNode());
                    var session = new HashMap<>(token);
                    session.put("X-Agent-Step", id);
                    complete(proxy, session, slug);
                    put(callBase + "/" + id, token, mapper.createObjectNode().put("answer", "Measured"));
                }
                put(callBase + "/" + parent, token, mapper.createObjectNode().putNull("answer"));
            }
            ObjectNode fixture;
            if (words != null) fixture = quoting(manifest, workspace, Objects.requireNonNull(words));
            else if (scan == null) fixture = judge(manifest, workspace);
            else {
                String path = input.path("item").path("path").asString(null);
                judged.add(new Judged(slug, path == null ? "" : path));
                fixture = file(
                        manifest,
                        workspace,
                        path,
                        path == null ? repository.apply(slug) : scan.apply(slug, path),
                        mapper.createArrayNode());
            }
            var end = mapper.createObjectNode();
            var results = end.putArray("results");
            if (practice.path("people").isEmpty())
                results.add(ReviewAnswerFixtures.result(slug, fixture).result());
            else
                for (var person : practice.path("people"))
                    results.add(ReviewAnswerFixtures.result(
                                    slug, fixture, person.path("id").asLong())
                            .result());
            checkEvidence(base, token, evidenceCall, results);
            end.set("facts", mapper.valueToTree(WorkflowFacts.empty()));
            put(base + "/review/results/" + slug, token, end);
            if (loss.compareAndSet(Loss.AFTER_FIRST_STAGE, null)) return Loss.AFTER_FIRST_STAGE;
            if (loss.compareAndSet(Loss.AFTER_FIRST_STAGE_AT_DEADLINE, null)) {
                beforeDeadline.run();
                handOn(base, token, "DEADLINE");
                return Loss.AFTER_FIRST_STAGE_AT_DEADLINE;
            }
        }
        if (loss.compareAndSet(Loss.BEFORE_SEAL, null)) {
            handOn(base, token, "SERVER_UNAVAILABLE");
            return Loss.BEFORE_SEAL;
        }
        if (!input.path("feedback").path("measuring").asBoolean()
                && feedback(
                        proxy,
                        base,
                        token,
                        UUID.fromString(reviewId),
                        input.path("feedback").path("enabled").asBoolean())) return Loss.AFTER_FEEDBACK;
        post(base + "/review/end", token, mapper.createObjectNode());
        return null;
    }

    private void checkEvidence(String base, Map<String, String> token, String call, ArrayNode results)
            throws IOException, InterruptedException {
        var quotes = results.findParents("quote");
        if (quotes.isEmpty()) return;
        var request = mapper.createObjectNode().put("call", call);
        request.putArray("values").addAll(quotes);
        var checked = mapper.readTree(post(base + "/review/evidence", token, request));
        if (checked.size() != quotes.size()) throw new IllegalStateException("Expected one place per quote.");
        for (int i = 0; i < quotes.size(); i++) {
            var check = checked.path(i);
            if (!(check.path("place") instanceof ObjectNode place))
                throw new IllegalStateException(check.path("refused").asString());
            ((ObjectNode) quotes.get(i)).setAll(place);
        }
    }

    private void checkHandoff(String base, Map<String, String> headers, boolean measuring)
            throws IOException, InterruptedException {
        if (measuring) {
            measuringClaim = new MeasuringClaim(base, headers);
            return;
        }
        var previous = Objects.requireNonNull(measuringClaim);
        if (!previous.base().equals(base)) throw new IllegalStateException("Feedback moved to another run.");
        var request = mapper.createObjectNode().put("call", "feedback");
        request.putArray("values");
        var response = send(base + "/review/evidence", headers, mapper.writeValueAsBytes(request));
        calls.add(new Call("feedback/evidence", response.statusCode(), ""));
        var old = new LinkedHashMap<>(headers);
        old.put("Authorization", previous.headers().get("Authorization"));
        for (String route : List.of("/runtime/workspace", "/review/feedback/readers")) {
            int status = send(base + route, old, null).statusCode();
            calls.add(new Call("retired" + route, status, ""));
        }
    }

    private boolean feedback(String proxy, String base, Map<String, String> token, UUID reviewId, boolean enabled)
            throws IOException, InterruptedException {
        var route = base + "/review/feedback";
        var submission = mapper.createObjectNode();
        var pieces = submission.putArray("pieces");
        var comment = comments.get(reviewId);
        var cards = privateCards.getOrDefault(reviewId, Map.of());
        if (enabled) {
            var response = send(route + "/readers", token, null);
            if (response.statusCode() == 409) throw new RunEnded(route);
            if (response.statusCode() != 200)
                throw new IllegalStateException(route + " readers answered " + response.statusCode());
            for (var reader : mapper.readTree(response.body())) {
                String id = reader.path("id").asString();
                var answer = mapper.createObjectNode();
                String card = reader.path("place").asString().equals("PAGE")
                        ? cards.get(Long.parseLong(reader.path("person").asString()))
                        : null;
                if (card != null) {
                    var result = reader.path("results").path(0);
                    answer.putArray("cards")
                            .addObject()
                            .put("practice", result.path("practice").path("key").asString())
                            .put("title", "Explain the change")
                            .put("text", card)
                            .putArray("results")
                            .add(result.path("id").asString());
                } else if (comment != null && reader.path("place").asString().equals("WORK")) {
                    answer.put("text", comment.text());
                    answer.putArray("results")
                            .add(reader.path("results").path(0).path("id").asString());
                    answer.putArray("notes");
                } else answer.put("nothing", true);
                var piece = mapper.createObjectNode().put("reader", id);
                piece.set("answer", answer);
                String calls = base + "/review/calls";
                var offer = mapper.createObjectNode()
                        .put("key", callDigest("feedback:" + id))
                        .put("kind", "AGENT")
                        .put("model", "strong")
                        .put("reader", id);
                offer.putObject("asked").put("prompt", "Write feedback.").putArray("parts");
                var started = mapper.readTree(post(calls, token, offer));
                String callId = started.path("id").asString();
                if (!started.has("answer")) {
                    put(calls + "/" + callId + "/start", token, mapper.createObjectNode());
                    if (card != null) {
                        var session = new HashMap<>(token);
                        session.put("X-Agent-Step", callId);
                        complete(proxy, session, "feedback");
                    }
                    post(route + "/check", token, piece);
                    var end = mapper.createObjectNode();
                    end.set("answer", answer);
                    put(calls + "/" + callId, token, end);
                }
                pieces.add(piece);
            }
        }
        put(route, token, submission);
        if (!pieces.isEmpty() && comment != null && comment.afterSaved() != null) {
            comments.put(reviewId, new Comment(comment.text(), null));
            comment.afterSaved().accept(Objects.requireNonNull(token.get("X-Agent-Run")));
            return true;
        }
        return false;
    }

    private static String callDigest(String value) {
        return ProvenanceDigest.sha256Hex(value.getBytes(StandardCharsets.UTF_8));
    }

    private void handOn(String base, Map<String, String> token, String cause) throws IOException, InterruptedException {
        post(
                base + "/end",
                token,
                mapper.createObjectNode().put("outcome", "handed_on").put("cause", cause));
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
        return write("POST", url, token, body);
    }

    private String put(String url, Map<String, String> token, JsonNode body) throws IOException, InterruptedException {
        return write("PUT", url, token, body);
    }

    private String write(String method, String url, Map<String, String> token, JsonNode body)
            throws IOException, InterruptedException {
        var request = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(30));
        token.forEach(request::header);
        request.header("Content-Type", "application/json")
                .method(method, HttpRequest.BodyPublishers.ofByteArray(mapper.writeValueAsBytes(body)));
        var sent = request.build();
        var response = await("a decision of the review gateway at " + url)
                .atMost(Duration.ofSeconds(30))
                .until(() -> http.send(sent, HttpResponse.BodyHandlers.ofByteArray()), answer -> !isBusy(answer));
        String text = new String(response.body(), StandardCharsets.UTF_8);
        String path = url.endsWith("/review/end")
                ? "review/end"
                : url.contains("/review/results/")
                        ? url.substring(url.lastIndexOf("/results/") + 1)
                        : url.substring(url.lastIndexOf('/') + 1);
        calls.add(new Call(path, response.statusCode(), text));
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
}
