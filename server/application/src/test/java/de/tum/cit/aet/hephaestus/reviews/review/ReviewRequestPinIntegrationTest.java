package de.tum.cit.aet.hephaestus.reviews.review;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.agentruns.spi.ModelKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLifecycle;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLifecycle.Cause;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionStrategy;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.practices.contract.ReadNeed;
import de.tum.cit.aet.hephaestus.practices.contract.ReviewedByKind;
import de.tum.cit.aet.hephaestus.practices.practice.Practice;
import de.tum.cit.aet.hephaestus.practices.practice.PracticeState;
import de.tum.cit.aet.hephaestus.practices.version.DefinitionTestFixtures;
import de.tum.cit.aet.hephaestus.practices.version.PracticeDefinition;
import de.tum.cit.aet.hephaestus.practices.version.PracticeReadSource;
import de.tum.cit.aet.hephaestus.practices.version.PracticeReads;
import de.tum.cit.aet.hephaestus.practices.version.PracticeVersionService;
import de.tum.cit.aet.hephaestus.practices.version.WorkflowPin;
import de.tum.cit.aet.hephaestus.practices.version.WorkflowVersionService;
import de.tum.cit.aet.hephaestus.reviews.handler.WorkflowInputs;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.scan.ScanReportTestData;
import de.tum.cit.aet.hephaestus.reviews.spi.BoundModelSlot;
import de.tum.cit.aet.hephaestus.reviews.spi.FrozenModel;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentQuery;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewCaptureDecision;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewRequest;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewService;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewSnapshotQuery;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewVersionKind;
import de.tum.cit.aet.hephaestus.reviews.spi.WorkflowInvocation;
import de.tum.cit.aet.hephaestus.testconfig.ItemFixtures;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.evidence.SourceKind;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.ItemRegistration;
import de.tum.cit.aet.hephaestus.work.spi.ItemSnapshot;
import de.tum.cit.aet.hephaestus.work.spi.ItemVersion;
import de.tum.cit.aet.hephaestus.work.spi.ReviewRequestReason;
import de.tum.cit.aet.hephaestus.work.workspace.RepositoryToMonitorRepository;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.project.TeamProjectRows;
import de.tum.cit.aet.hephaestus.workspaces.project.TeamProjectService;
import de.tum.cit.aet.hephaestus.workspaces.spi.ReviewAudience;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceQueries;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

class ReviewRequestPinIntegrationTest extends AbstractResultAdmissionIntegrationTest {
    private static final String COMMIT = "a".repeat(40);
    private static final String GITLAB = "https://gitlab.example.test";

    @Autowired
    private ScanReportTestData data;

    @Autowired
    private ReviewService service;

    @Autowired
    private ReviewRepository reviews;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private PlatformTransactionManager transactions;

    @Autowired
    private ReviewRequestService requests;

    @Autowired
    private ReviewIntegrationData reviewData;

    @Autowired
    private ReviewPracticeRepository assignments;

    @Autowired
    private PracticeVersionService practiceVersions;

    @Autowired
    private ItemIndexService writer;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private ConnectionLifecycle lifecycle;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private RepositoryRepository repositories;

    @Autowired
    private RepositoryToMonitorRepository monitors;

    @Autowired
    private ReviewPlanner planner;

    @Autowired
    private ReviewRecorder recorder;

    @Autowired
    private WorkflowVersionService packages;

    @Autowired
    private JsonMapper json;

    @Autowired
    private WorkspaceQueries workspaceQueries;

    private Practice filePractice;
    private long workspaceId;
    private long accountId;
    private ItemRef repository;
    private ItemSnapshot pinned;

    @BeforeEach
    void setUp() {
        var scenario = data.scenario();
        var workspace = scenario.owner().workspace();
        filePractice = scenario.owner().practice();
        workspaceId = workspace.getId();
        accountId = Objects.requireNonNull(scenario.owner().account().getId());
        repository = monitoredRepository(workspace);
        pinned = ItemFixtures.snapshot(repository, Map.of("defaultBranch", "main"))
                .version(new ItemVersion(COMMIT, null))
                .build();
        when(budget.canRequest(eq(workspaceId), eq(ReviewKind.SCAN), any())).thenReturn(true);
        when(models.models(eq(workspaceId), anyList()))
                .thenReturn(List.of(new BoundModelSlot(
                        "review",
                        ModelKind.CHAT,
                        new FrozenModel("instance:1", "OPENAI_COMPLETIONS", "test-model", null, Map.of()))));
    }

    @Test
    void shouldRefuseARemovedTeamBeforeRecordingTheReview(@Autowired TeamProjectService projects) {
        var team = new TeamProjectRows(jdbc).team(workspaceId, "Cups");
        projects.remove(workspaceId, team);
        assertTeamRefused(team);
    }

    @Test
    void shouldRefuseAnotherWorkspacesTeamBeforeRecordingTheReview() {
        var other = reviewData.scenario().workspace();
        assertTeamRefused(new TeamProjectRows(jdbc).team(other.getId(), "Cups"));
    }

    @Test
    void shouldRefuseAnUnknownTeamBeforeRecordingTheReview() {
        assertTeamRefused(UUID.randomUUID());
    }

    private void assertTeamRefused(UUID team) {
        var request = teamScan(team);
        assertThatThrownBy(() -> service.request(request))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("The team is not available in this workspace.");
        assertThat(reviews.findByWorkspaceIdAndRequestKey(workspaceId, Objects.requireNonNull(request.requestKey())))
                .isEmpty();
    }

