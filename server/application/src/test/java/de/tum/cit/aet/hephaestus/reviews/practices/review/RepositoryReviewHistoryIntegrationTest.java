package de.tum.cit.aet.hephaestus.reviews.practices.review;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import de.tum.cit.aet.hephaestus.core.web.CursorPageDTO;
import de.tum.cit.aet.hephaestus.core.web.OffsetPageDTO;
import de.tum.cit.aet.hephaestus.integration.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.reviews.practices.review.ReviewSandboxStub.Judgement;
import de.tum.cit.aet.hephaestus.reviews.practices.review.dto.ReviewAudienceDTO;
import de.tum.cit.aet.hephaestus.reviews.practices.review.dto.ReviewContentState;
import de.tum.cit.aet.hephaestus.reviews.practices.review.dto.ReviewCoverageFileDTO;
import de.tum.cit.aet.hephaestus.reviews.practices.review.dto.ReviewDetailDTO;
import de.tum.cit.aet.hephaestus.reviews.practices.review.dto.ReviewFileCoverageDTO;
import de.tum.cit.aet.hephaestus.reviews.practices.review.dto.ReviewPairDTO;
import de.tum.cit.aet.hephaestus.reviews.practices.review.dto.ReviewPairStatus;
import de.tum.cit.aet.hephaestus.reviews.practices.review.dto.ReviewSummaryDTO;
import de.tum.cit.aet.hephaestus.reviews.practices.review.schedule.ReviewBatchDriver;
import de.tum.cit.aet.hephaestus.reviews.practices.review.schedule.ReviewScheduler;
import de.tum.cit.aet.hephaestus.reviews.practices.review.schedule.dto.ReviewScheduleInputDTO;
import de.tum.cit.aet.hephaestus.reviews.practices.scan.dto.JudgedScanReportItemDTO;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ReviewStopReason;
import de.tum.cit.aet.hephaestus.testconfig.ScheduledLocks;
import de.tum.cit.aet.hephaestus.workspaces.Membership;
import de.tum.cit.aet.hephaestus.workspaces.practices.spi.ReviewAudience;
import de.tum.cit.aet.hephaestus.workspaces.practices.spi.ReviewCadence;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;
import org.assertj.core.groups.Tuple;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.reactive.server.WebTestClient;
import tools.jackson.databind.JsonNode;

/**
 * A repository has one history, whoever starts its reviews (ADR 0167). The recurring check and an admin's request judge
 * one commit alike and land in that history, also when the budget ends early, and only the audience decides who reads
 * what a review found.
 */
@Tag("integration")
class RepositoryReviewHistoryIntegrationTest extends ScanEndToEndFixtures {

    private static final BigDecimal BUDGET = new BigDecimal("7.5");
    private static final String FILES = "clear-files";
    private static final String MAIN = "src/Main.java";
    private static final String UTIL = "src/Util.java";
    private static final String SUMMARY = "Name what the helper is for";

    @Autowired
    private WebTestClient http;

    @Autowired
    private JdbcClient client;

    @Autowired
    private ReviewScheduler scheduler;

    @Autowired
    private ReviewBatchDriver batches;

