package de.tum.cit.aet.hephaestus.work.activity.overview;

import static de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures.WITH_CURRENT_ACCESS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.assertj.core.api.SoftAssertions.assertSoftly;

import com.zaxxer.hikari.HikariDataSource;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.accounts.privacy.PersonDataBundles;
import de.tum.cit.aet.hephaestus.accounts.privacy.PersonDataRequest;
import de.tum.cit.aet.hephaestus.accounts.privacy.PersonDataService;
import de.tum.cit.aet.hephaestus.accounts.privacy.TestDataOwner;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.ai.spi.HistoryCustody;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLifecycle;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.integrations.github.connection.GitHubAppConfig;
import de.tum.cit.aet.hephaestus.connections.integrations.gitlab.connection.GitLabConfig;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.practices.version.DefinitionTestFixtures;
import de.tum.cit.aet.hephaestus.practices.version.PracticeVersionService;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.testconfig.MockSecurityContextUtils;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.SqlReadMeasurement;
import de.tum.cit.aet.hephaestus.testconfig.TestAuthUtils;
import de.tum.cit.aet.hephaestus.testconfig.WithMentorUser;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.activity.ActivityAutomation;
import de.tum.cit.aet.hephaestus.work.activity.ActivityAutomationRepository;
import de.tum.cit.aet.hephaestus.work.activity.ActivityEventRepository;
import de.tum.cit.aet.hephaestus.work.activity.ActivityEventType;
import de.tum.cit.aet.hephaestus.work.activity.ActivityTargetType;
import de.tum.cit.aet.hephaestus.work.activity.EveryActivityEvent;
import de.tum.cit.aet.hephaestus.work.activity.PersonSettings;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.ActivityActionDTO;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.ActivityActionSeriesDTO.ActivityActionBucketDTO;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.ActivityContributorKind;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.ActivityCoverageDTO;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.ActivityLastWorkDTO;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.ActivityPeopleDTO;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.ActivityPersonDTO;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.ActivityPersonDetailDTO;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.ActivitySourcePeopleDTO;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.OpenWorkDTO;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.OwnActivitySourceDTO;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.ReviewerDTO;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.ReviewerDTO.ReviewerState;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.WorkItemDTO;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.WorkItemListDTO;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.item.ItemRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.Issue;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.IssueRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.issuecomment.IssueComment;
import de.tum.cit.aet.hephaestus.work.scm.domain.issuecomment.IssueCommentRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmReferences;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmVersion;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.Organization;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.OrganizationRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.CheckState;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequestRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.RequestedReviewer.ReviewState;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreview.PullRequestReview;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreview.PullRequestReviewRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.team.Team;
import de.tum.cit.aet.hephaestus.work.scm.domain.team.TeamRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.team.membership.TeamMembership;
import de.tum.cit.aet.hephaestus.work.scm.domain.team.membership.TeamMembershipRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.team.permission.TeamRepositoryPermission;
import de.tum.cit.aet.hephaestus.work.scm.domain.team.permission.TeamRepositoryPermissionRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.scm.events.EventContext;
import de.tum.cit.aet.hephaestus.work.scm.events.RepositoryRef;
import de.tum.cit.aet.hephaestus.work.scm.events.ScmDomainEvent;
import de.tum.cit.aet.hephaestus.work.scm.events.ScmEventPayload;
import de.tum.cit.aet.hephaestus.work.scm.workspace.settings.WorkspaceTeamSettingsService;
import de.tum.cit.aet.hephaestus.work.spi.ItemRegistration;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadAccess.Feature;
import de.tum.cit.aet.hephaestus.work.workspace.RepositoryToMonitor;
import de.tum.cit.aet.hephaestus.work.workspace.RepositoryToMonitorRepository;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.spi.ReviewAudience;
import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import java.util.function.Function;
import javax.sql.DataSource;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.reactive.server.StatusAssertions;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.util.UriBuilder;
import org.springframework.web.util.UriComponentsBuilder;

/**
 * The Activity read model against real rows: what counts, whose activity a scope covers, and what is open for
 * one member. Every range but the default one is pinned so a slow run cannot move an event across a boundary.
 */
@WithMentorUser
class ActivityControllerIntegrationTest extends AbstractWorkspaceIntegrationTest {

    private static final String FROM = "2026-01-01T00:00:00Z";
    private static final String TO = "2026-02-01T00:00:00Z";
    private static final Instant DAY = Instant.parse("2026-01-10T12:00:00Z");
    private static final String COMPLETE_HISTORY = "UPDATE repository_to_monitor SET issue_backfill_high_water_mark=0,"
            + " pull_request_backfill_high_water_mark=0 WHERE workspace_id=?";
    /** The role a GitLab collaborator sync stores for Reporter (20) and for Guest (10). */
    private static final String REPORTER = "TRIAGE";

    private static final String GUEST = "READ";

    @Autowired
    private ItemIndexService items;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private ConnectionLifecycle connectionLifecycle;

    @Autowired
    private IdentityRepository publicIdentities;

    @Autowired
    private WebTestClient webTestClient;

    @Autowired
    private ActivityEventRepository activityEventRepository;

    @Autowired
    private ActivityPeopleQueryRepository peopleQueries;

    @Autowired
    private ActivityAutomationRepository automationRepository;

    @Autowired
    private PersonDataService personData;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private RepositoryRepository repositoryRepository;

    @Autowired
    private RepositoryToMonitorRepository repositoryToMonitorRepository;

    @Autowired
    private PullRequestRepository pullRequestRepository;

    @Autowired
    private PullRequestReviewRepository reviewRepository;

    @Autowired
    private IssueRepository issueRepository;

    @Autowired
    private IssueCommentRepository issueCommentRepository;

    @Autowired
    private OrganizationRepository organizationRepository;

    @Autowired
    private WorkspaceRepository workspaceRepository;

    @Autowired
    private TeamRepository teamRepository;

    @Autowired
    private TeamMembershipRepository teamMembershipRepository;

    @Autowired
    private TeamRepositoryPermissionRepository teamRepositoryPermissionRepository;

    @Autowired
    private WorkspaceTeamSettingsService teamSettingsService;

    private final AtomicLong nativeIds = new AtomicLong(770_000);

    private Workspace workspace;
    private Repository monitored;
    private Repository unmonitored;
    private User caller;
    private User owner;

    /** Repositories that only the members a test names may read on the provider. */
    private final Set<Long> restricted = new HashSet<>();

    /** Logs in as {@code z-ada} but is named Ada, so ordering by name and by login disagree. */
    private User ada;

    /** Logs in as {@code a-zoe} but is named Zoe. */
    private User zoe;

    @BeforeEach
    void seedWorkspace() {
        caller = persistUser("mentor");
        owner = persistUser("activity-owner");
        workspace = createWorkspace("activity-workspace", "Activity", "activity-org", AccountType.ORG, owner);
        ensureMembership(workspace, caller, WorkspaceRole.MEMBER);
        ada = member("z-ada", "Ada");
        zoe = member("a-zoe", "Zoe");
        connectGitHub();
        monitored = repository("activity-org/widgets", true);
        unmonitored = repository("activity-org/elsewhere", false);
        // The tests that call the service directly read as the caller too.
        SecurityContextHolder.setContext(MockSecurityContextUtils.createSecurityContext(
                String.valueOf(accountId(caller)), new String[0], "mock-jwt-token-for-mentor-user"));
        // Each request reads as if the provider let every member read each monitored repository but the restricted.
        webTestClient = webTestClient
                .mutate()
                .filter((request, next) -> {
                    everyMemberReads();
                    return next.exchange(request);
                })
                .build();
    }

    @AfterEach
    void signOut() {
        SecurityContextHolder.clearContext();
    }

    private void everyMemberReads() {
        WorkspaceTestFixtures.everyMemberReads(jdbc, workspace.getId(), restricted);
    }

    @Autowired
    private ActivityPeopleService peopleService;

    @Autowired
    private ActivityBySourceService grouped;

    @Autowired
    private SqlReadMeasurement reads;

    @Autowired
    private PersonSettings personSettings;

    @Autowired
    private OpenWorkService openWorkService;

    @Autowired
    private ScmReferences references;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private List<PersonDataCatalog> personDataCatalogs;

    @Nested
    class HiddenContributors {
        @Test
        void shouldHideAContributorInOneWorkspaceAndShowThemAgain() {
            var outside = persistUser("hidden-outside");
            outside.setEmail("outside@example.test");
            userRepository.saveAndFlush(outside);
            record(outside, ActivityEventType.ISSUE_CREATED, ActivityTargetType.ISSUE, -1, DAY);
            assertThat(members(uri -> uri)).extracting(row -> row.person().id()).contains(outside.getId());
            personSettings.hide(workspace.getId(), outside.getId(), true);
            ensureAdminMembership(workspace);
            webTestClient
                    .get()
                    .uri(
                            "/workspaces/{slug}/config-audit?entityType=WORKSPACE_VISIBILITY&changedKey=contributorHidden",
                            workspace.getWorkspaceSlug())
                    .headers(headers -> headers.setBearerAuth("mock-jwt-token-for-admin-user"))
                    .exchange()
                    .expectStatus()
                    .isOk()
                    .expectBody()
                    .jsonPath("$.content.length()")
                    .isEqualTo(1)
                    .jsonPath("$.content[0].entityId")
                    .isEqualTo(workspace.getId().toString())
                    .jsonPath("$.content[0].oldValue")
                    .isEqualTo("{\"contributorHidden\":false}")
                    .jsonPath("$.content[0].newValue")
                    .isEqualTo("{\"contributorHidden\":true}");
            assertThat(members(uri -> uri)).extracting(row -> row.person().id()).doesNotContain(outside.getId());
            personSettings.hide(workspace.getId(), outside.getId(), false);
            assertThat(members(uri -> uri)).extracting(row -> row.person().id()).contains(outside.getId());
        }
    }

    @Nested
    class ReaderAccess {

        private long addGitLabSource(IdentityProvider provider) {
            var source = new Connection(
                    workspace.getId(), IntegrationKind.GITLAB, new GitLabConfig(provider.getServerUrl(), 42L, null));
            ConnectionFixtures.reachState(source, ConnectionState.ACTIVE);
            return connections.saveAndFlush(source).getId();
        }

        @ParameterizedTest
        @EnumSource(
                value = ReviewAudience.class,
                names = {"PERSONAL", "OPERATIONAL"})
        void shouldSeparatePersonalAndWorkspaceActivityWhenSourcesShareAPathAndNumber(
                ReviewAudience audience,
                @Autowired ReviewIntegrationData reviews,
                @Autowired PracticeVersionService versions,
                @Autowired ItemRepository storedItems,
                @Autowired DataSource pooled)
                throws SQLException {
            workspace.getFeatures().setPracticesEnabled(true);
            workspaceRepository.saveAndFlush(workspace);
            caller.setName("Sam Rivera");
            userRepository.saveAndFlush(caller);
            long github = WorkspaceTestFixtures.sourceId(workspace.getId());
            var now = Instant.ofEpochSecond(Instant.now().getEpochSecond());
            var hidden = repository("activity-org/vault", true);
            restricted.add(hidden.getId());
            listed(hidden, "READ", List.of(ada));
            var secret = pullRequest(caller, hidden, work -> work);
            record(
                    caller,
                    ActivityEventType.PULL_REQUEST_OPENED,
                    ActivityTargetType.PULL_REQUEST,
                    secret.getId(),
                    now.minusSeconds(60),
                    hidden);

            var admin = persistUser("activity-admin");
            admin.setName("Morgan Lee");
            userRepository.saveAndFlush(admin);
            ensureMembership(workspace, admin, WorkspaceRole.ADMIN);
            var pull = mergedChange(
                    monitored,
                    caller,
                    ada,
                    admin,
                    "Keep the chart scale when filters change",
                    "Preserve the visible date range and keep the labels aligned with the data.",
                    now.minus(Duration.ofDays(4)),
                    "/pull/");
            var issue = issue(monitored, Issue.State.CLOSED, caller);
            issue.setAuthor(caller);
            issue.setTitle("Chart scale resets after a filter change");
            issue.setCreatedAt(now.minus(Duration.ofDays(9)));
            issue.setUpdatedAt(Objects.requireNonNull(pull.getMergedAt()));
            issue.setClosedAt(pull.getMergedAt());
            issueRepository.saveAndFlush(issue);
            record(
                    caller,
                    ActivityEventType.ISSUE_CREATED,
                    ActivityTargetType.ISSUE,
                    issue.getId(),
                    now.minus(Duration.ofDays(9)));
            record(
                    caller,
                    ActivityEventType.ISSUE_CLOSED,
                    ActivityTargetType.ISSUE,
                    issue.getId(),
                    Objects.requireNonNull(pull.getMergedAt()));
            long id = workspace.getId();
            var root = items.importRoot(
                    new ItemRegistration(id, ScmItemEvents.REPOSITORY, monitored.getId(), null), github);
            var pullItem =
                    items.upsert(new ItemRegistration(id, ScmItemEvents.PULL_REQUEST, pull.getId(), root.itemId()));
            items.upsert(new ItemRegistration(id, ScmItemEvents.ISSUE, issue.getId(), root.itemId()));
            jdbc.update(
                    "INSERT INTO pull_request_closing_issue (pull_request_id, issue_id) VALUES (?,?)",
                    pull.getId(),
                    issue.getId());

            var account = accountRepository.findById(accountId(caller)).orElseThrow();
            account.setDisplayName("Sam Rivera");
            accountRepository.saveAndFlush(account);
            var practice = versions.create(new PracticeVersionService.NewPractice(
                    id,
                    "describe-the-change",
                    ScmItemEvents.PULL_REQUEST,
                    DefinitionTestFixtures.definition(),
                    null,
                    0,
                    accountId(owner)));
            var scenario = new ReviewIntegrationData.Scenario(
                    workspace,
                    account,
                    practice,
                    storedItems.findByIdAndWorkspaceId(pullItem.itemId(), id).orElseThrow());
            var revision = ScmVersion.pullRequest("b".repeat(40), "a".repeat(40), pull.getTitle(), pull.getBody());
            boolean operational = audience == ReviewAudience.OPERATIONAL;
            var result = operational
                    ? reviews.operationalResultWithCustody(
                            scenario,
                            ResultOutcome.NOT_MET,
                            now.minusSeconds(600),
                            now.minusSeconds(540),
                            revision.value(),
                            new HistoryCustody(true, false, List.of(), List.of(), List.of()))
                    : reviews.resultWithCustody(
                            scenario,
                            ResultOutcome.MET,
                            now.minusSeconds(600),
                            now.minusSeconds(540),
                            revision.value(),
                            new HistoryCustody(true, false, List.of(), List.of(), List.of()));
            var expected = new ArrayList<Long>(List.of(pull.getId(), issue.getId()));
            for (String title : List.of(
                    "Label the time axis",
                    "Keep keyboard focus on reset",
                    "Group exports by month",
                    "Remember the selected timezone")) {
                var at = now.minus(Duration.ofDays(expected.size() + 4L));
                var open = pullRequest(caller, monitored, work -> {
                    work.setTitle(title);
                    work.setHeadRefOid("c".repeat(40));
                    work.setBaseRefOid("b".repeat(40));
                    work.setCreatedAt(at);
                    work.setUpdatedAt(at);
                    return work;
                });
                items.upsert(new ItemRegistration(id, ScmItemEvents.PULL_REQUEST, open.getId(), root.itemId()));
                expected.add(open.getId());
                record(
                        caller,
                        ActivityEventType.PULL_REQUEST_OPENED,
                        ActivityTargetType.PULL_REQUEST,
                        open.getId(),
                        at);
            }

            var provider = ensureGitLabProvider();
            long gitlab = addGitLabSource(provider);
            var project = repository(monitored.getNameWithOwner(), false, provider);
            repositoryToMonitorRepository.saveAndFlush(WorkspaceTestFixtures.repositoryMonitor(
                    workspace, gitlab, project.getNameWithOwner(), project.getNativeId()));
            var author = on(provider, caller);
            var reviewer = on(provider, zoe);
            var operator = on(provider, admin);
            var merge = mergedChange(
                    project,
                    author,
                    reviewer,
                    operator,
                    "Skip duplicate samples during import",
                    "Use the sample ID to skip duplicates when a file is imported twice.",
                    now.minus(Duration.ofDays(6)),
                    "/-/merge_requests/");

            var projectItem =
                    items.importRoot(new ItemRegistration(id, ScmItemEvents.REPOSITORY, project.getId(), null), gitlab);
            items.upsert(new ItemRegistration(id, ScmItemEvents.PULL_REQUEST, merge.getId(), projectItem.itemId()));
            String itemPath = "/workspaces/{slug}/work/items/{id}";
            // A read that asks for a second connection while it holds one would wait for itself here.
            var pool = pooled.unwrap(HikariDataSource.class);
            int connections = pool.getMaximumPoolSize();
            pool.setMaximumPoolSize(1);
            pool.getHikariPoolMXBean().softEvictConnections();
            try {
                webTestClient
                        .get()
                        .uri(itemPath, workspace.getWorkspaceSlug(), pullItem.itemId())
                        .headers(TestAuthUtils.withCurrentUser())
                        .exchange()
                        .expectStatus()
                        .isOk()
                        .expectBody()
                        .jsonPath("$.results[0].resultId")
                        .isEqualTo(result.getId().toString())
                        .jsonPath("$.reviewFailure")
                        .doesNotExist();
                if (!operational)
                    webTestClient
                            .get()
                            .uri(
                                    "/workspaces/{slug}/my-reviews/{review}",
                                    workspace.getWorkspaceSlug(),
                                    result.getReviewId())
                            .headers(TestAuthUtils.withCurrentUser())
                            .exchange()
                            .expectStatus()
                            .isOk();
                for (var read : List.of(
                        "/items?type=github.pull_request",
                        "/items?type=github.pull_request&of=activity&from=2026-01-01&to=2026-01-31",
                        "/counts?type=github.pull_request&by=status",
                        "/overview?from=2026-01-01&to=2026-01-31",
                        "/sources"))
                    webTestClient
                            .get()
                            .uri("/workspaces/" + workspace.getWorkspaceSlug() + "/work" + read)
                            .headers(TestAuthUtils.withCurrentUser())
                            .exchange()
                            .expectStatus()
                            .value(status -> assertThat(status).as(read).isEqualTo(200));
                for (var reader : List.of(zoe, admin)) {
                    boolean staff = operational && reader.equals(admin);
                    var detail = webTestClient
                            .get()
                            .uri(itemPath, workspace.getWorkspaceSlug(), pullItem.itemId())
                            .headers(asMember(reader))
                            .exchange()
                            .expectStatus()
                            .isOk()
                            .expectBody()
                            .jsonPath("$.results")
                            .doesNotExist()
                            .jsonPath("$.reviewFailure")
                            .doesNotExist();
                    if (staff) {
                        detail.jsonPath("$.outcome.reviewId")
                                .isEqualTo(result.getReviewId().toString())
                                .jsonPath("$.outcome.reviewedPerson.id")
                                .isEqualTo(Long.toString(accountId(caller)))
                                .jsonPath("$.outcome.reviewedPerson.displayName")
                                .isEqualTo("Sam Rivera")
                                .jsonPath("$.outcome.counts.NOT_MET")
                                .isEqualTo(1)
                                .jsonPath("$.outcome.resultIds")
                                .isEmpty();
                        webTestClient
                                .get()
                                .uri(
                                        "/workspaces/{slug}/practices/reviews/{review}",
                                        workspace.getWorkspaceSlug(),
                                        result.getReviewId())
                                .headers(asMember(reader))
                                .exchange()
                                .expectStatus()
                                .isOk()
                                .expectBody()
                                .jsonPath("$.id")
                                .isEqualTo(result.getReviewId().toString());
                        webTestClient
                                .get()
                                .uri("/workspaces/{slug}/practices/reviews", workspace.getWorkspaceSlug())
                                .headers(asMember(reader))
                                .exchange()
                                .expectStatus()
                                .isOk()
                                .expectBody()
                                .jsonPath("$.content[0].id")
                                .isEqualTo(result.getReviewId().toString());
                        for (var read : List.of("overview", "timing", "queue", "health"))
                            webTestClient
                                    .get()
                                    .uri("/workspaces/{slug}/practices/reviews/" + read, workspace.getWorkspaceSlug())
                                    .headers(asMember(reader))
                                    .exchange()
                                    .expectStatus()
                                    .value(status -> assertThat(status).as(read).isEqualTo(200));
                    } else detail.jsonPath("$.outcome").doesNotExist();
                }
            } finally {
                pool.setMaximumPoolSize(connections);
            }
            assertThat(recent("/by-source", new ParameterizedTypeReference<List<ActivitySourcePeopleDTO>>() {}))
                    .flatExtracting(row -> row.people().repositories())
                    .extracting(repo -> repo.id())
                    .containsExactlyInAnyOrder(monitored.getId(), project.getId());
            assertSelected(github, caller, ada, expected, 8, 4);
            assertSelected(gitlab, author, reviewer, List.of(merge.getId()), 2, 0);
            if (operational) {
                var otherAdmin = persistUser("activity-other-admin");
                ensureMembership(workspace, otherAdmin, WorkspaceRole.ADMIN);
                var ownScenario = new ReviewIntegrationData.Scenario(
                        workspace,
                        accountRepository.findById(accountId(otherAdmin)).orElseThrow(),
                        practice,
                        scenario.item());
                reviews.resultWithCustody(
                        ownScenario,
                        ResultOutcome.MET,
                        now.minusSeconds(400),
                        now.minusSeconds(350),
                        revision.value(),
                        new HistoryCustody(true, false, List.of(), List.of(), List.of()));
                webTestClient
                        .get()
                        .uri(itemPath, workspace.getWorkspaceSlug(), pullItem.itemId())
                        .headers(asMember(otherAdmin))
                        .exchange()
                        .expectStatus()
                        .isOk()
                        .expectBody()
                        .jsonPath("$.outcome.reviewId")
                        .isEqualTo(result.getReviewId().toString())
                        .jsonPath("$.outcome.reviewedPerson.id")
                        .isEqualTo(Long.toString(accountId(caller)))
                        .jsonPath("$.outcome.resultIds")
                        .isEmpty()
                        .jsonPath("$.results")
                        .doesNotExist();
                var membership = ensureMembership(workspace, admin, WorkspaceRole.ADMIN);
                membership.setRole(WorkspaceRole.MEMBER);
                workspaceMembershipRepository.saveAndFlush(membership);
                webTestClient
                        .get()
                        .uri(itemPath, workspace.getWorkspaceSlug(), pullItem.itemId())
                        .headers(asMember(admin))
                        .exchange()
                        .expectStatus()
                        .isOk()
                        .expectBody()
                        .jsonPath("$.outcome")
                        .doesNotExist()
                        .jsonPath("$.results")
                        .doesNotExist();
                webTestClient
                        .get()
                        .uri(
                                "/workspaces/{slug}/practices/reviews/{review}",
                                workspace.getWorkspaceSlug(),
                                result.getReviewId())
                        .headers(asMember(admin))
                        .exchange()
                        .expectStatus()
                        .isForbidden()
                        .expectBody(Void.class);
            }
        }

