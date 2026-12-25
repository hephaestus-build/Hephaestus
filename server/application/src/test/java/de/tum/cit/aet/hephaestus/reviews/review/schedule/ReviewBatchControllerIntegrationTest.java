package de.tum.cit.aet.hephaestus.reviews.review.schedule;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.platform.errors.ProblemType;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.reviews.review.TeamReviewRows;
import de.tum.cit.aet.hephaestus.reviews.review.schedule.dto.ReviewBatchDTO;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewBatchOrigin;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewBatchPauseReason;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewBatchSkipReason;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewBatchStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.work.item.Item;
import de.tum.cit.aet.hephaestus.work.item.ItemRepository;
import de.tum.cit.aet.hephaestus.work.registry.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.workspaces.MembershipService;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

class ReviewBatchControllerIntegrationTest extends BaseIntegrationTest {
    @Autowired
    ReviewIntegrationData data;

    @Autowired
    ReviewBatchRepository batches;

    @Autowired
    WebTestClient http;

    @Autowired
    ItemDescriptorRegistry catalog;

    @Autowired
    ItemRepository items;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    MembershipService memberships;

    @Autowired
    TransactionTemplate transactions;

    Scenario scenario;

    @BeforeEach
    void setUp() {
        scenario = data.scenario();
    }

    String root() {
        return "/workspaces/" + scenario.workspace().getWorkspaceSlug();
    }

    WebTestClient.ResponseSpec get(String path) {
        return http.get()
                .uri(root() + path)
                .headers(h -> h.setBearerAuth(ReviewIntegrationData.memberToken(scenario)))
                .exchange();
    }

    @Test
    void emptyBatchListContainsNoOtherWorkspaceRows() {
        seedBatch(data.scenario(), ReviewBatchStatus.PAUSED, Instant.now());
        get("/practices/review-batches")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.totalElements")
                .isEqualTo(0);
    }

    @Test
    void shouldReturnSkipCountsByReasonInTheBatchList() {
        var batch = seedBatch(scenario, ReviewBatchStatus.COMPLETED, Instant.now());
        batch.recordSkip(ReviewBatchSkipReason.NO_ACTIVE_PRACTICE);
        batches.saveAndFlush(batch);

        get("/practices/review-batches")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.content[?(@.id == '" + batch.getId() + "')].skippedCount")
                .isEqualTo(List.of(1))
                .jsonPath("$.content[?(@.id == '" + batch.getId() + "')].skipReasonCounts[*].reason")
                .isEqualTo(List.of("NO_ACTIVE_PRACTICE"))
                .jsonPath("$.content[?(@.id == '" + batch.getId() + "')].skipReasonCounts[*].count")
                .isEqualTo(List.of(1));
    }

    @ParameterizedTest
    @EnumSource(
            value = ReviewBatchStatus.class,
            names = {"COMPLETED", "CANCELLED", "BUDGET_EXHAUSTED"})
    void shouldReturnConflictWhenAnEndedBatchIsResumed(ReviewBatchStatus status) {
        var now = Instant.now();
        var batch = batches.saveAndFlush(ReviewBatch.builder()
                .id(UUID.randomUUID())
                .workspaceId(scenario.workspace().getId())
                .kind("scm.repository")
                .budgetUsd(BigDecimal.ONE)
                .status(status)
                .origin(ReviewBatchOrigin.SCHEDULE)
                .requestedByAccountId(scenario.account().getId())
                .createdAt(now)
                .updatedAt(now)
                .finishedAt(now)
                .build());
        get("/practices/review-batches?origin=SCHEDULE")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.content[?(@.id == '" + batch.getId() + "')].status")
                .isEqualTo(List.of(status.name()));
        http.patch()
                .uri(root() + "/practices/review-batches/" + batch.getId() + "/status")
                .headers(h -> h.setBearerAuth(ReviewIntegrationData.memberToken(scenario)))
                .header("If-Match", "\"" + batch.getVersion() + "\"")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(Map.of("status", "RUNNING"))
                .exchange()
                .expectStatus()
                .isEqualTo(409)
                .expectBody()
                .jsonPath("$.type")
                .isEqualTo(ProblemType.REVIEW_BATCH_CONFLICT.uri().toString())
                .jsonPath("$.status")
                .isEqualTo(409);
    }

