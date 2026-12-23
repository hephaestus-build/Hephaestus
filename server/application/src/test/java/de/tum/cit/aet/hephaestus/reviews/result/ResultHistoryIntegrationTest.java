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
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.agentruns.context.CapturedSourceFingerprints;
import de.tum.cit.aet.hephaestus.agentruns.spi.HistoryCustody;
import de.tum.cit.aet.hephaestus.agentruns.spi.HistoryCustodyQuery;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackResponseService;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackHistoryQuery;
import de.tum.cit.aet.hephaestus.practices.DefinitionTestFixtures;
import de.tum.cit.aet.hephaestus.practices.PracticeDefinition;
import de.tum.cit.aet.hephaestus.practices.PracticeQuestion;
import de.tum.cit.aet.hephaestus.practices.PracticeVersionRepository;
import de.tum.cit.aet.hephaestus.practices.PracticeVersionService;
import de.tum.cit.aet.hephaestus.reviews.context.JobFolderIndexBuilder;
import de.tum.cit.aet.hephaestus.reviews.job.RuntimeJobTestData;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.model.ResultFacts;
import de.tum.cit.aet.hephaestus.reviews.review.ProductItemQuery;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewAdmissionData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewLookupData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewPracticeRepository;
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
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentId;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAttemptGuard;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewBudget;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewContextResults;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewListSort;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewModelBindings;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewRuntimeQuery;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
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
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

class ResultHistoryIntegrationTest extends BaseIntegrationTest {
    @Autowired
    ReviewIntegrationData data;

    @Autowired
    ReviewLookupData lookup;

    @Autowired
    ItemRepository itemRows;

    @Autowired
    IssueRepository issues;

    @MockitoSpyBean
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

    @MockitoBean
    ResultSourceAuthorization authorization;

    @MockitoSpyBean
    ResultCaptureTimes captureTimes;

    @MockitoBean
    HistoryCustodyQuery custody;

    @MockitoBean
    ReviewRuntimeQuery runtime;

    @MockitoBean
    ReviewModelBindings models;

    @MockitoBean
    ReviewBudget budget;

    @MockitoBean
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