        private Consumer<HttpHeaders> asMember(User user) {
            long account = accountId(user);
            jdbc.update("UPDATE account SET status='ACTIVE' WHERE status='UNCLAIMED' AND id=?", account);
            return headers -> headers.setBearerAuth("mock-jwt-member-" + account);
        }

        private PullRequest mergedChange(
                Repository repo,
                User author,
                User reviewer,
                User merger,
                String title,
                String body,
                Instant opened,
                String path) {
            var reviewed = opened.plus(Duration.ofDays(1));
            var merged = opened.plus(Duration.ofDays(2));
            var change = pullRequest(author, repo, work -> {
                work.setNumber(42);
                work.setTitle(title);
                work.setHtmlUrl(repo.getHtmlUrl() + path + 42);
                work.setBaseRefOid("b".repeat(40));
                work.setHeadRefOid("a".repeat(40));
                work.setBody(body);
                work.setCreatedAt(opened);
                work.setUpdatedAt(merged);
                work.setClosedAt(merged);
                work.setMergedAt(merged);
                work.setMergedBy(merger);
                work.setMerged(true);
                work.setState(Issue.State.MERGED);
                return work;
            });
            var approval = review(change, reviewer, PullRequestReview.State.APPROVED, reviewed);
            record(
                    author,
                    ActivityEventType.PULL_REQUEST_OPENED,
                    ActivityTargetType.PULL_REQUEST,
                    change.getId(),
                    opened,
                    repo);
            record(
                    reviewer,
                    ActivityEventType.REVIEW_APPROVED,
                    ActivityTargetType.REVIEW,
                    approval.getId(),
                    reviewed,
                    repo);
            record(
                    author,
                    ActivityEventType.PULL_REQUEST_MERGED,
                    ActivityTargetType.PULL_REQUEST,
                    change.getId(),
                    merged,
                    repo);
            return change;
        }

        private <T> List<T> recent(String path, ParameterizedTypeReference<List<T>> type) {
            var result = status(path, uri -> uri.queryParam("range", "30d"))
                    .isOk()
                    .expectBody(type)
                    .returnResult();
            assertThat(new String(Objects.requireNonNull(result.getResponseBodyContent()), StandardCharsets.UTF_8))
                    .doesNotContain("vault");
            return Objects.requireNonNull(result.getResponseBody());
        }

        private void assertSelected(
                long source, User author, User reviewer, List<Long> expected, int actions, int open) {
            var me = recent("/me/by-source", new ParameterizedTypeReference<List<OwnActivitySourceDTO>>() {}).stream()
                    .filter(row -> isOf(row.source(), source))
                    .findFirst()
                    .orElseThrow()
                    .current();
            assertThat(me.person().id()).isEqualTo(author.getId());
            assertThat(me.counts().contributions()).isEqualTo(expected.size());
            var people =
                    recent("/by-source", new ParameterizedTypeReference<List<ActivitySourcePeopleDTO>>() {}).stream()
                            .filter(row -> isOf(row.source(), source))
                            .findFirst()
                            .orElseThrow()
                            .people();
            assertThat(people.people())
                    .extracting(row -> row.person().id(), row -> row.counts().contributions())
                    .containsExactlyInAnyOrder(
                            tuple(author.getId(), (long) expected.size()), tuple(reviewer.getId(), 1L));
            assertThat(people.actionSeries().days().stream()
                            .flatMap(day -> day.actions().stream())
                            .mapToInt(ActivityActionDTO::count)
                            .sum())
                    .isEqualTo(actions + 1);
            var current = openWork(TestAuthUtils.withCurrentUser(), source);
            assertThat(current.viewerId()).isEqualTo(author.getId());
            assertThat(current.pullRequests().content()).hasSize(open);
        }

        @Test
        void shouldKeepActivityOnItsExactImportWhenTwoGroupsMonitorTheSameProject() {
            var provider = ensureGitLabProvider();
            var reader = on(provider, caller);
            var other = on(provider, ada);
            long first = addGitLabSource(provider);
            var group = new Connection(
                    workspace.getId(), IntegrationKind.GITLAB, new GitLabConfig(provider.getServerUrl(), 73L, null));
            ConnectionFixtures.reachState(group, ConnectionState.ACTIVE);
            long second = connections.saveAndFlush(group).getId();
            var project = repository("group/subgroup/project", false, provider);
            var sibling = repository("group/sibling", false, provider);
            for (var connection : List.of(first, second)) {
                repositoryToMonitorRepository.saveAndFlush(WorkspaceTestFixtures.repositoryMonitor(
                        workspace, connection, project.getNameWithOwner(), project.getNativeId()));
            }
            repositoryToMonitorRepository.saveAndFlush(WorkspaceTestFixtures.repositoryMonitor(
                    workspace, second, sibling.getNameWithOwner(), sibling.getNativeId()));
            restricted.add(project.getId());
            listed(project, REPORTER, List.of(reader));

            var shared = pullRequest(reader, project, work -> {
                work.setHtmlUrl(project.getHtmlUrl() + "/-/merge_requests/" + work.getNumber());
                return work;
            });
            for (var connection : List.of(first, second)) {
                var root = items.importRoot(
                        new ItemRegistration(workspace.getId(), ScmItemEvents.REPOSITORY, project.getId(), null),
                        connection);
                items.upsert(new ItemRegistration(
                        workspace.getId(), ScmItemEvents.PULL_REQUEST, shared.getId(), root.itemId()));
            }
            var hidden = pullRequest(other, project, work -> work);
            var visible = pullRequest(reader, sibling, work -> work);
            jdbc.update(COMPLETE_HISTORY + " AND connection_id=?", workspace.getId(), first);
            openedOn(first, project, shared, reader, DAY);
            openedOn(second, project, shared, reader, DAY);
            openedOn(second, project, hidden, other, DAY.minusSeconds(1));
            openedOn(second, sibling, visible, reader, DAY.plusSeconds(1));

            var path = project.getNameWithOwner();
            assertThat(repositoryKeys()).filteredOn(path::equals).hasSize(2);
            var own = ownOf(second);
            assertThat(own.counts().contributions()).isEqualTo(2);
            assertSource(own.person().reference(), second);
            assertThat(own.repositories())
                    .hasSize(2)
                    .allSatisfy(row -> assertSource(row.repository().reference(), second));
            assertThat(peopleOf(second).people())
                    .extracting(row -> row.person().id())
                    .containsExactlyInAnyOrder(reader.getId(), other.getId());
            // The second connection can still read its sibling project. The first still reads the shared one.
            WorkspaceTestFixtures.inWorkspace(
                    jdbc,
                    workspace.getId(),
                    bound -> assertThat(bound.update(
                                    """
                                    DELETE FROM resource_reader WHERE workspace_id=? AND reader_native_id=?
                                      AND repository_to_monitor_id IN (SELECT id FROM repository_to_monitor
                                          WHERE workspace_id=? AND connection_id=? AND native_id=?)
                                    """,
                                    workspace.getId(),
                                    reader.getNativeId(),
                                    workspace.getId(),
                                    second,
                                    project.getNativeId()))
                            .isOne());
            assertThat(repositoryKeys()).filteredOn(path::equals).hasSize(1);
            for (long expected : new long[] {first, second}) {
                var item = expected == first ? shared : visible;
                var people = peopleOf(expected);
                assertThat(people.coverage().totalRepositories()).isOne();
                assertThat(people.people()).singleElement().satisfies(person -> {
                    assertSource(person.person().reference(), expected);
                    assertThat(person.counts().contributions()).isOne();
                    assertSource(
                            Objects.requireNonNull(Objects.requireNonNull(person.lastWork())
                                            .work())
                                    .reference(),
                            expected);
                });
                assertThat(people.actionSeries().days())
                        .flatExtracting(ActivityActionBucketDTO::actions)
                        .containsExactly(new ActivityActionDTO(ActivityKind.PULL_REQUEST_OPENED, 1));
                var open = openWork(TestAuthUtils.withCurrentUser(), expected);
                assertThat(open.pullRequests().content()).singleElement().satisfies(row -> {
                    assertThat(row.id()).isEqualTo(item.getId());
                    assertSource(row.reference(), expected);
                });
            }
            listed(project, REPORTER, List.of(reader));
            assertThat(peopleOf(second).people())
                    .extracting(row -> row.person().id())
                    .containsExactlyInAnyOrder(reader.getId(), other.getId());
        }

        private static boolean isOf(ProviderReference reference, long connection) {
            return reference instanceof ProviderReference.Visible visible
                    && visible.origin().sourceKey().equals(Long.toString(connection));
        }

        private ActivityPeopleDTO peopleOf(long connection) {
            return sources(uri -> uri).stream()
                    .filter(row -> isOf(row.source(), connection))
                    .findFirst()
                    .orElseThrow()
                    .people();
        }

        private ActivityPersonDetailDTO ownOf(long connection) {
            return own().stream()
                    .filter(row -> isOf(row.source(), connection))
                    .findFirst()
                    .orElseThrow()
                    .current();
        }

        private static void assertSource(ProviderReference reference, long connection) {
            assertThat(isOf(reference, connection)).as("%s", reference).isTrue();
        }

        @Test
        void shouldKeepActionsAndPeopleOnTheSelectedReadableSource() {
            long github = WorkspaceTestFixtures.sourceId(workspace.getId());
            var provider = ensureGitLabProvider();
            long gitlab = addGitLabSource(provider);
            var reader = on(provider, caller);
            var author = on(provider, ada);
            var project = repository("activity-group/widgets", false, provider);
            repositoryToMonitorRepository.saveAndFlush(WorkspaceTestFixtures.repositoryMonitor(
                    workspace, gitlab, project.getNameWithOwner(), project.getNativeId()));
            restricted.add(project.getId());
            listed(project, REPORTER, List.of(reader, author));
            record(ada, ActivityEventType.ISSUE_CREATED, ActivityTargetType.ISSUE, -1L, DAY);
            record(author, ActivityEventType.COMMENT_CREATED, ActivityTargetType.ISSUE_COMMENT, -2L, DAY, project);
            record(author, ActivityEventType.COMMENT_CREATED, ActivityTargetType.ISSUE_COMMENT, -3L, DAY, project);
            everyMemberReads();

            var range = new ActivityPeopleRangeParams("custom", Instant.parse(FROM), Instant.parse(TO));
            assertThat(grouped.people(workspace.getId(), range, null))
                    .extracting(row -> row.source())
                    .hasSize(2)
                    .doesNotHaveDuplicates();
            var issues = peopleOf(github);
            var comments = peopleOf(gitlab);
            assertThat(issues.people()).extracting(row -> row.person().id()).containsExactly(ada.getId());
            assertThat(comments.people()).extracting(row -> row.person().id()).containsExactly(author.getId());
            assertThat(issues.actionSeries().days())
                    .flatExtracting(ActivityActionBucketDTO::actions)
                    .containsExactly(new ActivityActionDTO(ActivityKind.ISSUE_OPENED, 1));
            assertThat(comments.actionSeries().days())
                    .flatExtracting(ActivityActionBucketDTO::actions)
                    .containsExactly(new ActivityActionDTO(ActivityKind.COMMENTED, 2));
            assertThat(detail(author, null, Set.of(project.getNameWithOwner())).actionSeries())
                    .isEqualTo(comments.actionSeries());

            listed(project, GUEST, List.of(reader));
            assertThat(grouped.people(workspace.getId(), range, null))
                    .extracting(row -> row.people().actionSeries())
                    .containsExactly(issues.actionSeries());
        }

        @Test
        void shouldReadOnlyTheGitHubRepositoriesThatTheReaderMayRead() {
            Repository restrictedRepository = repository("activity-org/restricted", true);
            assertOnlyWorkThatTheCallerReadsShows(
                    monitored, restrictedRepository, zoe, ada, List.of(owner, ada, zoe), caller, "READ");
        }

