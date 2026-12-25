package de.tum.cit.aet.hephaestus.reviews.result;

import static de.tum.cit.aet.hephaestus.reviews.result.ResultTestFixtures.facts;
import static de.tum.cit.aet.hephaestus.reviews.result.ResultTestFixtures.resultBuilder;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountMembershipQuery;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderFixtures;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.agentruns.context.CapturedSourceFingerprints;
import de.tum.cit.aet.hephaestus.agentruns.spi.HistoryCustody;
import de.tum.cit.aet.hephaestus.agentruns.spi.HistoryCustodyQuery;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackResponseService;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackHistoryQuery;
import de.tum.cit.aet.hephaestus.operations.settings.spi.ReviewHistoryStart;
import de.tum.cit.aet.hephaestus.practices.DefinitionTestFixtures;
import de.tum.cit.aet.hephaestus.practices.PracticeDefinition;
import de.tum.cit.aet.hephaestus.practices.PracticeQuestion;
import de.tum.cit.aet.hephaestus.practices.PracticeVersionRepository;
import de.tum.cit.aet.hephaestus.practices.PracticeVersionService;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewPracticeQueries;
import de.tum.cit.aet.hephaestus.reviews.context.JobFolderIndexBuilder;
import de.tum.cit.aet.hephaestus.reviews.job.RuntimeJobTestData;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.model.ResultFacts;
import de.tum.cit.aet.hephaestus.reviews.review.ProductItemQuery;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewAdmissionData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewItemRepository;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewLookupData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewPracticeRepository;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRepository;
import de.tum.cit.aet.hephaestus.reviews.review.TeamReviewRows;
import de.tum.cit.aet.hephaestus.reviews.spi.AssessmentPort;
import de.tum.cit.aet.hephaestus.reviews.spi.Currentness;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackResolution;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultEndReason;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultHistoryEntry;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultHistoryQuery;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultMarkKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultSort;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAttemptGuard;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewBudget;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewContextResults;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewListSort;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewModelBindings;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewRuntimeQuery;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.OwnMock;
import de.tum.cit.aet.hephaestus.testconfig.OwnSpy;
import de.tum.cit.aet.hephaestus.testconfig.ReviewHistoryStartRows;
import de.tum.cit.aet.hephaestus.testconfig.SqlStatementCounter;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.evidence.SourceKind;
import de.tum.cit.aet.hephaestus.work.evidence.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.work.evidence.capture.CaptureRequest;
import de.tum.cit.aet.hephaestus.work.item.ItemRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.IssueRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemService;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemRegistration;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Predicate;
import java.util.function.Supplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

class ResultHistoryIntegrationTest extends BaseIntegrationTest {
    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    ReviewIntegrationData data;

    @Autowired
    ReviewLookupData lookup;

    @Autowired
    ItemRepository itemRows;

    @Autowired
    IssueRepository issues;

    @OwnSpy
    ProductItemQuery productItems;

    @Autowired
    ItemIndexService index;

    @Autowired
    JsonMapper json;

    @Autowired
    ResultHistoryQuery history;

    @Autowired
    AssessmentPort assessments;

    @Autowired
    ReviewContextResults contextResults;

    @Autowired
    ReviewAdmissionData admissions;

    @Autowired
    ResultRepository read;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    SqlStatementCounter statements;

    @Autowired
    ResultMarkService marks;

    @Autowired
    FeedbackResponseService responses;

    @Autowired
    FeedbackHistoryQuery feedbackHistory;

    @Autowired
    IdentityRepository identities;

    @Autowired
    IdentityProviderRepository identityProviders;

    @Autowired
    PracticeVersionService versions;

    @Autowired
    PracticeVersionRepository historicalVersions;

    @OwnMock
    ResultSourceAuthorization authorization;

    @Autowired
    ReviewItemRepository assignments;

    @Autowired
    ApplicationContext beans;

    @OwnMock
    HistoryCustodyQuery custody;

    @OwnMock
    ReviewRuntimeQuery runtime;

    @OwnMock
    ReviewModelBindings models;

    @OwnMock
    ReviewBudget budget;

    @OwnMock
    ReviewAttemptGuard ownership;

    ReviewIntegrationData.Scenario scenario;

    long scenarioAccountId;

    @BeforeEach
    void setup() {
        databaseTestUtils.cleanDatabase();
        scenario = data.scenario();
        scenarioAccountId = Objects.requireNonNull(scenario.account().getId());
        decide(purpose -> true);
    }