    @Test
    void unauthenticatedBatchCreationIsRejected() {
        http.post()
                .uri(root() + "/practices/review-batches")
                .header("Idempotency-Key", UUID.randomUUID().toString())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(Map.of(
                        "itemKind",
                        "scm.pull_request",
                        "from",
                        Instant.now().minusSeconds(60).toString(),
                        "to",
                        Instant.now().toString()))
                .exchange()
                .expectStatus()
                .isForbidden()
                .expectBody(Void.class);
    }

    private ReviewBatch seedBatch(Scenario owner, ReviewBatchStatus status, Instant at) {
        return batches.saveAndFlush(ReviewBatch.builder()
                .id(UUID.randomUUID())
                .workspaceId(owner.workspace().getId())
                .kind("scm.pull_request")
                .fromAt(at.minusSeconds(60))
                .toAt(at)
                .status(status)
                .pauseReason(status == ReviewBatchStatus.PAUSED ? ReviewBatchPauseReason.BUDGET_EXHAUSTED : null)
                .requestedByAccountId(owner.account().getId())
                .createdAt(at)
                .updatedAt(at)
                .build());
    }

    @Test
    void shouldSelectRunningWorkAfterFiveOlderPausedBatchesAcrossTheInstance() {
        var at = Instant.now();
        var paused = IntStream.range(0, 5)
                .mapToObj(i -> seedBatch(data.scenario(), ReviewBatchStatus.PAUSED, at.minusSeconds(100 + i))
                        .getId())
                .toList();
        var running = seedBatch(scenario, ReviewBatchStatus.RUNNING, at);
        // One snapshot for both reads: other tests start and end running batches between them.
        var snapshot = new TransactionTemplate(Objects.requireNonNull(transactions.getTransactionManager()));
        snapshot.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        snapshot.executeWithoutResult(status -> {
            // The page has five places after the running batches of other tests that are older.
            int before = jdbc.sql("SELECT count(*) FROM review_batch WHERE status = 'RUNNING' AND updated_at < :at")
                    .param("at", Timestamp.from(at))
                    .query(Integer.class)
                    .single();
            assertThat(batches.findByStatusOrderByUpdatedAtAscIdAsc(
                            ReviewBatchStatus.RUNNING, PageRequest.ofSize(before + 5)))
                    .extracting(ReviewBatch::getId)
                    .contains(running.getId())
                    .doesNotContainAnyElementsOf(paused);
        });
    }

    /** A running batch older than a page of finished ones is still the first a page shows. */
    @Test
    void shouldListAReviewOfPastWorkThatIsUnderWayBeforeNewerFinishedOnes() {
        var at = Instant.now();
        var running = seedBatch(scenario, ReviewBatchStatus.RUNNING, at.minusSeconds(3600));
        for (int i = 0; i < 25; i++) seedBatch(scenario, ReviewBatchStatus.COMPLETED, at.minusSeconds(i));
        var schedule = batches.saveAndFlush(ReviewBatch.builder()
                .id(UUID.randomUUID())
                .workspaceId(scenario.workspace().getId())
                .kind("scm.pull_request")
                .origin(ReviewBatchOrigin.SCHEDULE)
                .fromAt(at.minusSeconds(60))
                .toAt(at)
                .status(ReviewBatchStatus.COMPLETED)
                .requestedByAccountId(scenario.account().getId())
                .createdAt(at)
                .updatedAt(at)
                .build());

        var page = batches.pageOf(scenario.workspace().getId(), ReviewBatchOrigin.BACKFILL, PageRequest.ofSize(20));

        assertThat(page.getContent().getFirst().getId()).isEqualTo(running.getId());
        assertThat(page.getContent()).extracting(ReviewBatch::getId).doesNotContain(schedule.getId());
        assertThat(page.getTotalElements()).isEqualTo(26);
    }