        @Test
        void shouldReadOnlyTheGitLabProjectsThatTheReaderMayRead() {
            IdentityProvider gitLab = ensureGitLabProvider();
            retireScmSources();
            connectActivitySource(workspace, gitLab);
            User callerThere = on(gitLab, caller);
            User ownerThere = on(gitLab, owner);
            User adaThere = on(gitLab, ada);
            User zoeThere = on(gitLab, zoe);
            Repository readable = repository("activity-group/readable", true, gitLab);
            Repository restrictedProject = repository("activity-group/restricted", true, gitLab);
            assertOnlyWorkThatTheCallerReadsShows(
                    readable,
                    restrictedProject,
                    zoeThere,
                    adaThere,
                    List.of(ownerThere, adaThere, zoeThere),
                    callerThere,
                    REPORTER);
        }

        /**
         * GitLab stores Guest as read, which cannot open code or merge requests. A reader who is only a Guest does not
         * see the project until GitLab lists them as Reporter. A later role without a mapping replaces Reporter, so it
         * proves nothing either.
         */
        @Test
        void shouldReadAGitLabProjectOnlyWhileTheReaderHasARoleThatReadsCode() {
            IdentityProvider gitLab = ensureGitLabProvider();
            retireScmSources();
            connectActivitySource(workspace, gitLab);
            List<User> members = List.of(on(gitLab, owner), on(gitLab, ada), on(gitLab, zoe));
            User guest = on(gitLab, caller);
            Repository project = repository("activity-group/guests", true, gitLab);
            restricted.add(project.getId());
            listed(project, REPORTER, members);
            // The workspace's organization is on GitHub, so a GitLab project is listed once it has activity.
            record(guest, ActivityEventType.ISSUE_CREATED, ActivityTargetType.ISSUE, -992L, DAY, project);

            listed(project, GUEST, List.of(guest));
            assertThat(repositoryKeys()).as("a Guest").doesNotContain(project.getNameWithOwner());

            listed(project, REPORTER, List.of(guest));
            assertThat(repositoryKeys()).as("a Reporter").contains(project.getNameWithOwner());

            listed(project, "UNKNOWN", List.of(guest));
            assertThat(repositoryKeys()).as("a role without a mapping").doesNotContain(project.getNameWithOwner());
        }

        /**
         * Stored collaborators are proof only as long as the listing that wrote them is complete and recent. A member
         * may lose access while the provider cannot be read, so a listing that did not complete leaves the repository
         * out, and so does one older than the bound. A recent sync time on the monitor proves nothing: before this
         * proof existed, it also moved when a listing failed. The next complete listing brings the repository back.
         */
        @Test
        void shouldReadARestrictedRepositoryOnlyWhileItsLastCompleteListingIsRecent() {
            Repository repository = repository("activity-org/listed", true);
            restricted.add(repository.getId());
            record(ada, ActivityEventType.ISSUE_CREATED, ActivityTargetType.ISSUE, -993L, DAY, repository);
            listed(repository, "READ", List.of(caller, owner, ada, zoe));
            assertThat(repositoryKeys()).as("a recent complete listing").contains(repository.getNameWithOwner());

            WorkspaceTestFixtures.stoppedListing(jdbc, repository.getId());
            jdbc.update(
                    "UPDATE repository_to_monitor SET collaborators_synced_at = statement_timestamp() WHERE id = ?",
                    monitorId(repository));
            assertThat(repositoryKeys())
                    .as("a listing that did not complete, with every old grant and a recent monitor sync time")
                    .doesNotContain(repository.getNameWithOwner());

            jdbc.update(
                    "DELETE FROM repository_collaborator WHERE repository_id = ? AND user_id = ?",
                    repository.getId(),
                    caller.getId());
            listed(repository, "READ", List.of());
            assertThat(repositoryKeys())
                    .as("a complete listing without the reader")
                    .doesNotContain(repository.getNameWithOwner());

            listed(repository, "READ", List.of(caller));
            assertThat(repositoryKeys())
                    .as("a complete listing with the reader")
                    .contains(repository.getNameWithOwner());

            WorkspaceTestFixtures.listReaders(jdbc, List.of(repository.getId()), Duration.ofHours(49));
            assertThat(repositoryKeys()).as("an expired listing").doesNotContain(repository.getNameWithOwner());
        }

        /**
         * The people leave out a person whose only work is in a repository that the member may not read. Once the
         * member may read the repository, the person shows.
         */
        @Test
        void shouldNotRevealAPersonWhoActedOnlyInARepositoryThatAMemberMayNotRead() {
            Repository restrictedRepository = repository("activity-org/elsewhere-only", true);
            restricted.add(restrictedRepository.getId());
            listed(restrictedRepository, "READ", List.of(owner, ada, zoe));
            User outsider = persistUser("only-elsewhere");
            var issue = issue(restrictedRepository, Issue.State.OPEN, outsider);
            record(
                    outsider,
                    ActivityEventType.ISSUE_CREATED,
                    ActivityTargetType.ISSUE,
                    issue.getId(),
                    DAY,
                    restrictedRepository);

            assertThat(members(uri -> uri)).extracting(row -> row.person().id()).doesNotContain(outsider.getId());

            listed(restrictedRepository, "READ", List.of(caller));

            assertThat(members(uri -> uri)).extracting(row -> row.person().id()).contains(outsider.getId());
        }

        /**
         * Open work follows the signed-in member's own access. One member without a linked account changes nothing
         * for the members who have links.
         */
        @Test
        void shouldShowOpenWorkToEachReaderWhoMayReadTheRepositoryWhileAnotherMemberHasNoLink() {
            Repository privateRepository = repository("activity-org/private", true);
            restricted.add(privateRepository.getId());
            listed(privateRepository, "READ", List.of(caller, zoe));
            long withoutLink = accountId(zoe);
            jdbc.update("UPDATE identity SET disabled_at = now() WHERE account_id = ?", withoutLink);
            monitored.setVisibility(Repository.Visibility.PUBLIC);
            monitored.setPrivate(false);
            repositoryRepository.save(monitored);
            jdbc.update(
                    "UPDATE repository_to_monitor SET repository_visibility_confirmed_at = now(),"
                            + " public_observation_at = now(), " + WITH_CURRENT_ACCESS + " WHERE id = ?",
                    monitorId(monitored));
            record(owner, ActivityEventType.ISSUE_CREATED, ActivityTargetType.ISSUE, -994L, DAY, monitored);
            Long shown =
                    pullRequest(owner, privateRepository, requesting(caller)).getId();
            Long published = pullRequest(owner, monitored, requesting(caller)).getId();
            pullRequest(owner, privateRepository, requesting(ada));
            Long adasPublished = pullRequest(owner, monitored, requesting(ada)).getId();

            assertThat(reviewRequests(caller)).containsExactlyInAnyOrder(shown, published);
            assertThat(reviewRequests(ada)).containsExactly(adasPublished);
            assertThat(ownSources(headers -> headers.setBearerAuth("mock-jwt-member-" + withoutLink)))
                    .isEmpty();
        }

        @Test
        void shouldHideOpenWorkWhileTheAccessOfTheReaderIsNotConfirmed() {
            Repository privateRepository = repository("activity-org/private", true);
            restricted.add(privateRepository.getId());
            Long request =
                    pullRequest(owner, privateRepository, requesting(caller)).getId();

            listed(privateRepository, "READ", List.of(caller));
            assertThat(reviewRequests(caller)).as("a recent complete listing").containsExactly(request);

            listed(privateRepository, "UNKNOWN", List.of(caller));
            assertThat(reviewRequests(caller)).as("a role without a mapping").isEmpty();

            listed(privateRepository, "READ", List.of(caller));
            WorkspaceTestFixtures.stoppedListing(jdbc, privateRepository.getId());
            assertThat(reviewRequests(caller))
                    .as("a listing that did not complete")
                    .isEmpty();

            WorkspaceTestFixtures.listReaders(jdbc, List.of(privateRepository.getId()), Duration.ofHours(49));
            assertThat(reviewRequests(caller)).as("an expired listing").isEmpty();
        }

        private List<Long> reviewRequests(User member) {
            return openWork(member).reviewRequests().content().stream()
                    .map(WorkItemDTO::id)
                    .toList();
        }

        private void assertOnlyWorkThatTheCallerReadsShows(
                Repository readable,
                Repository restrictedRepository,
                User author,
                User reviewer,
                List<User> readers,
                User notReader,
                String role) {
            restricted.add(restrictedRepository.getId());
            listed(restrictedRepository, role, readers);
            PullRequest shown = pullRequest(author, readable, requesting(reviewer));
            PullRequest hidden = pullRequest(author, restrictedRepository, requesting(reviewer));
            record(
                    author,
                    ActivityEventType.PULL_REQUEST_OPENED,
                    ActivityTargetType.PULL_REQUEST,
                    shown.getId(),
                    DAY,
                    readable);
            record(
                    author,
                    ActivityEventType.PULL_REQUEST_OPENED,
                    ActivityTargetType.PULL_REQUEST,
                    hidden.getId(),
                    DAY,
                    restrictedRepository);

            assertSoftly(softly -> {
                softly.assertThat(members(uri -> uri))
                        .as("the author's contributions")
                        .filteredOn(row -> row.person().id().equals(author.getId()))
                        .singleElement()
                        .satisfies(
                                row -> assertThat(row.counts().contributions()).isEqualTo(1));
                softly.assertThat(repositoryKeys())
                        .as("facets")
                        .contains(readable.getNameWithOwner())
                        .doesNotContain(restrictedRepository.getNameWithOwner());
                softly.assertThat(openWork(reviewer).reviewRequests().content())
                        .as("review requests")
                        .extracting(WorkItemDTO::id)
                        .contains(shown.getId(), hidden.getId());
                softly.assertThat(openWork(author).pullRequests().content())
                        .as("open pull requests")
                        .extracting(WorkItemDTO::id)
                        .contains(shown.getId(), hidden.getId());
            });

            listed(restrictedRepository, role, List.of(notReader));

            assertThat(members(uri -> uri))
                    .filteredOn(row -> row.person().id().equals(author.getId()))
                    .singleElement()
                    .satisfies(row -> assertThat(row.counts().contributions()).isEqualTo(2));
            assertThat(repositoryKeys()).contains(readable.getNameWithOwner(), restrictedRepository.getNameWithOwner());
        }

        /** What a complete collaborator listing of {@code repository} returned just now for {@code readers}. */
        private void listed(Repository repository, String role, List<User> readers) {
            for (User reader : readers) {
                jdbc.update(
                        "INSERT INTO repository_collaborator (repository_id, user_id, permission) VALUES (?, ?, ?)"
                                + " ON CONFLICT (repository_id, user_id) DO UPDATE SET permission = EXCLUDED.permission",
                        repository.getId(),
                        reader.getId(),
                        role);
            }
            jdbc.update(
                    "UPDATE repository SET readers_listed_at = statement_timestamp() WHERE id = ?", repository.getId());
            WorkspaceTestFixtures.listReaders(jdbc, List.of(repository.getId()), Duration.ZERO);
        }

        private long monitorId(Repository repository) {
            return Objects.requireNonNull(jdbc.queryForObject(
                    "SELECT id FROM repository_to_monitor WHERE workspace_id = ? AND name_with_owner = ?",
                    Long.class,
                    workspace.getId(),
                    repository.getNameWithOwner()));
        }

        /** The member's account on {@code provider}: its own user row, linked as the roster links it. */
        private User on(IdentityProvider provider, User member) {
            User there = new User();
            there.setNativeId(nativeIds.incrementAndGet());
            there.setProviderId(Objects.requireNonNull(provider.getId()));
            there.setLogin(member.getLogin());
            there.setName(member.getName());
            there.setHtmlUrl(provider.getServerUrl() + "/" + member.getLogin());
            there.setAvatarUrl(member.getAvatarUrl());
            there.setType(User.Type.USER);
            there = userRepository.save(there);
            var identity = new Identity();
            identity.setAccount(accountRepository.findById(accountId(member)).orElseThrow());
            identity.setProviderId(Objects.requireNonNull(provider.getId()));
            identity.setProviderUserKey(there.getNativeId().toString());
            identity.setLinkedVia(Identity.LinkedVia.ROSTER);
            publicIdentities.saveAndFlush(identity);
            return there;
        }
    }

    @Nested
    class People {
        @Test
        void shouldKeepPeopleWithoutAFirstContributionSeparateFromAnotherActorsHistory() {
            record(ada, ActivityEventType.COMMENT_CREATED, ActivityTargetType.ISSUE_COMMENT, -1L, DAY, monitored);
            Instant earlier = Instant.parse(FROM).minus(Duration.ofDays(365));
            record(zoe, ActivityEventType.ISSUE_CREATED, ActivityTargetType.ISSUE, -2L, earlier, monitored);
            record(zoe, ActivityEventType.ISSUE_CREATED, ActivityTargetType.ISSUE, -3L, DAY, monitored);

            var people = members(uri -> uri);

            assertThat(people)
                    .filteredOn(person -> person.person().id().equals(ada.getId()))
                    .singleElement()
                    .satisfies(person -> {
                        assertThat(person.counts().comments()).isEqualTo(1);
                        assertThat(person.firstContributionAt()).isNull();
                    });
            assertThat(people)
                    .filteredOn(person -> person.person().id().equals(zoe.getId()))
                    .singleElement()
                    .satisfies(person -> {
                        assertThat(person.counts().contributions()).isEqualTo(1);
                        assertThat(person.firstContributionAt()).isEqualTo(earlier);
                    });
        }

        @Test
        void shouldKeepTheStatementBudgetWhenTheContributorListGrows() {
            record(ada, ActivityEventType.ISSUE_CREATED, ActivityTargetType.ISSUE, -1L, DAY, monitored);
            var range = new ActivityPeopleRangeParams("custom", Instant.parse(FROM), Instant.parse(TO));
            everyMemberReads();
            var before = reads.measure(() -> people(range));
            List<Long> added = new ArrayList<>();
            for (int i = 0; i < 20; i++) {
                User outside = persistUser("scale-contributor-" + i);
                added.add(outside.getId());
                record(outside, ActivityEventType.ISSUE_CREATED, ActivityTargetType.ISSUE, -1000L - i, DAY, monitored);
            }
            everyMemberReads();
            var after = reads.measure(() -> people(range));
            assertThat(after.value().people()).extracting(p -> p.person().id()).containsAll(added);
            assertThat(after.cost()).isEqualTo(before.cost());
            // One additional query counts actions across the whole range for both time scales.
            assertThat(after.cost().statements()).isEqualTo(14);
            assertThat(after.cost().entities()).isZero();
        }

        @Test
        void shouldNameTheLatestWorkOfEachPersonInTheRange() {
            PullRequest zoesWork = pullRequest(zoe, monitored, work -> work);
            Issue discussed = issue(monitored, Issue.State.OPEN, zoe);
            record(zoe, ActivityEventType.PULL_REQUEST_OPENED, ActivityTargetType.PULL_REQUEST, zoesWork.getId(), DAY);
            record(
                    zoe,
                    ActivityEventType.COMMENT_CREATED,
                    ActivityTargetType.ISSUE_COMMENT,
                    comment(discussed, zoe).getId(),
                    DAY.plusSeconds(60));
            record(
                    ada,
                    ActivityEventType.REVIEW_APPROVED,
                    ActivityTargetType.REVIEW,
                    review(zoesWork, ada, PullRequestReview.State.APPROVED).getId(),
                    DAY.plusSeconds(120));
            record(
                    ada,
                    ActivityEventType.ISSUE_CREATED,
                    ActivityTargetType.ISSUE,
                    discussed.getId(),
                    Instant.parse(TO).plusSeconds(60));
            record(caller, ActivityEventType.ISSUE_CREATED, ActivityTargetType.ISSUE, Long.MAX_VALUE, DAY);
            record(
                    zoe,
                    ActivityEventType.ISSUE_CREATED,
                    ActivityTargetType.ISSUE,
                    issue(unmonitored, Issue.State.OPEN, zoe).getId(),
                    DAY.plusSeconds(180),
                    unmonitored);

            var people = members(uri -> uri);

            assertThat(lastWork(people, zoe).occurredAt())
                    .as("the later issue is in a repository outside the workspace")
                    .isEqualTo(DAY.plusSeconds(60));
            assertThat(lastWork(people, zoe).work()).satisfies(work -> {
                assertThat(work.type()).isEqualTo(WorkItemDTO.WorkItemType.ISSUE);
                assertThat(((ProviderReference.Visible) work.reference()).nativeLabel())
                        .isEqualTo("#" + discussed.getNumber());
                assertThat(((ProviderReference.Visible) work.reference()).title())
                        .isEqualTo(discussed.getTitle());
                assertThat(work.repository().key()).isEqualTo(monitored.getNameWithOwner());
            });
            assertThat(lastWork(people, ada).occurredAt())
                    .as("the range ends before the issue")
                    .isEqualTo(DAY.plusSeconds(120));
            assertThat(lastWork(people, ada).work())
                    .satisfies(work -> assertThat(((ProviderReference.Visible) work.reference()).nativeLabel())
                            .isEqualTo("#" + zoesWork.getNumber()));
            assertThat(lastWork(people, caller).work())
                    .as("work that is no longer known keeps its time")
                    .isNull();
        }

        private static ActivityLastWorkDTO lastWork(List<ActivityPersonDTO> people, User user) {
            return Objects.requireNonNull(people.stream()
                    .filter(row -> row.person().id().equals(user.getId()))
                    .findFirst()
                    .orElseThrow()
                    .lastWork());
        }

