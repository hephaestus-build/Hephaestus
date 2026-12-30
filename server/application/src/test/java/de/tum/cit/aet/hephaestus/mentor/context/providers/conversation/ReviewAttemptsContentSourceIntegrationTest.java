package de.tum.cit.aet.hephaestus.mentor.context.providers.conversation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.provider.github.connection.GitHubAppConfig;
import de.tum.cit.aet.hephaestus.practices.practice.Practice;
import de.tum.cit.aet.hephaestus.practices.version.DefinitionTestFixtures;
import de.tum.cit.aet.hephaestus.practices.version.PracticeVersionService;
import de.tum.cit.aet.hephaestus.reviews.handler.spi.JobPreparationException;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobAssignments;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobRepository;
import de.tum.cit.aet.hephaestus.reviews.job.RuntimeJobTestData;
import de.tum.cit.aet.hephaestus.reviews.review.BoardReviewRows;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewItemRepository;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewPracticeRepository;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRepository;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.review.model.ReviewItem;
import de.tum.cit.aet.hephaestus.reviews.review.model.ReviewPractice;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentId;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentQuery;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewItemState;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStopReason;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewVersionKind;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.SqlReadMeasurement;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.evidence.capture.ConversationContextRequest;
import de.tum.cit.aet.hephaestus.work.item.ItemRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.Issue;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequestRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.spi.ItemRegistration;
import de.tum.cit.aet.hephaestus.work.workspace.RepositoryToMonitorRepository;
import de.tum.cit.aet.hephaestus.workspaces.spi.AboutRole;
import de.tum.cit.aet.hephaestus.workspaces.spi.ReviewAudience;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Retained review runs read for Hephaestus's context from real review rows. Each run is created as it was retained, never
 * repaired or edited afterwards: its practice was pinned to a version but no executable method, so execution refuses
 * it while its review row still says whose work it was. Rows are seeded directly; a judged member carries only the
 * result row its recorded state requires, no evidence or delivery is created, and no review service ran to produce them.
 */
class ReviewAttemptsContentSourceIntegrationTest extends BaseIntegrationTest {
    @Autowired
    ReviewIntegrationData data;

    @Autowired
    ReviewAttemptsContentSource attempts;

    @Autowired
    ReviewAssignmentQuery assignments;

    @Autowired
    ReviewJobAssignments execution;

    @Autowired
    ReviewJobRepository jobs;

    @Autowired
    ReviewRepository reviews;

    @Autowired
    ReviewPracticeRepository practices;

    @Autowired
    ReviewItemRepository items;

    @Autowired
    PracticeVersionService versions;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    JsonMapper json;

    @Autowired
    ConnectionRepository connections;

    @Autowired
    IdentityProviderRepository providers;

    @Autowired
    RepositoryRepository repositories;

    @Autowired
    RepositoryToMonitorRepository monitors;

    @Autowired
    PullRequestRepository pulls;

    @Autowired
    ItemIndexService itemIndex;

    @Autowired
    ItemRepository productItems;