    @Test
    void shouldScopeResultViewReviewReadsToTheWorkspace() {
        var own = data.result(scenario, ResultOutcome.NOT_MET, Instant.now());
        var foreign = data.result(data.scenario(), ResultOutcome.NOT_MET, Instant.now());
        long workspaceId = own.getWorkspaceId();
        var ownFacts = own.facts();
        assertThat(resultViews
                        .viewsOnDemand(workspaceId, List.of(ownFacts))
                        .getFirst()
                        .review()
                        .getId())
                .isEqualTo(own.getReviewId());

        // The result's foreign key prevents this mismatch in stored rows.
        var wrongReview =
                resultBuilder(own).reviewId(foreign.getReviewId()).build().facts();
        var mixedReviews = statements.measure(() -> assertThatThrownBy(
                        () -> resultViews.viewsOnDemand(workspaceId, List.of(ownFacts, wrongReview)))
                .isInstanceOf(NullPointerException.class));
        assertThat(mixedReviews.sql())
                .filteredOn(sql -> sql.contains(" from review "))
                .singleElement()
                .satisfies(sql -> assertThat(sql)
                        .containsPattern("\\bwhere\\b.*\\bworkspace_id\\s*=\\s*\\?")
                        .containsPattern("\\bwhere\\b.*\\bid\\s+in\\s*\\("));

        var mixedWorkspaces = statements.measure(() -> assertThatThrownBy(
                        () -> resultViews.viewsOnDemand(workspaceId, List.of(ownFacts, foreign.facts())))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Results do not belong to the workspace"));
        assertThat(mixedWorkspaces.sql()).noneMatch(sql -> sql.contains(" from review "));
    }

    /** The authorization answer of every row a history read checks: complete custody, permitted for some purposes. */
    void decide(Predicate<SourceUsePurpose> permitted) {
        var facts = new HistoryCustody(true, false, List.of(), List.of(), List.of(UUID.randomUUID()));
        // doAnswer, so that a second stubbing does not run the first answer.
        doAnswer(call -> {
                    Collection<ResultFacts> rows = call.getArgument(1);
                    SourceUsePurpose purpose = call.getArgument(2);
                    Map<UUID, ResultSourceAuthorization.Check> checks = new HashMap<>();
                    rows.forEach(row ->
                            checks.put(row.id(), new ResultSourceAuthorization.Check(facts, permitted.test(purpose))));
                    return checks;
                })
                .when(authorization)
                .checkAll(anyLong(), any(), any());
    }

    /** The history as the server reads it, with these capture times. */
    private ResultHistoryQueryService historyOver(ResultCaptureTimes captureTimes) {
        return new ResultHistoryQueryService(
                read,
                beans.getBean(ProblemRepository.class),
                beans.getBean(ResultMarkRepository.class),
                beans.getBean(ReviewPracticeQueries.class),
                beans.getBean(ReviewRepository.class),
                productItems,
                authorization,
                captureTimes,
                beans.getBean(ResultHistoryRepository.class),
                beans.getBean(AccountMembershipQuery.class),
                beans.getBean(ReviewHistoryStart.class));
    }

    /** A service that the test builds has no transaction of its own. */
    private <T> T readOnly(Supplier<T> query) {
        var transaction = new TransactionTemplate(transactionManager);
        transaction.setReadOnly(true);
        return Objects.requireNonNull(transaction.execute(status -> query.get()));
    }

    @Test
    void shouldDenyHistoryWhenMembershipIsNotActiveAndVisible() {
        var result = data.result(scenario, ResultOutcome.MET, Instant.now());
        assertHistoryReads(result, "a visible member", true);

        jdbc.update(
                "UPDATE membership SET hidden=true WHERE workspace_id=? AND account_id=?",
                result.getWorkspaceId(),
                scenarioAccountId);
        assertHistoryReads(result, "hidden", false);

        jdbc.update(
                "UPDATE membership SET hidden=false,left_at=now() WHERE workspace_id=? AND account_id=?",
                result.getWorkspaceId(),
                scenarioAccountId);
        assertHistoryReads(result, "left", false);

        jdbc.update(
                "UPDATE membership SET left_at=NULL WHERE workspace_id=? AND account_id=?",
                result.getWorkspaceId(),
                scenarioAccountId);
        assertHistoryReads(result, "a member again", true);

        jdbc.update("UPDATE account SET status='BLOCKED' WHERE id=?", scenarioAccountId);
        assertHistoryReads(result, "suspended", false);
    }

    private void assertHistoryReads(Result result, String reader, boolean allowed) {
        assertThat(history.forDeveloper(result.getWorkspaceId(), scenarioAccountId, Instant.EPOCH, 20))
                .as("history of %s", reader)
                .hasSize(allowed ? 1 : 0);
        assertThat(history.find(
                                result.getWorkspaceId(),
                                result.getId(),
                                scenarioAccountId,
                                SourceUsePurpose.OPERATOR_EVIDENCE_REVIEW)
                        .isPresent())
                .as("result of %s", reader)
                .isEqualTo(allowed);
    }

    @Test
    void shouldRefuseTheResultOfAColleagueFromTheNextReadAfterAnAdminLosesTheRole() {
        var result = data.result(scenario, ResultOutcome.NOT_MET, Instant.now());
        long workspace = result.getWorkspaceId();
        long admin = Objects.requireNonNull(jdbc.queryForObject(
                "INSERT INTO account (display_name, status) VALUES ('Former admin', 'ACTIVE') RETURNING id",
                Long.class));
        jdbc.update("INSERT INTO membership (workspace_id, account_id, role) VALUES (?, ?, 'ADMIN')", workspace, admin);
        assertThat(history.find(workspace, result.getId(), admin, SourceUsePurpose.OPERATOR_EVIDENCE_REVIEW))
                .isPresent();

        jdbc.update("UPDATE membership SET role='MEMBER' WHERE workspace_id=? AND account_id=?", workspace, admin);

        assertThat(history.find(workspace, result.getId(), admin, SourceUsePurpose.OPERATOR_EVIDENCE_REVIEW))
                .isEmpty();
    }

    @Test
    void historyRetainsMarkedAndEndedFactsWithoutResurrectingTheirClaims() {
        var old = data.result(scenario, ResultOutcome.MET, Instant.now().minusSeconds(120));
        data.end(old, Instant.now().minusSeconds(60));
        var current = data.operationalResult(scenario, ResultOutcome.NOT_MET, Instant.now());
        marks.create(
                current.getWorkspaceId(),
                current.getId(),
                ResultMarkKind.INCORRECT,
                scenarioAccountId,
                "The claim has the wrong basis");
        var rows = history.forDeveloper(scenario.workspace().getId(), scenarioAccountId, Instant.EPOCH, 20);
        assertThat(rows).extracting(ResultHistoryEntry::resultId).containsExactly(current.getId(), old.getId());
        assertThat(rows.getFirst().activeMarks()).containsExactly(ResultMarkKind.INCORRECT);
        assertThat(rows.getLast().endedAt()).isNotNull();
        assertThat(rows.getLast().endReason()).isEqualTo(ResultEndReason.REPLACED);
        assertThat(rows.getFirst().endedAt()).isNull();
        assertThat(rows.getFirst().endReason()).isNull();
    }

    @Test
    void shouldKeepAnAddressedResponseSeparateFromANewAssessmentUntilANewResultIsRecorded() {
        var provider =
                IdentityProviderFixtures.provider(identityProviders, IdentityProviderType.GITHUB, "https://github.com");
        var identity = new Identity();
        identity.setAccount(scenario.account());
        identity.setProviderId(Objects.requireNonNull(provider.getId()));
        identity.setProviderUserKey(Long.toString(scenarioAccountId));
        identities.saveAndFlush(identity);
        var at = Instant.now().minusSeconds(60).truncatedTo(ChronoUnit.MICROS);
        var negative = data.result(scenario, ResultOutcome.NOT_MET, at);
        long workspace = scenario.workspace().getId();
        var original = history.find(
                        workspace, negative.getId(), scenarioAccountId, SourceUsePurpose.CONVERSATIONAL_MENTORING)
                .orElseThrow();
        var feedbackId = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO feedback(id,workspace_id,review_id,item_id,person_account_id,destination,state,body,created_at,delivered_at)"
                        + " VALUES(?,?,?,?,?,'PRACTICE_PAGE','DELIVERED','Explain the purpose.',?,?)",
                feedbackId,
                workspace,
                negative.getReviewId(),
                negative.getItemId(),
                scenarioAccountId,
                Timestamp.from(at),
                Timestamp.from(at));
        jdbc.update(
                "INSERT INTO feedback_basis(id,workspace_id,feedback_id,result_id,person_account_id,ordinal) VALUES(?,?,?,?,?,0)",
                UUID.randomUUID(),
                workspace,
                feedbackId,
                negative.getId(),
                scenarioAccountId);
        var response = responses.respond(
                workspace, feedbackId, scenarioAccountId, FeedbackResolution.ADDRESSED, null, "Added the purpose.");
        assertThat(response.resolution()).isEqualTo(FeedbackResolution.ADDRESSED);
        var responseAt = Objects.requireNonNull(response.createdAt()).truncatedTo(ChronoUnit.MICROS);
        assertThat(responseAt).isAfter(original.recordedAt());
        var recheckAt = responseAt.plusMillis(1);

        assertOnlyRecorded(original, feedbackId, "no recheck");
        var pending = admissions.pending(scenario, recheckAt, scenarioAccountId);
        assertThat(pending.review().getOrderedAt()).isAfter(responseAt);
        for (var status : List.of("QUEUED", "RUNNING", "FAILED")) {
            RuntimeJobTestData.updateJobs(
                    jdbc,
                    "UPDATE review_job SET status=?,completed_at=CASE WHEN ? IN ('QUEUED','RUNNING') THEN NULL"
                            + " ELSE now() END WHERE workspace_id=? AND id=?",
                    status,
                    status,
                    workspace,
                    pending.jobId());
            assertOnlyRecorded(original, feedbackId, "recheck " + status);
        }
        admissions.removeRuntime(pending);
        jdbc.update(
                "UPDATE review SET status='QUEUED' WHERE workspace_id=? AND id=?",
                workspace,
                pending.review().getId());
        assertOnlyRecorded(original, feedbackId, "recheck without a job");
        assertThat(read.findByWorkspaceIdAndReviewIdOrderByRecordedAtAscIdAsc(
                        workspace, pending.review().getId()))
                .isEmpty();

        var completedAt = recheckAt.plusMillis(1);
        data.end(negative, completedAt);
        var later = data.result(scenario, ResultOutcome.MET, completedAt);
        assertThat(later.getRecordedAt()).isAfter(responseAt).isAfter(recheckAt);
        assertThat(history.forDeveloper(workspace, scenarioAccountId, Instant.EPOCH, 20))
                .extracting(ResultHistoryEntry::resultId)
                .containsExactly(later.getId(), negative.getId());
        var previous = history.find(
                        workspace, negative.getId(), scenarioAccountId, SourceUsePurpose.CONVERSATIONAL_MENTORING)
                .orElseThrow();
        assertThat(previous.outcome()).isEqualTo(ResultOutcome.NOT_MET);
        assertThat(previous.summary()).isEqualTo(original.summary());
        assertThat(previous.explanation()).isEqualTo(original.explanation());
        assertThat(previous.recordedAt()).isEqualTo(original.recordedAt());
        assertThat(previous.endedAt()).isEqualTo(completedAt);
        assertThat(previous.endReason()).isEqualTo(ResultEndReason.REPLACED);
        assertThat(history.find(workspace, later.getId(), scenarioAccountId, SourceUsePurpose.CONVERSATIONAL_MENTORING)
                        .orElseThrow()
                        .reviewId())
                .isEqualTo(later.getReviewId())
                .isNotEqualTo(original.reviewId());
    }

