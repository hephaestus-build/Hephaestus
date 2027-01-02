package de.tum.cit.aet.hephaestus.evaluation.runs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;

import de.tum.cit.aet.hephaestus.accounts.account.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.account.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.account.domain.AiChoice;
import de.tum.cit.aet.hephaestus.accounts.clients.mcp.McpTool;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.OpenWork;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SourceSuppression;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SourceSuppressions;
import de.tum.cit.aet.hephaestus.context.evidence.Retention;
import de.tum.cit.aet.hephaestus.evaluation.runs.dto.TrialDTO;
import de.tum.cit.aet.hephaestus.evaluation.runs.dto.TrialOutcomeDTO;
import de.tum.cit.aet.hephaestus.learning.contract.PracticeTrialState;
import de.tum.cit.aet.hephaestus.learning.contract.PracticeTrials;
import de.tum.cit.aet.hephaestus.learning.contract.PracticeTrials.Tried;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.organizations.workspaces.MembershipService;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonActFixture;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckOutcome;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.privacy.checks.CheckRetentionService;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewStopReason;
import de.tum.cit.aet.hephaestus.reviews.runs.MonitoredPullRequestData;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewAdmissionData;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.reviews.runs.SavedTrialInputs;
import de.tum.cit.aet.hephaestus.reviews.runs.TrialReviews;
import de.tum.cit.aet.hephaestus.reviews.runs.TrialReviews.DetailWithheldReason;
import de.tum.cit.aet.hephaestus.reviews.runs.WorkReadAccess;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.history.ProfileOverviewRepository;
import de.tum.cit.aet.hephaestus.reviews.runs.model.Review;
import de.tum.cit.aet.hephaestus.reviews.runs.report.TrialReport;
import de.tum.cit.aet.hephaestus.reviews.runs.spi.ReviewItemState;
import de.tum.cit.aet.hephaestus.testconfig.AccountFixtures;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.ScheduledLocks;
import de.tum.cit.aet.hephaestus.testconfig.StoredWorkFixtures;
import de.tum.cit.aet.hephaestus.testconfig.UnboundEntryPoint;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.AopTestUtils;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

class PracticeTrialControllerIntegrationTest extends BaseIntegrationTest {
    @Autowired
    ReviewIntegrationData data;

    @Autowired
    ReviewAdmissionData admissions;

    @Autowired
    WebTestClient http;

    @Autowired
    ProfileOverviewRepository profiles;

    @Autowired
    CheckRetentionService retention;

    @Autowired
    @FixtureSql.Rows
    JdbcTemplate jdbc;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate fixtureRows;

    @Autowired
    PracticeTrialService trials;

    @Autowired
    PracticeTrials history;

    @Autowired
    AccountRepository accounts;

    @Autowired
    MembershipService memberships;

    @Autowired
    ObjectMapper mapper;

    @Autowired
    List<McpTool> tools;

