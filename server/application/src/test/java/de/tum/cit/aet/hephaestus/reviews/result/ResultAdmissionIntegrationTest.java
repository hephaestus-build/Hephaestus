package de.tum.cit.aet.hephaestus.reviews.result;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anySet;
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

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonCopyIdentity;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.agentruns.spi.HistoryCustody;
import de.tum.cit.aet.hephaestus.agentruns.spi.ModelKind;
import de.tum.cit.aet.hephaestus.connections.provider.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.mentor.handler.CompositionRecords;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackMode;
import de.tum.cit.aet.hephaestus.practices.practice.PracticeRepository;
import de.tum.cit.aet.hephaestus.practices.practice.PracticeState;
import de.tum.cit.aet.hephaestus.practices.version.DefinitionTestFixtures;
import de.tum.cit.aet.hephaestus.practices.version.PracticeDefinition;
import de.tum.cit.aet.hephaestus.practices.version.PracticeVersionService;
import de.tum.cit.aet.hephaestus.reviews.job.RuntimeJobTestData;
import de.tum.cit.aet.hephaestus.reviews.model.ProblemLineage;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.review.AbstractResultAdmissionIntegrationTest;
import de.tum.cit.aet.hephaestus.reviews.review.ProductItemQuery;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewAdmissionData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewItemCopiedIdentityRepository;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewItemCustody;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewItemRepository;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewPracticeRepository;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRepository;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRequestRejected;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewSummaryQueryService;
import de.tum.cit.aet.hephaestus.reviews.review.TeamReviewRows;
import de.tum.cit.aet.hephaestus.reviews.review.model.ReviewItem;
import de.tum.cit.aet.hephaestus.reviews.review.model.ReviewPractice;
import de.tum.cit.aet.hephaestus.reviews.review.report.ProblemComparison;
import de.tum.cit.aet.hephaestus.reviews.review.report.TrialReport;
import de.tum.cit.aet.hephaestus.reviews.spi.AdmissionReceipt;
import de.tum.cit.aet.hephaestus.reviews.spi.AdmittedResultQuery;
import de.tum.cit.aet.hephaestus.reviews.spi.AdmittedResultSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.BoundModelSlot;
import de.tum.cit.aet.hephaestus.reviews.spi.CandidateRefusal;
import de.tum.cit.aet.hephaestus.reviews.spi.CapturedTextProbe;
import de.tum.cit.aet.hephaestus.reviews.spi.CitationProof;
import de.tum.cit.aet.hephaestus.reviews.spi.CitationVerificationStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.EndedVersionAssignments;
import de.tum.cit.aet.hephaestus.reviews.spi.EvidenceCitation;
import de.tum.cit.aet.hephaestus.reviews.spi.FrozenModel;
import de.tum.cit.aet.hephaestus.reviews.spi.ProblemBaselineState;
import de.tum.cit.aet.hephaestus.reviews.spi.ProblemCandidate;
import de.tum.cit.aet.hephaestus.reviews.spi.ProcessingStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.PublicReviewTimes;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultCandidate;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultEndReason;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultMarkKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultStore;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentId;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentQuery;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentStore;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewCaptureDecision;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewCompleted;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewCompletion;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewFreshness;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewItemState;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewJobSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewJobStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewMethod;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewPracticeStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewRequest;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewRuntimeSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewService;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStopReason;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewWithholdings;
import de.tum.cit.aet.hephaestus.reviews.spi.Severity;
import de.tum.cit.aet.hephaestus.reviews.spi.WithheldItem;
import de.tum.cit.aet.hephaestus.reviews.step.ReviewStepFixtures;
import de.tum.cit.aet.hephaestus.testconfig.ItemFixtures;
import de.tum.cit.aet.hephaestus.testconfig.MeetingTransactions;
import de.tum.cit.aet.hephaestus.testconfig.MeetingTransactions.Tx;
import de.tum.cit.aet.hephaestus.testconfig.OccasionHistory;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.SharedEventRecorder;
import de.tum.cit.aet.hephaestus.work.api.ItemEventOffered;
import de.tum.cit.aet.hephaestus.work.api.ItemEventRecorded;
import de.tum.cit.aet.hephaestus.work.api.ItemEventService;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.evidence.SourceKind;
import de.tum.cit.aet.hephaestus.work.itemevent.ItemEventLedgerProperties;
import de.tum.cit.aet.hephaestus.work.itemevent.ItemEventRepository;
import de.tum.cit.aet.hephaestus.work.spi.FoundBy;
import de.tum.cit.aet.hephaestus.work.spi.ItemEventInput;
import de.tum.cit.aet.hephaestus.work.spi.ItemEventName;
import de.tum.cit.aet.hephaestus.work.spi.ItemEventState;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemRegistration;
import de.tum.cit.aet.hephaestus.work.spi.ItemVersion;
import de.tum.cit.aet.hephaestus.work.spi.ReviewRequestReason;
import de.tum.cit.aet.hephaestus.workspaces.Membership;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;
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
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.JsonNodeFactory;

class ResultAdmissionIntegrationTest extends AbstractResultAdmissionIntegrationTest {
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
    PlatformTransactionManager transactions;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    JdbcTemplate jdbcTemplate;

    @Autowired
    ReviewIntegrationData data;

    @Autowired
    ReviewAdmissionData admissions;

    @Autowired
    MeetingTransactions meetings;

    @Autowired
    ResultStore store;

    @Autowired
    ProblemLineageRepository lineage;

    @Autowired
    ProblemStandings standings;

    @Autowired
    ProblemComparison comparison;

    @Autowired
    ResultRepository results;

    @Autowired
    ResultCurrentness currentness;

    @Autowired
    ReviewFreshness reviewFreshness;

    @Autowired
    PracticeRepository practices;

    @Autowired
    AdmittedResultQuery proof;

    @Autowired
    ReviewRepository reviews;

    @Autowired
    ReviewService service;

    @Autowired
    ReviewAssignmentStore assignments;

    @Autowired
    EndedVersionAssignments endedVersions;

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
    CompositionRecords compositionRecords;

    @Autowired
    PublicReviewTimes publicReviewTimes;

    @Autowired
    ReviewAssignmentQuery executable;

    @Autowired
    PracticeVersionService practiceVersions;

    ReviewIntegrationData.Scenario scenario;

    long scenarioAccountId;

    @BeforeEach
    void setup() {
        databaseTestUtils.cleanDatabase();
        scenario = data.scenario();
        scenarioAccountId = Objects.requireNonNull(scenario.account().getId());
        when(custody.find(anyLong(), anyList()))
                .thenAnswer(call -> new HistoryCustody(true, false, List.of(), List.of(), call.getArgument(1)));
        when(custody.findDuringCapture(anyLong(), any(), any()))
                .thenAnswer(call ->
                        new HistoryCustody(false, true, List.of(), List.of(), List.of(call.<UUID>getArgument(1))));
    }

