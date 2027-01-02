package de.tum.cit.aet.hephaestus.reviews.runs.checks;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.ai.models.spi.HistoryCustody;
import de.tum.cit.aet.hephaestus.ai.models.spi.ModelKind;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.context.entities.events.ItemEventLedgerProperties;
import de.tum.cit.aet.hephaestus.context.entities.events.ItemEventRepository;
import de.tum.cit.aet.hephaestus.context.entities.items.ItemIndexService;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.FoundBy;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemEventInput;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemEventName;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemVersion;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ReviewRequestReason;
import de.tum.cit.aet.hephaestus.context.evidence.PinnedEvidence;
import de.tum.cit.aet.hephaestus.context.queries.ItemEventRecorded;
import de.tum.cit.aet.hephaestus.context.queries.ItemEventService;
import de.tum.cit.aet.hephaestus.learning.contract.FeedbackMode;
import de.tum.cit.aet.hephaestus.learning.practice.PracticeRepository;
import de.tum.cit.aet.hephaestus.learning.practice.PracticeState;
import de.tum.cit.aet.hephaestus.learning.practice.settings.PracticeSettingsFixtures;
import de.tum.cit.aet.hephaestus.learning.spi.PracticeKind;
import de.tum.cit.aet.hephaestus.learning.version.DefinitionTestFixtures;
import de.tum.cit.aet.hephaestus.learning.version.PracticeDefinition;
import de.tum.cit.aet.hephaestus.learning.version.PracticeVersionService;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.Entry;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.ItemPlans;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.Place;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.Where;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Membership;
import de.tum.cit.aet.hephaestus.platform.privacy.TestDataOwner;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonCopyIdentity;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.reviews.checks.contract.ChecksAdmitted;
import de.tum.cit.aet.hephaestus.reviews.checks.model.ReviewCheck;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CandidateRefusal;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckCandidate;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckMarkKind;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckOutcome;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.EvidenceCitation;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.NoLongerHolds;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.ProblemCandidate;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.ProblemState;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.Severity;
import de.tum.cit.aet.hephaestus.reviews.findings.FindingRepository;
import de.tum.cit.aet.hephaestus.reviews.findings.ProblemAbsenceRepository;
import de.tum.cit.aet.hephaestus.reviews.findings.ProblemRecords;
import de.tum.cit.aet.hephaestus.reviews.findings.model.Finding;
import de.tum.cit.aet.hephaestus.reviews.findings.model.ProblemAbsence;
import de.tum.cit.aet.hephaestus.reviews.findings.report.ProblemComparison;
import de.tum.cit.aet.hephaestus.reviews.review.spi.Currentness;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewAssignmentId;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewAssignmentQuery;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewCompleted;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewCompletion;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewStopReason;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewWithholdings;
import de.tum.cit.aet.hephaestus.reviews.runs.AbstractCheckAdmissionIntegrationTest;
import de.tum.cit.aet.hephaestus.reviews.runs.BoardReviewRows;
import de.tum.cit.aet.hephaestus.reviews.runs.ItemEventState;
import de.tum.cit.aet.hephaestus.reviews.runs.ProductItemQuery;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewAdmissionData;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewItemCopiedIdentityRepository;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewItemCustody;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewItemRepository;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewLookupData;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewPracticeRepository;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewRepository;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewRequestRejected;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewSummaryQueryService;
import de.tum.cit.aet.hephaestus.reviews.runs.model.ReviewItem;
import de.tum.cit.aet.hephaestus.reviews.runs.model.ReviewPractice;
import de.tum.cit.aet.hephaestus.reviews.runs.report.TrialReport;
import de.tum.cit.aet.hephaestus.reviews.runs.spi.CapturedTextProbe;
import de.tum.cit.aet.hephaestus.reviews.runs.spi.ReviewItemState;
import de.tum.cit.aet.hephaestus.reviews.runs.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.runs.spi.ReviewPracticeStatus;
import de.tum.cit.aet.hephaestus.reviews.runs.spi.ReviewRequest;
import de.tum.cit.aet.hephaestus.reviews.runs.spi.ReviewService;
import de.tum.cit.aet.hephaestus.reviews.triggers.ReviewDue;
import de.tum.cit.aet.hephaestus.reviews.workflows.spi.BoundModelSlot;
import de.tum.cit.aet.hephaestus.reviews.workflows.spi.FrozenModel;
import de.tum.cit.aet.hephaestus.reviews.workflows.spi.ReviewMethod;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.ItemFixtures;
import de.tum.cit.aet.hephaestus.testconfig.OccasionHistory;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.SharedEventRecorder;
import de.tum.cit.aet.hephaestus.testconfig.WorkFixtures;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.UnaryOperator;
import java.util.stream.IntStream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.DefaultTransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.JsonNodeFactory;

class CheckAdmissionIntegrationTest extends AbstractCheckAdmissionIntegrationTest {
    @Autowired
    SharedEventRecorder applicationEvents;

    @Autowired
    JsonMapper json;

    @Autowired
    WebTestClient http;

    @Autowired
    ItemEventLedgerProperties eventProperties;

    @Autowired
    ItemEventService itemEvents;

    @Autowired
    ItemEventRepository eventRows;

    @Autowired
    ItemIndexService itemIndex;

    @Autowired
    ApplicationEventPublisher publishedEvents;

    @Autowired
    ReviewDue driver;

    @Autowired
    PlatformTransactionManager transactions;

    @Autowired
    @FixtureSql.Rows
    JdbcClient jdbc;

    @Autowired
    @FixtureSql.Rows
    JdbcTemplate jdbcTemplate;

    @Autowired
    ReviewIntegrationData data;

    @Autowired
    ReviewAdmissionData admissions;

    @Autowired
    ReviewLookupData lookups;

    @Autowired
    CheckMarkService marks;

    @Autowired
    CheckAdmission admission;

    @Autowired
    FindingRepository findings;

    @Autowired
    ProblemAbsenceRepository absences;

    @Autowired
    ProblemRecords records;

    @Autowired
    ProblemComparison comparison;

    @Autowired
    CheckRepository checks;

    @Autowired
    ChecksNow now;

    @Autowired
    CheckFreshness freshness;

    @Autowired
    ItemPlans plans;

    @Autowired
    PracticeRepository practices;

    @Autowired
    ReviewRepository reviews;

    @Autowired
    ReviewService service;

    @Autowired
    ReviewSummaryQueryService summaries;

    @Autowired
    ReviewItemRepository memberRows;

    @Autowired
    ReviewItemCustody custodies;

    @Autowired
    ReviewItemCopiedIdentityRepository copiedIdentities;

    @Autowired
    ReviewPracticeRepository pinnedPractices;

    @Autowired
    ReviewAssignmentQuery executable;

    @Autowired
    PracticeVersionService practiceVersions;

    ReviewIntegrationData.Scenario scenario;

    long scenarioAccountId;

    @BeforeEach
    void setup() {
        databaseTestUtils.cleanDatabase();
        executable = fixtureSql.asWorkspaceCaller(executable);
        now = fixtureSql.asWorkspaceCaller(now);
        scenario = data.scenario();
        scenarioAccountId = Objects.requireNonNull(scenario.account().getId());
    }

    void running(ReviewAdmissionData.Pending p) {
        admissions.running(p);
        when(runtime.activeJobIds(p.review().getWorkspaceId(), p.review().getId()))
                .thenReturn(Set.of(p.jobId()));
    }

    @Autowired
    List<PersonDataCatalog> catalogs;

    @Autowired
    OwnerScope owners;

    @Test
    void shouldRefuseThePeopleOfAReviewFromATransactionWithoutAnOwner() {
        long ws = scenario.workspace().getId();
        var review = admissions
                .pending(scenario, Instant.now(), scenarioAccountId)
                .review()
                .getId();
        long person = Objects.requireNonNull(data.member(ws).getId());

        assertThatThrownBy(() -> jdbc.sql("""
                INSERT INTO review_person(workspace_id,review_id,account_id,role) VALUES(:ws,:review,:person,'AUTHOR')
                """)
                        .param("ws", ws)
                        .param("review", review)
                        .param("person", person)
                        .update())
                .rootCause()
                .hasMessageContaining("row-level security");
    }

    @Test
    void shouldExportOnlyOnePersonsResultsAndEraseThemWithoutDeletingOtherAuthors() {
        long ws = scenario.workspace().getId();
        long bob = Objects.requireNonNull(data.member(ws).getId());
        long clara = Objects.requireNonNull(data.member(ws).getId());
        var pending = admissions.pending(scenario, Instant.now(), scenarioAccountId);
        for (long person : List.of(bob, clara)) data.freeze(pending.review(), person, scenario.practice());
        running(pending);
        var answers = List.of(scenarioAccountId, bob, clara).stream()
                .map(person -> admissions.candidate(
                        new ReviewAdmissionData.Pending(scenario, pending.review(), pending.jobId(), person),
                        CheckOutcome.MET))
                .toArray(CheckCandidate[]::new);
        var review = pending.review().getId();
        admissions.admit(pending, answers);
        var bobsCheck = checks
                .ofAssignment(
                        ws, review, scenario.practice().getId(), scenario.item().getId())
                .stream()
                .filter(r -> Objects.equals(r.getAboutAccountId(), bob))
                .findFirst()
                .orElseThrow();
        assertThat(bobsCheck.getFacts()).isNotNull();
        var scope = new PersonScope(bob, List.of(), List.of());
        var stores = TestDataOwner.contributors(catalogs).stream()
                .filter(s ->
                        Set.of("review_person", "review_check", "review_item").contains(s.store()))
                .toList();
        assertThat(stores)
                .extracting(PersonDataContributor::store)
                .containsExactlyInAnyOrder("review_person", "review_check", "review_item");
        new TransactionTemplate(transactions).executeWithoutResult(tx -> {
            owners.ofJob(bob);
            var frozen = stores.stream().map(s -> s.select(scope)).toList();
            for (int i = 0; i < stores.size(); i++) {
                var contributor = (PersonDataCatalog.Store) stores.get(i);
                var selection = frozen.get(i);
                var rows = contributor.export(selection, scope);
                if (contributor.store().equals("review_person")) {
                    assertThat(rows).singleElement().satisfies(row -> {
                        assertThat(row.path("account_id").asLong()).isEqualTo(bob);
                        assertThat(row.path("role").asString()).isEqualTo("AUTHOR");
                    });
                }
                if (contributor.store().equals("review_check")) {
                    assertThat(rows)
                            .singleElement()
                            .satisfies(row -> assertThat(
                                            row.path("about_account_id").asLong())
                                    .isEqualTo(bob));
                }
                contributor.erase(selection, scope);
            }
        });
        assertThat(checks.findByIdAndWorkspaceId(bobsCheck.getId(), ws)).isEmpty();
        assertThat(memberRows.people(ws, review)).containsExactlyInAnyOrder(scenarioAccountId, clara);
        assertThat(checks.ofAssignment(
                        ws, review, scenario.practice().getId(), scenario.item().getId()))
                .extracting(ReviewCheck::getAboutAccountId)
                .containsExactlyInAnyOrder(scenarioAccountId, clara);
    }

    @Test
    void shouldSaveBothAuthorsOfTwoPracticesOnOneThreadAndReadEachAuthorsOwnAnswers() {
        var kind = new ItemKind("slack.thread");
        var definition = DefinitionTestFixtures.definition(kind, "Discuss the decision", "Explain the decision.", null);
        var thread = data.scenario(kind, definition);
        long ws = thread.workspace().getId();
        long alice = Objects.requireNonNull(thread.account().getId());
        long bob = Objects.requireNonNull(data.member(ws).getId());
        var pending = admissions.pending(thread, Instant.now(), alice);
        var review = pending.review().getId();
        var other = practiceVersions.create(new PracticeVersionService.NewPractice(
                ws, "keep-context", PracticeKind.of(kind), definition, null, 0, alice));
        var second = practices.findById(other.getId()).orElseThrow();
        admissions.assigned(pending, second);
        data.freeze(pending.review(), bob, thread.practice());
        running(pending);
        for (var practice : List.of(thread.practice(), second)) {
            var subject =
                    new ReviewIntegrationData.Scenario(thread.workspace(), thread.account(), practice, thread.item());
            var answers = List.of(alice, bob).stream()
                    .map(person -> admissions.candidate(
                            new ReviewAdmissionData.Pending(subject, pending.review(), pending.jobId(), person),
                            CheckOutcome.MET))
                    .toArray(CheckCandidate[]::new);
            assertThat(admissions.admit(pending, answers)).hasSize(2);
            assertThat(checks.ofAssignment(
                            ws, review, practice.getId(), thread.item().getId()))
                    .extracting(ReviewCheck::getAboutAccountId)
                    .containsExactlyInAnyOrder(alice, bob);
        }
        assertThat(memberRows.people(ws, review)).containsExactlyInAnyOrder(alice, bob);
        var enabled = new Long[] {thread.practice().getId(), second.getId()};
        for (long reader : List.of(alice, bob)) {
            assertThat(checks.ownItemAnswers(ws, review, thread.item().getId(), reader, enabled))
                    .hasSize(2)
                    .extracting(ReviewCheck::getAboutAccountId)
                    .containsOnly(reader);
        }
    }