    @Test
    void shouldHoldOffTeamRemovalUntilTheReviewCommits(@Autowired TeamProjectService projects) throws Exception {
        var team = new TeamProjectRows(jdbc).team(workspaceId, "Cups");
        var request = teamScan(team);
        var removal = new AtomicReference<Future<?>>();
        try (var executor = Executors.newSingleThreadExecutor()) {
            // The request checks the budget before the pin and again in the recording transaction.
            when(budget.canRequest(eq(workspaceId), eq(ReviewKind.SCAN), any()))
                    .thenReturn(true)
                    .thenAnswer(call -> {
                        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                            @Override
                            public void beforeCommit(boolean readOnly) {
                                reviews.flush();
                                var pending = executor.submit(() -> projects.remove(workspaceId, team));
                                removal.set(pending);
                                awaitBlocked(pending);
                            }
                        });
                        return true;
                    });
            var id = service.request(request);
            Objects.requireNonNull(removal.get()).get(30, TimeUnit.SECONDS);
            assertThat(reviews.findById(id).orElseThrow().getAudienceTeamId()).isEqualTo(team);
        }
    }

    @Test
    void shouldRefuseAReviewThatWaitedForTeamRemoval(@Autowired TeamProjectService projects) throws Exception {
        var team = new TeamProjectRows(jdbc).team(workspaceId, "Cups");
        try (var executor = Executors.newSingleThreadExecutor()) {
            var request = new TransactionTemplate(transactions).execute(status -> {
                projects.remove(workspaceId, team);
                var pending = executor.submit(() -> assertTeamRefused(team));
                awaitBlocked(pending);
                return pending;
            });
            Objects.requireNonNull(request).get(30, TimeUnit.SECONDS);
        }
    }

    private void awaitBlocked(Future<?> pending) {
        await().pollInSameThread().atMost(Duration.ofSeconds(10)).until(() -> {
            // A connection opened after the first poll is absent from the transaction's first snapshot.
            jdbc.execute("SELECT pg_stat_clear_snapshot()");
            return pending.isDone()
                    || Boolean.TRUE.equals(jdbc.queryForObject(
                            "SELECT EXISTS(SELECT 1 FROM pg_stat_activity WHERE pg_backend_pid()=ANY(pg_blocking_pids(pid)))",
                            Boolean.class));
        });
        assertThat(pending.isDone()).isFalse();
    }

    private ReviewRequest teamScan(UUID team) {
        doReturn(pinned).when(productItems).pin(eq(repository), isNull());
        return scanBuilder(UUID.randomUUID())
                .audience(ReviewAudience.TEAM)
                .audienceTeamId(team)
                .build();
    }

    @Test
    void shouldLeaveTheWorkspaceUnlockedWhenTheScanPinFetches() throws Exception {
        var pinning = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var transactionAtPin = new AtomicReference<Boolean>();
        doAnswer(call -> {
                    transactionAtPin.set(TransactionSynchronizationManager.isActualTransactionActive());
                    pinning.countDown();
                    assertThat(release.await(30, TimeUnit.SECONDS)).isTrue();
                    return pinned;
                })
                .when(productItems)
                .pin(eq(repository), isNull());
        var executor = Executors.newSingleThreadExecutor();
        try {
            var requested = executor.submit(() -> service.request(scan(UUID.randomUUID())));
            assertThat(pinning.await(30, TimeUnit.SECONDS)).isTrue();

            var locked = new TransactionTemplate(transactions)
                    .execute(status -> jdbc.queryForObject(
                            "SELECT id FROM workspace WHERE id = ? FOR UPDATE NOWAIT", Long.class, workspaceId));
            release.countDown();

            assertThat(locked).isEqualTo(workspaceId);
            assertThat(transactionAtPin.get()).isFalse();
            var review = reviews.findById(requested.get(30, TimeUnit.SECONDS)).orElseThrow();
            assertThat(review.getItemVersion()).isEqualTo(COMMIT);
            assertThat(review.getChecks().path("ref").asString()).isEqualTo("main");
        } finally {
            release.countDown();
            executor.shutdownNow();
        }
    }

    @Test
    void shouldReturnTheReviewThatAReplayRecordedWhileThePinFetched() throws Exception {
        var key = UUID.randomUUID();
        var pin = blockFirstPin(repository, pinned);
        var executor = Executors.newSingleThreadExecutor();
        try {
            var first = executor.submit(() -> service.request(scan(key)));
            assertThat(pin.pinning().await(30, TimeUnit.SECONDS)).isTrue();
            var replay = service.request(scan(key));
            pin.release().countDown();

            assertThat(first.get(30, TimeUnit.SECONDS)).isEqualTo(replay);
            assertThat(reviews.findByWorkspaceIdAndItemIdOrderByOrderedAtDescIdDesc(workspaceId, repository.itemId()))
                    .singleElement()
                    .satisfies(review -> assertThat(review.getId()).isEqualTo(replay));
        } finally {
            pin.release().countDown();
            executor.shutdownNow();
        }
    }

    @Test
    void shouldRefuseAScanWhenAnotherScanStartedWhileThePinFetched() throws Exception {
        var pin = blockFirstPin(repository, pinned);
        var executor = Executors.newSingleThreadExecutor();
        try {
            var first = executor.submit(() -> service.request(scan(UUID.randomUUID())));
            assertThat(pin.pinning().await(30, TimeUnit.SECONDS)).isTrue();
            var other = service.request(scan(UUID.randomUUID()));
            pin.release().countDown();

            assertThatThrownBy(() -> first.get(30, TimeUnit.SECONDS))
                    .isInstanceOf(ExecutionException.class)
                    .cause()
                    .isInstanceOfSatisfying(
                            ReviewRequestRejected.class,
                            refusal ->
                                    assertThat(refusal.reason()).isEqualTo(ReviewRequestRejected.Reason.SCAN_ACTIVE));
            assertThat(reviews.findByWorkspaceIdAndItemIdOrderByOrderedAtDescIdDesc(workspaceId, repository.itemId()))
                    .singleElement()
                    .satisfies(review -> assertThat(review.getId()).isEqualTo(other));
        } finally {
            pin.release().countDown();
            executor.shutdownNow();
        }
    }

    /** The access ends before the data is erased, so the repository's item is still there. */
    @Test
    void shouldRefuseAScanWhenItsConnectionEndedWhileThePinFetched() {
        doAnswer(call -> {
                    lifecycle.disconnect(
                            connections.findByWorkspaceId(workspaceId).getFirst(),
                            Cause.byAccount(
                                    "DISCONNECT",
                                    "ADMIN",
                                    null,
                                    UUID.randomUUID().toString(),
                                    null),
                            mock(ConnectionStrategy.class));
                    return pinned;
                })
                .when(productItems)
                .pin(eq(repository), isNull());

        assertThatThrownBy(() -> service.request(scan(UUID.randomUUID())))
                .isInstanceOfSatisfying(
                        ReviewRequestRejected.class,
                        refusal ->
                                assertThat(refusal.eventReason()).isEqualTo(ReviewRequestReason.OUT_OF_REVIEW_SCOPE));
        assertThat(productItems.find(workspaceId, repository.itemId())).isPresent();
        assertThat(reviews.findByWorkspaceIdAndItemIdOrderByOrderedAtDescIdDesc(workspaceId, repository.itemId()))
                .isEmpty();
    }

    @Test
    void shouldRefuseAnItemReviewOfARepositoryBeforeItsPin() {
        doThrow(new AssertionError("A refused request pins nothing"))
                .when(productItems)
                .pin(any(), any());

        assertThatThrownBy(() -> requests.request(workspaceId, repository.itemId(), accountId))
                .isInstanceOfSatisfying(
                        ReviewRequestRejected.class,
                        refusal ->
                                assertThat(refusal.reason()).isEqualTo(ReviewRequestRejected.Reason.ITEM_INELIGIBLE));
    }

    @Test
    void shouldRefuseAnExplicitSelectionOutsideASetupThatNamesAPracticeThatNobodyReviews() {
        var review = itemReview();
        recordFingerprintReads(review.ref());
        long stopped = Objects.requireNonNull(new TransactionTemplate(transactions)
                .execute(status -> practiceVersions
                        .create(new PracticeVersionService.NewPractice(
                                review.workspace(),
                                "stopped-" + UUID.randomUUID().toString().substring(0, 8),
                                review.practice().getKind(),
                                DefinitionTestFixtures.reviewedBy(review.definition(), ReviewedByKind.NOBODY),
                                null,
                                0,
                                review.request().requestedById(),
                                PracticeState.ACTIVE,
                                null))
                        .getId()));
        var request = ReviewRequest.builder()
                .workspaceId(review.workspace())
                .itemId(review.ref().itemId())
                .kind(ReviewKind.ITEM)
                .origin(ReviewOrigin.REQUEST)
                .requestedById(review.request().requestedById())
                .practiceIds(List.of(review.practice().getId(), stopped))
                .build();

        // Only a request through a review setup skips a stopped practice; a person who chose it chooses again.
        assertThatThrownBy(() -> service.request(request))
                .isInstanceOfSatisfying(ReviewRequestRejected.class, refusal -> {
                    assertThat(refusal.reason()).isEqualTo(ReviewRequestRejected.Reason.ITEM_INELIGIBLE);
                    assertThat(refusal.getBody().getDetail())
                            .isEqualTo("Select eligible practices from this workspace.");
                    assertThat(refusal.getBody().getProperties())
                            .containsEntry("label", ReviewRefusal.PRACTICES_NOT_ELIGIBLE.label());
                });
        assertThat(reviews.findByWorkspaceIdAndItemIdOrderByOrderedAtDescIdDesc(
                        review.workspace(), review.ref().itemId()))
                .isEmpty();
    }

    @Test
    void shouldStoreWhichPracticesOnePackageChecksAndStageItForTheirRun(
            @Autowired ReviewSnapshotQuery snapshots,
            @Autowired ReviewAssignmentQuery members,
            @Autowired WorkflowInputs inputs) {
        var review = itemReview();
        recordFingerprintReads(review.ref());
        var second = practiceVersions.create(new PracticeVersionService.NewPractice(
                review.workspace(),
                "says-how-to-verify",
                review.practice().getKind(),
                review.definition(),
                null,
                0,
                review.request().requestedById(),
                PracticeState.ACTIVE,
                null));
        var reviewAgent = List.of("review-agent");
        long workflow = workflowPackage(
                review.workspace(), review.practice(), Map.of("names-issue", reviewAgent, "verify", reviewAgent));
        practiceVersions.appendWithWorkflow(
                review.practice(), review.definition(), new WorkflowPin(workflow, "names-issue"), null);
        practiceVersions.appendWithWorkflow(second, review.definition(), new WorkflowPin(workflow, "verify"), null);

        var id = service.request(ReviewRequest.builder()
                .workspaceId(review.workspace())
                .itemId(review.ref().itemId())
                .kind(ReviewKind.ITEM)
                .origin(ReviewOrigin.REQUEST)
                .requestedById(review.request().requestedById())
                .practiceIds(List.of(review.practice().getId(), second.getId()))
                .build());

        var stored = snapshots.find(review.workspace(), id).orElseThrow();
        var both = List.of(review.practice().getId(), second.getId());
        assertThat(stored.invocations()).containsExactly(new WorkflowInvocation(workflow, both));
        var staged = new HashMap<String, byte[]>();
        inputs.stage(
                staged,
                UUID.randomUUID(),
                stored,
                List.copyOf(
                        members.findForItem(review.workspace(), id, review.ref().itemId(), both)
                                .values()));
        assertThat(staged)
                .containsOnlyKeys(
                        "inputs/workflows/0/workflow.json",
                        "inputs/workflows/0/workflow.ts",
                        "inputs/workflows/0/run.json");
        assertThat(json.readTree(staged.get("inputs/workflows/0/run.json")).path("assignments"))
                .extracting(open -> open.path("practice").asString())
                .containsExactlyInAnyOrder("names-issue", "verify");
    }

    @Test
    void shouldStoreTheRunOfThePinnedPackageForATrial(@Autowired ReviewSnapshotQuery snapshots) {
        var review = itemReview();
        recordFingerprintReads(review.ref());
        long practice = another(review, List.of("review-agent"));

        var id = service.request(ReviewRequest.builder()
                .workspaceId(review.workspace())
                .itemId(review.ref().itemId())
                .kind(ReviewKind.TRIAL)
                .origin(ReviewOrigin.TRIAL)
                .requestedById(review.request().requestedById())
                .practiceIds(List.of(practice))
                .requestKey(UUID.randomUUID())
                .requestDigest("d".repeat(64))
                .build());

        assertThat(snapshots.find(review.workspace(), id).orElseThrow().invocations())
                .extracting(WorkflowInvocation::practiceIds)
                .containsExactly(List.of(practice));
    }

    /** Saves a package that checks practices like {@code like} in one run, each with the model purposes it lists. */
    private long workflowPackage(long workspace, Practice like, Map<String, List<String>> purposes) {
        var practices = new HashMap<String, Map<String, Object>>();
        purposes.forEach((slug, models) -> {
            var part = new HashMap<String, Object>();
            part.put("itemKind", like.getKind().value());
            part.put("modelPurposes", models);
            practices.put(slug, part);
        });
        var manifest = json.writeValueAsString(Map.of(
                "format",
                "hephaestus.workflow/1",
                "name",
                "Hand-off",
                "runsTogether",
                true,
                "steps",
                List.of(Map.of("name", "read-linked-issue", "kind", "READ", "label", "Reading the linked issue")),
                "practices",
                practices));
        return packages.save(
                workspace, "hand-off", Map.of("workflow.json", manifest, "workflow.ts", "export {};\n"), null);
    }

    @Test
    void shouldTreatATrialPinOfAnotherPracticeInTheWorkspaceAsMissing() {
        var review = itemReview();
        var other = practiceVersions.create(new PracticeVersionService.NewPractice(
                review.workspace(),
                "other-trial-practice",
                review.practice().getKind(),
                review.definition(),
                null,
                0,
                review.request().requestedById()));
        var trial = ReviewRequest.builder()
                .workspaceId(review.workspace())
                .itemId(review.ref().itemId())
                .kind(ReviewKind.TRIAL)
                .requestKey(UUID.randomUUID())
                .requestDigest("d".repeat(64))
                .origin(ReviewOrigin.TRIAL)
                .requestedById(review.request().requestedById())
                .practiceIds(List.of(review.practice().getId()))
                .practiceVersionId(
                        Objects.requireNonNull(other.getCurrentVersion().getId()))
                .build();

        assertThatThrownBy(() -> service.request(trial)).isInstanceOf(EntityNotFoundException.class);
        assertThat(reviews.findByWorkspaceIdAndItemIdOrderByOrderedAtDescIdDesc(
                        review.workspace(), review.ref().itemId()))
                .isEmpty();
    }

    @Test
    void shouldReplayATrialRecordedWhileTheFirstRequestPinsTheItem() throws Exception {
        var review = itemReview();
        recordFingerprintReads(review.ref());
        var trial = ReviewRequest.builder()
                .workspaceId(review.workspace())
                .itemId(review.ref().itemId())
                .kind(ReviewKind.TRIAL)
                .origin(ReviewOrigin.TRIAL)
                .requestedById(review.request().requestedById())
                .practiceIds(List.of(review.practice().getId()))
                .requestKey(UUID.randomUUID())
                .requestDigest("d".repeat(64))
                .build();
        var pin = blockFirstPin(review.ref(), review.pinned());
        var executor = Executors.newSingleThreadExecutor();
        try {
            var first = executor.submit(() -> service.request(trial));
            assertThat(pin.pinning().await(30, TimeUnit.SECONDS)).isTrue();
            var id = service.request(trial);
            pin.release().countDown();
            assertThat(first.get(30, TimeUnit.SECONDS)).isEqualTo(id);
            assertThat(reviews.findByWorkspaceIdAndItemIdOrderByOrderedAtDescIdDesc(
                            review.workspace(), review.ref().itemId()))
                    .singleElement()
                    .satisfies(row -> assertThat(row.getId()).isEqualTo(id));
        } finally {
            pin.release().countDown();
            executor.shutdownNow();
        }
    }

    @Test
    void shouldRecordATrialOfOnePracticeForItsRequesterAndQueueASecondWhileItRuns() {
        var review = itemReview();
        recordFingerprintReads(review.ref());
        var builder = ReviewRequest.builder()
                .workspaceId(review.workspace())
                .itemId(review.ref().itemId())
                .kind(ReviewKind.TRIAL)
                .origin(ReviewOrigin.TRIAL)
                .requestedById(review.request().requestedById())
                .practiceIds(List.of(review.practice().getId()));
        assertThatThrownBy(() -> service.request(builder.build())).isInstanceOf(IllegalArgumentException.class);
        var trial = builder.requestKey(UUID.randomUUID())
                .requestDigest("d".repeat(64))
                .build();

        var id = service.request(trial);

        var row = reviews.findById(id).orElseThrow();
        assertThat(row.getKind()).isEqualTo(ReviewKind.TRIAL);
        assertThat(row.getOrigin()).isEqualTo(ReviewOrigin.TRIAL);
        assertThat(row.getRequestedById()).isEqualTo(review.request().requestedById());
        assertThat(assignments.findByWorkspaceIdAndReviewIdOrderByPracticeIdAsc(review.workspace(), id))
                .singleElement()
                .satisfies(assignment -> assertThat(assignment.getPracticeId())
                        .isEqualTo(review.practice().getId()));
        assertThat(service.request(trial)).isEqualTo(id);
        var second = builder.requestKey(UUID.randomUUID()).build();
        assertThat(service.request(second)).isNotEqualTo(id);
        // A trial holds nothing of the work's own reviews: a requested review of the same work still runs.
        assertThat(service.request(review.request())).isNotEqualTo(id);
    }

    @Test
    void shouldRecordWhoReadsEachNewReviewAndWhatItPinned() {
        doReturn(pinned).when(productItems).pin(eq(repository), isNull());
        var scan = reviews.findById(service.request(scan(UUID.randomUUID()))).orElseThrow();
        var review = itemReview();
        recordFingerprintReads(review.ref());
        var trial = reviews.findById(service.request(ReviewRequest.builder()
                        .workspaceId(review.workspace())
                        .itemId(review.ref().itemId())
                        .kind(ReviewKind.TRIAL)
                        .requestKey(UUID.randomUUID())
                        .requestDigest("d".repeat(64))
                        .origin(ReviewOrigin.TRIAL)
                        .requestedById(review.request().requestedById())
                        .practiceIds(List.of(review.practice().getId()))
                        .build()))
                .orElseThrow();
        var itemReview = reviews.findById(service.request(review.request())).orElseThrow();

        assertThat(List.of(scan, trial, itemReview))
                .extracting(Review::getVersionKind, Review::getAudience, Review::getAudienceTeamId, Review::getSetupId)
                .containsExactly(
                        tuple(ReviewVersionKind.REPOSITORY_COMMIT, ReviewAudience.OPERATIONAL, null, null),
                        tuple(ReviewVersionKind.ITEM_REVISION, ReviewAudience.OPERATIONAL, null, null),
                        tuple(ReviewVersionKind.ITEM_REVISION, ReviewAudience.PERSONAL, null, null));
    }

    @Test
    void shouldReadTheQueuedSourcesWithNoTransactionWhenAnItemReviewIsRequested() {
        var review = itemReview();
        var transactionAtRead = recordFingerprintReads(review.ref());

        var id = service.request(review.request());

        assertThat(transactionAtRead).containsExactly(false);
        var decision = Objects.requireNonNull(assignments
                .findByWorkspaceIdAndReviewIdAndPracticeId(
                        review.workspace(), id, review.practice().getId())
                .orElseThrow()
                .getCaptureDecision());
        assertThat(decision.path(ReviewCaptureDecision.SOURCE_FINGERPRINTS).properties())
                .isNotEmpty()
                .allSatisfy(entry -> assertThat(entry.getValue().asString()).isEqualTo("read"));
    }

    @Test
    void shouldRefuseARequestThatStartsInsideATransaction() {
        var review = itemReview();
        doThrow(new AssertionError("A refused request pins nothing"))
                .when(productItems)
                .pin(any(), any());

        assertThatThrownBy(() ->
                        new TransactionTemplate(transactions).execute(status -> service.request(review.request())))
                .isInstanceOf(IllegalStateException.class);
        assertThat(reviews.findByWorkspaceIdAndItemIdOrderByOrderedAtDescIdDesc(
                        review.workspace(), review.ref().itemId()))
                .isEmpty();
    }

    @Test
    void shouldAskForTheItemReviewAgainWhenAPracticeReadsAnotherSourceDuringTheUnlockedRead() throws Exception {
        var review = itemReview();
        var reading = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        doAnswer(call -> {
                    reading.countDown();
                    assertThat(release.await(30, TimeUnit.SECONDS)).isTrue();
                    Set<SourceKind> kinds = call.getArgument(1);
                    return new ProductItemQuery.FingerprintRead(
                            kinds.stream().collect(Collectors.toMap(kind -> kind, kind -> "read")), null);
                })
                .when(productItems)
                .read(eq(review.ref()), any(), isNull(), isNull());
        var executor = Executors.newSingleThreadExecutor();
        try {
            var requested = executor.submit(() -> service.request(review.request()));
            assertThat(reading.await(30, TimeUnit.SECONDS)).isTrue();
            var reads = review.definition().reads();
            practiceVersions.append(
                    review.practice(),
                    withReads(
                            review.definition(),
                            new PracticeReads(
                                    reads.contract(),
                                    Stream.concat(
                                                    reads.sources().stream(),
                                                    Stream.of(new PracticeReadSource(
                                                            new SourceKind("scm.review-threads"), ReadNeed.REQUIRED)))
                                            .toList())),
                    null);
            release.countDown();

            assertThatThrownBy(() -> requested.get(30, TimeUnit.SECONDS))
                    .isInstanceOf(ExecutionException.class)
                    .cause()
                    .isInstanceOfSatisfying(
                            ReviewRequestRejected.class,
                            refusal -> assertThat(refusal.reason())
                                    .isEqualTo(ReviewRequestRejected.Reason.PRACTICES_CHANGED));
            assertThat(reviews.findByWorkspaceIdAndItemIdOrderByOrderedAtDescIdDesc(
                            review.workspace(), review.ref().itemId()))
                    .isEmpty();
        } finally {
            release.countDown();
            executor.shutdownNow();
        }
    }

    @Test
    void shouldWithholdOnlyThePracticeWhoseModelPurposeIsUnknown() {
        var review = itemReview();
        long agent = review.practice().getId();
        long named = another(review, List.of("review-agent"));
        long unknown = another(review, List.of("review-agent", "image-reader"));
        long none = another(review, List.of());

        assertThat(recorded(review, agent, named, unknown, none))
                .extracting(Recorded::practice, Recorded::status, Recorded::reason, Recorded::item, Recorded::models)
                .containsExactlyInAnyOrder(
                        tuple(agent, "QUEUED", null, "LISTED", 1),
                        tuple(named, "QUEUED", null, "LISTED", 1),
                        tuple(unknown, "WITHHELD", "MODEL_PURPOSE_UNKNOWN", "WITHHELD", 1),
                        tuple(none, "QUEUED", null, "LISTED", 0));
    }

    @Test
    void shouldPlanProgramsDuringAModelOutageButStillRefuseAnAgentAlone() {
        var review = itemReview();
        long program = another(review, List.of());
        when(models.models(eq(review.workspace()), anyList()))
                .thenReturn(List.of(new BoundModelSlot("review", ModelKind.CHAT, null)));
        assertThat(planner.hasProgramPractice(review.workspace())).isTrue();
        assertThat(recorded(review, program)).extracting(Recorded::status).containsExactly("QUEUED");
        assertThatThrownBy(() -> recorded(review, review.practice().getId()))
                .isInstanceOfSatisfying(
                        ReviewRequestRejected.class,
                        e -> assertThat(e.reason()).isEqualTo(ReviewRequestRejected.Reason.MODEL_UNAVAILABLE));
    }

    @Test
    void shouldCheckTheRequesterBeforePlanningAProgramWithoutAModel() {
        var definition = DefinitionTestFixtures.capturedBoard();
        var scenario = reviewData.scenario(new ItemKind(ItemKind.CAPTURED_BOARD), definition);
        long workspace = scenario.workspace().getId();
        long requester = Objects.requireNonNull(scenario.account().getId());
        var ref = productItems.require(workspace, scenario.item().getId());
        var board = ItemFixtures.snapshot(ref, Map.of())
                .version(new ItemVersion("board", null))
                .build();
        long program = another(workspace, scenario.practice(), definition, List.of());
        var request = ReviewRequest.builder()
                .workspaceId(workspace)
                .itemId(ref.itemId())
                .kind(ReviewKind.ITEM)
                .origin(ReviewOrigin.REQUEST)
                .requestedById(requester)
                .audience(ReviewAudience.PERSONAL)
                .practiceIds(List.of(program))
                .build();
        when(models.modelsForRequester(workspace, requester))
                .thenReturn(List.of(new BoundModelSlot("review", ModelKind.CHAT, null)));
        new TransactionTemplate(transactions).executeWithoutResult(status -> {
            status.setRollbackOnly();
            var locked = workspaceQueries.findByIdForUpdate(workspace).orElseThrow();
            var planned = planner.plan(request, locked, ref, board, Map.of());
            assertThat(Objects.requireNonNull(planned.methods().get(program)).models())
                    .isEmpty();
            jdbc.update("UPDATE account SET status='DELETING' WHERE id=?", requester);
            assertThatThrownBy(() -> planner.plan(request, locked, ref, board, Map.of()))
                    .isInstanceOfSatisfying(
                            ReviewRequestRejected.class,
                            e -> assertThat(e.reason()).isEqualTo(ReviewRequestRejected.Reason.MODEL_UNAVAILABLE));
        });
    }

    @Test
    void shouldRefuseAProgramWhenTheChoiceExcludesTheReadyModel() {
        var review = itemReview();
        long program = another(review, List.of());
        when(models.models(eq(review.workspace()), anyList()))
                .thenReturn(List.of(new BoundModelSlot("review", ModelKind.CHAT, null)));
        when(models.choiceExcludesReadyModel(eq(review.workspace()), anyList())).thenReturn(true);
        assertThatThrownBy(() -> recorded(review, program))
                .isInstanceOfSatisfying(
                        ReviewRequestRejected.class,
                        e -> assertThat(e.reason()).isEqualTo(ReviewRequestRejected.Reason.MODEL_UNAVAILABLE));
    }

    @Test
    void shouldAdmitOnlyProgramsWhenTheBudgetIsSpent() {
        var review = itemReview();
        long program = another(review, List.of());
        when(budget.canRequest(review.workspace(), ReviewKind.ITEM, null)).thenReturn(false);
        var request = ReviewRequest.builder()
                .workspaceId(review.workspace())
                .itemId(review.ref().itemId())
                .kind(ReviewKind.ITEM)
                .origin(ReviewOrigin.REQUEST)
                .requestedById(review.request().requestedById());
        var mixed =
                request.practiceIds(List.of(review.practice().getId(), program)).build();
        assertThatThrownBy(() -> service.request(mixed))
                .isInstanceOfSatisfying(
                        ReviewRequestRejected.class,
                        e -> assertThat(e.reason()).isEqualTo(ReviewRequestRejected.Reason.BUDGET_UNAVAILABLE));
        assertThat(service.request(request.practiceIds(List.of(program)).build()))
                .isNotNull();
    }

    @Test
    void shouldWithholdOnlyThePracticeThatNeedsTheMissingModel() {
        var review = itemReview();
        long agent = review.practice().getId();
        long program = another(review, List.of());
        when(models.models(eq(review.workspace()), anyList()))
                .thenReturn(List.of(new BoundModelSlot("review", ModelKind.CHAT, null)));
        assertThat(recorded(review, agent, program))
                .extracting(Recorded::practice, Recorded::status, Recorded::reason, Recorded::item, Recorded::models)
                .containsExactlyInAnyOrder(
                        tuple(agent, "WITHHELD", "MODEL_UNAVAILABLE", "WITHHELD", 1),
                        tuple(program, "QUEUED", null, "LISTED", 0));
    }

    @Test
    void shouldKeepTheModelDigestOfAPracticeWithoutAModelWhenTheReviewModelChanges() {
        var review = itemReview();
        long agent = review.practice().getId();
        long none = another(review, List.of());
        var before = digests(recorded(review, agent, none));

        when(models.models(eq(review.workspace()), anyList()))
                .thenReturn(List.of(new BoundModelSlot(
                        "review",
                        ModelKind.CHAT,
                        new FrozenModel("instance:2", "OPENAI_COMPLETIONS", "other-model", null, Map.of()))));
        var after = digests(recorded(review, agent, none));

        assertThat(after.get(none)).isEqualTo(before.get(none));
        assertThat(after.get(agent)).isNotEqualTo(before.get(agent));
    }

    @Test
    void shouldRefuseAReviewWhoseEveryPracticeNamesAnUnknownModelPurpose() {
        var review = itemReview();
        long first = another(review, List.of("image-reader"));
        long second = another(review, List.of("review-agent", "speech"));

        assertThatThrownBy(() -> recorded(review, first, second))
                .isInstanceOfSatisfying(ReviewRequestRejected.class, refusal -> {
                    assertThat(refusal.reason()).isEqualTo(ReviewRequestRejected.Reason.ITEM_INELIGIBLE);
                    assertThat(refusal.eventReason()).isEqualTo(ReviewRequestReason.NO_ACTIVE_PRACTICE);
                    assertThat(refusal.getBody().getProperties())
                            .containsEntry("label", ReviewRefusal.NO_PRACTICE.label())
                            .containsEntry("withheldReason", "MODEL_PURPOSE_UNKNOWN");
                });
        assertThat(reviews.findByWorkspaceIdAndItemIdOrderByOrderedAtDescIdDesc(
                        review.workspace(), review.ref().itemId()))
                .isEmpty();
    }

    /** It lists no file yet: the listing gives each file the reason of its practice. */
    @Test
    void shouldWithholdAFilePracticeOfAScanBeforeItsFilesAreListed() {
        long blocked = another(
                workspaceId,
                filePractice,
                practiceVersions.definitionOf(filePractice.getCurrentVersion()),
                List.of("image-reader"));

        assertThat(recorded(scan(UUID.randomUUID()), repository, pinned))
                .extracting(Recorded::practice, Recorded::status, Recorded::reason, Recorded::item)
                .containsExactlyInAnyOrder(
                        tuple(filePractice.getId(), "QUEUED", null, null),
                        tuple(blocked, "WITHHELD", "MODEL_PURPOSE_UNKNOWN", null));
    }

    private long another(ItemReview review, List<String> purposes) {
        return another(review.workspace(), review.practice(), review.definition(), purposes);
    }

    /** Another practice like {@code like}, checked by a package that lists the model purposes for it. */
    private long another(long workspace, Practice like, PracticeDefinition definition, List<String> purposes) {
        return Objects.requireNonNull(new TransactionTemplate(transactions).execute(status -> {
            var slug = "another-" + UUID.randomUUID().toString().substring(0, 8);
            var practice = practiceVersions.create(new PracticeVersionService.NewPractice(
                    workspace, slug, like.getKind(), definition, null, 0, null, PracticeState.ACTIVE, null));
            long workflow = workflowPackage(workspace, like, Map.of(slug, purposes));
            practiceVersions.appendWithWorkflow(practice, definition, new WorkflowPin(workflow, slug), null);
            return practice.getId();
        }));
    }

    private record Recorded(
            long practice,
            String status,
            @Nullable String reason,
            @Nullable String item,
            int models,
            String digest) {}

    private static Map<Long, String> digests(List<Recorded> recorded) {
        return recorded.stream().collect(Collectors.toMap(Recorded::practice, Recorded::digest));
    }

    private List<Recorded> recorded(ItemReview review, Long... practices) {
        var request = ReviewRequest.builder()
                .workspaceId(review.workspace())
                .itemId(review.ref().itemId())
                .kind(ReviewKind.ITEM)
                .origin(ReviewOrigin.REQUEST)
                .requestedById(review.request().requestedById())
                .practiceIds(List.of(practices))
                .build();
        return recorded(request, review.ref(), review.pinned());
    }

    /** Plans and records the request, and reads its practices. The transaction rolls back, so nothing starts the review. */
    private List<Recorded> recorded(ReviewRequest request, ItemRef ref, ItemSnapshot item) {
        var transaction = new TransactionTemplate(transactions);
        return Objects.requireNonNull(transaction.execute(status -> {
            status.setRollbackOnly();
            var workspace =
                    workspaceQueries.findByIdForUpdate(request.workspaceId()).orElseThrow();
            var plan = planner.plan(request, workspace, ref, item, Map.of());
            var reads = DefinitionTestFixtures.definition().reads().sources().stream()
                    .map(PracticeReadSource::source)
                    .collect(Collectors.toSet());
            var id = recorder.record(
                    request, workspace, item, plan, new ReviewSourceReads.UnlockedRead(Map.of(), reads, Map.of()));
            reviews.flush();
            return jdbc.query(
                    """
                    SELECT p.practice_id, p.status, p.reason, i.state, jsonb_array_length(p.method->'models') AS models,
                           p.method->>'modelDigest' AS digest
                    FROM review_practice p
                    LEFT JOIN review_item i ON i.review_id=p.review_id AND i.practice_id=p.practice_id
                    WHERE p.workspace_id=? AND p.review_id=?
                    """,
                    (row, number) -> new Recorded(
                            row.getLong("practice_id"),
                            row.getString("status"),
                            row.getString("reason"),
                            row.getString("state"),
                            row.getInt("models"),
                            row.getString("digest")),
                    request.workspaceId(),
                    id);
        }));
    }

    private record ItemReview(
            long workspace,
            Practice practice,
            PracticeDefinition definition,
            ItemRef ref,
            ItemSnapshot pinned,
            ReviewRequest request) {}

    /** An item review of a practice about no role, so the practice is queued whoever authored the work. */
    private ItemReview itemReview() {
        var definition = withReads(
                DefinitionTestFixtures.definition(),
                DefinitionTestFixtures.definition().reads());
        var scenario = reviewData.scenario(definition);
        long workspace = scenario.workspace().getId();
        var ref = productItems.require(workspace, scenario.item().getId());
        var snapshot = ItemFixtures.snapshot(ref, Map.of("state", "OPEN", "draft", "false"))
                .version(new ItemVersion("selected-version", null))
                .build();
        doReturn(snapshot).when(productItems).pin(eq(ref), isNull());
        when(budget.canRequest(workspace, ReviewKind.ITEM, null)).thenReturn(true);
        when(budget.canRequest(workspace, ReviewKind.TRIAL, null)).thenReturn(true);
        when(models.models(eq(workspace), anyList()))
                .thenReturn(List.of(new BoundModelSlot(
                        "review",
                        ModelKind.CHAT,
                        new FrozenModel("instance:1", "OPENAI_COMPLETIONS", "test-model", null, Map.of()))));
        var request = ReviewRequest.builder()
                .workspaceId(workspace)
                .itemId(ref.itemId())
                .kind(ReviewKind.ITEM)
                .origin(ReviewOrigin.REQUEST)
                .requestedById(scenario.account().getId())
                .practiceIds(List.of(scenario.practice().getId()))
                .build();
        return new ItemReview(workspace, scenario.practice(), definition, ref, snapshot, request);
    }

    /** The definition about no role, with {@code reads}. */
    private static PracticeDefinition withReads(PracticeDefinition original, PracticeReads reads) {
        return new PracticeDefinition(
                original.name(),
                original.reviewOn(),
                original.appliesWhen(),
                null,
                reads,
                original.reviewedBy(),
                original.criteria(),
                original.script(),
                original.scan(),
                original.lineNotes(),
                original.guidance(),
                null);
    }

    /** Answers every fingerprint read and records whether a transaction was active at it. */
    private List<Boolean> recordFingerprintReads(ItemRef ref) {
        var transactionAtRead = new CopyOnWriteArrayList<Boolean>();
        doAnswer(call -> {
                    transactionAtRead.add(TransactionSynchronizationManager.isActualTransactionActive());
                    Set<SourceKind> kinds = call.getArgument(1);
                    return new ProductItemQuery.FingerprintRead(
                            kinds.stream().collect(Collectors.toMap(kind -> kind, kind -> "read")), null);
                })
                .when(productItems)
                .read(eq(ref), any(), isNull(), isNull());
        return transactionAtRead;
    }

    @Test
    void shouldReturnAReplayWithoutPinningWhenItsItemIsGone() {
        doReturn(pinned).when(productItems).pin(eq(repository), isNull());
        var key = UUID.randomUUID();
        var first = service.request(scan(key));
        jdbc.update("UPDATE item SET removed_at = now() WHERE id = ?", repository.itemId());
        doThrow(new AssertionError("A replay pins nothing")).when(productItems).pin(any(), any());

        assertThat(service.request(scan(key))).isEqualTo(first);
    }

    @Test
    void shouldScanProgramsWithoutLookingUpAModelWhenTheBudgetIsSpent() {
        long program = another(
                workspaceId, filePractice, practiceVersions.definitionOf(filePractice.getCurrentVersion()), List.of());
        doReturn(pinned).when(productItems).pin(eq(repository), isNull());
        when(models.models(eq(workspaceId), anyList())).thenThrow(new AssertionError("A program needs no model"));
        when(budget.canRequest(eq(workspaceId), eq(ReviewKind.SCAN), any())).thenReturn(false);
        var request =
                scanBuilder(UUID.randomUUID()).practiceIds(List.of(program)).build();

        var id = service.request(request);

        assertThat(jdbc.queryForObject(
                        "SELECT jsonb_array_length(method->'models') FROM review_practice WHERE review_id = ? AND practice_id = ?",
                        Integer.class,
                        id,
                        program))
                .isZero();
        assertThat(service.request(request)).isEqualTo(id);
    }

    @Test
    void shouldRefuseOnlyTheMixedScanWhenTheMonthlyBudgetIsSpent() {
        long program = another(
                workspaceId, filePractice, practiceVersions.definitionOf(filePractice.getCurrentVersion()), List.of());
        doReturn(pinned).when(productItems).pin(eq(repository), isNull());
        when(budget.canRequest(eq(workspaceId), eq(ReviewKind.SCAN), any())).thenReturn(false);
        assertThatThrownBy(() -> service.request(scan(UUID.randomUUID())))
                .isInstanceOfSatisfying(
                        ReviewRequestRejected.class,
                        e -> assertThat(e.reason()).isEqualTo(ReviewRequestRejected.Reason.BUDGET_UNAVAILABLE));
        assertThat(service.request(scanBuilder(UUID.randomUUID())
                        .practiceIds(List.of(program))
                        .build()))
                .isNotNull();
    }

    @Test
    void shouldRefuseAScanWithoutAModelEvenWhenAProgramCanRun() {
        another(workspaceId, filePractice, practiceVersions.definitionOf(filePractice.getCurrentVersion()), List.of());
        doReturn(pinned).when(productItems).pin(eq(repository), isNull());
        when(models.models(eq(workspaceId), anyList()))
                .thenReturn(List.of(new BoundModelSlot("review", ModelKind.CHAT, null)));

        assertThatThrownBy(() -> service.request(scan(UUID.randomUUID())))
                .isInstanceOfSatisfying(
                        ReviewRequestRejected.class,
                        refusal ->
                                assertThat(refusal.reason()).isEqualTo(ReviewRequestRejected.Reason.MODEL_UNAVAILABLE));
        assertThat(reviews.findByWorkspaceIdAndItemIdOrderByOrderedAtDescIdDesc(workspaceId, repository.itemId()))
                .isEmpty();
    }

    @Test
    void shouldRefuseAScanOfAnotherBranchOrVersionWithoutRecordingIt() {
        doReturn(pinned).when(productItems).pin(eq(repository), isNull());
        var otherBranch = scan(UUID.randomUUID(), "release", null);
        var otherVersion = scan(UUID.randomUUID(), null, "b".repeat(40));

        assertThatThrownBy(() -> service.request(otherBranch))
                .isInstanceOfSatisfying(ReviewRequestRejected.class, refusal -> {
                    assertThat(refusal.reason()).isEqualTo(ReviewRequestRejected.Reason.REF_UNSUPPORTED);
                    assertThat(refusal.getBody().getProperties()).containsEntry("supportedRef", "main");
                });
        assertThatThrownBy(() -> service.request(otherVersion))
                .isInstanceOfSatisfying(ReviewRequestRejected.class, refusal -> {
                    assertThat(refusal.reason()).isEqualTo(ReviewRequestRejected.Reason.VERSION_CHANGED);
                    assertThat(refusal.getBody().getProperties()).containsEntry("currentVersion", COMMIT);
                });
        assertThat(reviews.findByWorkspaceIdAndItemIdOrderByOrderedAtDescIdDesc(workspaceId, repository.itemId()))
                .isEmpty();
    }

    private record BlockedPin(CountDownLatch pinning, CountDownLatch release) {}

    /** The first pin of the repository waits for {@code release}; later pins return at once. */
    private BlockedPin blockFirstPin(ItemRef item, ItemSnapshot snapshot) {
        var pin = new BlockedPin(new CountDownLatch(1), new CountDownLatch(1));
        var calls = new AtomicInteger();
        doAnswer(call -> {
                    if (calls.getAndIncrement() == 0) {
                        pin.pinning().countDown();
                        assertThat(pin.release().await(30, TimeUnit.SECONDS)).isTrue();
                    }
                    return snapshot;
                })
                .when(productItems)
                .pin(eq(item), isNull());
        return pin;
    }

    /** A repository of the workspace's GitLab connection that the workspace monitors, so a scan admits it. */
    private ItemRef monitoredRepository(Workspace workspace) {
        WorkspaceTestFixtures.connectGitLab(connections, workspace, GITLAB);
        var provider = providers
                .findByTypeAndServerUrl(IdentityProviderType.GITLAB, GITLAB)
                .orElseGet(() -> providers.saveAndFlush(new IdentityProvider(IdentityProviderType.GITLAB, GITLAB)));
        var row = new Repository();
        row.setNativeId(ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE));
        row.setProviderId(Objects.requireNonNull(provider.getId()));
        row.setName("source");
        row.setNameWithOwner(workspace.getWorkspaceSlug() + "/source");
        row.setHtmlUrl(GITLAB + "/" + workspace.getWorkspaceSlug() + "/source");
        row.setDefaultBranch("main");
        row.setVisibility(Repository.Visibility.PUBLIC);
        row.setPushedAt(Instant.now());
        row.setCreatedAt(Instant.now());
        row.setUpdatedAt(Instant.now());
        row = repositories.saveAndFlush(row);
        monitors.saveAndFlush(
                WorkspaceTestFixtures.repositoryMonitor(workspace, row.getNameWithOwner(), row.getNativeId()));
        return writer.upsert(new ItemRegistration(workspaceId, ScmItemEvents.REPOSITORY, row.getId(), null, null));
    }

    private ReviewRequest scan(UUID key) {
        return scan(key, null, null);
    }

    private ReviewRequest scan(UUID key, @Nullable String scanRef, @Nullable String expectedVersion) {
        return scanBuilder(key)
                .scanRef(scanRef)
                .expectedVersion(expectedVersion)
                .build();
    }

    private ReviewRequest.ReviewRequestBuilder scanBuilder(UUID key) {
        return ReviewRequest.builder()
                .workspaceId(workspaceId)
                .itemId(repository.itemId())
                .kind(ReviewKind.SCAN)
                .origin(ReviewOrigin.REQUEST)
                .requestedById(accountId)
                .budgetUsd(new BigDecimal("1.0000"))
                .requestKey(key)
                .requestDigest("d".repeat(64))
                .practiceIds(List.of())
                .reuse(true);
    }
}
