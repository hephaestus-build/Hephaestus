package de.tum.cit.aet.hephaestus.reviews.runs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;

import de.tum.cit.aet.hephaestus.accounts.account.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.ai.models.spi.ModelKind;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemLabel;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemSnapshot;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemVersion;
import de.tum.cit.aet.hephaestus.mentoring.conversations.settings.MentoringSwitchFixtures;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.reviews.checks.metrics.PracticeMetrics;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckOutcome;
import de.tum.cit.aet.hephaestus.reviews.requests.spi.ReviewService;
import de.tum.cit.aet.hephaestus.reviews.requests.spi.ReviewStart;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.review.spi.Currentness;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewCompletion;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewRequest;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewStopReason;
import de.tum.cit.aet.hephaestus.reviews.workflows.spi.BoundModelSlot;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.OccasionHistory;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.PublishedCriteria;
import de.tum.cit.aet.hephaestus.testconfig.WorkFixtures;
import io.micrometer.core.instrument.MeterRegistry;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

@DisplayName("Closing a review closes what it never measured")
class ReviewClosureIntegrationTest extends AbstractCheckAdmissionIntegrationTest {
    @Autowired
    ReviewIntegrationData data;

    @Autowired
    ReviewRepository stored;

    @Autowired
    PublishedCriteria published;

    @Autowired
    ReviewService reviews;

    @Autowired
    @FixtureSql.Rows
    JdbcTemplate jdbc;

    @Autowired
    ReviewStart starts;

    @Autowired
    TransactionTemplate transactions;

    @Autowired
    MeterRegistry meters;

    @Test
    void shouldCountAReplacedReviewAndCloseItsWorkflows() {
        var scenario = data.scenario();
        var ordered = Instant.now().minusSeconds(60);
        var review = data.activeReview(
                scenario, Objects.requireNonNull(scenario.account().getId()), ReviewStatus.QUEUED, ordered, null);
        long workspace = review.getWorkspaceId();
        changedHead(review);
        var event = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO item_event (id,workspace_id,item_id,name,item_version,recorded_at,found_by)"
                        + " VALUES (?,?,?,'new_version','new-head',?,'WEBHOOK')",
                event,
                workspace,
                review.getItemId(),
                Timestamp.from(ordered.plusSeconds(30)));
        OccasionHistory.decide(event, "RECORDED", null, null);
        double before = ended("cancelled", "replaced");

        var replaced = inWorkspace(workspace, () -> starts.replaceByNewerOccasion(workspace, review.getId()));
        assertThat(replaced).isEqualTo(ReviewStopReason.REPLACED);

