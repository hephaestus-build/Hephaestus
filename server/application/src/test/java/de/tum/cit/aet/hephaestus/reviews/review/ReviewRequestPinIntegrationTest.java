package de.tum.cit.aet.hephaestus.reviews.review;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.agentruns.spi.ModelKind;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.errors.MaintenanceInProgressException;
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
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.spi.BoundModelSlot;
import de.tum.cit.aet.hephaestus.reviews.spi.FrozenModel;
import de.tum.cit.aet.hephaestus.reviews.spi.PinnedPractice;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewCaptureDecision;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewRequest;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewService;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewSnapshotQuery;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewVersionKind;
import de.tum.cit.aet.hephaestus.testconfig.ItemFixtures;
import de.tum.cit.aet.hephaestus.testconfig.RunningMigration;
import de.tum.cit.aet.hephaestus.work.evidence.SourceKind;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.ItemSnapshot;
import de.tum.cit.aet.hephaestus.work.spi.ItemVersion;
import de.tum.cit.aet.hephaestus.workspaces.spi.ReviewAudience;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceQueries;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

class ReviewRequestPinIntegrationTest extends AbstractResultAdmissionIntegrationTest {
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
    private ReviewPlanner planner;

    @Autowired
    private ReviewRecorder recorder;

    @Autowired
    private WorkflowVersionService packages;

    @Autowired
    private JsonMapper json;

    @Autowired
    private WorkspaceQueries workspaceQueries;

    @Test
    void shouldLeaveTheRequestAvailableForRetryWhenAMigrationStartsDuringPinning() throws Exception {
        var review = itemReview();
        recordFingerprintReads(review.ref());
        var request = review.request().toBuilder()
                .requestKey(UUID.randomUUID())
                .requestDigest("d".repeat(64))
                .build();
        var pin = blockFirstPin(review.ref(), review.pinned());
        try (var executor = Executors.newSingleThreadExecutor()) {
            var first = executor.submit(() -> service.request(request));
            assertThat(pin.pinning().await(30, TimeUnit.SECONDS)).isTrue();
            try (var _ = RunningMigration.start(Objects.requireNonNull(jdbc.getDataSource()))) {
                pin.release().countDown();
                assertThatThrownBy(() -> first.get(30, TimeUnit.SECONDS))
                        .hasCauseInstanceOf(MaintenanceInProgressException.class);
                assertThat(reviews.findByWorkspaceIdAndItemIdOrderByOrderedAtDescIdDesc(
                                review.workspace(), review.ref().itemId()))
                        .isEmpty();
            } finally {
                pin.release().countDown();
            }
        }
        var accepted = service.request(request);
        assertThat(reviews.findByWorkspaceIdAndItemIdOrderByOrderedAtDescIdDesc(
                        review.workspace(), review.ref().itemId()))
                .extracting(Review::getId)
                .containsExactly(accepted);
    }

    @Test
    void shouldLeaveTheWorkspaceUnlockedWhileThePinFetches() throws Exception {
        var review = itemReview();
        recordFingerprintReads(review.ref());
        var pin = blockFirstPin(review.ref(), review.pinned());
        var executor = Executors.newSingleThreadExecutor();
        try {
            var requested = executor.submit(() -> service.request(review.request()));
            assertThat(pin.pinning().await(30, TimeUnit.SECONDS)).isTrue();

            var locked = new TransactionTemplate(transactions)
                    .execute(status -> jdbc.queryForObject(
                            "SELECT id FROM workspace WHERE id = ? FOR UPDATE NOWAIT", Long.class, review.workspace()));
            pin.release().countDown();

            assertThat(locked).isEqualTo(review.workspace());
            assertThat(reviews.findById(requested.get(30, TimeUnit.SECONDS))).isPresent();
        } finally {
            pin.release().countDown();
            executor.shutdownNow();
        }
    }