    @Test
    void shouldJudgeOneCommitAlikeInOneHistoryWhenTheRecurringCheckAndARequestReviewIt() throws Exception {
        var upstream = repository();
        sandbox.judgeFiles((slug, path) -> path.equals(UTIL) ? Judgement.notMet(SUMMARY) : Judgement.met());

        // Each review is read right after it closes: a later review's results make the earlier ones stale.
        var scheduled = recurringCheck(upstream, BUDGET);
        assertThat(awaitClosed(scheduled)).as("%s", sandbox.calls).containsEntry("status", "COMPLETE");
        var scheduledOutcomes = outcomes(scheduled);
        var scheduledVersions = fileVersions(scheduled);
        var scheduledProblems = problemRows(scheduled);
        var scheduledFindings = sarifResults(scheduled);
        var requested = scan(upstream, false, BUDGET);
        assertThat(awaitClosed(requested)).as("%s", sandbox.calls).containsEntry("status", "COMPLETE");

        assertThat(scheduledOutcomes)
                .containsExactlyInAnyOrder(
                        tuple(MAIN, FILES, ResultOutcome.MET, 0), tuple(UTIL, FILES, ResultOutcome.NOT_MET, 1))
                .containsExactlyInAnyOrderElementsOf(outcomes(requested));
        assertThat(scheduledVersions)
                .as("one commit holds one version of each file")
                .containsOnlyKeys(MAIN, UTIL)
                .isEqualTo(fileVersions(requested));
        assertThat(scheduledProblems)
                .containsExactly(tuple(UTIL, FILES, SUMMARY))
                .isEqualTo(problemRows(requested));
        assertThat(scheduledFindings)
                .containsExactly(tuple(FILES, SUMMARY, UTIL, "class Util {}"))
                .isEqualTo(sarifResults(requested));
        assertThat(baseline(requested)).as("the request continues the history").isEqualTo(scheduled.id());

        assertThat(history(upstream))
                .extracting(
                        ReviewSummaryDTO::id,
                        ReviewSummaryDTO::origin,
                        ReviewSummaryDTO::status,
                        ReviewSummaryDTO::itemVersion,
                        ReviewSummaryDTO::audience)
                .containsExactly(
                        tuple(
                                requested.id(),
                                ReviewOrigin.REQUEST,
                                ReviewStatus.COMPLETE,
                                upstream.commit(),
                                new ReviewAudienceDTO(ReviewAudience.OPERATIONAL, null)),
                        tuple(
                                scheduled.id(),
                                ReviewOrigin.SCHEDULE,
                                ReviewStatus.COMPLETE,
                                upstream.commit(),
                                new ReviewAudienceDTO(ReviewAudience.OPERATIONAL, null)));
    }

    @Test
    void shouldContinueWithTheUnreachedFileWhenTheBudgetEndedTheEarlierReview() throws Exception {
        var upstream = repository();
        sandbox.judgeFiles((slug, path) -> Judgement.notMet(SUMMARY));
        var budget = oneFileBudget();

        var scheduled = recurringCheck(upstream, budget);
        awaitClosed(scheduled);
        var requested = scan(upstream, false, budget);
        awaitClosed(requested);

        assertStoppedAfterOneFile(upstream, scheduled, MAIN, UTIL);
        // The history is shared, so the request starts with the file that the recurring check did not reach.
        assertStoppedAfterOneFile(upstream, requested, UTIL, MAIN);
    }

    private void assertStoppedAfterOneFile(Upstream upstream, Scan partial, String judged, String unreached) {
        var detail = read(upstream.admin(), upstream, review(partial), ReviewDetailDTO.class);
        assertThat(detail.status()).as("%s", sandbox.calls).isEqualTo(ReviewStatus.PARTIAL);
        assertThat(detail.stopReason()).isEqualTo(ReviewStopReason.BUDGET);
        var coverage = read(upstream.admin(), upstream, review(partial) + "/coverage", ReviewFileCoverageDTO.class);
        assertThat(coverage.files())
                .extracting(
                        ReviewCoverageFileDTO::path,
                        file -> pair(file).status(),
                        file -> pair(file).reason())
                .as("a file that the review did not reach is not a file without problems")
                .containsExactlyInAnyOrder(
                        tuple(judged, ReviewPairStatus.JUDGED, null),
                        tuple(unreached, ReviewPairStatus.NOT_REVIEWED, "BUDGET"));
        assertThat(problemRows(partial)).containsExactly(tuple(judged, FILES, SUMMARY));
    }