        assertThat(jdbc.queryForObject(
                        "SELECT status||'/'||stop_reason FROM review WHERE workspace_id=? AND id=?",
                        String.class,
                        workspace,
                        review.getId()))
                .isEqualTo("CANCELLED/REPLACED");
        assertThat(data.workflows(review)).containsExactly("reviewed-work WITHHELD REPLACED");
        assertThat(ended("cancelled", "replaced")).isEqualTo(before + 1);
        var replacedAgain = inWorkspace(workspace, () -> starts.replaceByNewerOccasion(workspace, review.getId()));
        assertThat(replacedAgain).isNull();
        assertThat(ended("cancelled", "replaced")).isEqualTo(before + 1);
    }

    @Test
    void shouldEndAQueuedEventReviewBeforeItsSandboxWhenANewerReviewTakesOverEveryWorkflow() {
        var scenario = data.scenario();
        long account = known(scenario.account());
        var older = data.activeReview(
                scenario, account, ReviewStatus.QUEUED, Instant.now().minusSeconds(120), null);
        var newer = data.activeReview(
                scenario, account, ReviewStatus.QUEUED, Instant.now().minusSeconds(60), null);
        long workspace = older.getWorkspaceId();
        double before = ended("cancelled", "replaced");

        var stopped = inWorkspace(workspace, () -> starts.endIfUnwanted(workspace, older.getId()));

        assertThat(stopped).isEqualTo(ReviewStopReason.REPLACED);
        assertThat(jdbc.queryForObject(
                        "SELECT status||'/'||stop_reason FROM review WHERE workspace_id=? AND id=?",
                        String.class,
                        workspace,
                        older.getId()))
                .isEqualTo("CANCELLED/REPLACED");
        assertThat(data.workflows(older)).containsExactly("reviewed-work WITHHELD REPLACED");
        assertThat(ended("cancelled", "replaced")).isEqualTo(before + 1);
        assertThat(recorded(older.getId()))
                .as("the review took the person up, though every Workflow ended before the review did")
                .containsExactly("PERSON SILENT NEWER_REVIEW", "WORK SILENT NEWER_REVIEW");
        var again = inWorkspace(workspace, () -> starts.endIfUnwanted(workspace, older.getId()));
        assertThat(again).as("an ended review is never ended twice").isNull();
        assertThat(ended("cancelled", "replaced")).isEqualTo(before + 1);
        var newest = inWorkspace(workspace, () -> starts.endIfUnwanted(workspace, newer.getId()));
        assertThat(newest).as("the newest revision is never ended").isNull();
        assertThat(jdbc.queryForObject(
                        "SELECT status FROM review WHERE workspace_id=? AND id=?",
                        String.class,
                        workspace,
                        newer.getId()))
                .isEqualTo("QUEUED");
    }

    @ParameterizedTest
    @ValueSource(strings = {"repository", "person"})
    void shouldEndAQueuedEventReviewWithTheScopeAsTheReasonOnlyWhenTheScopeNoLongerCoversIt(String left) {
        var scenario = data.scenario();
        var review = data.activeReview(
                scenario,
                Objects.requireNonNull(scenario.account().getId()),
                ReviewStatus.QUEUED,
                Instant.now().minusSeconds(60),
                null);
        long workspace = review.getWorkspaceId();
        inARepository(workspace, review.getItemId());
        MentoringSwitchFixtures.turnSharedOff(workspace);
        var kept = inWorkspace(workspace, () -> starts.endIfUnwanted(workspace, review.getId()));
        assertThat(kept)
                .as("a setting that is not about the review ends nothing")
                .isNull();

        switch (left) {
            case "repository" ->
                PostgreSQLTestContainer.ownerJdbc()
                        .update(
                                "UPDATE review_settings SET review_scope_repositories='SELECTED' WHERE workspace_id=?",
                                workspace);
            default ->
                PostgreSQLTestContainer.ownerJdbc()
                        .update(
                                "UPDATE review_settings SET review_scope_people='SELECTED' WHERE workspace_id=?",
                                workspace);
        }
        var stopped = inWorkspace(workspace, () -> starts.endIfUnwanted(workspace, review.getId()));

        assertThat(stopped).isEqualTo(ReviewStopReason.STALE_ROLLOUT_REVISION);
        assertThat(jdbc.queryForObject(
                        "SELECT status||'/'||stop_reason FROM review WHERE workspace_id=? AND id=?",
                        String.class,
                        workspace,
                        review.getId()))
                .isEqualTo("CANCELLED/STALE_ROLLOUT_REVISION");
        assertThat(data.workflows(review)).containsExactly("reviewed-work WITHHELD OUTSIDE_REVIEW_SCOPE");
    }

    private void inARepository(long workspace, long itemId) {
        var kind = new ItemKind(ItemKind.GITHUB_REPOSITORY);
        long connection = WorkFixtures.active(workspace, kind);
        var repository = WorkFixtures.supply(workspace, connection, kind, "4242", null);
        jdbc.update("""
                UPDATE item_connection SET parent_item_id=?
                WHERE workspace_id=? AND connection_id=? AND item_id=?
                """, repository.itemId(), workspace, connection, itemId);
    }

    @Test
    void shouldKeepAQueuedEventReviewWhoseSourcesMovedWhenNoNewerReviewTakesItOver() {
        var scenario = data.scenario();
        var review = data.activeReview(
                scenario,
                Objects.requireNonNull(scenario.account().getId()),
                ReviewStatus.QUEUED,
                Instant.now().minusSeconds(60),
                null);
        long workspace = review.getWorkspaceId();
        changedHead(review);

        var stopped = inWorkspace(workspace, () -> starts.endIfUnwanted(workspace, review.getId()));

        assertThat(stopped).as("the run captures the moved sources again").isNull();
        assertThat(jdbc.queryForObject(
                        "SELECT status FROM review WHERE workspace_id=? AND id=?",
                        String.class,
                        workspace,
                        review.getId()))
                .isEqualTo("QUEUED");
        assertThat(data.workflows(review)).containsExactly("reviewed-work OPEN");
    }

    @Test
    void shouldNeverEndAPersonsRequestBeforeItsStartThoughANewerReviewTakesItOver() {
        var scenario = data.scenario();
        long account = Objects.requireNonNull(scenario.account().getId());
        var request = data.activeReview(
                scenario, account, ReviewStatus.QUEUED, Instant.now().minusSeconds(120), account);
        data.activeReview(scenario, account, ReviewStatus.QUEUED, Instant.now().minusSeconds(60), null);
        long workspace = request.getWorkspaceId();

        var stopped = inWorkspace(workspace, () -> starts.endIfUnwanted(workspace, request.getId()));

        assertThat(stopped).isNull();
        assertThat(jdbc.queryForObject(
                        "SELECT status FROM review WHERE workspace_id=? AND id=?",
                        String.class,
                        workspace,
                        request.getId()))
                .isEqualTo("QUEUED");
    }

    private @Nullable ReviewStopReason inWorkspace(long workspace, Supplier<@Nullable ReviewStopReason> decision) {
        return OrganizationJobs.workspace(workspace)
                .call(() -> Optional.ofNullable(transactions.execute(ignored -> decision.get())))
                .orElse(null);
    }

    private void changedHead(Review review) {
        var ref = fixtureSql.asWorkspaceCaller(productItems).require(review.getWorkspaceId(), review.getItemId());
        doReturn(Currentness.STALE).when(productItems).compareRevision(eq(ref), any());
    }

    private double ended(String status, String reason) {
        return meters.counter(PracticeMetrics.REVIEW_ENDED, "status", status, "reason", reason)
                .count();
    }

    @Test
    void shouldCountARefusedSelectionAndKeepEachWithholdingReason() {
        var scenario = data.scenario();
        data.linkToGitHub(scenario);
        long workspace = scenario.workspace().getId();
        var ref = fixtureSql
                .asWorkspaceCaller(productItems)
                .require(workspace, scenario.item().getId());
        var version = new ItemVersion("closure-selection", null);
        var pinned = new ItemSnapshot(
                ref,
                version,
                new WorkspaceConnectionRef(IntegrationKind.GITHUB, workspace, null, 1L),
                Map.of(),
                List.of(),
                new ItemLabel(ref.itemId(), "Work", "Work", "pull request", 1, null, null, IntegrationKind.GITHUB));
        doReturn(pinned).when(productItems).pin(ref, version);
        doReturn(true).when(budget).canRequest(workspace);
        doReturn(List.of(new BoundModelSlot("review", ModelKind.CHAT, null)))
                .when(models)
                .models(workspace, List.of());
        double before = ended("partial", "readiness_refused");

        for (var role : List.of("author", "assignee"))
            published.use(
                    workspace,
                    PublishedCriteria.InUse.builder()
                            .workflow("asks-the-" + role)
                            .item("pull_request")
                            .role(role)
                            .build());

        var id = OrganizationJobs.workspace(workspace)
                .call(() -> reviews.request(ReviewRequest.builder()
                        .workspaceId(workspace)
                        .itemId(ref.itemId())
                        .kind(ReviewKind.ITEM)
                        .origin(ReviewOrigin.REQUEST)
                        .version(version)
                        .requestedById(scenario.account().getId())
                        .workflows(List.of("asks-the-assignee", "asks-the-author"))
                        .build()));

        var ended = stored.findByIdAndWorkspaceId(id, workspace).orElseThrow();
        assertThat(ended.getStatus()).isEqualTo(ReviewStatus.PARTIAL);
        assertThat(ended.getStopReason()).isEqualTo(ReviewStopReason.READINESS_REFUSED);
        assertThat(data.workflows(ended))
                .containsExactly(
                        "asks-the-assignee WITHHELD ROLE_UNAVAILABLE", "asks-the-author WITHHELD ROLE_UNAVAILABLE");
        assertThat(ended("partial", "readiness_refused")).isEqualTo(before + 1);
        assertThat(recorded(id))
                .as("a review that never took a person up has no record of them")
                .containsExactly("WORK SILENT NO_FEEDBACK");
    }

    @Test
    void shouldWithholdEachOpenWorkflowOfACancelledReview() {
        var scenario = data.scenario();
        var review = data.activeReview(scenario, known(scenario.account()), ReviewStatus.QUEUED, Instant.now(), null);
        double before = ended("cancelled", "cancelled");

        assertThat(reviews.cancel(review.getWorkspaceId(), review.getId())).isTrue();

        assertThat(jdbc.queryForObject("SELECT status FROM review WHERE id=?", String.class, review.getId()))
                .isEqualTo("CANCELLED");
        assertThat(data.workflows(review)).containsExactly("reviewed-work WITHHELD CANCELLED");
        assertThat(ended("cancelled", "cancelled")).isEqualTo(before + 1);
        assertThat(recorded(review.getId())).containsExactly("PERSON SILENT NO_FEEDBACK", "WORK SILENT NO_FEEDBACK");
    }

    @ParameterizedTest
    @ValueSource(strings = {"COMPLETE", "PARTIAL"})
    void shouldWaitForTheSessionOfTheWorkWhenAReviewEndsWithSavedChecks(String status) {
        var scenario = data.scenario();
        long known = known(scenario.account());
        var check = data.check(scenario, CheckOutcome.NOT_MET, Instant.now(), ReviewStatus.RUNNING);
        long workspace = check.getWorkspaceId();
        var reviewId = check.getReviewId();
        var now = Instant.now();
        data.storeNotMet(check, known);
        nameTheAuthorOfThePractice(workspace, reviewId);
        var settled = new ReviewCompletion(ReviewStatus.valueOf(status), null, now, now, true);

        reviews.complete(workspace, reviewId, settled);
        reviews.complete(workspace, reviewId, settled);

        assertThat(jdbc.queryForObject(
                        "SELECT status FROM review WHERE workspace_id=? AND id=?", String.class, workspace, reviewId))
                .isEqualTo(status);
        assertThat(jdbc.queryForObject(
                        "SELECT outcome FROM review_check WHERE workspace_id=? AND id=?",
                        String.class,
                        workspace,
                        check.getId()))
                .isEqualTo("NOT_MET");
        assertThat(recorded(reviewId)).containsExactly("PERSON SILENT NO_FEEDBACK", "WORK OPEN");
    }

    @Test
    void shouldRecordThatBackfillOnlyProducesChecks() {
        var scenario = data.scenario();
        long known = known(scenario.account());
        var now = Instant.now();
        var check = data.check(scenario, CheckOutcome.NOT_MET, now, ReviewStatus.RUNNING);
        long workspace = check.getWorkspaceId();
        var reviewId = check.getReviewId();
        data.storeNotMet(check, known);
        jdbc.update(
                "UPDATE review SET origin='BACKFILL',requested_by_id=NULL WHERE workspace_id=? AND id=?",
                workspace,
                reviewId);

        reviews.complete(workspace, reviewId, new ReviewCompletion(ReviewStatus.COMPLETE, null, now, now, true));

        assertThat(recorded(reviewId)).containsExactly("PERSON SILENT CHECKS_ONLY", "WORK SILENT NO_FEEDBACK");
    }

    private void nameTheAuthorOfThePractice(long workspace, UUID reviewId) {
        jdbc.update(
                "UPDATE review_practice SET about='AUTHOR' WHERE workspace_id=? AND review_id=?", workspace, reviewId);
    }

    /** Links an identity, without which an account gets no record. */
    private long known(Account account) {
        long id = Objects.requireNonNull(account.getId());
        jdbc.update(
                "WITH provider AS (INSERT INTO integration_server(type,server_url) VALUES ('GITLAB',?) RETURNING id)"
                        + " INSERT INTO identity(account_id,server_id,provider_user_key,linked_via)"
                        + " SELECT ?,id,?,'MANUAL' FROM provider",
                "https://" + UUID.randomUUID() + ".example.test",
                id,
                Long.toString(id));
        return id;
    }

    /** What the review left as records of its feedback: the audience, the state and the reason. */
    private static List<@Nullable String> recorded(UUID review) {
        return PostgreSQLTestContainer.ownerJdbc()
                .queryForList(
                        "SELECT concat_ws(' ', audience, state, reason) FROM review_feedback WHERE review_id=?"
                                + " ORDER BY audience",
                        String.class,
                        review);
    }
}
