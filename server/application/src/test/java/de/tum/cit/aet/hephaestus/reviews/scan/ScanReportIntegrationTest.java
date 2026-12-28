package de.tum.cit.aet.hephaestus.reviews.scan;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.privacy.PersonDataBundles;
import de.tum.cit.aet.hephaestus.accounts.privacy.PersonDataRequest;
import de.tum.cit.aet.hephaestus.accounts.privacy.PersonDataService;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonCopyIdentity;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentityResolver;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.agentruns.practice.ReviewEngineBuild;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRuns;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelUsage;
import de.tum.cit.aet.hephaestus.agentruns.spi.HistoryCustody;
import de.tum.cit.aet.hephaestus.agentruns.spi.HistoryCustodyQuery;
import de.tum.cit.aet.hephaestus.mentor.adapter.privacy.PracticesPersonDataCatalog;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceStatementInspector;
import de.tum.cit.aet.hephaestus.practices.contract.PracticeLevel;
import de.tum.cit.aet.hephaestus.practices.version.DefinitionTestFixtures;
import de.tum.cit.aet.hephaestus.practices.version.PracticeVersionService;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobCompletionService;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobLifecycleService;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobRepository;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewRuntimeQueryAdapter;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewRuntimeRepository;
import de.tum.cit.aet.hephaestus.reviews.job.RuntimeJobTestData;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.model.ResultFacts;
import de.tum.cit.aet.hephaestus.reviews.result.ResultMarkService;
import de.tum.cit.aet.hephaestus.reviews.result.ResultRetentionService;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewItemCustody;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewItemRepository;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewSummaryQueryService;
import de.tum.cit.aet.hephaestus.reviews.review.TeamReviewRows;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewAudienceDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewChangeDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewCoverageDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewDifference;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewItemCountsDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewPracticeDTO;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.review.model.ReviewItem;
import de.tum.cit.aet.hephaestus.reviews.review.report.ScanMembershipQueries;
import de.tum.cit.aet.hephaestus.reviews.review.report.ScanReferenceErasure;
import de.tum.cit.aet.hephaestus.reviews.review.report.ScanReportService;
import de.tum.cit.aet.hephaestus.reviews.scan.dto.JudgedScanReportItemDTO;
import de.tum.cit.aet.hephaestus.reviews.scan.dto.ReusedScanReportItemDTO;
import de.tum.cit.aet.hephaestus.reviews.scan.dto.ScanReportProblemDTO;
import de.tum.cit.aet.hephaestus.reviews.spi.CandidateRefusal;
import de.tum.cit.aet.hephaestus.reviews.spi.Comparison;
import de.tum.cit.aet.hephaestus.reviews.spi.Currentness;
import de.tum.cit.aet.hephaestus.reviews.spi.EvidenceAuthorization;
import de.tum.cit.aet.hephaestus.reviews.spi.ProblemBaselineState;
import de.tum.cit.aet.hephaestus.reviews.spi.ProcessingStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.RemovalGuardState;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultMarkKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentId;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentStore;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAttemptGuard;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewBudget;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewCaptureDecision;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewCompletion;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewItemState;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewJobSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewJobStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewModelBindings;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewPracticeStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewQueue;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewRuntimeQuery;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewRuntimeSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewScanReuse;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewScanStore;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewService;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStart;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStopReason;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewTimingFactsQuery;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewVersionKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ScanExcludedItem;
import de.tum.cit.aet.hephaestus.reviews.spi.ScanExecutionSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.ScanListedItem;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.MeetingTransactions;
import de.tum.cit.aet.hephaestus.testconfig.MeetingTransactions.Tx;
import de.tum.cit.aet.hephaestus.testconfig.ScheduledLocks;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.item.Item;
import de.tum.cit.aet.hephaestus.work.item.ItemRepository;
import de.tum.cit.aet.hephaestus.work.spi.ItemExclusionReason;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.ItemVersion;
import de.tum.cit.aet.hephaestus.work.workspace.RepositoryToMonitorRepository;
import de.tum.cit.aet.hephaestus.workspaces.spi.ReviewAudience;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.stream.Collectors;
import java.util.stream.StreamSupport;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

class ScanReportIntegrationTest extends BaseIntegrationTest {
    @Autowired
    ScanReportTestData data;

    @Autowired
    RepositoryToMonitorRepository monitors;

    @Autowired
    ReviewIntegrationData members;

    @Autowired
    ReviewItemCustody custodies;

    @Autowired
    ResultRetentionService retention;

    @Autowired
    ScanReportQueryService query;

    @Autowired
    ScanReportItemsService reportItems;

    @Autowired
    WebTestClient http;

    @Autowired
    ReviewScanStore store;

    @Autowired
    ReviewScanReuse reuse;

    @Autowired
    ReviewAssignmentStore assignments;

    @Autowired
    ReviewService reviews;

    @Autowired
    ScanReportService reports;

    @Autowired
    ScanReferenceErasure erasure;

    @Autowired
    ReviewSummaryQueryService summaries;

    @Autowired
    ResultMarkService marks;

    @Autowired
    ItemRepository items;

    @MockitoBean
    EvidenceAuthorization authorization;

    @MockitoBean
    ReviewRuntimeQuery runtime;

    @MockitoBean
    ReviewModelBindings models;

    @MockitoBean
    ReviewBudget budget;

    @MockitoBean
    HistoryCustodyQuery custody;

    @MockitoBean
    ReviewAttemptGuard ownership;

    @Autowired
    PracticesPersonDataCatalog personData;

    @Autowired
    ReviewItemRepository membership;

    @Autowired
    JsonMapper json;

    @Autowired
    PlatformTransactionManager transactions;

    @Autowired
    MeetingTransactions meetings;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    JdbcTemplate jdbcTemplate;

    @MockitoBean
    PersonIdentityResolver people;

    @Autowired
    PersonDataService erasures;

    @Autowired
    IdentityProviderRepository identityProviders;

    @Autowired
    AccountRepository accounts;

    @Autowired
    private AgentRuns agentRuns;

    @Autowired
    ReviewRuntimeRepository runtimeRows;

    @Autowired
    RunModelUsage modelUsage;

    @Autowired
    ReviewJobRepository jobs;

    @MockitoSpyBean
    WorkspaceStatementInspector statements;

    ScanReportTestData.Scenario scenario;

    long scenarioAccountId;

    @BeforeEach
    void setup() {
        databaseTestUtils.cleanDatabase();
        scenario = data.scenario();
        scenarioAccountId = Objects.requireNonNull(scenario.owner().account().getId());
        when(custody.find(anyLong(), anyList()))
                .thenAnswer(call -> new HistoryCustody(false, false, List.of(), List.of(), call.getArgument(1)));
        when(authorization.permitsAll(anyLong(), anyCollection(), any())).thenAnswer(call -> {
            long workspace = call.getArgument(0);
            Collection<ResultFacts> rows = call.getArgument(1);
            return rows.stream()
                    .filter(r -> r.workspaceId() == workspace)
                    .map(ResultFacts::id)
                    .collect(Collectors.toSet());
        });
        when(authorization.permits(anyLong(), any(), any()))
                .thenAnswer(call -> ((Result) call.getArgument(1)).getWorkspaceId() == (long) call.getArgument(0));
        // No person of this test has a team with a second address.
        when(people.atEveryAddress(any())).thenAnswer(call -> call.getArgument(0));
    }

    @Test
    void shouldReturnTheActiveScanAsAStandardProblemResponse() {
        var scan = data.scan(scenario, ReviewStatus.RUNNING, Instant.now());
        http.post()
                .uri("/workspaces/" + scenario.owner().workspace().getWorkspaceSlug() + "/practices/reviews")
                .headers(h -> h.setBearerAuth(ReviewIntegrationData.memberToken(scenario.owner())))
                .header("Idempotency-Key", UUID.randomUUID().toString())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(
                        Map.of("repositoryItemId", scenario.repository().getId().toString(), "budgetUsd", "1.0000"))
                .exchange()
                .expectStatus()
                .isEqualTo(409)
                .expectBody()
                .jsonPath("$.title")
                .isEqualTo("Conflict")
                .jsonPath("$.status")
                .isEqualTo(409)
                .jsonPath("$.activeReviewId")
                .isEqualTo(scan.getId().toString());
    }

    @Test
    void shouldCountOpenProblemsByCurrentEvidencePermissionAndReportNoForeignScan() {
        var scan = data.scan(scenario, ReviewStatus.COMPLETE, Instant.now().minusSeconds(60));
        data.result(scenario, scan);
        var foreign = data.scan(data.scenario(), ReviewStatus.COMPLETE, Instant.now());
        assertThat(query.report(scan.getWorkspaceId(), scan.getId()).counts().openProblems())
                .isEqualTo(2);
        assertThatThrownBy(() -> query.report(scan.getWorkspaceId(), foreign.getId()))
                .isInstanceOfSatisfying(
                        ResponseStatusException.class,
                        refusal -> assertThat(refusal.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND));

        when(authorization.permitsAll(anyLong(), anyCollection(), any())).thenReturn(Set.of());

        var counts = query.report(scan.getWorkspaceId(), scan.getId()).counts();
        assertThat(counts.openProblems()).isZero();
        assertThat(counts.problems()).isEqualTo(2);
    }

    /** Reading a team scan's report requires current team membership, also for a workspace administrator. */
    @Test
    void shouldShowATeamScansReportToAnAdministratorOnlyAsATeamMember() {
        var baseline = data.scan(scenario, ReviewStatus.COMPLETE, Instant.now().minusSeconds(180));
        var scan = data.scan(scenario, ReviewStatus.COMPLETE, Instant.now().minusSeconds(120));
        var running = data.scan(scenario, ReviewStatus.RUNNING, Instant.now().minusSeconds(60));
        long ws = scan.getWorkspaceId();
        var rows = new TeamReviewRows(jdbc);
        rows.teamMentoring(ws, true);
        var team = rows.team(ws, Objects.requireNonNull(members.member(ws).getId()));
        for (var ofTeam : List.of(baseline.getId(), scan.getId(), running.getId()))
            rows.audience(ofTeam, "REPOSITORY_COMMIT", ReviewAudience.TEAM, team);
        data.result(scenario, scan);
        var adapter = new ReviewRuntimeQueryAdapter(
                jobs, runtimeRows, agentRuns, modelUsage, mock(ReviewTimingFactsQuery.class));
        when(runtime.usage(anyLong(), any()))
                .thenAnswer(call -> adapter.usage(call.getArgument(0), call.getArgument(1)));
        String root = "/workspaces/" + scenario.owner().workspace().getWorkspaceSlug() + "/practices/reviews/";

        for (var path : List.of("/report", "/report/items", "/report/problems", "/report/sarif"))
            ownerGet(root + scan.getId() + path).expectStatus().isNotFound().expectBody(Void.class);
        rows.join(ws, team, scenarioAccountId);

        var report = scanJson(root + scan.getId() + "/report");
        assertThat(report.path("status").asString()).isEqualTo("COMPLETE");
        assertThat(report.path("ref").asString()).isEqualTo("main");
        assertThat(report.get("requestedBy").isNull()).isFalse();
        assertThat(report.path("baselineScanId").asString())
                .isEqualTo(baseline.getId().toString());
        assertThat(scanJson(root + scan.getId() + "/report/items").get("content"))
                .as("the team scan's items")
                .isNotEmpty();
        ownerGet(root + scan.getId() + "/report/problems").expectStatus().isOk().expectBody(Void.class);
        // The export passes the guard first; this fixture's repository has no source, so it then answers 409, not 404.
        ownerGet(root + scan.getId() + "/report/sarif")
                .expectStatus()
                .isEqualTo(HttpStatus.CONFLICT)
                .expectBody()
                .jsonPath("$.detail")
                .isEqualTo("The repository source is unavailable for export.");

        jdbc.sql("UPDATE project_team SET removed_at = now() WHERE id = :team")
                .param("team", team)
                .update();
        for (var path : List.of("/report", "/report/items", "/report/problems", "/report/sarif"))
            for (var id : List.of(scan.getId(), UUID.randomUUID()))
                ownerGet(root + id + path).expectStatus().isNotFound().expectBody(Void.class);
        http.post()
                .uri(root + running.getId() + "/cancel")
                .headers(h -> h.setBearerAuth(ReviewIntegrationData.memberToken(scenario.owner())))
                .exchange()
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
        assertThat(jdbc.sql("SELECT cancel_requested FROM review WHERE id = :id")
                        .param("id", running.getId())
                        .query(Boolean.class)
                        .single())
                .isFalse();
    }

