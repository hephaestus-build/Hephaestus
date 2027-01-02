package de.tum.cit.aet.hephaestus.reviews.triggers.schedule;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.context.entities.items.item.Item;
import de.tum.cit.aet.hephaestus.context.entities.items.item.ItemRepository;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.organizations.workspaces.MembershipService;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.platform.web.errors.ProblemType;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.runs.BoardReviewRows;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.reviews.triggers.schedule.dto.ReviewBatchDTO;
import de.tum.cit.aet.hephaestus.reviews.triggers.spi.ReviewBatchOrigin;
import de.tum.cit.aet.hephaestus.reviews.triggers.spi.ReviewBatchPauseReason;
import de.tum.cit.aet.hephaestus.reviews.triggers.spi.ReviewBatchSkipReason;
import de.tum.cit.aet.hephaestus.reviews.triggers.spi.ReviewBatchStatus;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.OccasionHistory;
import de.tum.cit.aet.hephaestus.testconfig.WorkFixtures;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.support.TransactionTemplate;

class ReviewBatchControllerIntegrationTest extends BaseIntegrationTest {
    @Autowired
    ReviewIntegrationData data;

    @Autowired
    ReviewBatchRepository batches;

    @Autowired
    ReviewBatchDriver driver;

    @Autowired
    WebTestClient http;

    @Autowired
    ItemRepository items;

    @Autowired
    @FixtureSql.Rows
    JdbcClient jdbc;

    @Autowired
    @FixtureSql.Rows
    private JdbcClient fixtureRows;

    @Autowired
    MembershipService memberships;

    @Autowired
    TransactionTemplate transactions;

