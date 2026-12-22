package de.tum.cit.aet.hephaestus.reviews.review.teamwork;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.auth.mcp.McpAuthorizationFlow;
import de.tum.cit.aet.hephaestus.reviews.review.AgentRuntimeTestSupport;
import de.tum.cit.aet.hephaestus.workspaces.project.HostSessionClient;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.SequencedMap;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.http.MediaType;
import org.springframework.test.web.reactive.server.WebTestClient;
import tools.jackson.databind.JsonNode;

/**
 * The journey over HTTP: staff and members call the app with their session, and a member's editor calls the host routes
 * with the session that the member paired it with. A call that the product cannot answer yet fails as a missing step.
 */
final class HttpTeamReviewDriver implements TeamReviewDriver {
    private static final String TITLE = "Refill journey";

    private final WebTestClient http;
    private final HostSessionClient host;
    private final AgentRuntimeTestSupport runtime;
    private final String workspace;
    private final String staffToken;
    private final long staff;
    /** The app session of each person, by account id. */
    private final Map<Long, String> people = new HashMap<>();
    /** The two people who join the team. */
    private final List<Long> members;

    private final long outsider;
    /** The editor session of each person whose editor called Hephaestus, by account id. */
    private final Map<Long, String> editors = new HashMap<>();
    /** Each submission in order, by the request key that a retry repeats. */
    private final SequencedMap<UUID, Submitted> submissions = new LinkedHashMap<>();
    /** The review of each version, by version id. */
    private final Map<UUID, UUID> reviews = new LinkedHashMap<>();

    private @Nullable UUID team;
    private @Nullable UUID setup;

    /**
     * {@code members} are the sessions of two current members of the workspace, who join the team. {@code outsider} is
     * the session of a member of another workspace.
     */
    HttpTeamReviewDriver(
            WebTestClient http,
            HostSessionClient host,
            AgentRuntimeTestSupport runtime,
            String workspaceSlug,
            String staffToken,
            List<String> members,
            String outsider) {
        this.http = http;
        this.host = host;
        this.runtime = runtime;
        this.workspace = "/workspaces/" + workspaceSlug;
        this.staffToken = staffToken;
        this.staff = remember(staffToken);
        this.members = members.stream().map(this::remember).toList();
        this.outsider = remember(outsider);
    }

    private long remember(String session) {
        long account = McpAuthorizationFlow.accountId(session);
        people.put(account, session);
        return account;
    }

    private record Created(UUID id) {}

    private record Requested(UUID reviewId) {}

    private record Submitted(long itemId, UUID versionId, UUID sourceKey) {}

    /** Turns team mentoring on, which the team project routes need, then creates the team once. */
    @Override
    public UUID createTeamProject(String name) {
        http.patch()
                .uri(workspace + "/features")
                .headers(h -> h.setBearerAuth(staffToken))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(Map.of("teamMentorEnabled", true))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(Void.class);
        var created = http.post()
                .uri(workspace + "/admin/team-projects")
                .headers(h -> h.setBearerAuth(staffToken))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(Map.of("name", name, "requestKey", UUID.randomUUID()))
                .exchange()
                .expectStatus()
                .isCreated()
                .expectBody(Created.class)
                .returnResult()
                .getResponseBody();
        team = Objects.requireNonNull(created).id();
        return team;
    }

    @Override
    public List<Long> twoMembers(UUID team) {
        for (long person : members) {
            http.put()
                    .uri(workspace + "/admin/team-projects/{team}/members/{account}", team, person)
                    .headers(h -> h.setBearerAuth(staffToken))
                    .exchange()
                    .expectStatus()
                    .isNoContent()
                    .expectBody(Void.class);
        }
        return members;
    }