    @Test
    void shouldShowATeamsRepositoryReviewToItsMembersAndOnlyItsStatusToAnAdminOutside() throws Exception {
        var upstream = repository();
        var member = member(upstream, "team-member");
        var outsider = member(upstream, "outside-member");
        // The audience guard admits an active account only, and a fixture's person has never signed in.
        for (User reader : List.of(member, outsider, upstream.admin()))
            jdbc.update("UPDATE account SET status = 'ACTIVE' WHERE id = ?", accountId(reader));
        sandbox.judgeFiles((slug, path) -> Judgement.notMet(SUMMARY));
        var reviewed = scan(upstream, false, BUDGET);
        assertThat(awaitClosed(reviewed)).as("%s", sandbox.calls).containsEntry("status", "COMPLETE");
        for (String content : contentOf(reviewed))
            get(upstream.admin(), upstream, content).expectStatus().isOk().expectBody(Void.class);

        // No route starts a team's review of a repository yet, so the closed review becomes the one that it would
        // leave.
        var rows = new TeamReviewRows(client);
        long workspace = upstream.workspace().getId();
        rows.teamMentoring(workspace, true);
        var team = rows.team(workspace, accountId(member));
        rows.audience(reviewed.id(), "REPOSITORY_COMMIT", ReviewAudience.TEAM, team);

        var outside = read(upstream.admin(), upstream, review(reviewed), ReviewDetailDTO.class);
        assertThat(outside.contentState()).isEqualTo(ReviewContentState.HIDDEN);
        assertThat(outside.status()).isEqualTo(ReviewStatus.COMPLETE);
        assertThat(outside.itemVersion()).isNull();
        assertThat(outside.practices()).isEmpty();
        assertThat(outside.results()).isNull();
        for (String content : contentOf(reviewed)) refused(upstream.admin(), upstream, content, HttpStatus.NOT_FOUND);

        String teamReviews = "/team-projects/" + team + "/reviews";
        var own = read(member, upstream, "/reviews/" + reviewed.id(), ReviewDetailDTO.class);
        assertThat(own.contentState()).isEqualTo(ReviewContentState.SHOWN);
        assertThat(own.itemVersion()).isEqualTo(upstream.commit());
        assertThat(get(member, upstream, teamReviews)
                        .expectStatus()
                        .isOk()
                        .expectBody(new ParameterizedTypeReference<CursorPageDTO<ReviewSummaryDTO>>() {})
                        .returnResult()
                        .getResponseBody())
                .isNotNull()
                .satisfies(page -> assertThat(page.content())
                        .extracting(ReviewSummaryDTO::id)
                        .containsExactly(reviewed.id()));
        assertThat(read(member, upstream, teamReviews + "/" + reviewed.id() + "/coverage", ReviewFileCoverageDTO.class)
                        .files())
                .extracting(ReviewCoverageFileDTO::path)
                .containsExactly(MAIN, UTIL);

        for (User other : List.of(outsider, upstream.admin()))
            for (String path :
                    List.of("/reviews/" + reviewed.id(), teamReviews, teamReviews + "/" + reviewed.id() + "/coverage"))
                refused(other, upstream, path, HttpStatus.NOT_FOUND);
        refused(member, upstream, review(reviewed), HttpStatus.FORBIDDEN);

        rows.join(workspace, team, accountId(upstream.admin()));
        assertThat(read(upstream.admin(), upstream, review(reviewed), ReviewDetailDTO.class)
                        .contentState())
                .as("an admin who joins the team")
                .isEqualTo(ReviewContentState.SHOWN);
        for (String content : contentOf(reviewed))
            get(upstream.admin(), upstream, content).expectStatus().isOk().expectBody(Void.class);
    }

    private Upstream repository() throws Exception {
        var upstream = upstream(Map.of(MAIN, "class Main {}\n", UTIL, "class Util {}\n"));
        practice(upstream.workspace(), FILES, List.of("src/**"), List.of());
        return upstream;
    }

    private User member(Upstream upstream, String name) {
        User user = persistUser(upstream.workspace().getWorkspaceSlug() + "-" + name);
        ensureMembership(upstream.workspace(), user, Membership.WorkspaceRole.MEMBER);
        return user;
    }