    Scenario scenario;
    long developerId;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        scenario = data.scenario();
        wireScmWork();
        developerId = Objects.requireNonNull(scenario.account().getId());
    }

    /** A real monitored source and its canonical item lineage, so current conversation permission is exercised. */
    private void wireScmWork() {
        var workspace = scenario.workspace();
        long nativeId = Objects.requireNonNull(scenario.item().getSourceId());
        var connection =
                new Connection(workspace.getId(), IntegrationKind.GITHUB, new GitHubAppConfig(workspace.getId(), null));
        ConnectionFixtures.reachState(connection, ConnectionState.ACTIVE);
        connections.saveAndFlush(connection);
        var provider = providers
                .findByTypeAndServerUrl(IdentityProviderType.GITHUB, "https://github.com")
                .orElseGet(() -> providers.saveAndFlush(
                        new IdentityProvider(IdentityProviderType.GITHUB, "https://github.com")));
        var repository = new Repository();
        repository.setNativeId(nativeId);
        repository.setProviderId(Objects.requireNonNull(provider.getId()));
        repository.setName("retained-work");
        repository.setNameWithOwner(workspace.getAccountLogin() + "/retained-work");
        repository.setHtmlUrl("https://github.com/" + repository.getNameWithOwner());
        repository.setDefaultBranch("main");
        repository.setVisibility(Repository.Visibility.PUBLIC);
        repository.setCreatedAt(Instant.now());
        repository.setUpdatedAt(Instant.now());
        repositories.saveAndFlush(repository);
        var monitor = WorkspaceTestFixtures.repositoryMonitor(
                workspace, repository.getNameWithOwner(), repository.getNativeId());
        monitors.saveAndFlush(monitor);
        var pull = new PullRequest();
        pull.setNativeId(nativeId);
        pull.setProviderId(Objects.requireNonNull(provider.getId()));
        pull.setRepository(repository);
        pull.setNumber(1);
        pull.setTitle("Retained reviewed work");
        pull.setState(Issue.State.OPEN);
        pull.setHtmlUrl(repository.getHtmlUrl() + "/pull/1");
        pull.setCreatedAt(Instant.now());
        pull.setUpdatedAt(Instant.now());
        pulls.saveAndFlush(pull);
        var parent = itemIndex.importRoot(
                new ItemRegistration(workspace(), ScmItemEvents.REPOSITORY, repository.getId(), null),
                WorkspaceTestFixtures.sourceId(workspace()));
        var work = itemIndex.upsert(
                new ItemRegistration(workspace(), ScmItemEvents.PULL_REQUEST, pull.getId(), parent.itemId()));
        scenario = new Scenario(
                workspace,
                scenario.account(),
                scenario.practice(),
                productItems.findByIdAndWorkspaceId(work.itemId(), workspace()).orElseThrow());
    }

    private long workspace() {
        return scenario.workspace().getId();
    }

    /**
     * A retained ITEM review about the scenario's developer whose practice has no executable method. With
     * {@code boundJob}, a retained run that recorded no assignments is created first and the review's row is bound to
     * it, as the review binds the run it hands an assignment to.
     */
    private ReviewAssignmentId retainedReview(@Nullable UUID boundJob) {
        return retainedReview(boundJob, developerId);
    }

    /** As {@link #retainedReview(UUID)}, with a frozen author, or no author. */
    private ReviewAssignmentId retainedReview(@Nullable UUID boundJob, @Nullable Long person) {
        var now = Instant.now();
        var review = reviews.saveAndFlush(Review.builder()
                .id(UUID.randomUUID())
                .workspaceId(workspace())
                .itemId(scenario.item().getId())
                .itemKind(scenario.item().getKind().value())
                .kind(ReviewKind.ITEM)
                .origin(ReviewOrigin.REQUEST)
                .versionKind(ReviewVersionKind.ITEM_REVISION)
                .audience(ReviewAudience.PERSONAL)
                .requestedById(developerId)
                .status(ReviewStatus.PARTIAL)
                .stopReason(ReviewStopReason.LEGACY_SCOPE_UNKNOWN)
                .itemVersion("retained-work-version")
                .orderedAt(now)
                .createdAt(now)
                .admittedAt(now)
                .completedAt(now)
                .build());
        practices.saveAndFlush(ReviewPractice.builder()
                .workspaceId(workspace())
                .reviewId(review.getId())
                .practiceId(scenario.practice().getId())
                .practiceVersionId(scenario.practice().getCurrentVersion().getId())
                .build());
        if (boundJob != null) retainedRun(boundJob, review.getId(), List.of());
        items.saveAndFlush(ReviewItem.builder()
                .workspaceId(workspace())
                .reviewId(review.getId())
                .practiceId(scenario.practice().getId())
                .itemId(scenario.item().getId())
                .itemKind(scenario.item().getKind().value())
                .itemVersion(review.getItemVersion())
                .jobId(boundJob)
                .build());
        data.freeze(review, person, scenario.practice());
        return new ReviewAssignmentId(
                review.getId(), scenario.practice().getId(), scenario.item().getId());
    }

    /** A retained failed run of the review, recording {@code recorded} as its frozen assignments. */
    private UUID retainedRun(UUID jobId, UUID reviewId, List<ReviewAssignmentId> recorded) {
        return retainedRun(jobId, reviewId, "FAILED", recorded);
    }

    /** A retained run of the review that ended in {@code status} and was processed. */
    private UUID retainedRun(UUID jobId, UUID reviewId, String status, List<ReviewAssignmentId> recorded) {
        jdbc.sql("""
            INSERT INTO review_job(id,review_id,workspace_id,status,run_id,attempt,processing_status,trace_id,input,config_snapshot,
                submitted_at,started_at,completed_at)
            VALUES(:job,:review,:ws,:status,:run,(SELECT lease_epoch-1 FROM agent_run WHERE id=:run),'DONE',:trace,CAST(:input AS jsonb),'{}'::jsonb,now(),now(),now())
            """)
                .param("job", jobId)
                .param("run", RuntimeJobTestData.insertRun(jdbc, workspace(), reviewId, status, 1))
                .param("review", reviewId)
                .param("ws", workspace())
                .param("status", status)
                .param("trace", jobId.toString().replace("-", ""))
                .param(
                        "input",
                        json.writeValueAsString(json.createObjectNode()
                                .put("itemId", scenario.item().getId())
                                .set("assignments", json.valueToTree(recorded))))
                .update();
        return jobId;
    }

    /** An ended ITEM review of the scenario's work, as its owner recorded how it ended. */
    private UUID endedReview(ReviewStatus status, @Nullable ReviewStopReason stopReason) {
        var now = Instant.now();
        return reviews.saveAndFlush(Review.builder()
                        .id(UUID.randomUUID())
                        .workspaceId(workspace())
                        .itemId(scenario.item().getId())
                        .itemKind(scenario.item().getKind().value())
                        .kind(ReviewKind.ITEM)
                        .origin(ReviewOrigin.REQUEST)
                        .versionKind(ReviewVersionKind.ITEM_REVISION)
                        .audience(ReviewAudience.PERSONAL)
                        .requestedById(developerId)
                        .status(status)
                        .stopReason(stopReason)
                        .itemVersion("retained-work-version")
                        .orderedAt(now)
                        .createdAt(now)
                        .admittedAt(now)
                        .completedAt(now)
                        .build())
                .getId();
    }

    /** Another practice of the workspace, so that one review can hold one member per practice. */
    private Practice practice() {
        return practice(AboutRole.AUTHOR);
    }

    private Practice practice(AboutRole role) {
        return versions.create(new PracticeVersionService.NewPractice(
                scenario.workspace().getId(),
                "retained-" + UUID.randomUUID().toString().substring(0, 8),
                scenario.item().getKind(),
                DefinitionTestFixtures.withAbout(DefinitionTestFixtures.definition(), role),
                null,
                0,
                developerId));
    }

    /**
     * The review's member for {@code practice} on the scenario's work, attributed to {@code about} and recorded in
     * {@code state}. A judged member is first listed, then judged with the result row its state requires.
     */
    private ReviewAssignmentId member(
            UUID reviewId,
            Practice practice,
            @Nullable UUID job,
            ReviewItemState state,
            @Nullable String reason,
            long about) {
        practices.saveAndFlush(ReviewPractice.builder()
                .workspaceId(workspace())
                .reviewId(reviewId)
                .practiceId(practice.getId())
                .practiceVersionId(practice.getCurrentVersion().getId())
                .build());
        var member = items.saveAndFlush(ReviewItem.builder()
                .workspaceId(workspace())
                .reviewId(reviewId)
                .practiceId(practice.getId())
                .itemId(scenario.item().getId())
                .itemKind(scenario.item().getKind().value())
                .itemVersion("retained-work-version")
                .state(state == ReviewItemState.JUDGED ? ReviewItemState.LISTED : state)
                .reason(reason)
                .jobId(job)
                .attemptedAt(Instant.now())
                .build());
        data.freeze(
                workspace(),
                reviewId,
                about,
                AboutRole.valueOf(practice.getCurrentVersion()
                        .getDefinition()
                        .path("about")
                        .asString()));
        if (state == ReviewItemState.JUDGED) {
            var result = UUID.randomUUID();
            jdbc.sql("""
                INSERT INTO result(id,workspace_id,review_id,practice_id,practice_version_id,item_id,item_kind,item_version,person_account_id,
                    outcome,evidence,facts,recorded_at)
                VALUES(:id,:ws,:review,:practice,:version,:item,(SELECT kind FROM item WHERE id=:item AND workspace_id=:ws),:itemVersion,:developer,'MET','{}'::jsonb,'{}'::jsonb,now())
                """)
                    .param("id", result)
                    .param("ws", workspace())
                    .param("review", reviewId)
                    .param("practice", practice.getId())
                    .param("version", practice.getCurrentVersion().getId())
                    .param("item", scenario.item().getId())
                    .param("itemVersion", "retained-work-version")
                    .param("developer", about)
                    .update();
            member.judge();
            items.saveAndFlush(member);
        }
        return new ReviewAssignmentId(
                reviewId, practice.getId(), scenario.item().getId());
    }

    /** The members of one review about the developer on the reviewed item, as the run's row states them. */
    private record Counts(long total, long judged, long withheld, long pending) {}

    /**
     * The run reads alike in the overview and in its reviewed item's own resource: its own state, beside how its review
     * ended and what that review recorded for each of its members.
     */
    private void assertReadAsRecorded(UUID jobId, String reviewStatus, @Nullable String stopReason, Counts counts) {
        var listed = rowOf(attempts.overview(workspace(), developerId), jobId);
        var resource = attempts.read(
                        workspace(),
                        developerId,
                        listed.path("reviewsResource").asString(),
                        ConversationContextRequest.Sources.NONE)
                .orElseThrow();
        for (var row : List.of(listed, rowOf(resource, jobId))) {
            assertThat(row.path("status").asString())
                    .as("the run's own state is kept apart from its review's")
                    .isEqualTo("COMPLETED");
            assertThat(row.path("processingStatus").asString()).isEqualTo("DONE");
            assertThat(row.path("reviewStatus").asString()).isEqualTo(reviewStatus);
            if (stopReason == null)
                assertThat(row.has("reviewStopReason"))
                        .as("a review that recorded no stop reason states none")
                        .isFalse();
            else assertThat(row.path("reviewStopReason").asString()).isEqualTo(stopReason);
            var recorded = row.path("assignmentCounts");
            assertThat(recorded.propertyNames())
                    .containsExactlyInAnyOrder("scope", "total", "judged", "withheld", "pending");
            assertThat(recorded.path("scope").asString()).isEqualTo("REVIEWED_ITEM");
            assertThat(new Counts(
                            recorded.path("total").asLong(),
                            recorded.path("judged").asLong(),
                            recorded.path("withheld").asLong(),
                            recorded.path("pending").asLong()))
                    .isEqualTo(counts);
        }
    }

    /** The run's one row in a rendered context. */
    private static JsonNode rowOf(JsonNode context, UUID jobId) {
        var rows = new ArrayList<JsonNode>();
        for (var row : context.path("attempts")) {
            if (row.path("jobId").asString().equals(jobId.toString())) rows.add(row);
        }
        assertThat(rows).as("the run is listed once").hasSize(1);
        return rows.getFirst();
    }

    @Autowired
    SqlReadMeasurement reads;

    @Test
    void shouldReadTheDevelopersAttemptsInAFixedNumberOfStatementsHoweverManyRunsTheWorkspaceRetains() {
        long colleague = Objects.requireNonNull(data.member(workspace()).getId());
        var rows = new BoardReviewRows(jdbc);
        Runnable runs = () -> {
            for (int run = 0; run < 3; run++) {
                var own = retainedReview(null);
                retainedRun(UUID.randomUUID(), own.reviewId(), List.of(own));
                var theirs = retainedReview(null, colleague);
                retainedRun(UUID.randomUUID(), theirs.reviewId(), List.of(theirs));
                var boards = retainedReview(null);
                retainedRun(UUID.randomUUID(), boards.reviewId(), List.of(boards));
                rows.asBoardReview(boards.reviewId());
            }
        };
        runs.run();
        var few = reads.measure(() -> attempts.overview(workspace(), developerId));
        runs.run();
        runs.run();
        var many = reads.measure(() -> attempts.overview(workspace(), developerId));

        assertThat(few.value().path("attempts")).hasSize(3);
        assertThat(many.value().path("attempts")).hasSize(9);
        assertThat(many.value().path("coverage").path("attributionComplete").asBoolean())
                .isTrue();
        assertThat(many.cost().statements()).isEqualTo(few.cost().statements());
    }

    @Test
    void shouldNameNoWorkOrPersonOfABoardReviewsRun() {
        var assignment = retainedReview(null);
        var jobId = retainedRun(UUID.randomUUID(), assignment.reviewId(), List.of(assignment));
        assertThat(assignments.retained(workspace(), assignment.reviewId(), jobId, List.of(assignment)))
                .as("before the review is a board's, as a control")
                .hasSize(1);

        var rows = new BoardReviewRows(jdbc);
        rows.asBoardReview(assignment.reviewId());

        assertThat(assignments.retained(workspace(), assignment.reviewId(), jobId, List.of(assignment)))
                .as("no reader here names a board review's work")
                .isEmpty();
    }

    /** The two shapes a board review's run has: with the assignments its input froze, and bound by the review alone. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldKeepEveryDevelopersAttemptsCompleteAfterABoardReview(boolean frozen) {
        long colleague = Objects.requireNonNull(data.member(workspace()).getId());
        var own = retainedReview(null);
        var ownJob = retainedRun(UUID.randomUUID(), own.reviewId(), List.of(own));
        UUID boardJob = UUID.randomUUID();
        var board = retainedReview(frozen ? null : boardJob);
        if (frozen) retainedRun(boardJob, board.reviewId(), List.of(board));
        var rows = new BoardReviewRows(jdbc);
        rows.asBoardReview(board.reviewId());

        var member = attempts.overview(workspace(), developerId);
        var outsider = attempts.overview(workspace(), colleague);

        assertThat(member.path("attempts"))
                .singleElement()
                .satisfies(row -> assertThat(row.path("jobId").asString()).isEqualTo(ownJob.toString()));
        assertThat(outsider.path("attempts")).isEmpty();
        for (var overview : List.of(member, outsider)) {
            assertThat(overview.path("coverage").path("attributionComplete").asBoolean())
                    .as("a board review's run is nobody's own attempt, so nobody's list misses it")
                    .isTrue();
            assertThat(overview.path("coverage").has("attributionNote")).isFalse();
            assertThat(overview.toString())
                    .as("the board review stays unnamed")
                    .doesNotContain(boardJob.toString())
                    .doesNotContain(board.reviewId().toString());
        }
        assertThat(itemPath(colleague).path("status").asString())
                .as("the item's only runs are not the colleague's, and the read is complete, so it says so")
                .isEqualTo("NOT_FOUND");
    }

    /** The reviewed item's own resource, as the developer's conversation reads it. */
    private JsonNode itemPath(long developer) {
        var item = scenario.item();
        return attempts.read(
                        workspace(),
                        developer,
                        ReviewAttemptsContentSource.resourceOf(
                                item.getKind(), Objects.requireNonNull(item.getSourceId())),
                        ConversationContextRequest.Sources.NONE)
                .orElseThrow();
    }

    /** The source reads the newest 200 runs. As many newer runs of a board review leave a person's older run in it. */
    @Test
    void shouldStillListAPersonsRunAfterMoreBoardRunsThanItReads() {
        var own = retainedReview(null);
        var ownJob = retainedRun(UUID.randomUUID(), own.reviewId(), List.of(own));
        var board = retainedReview(null);
        for (int run = 0; run < 200; run++) retainedRun(UUID.randomUUID(), board.reviewId(), List.of(board));
        var rows = new BoardReviewRows(jdbc);
        rows.asBoardReview(board.reviewId());

        var overview = attempts.overview(workspace(), developerId);

        assertThat(overview.path("attempts"))
                .singleElement()
                .satisfies(row -> assertThat(row.path("jobId").asString()).isEqualTo(ownJob.toString()));
        assertThat(overview.path("coverage").path("listingComplete").asBoolean())
                .isTrue();
    }

    /** Only a board review's run is left out in silence: another run that names nobody may be anyone's own. */
    @Test
    void shouldSayTheListIsIncompleteForAnOperationalRunThatItCannotAttribute() {
        var operational = retainedReview(null);
        retainedRun(UUID.randomUUID(), operational.reviewId(), List.of());
        new BoardReviewRows(jdbc).audience(operational.reviewId(), ReviewAudience.OPERATIONAL);

        var coverage = attempts.overview(workspace(), developerId).path("coverage");

        assertThat(coverage.path("attributionComplete").asBoolean()).isFalse();
    }

    @Test
    void shouldReadWhoARetainedRunWasAboutWhileExecutionStillRefusesIt() {
        var assignment = retainedReview(null);
        var jobId = retainedRun(UUID.randomUUID(), assignment.reviewId(), List.of(assignment));

        var job = jobs.findById(jobId).orElseThrow();
        assertThatThrownBy(() -> execution.load(job))
                .as("the execution owner refuses an assignment without an executable method, as it must")
                .isInstanceOf(JobPreparationException.class)
                .hasMessageContaining("frozen review assignment is unavailable");

        assertThat(assignments.retained(workspace(), assignment.reviewId(), jobId, List.of(assignment)))
                .singleElement()
                .satisfies(retained -> {
                    assertThat(retained.id()).isEqualTo(assignment);
                    assertThat(retained.item().itemId())
                            .isEqualTo(scenario.item().getId());
                    assertThat(retained.people()).containsExactly(developerId);
                });
        var overview = attempts.overview(workspace(), developerId);
        assertThat(overview.path("attempts"))
                .singleElement()
                .satisfies(row -> assertThat(row.path("jobId").asString()).isEqualTo(jobId.toString()));
        assertThat(overview.path("coverage").path("attributionComplete").asBoolean())
                .as("the retained run is attributable, so coverage is complete and the context does not fail")
                .isTrue();
    }

    @Test
    void shouldReadRetainedAttributionOnlyInItsOwnWorkspaceReviewAndForItsOwnDeveloper() {
        var assignment = retainedReview(null);
        var jobId = retainedRun(UUID.randomUUID(), assignment.reviewId(), List.of(assignment));
        var other = data.scenario();

        assertThat(assignments.retained(other.workspace().getId(), assignment.reviewId(), jobId, List.of(assignment)))
                .as("another workspace cannot read this review's attribution")
                .isEmpty();
        assertThat(assignments.retained(
                        workspace(),
                        assignment.reviewId(),
                        jobId,
                        List.of(new ReviewAssignmentId(
                                UUID.randomUUID(), assignment.practiceId(), assignment.itemId()))))
                .as("a key naming another review selects nothing")
                .isEmpty();
        var colleagueId = Objects.requireNonNull(data.member(workspace()).getId());
        assertThat(attempts.overview(workspace(), colleagueId).toString())
                .as("a run about one developer is never shown to another")
                .doesNotContain(jobId.toString());
    }

    @Test
    void shouldReadARunWithoutRecordedAssignmentsOnlyThroughTheReviewsBindingToIt() {
        var boundJob = UUID.randomUUID();
        var bound = retainedReview(boundJob);
        var unbound = retainedReview(null);
        var unboundJob = retainedRun(UUID.randomUUID(), unbound.reviewId(), List.of());

        assertThat(assignments.retained(workspace(), bound.reviewId(), boundJob, List.of()))
                .singleElement()
                .satisfies(retained -> assertThat(retained.people()).containsExactly(developerId));
        assertThat(assignments.retained(workspace(), unbound.reviewId(), unboundJob, List.of()))
                .as("nothing binds the review's rows to this run, so its attribution is unknown")
                .isEmpty();
        assertThat(attempts.overview(workspace(), developerId)
                        .path("coverage")
                        .path("attributionComplete")
                        .asBoolean())
                .isFalse();
    }

    @Test
    void shouldReadExactlyTheRecordedRowsOfTheRunsOwnReviewAndRefuseAnyKeyItCannotRead() {
        var first = retainedReview(null);
        var second = retainedReview(null);
        var jobId = retainedRun(UUID.randomUUID(), first.reviewId(), List.of(first));

        assertThat(assignments.retained(workspace(), first.reviewId(), jobId, List.of(first)))
                .as("one scoped read returns this review's recorded row, not the same item's row of another review")
                .extracting(ReviewAssignmentQuery.Retained::id)
                .containsExactly(first);
        assertThat(assignments.retained(workspace(), first.reviewId(), jobId, List.of(first, second)))
                .as("a key of another review refuses the whole selection")
                .isEmpty();
        assertThat(assignments.retained(
                        workspace(),
                        first.reviewId(),
                        jobId,
                        List.of(
                                first,
                                new ReviewAssignmentId(
                                        first.reviewId(), first.practiceId() + 1_000_000, first.itemId()))))
                .as("a recorded key without its retained row refuses the whole selection")
                .isEmpty();
    }

    @Test
    void shouldReadABoundRunWithOrWithoutAFrozenAuthor() {
        var withAuthorJob = UUID.randomUUID();
        var withAuthor = retainedReview(withAuthorJob);
        var withoutAuthorJob = UUID.randomUUID();
        var withoutAuthor = retainedReview(withoutAuthorJob, null);

        assertThat(assignments.retained(workspace(), withAuthor.reviewId(), withAuthorJob, List.of()))
                .singleElement()
                .satisfies(retained -> assertThat(retained.people()).containsExactly(developerId));
        assertThat(assignments.retained(workspace(), withoutAuthor.reviewId(), withoutAuthorJob, List.of()))
                .singleElement()
                .satisfies(retained -> assertThat(retained.people()).isEmpty());
        assertThat(assignments.retained(workspace(), withoutAuthor.reviewId(), withAuthorJob, List.of()))
                .as("another review's binding does not attribute this review")
                .isEmpty();
    }

    @Test
    void shouldStateThePartialReviewBesideItsCompletedRunWhenPracticesWereWithheld() {
        var colleagueId = Objects.requireNonNull(data.member(workspace()).getId());
        var reviewId = endedReview(ReviewStatus.PARTIAL, ReviewStopReason.EXECUTION_INCOMPLETE);
        var judged = practice();
        var alsoJudged = practice();
        var incomplete = practice();
        var requested = Stream.of(judged, alsoJudged, incomplete)
                .map(practice -> new ReviewAssignmentId(
                        reviewId, practice.getId(), scenario.item().getId()))
                .toList();
        var jobId = retainedRun(UUID.randomUUID(), reviewId, "COMPLETED", requested);
        member(reviewId, judged, jobId, ReviewItemState.JUDGED, null, developerId);
        member(reviewId, alsoJudged, jobId, ReviewItemState.JUDGED, null, developerId);
        member(reviewId, incomplete, jobId, ReviewItemState.WITHHELD, "EXECUTION_INCOMPLETE", developerId);
        // Withheld before the run started: never handed to it, so only the review's own rows can count it.
        var unsupported = member(
                reviewId, practice(), null, ReviewItemState.WITHHELD, "item_capability_unsupported", developerId);
        // Attributed to a colleague: the developer's counts must leave it out.
        member(
                reviewId,
                practice(AboutRole.ASSIGNEE),
                null,
                ReviewItemState.WITHHELD,
                "source_contract_unsupported",
                colleagueId);

        assertThat(assignments.retained(workspace(), reviewId, jobId, requested))
                .as("the run's own selection misses the member withheld before it ran")
                .extracting(ReviewAssignmentQuery.Retained::id)
                .containsExactlyInAnyOrderElementsOf(requested)
                .doesNotContain(unsupported);
        assertReadAsRecorded(jobId, "PARTIAL", "EXECUTION_INCOMPLETE", new Counts(4, 2, 2, 0));
    }

    @Test
    void shouldStateNoWithheldMembersBesideACompletedRunWhenItsReviewIsComplete() {
        var earlier = endedReview(ReviewStatus.PARTIAL, ReviewStopReason.DEADLINE);
        member(earlier, practice(), null, ReviewItemState.WITHHELD, "DEADLINE", developerId);
        var reviewId = endedReview(ReviewStatus.COMPLETE, null);
        var judged = practice();
        var alsoJudged = practice();
        var requested = Stream.of(judged, alsoJudged)
                .map(practice -> new ReviewAssignmentId(
                        reviewId, practice.getId(), scenario.item().getId()))
                .toList();
        var jobId = retainedRun(UUID.randomUUID(), reviewId, "COMPLETED", requested);
        member(reviewId, judged, jobId, ReviewItemState.JUDGED, null, developerId);
        member(reviewId, alsoJudged, jobId, ReviewItemState.JUDGED, null, developerId);

        assertReadAsRecorded(jobId, "COMPLETE", null, new Counts(2, 2, 0, 0));
    }
}