    /** The addressed response and the one recorded assessment, as they were before the recheck. */
    private void assertOnlyRecorded(ResultHistoryEntry original, UUID feedbackId, String state) {
        long workspace = scenario.workspace().getId();
        var response =
                feedbackHistory.find(workspace, feedbackId, scenarioAccountId).orElseThrow();
        assertThat(response.resolution()).as(state).isEqualTo(FeedbackResolution.ADDRESSED);
        assertThat(response.resultIds()).as(state).containsExactly(original.resultId());
        assertThat(history.forDeveloper(workspace, scenarioAccountId, Instant.EPOCH, 20))
                .as(state)
                .singleElement()
                .satisfies(recorded -> {
                    assertThat(recorded.resultId()).isEqualTo(original.resultId());
                    assertThat(recorded.reviewId()).isEqualTo(original.reviewId());
                    assertThat(recorded.outcome()).isEqualTo(ResultOutcome.NOT_MET);
                    assertThat(recorded.summary()).isEqualTo(original.summary());
                    assertThat(recorded.explanation()).isEqualTo(original.explanation());
                    assertThat(recorded.itemVersion()).isEqualTo(original.itemVersion());
                    assertThat(recorded.recordedAt()).isEqualTo(original.recordedAt());
                    assertThat(recorded.endedAt()).isNull();
                });
        assertThat(read.findByWorkspaceIdAndItemIdAndEndedAtIsNull(
                        workspace, scenario.item().getId()))
                .as(state)
                .extracting(Result::getId)
                .containsExactly(original.resultId());
    }

