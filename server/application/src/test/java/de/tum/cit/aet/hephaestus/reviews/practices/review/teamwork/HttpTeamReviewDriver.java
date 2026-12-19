package de.tum.cit.aet.hephaestus.reviews.practices.review.teamwork;

import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.http.MediaType;
import org.springframework.test.web.reactive.server.WebTestClient;

/**
 * The journey over HTTP. A method without a route yet fails as a missing step; the pull request that adds the route
 * writes its call here.
 */
final class HttpTeamReviewDriver implements TeamReviewDriver {
    private final WebTestClient http;
    private final String workspace;
    private final String staffToken;
    private final List<Long> people;
    private @Nullable UUID team;
    private @Nullable UUID setup;

    /** {@code people} are the account ids of two current members of the workspace, who join the team. */
    HttpTeamReviewDriver(WebTestClient http, String workspaceSlug, String staffToken, List<Long> people) {
        this.http = http;
        this.workspace = "/workspaces/" + workspaceSlug;
        this.staffToken = staffToken;
        this.people = List.copyOf(people);
    }

    private record Created(UUID id) {}

    private record Requested(UUID reviewId) {}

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
        for (long person : people) {
            http.put()
                    .uri(workspace + "/admin/team-projects/{team}/members/{account}", team, person)
                    .headers(h -> h.setBearerAuth(staffToken))
                    .exchange()
                    .expectStatus()
                    .isNoContent()
                    .expectBody(Void.class);
        }
        return people;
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
    public UUID submit(
            long member, UUID setup, Captures.Capture capture, String snapshot, URI liveLink, UUID requestKey) {
        throw unwritten();
    }

    @Override
    public UUID requestReview(long member, UUID version) {
        var requested = http.post()
                .uri(workspace + "/team-projects/{team}/reviews", Objects.requireNonNull(team))
                .headers(h -> h.setBearerAuth("mock-jwt-user-sub-" + member))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(Map.of("setupId", Objects.requireNonNull(setup), "versionId", version))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(Requested.class)
                .returnResult()
                .getResponseBody();
        return Objects.requireNonNull(requested).reviewId();
    }

    @Override
    public void runReview(UUID review, List<Captures.Cited> cited) {
        throw unwritten();
    }

    @Override
    public Read readInApp(long member, UUID review) {
        throw unwritten();
    }

    @Override
    public Read readInEditor(long member, UUID review) {
        throw unwritten();
    }

    @Override
    public long composerRuns(UUID review) {
        throw unwritten();
    }

    @Override
    public void leave(UUID team, long member) {
        throw unwritten();
    }

    @Override
    public long outsider() {
        throw unwritten();
    }

    @Override
    public int statusFor(long person, UUID review) {
        throw unwritten();
    }

    @Override
    public String capturedSnapshot(long member, UUID version) {
        throw unwritten();
    }

    @Override
    public void withdraw(long member, UUID version) {
        throw unwritten();
    }

    @Override
    public Served served(long person, UUID version) {
        throw unwritten();
    }

    @Override
    public List<UUID> staffList() {
        throw unwritten();
    }

    private static AssertionError unwritten() {
        return new AssertionError("This step has no code yet");
    }
}