    List<UUID> admit(ReviewAdmissionData.Pending p, CheckOutcome outcome) {
        running(p);
        return admissions.admit(p, admissions.candidate(p, outcome));
    }

    @ParameterizedTest
    @ValueSource(strings = {"slack.thread", "outline.document"})
    void shouldKeepOtherSourceContractsWithoutMaterializingTheirCurrentSource(String kind) {
        var selected = new ItemKind(kind);
        long ws = scenario.workspace().getId();
        var item = WorkFixtures.supply(
                ws,
                WorkFixtures.active(ws, selected),
                selected,
                UUID.randomUUID().toString(),
                null);
        doThrow(new AssertionError("Current source materialization is outside this work contract"))
                .when(productItems)
                .pin(item, null);
        assertThat(now.lapsed(
                        item.workspaceId(),
                        List.of(ReviewCheck.builder()
                                .id(UUID.randomUUID())
                                .workspaceId(item.workspaceId())
                                .itemId(item.itemId())
                                .reviewId(UUID.randomUUID())
                                .practiceId(scenario.practice().getId())
                                .build())))
                .isEmpty();
    }

    @Test
    void shouldSealTheReviewAtItsFirstResultAndKeepTheSealThroughASaveOfTheLoadedReview() {
        var pending = admissions.pending(scenario, Instant.now(), scenarioAccountId);
        assertThat(reviews.findById(pending.review().getId()).orElseThrow().getSealedAt())
                .isNull();

        var check = admit(pending, CheckOutcome.MET).getFirst();
        var loaded = reviews.findById(pending.review().getId()).orElseThrow();
        assertThat(loaded.requestCancel()).isTrue();
        reviews.saveAndFlush(loaded);

        assertThat(jdbc.sql("SELECT r.sealed_at = s.recorded_at FROM review r JOIN review_check s"
                                + " ON s.review_id = r.id AND s.workspace_id = r.workspace_id WHERE s.id = :check")
                        .param("check", check)
                        .query(Boolean.class)
                        .single())
                .as("the seal is the first check, and a later save of the review keeps it")
                .isTrue();
    }

    /** Makes the pending review a board review, which a workspace takes none of until an admin turns them on. */
    private void boardReview(ReviewAdmissionData.Pending pending) {
        new BoardReviewRows(jdbc).asBoardReview(pending.review().getId());
    }

    private String memberStateAndReason(ReviewAdmissionData.Pending pending) {
        return jdbc.sql("SELECT state || ' ' || COALESCE(reason, '') FROM review_item"
                        + " WHERE workspace_id=:ws AND review_id=:review")
                .param("ws", pending.review().getWorkspaceId())
                .param("review", pending.review().getId())
                .query(String.class)
                .single();
    }