        @Test
        void shouldExcludeHiddenPeopleAndCountEachCommentOnceWhenItsEventsRepeat() {
            record(ada, ActivityEventType.ISSUE_CREATED, ActivityTargetType.ISSUE, -1L, DAY, monitored);
            record(zoe, ActivityEventType.COMMENT_CREATED, ActivityTargetType.ISSUE_COMMENT, -2L, DAY, monitored);
            record(
                    zoe,
                    ActivityEventType.COMMENT_CREATED,
                    ActivityTargetType.ISSUE_COMMENT,
                    -2L,
                    DAY.plusSeconds(60),
                    monitored);
            workspaceMembershipService.updateMemberVisibility(
                    workspace.getId(), workspaceMembershipService.accountIdForUser(ada.getId()), true);
            everyMemberReads();
            var result = people(new ActivityPeopleRangeParams("custom", Instant.parse(FROM), Instant.parse(TO)));
            assertThat(result.people()).extracting(p -> p.person().id()).doesNotContain(ada.getId());
            assertThat(result.actionSeries().days())
                    .flatExtracting(ActivityActionBucketDTO::actions)
                    .containsExactly(new ActivityActionDTO(ActivityKind.COMMENTED, 1));
            assertThat(result.people().stream()
                            .filter(p -> p.person().id().equals(zoe.getId()))
                            .findFirst()
                            .orElseThrow()
                            .counts()
                            .comments())
                    .isEqualTo(1);
        }

        @Test
        void shouldMoveMachineUsersInBothDirectionsWithoutGrantingMembership() {
            User machine = persistUser("machine-contributor");
            record(machine, ActivityEventType.ISSUE_CREATED, ActivityTargetType.ISSUE, -1L, DAY, monitored);
            var range = new ActivityPeopleRangeParams("custom", Instant.parse(FROM), Instant.parse(TO));
            personSettings.markAutomated(workspace.getId(), machine.getId(), true);
            everyMemberReads();
            var classified = people(range);
            assertThat(classified.people()).extracting(p -> p.person().id()).doesNotContain(machine.getId());
            assertThat(classified.automation())
                    .filteredOn(p -> p.person().id().equals(machine.getId()))
                    .singleElement()
                    .extracting(ActivityPersonDTO::kind)
                    .isEqualTo(ActivityContributorKind.AUTOMATION);
            assertThat(detail(machine, null, Set.of()).kind()).isEqualTo(ActivityContributorKind.AUTOMATION);
            assertThat(jdbc.queryForList(
                            "SELECT entity_type FROM config_audit_event WHERE workspace_id=? AND entity_id=?",
                            String.class,
                            workspace.getId(),
                            machine.getId().toString()))
                    .contains("ACTIVITY_AUTOMATION");
            personSettings.markAutomated(workspace.getId(), machine.getId(), false);
            assertThat(people(range).people())
                    .filteredOn(p -> p.person().id().equals(machine.getId()))
                    .singleElement()
                    .extracting(ActivityPersonDTO::kind)
                    .isEqualTo(ActivityContributorKind.PERSON);
        }

        @ParameterizedTest
        @EnumSource(
                value = PersonDataRequest.State.class,
                names = {"ERASING", "FAILED"})
        void shouldRejectNewAutomationAssociationsAfterErasureAdmissionAndDuringRetry(PersonDataRequest.State state) {
            User machine = persistUser("erasure-machine");
            ensureMembership(workspace, machine, WorkspaceRole.MEMBER);
            long administrator = Objects.requireNonNull(
                    persistInstanceAdmin("Erasure administrator").getId());
            var preview = personData.preview(
                    administrator,
                    null,
                    List.of(new PersonIdentity(
                            machine.getProviderId(), machine.getNativeId().toString(), null)));
            UUID requestId = preview.request().getId();
            personData.requestErasure(requestId, administrator, true, false);
            jdbc.update("UPDATE person_data_request SET state=? WHERE id=?", state.name(), requestId);

            assertThatThrownBy(() -> personSettings.markAutomated(workspace.getId(), machine.getId(), true))
                    .isInstanceOf(EntityNotFoundException.class);
            var classification = new ActivityAutomation.Id(workspace.getId(), machine.getId());
            assertThat(automationRepository.existsById(classification)).isFalse();
            if (state == PersonDataRequest.State.FAILED) {
                personData.requestErasure(requestId, administrator, true, false);
            }
            personData.run(requestId);
            assertThat(personData.get(requestId).request().getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
            assertThat(automationRepository.existsById(classification)).isFalse();
        }

        @Test
        void shouldKeepOtherWorkspaceEventsOutOfPeople() {
            record(ada, ActivityEventType.ISSUE_CREATED, ActivityTargetType.ISSUE, -1L, DAY, monitored);
            var range = new ActivityPeopleRangeParams("custom", Instant.parse(FROM), Instant.parse(TO));
            var other = createWorkspace("other-activity", "Other activity", "other-org", AccountType.ORG, zoe);
            assertThat(grouped.people(other.getId(), range, null)).isEmpty();
        }

        @Test
        void shouldCountReviewsAndCommentsSeparatelyAcrossUtcDaysAndWeeks() {
            var monday = Instant.parse("2026-01-12T00:00:00Z");
            var pr = pullRequest(zoe, monitored, work -> work);
            var review = review(pr, ada, PullRequestReview.State.COMMENTED);
            record(ada, ActivityEventType.REVIEW_COMMENTED, ActivityTargetType.REVIEW, review.getId(), DAY);
            record(ada, ActivityEventType.REVIEW_COMMENTED, ActivityTargetType.REVIEW, review.getId(), monday);
            record(
                    ada,
                    ActivityEventType.COMMENT_CREATED,
                    ActivityTargetType.ISSUE_COMMENT,
                    -1L,
                    monday.minusSeconds(1));
            for (int i = 1; i <= 21; i++) {
                record(
                        ada,
                        ActivityEventType.REVIEW_COMMENT_CREATED,
                        ActivityTargetType.REVIEW_COMMENT,
                        inlineComment(pr, review, ada),
                        monday);
            }
            var pending = review(pr, ada, PullRequestReview.State.PENDING);
            record(
                    ada,
                    ActivityEventType.REVIEW_COMMENT_CREATED,
                    ActivityTargetType.REVIEW_COMMENT,
                    inlineComment(pr, pending, ada),
                    monday);
            record(zoe, ActivityEventType.ISSUE_CREATED, ActivityTargetType.ISSUE, -2L, monday);
            record(ada, ActivityEventType.ISSUE_CREATED, ActivityTargetType.ISSUE, -3L, monday.plusSeconds(1));
            everyMemberReads();

            // The issue of Ada is from the end of the period, which is not part of it.
            var range = new ActivityPeopleRangeParams("custom", DAY, monday.plusSeconds(1));
            var series = detail(ada.getId(), null, Set.of(), range).actionSeries();
            var issued = new ActivityActionDTO(ActivityKind.REVIEW_COMMENTED, 1);
            var discussion = new ActivityActionDTO(ActivityKind.COMMENTED, 1);
            var inline = new ActivityActionBucketDTO(
                    monday, List.of(new ActivityActionDTO(ActivityKind.CODE_COMMENTED, 21)));
            assertThat(series.days())
                    .containsExactly(
                            new ActivityActionBucketDTO(Instant.parse("2026-01-10T00:00:00Z"), List.of(issued)),
                            new ActivityActionBucketDTO(Instant.parse("2026-01-11T00:00:00Z"), List.of(discussion)),
                            inline);
            assertThat(series.weeks())
                    .containsExactly(
                            new ActivityActionBucketDTO(
                                    Instant.parse("2026-01-05T00:00:00Z"), List.of(discussion, issued)),
                            inline);
        }

        @Test
        void shouldCountDistinctWorkAcrossReviewsAndWeeksWhenContributorReviewsRepeatedly() {
            PullRequest pr = pullRequest(zoe, monitored, work -> work);
            PullRequestReview approval = review(pr, ada, PullRequestReview.State.APPROVED);
            PullRequestReview changes = review(pr, ada, PullRequestReview.State.CHANGES_REQUESTED);
            record(ada, ActivityEventType.REVIEW_APPROVED, ActivityTargetType.REVIEW, approval.getId(), DAY, monitored);
            record(
                    ada,
                    ActivityEventType.REVIEW_CHANGES_REQUESTED,
                    ActivityTargetType.REVIEW,
                    changes.getId(),
                    DAY.plus(Duration.ofDays(7)),
                    monitored);
            record(ada, ActivityEventType.ISSUE_CREATED, ActivityTargetType.ISSUE, -1L, DAY, monitored);
            record(
                    zoe,
                    ActivityEventType.PULL_REQUEST_OPENED,
                    ActivityTargetType.PULL_REQUEST,
                    pr.getId(),
                    DAY,
                    monitored);
            everyMemberReads();
            var measured = reads.measure(
                    () -> people(new ActivityPeopleRangeParams("custom", Instant.parse(FROM), Instant.parse(TO))));
            var person = measured.value().people().stream()
                    .filter(p -> p.person().id().equals(ada.getId()))
                    .findFirst()
                    .orElseThrow();
            assertThat(person.counts().contributions()).isEqualTo(2);
            assertThat(person.counts().pullRequestsReviewed()).isEqualTo(1);
            assertThat(person.counts().peopleHelped()).isEqualTo(1);
            assertThat(person.counts().activeWeeks()).isEqualTo(2);
            assertThat(person.weeks()).hasSize(2);
            // One additional query counts actions across the whole range for both time scales.
            assertThat(measured.cost().statements()).isEqualTo(14);
            assertThat(measured.cost().entities()).isZero();
        }

        @Test
        void shouldSeparateBotsAndIncludeOutsideContributorsWhenMembershipIsNotRequired() {
            User outside = persistUser("outside-contributor");
            User bot = persistUser("machine-account");
            bot.setType(User.Type.BOT);
            bot = userRepository.save(bot);
            record(outside, ActivityEventType.ISSUE_CREATED, ActivityTargetType.ISSUE, -1L, DAY, monitored);
            record(bot, ActivityEventType.ISSUE_CREATED, ActivityTargetType.ISSUE, -2L, DAY, monitored);
            var range = new ActivityPeopleRangeParams("custom", Instant.parse(FROM), Instant.parse(TO));
            everyMemberReads();
            var people = people(range);
            assertThat(people.actionSeries().weeks())
                    .flatExtracting(ActivityActionBucketDTO::actions)
                    .containsExactly(new ActivityActionDTO(ActivityKind.ISSUE_OPENED, 1));
            var botId = bot.getId();
            assertThat(people.people())
                    .extracting(p -> p.person().id())
                    .contains(outside.getId())
                    .doesNotContain(bot.getId());
            assertThat(people.automation())
                    .filteredOn(p -> p.person().id().equals(botId))
                    .singleElement()
                    .extracting(ActivityPersonDTO::kind)
                    .isEqualTo(ActivityContributorKind.BOT);
            personSettings.markAutomated(workspace.getId(), botId, true);
            assertThat(people(range).automation())
                    .filteredOn(p -> p.person().id().equals(botId))
                    .singleElement()
                    .extracting(ActivityPersonDTO::kind)
                    .isEqualTo(ActivityContributorKind.BOT);
        }

        @Test
        void shouldExcludeOwnReviewsAndUnmonitoredRepositoriesWhenCountingPeople() {
            PullRequest pr = pullRequest(ada, monitored, work -> work);
            PullRequestReview own = review(pr, ada, PullRequestReview.State.APPROVED);
            record(ada, ActivityEventType.REVIEW_APPROVED, ActivityTargetType.REVIEW, own.getId(), DAY, monitored);
            record(ada, ActivityEventType.ISSUE_CREATED, ActivityTargetType.ISSUE, -1L, DAY, unmonitored);
            everyMemberReads();
            var people = people(new ActivityPeopleRangeParams("custom", Instant.parse(FROM), Instant.parse(TO)));
            assertThat(people.people()).extracting(p -> p.person().id()).doesNotContain(ada.getId());
        }
    }

    @Test
    void shouldReadFullHistoryWhenAllTimeIsSelected() {
        Instant old = DAY.minus(Duration.ofDays(3650));
        record(ada, ActivityEventType.ISSUE_CREATED, ActivityTargetType.ISSUE, -908L, old, monitored);
        var response = allTime();
        assertThat(response.from()).isEqualTo(old);
        assertThat(response.people())
                .filteredOn(person -> person.person().id().equals(ada.getId()))
                .singleElement()
                .satisfies(person -> assertThat(person.counts().contributions()).isEqualTo(1));
    }

    @Test
    void shouldCountAReviewOfAPullRequestWithoutAnAuthor() {
        var pull = pullRequest(zoe, monitored, work -> work);
        var review = review(pull, ada, PullRequestReview.State.APPROVED);
        jdbc.update("UPDATE issue SET author_id = NULL WHERE id = ?", pull.getId());
        record(ada, ActivityEventType.REVIEW_APPROVED, ActivityTargetType.REVIEW, review.getId(), DAY);
        var person = members(uri -> uri).stream()
                .filter(row -> row.person().id().equals(ada.getId()))
                .findFirst()
                .orElseThrow();
        assertThat(person.counts().pullRequestsReviewed()).isEqualTo(1);
        assertThat(person.counts().peopleHelped()).isZero();
        assertThat(person.firstContributionAt()).isEqualTo(DAY);
    }

    @Test
    void shouldReadOwnActivityWhenTheMemberIsHidden() {
        var caller = userRepository
                .findByLoginAndProviderId(
                        "mentor", Objects.requireNonNull(ensureGitHubProvider().getId()))
                .orElseThrow();
        var issue = issue(monitored, Issue.State.OPEN, caller);
        record(caller, ActivityEventType.ISSUE_CREATED, ActivityTargetType.ISSUE, issue.getId(), DAY);
        workspaceMembershipService.updateMemberVisibility(
                workspace.getId(), workspaceMembershipService.accountIdForUser(caller.getId()), true);
        assertThat(members(uri -> uri)).extracting(row -> row.person().id()).doesNotContain(caller.getId());
        var detail = own().getFirst().current();
        assertThat(detail.person().id()).isEqualTo(caller.getId());
        assertThat(detail.counts().contributions()).isEqualTo(1);
    }

    @Test
    void shouldLeaveAHiddenMemberOutOfThePeopleUntilShownAgain() {
        var hiddenIssue = issue(monitored, Issue.State.OPEN, ada);
        var shownIssue = issue(monitored, Issue.State.OPEN, zoe);
        record(ada, ActivityEventType.ISSUE_CREATED, ActivityTargetType.ISSUE, hiddenIssue.getId(), DAY);
        record(zoe, ActivityEventType.ISSUE_CREATED, ActivityTargetType.ISSUE, shownIssue.getId(), DAY);
        long account = workspaceMembershipService.accountIdForUser(ada.getId());
        workspaceMembershipService.updateMemberVisibility(workspace.getId(), account, true);

        assertThat(members(uri -> uri))
                .extracting(row -> row.person().id())
                .contains(zoe.getId())
                .doesNotContain(ada.getId());

        workspaceMembershipService.updateMemberVisibility(workspace.getId(), account, false);
        assertThat(members(uri -> uri)).extracting(row -> row.person().id()).contains(ada.getId(), zoe.getId());
    }

    @Test
    void shouldReturnZeroCountsForOwnActivityBeforeTheFirstContribution() {
        var caller = userRepository
                .findByLoginAndProviderId(
                        "mentor", Objects.requireNonNull(ensureGitHubProvider().getId()))
                .orElseThrow();
        workspaceMembershipService.updateMemberVisibility(
                workspace.getId(), workspaceMembershipService.accountIdForUser(caller.getId()), true);
        var detail = own().getFirst().current();
        assertThat(detail.counts().contributions()).isZero();
        assertThat(detail.weeks()).isEmpty();
    }

    @Test
    void shouldDenyEveryAnonymousActivityRead() {
        for (String path : List.of("/by-source", "/me/by-source")) {
            webTestClient
                    .get()
                    .uri("/workspaces/" + workspace.getWorkspaceSlug() + "/activity" + path)
                    .exchange()
                    .expectStatus()
                    .value(status -> assertThat(status).isIn(401, 403))
                    .expectBody(Void.class);
        }
    }

    @Test
    void shouldScopeFirstContributionsCoverageAndAllTimeToSelectedRepositories() {
        var other = repository("activity-org/private-history", true);
        Instant old = Instant.parse(FROM).minus(Duration.ofDays(1500));
        record(ada, ActivityEventType.ISSUE_CREATED, ActivityTargetType.ISSUE, -991L, old, other);
        record(
                zoe,
                ActivityEventType.ISSUE_CREATED,
                ActivityTargetType.ISSUE,
                -992L,
                old.plus(Duration.ofDays(1000)),
                monitored);
        record(ada, ActivityEventType.ISSUE_CREATED, ActivityTargetType.ISSUE, -993L, DAY, monitored);
        jdbc.update(
                "UPDATE repository_to_monitor SET issue_backfill_high_water_mark=0,"
                        + " pull_request_backfill_high_water_mark=0 WHERE workspace_id=?",
                workspace.getId());
        everyMemberReads();
        var selected =
                peopleOfMonitored(new ActivityPeopleRangeParams("custom", Instant.parse(FROM), Instant.parse(TO)));
        assertThat(selected.highlights().firstContributors())
                .contains(ada.getId())
                .doesNotContain(zoe.getId());
        assertThat(selected.coverage().since()).isEqualTo(old.plus(Duration.ofDays(1000)));
        assertThat(selected.coverage().completeRepositories()).isEqualTo(1);
        assertThat(selected.coverage().totalRepositories()).isEqualTo(1);
        everyMemberReads();
        var all = peopleOfMonitored(new ActivityPeopleRangeParams("all", null, null));
        assertThat(all.from()).isEqualTo(selected.coverage().since());
        assertThat(all.highlights().firstContributors()).isEmpty();
        jdbc.update(
                "UPDATE repository_to_monitor SET issue_backfill_high_water_mark=NULL WHERE workspace_id=?",
                workspace.getId());
        everyMemberReads();
        var incomplete =
                peopleOfMonitored(new ActivityPeopleRangeParams("custom", Instant.parse(FROM), Instant.parse(TO)));
        assertThat(incomplete.highlights().firstContributors()).isEmpty();
    }