    @Override
    public UUID offer(UUID team, long practice) {
        var setup = http.post()
                .uri(workspace + "/admin/team-projects/{team}/review-setup", team)
                .headers(h -> h.setBearerAuth(staffToken))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(Map.of("practiceIds", List.of(practice), "requestKey", UUID.randomUUID()))
                .exchange()
                .expectStatus()
                .isCreated()
                .expectBody(Created.class)
                .returnResult()
                .getResponseBody();
        this.setup = Objects.requireNonNull(setup).id();
        return this.setup;
    }

    @Override
    public UUID submit(long member, Captures.Capture capture, String snapshot, URI liveLink, UUID requestKey) {
        var previous = submissions.get(requestKey);
        var sourceKey = previous == null ? UUID.randomUUID() : previous.sourceKey();
        var body = new HashMap<String, Object>(Map.of(
                "kind",
                capture.kind().value(),
                "normalizer",
                capture.indexer().normalizer(),
                "document",
                Base64.getEncoder().encodeToString(snapshot.getBytes(StandardCharsets.UTF_8)),
                "title",
                TITLE,
                "liveLink",
                liveLink,
                "sourceKey",
                sourceKey,
                "requestKey",
                requestKey));
        // A retry sends the draft of its first try, which named no item.
        if (previous == null && !submissions.isEmpty())
            body.put("itemId", submissions.sequencedValues().getFirst().itemId());
        var submitted = Objects.requireNonNull(http.post()
                .uri(workspace + "/host/teams/{team}/submissions", Objects.requireNonNull(team))
                .headers(h -> h.setBearerAuth(editor(member)))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(body)
                .exchange()
                .expectStatus()
                .is2xxSuccessful()
                .expectBody(Submitted.class)
                .returnResult()
                .getResponseBody());
        assertThat(submitted.sourceKey()).isEqualTo(sourceKey);
        submissions.put(requestKey, submitted);
        return submitted.versionId();
    }

    @Override
    public UUID requestReview(long member, UUID version) {
        var requested = http.post()
                .uri(workspace + "/team-projects/{team}/reviews", Objects.requireNonNull(team))
                .headers(h -> h.setBearerAuth(session(member)))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(Map.of("setupId", Objects.requireNonNull(setup), "versionId", version))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(Requested.class)
                .returnResult()
                .getResponseBody();
        var review = Objects.requireNonNull(requested).reviewId();
        reviews.put(version, review);
        return review;
    }

    @Override
    public void runReview(UUID review, List<Captures.Cited> cited) {
        runtime.settleCiting(review, cited.stream().map(Captures.Cited::quote).toList());
    }

    @Override
    public Read readInApp(long member, UUID review) {
        var page = read(session(member), "/reviews/" + review + "/results");
        return observation(page.path("content"), "id", "anchors");
    }

    @Override
    public Read readInEditor(long member, UUID review) {
        var read = read(editor(member), "/host/teams/" + team + "/reviews/" + review);
        return observation(read.path("observations"), "observationId", "citations");
    }

    private JsonNode read(String token, String path) {
        return Objects.requireNonNull(http.get()
                .uri(workspace + path)
                .headers(h -> h.setBearerAuth(token))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(JsonNode.class)
                .returnResult()
                .getResponseBody());
    }

    private static Read observation(JsonNode observations, String id, String anchors) {
        assertThat(observations).hasSize(1);
        var only = observations.get(0);
        return new Read(
                UUID.fromString(only.path(id).asString()),
                only.path("outcome").asString(),
                only.path("summary").asString(),
                only.path(anchors)
                        .valueStream()
                        .map(anchor -> new Anchor(
                                UUID.fromString(anchor.path("versionId").asString()),
                                anchor.path("elementId").asString(),
                                anchor.path("label").asStringOpt().orElse(null)))
                        .toList());
    }

    private String session(long person) {
        return Objects.requireNonNull(people.get(person));
    }

    /** The session of the person's editor, which the person pairs on its first call. */
    private String editor(long person) {
        return editors.computeIfAbsent(
                person, account -> host.pair(session(account)).accessToken());
    }