    @Test
    void pinnedCriteriaAndVersionDoNotChangeWhenCurrentDefinitionChanges() {
        var result = data.result(scenario, ResultOutcome.NOT_MET, Instant.now());
        var original = DefinitionTestFixtures.definition();
        var changed = new PracticeDefinition(
                original.name(),
                original.reviewOn(),
                original.appliesWhen(),
                original.about(),
                original.reads(),
                original.reviewedBy(),
                "Use the newly revised standard.",
                original.script(),
                original.scan(),
                original.lineNotes(),
                original.guidance(),
                null);
        versions.append(scenario.practice(), changed, scenarioAccountId);
        var entry = history.find(
                        result.getWorkspaceId(),
                        result.getId(),
                        scenarioAccountId,
                        SourceUsePurpose.OPERATOR_EVIDENCE_REVIEW)
                .orElseThrow();
        assertThat(entry.practiceVersion()).isEqualTo(1);
        assertThat(entry.practiceName()).isEqualTo(original.name());
        var criteria = entry.criteria();
        assertThat(criteria).isNotNull();
        assertThat(criteria.asString()).isEqualTo(original.criteria());
    }

    @Test
    void deniedSourceLeavesExplicitlyUnavailableMetadataForContext() {
        var result = data.result(scenario, ResultOutcome.NOT_MET, Instant.now());
        decide(purpose -> false);
        var row = history.forDeveloper(result.getWorkspaceId(), scenarioAccountId, Instant.EPOCH, 10)
                .getFirst();
        assertThat(row.resultId()).isEqualTo(result.getId());
        assertThat(row.copyAuthorityComplete()).isFalse();
        assertThat(row.summary()).isNull();
        assertThat(row.evidence()).isNull();
        assertThat(history.find(
                        result.getWorkspaceId(),
                        result.getId(),
                        scenarioAccountId,
                        SourceUsePurpose.OPERATOR_EVIDENCE_REVIEW))
                .isEmpty();
    }

    @Test
    void returnedJsonCannotMutateTheStoredHistorySnapshot() {
        var result = data.result(scenario, ResultOutcome.NOT_MET, Instant.now());
        var row = history.find(
                        result.getWorkspaceId(),
                        result.getId(),
                        scenarioAccountId,
                        SourceUsePurpose.OPERATOR_EVIDENCE_REVIEW)
                .orElseThrow();
        var evidence = row.evidence();
        assertThat(evidence).isNotNull();
        ((ObjectNode) evidence).put("privateMutation", true);
        var unchanged = row.evidence();
        assertThat(unchanged).isNotNull();
        assertThat(unchanged.has("privateMutation")).isFalse();
    }

    @Test
    void shouldRefuseOperatorOnlyProofInAConversationRead() {
        var result = data.result(scenario, ResultOutcome.NOT_MET, Instant.now());
        decide(purpose -> purpose != SourceUsePurpose.CONVERSATIONAL_MENTORING);
        assertThat(history.find(
                        result.getWorkspaceId(),
                        result.getId(),
                        scenarioAccountId,
                        SourceUsePurpose.OPERATOR_EVIDENCE_REVIEW))
                .isPresent();
        assertThat(history.find(
                        result.getWorkspaceId(),
                        result.getId(),
                        scenarioAccountId,
                        SourceUsePurpose.CONVERSATIONAL_MENTORING))
                .isEmpty();
    }

    @Test
    void shouldLimitPrivatePurposeReadsToTheFrozenDeveloperEvenForAnAdmin() {
        var otherDeveloper = data.member(scenario.workspace().getId());
        var other = new ReviewIntegrationData.Scenario(
                scenario.workspace(), otherDeveloper, scenario.practice(), scenario.item());
        var result = data.result(other, ResultOutcome.NOT_MET, Instant.now());
        assertThat(history.find(
                        result.getWorkspaceId(),
                        result.getId(),
                        scenarioAccountId,
                        SourceUsePurpose.OPERATOR_EVIDENCE_REVIEW))
                .isPresent();
        assertThat(history.find(
                        result.getWorkspaceId(),
                        result.getId(),
                        scenarioAccountId,
                        SourceUsePurpose.CONVERSATIONAL_MENTORING))
                .isEmpty();
        assertThat(history.find(
                        result.getWorkspaceId(),
                        result.getId(),
                        scenarioAccountId,
                        SourceUsePurpose.AUTOMATED_PRACTICE_REVIEW))
                .isEmpty();
    }