    void running(ReviewAdmissionData.Pending p, int attempt) {
        admissions.running(p, attempt);
        when(runtime.activeJobIds(p.review().getWorkspaceId(), p.review().getId()))
                .thenReturn(Set.of(p.jobId()));
        when(runtime.unsettledJobIds(p.review().getWorkspaceId(), p.review().getId()))
                .thenReturn(Set.of());
        when(runtime.runtime(p.review().getWorkspaceId(), p.review().getId()))
                .thenReturn(Optional.of(new ReviewRuntimeSnapshot(List.of(new ReviewJobSnapshot(
                        p.jobId(),
                        ReviewJobStatus.RUNNING,
                        attempt,
                        ProcessingStatus.PENDING,
                        Instant.now(),
                        Instant.now(),
                        null,
                        null,
                        "test-trace")))));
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
        long person = data.member(ws).getId();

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
    void shouldExportOnlyOnePersonsResultsAndEraseTheirSharedJournalAndCopyWithoutDeletingOtherAuthors() {
        long ws = scenario.workspace().getId();
        long bob = data.member(ws).getId();
        long clara = data.member(ws).getId();
        var pending = admissions.pending(scenario, Instant.now(), scenarioAccountId);
        for (long person : List.of(bob, clara)) data.freeze(pending.review(), person, scenario.practice());
        running(pending, 1);
        var answers = List.of(scenarioAccountId, bob, clara).stream()
                .map(person -> admissions.candidate(
                        new ReviewAdmissionData.Pending(scenario, pending.review(), pending.jobId(), person),
                        ResultOutcome.MET))
                .toList();
        var review = pending.review().getId();
        var job = pending.jobId();
        store.admit(ws, review, job, 1, answers);
        var bobsResult = results
                .ofAssignment(
                        ws, review, scenario.practice().getId(), scenario.item().getId())
                .stream()
                .filter(r -> Objects.equals(r.getDeveloperId(), bob))
                .findFirst()
                .orElseThrow();
        assertThat(bobsResult.getFacts()).isNotNull();
        var copy = UUID.randomUUID();
        ReviewStepFixtures.store(ws, job, copy);
        jdbc.sql("""
            INSERT INTO review_composition_basis(job_id,workspace_id,admission_attempt,basis_version,basis_digest,
              copy_id,expires_at,copies,tools,payload) VALUES(:job,:ws,1,2,:digest,:copy,
              now()+interval '1 day','[]'::jsonb,'[]'::jsonb,'{"files":{"work":"shared words"}}'::jsonb)
            """)
                .param("job", job)
                .param("ws", ws)
                .param("digest", "b".repeat(64))
                .param("copy", copy)
                .update();
        assertThat(ReviewStepFixtures.withContents(job)).containsExactly(job);
        var scope = new PersonScope(bob, List.of(), List.of());
        var stores = catalogs.stream()
                .flatMap(c -> c.contributors().stream())
                .filter(s -> Set.of("review_person", "result", "review_item", "review_composition_basis", "review_job")
                        .contains(s.store()))
                .sorted(Comparator.comparingInt(PersonDataContributor::getOrder))
                .toList();
        assertThat(stores)
                .extracting(PersonDataContributor::store)
                .containsExactlyInAnyOrder(
                        "review_person", "result", "review_item", "review_composition_basis", "review_job");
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
                if (contributor.store().equals("result")) {
                    assertThat(rows)
                            .singleElement()
                            .satisfies(row -> assertThat(
                                            row.path("person_account_id").asLong())
                                    .isEqualTo(bob));
                }
                assertThat(rows.toString()).doesNotContain("shared words");
                contributor.erase(selection, scope);
            }
        });
        assertThat(ReviewStepFixtures.withContents(job)).isEmpty();
        assertThat(results.findByIdAndWorkspaceId(bobsResult.getId(), ws)).isEmpty();
        assertThat(memberRows.people(ws, review)).containsExactlyInAnyOrder(scenarioAccountId, clara);
        assertThat(jdbc.sql("SELECT count(*) FROM review_composition_basis WHERE workspace_id=:ws AND job_id=:job")
                        .param("ws", ws)
                        .param("job", job)
                        .query(Long.class)
                        .single())
                .isZero();
        assertThat(results.ofAssignment(
                        ws, review, scenario.practice().getId(), scenario.item().getId()))
                .extracting(Result::getDeveloperId)
                .containsExactlyInAnyOrder(scenarioAccountId, clara);
    }

    @Test
    void shouldSaveBothAuthorsOfTwoPracticesOnOneThreadAndReadEachAuthorsOwnAnswers() {
        var kind = new ItemKind("chat.thread");
        var definition = DefinitionTestFixtures.definition(kind, "Discuss the decision", "Explain the decision.", null);
        var thread = data.scenario(kind, definition);
        long ws = thread.workspace().getId();
        long alice = thread.account().getId();
        long bob = data.member(ws).getId();
        var pending = admissions.pending(thread, Instant.now(), alice);
        var review = pending.review().getId();
        var other = practiceVersions.create(
                new PracticeVersionService.NewPractice(ws, "keep-context", kind, definition, null, 0, alice));
        var second = practices.findById(other.getId()).orElseThrow();
        admissions.assigned(pending, second);
        data.freeze(pending.review(), bob, thread.practice());
        running(pending, 1);
        var foreign = admissions.candidate(
                new ReviewAdmissionData.Pending(thread, pending.review(), pending.jobId(), scenarioAccountId),
                ResultOutcome.MET);
        assertThatThrownBy(() -> store.admit(
                        ws,
                        review,
                        pending.jobId(),
                        1,
                        List.of(admissions.candidate(pending, ResultOutcome.MET), foreign)))
                .isInstanceOf(ResponseStatusException.class);
        assertThat(results.ofAssignment(
                        ws, review, thread.practice().getId(), thread.item().getId()))
                .isEmpty();
        for (var practice : List.of(thread.practice(), second)) {
            var subject =
                    new ReviewIntegrationData.Scenario(thread.workspace(), thread.account(), practice, thread.item());
            var answers = List.of(alice, bob).stream()
                    .map(person -> admissions.candidate(
                            new ReviewAdmissionData.Pending(subject, pending.review(), pending.jobId(), person),
                            ResultOutcome.MET))
                    .toList();
            var receipt = store.admit(ws, review, pending.jobId(), 1, answers);
            assertThat(store.admit(ws, review, pending.jobId(), 1, answers)).isEqualTo(receipt);
            assertThat(results.ofAssignment(
                            ws, review, practice.getId(), thread.item().getId()))
                    .extracting(Result::getDeveloperId)
                    .containsExactlyInAnyOrder(alice, bob);
        }
        assertThat(memberRows.multiplePeople(ws, review)).isTrue();
        var enabled = new Long[] {thread.practice().getId(), second.getId()};
        for (long reader : List.of(alice, bob)) {
            assertThat(results.ownItemAnswers(ws, review, thread.item().getId(), reader, enabled))
                    .hasSize(2)
                    .extracting(Result::getDeveloperId)
                    .containsOnly(reader);
        }
    }

    AdmissionReceipt admit(ReviewAdmissionData.Pending p, ResultOutcome outcome) {
        running(p, 1);
        return store.admit(
                p.review().getWorkspaceId(),
                p.review().getId(),
                p.jobId(),
                1,
                List.of(admissions.candidate(p, outcome)));
    }

    @ParameterizedTest
    @ValueSource(strings = {"scm.repository", "scm.file", "slack.thread", "outline.document"})
    void shouldKeepOtherSourceContractsWithoutMaterializingTheirCurrentSource(String kind) {
        var item = itemIndex.upsert(new ItemRegistration(
                scenario.workspace().getId(),
                new ItemKind(kind),
                UUID.randomUUID().getMostSignificantBits() & Long.MAX_VALUE,
                null,
                null));
        doThrow(new AssertionError("Current source materialization is outside this work contract"))
                .when(productItems)
                .pin(item, null);
        new TransactionTemplate(transactions)
                .executeWithoutResult(ignored -> assertThat(currentness.prepareClaim(
                                item.workspaceId(),
                                Result.builder()
                                        .id(UUID.randomUUID())
                                        .workspaceId(item.workspaceId())
                                        .itemId(item.itemId())
                                        .reviewId(UUID.randomUUID())
                                        .practiceId(scenario.practice().getId())
                                        .build(),
                                Instant.now()))
                        .isNull());
    }

    /**
     * #5527 row 7: a seal of team work that no team AI rule permits withholds every candidate with the team reason and
     * writes no result. By default no workspace is listed, so the server's own check refuses a team audience review.
     */
    @Test
    void shouldWithholdEveryCandidateOfTeamWorkThatNoTeamAiRulePermitsAndWriteNoResult() {
        var pending = admissions.pending(scenario, Instant.now(), scenarioAccountId);
        teamAudience(pending);

        var receipt = admit(pending, ResultOutcome.NOT_MET);

        assertThat(receipt.resultIds()).isEmpty();
        assertThat(receipt.withheldItems())
                .singleElement()
                .satisfies(withheld ->
                        assertThat(withheld.reason()).isEqualTo(ReviewStopReason.TEAM_AI_NOT_PERMITTED.name()));
        assertThat(memberStateAndReason(pending)).isEqualTo("WITHHELD TEAM_AI_NOT_PERMITTED");
        assertThat(resultsOf(pending)).isZero();
    }

    /** #5527 row 10: the same seal of a personal review admits its result: the team AI rule answers for team work only. */
    @Test
    void shouldAdmitAPersonalReviewsCandidateWhateverTheTeamAiRuleSays() {
        var pending = admissions.pending(scenario, Instant.now(), scenarioAccountId);

        assertThat(admit(pending, ResultOutcome.NOT_MET).resultIds()).hasSize(1);
        assertThat(resultsOf(pending)).isOne();
    }

    /** Makes the pending review a team audience review: team work that the default team AI rule refuses. */
    private void teamAudience(ReviewAdmissionData.Pending pending) {
        var team = UUID.randomUUID();
        jdbc.sql("INSERT INTO project_team(id, workspace_id, name, created_at) VALUES (:id, :ws, 'Cups', now())")
                .param("id", team)
                .param("ws", pending.review().getWorkspaceId())
                .update();
        new TeamReviewRows(jdbc).readBy(pending.review().getId(), team);
    }

    private String memberStateAndReason(ReviewAdmissionData.Pending pending) {
        return jdbc.sql("SELECT state || ' ' || COALESCE(reason, '') FROM review_item"
                        + " WHERE workspace_id=:ws AND review_id=:review")
                .param("ws", pending.review().getWorkspaceId())
                .param("review", pending.review().getId())
                .query(String.class)
                .single();
    }

    private int resultsOf(ReviewAdmissionData.Pending pending) {
        return jdbc.sql("SELECT COUNT(*) FROM result WHERE workspace_id=:ws AND review_id=:review")
                .param("ws", pending.review().getWorkspaceId())
                .param("review", pending.review().getId())
                .query(Integer.class)
                .single();
    }

    @Test
    void shouldRefuseCurrentnessForAnItemInAnotherWorkspaceWithoutChangingEitherClaim() {
        var at = Instant.now();
        var current = data.result(scenario, ResultOutcome.MET, at);
        var other = data.scenario();
        var untouched = data.result(other, ResultOutcome.MET, at);
        assertThatThrownBy(() -> new TransactionTemplate(transactions)
                        .executeWithoutResult(ignored ->
                                currentness.prepareClaim(other.workspace().getId(), current, Instant.now())))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(results.findById(current.getId()).orElseThrow().getEndedAt()).isNull();
        assertThat(results.findById(untouched.getId()).orElseThrow().getEndedAt())
                .isNull();
    }

    @Test
    void recordsOneResultAndAllocatedChildProofForItsAttemptAndLaterOnes() {
        var pending = admissions.pending(scenario, Instant.now(), scenarioAccountId);
        var receipt = admit(pending, ResultOutcome.NOT_MET);
        assertThat(receipt.resultIds()).hasSize(1);
        var snapshots = proof.forAttempt(
                pending.review().getWorkspaceId(), pending.review().getId(), pending.jobId(), 1);
        assertThat(snapshots).hasSize(1);
        assertThat(snapshots.getFirst().id()).isEqualTo(receipt.resultIds().getFirst());
        assertThat(snapshots.getFirst().problems()).hasSize(1);
        assertThat(snapshots.getFirst().problems().getFirst().id()).isNotNull();
        assertThat(proof.forAttempt(
                        pending.review().getWorkspaceId(), pending.review().getId(), pending.jobId(), 2))
                .as("a later attempt goes on with what an earlier one saved")
                .isEqualTo(snapshots);
        assertThat(proof.forAttempt(
                        pending.review().getWorkspaceId(), pending.review().getId(), pending.jobId(), 0))
                .isEmpty();
        assertThat(proof.forAttempt(
                        pending.review().getWorkspaceId(), pending.review().getId(), UUID.randomUUID(), 1))
                .isEmpty();
        assertThat(proof.forAttempt(
                        pending.review().getWorkspaceId() + 1, pending.review().getId(), pending.jobId(), 1))
                .isEmpty();
    }

    @Test
    void shouldLeaveTheAssignmentToTheCurrentAttemptWhenAnEarlierAnswerArrives() {
        var pending = admissions.pending(scenario, Instant.now(), scenarioAccountId);
        long ws = pending.review().getWorkspaceId();
        UUID review = pending.review().getId();
        running(pending, 1);
        var late = admissions.candidate(pending, ResultOutcome.NOT_MET);
        running(pending, 2);
        var before = memberStateAndReason(pending);

        assertThatThrownBy(() -> store.admit(ws, review, pending.jobId(), 1, List.of(late)))
                .isInstanceOf(ResponseStatusException.class);
        assertThat(memberStateAndReason(pending)).isEqualTo(before);
        assertThat(resultsOf(pending)).isZero();
        var current =
                store.admit(ws, review, pending.jobId(), 2, List.of(admissions.candidate(pending, ResultOutcome.MET)));
        assertThat(current.resultIds()).hasSize(1);
        assertThat(proof.forAttempt(ws, review, pending.jobId(), 1)).isEmpty();
        assertThat(proof.forAttempt(ws, review, pending.jobId(), 2))
                .extracting(row -> row.id())
                .containsExactlyElementsOf(current.resultIds());
    }

    @Test
    void sameBodyReturnsSameIdsAndDifferentBodyIsConflict() {
        var pending = admissions.pending(scenario, Instant.now(), scenarioAccountId);
        var first = admit(pending, ResultOutcome.NOT_MET);
        var repeated = admit(pending, ResultOutcome.NOT_MET);
        assertThat(repeated).isEqualTo(first);
        assertThatThrownBy(() -> admit(pending, ResultOutcome.MET)).isInstanceOf(ResponseStatusException.class);
        assertThat(results.findByWorkspaceIdAndReviewIdOrderByRecordedAtAscIdAsc(
                        pending.review().getWorkspaceId(), pending.review().getId()))
                .hasSize(1);
    }

    @Test
    void olderLateAdmissionIsEndedOutrankedWithoutReplacingTheNewerClaim() {
        var older = admissions.pending(scenario, Instant.now().minusSeconds(120), scenarioAccountId);
        var newer = admissions.pending(scenario, Instant.now(), scenarioAccountId);
        var current = admit(newer, ResultOutcome.MET).resultIds().getFirst();
        var late = admit(older, ResultOutcome.NOT_MET).resultIds().getFirst();
        assertThat(results.findByIdAndWorkspaceId(late, scenario.workspace().getId())
                        .orElseThrow()
                        .getEndReason())
                .isEqualTo(ResultEndReason.OUTRANKED);
        assertThat(results.findCurrentClaim(
                                scenario.workspace().getId(),
                                scenario.practice().getId(),
                                scenario.item().getId(),
                                scenarioAccountId,
                                null)
                        .orElseThrow()
                        .getId())
                .isEqualTo(current);
    }

    /** Seals a new review of the scenario's item at {@code version}, ordered {@code minutesAgo}, as {@code shaped}. */
    private UUID sealed(
            String version,
            int minutesAgo,
            ResultOutcome outcome,
            UnaryOperator<ResultCandidate> shaped,
            CapturedTextProbe probe) {
        return sealed(null, version, minutesAgo, outcome, shaped, probe);
    }

    /** A result of a review that {@code setup} started, or no setup when it is null. */
    private UUID sealed(
            @Nullable UUID setup,
            String version,
            int minutesAgo,
            ResultOutcome outcome,
            UnaryOperator<ResultCandidate> shaped,
            CapturedTextProbe probe) {
        var pending = admissions.pending(
                scenario,
                Instant.now().minus(Duration.ofMinutes(minutesAgo)),
                scenarioAccountId,
                version,
                ReviewOrigin.REQUEST,
                setup);
        running(pending, 1);
        var candidate = shaped.apply(admissions.candidate(pending, outcome));
        return store.admit(
                        pending.review().getWorkspaceId(),
                        pending.review().getId(),
                        pending.jobId(),
                        1,
                        List.of(candidate),
                        probe)
                .resultIds()
                .getFirst();
    }

    private UUID sealed(String version, int minutesAgo, ResultOutcome outcome, CapturedTextProbe probe) {
        return sealed(version, minutesAgo, outcome, UnaryOperator.identity(), probe);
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

    /** {@link #sealed(String, int, ResultOutcome, UnaryOperator, CapturedTextProbe)}, measured with {@code method}. */
    private UUID sealedWith(
            OtherMethod method,
            String version,
            int minutesAgo,
            ResultOutcome outcome,
            UnaryOperator<ResultCandidate> shaped,
            CapturedTextProbe probe) {
        return sealed(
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
                    return shaped.apply(candidate);
                },
                probe);
    }

    private UUID problemOf(UUID result) {
        return jdbc.sql("SELECT id FROM problem WHERE result_id = :result")
                .param("result", result)
                .query(UUID.class)
                .single();
    }

    private Map<ProblemBaselineState, Long> lineageOf(UUID result) {
        return lineage.findByWorkspaceIdAndResultId(scenario.workspace().getId(), result).stream()
                .collect(Collectors.groupingBy(ProblemLineage::getComparison, Collectors.counting()));
    }

    private static ResultCandidate withProblems(ResultCandidate c, UnaryOperator<ProblemCandidate> change) {
        return new ResultCandidate(
                c.practiceId(),
                c.practiceVersionId(),
                c.itemId(),
                c.itemVersion(),
                c.developerId(),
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

    /** The candidate of a review that did not read the work whole. */
    @Test
    void shouldCompareNoProblemWithAResultOfATeamReview() {
        var ofTeam = sealed("v1", 30, ResultOutcome.NOT_MET, CapturedTextProbe.NONE);
        var rows = new TeamReviewRows(jdbc);
        rows.readBy(
                results.findById(ofTeam).orElseThrow().getReviewId(),
                rows.team(scenario.workspace().getId(), scenarioAccountId));

        var later = sealed(
                "v2",
                20,
                ResultOutcome.NOT_MET,
                c -> withProblems(c, p -> problem(p, p.explanation(), "commit-2")),
                CapturedTextProbe.NONE);

        assertThat(lineageOf(later))
                .as("a review of no team compares with no team review's result (ADR 0167 decision 3)")
                .isEmpty();
    }

    @Test
    void shouldKeepProblemHistoryAcrossADeliveryEditAndEndItWhenCriteriaChange() {
        var first = sealed("v1", 30, ResultOutcome.NOT_MET, CapturedTextProbe.NONE);
        var practice = scenario.practice();
        var definition = practiceVersions.definitionOf(practice.getCurrentVersion());
        practiceVersions.append(practice, DefinitionTestFixtures.withLineNotes(definition, false), scenarioAccountId);
        var next = sealed("v2", 20, ResultOutcome.NOT_MET, CapturedTextProbe.NONE);
        long workspaceId = scenario.workspace().getId();
        var comparison = lineage.findByWorkspaceIdAndResultId(workspaceId, next).getFirst();
        assertThat(comparison.getPriorResultId()).isEqualTo(first);
        UUID priorProblemId = Objects.requireNonNull(comparison.getPriorProblemId());
        var cited = List.of(priorProblemId);
        assertThat(standings.findStanding(workspaceId, cited))
                .singleElement()
                .satisfies(standing -> assertThat(standing.getUnchained()).isFalse());

        practiceVersions.append(
                practice,
                DefinitionTestFixtures.withCriteria(definition, "Show the expected result."),
                scenarioAccountId);
        var changed = sealed("v3", 10, ResultOutcome.NOT_MET, CapturedTextProbe.NONE);
        assertThat(lineageOf(changed)).isEmpty();
        assertThat(standings.findStanding(workspaceId, cited))
                .singleElement()
                .satisfies(standing -> assertThat(standing.getUnchained()).isTrue());
    }

    @ParameterizedTest
    @EnumSource(OtherMethod.class)
    void shouldKeepProblemHistoryAcrossMethods(OtherMethod method) {
        long workspaceId = scenario.workspace().getId();
        var first = sealed("v1", 40, ResultOutcome.NOT_MET, CapturedTextProbe.NONE);
        var cited = List.of(problemOf(first));

        var again =
                sealedWith(method, "v2", 30, ResultOutcome.NOT_MET, UnaryOperator.identity(), CapturedTextProbe.NONE);
        assertThat(lineage.findByWorkspaceIdAndResultId(workspaceId, again))
                .singleElement()
                .satisfies(row -> {
                    assertThat(row.getComparison()).isEqualTo(ProblemBaselineState.UNCHANGED);
                    assertThat(row.getPriorResultId()).isEqualTo(first);
                });
        assertStanding(cited, again, "UNCHANGED", false);

        var gone = sealedWith(method, "v3", 20, ResultOutcome.MET, UnaryOperator.identity(), GONE);
        assertThat(lineageOf(gone)).containsExactlyEntriesOf(Map.of(ProblemBaselineState.ABSENT, 1L));
        assertStanding(cited, gone, "ABSENT", false);

        var back = sealed("v4", 10, ResultOutcome.NOT_MET, CapturedTextProbe.NONE);
        assertStanding(cited, back, "NEW", false);
    }

    /** Another model that finds nothing repairs nothing: the proof is the one that the same model needs. */
    @ParameterizedTest
    @EnumSource(OtherMethod.class)
    void shouldNotRecordAProblemNoLongerPresentWithoutCompleteProofAcrossMethods(OtherMethod method) {
        sealed("a1", 60, ResultOutcome.NOT_MET, CapturedTextProbe.NONE);
        assertThat(lineageOf(sealedWith(
                        method,
                        "a2",
                        55,
                        ResultOutcome.MET,
                        UnaryOperator.identity(),
                        quoted -> CapturedTextProbe.Presence.PRESENT)))
                .as("the quoted text is still there")
                .isEmpty();
        sealed("b1", 50, ResultOutcome.NOT_MET, CapturedTextProbe.NONE);
        assertThat(lineageOf(sealedWith(
                        method, "b2", 45, ResultOutcome.MET, UnaryOperator.identity(), CapturedTextProbe.NONE)))
                .as("the capture cannot say whether the quoted text is there")
                .isEmpty();
        practiceVersions.append(
                scenario.practice(),
                DefinitionTestFixtures.withCriteria(
                        practiceVersions.definitionOf(scenario.practice().getCurrentVersion()),
                        "Show the expected result."),
                scenarioAccountId);
        sealed("d1", 30, ResultOutcome.NOT_MET, CapturedTextProbe.NONE);
        practiceVersions.append(
                scenario.practice(),
                DefinitionTestFixtures.withCriteria(
                        practiceVersions.definitionOf(scenario.practice().getCurrentVersion()),
                        "Show the expected result and its unit."),
                scenarioAccountId);
        assertThat(lineageOf(sealedWith(method, "d2", 25, ResultOutcome.MET, UnaryOperator.identity(), GONE)))
                .as("the practice expects something else now")
                .isEmpty();
    }

    private void assertStanding(List<UUID> problem, UUID result, String comparison, boolean unchained) {
        assertThat(standings.findStanding(scenario.workspace().getId(), problem))
                .singleElement()
                .satisfies(standing -> {
                    assertThat(standing.getResultId()).isEqualTo(result);
                    assertThat(standing.getComparison()).isEqualTo(comparison);
                    assertThat(standing.getUnchained()).isEqualTo(unchained);
                });
    }

    /**
     * Releases before the comparison across methods wrote no lineage row between results of two methods. A problem that
     * one model proved gone and another model found again had no standing then, and it has none now.
     */
    @ParameterizedTest
    @EnumSource(OtherMethod.class)
    void shouldReadNoStandingFromStoredResultsOfTwoMethodsThatNoRowLinks(OtherMethod method) {
        long workspaceId = scenario.workspace().getId();
        var first = sealed("v1", 40, ResultOutcome.NOT_MET, CapturedTextProbe.NONE);
        var gone = sealed("v2", 30, ResultOutcome.MET, GONE);
        assertThat(standings.findStanding(workspaceId, List.of(problemOf(first))))
                .singleElement()
                .satisfies(standing -> assertThat(standing.getUnchained()).isFalse());
        var again =
                sealedWith(method, "v3", 20, ResultOutcome.NOT_MET, UnaryOperator.identity(), CapturedTextProbe.NONE);
        unlink(again);

        assertThat(standings.findStanding(workspaceId, List.of(problemOf(first))))
                .singleElement()
                .satisfies(standing -> {
                    assertThat(standing.getResultId()).isEqualTo(gone);
                    assertThat(standing.getComparison()).isEqualTo("ABSENT");
                    assertThat(standing.getUnchained()).isTrue();
                });
    }

    /** The other method's row can name a result that is older than the cited one: it says nothing about that one. */
    @Test
    void shouldReadNoStandingFromAStoredRowThatNamesAResultOlderThanTheCitedOne() {
        long workspaceId = scenario.workspace().getId();
        var before = sealedWith(
                OtherMethod.MODEL, "v1", 50, ResultOutcome.NOT_MET, UnaryOperator.identity(), CapturedTextProbe.NONE);
        sealed("v2", 40, ResultOutcome.NOT_MET, CapturedTextProbe.NONE);
        var cited = sealed("v3", 30, ResultOutcome.NOT_MET, CapturedTextProbe.NONE);
        var later = sealedWith(OtherMethod.MODEL, "v4", 20, ResultOutcome.MET, UnaryOperator.identity(), GONE);
        unlink(later);
        jdbc.sql("""
                INSERT INTO problem_lineage(id, workspace_id, result_id, prior_result_id, prior_problem_id, comparison,
                  recorded_at)
                VALUES (gen_random_uuid(), :ws, :later, :before, :problem, 'ABSENT', now())
                """)
                .param("ws", workspaceId)
                .param("later", later)
                .param("before", before)
                .param("problem", problemOf(before))
                .update();

        assertThat(standings.findStanding(workspaceId, List.of(problemOf(cited))))
                .singleElement()
                .satisfies(standing -> {
                    assertThat(standing.getResultId()).isEqualTo(later);
                    assertThat(standing.getUnchained()).isTrue();
                });
    }

    /** The marked result breaks no chain itself, so the row that names it must not hide that two methods meet there. */
    @Test
    void shouldReadNoStandingFromAStoredRowThatNamesAResultMarkedIncorrect() {
        long workspaceId = scenario.workspace().getId();
        sealed("v1", 50, ResultOutcome.NOT_MET, CapturedTextProbe.NONE);
        var cited = sealed("v2", 40, ResultOutcome.NOT_MET, CapturedTextProbe.NONE);
        var other = sealedWith(
                OtherMethod.MODEL, "v3", 30, ResultOutcome.NOT_MET, UnaryOperator.identity(), CapturedTextProbe.NONE);
        unlink(other);
        var gone = sealedWith(OtherMethod.MODEL, "v4", 20, ResultOutcome.MET, UnaryOperator.identity(), GONE);
        assertStanding(List.of(problemOf(cited)), gone, "ABSENT", true);

        store.mark(workspaceId, other, ResultMarkKind.INCORRECT, scenarioAccountId, "Wrong");

        assertStanding(List.of(problemOf(cited)), gone, "ABSENT", true);
    }

    /** The first new review compares with the newest stored result only: what an earlier model found stays unknown. */
    @Test
    void shouldLinkANewResultOnlyToTheNewestStoredResult() {
        var oldest = sealed("v1", 40, ResultOutcome.NOT_MET, CapturedTextProbe.NONE);
        sealed("v2", 35, ResultOutcome.NOT_MET, CapturedTextProbe.NONE);
        var newest = sealedWith(
                OtherMethod.MODEL, "v3", 30, ResultOutcome.NOT_MET, UnaryOperator.identity(), CapturedTextProbe.NONE);
        unlink(newest);

        var now = sealedWith(
                OtherMethod.ENGINE, "v4", 20, ResultOutcome.NOT_MET, UnaryOperator.identity(), CapturedTextProbe.NONE);

        assertStanding(List.of(problemOf(oldest)), now, "UNCHANGED", true);
        assertStanding(List.of(problemOf(newest)), now, "UNCHANGED", false);
    }

    /** A row does not speak for a problem of other criteria, so the text of that problem can stay. */
    @Test
    void shouldRecordAProblemNoLongerPresentWhileATextQuotedUnderOtherCriteriaIsStillThere() {
        sealed("v0", 50, ResultOutcome.NOT_MET, CapturedTextProbe.NONE);
        var before = sealed("v1", 40, ResultOutcome.NOT_MET, CapturedTextProbe.NONE);
        practiceVersions.append(
                scenario.practice(),
                DefinitionTestFixtures.withCriteria(
                        practiceVersions.definitionOf(scenario.practice().getCurrentVersion()),
                        "Show the expected result."),
                scenarioAccountId);
        sealed(
                "v2",
                30,
                ResultOutcome.NOT_MET,
                c -> withProblems(c, p -> quoting(p, "other();")),
                CapturedTextProbe.NONE);

        var gone = sealed(
                "v3",
                20,
                ResultOutcome.MET,
                cited -> cited.quote().equals("other();")
                        ? CapturedTextProbe.Presence.GONE
                        : CapturedTextProbe.Presence.PRESENT);

        assertThat(lineageOf(gone)).containsExactlyEntriesOf(Map.of(ProblemBaselineState.ABSENT, 1L));
        assertStanding(List.of(problemOf(before)), gone, "ABSENT", true);
    }

    /** A standing reads the results of every setup, so the row of one setup also speaks for a problem of another. */
    @Test
    void shouldNotRecordAProblemNoLongerPresentWhileATextThatAnotherSetupQuotedIsStillThere() {
        sealed("v1", 50, ResultOutcome.NOT_MET, CapturedTextProbe.NONE);
        var cited = sealed("v2", 40, ResultOutcome.NOT_MET, CapturedTextProbe.NONE);
        UUID setup = data.setup(scenario);
        sealed(
                setup,
                "v3",
                30,
                ResultOutcome.NOT_MET,
                c -> withProblems(c, p -> quoting(p, "other();")),
                CapturedTextProbe.NONE);

        var later = sealed(
                setup,
                "v4",
                20,
                ResultOutcome.MET,
                UnaryOperator.identity(),
                quoted -> quoted.quote().equals("other();")
                        ? CapturedTextProbe.Presence.GONE
                        : CapturedTextProbe.Presence.PRESENT);

        assertThat(lineageOf(later)).isEmpty();
        assertStanding(List.of(problemOf(cited)), cited, "UNCHANGED", false);
    }

    @Test
    void shouldNotRecordAProblemNoLongerPresentWhileAnEarlierCitationCannotBeRead() {
        var first = sealed("v1", 40, ResultOutcome.NOT_MET, CapturedTextProbe.NONE);
        sealed("v2", 30, ResultOutcome.NOT_MET, CapturedTextProbe.NONE);
        jdbc.sql("UPDATE problem SET citations = '[\"unreadable\"]'::jsonb WHERE result_id = :result")
                .param("result", first)
                .update();

        assertThat(lineageOf(sealed("v3", 20, ResultOutcome.MET, GONE))).isEmpty();
    }

    private static ProblemCandidate quoting(ProblemCandidate p, String quote) {
        var digest = ProblemComparison.sha256(quote);
        return new ProblemCandidate(
                p.position(),
                p.key(),
                p.severity(),
                p.summary(),
                p.explanation(),
                p.citations().stream()
                        .map(c -> new EvidenceCitation(
                                c.sourceKind(),
                                c.sourcePath(),
                                c.path(),
                                c.side(),
                                c.commit(),
                                c.startLine(),
                                c.endLine(),
                                quote,
                                new CitationProof(CitationVerificationStatus.VERIFIED, digest, digest),
                                null))
                        .toList(),
                p.basis(),
                p.nextStep());
    }

    /** Leaves {@code result} as a release that compared it with nothing wrote it. */
    private void unlink(UUID result) {
        jdbc.sql("DELETE FROM problem_lineage WHERE result_id = :result")
                .param("result", result)
                .update();
    }

    @Test
    void shouldRecordAProblemUnchangedUpdatedOrNewAgainstThePreviousComparableResult() {
        var first = sealed("v1", 30, ResultOutcome.NOT_MET, CapturedTextProbe.NONE);
        assertThat(lineageOf(first))
                .as("the first result has nothing to compare with")
                .isEmpty();

        // A push moves the head that the citation names. The problem's text and place stay, so it is unchanged.
        var pushed = sealed(
                "v2",
                20,
                ResultOutcome.NOT_MET,
                c -> withProblems(c, p -> problem(p, p.explanation(), "commit-2")),
                CapturedTextProbe.NONE);
        assertThat(lineageOf(pushed)).containsExactlyEntriesOf(Map.of(ProblemBaselineState.UNCHANGED, 1L));
        var unchanged = lineage.findByWorkspaceIdAndResultId(
                        scenario.workspace().getId(), pushed)
                .getFirst();
        assertThat(unchanged.getPriorResultId()).isEqualTo(first);
        assertThat(unchanged.getProblemId()).isNotNull();
        assertThat(unchanged.getPriorProblemId()).isNotNull();

        var updated = sealed(
                "v3",
                10,
                ResultOutcome.NOT_MET,
                c -> withProblems(c, p -> problem(p, "It also skips the empty case.", "commit-2")),
                CapturedTextProbe.NONE);
        assertThat(lineageOf(updated)).containsExactlyEntriesOf(Map.of(ProblemBaselineState.UPDATED, 1L));

        var renamed = sealed(
                "v4",
                5,
                ResultOutcome.NOT_MET,
                c -> withProblems(
                        c,
                        p -> new ProblemCandidate(
                                p.position(),
                                "another-problem",
                                p.severity(),
                                p.summary(),
                                p.explanation(),
                                p.citations(),
                                p.basis(),
                                p.nextStep())),
                cited -> CapturedTextProbe.Presence.PRESENT);
        assertThat(lineageOf(renamed))
                .as("a problem under another key is new, and its code still being there repairs nothing")
                .containsExactlyEntriesOf(Map.of(ProblemBaselineState.NEW, 1L));
    }

    @Test
    void shouldRecordAProblemNoLongerPresentWhenAJudgedReviewOfAChangedVersionNoLongerFindsItAndItsTextIsGone() {
        var first = sealed("v1", 30, ResultOutcome.NOT_MET, CapturedTextProbe.NONE);
        var gone = sealed("v2", 20, ResultOutcome.MET, GONE);
        assertThat(lineage.findByWorkspaceIdAndResultId(scenario.workspace().getId(), gone))
                .singleElement()
                .satisfies(row -> {
                    assertThat(row.getComparison()).isEqualTo(ProblemBaselineState.ABSENT);
                    assertThat(row.getProblemId()).isNull();
                    assertThat(row.getPriorResultId()).isEqualTo(first);
                    assertThat(row.getPriorProblemId()).isNotNull();
                });
    }

    @Test
    void shouldNotRecordAProblemNoLongerPresentWithoutCompleteProof() {
        // Its quoted text is still in the work: the model left the problem out, which proves nothing.
        sealed("a1", 60, ResultOutcome.NOT_MET, CapturedTextProbe.NONE);
        assertThat(lineageOf(sealed("a2", 55, ResultOutcome.MET, cited -> CapturedTextProbe.Presence.PRESENT)))
                .isEmpty();
        // The capture cannot say: a path that the change no longer touches, or a cut capture.
        sealed("b1", 50, ResultOutcome.NOT_MET, CapturedTextProbe.NONE);
        assertThat(lineageOf(sealed("b2", 45, ResultOutcome.MET, CapturedTextProbe.NONE)))
                .isEmpty();
        // A review that could not decide says nothing about the work.
        sealed("c1", 40, ResultOutcome.NOT_MET, CapturedTextProbe.NONE);
        assertThat(lineageOf(sealed("c2", 35, ResultOutcome.COULD_NOT_DETERMINE, GONE)))
                .isEmpty();
        // The same version again: nothing changed that could repair it.
        sealed("d1", 30, ResultOutcome.NOT_MET, CapturedTextProbe.NONE);
        assertThat(lineageOf(sealed("d1", 25, ResultOutcome.MET, GONE))).isEmpty();
        // A person accepted the earlier result: a marked result proves no repair.
        var accepted = sealed("f1", 10, ResultOutcome.NOT_MET, CapturedTextProbe.NONE);
        store.mark(scenario.workspace().getId(), accepted, ResultMarkKind.ACCEPTED, scenarioAccountId, "Accepted");
        assertThat(lineageOf(sealed("f2", 5, ResultOutcome.MET, GONE))).isEmpty();
    }

    @Test
    void shouldCompareWithNoResultThatAPersonMarkedIncorrect() {
        var incorrect = sealed("g1", 20, ResultOutcome.NOT_MET, CapturedTextProbe.NONE);
        store.mark(scenario.workspace().getId(), incorrect, ResultMarkKind.INCORRECT, scenarioAccountId, "Wrong");
        assertThat(lineageOf(sealed("g2", 10, ResultOutcome.NOT_MET, CapturedTextProbe.NONE)))
                .isEmpty();
    }

    @Test
    void shouldWriteTheIdentityOfEachProblemThatTheSealWrites() {
        var keyless = new ArrayList<ProblemCandidate>();
        var sealed = sealed(
                "h1",
                10,
                ResultOutcome.NOT_MET,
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
                    return new ResultCandidate(
                            c.practiceId(),
                            c.practiceVersionId(),
                            c.itemId(),
                            c.itemVersion(),
                            c.developerId(),
                            c.outcome(),
                            c.summary(),
                            c.explanation(),
                            c.evidence(),
                            c.example(),
                            c.facts(),
                            List.of(keyed, keyless.getFirst()));
                },
                CapturedTextProbe.NONE);

        // A keyed problem is its key; one without a key is the comparison's hash of its first citation.
        assertThat(identitiesOf(sealed))
                .containsExactly(
                        "key:problem-1",
                        comparison.identity(
                                scenario.practice().getId(),
                                scenario.item().getId(),
                                keyless.getFirst(),
                                "src/Main.java",
                                0));
    }

    @Test
    void shouldRecordTheIdentityOfAPreviousProblemSealedWithoutOneWhenLineageNamesIt() {
        var first = sealed("j1", 20, ResultOutcome.NOT_MET, CapturedTextProbe.NONE);
        // A problem sealed before problems recorded their identity.
        jdbcTemplate.update(
                "UPDATE problem SET identity = NULL WHERE workspace_id = ? AND result_id = ?",
                scenario.workspace().getId(),
                first);

        var second = sealed("j2", 10, ResultOutcome.NOT_MET, CapturedTextProbe.NONE);

        assertThat(lineageOf(second)).containsExactlyEntriesOf(Map.of(ProblemBaselineState.UNCHANGED, 1L));
        assertThat(identitiesOf(first)).containsExactly("key:problem-1");
    }

    /**
     * The seal gives the identity of the ended result's problem, which changes that result, and it holds the open result
     * then. A text holds both in id order. So the seal must lock the ended result with the open one.
     */
    @Test
    void shouldLockTheEndedResultWhoseProblemHasNoIdentityInIdOrderToo() {
        long ws = scenario.workspace().getId();
        UUID ended;
        UUID open;
        int round = 0;
        // The ids are random, and the ended result must come first.
        do {
            ended = sealed("k" + round, 60 - round, ResultOutcome.NOT_MET, CapturedTextProbe.NONE);
            store.endCurrent(ws, scenario.item().getId(), ResultEndReason.WORK_CHANGED, Instant.now());
            var colleague = new ReviewIntegrationData.Scenario(
                    scenario.workspace(), data.member(ws), scenario.practice(), scenario.item());
            open = data.result(colleague, ResultOutcome.NOT_MET, Instant.now()).getId();
            round++;
        } while (open.toString().compareTo(ended.toString()) < 0);
        jdbcTemplate.update("UPDATE problem SET identity = NULL WHERE workspace_id = ? AND result_id = ?", ws, ended);
        var inIdOrder = List.of(ended, open);

        var outcome = meetings.meet(
                Tx.stopping(
                        () -> new TransactionTemplate(transactions).execute(status -> {
                            for (var id : inIdOrder)
                                jdbcTemplate.queryForList("SELECT id FROM result WHERE id=? FOR SHARE", id);
                            return "held";
                        }),
                        "FOR SHARE"),
                Tx.running(() -> sealed("newer", 1, ResultOutcome.NOT_MET, CapturedTextProbe.NONE)));

        assertThat(outcome.secondWaited()).isTrue();
        assertThat(identitiesOf(ended)).containsExactly("key:problem-1");
    }

    private List<@Nullable String> identitiesOf(UUID result) {
        return jdbc.sql("SELECT identity FROM problem WHERE workspace_id = ? AND result_id = ? ORDER BY position")
                .params(scenario.workspace().getId(), result)
                .query(String.class)
                .list();
    }

    @Test
    void markedCurrentClaimStillOccupiesUntilANewerAdmissionReplacesIt() {
        var first = admissions.pending(scenario, Instant.now().minusSeconds(120), scenarioAccountId);
        var current = admit(first, ResultOutcome.NOT_MET).resultIds().getFirst();
        store.mark(
                scenario.workspace().getId(),
                current,
                ResultMarkKind.INCORRECT,
                scenarioAccountId,
                "The claim is incorrect");
        var next = admissions.pending(scenario, Instant.now(), scenarioAccountId);
        var replacement = admit(next, ResultOutcome.MET).resultIds().getFirst();
        assertThat(results.findById(current).orElseThrow().getEndReason()).isEqualTo(ResultEndReason.REPLACED);
        assertThat(results.findById(replacement).orElseThrow().getEndedAt()).isNull();
        assertThat(proof.ended(scenario.workspace().getId(), List.of(current, replacement)))
                .containsExactly(current);
    }

    @Test
    void cancellationFenceRejectsLaterAdmissionAndKeepsAlreadyAdmittedProof() {
        var pending = admissions.pending(scenario, Instant.now(), scenarioAccountId);
        var saved = admit(pending, ResultOutcome.NOT_MET).resultIds().getFirst();
        service.cancel(scenario.workspace().getId(), pending.review().getId());
        assertThatThrownBy(() -> admit(pending, ResultOutcome.NOT_MET)).isInstanceOf(ResponseStatusException.class);
        assertThat(results.findById(saved)).isPresent();
        assertThat(reviews.findById(pending.review().getId()).orElseThrow().getStatus())
                .isEqualTo(ReviewStatus.RUNNING);
    }

    @Test
    void shouldKeepATrialCandidateInItsReportAndWriteNoResult() {
        var pending = admissions.pending(
                scenario, Instant.now(), scenarioAccountId, "item-version-" + UUID.randomUUID(), ReviewOrigin.TRIAL);
        var receipt = admit(pending, ResultOutcome.NOT_MET);
        assertThat(receipt.resultIds()).isEmpty();
        assertThat(receipt.withheldItems()).isEmpty();
        // The same attempt can send its candidate again; the report keeps it once.
        store.admit(
                pending.review().getWorkspaceId(),
                pending.review().getId(),
                pending.jobId(),
                1,
                List.of(admissions.candidate(pending, ResultOutcome.NOT_MET)));
        assertThat(jdbc.sql("SELECT COUNT(*) FROM result WHERE workspace_id=:ws AND review_id=:review")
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
                .satisfies(candidate -> assertThat(candidate.outcome()).isEqualTo(ResultOutcome.NOT_MET));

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

    /** How a trial's run ends its one membership, through the production path that ends it that way. */
    enum TrialEnd {
        KEPT_AT_ADMISSION("DONE", null),
        REFUSED_AT_ADMISSION("DONE", null),
        POLICY_AT_ADMISSION("WITHHELD", "TEAM_AI_NOT_PERMITTED"),
        // The port that ReviewOutputService.prepareStage records a verification refusal through.
        REFUSED_AT_VERIFICATION("DONE", null),
        VERSION_ENDED("WITHHELD", "VERSION_UNAVAILABLE"),
        // An ended version seals the review before capture decides the practice, so the practice is still queued.
        VERSION_ENDED_WHILE_QUEUED("WITHHELD", "VERSION_UNAVAILABLE"),
        LISTED_AT_CLOSURE("WITHHELD", "NOT_RUN"),
        FAILED_IN_THE_RUN("WITHHELD", "EXECUTION_FAILED"),
        CAPTURE_FAILED("FAILED", "PREPARATION_FAILED");

        final String practice;
        final @Nullable String reason;

        TrialEnd(String practice, @Nullable String reason) {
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
        boolean team = end == TrialEnd.POLICY_AT_ADMISSION;
        if (team) teamAudience(pending);
        running(pending, 1);
        long ws = pending.review().getWorkspaceId();
        var id = new ReviewAssignmentId(
                pending.review().getId(),
                scenario.practice().getId(),
                scenario.item().getId());
        var kept = admissions.candidate(pending, ResultOutcome.NOT_MET);
        var malformed = new ResultCandidate(
                kept.practiceId(),
                kept.practiceVersionId(),
                kept.itemId(),
                kept.itemVersion(),
                kept.developerId(),
                kept.outcome(),
                " ",
                kept.explanation(),
                kept.evidence(),
                kept.example(),
                kept.facts(),
                kept.problems());
        switch (end) {
            case KEPT_AT_ADMISSION, POLICY_AT_ADMISSION ->
                store.admit(ws, id.reviewId(), pending.jobId(), 1, List.of(kept));
            case REFUSED_AT_ADMISSION -> store.admit(ws, id.reviewId(), pending.jobId(), 1, List.of(malformed));
            case REFUSED_AT_VERIFICATION ->
                assignments.withhold(ws, id, CandidateRefusal.QUOTE_UNVERIFIED, "The quote could not be verified.");
            case VERSION_ENDED ->
                new TransactionTemplate(transactions)
                        .executeWithoutResult(
                                status -> endedVersions.withholdEndedVersion(ws, id.reviewId(), pending.jobId(), 1));
            case VERSION_ENDED_WHILE_QUEUED -> {
                assertThat(jdbc.sql("UPDATE review_practice SET status = 'QUEUED', capture_decision = NULL"
                                        + " WHERE workspace_id = :ws AND review_id = :review")
                                .param("ws", ws)
                                .param("review", id.reviewId())
                                .update())
                        .isOne();
                new TransactionTemplate(transactions)
                        .executeWithoutResult(
                                status -> endedVersions.withholdEndedVersion(ws, id.reviewId(), pending.jobId(), 1));
            }
            case LISTED_AT_CLOSURE -> {}
            case FAILED_IN_THE_RUN ->
                assignments.fail(ws, id, pending.jobId(), ReviewStopReason.EXECUTION_FAILED, "The run failed.");
            case CAPTURE_FAILED ->
                assignments.capture(
                        ws,
                        id.reviewId(),
                        pending.jobId(),
                        1,
                        null,
                        List.of(new ReviewCaptureDecision(
                                id.practiceId(),
                                ReviewPracticeStatus.FAILED,
                                "PREPARATION_FAILED",
                                JsonNodeFactory.instance.objectNode().put("status", "FAILED"))));
        }
        settle(pending);
        boolean complete = end == TrialEnd.KEPT_AT_ADMISSION;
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
        assertThat(practice.admitted()).isEqualTo(end == TrialEnd.KEPT_AT_ADMISSION);
        assertThat(practice.status()).isEqualTo(end.practice);
        assertThat(practice.reason()).isEqualTo(end.reason);
        // A done practice whose candidate was refused shows the refusal's reason, read from the membership.
        var member = memberStateAndReason(pending);
        var refusal = end.practice.equals("DONE") && end != TrialEnd.KEPT_AT_ADMISSION
                ? member.substring("WITHHELD ".length())
                : null;
        if (refusal != null)
            assertThat(CandidateRefusal.isWireValue(refusal)).as(member).isTrue();
        if (end == TrialEnd.REFUSED_AT_VERIFICATION) assertThat(refusal).isEqualTo("quote_unverified");
        // A team review may hide its list of practices, so only the other paths read it here.
        if (!team) assertThat(shownReason(ws, id.reviewId())).isEqualTo(refusal != null ? refusal : end.reason);
        // An erasure that removes the membership removes the shown refusal with it.
        assertThat(jdbc.sql("DELETE FROM review_item WHERE workspace_id = :ws AND review_id = :review")
                        .param("ws", ws)
                        .param("review", id.reviewId())
                        .update())
                .isOne();
        if (!team) assertThat(shownReason(ws, id.reviewId())).isEqualTo(end.reason);
    }

    /** The reason that the review's list of practices shows for its one practice. */
    private @Nullable String shownReason(long ws, UUID review) {
        return summaries
                .summary(reviews.findByIdAndWorkspaceId(review, ws).orElseThrow())
                .practices()
                .getFirst()
                .reason();
    }

    private record PracticeEnd(
            boolean admitted,
            @Nullable String status,
            @Nullable String reason) {}

    @Test
    void shouldAdmitTheCandidateOfATrialOfADraftPractice() {
        // Every query hides a draft; admission must still find the practice that the trial pinned.
        jdbc.sql("UPDATE practice SET state = 'DRAFT' WHERE id = :id")
                .param("id", scenario.practice().getId())
                .update();
        var pending = admissions.pending(
                scenario, Instant.now(), scenarioAccountId, "item-version-" + UUID.randomUUID(), ReviewOrigin.TRIAL);

        var receipt = admit(pending, ResultOutcome.NOT_MET);

        assertThat(receipt.withheldItems()).isEmpty();
        var report = json.treeToValue(
                Objects.requireNonNull(
                        reviews.findById(pending.review().getId()).orElseThrow().getReport()),
                TrialReport.class);
        assertThat(report.candidates())
                .singleElement()
                .satisfies(candidate -> assertThat(candidate.outcome()).isEqualTo(ResultOutcome.NOT_MET));
    }

    @Test
    void shouldCheckThePinnedScanAgainBeforeItWritesAResult() {
        var pending = admissions.pending(scenario, Instant.now(), scenarioAccountId);
        long ws = pending.review().getWorkspaceId();
        var reviewId = pending.review().getId();
        running(pending, 1);
        var candidate = admissions.candidate(pending, ResultOutcome.NOT_MET);
        // The assignment is recorded, but the practice now claims a file that its definition does not scan.
        assertThat(jdbc.sql("UPDATE review_practice SET level='MEMBER' WHERE workspace_id=:ws AND review_id=:review")
                        .param("ws", ws)
                        .param("review", reviewId)
                        .update())
                .isOne();

        assertThatThrownBy(() -> store.admit(ws, reviewId, pending.jobId(), 1, List.of(candidate)))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("outside the pinned scan");
        assertThat(results.findByWorkspaceIdAndReviewIdOrderByRecordedAtAscIdAsc(ws, reviewId))
                .isEmpty();
    }

    @Test
    void shouldRefuseInTheDatabaseAResultForATrial() {
        var request = admissions.pending(scenario, Instant.now(), scenarioAccountId);
        var saved = admit(request, ResultOutcome.NOT_MET).resultIds().getFirst();
        var trial = admissions.pending(
                scenario, Instant.now(), scenarioAccountId, "item-version-" + UUID.randomUUID(), ReviewOrigin.TRIAL);
        // A copy of a real result row that names the trial: only the trial guard can refuse it.
        assertThatThrownBy(() -> jdbc.sql("INSERT INTO result SELECT (jsonb_populate_record(NULL::result, to_jsonb(r)"
                                + " || jsonb_build_object('id', CAST(:id AS text), 'review_id', CAST(:trial AS text),"
                                + " 'item_version', CAST(:version AS text)))).* FROM result r WHERE r.id=:saved")
                        .param("id", UUID.randomUUID().toString())
                        .param("trial", trial.review().getId().toString())
                        .param("version", trial.review().getItemVersion())
                        .param("saved", saved)
                        .update())
                .hasMessageContaining("a trial review has no results");
    }

    @ParameterizedTest
    @EnumSource(ResultOutcome.class)
    void shouldAdmitTheOutcomeWithItsRequiredProblemShape(ResultOutcome outcome) {
        var pending = admissions.pending(scenario, Instant.now(), scenarioAccountId);
        var receipt = admit(pending, outcome);
        assertThat(receipt.withheldItems()).isEmpty();
        assertThat(receipt.resultIds()).hasSize(1);
        var result = results.findById(receipt.resultIds().getFirst()).orElseThrow();
        assertThat(result.getOutcome()).isEqualTo(outcome);
        assertThat(result.getSeverity()).isEqualTo(outcome == ResultOutcome.NOT_MET ? Severity.MAJOR : null);
    }

    @Test
    void shouldSealTheReviewAtItsFirstResultAndKeepTheSealThroughASaveOfTheLoadedReview() {
        var pending = admissions.pending(scenario, Instant.now(), scenarioAccountId);
        assertThat(reviews.findById(pending.review().getId()).orElseThrow().getSealedAt())
                .isNull();

        var result = admit(pending, ResultOutcome.MET).resultIds().getFirst();
        var loaded = reviews.findById(pending.review().getId()).orElseThrow();
        assertThat(loaded.requestCancel()).isTrue();
        reviews.saveAndFlush(loaded);

        assertThat(jdbc.sql("SELECT r.sealed_at = s.recorded_at FROM review r JOIN result s"
                                + " ON s.review_id = r.id AND s.workspace_id = r.workspace_id WHERE s.id = :result")
                        .param("result", result)
                        .query(Boolean.class)
                        .single())
                .as("the seal is the first result, and a later save of the review keeps it")
                .isTrue();
    }

    @ParameterizedTest
    @EnumSource(ResultOutcome.class)
    void shouldWithholdAnOutcomeWhoseProblemShapeDoesNotMatch(ResultOutcome outcome) {
        var pending = admissions.pending(scenario, Instant.now(), scenarioAccountId);
        running(pending, 1);
        var candidate = admissions.candidate(pending, outcome);
        var problems = outcome == ResultOutcome.NOT_MET
                ? List.<ProblemCandidate>of()
                : admissions.candidate(pending, ResultOutcome.NOT_MET).problems();
        var invalid = new ResultCandidate(
                candidate.practiceId(),
                candidate.practiceVersionId(),
                candidate.itemId(),
                candidate.itemVersion(),
                candidate.developerId(),
                candidate.outcome(),
                candidate.summary(),
                candidate.explanation(),
                candidate.evidence(),
                candidate.example(),
                candidate.facts(),
                problems);
        var receipt = store.admit(
                scenario.workspace().getId(), pending.review().getId(), pending.jobId(), 1, List.of(invalid));
        assertThat(receipt.resultIds()).isEmpty();
        assertThat(receipt.withheldItems()).hasSize(1);
        assertThat(receipt.withheldItems().getFirst().reason())
                .isEqualTo(CandidateRefusal.OUTCOME_PROBLEM_MISMATCH.wireValue());
        assertThat(jdbc.sql("SELECT COUNT(*) FROM result WHERE workspace_id=:ws AND review_id=:review")
                        .param("ws", scenario.workspace().getId())
                        .param("review", pending.review().getId())
                        .query(Integer.class)
                        .single())
                .isZero();
    }

    @Test
    void shouldWaitForTerminalProcessingBeforeClosingACancelledReview() {
        var pending = admissions.pending(scenario, Instant.now(), scenarioAccountId);
        long workspaceId = scenario.workspace().getId();
        UUID reviewId = pending.review().getId();
        RuntimeJobTestData.updateJobs(
                jdbcTemplate,
                "UPDATE review_job SET status='FAILED',processing_status='PENDING',started_at=now(),completed_at=now()"
                        + " WHERE workspace_id=? AND id=?",
                workspaceId,
                pending.jobId());
        when(runtime.activeJobIds(workspaceId, reviewId)).thenReturn(Set.of());
        when(runtime.unsettledJobIds(workspaceId, reviewId)).thenReturn(Set.of(pending.jobId()));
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

        var assignment = new ReviewAssignmentId(
                reviewId, scenario.practice().getId(), scenario.item().getId());
        assertThatThrownBy(() -> assignments.withhold(
                        workspaceId,
                        assignment,
                        CandidateRefusal.QUOTE_UNVERIFIED,
                        "A cancelled invocation cannot admit new refusal output."))
                .isInstanceOf(IllegalStateException.class);
        assignments.fail(
                workspaceId,
                assignment,
                pending.jobId(),
                ReviewStopReason.CANCELLED,
                "The invoked execution stopped before admitting a result.");
        assertThat(jdbc.sql("SELECT state FROM review_item WHERE workspace_id=:ws AND review_id=:review")
                        .param("ws", workspaceId)
                        .param("review", reviewId)
                        .query(String.class)
                        .single())
                .isEqualTo("WITHHELD");
        assertThat(jdbc.sql("SELECT COUNT(*) FROM result WHERE workspace_id=:ws AND review_id=:review")
                        .param("ws", workspaceId)
                        .param("review", reviewId)
                        .query(Integer.class)
                        .single())
                .isZero();

        jdbc.sql("UPDATE review_job SET processing_status='DONE' WHERE workspace_id=:ws AND id=:id")
                .param("ws", workspaceId)
                .param("id", pending.jobId())
                .update();
        when(runtime.unsettledJobIds(workspaceId, reviewId)).thenReturn(Set.of());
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
                scenario.item().getKind(),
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
    void shouldKeepItemWithholdingSeparateFromResults() {
        var pending = admissions.pending(scenario, Instant.now(), scenarioAccountId);
        var assignment = new ReviewAssignmentId(
                pending.review().getId(),
                scenario.practice().getId(),
                scenario.item().getId());
        assertThat(executable.executable(
                        scenario.workspace().getId(),
                        pending.review().getId(),
                        scenario.item().getId()))
                .containsExactly(assignment);
        assignments.withhold(
                scenario.workspace().getId(),
                assignment,
                CandidateRefusal.QUOTE_UNVERIFIED,
                "The captured text cannot verify this quote.");
        assertThat(executable.executable(
                        scenario.workspace().getId(),
                        pending.review().getId(),
                        scenario.item().getId()))
                .isEmpty();
        var receipt = admit(pending, ResultOutcome.NOT_MET);
        assertThat(receipt.resultIds()).isEmpty();
        assertThat(receipt.withheldItems())
                .containsExactly(new WithheldItem(
                        scenario.practice().getId(), scenario.item().getId(), "quote_unverified"));
        var pinned = pinnedPractices
                .findByWorkspaceIdAndReviewIdAndPracticeId(
                        scenario.workspace().getId(),
                        pending.review().getId(),
                        scenario.practice().getId())
                .orElseThrow();
        // The refusal stays on the membership; closure decides the practice from it when the review ends.
        assertThat(pinned.getStatus()).isEqualTo(ReviewPracticeStatus.READY);
        assertThat(memberStateAndReason(pending)).isEqualTo("WITHHELD quote_unverified");
        assertThat(results.findByWorkspaceIdAndReviewIdOrderByRecordedAtAscIdAsc(
                        scenario.workspace().getId(), pending.review().getId()))
                .isEmpty();
        assertThat(reviews.findById(pending.review().getId()).orElseThrow().getAdmittedAt())
                .isNull();
    }

    @Test
    void shouldKeepTheFirstPublicAcceptanceOnTheProductReview() {
        var pending = admissions.pending(scenario, Instant.now(), scenarioAccountId);
        admit(pending, ResultOutcome.MET);
        var workspaceId = scenario.workspace().getId();
        var reviewId = pending.review().getId();
        var acceptedAt = Instant.now();
        new TransactionTemplate(transactions)
                .executeWithoutResult(ignored -> compositionRecords.publicReviewAccepted(
                        workspaceId, reviewId, pending.jobId(), 1, acceptedAt, "a".repeat(64)));
        var recorded =
                publicReviewTimes.acceptedAt(workspaceId, List.of(reviewId)).get(reviewId);
        assertThat(recorded).isNotNull();
        new TransactionTemplate(transactions)
                .executeWithoutResult(ignored -> compositionRecords.publicReviewAccepted(
                        workspaceId, reviewId, pending.jobId(), 1, acceptedAt.plusSeconds(60), "b".repeat(64)));
        assertThat(publicReviewTimes.acceptedAt(workspaceId, List.of(reviewId))).containsEntry(reviewId, recorded);
        admissions.removeRuntime(pending);
        assertThat(publicReviewTimes.acceptedAt(workspaceId, List.of(reviewId))).containsEntry(reviewId, recorded);
        assertThat(publicReviewTimes.acceptedAt(workspaceId + 1, List.of(reviewId)))
                .isEmpty();
        assertThat(reviews.findById(reviewId).orElseThrow().getCompletedAt()).isNull();
    }

    @Test
    void shouldRecordEveryCopiedIdentityOfACaptureThatCopiedMoreThanTheDetailHolds() {
        // About 90 identities filled the 8 KiB detail of a review item before they moved to their own rows.
        var copies = IntStream.range(0, 100)
                .mapToObj(n -> new PersonCopyIdentity("GITHUB", "https://github.com", "copied-" + n, null))
                .map(copy -> copy.subject().endsWith("7") ? copy.named() : copy)
                .map(copy -> copy.subject().endsWith("1") ? copy : copy.withMadeChange(copy.onlyNamed()))
                .toList();
        var member = capturedMember(copies);

        var detail = Objects.requireNonNull(member.getDetail());
        assertThat(detail.path("custody").has("copiedIdentities")).isFalse();
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM review_item_copied_identity WHERE workspace_id=? AND review_id=?"
                                + " AND practice_id=? AND item_id=?",
                        Long.class,
                        member.getWorkspaceId(),
                        member.getReviewId(),
                        member.getPracticeId(),
                        member.getItemId()))
                .isEqualTo(100L);
        assertThat(custodies.read(member).orElseThrow().copiedIdentities()).containsExactlyInAnyOrderElementsOf(copies);
    }

    /**
     * An erasure that deletes the member while a reader reads its custody. The reader sees the custody with every
     * copied identity, or no custody at all: never a complete custody without its identities, which would authorize
     * a retained result for no copied person. The reader has one database read, so the erasure commits either before
     * it or after it.
     */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldReadACustodyWholeOrNotAtAllWhileAnErasureDeletesItsMember(boolean erasedBeforeTheRead) {
        var copies = List.of(
                new PersonCopyIdentity("GITHUB", "https://github.com", "copied-a", null),
                new PersonCopyIdentity("SLACK", "https://slack.com", "U-copied-b", "T-copied"));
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

    /**
     * The evidence moved on while the reviewed version stayed: the finished practice keeps the copy it was checked on,
     * and the one that starts again names the new copy.
     */
    @Test
    void shouldNameTheCopyThatEachResultWasCheckedOnWhenOneReviewUsedTwo() {
        var pending = admissions.pending(scenario, Instant.now(), scenarioAccountId);
        long workspaceId = scenario.workspace().getId();
        var remaining = practices
                .findById(practiceVersions
                        .create(new PracticeVersionService.NewPractice(
                                workspaceId,
                                "remaining-" + UUID.randomUUID().toString().substring(0, 8),
                                scenario.item().getKind(),
                                DefinitionTestFixtures.definition(),
                                null,
                                0,
                                scenarioAccountId))
                        .getId())
                .orElseThrow();
        admissions.assigned(pending, remaining);
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();
        running(pending, 0);
        capturedOn(pending, 0, first, scenario.practice().getId(), remaining.getId());
        running(pending, 1);
        capturedOn(pending, 1, second, remaining.getId());

        var finished = admissions.candidate(pending, ResultOutcome.MET);
        store.admit(
                workspaceId,
                pending.review().getId(),
                pending.jobId(),
                1,
                List.of(
                        finished,
                        new ResultCandidate(
                                remaining.getId(),
                                Objects.requireNonNull(
                                        remaining.getCurrentVersion().getId()),
                                finished.itemId(),
                                finished.itemVersion(),
                                finished.developerId(),
                                finished.outcome(),
                                finished.summary(),
                                finished.explanation(),
                                finished.evidence(),
                                finished.example(),
                                finished.facts(),
                                finished.problems())));

        assertThat(jdbcTemplate
                        .queryForList(
                                "SELECT practice_id, evidence_copy_id FROM result WHERE workspace_id=? AND review_id=?",
                                workspaceId,
                                pending.review().getId())
                        .stream()
                        .collect(Collectors.toMap(row -> row.get("practice_id"), row -> row.get("evidence_copy_id"))))
                .isEqualTo(Map.of(scenario.practice().getId(), first, remaining.getId(), second));
    }

    private void capturedOn(ReviewAdmissionData.Pending pending, int attempt, UUID copy, Long... practiceIds) {
        assignments.capture(
                pending.review().getWorkspaceId(),
                pending.review().getId(),
                pending.jobId(),
                attempt,
                copy,
                Stream.of(practiceIds)
                        .map(practice -> new ReviewCaptureDecision(
                                practice,
                                ReviewPracticeStatus.READY,
                                null,
                                JsonNodeFactory.instance.objectNode().put("status", "READY")))
                        .toList());
    }

    private ReviewItem capturedMember(List<PersonCopyIdentity> copies) {
        var pending = admissions.pending(scenario, Instant.now(), scenarioAccountId);
        running(pending, 1);
        long workspaceId = scenario.workspace().getId();
        when(custody.find(anyLong(), anyList()))
                .thenAnswer(call -> new HistoryCustody(true, false, copies, List.of(), call.getArgument(1)));

        assignments.capture(
                workspaceId,
                pending.review().getId(),
                pending.jobId(),
                1,
                null,
                List.of(new ReviewCaptureDecision(
                        scenario.practice().getId(),
                        ReviewPracticeStatus.READY,
                        null,
                        JsonNodeFactory.instance.objectNode().put("status", "READY"))));

        return memberRows
                .findByWorkspaceIdAndReviewIdAndPracticeIdAndItemId(
                        workspaceId,
                        pending.review().getId(),
                        scenario.practice().getId(),
                        scenario.item().getId())
                .orElseThrow();
    }

    @ParameterizedTest
    @EnumSource(ResultOutcome.class)
    void shouldRecordCaptureFailureWithoutCreatingAResultForAnyClaimedOutcome(ResultOutcome outcome) {
        var pending = admissions.pending(scenario, Instant.now(), scenarioAccountId);
        running(pending, 1);
        assignments.capture(
                scenario.workspace().getId(),
                pending.review().getId(),
                pending.jobId(),
                1,
                null,
                List.of(new ReviewCaptureDecision(
                        scenario.practice().getId(),
                        ReviewPracticeStatus.FAILED,
                        "CAPTURE_FAILED",
                        JsonNodeFactory.instance.objectNode().put("status", "FAILED"))));
        var receipt = admit(pending, outcome);
        assertThat(receipt.resultIds()).isEmpty();
        assertThat(receipt.withheldItems())
                .containsExactly(new WithheldItem(
                        scenario.practice().getId(), scenario.item().getId(), "CAPTURE_FAILED"));
        var pinned = pinnedPractices
                .findByWorkspaceIdAndReviewIdAndPracticeId(
                        scenario.workspace().getId(),
                        pending.review().getId(),
                        scenario.practice().getId())
                .orElseThrow();
        assertThat(pinned.getStatus()).isEqualTo(ReviewPracticeStatus.FAILED);
        var capture = pinned.getCaptureDecision();
        assertThat(capture).isNotNull();
        assertThat(capture.path("status").asString()).isEqualTo("FAILED");
        assertThat(results.findByWorkspaceIdAndReviewIdOrderByRecordedAtAscIdAsc(
                        scenario.workspace().getId(), pending.review().getId()))
                .isEmpty();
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
        assertThat(results.findByWorkspaceIdAndReviewIdOrderByRecordedAtAscIdAsc(workspace, id))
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
                definition.scan(),
                definition.lineNotes(),
                definition.guidance()));
        when(models.models(eq(scenario.workspace().getId()), anyList()))
                .thenReturn(List.of(new BoundModelSlot(
                        "review",
                        ModelKind.CHAT,
                        new FrozenModel("instance:1", "OPENAI_COMPLETIONS", "test-model", null, Map.of()))));
        return requestSelectedVersion();
    }

    private UUID requestSelectedVersion() {
        var workspace = scenario.workspace().getId();
        var ref = productItems.require(workspace, scenario.item().getId());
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
        when(budget.canRequest(workspace, ReviewKind.ITEM, null)).thenReturn(true);
        when(models.models(workspace, List.of()))
                .thenReturn(List.of(new BoundModelSlot("review", ModelKind.CHAT, null)));
        return service.request(new ReviewRequest(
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
                null));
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
                original.scan(),
                original.lineNotes(),
                original.guidance()));
        var pending = admissions.pending(scenario, Instant.now(), null);
        var id = admit(pending, ResultOutcome.MET).resultIds().getFirst();
        assertThat(results.findById(id).orElseThrow().getDeveloperId()).isNull();
    }

    @Test
    void zeroAttemptIsAnExactValidExecutionAttempt() {
        var pending = admissions.pending(scenario, Instant.now(), scenarioAccountId);
        running(pending, 0);
        var receipt = store.admit(
                scenario.workspace().getId(),
                pending.review().getId(),
                pending.jobId(),
                0,
                List.of(admissions.candidate(pending, ResultOutcome.MET)));
        assertThat(proof.forAttempt(
                        scenario.workspace().getId(), pending.review().getId(), pending.jobId(), 0))
                .extracting(AdmittedResultSnapshot::id)
                .containsExactlyElementsOf(receipt.resultIds());
    }

    @Test
    void feedbackModeOffStillRecordsTheResult() {
        var pending = admissions.pending(scenario, Instant.now(), scenarioAccountId);
        scenario.practice().setFeedbackMode(FeedbackMode.OFF);
        var id = admit(pending, ResultOutcome.NOT_MET).resultIds().getFirst();
        assertThat(results.findById(id).orElseThrow().getOutcome()).isEqualTo(ResultOutcome.NOT_MET);
    }

    @ParameterizedTest
    @EnumSource(
            value = FeedbackMode.class,
            names = {"OFF", "AUTOMATIC"})
    void shouldRecordThePracticesEffectiveFeedbackModeWhenItsObservationIsAdmitted(FeedbackMode mode) {
        var pending = admissions.pending(scenario, Instant.now(), scenarioAccountId);
        jdbc.sql("UPDATE practice SET feedback_mode=:mode WHERE workspace_id=:ws AND id=:id")
                .param("mode", mode.name())
                .param("ws", scenario.workspace().getId())
                .param("id", scenario.practice().getId())
                .update();

        admit(pending, ResultOutcome.NOT_MET);

        assertThat(jdbc.sql("SELECT sealed_feedback_mode FROM review_practice"
                                + " WHERE workspace_id=:ws AND review_id=:review AND practice_id=:practice")
                        .param("ws", scenario.workspace().getId())
                        .param("review", pending.review().getId())
                        .param("practice", scenario.practice().getId())
                        .query(String.class)
                        .single())
                .isEqualTo(mode.name());
    }

    @Test
    void shouldStopAChangedPracticeBeforeMeasurementAndPreserveOtherMemberships() {
        var pending = admissions.pending(scenario, Instant.now(), scenarioAccountId);
        running(pending, 0);
        var ref = productItems.require(
                pending.review().getWorkspaceId(), scenario.item().getId());
        var kind = new SourceKind("scm.pull-request.core");
        var capture = pinnedPractices
                .findByWorkspaceIdAndReviewIdAndPracticeId(
                        pending.review().getWorkspaceId(),
                        pending.review().getId(),
                        scenario.practice().getId())
                .orElseThrow();
        var facts = json.createObjectNode();
        facts.putObject("sourceFingerprints").put(kind.value(), "a".repeat(64));
        capture.setCaptureDecision(facts);
        pinnedPractices.saveAndFlush(capture);
        doReturn(new ProductItemQuery.FingerprintRead(Map.of(kind, "a".repeat(64)), null))
                .when(productItems)
                .read(eq(ref), anySet(), any(), isNull());
        var id = new ReviewAssignmentId(
                pending.review().getId(), scenario.practice().getId(), ref.itemId());
        assertThat(reviewFreshness.start(
                        ref.workspaceId(),
                        id,
                        pending.jobId(),
                        0,
                        reviewFreshness.startCurrentness(ref.workspaceId(), id)))
                .isTrue();
        doReturn(new ProductItemQuery.FingerprintRead(Map.of(kind, "b".repeat(64)), null))
                .when(productItems)
                .read(eq(ref), anySet(), any(), isNull());
        var other = admissions.pending(data.scenario(), Instant.now(), null);

        assertThat(reviewFreshness.start(
                        ref.workspaceId(),
                        id,
                        pending.jobId(),
                        0,
                        reviewFreshness.startCurrentness(ref.workspaceId(), id)))
                .isFalse();
        var stopped = memberRows
                .findByWorkspaceIdAndReviewIdAndPracticeIdAndItemId(
                        ref.workspaceId(), id.reviewId(), id.practiceId(), id.itemId())
                .orElseThrow();
        assertThat(stopped.getState()).isEqualTo(ReviewItemState.WITHHELD);
        assertThat(stopped.getReason())
                .as("no newer review of the item exists, so its own sources moved and it runs again")
                .isEqualTo("SOURCES_MOVED");
        var unrelated = memberRows
                .findByWorkspaceIdAndReviewIdAndPracticeIdAndItemId(
                        other.review().getWorkspaceId(),
                        other.review().getId(),
                        other.scenario().practice().getId(),
                        other.scenario().item().getId())
                .orElseThrow();
        assertThat(unrelated.getState()).isEqualTo(ReviewItemState.LISTED);
        assertThat(results.findByWorkspaceIdAndReviewIdOrderByRecordedAtAscIdAsc(ref.workspaceId(), id.reviewId()))
                .isEmpty();
    }

    @Test
    void shouldRecordAnUnverifiableStartWithoutCallingTheWorkChanged() {
        var pending = admissions.pending(scenario, Instant.now(), scenarioAccountId);
        running(pending, 0);
        var ref = productItems.require(
                pending.review().getWorkspaceId(), scenario.item().getId());
        var capture = pinnedPractices
                .findByWorkspaceIdAndReviewIdAndPracticeId(
                        ref.workspaceId(),
                        pending.review().getId(),
                        scenario.practice().getId())
                .orElseThrow();
        var facts = json.createObjectNode();
        facts.putObject("sourceFingerprints").put("scm.pull-request.core", "a".repeat(64));
        capture.setCaptureDecision(facts);
        pinnedPractices.saveAndFlush(capture);
        // The read failed as an expired occasion record does: the start must say so.
        doReturn(new ProductItemQuery.FingerprintRead(Map.of(), "OCCASION_EVIDENCE_UNAVAILABLE"))
                .when(productItems)
                .read(eq(ref), anySet(), any(), isNull());
        var id = new ReviewAssignmentId(
                pending.review().getId(), scenario.practice().getId(), ref.itemId());

        assertThat(reviewFreshness.start(
                        ref.workspaceId(),
                        id,
                        pending.jobId(),
                        0,
                        reviewFreshness.startCurrentness(ref.workspaceId(), id)))
                .isFalse();
        var stopped = memberRows
                .findByWorkspaceIdAndReviewIdAndPracticeIdAndItemId(
                        ref.workspaceId(), id.reviewId(), id.practiceId(), id.itemId())
                .orElseThrow();
        assertThat(stopped.getState()).isEqualTo(ReviewItemState.WITHHELD);
        assertThat(stopped.getReason()).isEqualTo("READINESS_REFUSED");
        assertThat(Objects.requireNonNull(stopped.getDetail())
                        .path("withholdingMessage")
                        .asString())
                .as("an unverifiable start always names why")
                .contains("OCCASION_EVIDENCE_UNAVAILABLE");
        assertThat(results.findByWorkspaceIdAndReviewIdOrderByRecordedAtAscIdAsc(ref.workspaceId(), id.reviewId()))
                .isEmpty();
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
                definition.scan(),
                definition.lineNotes(),
                definition.guidance()));
        long workspace = scenario.workspace().getId();
        var ref = productItems.require(workspace, scenario.item().getId());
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
        when(budget.canRequest(workspace, ReviewKind.ITEM, null)).thenReturn(true);
        when(models.models(eq(workspace), anyList()))
                .thenReturn(List.of(new BoundModelSlot(
                        "review",
                        ModelKind.CHAT,
                        new FrozenModel("instance:1", "OPENAI_COMPLETIONS", "test-model", null, Map.of()))));
        return new ItemEventInput(
                workspace,
                ref.itemId(),
                new ItemEventName("scm.pull_request.opened"),
                version.value(),
                Instant.now().minusSeconds(30),
                FoundBy.WEBHOOK,
                null,
                null);
    }

    private void captureFingerprint(Result result, String digest) {
        var row = pinnedPractices
                .findByWorkspaceIdAndReviewIdAndPracticeId(
                        result.getWorkspaceId(), result.getReviewId(), result.getPracticeId())
                .orElseThrow();
        var facts = json.createObjectNode();
        facts.putObject("sourceFingerprints").put("scm.pull-request.core", digest);
        row.setCaptureDecision(facts);
        pinnedPractices.saveAndFlush(row);
    }

    @Test
    void shouldEndCurrentResultsWhenAnScmChangeEventIsRecordedWithoutEndingLaterResultsOnReplay() {
        var input = eventInput();
        var at = input.occurredAt().truncatedTo(ChronoUnit.MICROS);
        var current = data.result(scenario, ResultOutcome.NOT_MET, at.minusSeconds(30));
        captureFingerprint(current, "a".repeat(64));
        var source = productItems.require(input.workspaceId(), input.itemId());
        doReturn(new ProductItemQuery.FingerprintRead(
                        Map.of(new SourceKind("scm.pull-request.core"), "b".repeat(64)), null))
                .when(productItems)
                .read(eq(source), anySet(), any(), isNull());
        var other = data.scenario();
        var untouched = data.result(other, ResultOutcome.MET, at.minusSeconds(30));
        var changed = new ItemEventInput(
                input.workspaceId(),
                input.itemId(),
                new ItemEventName("scm.pull_request.edited"),
                Objects.requireNonNull(input.itemVersion()),
                at,
                input.foundBy(),
                input.actorUserId(),
                input.requestedById());
        var reconciledAfter = Instant.now();
        var eventId = itemIndex.record(changed);
        var ended = results.findById(current.getId()).orElseThrow();
        assertThat(ended.getEndReason()).isEqualTo(ResultEndReason.WORK_CHANGED);
        assertThat(ended.getEndedAt()).isAfterOrEqualTo(reconciledAfter);
        assertThat(results.findById(untouched.getId()).orElseThrow().getEndedAt())
                .isNull();
        var later = data.result(
                scenario,
                ResultOutcome.MET,
                at.plusSeconds(1),
                at.plusSeconds(1),
                Objects.requireNonNull(input.itemVersion()));
        captureFingerprint(later, "b".repeat(64));
        new TransactionTemplate(transactions)
                .executeWithoutResult(ignored -> publishedEvents.publishEvent(
                        new ItemEventRecorded(changed.workspaceId(), eventId, changed.itemId())));
        assertThat(results.findById(later.getId()).orElseThrow().getEndedAt()).isNull();
        assertThat(results.findById(current.getId()).orElseThrow().getEndedAt()).isEqualTo(ended.getEndedAt());
    }

    @Test
    void shouldKeepANewerResultCurrentWhenAnOlderRecordedScmEventIsDelivered() {
        var input = eventInput();
        var orderedAt = input.occurredAt().plusSeconds(1);
        var current = data.result(
                scenario, ResultOutcome.MET, orderedAt, orderedAt, Objects.requireNonNull(input.itemVersion()));
        var eventId = UUID.randomUUID();
        new TransactionTemplate(transactions).executeWithoutResult(ignored -> {
            eventRows.insertIfAbsent(
                    eventId,
                    input.workspaceId(),
                    input.itemId(),
                    input.name().value(),
                    Objects.requireNonNull(input.itemVersion()),
                    null,
                    input.occurredAt(),
                    input.foundBy().name(),
                    input.actorUserId(),
                    input.requestedById(),
                    null,
                    null,
                    null);
            publishedEvents.publishEvent(new ItemEventRecorded(input.workspaceId(), eventId, input.itemId()));
        });
        assertThat(eventRows
                        .findByIdAndWorkspaceId(eventId, input.workspaceId())
                        .map(OccasionHistory::of)
                        .orElseThrow()
                        .getState())
                .isEqualTo(ItemEventState.STARTED);
        assertThat(results.findById(current.getId()).orElseThrow().getEndedAt()).isNull();
    }

    @Test
    void shouldEndCurrentResultsAsRemovedWhenAnScmDeletionIsRecorded() {
        var kind = new ItemKind("scm.issue");
        scenario = data.scenario(
                kind,
                DefinitionTestFixtures.definition(kind, "Explain the issue", "Explain the requested work.", null));
        var at = Instant.now().truncatedTo(ChronoUnit.MICROS);
        var current = data.result(scenario, ResultOutcome.MET, at.minusSeconds(30));
        var workspace = scenario.workspace().getId();
        var item = scenario.item().getId();
        var eventId = Objects.requireNonNull(new TransactionTemplate(transactions).execute(ignored -> {
            itemIndex.remove(workspace, item, at);
            return itemIndex.record(new ItemEventInput(
                    workspace,
                    item,
                    new ItemEventName("scm.issue.deleted"),
                    Objects.requireNonNull(current.getItemVersion()),
                    at,
                    FoundBy.WEBHOOK,
                    null,
                    null));
        }));
        var ended = results.findById(current.getId()).orElseThrow();
        assertThat(ended.getEndReason()).isEqualTo(ResultEndReason.REMOVED);
        assertThat(ended.getEndedAt()).isAfterOrEqualTo(at);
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
        var ref = productItems.require(workspace, input.itemId());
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
                Map.of(
                        "practiceModelCalls",
                        JsonNodeFactory.instance.numberNode(36L),
                        "practiceOutputTokens",
                        JsonNodeFactory.instance.numberNode(48000L)));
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
        when(budget.canRequest(input.workspaceId(), ReviewKind.ITEM, null)).thenReturn(false);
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
        var laterAt = Instant.now();
        var later =
                data.result(scenario, ResultOutcome.MET, laterAt, laterAt, Objects.requireNonNull(input.itemVersion()));
        when(budget.canRequest(input.workspaceId(), ReviewKind.ITEM, null)).thenReturn(true);
        new TransactionTemplate(transactions)
                .executeWithoutResult(ignored ->
                        publishedEvents.publishEvent(new ItemEventOffered(input.workspaceId(), id, input.itemId())));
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
        assertThat(results.findById(later.getId()).orElseThrow().getEndedAt()).isNull();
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
    void shouldRejectAnUnmonitoredRepositoryAsIneligible() {
        long workspace = scenario.workspace().getId();
        long itemId = jdbc.sql("""
            INSERT INTO item(workspace_id,kind,source_id,created_at)
            VALUES (:workspace,'scm.repository',:source,now()) RETURNING id
            """)
                .param("workspace", workspace)
                .param("source", scenario.item().getSourceId())
                .query(Long.class)
                .single();
        var ref = productItems.require(workspace, itemId);
        var pinned = ItemFixtures.snapshot(ref, Map.of("defaultBranch", "main"))
                .version(new ItemVersion("a".repeat(40), null))
                .build();
        doReturn(pinned).when(productItems).pin(eq(ref), isNull());
        when(budget.canRequest(workspace, ReviewKind.SCAN, BigDecimal.ONE)).thenReturn(true);
        var request = ReviewRequest.builder()
                .workspaceId(workspace)
                .itemId(itemId)
                .kind(ReviewKind.SCAN)
                .budgetUsd(BigDecimal.ONE)
                .origin(ReviewOrigin.REQUEST)
                .requestedById(scenarioAccountId)
                .requestKey(UUID.randomUUID())
                .requestDigest("b".repeat(64))
                .practiceIds(List.of())
                .build();
        assertThatThrownBy(() -> service.request(request))
                .isInstanceOfSatisfying(ReviewRequestRejected.class, refusal -> {
                    assertThat(refusal.reason()).isEqualTo(ReviewRequestRejected.Reason.ITEM_INELIGIBLE);
                    assertThat(refusal.getStatusCode().value()).isEqualTo(422);
                });
        assertThat(reviews.findByWorkspaceIdAndItemIdOrderByOrderedAtDescIdDesc(workspace, itemId))
                .isEmpty();
    }

    @Test
    void shouldSettleAPermanentEventVersionConflictWithoutCreatingAReview() {
        var input = eventInput();
        var ref = productItems.require(input.workspaceId(), input.itemId());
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
    void shouldPublishCompletionOnlyForCompletedReviewOutcomesWithAdmittedResults(ReviewStatus status) {
        var pending = admissions.pending(scenario, Instant.now(), scenarioAccountId);
        admit(pending, ResultOutcome.MET);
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
        running(pending, 1);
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
        admit(pending, ResultOutcome.MET);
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

    @Test
    void shouldCallAStalePracticeReplacedOnlyWhenANewerReviewMeasuredIt() {
        var pending = admissions.pending(scenario, Instant.now(), scenarioAccountId);
        running(pending, 0);
        // A push ordered a newer review of the same work, which judged the practice.
        var newer = admissions.pending(scenario, pending.review().getOrderedAt().plusSeconds(60), scenarioAccountId);
        admit(newer, ResultOutcome.MET);

        assertThat(staleStartReason(pending)).isEqualTo("REPLACED");
    }

    @Test
    void shouldCallAStalePracticeReplacedWhileANewerOpenReviewCanStillMeasureIt() {
        var pending = admissions.pending(scenario, Instant.now(), scenarioAccountId);
        running(pending, 0);
        // A push ordered a newer review of the same work, which selected the practice and is still queued. If it ends
        // without measuring the practice, the last review of the version asks for its follow-up.
        admissions.pending(scenario, pending.review().getOrderedAt().plusSeconds(60), scenarioAccountId);

        assertThat(staleStartReason(pending)).isEqualTo("REPLACED");
    }

    @Test
    void shouldCallAStalePracticeSourcesMovedWhenTheNewerReviewWasCancelled() {
        var pending = admissions.pending(scenario, Instant.now(), scenarioAccountId);
        running(pending, 0);
        // A newer review of the same work was ordered, then cancelled: it measures nothing.
        var newer = admissions.pending(scenario, pending.review().getOrderedAt().plusSeconds(60), scenarioAccountId);
        jdbcTemplate.update(
                "UPDATE review SET status='CANCELLED', stop_reason='CANCELLED', completed_at=now() WHERE id=?",
                newer.review().getId());

        assertThat(staleStartReason(pending)).isEqualTo("SOURCES_MOVED");
    }

    @Test
    void shouldCallAStalePracticeSourcesMovedWhenTheNewerReviewWithheldIt() {
        var pending = admissions.pending(scenario, Instant.now(), scenarioAccountId);
        running(pending, 0);
        // A newer review of the same work selected the practice, then withheld it: it measures nothing.
        var newer = admissions.pending(scenario, pending.review().getOrderedAt().plusSeconds(60), scenarioAccountId);
        long workspace = newer.review().getWorkspaceId();
        jdbcTemplate.update(
                "UPDATE review_practice SET status='WITHHELD', reason='CHECKS_PENDING' WHERE workspace_id=? AND review_id=?",
                workspace,
                newer.review().getId());
        jdbcTemplate.update(
                "UPDATE review_item SET state='WITHHELD', reason='CHECKS_PENDING', job_id=NULL"
                        + " WHERE workspace_id=? AND review_id=?",
                workspace,
                newer.review().getId());

        assertThat(staleStartReason(pending))
                .as("the newer review still selects the practice but never measures it")
                .isEqualTo("SOURCES_MOVED");
    }

    /** Starts the review's practice after its pinned source moved and returns the reason that withholds it. */
    private @Nullable String staleStartReason(ReviewAdmissionData.Pending pending) {
        var ref = productItems.require(
                pending.review().getWorkspaceId(), scenario.item().getId());
        var kind = new SourceKind("scm.pull-request.core");
        var capture = pinnedPractices
                .findByWorkspaceIdAndReviewIdAndPracticeId(
                        pending.review().getWorkspaceId(),
                        pending.review().getId(),
                        scenario.practice().getId())
                .orElseThrow();
        var facts = json.createObjectNode();
        facts.putObject("sourceFingerprints").put(kind.value(), "a".repeat(64));
        capture.setCaptureDecision(facts);
        pinnedPractices.saveAndFlush(capture);
        doReturn(new ProductItemQuery.FingerprintRead(Map.of(kind, "b".repeat(64)), null))
                .when(productItems)
                .read(eq(ref), anySet(), any(), isNull());
        var id = new ReviewAssignmentId(
                pending.review().getId(), scenario.practice().getId(), ref.itemId());

        assertThat(reviewFreshness.start(
                        ref.workspaceId(),
                        id,
                        pending.jobId(),
                        0,
                        reviewFreshness.startCurrentness(ref.workspaceId(), id)))
                .isFalse();
        return memberRows
                .findByWorkspaceIdAndReviewIdAndPracticeIdAndItemId(
                        ref.workspaceId(), id.reviewId(), id.practiceId(), id.itemId())
                .orElseThrow()
                .getReason();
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
        admit(requested, ResultOutcome.MET);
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
            admit(pending, ResultOutcome.MET);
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
                .level(pinned.getLevel())
                .status(ReviewPracticeStatus.QUEUED)
                .itemsListed(1)
                .listingComplete(true)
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
        admit(newer, ResultOutcome.MET);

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
        admit(newer, ResultOutcome.MET);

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

    /** A newer review that ended without measuring the practice takes nothing over, so the stale start owes it. */
    @Test
    void shouldCallAStalePracticeSourcesMovedWhenTheNewerReviewEndedWithoutMeasuringIt() {
        var pending = admissions.pending(scenario, Instant.now(), scenarioAccountId);
        running(pending, 0);
        var ref = productItems.require(
                pending.review().getWorkspaceId(), scenario.item().getId());
        var kind = new SourceKind("scm.pull-request.core");
        var capture = pinnedPractices
                .findByWorkspaceIdAndReviewIdAndPracticeId(
                        pending.review().getWorkspaceId(),
                        pending.review().getId(),
                        scenario.practice().getId())
                .orElseThrow();
        var facts = json.createObjectNode();
        facts.putObject("sourceFingerprints").put(kind.value(), "a".repeat(64));
        capture.setCaptureDecision(facts);
        pinnedPractices.saveAndFlush(capture);
        doReturn(new ProductItemQuery.FingerprintRead(Map.of(kind, "b".repeat(64)), null))
                .when(productItems)
                .read(eq(ref), anySet(), any(), isNull());
        // A newer review of the same work reached its deadline before it ran the practice.
        var newer = admissions.pending(scenario, pending.review().getOrderedAt().plusSeconds(60), scenarioAccountId);
        withholdEveryPractice(newer, "NOT_RUN");
        jdbcTemplate.update(
                "UPDATE review SET status='PARTIAL', stop_reason='DEADLINE', completed_at=now() WHERE id=?",
                newer.review().getId());
        var id = new ReviewAssignmentId(
                pending.review().getId(), scenario.practice().getId(), ref.itemId());

        assertThat(reviewFreshness.start(
                        ref.workspaceId(),
                        id,
                        pending.jobId(),
                        0,
                        reviewFreshness.startCurrentness(ref.workspaceId(), id)))
                .isFalse();

        assertThat(memberRows
                        .findByWorkspaceIdAndReviewIdAndPracticeIdAndItemId(
                                ref.workspaceId(), id.reviewId(), id.practiceId(), id.itemId())
                        .orElseThrow()
                        .getReason())
                .isEqualTo("SOURCES_MOVED");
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

    /** The model has run and is paid, so only a scope that no longer covers the work or its author withholds a result. */
    @ParameterizedTest
    @CsvSource({"another setting, ''", "repository, OUTSIDE_REVIEW_SCOPE", "person, OUTSIDE_REVIEW_SCOPE"})
    void shouldAdmitTheResultOfARunningReviewUnlessTheChangedReviewSettingForbidsIt(String changed, String reason) {
        long workspace = scenario.workspace().getId();
        var pending = admissions.pending(scenario, Instant.now(), scenarioAccountId);
        // An item never changes its parent, so the test sets it past the guard.
        new TransactionTemplate(transactions).executeWithoutResult(ignored -> {
            jdbcTemplate.execute("SET LOCAL session_replication_role = 'replica'");
            jdbcTemplate.update("""
                WITH repository AS (INSERT INTO item(workspace_id,kind,source_id,created_at)
                  VALUES (?,'scm.repository',4242,now()) RETURNING id)
                UPDATE item SET parent_id=(SELECT id FROM repository) WHERE workspace_id=? AND id=?
                """, workspace, workspace, scenario.item().getId());
        });

        PostgreSQLTestContainer.ownerJdbc()
                .update(
                        switch (changed) {
                            case "repository" ->
                                "UPDATE review_settings SET review_scope_repositories='SELECTED' WHERE workspace_id=?";
                            case "person" ->
                                "UPDATE review_settings SET review_scope_people='SELECTED' WHERE workspace_id=?";
                            default -> "UPDATE feedback_settings SET pause_count=pause_count+1 WHERE workspace_id=?";
                        },
                        workspace);
        var receipt = admit(pending, ResultOutcome.MET);

        assertThat(receipt.resultIds()).hasSize(reason.isEmpty() ? 1 : 0);
        assertThat(receipt.withheldItems())
                .extracting(withheld -> withheld.reason())
                .containsExactlyElementsOf(reason.isEmpty() ? List.of() : List.of(reason));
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
        admit(pending, ResultOutcome.MET);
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
        admit(pending, ResultOutcome.MET);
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
        assertThat(RuntimeJobTestData.updateJobs(
                        jdbcTemplate,
                        "UPDATE review_job SET status=?,processing_status='DONE',completed_at=now()"
                                + " WHERE workspace_id=? AND id=?",
                        ReviewJobStatus.COMPLETED.name(),
                        scenario.workspace().getId(),
                        pending.jobId()))
                .hasSize(1);
        when(runtime.activeJobIds(scenario.workspace().getId(), pending.review().getId()))
                .thenReturn(Set.of());
        when(runtime.unsettledJobIds(
                        scenario.workspace().getId(), pending.review().getId()))
                .thenReturn(Set.of());
    }

    @ParameterizedTest
    @EnumSource(Membership.WorkspaceRole.class)
    void shouldReportTheServerReviewDetailsPermissionForTheEffectiveWorkspaceRole(Membership.WorkspaceRole role) {
        long workspaceId = scenario.workspace().getId();
        var ref = productItems.require(workspaceId, scenario.item().getId());
        var url = "https://github.com/example/project/pull/1";
        doReturn(Optional.of(ref)).when(productItems).atUrl(workspaceId, url);
        doReturn(ItemFixtures.snapshot(ref, Map.of()).build())
                .when(productItems)
                .pin(eq(ref), isNull());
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
