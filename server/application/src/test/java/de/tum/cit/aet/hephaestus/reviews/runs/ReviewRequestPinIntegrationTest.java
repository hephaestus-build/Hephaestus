package de.tum.cit.aet.hephaestus.reviews.runs;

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

import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.identities.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.ai.models.spi.ModelKind;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemSnapshot;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemVersion;
import de.tum.cit.aet.hephaestus.learning.practice.Practice;
import de.tum.cit.aet.hephaestus.learning.version.DefinitionTestFixtures;
import de.tum.cit.aet.hephaestus.learning.version.PracticeDefinition;
import de.tum.cit.aet.hephaestus.learning.version.PracticeVersionService;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ReviewAudience;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceQueries;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.web.errors.MaintenanceInProgressException;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRefusal;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewVersionKind;
import de.tum.cit.aet.hephaestus.reviews.runs.model.Review;
import de.tum.cit.aet.hephaestus.reviews.runs.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.runs.spi.ReviewRequest;
import de.tum.cit.aet.hephaestus.reviews.runs.spi.ReviewService;
import de.tum.cit.aet.hephaestus.reviews.runs.spi.ReviewSnapshotQuery;
import de.tum.cit.aet.hephaestus.reviews.workflows.spi.BoundModelSlot;
import de.tum.cit.aet.hephaestus.reviews.workflows.spi.FrozenModel;
import de.tum.cit.aet.hephaestus.reviews.workflows.spi.PinnedPractice;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.ItemFixtures;
import de.tum.cit.aet.hephaestus.testconfig.PublishedCriteria;
import de.tum.cit.aet.hephaestus.testconfig.RunningMigration;
import de.tum.cit.aet.hephaestus.testconfig.WorkFixtures;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

class ReviewRequestPinIntegrationTest extends AbstractCheckAdmissionIntegrationTest {
    @Autowired
    private ReviewService service;

    @Autowired
    private ReviewRepository reviews;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private IdentityRepository identities;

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
    private PublishedCriteria published;

    @Autowired
    private ReviewWorkflows workflows;

    @Autowired
    private WorkspaceQueries workspaceQueries;