    @Test
    void shouldCountAndDateOnlyActivityByAccountsOfTheMonitoredRepositorysProvider() {
        User elsewhere = member("activity-gitlab-ada", "Ada on GitLab");
        elsewhere.setProviderId(Objects.requireNonNull(ensureGitLabProvider().getId()));
        elsewhere = userRepository.save(elsewhere);
        // The member's GitHub account, which reads the monitored repository.
        User onGitHub = new User();
        onGitHub.setNativeId(elsewhere.getNativeId());
        onGitHub.setProviderId(Objects.requireNonNull(ensureGitHubProvider().getId()));
        onGitHub.setLogin("activity-gitlab-ada-github");
        onGitHub.setType(User.Type.USER);
        userRepository.save(onGitHub);
        Instant before = Instant.parse(FROM).minus(Duration.ofDays(400));
        record(elsewhere, ActivityEventType.ISSUE_CREATED, ActivityTargetType.ISSUE, -994L, before, monitored);
        record(elsewhere, ActivityEventType.ISSUE_CREATED, ActivityTargetType.ISSUE, -995L, DAY, monitored);
        record(ada, ActivityEventType.ISSUE_CREATED, ActivityTargetType.ISSUE, -996L, before, monitored);
        record(ada, ActivityEventType.ISSUE_CREATED, ActivityTargetType.ISSUE, -997L, DAY, monitored);

        everyMemberReads();
        var people = peopleOfMonitored(new ActivityPeopleRangeParams("custom", Instant.parse(FROM), Instant.parse(TO)));

        assertThat(people.people()).extracting(row -> row.person().id()).doesNotContain(elsewhere.getId());
        assertThat(people.people())
                .filteredOn(row -> row.person().id().equals(ada.getId()))
                .singleElement()
                .satisfies(row -> {
                    assertThat(row.counts().contributions()).isEqualTo(1);
                    assertThat(row.firstContributionAt()).isEqualTo(before);
                });
        var detail = detail(ada, null, Set.of(monitored.getNameWithOwner()));
        assertThat(detail.counts().contributions()).isEqualTo(1);
    }

    /** The events of a provider, through the listener that records them. */
    @Nested
    class RecordedWithItsChange {
        @Autowired
        private ApplicationEventPublisher publisher;

        @Test
        void shouldShowAMergeAsSoonAsItIsStored() {
            PullRequest pull = pullRequest(ada, monitored, work -> work);

            transactions.executeWithoutResult(ignored -> {
                PullRequest merged =
                        pullRequestRepository.findById(pull.getId()).orElseThrow();
                merged.setState(Issue.State.MERGED);
                merged.setMerged(true);
                merged.setMergedAt(DAY.plusSeconds(60));
                publisher.publishEvent(new ScmDomainEvent.PullRequestMerged(
                        ScmEventPayload.PullRequestData.from(pullRequestRepository.save(merged)),
                        EventContext.forSync(
                                workspace.getId(),
                                RepositoryRef.from(monitored),
                                IdentityProviderType.GITHUB,
                                DAY.plusSeconds(90))));
            });

            assertThat(summary(uri -> uri).pullRequestsMerged()).isEqualTo(1);
        }

        @Test
        void shouldCountAndExportOneEventOfEachKind() {
            PullRequest pull = pullRequest(ada, monitored, work -> work);
            long thread = Objects.requireNonNull(
                    jdbc.queryForObject("""
                    INSERT INTO pull_request_review_thread(native_id,provider_id,pull_request_id,state,resolved_by_id)
                    VALUES (-172,?,?,'RESOLVED',?) RETURNING id
                    """, Long.class, monitored.getProviderId(), pull.getId(), zoe.getId()));
            Issue issue = issue(monitored, Issue.State.CLOSED, ada);
            issue.setAuthor(ada);
            issueRepository.save(issue);
            // A code comment counts only with the review that submitted it.
            var approval = review(pull, zoe, PullRequestReview.State.APPROVED);
            var events = new EveryActivityEvent(
                    workspace.getId(),
                    Objects.requireNonNull(RepositoryRef.from(monitored)),
                    ada.getId(),
                    zoe.getId(),
                    pull.getId(),
                    issue.getId(),
                    approval.getId(),
                    comment(pull, zoe).getId(),
                    inlineComment(pull, approval, zoe),
                    thread,
                    -173L);

            for (var type : ActivityEventType.values()) {
                transactions.executeWithoutResult(ignored -> publisher.publishEvent(events.of(type)));
            }

            assertThat(summary(uri -> uri.queryParam("login", "z-ada")))
                    .isEqualTo(new TypeCounts(1, 1, 1, 0, 0, 0, 0, 0, 1, 1));
            assertThat(summary(uri -> uri.queryParam("login", "a-zoe")))
                    .isEqualTo(new TypeCounts(0, 0, 0, 1, 1, 1, 1, 1, 0, 0));
            assertThat(exported(ada))
                    .containsExactlyInAnyOrder(
                            "PULL_REQUEST_OPENED",
                            "PULL_REQUEST_MERGED",
                            "PULL_REQUEST_CLOSED",
                            "ISSUE_CREATED",
                            "ISSUE_CLOSED");
            assertThat(exported(zoe))
                    .containsExactlyInAnyOrder(
                            "REVIEW_APPROVED",
                            "REVIEW_CHANGES_REQUESTED",
                            "REVIEW_COMMENTED",
                            "COMMENT_CREATED",
                            "REVIEW_COMMENT_CREATED");
        }

        /** An earlier release stored the other kinds. Their rows stay the person's own data. */
        @ParameterizedTest
        @MethodSource(
                "de.tum.cit.aet.hephaestus.work.activity.overview.ActivityControllerIntegrationTest#kindsNotShown")
        void shouldStillLoadAndExportAStoredEventOfAKindThatActivityDoesNotShow(ActivityEventType type) {
            UUID stored = record(ada, type, ActivityTargetType.PULL_REQUEST, -174L, DAY);

            assertThat(activityEventRepository.findById(stored).orElseThrow().getEventType())
                    .isEqualTo(type);
            assertThat(exported(ada)).containsExactly(type.name());
        }

        private List<String> exported(User person) {
            var scope = new PersonScope(null, List.of(), List.of(person.getId()));
            var store = TestDataOwner.contributors(personDataCatalogs).stream()
                    .filter(candidate -> candidate.store().equals("activity_event"))
                    .findFirst()
                    .orElseThrow();
            return PersonDataBundles.records(store, store.select(scope), scope).stream()
                    .map(row -> row.path("event_type").asString())
                    .toList();
        }
    }

    /** An event of a kind that Activity does not show reveals no one and dates nothing. */
    @Nested
    class KindsNotShown {
        @Test
        void shouldDateTheStartOfActivityByTheFirstEventThatItShows() {
            jdbc.update(
                    "UPDATE repository_to_monitor SET issue_backfill_high_water_mark=0,"
                            + " pull_request_backfill_high_water_mark=0 WHERE workspace_id=?",
                    workspace.getId());
            recordEachKindNotShown(ada, DAY.minus(Duration.ofDays(90)), monitored);
            everyMemberReads();
            // Nothing that Activity shows happened here, so it does not even name the tool.
            assertThat(grouped.people(workspace.getId(), new ActivityPeopleRangeParams("all", null, null), null))
                    .isEmpty();

            Instant first = DAY.minus(Duration.ofDays(30));
            record(ada, ActivityEventType.ISSUE_CREATED, ActivityTargetType.ISSUE, -182L, first);
            recordEachKindNotShown(zoe, DAY, monitored);
            var withAct = allTime();
            assertThat(withAct.from()).isEqualTo(first);
            assertThat(withAct.coverage().since()).isEqualTo(first);
            assertThat(withAct.people())
                    .singleElement()
                    .extracting(ActivityPersonDTO::firstContributionAt)
                    .isEqualTo(first);
        }

        /** The workspace has no organization of this provider, so only an event puts the repository in the filter. */
        @Test
        void shouldOfferARepositoryOnlyForAnEventThatItShows() {
            PostgreSQLTestContainer.ownerJdbc()
                    .update("DELETE FROM workspace_organization WHERE workspace_id=?", workspace.getId());
            recordEachKindNotShown(ada, DAY, monitored);
            assertThat(repositoryKeys()).isEmpty();

            record(ada, ActivityEventType.ISSUE_CREATED, ActivityTargetType.ISSUE, -183L, DAY);
            assertThat(repositoryKeys()).containsExactly(monitored.getNameWithOwner());
        }
    }

    private ActivityPeopleDTO allTime() {
        return Objects.requireNonNull(status("/by-source", uri -> uri.queryParam("range", "all"))
                        .isOk()
                        .expectBody(new ParameterizedTypeReference<List<ActivitySourcePeopleDTO>>() {})
                        .returnResult()
                        .getResponseBody())
                .getFirst()
                .people();
    }

    private ActivityScope monitoredScope() {
        var imports = new HashSet<ActivityScope.Import>();
        for (var row : repositoryRepository.findMonitoredRepositories(workspace.getId())) {
            imports.add(new ActivityScope.Import(
                    row.getMonitorId(), row.getConnectionId(), row.getProviderId(), row.getId(), Feature.ALL, false));
        }
        return new ActivityScope(workspace.getId(), Set.of(), Set.of(), imports);
    }

    /** The start of all time, and the date since which the complete repositories are covered. */
    @Nested
    class FirstDate {
        private Repository other;

        @BeforeEach
        void publishTwoRepositoriesWithCompleteHistory() {
            other = repository("activity-org/other", true);
            for (var repository : List.of(monitored, other)) {
                repository.setVisibility(Repository.Visibility.PUBLIC);
                repository.setPrivate(false);
                repositoryRepository.save(repository);
            }
            jdbc.update(COMPLETE_HISTORY, workspace.getId());
        }

        @Test
        void shouldCoverFromTheFirstEventOfACompleteRepositoryWhenAnIncompleteOneStartsEarlier() {
            incomplete(other);
            Instant early = DAY.minus(Duration.ofDays(400));
            record(ada, ActivityEventType.ISSUE_CREATED, ActivityTargetType.ISSUE, -1, early, other);
            record(ada, ActivityEventType.ISSUE_CREATED, ActivityTargetType.ISSUE, -2, DAY);

            var scope = monitoredScope();

            assertThat(peopleQueries.findEarliest(scope)).isEqualTo(early);
            assertThat(peopleQueries.coverage(scope)).isEqualTo(new ActivityCoverageDTO(DAY, 1, 2));
        }

        @Test
        void shouldCoverFromNoDateWhenNoRepositoryIsComplete() {
            incomplete(monitored);
            incomplete(other);
            record(ada, ActivityEventType.ISSUE_CREATED, ActivityTargetType.ISSUE, -1, DAY);

            assertThat(peopleQueries.coverage(monitoredScope())).isEqualTo(new ActivityCoverageDTO(null, 0, 2));
        }

        @Test
        void shouldHaveNoDateWhenACompleteRepositoryHasNoShownEvent() {
            recordEachKindNotShown(ada, DAY, monitored);

            var scope = monitoredScope();

            assertThat(peopleQueries.findEarliest(scope)).isNull();
            assertThat(peopleQueries.coverage(scope)).isEqualTo(new ActivityCoverageDTO(null, 2, 2));
        }

        @Test
        void shouldNotStartAtAnEarlierEventOfTheRepositoryInAnotherWorkspace() {
            var elsewhere =
                    createWorkspace("first-date-other", "Other", "first-date-org", AccountType.ORG, persistUser("fd"));
            store(ada.getId(), elsewhere.getId(), DAY.minus(Duration.ofDays(400)));
            record(ada, ActivityEventType.ISSUE_CREATED, ActivityTargetType.ISSUE, -2, DAY);

            assertStartsAt(DAY);
        }

        @Test
        void shouldNotStartAtAnEventWithoutAPerson() {
            store(null, workspace.getId(), DAY.minus(Duration.ofDays(400)));
            record(ada, ActivityEventType.ISSUE_CREATED, ActivityTargetType.ISSUE, -2, DAY);

            assertStartsAt(DAY);
        }

        /** Each new event is the earliest, so no fixed order of the repositories and kinds finds all of them first. */
        @Test
        void shouldStartAtTheEarliestEventOfEveryRepositoryAndKind() {
            Instant at = DAY;
            for (var kind : ActivityKind.values()) {
                for (var repository : List.of(monitored, other)) {
                    at = at.minus(Duration.ofDays(1));
                    record(ada, kind.eventType(), ActivityTargetType.PULL_REQUEST, -1, at, repository);

                    assertStartsAt(at);
                }
            }
        }

        private void assertStartsAt(Instant first) {
            var scope = monitoredScope();
            assertThat(peopleQueries.findEarliest(scope)).isEqualTo(first);
            assertThat(peopleQueries.coverage(scope).since()).isEqualTo(first);
        }

        private void incomplete(Repository repository) {
            jdbc.update(
                    "UPDATE repository_to_monitor SET issue_backfill_high_water_mark = NULL"
                            + " WHERE workspace_id = ? AND name_with_owner = ?",
                    workspace.getId(),
                    repository.getNameWithOwner());
        }

        private void store(@Nullable Long actorId, long workspaceId, Instant at) {
            UUID id = UUID.randomUUID();
            activityEventRepository.insertIfAbsent(
                    id,
                    "first-date-" + id,
                    ActivityEventType.ISSUE_CREATED.name(),
                    at,
                    actorId,
                    workspaceId,
                    monitored.getId(),
                    ActivityTargetType.ISSUE.getValue(),
                    -1L);
        }
    }

    @Nested
    class PersonDetail {
        @Test
        void shouldCountWeeksTypesAndRepositoriesWhenAContributorIsRead() {
            PullRequest pull = pullRequest(zoe, monitored, work -> work);
            PullRequestReview first = review(pull, ada, PullRequestReview.State.APPROVED);
            PullRequestReview second = review(pull, ada, PullRequestReview.State.CHANGES_REQUESTED);
            record(ada, ActivityEventType.REVIEW_APPROVED, ActivityTargetType.REVIEW, first.getId(), DAY, monitored);
            record(
                    ada,
                    ActivityEventType.REVIEW_CHANGES_REQUESTED,
                    ActivityTargetType.REVIEW,
                    second.getId(),
                    DAY.plus(Duration.ofDays(7)),
                    monitored);
            Repository other = repository("activity-org/gadgets", true);
            record(ada, ActivityEventType.ISSUE_CREATED, ActivityTargetType.ISSUE, -902L, DAY, other);
            var detail = detail(ada, null, Set.of());
            assertThat(detail.person().id()).isEqualTo(ada.getId());
            assertThat(detail.counts().contributions()).isEqualTo(2);
            assertThat(detail.counts().pullRequestsReviewed()).isEqualTo(1);
            assertThat(detail.counts().peopleHelped()).isEqualTo(1);
            assertThat(detail.weeks()).hasSize(2);
            assertThat(detail.breakdown().approvals()).isEqualTo(1);
            assertThat(detail.breakdown().changeRequests()).isEqualTo(1);
            assertThat(detail.repositories())
                    .extracting(row -> row.repository().id())
                    .containsExactlyInAnyOrder(monitored.getId(), other.getId());
            var filtered = detail(ada, null, Set.of(other.getNameWithOwner()));
            assertThat(filtered.counts().contributions()).isEqualTo(1);
            assertThat(filtered.repositories())
                    .singleElement()
                    .satisfies(row -> assertThat(row.counts().issuesOpened()).isEqualTo(1));
        }

        @Test
        void shouldReturnZeroWhenAVisibleContributorHasNoActivityInTheRange() {
            record(
                    ada,
                    ActivityEventType.ISSUE_CREATED,
                    ActivityTargetType.ISSUE,
                    -903L,
                    Instant.parse(FROM).minusSeconds(1),
                    monitored);
            var detail = detail(ada, null, Set.of());
            assertThat(detail.counts().contributions()).isZero();
            assertThat(detail.weeks()).isEmpty();
            assertThat(detail.repositories()).isEmpty();
        }
    }

    @Nested
    class Teams {

        private static final String ORGANIZATION = "activity-org-now";

        private Organization home;

        private Team platform;

        /** A sub-team of {@link #platform}; Zoe is its member and it can write to the monitored repository. */
        private Team web;

        @BeforeEach
        void seedTeams() {
            // The workspace can still store the login that the organization had before.
            home = organization(ORGANIZATION);
            workspace = workspaceRepository.save(workspace);
            WorkspaceTestFixtures.linkOrganization(workspace, home.getId());

            platform = team("platform", null);
            web = team("platform-web", platform.getId());
            teamMembershipRepository.save(new TeamMembership(web, zoe, TeamMembership.Role.MEMBER));
            teamRepositoryPermissionRepository.save(
                    new TeamRepositoryPermission(web, monitored, TeamRepositoryPermission.PermissionLevel.WRITE));
        }