    @Test
    void shouldRefuseAnItemReviewOfARepositoryBeforeItsPin() {
        var scenario = reviewData.onOtherWork(reviewData.scenario(), ScmItemEvents.REPOSITORY, 42L);
        long workspaceId = scenario.workspace().getId();
        long accountId = Objects.requireNonNull(scenario.account().getId());
        doThrow(new AssertionError("A refused request pins nothing"))
                .when(productItems)
                .pin(any(), any());

        assertThatThrownBy(() -> requests.request(workspaceId, scenario.item().getId(), accountId, null))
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
    void shouldPinThePracticeVersionForATrial(@Autowired ReviewSnapshotQuery snapshots) {
        var review = itemReview();
        recordFingerprintReads(review.ref());
        long practice = another(review, List.of("strong"));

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

        assertThat(snapshots.find(review.workspace(), id).orElseThrow().practices())
                .extracting(PinnedPractice::practiceId)
                .containsExactly(practice);
    }

    private long workflowPackage(long workspace, String slug, List<String> models) {
        var fields = json.createObjectNode().put("name", "Hand-off");
        fields.putArray("phases");
        if (models.isEmpty()) fields.putArray("models");
        var meta = json.writeValueAsString(fields);
        return packages.save(
                workspace,
                slug,
                Map.of(
                        "workflow.ts",
                        "export const meta = " + meta + ";\nexport default async () => ({ status: 'MET' });\n"),
                null);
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

        assertThat(List.of(trial, itemReview))
                .extracting(Review::getVersionKind, Review::getAudience)
                .containsExactly(
                        tuple(ReviewVersionKind.ITEM_REVISION, ReviewAudience.OPERATIONAL),
                        tuple(ReviewVersionKind.ITEM_REVISION, ReviewAudience.PERSONAL));
    }

    @Test
    void shouldReadTheQueuedSourcesWithNoTransactionWhenAnItemReviewIsRequested() {
        var review = itemReview();
        var transactionAtRead = recordFingerprintReads(review.ref());

        var before = Instant.now();
        var id = service.request(review.request());
        var after = Instant.now();

        assertThat(transactionAtRead).containsExactly(false);
        var decision = Objects.requireNonNull(assignments
                .findByWorkspaceIdAndReviewIdAndPracticeId(
                        review.workspace(), id, review.practice().getId())
                .orElseThrow()
                .getCaptureDecision());
        assertThat(decision.path(ReviewCaptureDecision.SOURCE_FINGERPRINTS).properties())
                .isNotEmpty()
                .allSatisfy(entry -> assertThat(entry.getValue().asString()).isEqualTo("read"));
        // A result of this review says when the review read the work, from this same fact.
        assertThat(Instant.parse(decision.path(ReviewCaptureDecision.DECIDED_AT).asString()))
                .isBetween(before, after);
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
                            new PracticeReads(Stream.concat(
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
        when(models.modelsForRequester(eq(workspace), eq(requester), any()))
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
        when(budget.canRequest(review.workspace())).thenReturn(false);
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

    private long another(ItemReview review, List<String> purposes) {
        return another(review.workspace(), review.practice(), review.definition(), purposes);
    }

    /** Another practice like {@code like}, checked by a package that lists the models for it. */
    private long another(long workspace, Practice like, PracticeDefinition definition, List<String> purposes) {
        return Objects.requireNonNull(new TransactionTemplate(transactions).execute(status -> {
            var slug = "another-" + UUID.randomUUID().toString().substring(0, 8);
            var practice = practiceVersions.create(new PracticeVersionService.NewPractice(
                    workspace, slug, like.getKind(), definition, null, 0, null, PracticeState.ACTIVE, null));
            long workflow = workflowPackage(workspace, slug, purposes);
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
                    request, workspace, item, plan, ReviewSourceReads.UnlockedRead.withoutFingerprints(reads));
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
        when(budget.canRequest(workspace)).thenReturn(true);
        when(budget.canRequest(workspace)).thenReturn(true);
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
                original.lineNotes(),
                original.guidance());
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
        var review = itemReview();
        recordFingerprintReads(review.ref());
        var request = review.request().toBuilder()
                .requestKey(UUID.randomUUID())
                .requestDigest("d".repeat(64))
                .build();
        var first = service.request(request);
        jdbc.queryForList(
                "SELECT item_end(?, ?, now())",
                review.ref().workspaceId(),
                review.ref().itemId());
        doThrow(new AssertionError("A replay pins nothing")).when(productItems).pin(any(), any());

        assertThat(service.request(request)).isEqualTo(first);
    }

    private record BlockedPin(CountDownLatch pinning, CountDownLatch release) {}

    /** The first pin of the item waits for {@code release}; later pins return at once. */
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
}