    /** The check behind a problem link in an answer: the age of the result does not matter, who may read it does. */
    @Test
    void shouldReadTheResultOfAProblemWhenNewerResultsFillTheList() {
        long workspace = scenario.workspace().getId();
        var now = Instant.now();
        var oldest = data.result(scenario, ResultOutcome.NOT_MET, now.minus(200, ChronoUnit.DAYS));
        data.end(oldest, now.minus(199, ChronoUnit.DAYS));
        for (int newer = 3; newer > 0; newer--) {
            var result = data.result(scenario, ResultOutcome.MET, now.minusSeconds(newer));
            data.end(result, now);
        }
        assertThat(assessments
                        .observations(workspace, scenarioAccountId, Instant.EPOCH, 3)
                        .entries())
                .hasSize(3)
                .extracting(AssessmentPort.Observation::resultId)
                .doesNotContain(oldest.getId());

        assertThat(assessments.observationOfProblem(workspace, scenarioAccountId, problemOf(oldest)))
                .get()
                .extracting(AssessmentPort.Observation::resultId)
                .isEqualTo(oldest.getId());
    }

    @Test
    void shouldNotReadTheResultOfAProblemThatTheDeveloperMayNotRead() {
        long workspace = scenario.workspace().getId();
        var result = data.result(scenario, ResultOutcome.NOT_MET, Instant.now());
        assertProblemReads(workspace, scenarioAccountId, result, "the developer", true);

        long colleague = Objects.requireNonNull(data.member(workspace).getId());
        assertProblemReads(workspace, colleague, result, "colleague", false);

        long other = data.scenario().workspace().getId();
        jdbc.update(
                "INSERT INTO membership(workspace_id, account_id, role) VALUES (?, ?, 'MEMBER')",
                other,
                scenarioAccountId);
        assertProblemReads(other, scenarioAccountId, result, "another workspace", false);

        decide(purpose -> false);
        assertProblemReads(workspace, scenarioAccountId, result, "withdrawn source", false);
        decide(purpose -> true);

        jdbc.update(
                "UPDATE membership SET left_at=now() WHERE workspace_id=? AND account_id=?",
                workspace,
                scenarioAccountId);
        assertProblemReads(workspace, scenarioAccountId, result, "left", false);
        jdbc.update(
                "UPDATE membership SET left_at=NULL WHERE workspace_id=? AND account_id=?",
                workspace,
                scenarioAccountId);
        assertProblemReads(workspace, scenarioAccountId, result, "the developer again", true);

        var rows = new TeamReviewRows(JdbcClient.create(jdbc));
        rows.readBy(result.getReviewId(), rows.team(workspace, scenarioAccountId));
        assertProblemReads(workspace, scenarioAccountId, result, "team review", false);
    }

    private void assertProblemReads(long workspace, long reader, Result result, String restriction, boolean allowed) {
        assertThat(assessments
                        .observationOfProblem(workspace, reader, problemOf(result))
                        .isPresent())
                .as(restriction)
                .isEqualTo(allowed);
    }

