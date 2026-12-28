package de.tum.cit.aet.hephaestus.reviews.review;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.platform.web.CursorPageDTO;
import de.tum.cit.aet.hephaestus.platform.web.OffsetPageDTO;
import de.tum.cit.aet.hephaestus.practices.contract.ReadNeed;
import de.tum.cit.aet.hephaestus.practices.version.DefinitionTestFixtures;
import de.tum.cit.aet.hephaestus.practices.version.PracticeDefinition;
import de.tum.cit.aet.hephaestus.practices.version.PracticeReadSource;
import de.tum.cit.aet.hephaestus.practices.version.PracticeReads;
import de.tum.cit.aet.hephaestus.practices.version.PracticeVersionService;
import de.tum.cit.aet.hephaestus.reviews.adapter.EvidenceFolderPersonDataCatalog;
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
import de.tum.cit.aet.hephaestus.reviews.review.schedule.ReviewScheduler;
import de.tum.cit.aet.hephaestus.reviews.review.schedule.dto.ReviewScheduleInputDTO;
import de.tum.cit.aet.hephaestus.reviews.scan.dto.JudgedScanReportItemDTO;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStopReason;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.ScheduledLocks;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.evidence.ClasspathSourceCatalogRegistry;
import de.tum.cit.aet.hephaestus.work.evidence.SourceKind;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.Issue;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequestRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.spi.ItemRegistration;
import de.tum.cit.aet.hephaestus.workspaces.Membership;
import de.tum.cit.aet.hephaestus.workspaces.spi.ReviewAudience;
import de.tum.cit.aet.hephaestus.workspaces.spi.ReviewCadence;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.stream.Collectors;
import org.assertj.core.groups.Tuple;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.support.TransactionTemplate;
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

    @Autowired
    private RepositoryRepository repositories;

    @Autowired
    private ItemIndexService itemWriter;

    @Autowired
    private PullRequestRepository pulls;

    @Autowired
    private PracticeVersionService versions;

    private SavedCaseDTO keepCheckout(Upstream upstream) throws Exception {
        var ws = upstream.workspace().getId();
        var account = accountRepository.findById(accountId(upstream.admin())).orElseThrow();
        account.claim();
        accountRepository.saveAndFlush(account);
        var repository = repositories
                .findById(Objects.requireNonNull(upstream.repository().sourceId()))
                .orElseThrow();
        var author = member(upstream, "maker");
        String head = push(upstream, Map.of(MAIN, "class Main { int n; }"));
        jdbc.update("""
            INSERT INTO git_commit(sha,message,authored_at,committed_at,additions,deletions,changed_files,repository_id,
                 author_id,committer_id,author_email,committer_email)
            VALUES (?,'Work',now(),now(),0,0,0,?,?,?,'test@example.com','test@example.com')
            """, head, repository.getId(), author.getId(), author.getId());
        var pull = new PullRequest();
        pull.setNativeId(ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE));
        pull.setProviderId(repository.getProviderId());
        pull.setRepository(repository);
        pull.setNumber(32);
        pull.setTitle("A change");
        pull.setBody("Add a counter.");
        pull.setState(Issue.State.OPEN);
        pull.setAuthor(author);
        pull.setHtmlUrl(repository.getHtmlUrl() + "/pull/32");
        pull.setCreatedAt(Instant.now());
        pull.setUpdatedAt(Instant.now());
        pull.setHeadRefOid(head);
        pull.setBaseRefOid(upstream.commit());
        pull.setHeadRefName("topic");
        pull.setBaseRefName("main");
        var item = itemWriter.upsert(new ItemRegistration(
                ws,
                ScmItemEvents.PULL_REQUEST,
                pulls.saveAndFlush(pull).getId(),
                upstream.repository().itemId(),
                null));
        var base = DefinitionTestFixtures.definition(item.kind(), "Describe changes", "Explain what changed.", null);
        var reads = new PracticeReads(
                ClasspathSourceCatalogRegistry.CURRENT_VERSION.value(),
                List.of(
                        new PracticeReadSource(new SourceKind("scm.pull-request.core"), ReadNeed.REQUIRED),
                        new PracticeReadSource(new SourceKind("scm.repository.tree"), ReadNeed.REQUIRED)));
        var definition = new PracticeDefinition(
                base.name(),
                base.reviewOn(),
                null,
                base.about(),
                reads,
                base.reviewedBy(),
                base.criteria(),
                base.script(),
                base.scan(),
                base.lineNotes(),
                base.guidance(),
                null);
        versions.create(new PracticeVersionService.NewPractice(ws, "tree", item.kind(), definition, null, 0, null));
        return Objects.requireNonNull(http.post()
                .uri(
                        "/workspaces/{slug}/practice-trials/cases",
                        upstream.workspace().getWorkspaceSlug())
                .headers(h -> h.setBearerAuth(token(upstream.admin())))
                .bodyValue(Map.of("trial", Map.of("practiceSlug", "tree", "itemId", Long.toString(item.itemId()))))
                .exchange()
                .expectStatus()
                .isCreated()
                .expectBody(SavedCaseDTO.class)
                .returnResult()
                .getResponseBody());
    }

    private List<@Nullable UUID> caseIds(Upstream upstream) {
        return PostgreSQLTestContainer.ownerJdbc()
                .queryForList(
                        "SELECT id FROM calibration_capture WHERE workspace_id=?",
                        UUID.class,
                        upstream.workspace().getId());
    }

    @Test
    void shouldEraseOnlyTheCaseWhoseCheckoutIncludesTheContributor(
            @Autowired TransactionTemplate transactions,
            @Autowired EvidenceFolderPersonDataCatalog copies,
            @Autowired OwnerScope owners)
            throws Exception {
        var first = repository();
        var second = repository();
        var kept = keepCheckout(first);
        var other = keepCheckout(second);
        long owner = accountId(first.admin());
        long repository = Objects.requireNonNull(first.repository().sourceId());
        assertThat(PostgreSQLTestContainer.ownerJdbc()
                        .queryForObject(
                                """
            SELECT dependencies->'repositories' @> jsonb_build_array(CAST(? AS bigint))
              FROM calibration_capture WHERE workspace_id=? AND account_id=?
            """,
                                Boolean.class,
                                repository,
                                first.workspace().getId(),
                                owner))
                .isTrue();
        // This person contributed to the repository but has no role or words in the reviewed change.
        var contributor = member(first, "contributor");
        jdbc.update("""
            INSERT INTO git_commit(sha,message,authored_at,committed_at,additions,deletions,changed_files,repository_id,author_id,committer_id)
            VALUES (?,'Original version',now(),now(),0,0,0,?,?,?)
            """, first.commit(), repository, contributor.getId(), contributor.getId());
        assertThat(caseIds(first)).containsExactly(kept.caseRef());
        var scope = new PersonScope(null, List.of(), List.of(contributor.getId()));
        var store = copies.contributors().stream()
                .filter(c -> c.store().equals("calibration_capture"))
                .map(PersonDataCatalog.Store.class::cast)
                .findFirst()
                .orElseThrow();
        transactions.executeWithoutResult(status -> {
            owners.ofJob(owner);
            var selection = store.select(scope);
            assertThat(selection.rows()).hasSize(1);
            assertThat(store.erase(selection, scope)).isOne();
        });
        assertThat(caseIds(first)).isEmpty();
        assertThat(caseIds(second)).containsExactly(other.caseRef());
    }

    @Test
    void shouldRejectInvalidRequestsAndReplayOnlyTheSameBodyWhenAnAdminRequestsARepositoryReview() throws Exception {
        var upstream = repository();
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
        assertThat(reviewIds(upstream)).isEmpty();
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
        assertThat(reviewIds(upstream)).isEmpty();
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
        assertThat(reviewIds(upstream)).containsExactly(id);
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
        assertThat(reviewIds(upstream)).containsExactly(id);

        requestReview(upstream, key, Map.of("repositoryItemId", item, "budgetUsd", "8"))
                .expectStatus()
                .isEqualTo(HttpStatus.CONFLICT)
                .expectBody()
                .jsonPath("$.reviewId")
                .isEqualTo(id.toString());
        assertThat(reviewIds(upstream)).containsExactly(id);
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
        // Two separate histories would pass every comparison above.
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
        String teamReviews = "/team-projects/" + team + "/reviews";
        assertThat(read(member, upstream, teamReviews + "/" + reviewed.id() + "/coverage", ReviewFileCoverageDTO.class)
                        .files())
                .as("a practice whose feedback is off shows the team nothing")
                .isEmpty();
        jdbc.update("UPDATE practice SET feedback_mode = 'AUTOMATIC' WHERE workspace_id = ?", workspace);

        var outside = read(upstream.admin(), upstream, review(reviewed), ReviewDetailDTO.class);
        assertThat(outside.contentState()).isEqualTo(ReviewContentState.HIDDEN);
        assertThat(outside.status()).isEqualTo(ReviewStatus.COMPLETE);
        assertThat(outside.itemVersion()).isNull();
        assertThat(outside.practices()).isEmpty();
        assertThat(outside.results()).isNull();
        assertThat(history(upstream))
                .as("the list names the team's review to an admin outside the team, without what it reviewed")
                .singleElement()
                .satisfies(row -> {
                    assertThat(row.id()).isEqualTo(reviewed.id());
                    assertThat(row.contentState()).isEqualTo(ReviewContentState.HIDDEN);
                    assertThat(row.itemVersion()).isNull();
                });
        for (String content : contentOf(reviewed)) refused(upstream.admin(), upstream, content, HttpStatus.NOT_FOUND);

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