    Scenario scenario;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        // A request reaches these services in the workspace of its address.
        trials = fixtureSql.asWorkspaceCaller(trials);
        scenario = fixtureSql.first().bind().call(data::scenario);
    }

    @AfterEach
    void clearTheToolContext() {
        TrialToolCalls.clear();
    }

    String root() {
        return "/workspaces/" + scenario.workspace().getWorkspaceSlug() + "/practice-trials";
    }

    WebTestClient.ResponseSpec start(String token, Map<String, String> body) {
        return http.post()
                .uri(root())
                .header("Idempotency-Key", UUID.randomUUID().toString())
                .headers(h -> h.setBearerAuth(token))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(body)
                .exchange();
    }

    Map<String, String> trialOfScenario() {
        return Map.of(
                "practiceSlug",
                scenario.practice().getSlug(),
                "itemId",
                scenario.item().getId().toString());
    }

    @Test
    void shouldRejectAMissingOrMalformedTrialKey() {
        for (String key : List.of("", "invalid")) {
            var post =
                    http.post().uri(root()).headers(h -> h.setBearerAuth(ReviewIntegrationData.memberToken(scenario)));
            if (!key.isEmpty()) post.header("Idempotency-Key", key);
            post.contentType(MediaType.APPLICATION_JSON)
                    .bodyValue(trialOfScenario())
                    .exchange()
                    .expectStatus()
                    .isBadRequest()
                    .expectBody(Void.class);
        }
    }

    @Test
    void shouldRefuseATrialToAMemberWhoIsNoAdmin() {
        var member = data.member(scenario.workspace().getId());
        start("mock-jwt-member-" + member.getId(), trialOfScenario())
                .expectStatus()
                .isForbidden()
                .expectBody(Void.class);
    }

    @Test
    void shouldRefuseATrialThatNamesTheItemTwiceOrNotAtAll() {
        start(
                        ReviewIntegrationData.memberToken(scenario),
                        Map.of(
                                "practiceSlug", scenario.practice().getSlug(),
                                "itemId", scenario.item().getId().toString(),
                                "itemUrl", "https://github.com/acme/app/pull/1"))
                .expectStatus()
                .isBadRequest()
                .expectBody(Void.class);
        start(
                        ReviewIntegrationData.memberToken(scenario),
                        Map.of("practiceSlug", scenario.practice().getSlug()))
                .expectStatus()
                .isBadRequest()
                .expectBody(Void.class);
    }

    @Test
    void shouldAnswerNotFoundForAPracticeThatTheWorkspaceLacks() {
        start(
                        ReviewIntegrationData.memberToken(scenario),
                        Map.of(
                                "practiceSlug",
                                "no-such-practice",
                                "itemId",
                                scenario.item().getId().toString()))
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
    }

    @Test
    void shouldNotShowARunningTrialOnTheDevelopersPracticePage() {
        long developer = Objects.requireNonNull(scenario.account().getId());
        var trial = admissions.pending(
                scenario, Instant.now(), developer, "item-version-" + UUID.randomUUID(), ReviewOrigin.TRIAL);
        assertThat(profiles.withoutChecks(scenario.workspace().getId(), developer, Instant.EPOCH))
                .isEmpty();
        var request = admissions.pending(scenario, Instant.now(), developer);
        assertThat(profiles.withoutChecks(scenario.workspace().getId(), developer, Instant.EPOCH))
                .hasValueSatisfying(active -> assertThat(active.getReviewId())
                        .isEqualTo(request.review().getId())
                        .isNotEqualTo(trial.review().getId()));
    }

    @UnboundEntryPoint
    @Test
    void shouldClearTheReportOfATrialThatEndedBeforeItsRetention(@Autowired Retention periods) {
        var cutoff = periods.historyCutoff(Instant.now());
        var organization = fixtureSql.first().bind();
        var expired = organization.call(() -> endedTrial(cutoff.minus(Duration.ofDays(1))));
        var recent = organization.call(() -> endedTrial(cutoff.plus(Duration.ofDays(1))));

        ScheduledLocks.free(jdbc, CheckRetentionService.class, "purge");
        retention.purge();

        assertThat(getTrial(expired).outcomeRemoved()).isTrue();
        assertThat(reportCleared(expired)).isTrue();
        assertThat(getTrial(recent).outcomeRemoved()).isFalse();
        assertThat(reportCleared(recent)).isFalse();
    }

    @UnboundEntryPoint
    @Test
    void shouldKeepTheAnswerAfterTheReportExpired(@Autowired Retention periods) {
        long version = currentVersion();
        var organization = fixtureSql.first().bind();
        var trial = organization.call(() -> trialEnded(
                "COMPLETE", "DONE", periods.historyCutoff(Instant.now()).minusSeconds(1)));

        ScheduledLocks.free(jdbc, CheckRetentionService.class, "purge");
        retention.purge();

        assertThat(reportCleared(trial)).isTrue();
        organization.run(() -> {
            assertThat(tried(version)).isEqualTo(new Tried(PracticeTrialState.ANSWERED, trial));
            long other = data.inAnotherWorkspace(scenario).workspace().getId();
            assertThat(history.tried(other, Set.of(version))).isEmpty();
        });
    }

    /** The two parts of the rule that only the database can show: which rows are trials, and which digests are equal. */
    @Test
    void shouldKeepTheAnswerWhenAChangeLeavesTheQuestionTheSame() {
        var trial = trialEnded("COMPLETE", "DONE", Instant.now());

        for (var same : List.of(
                versionWith("{guidance,whatGoodLooksLike}", "\"The description names the purpose.\""),
                versionWith("{commentAtPlace}", "false"),
                versionWith("{reviewOn,events}", "[\"scm.pull_request.merged\"]")))
            assertThat(tried(same)).isEqualTo(new Tried(PracticeTrialState.ANSWERED, trial));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("changesOfTheQuestion")
    void shouldSayNotTriedWhenAChangeTouchesTheQuestion(String path, String value) {
        trialEnded("COMPLETE", "DONE", Instant.now());

        assertThat(tried(versionWith(path, value))).isEqualTo(new Tried(PracticeTrialState.NOT_TRIED, null));
    }

    static Stream<Arguments> changesOfTheQuestion() {
        return Stream.of(
                Arguments.of("{name}", "\"Describe the risk\""),
                Arguments.of("{guidance,whyItMatters}", "\"Reviewers see the risk.\""),
                Arguments.of("{appliesWhen}", "{\"anyOf\":[{\"merged\":true}],\"otherwise\":\"Not merged yet.\"}"),
                Arguments.of("{about}", "\"REVIEWER\""),
                Arguments.of("{reads,sources,0,need}", "\"OPTIONAL\""),
                Arguments.of("{reviewedBy,limits}", "[{\"code\":\"no-runtime\",\"description\":\"Nothing is run.\"}]"),
                Arguments.of("{criteria}", "\"Name the risk.\""),
                Arguments.of("{script}", "\"export default {}\""),
                Arguments.of("{questions}", "[{\"key\":\"names-risk\",\"text\":\"Does it name the risk?\"}]"));
    }

    @ParameterizedTest(name = "{0} trial, practice {1}")
    @CsvSource({"PARTIAL,DONE", "PARTIAL,WITHHELD", "CANCELLED,WITHHELD", "FAILED,FAILED"})
    void shouldSayNoAnswerForATrialThatWasRefusedStoppedOrFailed(String status, String practiceStatus) {
        var trial = trialEnded(status, practiceStatus, Instant.now());

        assertThat(tried(currentVersion())).isEqualTo(new Tried(PracticeTrialState.NO_ANSWER, trial));
    }

    @Test
    void shouldShowARunningTrialAndCountNoRequestedReview() {
        var requested =
                admissions.pending(scenario, Instant.now(), null).review().getId();
        fixtureRows.update("UPDATE review SET status='COMPLETE',completed_at=now() WHERE id=?", requested);
        fixtureRows.update("UPDATE review_practice SET status='DONE' WHERE review_id=?", requested);
        assertThat(tried(currentVersion())).isEqualTo(new Tried(PracticeTrialState.NOT_TRIED, null));

        var running = admissions
                .pending(scenario, Instant.now(), null, "item-version-" + UUID.randomUUID(), ReviewOrigin.TRIAL)
                .review()
                .getId();
        assertThat(tried(currentVersion())).isEqualTo(new Tried(PracticeTrialState.RUNNING, running));
    }

    private Tried tried(long version) {
        return Objects.requireNonNull(
                history.tried(scenario.workspace().getId(), Set.of(version)).get(version));
    }

    private long requester() {
        return Objects.requireNonNull(scenario.account().getId());
    }

    private long currentVersion() {
        return Objects.requireNonNull(scenario.practice().getCurrentVersion().getId());
    }

    /** A version saved beside the current one that differs from it in one field. */
    private long versionWith(String path, String value) {
        return Objects.requireNonNull(fixtureRows.queryForObject(
                """
                INSERT INTO practice_version(workspace_id,practice_id,number,definition,tried)
                SELECT workspace_id,practice_id,(SELECT max(number)+1 FROM practice_version n WHERE n.practice_id=v.practice_id),
                    jsonb_set(definition,CAST(? AS text[]),CAST(? AS jsonb)),true
                FROM practice_version v WHERE workspace_id=? AND id=? RETURNING id
                """, Long.class, path, value, scenario.workspace().getId(), currentVersion()));
    }

    private boolean reportCleared(UUID id) {
        return Objects.requireNonNull(fixtureRows.queryForObject(
                "SELECT report IS NULL FROM review WHERE workspace_id=? AND id=?",
                Boolean.class,
                scenario.workspace().getId(),
                id));
    }

    private UUID trialEnded(String status, String practiceStatus, Instant at) {
        var trial = endedTrial(status, at, pending -> "{\"schemaVersion\":1,\"candidates\":[]}");
        fixtureRows.update(
                "UPDATE review_practice SET status=?,reason=? WHERE workspace_id=? AND review_id=?",
                practiceStatus,
                practiceStatus.equals("DONE") ? null : ReviewStopReason.EXECUTION_INCOMPLETE.name(),
                scenario.workspace().getId(),
                trial);
        return trial;
    }

    private UUID endedTrial(Instant endedAt) {
        return endedTrial(endedAt, trial -> "{\"schemaVersion\":1,\"candidates\":[]}");
    }

    private UUID endedTrial(Instant endedAt, Function<ReviewAdmissionData.Pending, String> report) {
        return endedTrial("COMPLETE", endedAt, report);
    }

    private UUID endedTrial(String status, Instant endedAt, Function<ReviewAdmissionData.Pending, String> report) {
        var trial = admissions.pending(
                scenario, Instant.now(), null, "item-version-" + UUID.randomUUID(), ReviewOrigin.TRIAL);
        UUID id = trial.review().getId();
        fixtureRows.update(
                "UPDATE review_item SET state='TRIED' WHERE workspace_id=? AND review_id=?",
                scenario.workspace().getId(),
                id);
        fixtureRows.update(
                "UPDATE review SET status=?,stop_reason=?,completed_at=?,report=CAST(? AS jsonb) WHERE workspace_id=? AND id=?",
                status,
                status.equals("COMPLETE") ? null : ReviewStopReason.EXECUTION_INCOMPLETE.name(),
                Timestamp.from(endedAt),
                report.apply(trial),
                scenario.workspace().getId(),
                id);
        return id;
    }

    private UUID trialWithAnAnswer() {
        return endedTrial(
                Instant.now(),
                trial -> mapper.writeValueAsString(
                        TrialReport.empty().with(admissions.candidate(trial, CheckOutcome.NOT_MET))));
    }

    private static void assertOnlyTheOutcome(TrialDTO trial) {
        assertThat(trial.outcomeRemoved()).isFalse();
        assertThat(trial.itemVersion()).isNull();
        assertThat(trial.outcome())
                .isEqualTo(new TrialOutcomeDTO(
                        CheckOutcome.NOT_MET,
                        "",
                        "",
                        List.of(),
                        List.of(),
                        null,
                        DetailWithheldReason.ACCESS_REQUIRED));
    }

    @ParameterizedTest
    @ValueSource(strings = {"github.pull_request", "slack.thread", "outline.document"})
    void shouldShowOnlyTheOutcomeToAnAdminWhoCannotOpenTheWorkAnyMore(
            String kind,
            @Autowired OpenWork openWork,
            @Autowired SavedTrialInputs inputs,
            @Autowired SourceSuppressions suppressions,
            @Autowired WorkReadAccess access) {
        if (!kind.equals("github.pull_request"))
            scenario = data.onOtherWork(
                    scenario, new ItemKind(kind), scenario.item().getId() + 1_000_000_000_000L);
        var opening = AopTestUtils.<OpenWork>getUltimateTargetObject(openWork);
        long workspace = scenario.workspace().getId();
        long item = scenario.item().getId();
        // Keep the source and quote permissions fixed while the reader loses access to the work.
        doReturn(true).when(inputs).available(any());
        doReturn(SourceSuppression.NONE).when(suppressions).cause(any());
        doReturn(true).when(access).permitsTrialQuotes(any(), eq(requester()));
        doReturn(true).when(opening).opens(eq(workspace), any(), eq(item));
        var trial = trialWithAnAnswer();
        var open = Objects.requireNonNull(getTrial(trial).outcome());
        assertThat(open.summary()).isNotEmpty();
        assertThat(open.problems()).isNotEmpty();
        assertThat(open.citations()).isNotEmpty();

        doReturn(false).when(opening).opens(eq(workspace), any(), eq(item));

        assertOnlyTheOutcome(getTrial(trial));
        start(ReviewIntegrationData.memberToken(scenario), trialOfScenario())
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
    }

    /** Here the access check of the repository answers itself. */
    @ParameterizedTest
    @EnumSource(
            value = IdentityProviderType.class,
            names = {"GITHUB", "GITLAB"})
    void shouldQuoteATrialOnlyWhileItsRequesterCanOpenTheRepository(
            IdentityProviderType type, @Autowired MonitoredPullRequestData monitored) {
        scenario = type == IdentityProviderType.GITHUB ? monitored.of(scenario) : monitored.ofGitLab(scenario);
        long workspace = scenario.workspace().getId();
        if (type == IdentityProviderType.GITLAB)
            WorkspaceTestFixtures.enabledGitLabFeatures(
                    jdbc,
                    Objects.requireNonNull(fixtureRows.queryForObject(
                            "SELECT project_id FROM gitlab.merge_request WHERE id=?",
                            Long.class,
                            StoredWorkFixtures.mirrorId(
                                    jdbc,
                                    scenario.workspace().getId(),
                                    scenario.item().getId()))));
        String connected =
                type == IdentityProviderType.GITHUB ? "github.connected_repository" : "gitlab.connected_project";
        fixtureRows.update(
                "UPDATE " + connected + " SET repository_visibility_confirmed_at=now(), public_observation_at=now(), "
                        + WorkspaceTestFixtures.withCurrentAccess(connected) + " WHERE workspace_id=?",
                workspace);
        var trial = trialWithAnAnswer();
        assertThat(Objects.requireNonNull(getTrial(trial).outcome()).summary()).isNotEmpty();

        fixtureRows.update(
                "UPDATE " + connected + " SET repository_visibility_confirmed_at=NULL, public_observation_at=NULL"
                        + " WHERE workspace_id=?",
                workspace);

        assertOnlyTheOutcome(getTrial(trial));
        start(ReviewIntegrationData.memberToken(scenario), trialOfScenario())
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);

        assertClientOutcome(trial, DetailWithheldReason.ACCESS_REQUIRED);
        TrialToolCalls.clear();
        removeTestedItem();
        assertThat(getTrial(trial).outcome())
                .isEqualTo(new TrialOutcomeDTO(
                        CheckOutcome.NOT_MET, "", "", List.of(), List.of(), null, DetailWithheldReason.SOURCE_REMOVED));
        assertClientOutcome(trial, DetailWithheldReason.SOURCE_REMOVED);
        assertThat(reportCleared(trial)).isFalse();
    }

    @Test
    void shouldExportTheRequestersQuestionAndOutcomeWithoutWordsFromTheRemovedWork(
            @Autowired List<PersonDataCatalog> catalogs,
            @Autowired TransactionTemplate transactions,
            @Autowired OwnerScope owners) {
        var trial = trialWithAnAnswer();
        fixtureRows.update(
                "UPDATE review SET question=? WHERE workspace_id=? AND id=?",
                "Did I explain the change?",
                scenario.workspace().getId(),
                trial);
        removeTestedItem();
        var store = catalogs.stream()
                .flatMap(catalog -> catalog.contributors().stream())
                .filter(contributor -> contributor.store().equals("review"))
                .map(PersonDataCatalog.Store.class::cast)
                .findFirst()
                .orElseThrow();
        var person = new PersonScope(requester(), List.of(), List.of());
        fixtureSql
                .first()
                .bind()
                .run(() -> transactions.executeWithoutResult(tx -> {
                    owners.fromPrincipal(PersonActFixture.self(requester()));
                    assertThat(store.export(store.select(person), person))
                            .filteredOn(row -> row.path("id").asString().equals(trial.toString()))
                            .singleElement()
                            .satisfies(row -> {
                                assertThat(row.path("question").asString()).isEqualTo("Did I explain the change?");
                                assertThat(row.path("outcome").asString()).isEqualTo("NOT_MET");
                                assertThat(row.propertyNames())
                                        .containsExactlyInAnyOrder(
                                                "id",
                                                "workspace_id",
                                                "kind",
                                                "origin",
                                                "requested_by_id",
                                                "question",
                                                "created_at",
                                                "ordered_at",
                                                "completed_at",
                                                "outcome");
                            });
                }));
    }

    @Test
    void shouldKeepOnlyTheOutcomeWhenTheSavedCaseIsGone(@Autowired MonitoredPullRequestData monitored) {
        scenario = monitored.of(scenario);
        var trial = trialWithAnAnswer();
        fixtureRows.update(
                "UPDATE review SET checks=checks || jsonb_build_object('savedTrial',true) WHERE workspace_id=? AND id=?",
                scenario.workspace().getId(),
                trial);
        assertThat(getTrial(trial).outcome())
                .isEqualTo(new TrialOutcomeDTO(
                        CheckOutcome.NOT_MET, "", "", List.of(), List.of(), null, DetailWithheldReason.SOURCE_REMOVED));
        assertClientOutcome(trial, DetailWithheldReason.SOURCE_REMOVED);
    }

    private void assertClientOutcome(UUID trial, DetailWithheldReason reason) {
        asTheToolsCaller(requester());
        var result = OrganizationJobs.workspace(scenario.workspace().getId())
                .call(() -> call("get_practice_trial", Map.of("trialId", trial.toString())));
        assertThat(result.get("outcome").asString()).isEqualTo("NOT_MET");
        assertThat(result.get("detailWithheld").asBoolean()).isTrue();
        assertThat(result.get("detailWithheldReason").asString()).isEqualTo(reason.name());
        for (String field : List.of("summary", "explanation", "notRead", "problems", "citations")) {
            assertThat(result.path(field).isNull()).as(field).isTrue();
        }
    }

    private TrialDTO getTrial(UUID id) {
        return Objects.requireNonNull(http.get()
                .uri(root() + "/" + id)
                .headers(h -> h.setBearerAuth(ReviewIntegrationData.memberToken(scenario)))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(TrialDTO.class)
                .returnResult()
                .getResponseBody());
    }

    @Test
    void shouldReadTheOrderedTrialRowsOnlyInTheirWorkspace(@Autowired TrialReviews stored) {
        var reads = fixtureSql.asWorkspaceCaller(stored);
        long workspace = scenario.workspace().getId();
        long other = data.inAnotherWorkspace(scenario).workspace().getId();
        var pending = admissions.pending(
                scenario,
                Instant.now(),
                scenario.account().getId(),
                "item-version-" + UUID.randomUUID(),
                ReviewOrigin.TRIAL);
        admissions.withheld(pending, ReviewStopReason.NOT_RUN.name());
        var id = pending.review().getId();

        assertThat(reads.find(workspace, id, requester()).orElseThrow().requestedById())
                .isEqualTo(scenario.account().getId());
        var practices = reads.practices(workspace, id);
        assertThat(practices)
                .extracting(TrialReviews.TrialPractice::practiceId)
                .hasSize(2)
                .isSorted();
        assertThat(practices.getFirst().practiceId())
                .isEqualTo(scenario.practice().getId());
        assertThat(reads.items(workspace, id))
                .extracting(TrialReviews.TrialItem::state)
                .containsExactly(ReviewItemState.LISTED, ReviewItemState.WITHHELD);

        assertThat(reads.find(workspace, id, admin())).isEmpty();
        assertThat(reads.find(other, id, requester())).isEmpty();
        assertThat(reads.practices(other, id)).isEmpty();
        assertThat(reads.items(other, id)).isEmpty();
    }

    @Test
    void shouldReadATrialAndNotAReviewOfAnotherOrigin() {
        var trial = admissions.pending(
                scenario, Instant.now(), null, "item-version-" + UUID.randomUUID(), ReviewOrigin.TRIAL);
        var read = http.get()
                .uri(root() + "/" + trial.review().getId())
                .headers(h -> h.setBearerAuth(ReviewIntegrationData.memberToken(scenario)))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(TrialDTO.class)
                .returnResult()
                .getResponseBody();
        assertThat(read).isNotNull();
        assertThat(read.status()).isEqualTo(ReviewStatus.RUNNING);
        assertThat(read.practiceSlug()).isEqualTo(scenario.practice().getSlug());
        assertThat(read.itemId()).isEqualTo(scenario.item().getId().toString());
        assertThat(read.outcome()).isNull();

        var request = admissions.pending(scenario, Instant.now(), null);
        http.get()
                .uri(root() + "/" + request.review().getId())
                .headers(h -> h.setBearerAuth(ReviewIntegrationData.memberToken(scenario)))
                .exchange()
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
    }

    /**
     * ADR 0110, update of 2026-12-23: an admin who may read a trial reads its full check through an MCP client, whoever
     * the work is about and whatever that person chose.
     */
    @Test
    void shouldLetAnMcpClientReadTheFullResultOfATrial(@Autowired MonitoredPullRequestData monitored) {
        // A result shows its details only while the people of its work are known.
        scenario = monitored.of(scenario);
        long admin = Objects.requireNonNull(scenario.account().getId());
        long person =
                Objects.requireNonNull(data.member(scenario.workspace().getId()).getId());
        long workspaceId = scenario.workspace().getId();
        UUID own = pendingTrial(admin);
        UUID ofAnother = pendingTrial(person);
        UUID unattributed = pendingTrial(null);

        for (var choice : AiChoice.values()) {
            choose(admin, choice);
            choose(person, choice);
            for (var trial : List.of(own, ofAnother, unattributed)) {
                var loaded = trials.get(workspaceId, trial, admin);
                assertThat(trials.forClient(workspaceId, loaded, admin).mayReadDetail())
                        .as(choice.name())
                        .isTrue();
                // This person did not start the trial and may not read the repository.
                assertThat(catchThrowable(() -> trials.forClient(workspaceId, loaded, person)))
                        .isInstanceOf(EntityNotFoundException.class);
            }
        }
        // A review of another origin is no trial.
        var request = admissions.pending(scenario, Instant.now(), admin);
        assertThat(catchThrowable(() -> trials.get(workspaceId, request.review().getId(), admin)))
                .isInstanceOf(EntityNotFoundException.class);
        var loaded = trials.get(workspaceId, ofAnother, admin);
        removeTestedItem();
        assertThat(trials.forClient(workspaceId, loaded, admin).mayReadDetail()).isFalse();
        assertThat(catchThrowable(() -> trials.forClient(workspaceId, loaded, person)))
                .isInstanceOf(EntityNotFoundException.class);
    }

    private void removeTestedItem() {
        assertThat(fixtureRows.update(
                        "UPDATE item SET removed_at = now() WHERE workspace_id = ? AND id = ?",
                        scenario.workspace().getId(),
                        scenario.item().getId()))
                .isOne();
    }

    private UUID pendingTrial(@Nullable Long developer) {
        return admissions
                .pending(scenario, Instant.now(), developer, "item-version-" + UUID.randomUUID(), ReviewOrigin.TRIAL)
                .review()
                .getId();
    }

    @ParameterizedTest
    @ValueSource(strings = {"/practices/reviews/", "/evaluation/traces/reviews/"})
    void shouldAnswerATrialAsAnUnknownReviewToAnAdminWithoutAccessToTheRepository(String path) {
        UUID trial = admissions
                .pending(scenario, Instant.now(), null, "item-version-" + UUID.randomUUID(), ReviewOrigin.TRIAL)
                .review()
                .getId();
        get(
                        "/workspaces/" + scenario.workspace().getWorkspaceSlug() + path + trial,
                        ReviewIntegrationData.memberToken(scenario))
                .expectStatus()
                .isOk()
                .expectBody(Void.class);

        String otherAdmin = "mock-jwt-member-" + admin();
        var unknown = notFound(
                "/workspaces/" + scenario.workspace().getWorkspaceSlug() + path + UUID.randomUUID(), otherAdmin);
        assertThat(notFound("/workspaces/" + scenario.workspace().getWorkspaceSlug() + path + trial, otherAdmin))
                .usingRecursiveComparison()
                // Spring sets the instance to the request path, which contains the queried id; each request
                // has its id.
                .ignoringFields("instance", "properties.requestId")
                .isEqualTo(unknown);
    }

    @Test
    void shouldLeaveATrialOutOfTheLineageOfAnAdminWithoutAccessToTheRepository() {
        UUID trial = admissions
                .pending(scenario, Instant.now(), null, "item-version-" + UUID.randomUUID(), ReviewOrigin.TRIAL)
                .review()
                .getId();
        String item = "/workspaces/" + scenario.workspace().getWorkspaceSlug()
                + "/evaluation/traces/lineage?kind=ITEM&itemId="
                + scenario.item().getId();
        var started = getJson(item, ReviewIntegrationData.memberToken(scenario));
        assertThat(started.get("nodes").valueStream().map(node -> node.get("id").asString()))
                .contains("review:" + trial);

        String otherAdmin = "mock-jwt-member-" + admin();
        // The item's lineage as it reads with no trial: the item alone.
        ObjectNode withoutTrial = started.deepCopy();
        var nodes = withoutTrial.putArray("nodes");
        started.get("nodes")
                .valueStream()
                .filter(node -> "ITEM".equals(node.get("kind").asString()))
                .forEach(nodes::add);
        withoutTrial.putArray("edges");
        assertThat(getJson(item, otherAdmin)).isEqualTo(withoutTrial);

        var unknown = notFound(
                "/workspaces/" + scenario.workspace().getWorkspaceSlug()
                        + "/evaluation/traces/lineage?kind=REVIEW&reviewId=" + UUID.randomUUID(),
                otherAdmin);
        assertThat(notFound(
                        "/workspaces/" + scenario.workspace().getWorkspaceSlug()
                                + "/evaluation/traces/lineage?kind=REVIEW&reviewId=" + trial,
                        otherAdmin))
                .usingRecursiveComparison()
                .ignoringFields("instance", "properties.requestId")
                .isEqualTo(unknown);
    }

    @Test
    void shouldLeaveACompletedTrialOutOfTheFirstReviewStep() {
        var token = ReviewIntegrationData.memberToken(scenario);
        var finished = reviews() + "?size=1&status=COMPLETE&status=PARTIAL&kind=";
        var before = getJson(finished + "ITEM", token).get("totalElements").asLong();
        var id = trialEnded("COMPLETE", "DONE", Instant.now()).toString();

        assertThat(getJson(finished + "ITEM", token).get("totalElements").asLong())
                .isEqualTo(before);
        assertThat(getJson(finished + "TRIAL", token).at("/content/0/id").asString())
                .isEqualTo(id);
        asTheToolsCaller(requester());
        assertThat(listed(Map.of("kind", "ITEM"))).doesNotContain(id);
        assertThat(listed(Map.of("kind", "TRIAL"))).contains(id);
    }

    /** The scenario's work has no repository that anybody is confirmed to read. */
    @Test
    void shouldListATrialForAnotherAdminButOpenItOnlyWithAccessToTheRepository() {
        UUID trial = admissions
                .pending(scenario, Instant.now(), null, "item-version-" + UUID.randomUUID(), ReviewOrigin.TRIAL)
                .review()
                .getId();
        Map<String, Object> ofTheItem = Map.of("itemId", scenario.item().getId().toString());
        Map<String, Object> theTrial = Map.of("reviewId", trial.toString());

        asTheToolsCaller(Objects.requireNonNull(scenario.account().getId()));
        var started = listed(ofTheItem);
        assertThat(started).contains(trial.toString());
        // A trial records no check, so the filter by practice does not list it, as list_reviews says.
        assertThat(listed(Map.of("practiceSlug", scenario.practice().getSlug())))
                .doesNotContain(trial.toString());
        assertThat(call("get_review", theTrial).get("id").asString()).isEqualTo(trial.toString());

        asTheToolsCaller(admin());
        assertThat(listed(ofTheItem)).isEqualTo(started);
        var unknown = catchThrowable(
                () -> call("get_review", Map.of("reviewId", UUID.randomUUID().toString())));
        assertThat(unknown).isInstanceOf(EntityNotFoundException.class);
        assertThat(catchThrowable(() -> call("get_review", theTrial)))
                .isExactlyInstanceOf(unknown.getClass())
                .hasMessage(unknown.getMessage());
    }

    @Test
    void shouldListATrialInTheItemTraceThatAnotherAdminReads() {
        UUID trial = admissions
                .pending(scenario, Instant.now(), null, "item-version-" + UUID.randomUUID(), ReviewOrigin.TRIAL)
                .review()
                .getId();

        var trace = getJson(
                "/workspaces/" + scenario.workspace().getWorkspaceSlug() + "/evaluation/traces/items/"
                        + scenario.item().getId(),
                "mock-jwt-member-" + admin());

        assertThat(trace.get("reviews")
                        .valueStream()
                        .map(review -> review.get("id").asString()))
                .contains(trial.toString());
    }

    @Test
    void shouldLeaveATrialOutOfTheQueueHeadThatAnotherAdminReads() {
        runs(admissions.pending(scenario, Instant.now(), null).review());
        String path = reviews() + "/queue";
        long otherAdmin = admin();
        String otherToken = "mock-jwt-member-" + otherAdmin;
        var restWithoutTrial = getJson(path, otherToken);
        asTheToolsCaller(otherAdmin);
        var mcpWithoutTrial = (ObjectNode) call("get_review_queue", Map.of());

        var pending = admissions
                .pending(scenario, Instant.now(), null, "item-version-" + UUID.randomUUID(), ReviewOrigin.TRIAL)
                .review();
        runs(pending);
        UUID trial = pending.getId();

        var rest = getJson(path, otherToken);
        var mcp = call("get_review_queue", Map.of());
        // The workspace total includes the trial. Each snapshot uses its own read time.
        assertThat(rest.get("running").asLong())
                .isEqualTo(restWithoutTrial.get("running").asLong() + 1);
        assertThat(mcp.get("running").asLong())
                .isEqualTo(mcpWithoutTrial.get("running").asLong() + 1);
        restWithoutTrial.set("asOf", rest.get("asOf"));
        restWithoutTrial.set("running", rest.get("running"));
        mcpWithoutTrial.set("asOf", mcp.get("asOf"));
        mcpWithoutTrial.set("running", mcp.get("running"));
        assertThat(rest).isEqualTo(restWithoutTrial);
        assertThat(mcp).isEqualTo(mcpWithoutTrial);

        var requester = getJson(path, ReviewIntegrationData.memberToken(scenario));
        assertThat(requester
                        .get("head")
                        .valueStream()
                        .map(job -> job.get("reviewId").asString()))
                .contains(trial.toString());
        asTheToolsCaller(Objects.requireNonNull(scenario.account().getId()));
        assertThat(call("get_review_queue", Map.of())
                        .get("head")
                        .valueStream()
                        .map(job -> job.get("reviewId").asString()))
                .contains(trial.toString());
    }

    @Test
    void shouldCountAStalledTrialButShowItsWaitOnlyToTheRequester() {
        var trial = admissions.pending(
                scenario, Instant.now(), null, "item-version-" + UUID.randomUUID(), ReviewOrigin.TRIAL);
        data.waitingRun(trial.review(), Instant.now().minus(Duration.ofHours(3)));

        long other = admin();
        asTheToolsCaller(other);
        var hidden = stallEvidence(call("get_review_health", Map.of()));
        assertThat(hidden.get("waiting").asLong()).isOne();
        assertThat(hidden.get("oldestWaitSeconds").isNull()).isTrue();
        assertThat(stallEvidence(getJson(reviews() + "/health", "mock-jwt-member-" + other))
                        .get("oldestWaitSeconds")
                        .isNull())
                .isTrue();

        asTheToolsCaller(Objects.requireNonNull(scenario.account().getId()));
        assertThat(stallEvidence(call("get_review_health", Map.of()))
                        .get("oldestWaitSeconds")
                        .asDouble())
                .isGreaterThan(2 * 3600);
    }

    private void runs(Review review) {
        var now = Instant.now();
        data.run(review.getWorkspaceId(), review.getId(), now, now, null);
    }

    private static JsonNode stallEvidence(JsonNode health) {
        return health.get("problems")
                .valueStream()
                .filter(problem -> problem.get("code").asString().equals("QUEUE_STALLED"))
                .findFirst()
                .orElseThrow()
                .get("evidence");
    }

    private void asTheToolsCaller(long accountId) {
        TrialToolCalls.asAdmin(scenario, accountId);
    }

    private JsonNode call(String name, Map<String, Object> arguments) {
        return OrganizationJobs.workspace(scenario.workspace().getId())
                .call(() -> new TrialToolCalls(tools, mapper).call(name, arguments));
    }

    private List<String> listed(Map<String, Object> arguments) {
        return new TrialToolCalls(tools, mapper).listed(arguments);
    }

    private String reviews() {
        return "/workspaces/" + scenario.workspace().getWorkspaceSlug() + "/practices/reviews";
    }

    private WebTestClient.ResponseSpec get(String uri, String token) {
        return http.get().uri(uri).headers(h -> h.setBearerAuth(token)).exchange();
    }

    private ProblemDetail notFound(String uri, String token) {
        return Objects.requireNonNull(get(uri, token)
                .expectStatus()
                .isNotFound()
                .expectBody(ProblemDetail.class)
                .returnResult()
                .getResponseBody());
    }

    private ObjectNode getJson(String uri, String token) {
        JsonNode body = mapper.readTree(Objects.requireNonNull(get(uri, token)
                .expectStatus()
                .isOk()
                .expectBody(String.class)
                .returnResult()
                .getResponseBody()));
        return (ObjectNode) body;
    }

    private long admin() {
        long id = Objects.requireNonNull(accounts.save(AccountFixtures.withStatus("Staff", Account.Status.ACTIVE))
                .getId());
        memberships.createMembership(scenario.workspace(), id, WorkspaceRole.ADMIN);
        return id;
    }

    private void choose(long accountId, AiChoice choice) {
        fixtureRows.update(
                "UPDATE account SET ai_choice = ?, ai_choice_at = now() WHERE id = ?", choice.name(), accountId);
    }
}
