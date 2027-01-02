package de.tum.cit.aet.hephaestus.reviews.checks;

import static de.tum.cit.aet.hephaestus.reviews.runs.checks.CheckTestFixtures.facts;
import static de.tum.cit.aet.hephaestus.reviews.runs.checks.CheckTestFixtures.resultBuilder;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.identities.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.ai.models.spi.HistoryCustody;
import de.tum.cit.aet.hephaestus.context.entities.items.ItemIndexService;
import de.tum.cit.aet.hephaestus.context.entities.items.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.context.entities.items.item.ItemRepository;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.evidence.ReadVersions;
import de.tum.cit.aet.hephaestus.learning.version.DefinitionTestFixtures;
import de.tum.cit.aet.hephaestus.learning.version.PracticeDefinition;
import de.tum.cit.aet.hephaestus.learning.version.PracticeVersionRepository;
import de.tum.cit.aet.hephaestus.learning.version.PracticeVersionService;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.reviews.checks.model.CheckFacts;
import de.tum.cit.aet.hephaestus.reviews.checks.model.ReviewCheck;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.AssessmentPort;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckMarkKind;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckOutcome;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckSort;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.NoLongerHolds;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.ReviewListSort;
import de.tum.cit.aet.hephaestus.reviews.findings.spi.CheckHistoryEntry;
import de.tum.cit.aet.hephaestus.reviews.findings.spi.CheckHistoryQuery;
import de.tum.cit.aet.hephaestus.reviews.review.spi.Currentness;
import de.tum.cit.aet.hephaestus.reviews.runs.BoardStorageData;
import de.tum.cit.aet.hephaestus.reviews.runs.ProductItemQuery;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewAdmissionData;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewLookupData;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.CheckMarkService;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.CheckPresentation;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.CheckRepository;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.CheckSourceAuthorization;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.CheckViewQuery;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.SqlStatementCounter;
import de.tum.cit.aet.hephaestus.testconfig.StoredWorkFixtures;
import de.tum.cit.aet.hephaestus.testconfig.WorkFixtures;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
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
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

class CheckHistoryIntegrationTest extends BaseIntegrationTest {
    @Autowired
    ReviewIntegrationData data;

    @Autowired
    ReviewLookupData lookup;

    @Autowired
    ItemRepository itemRows;

    @MockitoSpyBean
    ProductItemQuery productItems;

    @Autowired
    ItemIndexService index;

    @Autowired
    JsonMapper json;

    @Autowired
    CheckHistoryQuery history;

    @Autowired
    AssessmentPort assessments;

    @Autowired
    ReviewAdmissionData admissions;

    @Autowired
    CheckRepository read;

    @Autowired
    @FixtureSql.Rows
    JdbcTemplate jdbc;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate fixtureRows;

    @Autowired
    SqlStatementCounter statements;

    @Autowired
    CheckMarkService marks;

    @Autowired
    IdentityRepository identities;

    @Autowired
    IdentityProviderRepository identityProviders;

    @Autowired
    PracticeVersionService versions;

    @Autowired
    PracticeVersionRepository historicalVersions;

    @MockitoBean
    CheckSourceAuthorization authorization;

    ReviewIntegrationData.Scenario scenario;

    long scenarioAccountId;

    @BeforeEach
    void setup() {
        databaseTestUtils.cleanDatabase();
        history = fixtureSql.asWorkspaceCaller(history);
        read = fixtureSql.asWorkspaceCaller(read);
        assessments = fixtureSql.asWorkspaceCaller(assessments);
        checkViews = fixtureSql.asWorkspaceCaller(checkViews);
        scenario = data.scenario();
        scenarioAccountId = Objects.requireNonNull(scenario.account().getId());
        decide(purpose -> true);
    }