    @Test
    void shouldRefuseToSayWhetherAResultOfAnotherWorkspaceHolds() {
        var current = data.check(scenario, CheckOutcome.MET, Instant.now());
        var other = data.scenario();
        assertThatThrownBy(() -> now.lapsed(other.workspace().getId(), List.of(current)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void shouldNotReplaceANewerResultWithAnOlderReviewAdmittedLate() {
        var older = admissions.pending(scenario, Instant.now().minusSeconds(120), scenarioAccountId);
        var newer = admissions.pending(scenario, Instant.now(), scenarioAccountId);
        var current = admit(newer, CheckOutcome.MET).getFirst();
        var late = admit(older, CheckOutcome.NOT_MET).getFirst();
        assertThat(checks.findReplacedIds(scenario.workspace().getId(), new UUID[] {current, late}))
                .containsExactly(late);
        assertThat(now.holdsNow(
                        scenario.workspace().getId(),
                        scenario.item().getId(),
                        scenario.practice().getId(),
                        data.about(scenarioAccountId, scenario.practice())))
                .extracting(ReviewCheck::getId)
                .containsExactly(current);
    }

    /** Admits a new review of the scenario's item at {@code version}, ordered {@code minutesAgo}, as {@code shaped}. */
    private UUID admitted(
            String version,
            int minutesAgo,
            CheckOutcome outcome,
            UnaryOperator<CheckCandidate> shaped,
            CapturedTextProbe probe) {
        var pending = admissions.pending(
                scenario,
                Instant.now().minus(Duration.ofMinutes(minutesAgo)),
                scenarioAccountId,
                version,
                ReviewOrigin.REQUEST);
        running(pending);
        var candidate = shaped.apply(admissions.candidate(pending, outcome));
        return admissions.admit(pending, probe, candidate).getFirst();
    }

    private UUID admitted(String version, int minutesAgo, CheckOutcome outcome, CapturedTextProbe probe) {
        return admitted(version, minutesAgo, outcome, UnaryOperator.identity(), probe);
    }

    /** What a review was measured with, when it differs from the method of the scenario's other reviews. */
    private enum OtherMethod {
        MODEL(1, """
                jsonb_set(method->'models', '{0,model,providerModelId}', '"other-model"')"""),
        /** A check of code alone asks for no model. */
        NO_MODEL(1, "'[]'::jsonb"),
        ENGINE(2, "method->'models'");

        private final int epoch;
        /** SQL that gives the models from the method that the review was created with. */
        private final String models;

        OtherMethod(int epoch, String models) {
            this.epoch = epoch;
            this.models = models;
        }
    }

    /** {@link #admitted(String, int, CheckOutcome, CapturedTextProbe)}, measured with {@code method}. */
    private UUID admittedWith(
            OtherMethod method, String version, int minutesAgo, CheckOutcome outcome, CapturedTextProbe probe) {
        return admitted(
                version,
                minutesAgo,
                outcome,
                candidate -> {
                    assertThat(jdbc.sql("""
                                    UPDATE review_practice SET method = jsonb_build_object('epoch', :epoch,
                                      'models', %1$s, 'modelDigest', review_model_digest(%1$s))
                                    WHERE review_id = (SELECT id FROM review WHERE item_version = :version)
                                    """.formatted(method.models))
                                    .param("epoch", method.epoch)
                                    .param("version", version)
                                    .update())
                            .isOne();
                    return candidate;
                },
                probe);
    }

    /** The problems that the check saw, in its order. */
    private List<UUID> seenBy(UUID check) {
        return findings.findSeen(scenario.workspace().getId(), List.of(check)).stream()
                .map(Finding::requireProblemId)
                .toList();
    }

    /** The problems that the check recorded as not present any more. */
    private List<UUID> notSeenBy(UUID check) {
        return absences.findByWorkspaceIdAndCheckId(scenario.workspace().getId(), check).stream()
                .map(ProblemAbsence::getProblemId)
                .toList();
    }

    private @Nullable ProblemState stateOf(UUID problem) {
        return records.states(scenario.workspace().getId(), List.of(problem)).get(problem);
    }

    private static CheckCandidate withProblems(CheckCandidate c, UnaryOperator<ProblemCandidate> change) {
        return new CheckCandidate(
                c.practiceId(),
                c.practiceVersionId(),
                c.itemId(),
                c.revision(),
                c.about(),
                c.outcome(),
                c.summary(),
                c.explanation(),
                c.evidence(),
                c.example(),
                c.facts(),
                c.problems().stream().map(change).toList());
    }

    private static ProblemCandidate problem(ProblemCandidate p, String explanation, String commit) {
        return new ProblemCandidate(
                p.position(),
                p.key(),
                p.severity(),
                p.summary(),
                explanation,
                p.citations().stream()
                        .map(c -> new EvidenceCitation(
                                c.sourceKind(),
                                c.sourcePath(),
                                c.path(),
                                c.side(),
                                commit,
                                c.startLine(),
                                c.endLine(),
                                c.quote(),
                                c.verification(),
                                null))
                        .toList(),
                p.basis(),
                p.nextStep());
    }

    private static final CapturedTextProbe GONE = cited -> CapturedTextProbe.Presence.GONE;

    /** The same answer about a problem that the workflow gives another key. */
    private static CheckCandidate anotherProblem(CheckCandidate c) {
        return withProblems(
                c,
                p -> new ProblemCandidate(
                        p.position(),
                        "another-problem",
                        p.severity(),
                        p.summary(),
                        p.explanation(),
                        p.citations(),
                        p.basis(),
                        p.nextStep()));
    }

    @Test
    void shouldKeepAProblemAcrossADeliveryEditAndAChangeOfCriteria() {
        var problem = seenBy(admitted("v1", 30, CheckOutcome.NOT_MET, CapturedTextProbe.NONE))
                .getFirst();
        var practice = scenario.practice();
        var definition = practiceVersions.definitionOf(practice.getCurrentVersion());
        practiceVersions.append(
                practice, DefinitionTestFixtures.withCommentAtPlace(definition, false), scenarioAccountId);
        assertThat(seenBy(admitted("v2", 20, CheckOutcome.NOT_MET, CapturedTextProbe.NONE)))
                .containsExactly(problem);

        practiceVersions.append(
                practice,
                DefinitionTestFixtures.withCriteria(definition, "Show the expected check."),
                scenarioAccountId);
        assertThat(seenBy(admitted("v3", 10, CheckOutcome.NOT_MET, CapturedTextProbe.NONE)))
                .containsExactly(problem);
        assertThat(stateOf(problem)).isEqualTo(ProblemState.OPEN);
    }

    @ParameterizedTest
    @EnumSource(OtherMethod.class)
    void shouldKeepProblemHistoryAcrossMethods(OtherMethod method) {
        var problem = seenBy(admitted("v1", 40, CheckOutcome.NOT_MET, CapturedTextProbe.NONE))
                .getFirst();

        var again = admittedWith(method, "v2", 30, CheckOutcome.NOT_MET, CapturedTextProbe.NONE);
        assertThat(seenBy(again)).containsExactly(problem);
        assertThat(stateOf(problem)).isEqualTo(ProblemState.OPEN);

        var gone = admittedWith(method, "v3", 20, CheckOutcome.MET, GONE);
        assertThat(notSeenBy(gone)).containsExactly(problem);
        assertThat(stateOf(problem)).isEqualTo(ProblemState.REPAIRED);

        var back = admitted("v4", 10, CheckOutcome.NOT_MET, CapturedTextProbe.NONE);
        assertThat(seenBy(back)).containsExactly(problem);
        assertThat(stateOf(problem)).isEqualTo(ProblemState.OPEN);
    }

    @Test
    void shouldNotRecordAProblemAsNotSeenWhileTheTextOfAnEarlierQuoteEnded() {
        var first = admitted("v1", 40, CheckOutcome.NOT_MET, CapturedTextProbe.NONE);
        admitted("v2", 30, CheckOutcome.NOT_MET, CapturedTextProbe.NONE);
        assertThat(jdbc.sql("UPDATE evidence SET quote = NULL WHERE check_id = :check AND problem_id = :problem")
                        .param("check", first)
                        .param("problem", seenBy(first).getFirst())
                        .update())
                .isOne();

        var next = admitted("v3", 20, CheckOutcome.NOT_MET, CheckAdmissionIntegrationTest::anotherProblem, GONE);

        assertThat(notSeenBy(next)).isEmpty();
        assertThat(stateOf(seenBy(first).getFirst())).isEqualTo(ProblemState.OPEN);
    }

    @Test
    void shouldSeeTheSameProblemAgainUntilItsKeyChanges() {
        var first = admitted("v1", 30, CheckOutcome.NOT_MET, CapturedTextProbe.NONE);
        var problem = seenBy(first).getFirst();

        // A push moves the head that the citation names. The problem's text and place stay.
        var pushed = admitted(
                "v2",
                20,
                CheckOutcome.NOT_MET,
                c -> withProblems(c, p -> problem(p, p.explanation(), "commit-2")),
                CapturedTextProbe.NONE);
        assertThat(seenBy(pushed)).containsExactly(problem);

        var reworded = admitted(
                "v3",
                10,
                CheckOutcome.NOT_MET,
                c -> withProblems(c, p -> problem(p, "It also skips the empty case.", "commit-2")),
                CapturedTextProbe.NONE);
        assertThat(findings.findSeen(scenario.workspace().getId(), List.of(reworded)))
                .singleElement()
                .satisfies(finding -> {
                    assertThat(finding.requireProblemId()).isEqualTo(problem);
                    assertThat(finding.getExplanation()).isEqualTo("It also skips the empty case.");
                });

        var renamed = admitted(
                "v4",
                5,
                CheckOutcome.NOT_MET,
                CheckAdmissionIntegrationTest::anotherProblem,
                cited -> CapturedTextProbe.Presence.PRESENT);
        assertThat(seenBy(renamed))
                .as("a problem under another key is another problem")
                .hasSize(1)
                .doesNotContain(problem);
        assertThat(notSeenBy(renamed))
                .as("its code still being there repairs nothing")
                .isEmpty();
    }

    @ParameterizedTest
    @CsvSource({"v2,REPAIRED", "v1,WITHDRAWN"})
    void shouldRecordAProblemAsNotSeenWhenALaterReviewFindsThePracticeMet(String version, ProblemState state) {
        var problem = seenBy(admitted("v1", 30, CheckOutcome.NOT_MET, CapturedTextProbe.NONE))
                .getFirst();
        var met = admitted(version, 20, CheckOutcome.MET, CapturedTextProbe.NONE);
        assertThat(findings.findByWorkspaceIdAndCheckIdIn(scenario.workspace().getId(), List.of(met)))
                .isEmpty();
        assertThat(notSeenBy(met)).containsExactly(problem);
        assertThat(stateOf(problem)).isEqualTo(state);
        assertThat(applicationEvents.stream(
                                ChecksAdmitted.class,
                                ChecksAdmitted::itemId,
                                scenario.item().getId())
                        .flatMap(admission -> admission.checks().stream())
                        .flatMap(admitted -> admitted.problems().stream()))
                .as("what a listener learns without a read of its own")
                .containsExactly(
                        new ChecksAdmitted.ProblemNews(problem, ChecksAdmitted.News.FIRST, "MAJOR"),
                        new ChecksAdmitted.ProblemNews(problem, ChecksAdmitted.News.valueOf(state.name()), null));
    }

    @Test
    void shouldTellAListenerWhyALateResultDoesNotHold() {
        var newer = admitted("v2", 10, CheckOutcome.MET, CapturedTextProbe.NONE);
        var late = admitted("v1", 40, CheckOutcome.MET, CapturedTextProbe.NONE);

        assertThat(applicationEvents.stream(
                                ChecksAdmitted.class,
                                ChecksAdmitted::itemId,
                                scenario.item().getId())
                        .flatMap(admission -> admission.checks().stream()))
                .extracting(ChecksAdmitted.Admitted::checkId, ChecksAdmitted.Admitted::lapsed)
                .containsExactly(tuple(newer, null), tuple(late, "NEWER_CHECK"));
    }

    @Test
    void shouldPlanTheFeedbackOfAResultAndCloseItWhenALaterReviewFindsTheProblemGone() {
        PracticeSettingsFixtures.automaticWithWorkCopy(scenario.workspace().getId());
        setFeedbackMode(FeedbackMode.AUTOMATIC);
        admitted("v1", 20, CheckOutcome.NOT_MET, CapturedTextProbe.NONE);

        var plan = plans.picture(scenario.workspace().getId(), scenario.item().getId());
        assertThat(plan.revision()).isEqualTo("v1");
        assertThat(plan.problems()).singleElement().satisfies(problem -> {
            assertThat(problem.serious()).isTrue();
            assertThat(problem.where()).containsExactly(new Where("src/Main.java", 1, 1));
        });
        assertThat(plan.entries())
                .extracting(entry -> entry.key().person(), entry -> entry.key().place(), Entry::state)
                .containsExactlyInAnyOrder(
                        tuple(Long.toString(scenarioAccountId), Place.WORK, Entry.State.PLANNED),
                        tuple(Long.toString(scenarioAccountId), Place.PRIVATE, Entry.State.PLANNED));

        setFeedbackMode(FeedbackMode.OFF);
        admitted("v2", 10, CheckOutcome.MET, CapturedTextProbe.NONE);

        assertThat(plans.picture(scenario.workspace().getId(), scenario.item().getId())
                        .entries())
                .hasSize(2)
                .extracting(Entry::state)
                .containsOnly(Entry.State.CLOSED);
    }

    @ParameterizedTest
    @EnumSource(
            value = FeedbackMode.class,
            names = {"OFF", "ON_REQUEST"})
    void shouldPlanNothingWhenThePersonHasToAskForTheFeedback(FeedbackMode mode) {
        setFeedbackMode(mode);

        admitted("v1", 20, CheckOutcome.NOT_MET, CapturedTextProbe.NONE);

        assertThat(plans.picture(scenario.workspace().getId(), scenario.item().getId())
                        .problems())
                .isEmpty();
    }

    private void setFeedbackMode(FeedbackMode mode) {
        jdbc.sql("UPDATE practice SET feedback_mode=:mode WHERE workspace_id=:ws AND id=:id")
                .param("mode", mode.name())
                .param("ws", scenario.workspace().getId())
                .param("id", scenario.practice().getId())
                .update();
    }

    @Test
    void shouldLetTheResultsOfTwoWorkflowsHoldForOnePracticeUntilTheSameWorkflowJudgesAgain() {
        long namingVersion = workflowVersion("naming");
        var first = admissions.pending(scenario, Instant.now().minusSeconds(120), scenarioAccountId);
        var naming = admittedBy("naming", namingVersion, first, CheckOutcome.NOT_MET);
        var tests = admittedBy("tests", workflowVersion("tests"), first, CheckOutcome.MET);

        assertThat(holding()).containsExactlyInAnyOrder(naming, tests);
        assertThat(notSeenBy(tests))
                .as("a workflow says nothing about a problem that only another one saw")
                .isEmpty();
        assertThat(stateOf(seenBy(naming).getFirst())).isEqualTo(ProblemState.OPEN);

        var next = admissions.pending(scenario, Instant.now(), scenarioAccountId);
        var again = admittedBy("naming", namingVersion, next, CheckOutcome.NOT_MET);
        assertThat(holding()).containsExactlyInAnyOrder(again, tests);
        assertThat(seenBy(again)).isEqualTo(seenBy(naming));
    }

    private long workflowVersion(String key) {
        long workspace = scenario.workspace().getId();
        return Objects.requireNonNull(new TransactionTemplate(transactions).execute(tx -> {
            owners.ofWorkspaceJob(workspace);
            return jdbc.sql("""
                    INSERT INTO workflow_version(workspace_id, workflow_key, version, digest, files, created_at)
                    VALUES (:workspace, :key, 1, :digest, '{"workflow.ts": ""}', now()) RETURNING id
                    """)
                    .param("workspace", workspace)
                    .param("key", key)
                    .param("digest", CanonicalDigest.sha256Hex(key))
                    .query(Long.class)
                    .single();
        }));
    }

    /** As one of the workflows of the review closes its target. */
    private UUID admittedBy(String workflow, long version, ReviewAdmissionData.Pending pending, CheckOutcome outcome) {
        long workspace = scenario.workspace().getId();
        var closed = new CheckAdmission.Closed(
                admissions.candidate(pending, outcome),
                null,
                null,
                workflow,
                version,
                null,
                CapturedTextProbe.NONE,
                PinnedEvidence.Reads.empty());
        return OrganizationJobs.workspace(workspace)
                .call(() -> Objects.requireNonNull(new TransactionTemplate(transactions)
                        .execute(tx -> admission.admit(workspace, pending.review(), closed, Instant.now()))))
                .check()
                .getId();
    }

    private List<UUID> holding() {
        return now
                .holdsNow(
                        scenario.workspace().getId(),
                        scenario.item().getId(),
                        scenario.practice().getId(),
                        data.about(scenarioAccountId, scenario.practice()))
                .stream()
                .map(ReviewCheck::getId)
                .toList();
    }

    @Test
    void shouldRecordALeftOutProblemAsNotSeenWhenAChangedVersionNoLongerHasItsText() {
        var problem = seenBy(admitted("v1", 30, CheckOutcome.NOT_MET, CapturedTextProbe.NONE))
                .getFirst();
        var next = admitted("v2", 20, CheckOutcome.NOT_MET, CheckAdmissionIntegrationTest::anotherProblem, GONE);
        assertThat(notSeenBy(next)).containsExactly(problem);
        assertThat(stateOf(problem)).isEqualTo(ProblemState.REPAIRED);
    }

    @Test
    void shouldNotRecordALeftOutProblemAsNotSeenWithoutCompleteProof() {
        UnaryOperator<CheckCandidate> leavesItOut = CheckAdmissionIntegrationTest::anotherProblem;
        var problem = seenBy(admitted("a1", 60, CheckOutcome.NOT_MET, CapturedTextProbe.NONE))
                .getFirst();
        // Its quoted text is still in the work: the workflow left the problem out, which proves nothing.
        assertThat(notSeenBy(admitted(
                        "a2", 55, CheckOutcome.NOT_MET, leavesItOut, cited -> CapturedTextProbe.Presence.PRESENT)))
                .isEmpty();
        // The capture cannot say: a path that the change no longer touches, or a cut capture.
        assertThat(notSeenBy(admitted("b2", 45, CheckOutcome.NOT_MET, leavesItOut, CapturedTextProbe.NONE)))
                .isEmpty();
        // A review that could not decide says nothing about the work.
        assertThat(notSeenBy(admitted("c2", 35, CheckOutcome.COULD_NOT_DETERMINE, GONE)))
                .isEmpty();
        // The same version again: nothing changed that could repair it.
        assertThat(notSeenBy(admitted("a1", 25, CheckOutcome.NOT_MET, leavesItOut, GONE)))
                .isEmpty();
        assertThat(stateOf(problem)).isEqualTo(ProblemState.OPEN);
    }

    @Test
    void shouldSayNothingAboutAProblemThatOnlyACheckMarkedIncorrectSaw() {
        var incorrect = admitted("g1", 20, CheckOutcome.NOT_MET, CapturedTextProbe.NONE);
        marks.create(scenario.workspace().getId(), incorrect, CheckMarkKind.INCORRECT, scenarioAccountId, "Wrong");
        assertThat(notSeenBy(admitted("g2", 10, CheckOutcome.MET, GONE))).isEmpty();
    }

    @Test
    void shouldStoreTheKeyOfEachProblem() {
        var keyless = new ArrayList<ProblemCandidate>();
        var check = admitted(
                "h1",
                10,
                CheckOutcome.NOT_MET,
                c -> {
                    var keyed = c.problems().getFirst();
                    keyless.add(new ProblemCandidate(
                            1,
                            null,
                            keyed.severity(),
                            "Check the other branch",
                            keyed.explanation(),
                            keyed.citations(),
                            keyed.basis(),
                            keyed.nextStep()));
                    return new CheckCandidate(
                            c.practiceId(),
                            c.practiceVersionId(),
                            c.itemId(),
                            c.revision(),
                            c.about(),
                            c.outcome(),
                            c.summary(),
                            c.explanation(),
                            c.evidence(),
                            c.example(),
                            c.facts(),
                            List.of(keyed, keyless.getFirst()));
                },
                CapturedTextProbe.NONE);

        // The key that the workflow chose; without one it is the hash of the first citation.
        assertThat(jdbc.sql("""
                        SELECT p.key FROM finding s JOIN problem p ON p.id = s.problem_id AND p.workspace_id = s.workspace_id
                        WHERE s.workspace_id = :ws AND s.check_id = :check ORDER BY s.position
                        """)
                        .param("ws", scenario.workspace().getId())
                        .param("check", check)
                        .query(String.class)
                        .list())
                .containsExactly(
                        "key:problem-1",
                        comparison.identity(
                                scenario.practice().getId(), scenario.item().getId(), keyless.getFirst(), 0));
    }

    @Test
    void shouldReplaceACheckMarkedIncorrectWithANewerOne() {
        var first = admissions.pending(scenario, Instant.now().minusSeconds(120), scenarioAccountId);
        var current = admit(first, CheckOutcome.NOT_MET).getFirst();
        marks.create(
                scenario.workspace().getId(),
                current,
                CheckMarkKind.INCORRECT,
                scenarioAccountId,
                "The claim is incorrect");
        var next = admissions.pending(scenario, Instant.now(), scenarioAccountId);
        var replacement = admit(next, CheckOutcome.MET).getFirst();
        assertThat(checks.findReplacedIds(scenario.workspace().getId(), new UUID[] {current, replacement}))
                .containsExactly(current);
    }

    @Test
    void shouldKeepATrialCandidateInItsReportAndWriteNoCheck() {
        var pending = admissions.pending(
                scenario, Instant.now(), scenarioAccountId, "item-version-" + UUID.randomUUID(), ReviewOrigin.TRIAL);
        var receipt = admit(pending, CheckOutcome.NOT_MET);
        assertThat(receipt).isEmpty();
        assertThat(jdbc.sql("SELECT COUNT(*) FROM review_check WHERE workspace_id=:ws AND review_id=:review")
                        .param("ws", scenario.workspace().getId())
                        .param("review", pending.review().getId())
                        .query(Integer.class)
                        .single())
                .isZero();
        assertThat(memberRows
                        .findByWorkspaceIdAndReviewIdOrderByPracticeIdAscItemIdAsc(
                                scenario.workspace().getId(), pending.review().getId())
                        .getFirst()
                        .getState())
                .isEqualTo(ReviewItemState.TRIED);
        var report = json.treeToValue(
                Objects.requireNonNull(
                        reviews.findById(pending.review().getId()).orElseThrow().getReport()),
                TrialReport.class);
        assertThat(report.candidates())
                .singleElement()
                .satisfies(candidate -> assertThat(candidate.outcome()).isEqualTo(CheckOutcome.NOT_MET));

        // The trial ends complete, and nothing reaches a destination: no completion event, feedback, copy or outbox
        // action.
        settle(pending);
        service.complete(
                scenario.workspace().getId(),
                pending.review().getId(),
                new ReviewCompletion(
                        ReviewStatus.COMPLETE,
                        null,
                        Instant.now(),
                        pending.review().getOrderedAt()));
        assertThat(reviews.findById(pending.review().getId()).orElseThrow().getStatus())
                .isEqualTo(ReviewStatus.COMPLETE);
        assertThat(applicationEvents.stream(
                        ReviewCompleted.class,
                        ReviewCompleted::reviewId,
                        pending.review().getId()))
                .isEmpty();
        assertThat(jdbc.sql("""
                        SELECT (SELECT COUNT(*) FROM feedback f WHERE f.workspace_id=:ws AND f.review_id=:review)
                          + (SELECT COUNT(*) FROM feedback_copy c JOIN feedback f
                               ON f.id=c.feedback_id AND f.workspace_id=c.workspace_id
                             WHERE f.workspace_id=:ws AND f.review_id=:review)
                          + (SELECT COUNT(*) FROM agent_action a
                             WHERE a.workspace_id=:ws AND a.payload::text LIKE '%' || CAST(:review AS text) || '%')
                        """)
                        .param("ws", scenario.workspace().getId())
                        .param("review", pending.review().getId())
                        .query(Long.class)
                        .single())
                .isZero();
    }

    /** How the one member of a trial stood when its review ended. */
    enum TrialEnd {
        KEPT(null, "DONE", null),
        QUOTE_REFUSED("quote_unverified", "DONE", null),
        CANDIDATE_REFUSED("malformed_candidate", "DONE", null),
        POLICY("BOARD_REVIEWS_OFF", "WITHHELD", "BOARD_REVIEWS_OFF"),
        VERSION_ENDED("VERSION_UNAVAILABLE", "WITHHELD", "VERSION_UNAVAILABLE"),
        // An ended version closes the review before anything decides the practice, so the practice is still queued.
        VERSION_ENDED_WHILE_QUEUED("VERSION_UNAVAILABLE", "WITHHELD", "VERSION_UNAVAILABLE"),
        LISTED_AT_CLOSURE(null, "WITHHELD", "NOT_RUN"),
        FAILED_IN_THE_RUN("EXECUTION_FAILED", "WITHHELD", "EXECUTION_FAILED"),
        CAPTURE_FAILED("PREPARATION_FAILED", "FAILED", "PREPARATION_FAILED");

        /** Why the member was withheld before the review ended; null when it was not. */
        final @Nullable String member;

        final String practice;
        final @Nullable String reason;

        TrialEnd(@Nullable String member, String practice, @Nullable String reason) {
            this.member = member;
            this.practice = practice;
            this.reason = reason;
        }
    }

    /**
     * A trial's practice ends done exactly when its run produced a candidate, kept or refused on any path, and withheld
     * with its membership's reason otherwise. Closure decides it, so a decision during the run cannot contradict it.
     */
    @ParameterizedTest
    @EnumSource(TrialEnd.class)
    void shouldFinishTheTrialPracticeExactlyWhenItsRunProducedACandidate(TrialEnd end) {
        var pending = admissions.pending(
                scenario, Instant.now(), scenarioAccountId, "item-version-" + UUID.randomUUID(), ReviewOrigin.TRIAL);
        boolean board = end == TrialEnd.POLICY;
        if (board) boardReview(pending);
        running(pending);
        long ws = pending.review().getWorkspaceId();
        var id = new ReviewAssignmentId(
                pending.review().getId(),
                scenario.practice().getId(),
                scenario.item().getId());
        if (end == TrialEnd.KEPT) admissions.admit(pending, admissions.candidate(pending, CheckOutcome.NOT_MET));
        if (end.member != null) withholdMember(pending, end.member);
        String decided = switch (end) {
            case VERSION_ENDED_WHILE_QUEUED -> "status='QUEUED'";
            case CAPTURE_FAILED -> "status='FAILED', reason='PREPARATION_FAILED'";
            default -> null;
        };
        if (decided != null)
            assertThat(jdbc.sql("UPDATE review_practice SET " + decided
                                    + " WHERE workspace_id = :ws AND review_id = :review")
                            .param("ws", ws)
                            .param("review", id.reviewId())
                            .update())
                    .isOne();
        settle(pending);
        boolean complete = end == TrialEnd.KEPT;
        service.complete(
                ws,
                id.reviewId(),
                new ReviewCompletion(
                        complete ? ReviewStatus.COMPLETE : ReviewStatus.PARTIAL,
                        complete ? null : ReviewStopReason.EXECUTION_INCOMPLETE,
                        Instant.now(),
                        pending.review().getOrderedAt()));

        var practice = jdbc.sql("""
                        SELECT r.admitted_at IS NOT NULL AS admitted, rp.status, rp.reason FROM review r
                        JOIN review_practice rp ON rp.workspace_id = r.workspace_id AND rp.review_id = r.id
                        WHERE r.workspace_id = :ws AND r.id = :review
                        """)
                .param("ws", ws)
                .param("review", id.reviewId())
                .query((row, n) ->
                        new PracticeEnd(row.getBoolean("admitted"), row.getString("status"), row.getString("reason")))
                .single();
        assertThat(practice.admitted()).isEqualTo(end == TrialEnd.KEPT);
        assertThat(practice.status()).isEqualTo(end.practice);
        assertThat(practice.reason()).isEqualTo(end.reason);
        // A done practice whose candidate was refused shows the refusal's reason, read from the membership.
        var member = memberStateAndReason(pending);
        var refusal =
                end.practice.equals("DONE") && end != TrialEnd.KEPT ? member.substring("WITHHELD ".length()) : null;
        if (refusal != null)
            assertThat(CandidateRefusal.isWireValue(refusal)).as(member).isTrue();
        if (refusal != null) assertThat(refusal).isEqualTo(end.member);
        // A board review may hide its list of practices, so only the other paths read it here.
        if (!board) assertThat(shownReason(ws, id.reviewId())).isEqualTo(refusal != null ? refusal : end.reason);
        // An erasure that removes the membership removes the shown refusal with it.
        assertThat(jdbc.sql("DELETE FROM review_item WHERE workspace_id = :ws AND review_id = :review")
                        .param("ws", ws)
                        .param("review", id.reviewId())
                        .update())
                .isOne();
        if (!board) assertThat(shownReason(ws, id.reviewId())).isEqualTo(end.reason);
    }

    private void withholdMember(ReviewAdmissionData.Pending pending, String reason) {
        assertThat(jdbc.sql("UPDATE review_item SET state='WITHHELD', reason=:reason"
                                + " WHERE workspace_id=:ws AND review_id=:review")
                        .param("reason", reason)
                        .param("ws", pending.review().getWorkspaceId())
                        .param("review", pending.review().getId())
                        .update())
                .isOne();
    }

    /** The reason that the review's list of practices shows for its one practice. */
    private @Nullable String shownReason(long ws, UUID review) {
        return summaries
                .summary(reviews.findByIdAndWorkspaceId(review, ws).orElseThrow(), Map.of())
                .practices()
                .getFirst()
                .reason();
    }

    private record PracticeEnd(
            boolean admitted,
            @Nullable String status,
            @Nullable String reason) {}

    @Test
    void shouldFindTheDraftPracticeThatATrialPinned() {
        // Every other query hides a draft. A run reads its practice here before it may store an answer.
        jdbc.sql("UPDATE practice SET state = 'DRAFT' WHERE id = :id")
                .param("id", scenario.practice().getId())
                .update();
        var pending = admissions.pending(
                scenario, Instant.now(), scenarioAccountId, "item-version-" + UUID.randomUUID(), ReviewOrigin.TRIAL);

        assertThat(executable.findForItem(
                        scenario.workspace().getId(),
                        pending.review().getId(),
                        scenario.item().getId(),
                        List.of(scenario.practice().getId())))
                .containsOnlyKeys(scenario.practice().getId());
    }

    @Test
    void shouldRefuseInTheDatabaseAResultForATrial() {
        var request = admissions.pending(scenario, Instant.now(), scenarioAccountId);
        var saved = admit(request, CheckOutcome.NOT_MET).getFirst();
        var trial = admissions.pending(
                scenario, Instant.now(), scenarioAccountId, "item-version-" + UUID.randomUUID(), ReviewOrigin.TRIAL);
        // A copy of a real check row that names the trial: only the trial guard can refuse it.
        assertThatThrownBy(() -> jdbc.sql(
                                "INSERT INTO review_check SELECT (jsonb_populate_record(NULL::review_check, to_jsonb(r)"
                                        + " || jsonb_build_object('id', CAST(:id AS text), 'review_id', CAST(:trial AS text),"
                                        + " 'revision', CAST(:version AS text)))).* FROM review_check r WHERE r.id=:saved")
                        .param("id", UUID.randomUUID().toString())
                        .param("trial", trial.review().getId().toString())
                        .param("version", trial.review().getItemVersion())
                        .param("saved", saved)
                        .update())
                .hasMessageContaining("a trial review has no checks");
    }

    @ParameterizedTest
    @EnumSource(CheckOutcome.class)
    void shouldAdmitTheOutcomeWithItsRequiredProblemShape(CheckOutcome outcome) {
        var pending = admissions.pending(scenario, Instant.now(), scenarioAccountId);
        var receipt = admit(pending, outcome);
        assertThat(receipt).hasSize(1);
        var check = checks.findById(receipt.getFirst()).orElseThrow();
        assertThat(check.getOutcome()).isEqualTo(outcome);
        assertThat(records.worstSeen(scenario.workspace().getId(), List.of(check.getId())))
                .isEqualTo(outcome == CheckOutcome.NOT_MET ? Map.of(check.getId(), Severity.MAJOR) : Map.of());
    }

    @Test
    void shouldWaitForTheOpenRunBeforeClosingACancelledReview() {
        var pending = admissions.pending(scenario, Instant.now(), scenarioAccountId);
        long workspaceId = scenario.workspace().getId();
        UUID reviewId = pending.review().getId();
        when(runtime.activeJobIds(workspaceId, reviewId)).thenReturn(Set.of(UUID.randomUUID()));
        var completion = new ReviewCompletion(
                ReviewStatus.COMPLETE,
                null,
                Instant.now().truncatedTo(ChronoUnit.MICROS),
                pending.review().getOrderedAt());

        assertThatThrownBy(() -> service.complete(workspaceId, reviewId, completion))
                .isInstanceOf(ReviewRequestRejected.class);
        assertThat(service.cancel(workspaceId, reviewId)).isTrue();
        assertThat(reviews.findById(reviewId).orElseThrow().getCompletedAt()).isNull();
        assertThat(reviews.findById(reviewId).orElseThrow().getStatus()).isEqualTo(ReviewStatus.RUNNING);

        when(runtime.activeJobIds(workspaceId, reviewId)).thenReturn(Set.of());
        service.complete(workspaceId, reviewId, completion);
        assertThat(reviews.findById(reviewId).orElseThrow().getStatus()).isEqualTo(ReviewStatus.CANCELLED);
        assertThat(reviews.findById(reviewId).orElseThrow().getCompletedAt()).isEqualTo(completion.completedAt());
    }

    @Test
    void shouldListPracticesWhoseFeedbackReachesSomeoneBeforeThoseInFeedbackModeOff() {
        var pending = admissions.pending(scenario, Instant.now(), scenarioAccountId);
        var delivering = practiceVersions.create(new PracticeVersionService.NewPractice(
                scenario.workspace().getId(),
                "delivers-" + UUID.randomUUID().toString().substring(0, 8),
                PracticeKind.of(scenario.item().getKind()),
                DefinitionTestFixtures.definition(),
                null,
                0,
                scenarioAccountId));
        admissions.assigned(pending, practices.findById(delivering.getId()).orElseThrow());
        var quiet = practices.findById(scenario.practice().getId()).orElseThrow();
        quiet.setFeedbackMode(FeedbackMode.OFF);
        practices.saveAndFlush(quiet);

        assertThat(executable.executable(
                        scenario.workspace().getId(),
                        pending.review().getId(),
                        scenario.item().getId()))
                .extracting(ReviewAssignmentId::practiceId)
                .containsExactly(delivering.getId(), scenario.practice().getId());
    }

    @Test
    void shouldNotOfferAWithheldItemToARun() {
        var pending = admissions.pending(scenario, Instant.now(), scenarioAccountId);
        long workspace = scenario.workspace().getId();
        UUID review = pending.review().getId();
        assertThat(executable.executable(workspace, review, scenario.item().getId()))
                .containsExactly(new ReviewAssignmentId(
                        review, scenario.practice().getId(), scenario.item().getId()));

        withholdMember(pending, "quote_unverified");

        assertThat(executable.executable(workspace, review, scenario.item().getId()))
                .isEmpty();
    }

    @Test
    void shouldRecordEveryCopiedIdentityOfACaptureThatCopiedMoreThanTheDetailHolds() {
        // About 90 identities filled the 8 KiB detail of a review item before they moved to their own rows.
        var copies = IntStream.range(0, 100)
                .mapToObj(n -> new PersonCopyIdentity(
                        "GITHUB", Objects.requireNonNull(scenario.item().getServerId()), "copied-" + n, null))
                .map(copy -> copy.subject().endsWith("7") ? copy.named() : copy)
                .map(copy -> copy.subject().endsWith("1") ? copy : copy.withMadeChange(copy.onlyNamed()))
                .toList();
        var member = capturedMember(copies);

        var detail = Objects.requireNonNull(member.getDetail());
        assertThat(detail.path("custody").has("copiedIdentities")).isFalse();
        new TransactionTemplate(transactions).executeWithoutResult(ignored -> {
            assertThat(jdbcTemplate.queryForObject(
                            "SELECT count(*) FROM review_item_copied_identity WHERE workspace_id=? AND review_id=?"
                                    + " AND practice_id=? AND item_id=?",
                            Long.class,
                            member.getWorkspaceId(),
                            member.getReviewId(),
                            member.getPracticeId(),
                            member.getItemId()))
                    .isEqualTo(100L);
            assertThat(custodies.read(member).orElseThrow().copiedIdentities())
                    .containsExactlyInAnyOrderElementsOf(copies);
        });
    }

    /**
     * An erasure that deletes the member while a reader reads its custody. The reader sees the custody with every
     * copied identity, or no custody at all: never a complete custody without its identities, which would authorize
     * a retained check for no copied person. The reader has one database read, so the erasure commits either before
     * it or after it.
     */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldReadACustodyWholeOrNotAtAllWhileAnErasureDeletesItsMember(boolean erasedBeforeTheRead) {
        long workspaceId = scenario.workspace().getId();
        long connection = WorkFixtures.active(workspaceId, new ItemKind("slack.thread"));
        long slack = Objects.requireNonNull(new TransactionTemplate(transactions)
                .execute(ignored -> jdbc.sql("SELECT server_id FROM connection WHERE workspace_id=? AND id=?")
                        .params(workspaceId, connection)
                        .query(Long.class)
                        .single()));
        var copies = List.of(
                new PersonCopyIdentity(
                        "GITHUB", Objects.requireNonNull(scenario.item().getServerId()), "copied-a", null),
                new PersonCopyIdentity("SLACK", slack, "U-copied-b", "T-copied"));
        var member = capturedMember(copies);
        var reader = mock(ReviewItemCopiedIdentityRepository.class, delegatesTo(copiedIdentities));
        Runnable erasure = () -> new TransactionTemplate(
                        transactions, new DefaultTransactionDefinition(TransactionDefinition.PROPAGATION_REQUIRES_NEW))
                .executeWithoutResult(ignored -> jdbcTemplate.update(
                        "DELETE FROM review_item WHERE workspace_id=? AND review_id=? AND practice_id=? AND item_id=?",
                        member.getWorkspaceId(),
                        member.getReviewId(),
                        member.getPracticeId(),
                        member.getItemId()));
        doAnswer(call -> {
                    if (erasedBeforeTheRead) erasure.run();
                    var rows = delegatesTo(copiedIdentities).answer(call);
                    if (!erasedBeforeTheRead) erasure.run();
                    return rows;
                })
                .when(reader)
                .findCustody(anyLong(), anyString());

        var read = new TransactionTemplate(transactions)
                .execute(ignored -> new ReviewItemCustody(reader, json).read(member));

        if (erasedBeforeTheRead) assertThat(read).isEmpty();
        else
            assertThat(Objects.requireNonNull(read).orElseThrow().copiedIdentities())
                    .containsExactlyInAnyOrderElementsOf(copies);
        verify(reader).findCustody(anyLong(), anyString());
        verifyNoMoreInteractions(reader);
    }

    private ReviewItem capturedMember(List<PersonCopyIdentity> copies) {
        var pending = admissions.pending(scenario, Instant.now(), scenarioAccountId);
        return Objects.requireNonNull(new TransactionTemplate(transactions).execute(ignored -> {
            var member = memberRows
                    .lockAssignment(
                            scenario.workspace().getId(),
                            pending.review().getId(),
                            scenario.practice().getId(),
                            scenario.item().getId())
                    .orElseThrow();
            var detail = json.createObjectNode();
            custodies.record(
                    member, detail, new HistoryCustody(true, false, copies, List.of(), List.of(pending.jobId())));
            member.setDetail(detail);
            return member;
        }));
    }

    @Test
    void shouldRetainMissingRoleWithholdingWithoutGrantingAnonymousModelAuthority() {
        var workspace = scenario.workspace().getId();
        var id = requestSelectedVersion();
        assertThat(reviews.findById(id).orElseThrow().getStatus()).isEqualTo(ReviewStatus.PARTIAL);
        var held = pinnedPractices
                .findByWorkspaceIdAndReviewIdAndPracticeId(
                        workspace, id, scenario.practice().getId())
                .orElseThrow();
        assertThat(held.getStatus()).isEqualTo(ReviewPracticeStatus.WITHHELD);
        assertThat(held.getReason()).isEqualTo("ROLE_UNAVAILABLE");
        assertThat(executable.executable(workspace, id, scenario.item().getId()))
                .isEmpty();
        assertThat(checks.findByWorkspaceIdAndReviewIdOrderByRecordedAtAscIdAsc(workspace, id))
                .isEmpty();
    }

    @Test
    void shouldQueueANewItemPracticeAndKeepItSelectableForItsJob() {
        var id = requestRoleFreeVersion();
        var workspace = scenario.workspace().getId();
        var queued = pinnedPractices
                .findByWorkspaceIdAndReviewIdAndPracticeId(
                        workspace, id, scenario.practice().getId())
                .orElseThrow();
        assertThat(queued.getStatus()).isEqualTo(ReviewPracticeStatus.QUEUED);
        assertThat(executable.executable(workspace, id, scenario.item().getId()))
                .containsExactly(new ReviewAssignmentId(
                        id, scenario.practice().getId(), scenario.item().getId()));
    }

    @Test
    void shouldSettleAPracticeThatCaptureNeverReachedAsOwedWhenTheReviewEndedEarly() {
        var id = requestRoleFreeVersion();
        var workspace = scenario.workspace().getId();

        service.complete(
                workspace,
                id,
                new ReviewCompletion(
                        ReviewStatus.FAILED,
                        null,
                        Instant.now().truncatedTo(ChronoUnit.MICROS),
                        Instant.now().truncatedTo(ChronoUnit.MICROS)));

        var settled = pinnedPractices
                .findByWorkspaceIdAndReviewIdAndPracticeId(
                        workspace, id, scenario.practice().getId())
                .orElseThrow();
        assertThat(settled.getStatus())
                .as("it recorded nothing, so it is not Done")
                .isEqualTo(ReviewPracticeStatus.WITHHELD);
        assertThat(settled.getReason())
                .as("the review ended early, so the practice is owed and carried")
                .isEqualTo(ReviewStopReason.NOT_RUN.name());
    }

    /** Requests a review of a practice that is about no role, so its practice waits for capture. */
    private UUID requestRoleFreeVersion() {
        var definition = DefinitionTestFixtures.definition();
        scenario = data.scenario(new PracticeDefinition(
                definition.name(),
                definition.reviewOn(),
                definition.appliesWhen(),
                null,
                definition.reads(),
                definition.reviewedBy(),
                definition.criteria(),
                definition.script(),
                definition.commentAtPlace(),
                definition.guidance()));
        when(models.models(eq(scenario.workspace().getId()), anyList()))
                .thenReturn(List.of(new BoundModelSlot(
                        "review",
                        ModelKind.CHAT,
                        new FrozenModel("instance:1", "OPENAI_COMPLETIONS", "test-model", null, Map.of()))));
        return requestSelectedVersion();
    }

    private UUID requestSelectedVersion() {
        data.linkToGitHub(scenario);
        var workspace = scenario.workspace().getId();
        var ref = fixtureSql
                .asWorkspaceCaller(productItems)
                .require(workspace, scenario.item().getId());
        var pinned = ItemFixtures.snapshot(ref, Map.of("state", "OPEN", "draft", "false"))
                .version(new ItemVersion("selected-version", null))
                .integration(new WorkspaceConnectionRef(IntegrationKind.GITHUB, workspace, "https://github.com", 1L))
                .label(ItemFixtures.label()
                        .itemId(ref.itemId())
                        .title("Selected pull request")
                        .noun("pull request")
                        .number(1)
                        .integration(IntegrationKind.GITHUB)
                        .build())
                .build();
        doReturn(pinned).when(productItems).pin(eq(ref), isNull());
        when(budget.canRequest(workspace)).thenReturn(true);
        when(models.models(workspace, List.of()))
                .thenReturn(List.of(new BoundModelSlot("review", ModelKind.CHAT, null)));
        return OrganizationJobs.workspace(workspace)
                .call(() -> service.request(new ReviewRequest(
                        workspace,
                        ref.itemId(),
                        ReviewKind.ITEM,
                        null,
                        ReviewOrigin.REQUEST,
                        null,
                        scenario.account().getId(),
                        null,
                        null,
                        null,
                        List.of(scenario.practice().getId()),
                        Set.of(),
                        Set.of(),
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null)));
    }

    @Test
    void legitimateNullDeveloperIsKeptRatherThanInvented() {
        var original = DefinitionTestFixtures.definition();
        scenario = data.scenario(new PracticeDefinition(
                original.name(),
                original.reviewOn(),
                original.appliesWhen(),
                null,
                original.reads(),
                original.reviewedBy(),
                original.criteria(),
                original.script(),
                original.commentAtPlace(),
                original.guidance()));
        var pending = admissions.pending(scenario, Instant.now(), null);
        var id = admit(pending, CheckOutcome.MET).getFirst();
        assertThat(checks.findById(id).orElseThrow().getAboutAccountId()).isNull();
    }

    @Test
    void feedbackModeOffStillRecordsTheCheck() {
        var pending = admissions.pending(scenario, Instant.now(), scenarioAccountId);
        scenario.practice().setFeedbackMode(FeedbackMode.OFF);
        var id = admit(pending, CheckOutcome.NOT_MET).getFirst();
        assertThat(checks.findById(id).orElseThrow().getOutcome()).isEqualTo(CheckOutcome.NOT_MET);
    }

    private ItemEventInput eventInput() {
        var definition = DefinitionTestFixtures.definition();
        scenario = data.scenario(new PracticeDefinition(
                definition.name(),
                definition.reviewOn(),
                definition.appliesWhen(),
                null,
                definition.reads(),
                definition.reviewedBy(),
                definition.criteria(),
                definition.script(),
                definition.commentAtPlace(),
                definition.guidance()));
        long workspace = scenario.workspace().getId();
        var ref = fixtureSql
                .asWorkspaceCaller(productItems)
                .require(workspace, scenario.item().getId());
        var version = new ItemVersion("event-version", null);
        var snapshot = ItemFixtures.snapshot(ref, Map.of())
                .version(version)
                .integration(new WorkspaceConnectionRef(IntegrationKind.GITHUB, workspace, "https://github.com", 1L))
                .label(ItemFixtures.label()
                        .itemId(ref.itemId())
                        .title("Event pull request")
                        .noun("pull request")
                        .number(1)
                        .integration(IntegrationKind.GITHUB)
                        .build())
                .build();
        doReturn(snapshot).when(productItems).pin(eq(ref), eq(version));
        // Event admission pins the occasion; this stub stands for a source that retained it.
        doReturn(snapshot).when(productItems).pinOccasion(eq(ref), eq(version), any(UUID.class));
        doReturn(new ProductItemQuery.CurrentWorkVersion.Known(version.value()))
                .when(productItems)
                .currentWorkVersion(workspace, ref.itemId());
        when(budget.canRequest(workspace)).thenReturn(true);
        when(models.models(eq(workspace), anyList()))
                .thenReturn(List.of(new BoundModelSlot(
                        "review",
                        ModelKind.CHAT,
                        new FrozenModel("instance:1", "OPENAI_COMPLETIONS", "test-model", null, Map.of()))));
        return new ItemEventInput(
                workspace,
                ref.itemId(),
                new ItemEventName("github.pull_request.opened"),
                version.value(),
                Instant.now().minusSeconds(30),
                FoundBy.WEBHOOK,
                null,
                null);
    }

    @Test
    void shouldSayWhyAResultNoLongerHoldsOnceItsWorkChangedAndANewerResultCame() {
        var input = eventInput();
        var at = Objects.requireNonNull(input.occurredAt()).truncatedTo(ChronoUnit.MICROS);
        long workspace = input.workspaceId();
        var current = data.check(scenario, CheckOutcome.NOT_MET, at.minusSeconds(30));
        var source = fixtureSql.asWorkspaceCaller(productItems).require(workspace, input.itemId());
        doReturn(Currentness.STALE).when(productItems).compareRevision(eq(source), any());
        var other = data.scenario();
        var untouched = data.check(other, CheckOutcome.MET, at.minusSeconds(30));
        assertThat(now.lapsed(workspace, List.of(current)))
                .isEqualTo(Map.of(current.getId(), NoLongerHolds.WORK_CHANGED));
        assertThat(now.lapsed(other.workspace().getId(), List.of(untouched))).isEmpty();
        doReturn(Currentness.CURRENT)
                .when(productItems)
                .compareRevision(eq(source), eq(new ItemVersion(Objects.requireNonNull(input.itemVersion()), null)));
        var later = data.check(
                scenario,
                CheckOutcome.MET,
                at.plusSeconds(1),
                at.plusSeconds(1),
                Objects.requireNonNull(input.itemVersion()));
        assertThat(now.lapsed(workspace, List.of(current, later)))
                .isEqualTo(Map.of(current.getId(), NoLongerHolds.NEWER_CHECK));
    }

    /** The stored end is history: the work as it is now decides, and work that cannot be read proves nothing. */
    @Test
    void shouldJudgeAResultThatAnEarlierReleaseEndedByTheWorkAsItIsNow() {
        var input = eventInput();
        long workspace = input.workspaceId();
        var ended = data.check(
                scenario,
                CheckOutcome.NOT_MET,
                Objects.requireNonNull(input.occurredAt()).minusSeconds(30));
        new TransactionTemplate(transactions).executeWithoutResult(status -> {
            jdbcTemplate.execute("SET LOCAL session_replication_role = replica");
            jdbcTemplate.update(
                    "UPDATE review_check SET ended_at = now(), end_reason = 'WORK_CHANGED' WHERE workspace_id = ? AND id = ?",
                    workspace,
                    ended.getId());
        });
        var source = fixtureSql.asWorkspaceCaller(productItems).require(workspace, input.itemId());

        doReturn(Currentness.STALE).when(productItems).compareRevision(eq(source), any());
        assertThat(freshness.states(workspace, List.of(ended))).isEqualTo(Map.of(ended.getId(), Currentness.STALE));
        assertThat(now.lapsed(workspace, List.of(ended))).isEqualTo(Map.of(ended.getId(), NoLongerHolds.WORK_CHANGED));

        doReturn(Currentness.UNVERIFIABLE).when(productItems).compareRevision(eq(source), any());
        assertThat(freshness.states(workspace, List.of(ended)))
                .isEqualTo(Map.of(ended.getId(), Currentness.UNVERIFIABLE));
    }

    @Test
    void shouldSayThatTheWorkIsGoneAndStartNoReviewWhenAnScmDeletionIsRecorded() {
        var kind = new ItemKind("github.issue");
        scenario = data.scenario(
                kind,
                DefinitionTestFixtures.definition(kind, "Explain the issue", "Explain the requested work.", null));
        var at = Instant.now().truncatedTo(ChronoUnit.MICROS);
        var current = data.check(scenario, CheckOutcome.MET, at.minusSeconds(30));
        var workspace = scenario.workspace().getId();
        var item = scenario.item().getId();
        var eventId = Objects.requireNonNull(new TransactionTemplate(transactions).execute(ignored -> {
            WorkFixtures.withdraw(
                    workspace, Objects.requireNonNull(scenario.item().getActingConnectionId()), item);
            return itemIndex.record(new ItemEventInput(
                    workspace,
                    item,
                    new ItemEventName("github.issue.deleted"),
                    Objects.requireNonNull(current.getRevision()),
                    at,
                    FoundBy.WEBHOOK,
                    null,
                    null));
        }));
        assertThat(now.lapsed(workspace, List.of(current))).isEqualTo(Map.of(current.getId(), NoLongerHolds.WORK_GONE));
        var event = eventRows
                .findByIdAndWorkspaceId(eventId, workspace)
                .map(OccasionHistory::of)
                .orElseThrow();
        assertThat(event.getState()).isEqualTo(ItemEventState.WITHHELD);
        // The item left the index, which a withdrawal does too: the stop claims only that it is no longer visible.
        assertThat(event.getReason()).isEqualTo(ReviewRequestReason.ITEM_NOT_VISIBLE);
        assertThat(reviews.findByWorkspaceIdAndEventId(workspace, eventId)).isEmpty();
    }

    @Test
    void shouldStartExactlyOneEventReviewWhenAnItemEventIsRecordedAndReplayed() {
        var input = eventInput();
        var workspace = input.workspaceId();
        var ref = fixtureSql.asWorkspaceCaller(productItems).require(workspace, input.itemId());
        var eventId = itemEvents.record(input);
        var review = reviews.findByWorkspaceIdAndEventId(workspace, eventId).orElseThrow();
        assertThat(review.getOrigin()).isEqualTo(ReviewOrigin.EVENT);
        assertThat(review.getEventId()).isEqualTo(eventId);
        assertThat(review.getItemVersion()).isEqualTo("event-version");
        assertThat(review.getStatus()).isEqualTo(ReviewStatus.QUEUED);
        assertThat(eventRows
                        .findByIdAndWorkspaceId(eventId, workspace)
                        .map(OccasionHistory::of)
                        .orElseThrow()
                        .getState())
                .isEqualTo(ItemEventState.STARTED);
        assertThat(itemEvents.record(input)).isEqualTo(eventId);
        new TransactionTemplate(transactions)
                .executeWithoutResult(ignored ->
                        publishedEvents.publishEvent(new ItemEventRecorded(workspace, eventId, ref.itemId())));
        assertThat(reviews.findByWorkspaceIdAndItemIdOrderByOrderedAtDescIdDesc(workspace, ref.itemId()))
                .extracting(r -> r.getId())
                .containsExactly(review.getId());
    }

    @Test
    void shouldPreserveTheFrozenMethodAfterPersistingAnEventReview() {
        var input = eventInput();
        var model = new FrozenModel(
                "instance:1",
                "openai_completions",
                "test-model",
                null,
                Map.of("practiceOutputTokens", JsonNodeFactory.instance.numberNode(48000L)));
        var slots = List.of(new BoundModelSlot("review", ModelKind.CHAT, model));
        when(models.models(eq(input.workspaceId()), anyList())).thenReturn(slots);
        var expected = new ReviewMethod(1, reviews.modelDigest(json.writeValueAsString(slots)), slots);
        var eventId = itemEvents.record(input);
        var persisted = reviews.findByWorkspaceIdAndEventId(input.workspaceId(), eventId)
                .orElseThrow();
        var recordedMethod = pinnedPractices
                .findByWorkspaceIdAndReviewIdAndPracticeId(
                        input.workspaceId(),
                        persisted.getId(),
                        scenario.practice().getId())
                .orElseThrow()
                .getMethod();
        var method = Objects.requireNonNull(recordedMethod);
        assertThat(method).isEqualTo(expected);
        assertThat(method.hashCode()).isEqualTo(expected.hashCode());
    }

    @Test
    void shouldRecordBudgetWaitingAndStartTheSameEventAfterBudgetBecomesAvailable() {
        var input = eventInput();
        when(budget.canRequest(input.workspaceId())).thenReturn(false);
        var offeredAt = Instant.now();
        var id = itemEvents.record(input);
        var waiting = eventRows
                .findByIdAndWorkspaceId(id, input.workspaceId())
                .map(OccasionHistory::of)
                .orElseThrow();
        assertThat(waiting.getState()).isEqualTo(ItemEventState.WAITING);
        assertThat(waiting.getReason()).isEqualTo(ReviewRequestReason.BUDGET_EXHAUSTED);
        assertThat(waiting.getRetryAt()).isNotNull();
        assertThat(Objects.requireNonNull(waiting.getRetryAt()))
                .isBetween(
                        offeredAt.plus(eventProperties.pendingRetryAfter()).minusSeconds(1),
                        Instant.now().plus(eventProperties.pendingRetryAfter()).plusSeconds(1));
        assertThat(reviews.findByWorkspaceIdAndEventId(input.workspaceId(), id)).isEmpty();
        when(budget.canRequest(input.workspaceId())).thenReturn(true);
        driver.run(
                input.workspaceId(),
                input.itemId(),
                id,
                Objects.requireNonNull(waiting.getRetryAt()),
                true,
                Instant.EPOCH);
        assertThat(eventRows
                        .findByIdAndWorkspaceId(id, input.workspaceId())
                        .map(OccasionHistory::of)
                        .orElseThrow()
                        .getState())
                .isEqualTo(ItemEventState.STARTED);
        assertThat(reviews.findByWorkspaceIdAndEventId(input.workspaceId(), id)
                        .orElseThrow()
                        .getOrigin())
                .isEqualTo(ReviewOrigin.EVENT);
    }

    @Test
    void shouldRecordTheGateRefusalInsteadOfCallingDisabledPracticesMissing() {
        var input = eventInput();
        jdbc.sql("UPDATE workspace SET practices_enabled=false WHERE id=:id")
                .param("id", input.workspaceId())
                .update();
        var id = itemEvents.record(input);
        var decision = eventRows
                .findByIdAndWorkspaceId(id, input.workspaceId())
                .map(OccasionHistory::of)
                .orElseThrow();
        assertThat(decision.getState()).isEqualTo(ItemEventState.WITHHELD);
        assertThat(decision.getReason()).isEqualTo(ReviewRequestReason.PRACTICES_DISABLED);
        assertThat(decision.getRetryAt()).isNull();
        assertThat(reviews.findByWorkspaceIdAndEventId(input.workspaceId(), id)).isEmpty();
    }

    @Test
    void shouldSettleAPermanentEventVersionConflictWithoutCreatingAReview() {
        var input = eventInput();
        var ref = fixtureSql.asWorkspaceCaller(productItems).require(input.workspaceId(), input.itemId());
        var wanted = new ItemVersion(Objects.requireNonNull(input.itemVersion()), null);
        var mismatch = ItemFixtures.snapshot(ref, Map.of())
                .version(new ItemVersion("different-version", null))
                .integration(new WorkspaceConnectionRef(
                        IntegrationKind.GITHUB, input.workspaceId(), "https://github.com", 1L))
                .label(ItemFixtures.label()
                        .itemId(ref.itemId())
                        .title("Event work")
                        .noun("pull request")
                        .number(1)
                        .integration(IntegrationKind.GITHUB)
                        .build())
                .build();
        doReturn(mismatch).when(productItems).pin(eq(ref), eq(wanted));
        doReturn(mismatch).when(productItems).pinOccasion(eq(ref), eq(wanted), any(UUID.class));
        var id = itemEvents.record(input);
        var decision = eventRows
                .findByIdAndWorkspaceId(id, input.workspaceId())
                .map(OccasionHistory::of)
                .orElseThrow();
        assertThat(decision.getState()).isEqualTo(ItemEventState.WITHHELD);
        assertThat(decision.getReason()).isEqualTo(ReviewRequestReason.VERSION_SUPERSEDED);
        assertThat(decision.getRetryAt()).isNull();
        assertThat(reviews.findByWorkspaceIdAndEventId(input.workspaceId(), id)).isEmpty();
    }

    @ParameterizedTest
    @EnumSource(
            value = ReviewStatus.class,
            names = {"COMPLETE", "PARTIAL", "FAILED", "CANCELLED"})
    void shouldPublishCompletionOnlyForCompletedReviewOutcomesWithAdmittedChecks(ReviewStatus status) {
        var pending = admissions.pending(scenario, Instant.now(), scenarioAccountId);
        admit(pending, CheckOutcome.MET);
        settle(pending);
        var completion = new ReviewCompletion(
                status, null, Instant.now(), pending.review().getOrderedAt());
        service.complete(scenario.workspace().getId(), pending.review().getId(), completion);
        service.complete(scenario.workspace().getId(), pending.review().getId(), completion);
        assertThat(reviews.findByIdAndWorkspaceId(
                                pending.review().getId(), scenario.workspace().getId())
                        .orElseThrow()
                        .getStatus())
                .isEqualTo(status);
        assertThat(applicationEvents.of(
                        ReviewCompleted.class,
                        ReviewCompleted::reviewId,
                        pending.review().getId()))
                .containsExactlyElementsOf(
                        status == ReviewStatus.COMPLETE || status == ReviewStatus.PARTIAL
                                ? List.of(new ReviewCompleted(
                                        pending.review().getId(),
                                        scenario.workspace().getId()))
                                : List.of());
    }

    @Test
    void shouldNotPublishCompletionWhenNoResultWasAdmitted() {
        var pending = admissions.pending(scenario, Instant.now(), scenarioAccountId);
        running(pending);
        settle(pending);
        service.complete(
                scenario.workspace().getId(),
                pending.review().getId(),
                new ReviewCompletion(
                        ReviewStatus.PARTIAL,
                        ReviewStopReason.EXECUTION_INCOMPLETE,
                        Instant.now(),
                        pending.review().getOrderedAt()));
        assertThat(applicationEvents.stream(
                        ReviewCompleted.class,
                        ReviewCompleted::reviewId,
                        pending.review().getId()))
                .isEmpty();
    }

    /**
     * A practice withheld because its stored definition does not fit the work (an older catalog version, an event
     * the item kind does not offer) needs an admin, so the review that ran everything else is still Partial. Capture
     * withheld it on purpose before it ran, so the review was not ready, not a runtime that fell short.
     */
    @ParameterizedTest
    @ValueSource(strings = {"item_capability_unsupported", "source_contract_unsupported"})
    void shouldCloseTheReviewPartialWhenAPracticeWasWithheldForADefinitionMismatch(String reason) {
        var pending = admissions.pending(scenario, Instant.now(), scenarioAccountId);
        admissions.withheld(pending, reason);
        admit(pending, CheckOutcome.MET);
        settle(pending);

        service.complete(
                scenario.workspace().getId(),
                pending.review().getId(),
                new ReviewCompletion(
                        ReviewStatus.COMPLETE,
                        null,
                        Instant.now(),
                        pending.review().getOrderedAt()));

        var review = reviews.findByIdAndWorkspaceId(
                        pending.review().getId(), scenario.workspace().getId())
                .orElseThrow();
        assertThat(review.getStatus()).isEqualTo(ReviewStatus.PARTIAL);
        assertThat(review.getStopReason()).isEqualTo(ReviewStopReason.READINESS_REFUSED);
    }

    /**
     * An event review that ends owing practices asks for a follow-up of its item, as nothing else would measure them
     * before the work changes. The follow-up reads the review's own retained record, as a pull request's occasion must,
     * and a version gets one: a practice that does not fit again stays carried until a real event.
     */
    @Test
    void shouldAskOnceForAFollowUpThatReadsTheReviewsOwnOccasionWhenReviewsEndOwingPractices() {
        String version = "item-version-" + UUID.randomUUID();
        long workspace = scenario.workspace().getId();
        long item = scenario.item().getId();
        doReturn(new ProductItemQuery.CurrentWorkVersion.Known(version))
                .when(productItems)
                .currentWorkVersion(workspace, item);
        UUID occasion = itemEvents.record(new ItemEventInput(
                workspace,
                item,
                new ItemEventName(scenario.item().getKind().value() + ".opened"),
                version,
                null,
                Instant.now(),
                FoundBy.WEBHOOK,
                null,
                null,
                "{\"retained\":\"the occasion's own record\"}",
                null,
                null));
        started(occasion);
        String carried = ItemEventName.carried(scenario.item().getKind()).value();
        // A person's requested review has no occasion of its own: what it owes waits for the next event.
        var requested = admissions.pending(scenario, Instant.now(), scenarioAccountId, version);
        admissions.withheld(requested, ReviewStopReason.NOT_RUN.name());
        admit(requested, CheckOutcome.MET);
        settle(requested);
        service.complete(
                workspace,
                requested.review().getId(),
                new ReviewCompletion(
                        ReviewStatus.COMPLETE,
                        null,
                        Instant.now(),
                        requested.review().getOrderedAt()));
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM item_event WHERE workspace_id=? AND item_id=? AND name=?",
                        Long.class,
                        workspace,
                        item,
                        carried))
                .isZero();

        for (int review = 0; review < 2; review++) {
            var pending = admissions.pending(scenario, Instant.now(), scenarioAccountId, version);
            jdbcTemplate.update(
                    "UPDATE review SET origin='EVENT', requested_by_id=NULL, event_id=? WHERE id=?",
                    occasion,
                    pending.review().getId());
            admissions.withheld(pending, ReviewStopReason.NOT_RUN.name());
            admit(pending, CheckOutcome.MET);
            settle(pending);
            service.complete(
                    workspace,
                    pending.review().getId(),
                    new ReviewCompletion(
                            ReviewStatus.COMPLETE,
                            null,
                            Instant.now(),
                            pending.review().getOrderedAt()));
        }

        var followUps = jdbcTemplate.queryForList(
                "SELECT id FROM item_event WHERE workspace_id=? AND item_id=? AND name=? AND item_version=?",
                UUID.class,
                workspace,
                item,
                carried,
                version);
        assertThat(followUps).as("a version gets one follow-up").hasSize(1);
        assertThat(itemEvents.evidence(workspace, item, followUps.getFirst()).record())
                .as("the follow-up reads the review's own occasion, under that occasion's expiry")
                .isEqualTo(itemEvents.evidence(workspace, item, occasion).record())
                .contains("the occasion's own record");
    }

    /** A stop ends what the reviews from before it owe, so none of them asks again, also after the resume. */
    @ParameterizedTest
    @EnumSource(
            value = PracticeState.class,
            names = {"STOPPED", "ACTIVE"})
    void shouldAskForNoFollowUpOfAPracticeThatWasStoppedAfterItsReviewWasAskedFor(PracticeState now) {
        String version = "item-version-" + UUID.randomUUID();
        var owing = eventReviewOwing(version, occasionAt(version));
        // The minute keeps the stop after the review when the clock of the database is behind.
        jdbcTemplate.update(
                "UPDATE practice SET state=?, stopped_at=now() + interval '1 minute' WHERE id IN"
                        + " (SELECT practice_id FROM review_item WHERE review_id=? AND state='WITHHELD')",
                now.name(),
                owing.review().getId());

        close(owing);

        assertThat(followUps(version)).isEmpty();
    }

    /**
     * A newer review that did not select the owed practice never measures it, so the follow-up still runs it. The last
     * review of the version to end asks for it.
     */
    @Test
    void shouldStillAskForAFollowUpWhenANewerReviewDoesNotMeasureTheOwedPractice() {
        String version = "item-version-" + UUID.randomUUID();
        UUID occasion = occasionAt(version);
        var owing = eventReviewOwing(version, occasion);
        // A comment at the same version ordered a review of another practice only.
        var newer =
                admissions.pending(scenario, owing.review().getOrderedAt().plusSeconds(60), scenarioAccountId, version);

        close(owing);
        assertThat(followUps(version))
                .as("a review of the version is still open")
                .isEmpty();
        close(newer);

        assertThat(followUps(version)).hasSize(1);
    }

    /** A newer review that selected the owed practice but has not measured it can still withhold it. */
    @Test
    void shouldStillAskForAFollowUpWhileANewerReviewHasOnlySelectedTheOwedPractice() {
        String version = "item-version-" + UUID.randomUUID();
        UUID occasion = occasionAt(version);
        var owing = eventReviewOwing(version, occasion);
        long workspace = scenario.workspace().getId();
        long owed = Objects.requireNonNull(jdbcTemplate.queryForObject(
                "SELECT practice_id FROM review_item WHERE workspace_id=? AND review_id=? AND reason='NOT_RUN'",
                Long.class,
                workspace,
                owing.review().getId()));
        var newer =
                admissions.pending(scenario, owing.review().getOrderedAt().plusSeconds(60), scenarioAccountId, version);
        var pinned = pinnedPractices
                .findByWorkspaceIdAndReviewIdAndPracticeId(
                        workspace, owing.review().getId(), owed)
                .orElseThrow();
        pinnedPractices.saveAndFlush(ReviewPractice.builder()
                .workspaceId(workspace)
                .reviewId(newer.review().getId())
                .practiceId(owed)
                .practiceVersionId(pinned.getPracticeVersionId())
                .status(ReviewPracticeStatus.QUEUED)
                .method(pinned.getMethod())
                .build());

        close(owing);
        assertThat(followUps(version))
                .as("the newer review can still measure it")
                .isEmpty();
        endUnmeasured(newer);

        assertThat(followUps(version)).hasSize(1);
    }

    @Test
    void shouldLeaveTheFollowUpToANewerReviewThatAlreadyMeasuredEveryOwedPractice() {
        String version = "item-version-" + UUID.randomUUID();
        UUID occasion = occasionAt(version);
        // The event review never ran its own practice.
        var owing = admissions.pending(scenario, Instant.now(), scenarioAccountId, version);
        long workspace = scenario.workspace().getId();
        jdbcTemplate.update(
                "UPDATE review SET origin='EVENT', requested_by_id=NULL, event_id=? WHERE id=?",
                occasion,
                owing.review().getId());
        jdbcTemplate.update(
                "UPDATE review_practice SET status='WITHHELD', reason='NOT_RUN' WHERE workspace_id=? AND review_id=?",
                workspace,
                owing.review().getId());
        jdbcTemplate.update(
                "UPDATE review_item SET state='WITHHELD', reason='NOT_RUN', job_id=NULL"
                        + " WHERE workspace_id=? AND review_id=?",
                workspace,
                owing.review().getId());
        // A comment at the same version ordered a newer review, which judged that practice.
        var newer =
                admissions.pending(scenario, owing.review().getOrderedAt().plusSeconds(60), scenarioAccountId, version);
        admit(newer, CheckOutcome.MET);

        settle(owing);
        service.complete(
                workspace,
                owing.review().getId(),
                new ReviewCompletion(
                        ReviewStatus.COMPLETE,
                        null,
                        Instant.now(),
                        owing.review().getOrderedAt()));

        settle(newer);
        service.complete(
                workspace,
                newer.review().getId(),
                new ReviewCompletion(
                        ReviewStatus.COMPLETE,
                        null,
                        Instant.now(),
                        newer.review().getOrderedAt()));

        assertThat(jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM review_item WHERE workspace_id=? AND review_id=? AND state='JUDGED'",
                        Integer.class,
                        workspace,
                        newer.review().getId()))
                .isOne();
        assertThat(followUps(version)).isEmpty();
    }