    private UUID problemOf(Result result) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT id FROM problem WHERE workspace_id = ? AND result_id = ?",
                UUID.class,
                result.getWorkspaceId(),
                result.getId()));
    }

    /** The review's own creation decides, not when its results or feedback came. A review reads its own records. */
    @Test
    void shouldReadAsContextTheReviewsOfTheWorkspaceCreatedFromTheHistoryStartAndTheReaderItself() {
        var start = Instant.now().minusSeconds(60).truncatedTo(ChronoUnit.MILLIS);
        long workspaceId = scenario.workspace().getId();
        var crossing = data.result(scenario, ResultOutcome.NOT_MET, start.minusSeconds(1), start.plusSeconds(1));
        var later = data.result(data.onOtherWork(scenario), ResultOutcome.NOT_MET, start.plusSeconds(2));
        var foreign = data.result(data.scenario(), ResultOutcome.NOT_MET, start.plusSeconds(2));
        var reviews = List.of(crossing.getReviewId(), later.getReviewId(), foreign.getReviewId());

        ReviewHistoryStartRows.during(transactionManager, jdbc, start, () -> {
            assertThat(history.reviewsReadAsContext(workspaceId, UUID.randomUUID(), reviews))
                    .containsExactly(later.getReviewId());
            assertThat(history.reviewsReadAsContext(workspaceId, crossing.getReviewId(), reviews))
                    .as("for the review that crosses the start")
                    .containsExactlyInAnyOrder(crossing.getReviewId(), later.getReviewId());
            assertThat(contextResults.readAsContext(workspaceId, UUID.randomUUID(), List.of(later, crossing)))
                    .containsExactly(later);
        });
    }

    @Test
    void anotherWorkspaceCannotReadTheResultByIdOrItem() {
        var result = data.result(scenario, ResultOutcome.NOT_MET, Instant.now());
        var foreign = data.scenario();
        assertThat(history.find(
                        foreign.workspace().getId(),
                        result.getId(),
                        Objects.requireNonNull(foreign.account().getId()),
                        SourceUsePurpose.OPERATOR_EVIDENCE_REVIEW))
                .isEmpty();
        assertThat(history.forItem(foreign.workspace().getId(), result.getItemId(), result.getPracticeId(), 20))
                .isEmpty();
    }

    @Test
    void shouldReadTheWorkspaceStandardThatExistedAtTheHistoricalEdge() {
        long workspace = scenario.workspace().getId();
        long practiceId = scenario.practice().getId();
        long originalId =
                Objects.requireNonNull(scenario.practice().getCurrentVersion().getId());
        var edge = Instant.now();
        var definition = DefinitionTestFixtures.definition();
        var changed = new PracticeDefinition(
                definition.name(),
                definition.reviewOn(),
                definition.appliesWhen(),
                definition.about(),
                definition.reads(),
                definition.reviewedBy(),
                "A different review standard.",
                definition.script(),
                definition.scan(),
                definition.lineNotes(),
                definition.guidance(),
                null);
        var appended = versions.append(scenario.practice(), changed, scenarioAccountId);
        var foreign = data.scenario();
        var ids = List.of(practiceId, foreign.practice().getId());
        assertThat(historicalVersions.findAt(workspace, ids, edge))
                .extracting(v -> v.id())
                .containsExactly(originalId);
        assertThat(historicalVersions.findAt(workspace, ids, Instant.now()))
                .extracting(v -> v.id())
                .containsExactly(appended.getId());
    }

    @Test
    void shouldReportADifferentStoredWorkVersionWithoutEndingTheResultWhenOnlyTheDescriptionChanged() {
        var work = monitoredPullRequest();
        var recorded = data.result(work, ResultOutcome.NOT_MET, Instant.now(), Instant.now(), storedVersion(work));
        assertStoredWorkVersion(recorded, "SAME");
        assertStillAsRecorded(recorded);

        var pull = issues.findById(Objects.requireNonNull(work.item().getSourceId()))
                .orElseThrow();
        pull.setBody("Description that now explains why");
        issues.saveAndFlush(pull);
        assertThat(storedVersion(work)).isNotEqualTo(recorded.getItemVersion());
        // No event reconciled the edit, so only the history read could end the result.
        assertStillAsRecorded(recorded);
        assertStoredWorkVersion(recorded, "DIFFERENT");
        assertStillAsRecorded(recorded);
    }

    @Test
    void shouldReportAnUnknownStoredWorkVersionWhenTheKindHasNoComparableVersion() {
        var ref = index.upsert(new ItemRegistration(
                scenario.workspace().getId(),
                new ItemKind("slack.thread"),
                ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE),
                null,
                null));
        var thread = new ReviewIntegrationData.Scenario(
                scenario.workspace(),
                scenario.account(),
                scenario.practice(),
                itemRows.findById(ref.itemId()).orElseThrow());
        var recorded = data.result(thread, ResultOutcome.NOT_MET, Instant.now(), Instant.now(), "opaque-thread");
        assertStoredWorkVersion(recorded, "UNKNOWN");
        assertStillAsRecorded(recorded);
    }

    @Test
    void shouldReportAnUnknownStoredWorkVersionWhenNoStoredWorkCanBeRead() {
        var recorded = data.result(scenario, ResultOutcome.NOT_MET, Instant.now());
        var ref = productItems.require(recorded.getWorkspaceId(), recorded.getItemId());
        assertThatThrownBy(() -> productItems.pin(ref, null)).isInstanceOf(ItemCaptureException.class);
        assertStoredWorkVersion(recorded, "UNKNOWN");
        assertStillAsRecorded(recorded);
    }

    @Test
    void shouldNeitherCompareNorDateAResultWhoseWordsAreDenied() {
        var work = monitoredPullRequest();
        var recorded = data.result(work, ResultOutcome.NOT_MET, Instant.now(), Instant.now(), storedVersion(work));
        decide(purpose -> false);
        var captureTimes = spy(new ResultCaptureTimes(assignments, custody));
        var query = historyOver(captureTimes);

        var row = readOnly(() -> query.forDeveloper(recorded.getWorkspaceId(), scenarioAccountId, Instant.EPOCH, 20))
                .getFirst();
        assertThat(row.copyAuthorityComplete()).isFalse();
        assertThat(row.storedWorkVersion()).isEqualTo(ResultHistoryEntry.StoredWorkVersion.UNKNOWN);
        assertThat(row.capturedAt()).isNull();
        verify(productItems, never()).currentWorkVersion(anyLong(), anyLong());
        verify(captureTimes, never()).producingJobs(anyLong(), any());
        verify(custody, never()).capturedAt(anyLong(), any());
        assertStillAsRecorded(recorded);
    }

    @Test
    void shouldCompareAnEndedResultWithoutChangingItsRecordedEnd() {
        var work = monitoredPullRequest();
        var recorded = data.result(
                work,
                ResultOutcome.NOT_MET,
                Instant.now().minusSeconds(120),
                Instant.now().minusSeconds(120),
                storedVersion(work));
        data.end(recorded, Instant.now().minusSeconds(60));
        var ended = read.findByIdAndWorkspaceId(recorded.getId(), recorded.getWorkspaceId())
                .orElseThrow();

        assertStoredWorkVersion(recorded, "SAME");
        var row = read.findByIdAndWorkspaceId(recorded.getId(), recorded.getWorkspaceId())
                .orElseThrow();
        assertThat(row.getEndedAt()).isEqualTo(ended.getEndedAt());
        assertThat(row.getEndReason()).isEqualTo(ResultEndReason.REPLACED);
        assertThat(row.getOutcome()).isEqualTo(ResultOutcome.NOT_MET);
        assertThat(row.getItemVersion()).isEqualTo(recorded.getItemVersion());
    }

    /**
     * The producer lookup and the capture receipt are controlled here; {@code ResultCaptureTimesTest} and
     * {@code HistoryCustodyQueryAdapterTest} prove what they answer.
     */
    @Test
    void shouldDateEachResultByItsOwnReviewsProducingJobRatherThanByItsRecordedTime() {
        var work = monitoredPullRequest();
        var recordedAt = Instant.now().truncatedTo(ChronoUnit.MICROS);
        var other = data.result(
                work, ResultOutcome.MET, recordedAt.minusSeconds(60), recordedAt.minusSeconds(60), storedVersion(work));
        var endedAt = recordedAt.minusSeconds(30);
        data.end(other, endedAt);
        var own = data.result(work, ResultOutcome.NOT_MET, recordedAt, recordedAt, storedVersion(work));
        var job = UUID.randomUUID();
        var capturedAt = recordedAt.minusSeconds(3600);
        long workspace = own.getWorkspaceId();
        var captureTimes = spy(new ResultCaptureTimes(assignments, custody));
        var query = historyOver(captureTimes);
        doReturn(Map.of(own.getId(), job, other.getId(), job))
                .when(captureTimes)
                .producingJobs(eq(workspace), any());
        // The job belongs to the first result's review, so the second review's receipt names no time.
        var dated = new HistoryCustodyQuery.Receipt(own.getReviewId(), job);
        var undated = new HistoryCustodyQuery.Receipt(other.getReviewId(), job);
        when(custody.capturedAt(eq(workspace), any())).thenReturn(Map.of(dated, capturedAt));

        var rows = readOnly(() -> query.forDeveloper(workspace, scenarioAccountId, Instant.EPOCH, 20));
        assertThat(rows).extracting(ResultHistoryEntry::resultId).containsExactly(own.getId(), other.getId());
        assertThat(rows.getFirst().capturedAt())
                .isEqualTo(capturedAt)
                .isNotEqualTo(rows.getFirst().recordedAt());
        assertThat(rows.getLast().capturedAt()).isNull();
        assertThat(rows)
                .extracting(ResultHistoryEntry::storedWorkVersion)
                .containsOnly(ResultHistoryEntry.StoredWorkVersion.SAME);
        // One read compares the shared work once, and finds the producers and capture times of all its rows at once.
        verify(productItems).currentWorkVersion(workspace, work.item().getId());
        verify(captureTimes).producingJobs(eq(workspace), any());
        verify(custody).capturedAt(workspace, Set.of(dated, undated));
        var detail = readOnly(() -> query.find(
                        workspace, own.getId(), scenarioAccountId, SourceUsePurpose.CONVERSATIONAL_MENTORING))
                .orElseThrow();
        assertThat(detail.capturedAt()).isEqualTo(capturedAt);
        assertThat(detail.storedWorkVersion()).isEqualTo(ResultHistoryEntry.StoredWorkVersion.SAME);
        assertStillAsRecorded(own);
        var storedOther = read.findByIdAndWorkspaceId(other.getId(), workspace).orElseThrow();
        assertThat(storedOther.getEndedAt()).isEqualTo(endedAt);
        assertThat(storedOther.getEndReason()).isEqualTo(ResultEndReason.REPLACED);
        assertThat(storedOther.getItemVersion()).isEqualTo(other.getItemVersion());
        assertThat(storedOther.getOutcome()).isEqualTo(other.getOutcome());
    }

    @Autowired
    ResultFreshness freshness;

    @Autowired
    ReviewPracticeRepository captureDecisions;

    @Autowired
    ResultViewQuery resultViews;

    @Autowired
    ScmItemService captureSource;

    @Autowired
    JobFolderIndexBuilder captureIndex;

    @Autowired
    ResultPresentation presentation;

    @Autowired
    RepositoryRepository repositoryRows;

    @ParameterizedTest
    @EnumSource(
            value = IdentityProviderType.class,
            names = {"GITHUB", "GITLAB"})
    void shouldRenderAChangedRecordAsStaleBeforeItsEventIsReconciled(IdentityProviderType provider) {
        var recorded = capturedResult(provider);
        assertCurrentness(recorded, Currentness.CURRENT);
        assertOpenProblem(recorded, 1);

        var item = itemRows.findById(recorded.getItemId()).orElseThrow();
        var pull = issues.findById(Objects.requireNonNull(item.getSourceId())).orElseThrow();
        pull.setBody("The revised description explains the changed work.");
        issues.saveAndFlush(pull);

        assertCurrentness(recorded, Currentness.STALE);
        assertOpenProblem(recorded, 0);
        assertStillAsRecorded(recorded);
    }

    /** The answers of the result are answers to the old question. */
    @Test
    void shouldRenderAResultAsStaleWhenOnlyAQuestionOfItsPracticeChanged() {
        var definition = DefinitionTestFixtures.definition();
        versions.append(scenario.practice(), asking(definition, "Does the title name the change?"), scenarioAccountId);
        var recorded = capturedResult(IdentityProviderType.GITHUB);
        assertCurrentness(recorded, Currentness.CURRENT);

        versions.append(
                scenario.practice(), asking(definition, "Does the description name the change?"), scenarioAccountId);

        assertCurrentness(recorded, Currentness.STALE);
        assertOpenProblem(recorded, 0);
        assertStillAsRecorded(recorded);
    }

    private static PracticeDefinition asking(PracticeDefinition definition, String question) {
        return DefinitionTestFixtures.withQuestions(
                definition, List.of(new PracticeQuestion("names-change", question)));
    }

    /** A result on monitored work whose captured sources still match the stored work. */
    private Result capturedResult(IdentityProviderType provider) {
        var ref = lookup.work(scenario.workspace(), provider, true);
        var work = new ReviewIntegrationData.Scenario(
                scenario.workspace(),
                scenario.account(),
                scenario.practice(),
                itemRows.findById(ref.itemId()).orElseThrow());
        var recorded = data.result(work, ResultOutcome.NOT_MET, Instant.now(), Instant.now(), storedVersion(work));
        var kind = new SourceKind("scm.pull-request.core");
        var contribution = captureSource.capture(
                productItems.pin(ref, null),
                new CaptureRequest(recorded.getReviewId(), UUID.randomUUID(), 0, Set.of(kind), "3.2.0", 3));
        var facts = json.createObjectNode();
        try (var evidence = captureIndex.build(ref.kind(), Map.of(kind, contribution))) {
            facts.set("sourceFingerprints", json.valueToTree(CapturedSourceFingerprints.of(json, evidence)));
        }
        var assignment = captureDecisions
                .findByWorkspaceIdAndReviewIdAndPracticeId(
                        recorded.getWorkspaceId(), recorded.getReviewId(), recorded.getPracticeId())
                .orElseThrow();
        assignment.setCaptureDecision(facts);
        captureDecisions.saveAndFlush(assignment);
        return recorded;
    }

    /** The result alone and the filtered list agree. */
    private void assertCurrentness(Result recorded, Currentness expected) {
        assertThat(presentation.currentness(resultViews
                        .views(recorded.getWorkspaceId(), facts(List.of(recorded)))
                        .getFirst()))
                .isEqualTo(expected);
        for (var state : Currentness.values()) assertFilteredClaim(recorded, state, state == expected);
    }

    private void assertFilteredClaim(Result recorded, Currentness state, boolean included) {
        var filter = new ResultQueryFilter(
                null, recorded.getItemId(), null, null, null, null, null, null, state, null, null, null, null);
        var page = read.list(recorded.getWorkspaceId(), filter, ResultSort.NEWEST, false, PageRequest.of(0, 1));
        assertThat(page.getTotalElements()).isEqualTo(included ? 1 : 0);
        assertThat(read.countMatching(recorded.getWorkspaceId(), filter, false)).isEqualTo(page.getTotalElements());
        assertThat(page.getContent())
                .extracting(Result::getId)
                .containsExactlyElementsOf(included ? List.of(recorded.getId()) : List.of());
    }

    private void assertOpenProblem(Result recorded, int count) {
        var child = new ProblemQueryFilter(recorded.getId(), null, null, true, ReviewListSort.NEWEST);
        var page = read.problems(recorded.getWorkspaceId(), ResultQueryFilter.ALL, child, PageRequest.of(0, 1));
        assertThat(read.countProblems(recorded.getWorkspaceId(), ResultQueryFilter.ALL, child))
                .isEqualTo(count);
        assertThat(page.getTotalElements()).isEqualTo(count);
        assertThat(page.getContent())
                .allSatisfy(problem -> assertThat(problem.getResultId()).isEqualTo(recorded.getId()));
    }

    @Test
    void shouldNotRenderAResultWithoutUsableCapturedFingerprintsAsCurrent() {
        var work = monitoredPullRequest();
        var recorded = data.result(work, ResultOutcome.NOT_MET, Instant.now(), Instant.now(), storedVersion(work));
        assertUnverifiable(recorded, "missing", json.createObjectNode());
        for (var kind : List.of("not a source", "retired.source")) {
            var facts = json.createObjectNode();
            facts.putObject("sourceFingerprints").put(kind, "a".repeat(64));
            assertUnverifiable(recorded, kind, facts);
        }
        var invalidHash = json.createObjectNode();
        invalidHash.putObject("sourceFingerprints").put("scm.pull-request.core", "invalid");
        assertUnverifiable(recorded, "invalid hash", invalidHash);
        assertUnverifiable(recorded, "scalar", json.createObjectNode().put("sourceFingerprints", "invalid"));
    }

    private void assertUnverifiable(Result recorded, String fault, ObjectNode facts) {
        var assignment = captureDecisions
                .findByWorkspaceIdAndReviewIdAndPracticeId(
                        recorded.getWorkspaceId(), recorded.getReviewId(), recorded.getPracticeId())
                .orElseThrow();
        assignment.setCaptureDecision(facts);
        captureDecisions.saveAndFlush(assignment);
        assertThat(presentation.currentness(resultViews
                        .views(recorded.getWorkspaceId(), facts(List.of(recorded)))
                        .getFirst()))
                .as(fault)
                .isEqualTo(Currentness.UNVERIFIABLE);
        assertCurrentness(recorded, Currentness.UNVERIFIABLE);
        assertOpenProblem(recorded, 0);
        assertStillAsRecorded(recorded);
    }

    /** Monitored, mirrored pull request work of the scenario's developer and practice. */
    private ReviewIntegrationData.Scenario monitoredPullRequest() {
        var ref = lookup.work(scenario.workspace(), IdentityProviderType.GITHUB, true);
        return new ReviewIntegrationData.Scenario(
                scenario.workspace(),
                scenario.account(),
                scenario.practice(),
                itemRows.findById(ref.itemId()).orElseThrow());
    }

    private String storedVersion(ReviewIntegrationData.Scenario work) {
        var ref = productItems.require(work.workspace().getId(), work.item().getId());
        return productItems.pin(ref, null).version().value();
    }

    /** The conversation's overview and its detail read state the same comparison. */
    private void assertStoredWorkVersion(Result recorded, String expected) {
        JsonNode fact = json.valueToTree(expected);
        var overview = history.forDeveloper(recorded.getWorkspaceId(), scenarioAccountId, Instant.EPOCH, 20).stream()
                .filter(entry -> entry.resultId().equals(recorded.getId()))
                .findFirst()
                .orElseThrow();
        var detail = history.find(
                        recorded.getWorkspaceId(),
                        recorded.getId(),
                        scenarioAccountId,
                        SourceUsePurpose.CONVERSATIONAL_MENTORING)
                .orElseThrow();
        for (var entry : List.of(overview, detail)) {
            JsonNode row = json.valueToTree(entry);
            assertThat(row.get("storedWorkVersion")).isEqualTo(fact);
        }
    }

    private void assertStillAsRecorded(Result recorded) {
        var row = read.findByIdAndWorkspaceId(recorded.getId(), recorded.getWorkspaceId())
                .orElseThrow();
        assertThat(row.getItemVersion()).isEqualTo(recorded.getItemVersion());
        assertThat(row.getOutcome()).isEqualTo(recorded.getOutcome());
        assertThat(row.getEndedAt()).isNull();
        assertThat(row.getEndReason()).isNull();
    }
}