    @Test
    void shouldLeaveTheRequestAvailableForRetryWhenAMigrationStartsDuringPinning() throws Exception {
        var review = itemReview();
        var request = review.request().toBuilder()
                .requestKey(UUID.randomUUID())
                .requestDigest("d".repeat(64))
                .build();
        var pin = blockFirstPin(review.ref(), review.pinned());
        try (var executor = Executors.newSingleThreadExecutor()) {
            var first = executor.submit(OrganizationJobs.captureCall(() -> service.request(request)));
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
        var pin = blockFirstPin(review.ref(), review.pinned());
        var executor = Executors.newSingleThreadExecutor();
        try {
            var requested = executor.submit(OrganizationJobs.captureCall(() -> service.request(review.request())));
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
    void shouldRefuseAChosenWorkflowThatIsTurnedOff() {
        var review = itemReview();
        var off = another(review, false);
        published.turnOff(review.workspace(), off);
        var request = review.request().toBuilder()
                .workflows(List.of(review.workflow(), off))
                .build();

        assertThatThrownBy(() -> service.request(request))
                .isInstanceOfSatisfying(ReviewRequestRejected.class, refusal -> {
                    assertThat(refusal.reason()).isEqualTo(ReviewRequestRejected.Reason.ITEM_INELIGIBLE);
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
        long practice = review.practice().getId();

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
            var first = executor.submit(OrganizationJobs.captureCall(() -> service.request(trial)));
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
    void aRequestPinsTheRevisionAndLeavesReadingToTheRun() {
        var review = itemReview();
        var id = service.request(review.request());
        assertThat(reviews.findById(id).orElseThrow().getItemVersion()).isEqualTo("selected-version");
        assertThat(OrganizationJobs.workspace(review.workspace())
                        .call(() -> jdbc.queryForObject(
                                "SELECT count(*) FROM artifact_reference WHERE workspace_id=? AND owner_kind='TRACE' AND owner_id=?",
                                Long.class,
                                review.workspace(),
                                id)))
                .isZero();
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
    void aNewWorkflowVersionDuringThePinIsSelectedUnderTheLock() throws Exception {
        var review = itemReview();
        var pin = blockFirstPin(review.ref(), review.pinned());
        try (var executor = Executors.newSingleThreadExecutor()) {
            var requested = executor.submit(OrganizationJobs.captureCall(() -> service.request(review.request())));
            try {
                assertThat(pin.pinning().await(30, TimeUnit.SECONDS)).isTrue();
                long version = use(review.workspace(), review.workflow(), "pull_request", false);
                pin.release().countDown();
                assertThat(workflows.of(review.workspace(), requested.get(30, TimeUnit.SECONDS)))
                        .singleElement()
                        .satisfies(one -> assertThat(one.versionId()).isEqualTo(version));
            } finally {
                pin.release().countDown();
            }
        }
    }

    @Test
    void shouldPlanWorkflowsWithoutAModelDuringAModelOutageButStillRefuseOneThatNeedsIt() {
        var review = itemReview();
        var program = another(review, true);
        when(models.models(eq(review.workspace()), anyList()))
                .thenReturn(List.of(new BoundModelSlot("review", ModelKind.CHAT, null)));
        assertThat(planner.hasWorkflowWithoutModel(review.workspace())).isTrue();
        assertThat(recorded(review, program)).extracting(Recorded::state).containsExactly("OPEN");
        assertThatThrownBy(() -> recorded(review, review.workflow()))
                .isInstanceOfSatisfying(
                        ReviewRequestRejected.class,
                        e -> assertThat(e.reason()).isEqualTo(ReviewRequestRejected.Reason.MODEL_UNAVAILABLE));
    }

    @Test
    void shouldKeepTheWordsOfThePracticeThatAReviewOfAThreadStartedWith() {
        var kind = new ItemKind("slack.thread");
        var review = itemReview(kind, DefinitionTestFixtures.definition(kind, "Name", "Criteria", null));
        long first = published.followPractice(
                review.workspace(), "says-who-tests-it", "The message names who tests it.", "thread");
        var id = service.request(review.request().toBuilder()
                .workflows(List.of("says-who-tests-it"))
                .build());

        long second = published.followPractice(
                review.workspace(), "says-who-tests-it", "The message names who tests it, and when.", "thread");

        assertThat(second).isNotEqualTo(first);
        assertThat(workflows.of(review.workspace(), id))
                .extracting(ReviewWorkflows.Selected::versionId)
                .containsExactly(first);
    }

    @Test
    void shouldCheckTheRequesterBeforePlanningABoardWithoutAModel() {
        var kind = new ItemKind(ItemKind.CAPTURED_BOARD);
        var scenario = reviewData.scenario(kind, DefinitionTestFixtures.capturedBoard());
        long workspace = scenario.workspace().getId();
        long requester = Objects.requireNonNull(scenario.account().getId());
        var ref = productItems.require(workspace, scenario.item().getId());
        var board = ItemFixtures.snapshot(ref, Map.of())
                .version(new ItemVersion("board", null))
                .build();
        use(workspace, "count-the-parts", kind.common(), true);
        var request = ReviewRequest.builder()
                .workspaceId(workspace)
                .itemId(ref.itemId())
                .kind(ReviewKind.ITEM)
                .origin(ReviewOrigin.REQUEST)
                .requestedById(requester)
                .workflows(List.of("count-the-parts"))
                .build();
        when(models.modelsForRequester(eq(workspace), eq(requester), any()))
                .thenReturn(List.of(new BoundModelSlot("review", ModelKind.CHAT, null)));
        new TransactionTemplate(transactions).executeWithoutResult(status -> {
            status.setRollbackOnly();
            var locked = workspaceQueries.findByIdForUpdate(workspace).orElseThrow();
            assertThat(planner.plan(request, locked, ref, board).needsModel()).isFalse();
            jdbc.update("UPDATE account SET status='DELETING' WHERE id=?", requester);
            assertThatThrownBy(() -> planner.plan(request, locked, ref, board))
                    .isInstanceOfSatisfying(
                            ReviewRequestRejected.class,
                            e -> assertThat(e.reason()).isEqualTo(ReviewRequestRejected.Reason.MODEL_UNAVAILABLE));
        });
    }

    @Test
    void shouldRefuseAWorkflowWithoutAModelWhenTheChoiceExcludesTheReadyModel() {
        var review = itemReview();
        var program = another(review, true);
        when(models.models(eq(review.workspace()), anyList()))
                .thenReturn(List.of(new BoundModelSlot("review", ModelKind.CHAT, null)));
        when(models.choiceExcludesReadyModel(eq(review.workspace()), anyList())).thenReturn(true);
        assertThatThrownBy(() -> recorded(review, program))
                .isInstanceOfSatisfying(
                        ReviewRequestRejected.class,
                        e -> assertThat(e.reason()).isEqualTo(ReviewRequestRejected.Reason.MODEL_UNAVAILABLE));
    }

    @Test
    void shouldAdmitOnlyWorkflowsWithoutAModelWhenTheBudgetIsSpent() {
        var review = itemReview();
        var program = another(review, true);
        when(budget.canRequest(review.workspace())).thenReturn(false);
        var mixed = review.request().toBuilder()
                .workflows(List.of(review.workflow(), program))
                .build();
        assertThatThrownBy(() -> service.request(mixed))
                .isInstanceOfSatisfying(
                        ReviewRequestRejected.class,
                        e -> assertThat(e.reason()).isEqualTo(ReviewRequestRejected.Reason.BUDGET_UNAVAILABLE));
        assertThat(service.request(mixed.toBuilder().workflows(List.of(program)).build()))
                .isNotNull();
    }

    @Test
    void shouldWithholdOnlyTheWorkflowThatNeedsTheMissingModel() {
        var review = itemReview();
        var program = another(review, true);
        when(models.models(eq(review.workspace()), anyList()))
                .thenReturn(List.of(new BoundModelSlot("review", ModelKind.CHAT, null)));
        assertThat(recorded(review, review.workflow(), program))
                .extracting(Recorded::workflow, Recorded::state, Recorded::reason, Recorded::models)
                .containsExactlyInAnyOrder(
                        tuple(review.workflow(), "WITHHELD", "MODEL_UNAVAILABLE", 1), tuple(program, "OPEN", null, 0));
    }

    @Test
    void shouldKeepTheModelDigestOfAWorkflowWithoutAModelWhenTheReviewModelChanges() {
        var review = itemReview();
        var agent = review.workflow();
        var none = another(review, true);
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

    /** Another Workflow in use for the work of the review. */
    private String another(ItemReview review, boolean withoutModel) {
        var workflow = "another-" + UUID.randomUUID().toString().substring(0, 8);
        use(review.workspace(), workflow, "pull_request", withoutModel);
        return workflow;
    }

    private long use(long workspace, String workflow, String item, boolean withoutModel) {
        return published
                .use(
                        workspace,
                        PublishedCriteria.InUse.builder()
                                .workflow(workflow)
                                .item(item)
                                .withoutModel(withoutModel)
                                .build())
                .version();
    }

    private record Recorded(
            String workflow, String state, @Nullable String reason, int models, String digest) {}

    private static Map<String, String> digests(List<Recorded> recorded) {
        return recorded.stream().collect(Collectors.toMap(Recorded::workflow, Recorded::digest));
    }

    /** Plans and records the request, and reads its Workflows. The transaction rolls back, so nothing starts the review. */
    private List<Recorded> recorded(ItemReview review, String... chosen) {
        var request = review.request().toBuilder().workflows(List.of(chosen)).build();
        return Objects.requireNonNull(new TransactionTemplate(transactions).execute(status -> {
            status.setRollbackOnly();
            var workspace =
                    workspaceQueries.findByIdForUpdate(review.workspace()).orElseThrow();
            var plan = planner.plan(request, workspace, review.ref(), review.pinned());
            var id = recorder.record(request, review.pinned(), plan);
            reviews.flush();
            return jdbc.query(
                    """
                    SELECT workflow_key, state, reason, jsonb_array_length(method->'models') AS models,
                           method->>'modelDigest' AS digest
                    FROM reviews.review_workflow WHERE workspace_id=? AND review_id=?
                    """,
                    (row, number) -> new Recorded(
                            row.getString("workflow_key"),
                            row.getString("state"),
                            row.getString("reason"),
                            row.getInt("models"),
                            row.getString("digest")),
                    review.workspace(),
                    id);
        }));
    }

    private record ItemReview(
            long workspace,
            Practice practice,
            PracticeDefinition definition,
            String workflow,
            ItemRef ref,
            ItemSnapshot pinned,
            ReviewRequest request) {}

    /** An item review by a Workflow that asks about no role, so it is open whoever authored the work. */
    private ItemReview itemReview() {
        return itemReview(
                new ItemKind(ItemKind.GITHUB_PULL_REQUEST),
                DefinitionTestFixtures.withAbout(DefinitionTestFixtures.definition(), null));
    }

    private ItemReview itemReview(ItemKind kind, PracticeDefinition definition) {
        var scenario = reviewData.scenario(kind, definition);
        var provider = providers
                .findByTypeAndServerUrl(IdentityProviderType.GITHUB, "https://github.com")
                .orElseGet(() -> providers.saveAndFlush(
                        new IdentityProvider(IdentityProviderType.GITHUB, "https://github.com")));
        var identity = new Identity();
        identity.setAccount(scenario.account());
        identity.setServerId(Objects.requireNonNull(provider.getId()));
        identity.setProviderUserKey(Long.toString(ThreadLocalRandom.current().nextLong(1_000_000, Long.MAX_VALUE)));
        identities.saveAndFlush(identity);
        long workspace = scenario.workspace().getId();
        var ref = productItems.require(workspace, scenario.item().getId());
        var snapshot = ItemFixtures.snapshot(ref, Map.of("state", "OPEN", "draft", "false"))
                .version(new ItemVersion("selected-version", null))
                .build();
        doReturn(snapshot).when(productItems).pin(eq(ref), isNull());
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
                .workflows(List.of("clear-words"))
                .build();
        use(workspace, "clear-words", "pull_request", false);
        return new ItemReview(workspace, scenario.practice(), definition, "clear-words", ref, snapshot, request);
    }

    @Test
    void shouldReturnAReplayWithoutPinningWhenItsItemIsGone() {
        var review = itemReview();
        var request = review.request().toBuilder()
                .requestKey(UUID.randomUUID())
                .requestDigest("d".repeat(64))
                .build();
        var first = service.request(request);
        assertThat(WorkFixtures.withdraw(
                        review.workspace(),
                        Objects.requireNonNull(review.ref().connectionId()),
                        review.ref().itemId()))
                .isTrue();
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