    /** ADR 0167 decision 3: acting on a team review is a member's action, so its batch reads as unknown here. */
    @Test
    void shouldAnswerAStatusChangeOfABatchThatHoldsATeamReviewAsUnknownAndChangeNothing() {
        var batch = seedBatch(scenario, ReviewBatchStatus.RUNNING, Instant.now());
        var held = inBatch(batch);
        var rows = new TeamReviewRows(jdbc);
        rows.readBy(
                held,
                rows.team(
                        scenario.workspace().getId(),
                        Objects.requireNonNull(scenario.account().getId())));
        var twin = seedBatch(scenario, ReviewBatchStatus.RUNNING, Instant.now());
        inBatch(twin);

        for (var target : List.of(batch.getId(), UUID.randomUUID()))
            status(target, batch.getVersion(), "CANCELLED")
                    .expectStatus()
                    .isNotFound()
                    .expectBody(Void.class);
        // Before the version check: a stale version answers as unknown too, never 412.
        status(batch.getId(), batch.getVersion() + 7, "PAUSED")
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);

        assertThat(batches.findByIdAndWorkspaceId(
                                batch.getId(), scenario.workspace().getId())
                        .orElseThrow()
                        .getStatus())
                .isEqualTo(ReviewBatchStatus.RUNNING);
        assertThat(jdbc.sql("SELECT cancel_requested FROM review WHERE id = :id")
                        .param("id", held)
                        .query(Boolean.class)
                        .single())
                .isFalse();
        status(twin.getId(), twin.getVersion(), "CANCELLED")
                .expectStatus()
                .isOk()
                .expectBody(Void.class);
    }

    /** A queued review of the scenario's work, backfilled by {@code batch}. */
    private UUID inBatch(ReviewBatch batch) {
        UUID review = data.activeReview(
                        scenario,
                        Objects.requireNonNull(scenario.account().getId()),
                        ReviewStatus.QUEUED,
                        Instant.now(),
                        null)
                .getId();
        jdbc.sql("UPDATE review SET origin = 'BACKFILL', batch_id = :batch WHERE id = :id")
                .param("batch", batch.getId())
                .param("id", review)
                .update();
        return review;
    }

    private WebTestClient.ResponseSpec status(UUID batch, long version, String status) {
        return http.patch()
                .uri(root() + "/practices/review-batches/" + batch + "/status")
                .headers(h -> h.setBearerAuth(ReviewIntegrationData.memberToken(scenario)))
                .header("If-Match", "\"" + version + "\"")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(Map.of("status", status))
                .exchange();
    }

    @Test
    void shouldRecordAnAdminPauseWithItsOwnReason() {
        var batch = seedBatch(scenario, ReviewBatchStatus.RUNNING, Instant.now());
        http.patch()
                .uri(root() + "/practices/review-batches/" + batch.getId() + "/status")
                .headers(h -> h.setBearerAuth(ReviewIntegrationData.memberToken(scenario)))
                .header("If-Match", "\"" + batch.getVersion() + "\"")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(Map.of("status", "PAUSED"))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.pauseReason")
                .isEqualTo("PAUSED_BY_ADMIN");
        assertThat(batches.findByIdAndWorkspaceId(
                                batch.getId(), scenario.workspace().getId())
                        .orElseThrow()
                        .getPauseReason())
                .isEqualTo(ReviewBatchPauseReason.PAUSED_BY_ADMIN);
    }

    @Test
    void shouldReturnTheOriginalEstimateAfterAReplyIsLostEvenIfTheBatchHasMovedOn() {
        var key = UUID.randomUUID();
        var end = Instant.parse("2026-03-01T00:00:00.123456789Z");
        var input = Map.of(
                "itemKind", "scm.pull_request", "from", end.minusSeconds(60).toString(), "to", end.toString());
        opened(scenario.item(), end.minusSeconds(20));
        var first = estimate(key, input);
        assertThat(first.targetItemIds())
                .containsExactly(Long.toString(scenario.item().getId()));

        opened(pullRequest(scenario.workspace().getId()), end.minusSeconds(10));
        status(first.id(), 0, "CANCELLED").expectStatus().isOk();
        assertThat(estimate(key, input)).isEqualTo(first);
        create(
                        key,
                        Map.of(
                                "itemKind",
                                "scm.pull_request",
                                "from",
                                end.minusSeconds(60).toString(),
                                "to",
                                end.plusNanos(1).toString()))
                .expectStatus()
                .isEqualTo(422)
                .expectHeader()
                .contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON);
        create(
                        key,
                        Map.of(
                                "itemKind",
                                "scm.pull_request",
                                "from",
                                end.minusSeconds(60).toString(),
                                "to",
                                end.toString(),
                                "budgetUsd",
                                "10"))
                .expectStatus()
                .isEqualTo(422);
        assertThat(batches.findByWorkspaceId(scenario.workspace().getId(), PageRequest.ofSize(10))
                        .getContent())
                .singleElement()
                .extracting(ReviewBatch::getStatus)
                .isEqualTo(ReviewBatchStatus.CANCELLED);
        assertThat(estimate(UUID.randomUUID(), input).targetItemIds()).hasSize(2);
    }

    @Test
    void shouldRequireAKeyAndScopeItToOneWorkspace() {
        var key = UUID.randomUUID();
        var end = Instant.now();
        var input = Map.of(
                "itemKind", "scm.pull_request", "from", end.minusSeconds(60).toString(), "to", end.toString());
        http.post()
                .uri(root() + "/practices/review-batches")
                .headers(h -> h.setBearerAuth(ReviewIntegrationData.memberToken(scenario)))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(input)
                .exchange()
                .expectStatus()
                .isBadRequest();
        assertThat(batches.findByWorkspaceId(scenario.workspace().getId(), PageRequest.ofSize(1)))
                .isEmpty();
        var first = estimate(key, input);
        var other = data.scenario();
        memberships.createMembership(
                scenario.workspace(), Objects.requireNonNull(other.account().getId()), WorkspaceRole.ADMIN);
        http.post()
                .uri(root() + "/practices/review-batches")
                .headers(h -> h.setBearerAuth(ReviewIntegrationData.memberToken(other)))
                .header("Idempotency-Key", key.toString())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(input)
                .exchange()
                .expectStatus()
                .isEqualTo(422);
        http.post()
                .uri("/workspaces/" + other.workspace().getWorkspaceSlug() + "/practices/review-batches")
                .headers(h -> h.setBearerAuth(ReviewIntegrationData.memberToken(other)))
                .header("Idempotency-Key", key.toString())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(input)
                .exchange()
                .expectStatus()
                .isCreated();
        assertThat(batches.findByWorkspaceIdAndRequestKey(other.workspace().getId(), key)
                        .orElseThrow()
                        .getId())
                .isNotEqualTo(first.id());
        assertThat(estimate(key, input)).isEqualTo(first);
        assertThat(jdbc.sql("""
                        SELECT action FROM config_audit_event
                         WHERE workspace_id = :workspace AND entity_type = 'REVIEW_BATCH' AND entity_id = :id
                        """)
                        .param("workspace", scenario.workspace().getId())
                        .param("id", first.id().toString())
                        .query(String.class)
                        .list())
                .containsExactly("CREATED");
    }

    @Test
    void shouldRefuseAConcurrentRetryAndReleaseTheKeyWhenTheTransactionEnds() {
        var key = UUID.randomUUID();
        var end = Instant.now();
        var input = Map.of(
                "itemKind", "scm.pull_request", "from", end.minusSeconds(60).toString(), "to", end.toString());
        transactions.executeWithoutResult(status -> {
            assertThat(batches.tryLockRequest(scenario.workspace().getId(), key))
                    .isTrue();
            create(key, input)
                    .expectStatus()
                    .isEqualTo(409)
                    .expectHeader()
                    .contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON);
            status.setRollbackOnly();
        });
        assertThat(estimate(key, input).status()).isEqualTo(ReviewBatchStatus.AWAITING_CONFIRMATION);
    }

    private ReviewBatchDTO estimate(UUID key, Map<String, String> input) {
        return Objects.requireNonNull(create(key, input)
                .expectStatus()
                .isCreated()
                .expectBody(ReviewBatchDTO.class)
                .returnResult()
                .getResponseBody());
    }

    private WebTestClient.ResponseSpec create(UUID key, Map<String, String> input) {
        return http.post()
                .uri(root() + "/practices/review-batches")
                .headers(h -> h.setBearerAuth(ReviewIntegrationData.memberToken(scenario)))
                .header("Idempotency-Key", key.toString())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(input)
                .exchange();
    }

    @Test
    void shouldFreezeOwnPullRequestsInTheWindowWhenThePullRequestKindHasMembers() {
        assertThat(catalog.descriptorFor(new ItemKind("scm.pull_request"))
                        .orElseThrow()
                        .memberKinds())
                .isNotEmpty();
        var to = Instant.now().truncatedTo(ChronoUnit.SECONDS);
        var from = to.minus(7, ChronoUnit.DAYS);
        var inWindow = scenario.item();
        opened(inWindow, to.minus(1, ChronoUnit.DAYS));
        opened(pullRequest(scenario.workspace().getId()), from.minus(1, ChronoUnit.DAYS));
        var other = data.scenario();
        opened(other.item(), to.minus(1, ChronoUnit.DAYS));

        http.post()
                .uri(root() + "/practices/review-batches")
                .header("Idempotency-Key", UUID.randomUUID().toString())
                .headers(h -> h.setBearerAuth(ReviewIntegrationData.memberToken(scenario)))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(Map.of("itemKind", "scm.pull_request", "from", from.toString(), "to", to.toString()))
                .exchange()
                .expectStatus()
                .isCreated()
                .expectBody()
                .jsonPath("$.itemKind")
                .isEqualTo("scm.pull_request")
                .jsonPath("$.status")
                .isEqualTo("AWAITING_CONFIRMATION")
                .jsonPath("$.estimatedItems")
                .isEqualTo(1)
                .jsonPath("$.budgetUsd")
                .doesNotExist()
                .jsonPath("$.targetItemIds")
                .isEqualTo(List.of(Long.toString(inWindow.getId())));
        var batch = batches.findByWorkspaceId(scenario.workspace().getId(), PageRequest.ofSize(10))
                .getContent()
                .getFirst();
        assertThat(batch.getOrigin()).isEqualTo(ReviewBatchOrigin.BACKFILL);
        assertThat(batch.getFromAt()).isEqualTo(from);
        assertThat(batch.getToAt()).isEqualTo(to);
        assertThat(batch.getStartedAt()).isNull();
        assertThat(batch.getConfirmedByAccountId()).isNull();
    }

    @Test
    void shouldRejectARepositoryBatchWhenTheScanApiOwnsRepositoryReviews() {
        var to = Instant.now();
        http.post()
                .uri(root() + "/practices/review-batches")
                .header("Idempotency-Key", UUID.randomUUID().toString())
                .headers(h -> h.setBearerAuth(ReviewIntegrationData.memberToken(scenario)))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(Map.of(
                        "itemKind",
                        "scm.repository",
                        "from",
                        to.minus(1, ChronoUnit.DAYS).toString(),
                        "to",
                        to.toString()))
                .exchange()
                .expectStatus()
                .isBadRequest()
                .expectBody()
                .jsonPath("$.detail")
                .isEqualTo("Request a repository review to review a repository.");
        assertThat(batches.findByWorkspaceId(scenario.workspace().getId(), PageRequest.ofSize(1)))
                .isEmpty();
    }

    private Item pullRequest(long workspaceId) {
        var item = new Item();
        item.setWorkspaceId(workspaceId);
        item.setKind(new ItemKind("scm.pull_request"));
        item.setSourceId(ThreadLocalRandom.current().nextLong(1000000000000L, Long.MAX_VALUE));
        item.setCreatedAt(Instant.now().minusSeconds(3600));
        return items.saveAndFlush(item);
    }

    private void opened(Item item, Instant at) {
        jdbc.sql("""
                INSERT INTO item_event(id,workspace_id,item_id,name,item_version,occurred_at,found_by,state,decided_at)
                VALUES(:id,:workspaceId,:itemId,'scm.pull_request.opened',:version,:at,'WEBHOOK','STARTED',:at)
                """)
                .param("id", UUID.randomUUID())
                .param("workspaceId", item.getWorkspaceId())
                .param("itemId", item.getId())
                .param("version", "scm.pull_request:v1:" + item.getId())
                .param("at", Timestamp.from(at))
                .update();
    }
}