    @ParameterizedTest
    @ValueSource(strings = {"hidden", "left", "suspended"})
    void shouldDenyHistoryWhenMembershipIsNotActiveAndVisible(String restriction) {
        var result = data.result(scenario, ResultOutcome.MET, Instant.now());
        switch (restriction) {
            case "hidden" ->
                jdbc.update(
                        "UPDATE membership SET hidden=true WHERE workspace_id=? AND account_id=?",
                        result.getWorkspaceId(),
                        scenarioAccountId);
            case "left" ->
                jdbc.update(
                        "UPDATE membership SET left_at=now() WHERE workspace_id=? AND account_id=?",
                        result.getWorkspaceId(),
                        scenarioAccountId);
            case "suspended" -> jdbc.update("UPDATE account SET status='BLOCKED' WHERE id=?", scenarioAccountId);
            default -> throw new IllegalArgumentException(restriction);
        }
        assertThat(history.forDeveloper(result.getWorkspaceId(), scenarioAccountId, Instant.EPOCH, 20))
                .isEmpty();
        assertThat(history.find(
                        result.getWorkspaceId(),
                        result.getId(),
                        scenarioAccountId,
                        SourceUsePurpose.OPERATOR_EVIDENCE_REVIEW))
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

    @ParameterizedTest
    @ValueSource(strings = {"ABSENT", "PREPARED", "QUEUED", "RUNNING", "FAILED"})
    void shouldKeepAnAddressedResponseSeparateFromANewAssessmentUntilANewResultIsRecorded(String recheck) {
        var provider = identityProviders
                .findByTypeAndServerUrl(IdentityProviderType.GITHUB, "https://github.com")
                .orElseGet(() -> identityProviders.saveAndFlush(
                        new IdentityProvider(IdentityProviderType.GITHUB, "https://github.com")));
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

        if (!recheck.equals("ABSENT")) {
            var pending = admissions.pending(scenario, recheckAt, scenarioAccountId);
            assertThat(pending.review().getOrderedAt()).isAfter(responseAt);
            if (recheck.equals("PREPARED")) {
                admissions.removeRuntime(pending);
                jdbc.update(
                        "UPDATE review SET status='QUEUED' WHERE workspace_id=? AND id=?",
                        workspace,
                        pending.review().getId());
            } else {
                RuntimeJobTestData.updateJobs(
                        jdbc,
                        "UPDATE review_job SET status=?,completed_at=CASE WHEN ? IN ('QUEUED','RUNNING') THEN NULL"
                                + " ELSE now() END WHERE workspace_id=? AND id=?",
                        recheck,
                        recheck,
                        workspace,
                        pending.jobId());
            }
            assertThat(read.findByWorkspaceIdAndReviewIdOrderByRecordedAtAscIdAsc(
                            workspace, pending.review().getId()))
                    .isEmpty();
        }

        var visibleResponse =
                feedbackHistory.find(workspace, feedbackId, scenarioAccountId).orElseThrow();
        assertThat(visibleResponse.resolution()).isEqualTo(FeedbackResolution.ADDRESSED);
        assertThat(visibleResponse.resultIds()).containsExactly(negative.getId());
        assertThat(history.forDeveloper(workspace, scenarioAccountId, Instant.EPOCH, 20))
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
        assertThat(read.findByWorkspaceIdAndItemIdAndEndedAtIsNull(workspace, negative.getItemId()))
                .extracting(Result::getId)
                .containsExactly(negative.getId());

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

    @Test
    void shouldFilterByTheFrozenDeveloperBeforeLimitingAssignmentHistory() {
        var original = data.result(scenario, ResultOutcome.MET, Instant.now().minusSeconds(60));
        var otherDeveloper = data.member(scenario.workspace().getId());
        var other = new ReviewIntegrationData.Scenario(
                scenario.workspace(), otherDeveloper, scenario.practice(), scenario.item());
        var recent = data.result(other, ResultOutcome.NOT_MET, Instant.now());
        var pending = admissions.pending(scenario, Instant.now(), scenarioAccountId);
        var assignment = new ReviewAssignmentId(
                pending.review().getId(),
                scenario.practice().getId(),
                scenario.item().getId());
        assertThat(history.forItem(
                        scenario.workspace().getId(),
                        scenario.item().getId(),
                        scenario.practice().getId(),
                        1))
                .extracting(ResultHistoryEntry::resultId)
                .containsExactly(recent.getId());
        assertThat(history.forAssignment(scenario.workspace().getId(), assignment, 1))
                .extracting(ResultHistoryEntry::resultId)
                .containsExactly(original.getId());
        assertThat(history.forAssignment(scenario.workspace().getId() + 1, assignment, 1))
                .isEmpty();
    }

    /** The check behind a problem link in an answer: the age of the result does not matter, who may read it does. */
    @Test
    void shouldReadTheResultOfAProblemThatNinetyNewerResultsFollow() {
        long workspace = scenario.workspace().getId();
        var now = Instant.now();
        var oldest = data.result(scenario, ResultOutcome.NOT_MET, now.minus(200, ChronoUnit.DAYS));
        data.end(oldest, now.minus(199, ChronoUnit.DAYS));
        for (int newer = 90; newer > 0; newer--) {
            var result = data.result(scenario, ResultOutcome.MET, now.minusSeconds(newer));
            data.end(result, now);
        }
        assertThat(assessments
                        .observations(workspace, scenarioAccountId, Instant.EPOCH, 90)
                        .entries())
                .hasSize(90)
                .extracting(AssessmentPort.Observation::resultId)
                .doesNotContain(oldest.getId());

        assertThat(assessments.observationOfProblem(workspace, scenarioAccountId, problemOf(oldest)))
                .get()
                .extracting(AssessmentPort.Observation::resultId)
                .isEqualTo(oldest.getId());
    }

    @ParameterizedTest
    @ValueSource(strings = {"colleague", "another workspace", "left", "team review", "withdrawn source"})
    void shouldNotReadTheResultOfAProblemThatTheDeveloperMayNotRead(String restriction) {
        long workspace = scenario.workspace().getId();
        var result = data.result(scenario, ResultOutcome.NOT_MET, Instant.now());
        var problem = problemOf(result);
        assertThat(assessments.observationOfProblem(workspace, scenarioAccountId, problem))
                .isPresent();
        long readIn = workspace;
        long reader = scenarioAccountId;
        switch (restriction) {
            case "colleague" ->
                reader = Objects.requireNonNull(data.member(workspace).getId());
            case "another workspace" -> {
                var other = data.scenario();
                readIn = other.workspace().getId();
                jdbc.update(
                        "INSERT INTO membership(workspace_id, account_id, role) VALUES (?, ?, 'MEMBER')",
                        readIn,
                        reader);
            }
            case "left" ->
                jdbc.update(
                        "UPDATE membership SET left_at=now() WHERE workspace_id=? AND account_id=?", workspace, reader);
            case "team review" -> {
                var rows = new TeamReviewRows(JdbcClient.create(jdbc));
                rows.readBy(result.getReviewId(), rows.team(workspace, reader));
            }
            case "withdrawn source" -> decide(purpose -> false);
            default -> throw new IllegalArgumentException(restriction);
        }

        assertThat(assessments.observationOfProblem(readIn, reader, problem)).isEmpty();
    }

    private UUID problemOf(Result result) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT id FROM problem WHERE workspace_id = ? AND result_id = ?",
                UUID.class,
                result.getWorkspaceId(),
                result.getId()));
    }

    /** An earlier review's result can name people whose words it did not copy, so a later review does not read it. */
    @Test
    void shouldReadNoResultOfAReviewFromBeforeTheHistoryStartForAnAssignment() {
        var start = Instant.now().minusSeconds(60).truncatedTo(ChronoUnit.MILLIS);
        var earlier = data.result(scenario, ResultOutcome.NOT_MET, start.minusSeconds(1));
        var pending = admissions.pending(scenario, Instant.now(), scenarioAccountId);
        long workspaceId = scenario.workspace().getId();
        var assignment = new ReviewAssignmentId(
                pending.review().getId(),
                scenario.practice().getId(),
                scenario.item().getId());
        assertThat(history.forAssignment(workspaceId, assignment, 10))
                .as("an instance without a start")
                .extracting(ResultHistoryEntry::resultId)
                .containsExactly(earlier.getId());

        ReviewHistoryStartRows.set(jdbc, start);

        assertThat(history.forAssignment(workspaceId, assignment, 10)).isEmpty();
        assertThat(history.find(
                        workspaceId, earlier.getId(), scenarioAccountId, SourceUsePurpose.CONVERSATIONAL_MENTORING))
                .as("the developer's own read")
                .isPresent();
        data.end(earlier, start);
        var at = data.result(scenario, ResultOutcome.NOT_MET, start);
        assertThat(history.forAssignment(workspaceId, assignment, 10))
                .extracting(ResultHistoryEntry::resultId)
                .containsExactly(at.getId());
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

        ReviewHistoryStartRows.set(jdbc, start);

        assertThat(history.reviewsReadAsContext(workspaceId, UUID.randomUUID(), reviews))
                .containsExactly(later.getReviewId());
        assertThat(history.reviewsReadAsContext(workspaceId, crossing.getReviewId(), reviews))
                .as("for the review that crosses the start")
                .containsExactlyInAnyOrder(crossing.getReviewId(), later.getReviewId());
        assertThat(contextResults.readAsContext(workspaceId, UUID.randomUUID(), List.of(later, crossing)))
                .containsExactly(later);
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
    void shouldReportTheSameStoredWorkVersionWhenTheStoredWorkStillHasTheRecordedVersion() {
        var work = monitoredPullRequest();
        var recorded = data.result(work, ResultOutcome.NOT_MET, Instant.now(), Instant.now(), storedVersion(work));
        assertStoredWorkVersion(recorded, "SAME");
        assertStillAsRecorded(recorded);
    }

    @Test
    void shouldReportADifferentStoredWorkVersionWithoutEndingTheResultWhenOnlyTheDescriptionChanged() {
        var work = monitoredPullRequest();
        var recorded = data.result(work, ResultOutcome.NOT_MET, Instant.now(), Instant.now(), storedVersion(work));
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

        var row = history.forDeveloper(recorded.getWorkspaceId(), scenarioAccountId, Instant.EPOCH, 20)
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
        doReturn(Map.of(own.getId(), job, other.getId(), job))
                .when(captureTimes)
                .producingJobs(eq(workspace), any());
        // The job belongs to the first result's review, so the second review's receipt names no time.
        var dated = new HistoryCustodyQuery.Receipt(own.getReviewId(), job);
        var undated = new HistoryCustodyQuery.Receipt(other.getReviewId(), job);
        when(custody.capturedAt(eq(workspace), any())).thenReturn(Map.of(dated, capturedAt));

        var rows = history.forDeveloper(workspace, scenarioAccountId, Instant.EPOCH, 20);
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
        var detail = history.find(workspace, own.getId(), scenarioAccountId, SourceUsePurpose.CONVERSATIONAL_MENTORING)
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
                new CaptureRequest(recorded.getReviewId(), UUID.randomUUID(), 0, Set.of(kind), "3.1.0", 3));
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

    @ParameterizedTest
    @ValueSource(strings = {"missing", "invalid-kind", "invalid-hash", "scalar", "unsupported"})
    void shouldNotRenderAResultWithoutUsableCapturedFingerprintsAsCurrent(String fault) {
        var work = monitoredPullRequest();
        var recorded = data.result(work, ResultOutcome.NOT_MET, Instant.now(), Instant.now(), storedVersion(work));
        var assignment = captureDecisions
                .findByWorkspaceIdAndReviewIdAndPracticeId(
                        recorded.getWorkspaceId(), recorded.getReviewId(), recorded.getPracticeId())
                .orElseThrow();
        var facts = json.createObjectNode();
        switch (fault) {
            case "invalid-kind" -> facts.putObject("sourceFingerprints").put("not a source", "a".repeat(64));
            case "invalid-hash" -> facts.putObject("sourceFingerprints").put("scm.pull-request.core", "invalid");
            case "scalar" -> facts.put("sourceFingerprints", "invalid");
            case "unsupported" -> facts.putObject("sourceFingerprints").put("retired.source", "a".repeat(64));
            default -> {}
        }
        assignment.setCaptureDecision(facts);
        captureDecisions.saveAndFlush(assignment);
        assertCurrentness(recorded, Currentness.UNVERIFIABLE);
        assertOpenProblem(recorded, 0);
        assertThat(read.findByIdAndWorkspaceId(recorded.getId(), recorded.getWorkspaceId())
                        .orElseThrow()
                        .getEndedAt())
                .isNull();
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