    @Test
    void shouldScopeCheckViewReviewReadsToTheWorkspace() {
        var own = data.check(scenario, CheckOutcome.NOT_MET, Instant.now());
        var foreign = data.check(data.scenario(), CheckOutcome.NOT_MET, Instant.now());
        long workspaceId = own.getWorkspaceId();
        var ownFacts = own.facts();
        assertThat(checkViews
                        .viewsOnDemand(workspaceId, List.of(ownFacts))
                        .getFirst()
                        .review()
                        .getId())
                .isEqualTo(own.getReviewId());

        // The check's foreign key prevents this mismatch in stored rows.
        var wrongReview =
                resultBuilder(own).reviewId(foreign.getReviewId()).build().facts();
        var mixedReviews = statements.measure(() -> assertThatThrownBy(
                        () -> checkViews.viewsOnDemand(workspaceId, List.of(ownFacts, wrongReview)))
                .isInstanceOf(NullPointerException.class));
        assertThat(mixedReviews.sql())
                .filteredOn(sql -> sql.contains(" from review "))
                .singleElement()
                .satisfies(sql -> assertThat(sql)
                        .containsPattern("\\bwhere\\b.*\\bworkspace_id\\s*=\\s*\\?")
                        .containsPattern("\\bwhere\\b.*\\bid\\s+in\\s*\\("));

        var mixedWorkspaces = statements.measure(() -> assertThatThrownBy(
                        () -> checkViews.viewsOnDemand(workspaceId, List.of(ownFacts, foreign.facts())))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Checks do not belong to the workspace"));
        assertThat(mixedWorkspaces.sql()).noneMatch(sql -> sql.contains(" from review "));
    }

    /** The authorization answer of every row a history read checks: complete custody, permitted for some purposes. */
    void decide(Predicate<SourceUsePurpose> permitted) {
        var facts = new HistoryCustody(true, false, List.of(), List.of(), List.of(UUID.randomUUID()));
        // doAnswer, so that a second stubbing does not run the first answer.
        doAnswer(call -> {
                    Collection<CheckFacts> rows = call.getArgument(1);
                    SourceUsePurpose purpose = call.getArgument(2);
                    Map<UUID, CheckSourceAuthorization.Check> checks = new HashMap<>();
                    rows.forEach(row ->
                            checks.put(row.id(), new CheckSourceAuthorization.Check(facts, permitted.test(purpose))));
                    return checks;
                })
                .when(authorization)
                .checkAll(anyLong(), any(), any());
    }

    @ParameterizedTest
    @ValueSource(strings = {"hidden", "left", "suspended"})
    void shouldDenyHistoryWhenMembershipIsNotActiveAndVisible(String restriction) {
        var check = data.check(scenario, CheckOutcome.MET, Instant.now());
        switch (restriction) {
            case "hidden" ->
                fixtureRows.update(
                        "UPDATE membership SET hidden=true WHERE workspace_id=? AND account_id=?",
                        check.getWorkspaceId(),
                        scenarioAccountId);
            case "left" ->
                fixtureRows.update(
                        "UPDATE membership SET left_at=now() WHERE workspace_id=? AND account_id=?",
                        check.getWorkspaceId(),
                        scenarioAccountId);
            case "suspended" -> fixtureRows.update("UPDATE account SET status='BLOCKED' WHERE id=?", scenarioAccountId);
            default -> throw new IllegalArgumentException(restriction);
        }
        assertThat(history.forDeveloper(check.getWorkspaceId(), scenarioAccountId, Instant.EPOCH, 20))
                .isEmpty();
        assertThat(history.find(
                        check.getWorkspaceId(),
                        check.getId(),
                        scenarioAccountId,
                        SourceUsePurpose.OPERATOR_EVIDENCE_REVIEW))
                .isEmpty();
    }

    @Test
    void shouldRefuseTheResultOfAColleagueFromTheNextReadAfterAnAdminLosesTheRole() {
        var check = data.check(scenario, CheckOutcome.NOT_MET, Instant.now());
        long workspace = check.getWorkspaceId();
        long admin = Objects.requireNonNull(fixtureRows.queryForObject(
                "INSERT INTO account (display_name, status) VALUES ('Former admin', 'ACTIVE') RETURNING id",
                Long.class));
        fixtureRows.update(
                "INSERT INTO membership (workspace_id, account_id, role) VALUES (?, ?, 'ADMIN')", workspace, admin);
        assertThat(history.find(workspace, check.getId(), admin, SourceUsePurpose.OPERATOR_EVIDENCE_REVIEW))
                .isPresent();

        fixtureRows.update(
                "UPDATE membership SET role='MEMBER' WHERE workspace_id=? AND account_id=?", workspace, admin);

        assertThat(history.find(workspace, check.getId(), admin, SourceUsePurpose.OPERATOR_EVIDENCE_REVIEW))
                .isEmpty();
    }

    @Test
    void historyRetainsAReplacedResultWhichHoldsAgainOnceTheNewerOneIsMarkedIncorrect() {
        var old = data.check(scenario, CheckOutcome.MET, Instant.now().minusSeconds(120));
        var newer = data.operationalCheck(scenario, CheckOutcome.NOT_MET, Instant.now());
        long workspace = scenario.workspace().getId();
        var before = history.forDeveloper(workspace, scenarioAccountId, Instant.EPOCH, 20);
        assertThat(before).extracting(CheckHistoryEntry::checkId).containsExactly(newer.getId(), old.getId());
        assertThat(before.getFirst().lapsed()).isNull();
        assertThat(before.getLast().lapsed()).isEqualTo(NoLongerHolds.NEWER_CHECK);

        marks.create(
                workspace, newer.getId(), CheckMarkKind.INCORRECT, scenarioAccountId, "The claim has the wrong basis");

        var after = history.forDeveloper(workspace, scenarioAccountId, Instant.EPOCH, 20);
        assertThat(after).extracting(CheckHistoryEntry::checkId).containsExactly(newer.getId(), old.getId());
        assertThat(after.getFirst().activeMarks()).containsExactly(CheckMarkKind.INCORRECT);
        assertThat(after.getFirst().lapsed()).isEqualTo(NoLongerHolds.MARKED_INCORRECT);
        assertThat(after.getLast().lapsed()).isNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {"ABSENT", "QUEUED", "RUNNING"})
    void shouldKeepAnAddressedResponseSeparateFromANewAssessmentUntilANewCheckIsRecorded(String recheck) {
        var provider = identityProviders
                .findByTypeAndServerUrl(IdentityProviderType.GITHUB, "https://github.com")
                .orElseGet(() -> identityProviders.saveAndFlush(
                        new IdentityProvider(IdentityProviderType.GITHUB, "https://github.com")));
        var identity = new Identity();
        identity.setAccount(scenario.account());
        identity.setServerId(Objects.requireNonNull(provider.getId()));
        identity.setProviderUserKey(Long.toString(scenarioAccountId));
        identities.saveAndFlush(identity);
        var at = Instant.now().minusSeconds(60).truncatedTo(ChronoUnit.MICROS);
        var negative = data.check(scenario, CheckOutcome.NOT_MET, at);
        long workspace = scenario.workspace().getId();
        var original = history.find(
                        workspace, negative.getId(), scenarioAccountId, SourceUsePurpose.CONVERSATIONAL_MENTORING)
                .orElseThrow();
        var responseAt = Instant.now().truncatedTo(ChronoUnit.MICROS);
        var inserted =
                fixtureRows.update("""
            INSERT INTO feedback_response (id,workspace_id,feedback_id,resolution,comment,created_at)
            SELECT ?,workspace_id,id,'ADDRESSED','Added the purpose.',?
              FROM finding WHERE workspace_id=? AND check_id=?
            """, UUID.randomUUID(), Timestamp.from(responseAt), workspace, negative.getId());
        assertThat(inserted).isOne();
        assertThat(responseAt).isAfter(original.recordedAt());
        var recheckAt = responseAt.plusMillis(1);

        if (!recheck.equals("ABSENT")) {
            var pending = admissions.pending(scenario, recheckAt, scenarioAccountId);
            assertThat(pending.review().getOrderedAt()).isAfter(responseAt);
            if (recheck.equals("QUEUED")) {
                fixtureRows.update(
                        "UPDATE review SET status='QUEUED' WHERE workspace_id=? AND id=?",
                        workspace,
                        pending.review().getId());
            }
            assertThat(read.findByWorkspaceIdAndReviewIdOrderByRecordedAtAscIdAsc(
                            workspace, pending.review().getId()))
                    .isEmpty();
        }

        assertThat(history.forDeveloper(workspace, scenarioAccountId, Instant.EPOCH, 20))
                .singleElement()
                .satisfies(recorded -> {
                    assertThat(recorded.checkId()).isEqualTo(original.checkId());
                    assertThat(recorded.reviewId()).isEqualTo(original.reviewId());
                    assertThat(recorded.outcome()).isEqualTo(CheckOutcome.NOT_MET);
                    assertThat(recorded.summary()).isEqualTo(original.summary());
                    assertThat(recorded.explanation()).isEqualTo(original.explanation());
                    assertThat(recorded.revision()).isEqualTo(original.revision());
                    assertThat(recorded.recordedAt()).isEqualTo(original.recordedAt());
                    assertThat(recorded.lapsed()).isNull();
                });
        assertThat(read.findNewestOfItem(workspace, negative.getItemId()))
                .extracting(ReviewCheck::getId)
                .containsExactly(negative.getId());

        var completedAt = recheckAt.plusMillis(1);
        var later = data.check(scenario, CheckOutcome.MET, completedAt);
        assertThat(later.getRecordedAt()).isAfter(responseAt).isAfter(recheckAt);
        assertThat(history.forDeveloper(workspace, scenarioAccountId, Instant.EPOCH, 20))
                .extracting(CheckHistoryEntry::checkId)
                .containsExactly(later.getId(), negative.getId());
        var previous = history.find(
                        workspace, negative.getId(), scenarioAccountId, SourceUsePurpose.CONVERSATIONAL_MENTORING)
                .orElseThrow();
        assertThat(previous.outcome()).isEqualTo(CheckOutcome.NOT_MET);
        assertThat(previous.summary()).isEqualTo(original.summary());
        assertThat(previous.explanation()).isEqualTo(original.explanation());
        assertThat(previous.recordedAt()).isEqualTo(original.recordedAt());
        assertThat(previous.lapsed()).isEqualTo(NoLongerHolds.NEWER_CHECK);
        assertThat(history.find(workspace, later.getId(), scenarioAccountId, SourceUsePurpose.CONVERSATIONAL_MENTORING)
                        .orElseThrow()
                        .reviewId())
                .isEqualTo(later.getReviewId())
                .isNotEqualTo(original.reviewId());
    }

    @Test
    void pinnedCriteriaAndVersionDoNotChangeWhenCurrentDefinitionChanges() {
        var check = data.check(scenario, CheckOutcome.NOT_MET, Instant.now());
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
                original.commentAtPlace(),
                original.guidance());
        versions.append(scenario.practice(), changed, scenarioAccountId);
        var entry = history.find(
                        check.getWorkspaceId(),
                        check.getId(),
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
        var check = data.check(scenario, CheckOutcome.NOT_MET, Instant.now());
        decide(purpose -> false);
        var row = history.forDeveloper(check.getWorkspaceId(), scenarioAccountId, Instant.EPOCH, 10)
                .getFirst();
        assertThat(row.checkId()).isEqualTo(check.getId());
        assertThat(row.copyAuthorityComplete()).isFalse();
        assertThat(row.summary()).isNull();
        assertThat(row.evidence()).isNull();
        assertThat(history.find(
                        check.getWorkspaceId(),
                        check.getId(),
                        scenarioAccountId,
                        SourceUsePurpose.OPERATOR_EVIDENCE_REVIEW))
                .isEmpty();
    }

    @Test
    void returnedJsonCannotMutateTheStoredHistorySnapshot() {
        var check = data.check(scenario, CheckOutcome.NOT_MET, Instant.now());
        var row = history.find(
                        check.getWorkspaceId(),
                        check.getId(),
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
        var check = data.check(scenario, CheckOutcome.NOT_MET, Instant.now());
        decide(purpose -> purpose != SourceUsePurpose.CONVERSATIONAL_MENTORING);
        assertThat(history.find(
                        check.getWorkspaceId(),
                        check.getId(),
                        scenarioAccountId,
                        SourceUsePurpose.OPERATOR_EVIDENCE_REVIEW))
                .isPresent();
        assertThat(history.find(
                        check.getWorkspaceId(),
                        check.getId(),
                        scenarioAccountId,
                        SourceUsePurpose.CONVERSATIONAL_MENTORING))
                .isEmpty();
    }

    @Test
    void shouldLimitPrivatePurposeReadsToTheFrozenDeveloperEvenForAnAdmin() {
        var otherDeveloper = data.member(scenario.workspace().getId());
        var other = new ReviewIntegrationData.Scenario(
                scenario.workspace(), otherDeveloper, scenario.practice(), scenario.item());
        var check = data.check(other, CheckOutcome.NOT_MET, Instant.now());
        assertThat(history.find(
                        check.getWorkspaceId(),
                        check.getId(),
                        scenarioAccountId,
                        SourceUsePurpose.OPERATOR_EVIDENCE_REVIEW))
                .isPresent();
        assertThat(history.find(
                        check.getWorkspaceId(),
                        check.getId(),
                        scenarioAccountId,
                        SourceUsePurpose.CONVERSATIONAL_MENTORING))
                .isEmpty();
        assertThat(history.find(
                        check.getWorkspaceId(),
                        check.getId(),
                        scenarioAccountId,
                        SourceUsePurpose.AUTOMATED_PRACTICE_REVIEW))
                .isEmpty();
    }

    /** The check behind a problem link in an answer: the age of the check does not matter, who may read it does. */
    @Test
    void shouldReadTheResultOfAProblemThatNinetyNewerResultsFollow() {
        long workspace = scenario.workspace().getId();
        var now = Instant.now();
        var oldest = data.check(scenario, CheckOutcome.NOT_MET, now.minus(200, ChronoUnit.DAYS));
        for (int newer = 90; newer > 0; newer--) data.check(scenario, CheckOutcome.MET, now.minusSeconds(newer));
        assertThat(assessments
                        .checks(workspace, scenarioAccountId, Instant.EPOCH, 90)
                        .entries())
                .hasSize(90)
                .extracting(AssessmentPort.Check::checkId)
                .doesNotContain(oldest.getId());

        assertThat(assessments.checkOfProblem(workspace, scenarioAccountId, problemOf(oldest)))
                .get()
                .extracting(AssessmentPort.Check::checkId)
                .isEqualTo(oldest.getId());
    }

    @Test
    void shouldKeepBoardProblemsOutOfPersonalHistory(@Autowired BoardStorageData boards) {
        long workspace = scenario.workspace().getId();
        OrganizationJobs.workspace(workspace).run(() -> {
            var board = boards.review(scenario, scenarioAccountId, "Board", Instant.now());
            assertThat(assessments.checkOfProblem(workspace, scenarioAccountId, board.problemId()))
                    .isEmpty();
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"colleague", "another workspace", "left", "withdrawn source"})
    void shouldNotReadTheResultOfAProblemThatTheDeveloperMayNotRead(String restriction) {
        long workspace = scenario.workspace().getId();
        var check = data.check(scenario, CheckOutcome.NOT_MET, Instant.now());
        var problem = problemOf(check);
        assertThat(assessments.checkOfProblem(workspace, scenarioAccountId, problem))
                .isPresent();
        long readIn = workspace;
        long reader = scenarioAccountId;
        switch (restriction) {
            case "colleague" ->
                reader = Objects.requireNonNull(data.member(workspace).getId());
            case "another workspace" -> {
                var other = data.scenario();
                readIn = other.workspace().getId();
                fixtureRows.update(
                        "INSERT INTO membership(workspace_id, account_id, role) VALUES (?, ?, 'MEMBER')",
                        readIn,
                        reader);
            }
            case "left" ->
                fixtureRows.update(
                        "UPDATE membership SET left_at=now() WHERE workspace_id=? AND account_id=?", workspace, reader);
            case "withdrawn source" -> decide(purpose -> false);
            default -> throw new IllegalArgumentException(restriction);
        }

        assertThat(assessments.checkOfProblem(readIn, reader, problem)).isEmpty();
    }

    private UUID problemOf(ReviewCheck check) {
        return Objects.requireNonNull(fixtureRows.queryForObject(
                "SELECT problem_id FROM finding WHERE workspace_id = ? AND check_id = ?",
                UUID.class,
                check.getWorkspaceId(),
                check.getId()));
    }

    @Test
    void anotherWorkspaceCannotReadTheResultByIdOrItem() {
        var check = data.check(scenario, CheckOutcome.NOT_MET, Instant.now());
        var foreign = data.scenario();
        assertThat(history.find(
                        foreign.workspace().getId(),
                        check.getId(),
                        Objects.requireNonNull(foreign.account().getId()),
                        SourceUsePurpose.OPERATOR_EVIDENCE_REVIEW))
                .isEmpty();
        assertThat(history.forItem(foreign.workspace().getId(), check.getItemId(), check.getPracticeId(), 20))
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
                definition.commentAtPlace(),
                definition.guidance());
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
        var recorded = data.check(work, CheckOutcome.NOT_MET, Instant.now(), Instant.now(), storedVersion(work));
        assertStoredWorkVersion(recorded, "SAME");
    }

    @Test
    void shouldReportADifferentStoredWorkVersionWhenOnlyTheDescriptionChanged() {
        var work = monitoredPullRequest();
        var recorded = data.check(work, CheckOutcome.NOT_MET, Instant.now(), Instant.now(), storedVersion(work));
        describe(
                StoredWorkFixtures.mirrorId(
                        fixtureRows, work.workspace().getId(), work.item().getId()),
                IdentityProviderType.GITHUB,
                "Description that now explains why");
        assertThat(storedVersion(work)).isNotEqualTo(recorded.getRevision());
        assertStoredWorkVersion(recorded, "DIFFERENT");
    }

    @Test
    void shouldReportAnUnknownStoredWorkVersionWhenTheKindHasNoComparableVersion() {
        var kind = new ItemKind("slack.thread");
        long workspace = scenario.workspace().getId();
        var ref = WorkFixtures.supply(
                workspace,
                WorkFixtures.active(workspace, kind),
                kind,
                Long.toString(ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE)),
                null);
        var thread = new ReviewIntegrationData.Scenario(
                scenario.workspace(),
                scenario.account(),
                scenario.practice(),
                WorkFixtures.item(itemRows, ref).orElseThrow());
        var recorded = data.check(thread, CheckOutcome.NOT_MET, Instant.now(), Instant.now(), "opaque-thread");
        assertStoredWorkVersion(recorded, "UNKNOWN");
    }

    @Test
    void shouldReportAnUnknownStoredWorkVersionWhenNoStoredWorkCanBeRead() {
        var recorded = data.check(scenario, CheckOutcome.NOT_MET, Instant.now());
        var ref = OrganizationJobs.workspace(recorded.getWorkspaceId())
                .call(() -> productItems.require(recorded.getWorkspaceId(), recorded.getItemId()));
        assertThatThrownBy(() -> OrganizationJobs.workspace(ref.workspaceId()).call(() -> productItems.pin(ref, null)))
                .isInstanceOf(ItemCaptureException.class);
        assertStoredWorkVersion(recorded, "UNKNOWN");
    }

    @Test
    void shouldNeitherCompareNorDateAResultWhoseWordsAreDenied() {
        var work = monitoredPullRequest();
        var recorded = data.check(work, CheckOutcome.NOT_MET, Instant.now(), Instant.now(), storedVersion(work));
        readAt(recorded, Instant.now());
        decide(purpose -> false);

        var row = OrganizationJobs.workspace(recorded.getWorkspaceId())
                .call(() -> history.forDeveloper(recorded.getWorkspaceId(), scenarioAccountId, Instant.EPOCH, 20)
                        .getFirst());
        assertThat(row.copyAuthorityComplete()).isFalse();
        assertThat(row.storedWorkVersion()).isEqualTo(CheckHistoryEntry.StoredWorkVersion.UNKNOWN);
        assertThat(row.capturedAt()).isNull();
        verify(productItems, never()).currentWorkVersion(anyLong(), anyLong());
    }

    @Test
    void shouldDateEachResultByWhenItsOwnReviewReadTheWorkRatherThanByItsRecordedTime() {
        var work = monitoredPullRequest();
        var recordedAt = Instant.now().truncatedTo(ChronoUnit.MICROS);
        var other = data.check(
                work, CheckOutcome.MET, recordedAt.minusSeconds(60), recordedAt.minusSeconds(60), storedVersion(work));
        var own = data.check(work, CheckOutcome.NOT_MET, recordedAt, recordedAt, storedVersion(work));
        var capturedAt = recordedAt.minusSeconds(3600);
        long workspace = own.getWorkspaceId();
        // Only the own review recorded a time, and the other check of the same work must not take it.
        readAt(own, capturedAt);

        OrganizationJobs.workspace(workspace).run(() -> {
            var rows = history.forDeveloper(workspace, scenarioAccountId, Instant.EPOCH, 20);
            assertThat(rows).extracting(CheckHistoryEntry::checkId).containsExactly(own.getId(), other.getId());
            assertThat(rows.getFirst().capturedAt())
                    .isEqualTo(capturedAt)
                    .isNotEqualTo(rows.getFirst().recordedAt());
            assertThat(rows.getLast().capturedAt()).isNull();
            assertThat(rows.getLast().lapsed()).isEqualTo(NoLongerHolds.NEWER_CHECK);
            assertThat(rows)
                    .extracting(CheckHistoryEntry::storedWorkVersion)
                    .containsOnly(CheckHistoryEntry.StoredWorkVersion.SAME);
            // One read compares the shared work once.
            verify(productItems).currentWorkVersion(workspace, work.item().getId());
            var detail = history.find(
                            workspace, own.getId(), scenarioAccountId, SourceUsePurpose.CONVERSATIONAL_MENTORING)
                    .orElseThrow();
            assertThat(detail.capturedAt()).isEqualTo(capturedAt);
            assertThat(detail.storedWorkVersion()).isEqualTo(CheckHistoryEntry.StoredWorkVersion.SAME);
        });
    }

    private void readAt(ReviewCheck recorded, Instant time) {
        doReturn(Map.of(recorded.getId(), time)).when(reads).times(eq(recorded.getWorkspaceId()), any());
    }

    @MockitoSpyBean
    ReadVersions reads;

    @Autowired
    CheckViewQuery checkViews;

    @Autowired
    CheckPresentation presentation;

    @ParameterizedTest
    @EnumSource(
            value = IdentityProviderType.class,
            names = {"GITHUB", "GITLAB"})
    void shouldRenderAChangedRecordAsStaleBeforeItsEventIsReconciled(IdentityProviderType provider) {
        var recorded = capturedCheck(provider);
        assertCurrentness(recorded, Currentness.CURRENT);
        assertOpenProblem(recorded, 1);

        var item = WorkFixtures.item(itemRows, recorded.getWorkspaceId(), recorded.getItemId())
                .orElseThrow();
        describe(
                StoredWorkFixtures.mirrorId(fixtureRows, item.getWorkspaceId(), item.getId()),
                provider,
                "The revised description explains the changed work.");

        assertCurrentness(recorded, Currentness.STALE);
        assertOpenProblem(recorded, 0);
    }

    private void describe(long work, IdentityProviderType provider, String description) {
        String sql = provider == IdentityProviderType.GITHUB
                ? "UPDATE github.pull_request SET body = ? WHERE id = ?"
                : "UPDATE gitlab.merge_request SET description = ? WHERE id = ?";
        assertThat(fixtureRows.update(sql, description, work)).isOne();
    }

    /** A check on monitored work whose captured sources still match the stored work. */
    private ReviewCheck capturedCheck(IdentityProviderType provider) {
        var ref = lookup.work(scenario.workspace(), provider, true);
        var work = new ReviewIntegrationData.Scenario(
                scenario.workspace(),
                scenario.account(),
                scenario.practice(),
                WorkFixtures.item(itemRows, ref).orElseThrow());
        var recorded = data.check(work, CheckOutcome.NOT_MET, Instant.now(), Instant.now(), storedVersion(work));
        var version = storedVersion(work);
        doAnswer(_ -> storedVersion(work).equals(version) ? ReadVersions.State.SAME : ReadVersions.State.CHANGED)
                .when(reads)
                .compare(any(), eq(recorded.getId()), eq(ref.itemId()), any());
        return recorded;
    }

    /** The check alone and the filtered list agree. */
    private void assertCurrentness(ReviewCheck recorded, Currentness expected) {
        assertThat(presentation.currentness(checkViews
                        .views(recorded.getWorkspaceId(), facts(List.of(recorded)))
                        .getFirst()))
                .isEqualTo(expected);
        for (var state : Currentness.values()) assertFilteredClaim(recorded, state, state == expected);
    }

    private void assertFilteredClaim(ReviewCheck recorded, Currentness state, boolean included) {
        var filter = new CheckQueryFilter(
                null, recorded.getItemId(), null, null, null, null, null, null, state, null, null, null, null);
        var page = read.list(recorded.getWorkspaceId(), filter, CheckSort.NEWEST, false, PageRequest.of(0, 1));
        assertThat(page.getTotalElements()).isEqualTo(included ? 1 : 0);
        assertThat(read.countMatching(recorded.getWorkspaceId(), filter, false)).isEqualTo(page.getTotalElements());
        assertThat(page.getContent())
                .extracting(ReviewCheck::getId)
                .containsExactlyElementsOf(included ? List.of(recorded.getId()) : List.of());
    }

    private void assertOpenProblem(ReviewCheck recorded, int count) {
        var child = new ProblemQueryFilter(recorded.getId(), null, null, true, ReviewListSort.NEWEST);
        var page = read.problems(recorded.getWorkspaceId(), CheckQueryFilter.ALL, child, PageRequest.of(0, 1));
        assertThat(read.countProblems(recorded.getWorkspaceId(), CheckQueryFilter.ALL, child))
                .isEqualTo(count);
        assertThat(page.getTotalElements()).isEqualTo(count);
        assertThat(page.getContent())
                .allSatisfy(problem -> assertThat(problem.getCheckId()).isEqualTo(recorded.getId()));
    }

    @Test
    void shouldNotRenderAResultWithoutItsReceiptAsCurrent() {
        var work = monitoredPullRequest();
        var recorded = data.check(work, CheckOutcome.NOT_MET, Instant.now(), Instant.now(), storedVersion(work));
        doReturn(ReadVersions.State.UNAVAILABLE)
                .when(reads)
                .compare(any(), eq(recorded.getId()), eq(recorded.getItemId()), any());
        assertCurrentness(recorded, Currentness.UNVERIFIABLE);
        assertOpenProblem(recorded, 0);
    }

    /** Monitored, mirrored pull request work of the scenario's developer and practice. */
    private ReviewIntegrationData.Scenario monitoredPullRequest() {
        var ref = lookup.work(scenario.workspace(), IdentityProviderType.GITHUB, true);
        return new ReviewIntegrationData.Scenario(
                scenario.workspace(),
                scenario.account(),
                scenario.practice(),
                WorkFixtures.item(itemRows, ref).orElseThrow());
    }

    private String storedVersion(ReviewIntegrationData.Scenario work) {
        long workspace = work.workspace().getId();
        return OrganizationJobs.workspace(workspace).call(() -> {
            var ref = productItems.require(workspace, work.item().getId());
            return productItems.pin(ref, null).version().value();
        });
    }

    /** The conversation's overview and its detail read state the same comparison. */
    private void assertStoredWorkVersion(ReviewCheck recorded, String expected) {
        OrganizationJobs.workspace(recorded.getWorkspaceId()).run(() -> {
            JsonNode fact = json.valueToTree(expected);
            var overview =
                    history.forDeveloper(recorded.getWorkspaceId(), scenarioAccountId, Instant.EPOCH, 20).stream()
                            .filter(entry -> entry.checkId().equals(recorded.getId()))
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
        });
    }
}
