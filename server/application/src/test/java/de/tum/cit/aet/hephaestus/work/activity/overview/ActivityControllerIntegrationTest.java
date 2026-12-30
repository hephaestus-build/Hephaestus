package de.tum.cit.aet.hephaestus.work.activity.overview;

import static de.tum.cit.aet.hephaestus.testconfig.RepositoryObservationTestFixtures.confirm;
import static de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures.WITH_CURRENT_ACCESS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.assertj.core.api.SoftAssertions.assertSoftly;

import de.tum.cit.aet.hephaestus.accounts.auth.AccountPurger;
import de.tum.cit.aet.hephaestus.accounts.auth.AccountService;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.provider.LoginProvider;
import de.tum.cit.aet.hephaestus.accounts.auth.provider.LoginProviderService;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountPublicActivity;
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
import de.tum.cit.aet.hephaestus.agentruns.spi.HistoryCustody;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLifecycle;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.provider.github.connection.GitHubAppConfig;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.connection.GitLabConfig;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.time.TimeRange;
import de.tum.cit.aet.hephaestus.platform.web.CursorPageDTO;
import de.tum.cit.aet.hephaestus.practices.version.DefinitionTestFixtures;
import de.tum.cit.aet.hephaestus.practices.version.PracticeVersionService;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.testconfig.MockSecurityContextUtils;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.QueryPlans;
import de.tum.cit.aet.hephaestus.testconfig.SqlReadMeasurement;
import de.tum.cit.aet.hephaestus.testconfig.TestAuthUtils;
import de.tum.cit.aet.hephaestus.testconfig.TestUserFactory;
import de.tum.cit.aet.hephaestus.testconfig.WithMentorUser;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.activity.ActivityAutomation;
import de.tum.cit.aet.hephaestus.work.activity.ActivityAutomationRepository;
import de.tum.cit.aet.hephaestus.work.activity.ActivityEventRepository;
import de.tum.cit.aet.hephaestus.work.activity.ActivityEventType;
import de.tum.cit.aet.hephaestus.work.activity.ActivityTargetType;
import de.tum.cit.aet.hephaestus.work.activity.EveryActivityEvent;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.ActivityActionDTO;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.ActivityActionSeriesDTO.ActivityActionBucketDTO;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.ActivityContributorKind;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.ActivityCoverageDTO;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.ActivityFacetsDTO;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.ActivityLastWorkDTO;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.ActivityPeopleDTO;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.ActivityPersonDTO;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.ActivityPersonDetailDTO;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.ActivityWorkDTO;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.ActivityWorkListDTO;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.OpenWorkDTO;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.PublicActivityDTO;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.PublicActivityPersonDetailDTO;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.PublicActivityWorkDTO;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.ReviewerDTO;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.ReviewerDTO.ReviewerState;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.SourceActivityDTO;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.WorkItemDTO;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.item.ItemRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.common.AuthorAssociation;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.Issue;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.IssueRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.issuecomment.IssueComment;
import de.tum.cit.aet.hephaestus.work.scm.domain.issuecomment.IssueCommentRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmVersion;
import de.tum.cit.aet.hephaestus.work.scm.domain.label.Label;
import de.tum.cit.aet.hephaestus.work.scm.domain.label.LabelRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.Organization;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.OrganizationRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.CheckState;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequestRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.RequestedReviewer.ReviewState;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreview.PullRequestReview;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreview.PullRequestReviewRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryObservationStore;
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
import de.tum.cit.aet.hephaestus.work.scm.gitlab.common.graphql.GitLabProjectResponse;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.repository.GitLabProjectProcessor;
import de.tum.cit.aet.hephaestus.work.scm.workspace.settings.WorkspaceTeamSettingsService;
import de.tum.cit.aet.hephaestus.work.spi.ItemRegistration;
import de.tum.cit.aet.hephaestus.work.spi.SourceActivityReader;
import de.tum.cit.aet.hephaestus.work.spi.SyncTargetProvider;
import de.tum.cit.aet.hephaestus.work.workspace.RepositoryToMonitor;
import de.tum.cit.aet.hephaestus.work.workspace.RepositoryToMonitorRepository;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.spi.ReviewAudience;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.stream.IntStream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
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

    private static final ParameterizedTypeReference<CursorPageDTO<ActivityWorkDTO>> WORK_PAGE =
            new ParameterizedTypeReference<>() {};
    private static final ParameterizedTypeReference<CursorPageDTO<PublicActivityWorkDTO>> PUBLIC_WORK_PAGE =
            new ParameterizedTypeReference<>() {};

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
    private RepositoryObservationStore observations;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private ConnectionLifecycle connectionLifecycle;

    @Autowired
    private IdentityRepository publicIdentities;

    @Autowired
    private AccountPublicActivity publicationChoice;

    @Autowired
    private AccountService accountService;

    @Autowired
    private LoginProviderService loginProviders;

    @Autowired
    private AccountPurger accountPurger;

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
    private LabelRepository labelRepository;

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
    private ActivityService timeline;

    @Autowired
    private ActivityTeamAccess activityTeams;

    @Autowired
    private SqlReadMeasurement reads;

    @Autowired
    private QueryPlans plans;

    @Autowired
    private OpenWorkService openWorkService;

    @Autowired
    private ActivityAutomationService automationService;

    @Autowired
    private PublicActivityObjectionService publicObjections;

    @Autowired
    private SyncTargetProvider syncTargets;

    @Autowired
    private GitLabProjectProcessor gitLabProjects;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private List<PersonDataCatalog> personDataCatalogs;

    @Nested
    class PublicActivity {
        @BeforeEach
        void publish() {
            workspace.setPublicActivityEnabled(true);
            // Most fixtures have no account; the tests of the default turn this off again.
            workspace.setPublicActivityContributorsWithoutAccount(true);
            workspaceRepository.save(workspace);
            monitored.setVisibility(Repository.Visibility.PUBLIC);
            monitored.setPrivate(false);
            repositoryRepository.save(monitored);
            jdbc.update(
                    "UPDATE repository_to_monitor SET repository_visibility_confirmed_at=now(), public_observation_at=now(), "
                            + WITH_CURRENT_ACCESS + " WHERE workspace_id=?",
                    workspace.getId());
            jdbc.update("INSERT INTO public_activity_policy (id, allowed, version) VALUES (1,true,0)"
                    + " ON CONFLICT (id) DO UPDATE SET allowed=true");
            // A member is hidden until they answer: Ada and Zoe chose to show.
            publicationChoice.setVisible(accountId(ada), true);
            publicationChoice.setVisible(accountId(zoe), true);
        }

        @Test
        void shouldShowOnlyTheMemberWhoAnsweredShowOnEveryPublicSurface() {
            var shown = userRepository
                    .findByLoginAndProviderId(
                            "mentor",
                            Objects.requireNonNull(ensureGitHubProvider().getId()))
                    .orElseThrow();
            var hidden = persistUser("testuser");
            ensureMembership(workspace, hidden, WorkspaceRole.MEMBER);
            var unanswered = member("public-unanswered", "Una");
            answerNotice(TestAuthUtils.withCurrentUser(), true);
            answerNotice(headers -> headers.setBearerAuth("testuser"), false);
            for (User person : List.of(shown, hidden)) {
                var pull = pullRequest(person, monitored, work -> work);
                record(
                        person,
                        ActivityEventType.PULL_REQUEST_OPENED,
                        ActivityTargetType.PULL_REQUEST,
                        pull.getId(),
                        DAY);
            }
            var unansweredPull = pullRequest(unanswered, monitored, work -> work);
            record(
                    unanswered,
                    ActivityEventType.PULL_REQUEST_OPENED,
                    ActivityTargetType.PULL_REQUEST,
                    unansweredPull.getId(),
                    DAY);
            var approval = review(unansweredPull, shown, PullRequestReview.State.APPROVED);
            record(shown, ActivityEventType.REVIEW_APPROVED, ActivityTargetType.REVIEW, approval.getId(), DAY);

            var page = page();
            assertThat(page.people())
                    .extracting(p -> p.login())
                    .contains(shown.getLogin())
                    .doesNotContain(hidden.getLogin(), unanswered.getLogin());
            assertThat(page.highlights().firstContributors()).doesNotContain(hidden.getLogin(), unanswered.getLogin());
            // The review stays the reviewer's work, and its author counts as helped whatever their choice: the
            // provider shows who wrote the pull request, and a count that skipped them would tell their choice.
            var shownDetail = person(shown);
            assertThat(shownDetail.person().login()).isEqualTo(shown.getLogin());
            assertThat(shownDetail.counts().pullRequestsReviewed()).isEqualTo(1);
            assertThat(shownDetail.counts().peopleHelped()).isEqualTo(1);
            assertThat(personWork(shown, uri -> uri).content()).isNotEmpty();
            for (User person : List.of(hidden, unanswered)) {
                for (String suffix : List.of("", "/work")) {
                    personRead(person, suffix, uri -> uri).isNotFound().expectBody(Void.class);
                }
            }
        }

        @Test
        void shouldHideAnUnclaimedRosterMemberUntilTheyAnswerAndShowThemAgainAfterTheyLeave() {
            var roster = member("public-roster", "Roster");
            long accountId = accountId(roster);
            assertThat(accountRepository.findById(accountId).orElseThrow().getStatus())
                    .isEqualTo(Account.Status.UNCLAIMED);
            record(roster, ActivityEventType.ISSUE_CREATED, ActivityTargetType.ISSUE, -1, DAY);
            assertThat(page().people()).extracting(p -> p.login()).doesNotContain(roster.getLogin());
            var membership = workspaceMembershipRepository
                    .findByWorkspace_IdAndId_AccountId(workspace.getId(), accountId)
                    .orElseThrow();
            membership.setLeftAt(membership.getJoinedAt());
            workspaceMembershipRepository.save(membership);
            // A former member nobody asks is an outside contributor again, as before they joined.
            assertThat(page().people()).extracting(p -> p.login()).contains(roster.getLogin());
        }

        @Test
        void shouldRespectAnUnansweredMembershipInAnotherWorkspaceAndTheLocalVisibilityChoice() {
            var contributor = persistUser("other-roster");
            record(contributor, ActivityEventType.ISSUE_CREATED, ActivityTargetType.ISSUE, -1, DAY);
            assertThat(page().people()).extracting(person -> person.login()).containsExactly(contributor.getLogin());
            var other = createWorkspace(
                    "second-roster", "Other", "other-roster-org", AccountType.ORG, persistUser("second-owner"));
            var member = ensureMembership(other, contributor, WorkspaceRole.MEMBER);
            assertThat(page().people()).extracting(person -> person.login()).doesNotContain(contributor.getLogin());
            member.setLeftAt(member.getJoinedAt());
            workspaceMembershipRepository.saveAndFlush(member);
            assertThat(page().people()).extracting(person -> person.login()).containsExactly(contributor.getLogin());
            publicObjections.hide(workspace.getId(), contributor.getId(), true);
            assertThat(page().people()).isEmpty();
            assertThat(publicObjections.hiddenContributors(workspace.getId()))
                    .extracting(person -> person.login())
                    .containsExactly(contributor.getLogin());
            assertThat(publicObjections.hiddenContributors(other.getId())).isEmpty();
            publicObjections.hide(workspace.getId(), contributor.getId(), false);
            assertThat(page().people()).extracting(person -> person.login()).containsExactly(contributor.getLogin());
        }

        private void answerNotice(Consumer<HttpHeaders> caller, boolean visible) {
            webTestClient
                    .put()
                    .uri("/user/public-activity/workspaces/{slug}/onboarding", workspace.getWorkspaceSlug())
                    .headers(caller)
                    .bodyValue(Map.of("visible", visible))
                    .exchange()
                    .expectStatus()
                    .isOk()
                    .expectBody()
                    .jsonPath("$.seen")
                    .isEqualTo(true)
                    .jsonPath("$.visible")
                    .isEqualTo(visible);
        }

        @Test
        void shouldExcludeUnconfirmedExpiredAndUnavailableRepositoriesAndRestoreAfterSync() {
            record(ada, ActivityEventType.ISSUE_CREATED, ActivityTargetType.ISSUE, -1, DAY);
            assertThat(page().people()).extracting(p -> p.login()).containsExactly(ada.getLogin());
            for (String state : List.of(
                    "repository_visibility_confirmed_at=NULL, public_observation_at=NULL",
                    "repository_synced_at=now(), repository_visibility_confirmed_at=now()-interval '49 hours', public_observation_at=now()-interval '49 hours'",
                    "repository_visibility_confirmed_at=now()+interval '1 hour', public_observation_at=now()+interval '1 hour'",
                    "unavailable_since=now()")) {
                jdbc.update("UPDATE repository_to_monitor SET " + state + " WHERE workspace_id=?", workspace.getId());
                var excluded = page();
                assertThat(excluded.people()).isEmpty();
                assertThat(excluded.repositories()).isEmpty();
                assertThat(excluded.highlights().firstContributors()).isEmpty();
                assertThat(excluded.coverage().totalRepositories()).isZero();
                assertThat(excluded.from()).isNotEqualTo(DAY);
                jdbc.update(
                        "UPDATE membership SET hidden=true WHERE workspace_id=? AND account_id=(SELECT i.account_id"
                                + " FROM identity i JOIN \"user\" u ON u.provider_id=i.provider_id AND"
                                + " u.native_id::text=i.provider_user_key WHERE u.id=? AND i.provider_team_id='')",
                        workspace.getId(),
                        ada.getId());
                jdbc.update(
                        "UPDATE membership SET hidden=false WHERE workspace_id=? AND account_id=(SELECT i.account_id"
                                + " FROM identity i JOIN \"user\" u ON u.provider_id=i.provider_id AND"
                                + " u.native_id::text=i.provider_user_key WHERE u.id=? AND i.provider_team_id='')",
                        workspace.getId(),
                        ada.getId());
                jdbc.update(
                        "UPDATE repository_to_monitor SET repository_visibility_confirmed_at=now(), public_observation_at=now(),"
                                + " unavailable_since=NULL WHERE workspace_id=?",
                        workspace.getId());
                assertThat(page().people()).extracting(p -> p.login()).containsExactly(ada.getLogin());
                assertThat(page().coverage().totalRepositories()).isEqualTo(1);
            }
        }

        @Test
        void shouldStopPublicationAtOnceWhenTheSyncProviderRecordsAccessLoss() {
            record(ada, ActivityEventType.ISSUE_CREATED, ActivityTargetType.ISSUE, -1, DAY);
            var monitor = repositoryToMonitorRepository
                    .findByWorkspaceIdAndConnectionIdAndNameWithOwnerIgnoreCase(
                            workspace.getId(),
                            WorkspaceTestFixtures.sourceId(workspace.getId()),
                            monitored.getNameWithOwner())
                    .orElseThrow();
            assertThat(page().people()).hasSize(1);
            syncTargets.recordRepositoryLoss(syncTargets.beginReadersProof(
                    workspace.getId(), monitor.getId(), monitored.getNativeId(), monitored.getProviderId()));
            assertThat(page().people()).isEmpty();
            assertThat(page().repositories()).isEmpty();
            jdbc.update(
                    "UPDATE repository_to_monitor SET repository_visibility_confirmed_at=now()-interval '49 hours', public_observation_at=now()-interval '49 hours'"
                            + " WHERE id=?",
                    monitor.getId());
            confirm(
                    observations,
                    syncTargets.beginReadersProof(
                            workspace.getId(), monitor.getId(), monitor.getNativeId(), monitored.getProviderId()),
                    true);
            assertThat(page().people()).extracting(p -> p.login()).containsExactly(ada.getLogin());
        }

        @Test
        void shouldKeepGitLabActivityClosedAfterADelayedGroupListing() {
            var source = ensureGitLabProvider();
            connectPublicSource(source);
            actorOnProvider(ada, source);
            record(ada, ActivityEventType.ISSUE_CREATED, ActivityTargetType.ISSUE, -1, DAY);
            assertThat(page().people()).extracting(p -> p.login()).containsExactly(ada.getLogin());

            var monitor = repositoryToMonitorRepository
                    .findByWorkspaceIdAndConnectionIdAndNameWithOwnerIgnoreCase(
                            workspace.getId(),
                            WorkspaceTestFixtures.sourceId(workspace.getId()),
                            monitored.getNameWithOwner())
                    .orElseThrow();
            long providerId = Objects.requireNonNull(source.getId());
            var older = syncTargets
                    .beginRepositoryReads(
                            workspace.getId(), providerId, WorkspaceTestFixtures.sourceId(workspace.getId()))
                    .forRepository(monitor.getNativeId());
            var newer = syncTargets.beginReadersProof(
                    workspace.getId(), monitor.getId(), monitor.getNativeId(), providerId);
            gitLabProjects.processGraphQlResponse(gitLabProject("private"), null, providerId, newer);
            assertThat(page().people()).isEmpty();

            var rejected = gitLabProjects.processGraphQlResponse(gitLabProject("public"), null, providerId, older);

            var result = page();
            assertThat(result.people()).isEmpty();
            assertThat(result.repositories()).isEmpty();
            assertThat(repositoryRepository
                            .findById(monitored.getId())
                            .orElseThrow()
                            .getVisibility())
                    .isEqualTo(Repository.Visibility.PRIVATE);
            assertThat(Objects.requireNonNull(rejected).applied()).isFalse();
        }

        @Test
        void shouldRefuseAnotherWorkspacesPublicAnswerAfterAnIdenticalPrivateRefresh() {
            var provider = ensureGitLabProvider();
            connectPublicSource(provider);
            actorOnProvider(ada, provider);
            record(ada, ActivityEventType.ISSUE_CREATED, ActivityTargetType.ISSUE, -1, DAY);
            assertThat(page().people()).extracting(p -> p.login()).containsExactly(ada.getLogin());

            var observer = createWorkspace(
                    "private-observer", "Private observer", "observer-group", AccountType.ORG, persistUser("observer"));
            connectActivitySource(observer, provider);
            var observerMonitor = new RepositoryToMonitor();
            observerMonitor.setWorkspaceId(observer.getId());
            WorkspaceTestFixtures.bindMonitor(observerMonitor, WorkspaceTestFixtures.sourceId(observer.getId()));
            observerMonitor.setNameWithOwner(monitored.getNameWithOwner());
            observerMonitor.setNativeId(monitored.getNativeId());
            long monitorId =
                    repositoryToMonitorRepository.saveAndFlush(observerMonitor).getId();
            long providerId = Objects.requireNonNull(provider.getId());

            var privateAnswer = gitLabProject("private");
            gitLabProjects.processGraphQlResponse(
                    privateAnswer,
                    null,
                    providerId,
                    syncTargets.beginReadersProof(observer.getId(), monitorId, monitored.getNativeId(), providerId));
            assertThat(page().people()).isEmpty();

            var delayed = syncTargets
                    .beginRepositoryReads(
                            workspace.getId(), providerId, WorkspaceTestFixtures.sourceId(workspace.getId()))
                    .forRepository(monitored.getNativeId());
            var newer = syncTargets.beginReadersProof(observer.getId(), monitorId, monitored.getNativeId(), providerId);
            assertThat(gitLabProjects.processGraphQlResponse(privateAnswer, null, providerId, newer))
                    .isNotNull();
            var rejected = gitLabProjects.processGraphQlResponse(gitLabProject("public"), null, providerId, delayed);

            assertThat(page().people()).isEmpty();
            assertThat(repositoryRepository
                            .findById(monitored.getId())
                            .orElseThrow()
                            .getVisibility())
                    .isEqualTo(Repository.Visibility.PRIVATE);
            assertThat(Objects.requireNonNull(rejected).applied()).isFalse();
        }

        @Test
        void shouldKeepAClosedAfterAnotherWorkspaceConfirmsTheGitLabProjectIsPublic() {
            var source = ensureGitLabProvider();
            connectPublicSource(source);
            actorOnProvider(ada, source);
            record(ada, ActivityEventType.ISSUE_CREATED, ActivityTargetType.ISSUE, -1, DAY);
            assertThat(page().people()).extracting(p -> p.login()).containsExactly(ada.getLogin());

            Workspace b = createWorkspace("gitlab-b", "GitLab B", "gitlab-b", AccountType.ORG, persistUser("owner-b"));
            connectActivitySource(b, source);
            var otherMonitor = new RepositoryToMonitor();
            otherMonitor.setWorkspaceId(b.getId());
            WorkspaceTestFixtures.bindMonitor(otherMonitor, WorkspaceTestFixtures.sourceId(b.getId()));
            otherMonitor.setNameWithOwner(monitored.getNameWithOwner());
            otherMonitor.setNativeId(monitored.getNativeId());
            long otherId =
                    repositoryToMonitorRepository.saveAndFlush(otherMonitor).getId();
            long providerId = Objects.requireNonNull(source.getId());
            long nativeId = monitored.getNativeId();
            var a = syncTargets
                    .beginRepositoryReads(
                            workspace.getId(), providerId, WorkspaceTestFixtures.sourceId(workspace.getId()))
                    .forRepository(nativeId);
            gitLabProjects.processGraphQlResponse(gitLabProject("private"), null, providerId, a);

            var freshB = syncTargets.beginReadersProof(b.getId(), otherId, nativeId, providerId);
            gitLabProjects.processGraphQlResponse(gitLabProject("public"), null, providerId, freshB);

            assertThat(repositoryRepository
                            .findById(monitored.getId())
                            .orElseThrow()
                            .isPublicOnProvider())
                    .isTrue();
            assertThat(repositoryToMonitorRepository
                            .findById(otherId)
                            .orElseThrow()
                            .getRepositoryVisibilityConfirmedAt())
                    .isEqualTo(freshB.requestedAt());
            assertThat(page().people()).isEmpty();
            assertThat(page().repositories()).isEmpty();
        }

        @ParameterizedTest
        @ValueSource(booleans = {false, true})
        void shouldCloseSharedGitLabActivityOnlyWhenThePublicCheckConfirmsTheLoss(boolean newerPublicRead) {
            var source = ensureGitLabProvider();
            long providerId = Objects.requireNonNull(source.getId());
            long nativeId = monitored.getNativeId();
            connectPublicSource(source);
            actorOnProvider(ada, source);
            record(ada, ActivityEventType.ISSUE_CREATED, ActivityTargetType.ISSUE, -1, DAY);
            assertThat(page().people()).extracting(p -> p.login()).containsExactly(ada.getLogin());

            Workspace receiving = workspace;
            workspace = createWorkspace(
                    "gitlab-observer", "Observer", "observer-group", AccountType.ORG, persistUser("observer-owner"));
            ensureMembership(workspace, ada, WorkspaceRole.MEMBER);
            long otherId = connectPublicSource(source);
            publish();
            record(ada, ActivityEventType.ISSUE_CREATED, ActivityTargetType.ISSUE, -2, DAY);
            assertThat(page().people()).extracting(p -> p.login()).containsExactly(ada.getLogin());
            var delayed = syncTargets.beginReadersProof(workspace.getId(), otherId, nativeId, providerId);

            var foreign = repository("other-instance/widgets", false);
            foreign.setProviderId(Objects.requireNonNull(gitProviderRepository
                    .findByTypeAndServerUrl(IdentityProviderType.GITLAB, "https://gitlab.lrz.de")
                    .orElseGet(() -> gitProviderRepository.save(
                            new IdentityProvider(IdentityProviderType.GITLAB, "https://gitlab.lrz.de")))
                    .getId()));
            foreign.setNativeId(nativeId);
            foreign.setVisibility(Repository.Visibility.PUBLIC);
            foreign.setPrivate(false);
            repositoryRepository.saveAndFlush(foreign);
            var foreignWorkspace = createWorkspace(
                    "gitlab-elsewhere", "Elsewhere", "other-instance", AccountType.ORG, persistUser("other-owner"));
            connectActivitySource(
                    foreignWorkspace,
                    gitProviderRepository.findById(foreign.getProviderId()).orElseThrow());
            long foreignMonitor = repositoryToMonitorRepository
                    .saveAndFlush(WorkspaceTestFixtures.repositoryMonitor(
                            foreignWorkspace, foreign.getNameWithOwner(), nativeId))
                    .getId();
            long foreignProvider = foreign.getProviderId();
            confirm(
                    observations,
                    syncTargets.beginReadersProof(foreignWorkspace.getId(), foreignMonitor, nativeId, foreignProvider),
                    true);

            Instant checkedAt = observations.databaseTime();
            if (newerPublicRead) {
                confirm(
                        observations,
                        syncTargets.beginReadersProof(workspace.getId(), otherId, nativeId, providerId),
                        true);
            }
            transactions.executeWithoutResult(
                    status -> observations.restrictPublicAccess(providerId, monitored.getId(), checkedAt));

            assertThat(page().people()).hasSize(newerPublicRead ? 1 : 0);
            if (!newerPublicRead) {
                var response =
                        gitLabProjects.processGraphQlResponse(gitLabProject("public"), null, providerId, delayed);
                assertThat(Objects.requireNonNull(response).applied()).isFalse();
                assertThat(page().people()).isEmpty();
            }
            assertThat(repositoryRepository
                            .findById(foreign.getId())
                            .orElseThrow()
                            .isPublicOnProvider())
                    .isTrue();
            assertThat(repositoryToMonitorRepository
                            .findById(foreignMonitor)
                            .orElseThrow()
                            .getPublicObservationAt())
                    .isNotNull();
            workspace = receiving;
            assertThat(page().people()).hasSize(newerPublicRead ? 1 : 0);
        }

        private GitLabProjectResponse gitLabProject(String visibility) {
            return new GitLabProjectResponse(
                    "gid://gitlab/Project/" + monitored.getNativeId(),
                    monitored.getNameWithOwner(),
                    monitored.getName(),
                    monitored.getHtmlUrl(),
                    null,
                    visibility,
                    false,
                    null,
                    null,
                    null,
                    null);
        }

        @Test
        void shouldPublishOnlyEventsOfTheImportWithCurrentPublicProof() {
            long published = WorkspaceTestFixtures.sourceId(workspace.getId());
            var connection =
                    new Connection(workspace.getId(), IntegrationKind.GITHUB, new GitHubAppConfig(9399L, null));
            ConnectionFixtures.reachState(connection, ConnectionState.ACTIVE);
            long unconfirmed = connections.saveAndFlush(connection).getId();
            repositoryToMonitorRepository.saveAndFlush(WorkspaceTestFixtures.repositoryMonitor(
                    workspace, unconfirmed, monitored.getNameWithOwner(), monitored.getNativeId()));
            var visible = pullRequest(ada, monitored, work -> work);
            openedOn(published, monitored, visible, ada, DAY);
            openedOn(unconfirmed, monitored, pullRequest(ada, monitored, work -> work), ada, DAY.minusSeconds(1));
            openedOn(unconfirmed, monitored, pullRequest(zoe, monitored, work -> work), zoe, DAY.plusSeconds(1));

            var key = publishedSource();
            var result = page(uri -> uri.queryParam("repo", "source:" + key));
            assertThat(result.coverage().totalRepositories()).isOne();
            assertThat(result.people()).singleElement().satisfies(person -> {
                assertThat(person.login()).isEqualTo(ada.getLogin());
                assertThat(person.counts().contributions()).isOne();
                assertThat(person.firstContributionAt()).isEqualTo(DAY);
                assertThat(person.reference())
                        .isInstanceOfSatisfying(
                                ProviderReference.Visible.class,
                                reference -> assertThat(reference.origin().sourceKey())
                                        .isEqualTo(key));
            });
            assertThat(personWork(ada, uri -> uri).content())
                    .extracting(PublicActivityWorkDTO::id)
                    .containsExactly("work:" + visible.getId());
            personRead(zoe, "", uri -> uri).isNotFound().expectBody(Void.class);

            jdbc.update(
                    "UPDATE repository_to_monitor SET repository_visibility_confirmed_at=now(), public_observation_at=now(), "
                            + WITH_CURRENT_ACCESS + " WHERE workspace_id=? AND connection_id=?",
                    workspace.getId(),
                    unconfirmed);
            var combined = page();
            assertThat(combined.people())
                    .extracting(person -> person.login())
                    .containsExactlyInAnyOrder(ada.getLogin(), ada.getLogin(), zoe.getLogin());
            assertThat(combined.people())
                    .allSatisfy(person ->
                            assertThat(person.counts().contributions()).isOne());
            assertThat(combined.highlights().firstContributors()).isEmpty();
            personRead(ada, "", uri -> uri).isNotFound();
            personRead(ada, "/work", uri -> uri).isNotFound();
            var keys = combined.repositories().stream()
                    .map(repository -> ((ProviderReference.Visible) repository.reference())
                            .origin()
                            .sourceKey())
                    .toList();
            assertThat(keys).hasSize(2).doesNotHaveDuplicates().contains(key);
            var peer = keys.stream()
                    .filter(candidate -> !candidate.equals(key))
                    .findFirst()
                    .orElseThrow();
            assertThat(page(uri -> uri.queryParam("repo", "source:" + peer)).people())
                    .extracting(person -> person.login())
                    .containsExactlyInAnyOrder(ada.getLogin(), zoe.getLogin());
            assertThat(page(uri -> uri.queryParam("repo", "source:" + key)).people())
                    .extracting(person -> person.login())
                    .containsExactly(ada.getLogin());
        }

        private String publishedSource() {
            return ((ProviderReference.Visible) page().repositories().getFirst().reference())
                    .origin()
                    .sourceKey();
        }

        @Test
        void shouldNarrowThePublicPageToTheNamedRepositoriesAndRefuseAnUnknownOne() {
            var other = repository("activity-org/gadgets", true);
            other.setVisibility(Repository.Visibility.PUBLIC);
            other.setPrivate(false);
            repositoryRepository.save(other);
            jdbc.update(
                    "UPDATE repository_to_monitor SET repository_visibility_confirmed_at=now(), public_observation_at=now(), "
                            + WITH_CURRENT_ACCESS + " WHERE workspace_id=?",
                    workspace.getId());
            record(ada, ActivityEventType.ISSUE_CREATED, ActivityTargetType.ISSUE, -1, DAY);
            record(zoe, ActivityEventType.ISSUE_CREATED, ActivityTargetType.ISSUE, -2, DAY, other);

            assertThat(page().people())
                    .extracting(p -> p.login())
                    .containsExactlyInAnyOrder(ada.getLogin(), zoe.getLogin());
            var narrowed = Objects.requireNonNull(webTestClient
                    .get()
                    .uri(
                            "/public/workspaces/{slug}/activity?range=all&to=" + TO + "&repo={repo}",
                            workspace.getWorkspaceSlug(),
                            other.getNameWithOwner())
                    .exchange()
                    .expectStatus()
                    .isOk()
                    .expectBody(PublicActivityDTO.class)
                    .returnResult()
                    .getResponseBody());
            assertThat(narrowed.people()).extracting(p -> p.login()).containsExactly(zoe.getLogin());
            assertThat(narrowed.repositories()).hasSize(2);
            webTestClient
                    .get()
                    .uri(
                            "/public/workspaces/{slug}/activity?repo={repo}",
                            workspace.getWorkspaceSlug(),
                            unmonitored.getNameWithOwner())
                    .exchange()
                    .expectStatus()
                    .isNotFound()
                    .expectBody(Void.class);
        }

        @Test
        void shouldReturnTheSameErrorForUnknownOffAndInactiveWorkspaces() {
            var unknown = error("unknown");
            workspace.setPublicActivityEnabled(false);
            workspaceRepository.save(workspace);
            assertThat(error(workspace.getWorkspaceSlug())).isEqualTo(unknown);
            workspace.setPublicActivityEnabled(true);
            workspace.suspend();
            workspaceRepository.save(workspace);
            assertThat(error(workspace.getWorkspaceSlug())).isEqualTo(unknown);
        }

        @Test
        void shouldIncludeOutsideHumansButNotPrivateRepositoriesCommentsAutomationOrOtherWorkspaces() {
            var outside = persistUser("public-outside");
            record(outside, ActivityEventType.ISSUE_CREATED, ActivityTargetType.ISSUE, -1, DAY);
            record(ada, ActivityEventType.COMMENT_CREATED, ActivityTargetType.ISSUE_COMMENT, -2, DAY);
            var privateRepo = repository("activity-org/private", true);
            privateRepo.setVisibility(Repository.Visibility.PRIVATE);
            privateRepo.setPrivate(true);
            repositoryRepository.save(privateRepo);
            record(zoe, ActivityEventType.PULL_REQUEST_OPENED, ActivityTargetType.PULL_REQUEST, -3, DAY, privateRepo);
            var other =
                    createWorkspace("other-public", "Other", "other-org", AccountType.ORG, persistUser("other-owner"));
            WorkspaceTestFixtures.connectGitHubApp(connections, other, 9345L);
            var sharedMonitor = new RepositoryToMonitor();
            sharedMonitor.setWorkspaceId(other.getId());
            WorkspaceTestFixtures.bindMonitor(sharedMonitor, WorkspaceTestFixtures.sourceId(other.getId()));
            sharedMonitor.setNameWithOwner(monitored.getNameWithOwner());
            sharedMonitor.setNativeId(monitored.getNativeId());
            sharedMonitor = repositoryToMonitorRepository.save(sharedMonitor);
            syncTargets.recordRepositoryLoss(syncTargets.beginReadersProof(
                    other.getId(), sharedMonitor.getId(), monitored.getNativeId(), monitored.getProviderId()));
            UUID otherEvent = UUID.randomUUID();
            activityEventRepository.insertIfAbsent(
                    otherEvent,
                    "other-" + otherEvent,
                    "ISSUE_CREATED",
                    DAY,
                    zoe.getId(),
                    other.getId(),
                    monitored.getId(),
                    "issue",
                    -10L);
            var bot = persistUser("public-bot");
            bot.setType(User.Type.BOT);
            userRepository.save(bot);
            record(bot, ActivityEventType.ISSUE_CREATED, ActivityTargetType.ISSUE, -11, DAY);
            record(ada, ActivityEventType.ISSUE_CREATED, ActivityTargetType.ISSUE, -12, DAY);
            automationService.classify(workspace.getId(), ada.getId(), true);
            var result = page();
            assertThat(result.people()).extracting(p -> p.login()).containsExactly(outside.getLogin());
            assertThat(result.people().getFirst().counts().contributions()).isEqualTo(1);
            assertThat(result.repositories()).extracting(r -> r.key()).containsExactly(monitored.getNameWithOwner());
            assertThat(result.from()).isEqualTo(DAY);
            monitored.setPrivate(true);
            repositoryRepository.save(monitored);
            assertThat(page().people()).isEmpty();
        }

        @ParameterizedTest
        @EnumSource(IdentityProviderType.class)
        void shouldPublishOnlyGitHubAndGitLabActivity(IdentityProviderType type) {
            var provider = gitProviderRepository.save(
                    new IdentityProvider(type, "https://public-" + type.name().toLowerCase(Locale.ROOT) + ".example"));
            boolean scm = type == IdentityProviderType.GITHUB || type == IdentityProviderType.GITLAB;
            if (scm) {
                connectPublicSource(provider);
                actorOnProvider(ada, provider);
            } else {
                monitored.setProviderId(Objects.requireNonNull(provider.getId()));
                repositoryRepository.save(monitored);
                ada.setProviderId(Objects.requireNonNull(provider.getId()));
                userRepository.save(ada);
            }
            var work = issue(monitored, Issue.State.OPEN, ada);
            work.setAuthor(ada);
            work.setProviderId(Objects.requireNonNull(provider.getId()));
            work.setHtmlUrl(provider.getServerUrl() + "/" + monitored.getNameWithOwner()
                    + (type == IdentityProviderType.GITLAB ? "/-/issues/" : "/issues/") + work.getNumber());
            issueRepository.save(work);
            record(ada, ActivityEventType.ISSUE_CREATED, ActivityTargetType.ISSUE, work.getId(), DAY);
            var result = page();
            assertThat(result.people()).hasSize(scm ? 1 : 0);
            assertThat(result.repositories()).hasSize(scm ? 1 : 0);
            assertThat(result.coverage().totalRepositories()).isEqualTo(scm ? 1 : 0);
            if (scm) {
                var detail = person(ada);
                assertThat(detail.person().login()).isEqualTo(ada.getLogin());
                assertThat(((ProviderReference.Visible) detail.person().reference()).id())
                        .isEqualTo(ada.getLogin());
                assertThat(detail.person().reference())
                        .isEqualTo(result.people().getFirst().reference());
                assertThat(personWork(ada, uri -> uri).content())
                        .singleElement()
                        .satisfies(entry -> {
                            var published =
                                    (ProviderReference.Visible) entry.work().reference();
                            assertThat(published.url()).isEqualTo(work.getHtmlUrl());
                            assertThat(published.id()).isEqualTo(monitored.getNameWithOwner() + "#" + work.getNumber());
                            assertThat(published.origin().sourceKey()).matches("public:[0-9a-f]{64}");
                            assertThat(published.place())
                                    .isEqualTo(((ProviderReference.Visible)
                                                    entry.work().repository().reference())
                                            .asPlace());
                            assertThat(((ProviderReference.VisiblePlace) Objects.requireNonNull(published.place()))
                                            .id())
                                    .isEqualTo(monitored.getNameWithOwner());
                            assertThat(published.title()).isEqualTo(work.getTitle());
                            assertThat(entry.actions())
                                    .containsExactly(new ActivityActionDTO(ActivityKind.ISSUE_OPENED, 1));
                        });
            }
        }

        @Test
        void shouldKeepAnObjectionAfterUnlinkAndAccountPurge() {
            TestUserFactory.ensureAccountForUser(accountRepository, publicIdentities, ada);
            var identity = publicIdentities
                    .findActiveByProviderSubject(
                            ada.getProviderId(), ada.getNativeId().toString(), null)
                    .orElseThrow();
            var account = identity.getAccount();
            long accountId = Objects.requireNonNull(account.getId());
            loginProviders.create(new LoginProviderService.Draft(
                    "unlink-gitlab",
                    LoginProvider.ProviderType.GITLAB,
                    "GitLab",
                    "https://gitlab.com",
                    "client-id",
                    "client-secret",
                    null,
                    null));
            var otherProvider = ensureGitLabProvider();
            var second = new Identity();
            second.setAccount(account);
            second.setProviderId(Objects.requireNonNull(otherProvider.getId()));
            second.setProviderUserKey(ada.getNativeId().toString());
            publicIdentities.saveAndFlush(second);
            record(ada, ActivityEventType.ISSUE_CREATED, ActivityTargetType.ISSUE, -1, DAY);
            assertThat(page().people()).extracting(person -> person.login()).containsExactly(ada.getLogin());
            publicationChoice.setVisible(accountId, false);
            accountService.unlinkIdentity(accountId, identity.getId());
            assertThat(publicIdentities.findById(identity.getId()))
                    .hasValueSatisfying(link -> assertThat(link.getDisabledAt()).isNotNull());
            assertThat(publicIdentities.findActiveByProviderSubject(
                            identity.getProviderId(), identity.getProviderUserKey(), null))
                    .isEmpty();
            assertThat(page().people()).isEmpty();
            accountService.softDelete(accountId);
            accountPurger.purge(accountId);
            assertThat(publicIdentities.findActiveByAccountId(accountId)).isEmpty();
            assertErasedActivityHidden(ada);
        }

        @Test
        void shouldKeepLinkedWorkHiddenAfterAccountPurge() {
            TestUserFactory.ensureAccountForUser(accountRepository, publicIdentities, ada);
            var identity = publicIdentities
                    .findActiveByProviderSubject(
                            ada.getProviderId(), ada.getNativeId().toString(), null)
                    .orElseThrow();
            long accountId = Objects.requireNonNull(identity.getAccount().getId());
            record(ada, ActivityEventType.ISSUE_CREATED, ActivityTargetType.ISSUE, -1, DAY);
            publicationChoice.setVisible(accountId, false);
            accountService.softDelete(accountId);
            accountPurger.purge(accountId);
            assertThat(publicIdentities.findById(identity.getId())).isEmpty();
            assertErasedActivityHidden(ada);
        }

        @ParameterizedTest
        @ValueSource(strings = {"ERASED", "HIDE_PUBLIC"})
        void shouldShowAContributorWhoseKeyIsRestrictedOnlyInATeam(String kind) {
            var guest = persistUser("guest-without-account");
            record(guest, ActivityEventType.ISSUE_CREATED, ActivityTargetType.ISSUE, -1, DAY);
            jdbc.update(
                    "INSERT INTO identity_restriction(id,provider_id,provider_user_key,provider_team_id,kind)"
                            + " VALUES (?,?,?,?,?)",
                    UUID.randomUUID(),
                    guest.getProviderId(),
                    guest.getNativeId().toString(),
                    "a-team",
                    kind);
            assertThat(page().people()).extracting(person -> person.login()).containsExactly(guest.getLogin());
            jdbc.update(
                    "UPDATE identity_restriction SET provider_team_id='' WHERE provider_id=? AND provider_user_key=?",
                    guest.getProviderId(),
                    guest.getNativeId().toString());
            assertThat(page().people()).isEmpty();
        }

        @Test
        void shouldListOnlyWhatAnAdminHidAndNeverAPersonWhoHidThemselves() {
            TestUserFactory.ensureAccountForUser(accountRepository, publicIdentities, ada);
            var identity = publicIdentities
                    .findActiveByProviderSubject(
                            ada.getProviderId(), ada.getNativeId().toString(), null)
                    .orElseThrow();
            long accountId = Objects.requireNonNull(identity.getAccount().getId());
            record(ada, ActivityEventType.ISSUE_CREATED, ActivityTargetType.ISSUE, -1, DAY);
            record(zoe, ActivityEventType.ISSUE_CREATED, ActivityTargetType.ISSUE, -2, DAY);
            publicationChoice.setVisible(accountId, false);
            assertThat(publicObjections.hiddenContributors(workspace.getId())).isEmpty();
            var outside = persistUser("hidden-by-admin");
            record(outside, ActivityEventType.ISSUE_CREATED, ActivityTargetType.ISSUE, -3, DAY);
            publicObjections.hide(workspace.getId(), outside.getId(), true);
            assertThat(publicObjections.hiddenContributors(workspace.getId()))
                    .extracting(person -> person.login())
                    .containsExactly(outside.getLogin());
        }

        @Test
        void shouldExposeRobotsChoiceWithoutInternalIdentifiersAndSupportHead() {
            record(ada, ActivityEventType.ISSUE_CREATED, ActivityTargetType.ISSUE, -1, DAY);
            assertThat(page().allowSearchEngines()).isFalse();
            var key = publishedSource();
            var publicKey = "source:" + key;
            for (var selector : List.of(publicKey, "source:" + WorkspaceTestFixtures.sourceId(workspace.getId()))) {
                webTestClient
                        .get()
                        .uri(uri -> uri.path("/public/workspaces/{slug}/activity")
                                .queryParam("repo", selector)
                                .build(workspace.getWorkspaceSlug()))
                        .exchange()
                        .expectStatus()
                        .isEqualTo(selector.equals(publicKey) ? 200 : 404);
            }
            webTestClient
                    .get()
                    .uri(uri -> uri.path("/public/workspaces/{slug}/activity")
                            .queryParam("range", "all")
                            .queryParam("to", TO)
                            .build(workspace.getWorkspaceSlug()))
                    .exchange()
                    .expectStatus()
                    .isOk()
                    .expectBody()
                    .jsonPath("$.people[0].id")
                    .doesNotExist()
                    .jsonPath("$.people[0].reference.id")
                    .isEqualTo(ada.getLogin())
                    .jsonPath("$.people[0].reference.origin.sourceKey")
                    .isEqualTo(key)
                    .jsonPath("$.repositories[0].id")
                    .doesNotExist()
                    .jsonPath("$.repositories[0].reference.id")
                    .isEqualTo(monitored.getNameWithOwner())
                    .jsonPath("$.repositories[0].reference.origin.sourceKey")
                    .isEqualTo(key)
                    .jsonPath("$.repositories[0].key")
                    .isEqualTo(monitored.getNameWithOwner());
            webTestClient
                    .head()
                    .uri("/public/workspaces/{slug}/activity", workspace.getWorkspaceSlug())
                    .exchange()
                    .expectStatus()
                    .isOk()
                    .expectHeader()
                    .valueEquals("Cache-Control", "no-store")
                    .expectHeader()
                    .valueEquals("X-Robots-Tag", "noindex")
                    .expectHeader()
                    .doesNotExist("Set-Cookie")
                    .expectBody()
                    .isEmpty();
            workspace.setPublicActivitySearchEngines(true);
            workspaceRepository.save(workspace);
            assertThat(page().allowSearchEngines()).isTrue();
            webTestClient
                    .get()
                    .uri("/public/workspaces/{slug}/activity", workspace.getWorkspaceSlug())
                    .exchange()
                    .expectStatus()
                    .isOk()
                    .expectHeader()
                    .doesNotExist("X-Robots-Tag");
        }

        @Test
        void shouldApplyAccountOptOutAndWorkspaceHideToRowsAndTotals() {
            TestUserFactory.ensureAccountForUser(accountRepository, publicIdentities, ada);
            record(ada, ActivityEventType.ISSUE_CREATED, ActivityTargetType.ISSUE, -1, DAY);
            record(zoe, ActivityEventType.ISSUE_CREATED, ActivityTargetType.ISSUE, -2, DAY);
            jdbc.update(
                    "UPDATE account SET public_activity_visible=false WHERE id IN (SELECT account_id FROM identity"
                            + " WHERE provider_id=? AND provider_user_key=? AND provider_team_id='')",
                    ada.getProviderId(),
                    ada.getNativeId().toString());
            workspaceMembershipService.updateMemberVisibility(
                    workspace.getId(), workspaceMembershipService.accountIdForUser(zoe.getId()), true);
            assertThat(page().people()).isEmpty();
            jdbc.update(
                    "UPDATE account SET public_activity_visible=true WHERE id IN (SELECT account_id FROM identity"
                            + " WHERE provider_id=? AND provider_user_key=? AND provider_team_id='')",
                    ada.getProviderId(),
                    ada.getNativeId().toString());
            assertThat(page().people()).extracting(p -> p.login()).containsExactly(ada.getLogin());
            jdbc.update("UPDATE account SET status='DELETING' WHERE id=?", accountId(ada));
            assertThat(page().people())
                    .as("an account that is being deleted hides at once")
                    .isEmpty();
        }

        @Test
        void shouldComputeFirstContributionCoverageAndPeopleHelpedWithinThePublicScope() {
            TestUserFactory.ensureAccountForUser(accountRepository, publicIdentities, ada);
            var privateRepo = repository("activity-org/earlier", true);
            privateRepo.setVisibility(Repository.Visibility.PRIVATE);
            privateRepo.setPrivate(true);
            repositoryRepository.save(privateRepo);
            record(
                    ada,
                    ActivityEventType.ISSUE_CREATED,
                    ActivityTargetType.ISSUE,
                    -1,
                    DAY.minus(Duration.ofDays(365)),
                    privateRepo);
            Instant firstPublic = DAY.minus(Duration.ofDays(60));
            record(ada, ActivityEventType.ISSUE_CREATED, ActivityTargetType.ISSUE, -2, firstPublic);
            var pull = pullRequest(ada, monitored, pr -> pr);
            record(ada, ActivityEventType.PULL_REQUEST_OPENED, ActivityTargetType.PULL_REQUEST, pull.getId(), DAY);
            var review = review(pull, zoe, PullRequestReview.State.APPROVED);
            record(zoe, ActivityEventType.REVIEW_APPROVED, ActivityTargetType.REVIEW, review.getId(), DAY);
            var before = Objects.requireNonNull(webTestClient
                    .get()
                    .uri(
                            "/public/workspaces/{slug}/activity?range=custom&from=" + FROM + "&to=" + TO,
                            workspace.getWorkspaceSlug())
                    .exchange()
                    .expectStatus()
                    .isOk()
                    .expectBody(PublicActivityDTO.class)
                    .returnResult()
                    .getResponseBody());
            assertThat(before.people())
                    .filteredOn(p -> p.login().equals(ada.getLogin()))
                    .extracting(p -> p.firstContributionAt())
                    .containsExactly(firstPublic);
            assertThat(before.people())
                    .filteredOn(p -> p.login().equals(ada.getLogin()))
                    .extracting(p -> p.counts().contributions())
                    .containsExactly(1L);
            assertThat(before.people())
                    .filteredOn(p -> p.login().equals(zoe.getLogin()))
                    .extracting(p -> p.counts().peopleHelped())
                    .containsExactly(1L);
            assertThat(before.coverage().totalRepositories()).isEqualTo(1);
            jdbc.update(
                    "UPDATE account SET public_activity_visible=false WHERE id IN (SELECT account_id FROM identity"
                            + " WHERE provider_id=? AND provider_user_key=? AND provider_team_id='')",
                    ada.getProviderId(),
                    ada.getNativeId().toString());
            var after = page();
            assertThat(after.people()).extracting(p -> p.login()).containsExactly(zoe.getLogin());
            // Hiding the author does not change who the reviewer helped, so the count tells nothing of the choice.
            assertThat(after.people().getFirst().counts().peopleHelped()).isEqualTo(1);
            assertThat(after.people().getFirst().firstContributionAt()).isEqualTo(DAY);
        }

        @Test
        void shouldExcludeSuppressedPeopleEvenWhenTheirLedgerRowsRemain() {
            record(ada, ActivityEventType.ISSUE_CREATED, ActivityTargetType.ISSUE, -1, DAY);
            databaseTestUtils.erase(ada.getProviderId(), ada.getNativeId().toString(), "");
            assertThat(page().people()).isEmpty();
            jdbc.update(
                    "UPDATE membership SET hidden=true WHERE workspace_id=? AND account_id=(SELECT i.account_id FROM"
                            + " identity i JOIN \"user\" u ON u.provider_id=i.provider_id AND"
                            + " u.native_id::text=i.provider_user_key WHERE u.id=? AND i.provider_team_id='')",
                    workspace.getId(),
                    ada.getId());
        }

        @Test
        void shouldNeitherOpenAPageNorDateThePublicStartByAKindThatActivityDoesNotShow() {
            jdbc.update(
                    "UPDATE repository_to_monitor SET issue_backfill_high_water_mark=0,"
                            + " pull_request_backfill_high_water_mark=0 WHERE workspace_id=?",
                    workspace.getId());
            recordEachKindNotShown(ada, DAY.minus(Duration.ofDays(90)), monitored);
            recordEachKindNotShown(ada, DAY, monitored);
            record(zoe, ActivityEventType.ISSUE_CREATED, ActivityTargetType.ISSUE, -185L, DAY);

            personRead(ada, "", uri -> uri).isNotFound().expectBody(Void.class);
            personRead(ada, "/work", uri -> uri).isNotFound().expectBody(Void.class);
            personRead(zoe, "", uri -> uri).isOk().expectBody(Void.class);
            var allTime = Objects.requireNonNull(webTestClient
                    .get()
                    .uri("/public/workspaces/{slug}/activity?range=all", workspace.getWorkspaceSlug())
                    .exchange()
                    .expectStatus()
                    .isOk()
                    .expectBody(PublicActivityDTO.class)
                    .returnResult()
                    .getResponseBody());
            assertThat(allTime.from()).isEqualTo(DAY);
            assertThat(allTime.coverage().since()).isEqualTo(DAY);
        }

        @Test
        void shouldStartPublicHistoryAtAMergeWhenItIsTheFirstPublicEvent() {
            jdbc.update(COMPLETE_HISTORY, workspace.getId());
            Instant first = DAY.minus(Duration.ofDays(60));
            record(ada, ActivityEventType.PULL_REQUEST_MERGED, ActivityTargetType.PULL_REQUEST, -1, first);
            record(ada, ActivityEventType.ISSUE_CREATED, ActivityTargetType.ISSUE, -2, DAY);

            var all = page();

            assertThat(all.from()).isEqualTo(first);
            assertThat(all.coverage().since()).isEqualTo(first);
            assertThat(all.people())
                    .singleElement()
                    .extracting(person -> person.counts().pullRequestsMerged())
                    .isEqualTo(1L);
        }

        @Test
        void shouldKeepObjectionsReversibleWorkspaceScopedAndUnattributedToTheContributor() {
            var outside = persistUser("objecting-outside");
            outside.setEmail("outside@example.test");
            userRepository.saveAndFlush(outside);
            record(outside, ActivityEventType.ISSUE_CREATED, ActivityTargetType.ISSUE, -1, DAY);
            publicObjections.hide(workspace.getId(), outside.getId(), true);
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
            assertThat(page().people()).isEmpty();
            assertThat(publicObjections.hiddenContributors(workspace.getId()))
                    .extracting(person -> person.login())
                    .containsExactly(outside.getLogin());
            var other = createWorkspace(
                    "objection-other", "Other", "other-objection-org", AccountType.ORG, persistUser("objection-owner"));
            assertThatThrownBy(() -> publicObjections.hide(other.getId(), outside.getId(), true))
                    .isInstanceOf(EntityNotFoundException.class);
            assertThat(publicObjections.hiddenContributors(other.getId())).isEmpty();
            publicObjections.hide(workspace.getId(), outside.getId(), false);
            assertThat(publicObjections.hiddenContributors(workspace.getId())).isEmpty();
            assertThat(page().people()).extracting(p -> p.login()).containsExactly(outside.getLogin());
            webTestClient
                    .patch()
                    .uri(
                            "/workspaces/{slug}/activity/people/{id}/public-visibility?hidden=true",
                            workspace.getWorkspaceSlug(),
                            outside.getId())
                    .headers(headers -> headers.setBearerAuth("mock-jwt-token-for-admin-user"))
                    .exchange()
                    .expectStatus()
                    .isNoContent()
                    .expectBody(Void.class);
            webTestClient
                    .get()
                    .uri("/workspaces/{slug}/activity/hidden-contributors", workspace.getWorkspaceSlug())
                    .headers(headers -> headers.setBearerAuth("mock-jwt-token-for-admin-user"))
                    .exchange()
                    .expectStatus()
                    .isOk()
                    .expectBody()
                    .jsonPath("$.length()")
                    .isEqualTo(1)
                    .jsonPath("$[0].id")
                    .isEqualTo(outside.getId().intValue())
                    .jsonPath("$[0].login")
                    .isEqualTo(outside.getLogin())
                    .jsonPath("$[0].reference.title")
                    .isEqualTo(outside.getName())
                    .jsonPath("$[0].reference.avatarUrl")
                    .isEqualTo(outside.getAvatarUrl())
                    .jsonPath("$[0].reference.url")
                    .isEqualTo(outside.getHtmlUrl())
                    .jsonPath("$[0].email")
                    .doesNotHaveJsonPath();
            webTestClient
                    .get()
                    .uri("/workspaces/{slug}/activity/hidden-contributors", workspace.getWorkspaceSlug())
                    .headers(TestAuthUtils.withCurrentUser())
                    .exchange()
                    .expectStatus()
                    .isForbidden()
                    .expectBody(Void.class);
            webTestClient
                    .patch()
                    .uri(
                            "/workspaces/{slug}/activity/people/{id}/public-visibility?hidden=true",
                            workspace.getWorkspaceSlug(),
                            outside.getId())
                    .headers(TestAuthUtils.withCurrentUser())
                    .exchange()
                    .expectStatus()
                    .isForbidden()
                    .expectBody(Void.class);
        }

        @Test
        void shouldExportPublicActivityChoiceAndOnboardingSeenState() {
            var account = new Account("Public export person");
            account.setPublicActivityVisible(false);
            var saved = accountRepository.saveAndFlush(account);
            var member = workspaceMembershipService.createMembership(
                    workspace, Objects.requireNonNull(saved.getId()), WorkspaceRole.MEMBER);
            member.setOnboardingSeenRevision(0L);
            member.setPublicActivitySeen(true);
            member.setGetStartedHidden(true);
            workspaceMembershipRepository.saveAndFlush(member);
            var scope = new PersonScope(saved.getId(), List.of(), List.of());
            var accountStore = TestDataOwner.contributors(personDataCatalogs).stream()
                    .filter(store -> store.store().equals("account"))
                    .findFirst()
                    .orElseThrow();
            var membershipStore = TestDataOwner.contributors(personDataCatalogs).stream()
                    .filter(store -> store.store().equals("membership"))
                    .findFirst()
                    .orElseThrow();
            assertThat(PersonDataBundles.records(accountStore, accountStore.select(scope), scope))
                    .singleElement()
                    .satisfies(row -> assertThat(
                                    row.path("public_activity_visible").asBoolean(true))
                            .isFalse());
            assertThat(PersonDataBundles.records(membershipStore, membershipStore.select(scope), scope))
                    .singleElement()
                    .satisfies(row -> {
                        assertThat(row.path("public_activity_seen").asBoolean()).isTrue();
                        assertThat(row.path("get_started_hidden_at").asString()).isNotBlank();
                    });
        }

        @Test
        void shouldNotDismissAiOnboardingWhenAnsweringThePublicStep() {
            jdbc.update(
                    "INSERT INTO"
                            + " workspace_onboarding_settings(workspace_id,enabled,revision,required_connection_ids)"
                            + " VALUES (?,true,0,'[]'::jsonb)",
                    workspace.getId());
            webTestClient
                    .put()
                    .uri("/user/public-activity/workspaces/{slug}/onboarding", workspace.getWorkspaceSlug())
                    .headers(TestAuthUtils.withCurrentUser())
                    .bodyValue(Map.of("visible", false))
                    .exchange()
                    .expectStatus()
                    .isOk()
                    .expectBody(Void.class);
            webTestClient
                    .get()
                    .uri("/workspaces/{slug}/onboarding/me", workspace.getWorkspaceSlug())
                    .headers(TestAuthUtils.withCurrentUser())
                    .exchange()
                    .expectStatus()
                    .isOk()
                    .expectBody()
                    .jsonPath("$.needsSetup")
                    .isEqualTo(true);
        }

        @Test
        void shouldApplyTheAccountChoiceWithoutMarkingOtherWorkspaceOnboardingSeen() {
            var second = createWorkspace(
                    "public-second", "Second", "public-second-org", AccountType.ORG, persistUser("second-owner"));
            second.setPublicActivityEnabled(true);
            workspaceRepository.save(second);
            var caller = userRepository
                    .findByLoginAndProviderId(
                            "mentor",
                            Objects.requireNonNull(ensureGitHubProvider().getId()))
                    .orElseThrow();
            ensureMembership(second, caller, WorkspaceRole.MEMBER);
            webTestClient
                    .get()
                    .uri("/user/public-activity/workspaces/public-second/onboarding")
                    .headers(TestAuthUtils.withCurrentUser())
                    .exchange()
                    .expectStatus()
                    .isOk()
                    .expectBody()
                    .jsonPath("$.seen")
                    .isEqualTo(false)
                    .jsonPath("$.visible")
                    .isEqualTo(false);
            webTestClient
                    .put()
                    .uri("/user/public-activity/workspaces/public-second/onboarding")
                    .headers(TestAuthUtils.withCurrentUser())
                    .bodyValue(Map.of("visible", false))
                    .exchange()
                    .expectStatus()
                    .isOk()
                    .expectBody()
                    .jsonPath("$.seen")
                    .isEqualTo(true)
                    .jsonPath("$.visible")
                    .isEqualTo(false);
            webTestClient
                    .get()
                    .uri("/user/public-activity/workspaces/{slug}/onboarding", workspace.getWorkspaceSlug())
                    .headers(TestAuthUtils.withCurrentUser())
                    .exchange()
                    .expectStatus()
                    .isOk()
                    .expectBody()
                    .jsonPath("$.seen")
                    .isEqualTo(false)
                    .jsonPath("$.visible")
                    .isEqualTo(false);
            webTestClient
                    .put()
                    .uri("/user/public-activity")
                    .headers(TestAuthUtils.withCurrentUser())
                    .bodyValue(Map.of("visible", true))
                    .exchange()
                    .expectStatus()
                    .isOk()
                    .expectBody()
                    .jsonPath("$.visible")
                    .isEqualTo(true);
            webTestClient
                    .get()
                    .uri("/user/public-activity/workspaces/public-second/onboarding")
                    .headers(TestAuthUtils.withCurrentUser())
                    .exchange()
                    .expectStatus()
                    .isOk()
                    .expectBody()
                    .jsonPath("$.seen")
                    .isEqualTo(true)
                    .jsonPath("$.visible")
                    .isEqualTo(true);
            persistUser("testuser");
            webTestClient
                    .get()
                    .uri("/user/public-activity/workspaces/public-second/onboarding")
                    .headers(headers -> headers.setBearerAuth("testuser"))
                    .exchange()
                    .expectStatus()
                    .isOk()
                    .expectBody()
                    .jsonPath("$.seen")
                    .isEqualTo(false);
            webTestClient
                    .put()
                    .uri("/user/public-activity")
                    .headers(TestAuthUtils.withCurrentUser())
                    .bodyValue(Map.of())
                    .exchange()
                    .expectStatus()
                    .isBadRequest()
                    .expectBody(Void.class);
            webTestClient
                    .get()
                    .uri("/user/public-activity")
                    .exchange()
                    .expectStatus()
                    .isUnauthorized()
                    .expectBody(Void.class);
        }

        private void setInstancePolicy(boolean allowed) {
            String etag = Objects.requireNonNull(webTestClient
                    .get()
                    .uri("/admin/settings/public-activity")
                    .headers(headers -> headers.setBearerAuth("mock-jwt-token-for-admin-user"))
                    .exchange()
                    .expectStatus()
                    .isOk()
                    .returnResult(Void.class)
                    .getResponseHeaders()
                    .getETag());
            webTestClient
                    .put()
                    .uri("/admin/settings/public-activity")
                    .headers(headers -> {
                        headers.setBearerAuth("mock-jwt-token-for-admin-user");
                        headers.setIfMatch(etag);
                    })
                    .bodyValue(Map.of("allowed", allowed))
                    .exchange()
                    .expectStatus()
                    .isOk()
                    .expectBody(Void.class);
        }

        @Test
        void shouldReservePublicationChangesForAdministratorsAndApplyBothSwitchesImmediately() {
            ensureAdminMembership(workspace);
            webTestClient
                    .put()
                    .uri("/admin/settings/public-activity")
                    .headers(TestAuthUtils.withCurrentUser())
                    .bodyValue(Map.of("allowed", false))
                    .exchange()
                    .expectStatus()
                    .isForbidden()
                    .expectBody(Void.class);
            webTestClient
                    .patch()
                    .uri("/workspaces/{slug}/public-activity", workspace.getWorkspaceSlug())
                    .headers(TestAuthUtils.withCurrentUser())
                    .bodyValue(Map.of(
                            "publicActivityEnabled",
                            false,
                            "allowSearchEngines",
                            false,
                            "contributorsWithoutAccount",
                            false))
                    .exchange()
                    .expectStatus()
                    .isForbidden()
                    .expectBody(Void.class);
            webTestClient
                    .patch()
                    .uri("/workspaces/{slug}/public-activity", workspace.getWorkspaceSlug())
                    .headers(headers -> headers.setBearerAuth("mock-jwt-token-for-admin-user"))
                    .bodyValue(Map.of(
                            "publicActivityEnabled",
                            true,
                            "allowSearchEngines",
                            true,
                            "contributorsWithoutAccount",
                            true))
                    .exchange()
                    .expectStatus()
                    .isOk()
                    .expectBody(Void.class);
            webTestClient
                    .get()
                    .uri("/public/workspaces/{slug}/activity", workspace.getWorkspaceSlug())
                    .exchange()
                    .expectStatus()
                    .isOk()
                    .expectHeader()
                    .doesNotExist("X-Robots-Tag")
                    .expectBody(Void.class);
            setInstancePolicy(false);
            error(workspace.getWorkspaceSlug());
            setInstancePolicy(true);
            webTestClient
                    .patch()
                    .uri("/workspaces/{slug}/public-activity", workspace.getWorkspaceSlug())
                    .headers(headers -> headers.setBearerAuth("mock-jwt-token-for-admin-user"))
                    .bodyValue(Map.of(
                            "publicActivityEnabled",
                            false,
                            "allowSearchEngines",
                            false,
                            "contributorsWithoutAccount",
                            false))
                    .exchange()
                    .expectStatus()
                    .isOk()
                    .expectBody(Void.class);
            error(workspace.getWorkspaceSlug());
        }

        @Test
        void shouldForgetTheSearchEngineChoiceWhenThePageTurnsOff() {
            ensureAdminMembership(workspace);
            patchPublicActivity(true, true);
            assertThat(page().allowSearchEngines()).isTrue();
            patchPublicActivity(false, true);
            assertThat(workspaceRepository
                            .findById(workspace.getId())
                            .orElseThrow()
                            .isPublicActivitySearchEngines())
                    .isFalse();
            patchPublicActivity(true, false);
            assertThat(page().allowSearchEngines()).isFalse();
        }

        private void patchPublicActivity(boolean enabled, boolean searchEngines) {
            patchPublicActivity(enabled, searchEngines, true);
        }

        private void patchPublicActivity(boolean enabled, boolean searchEngines, boolean withoutAccount) {
            webTestClient
                    .patch()
                    .uri("/workspaces/{slug}/public-activity", workspace.getWorkspaceSlug())
                    .headers(headers -> headers.setBearerAuth("mock-jwt-token-for-admin-user"))
                    .bodyValue(Map.of(
                            "publicActivityEnabled",
                            enabled,
                            "allowSearchEngines",
                            searchEngines,
                            "contributorsWithoutAccount",
                            withoutAccount))
                    .exchange()
                    .expectStatus()
                    .isOk()
                    .expectBody()
                    .jsonPath("$.allowSearchEngines")
                    .isEqualTo(enabled && searchEngines)
                    .jsonPath("$.contributorsWithoutAccount")
                    .isEqualTo(enabled && withoutAccount);
        }

        @Test
        void shouldNotNameContributorsWithoutAnAccountUntilTheWorkspaceListsThem() {
            ensureAdminMembership(workspace);
            var guest = persistUser("public-guest");
            var pull = pullRequest(guest, monitored, work -> work);
            record(guest, ActivityEventType.PULL_REQUEST_OPENED, ActivityTargetType.PULL_REQUEST, pull.getId(), DAY);

            patchPublicActivity(true, false, true);
            var listed = page();
            assertThat(listed.people()).extracting(p -> p.login()).contains(guest.getLogin());

            patchPublicActivity(true, false, false);
            var unnamed = page();
            assertThat(unnamed.people()).extracting(p -> p.login()).doesNotContain(guest.getLogin());
            for (String suffix : List.of("", "/work")) {
                personRead(guest, suffix, uri -> uri).isNotFound().expectBody(Void.class);
            }

            // With nobody named, the page keeps the whole period.
            publicationChoice.setVisible(accountId(ada), false);
            publicationChoice.setVisible(accountId(zoe), false);
            patchPublicActivity(true, false, true);
            var everyone = page();
            patchPublicActivity(true, false, false);
            var nobodyNamed = page();
            assertThat(nobodyNamed.people()).isEmpty();
            assertThat(nobodyNamed.from()).isEqualTo(everyone.from());
        }

        @Test
        void shouldChangeOnlyThePublicActivitySettingsSuppliedByTheAdministrator() {
            ensureAdminMembership(workspace);
            patchPublicActivity(true, false, true);
            for (var change :
                    List.of(Map.of("contributorsWithoutAccount", false), Map.of("allowSearchEngines", true))) {
                webTestClient
                        .patch()
                        .uri("/workspaces/{slug}/public-activity", workspace.getWorkspaceSlug())
                        .headers(headers -> headers.setBearerAuth("mock-jwt-token-for-admin-user"))
                        .bodyValue(change)
                        .exchange()
                        .expectStatus()
                        .isOk()
                        .expectBody()
                        .jsonPath("$.enabled")
                        .isEqualTo(true)
                        .jsonPath("$.contributorsWithoutAccount")
                        .isEqualTo(false);
            }
            var saved = workspaceRepository.findById(workspace.getId()).orElseThrow();
            assertThat(saved.isPublicActivitySearchEngines()).isTrue();
            assertThat(saved.isPublicActivityContributorsWithoutAccount()).isFalse();
            webTestClient
                    .patch()
                    .uri("/workspaces/{slug}/public-activity", workspace.getWorkspaceSlug())
                    .headers(headers -> headers.setBearerAuth("mock-jwt-token-for-admin-user"))
                    .contentType(MediaType.APPLICATION_JSON)
                    .bodyValue(
                            "{\"publicActivityEnabled\":null,\"allowSearchEngines\":null,\"contributorsWithoutAccount\":null}")
                    .exchange()
                    .expectStatus()
                    .isOk()
                    .expectBody()
                    .jsonPath("$.enabled")
                    .isEqualTo(true)
                    .jsonPath("$.allowSearchEngines")
                    .isEqualTo(true)
                    .jsonPath("$.contributorsWithoutAccount")
                    .isEqualTo(false);
        }

        @Test
        void shouldNameOnlyListedContributorsWithinTheSelectedRepositoryAndPeriod() {
            ensureAdminMembership(workspace);
            var guest = persistUser("filtered-guest");
            var elsewhere = persistUser("elsewhere-guest");
            unmonitored.setVisibility(Repository.Visibility.PUBLIC);
            unmonitored.setPrivate(false);
            repositoryRepository.save(unmonitored);
            var monitor = new RepositoryToMonitor();
            monitor.setWorkspaceId(workspace.getId());
            WorkspaceTestFixtures.bindMonitor(monitor, WorkspaceTestFixtures.sourceId(workspace.getId()));
            monitor.setNativeId(unmonitored.getNativeId());
            monitor.setNameWithOwner(unmonitored.getNameWithOwner());
            repositoryToMonitorRepository.save(monitor);
            jdbc.update(
                    "UPDATE repository_to_monitor SET repository_visibility_confirmed_at=now(), public_observation_at=now(), "
                            + WITH_CURRENT_ACCESS + " WHERE workspace_id=?",
                    workspace.getId());
            record(guest, ActivityEventType.ISSUE_CREATED, ActivityTargetType.ISSUE, -1, DAY);
            record(elsewhere, ActivityEventType.ISSUE_CREATED, ActivityTargetType.ISSUE, -2, DAY, unmonitored);
            record(ada, ActivityEventType.ISSUE_CREATED, ActivityTargetType.ISSUE, -3, DAY);

            patchPublicActivity(true, false, false);
            var selected = page(uri -> uri.queryParam("repo", monitored.getNameWithOwner()));
            assertThat(selected.people()).extracting(person -> person.login()).containsExactly(ada.getLogin());
            var earlier = page(uri -> uri.replaceQueryParam("range", "custom")
                    .queryParam("from", FROM)
                    .replaceQueryParam("to", DAY));
            assertThat(earlier.people()).isEmpty();

            patchPublicActivity(true, false, true);
            var named = page(uri -> uri.queryParam("repo", monitored.getNameWithOwner()));
            assertThat(named.people())
                    .extracting(person -> person.login())
                    .containsExactlyInAnyOrder(ada.getLogin(), guest.getLogin());
        }

        /**
         * The only contributor of a public repository objects: the page's period and coverage stay as they were, so
         * comparing the two pages does not tell whether that author is shown, hidden or unnamed.
         */
        @Test
        void shouldKeepThePeriodAndCoverageWhenTheOnlyContributorObjects() {
            ensureAdminMembership(workspace);
            var only = persistUser("only-guest");
            record(only, ActivityEventType.ISSUE_CREATED, ActivityTargetType.ISSUE, -1, DAY);
            // A repository whose history is complete, so the page reports since when it covers it.
            jdbc.update(
                    "UPDATE repository_to_monitor SET issue_backfill_high_water_mark = 0,"
                            + " pull_request_backfill_high_water_mark = 0 WHERE workspace_id = ?",
                    workspace.getId());
            patchPublicActivity(true, false, false);
            var before = page(uri -> uri.queryParam("repo", monitored.getNameWithOwner()));
            assertThat(before.coverage().since()).isNotNull();

            publicObjections.hide(workspace.getId(), only.getId(), true);
            var after = page(uri -> uri.queryParam("repo", monitored.getNameWithOwner()));

            assertThat(after.from()).isEqualTo(before.from());
            assertThat(after.to()).isEqualTo(before.to());
            assertThat(after.coverage()).isEqualTo(before.coverage());
        }

        @Test
        void shouldNotNameHiddenPeopleWhenContributorsWithoutAnAccountAreNotListed() {
            ensureAdminMembership(workspace);
            var objected = persistUser("objected-guest");
            var counted = persistUser("counted-guest");
            for (var person : List.of(ada, zoe, objected, counted)) {
                record(person, ActivityEventType.ISSUE_CREATED, ActivityTargetType.ISSUE, person.getId(), DAY);
            }
            workspaceMembershipService.updateMemberVisibility(workspace.getId(), accountId(ada), true);
            publicationChoice.setVisible(accountId(zoe), false);
            publicObjections.hide(workspace.getId(), objected.getId(), true);
            patchPublicActivity(true, false, false);

            var result = page();
            assertThat(result.people()).isEmpty();
            for (var person : List.of(ada, zoe, objected)) {
                for (String suffix : List.of("", "/work")) {
                    personRead(person, suffix, uri -> uri).isNotFound().expectBody(Void.class);
                }
            }
        }

        @Test
        void shouldKeepPublicHistoryAndFirstContributionHighlightsWhenNamesAreNotListed() {
            ensureAdminMembership(workspace);
            var guest = persistUser("earliest-guest");
            var first = DAY.minus(Duration.ofDays(60));
            record(guest, ActivityEventType.ISSUE_CREATED, ActivityTargetType.ISSUE, -1, first);
            var pull = pullRequest(ada, monitored, work -> work);
            record(ada, ActivityEventType.PULL_REQUEST_OPENED, ActivityTargetType.PULL_REQUEST, pull.getId(), DAY);
            jdbc.update(
                    "UPDATE repository_to_monitor SET issue_backfill_high_water_mark=0,"
                            + " pull_request_backfill_high_water_mark=0 WHERE workspace_id=?",
                    workspace.getId());
            patchPublicActivity(true, false, false);

            var all = page();
            assertThat(all.from()).isEqualTo(first);
            assertThat(all.coverage().since()).isEqualTo(first);
            var custom = page(uri -> uri.replaceQueryParam("range", "custom").queryParam("from", FROM));
            assertThat(custom.highlights().firstContributors()).containsExactly(ada.getLogin());
            for (String suffix : List.of("", "/work")) {
                webTestClient
                        .get()
                        .uri(
                                "/public/workspaces/{slug}/activity/people/{login}" + suffix + "?range=all&to=" + TO,
                                workspace.getWorkspaceSlug(),
                                ada.getLogin())
                        .exchange()
                        .expectStatus()
                        .isOk()
                        .expectBody()
                        .jsonPath(suffix.isEmpty() ? "$.from" : "$.content[0].lastOccurredAt")
                        .isEqualTo((suffix.isEmpty() ? first : DAY).toString());
            }
        }

        @Test
        void shouldLetNoCacheStoreAPublicPageAndDefaultToNoIndex() {
            webTestClient
                    .get()
                    .uri("/public/workspaces/{slug}/activity", workspace.getWorkspaceSlug())
                    .exchange()
                    .expectStatus()
                    .isOk()
                    .expectHeader()
                    .valueEquals("Cache-Control", "no-store")
                    .expectHeader()
                    .doesNotExist("Set-Cookie")
                    .expectHeader()
                    .valueEquals("X-Robots-Tag", "noindex")
                    .expectBody(Void.class);
            webTestClient
                    .get()
                    .uri("/public/workspaces/{slug}/activity", workspace.getWorkspaceSlug())
                    .headers(TestAuthUtils.withCurrentUser())
                    .exchange()
                    .expectStatus()
                    .isOk()
                    .expectHeader()
                    .valueEquals("Cache-Control", "no-store")
                    .expectBody(Void.class);
            webTestClient
                    .get()
                    .uri("/workspaces/{slug}/activity/people", workspace.getWorkspaceSlug())
                    .headers(TestAuthUtils.withCurrentUser())
                    .exchange()
                    .expectStatus()
                    .isOk()
                    .expectHeader()
                    .value("Cache-Control", value -> assertThat(value).doesNotContain("public"))
                    .expectBody(Void.class);
            jdbc.update("UPDATE public_activity_policy SET allowed=false WHERE id=1");
            error(workspace.getWorkspaceSlug());
        }

        @Test
        void shouldApplyPublicationPolicyAndPrivateRepositoryScopeToBothPersonReads() {
            var pull = pullRequest(ada, monitored, work -> work);
            record(ada, ActivityEventType.PULL_REQUEST_OPENED, ActivityTargetType.PULL_REQUEST, pull.getId(), DAY);
            for (String suffix : List.of("", "/work")) {
                personRead(ada, suffix, uri -> uri).isOk().expectBody(Void.class);
                webTestClient
                        .head()
                        .uri(
                                "/public/workspaces/{slug}/activity/people/{login}" + suffix,
                                workspace.getWorkspaceSlug(),
                                ada.getLogin())
                        .exchange()
                        .expectStatus()
                        .isOk()
                        .expectHeader()
                        .valueEquals("Cache-Control", "no-store")
                        .expectHeader()
                        .valueEquals("X-Robots-Tag", "noindex")
                        .expectHeader()
                        .doesNotExist("Set-Cookie")
                        .expectBody()
                        .isEmpty();
                webTestClient
                        .get()
                        .uri(
                                "/public/workspaces/{slug}/activity/people/{login}" + suffix,
                                workspace.getWorkspaceSlug(),
                                ada.getLogin())
                        .headers(TestAuthUtils.withCurrentUser())
                        .exchange()
                        .expectStatus()
                        .isOk()
                        .expectHeader()
                        .valueEquals("Cache-Control", "no-store")
                        .expectBody(Void.class);
                personRead(ada, suffix, uri -> uri.queryParam("repo", unmonitored.getNameWithOwner()))
                        .isNotFound()
                        .expectBody(Void.class);
            }
            for (String policy : List.of("instance", "workspace", "inactive")) {
                jdbc.update("UPDATE public_activity_policy SET allowed=? WHERE id=1", !policy.equals("instance"));
                workspace.setPublicActivityEnabled(!policy.equals("workspace"));
                if (policy.equals("inactive")) workspace.suspend();
                else workspace.resume();
                workspaceRepository.save(workspace);
                for (String suffix : List.of("", "/work")) {
                    personRead(ada, suffix, uri -> uri).isNotFound().expectBody(Void.class);
                }
            }
        }

        @Test
        void shouldReturnNotFoundOnBothPersonReadsForAnUnknownWorkspace() {
            for (String suffix : List.of("", "/work")) {
                webTestClient
                        .get()
                        .uri("/public/workspaces/{slug}/activity/people/{login}" + suffix, "unknown", ada.getLogin())
                        .exchange()
                        .expectStatus()
                        .isNotFound()
                        .expectBody(Void.class);
            }
        }

        @Test
        void shouldKeepBothPersonReadsOfEachPublicWorkspaceToItsOwnRows() {
            var firstIssue = issue(monitored, Issue.State.OPEN, ada);
            record(ada, ActivityEventType.ISSUE_CREATED, ActivityTargetType.ISSUE, firstIssue.getId(), DAY);
            Workspace first = workspace;

            // A second public workspace monitors the same public repository, where the same person works too. Only
            // the workspace of each activity row tells the two apart.
            workspace = createWorkspace(
                    "public-second", "Second", "public-second-org", AccountType.ORG, persistUser("second-owner"));
            ensureMembership(workspace, ada, WorkspaceRole.MEMBER);
            var connection = connections.saveAndFlush(
                    new Connection(workspace.getId(), IntegrationKind.GITHUB, new GitHubAppConfig(9303L, null)));
            ConnectionFixtures.connect(connectionLifecycle, connection);
            var sharedMonitor = new RepositoryToMonitor();
            sharedMonitor.setWorkspaceId(workspace.getId());
            WorkspaceTestFixtures.bindMonitor(sharedMonitor, WorkspaceTestFixtures.sourceId(workspace.getId()));
            sharedMonitor.setNameWithOwner(monitored.getNameWithOwner());
            sharedMonitor.setNativeId(monitored.getNativeId());
            repositoryToMonitorRepository.save(sharedMonitor);
            publish();
            var secondIssue = issue(monitored, Issue.State.OPEN, ada);
            record(ada, ActivityEventType.ISSUE_CREATED, ActivityTargetType.ISSUE, secondIssue.getId(), DAY);

            assertOnlyOwnRow(secondIssue);
            workspace = first;
            assertOnlyOwnRow(firstIssue);
        }

        private void assertOnlyOwnRow(Issue own) {
            assertThat(person(ada).counts().contributions()).isEqualTo(1);
            assertThat(personWork(ada, uri -> uri).content())
                    .extracting(
                            entry -> ((ProviderReference.Visible) entry.work().reference()).url())
                    .containsExactly(own.getHtmlUrl());
        }

        @Test
        void shouldKeepThePublicPeopleHelpedWhenTheWorkspaceMarksTheAuthorAsAutomation() {
            TestUserFactory.ensureAccountForUser(accountRepository, publicIdentities, ada);
            var pull = pullRequest(ada, monitored, work -> work);
            var approval = review(pull, zoe, PullRequestReview.State.APPROVED);
            record(ada, ActivityEventType.PULL_REQUEST_OPENED, ActivityTargetType.PULL_REQUEST, pull.getId(), DAY);
            record(zoe, ActivityEventType.REVIEW_APPROVED, ActivityTargetType.REVIEW, approval.getId(), DAY);
            assertThat(person(zoe).counts().peopleHelped()).isEqualTo(1);
            assertThat(helpedInTheList(zoe)).isEqualTo(1);

            // The automation mark is a staff choice: a public count that followed it would tell a reader the mark.
            automationService.classify(workspace.getId(), ada.getId(), true);

            assertThat(person(zoe).counts().peopleHelped()).isEqualTo(1);
            assertThat(helpedInTheList(zoe)).isEqualTo(1);
        }

        @Test
        void shouldKeepAVisibleReviewWhenItsAuthorObjectsButRefuseTheHiddenReviewer() {
            TestUserFactory.ensureAccountForUser(accountRepository, publicIdentities, ada);
            var pull = pullRequest(ada, monitored, work -> work);
            var approval = review(pull, zoe, PullRequestReview.State.APPROVED);
            record(ada, ActivityEventType.PULL_REQUEST_OPENED, ActivityTargetType.PULL_REQUEST, pull.getId(), DAY);
            record(zoe, ActivityEventType.REVIEW_APPROVED, ActivityTargetType.REVIEW, approval.getId(), DAY);
            assertThat(person(zoe).counts().peopleHelped()).isEqualTo(1);
            jdbc.update(
                    "UPDATE account SET public_activity_visible=false WHERE id IN (SELECT account_id FROM identity"
                            + " WHERE provider_id=? AND provider_user_key=? AND provider_team_id='')",
                    ada.getProviderId(),
                    ada.getNativeId().toString());
            var visible = person(zoe);
            assertThat(visible.counts().pullRequestsReviewed()).isEqualTo(1);
            assertThat(visible.counts().peopleHelped()).isEqualTo(1);
            personRead(zoe, "/work", uri -> uri)
                    .isOk()
                    .expectBody()
                    .jsonPath("$.content[0].work.reference.title")
                    .isEqualTo(pull.getTitle())
                    .jsonPath("$.content[0].work.author")
                    .doesNotExist()
                    .jsonPath("$.content[0].people")
                    .doesNotExist();
            personRead(zoe, "", uri -> uri)
                    .isOk()
                    .expectBody()
                    .jsonPath("$.person.email")
                    .doesNotExist()
                    .jsonPath("$.person.accountId")
                    .doesNotExist();
            for (String suffix : List.of("", "/work")) {
                personRead(ada, suffix, uri -> uri).isNotFound().expectBody(Void.class);
            }
            publicObjections.hide(workspace.getId(), zoe.getId(), true);
            for (String suffix : List.of("", "/work")) {
                personRead(zoe, suffix, uri -> uri).isNotFound().expectBody(Void.class);
                webTestClient
                        .get()
                        .uri(
                                "/public/workspaces/{slug}/activity/people/{login}" + suffix,
                                workspace.getWorkspaceSlug(),
                                zoe.getLogin())
                        .headers(TestAuthUtils.withCurrentUser())
                        .exchange()
                        .expectStatus()
                        .isNotFound()
                        .expectBody(Void.class);
            }
        }

        @Test
        void shouldRequireTheExactMonitoredProviderAndNativeRepositoryIdentity() {
            var pull = pullRequest(ada, monitored, work -> work);
            record(ada, ActivityEventType.PULL_REQUEST_OPENED, ActivityTargetType.PULL_REQUEST, pull.getId(), DAY);
            for (IdentityProviderType type : List.of(IdentityProviderType.GITHUB, IdentityProviderType.GITLAB)) {
                var foreign = repository("foreign/" + type, false);
                var foreignProvider =
                        gitProviderRepository.save(new IdentityProvider(type, "https://foreign-" + type + ".example"));
                foreign.setProviderId(Objects.requireNonNull(foreignProvider.getId()));
                foreign.setNameWithOwner(monitored.getNameWithOwner());
                foreign.setHtmlUrl(foreignProvider.getServerUrl() + "/" + monitored.getNameWithOwner());
                foreign.setNativeId(monitored.getNativeId());
                foreign.setVisibility(Repository.Visibility.PUBLIC);
                foreign.setPrivate(false);
                repositoryRepository.save(foreign);
                var outsider = persistUser("foreign-public-" + type);
                outsider.setProviderId(Objects.requireNonNull(foreignProvider.getId()));
                userRepository.save(outsider);
                record(
                        outsider,
                        ActivityEventType.ISSUE_CREATED,
                        ActivityTargetType.ISSUE,
                        -1,
                        DAY.minusSeconds(60),
                        foreign);
                for (String suffix : List.of("", "/work")) {
                    personRead(outsider, suffix, uri -> uri).isNotFound().expectBody(Void.class);
                }
            }
            assertThat(page().people()).extracting(p -> p.login()).containsExactly(ada.getLogin());
            get("/people", uri -> uri)
                    .isOk()
                    .expectBody(ActivityPeopleDTO.class)
                    .value(result -> assertThat(result.people())
                            .extracting(p -> p.person().login())
                            .containsExactly(ada.getLogin()));
            assertThat(person(ada).repositories())
                    .extracting(r -> r.rowKey())
                    .containsExactly(monitored.getNameWithOwner());
            jdbc.update(
                    "UPDATE repository_to_monitor SET native_id=? WHERE workspace_id=? AND name_with_owner=?",
                    monitored.getNativeId() + 1,
                    workspace.getId(),
                    monitored.getNameWithOwner());
            assertThat(page().repositories()).isEmpty();
            for (String suffix : List.of("", "/work")) {
                personRead(ada, suffix, uri -> uri).isNotFound().expectBody(Void.class);
            }
            jdbc.update(
                    "UPDATE repository_to_monitor SET native_id=? WHERE workspace_id=? AND name_with_owner=?",
                    monitored.getNativeId(),
                    workspace.getId(),
                    monitored.getNameWithOwner());
            var connection = connections
                    .findByProviderAccount(workspace.getId(), IntegrationKind.GITHUB, "9301")
                    .orElseThrow();
            ConnectionFixtures.reachState(connection, ConnectionState.DISCONNECTED);
            connection = connections.saveAndFlush(connection);
            var peer = new Connection(workspace.getId(), IntegrationKind.GITHUB, new GitHubAppConfig(9304L, null));
            ConnectionFixtures.reachState(peer, ConnectionState.ACTIVE);
            connections.saveAndFlush(peer);
            assertThat(page().people()).isEmpty();
            for (ConnectionState state :
                    List.of(ConnectionState.ACTIVE, ConnectionState.DISCONNECTED, ConnectionState.ACTIVE)) {
                ConnectionFixtures.reachState(connection, state);
                connection = connections.saveAndFlush(connection);
                if (state == ConnectionState.ACTIVE) {
                    assertThat(page().people()).isEmpty();
                    var target = repositoryToMonitorRepository
                            .findByWorkspaceIdAndConnectionIdAndNameWithOwnerIgnoreCase(
                                    workspace.getId(), connection.getId(), monitored.getNameWithOwner())
                            .orElseThrow();
                    confirm(
                            observations,
                            syncTargets.beginReadersProof(
                                    workspace.getId(),
                                    target.getId(),
                                    monitored.getNativeId(),
                                    monitored.getProviderId()),
                            true);
                }
                boolean available = state == ConnectionState.ACTIVE;
                assertThat(page().people()).hasSize(available ? 1 : 0);
                get("/people", uri -> uri)
                        .isOk()
                        .expectBody(ActivityPeopleDTO.class)
                        .value(result -> assertThat(result.people()).hasSize(available ? 1 : 0));
                for (String suffix : List.of("", "/work")) {
                    var response = personRead(ada, suffix, uri -> uri);
                    if (available) {
                        response.isOk().expectBody(Void.class);
                    } else {
                        response.isNotFound().expectBody(Void.class);
                    }
                }
            }
        }

        @Test
        void shouldFilterUnavailableWorkBeforePagingAndRecheckAuthorityOnTheNextPage() {
            var older = pullRequest(ada, monitored, work -> work);
            var newer = pullRequest(ada, monitored, work -> work);
            record(ada, ActivityEventType.PULL_REQUEST_OPENED, ActivityTargetType.PULL_REQUEST, older.getId(), DAY);
            record(ada, ActivityEventType.PULL_REQUEST_OPENED, ActivityTargetType.PULL_REQUEST, newer.getId(), DAY);
            var deleted = pullRequest(ada, monitored, work -> {
                work.setDeletedAt(DAY);
                return work;
            });
            var privateWork = pullRequest(ada, unmonitored, work -> work);
            var unlinked = pullRequest(ada, monitored, work -> {
                work.setHtmlUrl("");
                return work;
            });
            for (Long target : List.of(deleted.getId(), privateWork.getId(), unlinked.getId(), Long.MAX_VALUE)) {
                record(
                        ada,
                        ActivityEventType.PULL_REQUEST_OPENED,
                        ActivityTargetType.PULL_REQUEST,
                        target,
                        DAY.plusSeconds(600));
            }
            var first = personWork(ada, uri -> uri.replaceQueryParam("to").queryParam("size", 1));
            var second = personWork(
                    ada,
                    uri -> uri.queryParam("size", 1).queryParam("cursor", Objects.requireNonNull(first.nextCursor())));
            assertThat(List.of(
                            first.content().getFirst().id(),
                            second.content().getFirst().id()))
                    .containsExactlyInAnyOrder("work:" + older.getId(), "work:" + newer.getId());
            assertThat(second.nextCursor()).isNull();
            var remaining = second.content().getFirst().id().equals("work:" + older.getId()) ? older : newer;
            record(
                    ada,
                    ActivityEventType.PULL_REQUEST_MERGED,
                    ActivityTargetType.PULL_REQUEST,
                    remaining.getId(),
                    Instant.now());
            assertThat(personWork(
                                    ada,
                                    uri -> uri.queryParam("size", 1)
                                            .queryParam("cursor", Objects.requireNonNull(first.nextCursor())))
                            .content())
                    .extracting(work -> work.id())
                    .containsExactly(second.content().getFirst().id());
            monitored.setVisibility(Repository.Visibility.PRIVATE);
            monitored.setPrivate(true);
            repositoryRepository.save(monitored);
            personRead(ada, "/work", uri -> uri.queryParam("cursor", Objects.requireNonNull(first.nextCursor())))
                    .isNotFound()
                    .expectBody(Void.class);
        }

        @Test
        void shouldRejectInvalidPublicWorkFiltersRatherThanListEveryKind() {
            var pull = pullRequest(ada, monitored, work -> work);
            record(ada, ActivityEventType.PULL_REQUEST_OPENED, ActivityTargetType.PULL_REQUEST, pull.getId(), DAY);
            for (String size : List.of("0", "101")) {
                personRead(ada, "/work", uri -> uri.queryParam("size", size))
                        .isBadRequest()
                        .expectBody(Void.class);
            }
            for (String kind : List.of("NOT_A_KIND", ActivityKind.COMMENTED.name())) {
                personRead(ada, "/work", uri -> uri.queryParam("kinds", kind))
                        .isBadRequest()
                        .expectBody(Void.class);
            }
            personRead(ada, "/work", uri -> uri.queryParam("cursor", "not-a-cursor"))
                    .isBadRequest()
                    .expectBody(Void.class);
            assertThat(personWork(ada, uri -> uri.queryParam("kinds", ActivityKind.REVIEW_APPROVED.name()))
                            .content())
                    .isEmpty();
        }

        @Test
        void shouldUseCanonicalReviewOccurrencesWithoutEquatingWeeklyAndRangeDistinctCounts() {
            var pull = pullRequest(zoe, monitored, work -> work);
            var approval = review(pull, ada, PullRequestReview.State.APPROVED);
            Instant nextWeek = DAY.plus(Duration.ofDays(7));
            var changes = review(pull, ada, PullRequestReview.State.CHANGES_REQUESTED, nextWeek);
            record(ada, ActivityEventType.REVIEW_APPROVED, ActivityTargetType.REVIEW, approval.getId(), DAY);
            record(
                    ada,
                    ActivityEventType.REVIEW_APPROVED,
                    ActivityTargetType.REVIEW,
                    approval.getId(),
                    nextWeek.plusSeconds(60));
            record(
                    ada,
                    ActivityEventType.REVIEW_CHANGES_REQUESTED,
                    ActivityTargetType.REVIEW,
                    changes.getId(),
                    nextWeek);
            var detail = person(ada);
            assertThat(detail.counts().pullRequestsReviewed()).isEqualTo(1);
            assertThat(detail.weeks()).hasSize(2);
            assertThat(detail.weeks().stream()
                            .mapToLong(week -> week.counts().pullRequestsReviewed())
                            .sum())
                    .isEqualTo(2);
            var work = personWork(ada, uri -> uri).content();
            assertThat(work).singleElement().satisfies(entry -> {
                assertThat(entry.id()).isEqualTo("work:" + pull.getId());
                assertThat(entry.lastOccurredAt()).isEqualTo(nextWeek);
                assertThat(entry.actions())
                        .containsExactlyInAnyOrder(
                                new ActivityActionDTO(ActivityKind.REVIEW_APPROVED, 1),
                                new ActivityActionDTO(ActivityKind.REVIEW_CHANGES_REQUESTED, 1));
            });
        }

        private StatusAssertions personRead(User user, String suffix, Function<UriBuilder, UriBuilder> query) {
            return webTestClient
                    .get()
                    .uri(uri -> query.apply(uri.path("/public/workspaces/{slug}/activity/people/{login}" + suffix)
                                    .queryParam("range", "custom")
                                    .queryParam("from", FROM)
                                    .queryParam("to", TO))
                            .build(workspace.getWorkspaceSlug(), user.getLogin()))
                    .exchange()
                    .expectStatus();
        }

        private PublicActivityPersonDetailDTO person(User user) {
            return Objects.requireNonNull(personRead(user, "", uri -> uri)
                    .isOk()
                    .expectBody(PublicActivityPersonDetailDTO.class)
                    .returnResult()
                    .getResponseBody());
        }

        private CursorPageDTO<PublicActivityWorkDTO> personWork(User user, Function<UriBuilder, UriBuilder> query) {
            return Objects.requireNonNull(personRead(user, "/work", query)
                    .isOk()
                    .expectBody(PUBLIC_WORK_PAGE)
                    .returnResult()
                    .getResponseBody());
        }

        private long connectPublicSource(IdentityProvider provider) {
            boolean gitlab = provider.getType() == IdentityProviderType.GITLAB;
            IntegrationKind kind = gitlab ? IntegrationKind.GITLAB : IntegrationKind.GITHUB;
            ConnectionConfig config = gitlab
                    ? new GitLabConfig(provider.getServerUrl(), 42L, null)
                    : new GitHubAppConfig(9302L, provider.getServerUrl());
            retireScmSources();
            var connection = connections.saveAndFlush(new Connection(workspace.getId(), kind, config));
            ConnectionFixtures.connect(connectionLifecycle, connection);
            monitored.setProviderId(Objects.requireNonNull(provider.getId()));
            monitored.setHtmlUrl(provider.getServerUrl() + "/" + monitored.getNameWithOwner());
            repositoryRepository.saveAndFlush(monitored);
            var monitor = repositoryToMonitorRepository.saveAndFlush(WorkspaceTestFixtures.repositoryMonitor(
                    workspace, connection.getId(), monitored.getNameWithOwner(), monitored.getNativeId()));
            assertThat(monitor.getProviderId()).isEqualTo(provider.getId());
            jdbc.update(
                    "UPDATE repository_to_monitor SET repository_visibility_confirmed_at = statement_timestamp(),"
                            + " public_observation_at = statement_timestamp(), "
                            + WITH_CURRENT_ACCESS + " WHERE workspace_id = ? AND id = ?",
                    workspace.getId(),
                    monitor.getId());
            return monitor.getId();
        }

        /**
         * A sync that brings the actor back and a ledger row that stayed must not show an erased person again, also
         * while the page lists contributors without an account.
         */
        private void assertErasedActivityHidden(User actor) {
            assertThat(page().people()).isEmpty();
            assertThat(jdbc.queryForObject(
                            "SELECT EXISTS(SELECT 1 FROM identity_restriction WHERE provider_id=? AND"
                                    + " provider_user_key=? AND provider_team_id='' AND kind='ERASED')",
                            Boolean.class,
                            actor.getProviderId(),
                            actor.getNativeId().toString()))
                    .isTrue();
            // The person also hid their activity before the erasure. From here, only the erasure hides them.
            jdbc.update(
                    "DELETE FROM identity_restriction WHERE provider_id=? AND provider_user_key=? AND kind<>'ERASED'",
                    actor.getProviderId(),
                    actor.getNativeId().toString());
            var returned = userRepository
                    .findByNativeIdAndProviderId(actor.getNativeId(), actor.getProviderId())
                    .orElseGet(() -> {
                        var synced = persistUser(actor.getLogin());
                        synced.setNativeId(actor.getNativeId());
                        return userRepository.saveAndFlush(synced);
                    });
            UUID refused = record(returned, ActivityEventType.ISSUE_CREATED, ActivityTargetType.ISSUE, -2, DAY);
            assertThat(activityEventRepository.findById(refused))
                    .as("the ledger records nothing for an erased person")
                    .isEmpty();
            var guest = persistUser("guest-without-account");
            UUID stayed = record(guest, ActivityEventType.ISSUE_CREATED, ActivityTargetType.ISSUE, -3, DAY);
            jdbc.update("UPDATE activity_event SET actor_id=? WHERE id=?", returned.getId(), stayed);
            assertThat(page().people()).isEmpty();
            jdbc.update("UPDATE activity_event SET actor_id=? WHERE id=?", guest.getId(), stayed);
            assertThat(page().people()).extracting(person -> person.login()).containsExactly(guest.getLogin());
        }

        private String error(String slug) {
            String body = Objects.requireNonNull(webTestClient
                    .get()
                    .uri("/public/workspaces/{slug}/activity", slug)
                    .exchange()
                    .expectStatus()
                    .isNotFound()
                    .expectHeader()
                    .value("Cache-Control", value -> assertThat(value).doesNotContain("public"))
                    .expectBody(String.class)
                    .returnResult()
                    .getResponseBody());
            // Each response names its own request; everything else must be the same in every case.
            String requestId = "\"requestId\":\"[0-9a-f]{32}\"";
            assertThat(body).containsPattern(requestId);
            return body.replaceFirst(requestId, "");
        }

        private PublicActivityDTO page() {
            return page(uri -> uri);
        }

        @ParameterizedTest
        @ValueSource(booleans = {true, false})
        void shouldLookUpEachPersonByTheirKeyAndNeverReadAllPeople(boolean withoutAccount) {
            record(ada, ActivityEventType.ISSUE_CREATED, ActivityTargetType.ISSUE, -1, DAY);
            everyMemberReads();
            var range = new ActivityPeopleRangeParams("custom", Instant.parse(FROM), Instant.parse(TO));
            var read =
                    reads.measure(() -> peopleService.publicPeople(workspace.getId(), range, Set.of(), withoutAccount));
            // Not the index of the restrictions: the test has almost none, and PostgreSQL then reads them all at once.
            assertThat(plans.indexScans(read.sql()))
                    .filteredOn(scan -> scan.condition().contains("provider_user_key"))
                    .extracting(scan -> scan.index())
                    .contains("ix_identity_person");
            assertThat(plans.fullScans(read.sql()))
                    .extracting(scan -> scan.table())
                    .doesNotContain("identity", "identity_restriction", "account");
        }

        private long helpedInTheList(User person) {
            return page().people().stream()
                    .filter(row -> row.login().equals(person.getLogin()))
                    .findFirst()
                    .orElseThrow()
                    .counts()
                    .peopleHelped();
        }

        private PublicActivityDTO page(Function<UriBuilder, UriBuilder> query) {
            return Objects.requireNonNull(webTestClient
                    .get()
                    .uri(uri -> query.apply(uri.path("/public/workspaces/{slug}/activity")
                                    .queryParam("range", "all")
                                    .queryParam("to", TO))
                            .build(workspace.getWorkspaceSlug()))
                    .exchange()
                    .expectStatus()
                    .isOk()
                    .expectBody(PublicActivityDTO.class)
                    .returnResult()
                    .getResponseBody());
        }
    }

    /**
     * Activity reads a monitored repository only while the signed-in reader may read it on the provider. Another
     * repository leaves the work, the counts, the facets and the repository filter together, whoever else reads it.
     */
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
                @Autowired ItemRepository storedItems) {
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
                    new ItemRegistration(id, ScmItemEvents.REPOSITORY, monitored.getId(), null, null), github);
            var pullItem = items.upsert(
                    new ItemRegistration(id, ScmItemEvents.PULL_REQUEST, pull.getId(), root.itemId(), null));
            var issueItem =
                    items.upsert(new ItemRegistration(id, ScmItemEvents.ISSUE, issue.getId(), root.itemId(), null));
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
                items.upsert(new ItemRegistration(id, ScmItemEvents.PULL_REQUEST, open.getId(), root.itemId(), null));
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

            var projectItem = items.importRoot(
                    new ItemRegistration(id, ScmItemEvents.REPOSITORY, project.getId(), null, null), gitlab);
            var mergeItem = items.upsert(
                    new ItemRegistration(id, ScmItemEvents.PULL_REQUEST, merge.getId(), projectItem.itemId(), null));
            Function<UriBuilder, UriBuilder> allSources =
                    uri -> uri.queryParam("range", "30d").queryParam("repo", "source:*");
            var both = new ArrayList<>(expected);
            both.add(merge.getId());
            for (String endpoint : List.of("/me/work", "/work")) {
                var complete = recent(endpoint + "/list", allSources, ActivityWorkListDTO.class);
                assertThat(complete.content())
                        .extracting(ActivityWorkDTO::id)
                        .containsExactlyInAnyOrderElementsOf(
                                both.stream().map(value -> "work:" + value).toList());
                assertThat(complete.content())
                        .extracting(ActivityWorkDTO::itemId)
                        .doesNotContainNull()
                        .doesNotHaveDuplicates()
                        .contains(
                                Long.toString(pullItem.itemId()),
                                Long.toString(issueItem.itemId()),
                                Long.toString(mergeItem.itemId()));
                var reviewed = complete.content().stream()
                        .filter(row -> Long.toString(pullItem.itemId()).equals(row.itemId()))
                        .findFirst()
                        .orElseThrow();
                assertThat(reviewed.outcome())
                        .as("author review on %s", endpoint)
                        .isNotNull();
                assertThat(Objects.requireNonNull(reviewed.outcome()).resultIds())
                        .containsExactly(result.getId());
                assertThat(complete.content())
                        .filteredOn(row -> !row.equals(reviewed))
                        .allSatisfy(row -> assertThat(row.outcome()).isNull());
                var page = status(endpoint, allSources)
                        .isOk()
                        .expectBody(WORK_PAGE)
                        .returnResult()
                        .getResponseBody();
                assertThat(Objects.requireNonNull(page).content()).isEqualTo(complete.content());
                var occurrences = complete.content().stream()
                        .flatMap(row -> row.occurrences().stream())
                        .map(event -> event.actorId())
                        .toList();
                if (endpoint.equals("/me/work")) {
                    assertThat(occurrences)
                            .containsOnly(caller.getId(), author.getId())
                            .hasSize(10);
                } else {
                    assertThat(occurrences).contains(caller.getId(), author.getId(), ada.getId(), reviewer.getId());
                }
                status(endpoint, uri -> allSources.apply(uri).queryParam("team", "team"))
                        .isNotFound();
                status(endpoint, uri -> allSources.apply(uri).queryParam("repo", monitored.getNameWithOwner()))
                        .isNotFound();
            }
            status("/work", uri -> allSources.apply(uri).queryParam("login", caller.getLogin()))
                    .isNotFound();
            for (String endpoint : List.of("/me", "/people", "/people/" + caller.getId() + "/work")) {
                status(endpoint, allSources).isNotFound();
            }

            var combined = new ArrayList<SourceActivityDTO>();
            String next = null;
            do {
                String cursor = next;
                var page = Objects.requireNonNull(webTestClient
                        .get()
                        .uri(uri -> {
                            var path = uri.path("/workspaces/{slug}/work/activity")
                                    .queryParam("range", "30d")
                                    .queryParam("own", true)
                                    .queryParam("size", 3);
                            if (cursor != null) path.queryParam("cursor", "{cursor}");
                            return cursor == null
                                    ? path.build(workspace.getWorkspaceSlug())
                                    : path.build(workspace.getWorkspaceSlug(), cursor);
                        })
                        .headers(TestAuthUtils.withCurrentUser())
                        .exchange()
                        .expectStatus()
                        .isOk()
                        .expectBody(new ParameterizedTypeReference<CursorPageDTO<SourceActivityDTO>>() {})
                        .returnResult()
                        .getResponseBody());
                combined.addAll(page.content());
                assertThat(combined).hasSizeLessThanOrEqualTo(both.size());
                next = page.nextCursor();
            } while (next != null);
            assertThat(combined)
                    .extracting(row -> Objects.requireNonNull(row.scm()).id())
                    .containsExactlyInAnyOrderElementsOf(
                            both.stream().map(value -> "work:" + value).toList());
            assertThat(combined).allSatisfy(row -> {
                var scm = Objects.requireNonNull(row.scm());
                assertThat(row.itemId()).isEqualTo(scm.itemId());
                assertThat(row.outcome()).isEqualTo(scm.outcome());
                assertThat(row.hasLinkedWork()).isEqualTo(scm.hasLinkedWork());
                if (row.itemId().equals(Long.toString(pullItem.itemId()))
                        || row.itemId().equals(Long.toString(mergeItem.itemId()))) {
                    boolean fromProject = row.itemId().equals(Long.toString(mergeItem.itemId()));
                    var mergedBy = fromProject ? operator : admin;
                    var credited = fromProject ? author : caller;
                    assertThat(scm.occurrences())
                            .filteredOn(event -> event.kind() == ActivityKind.PULL_REQUEST_MERGED)
                            .singleElement()
                            .satisfies(event -> {
                                assertThat(event.actorId()).isEqualTo(credited.getId());
                                assertThat(Objects.requireNonNull(event.actedBy())
                                                .id())
                                        .isEqualTo(mergedBy.getId());
                            });
                    assertThat(row.occurrences())
                            .filteredOn(event -> event.kind().equals("PULL_REQUEST_MERGED"))
                            .singleElement()
                            .satisfies(event -> assertThat(Objects.requireNonNull(event.actor())
                                            .id())
                                    .isEqualTo(mergedBy.getId().toString()));
                }
            });
            webTestClient
                    .get()
                    .uri(
                            "/workspaces/{slug}/work/activity?range=30d&source={source}&own=false",
                            workspace.getWorkspaceSlug(),
                            gitlab)
                    .headers(TestAuthUtils.withCurrentUser())
                    .exchange()
                    .expectStatus()
                    .isOk()
                    .expectBody()
                    .jsonPath("$.content.length()")
                    .isEqualTo(1)
                    .jsonPath("$.content[0].itemId")
                    .isEqualTo(Long.toString(mergeItem.itemId()));

            String itemPath = "/workspaces/{slug}/work/items/{id}";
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
                } else detail.jsonPath("$.outcome").doesNotExist();
                var response = webTestClient
                        .get()
                        .uri(uri -> allSources
                                .apply(uri.path("/workspaces/{slug}/activity/work/list"))
                                .build(workspace.getWorkspaceSlug()))
                        .headers(asMember(reader))
                        .exchange()
                        .expectStatus()
                        .isOk()
                        .expectBody(ActivityWorkListDTO.class)
                        .returnResult();
                var rows = Objects.requireNonNull(response.getResponseBody()).content();
                assertThat(rows).extracting(ActivityWorkDTO::itemId).contains(Long.toString(pullItem.itemId()));
                assertThat(rows).allSatisfy(row -> {
                    if (staff && Long.toString(pullItem.itemId()).equals(row.itemId())) {
                        var shown = Objects.requireNonNull(row.outcome());
                        assertThat(shown.reviewId()).isEqualTo(result.getReviewId());
                        assertThat(Objects.requireNonNull(shown.reviewedPerson())
                                        .displayName())
                                .isEqualTo("Sam Rivera");
                        assertThat(shown.resultIds()).isEmpty();
                    } else assertThat(row.outcome()).isNull();
                });
            }
            var facets = recent("/facets", uri -> uri, ActivityFacetsDTO.class);
            assertThat(facets.repositories())
                    .extracting(repo -> repo.id())
                    .containsExactlyInAnyOrder(monitored.getId(), project.getId());
            assertSelected(github, caller, ada, pull, expected, 8, 4);
            assertSelected(gitlab, author, reviewer, merge, List.of(merge.getId()), 2, 0);
            if (operational) {
                var otherAdmin = persistUser("activity-other-admin");
                ensureMembership(workspace, otherAdmin, WorkspaceRole.ADMIN);
                var ownScenario = new ReviewIntegrationData.Scenario(
                        workspace,
                        accountRepository.findById(accountId(otherAdmin)).orElseThrow(),
                        practice,
                        scenario.item());
                var own = reviews.resultWithCustody(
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
                var shared = webTestClient
                        .get()
                        .uri(uri -> allSources
                                .apply(uri.path("/workspaces/{slug}/activity/work/list"))
                                .build(workspace.getWorkspaceSlug()))
                        .headers(asMember(otherAdmin))
                        .exchange()
                        .expectStatus()
                        .isOk()
                        .expectBody(ActivityWorkListDTO.class)
                        .returnResult();
                assertThat(Objects.requireNonNull(shared.getResponseBody()).content())
                        .filteredOn(row -> Long.toString(pullItem.itemId()).equals(row.itemId()))
                        .singleElement()
                        .satisfies(row -> assertThat(
                                        Objects.requireNonNull(row.outcome()).reviewId())
                                .isEqualTo(result.getReviewId())
                                .isNotEqualTo(own.getReviewId()));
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

        private <T> T recent(String path, Function<UriBuilder, UriBuilder> query, Class<T> type) {
            var result = status(path, query).isOk().expectBody(type).returnResult();
            assertThat(new String(Objects.requireNonNull(result.getResponseBodyContent()), StandardCharsets.UTF_8))
                    .doesNotContain("vault");
            return Objects.requireNonNull(result.getResponseBody());
        }

        private void assertSelected(
                long source,
                User author,
                User reviewer,
                PullRequest change,
                List<Long> expected,
                int actions,
                int open) {
            Function<UriBuilder, UriBuilder> scope =
                    uri -> uri.queryParam("range", "30d").queryParam("repo", "source:" + source);
            var me = recent("/me", scope, ActivityPersonDetailDTO.class);
            assertThat(me.person().id()).isEqualTo(author.getId());
            assertThat(me.counts().contributions()).isEqualTo(expected.size());
            var people = recent("/people", scope, ActivityPeopleDTO.class);
            assertThat(people.people())
                    .extracting(row -> row.person().id(), row -> row.counts().contributions())
                    .containsExactlyInAnyOrder(
                            tuple(author.getId(), (long) expected.size()), tuple(reviewer.getId(), 1L));
            assertThat(people.actionSeries().days().stream()
                            .flatMap(day -> day.actions().stream())
                            .mapToInt(ActivityActionDTO::count)
                            .sum())
                    .isEqualTo(actions + 1);
            var mine = recent("/me/work/list", scope, ActivityWorkListDTO.class);
            var byLogin = status("/work", uri -> scope.apply(uri).queryParam("login", author.getLogin()))
                    .isOk()
                    .expectBody(WORK_PAGE)
                    .returnResult()
                    .getResponseBody();
            assertThat(Objects.requireNonNull(byLogin).content())
                    .extracting(ActivityWorkDTO::id)
                    .containsExactlyElementsOf(
                            mine.content().stream().map(ActivityWorkDTO::id).toList());
            var all = recent("/work/list", scope, ActivityWorkListDTO.class);
            for (var page : List.of(mine, all)) {
                assertThat(page.content())
                        .extracting(ActivityWorkDTO::id)
                        .containsExactlyInAnyOrderElementsOf(
                                expected.stream().map(id -> "work:" + id).toList());
                assertThat(page.content())
                        .filteredOn(row -> row.hasLinkedWork())
                        .hasSize(open == 0 ? 0 : 2);
            }
            assertThat(mine.content())
                    .flatExtracting(ActivityWorkDTO::occurrences)
                    .extracting(event -> event.actorId())
                    .hasSize(actions)
                    .containsOnly(author.getId());
            assertThat(all.content())
                    .filteredOn(row -> row.id().equals("work:" + change.getId()))
                    .flatExtracting(ActivityWorkDTO::occurrences)
                    .extracting(event -> event.kind(), event -> event.actorId())
                    .containsExactly(
                            tuple(ActivityKind.PULL_REQUEST_MERGED, author.getId()),
                            tuple(ActivityKind.REVIEW_APPROVED, reviewer.getId()),
                            tuple(ActivityKind.PULL_REQUEST_OPENED, author.getId()));
            var current = recent("/me/open-work", uri -> uri.queryParam("source", source), OpenWorkDTO.class);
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
            var imported = new HashMap<Long, String>();
            for (var connection : List.of(first, second)) {
                var root = items.importRoot(
                        new ItemRegistration(workspace.getId(), ScmItemEvents.REPOSITORY, project.getId(), null, null),
                        connection);
                var item = items.upsert(new ItemRegistration(
                        workspace.getId(), ScmItemEvents.PULL_REQUEST, shared.getId(), root.itemId(), null));
                imported.put(connection, Long.toString(item.itemId()));
            }
            var hidden = pullRequest(other, project, work -> work);
            var visible = pullRequest(reader, sibling, work -> work);
            jdbc.update(COMPLETE_HISTORY + " AND connection_id=?", workspace.getId(), first);
            openedOn(first, project, shared, reader, DAY);
            openedOn(second, project, shared, reader, DAY);
            openedOn(second, project, hidden, other, DAY.minusSeconds(1));
            openedOn(second, sibling, visible, reader, DAY.plusSeconds(1));

            var path = project.getNameWithOwner();
            var firstKey = "source:" + first;
            var secondKey = "source:" + second;
            Function<UriBuilder, UriBuilder> all = uri -> uri.queryParam("repo", "source:*");
            Function<UriBuilder, UriBuilder> selected = uri -> uri.queryParam("repo", secondKey, path);
            assertThat(repositoryKeys()).filteredOn(path::equals).hasSize(2);
            get("/people", uri -> uri.queryParam("repo", path)).isNotFound().expectBody(Void.class);
            get("/people", uri -> uri.queryParam("repo", firstKey, sibling.getNameWithOwner()))
                    .isNotFound()
                    .expectBody(Void.class);
            var detail = Objects.requireNonNull(get("/me", selected)
                    .isOk()
                    .expectBody(ActivityPersonDetailDTO.class)
                    .returnResult()
                    .getResponseBody());
            assertThat(detail.counts().contributions()).isEqualTo(1);
            assertSource(detail.person().reference(), second);
            assertSource(detail.repositories().getFirst().repository().reference(), second);
            assertThat(workList("/me/work/list", selected).content())
                    .extracting(ActivityWorkDTO::itemId)
                    .containsExactly(imported.get(second));
            assertThat(members(selected))
                    .extracting(row -> row.person().id())
                    .containsExactlyInAnyOrder(reader.getId(), other.getId());
            assertThat(work(all).content())
                    .extracting(ActivityWorkDTO::id)
                    .containsExactly("work:" + visible.getId(), "work:" + shared.getId(), "work:" + hidden.getId());
            var both = workList("/me/work/list", all);
            assertThat(both.content())
                    .flatExtracting(ActivityWorkDTO::occurrences)
                    .hasSize(2);
            assertThat(both.coverage()).isEqualTo(new ActivityCoverageDTO(null, 0, 2));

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
            get("/people", uri -> uri.queryParam("repo", path)).isNotFound().expectBody(Void.class);
            for (var endpoint : List.of("/me", "/people", "/work", "/me/work/list")) {
                get(endpoint, selected).isNotFound().expectBody(Void.class);
            }
            for (var suffix : List.of("", "/work", "/work/list")) {
                get("/people/" + other.getId() + suffix, uri -> uri.queryParam("repo", secondKey))
                        .isNotFound()
                        .expectBody(Void.class);
            }
            for (var key : List.of(firstKey, secondKey)) {
                long expected = key.equals(firstKey) ? first : second;
                var item = key.equals(firstKey) ? shared : visible;
                Function<UriBuilder, UriBuilder> only = uri -> uri.queryParam("repo", key);
                var people = Objects.requireNonNull(get("/people", only)
                        .isOk()
                        .expectBody(ActivityPeopleDTO.class)
                        .returnResult()
                        .getResponseBody());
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
                var byLogin = work(uri -> only.apply(uri).queryParam("login", reader.getLogin()));
                assertThat(byLogin.content()).singleElement().satisfies(row -> {
                    assertThat(row.id()).isEqualTo("work:" + item.getId());
                    assertSource(Objects.requireNonNull(row.work()).reference(), expected);
                    assertSource(row.people().getFirst().reference(), expected);
                    assertThat(row.occurrences()).hasSize(1);
                });
                var open = recent("/me/open-work", uri -> uri.queryParam("source", expected), OpenWorkDTO.class);
                assertThat(open.pullRequests().content()).singleElement().satisfies(row -> {
                    assertThat(row.id()).isEqualTo(item.getId());
                    assertSource(row.reference(), expected);
                });
            }
            var page = work(uri -> all.apply(uri).queryParam("size", 1));
            assertSource(
                    Objects.requireNonNull(page.content().getFirst().work()).reference(), second);
            var last = work(uri -> all.apply(uri).queryParam("cursor", Objects.requireNonNull(page.nextCursor())));
            assertThat(last.content()).singleElement().satisfies(row -> {
                assertThat(row.id()).isEqualTo("work:" + shared.getId());
                assertThat(row.itemId()).isEqualTo(imported.get(first));
                assertSource(Objects.requireNonNull(row.work()).reference(), first);
                assertThat(row.occurrences()).hasSize(1);
            });
            var remaining = workList("/work/list", all);
            assertThat(remaining.content())
                    .flatExtracting(ActivityWorkDTO::occurrences)
                    .hasSize(2);
            assertThat(remaining.coverage()).isEqualTo(new ActivityCoverageDTO(DAY, 1, 2));
            listed(project, REPORTER, List.of(reader));
            assertThat(members(selected))
                    .extracting(row -> row.person().id())
                    .containsExactlyInAnyOrder(reader.getId(), other.getId());
        }

        private static void assertSource(ProviderReference reference, long connection) {
            assertThat(reference)
                    .isInstanceOfSatisfying(
                            ProviderReference.Visible.class,
                            visible -> assertThat(visible.origin().sourceKey()).isEqualTo(Long.toString(connection)));
        }

        @Test
        void shouldKeepActionsAndPeopleOnTheSelectedReadableSource() {
            var github = "source:" + WorkspaceTestFixtures.sourceId(workspace.getId());
            var provider = ensureGitLabProvider();
            long source = addGitLabSource(provider);
            var gitlab = "source:" + source;
            var reader = on(provider, caller);
            var author = on(provider, ada);
            var project = repository("activity-group/widgets", false, provider);
            repositoryToMonitorRepository.saveAndFlush(WorkspaceTestFixtures.repositoryMonitor(
                    workspace, source, project.getNameWithOwner(), project.getNativeId()));
            restricted.add(project.getId());
            listed(project, REPORTER, List.of(reader, author));
            record(ada, ActivityEventType.ISSUE_CREATED, ActivityTargetType.ISSUE, -1L, DAY);
            record(author, ActivityEventType.COMMENT_CREATED, ActivityTargetType.ISSUE_COMMENT, -2L, DAY, project);
            record(author, ActivityEventType.COMMENT_CREATED, ActivityTargetType.ISSUE_COMMENT, -3L, DAY, project);
            everyMemberReads();

            var range = new ActivityPeopleRangeParams("custom", Instant.parse(FROM), Instant.parse(TO));
            var issues = peopleService.people(workspace.getId(), range, null, Set.of(github));
            var comments = peopleService.people(workspace.getId(), range, null, Set.of(gitlab));
            var sources = grouped.people(workspace.getId(), range, null);
            assertThat(sources).hasSize(2);
            assertThat(sources)
                    .extracting(row -> row.people().actionSeries())
                    .containsExactlyInAnyOrder(issues.actionSeries(), comments.actionSeries());
            assertThat(sources).extracting(row -> row.source()).doesNotHaveDuplicates();
            assertThat(issues.people()).extracting(row -> row.person().id()).containsExactly(ada.getId());
            assertThat(comments.people()).extracting(row -> row.person().id()).containsExactly(author.getId());
            assertThat(issues.actionSeries().days())
                    .flatExtracting(ActivityActionBucketDTO::actions)
                    .containsExactly(new ActivityActionDTO(ActivityKind.ISSUE_OPENED, 1));
            assertThat(comments.actionSeries().days())
                    .flatExtracting(ActivityActionBucketDTO::actions)
                    .containsExactly(new ActivityActionDTO(ActivityKind.COMMENTED, 2));
            assertThat(peopleService
                            .person(workspace.getId(), author.getId(), range, null, Set.of(gitlab))
                            .actionSeries())
                    .isEqualTo(comments.actionSeries());

            listed(project, GUEST, List.of(reader));
            assertThat(grouped.people(workspace.getId(), range, null))
                    .extracting(row -> row.people().actionSeries())
                    .containsExactly(issues.actionSeries());
            for (var endpoint : List.of("/people", "/people/" + author.getId())) {
                get(endpoint, uri -> uri.queryParam("repo", gitlab))
                        .isNotFound()
                        .expectBody(Void.class);
            }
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
         * A person whose only work is in a repository that a member may not read looks the same as a person who does
         * not exist, on every person read. Once every member may read the repository, the person shows.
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
            long unknown = Long.MAX_VALUE;

            for (long person : List.of(outsider.getId(), unknown)) {
                get("/people/" + person, uri -> uri).isNotFound().expectBody(Void.class);
                get("/people/" + person + "/work", uri -> uri).isNotFound().expectBody(Void.class);
            }

            listed(restrictedRepository, "READ", List.of(caller));

            get("/people/" + outsider.getId(), uri -> uri).isOk().expectBody(Void.class);
            get("/people/" + outsider.getId() + "/work", uri -> uri).isOk().expectBody(Void.class);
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

            assertSoftly(softly -> {
                softly.assertThat(repositoryKeys())
                        .as("the repositories that every member may read")
                        .doesNotContain(privateRepository.getNameWithOwner());
                softly.assertThat(reviewRequests(caller)).containsExactlyInAnyOrder(shown, published);
                softly.assertThat(reviewRequests(ada)).containsExactly(adasPublished);
            });
            openWorkStatus(headers -> headers.setBearerAuth("mock-jwt-member-" + withoutLink))
                    .isNotFound()
                    .expectBody(Void.class);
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
            String shownEntry = "work:" + shown.getId();
            String hiddenEntry = "work:" + hidden.getId();

            assertSoftly(softly -> {
                softly.assertThat(entries(work(uri -> uri)))
                        .as("everyone's work")
                        .contains(shownEntry)
                        .doesNotContain(hiddenEntry);
                softly.assertThat(entries(work(uri -> uri.queryParam("login", author.getLogin()))))
                        .as("one member's work")
                        .contains(shownEntry)
                        .doesNotContain(hiddenEntry);
                softly.assertThat(entries(Objects.requireNonNull(get("/people/" + author.getId() + "/work", uri -> uri)
                                .isOk()
                                .expectBody(WORK_PAGE)
                                .returnResult()
                                .getResponseBody())))
                        .as("a person's work")
                        .contains(shownEntry)
                        .doesNotContain(hiddenEntry);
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
                softly.assertThat(filterStatus(restrictedRepository))
                        .as("narrowing to the repository")
                        .isEqualTo(404);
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

            assertThat(entries(work(uri -> uri))).contains(shownEntry, hiddenEntry);
            assertThat(repositoryKeys()).contains(readable.getNameWithOwner(), restrictedRepository.getNameWithOwner());
            assertThat(filterStatus(restrictedRepository)).isEqualTo(200);
        }

        private List<String> entries(CursorPageDTO<ActivityWorkDTO> page) {
            return page.content().stream().map(ActivityWorkDTO::id).toList();
        }

        private int filterStatus(Repository repository) {
            return webTestClient
                    .get()
                    .uri(uri -> uri.path("/workspaces/{slug}/activity/work")
                            .queryParam("repo", repository.getNameWithOwner())
                            .queryParam("from", FROM)
                            .queryParam("to", TO)
                            .build(workspace.getWorkspaceSlug()))
                    .headers(TestAuthUtils.withCurrentUser())
                    .exchange()
                    .expectBody(Void.class)
                    .returnResult()
                    .getStatus()
                    .value();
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
            var before = reads.measure(() -> peopleService.people(workspace.getId(), range, null, Set.of()));
            List<Long> added = new ArrayList<>();
            for (int i = 0; i < 20; i++) {
                User outside = persistUser("scale-contributor-" + i);
                added.add(outside.getId());
                record(outside, ActivityEventType.ISSUE_CREATED, ActivityTargetType.ISSUE, -1000L - i, DAY, monitored);
            }
            everyMemberReads();
            var after = reads.measure(() -> peopleService.people(workspace.getId(), range, null, Set.of()));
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
            var result = peopleService.people(
                    workspace.getId(),
                    new ActivityPeopleRangeParams("custom", Instant.parse(FROM), Instant.parse(TO)),
                    null,
                    Set.of());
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
            automationService.classify(workspace.getId(), machine.getId(), true);
            everyMemberReads();
            var classified = peopleService.people(workspace.getId(), range, null, Set.of());
            assertThat(classified.people()).extracting(p -> p.person().id()).doesNotContain(machine.getId());
            assertThat(classified.automation())
                    .filteredOn(p -> p.person().id().equals(machine.getId()))
                    .singleElement()
                    .extracting(ActivityPersonDTO::kind)
                    .isEqualTo(ActivityContributorKind.AUTOMATION);
            assertThat(peopleService
                            .person(workspace.getId(), machine.getId(), range, null, Set.of())
                            .kind())
                    .isEqualTo(ActivityContributorKind.AUTOMATION);
            assertThat(jdbc.queryForList(
                            "SELECT entity_type FROM config_audit_event WHERE workspace_id=? AND entity_id=?",
                            String.class,
                            workspace.getId(),
                            machine.getId().toString()))
                    .contains("ACTIVITY_AUTOMATION");
            automationService.classify(workspace.getId(), machine.getId(), false);
            assertThat(peopleService
                            .people(workspace.getId(), range, null, Set.of())
                            .people())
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

            assertThatThrownBy(() -> automationService.classify(workspace.getId(), machine.getId(), true))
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
        void shouldRejectAutomationChangesWhenCallerIsOnlyAMember() {
            webTestClient
                    .patch()
                    .uri(
                            "/workspaces/{slug}/activity/people/{userId}/automation?treatAsAutomation=true",
                            workspace.getWorkspaceSlug(),
                            ada.getId())
                    .headers(TestAuthUtils.withCurrentUser())
                    .exchange()
                    .expectStatus()
                    .isForbidden()
                    .expectBody(Void.class);
        }

        @Test
        void shouldKeepOtherWorkspaceEventsOutOfPeopleAndRejectUnknownRepositoryKeys() {
            record(ada, ActivityEventType.ISSUE_CREATED, ActivityTargetType.ISSUE, -1L, DAY, monitored);
            var range = new ActivityPeopleRangeParams("custom", Instant.parse(FROM), Instant.parse(TO));
            var other = createWorkspace("other-activity", "Other activity", "other-org", AccountType.ORG, zoe);
            assertThat(peopleService
                            .people(other.getId(), range, null, Set.of())
                            .people())
                    .isEmpty();
            assertThatThrownBy(() ->
                            peopleService.people(other.getId(), range, null, Set.of(monitored.getNameWithOwner())))
                    .isInstanceOf(EntityNotFoundException.class);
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
                record(ada, ActivityEventType.REVIEW_COMMENT_CREATED, ActivityTargetType.REVIEW_COMMENT, -i, monday);
            }
            record(zoe, ActivityEventType.ISSUE_CREATED, ActivityTargetType.ISSUE, -2L, monday);
            record(ada, ActivityEventType.ISSUE_CREATED, ActivityTargetType.ISSUE, -3L, monday.plusSeconds(1));
            everyMemberReads();

            var range = new ActivityPeopleRangeParams("custom", DAY, monday.plusSeconds(1));
            var series = peopleService
                    .person(workspace.getId(), ada.getId(), range, null, Set.of())
                    .actionSeries();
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
            var measured = reads.measure(() -> peopleService.people(
                    workspace.getId(),
                    new ActivityPeopleRangeParams("custom", Instant.parse(FROM), Instant.parse(TO)),
                    null,
                    Set.of()));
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
            var people = peopleService.people(workspace.getId(), range, null, Set.of());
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
            automationService.classify(workspace.getId(), botId, true);
            assertThat(peopleService
                            .people(workspace.getId(), range, null, Set.of())
                            .automation())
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
            var people = peopleService.people(
                    workspace.getId(),
                    new ActivityPeopleRangeParams("custom", Instant.parse(FROM), Instant.parse(TO)),
                    null,
                    Set.of());
            assertThat(people.people()).extracting(p -> p.person().id()).doesNotContain(ada.getId());
        }
    }

    @Test
    void shouldReadFullHistoryWhenAllTimeIsSelected() {
        Instant old = DAY.minus(Duration.ofDays(3650));
        record(ada, ActivityEventType.ISSUE_CREATED, ActivityTargetType.ISSUE, -908L, old, monitored);
        var response = Objects.requireNonNull(status("/people", uri -> uri.queryParam("range", "all"))
                .isOk()
                .expectBody(ActivityPeopleDTO.class)
                .returnResult()
                .getResponseBody());
        assertThat(response.from()).isEqualTo(old);
        assertThat(response.people())
                .filteredOn(person -> person.person().id().equals(ada.getId()))
                .singleElement()
                .satisfies(person -> assertThat(person.counts().contributions()).isEqualTo(1));
    }

    @Test
    void shouldCountReviewsWithoutAnAuthorInBothPeopleAndWork() {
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
        assertThat(work(uri -> uri).content())
                .singleElement()
                .satisfies(row ->
                        assertThat(row.actions()).contains(new ActivityActionDTO(ActivityKind.REVIEW_APPROVED, 1)));
    }

    @Test
    void shouldKeepASourceOnEachMemberReadAndRejectAnotherConnection() {
        record(caller, ActivityEventType.ISSUE_CREATED, ActivityTargetType.ISSUE, -1L, DAY);
        var source = WorkspaceTestFixtures.sourceId(workspace.getId());
        var selector = "source:" + source;
        get("/me/open-work", uri -> uri.queryParam("source", source))
                .isOk()
                .expectBody()
                .returnResult();
        get("/me/open-work", uri -> uri.queryParam("source", "0")).isNotFound().expectBody(Void.class);
        for (String endpoint : List.of("/me", "/me/work", "/me/work/list", "/people", "/work", "/work/list")) {
            get(endpoint, uri -> uri.queryParam("repo", selector, monitored.getNameWithOwner()))
                    .isOk()
                    .expectBody()
                    .returnResult();
            get(endpoint, uri -> uri.queryParam("repo", "source:0"))
                    .isNotFound()
                    .expectBody(Void.class);
            get(endpoint, uri -> uri.queryParam("repo", selector, "source:0"))
                    .isNotFound()
                    .expectBody(Void.class);
        }
        get("/people", uri -> uri.queryParam("repo", selector, unmonitored.getNameWithOwner()))
                .isNotFound()
                .expectBody(Void.class);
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
        var detail = Objects.requireNonNull(get("/me", uri -> uri)
                .isOk()
                .expectBody(ActivityPersonDetailDTO.class)
                .returnResult()
                .getResponseBody());
        assertThat(detail.person().id()).isEqualTo(caller.getId());
        assertThat(detail.counts().contributions()).isEqualTo(1);
        get("/me/work", uri -> uri)
                .isOk()
                .expectBody(WORK_PAGE)
                .value(page -> assertThat(page.content()).hasSize(1));
    }

    @Test
    void shouldHideAnotherMembersWorkOnEveryPersonReadPath() {
        var issue = issue(monitored, Issue.State.OPEN, ada);
        record(ada, ActivityEventType.ISSUE_CREATED, ActivityTargetType.ISSUE, issue.getId(), DAY);
        workspaceMembershipService.updateMemberVisibility(
                workspace.getId(), workspaceMembershipService.accountIdForUser(ada.getId()), true);
        get("/people/" + ada.getId(), uri -> uri).isNotFound().expectBody(Void.class);
        get("/people/" + ada.getId() + "/work", uri -> uri).isNotFound().expectBody(Void.class);
        get("/work", uri -> uri.queryParam("login", ada.getLogin()))
                .isNotFound()
                .expectBody(Void.class);
    }

    @Test
    void shouldLeaveAHiddenMemberOutOfThePeopleAndTheTimelineUntilShownAgain() {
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
        assertThat(work(uri -> uri).content())
                .extracting(ActivityWorkDTO::id)
                .contains("work:" + shownIssue.getId())
                .doesNotContain("work:" + hiddenIssue.getId());
        assertThat(workList("/work/list", uri -> uri).content())
                .extracting(ActivityWorkDTO::id)
                .contains("work:" + shownIssue.getId())
                .doesNotContain("work:" + hiddenIssue.getId());
        get("/people/" + ada.getId() + "/work/list", uri -> uri).isNotFound();

        workspaceMembershipService.updateMemberVisibility(workspace.getId(), account, false);
        assertThat(members(uri -> uri)).extracting(row -> row.person().id()).contains(ada.getId(), zoe.getId());
        assertThat(work(uri -> uri).content())
                .extracting(ActivityWorkDTO::id)
                .contains("work:" + hiddenIssue.getId(), "work:" + shownIssue.getId());
    }

    @Test
    void shouldReturnZeroCountsForOwnActivityBeforeTheFirstContribution() {
        var caller = userRepository
                .findByLoginAndProviderId(
                        "mentor", Objects.requireNonNull(ensureGitHubProvider().getId()))
                .orElseThrow();
        workspaceMembershipService.updateMemberVisibility(
                workspace.getId(), workspaceMembershipService.accountIdForUser(caller.getId()), true);
        get("/me", uri -> uri).isOk().expectBody(ActivityPersonDetailDTO.class).value(detail -> {
            assertThat(detail.counts().contributions()).isZero();
            assertThat(detail.weeks()).isEmpty();
        });
    }

    @Test
    void shouldDenyEveryAnonymousActivityReadEvenWhenTheWorkspacePublicActivityEnabled() {
        workspace.setPublicActivityEnabled(true);
        workspaceRepository.save(workspace);
        for (String path : List.of(
                "/facets",
                "/people",
                "/people/" + ada.getId(),
                "/people/" + ada.getId() + "/work",
                "/work",
                "/me/open-work")) {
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
        var selected = peopleService.people(
                workspace.getId(),
                new ActivityPeopleRangeParams("custom", Instant.parse(FROM), Instant.parse(TO)),
                null,
                Set.of(monitored.getNameWithOwner()));
        assertThat(selected.highlights().firstContributors())
                .contains(ada.getId())
                .doesNotContain(zoe.getId());
        assertThat(selected.coverage().since()).isEqualTo(old.plus(Duration.ofDays(1000)));
        assertThat(selected.coverage().completeRepositories()).isEqualTo(1);
        assertThat(selected.coverage().totalRepositories()).isEqualTo(1);
        everyMemberReads();
        var all = peopleService.people(
                workspace.getId(),
                new ActivityPeopleRangeParams("all", null, null),
                null,
                Set.of(monitored.getNameWithOwner()));
        assertThat(all.from()).isEqualTo(selected.coverage().since());
        assertThat(all.highlights().firstContributors()).isEmpty();
        jdbc.update(
                "UPDATE repository_to_monitor SET issue_backfill_high_water_mark=NULL WHERE workspace_id=?",
                workspace.getId());
        everyMemberReads();
        var incomplete = peopleService.people(
                workspace.getId(),
                new ActivityPeopleRangeParams("custom", Instant.parse(FROM), Instant.parse(TO)),
                null,
                Set.of(monitored.getNameWithOwner()));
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
        var people = peopleService.people(
                workspace.getId(),
                new ActivityPeopleRangeParams("custom", Instant.parse(FROM), Instant.parse(TO)),
                null,
                Set.of(monitored.getNameWithOwner()));

        assertThat(people.people()).extracting(row -> row.person().id()).doesNotContain(elsewhere.getId());
        assertThat(people.people())
                .filteredOn(row -> row.person().id().equals(ada.getId()))
                .singleElement()
                .satisfies(row -> {
                    assertThat(row.counts().contributions()).isEqualTo(1);
                    assertThat(row.firstContributionAt()).isEqualTo(before);
                });
        everyMemberReads();
        var detail = peopleService.person(
                workspace.getId(),
                ada.getId(),
                new ActivityPeopleRangeParams("custom", Instant.parse(FROM), Instant.parse(TO)),
                null,
                Set.of(monitored.getNameWithOwner()));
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

            assertThat(work(uri -> uri).content())
                    .singleElement()
                    .satisfies(entry -> assertThat(entry.actions())
                            .extracting(ActivityActionDTO::kind, ActivityActionDTO::count)
                            .containsExactly(tuple(ActivityKind.PULL_REQUEST_MERGED, 1)));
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
            var events = new EveryActivityEvent(
                    workspace.getId(),
                    Objects.requireNonNull(RepositoryRef.from(monitored)),
                    ada.getId(),
                    zoe.getId(),
                    pull.getId(),
                    issue.getId(),
                    review(pull, zoe, PullRequestReview.State.APPROVED).getId(),
                    comment(pull, zoe).getId(),
                    -171L,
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
        void shouldNotOpenAPageThatWouldBeEmpty() {
            User outsider = persistUser("hidden-kinds-only");
            // Keep the repository in the filter even when the outsider has no shown act.
            record(ada, ActivityEventType.ISSUE_CREATED, ActivityTargetType.ISSUE, -187L, DAY);
            recordEachKindNotShown(outsider, DAY, monitored);
            for (String suffix : List.of("", "/work")) {
                get("/people/" + outsider.getId() + suffix, uri -> uri)
                        .isNotFound()
                        .expectBody(Void.class);
            }

            record(outsider, ActivityEventType.ISSUE_CREATED, ActivityTargetType.ISSUE, -181L, DAY);
            for (String suffix : List.of("", "/work")) {
                get("/people/" + outsider.getId() + suffix, uri -> uri).isOk().expectBody(Void.class);
            }
        }

        @Test
        void shouldDateTheStartOfActivityByTheFirstEventThatItShows() {
            jdbc.update(
                    "UPDATE repository_to_monitor SET issue_backfill_high_water_mark=0,"
                            + " pull_request_backfill_high_water_mark=0 WHERE workspace_id=?",
                    workspace.getId());
            recordEachKindNotShown(ada, DAY.minus(Duration.ofDays(90)), monitored);
            var withoutAct = allTime();
            assertThat(withoutAct.coverage().since()).isNull();
            assertThat(withoutAct.people()).isEmpty();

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

        /** The work list reads these people, and drops one without a shown act itself, so no response tells them apart. */
        @Test
        void shouldReadTheWorkOfOnlyThePeopleWithAnEventThatItShows() {
            recordEachKindNotShown(zoe, DAY, monitored);
            record(ada, ActivityEventType.ISSUE_CREATED, ActivityTargetType.ISSUE, -186L, DAY);

            var scope = monitoredScope();
            var day = new TimeRange(DAY.minus(Duration.ofDays(1)), DAY.plus(Duration.ofDays(1)));

            assertThat(peopleQueries.findActorIds(scope, day)).containsExactly(ada.getId());
        }

        private ActivityPeopleDTO allTime() {
            return Objects.requireNonNull(status("/people", uri -> uri.queryParam("range", "all"))
                    .isOk()
                    .expectBody(ActivityPeopleDTO.class)
                    .returnResult()
                    .getResponseBody());
        }
    }

    private ActivityScope monitoredScope() {
        var imports = new HashSet<ActivityScope.Import>();
        for (var row : repositoryRepository.findMonitoredRepositories(workspace.getId())) {
            imports.add(new ActivityScope.Import(
                    row.getMonitorId(), row.getConnectionId(), row.getProviderId(), row.getId()));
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

        @ParameterizedTest
        @ValueSource(booleans = {true, false})
        void shouldCoverFromTheFirstEventOfACompleteRepositoryWhenAnIncompleteOneStartsEarlier(boolean publicOnly) {
            incomplete(other);
            Instant early = DAY.minus(Duration.ofDays(400));
            record(ada, ActivityEventType.ISSUE_CREATED, ActivityTargetType.ISSUE, -1, early, other);
            record(ada, ActivityEventType.ISSUE_CREATED, ActivityTargetType.ISSUE, -2, DAY);

            var scope = scope(publicOnly);

            assertThat(peopleQueries.findEarliest(scope)).isEqualTo(early);
            assertThat(peopleQueries.coverage(scope)).isEqualTo(new ActivityCoverageDTO(DAY, 1, 2));
        }

        @ParameterizedTest
        @ValueSource(booleans = {true, false})
        void shouldCoverFromNoDateWhenNoRepositoryIsComplete(boolean publicOnly) {
            incomplete(monitored);
            incomplete(other);
            record(ada, ActivityEventType.ISSUE_CREATED, ActivityTargetType.ISSUE, -1, DAY);

            assertThat(peopleQueries.coverage(scope(publicOnly))).isEqualTo(new ActivityCoverageDTO(null, 0, 2));
        }

        @ParameterizedTest
        @ValueSource(booleans = {true, false})
        void shouldHaveNoDateWhenACompleteRepositoryHasNoShownEvent(boolean publicOnly) {
            recordEachKindNotShown(ada, DAY, monitored);
            if (publicOnly) {
                record(ada, ActivityEventType.COMMENT_CREATED, ActivityTargetType.ISSUE_COMMENT, -1, DAY);
            }

            var scope = scope(publicOnly);

            assertThat(peopleQueries.findEarliest(scope)).isNull();
            assertThat(peopleQueries.coverage(scope)).isEqualTo(new ActivityCoverageDTO(null, 2, 2));
        }

        @ParameterizedTest
        @ValueSource(booleans = {true, false})
        void shouldNotStartAtAnEarlierEventOfTheRepositoryInAnotherWorkspace(boolean publicOnly) {
            var elsewhere =
                    createWorkspace("first-date-other", "Other", "first-date-org", AccountType.ORG, persistUser("fd"));
            store(ada.getId(), elsewhere.getId(), DAY.minus(Duration.ofDays(400)));
            record(ada, ActivityEventType.ISSUE_CREATED, ActivityTargetType.ISSUE, -2, DAY);

            assertStartsAt(DAY, publicOnly);
        }

        @ParameterizedTest
        @ValueSource(booleans = {true, false})
        void shouldNotStartAtAnEventWithoutAPerson(boolean publicOnly) {
            store(null, workspace.getId(), DAY.minus(Duration.ofDays(400)));
            record(ada, ActivityEventType.ISSUE_CREATED, ActivityTargetType.ISSUE, -2, DAY);

            assertStartsAt(DAY, publicOnly);
        }

        /** Each new event is the earliest, so no fixed order of the repositories and kinds finds all of them first. */
        @ParameterizedTest
        @ValueSource(booleans = {true, false})
        void shouldStartAtTheEarliestEventOfEveryRepositoryAndKind(boolean publicOnly) {
            var kinds = publicOnly ? PublicActivityPersonDetailDTO.SUPPORTED_KINDS : List.of(ActivityKind.values());
            Instant at = DAY;
            for (var kind : kinds) {
                for (var repository : List.of(monitored, other)) {
                    at = at.minus(Duration.ofDays(1));
                    record(ada, kind.eventType(), ActivityTargetType.PULL_REQUEST, -1, at, repository);

                    assertStartsAt(at, publicOnly);
                }
            }
        }

        private void assertStartsAt(Instant first, boolean publicOnly) {
            var scope = scope(publicOnly);
            assertThat(peopleQueries.findEarliest(scope)).isEqualTo(first);
            assertThat(peopleQueries.coverage(scope).since()).isEqualTo(first);
        }

        private ActivityScope scope(boolean publicOnly) {
            var scope = monitoredScope();
            return publicOnly ? scope.published(ActivityScope.WithoutAccount.SHOWN) : scope;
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

    /** Whom an admin may mark as automation, and whose objection to public activity they may record. */
    @Nested
    class Classification {
        @ParameterizedTest
        @ValueSource(
                strings = {
                    "git_commit.author_id",
                    "git_commit.committer_id",
                    "commit_contributor.user_id",
                    "issue.author_id",
                    "issue_comment.author_id",
                    "pull_request_review.author_id",
                    "pull_request_review_comment.author_id",
                    "pull_request_review_thread.resolved_by_id"
                })
        void shouldAcceptAPersonOfWhomOnlyThisWorkIsStored(String column) {
            User person = persistUser("stored-work-only");
            User elsewhere = persistUser("stored-elsewhere-only");
            storeWork(monitored, column, person);
            storeWork(unmonitored, column, elsewhere);
            var other = createWorkspace(
                    "classify-other", "Other", "classify-other-org", AccountType.ORG, persistUser("classify-owner"));

            assertRefused(other.getId(), person);
            assertRefused(workspace.getId(), elsewhere);
            assertAccepted(person);
        }

        @Test
        void shouldAcceptAPersonWithAnEventThatActivityShows() {
            User person = persistUser("shown-act-only");
            record(person, ActivityEventType.ISSUE_CREATED, ActivityTargetType.ISSUE, -184L, DAY);

            assertAccepted(person);
        }

        @Test
        void shouldRefuseAPersonWithNoWorkOrOnlyEventsThatActivityDoesNotShow() {
            User person = persistUser("nothing-stored");
            assertRefused(workspace.getId(), person);

            recordEachKindNotShown(person, DAY, monitored);
            assertRefused(workspace.getId(), person);
        }

        @Test
        void shouldLetAnAdminUndoAMarkOfAPersonOfWhomNothingElseIsStored() {
            User person = persistUser("marked-earlier");
            jdbc.update(
                    "INSERT INTO activity_automation(workspace_id,user_id) VALUES (?,?)",
                    workspace.getId(),
                    person.getId());

            automationService.classify(workspace.getId(), person.getId(), false);

            assertThat(automationRepository.existsById(new ActivityAutomation.Id(workspace.getId(), person.getId())))
                    .isFalse();
        }

        @Test
        void shouldAcceptAMemberWithoutStoredWork() {
            User person = member("member-only", "Member");
            automationService.classify(workspace.getId(), person.getId(), true);

            assertThat(automationRepository.existsById(new ActivityAutomation.Id(workspace.getId(), person.getId())))
                    .isTrue();
        }

        private void assertAccepted(User person) {
            var mark = new ActivityAutomation.Id(workspace.getId(), person.getId());
            automationService.classify(workspace.getId(), person.getId(), true);
            assertThat(automationRepository.existsById(mark)).isTrue();
            automationService.classify(workspace.getId(), person.getId(), false);
            assertThat(automationRepository.existsById(mark)).isFalse();

            publicObjections.hide(workspace.getId(), person.getId(), true);
            assertThat(publicObjections.hiddenContributors(workspace.getId()))
                    .extracting(hidden -> hidden.login())
                    .containsExactly(person.getLogin());
        }

        private void assertRefused(long workspaceId, User person) {
            assertThatThrownBy(() -> automationService.classify(workspaceId, person.getId(), true))
                    .isInstanceOf(EntityNotFoundException.class);
            assertThatThrownBy(() -> publicObjections.hide(workspaceId, person.getId(), true))
                    .isInstanceOf(EntityNotFoundException.class);
        }

        /** Stores work of Ada in {@code repository}, one row for each table, then gives {@code column} to the person. */
        private void storeWork(Repository repository, String column, User person) {
            PullRequest pull = pullRequest(ada, repository, work -> work);
            long review = review(pull, ada, PullRequestReview.State.COMMENTED).getId();
            long thread = Objects.requireNonNull(jdbc.queryForObject(
                    """
                    INSERT INTO pull_request_review_thread(native_id,provider_id,pull_request_id,state,resolved_by_id)
                    VALUES (?,?,?,'RESOLVED',?) RETURNING id
                    """, Long.class, nativeIds.incrementAndGet(), pull.getProviderId(), pull.getId(), ada.getId()));
            long reviewComment = Objects.requireNonNull(jdbc.queryForObject(
                    """
                    INSERT INTO pull_request_review_comment(native_id,provider_id,pull_request_id,review_id,thread_id,
                        author_id,created_at,line,original_line,path,body,html_url)
                    VALUES (?,?,?,?,?,?,now(),1,1,'file.java','Comment','https://example.com/comment') RETURNING id
                    """,
                    Long.class,
                    nativeIds.incrementAndGet(),
                    pull.getProviderId(),
                    pull.getId(),
                    review,
                    thread,
                    ada.getId()));
            long commit = Objects.requireNonNull(
                    jdbc.queryForObject("""
                    INSERT INTO git_commit(sha,message,authored_at,committed_at,additions,deletions,changed_files,
                        repository_id,author_id,committer_id)
                    VALUES (repeat('c',40),'Work',now(),now(),0,0,0,?,?,?) RETURNING id
                    """, Long.class, repository.getId(), ada.getId(), ada.getId()));
            long contributor = Objects.requireNonNull(jdbc.queryForObject("""
                    INSERT INTO commit_contributor(commit_id,user_id,role,email,ordinal)
                    VALUES (?,?,'CO_AUTHOR','',1) RETURNING id
                    """, Long.class, commit, ada.getId()));
            var rows = Map.of(
                    "git_commit", commit,
                    "commit_contributor", contributor,
                    "issue", pull.getId(),
                    "issue_comment", comment(pull, ada).getId(),
                    "pull_request_review", review,
                    "pull_request_review_comment", reviewComment,
                    "pull_request_review_thread", thread);
            String table = column.substring(0, column.indexOf('.'));
            assertThat(jdbc.update(
                            "UPDATE " + table + " SET " + column.substring(table.length() + 1) + "=? WHERE id=?",
                            person.getId(),
                            rows.get(table)))
                    .isEqualTo(1);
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
            var detail = Objects.requireNonNull(get("/people/" + ada.getId(), uri -> uri)
                    .isOk()
                    .expectBody(ActivityPersonDetailDTO.class)
                    .returnResult()
                    .getResponseBody());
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
            var filtered = Objects.requireNonNull(
                    get("/people/" + ada.getId(), uri -> uri.queryParam("repo", other.getNameWithOwner()))
                            .isOk()
                            .expectBody(ActivityPersonDetailDTO.class)
                            .returnResult()
                            .getResponseBody());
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
            var detail = Objects.requireNonNull(get("/people/" + ada.getId(), uri -> uri)
                    .isOk()
                    .expectBody(ActivityPersonDetailDTO.class)
                    .returnResult()
                    .getResponseBody());
            assertThat(detail.counts().contributions()).isZero();
            assertThat(detail.weeks()).isEmpty();
            assertThat(detail.repositories()).isEmpty();
        }

        @Test
        void shouldReadDetailsAndWorkForOutsideContributorsAndProviderBots() {
            User outside = persistUser("detail-contributor");
            User bot = persistUser("detail-provider-bot");
            bot.setType(User.Type.BOT);
            bot = userRepository.save(bot);
            for (User contributor : List.of(outside, bot)) {
                PullRequest pull = pullRequest(contributor, monitored, work -> work);
                record(
                        contributor,
                        ActivityEventType.PULL_REQUEST_OPENED,
                        ActivityTargetType.PULL_REQUEST,
                        pull.getId(),
                        DAY,
                        monitored);
                PullRequest disconnected = pullRequest(contributor, unmonitored, work -> work);
                record(
                        contributor,
                        ActivityEventType.PULL_REQUEST_OPENED,
                        ActivityTargetType.PULL_REQUEST,
                        disconnected.getId(),
                        DAY.plusSeconds(60),
                        unmonitored);
                String path = "/people/" + contributor.getId();
                var detail = Objects.requireNonNull(get(path, uri -> uri)
                        .isOk()
                        .expectBody(ActivityPersonDetailDTO.class)
                        .returnResult()
                        .getResponseBody());
                assertThat(detail.person().id()).isEqualTo(contributor.getId());
                assertThat(detail.counts().contributions()).isEqualTo(1);
                assertThat(detail.kind())
                        .isEqualTo(
                                contributor.getType() == User.Type.BOT
                                        ? ActivityContributorKind.BOT
                                        : ActivityContributorKind.PERSON);
                var page = Objects.requireNonNull(get(path + "/work", uri -> uri)
                        .isOk()
                        .expectBody(WORK_PAGE)
                        .returnResult()
                        .getResponseBody());
                assertThat(page.content()).singleElement().satisfies(work -> {
                    assertThat(work.id()).isEqualTo("work:" + pull.getId());
                    assertThat(work.actions())
                            .containsExactly(new ActivityActionDTO(ActivityKind.PULL_REQUEST_OPENED, 1));
                });
                assertThat(page.nextCursor()).isNull();
                assertThat(publicIdentities.findActiveByProviderSubject(
                                contributor.getProviderId(),
                                contributor.getNativeId().toString(),
                                null))
                        .isEmpty();
            }
        }

        @Test
        void shouldRejectHiddenAndUnrelatedPeopleWhenDetailsOrWorkAreRead() {
            User outsider = persistUser("detail-outsider");
            for (String suffix : List.of("", "/work")) {
                get("/people/" + outsider.getId() + suffix, uri -> uri)
                        .isNotFound()
                        .expectBody(Void.class);
            }
            record(ada, ActivityEventType.ISSUE_CREATED, ActivityTargetType.ISSUE, -904L, DAY, monitored);
            var membership = workspaceMembershipRepository
                    .findByWorkspace_IdAndId_AccountId(
                            workspace.getId(), workspaceMembershipService.accountIdForUser(ada.getId()))
                    .orElseThrow();
            membership.setHidden(true);
            workspaceMembershipRepository.save(membership);
            for (String suffix : List.of("", "/work")) {
                get("/people/" + ada.getId() + suffix, uri -> uri).isNotFound().expectBody(Void.class);
            }
        }

        @Test
        void shouldWalkWorkOnceWithAllActionsAndKeepRepositoryScopeWhenPagesChange() {
            PullRequest pull = pullRequest(zoe, monitored, work -> work);
            PullRequestReview first = review(pull, ada, PullRequestReview.State.APPROVED);
            PullRequestReview second = review(pull, ada, PullRequestReview.State.CHANGES_REQUESTED);
            record(ada, ActivityEventType.REVIEW_APPROVED, ActivityTargetType.REVIEW, first.getId(), DAY, monitored);
            record(
                    ada,
                    ActivityEventType.REVIEW_CHANGES_REQUESTED,
                    ActivityTargetType.REVIEW,
                    second.getId(),
                    DAY.plusSeconds(120),
                    monitored);
            record(
                    ada,
                    ActivityEventType.ISSUE_CREATED,
                    ActivityTargetType.ISSUE,
                    -905L,
                    DAY.plusSeconds(60),
                    monitored);
            Repository other = repository("activity-org/other", true);
            record(ada, ActivityEventType.ISSUE_CREATED, ActivityTargetType.ISSUE, -906L, DAY.plusSeconds(180), other);
            String path = "/people/" + ada.getId() + "/work";
            var page = Objects.requireNonNull(get(
                            path,
                            uri -> uri.queryParam("repo", monitored.getNameWithOwner())
                                    .queryParam("size", 1))
                    .isOk()
                    .expectBody(WORK_PAGE)
                    .returnResult()
                    .getResponseBody());
            assertThat(page.content()).singleElement().satisfies(work -> {
                assertThat(work.id()).isEqualTo("work:" + pull.getId());
                assertThat(work.actions())
                        .containsExactlyInAnyOrder(
                                new ActivityActionDTO(ActivityKind.REVIEW_APPROVED, 1),
                                new ActivityActionDTO(ActivityKind.REVIEW_CHANGES_REQUESTED, 1));
            });
            assertThat(page.nextCursor()).isNotNull();
            var next = Objects.requireNonNull(get(
                            path,
                            uri -> uri.queryParam("repo", monitored.getNameWithOwner())
                                    .queryParam("size", 1)
                                    .queryParam("cursor", Objects.requireNonNull(page.nextCursor())))
                    .isOk()
                    .expectBody(WORK_PAGE)
                    .returnResult()
                    .getResponseBody());
            assertThat(next.content())
                    .singleElement()
                    .satisfies(work -> assertThat(work.id()).isEqualTo("work:-905"));
            assertThat(next.nextCursor()).isNull();
            get(path, uri -> uri.queryParam("cursor", "invalid")).isBadRequest().expectBody(Void.class);
        }
    }

    @Nested
    class Work {

        @Test
        void shouldExcludeAnEventThatHasLostItsConnectionEvenWhenTheRepositoryIsReadable() {
            UUID hidden = record(ada, ActivityEventType.ISSUE_CREATED, ActivityTargetType.ISSUE, -1, DAY);
            record(ada, ActivityEventType.ISSUE_CREATED, ActivityTargetType.ISSUE, -2, DAY.plusSeconds(5));
            assertThat(jdbc.update(
                            "UPDATE activity_event SET connection_id=NULL WHERE workspace_id=? AND id=?",
                            workspace.getId(),
                            hidden))
                    .isOne();

            everyMemberReads();
            var range = new ActivityPeopleRangeParams("custom", Instant.parse(FROM), Instant.parse(TO));
            var summary = peopleService.people(workspace.getId(), range, null, Set.of());
            assertThat(summary.actionSeries().days())
                    .flatExtracting(ActivityActionBucketDTO::actions)
                    .containsExactly(new ActivityActionDTO(ActivityKind.ISSUE_OPENED, 1));
            assertThat(work(uri -> uri).content())
                    .extracting(ActivityWorkDTO::lastOccurredAt)
                    .containsExactly(DAY.plusSeconds(5));
        }

        @Test
        void shouldListTheWholeRangeAtOnceForEveryoneAPersonAndTheReader() {
            int moreThanOnePage = 31;
            for (int i = 1; i <= moreThanOnePage; i++) {
                record(ada, ActivityEventType.ISSUE_CREATED, ActivityTargetType.ISSUE, -i, DAY.plusSeconds(i));
            }
            record(zoe, ActivityEventType.ISSUE_CREATED, ActivityTargetType.ISSUE, -900L, DAY);
            record(caller, ActivityEventType.ISSUE_CREATED, ActivityTargetType.ISSUE, -901L, DAY);
            record(
                    caller,
                    ActivityEventType.COMMENT_CREATED,
                    ActivityTargetType.ISSUE_COMMENT,
                    -902L,
                    DAY.plusSeconds(1));

            var everyone = workList("/work/list", uri -> uri);
            assertThat(everyone.tooLong()).isFalse();
            assertThat(everyone.content()).hasSize(moreThanOnePage + 3);
            assertThat(everyone.content())
                    .extracting(ActivityWorkDTO::lastOccurredAt)
                    .isSortedAccordingTo(Comparator.reverseOrder());
            assertThat(everyone.coverage().totalRepositories()).isEqualTo(1);
            assertThat(everyone.coverage().completeRepositories()).isZero();
            assertThat(workList("/people/" + ada.getId() + "/work/list", uri -> uri)
                            .content())
                    .hasSize(moreThanOnePage)
                    .allSatisfy(work -> assertThat(work.people())
                            .extracting(person -> person.id())
                            .containsExactly(ada.getId()));
            assertThat(workList("/me/work/list", uri -> uri).content()).hasSize(2);
            assertThat(workList("/me/work/list", uri -> uri.queryParam("kinds", ActivityKind.COMMENTED))
                            .content())
                    .singleElement()
                    .satisfies(work -> assertThat(work.actions())
                            .containsExactly(new ActivityActionDTO(ActivityKind.COMMENTED, 1)));
        }

        @Test
        void shouldListNothingWhenTheRangeHoldsMoreThanTheLimit() {
            webTestClient = webTestClient
                    .mutate()
                    .codecs(codecs -> codecs.defaultCodecs().maxInMemorySize(2 * 1024 * 1024))
                    .build();
            for (int i = 1; i <= ActivityWorkListDTO.LIMIT; i++) {
                record(ada, ActivityEventType.ISSUE_CREATED, ActivityTargetType.ISSUE, -i, DAY.plusSeconds(i));
            }
            var atTheLimit = workList("/work/list", uri -> uri);
            assertThat(atTheLimit.tooLong()).isFalse();
            assertThat(atTheLimit.content()).hasSize(ActivityWorkListDTO.LIMIT);

            record(ada, ActivityEventType.ISSUE_CREATED, ActivityTargetType.ISSUE, -5000L, DAY);
            var above = workList("/work/list", uri -> uri);
            assertThat(above.tooLong()).isTrue();
            assertThat(above.content()).isEmpty();
        }

        @Test
        void shouldListCommentsAndAnApprovalOnOnePullRequestAsOneEntry() {
            String address = "zoe@example.test";
            zoe.setEmail(address);
            userRepository.saveAndFlush(zoe);
            PullRequest zoesWork = pullRequest(zoe, monitored, work -> work);
            PullRequestReview approval = review(zoesWork, ada, PullRequestReview.State.APPROVED);
            record(zoe, ActivityEventType.PULL_REQUEST_OPENED, ActivityTargetType.PULL_REQUEST, zoesWork.getId(), DAY);
            for (int i = 1; i <= 3; i++) {
                record(
                        ada,
                        ActivityEventType.COMMENT_CREATED,
                        ActivityTargetType.ISSUE_COMMENT,
                        comment(zoesWork, ada).getId(),
                        DAY.plusSeconds(60L * i));
            }
            record(
                    ada,
                    ActivityEventType.REVIEW_APPROVED,
                    ActivityTargetType.REVIEW,
                    approval.getId(),
                    DAY.plusSeconds(600));

            ActivityWorkDTO adas = entry(work(uri -> uri.queryParam("login", ada.getLogin())), zoesWork);
            ActivityWorkDTO everyones = entry(work(uri -> uri), zoesWork);

            assertThat(adas.actions())
                    .as("in the order of kinds")
                    .containsExactly(
                            new ActivityActionDTO(ActivityKind.REVIEW_APPROVED, 1),
                            new ActivityActionDTO(ActivityKind.COMMENTED, 3));
            assertThat(adas.lastOccurredAt()).isEqualTo(DAY.plusSeconds(600));
            assertThat(adas.occurrences())
                    .hasSize(4)
                    .allMatch(event -> event.actorId().equals(ada.getId()));
            assertThat(adas.occurrences().getFirst())
                    .isEqualTo(new ActivityWorkDTO.ActivityOccurrenceDTO(
                            ActivityKind.REVIEW_APPROVED, DAY.plusSeconds(600), ada.getId()));
            assertThat(everyones.occurrences())
                    .hasSize(5)
                    .anyMatch(event ->
                            event.actorId().equals(zoe.getId()) && event.kind() == ActivityKind.PULL_REQUEST_OPENED);
            assertThat(adas.people()).extracting(person -> person.id()).containsExactly(ada.getId());
            assertThat(Objects.requireNonNull(adas.work()).type()).isEqualTo(WorkItemDTO.WorkItemType.PULL_REQUEST);
            assertThat(everyones.actions())
                    .containsExactly(
                            new ActivityActionDTO(ActivityKind.PULL_REQUEST_OPENED, 1),
                            new ActivityActionDTO(ActivityKind.REVIEW_APPROVED, 1),
                            new ActivityActionDTO(ActivityKind.COMMENTED, 3));
            assertThat(everyones.people())
                    .as("by name: Ada before Zoe, though a-zoe logs in before z-ada")
                    .extracting(person -> person.id())
                    .containsExactly(ada.getId(), zoe.getId());
            assertPeopleResponse(
                    get("/work", uri -> uri)
                            .isOk()
                            .expectBody()
                            .jsonPath("$.content[0].work.author.login")
                            .isEqualTo(zoe.getLogin()),
                    address);
        }

        @Test
        void shouldBoundEachItemsHistoryWithoutTruncatingItsActionCounts() {
            PullRequest busy = pullRequest(zoe, monitored, work -> work);
            PullRequest quiet = pullRequest(zoe, monitored, work -> work);
            for (int i = 1; i <= 21; i++) {
                record(
                        ada,
                        ActivityEventType.COMMENT_CREATED,
                        ActivityTargetType.ISSUE_COMMENT,
                        comment(busy, ada).getId(),
                        DAY.plusSeconds(i));
            }
            record(zoe, ActivityEventType.PULL_REQUEST_OPENED, ActivityTargetType.PULL_REQUEST, quiet.getId(), DAY);

            var page = work(uri -> uri);
            var active = entry(page, busy);
            assertThat(active.actions()).containsExactly(new ActivityActionDTO(ActivityKind.COMMENTED, 21));
            assertThat(active.occurrences())
                    .extracting(ActivityWorkDTO.ActivityOccurrenceDTO::occurredAt)
                    .containsExactlyElementsOf(IntStream.range(0, 20)
                            .mapToObj(index -> DAY.plusSeconds(21L - index))
                            .toList());
            assertThat(entry(page, quiet).occurrences())
                    .containsExactly(new ActivityWorkDTO.ActivityOccurrenceDTO(
                            ActivityKind.PULL_REQUEST_OPENED, DAY, zoe.getId()));
        }

        @Test
        void shouldNotMoveWorkUpWhenOnlyAnAutomationActsOnIt() {
            User machine = persistUser("machine-contributor");
            PullRequest older = pullRequest(zoe, monitored, work -> work);
            PullRequest newer = pullRequest(ada, monitored, work -> work);
            record(zoe, ActivityEventType.PULL_REQUEST_OPENED, ActivityTargetType.PULL_REQUEST, older.getId(), DAY);
            record(
                    ada,
                    ActivityEventType.PULL_REQUEST_OPENED,
                    ActivityTargetType.PULL_REQUEST,
                    newer.getId(),
                    DAY.plusSeconds(60));
            record(
                    machine,
                    ActivityEventType.COMMENT_CREATED,
                    ActivityTargetType.ISSUE_COMMENT,
                    comment(older, machine).getId(),
                    DAY.plusSeconds(120));
            automationService.classify(workspace.getId(), machine.getId(), true);

            assertThat(work(uri -> uri).content())
                    .extracting(ActivityWorkDTO::id)
                    .containsExactly("work:" + newer.getId(), "work:" + older.getId());
            assertThat(entry(work(uri -> uri), older).lastOccurredAt()).isEqualTo(DAY);
        }

        @Test
        void shouldListActivityAsItsOwnEntryWhenItsWorkIsNotKnown() {
            PullRequest tombstoned = pullRequest(zoe, monitored, work -> {
                work.setDeletedAt(DAY);
                return work;
            });
            PullRequestReview onTombstoned = review(tombstoned, ada, PullRequestReview.State.APPROVED);
            UUID unknownReview = record(ada, ActivityEventType.REVIEW_APPROVED, ActivityTargetType.REVIEW, -120L, DAY);
            UUID unknownComment = record(
                    ada,
                    ActivityEventType.COMMENT_CREATED,
                    ActivityTargetType.ISSUE_COMMENT,
                    -120L,
                    DAY.plusSeconds(60));
            record(
                    ada,
                    ActivityEventType.REVIEW_APPROVED,
                    ActivityTargetType.REVIEW,
                    onTombstoned.getId(),
                    DAY.plusSeconds(120));
            record(
                    ada,
                    ActivityEventType.ISSUE_CREATED,
                    ActivityTargetType.ISSUE,
                    Long.MAX_VALUE,
                    DAY.plusSeconds(180));

            List<ActivityWorkDTO> entries =
                    work(uri -> uri.queryParam("login", ada.getLogin())).content();

            assertThat(entries)
                    .extracting(ActivityWorkDTO::id)
                    .containsExactly(
                            "work:" + Long.MAX_VALUE,
                            "work:" + tombstoned.getId(),
                            "event:" + unknownComment,
                            "event:" + unknownReview);
            assertThat(entries).allSatisfy(entry -> assertThat(entry.work()).isNull());
        }

        @Test
        void shouldWalkEveryEntryOnceNewestFirstWhenNewerActivityArrivesBetweenPages() {
            record(ada, ActivityEventType.ISSUE_CREATED, ActivityTargetType.ISSUE, -130L, DAY);
            // Two entries at one instant, split across a page boundary, so the id decides their order.
            record(ada, ActivityEventType.ISSUE_CREATED, ActivityTargetType.ISSUE, -131L, DAY.plusSeconds(60));
            record(ada, ActivityEventType.ISSUE_CREATED, ActivityTargetType.ISSUE, -132L, DAY.plusSeconds(60));
            UUID newer = record(
                    ada,
                    ActivityEventType.COMMENT_CREATED,
                    ActivityTargetType.ISSUE_COMMENT,
                    -133L,
                    DAY.plusSeconds(120));
            record(ada, ActivityEventType.ISSUE_CLOSED, ActivityTargetType.ISSUE, -136L, DAY.plusSeconds(150));
            record(ada, ActivityEventType.ISSUE_CLOSED, ActivityTargetType.ISSUE, -134L, DAY.plusSeconds(180));

            CursorPageDTO<ActivityWorkDTO> first =
                    work(uri -> uri.queryParam("login", ada.getLogin()).queryParam("size", 2));
            record(ada, ActivityEventType.ISSUE_CREATED, ActivityTargetType.ISSUE, -135L, DAY.plusSeconds(240));
            CursorPageDTO<ActivityWorkDTO> second = work(uri -> uri.queryParam("login", ada.getLogin())
                    .queryParam("size", 2)
                    .queryParam("cursor", Objects.requireNonNull(first.nextCursor())));
            CursorPageDTO<ActivityWorkDTO> third = work(uri -> uri.queryParam("login", ada.getLogin())
                    .queryParam("size", 2)
                    .queryParam("cursor", Objects.requireNonNull(second.nextCursor())));

            List<ActivityWorkDTO> walked = new ArrayList<>(first.content());
            walked.addAll(second.content());
            walked.addAll(third.content());
            assertThat(third.nextCursor()).as("the third page is the last").isNull();
            assertThat(walked)
                    .extracting(ActivityWorkDTO::id)
                    .doesNotHaveDuplicates()
                    .containsExactlyInAnyOrder(
                            "work:-134", "work:-136", "event:" + newer, "work:-131", "work:-132", "work:-130")
                    .startsWith("work:-134", "work:-136", "event:" + newer)
                    .endsWith("work:-130")
                    .doesNotContain("work:-135");
            assertThat(walked)
                    .extracting(ActivityWorkDTO::lastOccurredAt)
                    .isSortedAccordingTo(Comparator.reverseOrder());
        }

        /** No end is given, so each page would otherwise read up to its own now. */
        @Test
        void shouldListEveryEntryOnceWhenOlderWorkGetsActivityBetweenPagesOfAnOpenEndedRange() {
            Instant now = Instant.now();
            record(
                    ada,
                    ActivityEventType.ISSUE_CREATED,
                    ActivityTargetType.ISSUE,
                    -170L,
                    now.minus(Duration.ofHours(3)));
            record(
                    ada,
                    ActivityEventType.ISSUE_CREATED,
                    ActivityTargetType.ISSUE,
                    -171L,
                    now.minus(Duration.ofHours(2)));
            record(
                    ada,
                    ActivityEventType.ISSUE_CREATED,
                    ActivityTargetType.ISSUE,
                    -172L,
                    now.minus(Duration.ofHours(1)));

            List<String> walked = new ArrayList<>();
            @Nullable String cursor = null;
            do {
                @Nullable String after = cursor;
                CursorPageDTO<ActivityWorkDTO> page = Objects.requireNonNull(status("/work", uri -> {
                            UriBuilder query =
                                    uri.queryParam("login", ada.getLogin()).queryParam("size", 1);
                            return after == null ? query : query.queryParam("cursor", after);
                        })
                        .isOk()
                        .expectBody(WORK_PAGE)
                        .returnResult()
                        .getResponseBody());
                page.content().forEach(entry -> walked.add(entry.id()));
                if (after == null) {
                    record(ada, ActivityEventType.ISSUE_CLOSED, ActivityTargetType.ISSUE, -170L, Instant.now());
                }
                cursor = page.nextCursor();
            } while (cursor != null);

            assertThat(walked).containsExactly("work:-172", "work:-171", "work:-170");
        }

        @Test
        void shouldAddUpToTheSummaryWhenEveryPageOfOneMembersWorkIsWalked() {
            seedMixedActivity(monitored);

            assertWorkAddsUpToTheSummary(uri -> uri.queryParam("login", ada.getLogin()));
        }

        @Test
        void shouldAddUpToTheSummaryWhenEveryPageOfWorkspaceWorkIsWalked() {
            seedMixedActivity(monitored);

            assertThat(assertWorkAddsUpToTheSummary(uri -> uri))
                    .as("every kind is listed, each from its own count")
                    .containsExactlyInAnyOrder(ActivityKind.values());
        }

        @Test
        void shouldListOnlyTheAskedKindsWhenAKindFilterIsGiven() {
            PullRequest zoesWork = pullRequest(zoe, monitored, work -> work);
            PullRequestReview approval = review(zoesWork, ada, PullRequestReview.State.APPROVED);
            record(ada, ActivityEventType.REVIEW_APPROVED, ActivityTargetType.REVIEW, approval.getId(), DAY);
            record(
                    ada,
                    ActivityEventType.COMMENT_CREATED,
                    ActivityTargetType.ISSUE_COMMENT,
                    comment(zoesWork, ada).getId(),
                    DAY.plusSeconds(30));
            record(ada, ActivityEventType.ISSUE_CREATED, ActivityTargetType.ISSUE, -140L, DAY.plusSeconds(60));

            CursorPageDTO<ActivityWorkDTO> reviews = work(uri ->
                    uri.queryParam("login", ada.getLogin()).queryParam("kinds", ActivityKind.REVIEW_APPROVED.name()));

            assertThat(reviews.content()).singleElement().satisfies(entry -> {
                assertThat(entry.actions()).containsExactly(new ActivityActionDTO(ActivityKind.REVIEW_APPROVED, 1));
                assertThat(entry.occurrences())
                        .containsExactly(new ActivityWorkDTO.ActivityOccurrenceDTO(
                                ActivityKind.REVIEW_APPROVED, DAY, ada.getId()));
                assertThat(entry.lastOccurredAt()).isEqualTo(DAY);
                assertThat(Objects.requireNonNull(entry.work()).id()).isEqualTo(zoesWork.getId());
            });
        }

        @Test
        void shouldRejectTheKindWhenItIsUnknown() {
            get("/work", uri -> uri.queryParam("kinds", "NOT_A_KIND"))
                    .isBadRequest()
                    .expectBody(Void.class);
        }

        @Test
        void shouldRejectThePageSizeWhenItExceedsAHundred() {
            get("/work", uri -> uri.queryParam("size", 101)).isBadRequest().expectBody(Void.class);
        }

        @Test
        void shouldRejectTheCursorWhenItCannotBeRead() {
            get("/work", uri -> uri.queryParam("cursor", "not-a-cursor"))
                    .isBadRequest()
                    .expectBody(Void.class);
        }

        private static ActivityWorkDTO entry(CursorPageDTO<ActivityWorkDTO> page, Issue work) {
            return page.content().stream()
                    .filter(entry -> entry.id().equals("work:" + work.getId()))
                    .findFirst()
                    .orElseThrow();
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
            var result = peopleService.people(
                    workspace.getId(),
                    new ActivityPeopleRangeParams("custom", Instant.parse(FROM), Instant.parse(TO)),
                    platform.getSlug(),
                    Set.of());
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
            assertThat(work(uri -> uri.queryParam("team", platform.getSlug())).content())
                    .as("the team's activity is in repositories the team can access")
                    .singleElement()
                    .satisfies(entry -> assertThat(entry.actions())
                            .containsExactly(new ActivityActionDTO(ActivityKind.PULL_REQUEST_OPENED, 1)));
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
        void shouldCountOnlyReviewsOnPullRequestsWithTheTeamsLabelWhenTheTeamFiltersByLabel() {
            Label platformLabel = label("platform", monitored);
            PullRequest labeled = pullRequest(ada, monitored, work -> {
                work.getLabels().add(platformLabel);
                return work;
            });
            PullRequest unlabeled = pullRequest(ada, monitored, work -> work);
            PullRequestReview onLabeled = review(labeled, zoe, PullRequestReview.State.COMMENTED);
            PullRequestReview onUnlabeled = review(unlabeled, zoe, PullRequestReview.State.COMMENTED);
            record(
                    zoe,
                    ActivityEventType.REVIEW_COMMENTED,
                    ActivityTargetType.REVIEW,
                    onLabeled.getId(),
                    DAY,
                    monitored);
            record(
                    zoe,
                    ActivityEventType.REVIEW_COMMENTED,
                    ActivityTargetType.REVIEW,
                    onUnlabeled.getId(),
                    DAY.plusSeconds(60),
                    monitored);
            assertThat(teamSettingsService.addLabelFilter(workspace.getId(), platform.getId(), platformLabel.getId()))
                    .isPresent();

            assertThat(summary(uri -> uri.queryParam("team", platform.getSlug()))
                            .commentReviews())
                    .isEqualTo(1);
        }

        @Test
        void shouldApplyTheTeamsRepositorySettingsToCombinedWork() {
            long id = workspace.getId();
            var pull = pullRequest(zoe, monitored, work -> work);
            var root = items.importRoot(
                    new ItemRegistration(id, ScmItemEvents.REPOSITORY, monitored.getId(), null, null),
                    WorkspaceTestFixtures.sourceId(id));
            var item = items.upsert(
                    new ItemRegistration(id, ScmItemEvents.PULL_REQUEST, pull.getId(), root.itemId(), null));
            record(
                    zoe,
                    ActivityEventType.PULL_REQUEST_OPENED,
                    ActivityTargetType.PULL_REQUEST,
                    pull.getId(),
                    DAY,
                    monitored);
            everyMemberReads();
            var query = new SourceActivityReader.Query(
                    id,
                    workspaceMembershipService.accountIdForUser(zoe.getId()),
                    new TimeRange(DAY.minusSeconds(1), DAY.plusSeconds(1)),
                    false,
                    null,
                    null,
                    10,
                    false,
                    Objects.requireNonNull(activityTeams.resolve(id, platform.getSlug())));
            assertThat(timeline.sourceWork(query))
                    .extracting(ActivityWorkDTO::itemId)
                    .containsExactly(Long.toString(item.itemId()));
            assertThat(teamSettingsService.updateRepositoryVisibility(id, web.getId(), monitored.getId(), true))
                    .isPresent();
            assertThat(timeline.sourceWork(query)).isEmpty();
        }

        @Test
        void shouldLeaveOutARepositoryWhenTheTeamHidesItsContributions() {
            Repository gadgets = repository("activity-org/gadgets", true);
            teamRepositoryPermissionRepository.save(
                    new TeamRepositoryPermission(web, gadgets, TeamRepositoryPermission.PermissionLevel.WRITE));
            PullRequest inWidgets = pullRequest(zoe, monitored, work -> work);
            PullRequest inGadgets = pullRequest(zoe, gadgets, work -> work);
            record(
                    zoe,
                    ActivityEventType.PULL_REQUEST_OPENED,
                    ActivityTargetType.PULL_REQUEST,
                    inWidgets.getId(),
                    DAY,
                    monitored);
            record(
                    zoe,
                    ActivityEventType.PULL_REQUEST_OPENED,
                    ActivityTargetType.PULL_REQUEST,
                    inGadgets.getId(),
                    DAY.plusSeconds(60),
                    gadgets);
            assertThat(teamSettingsService.updateRepositoryVisibility(
                            workspace.getId(), web.getId(), monitored.getId(), true))
                    .isPresent();

            assertThat(summary(uri -> uri.queryParam("team", platform.getSlug()))
                            .pullRequestsOpened())
                    .isEqualTo(1);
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
            CursorPageDTO<ActivityWorkDTO> work = work(uri -> uri.queryParam("team", empty.getSlug()));
            assertThat(work.content()).isEmpty();
            assertThat(work.nextCursor()).isNull();
        }

        @Test
        void shouldAddUpToTheSummaryWhenEveryPageOfATeamsWorkIsWalked() {
            Label platformLabel = label("platform", monitored);
            assertThat(teamSettingsService.addLabelFilter(workspace.getId(), platform.getId(), platformLabel.getId()))
                    .isPresent();
            seedMixedActivity(monitored);
            record(zoe, ActivityEventType.ISSUE_CREATED, ActivityTargetType.ISSUE, -150L, DAY, unmonitored);

            assertWorkAddsUpToTheSummary(uri -> uri.queryParam("team", platform.getSlug()));
            assertWorkAddsUpToTheSummary(
                    uri -> uri.queryParam("team", platform.getSlug()).queryParam("login", zoe.getLogin()));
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
                            .uri("/workspaces/{slug}/activity/facets", workspace.getWorkspaceSlug())
                            .headers(reader)
                            .exchange()
                            .expectStatus()
                            .isOk()
                            .expectBody(ActivityFacetsDTO.class)
                            .returnResult()
                            .getResponseBody())
                    .teams()
                    .stream()
                    .map(offered -> offered.key())
                    .toList();
        }

        private StatusAssertions peopleOfTeam(Consumer<HttpHeaders> reader, Team team) {
            return webTestClient
                    .get()
                    .uri("/workspaces/{slug}/activity/people?team={team}", workspace.getWorkspaceSlug(), team.getSlug())
                    .headers(reader)
                    .exchange()
                    .expectStatus();
        }

        @Test
        void shouldListTheSameRepositoriesAndTeamsAsThePeopleReadWhateverItsScope() {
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

            ActivityFacetsDTO facets = Objects.requireNonNull(status("/facets", uri -> uri)
                    .isOk()
                    .expectBody(ActivityFacetsDTO.class)
                    .returnResult()
                    .getResponseBody());
            ActivityPeopleDTO people = Objects.requireNonNull(get(
                            "/people",
                            uri -> uri.queryParam("team", platform.getSlug())
                                    .queryParam("repo", monitored.getNameWithOwner()))
                    .isOk()
                    .expectBody(ActivityPeopleDTO.class)
                    .returnResult()
                    .getResponseBody());

            assertThat(facets.repositories()).isEqualTo(people.repositories());
            assertThat(facets.teams()).isEqualTo(people.teams());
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
        void shouldListOnlyTheWorkspacesOwnFacetsAndAnswerNotFoundForAnotherWorkspaceToANonMember() {
            Workspace other = createWorkspace(
                    "activity-facets-other",
                    "Other",
                    "activity-facets-other",
                    AccountType.ORG,
                    persistUser("activity-facets-other-owner"));

            ActivityFacetsDTO elsewhere = peopleService.facets(other.getId());
            assertThat(elsewhere.repositories()).isEmpty();
            assertThat(elsewhere.teams()).isEmpty();
            webTestClient
                    .get()
                    .uri("/workspaces/{slug}/activity/facets", other.getWorkspaceSlug())
                    .headers(TestAuthUtils.withCurrentUser())
                    .exchange()
                    .expectStatus()
                    .isNotFound()
                    .expectBody(Void.class);
        }

        private Label label(String name, Repository repository) {
            Label label = new Label();
            label.setNativeId(nativeIds.incrementAndGet());
            label.setProviderId(Objects.requireNonNull(ensureGitHubProvider().getId()));
            label.setName(name);
            label.setColor("0e8a16");
            label.setRepository(repository);
            return labelRepository.save(label);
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
            long reader = accountId(ada);
            var first = pullRequest(ada, monitored, requesting(zoe));
            review(first, zoe, PullRequestReview.State.APPROVED);
            everyMemberReads();
            var before = reads.measure(() -> openWorkService.openWork(workspace.getId(), ada.getId(), reader, null));
            assertThat(before.value().pullRequests().content())
                    .extracting(WorkItemDTO::id)
                    .containsExactly(first.getId());

            var second = pullRequest(ada, repository("activity-org/api", true), requesting(zoe));
            var third = pullRequest(ada, repository("activity-org/web", true), requesting(zoe));
            review(second, zoe, PullRequestReview.State.APPROVED);
            review(third, zoe, PullRequestReview.State.APPROVED);
            everyMemberReads();
            var after = reads.measure(() -> openWorkService.openWork(workspace.getId(), ada.getId(), reader, null));
            assertThat(after.value().pullRequests().content())
                    .extracting(WorkItemDTO::id)
                    .containsExactlyInAnyOrder(first.getId(), second.getId(), third.getId());
            assertThat(reviewersOf(after.value().pullRequests().content(), third))
                    .extracting(ReviewerDTO::state)
                    .containsExactly(ReviewerState.REQUESTED);
            assertThat(after.cost().statements()).isEqualTo(before.cost().statements());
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
                    openWorkStatus(headers -> headers.setBearerAuth("mock-jwt-member-" + accountId(ada)))
                            .isOk()
                            .expectBody()
                            .jsonPath("$.pullRequests.content[0].reviewers[0].user.login")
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
            openWorkStatus(headers -> headers.setBearerAuth("mock-jwt-token-for-admin-user"))
                    .isOk()
                    .expectBody(OpenWorkDTO.class)
                    .value(response ->
                            assertThat(response.pullRequests().content()).isEmpty());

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
        return Objects.requireNonNull(
                openWorkStatus(headers -> headers.setBearerAuth("mock-jwt-member-" + accountId(member)))
                        .isOk()
                        .expectBody(OpenWorkDTO.class)
                        .returnResult()
                        .getResponseBody());
    }

    private StatusAssertions openWorkStatus(Consumer<HttpHeaders> reader) {
        return webTestClient
                .get()
                .uri("/workspaces/{slug}/activity/me/open-work", workspace.getWorkspaceSlug())
                .headers(reader)
                .exchange()
                .expectStatus();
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
        return sum(members(query).stream()
                .filter(p -> login == null || p.person().login().equals(login))
                .map(person -> {
                    var detail = Objects.requireNonNull(
                            get("/people/" + person.person().id(), query)
                                    .isOk()
                                    .expectBody(ActivityPersonDetailDTO.class)
                                    .returnResult()
                                    .getResponseBody());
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
        return get("/people", query);
    }

    private List<ActivityPersonDTO> members(Function<UriBuilder, UriBuilder> query) {
        return Objects.requireNonNull(get("/people", query)
                        .isOk()
                        .expectBody(ActivityPeopleDTO.class)
                        .returnResult()
                        .getResponseBody())
                .people();
    }

    private CursorPageDTO<ActivityWorkDTO> work(Function<UriBuilder, UriBuilder> query) {
        return Objects.requireNonNull(
                get("/work", query).isOk().expectBody(WORK_PAGE).returnResult().getResponseBody());
    }

    private ActivityWorkListDTO workList(String path, Function<UriBuilder, UriBuilder> query) {
        return Objects.requireNonNull(get(path, query)
                .isOk()
                .expectBody(ActivityWorkListDTO.class)
                .returnResult()
                .getResponseBody());
    }

    /**
     * Walks every page of work two entries at a time, for all kinds and for a few, and checks that the actions
     * add up to the summary of the same scope.
     */
    private Set<ActivityKind> assertWorkAddsUpToTheSummary(Function<UriBuilder, UriBuilder> scope) {
        TypeCounts summary = summary(scope);
        Map<ActivityKind, Integer> listed = listedActions(scope, List.of());
        Map<ActivityKind, Integer> reviewsAndComments =
                listedActions(scope, List.of(ActivityKind.REVIEW_APPROVED, ActivityKind.COMMENTED));

        assertThat(summary).as("the scope has activity to add up").isNotEqualTo(sum(List.of()));
        assertThat(summaryOf(listed)).isEqualTo(summary);
        assertThat(summaryOf(reviewsAndComments))
                .isEqualTo(new TypeCounts(0, 0, 0, summary.approvals(), 0, 0, summary.comments(), 0, 0, 0));
        return listed.keySet();
    }

    private Map<ActivityKind, Integer> listedActions(Function<UriBuilder, UriBuilder> scope, List<ActivityKind> kinds) {
        Map<ActivityKind, Integer> listed = new EnumMap<>(ActivityKind.class);
        List<String> ids = new ArrayList<>();
        @Nullable String cursor = null;
        do {
            @Nullable String after = cursor;
            CursorPageDTO<ActivityWorkDTO> page = work(uri -> {
                UriBuilder query = scope.apply(uri).queryParam("size", 2);
                kinds.forEach(kind -> query.queryParam("kinds", kind.name()));
                return after == null ? query : query.queryParam("cursor", after);
            });
            page.content().forEach(entry -> {
                ids.add(entry.id());
                entry.actions().forEach(action -> listed.merge(action.kind(), action.count(), Integer::sum));
            });
            cursor = page.nextCursor();
        } while (cursor != null);
        assertThat(ids).doesNotHaveDuplicates();
        return listed;
    }

    /**
     * Activity of every kind, some of it counted and some not, spread over the range and over pull requests,
     * issues and activity whose work is unknown. Recorded in {@code repository} when one is given.
     */
    private void seedMixedActivity(@Nullable Repository repository) {
        PullRequest zoesWork = pullRequest(zoe, monitored, work -> work);
        PullRequest adasWork = pullRequest(ada, monitored, work -> work);
        PullRequestReview approval = review(zoesWork, ada, PullRequestReview.State.APPROVED);
        PullRequestReview changes = review(adasWork, zoe, PullRequestReview.State.CHANGES_REQUESTED);
        PullRequestReview ownReview = review(adasWork, ada, PullRequestReview.State.COMMENTED);
        PullRequestReview zoesComments = review(adasWork, zoe, PullRequestReview.State.COMMENTED);
        PullRequest abandoned = pullRequest(zoe, monitored, work -> work);
        record(
                zoe,
                ActivityEventType.PULL_REQUEST_CLOSED,
                ActivityTargetType.PULL_REQUEST,
                abandoned.getId(),
                DAY.plus(Duration.ofDays(2)),
                repository);
        record(
                zoe,
                ActivityEventType.REVIEW_COMMENTED,
                ActivityTargetType.REVIEW,
                zoesComments.getId(),
                DAY.plusSeconds(240),
                repository);
        record(
                zoe,
                ActivityEventType.PULL_REQUEST_OPENED,
                ActivityTargetType.PULL_REQUEST,
                zoesWork.getId(),
                DAY,
                repository);
        record(
                ada,
                ActivityEventType.PULL_REQUEST_OPENED,
                ActivityTargetType.PULL_REQUEST,
                adasWork.getId(),
                DAY,
                repository);
        record(
                ada,
                ActivityEventType.PULL_REQUEST_MERGED,
                ActivityTargetType.PULL_REQUEST,
                adasWork.getId(),
                DAY.plus(Duration.ofDays(3)),
                repository);
        record(
                ada,
                ActivityEventType.REVIEW_APPROVED,
                ActivityTargetType.REVIEW,
                approval.getId(),
                DAY.plusSeconds(60),
                repository);
        record(
                zoe,
                ActivityEventType.REVIEW_CHANGES_REQUESTED,
                ActivityTargetType.REVIEW,
                changes.getId(),
                DAY.plusSeconds(120),
                repository);
        record(
                ada,
                ActivityEventType.REVIEW_COMMENTED,
                ActivityTargetType.REVIEW,
                ownReview.getId(),
                DAY.plusSeconds(180),
                repository);
        for (int i = 0; i < 3; i++) {
            record(
                    ada,
                    ActivityEventType.COMMENT_CREATED,
                    ActivityTargetType.ISSUE_COMMENT,
                    comment(zoesWork, ada).getId(),
                    DAY.plus(Duration.ofHours(i)),
                    repository);
            record(
                    zoe,
                    ActivityEventType.COMMENT_CREATED,
                    ActivityTargetType.ISSUE_COMMENT,
                    comment(adasWork, zoe).getId(),
                    DAY.plus(Duration.ofDays(i)),
                    repository);
        }
        record(
                ada,
                ActivityEventType.COMMENT_CREATED,
                ActivityTargetType.ISSUE_COMMENT,
                -160L,
                DAY.plus(Duration.ofDays(5)),
                repository);
        record(
                zoe,
                ActivityEventType.REVIEW_COMMENT_CREATED,
                ActivityTargetType.REVIEW_COMMENT,
                -161L,
                DAY.plus(Duration.ofDays(6)),
                repository);
        record(
                zoe,
                ActivityEventType.ISSUE_CREATED,
                ActivityTargetType.ISSUE,
                -162L,
                DAY.plus(Duration.ofDays(7)),
                repository);
        record(
                zoe,
                ActivityEventType.ISSUE_CLOSED,
                ActivityTargetType.ISSUE,
                -162L,
                DAY.plus(Duration.ofDays(8)),
                repository);
        record(ada, ActivityEventType.ISSUE_CREATED, ActivityTargetType.ISSUE, -163L, Instant.parse(TO), repository);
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

    private static TypeCounts summaryOf(Map<ActivityKind, Integer> counts) {
        return new TypeCounts(
                counts.getOrDefault(ActivityKind.PULL_REQUEST_OPENED, 0),
                counts.getOrDefault(ActivityKind.PULL_REQUEST_MERGED, 0),
                counts.getOrDefault(ActivityKind.PULL_REQUEST_CLOSED, 0),
                counts.getOrDefault(ActivityKind.REVIEW_APPROVED, 0),
                counts.getOrDefault(ActivityKind.REVIEW_CHANGES_REQUESTED, 0),
                counts.getOrDefault(ActivityKind.REVIEW_COMMENTED, 0),
                counts.getOrDefault(ActivityKind.COMMENTED, 0),
                counts.getOrDefault(ActivityKind.CODE_COMMENTED, 0),
                counts.getOrDefault(ActivityKind.ISSUE_OPENED, 0),
                counts.getOrDefault(ActivityKind.ISSUE_CLOSED, 0));
    }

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
        repository = repositoryRepository.save(repository);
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

    private IssueComment comment(Issue on, User author) {
        IssueComment comment = new IssueComment();
        comment.setNativeId(nativeIds.incrementAndGet());
        comment.setProviderId(Objects.requireNonNull(ensureGitHubProvider().getId()));
        comment.setBody("A comment");
        comment.setHtmlUrl(on.getHtmlUrl() + "#issuecomment-" + comment.getNativeId());
        comment.setAuthorAssociation(AuthorAssociation.MEMBER);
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
        return Objects.requireNonNull(status("/facets", uri -> uri)
                        .isOk()
                        .expectBody(ActivityFacetsDTO.class)
                        .returnResult()
                        .getResponseBody())
                .repositories()
                .stream()
                .map(repository -> repository.key())
                .toList();
    }

    /** The kinds that an earlier release stored and Activity never shows. */
    static List<ActivityEventType> kindsNotShown() {
        var shown = ActivityKind.eventTypes(Set.of());
        return Arrays.stream(ActivityEventType.values())
                .filter(type -> !shown.contains(type))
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