    @Override
    public void leave(UUID team, long member) {
        http.delete()
                .uri(workspace + "/team-projects/{team}/members/me", team)
                .headers(h -> h.setBearerAuth(session(member)))
                .exchange()
                .expectStatus()
                .isNoContent()
                .expectBody(Void.class);
    }

    @Override
    public long outsider() {
        return outsider;
    }

    @Override
    public long staff() {
        return staff;
    }

    /** The status of the person's read of the review's observations in the app. */
    @Override
    public int statusFor(long person, UUID review) {
        return http.get()
                .uri(workspace + "/reviews/{review}/results", review)
                .headers(h -> h.setBearerAuth(session(person)))
                .exchange()
                .returnResult(Void.class)
                .getStatus()
                .value();
    }

    @Override
    public String capturedSnapshot(long member, UUID version) {
        return read(session(member), "/team-projects/" + Objects.requireNonNull(team) + "/versions/" + version)
                .path("snapshots")
                .path(0)
                .path("document")
                .asString();
    }

    @Override
    public void withdraw(long member, UUID version) {
        http.delete()
                .uri(workspace + "/team-projects/{team}/versions/{version}", Objects.requireNonNull(team), version)
                .headers(h -> h.setBearerAuth(session(member)))
                .exchange()
                .expectStatus()
                .isNoContent()
                .expectBody(Void.class);
    }

    @Override
    public String comparison(long member, UUID review) {
        return read(session(member), "/reviews/" + review + "/compare")
                .path("comparison")
                .asString();
    }

    @Override
    public Map<String, Answer> reads(long person) {
        String project = "/team-projects/" + Objects.requireNonNull(team);
        var reads = new LinkedHashMap<String, Answer>();
        reads.put("versions", answer(session(person), project + "/versions"));
        reads.put("reviews", answer(session(person), project + "/reviews"));
        reads.put("decisions", answer(session(person), project + "/decisions"));
        // Only an editor that the person paired can read there; pairing one now would add a session.
        String editor = editors.get(person);
        if (editor != null) {
            reads.put(EDITOR_TEAMS, answerAt(editor, "/host/teams"));
            reads.put("editor team", answer(editor, "/host/teams/" + team));
            var source = submissions.sequencedValues().getFirst().sourceKey();
            reads.put(
                    "editor latest review", answer(editor, "/host/teams/" + team + "/latest-review?source=" + source));
        }
        int number = 0;
        for (var submission : submissions.values()) {
            UUID version = submission.versionId();
            String name = "version " + ++number;
            reads.put(name, answer(session(person), project + "/versions/" + version));
            UUID review = reviews.get(version);
            if (review == null) continue;
            reads.put("review of " + name, answer(session(person), "/reviews/" + review + "/results"));
            reads.put("comparison of " + name, answer(session(person), "/reviews/" + review + "/compare"));
            reads.put("discussion of " + name, answer(session(person), "/reviews/" + review + "/discussion"));
            reads.put("detail of review of " + name, answer(session(person), "/reviews/" + review));
            reads.put(
                    "coverage of review of " + name,
                    answer(session(person), project + "/reviews/" + review + "/coverage"));
            if (editor != null)
                reads.put("editor review of " + name, answer(editor, "/host/teams/" + team + "/reviews/" + review));
        }
        return reads;
    }

    /** A read in the workspace whatever its status, with every text of its body. */
    private Answer answer(String token, String path) {
        return answerAt(token, workspace + path);
    }

    private Answer answerAt(String token, String uri) {
        var result = http.get()
                .uri(uri)
                .headers(h -> h.setBearerAuth(token))
                .exchange()
                .expectBody(JsonNode.class)
                .returnResult();
        var texts = new ArrayList<String>();
        var body = result.getResponseBody();
        if (body != null) texts(body, texts);
        return new Answer(result.getStatus().value(), texts);
    }

    private static void texts(JsonNode node, List<String> into) {
        if (node.isString()) into.add(node.asString());
        for (var child : node) texts(child, into);
    }
}