    /** The scan routes are for admins: a member who is neither staff nor in the team is refused, as before. */
    @Test
    void shouldRefuseAMemberWhoIsNotStaffOnATeamScanAsBefore() {
        var scan = data.scan(scenario, ReviewStatus.COMPLETE, Instant.now().minusSeconds(120));
        long ws = scan.getWorkspaceId();
        var rows = new TeamReviewRows(jdbc);
        rows.teamMentoring(ws, true);
        rows.audience(scan.getId(), "REPOSITORY_COMMIT", ReviewAudience.TEAM, rows.team(ws, scenarioAccountId));
        String token = "mock-jwt-member-" + members.member(ws).getId();
        String root = "/workspaces/" + scenario.owner().workspace().getWorkspaceSlug() + "/practices/reviews/";
        for (var path : List.of("", "/report", "/report/sarif"))
            http.get()
                    .uri(root + scan.getId() + path)
                    .headers(h -> h.setBearerAuth(token))
                    .exchange()
                    .expectStatus()
                    .isForbidden();
    }

    /**
     * The team's administrators can export a scan while they are current members.
     */
    @Test
    void shouldExportATeamScanAsSarifToAdministratorsOnlyAsTeamMembers() {
        scenario = data.scenarioWithSource("course-org/scanned");
        var scan = data.scan(scenario, ReviewStatus.COMPLETE, Instant.now().minusSeconds(120));
        data.result(scenario, scan);
        long ws = scan.getWorkspaceId();
        var rows = new TeamReviewRows(jdbc);
        rows.teamMentoring(ws, true);
        var team = rows.team(ws, Objects.requireNonNull(members.member(ws).getId()));
        rows.audience(scan.getId(), "REPOSITORY_COMMIT", ReviewAudience.TEAM, team);
        String sarif = "/workspaces/" + scenario.owner().workspace().getWorkspaceSlug() + "/practices/reviews/"
                + scan.getId() + "/report/sarif";

        ownerGet(sarif).expectStatus().isNotFound().expectBody(Void.class);
        rows.join(ws, team, Objects.requireNonNull(scenario.owner().account().getId()));

        var run = scanJson(sarif).path("runs").path(0);
        var provenance = run.path("versionControlProvenance").path(0);
        assertThat(provenance.path("repositoryUri").asString()).isEqualTo("https://github.com/course-org/scanned");
        assertThat(provenance.path("revisionId").asString()).isEqualTo("a".repeat(40));
        assertThat(StreamSupport.stream(run.path("results").spliterator(), false)
                        .map(result -> result.path("message").path("text").asString())
                        .toList())
                .containsExactlyInAnyOrder("Problem 0", "Problem 1");
        assertThat(run.path("results"))
                .allSatisfy(result -> assertThat(result.path("locations")
                                .path(0)
                                .path("physicalLocation")
                                .path("artifactLocation")
                                .path("uri")
                                .asString())
                        .isEqualTo("src/Main.java"));
        assertThat(run.path("properties").path("hephaestus").path("counts").has("excludedItemLevelProblems"))
                .as("a scan of files only exports the counts it did before")
                .isFalse();

        jdbc.sql("UPDATE project_team SET removed_at = now() WHERE id = :team")
                .param("team", team)
                .update();
        ownerGet(sarif).expectStatus().isNotFound().expectBody(Void.class);
    }

    enum NotPublic {
        PRIVATE,
        INTERNAL
    }

    /**
     * ADR 0125 decision 7: the scan export covers only repositories that are public on the provider. The scan finished
     * while its repository was public; the repository is private or internal when the export is asked for, so the
     * export refuses and names why. An internal repository is seen by some people only ({@code
     * Repository#isPublicOnProvider}).
     */
    @ParameterizedTest
    @EnumSource(NotPublic.class)
    void shouldRefuseTheSarifExportOfARepositoryThatIsNotPublicOnTheProvider(NotPublic visibility) {
        scenario = data.scenarioWithSource("course-org/scanned");
        var scan = data.scan(scenario, ReviewStatus.COMPLETE, Instant.now().minusSeconds(120));
        data.result(scenario, scan);
        String root = "/workspaces/" + scenario.owner().workspace().getWorkspaceSlug() + "/practices/reviews/"
                + scan.getId() + "/report";
        assertThat(scanJson(root)
                        .path("availability")
                        .path("repositoryVisibility")
                        .asString())
                .as("the report tells the export button that the repository is public")
                .isEqualTo("PUBLIC");
        jdbc.sql("UPDATE repository SET visibility=:visibility, is_private=:private"
                        + " WHERE name_with_owner='course-org/scanned'")
                .param("visibility", visibility.name())
                .param("private", visibility == NotPublic.PRIVATE)
                .update();

        assertThat(scanJson(root)
                        .path("availability")
                        .path("repositoryVisibility")
                        .asString())
                .isEqualTo("NOT_PUBLIC");
        ownerGet(root + "/sarif")
                .expectStatus()
                .isEqualTo(HttpStatus.CONFLICT)
                .expectBody()
                .jsonPath("$.detail")
                .isEqualTo("The export covers public repositories only.");
    }

    /**
     * ADR 0093 decision 13 and ADR 0125 decision 7: a repository counts as public only while a sync confirms it. Its
     * stored visibility is still public, but its last confirmation is older than the maximum age, so the export refuses
     * and says that it is not confirmed, not that the repository is private.
     */
    @Test
    void shouldRefuseTheSarifExportWhileNoRecentSyncConfirmedTheRepositoryPublic() {
        scenario = data.scenarioWithSource("course-org/scanned");
        var scan = data.scan(scenario, ReviewStatus.COMPLETE, Instant.now().minusSeconds(120));
        data.result(scenario, scan);
        String root = "/workspaces/" + scenario.owner().workspace().getWorkspaceSlug() + "/practices/reviews/"
                + scan.getId() + "/report";
        jdbc.sql("UPDATE repository_to_monitor SET repository_visibility_confirmed_at=now() - interval '3 days',"
                        + " public_observation_at=now() - interval '3 days' WHERE name_with_owner='course-org/scanned'")
                .update();

        assertThat(scanJson(root)
                        .path("availability")
                        .path("repositoryVisibility")
                        .asString())
                .isEqualTo("UNCONFIRMED");
        ownerGet(root + "/sarif")
                .expectStatus()
                .isEqualTo(HttpStatus.CONFLICT)
                .expectBody()
                .jsonPath("$.detail")
                .isEqualTo("Hephaestus has not confirmed recently that this repository is public. The export covers"
                        + " public repositories only.");
    }

    /**
     * A rename on the provider keeps the confirmation of the same repository. The repository moved to a path that another
     * monitor of the workspace still holds, so its own monitor keeps the old name; the check follows the provider-stable id.
     */
    @Test
    void shouldExportARenamedRepositoryWhoseOwnMonitorConfirmedItPublic() {
        scenario = data.scenarioWithSource("course-org/scanned");
        var scan = data.scan(scenario, ReviewStatus.COMPLETE, Instant.now().minusSeconds(120));
        data.result(scenario, scan);
        String root = "/workspaces/" + scenario.owner().workspace().getWorkspaceSlug() + "/practices/reviews/"
                + scan.getId() + "/report";
        jdbc.sql(
                        "UPDATE repository SET name_with_owner='course-org/renamed' WHERE name_with_owner='course-org/scanned'")
                .update();
        monitors.saveAndFlush(WorkspaceTestFixtures.repositoryMonitor(
                scenario.owner().workspace(),
                "course-org/renamed",
                ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE)));