    /**
     * Schedules the workspace's repositories as an admin does, makes the first check due, and runs the passes that a
     * scheduler runs outside the test profile until the check asks for its review.
     */
    private Scan recurringCheck(Upstream upstream, BigDecimal budgetUsd) {
        http.post()
                .uri(
                        "/workspaces/{slug}/practices/review-schedules",
                        upstream.workspace().getWorkspaceSlug())
                .headers(headers -> headers.setBearerAuth(token(upstream.admin())))
                .bodyValue(new ReviewScheduleInputDTO(
                        "scm.repository", ReviewCadence.DAILY, null, true, budgetUsd.toPlainString()))
                .exchange()
                .expectStatus()
                .isCreated()
                .expectBody(Void.class);
        long workspace = upstream.workspace().getId();
        jdbc.update("UPDATE review_schedule SET next_run_at = now() WHERE workspace_id = ?", workspace);
        ScheduledLocks.free(jdbc, ReviewScheduler.class, "tick");
        scheduler.tick();
        ScheduledLocks.free(jdbc, ReviewBatchDriver.class, "tick");
        batches.tick();
        var started = jdbc.queryForList(
                "SELECT id FROM review WHERE workspace_id = ? AND batch_id IS NOT NULL", UUID.class, workspace);
        assertThat(started).as("one due check, one review of the repository").hasSize(1);
        return new Scan(workspace, started.getFirst());
    }

    private List<Tuple> outcomes(Scan scan) {
        return items(scan).stream()
                .map(JudgedScanReportItemDTO.class::cast)
                .map(item -> tuple(item.item().path(), item.practiceSlug(), item.outcome(), item.problemCount()))
                .toList();
    }

    private Map<String, String> fileVersions(Scan scan) {
        return items(scan).stream()
                .map(JudgedScanReportItemDTO.class::cast)
                .collect(Collectors.toMap(
                        item -> Objects.requireNonNull(item.item().path()), JudgedScanReportItemDTO::itemVersion));
    }

    private List<Tuple> problemRows(Scan scan) {
        return problems(scan).stream()
                .map(problem -> tuple(
                        problem.item().path(),
                        problem.practiceSlug(),
                        problem.problem().summary()))
                .toList();
    }

    /** What the SARIF says of the code. The ids and the baseline differ between two reviews of one commit. */
    private List<Tuple> sarifResults(Scan scan) {
        return mapper.readTree(rawSarif(scan))
                .path("runs")
                .path(0)
                .path("results")
                .valueStream()
                .map(result -> {
                    JsonNode location = result.path("locations").path(0).path("physicalLocation");
                    return tuple(
                            result.path("ruleId").asString(),
                            result.path("message").path("text").asString(),
                            location.path("artifactLocation").path("uri").asString(),
                            location.path("region").path("snippet").path("text").asString());
                })
                .toList();
    }

    private static ReviewPairDTO pair(ReviewCoverageFileDTO file) {
        assertThat(file.pairs()).hasSize(1);
        return file.pairs().getFirst();
    }

    private List<ReviewSummaryDTO> history(Upstream upstream) {
        return Objects.requireNonNull(get(
                                upstream.admin(),
                                upstream,
                                "/practices/reviews?itemId="
                                        + upstream.repository().itemId())
                        .expectStatus()
                        .isOk()
                        .expectBody(new ParameterizedTypeReference<OffsetPageDTO<ReviewSummaryDTO>>() {})
                        .returnResult()
                        .getResponseBody())
                .content();
    }

    private static String review(Scan scan) {
        return "/practices/reviews/" + scan.id();
    }

    /** Every admin route that returns what the review found. */
    private static List<String> contentOf(Scan scan) {
        String report = "/practices/scans/" + scan.id() + "/report";
        return List.of(review(scan) + "/coverage", report, report + "/items", report + "/problems", report + "/sarif");
    }

    private void refused(User reader, Upstream upstream, String path, HttpStatus status) {
        get(reader, upstream, path).expectStatus().isEqualTo(status).expectBody(Void.class);
    }

    private <T> T read(User reader, Upstream upstream, String path, Class<T> type) {
        return Objects.requireNonNull(get(reader, upstream, path)
                .expectStatus()
                .isOk()
                .expectBody(type)
                .returnResult()
                .getResponseBody());
    }

    private WebTestClient.ResponseSpec get(User reader, Upstream upstream, String path) {
        return http.get()
                .uri("/workspaces/{slug}" + path, upstream.workspace().getWorkspaceSlug())
                .headers(headers -> headers.setBearerAuth(token(reader)))
                .exchange();
    }

    private String token(User user) {
        return "mock-jwt-member-" + accountId(user);
    }
}