    /** A trial measures nothing for the work, so a newer trial that judged the owed practice leaves the follow-up. */
    @Test
    void shouldStillAskForAFollowUpWhenOnlyATrialReviewMeasuredTheOwedPractice() {
        String version = "item-version-" + UUID.randomUUID();
        UUID occasion = occasionAt(version);
        // The event review never ran its own practice.
        var owing = admissions.pending(scenario, Instant.now(), scenarioAccountId, version);
        long workspace = scenario.workspace().getId();
        jdbcTemplate.update(
                "UPDATE review SET origin='EVENT', requested_by_id=NULL, event_id=? WHERE id=?",
                occasion,
                owing.review().getId());
        jdbcTemplate.update(
                "UPDATE review_practice SET status='WITHHELD', reason='NOT_RUN' WHERE workspace_id=? AND review_id=?",
                workspace,
                owing.review().getId());
        jdbcTemplate.update(
                "UPDATE review_item SET state='WITHHELD', reason='NOT_RUN', job_id=NULL"
                        + " WHERE workspace_id=? AND review_id=?",
                workspace,
                owing.review().getId());
        var newer = admissions.pending(
                scenario,
                owing.review().getOrderedAt().plusSeconds(60),
                scenarioAccountId,
                version,
                ReviewOrigin.TRIAL);
        admit(newer, CheckOutcome.MET);

        settle(owing);
        service.complete(
                workspace,
                owing.review().getId(),
                new ReviewCompletion(
                        ReviewStatus.COMPLETE,
                        null,
                        Instant.now(),
                        owing.review().getOrderedAt()));

        assertThat(jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM review_item WHERE workspace_id=? AND review_id=? AND state='TRIED'",
                        Integer.class,
                        workspace,
                        newer.review().getId()))
                .isOne();
        assertThat(followUps(version)).hasSize(1);
    }

    /**
     * An event review left its practice to a newer requested review as {@code REPLACED}. When the requested review ends
     * without measuring it, the practice is owed the follow-up that the event review would have asked for: also when the
     * requested review withheld it for a failure (before or after its run started, or for lack of sandbox room), or
     * because the review settings changed. A deliberate withholding, such as a scope refusal, owes nothing, and an
     * erasure asks for no new rows.
     */
    @ParameterizedTest
    @CsvSource({
        "WITHHELD, 1",
        "CANCELLED, 1",
        "STALE_ROLLOUT_REVISION, 1",
        "FAILED, 1",
        "EXECUTION_FAILED, 1",
        "NO_SANDBOX_ROOM, 1",
        "OUTSIDE_REVIEW_SCOPE, 0",
        "PERSON_DATA_ERASED, 0",
        "ERASED_WITH_CANCELLED_ITEM, 0",
        "ADMIN_STOP_WITH_CANCELLED_ITEM, 0",
        "JUDGED, 0"
    })
    void shouldOweAReplacedPracticeItsFollowUpWhenTheRequestedReviewThatTookItOverDoesNotMeasureIt(
            String ending, int expectedFollowUps) {
        String version = "item-version-" + UUID.randomUUID();
        UUID occasion = occasionAt(version);
        long workspace = scenario.workspace().getId();
        long practice = scenario.practice().getId();
        var replaced = admissions.pending(scenario, Instant.now(), scenarioAccountId, version);
        jdbcTemplate.update(
                "UPDATE review SET origin='EVENT', requested_by_id=NULL, event_id=? WHERE id=?",
                occasion,
                replaced.review().getId());
        withholdEveryPractice(replaced, "REPLACED");
        jdbcTemplate.update(
                "UPDATE review SET status='PARTIAL', stop_reason='REPLACED', completed_at=now() WHERE id=?",
                replaced.review().getId());
        var requested = admissions.pending(
                scenario, replaced.review().getOrderedAt().plusSeconds(60), scenarioAccountId, version);

        switch (ending) {
            case "WITHHELD" -> endUnmeasured(requested);
            case "CANCELLED" -> {
                settle(requested);
                assertThat(service.cancel(workspace, requested.review().getId()))
                        .isTrue();
            }
            case "STALE_ROLLOUT_REVISION" -> {
                withholdEveryPractice(requested, "STALE_ROLLOUT_REVISION");
                endWith(requested, ReviewStatus.PARTIAL, ReviewStopReason.STALE_ROLLOUT_REVISION);
            }
            case "FAILED" -> endWith(requested, ReviewStatus.FAILED, ReviewStopReason.PREPARATION_FAILED);
            case "EXECUTION_FAILED" -> endWith(requested, ReviewStatus.PARTIAL, ReviewStopReason.EXECUTION_FAILED);
            case "NO_SANDBOX_ROOM" -> endWith(requested, ReviewStatus.CANCELLED, ReviewStopReason.NO_SANDBOX_ROOM);
            case "ERASED_WITH_CANCELLED_ITEM", "ADMIN_STOP_WITH_CANCELLED_ITEM" -> {
                // Older items can record only the cancellation. The review keeps its cause.
                withholdEveryPractice(requested, "CANCELLED");
                endWith(
                        requested,
                        ReviewStatus.CANCELLED,
                        ending.equals("ERASED_WITH_CANCELLED_ITEM")
                                ? ReviewStopReason.PERSON_DATA_ERASED
                                : ReviewStopReason.CANCELLED_BY_ADMIN);
                assertThat(memberRows.owedAtVersion(
                                workspace, scenario.item().getId(), version, ReviewWithholdings.FOLLOW_UP))
                        .extracting(ReviewItemRepository.OwedPractice::getPracticeId)
                        .doesNotContain(practice);
            }
            case "PERSON_DATA_ERASED" ->
                endWith(requested, ReviewStatus.CANCELLED, ReviewStopReason.PERSON_DATA_ERASED);
            case "OUTSIDE_REVIEW_SCOPE" -> {
                withholdEveryPractice(requested, "OUTSIDE_REVIEW_SCOPE");
                endWith(requested, ReviewStatus.PARTIAL, ReviewStopReason.READINESS_REFUSED);
            }
            default -> close(requested);
        }

        var followUps = followUps(version);
        assertThat(followUps).hasSize(expectedFollowUps);
        var carried = memberRows.lastWithheld(workspace, scenario.item().getId(), ReviewWithholdings.CARRIED).stream()
                .map(ReviewItemRepository.OwedPractice::getPracticeId)
                .toList();
        if (expectedFollowUps == 0) {
            assertThat(carried).doesNotContain(practice);
            return;
        }
        assertThat(carried).as("the follow-up selects the practice again").contains(practice);
        assertThat(itemEvents
                        .evidence(workspace, scenario.item().getId(), Objects.requireNonNull(followUps.getFirst()))
                        .record())
                .as("the follow-up reads the replaced review's occasion")
                .isEqualTo(itemEvents
                        .evidence(workspace, scenario.item().getId(), occasion)
                        .record());
    }

    /** A third review that still selects the practice can measure it, so only the last review to end asks. */
    @Test
    void shouldAskForTheFollowUpOnlyWhenTheLastOpenReviewThatSelectsThePracticeEnds() {
        String version = "item-version-" + UUID.randomUUID();
        UUID occasion = occasionAt(version);
        var replaced = admissions.pending(scenario, Instant.now(), scenarioAccountId, version);
        jdbcTemplate.update(
                "UPDATE review SET origin='EVENT', requested_by_id=NULL, event_id=? WHERE id=?",
                occasion,
                replaced.review().getId());
        withholdEveryPractice(replaced, "REPLACED");
        jdbcTemplate.update(
                "UPDATE review SET status='PARTIAL', stop_reason='REPLACED', completed_at=now() WHERE id=?",
                replaced.review().getId());
        var first = admissions.pending(
                scenario, replaced.review().getOrderedAt().plusSeconds(60), scenarioAccountId, version);
        var second = admissions.pending(
                scenario, replaced.review().getOrderedAt().plusSeconds(120), scenarioAccountId, version);

        endUnmeasured(first);
        assertThat(followUps(version))
                .as("the second review can still measure it")
                .isEmpty();
        endUnmeasured(second);

        assertThat(followUps(version)).hasSize(1);
    }

    /** An occasion of the version that still waits starts a review that ends later, so that review decides. */
    @Test
    void shouldLeaveTheFollowUpToTheReviewOfAnOccasionOfTheVersionThatStillWaits() {
        String version = "item-version-" + UUID.randomUUID();
        UUID occasion = occasionAt(version);
        var owing = eventReviewOwing(version, occasion);
        // A new comment changed a source but not the version, so its occasion waits in the item's window.
        itemEvents.record(new ItemEventInput(
                scenario.workspace().getId(),
                scenario.item().getId(),
                new ItemEventName(scenario.item().getKind().value() + ".commented"),
                version,
                null,
                Instant.now(),
                FoundBy.WEBHOOK,
                null,
                null,
                "{\"retained\":\"the comment's record\"}",
                null,
                null));

        close(owing);

        assertThat(followUps(version)).isEmpty();
    }

    /** An event review that fails on its own handed nothing over, so its failure owes no follow-up. */
    @Test
    void shouldAskForNoFollowUpWhenAnEventReviewThatTookNothingOverFails() {
        String version = "item-version-" + UUID.randomUUID();
        UUID occasion = occasionAt(version);
        var failed = admissions.pending(scenario, Instant.now(), scenarioAccountId, version);
        jdbcTemplate.update(
                "UPDATE review SET origin='EVENT', requested_by_id=NULL, event_id=? WHERE id=?",
                occasion,
                failed.review().getId());

        endWith(failed, ReviewStatus.FAILED, ReviewStopReason.PREPARATION_FAILED);

        assertThat(followUps(version)).isEmpty();
        assertThat(memberRows.lastWithheld(
                        scenario.workspace().getId(), scenario.item().getId(), ReviewWithholdings.CARRIED))
                .extracting(ReviewItemRepository.OwedPractice::getPracticeId)
                .doesNotContain(scenario.practice().getId());
    }

    private void endWith(ReviewAdmissionData.Pending pending, ReviewStatus status, ReviewStopReason reason) {
        settle(pending);
        service.complete(
                scenario.workspace().getId(),
                pending.review().getId(),
                new ReviewCompletion(
                        status, reason, Instant.now(), pending.review().getOrderedAt()));
    }

    /** Ends the review at its deadline, so that every practice it did not measure is withheld as {@code NOT_RUN}. */
    private void endUnmeasured(ReviewAdmissionData.Pending pending) {
        settle(pending);
        service.complete(
                scenario.workspace().getId(),
                pending.review().getId(),
                new ReviewCompletion(
                        ReviewStatus.PARTIAL,
                        ReviewStopReason.DEADLINE,
                        Instant.now(),
                        pending.review().getOrderedAt()));
    }

    private void withholdEveryPractice(ReviewAdmissionData.Pending pending, String reason) {
        long workspace = scenario.workspace().getId();
        jdbcTemplate.update(
                "UPDATE review_practice SET status='WITHHELD', reason=? WHERE workspace_id=? AND review_id=?",
                reason,
                workspace,
                pending.review().getId());
        jdbcTemplate.update(
                "UPDATE review_item SET state='WITHHELD', reason=?, job_id=NULL WHERE workspace_id=? AND review_id=?",
                reason,
                workspace,
                pending.review().getId());
    }

    /** An occasion at {@code version} whose review started, so it no longer waits. */
    private UUID occasionAt(String version) {
        doReturn(new ProductItemQuery.CurrentWorkVersion.Known(version))
                .when(productItems)
                .currentWorkVersion(
                        scenario.workspace().getId(), scenario.item().getId());
        return started(itemEvents.record(new ItemEventInput(
                scenario.workspace().getId(),
                scenario.item().getId(),
                new ItemEventName(scenario.item().getKind().value() + ".opened"),
                version,
                null,
                Instant.now(),
                FoundBy.WEBHOOK,
                null,
                null,
                "{\"retained\":\"the occasion's own record\"}",
                null,
                null)));
    }

    private UUID started(UUID occasion) {
        PostgreSQLTestContainer.ownerJdbc()
                .update(
                        "UPDATE review_occasion SET state='STARTED', decided_at=now() WHERE workspace_id=? AND id=?",
                        scenario.workspace().getId(),
                        occasion);
        return occasion;
    }

    /** An event review at {@code version} that owes one practice it never ran. */
    private ReviewAdmissionData.Pending eventReviewOwing(String version, UUID occasion) {
        var pending = admissions.pending(scenario, Instant.now(), scenarioAccountId, version);
        jdbcTemplate.update(
                "UPDATE review SET origin='EVENT', requested_by_id=NULL, event_id=? WHERE id=?",
                occasion,
                pending.review().getId());
        admissions.withheld(pending, ReviewStopReason.NOT_RUN.name());
        return pending;
    }

    private void close(ReviewAdmissionData.Pending pending) {
        admit(pending, CheckOutcome.MET);
        settle(pending);
        service.complete(
                scenario.workspace().getId(),
                pending.review().getId(),
                new ReviewCompletion(
                        ReviewStatus.COMPLETE,
                        null,
                        Instant.now(),
                        pending.review().getOrderedAt()));
    }

    private List<@Nullable UUID> followUps(String version) {
        return jdbcTemplate.queryForList(
                "SELECT id FROM item_event WHERE workspace_id=? AND item_id=? AND name=? AND item_version=?",
                UUID.class,
                scenario.workspace().getId(),
                scenario.item().getId(),
                ItemEventName.carried(scenario.item().getKind()).value(),
                version);
    }

    /**
     * A practice that Hephaestus withheld on purpose names why the review is Partial: the work changed
     * or the review settings changed for every such practice, or the review was not ready, also for a mix of reasons.
     * None is a runtime that fell short. A practice that a run or admission withheld for a fault keeps the general
     * reason.
     */
    @ParameterizedTest
    @CsvSource({
        "REPLACED, REPLACED",
        "SOURCES_MOVED, SOURCES_MOVED",
        "REPLACED;SOURCES_MOVED, SOURCES_MOVED",
        "LINKED_WORK_NOT_ACCESSIBLE, EXECUTION_INCOMPLETE",
        "LINKED_WORK_NOT_ACCESSIBLE;CHECKS_PENDING, EXECUTION_INCOMPLETE",
        "NOT_RUN, EXECUTION_INCOMPLETE",
        "NOT_RUN;REPLACED, EXECUTION_INCOMPLETE",
        "CHECKS_PENDING, READINESS_REFUSED",
        "READINESS_REFUSED, READINESS_REFUSED",
        "REPLACED;CHECKS_PENDING, READINESS_REFUSED",
        "ROLE_UNAVAILABLE;READINESS_REFUSED, READINESS_REFUSED",
        "STALE_ROLLOUT_REVISION, STALE_ROLLOUT_REVISION",
        "WORKSPACE_INACTIVE, READINESS_REFUSED",
        "STALE_ROLLOUT_REVISION;WORKSPACE_INACTIVE, READINESS_REFUSED",
        "EXECUTION_FAILED, EXECUTION_INCOMPLETE",
        "EXECUTION_FAILED;ROLE_UNAVAILABLE, EXECUTION_INCOMPLETE",
        "COPY_AUTHORITY_UNAVAILABLE, EXECUTION_INCOMPLETE"
    })
    void shouldCloseTheReviewWithTheReasonItsWithheldPracticeCarries(String withheld, ReviewStopReason expected) {
        var pending = admissions.pending(scenario, Instant.now(), scenarioAccountId);
        for (var reason : withheld.split(";", -1)) admissions.withheld(pending, reason);
        admit(pending, CheckOutcome.MET);
        settle(pending);

        service.complete(
                scenario.workspace().getId(),
                pending.review().getId(),
                new ReviewCompletion(
                        ReviewStatus.COMPLETE,
                        null,
                        Instant.now(),
                        pending.review().getOrderedAt()));

        var review = reviews.findByIdAndWorkspaceId(
                        pending.review().getId(), scenario.workspace().getId())
                .orElseThrow();
        assertThat(review.getStatus()).isEqualTo(ReviewStatus.PARTIAL);
        assertThat(review.getStopReason()).isEqualTo(expected);
    }

    @Test
    void shouldStoreEveryReviewStopReason() {
        var pending = admissions.pending(scenario, Instant.now(), scenarioAccountId);
        for (var reason : ReviewStopReason.values()) {
            assertThat(jdbcTemplate.update(
                            "UPDATE review SET status='PARTIAL', stop_reason=?, completed_at=now() WHERE id=? AND workspace_id=?",
                            reason.name(),
                            pending.review().getId(),
                            scenario.workspace().getId()))
                    .isOne();
        }
    }

    private void settle(ReviewAdmissionData.Pending pending) {
        when(runtime.activeJobIds(scenario.workspace().getId(), pending.review().getId()))
                .thenReturn(Set.of());
    }

    @ParameterizedTest
    @EnumSource(Membership.WorkspaceRole.class)
    void shouldReportTheServerReviewDetailsPermissionForTheEffectiveWorkspaceRole(Membership.WorkspaceRole role) {
        long workspaceId = scenario.workspace().getId();
        // The person can open this work, so only the role decides.
        var mirrored = lookups.mirror(scenario.workspace(), IdentityProviderType.GITHUB, true);
        lookups.register(scenario.workspace(), mirrored);
        var url = mirrored.url();
        // An owner role is always a person's decision (ck_membership_owner_role_source).
        assertThat(jdbc.sql("UPDATE membership SET role=:role, role_source=CASE WHEN :role='OWNER' THEN 'PERSON'"
                                + " ELSE role_source END WHERE workspace_id=:ws AND account_id=:account")
                        .param("role", role.name())
                        .param("ws", workspaceId)
                        .param("account", scenarioAccountId)
                        .update())
                .isOne();
        var root = "/workspaces/" + scenario.workspace().getWorkspaceSlug();
        var bearer = ReviewIntegrationData.memberToken(scenario);
        boolean canInspect = role != Membership.WorkspaceRole.MEMBER;
        http.get()
                .uri(b -> b.path(root + "/practices/review-context")
                        .queryParam("url", url)
                        .build())
                .headers(h -> h.setBearerAuth(bearer))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.canInspectReviewDetails")
                .isEqualTo(canInspect);
        var response = http.get()
                .uri(root + "/practices/reviews")
                .headers(h -> h.setBearerAuth(bearer))
                .exchange();
        response.expectStatus().isEqualTo(canInspect ? 200 : 403).expectBody(Void.class);
    }
}