        @Test
        void shouldFindTheFirstContributionInsideTheTeamScope() {
            Instant old = Instant.parse(FROM).minus(Duration.ofDays(1000));
            record(
                    zoe,
                    ActivityEventType.ISSUE_CREATED,
                    ActivityTargetType.ISSUE,
                    -980L,
                    old,
                    repository("acme/other-team", true));
            record(
                    ada,
                    ActivityEventType.ISSUE_CREATED,
                    ActivityTargetType.ISSUE,
                    -981L,
                    old.plusSeconds(1),
                    monitored);
            record(zoe, ActivityEventType.ISSUE_CREATED, ActivityTargetType.ISSUE, -982L, DAY, monitored);
            jdbc.update(
                    "UPDATE repository_to_monitor SET issue_backfill_high_water_mark=0,"
                            + " pull_request_backfill_high_water_mark=0 WHERE workspace_id=?",
                    workspace.getId());
            everyMemberReads();
            var result = grouped.people(
                            workspace.getId(),
                            new ActivityPeopleRangeParams("custom", Instant.parse(FROM), Instant.parse(TO)),
                            platform.getSlug())
                    .getFirst()
                    .people();
            assertThat(result.highlights().firstContributors()).contains(zoe.getId());
            assertThat(result.people()).singleElement().satisfies(person -> {
                assertThat(person.person().id()).isEqualTo(zoe.getId());
                assertThat(person.firstContributionAt()).isEqualTo(DAY);
            });
        }

        @Test
        void shouldCoverOnlyTheTeamAndItsSubTeamsWhenATeamIsGiven() {
            PullRequest zoesWork = pullRequest(zoe, monitored, work -> work);
            record(
                    zoe,
                    ActivityEventType.PULL_REQUEST_OPENED,
                    ActivityTargetType.PULL_REQUEST,
                    zoesWork.getId(),
                    DAY,
                    monitored);
            record(
                    zoe,
                    ActivityEventType.ISSUE_CREATED,
                    ActivityTargetType.ISSUE,
                    -50L,
                    DAY.plusSeconds(60),
                    unmonitored);
            record(ada, ActivityEventType.ISSUE_CREATED, ActivityTargetType.ISSUE, -51L, DAY);

            assertThat(members(uri -> uri.queryParam("team", platform.getSlug())))
                    .extracting(member -> member.person().id())
                    .containsExactly(zoe.getId());
            TypeCounts summary = summary(uri -> uri.queryParam("team", platform.getSlug()));
            assertThat(summary.pullRequestsOpened()).isEqualTo(1);
            assertThat(summary.issuesOpened()).isZero();
        }

        @Test
        void shouldCountOnlyTheTeamsRepositoriesWhenAMemberIsReadInATeamsScope() {
            PullRequest zoesWork = pullRequest(zoe, monitored, work -> work);
            record(
                    zoe,
                    ActivityEventType.PULL_REQUEST_OPENED,
                    ActivityTargetType.PULL_REQUEST,
                    zoesWork.getId(),
                    DAY,
                    monitored);
            record(
                    zoe,
                    ActivityEventType.ISSUE_CREATED,
                    ActivityTargetType.ISSUE,
                    -52L,
                    DAY.plusSeconds(60),
                    unmonitored);

            TypeCounts summary =
                    summary(uri -> uri.queryParam("login", zoe.getLogin()).queryParam("team", platform.getSlug()));

            assertThat(summary.pullRequestsOpened()).isEqualTo(1);
            assertThat(summary.issuesOpened())
                    .as("the team cannot access the repository the issue is in")
                    .isZero();
        }

        @Test
        void shouldNotFindATeamWhenItBelongsToAnotherWorkspace() {
            Workspace other = createWorkspace(
                    "activity-other", "Other", "other-org", AccountType.ORG, persistUser("other-owner"));
            Team elsewhere = team("elsewhere", null);
            elsewhere.setOrganization(organization(Objects.requireNonNull(other.getAccountLogin())));
            elsewhere = teamRepository.save(elsewhere);
            // Another organization has the login that this workspace stored.
            Team atTheStoredLogin = team("at-the-stored-login", null);
            atTheStoredLogin.setOrganization(organization(Objects.requireNonNull(workspace.getAccountLogin())));
            atTheStoredLogin = teamRepository.save(atTheStoredLogin);

            for (String key : List.of(elsewhere.getSlug(), atTheStoredLogin.getSlug())) {
                summaryStatus(uri -> uri.queryParam("team", key)).isNotFound().expectBody(Void.class);
            }
        }

        @Test
        void shouldLeaveOutAHiddenSubTeamAndEverythingBelowItWhenTheParentTeamIsRead() {
            Team webUi = team("platform-web-ui", web.getId());
            teamMembershipRepository.save(new TeamMembership(webUi, ada, TeamMembership.Role.MEMBER));
            PullRequest zoesWork = pullRequest(zoe, monitored, work -> work);
            record(
                    zoe,
                    ActivityEventType.PULL_REQUEST_OPENED,
                    ActivityTargetType.PULL_REQUEST,
                    zoesWork.getId(),
                    DAY,
                    monitored);
            teamSettingsService.updateTeamVisibility(workspace.getId(), web.getId(), true);

            assertThat(members(uri -> uri.queryParam("team", platform.getSlug())))
                    .as("Zoe is only in the hidden sub-team, Ada only in the team below it")
                    .isEmpty();
            assertThat(summary(uri -> uri.queryParam("login", zoe.getLogin()).queryParam("team", platform.getSlug()))
                            .pullRequestsOpened())
                    .as("only the hidden sub-team can access the repository")
                    .isZero();
        }

        @Test
        void shouldListNothingWhenTheTeamHasNoMembers() {
            Team empty = team("platform-empty", null);
            record(ada, ActivityEventType.ISSUE_CREATED, ActivityTargetType.ISSUE, -70L, DAY);

            assertThat(members(uri -> uri.queryParam("team", empty.getSlug()))).isEmpty();
            assertThat(summary(uri -> uri.queryParam("team", empty.getSlug())))
                    .isEqualTo(new TypeCounts(0, 0, 0, 0, 0, 0, 0, 0, 0, 0));
        }

        @Test
        void shouldNotFindATeamWhenItIsHiddenFromWorkspaceActivity() {
            teamSettingsService.updateTeamVisibility(workspace.getId(), platform.getId(), true);

            summaryStatus(uri -> uri.queryParam("team", platform.getSlug()))
                    .isNotFound()
                    .expectBody(Void.class);
        }

        @Test
        void shouldOfferASecretTeamToTheMembersWhoAreInItUntilHidden() {
            Team shut = secretTeam("shut", null);
            Team inner = team("shut-inner", shut.getId());
            Team vault = secretTeam("vault", null);
            teamMembershipRepository.save(new TeamMembership(inner, caller, TeamMembership.Role.MEMBER));
            teamMembershipRepository.save(new TeamMembership(vault, caller, TeamMembership.Role.MEMBER));
            User admin = persistUser("activity-admin");
            ensureMembership(workspace, admin, WorkspaceRole.ADMIN);
            Consumer<HttpHeaders> asInsider = TestAuthUtils.withCurrentUser();
            String outsiderToken = "mock-jwt-member-" + accountId(ada);
            String adminToken = "mock-jwt-member-" + accountId(admin);
            Consumer<HttpHeaders> asOutsider = headers -> headers.setBearerAuth(outsiderToken);
            Consumer<HttpHeaders> asAdmin = headers -> headers.setBearerAuth(adminToken);

            assertThat(offeredTeams(asInsider))
                    .containsExactlyInAnyOrder("platform", "platform-web", "shut-inner", "vault");
            assertThat(offeredTeams(asOutsider)).containsExactlyInAnyOrder("platform", "platform-web");
            assertThat(offeredTeams(asAdmin))
                    .containsExactlyInAnyOrder("platform", "platform-web", "shut", "shut-inner", "vault");
            peopleOfTeam(asInsider, vault).isOk().expectBody(Void.class);
            peopleOfTeam(asOutsider, vault).isNotFound().expectBody(Void.class);
            peopleOfTeam(asOutsider, inner).isNotFound().expectBody(Void.class);

            teamSettingsService.updateTeamVisibility(workspace.getId(), shut.getId(), true);
            teamSettingsService.updateTeamVisibility(workspace.getId(), vault.getId(), true);

            assertThat(offeredTeams(asInsider)).containsExactlyInAnyOrder("platform", "platform-web");
            peopleOfTeam(asInsider, vault).isNotFound().expectBody(Void.class);
        }

        private Team secretTeam(String name, @Nullable Long parentId) {
            Team secret = team(name, parentId);
            secret.setPrivacy(Team.Privacy.SECRET);
            return teamRepository.saveAndFlush(secret);
        }

        private List<String> offeredTeams(Consumer<HttpHeaders> reader) {
            return Objects.requireNonNull(webTestClient
                            .get()
                            .uri("/workspaces/{slug}/activity/by-source", workspace.getWorkspaceSlug())
                            .headers(reader)
                            .exchange()
                            .expectStatus()
                            .isOk()
                            .expectBody(new ParameterizedTypeReference<List<ActivitySourcePeopleDTO>>() {})
                            .returnResult()
                            .getResponseBody())
                    .stream()
                    .flatMap(source -> source.people().teams().stream())
                    .map(offered -> offered.key())
                    .toList();
        }

        private StatusAssertions peopleOfTeam(Consumer<HttpHeaders> reader, Team team) {
            return webTestClient
                    .get()
                    .uri(
                            "/workspaces/{slug}/activity/by-source?team={team}",
                            workspace.getWorkspaceSlug(),
                            team.getSlug())
                    .headers(reader)
                    .exchange()
                    .expectStatus();
        }

        @Test
        void shouldOfferOnlySyncedRepositoriesAndVisibleTeamsWhateverTheTeam() {
            team("platform-web-ui", web.getId());
            teamSettingsService.updateTeamVisibility(workspace.getId(), web.getId(), true);
            Team secret = team("secret", null);
            secret.setPrivacy(Team.Privacy.SECRET);
            teamRepository.saveAndFlush(secret);
            summaryStatus(uri -> uri.queryParam("team", secret.getSlug()))
                    .isNotFound()
                    .expectBody(Void.class);
            Repository onGitLab = repository("activity-org/on-gitlab", true);
            onGitLab.setProviderId(Objects.requireNonNull(ensureGitLabProvider().getId()));
            repositoryRepository.save(onGitLab);
            RepositoryToMonitor notSynced = new RepositoryToMonitor();
            notSynced.setNativeId(987654321L);
            notSynced.setWorkspaceId(workspace.getId());
            WorkspaceTestFixtures.bindMonitor(notSynced, WorkspaceTestFixtures.sourceId(workspace.getId()));
            notSynced.setNameWithOwner("activity-org/not-synced");
            repositoryToMonitorRepository.save(notSynced);

            var facets = sources(uri -> uri.queryParam("team", platform.getSlug()))
                    .getFirst()
                    .people();
            assertThat(facets.repositories())
                    .extracting(repository -> repository.key())
                    .as("monitored, of the workspace's provider and synced")
                    .containsExactly(monitored.getNameWithOwner());
            assertThat(facets.teams())
                    .extracting(team -> team.key())
                    .as("a hidden sub-team and everything below it are left out")
                    .containsExactly(platform.getSlug());
        }

        @Test
        void shouldAnswerNotFoundForAnotherWorkspaceToANonMember() {
            Workspace other = createWorkspace(
                    "activity-facets-other",
                    "Other",
                    "activity-facets-other",
                    AccountType.ORG,
                    persistUser("activity-facets-other-owner"));

            webTestClient
                    .get()
                    .uri("/workspaces/{slug}/activity/by-source", other.getWorkspaceSlug())
                    .headers(TestAuthUtils.withCurrentUser())
                    .exchange()
                    .expectStatus()
                    .isNotFound()
                    .expectBody(Void.class);
        }

        @Test
        void shouldListAPullRequestAskingTheMembersTeamWhenTheTeamIsAskedForAReview() {
            PullRequest asking = pullRequest(ada, monitored, requestingTeam(web).andThen(requestingTeam(platform)));

            OpenWorkDTO zoes = openWork(zoe);

            assertThat(zoes.teamReviewRequests().content())
                    .filteredOn(item -> item.id().equals(asking.getId()))
                    .singleElement()
                    .satisfies(item -> assertThat(item.requestedTeams())
                            .as("only the teams Zoe is in")
                            .singleElement()
                            .satisfies(team -> {
                                assertThat(team.id()).isEqualTo(web.getId());
                                assertThat(((ProviderReference.Visible) team.reference()).title())
                                        .isEqualTo("platform-web");
                            }));
            assertThat(zoes.reviewRequests().content())
                    .extracting(WorkItemDTO::id)
                    .doesNotContain(asking.getId());
            assertThat(openWork(ada).teamReviewRequests().content())
                    .as("Ada is in no team the pull request asks")
                    .extracting(WorkItemDTO::id)
                    .doesNotContain(asking.getId());
        }

        /** A pull request asking Zoe's team, and whether Zoe's open work lists it as a team request. */
        enum TeamRequest {
            ASKED_DIRECTLY(false),
            AUTHORED(false),
            APPROVED(false),
            CHANGES_REQUESTED(false),
            DRAFT(false),
            UNMONITORED(false),
            COMMENTED(true),
            APPROVAL_DISMISSED(true);

            private final boolean listedAsTeamRequest;

            TeamRequest(boolean listedAsTeamRequest) {
                this.listedAsTeamRequest = listedAsTeamRequest;
            }
        }

        /** A comment is not a verdict, and a dismissed approval no longer stands. */
        @ParameterizedTest
        @EnumSource(TeamRequest.class)
        void shouldListATeamRequestOnlyWhenNothingElseAsksTheMemberOrAnswersIt(TeamRequest given) {
            PullRequest asking = switch (given) {
                case ASKED_DIRECTLY ->
                    pullRequest(ada, monitored, requestingTeam(web).andThen(requesting(zoe)));
                case AUTHORED -> pullRequest(zoe, monitored, requestingTeam(web));
                case DRAFT ->
                    pullRequest(ada, monitored, requestingTeam(web).andThen(work -> {
                        work.setDraft(true);
                        return work;
                    }));
                case UNMONITORED -> pullRequest(ada, unmonitored, requestingTeam(web));
                case APPROVED, CHANGES_REQUESTED, COMMENTED, APPROVAL_DISMISSED ->
                    pullRequest(ada, monitored, requestingTeam(web));
            };
            switch (given) {
                case APPROVED -> review(asking, zoe, PullRequestReview.State.APPROVED);
                case CHANGES_REQUESTED -> review(asking, zoe, PullRequestReview.State.CHANGES_REQUESTED);
                case COMMENTED -> review(asking, zoe, PullRequestReview.State.COMMENTED);
                case APPROVAL_DISMISSED -> {
                    PullRequestReview withdrawn = review(asking, zoe, PullRequestReview.State.APPROVED);
                    withdrawn.setDismissed(true);
                    reviewRepository.save(withdrawn);
                }
                default -> {}
            }

            List<Long> teamRequests = openWork(zoe).teamReviewRequests().content().stream()
                    .map(WorkItemDTO::id)
                    .toList();

            if (given.listedAsTeamRequest) {
                assertThat(teamRequests).contains(asking.getId());
            } else {
                assertThat(teamRequests).doesNotContain(asking.getId());
            }
        }

        @Test
        void shouldListADirectRequestAmongTheReviewRequestsWhenTheTeamIsAskedToo() {
            PullRequest direct = pullRequest(ada, monitored, requestingTeam(web).andThen(requesting(zoe)));

            assertThat(openWork(zoe).reviewRequests().content())
                    .extracting(WorkItemDTO::id)
                    .contains(direct.getId());
        }

        @Test
        void shouldLeaveOutATeamRequestWhenTheMemberLeavesTheTeam() {
            PullRequest asking = pullRequest(ada, monitored, requestingTeam(web));

            teamMembershipRepository.deleteById(new TeamMembership.Id(web.getId(), zoe.getId()));

            assertThat(openWork(zoe).teamReviewRequests().content())
                    .extracting(WorkItemDTO::id)
                    .doesNotContain(asking.getId());
        }

        @Test
        void shouldKeepATeamRequestWhenTheTeamIsHiddenFromWorkspaceActivity() {
            PullRequest asking = pullRequest(ada, monitored, requestingTeam(web));
            teamSettingsService.updateTeamVisibility(workspace.getId(), web.getId(), true);
            teamSettingsService.updateTeamVisibility(workspace.getId(), platform.getId(), true);

            assertThat(openWork(zoe).teamReviewRequests().content())
                    .as("hiding a team shapes workspace activity, not what Zoe is asked to do")
                    .extracting(WorkItemDTO::id)
                    .contains(asking.getId());
        }

        @Test
        void shouldLeaveOutARequestToATeamOutsideTheWorkspaceWhenTheMemberIsInIt() {
            Team outside = team("outside", null);
            outside.setOrganization(organization("other-org"));
            outside = teamRepository.save(outside);
            teamMembershipRepository.save(new TeamMembership(outside, zoe, TeamMembership.Role.MEMBER));
            PullRequest asking = pullRequest(ada, monitored, requestingTeam(outside));

            assertThat(openWork(zoe).teamReviewRequests().content())
                    .extracting(WorkItemDTO::id)
                    .doesNotContain(asking.getId());
        }

