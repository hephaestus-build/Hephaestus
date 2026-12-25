package de.tum.cit.aet.hephaestus.reviews.review;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelRoutes;
import de.tum.cit.aet.hephaestus.platform.web.CursorPageDTO;
import de.tum.cit.aet.hephaestus.platform.web.OffsetPageDTO;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewSandboxStub.Judgement;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewAudienceDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewContentState;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewCoverageFileDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewDetailDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewFileCoverageDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewPairDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewPairStatus;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewRequestedDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewSummaryDTO;
import de.tum.cit.aet.hephaestus.reviews.review.schedule.ReviewBatchDriver;
import de.tum.cit.aet.hephaestus.reviews.review.schedule.ReviewBatchProperties;
import de.tum.cit.aet.hephaestus.reviews.review.schedule.ReviewBatchRepository;
import de.tum.cit.aet.hephaestus.reviews.review.schedule.ReviewBatchScopeQuery;
import de.tum.cit.aet.hephaestus.reviews.review.schedule.ReviewBatchSpend;
import de.tum.cit.aet.hephaestus.reviews.review.schedule.ReviewBatchSubmitter;
import de.tum.cit.aet.hephaestus.reviews.review.schedule.ReviewScheduleBatchOpener;
import de.tum.cit.aet.hephaestus.reviews.review.schedule.ReviewScheduleRepository;
import de.tum.cit.aet.hephaestus.reviews.review.schedule.ReviewScheduler;
import de.tum.cit.aet.hephaestus.reviews.review.schedule.dto.ReviewScheduleInputDTO;
import de.tum.cit.aet.hephaestus.reviews.scan.dto.JudgedScanReportItemDTO;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewBudget;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStopReason;
import de.tum.cit.aet.hephaestus.work.registry.ScanScopes;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.workspaces.Membership;
import de.tum.cit.aet.hephaestus.workspaces.spi.ReviewAudience;
import de.tum.cit.aet.hephaestus.workspaces.spi.ReviewCadence;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceQueries;
import java.math.BigDecimal;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;
import org.assertj.core.groups.Tuple;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.data.domain.Pageable;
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

    /** The history of one repository, which the first test makes. */
    private static @Nullable History history;

    @Autowired
    private WebTestClient http;

    @Autowired
    private JdbcClient client;

    @Test
    void shouldRejectInvalidRequestsAndReplayOnlyTheSameBodyWhenAnAdminRequestsARepositoryReview() throws Exception {
        var upstream = history().upstream();
        var earlier = reviewIds(upstream);
        var other = repository();
        requestReview(
                        upstream,
                        UUID.randomUUID(),
                        Map.of(
                                "repositoryItemId",
                                Long.toString(other.repository().itemId()),
                                "budgetUsd",
                                BUDGET.toPlainString()))
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
        assertThat(reviewIds(upstream)).containsExactlyInAnyOrderElementsOf(earlier);
        assertThat(reviewIds(other)).isEmpty();

        requestReview(
                        upstream,
                        UUID.randomUUID(),
                        Map.of(
                                "repositoryItemId",
                                Long.toString(upstream.repository().itemId())))
                .expectStatus()
                .isBadRequest()
                .expectBody(Void.class);
        assertThat(reviewIds(upstream)).containsExactlyInAnyOrderElementsOf(earlier);
        sandbox.judgeFiles((slug, path) -> Judgement.met());
        var key = UUID.randomUUID();
        var item = Long.toString(upstream.repository().itemId());
        var body = Map.of("repositoryItemId", item, "budgetUsd", BUDGET.toPlainString());
        var accepted = requestReview(upstream, key, body)
                .expectStatus()
                .isAccepted()
                .expectBody(ReviewRequestedDTO.class)
                .returnResult();
        var id = Objects.requireNonNull(accepted.getResponseBody()).reviewId();
        assertThat(Objects.requireNonNull(accepted.getResponseHeaders().getLocation())
                        .getPath())
                .endsWith("/workspaces/" + upstream.workspace().getWorkspaceSlug() + "/practices/reviews/" + id);
        long workspace = upstream.workspace().getId();
        var requested = new ArrayList<>(earlier);
        requested.add(id);
        assertThat(earlier).doesNotContain(id);
        assertThat(reviewIds(upstream)).containsExactlyInAnyOrderElementsOf(requested);
        var row = jdbc.queryForMap(
                "SELECT item_id, kind, budget_usd, requested_by_id FROM review WHERE workspace_id = ? AND id = ?",
                workspace,
                id);
        assertThat(row)
                .containsEntry("item_id", upstream.repository().itemId())
                .containsEntry("kind", "SCAN")
                .containsEntry("requested_by_id", accountId(upstream.admin()));
        assertThat((BigDecimal) row.get("budget_usd")).isEqualByComparingTo(BUDGET);

        requestReview(upstream, key, body)
                .expectStatus()
                .isAccepted()
                .expectBody()
                .jsonPath("$.reviewId")
                .isEqualTo(id.toString());
        assertThat(reviewIds(upstream)).containsExactlyInAnyOrderElementsOf(requested);

        requestReview(upstream, key, Map.of("repositoryItemId", item, "budgetUsd", "8"))
                .expectStatus()
                .isEqualTo(HttpStatus.CONFLICT)
                .expectBody()
                .jsonPath("$.reviewId")
                .isEqualTo(id.toString());
        assertThat(reviewIds(upstream)).containsExactlyInAnyOrderElementsOf(requested);
        awaitClosed(new Scan(workspace, id));
    }

    private WebTestClient.ResponseSpec requestReview(Upstream upstream, UUID key, Map<String, String> body) {
        return http.post()
                .uri(
                        "/workspaces/{slug}/practices/reviews",
                        upstream.workspace().getWorkspaceSlug())
                .headers(headers -> headers.setBearerAuth(token(upstream.admin())))
                .header("Idempotency-Key", key.toString())
                .bodyValue(body)
                .exchange();
    }

    private List<@Nullable UUID> reviewIds(Upstream upstream) {
        return jdbc.queryForList(
                "SELECT id FROM review WHERE workspace_id = ?",
                UUID.class,
                upstream.workspace().getId());
    }

    /** What a review said when it closed: a later review's results make the earlier ones stale. */
    private record Closed(
            Scan scan,
            Map<String, @Nullable Object> status,
            List<Tuple> problems,
            List<Tuple> findings,
            ReviewDetailDTO detail,
            ReviewFileCoverageDTO coverage) {}

    /** The outcomes and the file versions of a review that judged every file, and the files in the order it took. */
    private record Judged(Closed review, List<Tuple> outcomes, Map<String, String> versions, List<String> order) {}

    /**
     * Three reviews of one repository, each the baseline of the next: a request with a budget for one file, then the
     * recurring check and a request of a later commit.
     *
     * @param listed the list of the repository's reviews after the last one
     */
    private record History(
            Upstream upstream,
            Closed part,
            String pushed,
            Judged scheduled,
            Judged requested,
            List<ReviewSummaryDTO> listed) {}

    private History history() throws Exception {
        History made = history;
        if (made != null) return made;
        var upstream = repository();
        judgeOnlyMainNotMet();
        var part = closed(upstream, scan(upstream, false, oneFileBudget()));

        // Each first line stays, so the problem in the first file stays the same problem.
        String pushed = push(upstream, Map.of(MAIN, "class Main {}\n// Starts.\n", UTIL, "class Util {}\n// Helps.\n"));
        schedule(upstream, BUDGET);
        var scheduled = judged(upstream, recurringCheck(upstream));
        var requested = judged(upstream, scan(upstream, false, BUDGET));
        made = new History(upstream, part, pushed, scheduled, requested, history(upstream));
        history = made;
        return made;
    }

    private void judgeOnlyMainNotMet() {
        sandbox.judgeFiles((slug, path) -> path.equals(MAIN) ? Judgement.notMet(SUMMARY) : Judgement.met());
    }

    private Closed closed(Upstream upstream, Scan scan) {
        return new Closed(
                scan,
                awaitClosed(scan),
                problemRows(scan),
                sarifResults(scan),
                read(upstream.admin(), upstream, review(scan), ReviewDetailDTO.class),
                read(upstream.admin(), upstream, review(scan) + "/coverage", ReviewFileCoverageDTO.class));
    }

    private Judged judged(Upstream upstream, Scan scan) {
        judgeOnlyMainNotMet();
        var closed = closed(upstream, scan);
        assertThat(closed.status()).as("%s", sandbox.calls).containsEntry("status", "COMPLETE");
        var order = sandbox.judged.stream().map(ReviewSandboxStub.Judged::path).toList();
        return new Judged(closed, outcomes(scan), fileVersions(scan), order);
    }

    @Test
    void shouldJudgeOneCommitAlikeInOneHistoryWhenTheRecurringCheckAndARequestReviewIt() throws Exception {
        var made = history();
        var scheduled = made.scheduled();
        var requested = made.requested();
        UUID scheduledId = scheduled.review().scan().id();

        assertThat(jdbc.queryForObject(
                        "SELECT budget_usd FROM review WHERE workspace_id = ? AND id = ?",
                        BigDecimal.class,
                        made.upstream().workspace().getId(),
                        scheduledId))
                .as("the budget of the schedule")
                .isEqualByComparingTo(BUDGET);
        assertThat(scheduled.outcomes())
                .containsExactlyInAnyOrder(
                        tuple(MAIN, FILES, ResultOutcome.NOT_MET, 1), tuple(UTIL, FILES, ResultOutcome.MET, 0))
                .containsExactlyInAnyOrderElementsOf(requested.outcomes());
        assertThat(scheduled.versions())
                .as("one commit holds one version of each file")
                .containsOnlyKeys(MAIN, UTIL)
                .isEqualTo(requested.versions());
        assertThat(scheduled.review().problems())
                .containsExactly(tuple(MAIN, FILES, SUMMARY))
                .isEqualTo(requested.review().problems());
        assertThat(scheduled.review().findings())
                .containsExactly(tuple(FILES, SUMMARY, MAIN, "class Main {}"))
                .isEqualTo(requested.review().findings());
        // Two separate histories would pass every comparison above.
        assertThat(baseline(requested.review().scan()))
                .as("the request continues the history")
                .isEqualTo(scheduledId);

        assertThat(made.listed())
                .extracting(
                        ReviewSummaryDTO::id,
                        ReviewSummaryDTO::origin,
                        ReviewSummaryDTO::status,
                        ReviewSummaryDTO::itemVersion,
                        ReviewSummaryDTO::audience)
                .containsExactly(
                        tuple(
                                requested.review().scan().id(),
                                ReviewOrigin.REQUEST,
                                ReviewStatus.COMPLETE,
                                made.pushed(),
                                new ReviewAudienceDTO(ReviewAudience.OPERATIONAL, null)),
                        tuple(
                                scheduledId,
                                ReviewOrigin.SCHEDULE,
                                ReviewStatus.COMPLETE,
                                made.pushed(),
                                new ReviewAudienceDTO(ReviewAudience.OPERATIONAL, null)),
                        tuple(
                                made.part().scan().id(),
                                ReviewOrigin.REQUEST,
                                ReviewStatus.PARTIAL,
                                made.upstream().commit(),
                                new ReviewAudienceDTO(ReviewAudience.OPERATIONAL, null)));
    }

    @Test
    void shouldContinueWithTheUnreachedFileWhenTheBudgetEndedTheEarlierReview() throws Exception {
        var made = history();
        var partial = made.part();
        var detail = partial.detail();
        assertThat(detail.status()).isEqualTo(ReviewStatus.PARTIAL);
        assertThat(detail.stopReason()).isEqualTo(ReviewStopReason.BUDGET);
        assertThat(detail.itemVersion()).isEqualTo(made.upstream().commit());
        assertThat(partial.coverage().files())
                .extracting(
                        ReviewCoverageFileDTO::path,
                        file -> pair(file).status(),
                        file -> pair(file).reason())
                .as("a file that the review did not reach is not a file without problems")
                .containsExactlyInAnyOrder(
                        tuple(MAIN, ReviewPairStatus.JUDGED, null),
                        tuple(UTIL, ReviewPairStatus.NOT_REVIEWED, "BUDGET"));
        assertThat(partial.problems()).containsExactly(tuple(MAIN, FILES, SUMMARY));

        var next = made.scheduled();
        assertThat(baseline(next.review().scan())).isEqualTo(partial.scan().id());
        assertThat(next.review().detail().itemVersion()).as("the pushed commit").isEqualTo(made.pushed());
        // The history is shared, so the recurring check starts with the file that the request did not reach.
        assertThat(next.order()).containsExactly(UTIL, MAIN);
    }

    @Test
    void shouldShowATeamsRepositoryReviewToItsMembersAndOnlyItsStatusToAnAdminOutside() throws Exception {
        var made = history();
        var upstream = made.upstream();
        var reviewed = made.part().scan();
        var member = member(upstream, "team-member");
        var outsider = member(upstream, "outside-member");
        // The audience guard admits an active account only, and a fixture's person has never signed in.
        for (User reader : List.of(member, outsider, upstream.admin()))
            jdbc.update("UPDATE account SET status = 'ACTIVE' WHERE id = ?", accountId(reader));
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
        assertThat(outside.status()).isEqualTo(ReviewStatus.PARTIAL);
        assertThat(outside.itemVersion()).isNull();
        assertThat(outside.practices()).isEmpty();
        assertThat(outside.results()).isNull();
        assertThat(history(upstream))
                .as("the list names the team's review to an admin outside the team, without what it reviewed")
                .filteredOn(row -> row.id().equals(reviewed.id()))
                .singleElement()
                .satisfies(row -> {
                    assertThat(row.contentState()).isEqualTo(ReviewContentState.HIDDEN);
                    assertThat(row.itemVersion()).isNull();
                });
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
                .containsExactlyInAnyOrder(MAIN, UTIL);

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

    /** Schedules the workspace's repositories as an admin does. */
    private void schedule(Upstream upstream, BigDecimal budgetUsd) {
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
    }

    /**
     * Makes the check of the scheduled repositories due, and runs the passes that a scheduler runs outside the test
     * profile until the check asks for its review.
     */
    private Scan recurringCheck(Upstream upstream) {
        long workspace = upstream.workspace().getId();
        assertThat(jdbc.update("UPDATE review_schedule SET next_run_at = now() WHERE workspace_id = ?", workspace))
                .isOne();
        openDueSchedules(workspace);
        advanceBatches(workspace);
        var started = jdbc.queryForList(
                "SELECT id FROM review WHERE workspace_id = ? AND batch_id IS NOT NULL", UUID.class, workspace);
        assertThat(started).as("one due check, one review of the repository").hasSize(1);
        return new Scan(workspace, Objects.requireNonNull(started.getFirst()));
    }

    /**
     * One pass of the scheduler over the due schedules of this workspace. A pass over the instance would also open those
     * of a test beside this one.
     */
    private void openDueSchedules(long workspace) {
        var schedules = beans.getBean(ReviewScheduleRepository.class);
        var own = mock(ReviewScheduleRepository.class, delegatesTo(schedules));
        doAnswer(call -> schedules.findDue(call.getArgument(0), Pageable.unpaged()).stream()
                        .filter(schedule -> schedule.getWorkspaceId() == workspace)
                        .toList())
                .when(own)
                .findDue(any(), any());
        new ReviewScheduler(own, beans.getBean(ReviewScheduleBatchOpener.class)).tick();
    }

    /** One pass of the driver over the running batches of this workspace: a pass takes only the first few of them. */
    private void advanceBatches(long workspace) {
        var batches = beans.getBean(ReviewBatchRepository.class);
        var own = mock(ReviewBatchRepository.class, delegatesTo(batches));
        doAnswer(call -> batches.findByStatusOrderByUpdatedAtAscIdAsc(call.getArgument(0), Pageable.unpaged()).stream()
                        .filter(batch -> batch.getWorkspaceId() == workspace)
                        .toList())
                .when(own)
                .findByStatusOrderByUpdatedAtAscIdAsc(any(), any());
        doReturn(List.of()).when(own).findByStatusAndPauseReasonNotOrderByUpdatedAtAscIdAsc(any(), any(), any());
        new ReviewBatchDriver(
                        own,
                        beans.getBean(ReviewBatchScopeQuery.class),
                        beans.getBean(ReviewBatchSubmitter.class),
                        beans.getBean(WorkspaceQueries.class),
                        beans.getBean(ReviewBudget.class),
                        beans.getBean(RunModelRoutes.class),
                        beans.getBean(ReviewBatchProperties.class),
                        beans.getBean(Clock.class),
                        beans.getBean(ReviewRepository.class),
                        beans.getBean(ReviewBatchSpend.class),
                        beans.getBean(ScanScopes.class))
                .tick();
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

    /** The admin routes that refuse a reader who may not see what the review found. The list and the detail hide it. */
    private static List<String> contentOf(Scan scan) {
        String report = "/practices/reviews/" + scan.id() + "/report";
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