    Scenario scenario;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        batches = fixtureSql.asWorkspaceCaller(batches);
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
            names = {"COMPLETED", "CANCELLED"})
    void shouldReturnConflictWhenAnEndedBatchIsResumed(ReviewBatchStatus status) {
        var now = Instant.now();
        var batch = batches.saveAndFlush(ReviewBatch.builder()
                .id(UUID.randomUUID())
                .workspaceId(scenario.workspace().getId())
                .kind("github.pull_request")
                .fromAt(now.minusSeconds(60))
                .toAt(now)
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
                        "github.pull_request",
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
                .kind("github.pull_request")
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
        for (int i = 0; i < 5; i++) seedBatch(data.scenario(), ReviewBatchStatus.PAUSED, at.minusSeconds(100 + i));
        var running = seedBatch(scenario, ReviewBatchStatus.RUNNING, at);
        var laterPause = seedBatch(scenario, ReviewBatchStatus.PAUSED, at.plusSeconds(1));
        var selected = driver.nextBatches();
        assertThat(selected).hasSize(6);
        assertThat(selected)
                .filteredOn(batch -> batch.getStatus() == ReviewBatchStatus.RUNNING)
                .extracting(ReviewBatch::getId)
                .containsExactly(running.getId());
        assertThat(selected).extracting(ReviewBatch::getId).doesNotContain(laterPause.getId());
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
                .kind("github.pull_request")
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

    /** ADR 0167 decision 3: these pages do not act on a board review, so its batch reads as unknown here. */
    @Test
    void shouldAnswerAStatusChangeOfABatchThatHoldsABoardReviewAsUnknownAndChangeNothing() {
        var batch = seedBatch(scenario, ReviewBatchStatus.RUNNING, Instant.now());
        var held = inBatch(batch);
        new BoardReviewRows(jdbc).asBoardReview(held);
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
        assertThat(fixtureRows
                        .sql("SELECT cancel_requested FROM review WHERE id = :id")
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
        fixtureRows
                .sql("UPDATE review SET origin = 'BACKFILL', batch_id = :batch WHERE id = :id")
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
                "itemKind", "github.pull_request", "from", end.minusSeconds(60).toString(), "to", end.toString());
        opened(scenario.item(), end.minusSeconds(20));
        var first = estimate(key, input);
        assertThat(batches.findByWorkspaceIdAndRequestKey(scenario.workspace().getId(), key)
                        .orElseThrow()
                        .getRequestDigest())
                .as("The same request can be retried after an upgrade")
                .isEqualTo("e7801acb67a49648f3a271cee0d16ae5d47a376cd88226daf9be22a0930de664");
        assertThat(first.targetItemIds())
                .containsExactly(Long.toString(scenario.item().getId()));

        opened(pullRequest(scenario.workspace().getId()), end.minusSeconds(10));
        status(first.id(), 0, "CANCELLED").expectStatus().isOk();
        assertThat(estimate(key, input)).isEqualTo(first);
        create(
                        key,
                        Map.of(
                                "itemKind",
                                "github.pull_request",
                                "from",
                                end.minusSeconds(60).toString(),
                                "to",
                                end.plusNanos(1).toString()))
                .expectStatus()
                .isEqualTo(422)
                .expectHeader()
                .contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON);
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
                "itemKind", "github.pull_request", "from", end.minusSeconds(60).toString(), "to", end.toString());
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
        var changes = OrganizationJobs.workspace(scenario.workspace().getId())
                .call(() -> fixtureRows
                        .sql("""
                        SELECT action FROM config_audit_event
                         WHERE workspace_id = :workspace AND entity_type = 'REVIEW_BATCH' AND entity_id = :id
                        """)
                        .param("workspace", scenario.workspace().getId())
                        .param("id", first.id().toString())
                        .query(String.class)
                        .list());
        assertThat(changes).containsExactly("CREATED");
    }

    @Test
    void shouldRefuseAConcurrentRetryAndReleaseTheKeyWhenTheTransactionEnds() {
        var key = UUID.randomUUID();
        var end = Instant.now();
        var input = Map.of(
                "itemKind", "github.pull_request", "from", end.minusSeconds(60).toString(), "to", end.toString());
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
    void shouldFreezeTheWorkspacesPullRequestsInTheWindow() {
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
                .bodyValue(Map.of("itemKind", "github.pull_request", "from", from.toString(), "to", to.toString()))
                .exchange()
                .expectStatus()
                .isCreated()
                .expectBody()
                .jsonPath("$.itemKind")
                .isEqualTo("github.pull_request")
                .jsonPath("$.status")
                .isEqualTo("AWAITING_CONFIRMATION")
                .jsonPath("$.estimatedItems")
                .isEqualTo(1)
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
    void shouldRejectARepositoryBatch() {
        var to = Instant.now();
        http.post()
                .uri(root() + "/practices/review-batches")
                .header("Idempotency-Key", UUID.randomUUID().toString())
                .headers(h -> h.setBearerAuth(ReviewIntegrationData.memberToken(scenario)))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(Map.of(
                        "itemKind",
                        "github.repository",
                        "from",
                        to.minus(1, ChronoUnit.DAYS).toString(),
                        "to",
                        to.toString()))
                .exchange()
                .expectStatus()
                .isBadRequest()
                .expectBody()
                .jsonPath("$.detail")
                .isEqualTo("Choose a reviewable item kind.");
        assertThat(batches.findByWorkspaceId(scenario.workspace().getId(), PageRequest.ofSize(1)))
                .isEmpty();
    }

    private Item pullRequest(long workspaceId) {
        var kind = new ItemKind(ItemKind.GITHUB_PULL_REQUEST);
        var ref = WorkFixtures.supply(
                workspaceId,
                WorkFixtures.active(workspaceId, kind),
                kind,
                Long.toString(ThreadLocalRandom.current().nextLong(1000000000000L, Long.MAX_VALUE)),
                null);
        return WorkFixtures.item(items, ref).orElseThrow();
    }

    private void opened(Item item, Instant at) {
        var event = UUID.randomUUID();
        fixtureRows
                .sql("""
                INSERT INTO item_event(id,workspace_id,item_id,name,item_version,occurred_at,found_by)
                VALUES(:id,:workspaceId,:itemId,'opened',:version,:at,'WEBHOOK')
                """)
                .param("id", event)
                .param("workspaceId", item.getWorkspaceId())
                .param("itemId", item.getId())
                .param("version", "github.pull_request:v1:" + item.getId())
                .param("at", Timestamp.from(at))
                .update();
        OccasionHistory.decide(event, "STARTED", null, null);
    }
}