        private Organization organization(String login) {
            Organization organization = new Organization();
            organization.setNativeId(nativeIds.incrementAndGet());
            organization.setLogin(login);
            organization.setHtmlUrl("https://github.com/" + login);
            organization.setProviderId(
                    Objects.requireNonNull(ensureGitHubProvider().getId()));
            return organizationRepository.save(organization);
        }

        private Team team(String name, @Nullable Long parentId) {
            Team team = new Team();
            team.setNativeId(nativeIds.incrementAndGet());
            team.setName(name);
            team.setSlug(name);
            team.setOrganization(home);
            team.setHtmlUrl("https://github.com/orgs/" + ORGANIZATION + "/teams/" + name);
            team.setPrivacy(Team.Privacy.VISIBLE);
            team.setProviderId(Objects.requireNonNull(ensureGitHubProvider().getId()));
            team.setParentId(parentId);
            return teamRepository.save(team);
        }
    }

    @Nested
    class OpenWork {
        @Test
        void shouldKeepTheQueryCountWhenReviewRequestsSpanSeveralRepositories() {
            var first = pullRequest(ada, monitored, requesting(zoe));
            review(first, zoe, PullRequestReview.State.APPROVED);
            everyMemberReads();
            var before = reads.measure(this::adasOpenWork);
            assertThat(before.value().pullRequests().content())
                    .extracting(WorkItemDTO::id)
                    .containsExactly(first.getId());

            var second = pullRequest(ada, repository("activity-org/api", true), requesting(zoe));
            var third = pullRequest(ada, repository("activity-org/web", true), requesting(zoe));
            review(second, zoe, PullRequestReview.State.APPROVED);
            review(third, zoe, PullRequestReview.State.APPROVED);
            everyMemberReads();
            var after = reads.measure(this::adasOpenWork);
            assertThat(after.value().pullRequests().content())
                    .extracting(WorkItemDTO::id)
                    .containsExactlyInAnyOrder(first.getId(), second.getId(), third.getId());
            assertThat(reviewersOf(after.value().pullRequests().content(), third))
                    .extracting(ReviewerDTO::state)
                    .containsExactly(ReviewerState.REQUESTED);
            assertThat(after.cost().statements()).isEqualTo(before.cost().statements());
        }

        private OpenWorkDTO adasOpenWork() {
            long source = WorkspaceTestFixtures.sourceId(workspace.getId());
            var repositories = monitoredScope().repositoryIds();
            return Objects.requireNonNull(transactions.execute(ignored -> openWorkService.read(
                    workspace.getId(),
                    source,
                    repositories,
                    repositories,
                    ada.getId(),
                    references.page(workspace.getId()).onConnection(source))));
        }

        @Test
        void shouldListOpenReviewRequestsByOthersInMonitoredRepositoriesWhenAMemberIsAsked() {
            PullRequest requested = pullRequest(zoe, monitored, requesting(ada));
            pullRequest(zoe, monitored, requesting(ada).andThen(OpenWork::draft));
            pullRequest(zoe, monitored, requesting(ada).andThen(OpenWork::closed));
            pullRequest(zoe, unmonitored, requesting(ada));
            pullRequest(ada, monitored, requesting(ada));

            assertThat(openWork(ada).reviewRequests().content())
                    .extracting(WorkItemDTO::id)
                    .containsExactly(requested.getId());
        }

        @Test
        void shouldListOwnOpenPullRequestsIncludingDraftsWhenAMemberIsAsked() {
            PullRequest open = pullRequest(ada, monitored, work -> work);
            PullRequest drafted = pullRequest(ada, monitored, OpenWork::draft);
            pullRequest(ada, monitored, OpenWork::closed);
            pullRequest(ada, unmonitored, work -> work);
            pullRequest(zoe, monitored, work -> work);

            assertThat(openWork(ada).pullRequests().content())
                    .extracting(WorkItemDTO::id)
                    .containsExactlyInAnyOrder(open.getId(), drafted.getId());
        }

        @Test
        void shouldListOpenAssignedIssuesButNoPullRequestsWhenAMemberIsAsked() {
            Issue assigned = issue(monitored, Issue.State.OPEN, ada);
            issue(monitored, Issue.State.CLOSED, ada);
            issue(unmonitored, Issue.State.OPEN, ada);
            issue(monitored, Issue.State.OPEN, zoe);
            pullRequest(zoe, monitored, work -> {
                work.getAssignees().add(ada);
                return work;
            });

            assertThat(openWork(ada).issues().content()).singleElement().satisfies(item -> {
                assertThat(item.id()).isEqualTo(assigned.getId());
                assertThat(item.type()).isEqualTo(WorkItemDTO.WorkItemType.ISSUE);
            });
        }

        @Test
        void shouldReportNoMoreWorkWhenAListHoldsExactlyItsLimit() {
            for (int i = 0; i < OpenWorkService.LIMIT; i++) {
                pullRequest(ada, monitored, work -> work);
            }

            var pullRequests = openWork(ada).pullRequests();

            assertThat(pullRequests.content()).hasSize(OpenWorkService.LIMIT);
            assertThat(pullRequests.hasMore()).isFalse();
        }

        @Test
        void shouldReportMoreWorkWhenAListExceedsItsLimitByOne() {
            for (int i = 0; i <= OpenWorkService.LIMIT; i++) {
                pullRequest(ada, monitored, work -> work);
            }

            var pullRequests = openWork(ada).pullRequests();

            assertThat(pullRequests.content()).hasSize(OpenWorkService.LIMIT);
            assertThat(pullRequests.hasMore()).isTrue();
        }

        @Test
        void shouldListTheMostRecentlyUpdatedWorkFirst() {
            PullRequest older = pullRequest(ada, monitored, updatedAt(DAY));
            PullRequest newest = pullRequest(ada, monitored, updatedAt(DAY.plusSeconds(7200)));
            PullRequest newer = pullRequest(ada, monitored, updatedAt(DAY.plusSeconds(3600)));

            assertThat(openWork(ada).pullRequests().content())
                    .extracting(WorkItemDTO::id)
                    .containsExactly(newest.getId(), newer.getId(), older.getId());
        }

        @Test
        void shouldLeaveChecksUnknownWhenTheyWereObservedForAnEarlierHead() {
            PullRequest current = pullRequest(ada, monitored, head("aaa", "aaa"));
            PullRequest stale = pullRequest(ada, monitored, head("bbb", "ccc"));

            assertThat(openWork(ada).pullRequests().content())
                    .extracting(WorkItemDTO::id, WorkItemDTO::checks)
                    .containsExactlyInAnyOrder(tuple(current.getId(), CheckState.SUCCESS), tuple(stale.getId(), null));
        }

        @Test
        void shouldListReviewersByWhereTheyStandThenByNameWhenAPullRequestIsOpen() {
            String address = "zoe@example.test";
            zoe.setEmail(address);
            userRepository.saveAndFlush(zoe);
            User bob = member("bob", "Bob");
            User cleo = member("cleo", "Cleo");
            User dan = member("dan", "Dan");
            PullRequest open = pullRequest(ada, monitored, requesting(dan));
            review(open, cleo, PullRequestReview.State.COMMENTED);
            review(open, bob, PullRequestReview.State.APPROVED);
            review(open, zoe, PullRequestReview.State.APPROVED);
            review(open, zoe, PullRequestReview.State.CHANGES_REQUESTED, DAY.plusSeconds(60));

            assertThat(reviewersOf(openWork(ada).pullRequests().content(), open))
                    .extracting(reviewer -> reviewer.user().id(), ReviewerDTO::state)
                    .containsExactly(
                            tuple(zoe.getId(), ReviewerState.CHANGES_REQUESTED),
                            tuple(bob.getId(), ReviewerState.APPROVED),
                            tuple(cleo.getId(), ReviewerState.COMMENTED),
                            tuple(dan.getId(), ReviewerState.REQUESTED));
            assertPeopleResponse(
                    webTestClient
                            .get()
                            .uri("/workspaces/{slug}/activity/me/by-source", workspace.getWorkspaceSlug())
                            .headers(headers -> headers.setBearerAuth("mock-jwt-member-" + accountId(ada)))
                            .exchange()
                            .expectStatus()
                            .isOk()
                            .expectBody()
                            .jsonPath("$[0].openWork.pullRequests.content[0].reviewers[0].user.login")
                            .isEqualTo(zoe.getLogin()),
                    address);
            assertThat(reviewersOf(openWork(dan).reviewRequests().content(), open))
                    .as("the review request lists the same reviewers")
                    .hasSize(4);
        }

        @Test
        void shouldKeepAMergeRequestThatTheReaderReviewedAndShowWhereGitLabSaysTheyStand() {
            var provider = ensureGitLabProvider();
            retireScmSources();
            connectActivitySource(workspace, provider);
            var project = repository("activity-group/widgets", true, provider);
            actorOnProvider(zoe, provider);
            actorOnProvider(ada, provider);
            everyMemberOn(provider);
            PullRequest approved = pullRequest(zoe, project, onGitLab().andThen(requesting(ada)));
            review(approved, ada, PullRequestReview.State.APPROVED);
            PullRequest commented = pullRequest(zoe, project, onGitLab().andThen(requesting(ada)));
            review(commented, ada, PullRequestReview.State.COMMENTED);
            PullRequest waiting = pullRequest(zoe, project, onGitLab().andThen(requesting(ada)));
            PullRequest askedAgain =
                    pullRequest(zoe, project, onGitLab().andThen(requesting(ada, ReviewState.UNREVIEWED)));
            review(askedAgain, ada, PullRequestReview.State.APPROVED);

            List<WorkItemDTO> requests = openWork(ada).reviewRequests().content();

            assertThat(requests)
                    .as("GitLab keeps a reviewer listed after they reviewed, so the request stays in the list")
                    .extracting(WorkItemDTO::id)
                    .contains(approved.getId(), commented.getId(), waiting.getId(), askedAgain.getId());
            assertThat(reviewersOf(requests, approved))
                    .extracting(reviewer -> reviewer.user().id(), ReviewerDTO::state)
                    .containsExactly(tuple(ada.getId(), ReviewerState.APPROVED));
            assertThat(reviewersOf(requests, commented))
                    .extracting(reviewer -> reviewer.user().id(), ReviewerDTO::state)
                    .containsExactly(tuple(ada.getId(), ReviewerState.COMMENTED));
            assertThat(reviewersOf(requests, waiting))
                    .extracting(reviewer -> reviewer.user().id(), ReviewerDTO::state)
                    .containsExactly(tuple(ada.getId(), ReviewerState.REQUESTED));
            assertThat(reviewersOf(requests, askedAgain))
                    .as("the approval came before GitLab asked again")
                    .extracting(reviewer -> reviewer.user().id(), ReviewerDTO::state)
                    .containsExactly(tuple(ada.getId(), ReviewerState.REQUESTED));
        }

        @Test
        void shouldIgnoreADismissedOrPendingReviewWhenListingReviewers() {
            User bob = member("bob", "Bob");
            PullRequest open = pullRequest(ada, monitored, work -> work);
            review(open, zoe, PullRequestReview.State.COMMENTED);
            PullRequestReview zoesApproval = review(open, zoe, PullRequestReview.State.APPROVED, DAY.plusSeconds(60));
            zoesApproval.setDismissed(true);
            reviewRepository.save(zoesApproval);
            PullRequestReview bobsApproval = review(open, bob, PullRequestReview.State.APPROVED);
            bobsApproval.setDismissed(true);
            bobsApproval.setState(PullRequestReview.State.DISMISSED);
            reviewRepository.save(bobsApproval);
            review(open, bob, PullRequestReview.State.PENDING, DAY.plusSeconds(120));

            assertThat(reviewersOf(openWork(ada).pullRequests().content(), open))
                    .extracting(reviewer -> reviewer.user().id(), ReviewerDTO::state)
                    .containsExactly(tuple(zoe.getId(), ReviewerState.COMMENTED));
        }

        @Test
        void shouldLeaveOutTheAuthorAndBotsWhenListingReviewers() {
            User member = member("review-bot", "Review bot");
            member.setType(User.Type.BOT);
            User bot = userRepository.save(member);
            PullRequest open = pullRequest(ada, monitored, requesting(ada).andThen(requesting(bot)));
            review(open, ada, PullRequestReview.State.COMMENTED);
            review(open, bot, PullRequestReview.State.COMMENTED);
            Issue assigned = issue(monitored, Issue.State.OPEN, ada);

            OpenWorkDTO openWork = openWork(ada);

            assertThat(reviewersOf(openWork.pullRequests().content(), open)).isEmpty();
            assertThat(openWork.issues().content())
                    .filteredOn(item -> item.id().equals(assigned.getId()))
                    .singleElement()
                    .satisfies(item -> assertThat(item.reviewers()).isNull());
        }

        @Test
        void shouldListOpenWorkOnlyForTheSignedInPerson() {
            ensureAdminMembership(workspace);
            var open = pullRequest(ada, monitored, work -> work);
            assertThat(openWork(ada).pullRequests().content())
                    .extracting(WorkItemDTO::id)
                    .containsExactly(open.getId());
            assertThat(openWork(headers -> headers.setBearerAuth("mock-jwt-token-for-admin-user"), null)
                            .pullRequests()
                            .content())
                    .isEmpty();

            for (String token : List.of("mock-jwt-member-" + accountId(zoe), "mock-jwt-token-for-admin-user")) {
                webTestClient
                        .get()
                        .uri(
                                "/workspaces/{slug}/activity/members/{login}/open-work",
                                workspace.getWorkspaceSlug(),
                                ada.getLogin())
                        .headers(headers -> headers.setBearerAuth(token))
                        .exchange()
                        .expectStatus()
                        .isNotFound()
                        .expectBody(Void.class);
            }
        }

        private static List<ReviewerDTO> reviewersOf(List<WorkItemDTO> work, PullRequest pullRequest) {
            return Objects.requireNonNull(work.stream()
                    .filter(item -> item.id().equals(pullRequest.getId()))
                    .findFirst()
                    .orElseThrow()
                    .reviewers());
        }

        private static Function<PullRequest, PullRequest> onGitLab() {
            return work -> {
                var repository = Objects.requireNonNull(work.getRepository());
                work.setHtmlUrl(repository.getHtmlUrl() + "/-/merge_requests/" + work.getNumber());
                return work;
            };
        }

        private static Function<PullRequest, PullRequest> head(String observedSha, String headSha) {
            return work -> {
                work.observeHeadChecks(observedSha, CheckState.SUCCESS, true);
                work.setHeadRefOid(headSha);
                return work;
            };
        }

        private static Function<PullRequest, PullRequest> updatedAt(Instant updatedAt) {
            return work -> {
                work.setUpdatedAt(updatedAt);
                return work;
            };
        }

        private static PullRequest draft(PullRequest work) {
            work.setDraft(true);
            return work;
        }

        private static PullRequest closed(PullRequest work) {
            work.setState(Issue.State.CLOSED);
            work.setClosedAt(DAY);
            return work;
        }
    }

    private OpenWorkDTO openWork(User member) {
        return openWork(headers -> headers.setBearerAuth("mock-jwt-member-" + accountId(member)), null);
    }

    /** The open work of the one source that the reader has, or of {@code connection}. */
    private OpenWorkDTO openWork(Consumer<HttpHeaders> reader, @Nullable Long connection) {
        var sources = ownSources(reader).stream()
                .filter(row -> connection == null
                        || ((ProviderReference.Visible) row.source())
                                .origin()
                                .sourceKey()
                                .equals(connection.toString()))
                .toList();
        assertThat(sources).hasSizeLessThanOrEqualTo(1);
        var none = new WorkItemListDTO(List.of(), false);
        return sources.isEmpty()
                ? new OpenWorkDTO(-1L, none, none, none, none)
                : sources.getFirst().openWork();
    }

    private List<OwnActivitySourceDTO> ownSources(Consumer<HttpHeaders> reader) {
        offerEachRepository();
        return Objects.requireNonNull(webTestClient
                .get()
                .uri("/workspaces/{slug}/activity/me/by-source", workspace.getWorkspaceSlug())
                .headers(reader)
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(new ParameterizedTypeReference<List<OwnActivitySourceDTO>>() {})
                .returnResult()
                .getResponseBody());
    }

    /** Without an organization, only a repository with an event is offered. This one is older than each range. */
    private void offerEachRepository() {
        for (var row : repositoryRepository.findMonitoredRepositories(workspace.getId())) {
            record(
                    owner,
                    ActivityEventType.ISSUE_CREATED,
                    ActivityTargetType.ISSUE,
                    -9_000_000L - row.getId(),
                    Instant.parse("2020-01-01T00:00:00Z"),
                    repositoryRepository.findById(row.getId()).orElseThrow());
        }
    }

    private ActivityPersonDetailDTO detail(User person, @Nullable String team, Set<String> repositories) {
        return detail(person.getId(), team, repositories);
    }

    /** What the page of a person counts in the pinned range, as the caller reads it. */
    private ActivityPersonDetailDTO detail(long person, @Nullable String team, Set<String> repositories) {
        return detail(
                person,
                team,
                repositories,
                new ActivityPeopleRangeParams("custom", Instant.parse(FROM), Instant.parse(TO)));
    }

    private ActivityPersonDetailDTO detail(
            long person, @Nullable String team, Set<String> repositories, ActivityPeopleRangeParams range) {
        everyMemberReads();
        return Objects.requireNonNull(transactions.execute(ignored -> {
            var page = references.page(workspace.getId());
            var filters = filters(page, repositories);
            var scope = filters.all();
            if (team != null) {
                var ids = filters.descendants(team);
                var members = ActivityTeamAccess.members(peopleQueries, workspace.getId(), ids);
                scope = ActivityPeopleService.narrow(scope, ids, members.actorIds(), filters);
            }
            return peopleService.person(page, filters, scope, range, person);
        }));
    }