        assertThat(scanJson(root)
                        .path("availability")
                        .path("repositoryVisibility")
                        .asString())
                .isEqualTo("PUBLIC");
        ownerGet(root + "/sarif").expectStatus().isOk();
    }

    private WebTestClient.ResponseSpec ownerGet(String uri) {
        return http.get()
                .uri(uri)
                .headers(h -> h.setBearerAuth(ReviewIntegrationData.memberToken(scenario.owner())))
                .exchange();
    }

    private JsonNode scanJson(String uri) {
        return json.readTree(Objects.requireNonNull(ownerGet(uri)
                .expectStatus()
                .isOk()
                .expectBody(String.class)
                .returnResult()
                .getResponseBody()));
    }

    @ParameterizedTest
    @EnumSource(ReviewStatus.class)
    void shouldReportEachPersistedScanState(ReviewStatus status) {
        var scan = data.scan(scenario, status, Instant.now());

        assertThat(query.report(scan.getWorkspaceId(), scan.getId()).status()).isEqualTo(status);
    }

    @Test
    void shouldKeepFrozenScanSourcesCurrentUntilTheItemIsRemoved() {
        var scan = data.scan(scenario, ReviewStatus.COMPLETE, Instant.now());
        var result = data.result(scenario, scan);
        var first = reportItems.items(
                scan.getWorkspaceId(),
                scan.getId(),
                null,
                20,
                new ScanMembershipQueries.ItemFilter(null, null, null, null, null));
        assertThat(first.content())
                .singleElement()
                .isInstanceOfSatisfying(
                        JudgedScanReportItemDTO.class,
                        row -> assertThat(row.currentness()).isEqualTo(Currentness.CURRENT));
        jdbc.sql("UPDATE item SET removed_at=now() WHERE workspace_id=:ws AND id=:item")
                .param("ws", scan.getWorkspaceId())
                .param("item", result.getItemId())
                .update();
        var removed = reportItems.items(
                scan.getWorkspaceId(),
                scan.getId(),
                null,
                20,
                new ScanMembershipQueries.ItemFilter(
                        null, null, null, null, scenario.file().getPath()));
        assertThat(reportItems
                        .items(
                                scan.getWorkspaceId(),
                                scan.getId(),
                                null,
                                20,
                                new ScanMembershipQueries.ItemFilter(null, null, null, null, "absent-file.java"))
                        .content())
                .isEmpty();
        assertThat(removed.content())
                .singleElement()
                .isInstanceOfSatisfying(
                        JudgedScanReportItemDTO.class,
                        row -> assertThat(row.currentness()).isEqualTo(Currentness.STALE));
    }

    @Test
    void shouldReadScanProgressAndReportsWithoutSelectingJobPayloads() {
        var scan = data.scan(scenario, ReviewStatus.RUNNING, Instant.now());
        var result = data.result(scenario, scan);
        var completed = Objects.requireNonNull(membership
                .findByWorkspaceIdAndReviewIdAndPracticeIdAndItemId(
                        scan.getWorkspaceId(), scan.getId(), result.getPracticeId(), result.getItemId())
                .orElseThrow()
                .getJobId());
        var active = invocation(scan.getWorkspaceId(), scan.getId(), ReviewJobStatus.RUNNING);
        var failed = invocation(scan.getWorkspaceId(), scan.getId(), ReviewJobStatus.FAILED);
        jdbc.sql("UPDATE review_job SET capture=jsonb_build_object('tree',repeat('x',1048576))"
                        + " WHERE workspace_id=:ws AND review_id=:review")
                .param("ws", scan.getWorkspaceId())
                .param("review", scan.getId())
                .update();
        var adapter = new ReviewRuntimeQueryAdapter(
                jobs, runtimeRows, agentRuns, modelUsage, mock(ReviewTimingFactsQuery.class));
        when(runtime.jobCounts(scan.getWorkspaceId(), List.of(scan.getId())))
                .thenAnswer(call -> adapter.jobCounts(scan.getWorkspaceId(), List.of(scan.getId())));
        when(runtime.usage(scan.getWorkspaceId(), scan.getId()))
                .thenAnswer(call -> adapter.usage(scan.getWorkspaceId(), scan.getId()));
        clearInvocations(statements);

        assertThat(adapter.runtime(scan.getWorkspaceId(), scan.getId())
                        .orElseThrow()
                        .jobs())
                .extracting(ReviewJobSnapshot::id)
                .containsExactlyInAnyOrder(active, failed, completed);
        assertThat(adapter.activeJobIds(scan.getWorkspaceId(), scan.getId())).containsExactly(active);
        assertThat(jobs.findActiveId(scan.getId(), scan.getWorkspaceId(), Set.of(ReviewJobStatus.RUNNING)))
                .contains(active);
        assertThat(adapter.jobCounts(scan.getWorkspaceId(), List.of(scan.getId()))
                        .get(scan.getId()))
                .containsExactlyInAnyOrderEntriesOf(
                        Map.of(ReviewJobStatus.RUNNING, 1L, ReviewJobStatus.FAILED, 1L, ReviewJobStatus.COMPLETED, 1L));
        assertThat(adapter.jobCounts(scan.getWorkspaceId() + 1, List.of(scan.getId())))
                .isEmpty();
        assertThat(adapter.runtime(scan.getWorkspaceId() + 1, scan.getId())).isEmpty();
        assertThat(adapter.activeJobIds(scan.getWorkspaceId() + 1, scan.getId()))
                .isEmpty();
        RuntimeJobTestData.moveJob(
                jdbcTemplate,
                active,
                () -> jdbc.sql(
                                "UPDATE review_job SET status='QUEUED',completed_at=NULL,cancellation_reason=NULL WHERE workspace_id=:ws AND id=:id")
                        .param("ws", scan.getWorkspaceId())
                        .param("id", active)
                        .update());
        assertThat(adapter.jobCounts(scan.getWorkspaceId(), List.of(scan.getId()))
                        .get(scan.getId()))
                .containsEntry(ReviewJobStatus.QUEUED, 1L)
                .doesNotContainKey(ReviewJobStatus.RUNNING);
        assertThat(query.report(scan.getWorkspaceId(), scan.getId()).counts().reviewed())
                .isOne();
        assertThat(reportItems
                        .items(
                                scan.getWorkspaceId(),
                                scan.getId(),
                                null,
                                20,
                                new ScanMembershipQueries.ItemFilter(null, null, null, null, null))
                        .content())
                .hasSize(1);
        assertThat(reportItems
                        .problems(
                                scan.getWorkspaceId(),
                                scan.getId(),
                                null,
                                20,
                                new ScanMembershipQueries.ProblemFilter(null, null, null, null, false))
                        .content())
                .hasSize(2);

        var sql = ArgumentCaptor.forClass(String.class);
        verify(statements, atLeastOnce()).inspect(sql.capture());
        var jobReads = sql.getAllValues().stream()
                .filter(statement -> statement.contains("review_job"))
                .toList();
        assertThat(jobReads)
                .isNotEmpty()
                .allSatisfy(statement -> assertThat(statement)
                        .doesNotContainPattern("(?i)\\b(capture|input|config_snapshot|output)\\b")
                        .doesNotContain("select *"));
    }

    @Test
    void oneResultWithTwoProblemsHasOneReviewedPairAndTwoProblems() {
        var scan = data.scan(scenario, ReviewStatus.COMPLETE, Instant.now().minusSeconds(60));
        data.result(scenario, scan);
        var report = query.report(scan.getWorkspaceId(), scan.getId());
        assertThat(report.counts().reviewed()).isOne();
        assertThat(report.counts().problems()).isEqualTo(2);
        var recorded = report.recordedCounts();
        assertThat(recorded).isNotNull();
        assertThat(recorded.problems()).isEqualTo(2);
        assertThat(report.problemChanges().added()).isEqualTo(2);
    }

    @Test
    void shouldPinTheEngineBeforeScanReuse() {
        var earlier = data.scan(scenario, ReviewStatus.COMPLETE, Instant.now().minusSeconds(120));
        var result = data.result(scenario, earlier);
        var scan = data.scan(scenario, ReviewStatus.RUNNING, Instant.now());
        long workspace = scan.getWorkspaceId();
        assertThat(store.reuse(
                        workspace, new ReviewAssignmentId(scan.getId(), result.getPracticeId(), result.getItemId())))
                .contains(result.getId());
        assertThat(jdbcTemplate.queryForObject("""
            SELECT r.engine_build FROM review r
            JOIN review_practice p ON p.review_id=r.id AND p.workspace_id=r.workspace_id
            WHERE r.workspace_id=? AND r.id=? AND p.method->>'engineBuild'=r.engine_build
            """, String.class, workspace, scan.getId()))
                .isEqualTo(ReviewEngineBuild.CURRENT.digest());
    }

    /** The scan has a result to reuse and a file to queue, and this build may do neither. */
    @Test
    void shouldEndTheScanOfAnotherEngineAtItsNextTickAndAddNothingToIt(@Autowired ReviewJobLifecycleService lifecycle) {
        var earlier = data.scan(scenario, ReviewStatus.COMPLETE, Instant.now().minusSeconds(120));
        var result = data.result(scenario, earlier);
        var scan = data.scan(scenario, ReviewStatus.RUNNING, Instant.now());
        var kept = data.result(scenario, scan);
        long workspace = scan.getWorkspaceId();
        jdbcTemplate.update(
                "UPDATE review SET engine_build='before-steps' WHERE workspace_id=? AND id=?", workspace, scan.getId());
        assertThat(store.active(100)).contains(new ReviewScanStore.ActiveScan(workspace, scan.getId()));
        assertThat(store.reuse(
                        workspace, new ReviewAssignmentId(scan.getId(), result.getPracticeId(), result.getItemId())))
                .isEmpty();
        var files = mock(ReviewQueue.class);
        var affordable = mock(ScanBudget.class);

        driver(affordable, files, lifecycle).tick();

        assertThat(end(scan)).isEqualTo("CANCELLED ENGINE_CHANGED");
        verifyNoInteractions(files, affordable);
        assertThat(jdbcTemplate.queryForList(
                        "SELECT id FROM result WHERE workspace_id=? AND review_id=?",
                        UUID.class,
                        workspace,
                        scan.getId()))
                .containsExactly(kept.getId());
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM review_job WHERE workspace_id=? AND review_id=?",
                        Long.class,
                        workspace,
                        scan.getId()))
                .isZero();
    }

    @Test
    void shouldExposeDurablePendingScanFactsAndRequireTheTenantLockTransaction() {
        var scan = data.scan(scenario, ReviewStatus.RUNNING, Instant.now());
        assertThat(store.active(100)).contains(new ReviewScanStore.ActiveScan(scan.getWorkspaceId(), scan.getId()));
        ScanExecutionSnapshot facts =
                new TransactionTemplate(transactions).execute(tx -> store.lock(scan.getWorkspaceId(), scan.getId()));
        assertThat(facts).isNotNull().satisfies(s -> {
            assertThat(s.inventoryRecorded()).isTrue();
            assertThat(s.inventoryComplete()).isTrue();
            assertThat(s.listedPracticeIds())
                    .containsExactly(scenario.owner().practice().getId());
            assertThat(s.listed()).isOne();
            assertThat(s.judged()).isZero();
        });
        assertThat(store.pending(scan.getWorkspaceId(), scan.getId(), 1))
                .extracting(s -> s.id().itemId())
                .containsExactly(scenario.file().getId());
        assertThatThrownBy(() -> store.lock(scan.getWorkspaceId(), scan.getId()))
                .isInstanceOf(IllegalTransactionStateException.class);
        new TransactionTemplate(transactions).executeWithoutResult(tx -> {
            assertThat(store.lock(scan.getWorkspaceId(), scan.getId()).review().id())
                    .isEqualTo(scan.getId());
        });
        assertThatThrownBy(() -> new TransactionTemplate(transactions)
                        .executeWithoutResult(tx -> store.lock(scan.getWorkspaceId() + 1, scan.getId())))
                .isInstanceOf(NoSuchElementException.class);
    }

    @Test
    void shouldExcludeLiveInvocationsAndRebindUnjudgedMembershipAfterTheOldInvocationEnds() {
        var scan = data.scan(scenario, ReviewStatus.RUNNING, Instant.now());
        var assignment = new ReviewAssignmentId(
                scan.getId(),
                scenario.owner().practice().getId(),
                scenario.file().getId());
        var first = invocation(scan.getWorkspaceId(), scan.getId(), ReviewJobStatus.QUEUED);
        assignments.bind(scan.getWorkspaceId(), scan.getId(), first, List.of(assignment));
        when(runtime.activeJobIds(scan.getWorkspaceId(), scan.getId())).thenReturn(Set.of(first));
        assertThat(store.pending(scan.getWorkspaceId(), scan.getId(), 10)).isEmpty();
        var next = invocation(scan.getWorkspaceId(), scan.getId(), ReviewJobStatus.FAILED);
        assertThatThrownBy(() -> assignments.bind(scan.getWorkspaceId(), scan.getId(), next, List.of(assignment)))
                .isInstanceOf(IllegalStateException.class);
        RuntimeJobTestData.moveJob(
                jdbcTemplate,
                first,
                () -> jdbc.sql(
                                "UPDATE review_job SET status='FAILED',completed_at=now() WHERE workspace_id=:ws AND id=:job")
                        .param("ws", scan.getWorkspaceId())
                        .param("job", first)
                        .update());
        RuntimeJobTestData.moveJob(
                jdbcTemplate,
                next,
                () -> jdbc.sql(
                                "UPDATE review_job SET status='QUEUED',completed_at=NULL,cancellation_reason=NULL WHERE workspace_id=:ws AND id=:job")
                        .param("ws", scan.getWorkspaceId())
                        .param("job", next)
                        .update());
        when(runtime.activeJobIds(scan.getWorkspaceId(), scan.getId())).thenReturn(Set.of(next));
        assertThat(store.pending(scan.getWorkspaceId(), scan.getId(), 10))
                .extracting(s -> s.id())
                .containsExactly(assignment);
        assignments.bind(scan.getWorkspaceId(), scan.getId(), next, List.of(assignment));
        var bound = membership
                .findByWorkspaceIdAndReviewIdAndPracticeIdAndItemId(
                        scan.getWorkspaceId(), scan.getId(), assignment.practiceId(), assignment.itemId())
                .orElseThrow();
        assertThat(bound.getJobId()).isEqualTo(next);
        assertThat(bound.getResultId()).isNull();
    }

    private UUID invocation(long workspaceId, UUID reviewId, ReviewJobStatus status) {
        var id = UUID.randomUUID();
        var run = RuntimeJobTestData.insertRun(jdbc, workspaceId, reviewId, status.name(), 0);
        jdbc.sql("INSERT INTO"
                        + " review_job(id,review_id,workspace_id,status,run_id,attempt,processing_status,trace_id,input,config_snapshot,submitted_at,started_at,completed_at)"
                        + " VALUES(:id,:review,:ws,:status,:run,(SELECT lease_epoch-1 FROM agent_run WHERE id=:run),'PENDING',:trace,CAST(:input AS jsonb),'{}'::jsonb,:at,CASE WHEN"
                        + " :status='QUEUED' THEN NULL ELSE CAST(:at AS timestamptz) END,CASE WHEN :status='FAILED' THEN CAST(:at"
                        + " AS timestamptz) ELSE NULL END)")
                .param("id", id)
                .param("run", run)
                .param("review", reviewId)
                .param("ws", workspaceId)
                .param("status", status.name())
                .param(
                        "input",
                        json.writeValueAsString(Map.of(
                                "itemId",
                                scenario.file().getId(),
                                "assignments",
                                List.of(new ReviewAssignmentId(
                                        reviewId,
                                        scenario.owner().practice().getId(),
                                        scenario.file().getId())))))
                .param("trace", id.toString().replace("-", ""))
                .param("at", Timestamp.from(Instant.now()))
                .update();
        return id;
    }

    /** One list holds the scans of every workspace, so a scan whose repository is gone must not keep it from being read. */
    @Test
    void shouldEndTheScansOfRemovedRepositoriesAndAdvanceAnotherWorkspacesScanInTheSameTick(
            @Autowired ReviewJobLifecycleService lifecycle, @Autowired ReviewJobCompletionService settlement) {
        var running = data.scan(scenario, ReviewStatus.RUNNING, Instant.now().minusSeconds(60));
        var job = invocation(running.getWorkspaceId(), running.getId(), ReviewJobStatus.RUNNING);
        var file = new ReviewAssignmentId(
                running.getId(),
                scenario.owner().practice().getId(),
                scenario.file().getId());
        assignments.bind(running.getWorkspaceId(), running.getId(), job, List.of(file));
        var recorded = new ReviewRuntimeQueryAdapter(
                jobs, runtimeRows, agentRuns, modelUsage, mock(ReviewTimingFactsQuery.class));
        when(runtime.activeJobIds(anyLong(), any()))
                .thenAnswer(call -> recorded.activeJobIds(call.getArgument(0), call.getArgument(1)));
        when(runtime.unsettledJobIds(anyLong(), any()))
                .thenAnswer(call -> recorded.unsettledJobIds(call.getArgument(0), call.getArgument(1)));
        var waiting = data.scenario();
        var queued = data.scan(waiting, ReviewStatus.QUEUED, Instant.now().minusSeconds(50));
        var kept = data.scenario();
        var other = data.scan(kept, ReviewStatus.RUNNING, Instant.now().minusSeconds(40));
        for (var repository : List.of(scenario.repository(), waiting.repository()))
            jdbc.sql("UPDATE item SET removed_at=now() WHERE workspace_id=:ws AND id=:id")
                    .param("ws", repository.getWorkspaceId())
                    .param("id", repository.getId())
                    .update();
        var files = mock(ReviewQueue.class);
        var affordable = mock(ScanBudget.class);
        when(affordable.permits(any(), anyList())).thenReturn(true);
        var driver = driver(affordable, files, lifecycle);

        driver.tick();

        assertThat(end(queued)).isEqualTo("CANCELLED CANCELLED");
        verify(files)
                .enqueue(
                        argThat(review -> review.id().equals(other.getId())),
                        eq(kept.file().getId()),
                        eq(List.of(new ReviewAssignmentId(
                                other.getId(),
                                kept.owner().practice().getId(),
                                kept.file().getId()))));
        verifyNoMoreInteractions(files);
        assertThat(jdbc.sql("SELECT status || ' ' || cancellation_reason FROM review_job WHERE workspace_id=:ws"
                                + " AND id=:id")
                        .param("ws", running.getWorkspaceId())
                        .param("id", job)
                        .query(String.class)
                        .single())
                .isEqualTo("CANCELLED REVIEW_ENDED");

        driver.tick();
        assertThat(end(running)).as("before the cancelled job settles").isEqualTo("RUNNING none");

        ScheduledLocks.free(jdbcTemplate, ReviewJobCompletionService.class, "tick");
        settlement.tick();
        driver.tick();
        assertThat(end(running)).isEqualTo("CANCELLED CANCELLED");
        assertThat(membership.findByWorkspaceIdAndReviewIdAndPracticeIdAndItemId(
                        running.getWorkspaceId(), running.getId(), file.practiceId(), file.itemId()))
                .hasValueSatisfying(member -> assertThat(member.getState()).isEqualTo(ReviewItemState.WITHHELD));
        assertThat(end(other)).isEqualTo("RUNNING none");
        // Only the driver reads a review of removed work.
        assertThat(reviews.find(running.getWorkspaceId(), running.getId())).isEmpty();
    }

    private ScanDriver driver(ScanBudget affordable, ReviewQueue files, ReviewJobLifecycleService lifecycle) {
        return new ScanDriver(
                store,
                mock(ReviewScanReuse.class),
                reviews,
                mock(ReviewStart.class),
                mock(ScanService.class),
                affordable,
                files,
                jobs,
                lifecycle,
                new TransactionTemplate(transactions),
                new ScanProperties(100, 10000, Duration.ofMinutes(1), Duration.ofHours(24)),
                Clock.systemUTC());
    }

    /** The files of the other practice are settled, so only the withheld ones keep the scan from being complete. */
    @Test
    void shouldEndAScanAsPartialWithTheReasonOfThePracticeThatPlanningWithheld(
            @Autowired ReviewJobLifecycleService lifecycle, @Autowired ItemIndexService index) {
        var earlier = data.scan(scenario, ReviewStatus.COMPLETE, Instant.now().minusSeconds(120));
        var result = data.result(scenario, earlier);
        var scan = data.scan(scenario, ReviewStatus.RUNNING, Instant.now().minusSeconds(60));
        long workspace = scan.getWorkspaceId();
        long file = scenario.file().getId();
        assertThat(store.reuse(workspace, new ReviewAssignmentId(scan.getId(), result.getPracticeId(), file)))
                .contains(result.getId());
        var withheld = data.filePractice(scenario, scan, "MODEL_PURPOSE_UNKNOWN");
        var listed = new ScanListedItem(
                Objects.requireNonNull(index.findAll(workspace, List.of(file)).get(file)),
                new ItemVersion(ScanReportTestData.version(), null));
        store.list(workspace, scan.getId(), withheld.getId(), List.of(listed), true);
        var files = mock(ReviewQueue.class);

        driver(mock(ScanBudget.class), files, lifecycle).tick();

        assertThat(end(scan)).isEqualTo("PARTIAL RESULT_WITHHELD");
        verifyNoInteractions(files);
        var report = query.report(workspace, scan.getId());
        assertThat(report.counts().withheld()).isOne();
        assertThat(report.practices())
                .filteredOn(practice -> practice.practiceSlug().equals(withheld.getSlug()))
                .singleElement()
                .satisfies(practice -> {
                    assertThat(practice.status()).isEqualTo(ReviewPracticeStatus.WITHHELD);
                    assertThat(practice.reason()).isEqualTo("MODEL_PURPOSE_UNKNOWN");
                });
    }

    private String end(Review review) {
        return jdbc.sql("SELECT status || ' ' || COALESCE(stop_reason,'none') FROM review WHERE workspace_id=:ws"
                        + " AND id=:id")
                .param("ws", review.getWorkspaceId())
                .param("id", review.getId())
                .query(String.class)
                .single();
    }

    @Test
    void shouldFreezeCancellationCountsOnlyAfterTerminalProcessingRecordsTheFailure() {
        var scan = data.scan(scenario, ReviewStatus.RUNNING, Instant.now());
        long workspaceId = scan.getWorkspaceId();
        UUID reviewId = scan.getId();
        var jobId = invocation(workspaceId, reviewId, ReviewJobStatus.RUNNING);
        var assignment = new ReviewAssignmentId(
                reviewId, scenario.owner().practice().getId(), scenario.file().getId());
        assignments.bind(workspaceId, reviewId, jobId, List.of(assignment));
        RuntimeJobTestData.moveJob(
                jdbcTemplate,
                jobId,
                () -> jdbc.sql("UPDATE review_job SET"
                                + " status='CANCELLED',started_at=now(),execution_started_at=now(),completed_at=now()"
                                + " WHERE workspace_id=:ws AND id=:id")
                        .param("ws", workspaceId)
                        .param("id", jobId)
                        .update());
        when(runtime.activeJobIds(workspaceId, reviewId)).thenReturn(Set.of());
        when(runtime.unsettledJobIds(workspaceId, reviewId)).thenReturn(Set.of(jobId));
        assertThat(reviews.cancel(workspaceId, reviewId)).isTrue();
        assertThat(jdbc.sql("SELECT report IS NULL FROM review WHERE workspace_id=:ws AND id=:id")
                        .param("ws", workspaceId)
                        .param("id", reviewId)
                        .query(Boolean.class)
                        .single())
                .isTrue();
        assignments.fail(
                workspaceId,
                assignment,
                jobId,
                ReviewStopReason.CANCELLED,
                "The invoked execution stopped before admitting a result.");
        jdbc.sql("UPDATE review_job SET processing_status='FAILED' WHERE workspace_id=:ws AND id=:id")
                .param("ws", workspaceId)
                .param("id", jobId)
                .update();
        when(runtime.unsettledJobIds(workspaceId, reviewId)).thenReturn(Set.of());
        reviews.complete(
                workspaceId,
                reviewId,
                new ReviewCompletion(
                        ReviewStatus.CANCELLED, ReviewStopReason.CANCELLED, Instant.now(), scan.getOrderedAt()));
        var report = query.report(workspaceId, reviewId);
        assertThat(report.status()).isEqualTo(ReviewStatus.CANCELLED);
        var recorded = report.recordedCounts();
        assertThat(recorded).isNotNull();
        assertThat(recorded.withheld()).isOne();
        assertThat(recorded.notReviewed()).isZero();
        assertThat(recorded.reviewed()).isZero();
        assertThat(jdbc.sql("SELECT COUNT(*) FROM result WHERE workspace_id=:ws AND review_id=:review")
                        .param("ws", workspaceId)
                        .param("review", reviewId)
                        .query(Integer.class)
                        .single())
                .isZero();
    }

    /** Lists a second file for the scan's practice, which nothing has reviewed yet. */
    private Item listAnotherFile(Review scan) {
        return Objects.requireNonNull(new TransactionTemplate(transactions).execute(tx -> {
            var created = new Item();
            created.setWorkspaceId(scan.getWorkspaceId());
            created.setKind(new ItemKind("scm.file"));
            created.setParentId(scenario.repository().getId());
            created.setPath("src/Other.java");
            created.setCreatedAt(Instant.now());
            items.saveAndFlush(created);
            membership.saveAndFlush(ReviewItem.builder()
                    .workspaceId(scan.getWorkspaceId())
                    .reviewId(scan.getId())
                    .practiceId(scenario.owner().practice().getId())
                    .itemId(created.getId())
                    .itemKind(created.getKind().value())
                    .itemPath(created.getPath())
                    .itemVersion("file-version-two")
                    .build());
            jdbc.sql("UPDATE review_practice SET items_listed=2 WHERE workspace_id=:ws AND review_id=:review AND"
                            + " practice_id=:practice")
                    .param("ws", scan.getWorkspaceId())
                    .param("review", scan.getId())
                    .param("practice", scenario.owner().practice().getId())
                    .update();
            return created;
        }));
    }

    @Test
    void shouldRetainFileCaptureRefusalWithoutWithholdingTheWholeScanPractice() {
        var scan = data.scan(scenario, ReviewStatus.RUNNING, Instant.now());
        var other = listAnotherFile(scan);
        var job = invocation(scan.getWorkspaceId(), scan.getId(), ReviewJobStatus.RUNNING);
        assignments.bind(
                scan.getWorkspaceId(),
                scan.getId(),
                job,
                List.of(new ReviewAssignmentId(
                        scan.getId(),
                        scenario.owner().practice().getId(),
                        scenario.file().getId())));
        when(runtime.runtime(scan.getWorkspaceId(), scan.getId()))
                .thenReturn(Optional.of(new ReviewRuntimeSnapshot(List.of(new ReviewJobSnapshot(
                        job,
                        ReviewJobStatus.RUNNING,
                        0,
                        ProcessingStatus.PENDING,
                        Instant.now(),
                        Instant.now(),
                        null,
                        null,
                        null,
                        job.toString())))));
        when(runtime.activeJobIds(scan.getWorkspaceId(), scan.getId())).thenReturn(Set.of(job));
        var copiedPerson = new PersonCopyIdentity("GITHUB", "https://github.com", "copied-from-refused-file", null);
        when(custody.find(scan.getWorkspaceId(), List.of(job)))
                .thenReturn(new HistoryCustody(false, false, List.of(copiedPerson), List.of(), List.of(job)));
        assignments.capture(
                scan.getWorkspaceId(),
                scan.getId(),
                job,
                0,
                null,
                List.of(new ReviewCaptureDecision(
                        scenario.owner().practice().getId(),
                        ReviewPracticeStatus.FAILED,
                        "CAPTURE_FAILED",
                        json.createObjectNode().put("status", "FAILED"))));
        var refused = membership
                .findByWorkspaceIdAndReviewIdAndPracticeIdAndItemId(
                        scan.getWorkspaceId(),
                        scan.getId(),
                        scenario.owner().practice().getId(),
                        scenario.file().getId())
                .orElseThrow();
        var detail = refused.getDetail();
        assertThat(detail).isNotNull();
        assertThat(detail.path("captureDecision").path("status").asString()).isEqualTo("FAILED");
        // One refused file leaves the practice running for the scan's other files.
        assertThat(jdbc.sql("SELECT status FROM review_practice WHERE workspace_id=:ws AND review_id=:review AND"
                                + " practice_id=:practice")
                        .param("ws", scan.getWorkspaceId())
                        .param("review", scan.getId())
                        .param("practice", scenario.owner().practice().getId())
                        .query(String.class)
                        .single())
                .isEqualTo("RUNNING");
        assertThat(detail.path("custody").path("complete").asBoolean()).isFalse();
        assertThat(detail.path("custody").path("sourceJobIds").get(0).asString())
                .isEqualTo(job.toString());
        assertThat(refused.getResultId()).isNull();
        assertThat(store.pending(scan.getWorkspaceId(), scan.getId(), 10))
                .extracting(s -> s.id().itemId())
                .containsExactly(other.getId());
        signInProvider(8, "GITHUB", "https://github.com");
        jdbc.sql("UPDATE review_item SET job_id=NULL WHERE workspace_id=:ws AND job_id=:job")
                .param("ws", scan.getWorkspaceId())
                .param("job", job)
                .update();
        assignments.bind(
                scan.getWorkspaceId(),
                scan.getId(),
                job,
                List.of(new ReviewAssignmentId(
                        scan.getId(), scenario.owner().practice().getId(), other.getId())));
        assignments.capture(
                scan.getWorkspaceId(),
                scan.getId(),
                job,
                0,
                null,
                List.of(new ReviewCaptureDecision(
                        scenario.owner().practice().getId(),
                        ReviewPracticeStatus.READY,
                        null,
                        json.createObjectNode())));
        assertThat(jdbc.sql("""
                        SELECT count(*) AS requested,
                          count(*) FILTER (WHERE detail->>'captureStatus' = 'READY') AS possible,
                          count(*) FILTER (WHERE state IN ('JUDGED','REUSED')) AS covered
                        FROM review_item WHERE workspace_id=:ws AND review_id=:review
                        """)
                        .param("ws", scan.getWorkspaceId())
                        .param("review", scan.getId())
                        .query((row, n) ->
                                List.of(row.getInt("requested"), row.getInt("possible"), row.getInt("covered")))
                        .single())
                .containsExactly(2, 1, 0);
        jdbc.sql("UPDATE review_item SET job_id=NULL WHERE workspace_id=:ws AND job_id=:job")
                .param("ws", scan.getWorkspaceId())
                .param("job", job)
                .update();
        jdbc.sql("DELETE FROM review_job WHERE workspace_id=:ws AND id=:job")
                .param("ws", scan.getWorkspaceId())
                .param("job", job)
                .update();
        var capturedStore = personData.contributors().stream()
                .filter(c -> c.store().equals("review_item"))
                .findFirst()
                .orElseThrow();
        var capturedRows = capturedStore
                .select(new PersonScope(
                        null, List.of(new PersonIdentity(8, "copied-from-refused-file", null)), List.of()))
                .rows();
        assertThat(capturedRows)
                .anySatisfy(key -> assertThat(key.columns().get("item_id"))
                        .isEqualTo(Long.toString(scenario.file().getId())));
        new TransactionTemplate(transactions).executeWithoutResult(tx -> {
            var snapshot = store.lock(scan.getWorkspaceId(), scan.getId());
            assertThat(snapshot.review().practices()).hasSize(1);
            assertThat(snapshot.listed()).isEqualTo(2);
            assertThat(snapshot.withheld()).isOne();
        });
    }

    @Test
    void acceptedChangesOpenCountsAndPagesWithoutChangingRecordedFacts() {
        var scan = data.scan(scenario, ReviewStatus.COMPLETE, Instant.now().minusSeconds(60));
        var result = data.result(scenario, scan);
        var before = query.report(scan.getWorkspaceId(), scan.getId());
        marks.create(
                scan.getWorkspaceId(),
                result.getId(),
                ResultMarkKind.ACCEPTED,
                scenarioAccountId,
                "This tradeoff is accepted");
        var after = query.report(scan.getWorkspaceId(), scan.getId());
        assertThat(after.counts().openProblems()).isZero();
        assertThat(after.recordedCounts()).isEqualTo(before.recordedCounts());
        assertThat(after.problemChanges()).isEqualTo(before.problemChanges());
        assertThat(after.practices().getFirst().counts().openProblems()).isZero();
        assertThat(reportItems
                        .problems(
                                scan.getWorkspaceId(),
                                scan.getId(),
                                null,
                                20,
                                new ScanMembershipQueries.ProblemFilter(null, null, null, null, true))
                        .content())
                .isEmpty();
        assertThat(reportItems
                        .problems(
                                scan.getWorkspaceId(),
                                scan.getId(),
                                null,
                                20,
                                new ScanMembershipQueries.ProblemFilter(null, null, null, null, false))
                        .content())
                .hasSize(2);
    }

    /** A practice of the repository itself plans one pair on the repository: it is a pair, and the repository no file. */
    @Test
    void shouldCountTheRepositoryPairOfAScanAsAPairAndNotAsAFile() {
        var scan = data.scan(scenario, ReviewStatus.RUNNING, Instant.now());
        data.repositoryPractice(scenario, scan, false);
        data.terminal(scan, ReviewStatus.COMPLETE, null);

        var report = query.report(scan.getWorkspaceId(), scan.getId());

        assertThat(report.counts().files()).as("src/Main.java only").isOne();
        assertThat(report.counts().practiceItemPairs()).isEqualTo(2);
    }

    /**
     * SARIF locates each problem in a file. A practice of the repository itself has none, so the export counts its
     * problem apart, and the run's listing and baseline are those of the files: complete, and compared with the earlier
     * scan, although the repository's practice is new to the scan and did not list completely (ADR 0167 decision 5).
     */
    @Test
    void shouldExportTheFileProblemsWithTheirBaselineWhenTheScanAlsoJudgedTheRepository() {
        scenario = data.scenarioWithSource("course-org/scanned");
        var earlier = data.scan(scenario, ReviewStatus.COMPLETE, Instant.now().minusSeconds(120));
        data.result(scenario, earlier);
        var later = data.scan(scenario, ReviewStatus.COMPLETE, Instant.now().minusSeconds(60));
        var repository = data.repositoryPractice(scenario, later, true);
        jdbc.sql("UPDATE review_practice SET listing_complete=false WHERE review_id=:review AND practice_id=:practice")
                .param("review", later.getId())
                .param("practice", repository.getId())
                .update();
        data.result(scenario, later);
        assertThat(query.report(later.getWorkspaceId(), later.getId()).comparison())
                .isEqualTo(Comparison.MIXED);

        var run = scanJson("/workspaces/" + scenario.owner().workspace().getWorkspaceSlug() + "/practices/reviews/"
                        + later.getId() + "/report/sarif")
                .path("runs")
                .path(0);

        assertThat(StreamSupport.stream(run.path("results").spliterator(), false)
                        .map(result -> result.path("message").path("text").asString())
                        .toList())
                .containsExactlyInAnyOrder("Problem 0", "Problem 1");
        assertThat(run.path("tool").path("driver").path("rules"))
                .extracting(rule -> rule.path("id").asString())
                .containsExactly(scenario.owner().practice().getSlug());
        assertThat(run.path("results"))
                .allSatisfy(result -> assertThat(result.has("baselineState")).isTrue());
        assertThat(run.path("baselineGuid").asString())
                .isEqualTo(earlier.getId().toString());
        assertThat(run.path("invocations").path(0).path("executionSuccessful").asBoolean())
                .isTrue();
        var facts = run.path("properties").path("hephaestus");
        assertThat(facts.path("listingComplete").asBoolean()).isTrue();
        assertThat(facts.path("comparisonReasons").toString()).isEqualTo("[\"COMPARABLE\"]");
        assertThat(facts.path("counts").path("excludedItemLevelProblems").asLong())
                .isOne();
    }

    /** The digest is part of the run's stable id, so a scan of the last release keeps the id that it exported before. */
    @Test
    void shouldExportTheStoredModelDigestAlsoWhenTheFirstPracticeHasNoModel() {
        scenario = data.scenarioWithSource("course-org/scanned");
        var scan = data.scan(scenario, ReviewStatus.COMPLETE, Instant.now().minusSeconds(120));
        data.result(scenario, scan);
        var stored = modelDigest(scan, scenario.owner().practice().getId());
        assertThat(exportedId(scan)).contains("/" + stored + "/");

        var mixed = data.scan(scenario, ReviewStatus.COMPLETE, Instant.now().minusSeconds(60));
        var other = data.filePractice(scenario, mixed, null);
        jdbc.sql("UPDATE review_practice SET method=jsonb_build_object('epoch',1,'modelDigest',"
                        + "review_model_digest('[]'::jsonb),'models','[]'::jsonb)"
                        + " WHERE review_id=:review AND practice_id=:practice")
                .param("review", mixed.getId())
                .param("practice", scenario.owner().practice().getId())
                .update();
        data.result(scenario, mixed);
        assertThat(modelDigest(mixed, other.getId())).isEqualTo(stored);
        assertThat(exportedId(mixed)).contains("/" + stored + "/");
    }

    private String modelDigest(Review review, long practice) {
        return jdbc.sql("SELECT method->>'modelDigest' FROM review_practice WHERE review_id=:review"
                        + " AND practice_id=:practice")
                .param("review", review.getId())
                .param("practice", practice)
                .query(String.class)
                .single();
    }

    private String exportedId(Review review) {
        return scanJson("/workspaces/" + scenario.owner().workspace().getWorkspaceSlug() + "/practices/reviews/"
                        + review.getId() + "/report/sarif")
                .path("runs")
                .path(0)
                .path("automationDetails")
                .path("id")
                .asString();
    }

    /**
     * On a first scan each problem of a file is new. The repository's own problem names no file, so it carries no
     * baseline state there either, as the scan's count of problem changes leaves it out.
     */
    @Test
    void shouldLeaveTheRepositoryProblemWithoutAStateWhenTheScanIsTheFirst() {
        var scan = data.scan(scenario, ReviewStatus.COMPLETE, Instant.now());
        var repository = data.repositoryPractice(scenario, scan, true);
        data.result(scenario, scan);

        var problems = reportItems
                .problems(
                        scan.getWorkspaceId(),
                        scan.getId(),
                        null,
                        20,
                        new ScanMembershipQueries.ProblemFilter(null, null, null, null, false))
                .content();

        assertThat(problems)
                .filteredOn(problem -> problem.practiceSlug().equals(repository.getSlug()))
                .singleElement()
                .satisfies(problem -> assertThat(problem.baselineState()).isNull());
        assertThat(problems)
                .filteredOn(problem -> !problem.practiceSlug().equals(repository.getSlug()))
                .extracting(ScanReportProblemDTO::baselineState)
                .containsOnly(ProblemBaselineState.NEW)
                .hasSize(2);
    }

    /**
     * A problem is compared with the baseline by the file that it names. The repository's own problem names none, so it
     * carries no baseline state, while the file's problems compare as before.
     */
    @Test
    void shouldCompareTheFileProblemsWithTheBaselineAndLeaveTheRepositoryProblemWithoutAState() {
        var earlier = data.scan(scenario, ReviewStatus.COMPLETE, Instant.now().minusSeconds(120));
        data.result(scenario, earlier);
        var later = data.scan(scenario, ReviewStatus.COMPLETE, Instant.now().minusSeconds(60));
        var repository = data.repositoryPractice(scenario, later, true);
        data.result(scenario, later);

        var problems = reportItems
                .problems(
                        later.getWorkspaceId(),
                        later.getId(),
                        null,
                        20,
                        new ScanMembershipQueries.ProblemFilter(null, null, null, null, false))
                .content();

        assertThat(problems)
                .filteredOn(problem -> problem.practiceSlug().equals(repository.getSlug()))
                .singleElement()
                .satisfies(problem -> {
                    assertThat(problem.item().path()).isNull();
                    assertThat(problem.baselineState()).isNull();
                });
        assertThat(problems)
                .filteredOn(problem -> !problem.practiceSlug().equals(repository.getSlug()))
                .extracting(ScanReportProblemDTO::baselineState)
                .containsOnly(ProblemBaselineState.UNCHANGED)
                .hasSize(2);
    }

    @Test
    void shouldReportAnExcludedFileWithoutWithholdingOrInventingAnOutcome() {
        var scan = data.scan(scenario, ReviewStatus.RUNNING, Instant.now());
        var practice = scenario.owner().practice().getId();
        var file = scenario.file();
        membership.deleteById(new ReviewItem.Id(scan.getId(), practice, file.getId()));
        jdbc.sql("UPDATE review_practice SET items_listed=0 WHERE workspace_id=:ws AND review_id=:review")
                .param("ws", scan.getWorkspaceId())
                .param("review", scan.getId())
                .update();
        store.exclusions(
                scan.getWorkspaceId(),
                scan.getId(),
                List.of(new ScanExcludedItem(
                        new ItemRef(
                                file.getWorkspaceId(),
                                file.getId(),
                                file.getKind(),
                                null,
                                file.getParentId(),
                                file.getPath()),
                        ItemExclusionReason.FILE_TOO_LARGE,
                        2_097_153)));
        data.terminal(scan, ReviewStatus.COMPLETE, null);
        var report = query.report(scan.getWorkspaceId(), scan.getId());
        assertThat(report.status()).isEqualTo(ReviewStatus.COMPLETE);
        assertThat(report.counts().files()).isZero();
        assertThat(report.counts().practiceItemPairs()).isZero();
        assertThat(report.counts().met()).isZero();
        assertThat(report.counts().withheld()).isZero();
        var excluded = report.exclusions();
        assertThat(excluded).isNotNull().hasSize(1);
        assertThat(excluded.getFirst().reason()).isEqualTo(ItemExclusionReason.FILE_TOO_LARGE);
        assertThat(excluded.getFirst().path()).isEqualTo(file.getPath());
        assertThat(excluded.getFirst().sizeBytes()).isEqualTo(2_097_153);
    }

    @Test
    void shouldPrioritizeUnreviewedThenOldestFilesBeforePathOrder() {
        var oldFile = items.findById(scenario.file().getId()).orElseThrow();
        var oldScenario = new ScanReportTestData.Scenario(scenario.owner(), scenario.repository(), oldFile);
        var at = Instant.now().minusSeconds(300);
        data.result(oldScenario, data.scan(oldScenario, ReviewStatus.COMPLETE, at));
        var recentFile = new Item();
        recentFile.setWorkspaceId(oldFile.getWorkspaceId());
        recentFile.setKind(oldFile.getKind());
        recentFile.setParentId(oldFile.getParentId());
        recentFile.setPath("a-recent.java");
        recentFile.setCreatedAt(at);
        items.saveAndFlush(recentFile);
        var recentScenario = new ScanReportTestData.Scenario(scenario.owner(), scenario.repository(), recentFile);
        data.result(recentScenario, data.scan(recentScenario, ReviewStatus.COMPLETE, at.plusSeconds(100)));
        var unseenFile = new Item();
        unseenFile.setWorkspaceId(oldFile.getWorkspaceId());
        unseenFile.setKind(oldFile.getKind());
        unseenFile.setParentId(oldFile.getParentId());
        unseenFile.setPath("zz-unseen.java");
        unseenFile.setCreatedAt(at);
        items.saveAndFlush(unseenFile);
        var current = data.scan(oldScenario, ReviewStatus.RUNNING, at.plusSeconds(200));
        var practice = scenario.owner().practice().getId();
        for (var file : List.of(recentFile, unseenFile)) {
            membership.saveAndFlush(ReviewItem.builder()
                    .workspaceId(current.getWorkspaceId())
                    .reviewId(current.getId())
                    .practiceId(practice)
                    .itemId(file.getId())
                    .itemKind(file.getKind().value())
                    .itemPath(file.getPath())
                    .itemVersion(ScanReportTestData.version())
                    .build());
        }
        assertThat(membership.pending(current.getWorkspaceId(), current.getId(), new UUID[0], PageRequest.of(0, 10)))
                .extracting(ReviewItemRepository.PendingAssignment::getItemId)
                .containsExactly(unseenFile.getId(), oldFile.getId(), recentFile.getId());
        assertThat(membership.pending(
                        current.getWorkspaceId() + 1, current.getId(), new UUID[0], PageRequest.of(0, 10)))
                .isEmpty();
    }

    @Test
    void shouldCompareBothPinnedStandardsWhenTheCriteriaChange(@Autowired PracticeVersionService versions) {
        var earlier = data.scan(scenario, ReviewStatus.COMPLETE, Instant.now().minusSeconds(120));
        data.result(scenario, earlier);
        var practice = scenario.owner().practice();
        var original = versions.definitionOf(practice.getCurrentVersion());
        var changed =
                versions.append(practice, DefinitionTestFixtures.withCriteria(original, "Check the new rule."), null);
        var later = data.scan(scenario, ReviewStatus.COMPLETE, Instant.now().minusSeconds(60));
        data.result(scenario, later);

        var report = query.report(later.getWorkspaceId(), later.getId());
        assertThat(report.baselineScanId()).isEqualTo(earlier.getId());
        assertThat(report.comparison()).isEqualTo(Comparison.STANDARD_CHANGED);
        assertThat(report.practices().getFirst().practiceVersionId())
                .isEqualTo(Objects.requireNonNull(changed.getId()).toString());
    }

    @Test
    void shouldExportTheOriginalRuleWhenAReusedResultPredatesAnEdit(@Autowired PracticeVersionService versions) {
        scenario = data.scenarioWithSource("course-org/scanned");
        var earlier = data.scan(scenario, ReviewStatus.COMPLETE, Instant.now().minusSeconds(120));
        var result = data.result(scenario, earlier);
        var later = data.scan(scenario, ReviewStatus.RUNNING, Instant.now().minusSeconds(60));
        var id = new ReviewAssignmentId(later.getId(), result.getPracticeId(), result.getItemId());
        assertThat(store.reuse(later.getWorkspaceId(), id)).contains(result.getId());
        data.terminal(later, ReviewStatus.COMPLETE, null);
        var practice = scenario.owner().practice();
        var original = versions.definitionOf(practice.getCurrentVersion());
        versions.append(practice, DefinitionTestFixtures.withCriteria(original, "Check the new rule."), null);

        var run = scanJson("/workspaces/" + scenario.owner().workspace().getWorkspaceSlug() + "/practices/reviews/"
                        + later.getId() + "/report/sarif")
                .path("runs")
                .path(0);
        var rule = run.path("tool").path("driver").path("rules").path(0);
        assertThat(rule.path("id").asString()).isEqualTo(practice.getSlug());
        assertThat(rule.path("fullDescription").path("text").asString()).isEqualTo(original.criteria());
    }

    @Test
    void reusedMembershipKeepsItsOriginalProducerAndAcceptedVerdictIsReusable() {
        var original = data.scan(scenario, ReviewStatus.COMPLETE, Instant.now().minusSeconds(120));
        var result = data.result(scenario, original);
        marks.create(
                original.getWorkspaceId(),
                result.getId(),
                ResultMarkKind.ACCEPTED,
                scenarioAccountId,
                "Accept the known tradeoff");
        var current = data.scan(scenario, ReviewStatus.RUNNING, Instant.now().minusSeconds(10));
        var id = new ReviewAssignmentId(current.getId(), result.getPracticeId(), result.getItemId());
        assertThat(store.reuse(current.getWorkspaceId(), id)).contains(result.getId());
        data.terminal(current, ReviewStatus.COMPLETE, null);
        var page = reportItems.items(
                current.getWorkspaceId(),
                current.getId(),
                null,
                10,
                new ScanMembershipQueries.ItemFilter(null, null, null, null, null));
        assertThat(page.content()).hasSize(1);
        assertThat(page.content().getFirst()).isInstanceOf(ReusedScanReportItemDTO.class);
        var report = query.report(current.getWorkspaceId(), current.getId());
        assertThat(report.counts().reviewed()).isOne();
        assertThat(report.counts().reused()).isOne();
        assertThat(report.counts().openProblems()).isZero();
    }

    @Test
    void shouldPersistOneReusePassAndKeepReusedMembershipAfterALaterMark() {
        var original = data.scan(scenario, ReviewStatus.COMPLETE, Instant.now().minusSeconds(120));
        var result = data.result(scenario, original);
        var current = data.scan(scenario, ReviewStatus.RUNNING, Instant.now().minusSeconds(10));
        reuse.reuseListed(
                current.getWorkspaceId(), current.getId(), Instant.now().plusSeconds(60));
        var member = membership
                .findByWorkspaceIdAndReviewIdAndPracticeIdAndItemId(
                        current.getWorkspaceId(), current.getId(), result.getPracticeId(), result.getItemId())
                .orElseThrow();
        assertThat(member.getState()).isEqualTo(ReviewItemState.REUSED);
        assertThat(member.getResultId()).isEqualTo(result.getId());
        assertThat(reports.require(current.getWorkspaceId(), current.getId())
                        .getChecks()
                        .path("reuseComplete")
                        .asBoolean())
                .isTrue();
        marks.create(
                current.getWorkspaceId(),
                result.getId(),
                ResultMarkKind.INCORRECT,
                scenarioAccountId,
                "The claim is incorrect");
        reuse.reuseListed(
                current.getWorkspaceId(), current.getId(), Instant.now().plusSeconds(60));
        var id = new ReviewAssignmentId(current.getId(), result.getPracticeId(), result.getItemId());
        assertThat(store.reuse(current.getWorkspaceId(), id)).contains(result.getId());
    }

    @ParameterizedTest
    @CsvSource(
            nullValues = "-",
            value = {
                "REUSED, false, COMPLETE, DONE, -",
                "REUSED, true, CANCELLED, DONE, -",
                "REUSED_AND_UNREACHED, false, PARTIAL, WITHHELD, NOT_RUN",
                "NONE, false, PARTIAL, WITHHELD, NOT_RUN"
            })
    void shouldEndAPracticeThatNoFileStartedAsDoneOnlyWhenTheScanReusedEveryPair(
            String pairs, boolean cancelled, ReviewStatus end, ReviewPracticeStatus status, @Nullable String reason) {
        var original = data.scan(scenario, ReviewStatus.COMPLETE, Instant.now().minusSeconds(120));
        data.result(scenario, original);
        var current = data.scan(scenario, ReviewStatus.RUNNING, Instant.now().minusSeconds(10));
        long workspaceId = current.getWorkspaceId();
        jdbc.sql("UPDATE review_practice SET status='QUEUED',listing_complete=:listed WHERE workspace_id=:ws AND"
                        + " review_id=:review")
                .param("listed", !pairs.equals("NONE"))
                .param("ws", workspaceId)
                .param("review", current.getId())
                .update();
        if (pairs.equals("NONE"))
            jdbc.sql("DELETE FROM review_item WHERE workspace_id=:ws AND review_id=:review")
                    .param("ws", workspaceId)
                    .param("review", current.getId())
                    .update();
        reuse.reuseListed(workspaceId, current.getId(), Instant.now().plusSeconds(60));
        if (pairs.equals("REUSED_AND_UNREACHED")) listAnotherFile(current);

        if (cancelled) assertThat(reviews.cancel(workspaceId, current.getId())).isTrue();
        else
            reviews.complete(
                    workspaceId,
                    current.getId(),
                    new ReviewCompletion(ReviewStatus.COMPLETE, null, Instant.now(), current.getOrderedAt()));

        var report = query.report(workspaceId, current.getId());
        assertThat(report.status()).isEqualTo(end);
        assertThat(report.counts().reused()).isEqualTo(pairs.equals("NONE") ? 0 : 1);
        assertThat(report.practices()).singleElement().satisfies(practice -> {
            assertThat(practice.status()).isEqualTo(status);
            assertThat(practice.reason()).isEqualTo(reason);
        });
        assertThat(summaries
                        .summary(reports.require(workspaceId, current.getId()))
                        .practices())
                .singleElement()
                .satisfies(practice -> {
                    assertThat(practice.status().name()).isEqualTo(status.name());
                    assertThat(practice.reason()).isEqualTo(reason);
                    // The observation that the scan kept, not a claim that it recorded none.
                    assertThat(Objects.requireNonNull(practice.results()).notMet())
                            .isEqualTo(pairs.equals("NONE") ? 0 : 1);
                });
    }

    @Test
    void shouldReadAnOlderScanAsOperationalAndCountItsReusedPairAsReviewed() {
        var original = data.scan(scenario, ReviewStatus.COMPLETE, Instant.now().minusSeconds(120));
        var result = data.result(scenario, original);
        var current = data.scan(scenario, ReviewStatus.RUNNING, Instant.now().minusSeconds(10));
        var id = new ReviewAssignmentId(current.getId(), result.getPracticeId(), result.getItemId());
        assertThat(store.reuse(current.getWorkspaceId(), id)).contains(result.getId());
        data.terminal(current, ReviewStatus.COMPLETE, null);

        var summary = summaries.summary(reports.require(current.getWorkspaceId(), current.getId()));

        assertThat(summary.audience()).isEqualTo(new ReviewAudienceDTO(ReviewAudience.OPERATIONAL, null));
        assertThat(summary.versionKind()).isEqualTo(ReviewVersionKind.REPOSITORY_COMMIT);
        assertThat(summary.setup()).isNull();
        assertThat(summary.reviewedVersion()).isNull();
        // The same practice of the same commit as the scan it compares with.
        assertThat(summary.change())
                .isEqualTo(new ReviewChangeDTO(original.getId(), ReviewDifference.SAME, ReviewDifference.SAME));
        assertThat(summary.practices()).extracting(ReviewPracticeDTO::level).containsOnly(PracticeLevel.MEMBER);
        // The one planned pair is reviewed, and it is the reused one.
        assertThat(summary.coverage())
                .containsExactly(new ReviewCoverageDTO(PracticeLevel.MEMBER, new ReviewItemCountsDTO(1, 1, 1, 0, 0)));
    }

    @Test
    void runtimeWithheldAndClosedUnreachedRemainSeparate() {
        var scan = data.scan(scenario, ReviewStatus.RUNNING, Instant.now());
        assignments.withhold(
                scan.getWorkspaceId(),
                new ReviewAssignmentId(
                        scan.getId(),
                        scenario.owner().practice().getId(),
                        scenario.file().getId()),
                CandidateRefusal.QUOTE_UNVERIFIED,
                "The captured text cannot verify this quote.");
        data.terminal(scan, ReviewStatus.PARTIAL, ReviewStopReason.RESULT_WITHHELD);
        assertThat(query.report(scan.getWorkspaceId(), scan.getId()).counts().withheld())
                .isOne();
        var next = data.scan(scenario, ReviewStatus.RUNNING, Instant.now());
        data.terminal(next, ReviewStatus.CANCELLED, ReviewStopReason.CANCELLED);
        var report = query.report(next.getWorkspaceId(), next.getId());
        assertThat(report.counts().withheld()).isZero();
        assertThat(report.counts().notReviewed()).isOne();
    }

    @Test
    void inaccessibleProofIsRedactedAndReportedUnavailable() {
        var scan = data.scan(scenario, ReviewStatus.COMPLETE, Instant.now().minusSeconds(60));
        data.result(scenario, scan);
        when(authorization.permitsAll(anyLong(), anyCollection(), any())).thenReturn(Set.of());
        var report = query.report(scan.getWorkspaceId(), scan.getId());
        assertThat(report.availability().withheldProofPairs()).isOne();
        assertThat(report.counts().problems()).isEqualTo(2);
        assertThat(report.counts().openProblems()).isZero();
        assertThat(reportItems
                        .problems(
                                scan.getWorkspaceId(),
                                scan.getId(),
                                null,
                                20,
                                new ScanMembershipQueries.ProblemFilter(null, null, null, null, false))
                        .content())
                .isEmpty();
    }

    @Test
    void rawExpiryKeepsAggregateAndReturnsGoneForProofPages() {
        var scan = data.scan(scenario, ReviewStatus.COMPLETE, Instant.now().minusSeconds(401L * 86400));
        data.result(scenario, scan);
        retention.purgeWorkspace(scan.getWorkspaceId(), Instant.now().minusSeconds(400L * 86400));
        var report = query.report(scan.getWorkspaceId(), scan.getId());
        assertThat(report.availability().expired()).isTrue();
        var recorded = report.recordedCounts();
        assertThat(recorded).isNotNull();
        assertThat(recorded.problems()).isEqualTo(2);
        assertThatThrownBy(() -> reportItems.items(
                        scan.getWorkspaceId(),
                        scan.getId(),
                        null,
                        20,
                        new ScanMembershipQueries.ItemFilter(null, null, null, null, null)))
                .isInstanceOf(ResponseStatusException.class)
                .satisfies(error -> assertThat(((ResponseStatusException) error)
                                .getStatusCode()
                                .value())
                        .isEqualTo(410));
    }

    @Test
    void problemCursorCannotBeReplayedAgainstAnotherScan() {
        var first = data.scan(scenario, ReviewStatus.COMPLETE, Instant.now().minusSeconds(60));
        data.result(scenario, first);
        var page = reportItems.problems(
                first.getWorkspaceId(),
                first.getId(),
                null,
                1,
                new ScanMembershipQueries.ProblemFilter(null, null, null, null, false));
        assertThat(page.nextCursor()).isNotNull();
        var second = data.scan(scenario, ReviewStatus.COMPLETE, Instant.now());
        assertThatThrownBy(() -> reportItems.problems(
                        second.getWorkspaceId(),
                        second.getId(),
                        page.nextCursor(),
                        1,
                        new ScanMembershipQueries.ProblemFilter(null, null, null, null, false)))
                .isInstanceOf(ResponseStatusException.class);
    }

    @Test
    void erasureRemovesProofReferencesAndKeepsLabelledCloseCounts() {
        var scan = data.scan(scenario, ReviewStatus.COMPLETE, Instant.now().minusSeconds(60));
        var result = data.result(scenario, scan);
        var before = query.report(scan.getWorkspaceId(), scan.getId());
        assertThat(reports.eraseResultReferences(scan.getWorkspaceId(), List.of(result.getId())))
                .isOne();
        var after = query.report(scan.getWorkspaceId(), scan.getId());
        assertThat(after.recordedCounts()).isEqualTo(before.recordedCounts());
        assertThat(after.availability().withheldProofPairs()).isOne();
        assertThat(reportItems
                        .items(
                                scan.getWorkspaceId(),
                                scan.getId(),
                                null,
                                20,
                                new ScanMembershipQueries.ItemFilter(null, null, null, null, null))
                        .content())
                .isEmpty();
    }

    /** Personal data erasure reaches the same transactional bean through its port, one workspace at a time. */
    @Test
    void erasureThroughThePortRemovesTheSameReferencesOnlyInTheGivenWorkspace() {
        assertThat(erasure).isSameAs(reports);
        var scan = data.scan(scenario, ReviewStatus.COMPLETE, Instant.now().minusSeconds(60));
        var result = data.result(scenario, scan);
        var foreign =
                data.scan(data.scenario(), ReviewStatus.COMPLETE, Instant.now().minusSeconds(60));
        var before = query.report(scan.getWorkspaceId(), scan.getId());
        var filter = new ScanMembershipQueries.ItemFilter(null, null, null, null, null);
        var items = reportItems
                .items(scan.getWorkspaceId(), scan.getId(), null, 20, filter)
                .content();
        assertThat(items).isNotEmpty();

        assertThat(erasure.eraseResultReferences(foreign.getWorkspaceId(), List.of(result.getId())))
                .isZero();
        assertThat(erasure.eraseResultReferences(scan.getWorkspaceId(), List.of()))
                .isZero();
        assertThat(query.report(scan.getWorkspaceId(), scan.getId()).availability())
                .isEqualTo(before.availability());
        assertThat(reportItems
                        .items(scan.getWorkspaceId(), scan.getId(), null, 20, filter)
                        .content())
                .hasSameSizeAs(items);

        assertThat(erasure.eraseResultReferences(scan.getWorkspaceId(), List.of(result.getId())))
                .isOne();
        var after = query.report(scan.getWorkspaceId(), scan.getId());
        assertThat(after.recordedCounts()).isEqualTo(before.recordedCounts());
        assertThat(after.availability().withheldProofPairs()).isOne();
        assertThat(reportItems
                        .items(scan.getWorkspaceId(), scan.getId(), null, 20, filter)
                        .content())
                .isEmpty();
    }

    @Test
    void exactlyTwentyPercentRemovalIsSuspectAndIncompleteListingNeverRemoves() {
        var present = new ArrayList<Long>();
        present.add(scenario.file().getId());
        for (int n = 0; n < 4; n++) {
            present.add(file("src/Other" + n + ".java").getId());
        }
        var scan = data.scan(scenario, ReviewStatus.RUNNING, Instant.now());
        store.inventory(scan.getWorkspaceId(), scan.getId(), present.subList(0, 4), true);
        var guard = query.report(scan.getWorkspaceId(), scan.getId()).removalGuard();
        assertThat(guard.previousFiles()).isEqualTo(5);
        assertThat(guard.wouldRemove()).isOne();
        assertThat(guard.state()).isEqualTo(RemovalGuardState.SUSPECT_LISTING);
        assertThat(items.findById(present.getLast()).orElseThrow().getRemovedAt())
                .isNull();
        store.inventory(scan.getWorkspaceId(), scan.getId(), List.of(), false);
        assertThat(query.report(scan.getWorkspaceId(), scan.getId())
                        .removalGuard()
                        .state())
                .isEqualTo(RemovalGuardState.INCOMPLETE_LISTING);
        assertThat(items.findById(scenario.file().getId()).orElseThrow().getRemovedAt())
                .isNull();
    }

    /**
     * Two files are missing, and the first of them has the result with the later id. The deletion of results locks them
     * in id order, so an end of the results file by file would hold the later one and wait for the earlier one.
     */
    @Test
    void shouldEndTheResultsOfAllRemovedFilesInIdOrder() {
        var other = new ScanReportTestData.Scenario(scenario.owner(), scenario.repository(), file("src/Other.java"));
        var present = new ArrayList<Long>();
        for (int n = 0; n < 9; n++)
            present.add(file("src/Present" + n + ".java").getId());
        UUID earlier;
        UUID later;
        // The ids are random, and one scan stores one result of a file, so each attempt is a scan of its own.
        do {
            earlier = data.result(
                            other,
                            data.scan(
                                    other, ReviewStatus.COMPLETE, Instant.now().minusSeconds(60)))
                    .getId();
            later = data.result(
                            scenario,
                            data.scan(
                                    scenario,
                                    ReviewStatus.COMPLETE,
                                    Instant.now().minusSeconds(60)))
                    .getId();
        } while (later.toString().compareTo(earlier.toString()) < 0);
        var inIdOrder = List.of(earlier, later);
        var scan = data.scan(scenario, ReviewStatus.RUNNING, Instant.now());

        var outcome = meetings.meet(
                Tx.stopping(
                        () -> new TransactionTemplate(transactions).execute(status -> {
                            for (var id : inIdOrder)
                                jdbcTemplate.queryForList("SELECT id FROM result WHERE id=? FOR UPDATE", id);
                            return "locked";
                        }),
                        "FOR UPDATE"),
                Tx.running(() -> {
                    store.inventory(scan.getWorkspaceId(), scan.getId(), present, true);
                    return "removed";
                }));

        assertThat(outcome.secondWaited()).isTrue();
        assertThat(jdbcTemplate.queryForList(
                        "SELECT end_reason FROM result WHERE id IN (?,?)", String.class, earlier, later))
                .containsExactly("REMOVED", "REMOVED");
    }

    private Item file(String path) {
        var file = new Item();
        file.setWorkspaceId(scenario.owner().workspace().getId());
        file.setKind(new ItemKind("scm.file"));
        file.setParentId(scenario.repository().getId());
        file.setPath(path);
        file.setCreatedAt(Instant.now().minusSeconds(7200));
        return items.saveAndFlush(file);
    }

    @Test
    void retainedCustodySelectsDeveloperlessCopiedProofWithoutRuntimeJobRows() {
        var scan = data.scan(scenario, ReviewStatus.COMPLETE, Instant.now().minusSeconds(60));
        var result = data.result(scenario, scan);
        assertThat(result.getDeveloperId()).isNull();
        var member = membership
                .findByWorkspaceIdAndReviewIdAndPracticeIdAndItemId(
                        scan.getWorkspaceId(), scan.getId(), result.getPracticeId(), result.getItemId())
                .orElseThrow();
        var copy = new PersonCopyIdentity("GITHUB", "https://github.com", "copied-person", null);
        var detail = (ObjectNode) Objects.requireNonNull(member.getDetail()).deepCopy();
        new TransactionTemplate(transactions)
                .executeWithoutResult(ignored -> custodies.record(
                        member,
                        detail,
                        new HistoryCustody(
                                true,
                                false,
                                List.of(copy),
                                List.of(),
                                List.of(Objects.requireNonNull(member.getJobId())))));
        member.setDetail(detail);
        membership.saveAndFlush(member);
        signInProvider(8, "GITHUB", "https://github.com");
        var person = new PersonScope(null, List.of(new PersonIdentity(8, "copied-person", null)), List.of());
        var store = personData.contributors().stream()
                .filter(c -> c.store().equals("result"))
                .findFirst()
                .orElseThrow();
        assertThat(store.select(person).rows())
                .anySatisfy(key -> assertThat(key.columns().get("id"))
                        .isEqualTo(result.getId().toString()));
        assertThat(store.select(new PersonScope(
                                null, List.of(new PersonIdentity(8, "different-person", null)), List.of()))
                        .rows())
                .isEmpty();
    }

    /**
     * An Outline capture records the team of each person it copied. A request without a team covers the person in every
     * team, as the receipt store reads it: export finds the copy, erasure deletes it, and the result it authorizes is
     * selected.
     */
    @Test
    void shouldExportAndEraseATeamKeyedOutlineCopyForARequestWithoutATeam() {
        var scan = data.scan(scenario, ReviewStatus.COMPLETE, Instant.now().minusSeconds(60));
        var result = data.result(scenario, scan);
        var member = membership
                .findByWorkspaceIdAndReviewIdAndPracticeIdAndItemId(
                        scan.getWorkspaceId(), scan.getId(), result.getPracticeId(), result.getItemId())
                .orElseThrow();
        var copy = new PersonCopyIdentity("OUTLINE", "https://outline.example", "outline-person", "team-1")
                .withMadeChange(false);
        var detail = (ObjectNode) Objects.requireNonNull(member.getDetail()).deepCopy();
        new TransactionTemplate(transactions)
                .executeWithoutResult(ignored -> custodies.record(
                        member,
                        detail,
                        new HistoryCustody(
                                true,
                                false,
                                List.of(copy),
                                List.of(),
                                List.of(Objects.requireNonNull(member.getJobId())))));
        member.setDetail(detail);
        membership.saveAndFlush(member);
        signInProvider(9, "OUTLINE", "https://outline.example");
        var person = new PersonScope(null, List.of(new PersonIdentity(9, "outline-person", null)), List.of());
        var copies = personData.contributors().stream()
                .filter(c -> c.store().equals("review_item_copied_identity"))
                .findFirst()
                .orElseThrow();
        var results = personData.contributors().stream()
                .filter(c -> c.store().equals("result"))
                .findFirst()
                .orElseThrow();

        var selection = copies.select(person);

        assertThat(PersonDataBundles.records(copies, selection, person))
                .singleElement()
                .satisfies(row ->
                        assertThat(row.toString()).contains("outline-person", "team-1", "\"made_change\":false"));
        assertThat(results.select(person).rows())
                .anySatisfy(key -> assertThat(key.columns().get("id"))
                        .isEqualTo(result.getId().toString()));
        Long erased = new TransactionTemplate(transactions).execute(ignored -> copies.erase(selection, person));
        assertThat(erased).isEqualTo(1L);
        assertThat(custodies.read(member).orElseThrow().copiedIdentities()).isEmpty();
    }

    /**
     * An instance-only erasure of an Outline person whose copy names a team, admitted on this release. It reaches the
     * copy, its review item and the result that the copy authorizes, and the request completes.
     */
    @Test
    void shouldEraseATeamKeyedOutlineCopyAndItsProofForAnInstanceOnlyErasure() {
        var scan = data.scan(scenario, ReviewStatus.COMPLETE, Instant.now().minusSeconds(60));
        var result = data.result(scenario, scan);
        var member = membership
                .findByWorkspaceIdAndReviewIdAndPracticeIdAndItemId(
                        scan.getWorkspaceId(), scan.getId(), result.getPracticeId(), result.getItemId())
                .orElseThrow();
        String origin = "https://outline-" + UUID.randomUUID() + ".example";
        long provider = Objects.requireNonNull(identityProviders
                .saveAndFlush(new IdentityProvider(IdentityProviderType.OUTLINE, origin))
                .getId());
        var detail = (ObjectNode) Objects.requireNonNull(member.getDetail()).deepCopy();
        new TransactionTemplate(transactions)
                .executeWithoutResult(ignored -> custodies.record(
                        member,
                        detail,
                        new HistoryCustody(
                                true,
                                false,
                                List.of(new PersonCopyIdentity("OUTLINE", origin, "outline-person", "team-1")),
                                List.of(),
                                List.of(Objects.requireNonNull(member.getJobId())))));
        member.setDetail(detail);
        membership.saveAndFlush(member);
        var identities = List.of(new PersonIdentity(provider, "outline-person", null));
        signInProvider(provider, "OUTLINE", origin);
        // The privacy journal looks for the provider among all of them.
        when(people.providers()).thenReturn(List.of(new PersonIdentityResolver.Provider(provider, "OUTLINE", origin)));
        when(people.resolve(isNull(), anyList()))
                .thenReturn(new PersonScope(null, identities, List.of(), List.of(), List.of(), List.of(), List.of()));
        var administrator = new Account("Upgrade erasure administrator");
        administrator.setAppRole(Account.AppRole.APP_ADMIN);
        long administratorId =
                Objects.requireNonNull(accounts.saveAndFlush(administrator).getId());
        UUID id = erasures.preview(administratorId, null, identities).request().getId();
        var preview = erasures.get(id);
        assertThat(preview.request().getState()).isEqualTo(PersonDataRequest.State.PREVIEW);
        erasures.requestErasure(id, administratorId, true, false);

        erasures.run(id);

        assertThat(erasures.get(id).request().getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
        assertThat(jdbc.sql("SELECT count(*) FROM result WHERE id=:id")
                        .param("id", result.getId())
                        .query(Long.class)
                        .single())
                .isZero();
        assertThat(jdbc.sql("SELECT count(*) FROM review_item WHERE review_id=:review")
                        .param("review", scan.getId())
                        .query(Long.class)
                        .single())
                .isZero();
        assertThat(jdbc.sql(
                                "SELECT count(*) FROM review_item_copied_identity WHERE review_id=:review AND subject=:subject")
                        .param("review", scan.getId())
                        .param("subject", "outline-person")
                        .query(Long.class)
                        .single())
                .isZero();
    }

    /**
     * A preview that the earlier release made froze no selection for the copies. This release refuses it, so the
     * erasure it admits always comes from a selection that this release made and an admin saw.
     */
    @Test
    void shouldRefuseAPreviewThatTheEarlierReleaseMade() {
        var scan = data.scan(scenario, ReviewStatus.COMPLETE, Instant.now().minusSeconds(60));
        var result = data.result(scenario, scan);
        var member = membership
                .findByWorkspaceIdAndReviewIdAndPracticeIdAndItemId(
                        scan.getWorkspaceId(), scan.getId(), result.getPracticeId(), result.getItemId())
                .orElseThrow();
        String origin = "https://outline-" + UUID.randomUUID() + ".example";
        long provider = Objects.requireNonNull(identityProviders
                .saveAndFlush(new IdentityProvider(IdentityProviderType.OUTLINE, origin))
                .getId());
        var detail = (ObjectNode) Objects.requireNonNull(member.getDetail()).deepCopy();
        new TransactionTemplate(transactions)
                .executeWithoutResult(ignored -> custodies.record(
                        member,
                        detail,
                        new HistoryCustody(
                                true,
                                false,
                                List.of(new PersonCopyIdentity("OUTLINE", origin, "outline-person", "team-1")),
                                List.of(),
                                List.of(Objects.requireNonNull(member.getJobId())))));
        member.setDetail(detail);
        membership.saveAndFlush(member);
        var identities = List.of(new PersonIdentity(provider, "outline-person", null));
        signInProvider(provider, "OUTLINE", origin);
        when(people.resolve(isNull(), anyList()))
                .thenReturn(new PersonScope(null, identities, List.of(), List.of(), List.of(), List.of(), List.of()));
        var administrator = new Account("Upgrade erasure administrator");
        administrator.setAppRole(Account.AppRole.APP_ADMIN);
        long administratorId =
                Objects.requireNonNull(accounts.saveAndFlush(administrator).getId());
        UUID id = erasures.preview(administratorId, null, identities).request().getId();
        // As the earlier release froze it: no copy store.
        Map<String, PersonDataSelection> frozen = new HashMap<>(json.readValue(
                jdbc.sql("SELECT selections_json FROM person_data_request WHERE id=:id")
                        .param("id", id)
                        .query(String.class)
                        .single(),
                new TypeReference<Map<String, PersonDataSelection>>() {}));
        frozen.remove("review_item_copied_identity");
        jdbc.sql("UPDATE person_data_request SET selections_json=:frozen WHERE id=:id")
                .param("frozen", json.writeValueAsString(frozen))
                .param("id", id)
                .update();

        assertThatThrownBy(() -> erasures.requestErasure(id, administratorId, true, false))
                .hasMessageContaining("Create a new preview");
        assertThat(erasures.get(id).request().getState()).isEqualTo(PersonDataRequest.State.PREVIEW);
        assertThat(jdbc.sql("SELECT count(*) FROM result WHERE id=:id")
                        .param("id", result.getId())
                        .query(Long.class)
                        .single())
                .isOne();
    }

    /**
     * Two scans that both covered files X and Y. A page that shows scan A's X and scan B's Y reads exactly those two
     * members, never A's Y or B's X.
     */
    @Test
    void shouldReadTheCustodyOfExactlyTheRequestedMembersOfOverlappingScans() {
        var scanA = data.scan(scenario, ReviewStatus.COMPLETE, Instant.now().minusSeconds(60));
        var scanB = data.scan(scenario, ReviewStatus.COMPLETE, Instant.now().minusSeconds(30));
        var fileY = new Item();
        fileY.setWorkspaceId(scanA.getWorkspaceId());
        fileY.setKind(new ItemKind("scm.file"));
        fileY.setParentId(scenario.repository().getId());
        fileY.setPath("src/Other.java");
        fileY.setCreatedAt(Instant.now().minusSeconds(7200));
        items.saveAndFlush(fileY);
        long fileX = Objects.requireNonNull(scenario.file().getId());
        long y = Objects.requireNonNull(fileY.getId());
        var aX = copiedBy(member(scanA, fileX), "a-x");
        var aY = copiedBy(member(scanA, y), "a-y");
        var bX = copiedBy(member(scanB, fileX), "b-x");
        var bY = copiedBy(member(scanB, y), "b-y");

        var read = custodies.custodies(scanA.getWorkspaceId(), List.of(aX, bY));

        assertThat(read).containsOnlyKeys(ReviewItemCustody.id(aX), ReviewItemCustody.id(bY));
        assertThat(Objects.requireNonNull(read.get(ReviewItemCustody.id(aX))).copiedIdentities())
                .extracting(PersonCopyIdentity::subject)
                .containsExactly("a-x");
        assertThat(Objects.requireNonNull(read.get(ReviewItemCustody.id(bY))).copiedIdentities())
                .extracting(PersonCopyIdentity::subject)
                .containsExactly("b-y");
        assertThat(custodies.custodies(scanA.getWorkspaceId(), List.of(aY, bX)))
                .containsOnlyKeys(ReviewItemCustody.id(aY), ReviewItemCustody.id(bX));
    }

    /** The provider of each person who has an identity there, and of nobody else. */
    private void signInProvider(long id, String type, String serverUrl) {
        when(people.providersOf(any())).thenAnswer(call -> {
            PersonScope person = call.getArgument(0);
            return person.identities().stream().anyMatch(identity -> identity.providerId() == id)
                    ? List.of(new PersonIdentityResolver.Provider(id, type, serverUrl))
                    : List.of();
        });
    }

    /** The scan's member for {@code itemId}, created when the scan has none yet. */
    private ReviewItem member(Review scan, long itemId) {
        var workItem =
                items.findByIdAndWorkspaceId(itemId, scan.getWorkspaceId()).orElseThrow();
        return membership
                .findByWorkspaceIdAndReviewIdAndPracticeIdAndItemId(
                        scan.getWorkspaceId(),
                        scan.getId(),
                        scenario.owner().practice().getId(),
                        itemId)
                .orElseGet(() -> membership.saveAndFlush(ReviewItem.builder()
                        .workspaceId(scan.getWorkspaceId())
                        .reviewId(scan.getId())
                        .practiceId(scenario.owner().practice().getId())
                        .itemId(itemId)
                        .itemKind(workItem.getKind().value())
                        .itemPath(workItem.getPath())
                        .itemVersion(ScanReportTestData.version())
                        .detail(json.createObjectNode().putNull("developerId"))
                        .build()));
    }

    /** Records that the member's capture copied one person, named {@code subject}. */
    private ReviewItem copiedBy(ReviewItem member, String subject) {
        var detail = (ObjectNode) Objects.requireNonNull(member.getDetail()).deepCopy();
        new TransactionTemplate(transactions)
                .executeWithoutResult(ignored -> custodies.record(
                        member,
                        detail,
                        new HistoryCustody(
                                true,
                                false,
                                List.of(new PersonCopyIdentity("GITHUB", "https://github.com", subject, null)),
                                List.of(),
                                List.of())));
        member.setDetail(detail);
        return membership.saveAndFlush(member);
    }
}