    /** The people of the one source of the workspace. */
    private ActivityPeopleDTO people(ActivityPeopleRangeParams range) {
        return grouped.people(workspace.getId(), range, null).getFirst().people();
    }

    /** The same if the caller reads only {@link #monitored}. */
    private ActivityPeopleDTO peopleOfMonitored(ActivityPeopleRangeParams range) {
        return Objects.requireNonNull(transactions.execute(ignored -> {
            var page = references.page(workspace.getId());
            var filters = filters(page, Set.of(monitored.getNameWithOwner()));
            var scope = filters.all();
            return peopleService.aggregate(scope.page(page), scope, range, filters.teams(), filters.offered());
        }));
    }

    private ActivityFilters filters(ScmReferences.Page page, Set<String> repositories) {
        var all = peopleService.memberFilters(workspace.getId(), page);
        return new ActivityFilters(
                all.workspaceId(),
                all.repositories().stream()
                        .filter(row -> repositories.isEmpty()
                                || repositories.contains(row.facet().key()))
                        .toList(),
                all.teams());
    }

    /** The own activity of the caller in the pinned range. */
    private List<OwnActivitySourceDTO> own() {
        offerEachRepository();
        return Objects.requireNonNull(get("/me/by-source", uri -> uri)
                .isOk()
                .expectBody(new ParameterizedTypeReference<List<OwnActivitySourceDTO>>() {})
                .returnResult()
                .getResponseBody());
    }

    private static void assertPeopleResponse(WebTestClient.BodyContentSpec response, String address) {
        response.consumeWith(result -> assertThat(
                        new String(Objects.requireNonNull(result.getResponseBody()), StandardCharsets.UTF_8))
                .doesNotContain(address, "\"email\""));
    }

    private Function<PullRequest, PullRequest> requesting(User reviewer) {
        return requesting(reviewer, null);
    }

    private Function<PullRequest, PullRequest> requesting(User reviewer, @Nullable ReviewState state) {
        return work -> {
            actorOnProvider(
                    reviewer,
                    gitProviderRepository.findById(work.getProviderId()).orElseThrow());
            Map<User, @Nullable ReviewState> reviewers = new HashMap<>();
            work.getRequestedReviewers().forEach(listed -> reviewers.put(listed.getUser(), listed.getReviewState()));
            reviewers.put(reviewer, state);
            work.replaceRequestedReviewers(reviewers, DAY);
            return work;
        };
    }

    private static Function<PullRequest, PullRequest> requestingTeam(Team team) {
        return work -> {
            Set<Team> teams = new HashSet<>();
            work.getRequestedTeams().forEach(listed -> teams.add(listed.getTeam()));
            teams.add(team);
            work.replaceRequestedTeams(teams, DAY);
            return work;
        };
    }

    private TypeCounts summary(Function<UriBuilder, UriBuilder> query) {
        var raw = UriComponentsBuilder.fromPath("");
        var parameters =
                UriComponentsBuilder.fromUri(query.apply(raw).build()).build().getQueryParams();
        String login = parameters.getFirst("login");
        // The people have no filter by login: the sum picks the person here.
        var people = query.andThen(uri -> uri.replaceQueryParam("login"));
        return sum(members(people).stream()
                .filter(p -> login == null || p.person().login().equals(login))
                .map(person -> {
                    var detail =
                            detail(Objects.requireNonNull(person.person().id()), parameters.getFirst("team"), Set.of());
                    var counts = detail.counts();
                    var types = detail.breakdown();
                    return new TypeCounts(
                            Math.toIntExact(counts.pullRequestsOpened()),
                            Math.toIntExact(counts.pullRequestsMerged()),
                            types.pullRequestsClosed(),
                            types.approvals(),
                            types.changeRequests(),
                            types.commentReviews(),
                            types.discussionComments(),
                            types.codeComments(),
                            Math.toIntExact(counts.issuesOpened()),
                            types.issuesClosed());
                })
                .toList());
    }

    private StatusAssertions summaryStatus(Function<UriBuilder, UriBuilder> query) {
        return get("/by-source", query);
    }

    private List<ActivityPersonDTO> members(Function<UriBuilder, UriBuilder> query) {
        return sources(query).stream()
                .flatMap(source -> source.people().people().stream())
                .toList();
    }

    private List<ActivitySourcePeopleDTO> sources(Function<UriBuilder, UriBuilder> query) {
        return Objects.requireNonNull(get("/by-source", query)
                .isOk()
                .expectBody(new ParameterizedTypeReference<List<ActivitySourcePeopleDTO>>() {})
                .returnResult()
                .getResponseBody());
    }

    private record TypeCounts(
            int pullRequestsOpened,
            int pullRequestsMerged,
            int pullRequestsClosed,
            int approvals,
            int changeRequests,
            int commentReviews,
            int comments,
            int codeComments,
            int issuesOpened,
            int issuesClosed) {}

    private static TypeCounts sum(List<TypeCounts> summaries) {
        return summaries.stream()
                .reduce(
                        new TypeCounts(0, 0, 0, 0, 0, 0, 0, 0, 0, 0),
                        (a, b) -> new TypeCounts(
                                a.pullRequestsOpened() + b.pullRequestsOpened(),
                                a.pullRequestsMerged() + b.pullRequestsMerged(),
                                a.pullRequestsClosed() + b.pullRequestsClosed(),
                                a.approvals() + b.approvals(),
                                a.changeRequests() + b.changeRequests(),
                                a.commentReviews() + b.commentReviews(),
                                a.comments() + b.comments(),
                                a.codeComments() + b.codeComments(),
                                a.issuesOpened() + b.issuesOpened(),
                                a.issuesClosed() + b.issuesClosed()));
    }

    /** A read over the pinned range. */
    private StatusAssertions get(String path, Function<UriBuilder, UriBuilder> query) {
        return status(path, uri -> query.apply(uri.queryParam("from", FROM).queryParam("to", TO)));
    }

    private StatusAssertions status(String path, Function<UriBuilder, UriBuilder> query) {
        return webTestClient
                .get()
                .uri(uri -> query.apply(uri.path("/workspaces/{slug}/activity" + path))
                        .build(workspace.getWorkspaceSlug()))
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus();
    }

    private User member(String login, String name) {
        User user = persistUser(login);
        user.setName(name);
        user = userRepository.save(user);
        ensureMembership(workspace, user, WorkspaceRole.MEMBER);
        return user;
    }

    /** Links each current member without an account on {@code provider} to one, so that every member may read there. */
    private void everyMemberOn(IdentityProvider provider) {
        var unlinked = jdbc.queryForList("""
                SELECT m.account_id FROM membership m WHERE m.workspace_id = ? AND m.left_at IS NULL
                AND NOT EXISTS (SELECT 1 FROM identity i WHERE i.account_id = m.account_id AND i.provider_id = ?
                    AND i.provider_team_id = '' AND i.disabled_at IS NULL)
                """, Long.class, workspace.getId(), provider.getId());
        for (var unlinkedAccount : unlinked) {
            long account = Objects.requireNonNull(unlinkedAccount);
            User there = new User();
            there.setNativeId(nativeIds.incrementAndGet());
            there.setProviderId(Objects.requireNonNull(provider.getId()));
            there.setLogin("member-" + account + "-there");
            there.setAvatarUrl(provider.getServerUrl() + "/member-" + account + ".png");
            there.setHtmlUrl(provider.getServerUrl() + "/member-" + account + "-there");
            there.setType(User.Type.USER);
            there = userRepository.save(there);
            var identity = new Identity();
            identity.setAccount(accountRepository.findById(account).orElseThrow());
            identity.setProviderId(Objects.requireNonNull(provider.getId()));
            identity.setProviderUserKey(there.getNativeId().toString());
            identity.setLinkedVia(Identity.LinkedVia.ROSTER);
            publicIdentities.saveAndFlush(identity);
        }
    }

    private void actorOnProvider(User actor, IdentityProvider provider) {
        if (actor.getProviderId().equals(provider.getId())) return;
        Long accountId = actor.getType() == User.Type.USER ? accountId(actor) : null;
        actor.setProviderId(Objects.requireNonNull(provider.getId()));
        actor.setHtmlUrl(provider.getServerUrl() + "/" + actor.getLogin());
        userRepository.saveAndFlush(actor);
        if (accountId != null) {
            // everyMemberOn may have linked the account to another user on this provider already.
            jdbc.update(
                    "UPDATE identity SET disabled_at = now() WHERE account_id = ? AND provider_id = ? AND provider_team_id = ''"
                            + " AND disabled_at IS NULL",
                    accountId,
                    provider.getId());
            var identity = new Identity();
            identity.setAccount(accountRepository.findById(accountId).orElseThrow());
            identity.setProviderId(Objects.requireNonNull(provider.getId()));
            identity.setProviderUserKey(actor.getNativeId().toString());
            identity.setLinkedVia(Identity.LinkedVia.ROSTER);
            publicIdentities.saveAndFlush(identity);
        }
    }

    private void retireScmSources() {
        var sources = connections.findByWorkspaceId(workspace.getId()).stream()
                .filter(source -> IntegrationKind.GITHUB.equals(source.getKind())
                        || IntegrationKind.GITLAB.equals(source.getKind()))
                .filter(source -> source.getState() == ConnectionState.ACTIVE)
                .toList();
        for (var source : sources) {
            // The request fixture must not simulate a fresh listing for a retired connection.
            repositoryToMonitorRepository.deleteAll(
                    repositoryToMonitorRepository.findByWorkspaceIdAndConnectionId(workspace.getId(), source.getId()));
            ConnectionFixtures.reachState(source, ConnectionState.DISCONNECTED);
        }
        connections.saveAllAndFlush(sources);
    }

    private void connectGitHub() {
        Connection connection = connections.saveAndFlush(
                new Connection(workspace.getId(), IntegrationKind.GITHUB, new GitHubAppConfig(9301L, null)));
        ConnectionFixtures.connect(connectionLifecycle, connection);
    }

    private Repository repository(String nameWithOwner, boolean monitor) {
        return repository(nameWithOwner, monitor, ensureGitHubProvider());
    }

    private Repository repository(String nameWithOwner, boolean monitor, IdentityProvider provider) {
        Repository repository = new Repository();
        repository.setNativeId(nativeIds.incrementAndGet());
        repository.setProviderId(Objects.requireNonNull(provider.getId()));
        repository.setName(nameWithOwner.substring(nameWithOwner.indexOf('/') + 1));
        repository.setNameWithOwner(nameWithOwner);
        repository.setHtmlUrl(provider.getServerUrl() + "/" + nameWithOwner);
        repository.setVisibility(Repository.Visibility.PRIVATE);
        repository.setPrivate(true);
        repository.setDefaultBranch("main");
        repository = repositoryRepository.saveAndFlush(repository);
        if (provider.getType() == IdentityProviderType.GITLAB)
            WorkspaceTestFixtures.enabledGitLabFeatures(jdbc, Objects.requireNonNull(repository.getId()));
        if (monitor) {
            RepositoryToMonitor monitorRow = new RepositoryToMonitor();
            monitorRow.setNativeId(repository.getNativeId());
            monitorRow.setWorkspaceId(workspace.getId());
            WorkspaceTestFixtures.bindMonitor(monitorRow, WorkspaceTestFixtures.sourceId(workspace.getId()));
            monitorRow.setNameWithOwner(nameWithOwner);
            repositoryToMonitorRepository.save(monitorRow);
        }
        return repository;
    }

    private PullRequest pullRequest(User author, Repository repository, Function<PullRequest, PullRequest> shape) {
        long nativeId = nativeIds.incrementAndGet();
        PullRequest work = new PullRequest();
        work.setNativeId(nativeId);
        work.setProviderId(repository.getProviderId());
        work.setNumber((int) (nativeId % 100_000));
        work.setTitle("Pull request " + nativeId);
        work.setState(Issue.State.OPEN);
        work.setHtmlUrl(repository.getHtmlUrl() + "/pull/" + work.getNumber());
        work.setRepository(repository);
        work.setAuthor(author);
        work.setCreatedAt(DAY);
        work.setUpdatedAt(DAY);
        // Shaped once stored: a reviewer request is keyed by the pull request's id.
        return pullRequestRepository.save(shape.apply(pullRequestRepository.save(work)));
    }

    private PullRequestReview review(PullRequest pullRequest, User author, PullRequestReview.State state) {
        return review(pullRequest, author, state, DAY);
    }

    private PullRequestReview review(
            PullRequest pullRequest, User author, PullRequestReview.State state, Instant submittedAt) {
        actorOnProvider(
                author,
                gitProviderRepository.findById(pullRequest.getProviderId()).orElseThrow());
        PullRequestReview review = new PullRequestReview();
        review.setNativeId(nativeIds.incrementAndGet());
        review.setProviderId(pullRequest.getProviderId());
        review.setState(state);
        review.setPullRequest(pullRequest);
        review.setAuthor(author);
        review.setSubmittedAt(submittedAt);
        review.setHtmlUrl(pullRequest.getHtmlUrl() + "#review-" + review.getNativeId());
        return reviewRepository.save(review);
    }

    private long inlineComment(PullRequest pull, PullRequestReview review, User actor) {
        reviewRepository.flush();
        long thread = Objects.requireNonNull(
                jdbc.queryForObject("""
                INSERT INTO pull_request_review_thread(native_id, provider_id, pull_request_id, state)
                VALUES (?,?,?,'UNRESOLVED') RETURNING id
                """, Long.class, nativeIds.incrementAndGet(), pull.getProviderId(), pull.getId()));
        return Objects.requireNonNull(jdbc.queryForObject(
                """
                INSERT INTO pull_request_review_comment(native_id,provider_id,pull_request_id,review_id,thread_id,
                    author_id,created_at,line,original_line,path,body,html_url)
                VALUES (?,?,?,?,?,?,now(),1,1,'file.java','Comment','https://example.com/comment') RETURNING id
                """,
                Long.class,
                nativeIds.incrementAndGet(),
                pull.getProviderId(),
                pull.getId(),
                review.getId(),
                thread,
                actor.getId()));
    }

    private IssueComment comment(Issue on, User author) {
        IssueComment comment = new IssueComment();
        comment.setNativeId(nativeIds.incrementAndGet());
        comment.setProviderId(Objects.requireNonNull(ensureGitHubProvider().getId()));
        comment.setBody("A comment");
        comment.setHtmlUrl(on.getHtmlUrl() + "#issuecomment-" + comment.getNativeId());
        comment.setAuthor(author);
        comment.setIssue(on);
        return issueCommentRepository.save(comment);
    }

    private Issue issue(Repository repository, Issue.State state, User assignee) {
        long nativeId = nativeIds.incrementAndGet();
        Issue issue = new Issue();
        issue.setNativeId(nativeId);
        issue.setProviderId(Objects.requireNonNull(ensureGitHubProvider().getId()));
        issue.setNumber((int) (nativeId % 100_000));
        issue.setTitle("Issue " + nativeId);
        issue.setState(state);
        issue.setHtmlUrl(repository.getHtmlUrl() + "/issues/" + issue.getNumber());
        issue.setRepository(repository);
        issue.setAuthor(zoe);
        issue.setCreatedAt(DAY);
        issue.setUpdatedAt(DAY);
        issue.getAssignees().add(assignee);
        return issueRepository.save(issue);
    }

    private List<String> repositoryKeys() {
        return sources(uri -> uri).stream()
                .flatMap(source -> source.people().repositories().stream())
                .map(repository -> repository.key())
                .toList();
    }

    /** The kinds that an earlier release stored and Activity never shows. */
    static List<ActivityEventType> kindsNotShown() {
        var shown = ActivityKind.storedEventTypes();
        return Arrays.stream(ActivityEventType.values())
                .filter(type -> !shown.contains(type.name()))
                .toList();
    }

    private void recordEachKindNotShown(User actor, Instant at, Repository repository) {
        for (var type : kindsNotShown()) {
            record(actor, type, ActivityTargetType.PULL_REQUEST, -180L, at, repository);
        }
    }

    private void openedOn(long connection, Repository project, PullRequest work, User actor, Instant at) {
        jdbc.update(
                """
                INSERT INTO activity_event(id,workspace_id,connection_id,event_key,event_type,occurred_at,
                    actor_id,repository_id,target_type,target_id,ingested_at)
                VALUES (gen_random_uuid(),?,?,?,'PULL_REQUEST_OPENED',CAST(? AS timestamptz),?,?,'pull_request',?,now())
                """,
                workspace.getId(),
                connection,
                "opened-" + work.getId(),
                at.toString(),
                actor.getId(),
                project.getId(),
                work.getId());
    }

    private UUID record(User actor, ActivityEventType type, ActivityTargetType target, long targetId, Instant at) {
        return record(actor, type, target, targetId, at, monitored);
    }

    private UUID record(
            User actor,
            ActivityEventType type,
            ActivityTargetType target,
            long targetId,
            Instant at,
            @Nullable Repository repository) {
        UUID id = UUID.randomUUID();
        activityEventRepository.insertIfAbsent(
                id,
                "activity-" + id,
                type.name(),
                at,
                actor.getId(),
                workspace.getId(),
                repository == null ? null : repository.getId(),
                target.getValue(),
                targetId);
        return id;
    }
}
