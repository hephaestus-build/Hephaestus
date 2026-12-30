package de.tum.cit.aet.hephaestus.work.integrations.gitlab.organization;

import static java.util.concurrent.TimeUnit.SECONDS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountIdentityQuery;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.PeopleRegistry;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLocks;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLocks.RepositorySourceLocks;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionSettings;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.connection.encryption.CredentialBundleConverter;
import de.tum.cit.aet.hephaestus.connections.contract.Event;
import de.tum.cit.aet.hephaestus.connections.contract.RepositorySelection;
import de.tum.cit.aet.hephaestus.connections.contract.RepositorySources;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEventProof;
import de.tum.cit.aet.hephaestus.connections.integrations.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.connections.integrations.gitlab.connection.GitLabConfig;
import de.tum.cit.aet.hephaestus.connections.integrations.gitlab.webhook.GitLabProofFixture;
import de.tum.cit.aet.hephaestus.reviews.review.PracticeReviewCoverageService;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRepositoryTarget;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewScopeMode;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewSettingsFixtures;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewSettingsService;
import de.tum.cit.aet.hephaestus.reviews.review.WorkspaceReviewScope;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import de.tum.cit.aet.hephaestus.testconfig.ProviderSyncs;
import de.tum.cit.aet.hephaestus.testconfig.TestUserFactory;
import de.tum.cit.aet.hephaestus.testconfig.WorkspacePortFixtures;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceRequest;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.GitLabSyncProperties;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.GitLabGraphQlClientProvider;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.GitLabGraphQlResponseHandler;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.GitLabUserLookup;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.graphql.GitLabDescendantGroupResponse;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.graphql.GitLabGroupMemberResponse;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.graphql.GitLabGroupResponse;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.monitoring.GitLabRepositorySelectionService;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.organization.dto.GitLabMemberEventDTO;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.repository.collaborator.GitLabCollaboratorSyncService;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.repository.collaborator.GitLabProjectUsersClient;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.team.GitLabTeamProcessor;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.team.GitLabTeamSyncService;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.user.GitLabUserService;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.workspace.GitLabEventPreparation;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.workspace.GitLabOrganizationLinkService;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.workspace.GitLabProjectAdmission;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.workspace.GitLabRouteTestFixtures;
import de.tum.cit.aet.hephaestus.work.scm.common.FragmentMergingDocumentSource;
import de.tum.cit.aet.hephaestus.work.scm.common.SourceWrites;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.Organization;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.OrganizationMemberRole;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.OrganizationMembership;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.OrganizationMembershipRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.OrganizationRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryObservationStore;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.collaborator.RepositoryCollaborator;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.collaborator.RepositoryCollaboratorRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.team.Team;
import de.tum.cit.aet.hephaestus.work.scm.domain.team.TeamRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.team.membership.TeamMembership;
import de.tum.cit.aet.hephaestus.work.scm.domain.team.membership.TeamMembershipRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.ErasedScmPeople;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.UserRepository;
import de.tum.cit.aet.hephaestus.work.scm.workspace.adapter.WorkspaceOrganizationMembershipAdapter;
import de.tum.cit.aet.hephaestus.work.scm.workspace.adapter.WorkspaceOrganizationMembershipAdapter.MembershipChangedEvent;
import de.tum.cit.aet.hephaestus.work.scm.workspace.adapter.WorkspaceOrganizationMembershipAdapter.OrganizationSyncedEvent;
import de.tum.cit.aet.hephaestus.work.scm.workspace.adapter.WorkspaceTeamMembershipAdapter;
import de.tum.cit.aet.hephaestus.work.spi.ItemRegistration;
import de.tum.cit.aet.hephaestus.work.spi.WorkspaceRepositoryMonitors;
import de.tum.cit.aet.hephaestus.work.spi.WorkspaceSyncStates;
import de.tum.cit.aet.hephaestus.work.sync.StoredSyncJob;
import de.tum.cit.aet.hephaestus.work.sync.SyncJobRequest;
import de.tum.cit.aet.hephaestus.work.sync.SyncJobService;
import de.tum.cit.aet.hephaestus.work.sync.SyncJobTrigger;
import de.tum.cit.aet.hephaestus.work.sync.SyncJobType;
import de.tum.cit.aet.hephaestus.work.sync.SyncRequests;
import de.tum.cit.aet.hephaestus.work.sync.SyncRunFence;
import de.tum.cit.aet.hephaestus.work.sync.SyncRunLostException;
import de.tum.cit.aet.hephaestus.work.workspace.RepositoryToMonitor;
import de.tum.cit.aet.hephaestus.work.workspace.RepositoryToMonitorRepository;
import de.tum.cit.aet.hephaestus.workspaces.Membership;
import de.tum.cit.aet.hephaestus.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.workspaces.MembershipRepository;
import de.tum.cit.aet.hephaestus.workspaces.MembershipService;
import de.tum.cit.aet.hephaestus.workspaces.ProviderMembers;
import de.tum.cit.aet.hephaestus.workspaces.ProviderSyncLocks;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspaces.spi.MemberConnections;
import de.tum.cit.aet.hephaestus.workspaces.spi.MembershipReviewSelection;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceLookup;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceProviderAccounts;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceRoots;
import graphql.language.NonNullType;
import graphql.language.OperationDefinition;
import graphql.parser.Parser;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.AdditionalAnswers;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.config.AutowireCapableBeanFactory;
import org.springframework.core.io.ClassPathResource;
import org.springframework.graphql.client.ClientGraphQlRequest;
import org.springframework.graphql.client.ClientGraphQlResponse;
import org.springframework.graphql.client.GraphQlClientInterceptor;
import org.springframework.graphql.client.HttpGraphQlClient;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

class GitLabMembershipReconciliationIntegrationTest extends BaseIntegrationTest {
    @Autowired
    private WorkspaceSyncStates syncStates;

    @Autowired
    private ProviderSyncLocks providerSyncLocks;

    @Autowired
    private ProviderMembers providerMembers;

    @Autowired
    private GitLabProjectAdmission projectAdmission;

    private static final String GITLAB_URL = "https://gitlab.lrz.de";
    private static final String COURSE = "course/intro";
    private static final long COURSE_ID = 500L;
    private static final long OUTER_ID = 400L;
    private static final long ANOTHER_OUTER_ID = 401L;
    private static final long TEAM_1 = 501L;
    private static final long TEAM_2 = 502L;
    private static final long STUDENT = 1001L;
    private static final long ASSISTANT = 1002L;
    private static final long TUTOR = 1003L;
    private static final long OWNER_ID = 999L;
    private static final long TA = 1004L;
    private static final long ANCESTOR = 1005L;
    private static final long GUEST = 1006L;
    private static final long LATE = 1007L;

    /** An e-mail invitation nobody has accepted: GraphQL lists it with no user. */
    private static final String PENDING_INVITATION = """
        {"user":null,"accessLevel":{"stringValue":"DEVELOPER","integerValue":30}}
        """;

    @Autowired
    private ItemIndexService itemWriter;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private OrganizationRepository organizations;

    @Autowired
    private OrganizationMembershipRepository roster;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private WorkspaceRoots roots;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private List<ProviderEventProof> proofs;

    @Autowired
    private ConnectionLocks connectionLocks;

    @Autowired
    private RepositorySourceLocks sourceLocks;

    @Autowired
    private ActiveConnections sources;

    @Autowired
    private MembershipRepository memberships;

    @Autowired
    private MembershipService membershipService;

    @Autowired
    private MembershipReviewSelection reviewSelection;

    @Autowired
    private UserRepository users;

    @Autowired
    private GitLabTeamProcessor teamProcessor;

    @Autowired
    private GitLabGroupProcessor groupProcessor;

    @Autowired
    private TeamRepository teams;

    @Autowired
    private TeamMembershipRepository teamMemberships;

    @Autowired
    private RepositoryRepository repositories;

    @Autowired
    private RepositoryObservationStore observations;

    @Autowired
    private RepositoryCollaboratorRepository collaborators;

    @Autowired
    private GitLabGraphQlResponseHandler responseHandler;

    @Autowired
    private GitLabSyncProperties gitLabProperties;

    @Autowired
    private GitLabUserService gitLabUserService;

    @Autowired
    private ErasedScmPeople erased;

    @Autowired
    private GitLabOrganizationLinkService organizationLinkService;

    @Autowired
    private WorkspaceOrganizationMembershipAdapter organizationMembershipListener;

    @Autowired
    private WorkspaceTeamMembershipAdapter teamMembershipListener;

    @Autowired
    private TransactionTemplate transactionTemplate;

    @Autowired
    private SourceWrites sourceWrites;

    @Autowired
    private CredentialBundleConverter credentials;

    @Autowired
    private GitLabMemberEventHandler memberHandler;

    @Autowired
    private PracticeReviewCoverageService coverage;

    @Autowired
    ReviewSettingsService reviewSettings;

    @Autowired
    private RepositoryToMonitorRepository monitors;

    @Autowired
    private WorkspaceLookup workspaceLookup;

    @Autowired
    private WorkspaceProviderAccounts providerAccounts;

    @Autowired
    private WorkspaceRepositoryMonitors monitorPort;

    @Autowired
    private RepositorySources repositorySources;

    @Autowired
    private AutowireCapableBeanFactory beanFactory;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private ConnectionSettings connectionSettings;

    /** GitLab's answers by operation and group path, each consumed in order. */
    private final Map<String, Deque<String>> answers = new HashMap<>();

    /** A change made while GitLab answers the request of that operation and path, once. */
    private final Map<String, Runnable> whileAnswering = new HashMap<>();

    private String lastRequest = "";

    /** The {@code relations} each request asked GitLab for, by operation and group path. */
    private final Map<String, Object> relationsAsked = new HashMap<>();

    private GitLabGraphQlClientProvider clients;
    private GitLabGroupMemberSyncService memberSync;
    private GitLabTeamSyncService teamSync;
    private GitLabCollaboratorSyncService collaboratorSync;
    private GitLabSelectedMembershipProjection projection;
    private GitLabSelectionSnapshots snapshots;

    @Autowired
    private GitLabRepositorySelectionService selectionService;

    private Workspace workspace;
    private Organization course;
    private IdentityProvider gitLab;
    private User owner;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        answers.clear();
        relationsAsked.clear();
        whileAnswering.clear();
        gitLab = providers
                .findByTypeAndServerUrl(IdentityProviderType.GITLAB, GITLAB_URL)
                .orElseGet(() -> providers.save(new IdentityProvider(IdentityProviderType.GITLAB, GITLAB_URL)));

        course = new Organization();
        course.setNativeId(COURSE_ID);
        course.setLogin(COURSE);
        course.setName("intro");
        course.setAvatarUrl("");
        course.setHtmlUrl(GITLAB_URL + "/" + COURSE);
        course.setCreatedAt(Instant.now());
        course.setUpdatedAt(Instant.now());
        course.setProviderId(Objects.requireNonNull(gitLab.getId()));
        course = organizations.save(course);

        workspace = WorkspaceTestFixtures.persistGitLabWorkspace(
                workspaces, connections, WorkspaceTestFixtures.gitLabPatWorkspace(COURSE), GITLAB_URL, COURSE_ID);
        WorkspaceTestFixtures.linkOrganization(workspace, course.getId());
        workspace = WorkspaceTestFixtures.saveWithSettings(workspaces, jdbc, workspace);
        owner = users.save(TestUserFactory.createUser(OWNER_ID, "owner", gitLab));
        membershipService.createMembership(workspace, ensureAccount(owner), WorkspaceRole.OWNER);

        clients = mock(GitLabGraphQlClientProvider.class);
        when(clients.forScope(anyLong(), any())).thenReturn(gitLabClient());
        memberSync = memberSync(erased);
        teamSync = new GitLabTeamSyncService(
                teams,
                teamMemberships,
                repositories,
                clients,
                responseHandler,
                teamProcessor,
                gitLabUserService,
                organizationLinkService,
                gitLabProperties,
                collaborators,
                sourceWrites,
                teamMembershipListener);
        collaboratorSync = new GitLabCollaboratorSyncService(
                collaborators,
                observations,
                clients,
                responseHandler,
                gitLabUserService,
                gitLabProperties,
                transactionTemplate,
                organizationLinkService,
                projectAdmission,
                mock(GitLabProjectUsersClient.class));
        snapshots = new GitLabSelectionSnapshots(
                workspaceLookup,
                providerAccounts,
                syncStates,
                monitorPort,
                connectionLocks,
                beanFactory.getBean(SyncRunFence.class),
                sources,
                repositorySources,
                beanFactory.getBean(MemberConnections.class));
        // Its persistence context, as the container injects it.
        beanFactory.autowireBean(snapshots);
        projection = new GitLabSelectedMembershipProjection(
                roster,
                collaboratorSync,
                teamSync,
                gitLabUserService,
                sourceLocks,
                providerSyncLocks,
                transactionTemplate,
                snapshots);
    }

    @Test
    void shouldKeepGroupAndTeamWritesSeparateForMatchingGitLabPathsAndNativeIds() {
        String otherUrl = "https://gitlab.teams.example.test";
        var other = providers.saveAndFlush(new IdentityProvider(IdentityProviderType.GITLAB, otherUrl));
        long otherId = Objects.requireNonNull(other.getId());
        var root = new GitLabGroupResponse(
                "gid://gitlab/Group/" + COURSE_ID,
                COURSE,
                "Second root",
                null,
                otherUrl + "/" + COURSE,
                null,
                "private",
                null);
        var child = new GitLabDescendantGroupResponse(
                "gid://gitlab/Group/" + TEAM_1,
                COURSE + "/alpha",
                "Second child",
                null,
                otherUrl + "/" + COURSE + "/alpha",
                "private",
                null);
        var original = teams.saveAndFlush(team(TEAM_1, "alpha", null));

        Long groupId = groupProcessor.processId(root, otherId);
        var otherCourse =
                organizations.findByNativeIdAndProviderId(COURSE_ID, otherId).orElseThrow();
        teamProcessor.process(
                new GitLabDescendantGroupResponse(
                        "gid://gitlab/Group/" + COURSE_ID,
                        COURSE,
                        "Second root",
                        null,
                        otherUrl + "/" + COURSE,
                        "private",
                        null),
                otherCourse,
                null);
        var inserted = Objects.requireNonNull(teamProcessor.process(child, otherCourse, null));
        var replay = Objects.requireNonNull(teamProcessor.process(child, otherCourse, null));

        assertThat(groupId).isNotNull().isNotEqualTo(course.getId());
        assertThat(organizations
                        .findByNativeIdAndProviderId(COURSE_ID, otherId)
                        .orElseThrow()
                        .getName())
                .isEqualTo("Second root");
        assertThat(teams.findByNativeIdAndProviderId(COURSE_ID, otherId)
                        .orElseThrow()
                        .getName())
                .isEqualTo("Second root");
        assertThat(replay.getId()).isEqualTo(inserted.getId()).isNotEqualTo(original.getId());
        assertThat(teams.findByNativeIdAndProviderId(TEAM_1, otherId)
                        .orElseThrow()
                        .getName())
                .isEqualTo("Second child");
        assertThat(teams.findById(original.getId()).orElseThrow().getName()).isEqualTo(original.getName());
    }

    @Test
    void shouldKeepMembershipsWithTheOriginalGroupWhenAnotherGroupReusesItsPath() {
        long providerId = Objects.requireNonNull(gitLab.getId());
        Team original = teams.saveAndFlush(team(TEAM_1, "alpha", null));
        teamMemberships.saveAndFlush(new TeamMembership(original, owner, TeamMembership.Role.MAINTAINER));
        var replacement = new GitLabDescendantGroupResponse(
                "gid://gitlab/Group/" + TEAM_2,
                COURSE + "/alpha",
                "New group",
                null,
                GITLAB_URL + "/" + COURSE + "/alpha",
                "private",
                null);
        var moved = new GitLabDescendantGroupResponse(
                "gid://gitlab/Group/" + TEAM_1,
                COURSE + "/beta",
                "Moved group",
                null,
                GITLAB_URL + "/" + COURSE + "/beta",
                "private",
                null);

        teamProcessor.process(replacement, course, null);
        teamProcessor.process(moved, course, null);

        Team current = teams.findByNativeIdAndProviderId(TEAM_2, providerId).orElseThrow();
        Team previous = teams.findByNativeIdAndProviderId(TEAM_1, providerId).orElseThrow();
        assertThat(previous.getId()).isEqualTo(original.getId());
        assertThat(previous.getSlug()).isEqualTo("beta");
        assertThat(current.getId()).isNotEqualTo(original.getId());
        assertThat(current.getSlug()).isEqualTo("alpha");
        assertThat(teamMemberships.existsByTeam_IdAndUser_Id(previous.getId(), owner.getId()))
                .isTrue();
        assertThat(teamMemberships.existsByTeam_IdAndUser_Id(current.getId(), owner.getId()))
                .isFalse();
    }

    @Test
    void shouldChangeNoTeamAndNoMembershipWhenAnotherGroupAnswersOnTheCoursePath() {
        User tutor = users.save(TestUserFactory.createUser(TUTOR, "tutor", gitLab));
        Team root = teams.save(team(COURSE_ID, "intro", null));
        Team teamOne = teams.save(team(TEAM_1, "team-1", root.getId()));
        teamMemberships.save(new TeamMembership(teamOne, tutor, TeamMembership.Role.MEMBER));
        answer("GetGroupMembers " + COURSE, page(false, member(STUDENT, "student", 30)));
        memberSync.syncGroupMemberships(workspace.getId(), COURSE, course);
        assertThat(workspaceRoleOf(TUTOR)).contains(WorkspaceRole.MEMBER);
        long anotherId = COURSE_ID + 100;

        answer("GetGroupMembers " + COURSE, groupPage(anotherId, page(false, member(ASSISTANT, "assistant", 40))));
        assertThat(memberSync.syncGroupMemberships(workspace.getId(), COURSE, course))
                .isEqualTo(-1);
        answer("GetGroup " + COURSE, """
            {"data":{"group":{%s,"parent":null}}}
            """.formatted(group(anotherId, COURSE)));
        answer("GetGroupDescendants " + COURSE, """
            {"data":{"group":{"id":"gid://gitlab/Group/%d",
             "descendantGroups":{"pageInfo":{"hasNextPage":false,"endCursor":null},"nodes":[]}}}}
            """.formatted(anotherId));
        assertThat(teamSync.syncTeamsForGroup(workspace.getId(), COURSE))
                .isEqualTo(new GitLabTeamSyncService.Result(0, false));

        assertThat(workspaceRoleOf(STUDENT)).contains(WorkspaceRole.MEMBER);
        assertThat(workspaceRoleOf(TUTOR)).contains(WorkspaceRole.MEMBER);
        assertThat(workspaceRoleOf(owner)).contains(WorkspaceRole.OWNER);
        assertThat(groupRoleOf(STUDENT)).contains(OrganizationMemberRole.MEMBER);
        assertThat(users.findByNativeIdAndProviderId(ASSISTANT, Objects.requireNonNull(gitLab.getId())))
                .isEmpty();
        assertThat(teams.findAllByOrganizationIdAndProviderId(
                        Objects.requireNonNull(course.getId()), course.getProviderId()))
                .extracting(Team::getNativeId)
                .containsExactlyInAnyOrder(COURSE_ID, TEAM_1);
        assertThat(teamMemberships.existsByTeam_IdAndUser_Id(teamOne.getId(), tutor.getId()))
                .isTrue();
    }

    /**
     * The course lies in another connected group that stored the teams first. Both groups list them, so the first one
     * keeps them until GitLab shows by the IDs of the parents that the course left it.
     */
    @ParameterizedTest
    @CsvSource({"inside,true", "hidden,true", "unanswered,true", "outside,false"})
    void shouldMoveTheTeamsOfAnInnerGroupOnlyWhenItsParentsShowThatItLeftTheOuterOne(
            String parents, boolean staysWithTheOuterGroup) {
        Organization outer = outerGroup();
        Team outerRoot = team(OUTER_ID, "course", null);
        outerRoot.setOrganization(outer);
        outerRoot = teams.save(outerRoot);
        Team root = team(COURSE_ID, "intro", outerRoot.getId());
        root.setOrganization(outer);
        root = teams.save(root);
        Team teamOne = team(TEAM_1, "intro/team-1", root.getId());
        teamOne.setOrganization(outer);
        teamOne = teams.save(teamOne);
        answerTeamSync(page(false), page(false));
        answers.remove("GetGroup " + COURSE);
        long parentId = "inside".equals(parents) ? OUTER_ID : ANOTHER_OUTER_ID;
        answer("GetGroup " + COURSE, """
            {"data":{"group":{%s,"parent":%s}}}
            """.formatted(
                        group(COURSE_ID, COURSE), "hidden".equals(parents) ? "null" : """
                            {"id":"gid://gitlab/Group/%d","fullPath":"course"}\
                            """.formatted(parentId)));
        if ("outside".equals(parents)) {
            answer("GetGroupsByIds null", """
                {"data":{"groups":{"nodes":[{%s,"parent":null}]}}}
                """.formatted(group(ANOTHER_OUTER_ID, "course")));
        } else if ("unanswered".equals(parents)) {
            answer("GetGroupsByIds null", "{\"data\":{\"groups\":{\"nodes\":[]}}}");
        }

        assertThat(teamSync.syncTeamsForGroup(workspace.getId(), COURSE).teams())
                .isEqualTo(2);

        Organization holder = staysWithTheOuterGroup ? outer : course;
        assertThat(organizationIdOf(root)).isEqualTo(holder.getId());
        assertThat(organizationIdOf(teamOne)).isEqualTo(holder.getId());
        Team storedRoot = teams.findById(root.getId()).orElseThrow();
        Team storedTeamOne = teams.findById(teamOne.getId()).orElseThrow();
        assertThat(storedRoot.getSlug()).isEqualTo("intro");
        assertThat(storedTeamOne.getSlug()).isEqualTo(staysWithTheOuterGroup ? "intro/team-1" : "team-1");
        assertThat(storedTeamOne.getParentId()).isEqualTo(root.getId());
        // A parent that GitLab names and nobody stored is none here; one that it does not name stays as it was.
        assertThat(storedRoot.getParentId())
                .isEqualTo("inside".equals(parents) || "hidden".equals(parents) ? outerRoot.getId() : null);
        assertThat(teams.findById(outerRoot.getId())).isPresent();
    }

    @Test
    void shouldRemoveOnlyTheTeamsOfTheConnectedGroupWhenAListingOmitsThem() {
        Organization outer = outerGroup();
        Team outerTeam = team(TEAM_2, "elsewhere", null);
        outerTeam.setOrganization(outer);
        outerTeam = teams.save(outerTeam);
        Team unclaimed = teams.save(team(TEAM_2 + 100, "unclaimed", null));
        leaveWithoutOrganization(unclaimed);
        Team gone = teams.save(team(TEAM_2 + 200, "gone", null));
        answerTeamSync(page(false), page(false));

        assertThat(teamSync.syncTeamsForGroup(workspace.getId(), COURSE).complete())
                .isTrue();

        assertThat(organizationIdOf(outerTeam)).isEqualTo(outer.getId());
        assertThat(organizationIdOf(unclaimed)).isNull();
        assertThat(teams.findById(gone.getId())).isEmpty();
    }

    @Test
    void shouldGiveATeamWithoutAnOrganizationToTheGroupThatListsIt() {
        Team unclaimed = teams.save(team(TEAM_1, "former/path", null));
        leaveWithoutOrganization(unclaimed);
        answerTeamSync(page(false), page(false));

        teamSync.syncTeamsForGroup(workspace.getId(), COURSE);

        assertThat(organizationIdOf(unclaimed)).isEqualTo(course.getId());
        assertThat(teams.findById(unclaimed.getId()).orElseThrow().getSlug()).isEqualTo("team-1");
    }

    private void leaveWithoutOrganization(Team team) {
        jdbc.update(
                "UPDATE team SET organization_id = NULL, organization_missing_since = now() WHERE id = ?",
                team.getId());
    }

    private @Nullable Long organizationIdOf(Team team) {
        return jdbc.queryForObject("SELECT organization_id FROM team WHERE id = ?", Long.class, team.getId());
    }

    private Organization outerGroup() {
        Organization outer = new Organization();
        outer.setNativeId(OUTER_ID);
        outer.setLogin("course");
        outer.setName("course");
        outer.setAvatarUrl("");
        outer.setHtmlUrl(GITLAB_URL + "/course");
        outer.setCreatedAt(Instant.now());
        outer.setUpdatedAt(Instant.now());
        outer.setProviderId(Objects.requireNonNull(gitLab.getId()));
        return organizations.save(outer);
    }

    @Test
    void shouldNotEnrollAnUnlistedTeamsMemberWhenAnotherRosterIsUnreadable() {
        User former = users.save(TestUserFactory.createUser(STUDENT, "former", gitLab));
        User current = users.save(TestUserFactory.createUser(TUTOR, "current", gitLab));
        Team unlisted = teams.save(team(TEAM_2, "gone", null));
        Team listed = teams.save(team(TEAM_1, "team-1", null));
        teamMemberships.save(new TeamMembership(unlisted, former, TeamMembership.Role.MEMBER));
        teamMemberships.save(new TeamMembership(listed, current, TeamMembership.Role.MEMBER));
        assertThat(workspaceRoleOf(former)).isEmpty();
        answerTeamSync(page(false), "{\"data\":{\"group\":null}}");

        assertThat(teamSync.syncTeamsForGroup(workspace.getId(), COURSE).complete())
                .isFalse();

        assertThat(teams.findById(unlisted.getId())).isEmpty();
        assertThat(workspaceRoleOf(former)).isEmpty();
        assertThat(workspaceRoleOf(current)).contains(WorkspaceRole.MEMBER);
    }

    @Test
    void shouldKeepTheReplacementTeamWhenItsPathChangesHandsDuringTheMemberRead() {
        String path = COURSE + "/team-1";
        long providerId = Objects.requireNonNull(gitLab.getId());
        User former = users.save(TestUserFactory.createUser(STUDENT, "former", gitLab));
        Team previous = teams.save(team(TEAM_1, "team-1", null));
        teamMemberships.save(new TeamMembership(previous, former, TeamMembership.Role.MEMBER));
        answerTeamSync(page(false), TEAM_2, page(false));
        whileAnswering.put("GetGroupMembers " + path, () -> {
            var group = new GitLabDescendantGroupResponse(
                    "gid://gitlab/Group/" + TEAM_2,
                    path,
                    "Replacement",
                    null,
                    GITLAB_URL + "/" + path,
                    "private",
                    null);
            Team replacement = Objects.requireNonNull(teamProcessor.process(group, course, null));
            teamMemberships.save(new TeamMembership(replacement, owner, TeamMembership.Role.MAINTAINER));
        });

        assertThat(teamSync.syncTeamsForGroup(workspace.getId(), COURSE).complete())
                .isFalse();

        Team current = teams.findByNativeIdAndProviderId(TEAM_2, providerId).orElseThrow();
        assertThat(current.getSlug()).isEqualTo("team-1");
        assertThat(workspaceRoleOf(former)).isEmpty();
        assertThat(teamMemberships.existsByTeam_IdAndUser_Id(current.getId(), owner.getId()))
                .isTrue();
    }

    @ParameterizedTest
    @ValueSource(longs = {TEAM_1, TEAM_2})
    void shouldUseProjectGrantsOnlyForTheGroupThatOwnsTheProject(long projectGroupId) {
        String path = COURSE + "/team-1";
        Organization subgroup = new Organization();
        subgroup.setProviderId(Objects.requireNonNull(gitLab.getId()));
        subgroup.setNativeId(projectGroupId);
        subgroup.setLogin(path);
        subgroup.setName("team-1");
        subgroup.setHtmlUrl(GITLAB_URL + "/" + path);
        Repository project = new Repository();
        project.setOrganization(organizations.save(subgroup));
        project.setNativeId(7001L);
        project.setProviderId(Objects.requireNonNull(gitLab.getId()));
        project.setName("demo");
        project.setNameWithOwner(path + "/demo");
        project.setHtmlUrl(GITLAB_URL + "/" + path + "/demo");
        project.setDefaultBranch("main");
        project = repositories.save(project);
        User student = users.save(TestUserFactory.createUser(STUDENT, "student", gitLab));
        collaborators.save(new RepositoryCollaborator(project, student, RepositoryCollaborator.Permission.WRITE));
        answerTeamSync(page(false), page(false));

        assertThat(teamSync.syncTeamsForGroup(workspace.getId(), COURSE).complete())
                .isTrue();

        long providerId = Objects.requireNonNull(gitLab.getId());
        var team = teams.findByNativeIdAndProviderId(TEAM_1, providerId).orElseThrow();
        assertThat(teamMemberships.existsByTeam_IdAndUser_Id(team.getId(), student.getId()))
                .isEqualTo(projectGroupId == TEAM_1);
        var permissions =
                teams.findWithRepoPermissionsById(team.getId()).orElseThrow().getRepoPermissions();
        if (projectGroupId == TEAM_1) {
            assertThat(permissions)
                    .extracting(permission -> permission.getRepository().getId())
                    .containsExactly(project.getId());
        } else {
            assertThat(permissions).isEmpty();
        }
    }

    @Test
    void shouldAdmitAnInheritedStudentAndHoldEachMembersHighestGrant() {
        answer("GetGroupMembers " + COURSE + " DIRECT", page(false, member(ASSISTANT, "assistant", 30)));
        answer("GetGroupMembers " + COURSE + " INHERITED", page(false, member(STUDENT, "student", 30)));
        answer("GetGroupMembers " + COURSE + " SHARED_FROM_GROUPS", page(false, member(ASSISTANT, "assistant", 40)));
        answer(
                "GetGroupMembers " + COURSE,
                page(
                        false,
                        member(STUDENT, "student", 30),
                        member(ASSISTANT, "assistant", 40),
                        member(ASSISTANT, "assistant", 30)));

        assertThat(memberSync.syncGroupMemberships(workspace.getId(), COURSE, course))
                .isEqualTo(2);

        assertThat(roster.findByOrganizationIdAndUserId(course.getId(), userId(STUDENT))
                        .orElseThrow()
                        .getMembershipOrigin())
                .isEqualTo("INHERITED");
        assertThat(roster.findByOrganizationIdAndUserId(course.getId(), userId(ASSISTANT))
                        .orElseThrow()
                        .getMembershipOrigin())
                .isEqualTo("INVITED");
        assertThat(relationsAsked.get("GetGroupMembers " + COURSE))
                .as("the connected group's effective members, as GET /groups/:id/members/all" + " lists them")
                .isEqualTo(List.of("DIRECT", "INHERITED", "SHARED_FROM_GROUPS"));
        assertThat(groupRoleOf(STUDENT)).contains(OrganizationMemberRole.MEMBER);
        assertThat(groupRoleOf(ASSISTANT)).contains(OrganizationMemberRole.ADMIN);
        assertThat(workspaceRoleOf(ASSISTANT)).contains(WorkspaceRole.ADMIN);
        assertThat(eligibleAccounts()).contains(accountId(userId(STUDENT)), accountId(userId(ASSISTANT)));
    }

    @Test
    void shouldShowInheritedSubgroupMembershipWithoutGrantingWorkspaceAccess() {
        String subgroup = "GetGroupMembers " + COURSE + "/team-1 ";
        answerTeamSync(page(false), page(false, member(ASSISTANT, "assistant", 40)));
        answer(subgroup + "DIRECT", groupPage(TEAM_1, page(false, member(ASSISTANT, "assistant", 40))));
        answer(
                subgroup + "INHERITED",
                groupPage(TEAM_1, page(true, member(STUDENT, "student", 30))),
                groupPage(TEAM_1, page(false)));
        teamSync.syncTeamsForGroup(workspace.getId(), COURSE);
        var teamId = teams.findByNativeIdAndProviderId(TEAM_1, Objects.requireNonNull(gitLab.getId()))
                .orElseThrow()
                .getId();
        var studentId = userId(STUDENT);
        assertThat(teamMemberships
                        .findByTeam_IdAndUser_Id(teamId, userId(ASSISTANT))
                        .orElseThrow()
                        .getMembershipOrigin())
                .isEqualTo("DIRECT");
        assertThat(teamMemberships.existsByTeam_IdAndUser_Id(teamId, studentId)).isFalse();
        assertThat(workspaceRoleOf(STUDENT)).isEmpty();
        assertThat(inheritedRoles(teamId, studentId)).containsExactly("DEVELOPER");

        answerTeamSync(page(false), page(false));
        answer(
                subgroup + "INHERITED",
                groupPage(TEAM_1, page(true, member(STUDENT, "student", 40))),
                "{\"data\":{\"group\":null}}");
        teamSync.syncTeamsForGroup(workspace.getId(), COURSE);
        assertThat(inheritedRoles(teamId, studentId)).containsExactly("DEVELOPER");

        answerTeamSync(page(false), page(false));
        teamSync.syncTeamsForGroup(workspace.getId(), COURSE);
        assertThat(inheritedRoles(teamId, studentId)).isEmpty();
    }

    private List<@Nullable String> inheritedRoles(long teamId, long userId) {
        return jdbc.queryForList(
                "SELECT native_role FROM team_inherited_member WHERE team_id=? AND user_id=?",
                String.class,
                teamId,
                userId);
    }

    @Test
    void shouldKeepEveryRoleWhenALaterRosterPageCannotBeReadUntilAWholeListingLowersIt() {
        answer(
                "GetGroupMembers " + COURSE,
                page(false, member(STUDENT, "student", 30), member(ASSISTANT, "assistant", 40)));
        memberSync.syncGroupMemberships(workspace.getId(), COURSE, course);

        // Page one lists only the assistant's lower direct grant; page two, with the inherited one,
        // is unreadable.
        answer(
                "GetGroupMembers " + COURSE,
                page(true, member(ASSISTANT, "assistant", 30)),
                "{\"data\":{\"group\":null}}");
        assertThat(memberSync.syncGroupMemberships(workspace.getId(), COURSE, course))
                .isEqualTo(-1);
        assertThat(groupRoleOf(ASSISTANT)).contains(OrganizationMemberRole.ADMIN);
        assertThat(workspaceRoleOf(ASSISTANT)).contains(WorkspaceRole.ADMIN);
        assertThat(workspaceRoleOf(STUDENT)).contains(WorkspaceRole.MEMBER);

        answer("GetGroupMembers " + COURSE, page(false, member(ASSISTANT, "assistant", 30)));
        assertThat(memberSync.syncGroupMemberships(workspace.getId(), COURSE, course))
                .isEqualTo(1);
        assertThat(workspaceRoleOf(ASSISTANT)).contains(WorkspaceRole.MEMBER);
        assertThat(workspaceRoleOf(STUDENT)).isEmpty();
    }

    @Test
    void shouldKeepATeamOnlyTutorThroughAnUnreadableTeamAndRevokeThemInThePassThatDropsTheirLastTeam() {
        User tutor = users.save(TestUserFactory.createUser(TUTOR, "tutor", gitLab));
        Team root = teams.save(team(COURSE_ID, "intro", null));
        Team teamOne = teams.save(team(TEAM_1, "team-1", root.getId()));
        teamMemberships.save(new TeamMembership(teamOne, tutor, TeamMembership.Role.MAINTAINER));
        answer("GetGroupMembers " + COURSE, page(false, member(STUDENT, "student", 30)));
        memberSync.syncGroupMemberships(workspace.getId(), COURSE, course);
        assertThat(workspaceRoleOf(TUTOR)).as("a team still lists them").contains(WorkspaceRole.MEMBER);

        answerTeamSync(page(false), "{\"data\":{\"group\":null}}");
        assertThat(teamSync.syncTeamsForGroup(workspace.getId(), COURSE).complete())
                .isFalse();
        assertThat(workspaceRoleOf(TUTOR)).contains(WorkspaceRole.MEMBER);
        assertThat(eligibleAccounts()).contains(accountId(tutor.getId()));
        assertThat(workspaceRoleOf(STUDENT))
                .as("absent from the incomplete team list")
                .contains(WorkspaceRole.MEMBER);

        answerTeamSync(page(false), page(false));
        assertThat(teamSync.syncTeamsForGroup(workspace.getId(), COURSE).complete())
                .isTrue();
        assertThat(relationsAsked.get("GetGroupMembers " + COURSE + "/team-1"))
                .as("a team's own grants; the team hierarchy carries what it inherits")
                .isEqualTo(GitLabGroupMemberResponse.TEAM_RELATIONS);
        assertThat(workspaceRoleOf(TUTOR)).isEmpty();
        assertThat(eligibleAccounts()).doesNotContain(accountId(tutor.getId()));
        assertThat(workspaceRoleOf(STUDENT)).contains(WorkspaceRole.MEMBER);
    }

    @Test
    void shouldEndMembershipWhenAStudentLeavesTheReconnectedGroup() {
        answer("GetGroupMembers " + COURSE, page(false, member(STUDENT, "student", 30)));
        memberSync.syncGroupMemberships(workspace.getId(), COURSE, course);
        assertThat(workspaceRoleOf(STUDENT)).contains(WorkspaceRole.MEMBER);

        var source = connections
                .findActive(workspace.getId(), IntegrationKind.GITLAB)
                .orElseThrow();
        ConnectionFixtures.reachState(source, ConnectionState.DISCONNECTED);
        connections.saveAndFlush(source);
        var saved = connections
                .findByIdAndWorkspaceId(source.getId(), workspace.getId())
                .orElseThrow();
        ConnectionFixtures.reachState(saved, ConnectionState.ACTIVE);
        connections.saveAndFlush(saved);

        answer("GetGroupMembers " + COURSE, page(false));
        memberSync.syncGroupMemberships(workspace.getId(), COURSE, course);
        assertThat(workspaceRoleOf(STUDENT)).isEmpty();
        assertThat(workspaceRoleOf(owner)).contains(WorkspaceRole.OWNER);
    }

    @Test
    void shouldRemoveAHiddenStudentGitLabNoLongerListsAndHideThemAgainWhenTheyReturn() {
        answer("GetGroupMembers " + COURSE, page(false, member(STUDENT, "student", 30)));
        memberSync.syncGroupMemberships(workspace.getId(), COURSE, course);
        Membership hidden = memberships
                .findByWorkspace_IdAndId_AccountId(workspace.getId(), accountId(userId(STUDENT)))
                .orElseThrow();
        hidden.setHidden(true);
        memberships.save(hidden);

        answer("GetGroupMembers " + COURSE, page(false));
        memberSync.syncGroupMemberships(workspace.getId(), COURSE, course);
        assertThat(workspaceRoleOf(STUDENT)).isEmpty();
        assertThat(eligibleAccounts()).doesNotContain(accountId(userId(STUDENT)));
        assertThat(memberships
                        .findByWorkspace_IdAndId_AccountId(workspace.getId(), accountId(userId(STUDENT)))
                        .map(member -> member.isHidden() && member.getLeftAt() != null)
                        .orElse(false))
                .isTrue();

        answer("GetGroupMembers " + COURSE, page(false, member(STUDENT, "student", 30)));
        memberSync.syncGroupMemberships(workspace.getId(), COURSE, course);
        assertThat(memberships
                        .findByWorkspace_IdAndId_AccountId(workspace.getId(), accountId(userId(STUDENT)))
                        .map(Membership::isHidden))
                .contains(true);
        assertThat(memberships
                        .findByWorkspace_IdAndId_AccountId(workspace.getId(), accountId(userId(STUDENT)))
                        .map(member -> member.isHidden() && member.getLeftAt() != null)
                        .orElse(false))
                .isFalse();
    }

    @Test
    void shouldKeepTheOwnerAndCountNeitherTheirOtherProviderProfileNorASameNamedAccount() {
        IdentityProvider gitHub = providers
                .findByTypeAndServerUrl(IdentityProviderType.GITHUB, "https://github.com")
                .orElseGet(
                        () -> providers.save(new IdentityProvider(IdentityProviderType.GITHUB, "https://github.com")));
        User ownerOnGitHub = users.save(TestUserFactory.createUser(OWNER_ID, "owner", gitHub));
        membershipService.createMembership(workspace, ensureAccount(ownerOnGitHub), WorkspaceRole.OWNER);
        User studentOnGitHub = users.save(TestUserFactory.createUser(STUDENT, "student", gitHub));
        // An earlier GitLab account under the same username; GitLab identifies people by id, not by
        // name.
        User formerStudentName = users.save(TestUserFactory.createUser(2001L, "student", gitLab));
        answer("GetGroupMembers " + COURSE, page(false, member(STUDENT, "student", 30)));

        memberSync.syncGroupMemberships(workspace.getId(), COURSE, course);

        assertThat(workspaceRoleOf(owner))
                .as("an owner stays, whatever the roster says")
                .contains(WorkspaceRole.OWNER);
        assertThat(workspaceRoleOf(ownerOnGitHub)).contains(WorkspaceRole.OWNER);
        assertThat(workspaceRoleOf(studentOnGitHub)).isEmpty();
        assertThat(workspaceRoleOf(formerStudentName)).isEmpty();
        assertThat(eligibleAccounts())
                .as("the owner's GitHub profile authors no GitLab work")
                .containsExactlyInAnyOrder(accountId(userId(STUDENT)), accountId(owner.getId()));
        assertThat(coverage.summary(WorkspacePortFixtures.reviewWorkspace(workspace), 0)
                        .eligiblePeople())
                .isEqualTo(2);
    }

    @Test
    void shouldAdmitAnInheritedAuthorAtTheReadyOccasionOnASelectedRepositoryAndBaseBranch() {
        String project = COURSE + "/team-1/project";
        var repository = new Repository();
        repository.setNativeId(7002L);
        repository.setProviderId(Objects.requireNonNull(gitLab.getId()));
        repository.setName("project");
        repository.setNameWithOwner(project);
        repository.setDefaultBranch("main");
        repository = repositories.saveAndFlush(repository);
        var monitor = WorkspaceTestFixtures.repositoryMonitor(workspace, project, repository.getNativeId());
        monitors.save(monitor);
        long repositoryItemId = itemWriter
                .importRoot(
                        new ItemRegistration(
                                workspace.getId(), ScmItemEvents.REPOSITORY, repository.getId(), null, null),
                        monitor.getConnectionId())
                .itemId();
        var reviewWorkspace = ReviewSettingsFixtures.replace(
                reviewSettings,
                WorkspacePortFixtures.reviewWorkspace(workspace),
                new WorkspaceReviewScope(
                        ReviewScopeMode.SELECTED,
                        ReviewScopeMode.ALL,
                        List.of(new ReviewRepositoryTarget(repositoryItemId, List.of("main"))),
                        List.of()));
        User student = users.save(TestUserFactory.createUser(STUDENT, "student", gitLab));
        ensureAccount(student);
        PullRequest ready = mergeRequest(student, "main");

        assertThat(coverage.admission(reviewWorkspace)
                        .admits(repositoryItemId, ready.getBaseRefName(), accountId(student.getId()), true))
                .isFalse();

        answer("GetGroupMembers " + COURSE, page(false, member(STUDENT, "student", 30)));
        memberSync.syncGroupMemberships(workspace.getId(), COURSE, course);

        assertThat(coverage.admission(reviewWorkspace)
                        .admits(repositoryItemId, ready.getBaseRefName(), accountId(student.getId()), true))
                .isTrue();
        assertThat(coverage.admission(reviewWorkspace)
                        .admits(repositoryItemId, "develop", accountId(student.getId()), true))
                .as("the base branch still has to be selected")
                .isFalse();
        assertThat(coverage.admission(reviewWorkspace).admits(repositoryItemId, "main", Long.MAX_VALUE, true))
                .isFalse();
    }

    @Test
    void shouldRemoveAStudentWhoLostInheritedAccessDespiteAPendingInvitation() {
        answer(
                "GetGroupMembers " + COURSE,
                page(false, member(STUDENT, "student", 30), member(ASSISTANT, "assistant", 40)));
        memberSync.syncGroupMemberships(workspace.getId(), COURSE, course);
        assertThat(workspaceRoleOf(STUDENT)).contains(WorkspaceRole.MEMBER);

        // GraphQL lists an e-mail invitation nobody has accepted with no user; REST /members/all
        // leaves it out.
        answer("GetGroupMembers " + COURSE, page(false, member(ASSISTANT, "assistant", 40), """
            {"user":null,"accessLevel":{"stringValue":"DEVELOPER","integerValue":30}}
            """));
        assertThat(memberSync.syncGroupMemberships(workspace.getId(), COURSE, course))
                .isEqualTo(1);

        assertThat(groupRoleOf(STUDENT)).isEmpty();
        assertThat(workspaceRoleOf(STUDENT)).isEmpty();
        assertThat(eligibleAccounts()).doesNotContain(accountId(userId(STUDENT)));
        assertThat(workspaceRoleOf(ASSISTANT)).contains(WorkspaceRole.ADMIN);
        assertThat(workspaceRoleOf(owner)).contains(WorkspaceRole.OWNER);
    }

    @Test
    void shouldRecordAProjectOnlyStudentDespiteAPendingInvitationToTheProject() {
        String path = COURSE + "/team-1/demo";
        Repository project = new Repository();
        project.setNativeId(7001L);
        project.setProviderId(Objects.requireNonNull(gitLab.getId()));
        project.setName("demo");
        project.setNameWithOwner(path);
        project.setHtmlUrl(GITLAB_URL + "/" + path);
        project.setDefaultBranch("main");
        project = repositories.save(project);
        RepositoryToMonitor monitor = new RepositoryToMonitor();
        monitor.setNameWithOwner(path);
        monitor.setNativeId(7001L);
        monitor.setWorkspaceId(workspace.getId());
        WorkspaceTestFixtures.bindMonitor(monitor, WorkspaceTestFixtures.sourceId(workspace.getId()));
        monitors.save(monitor);
        answer("GetProjectMembers " + path, """
            {"data":{"project":{"id":"gid://gitlab/Project/7001","projectMembers":{"pageInfo":{"hasNextPage":false,
             "endCursor":null},"nodes":[
             {"user":null,"accessLevel":{"stringValue":"DEVELOPER","integerValue":30}},%s]}}}}
            """.formatted(member(STUDENT, "student", 30)));

        assertThat(collaboratorSync
                        .syncCollaboratorsForRepository(workspace.getId(), project)
                        .isCompleted())
                .isTrue();

        assertThat(collaborators
                        .findByRepositoryIdAndUserId(project.getId(), userId(STUDENT))
                        .map(RepositoryCollaborator::getPermission))
                .contains(RepositoryCollaborator.Permission.WRITE);
    }

    /**
     * A stale collaborator that another transaction deletes first, as the erasure sweep can, does not roll back the
     * collaborator sync: the sync still stores the people that GitLab lists.
     */
    @Test
    void shouldStoreTheListedCollaboratorsWhenAnotherTransactionDeletesAStaleOneFirst() throws Exception {
        String path = COURSE + "/team-1/demo";
        Repository saved = new Repository();
        saved.setNativeId(7001L);
        saved.setProviderId(Objects.requireNonNull(gitLab.getId()));
        saved.setName("demo");
        saved.setNameWithOwner(path);
        saved.setHtmlUrl(GITLAB_URL + "/" + path);
        saved.setDefaultBranch("main");
        Repository project = repositories.save(saved);
        RepositoryToMonitor monitor = new RepositoryToMonitor();
        monitor.setNameWithOwner(path);
        monitor.setNativeId(7001L);
        monitor.setWorkspaceId(workspace.getId());
        WorkspaceTestFixtures.bindMonitor(monitor, WorkspaceTestFixtures.sourceId(workspace.getId()));
        monitors.save(monitor);
        User tutor = users.save(TestUserFactory.createUser(TUTOR, "tutor", gitLab));
        collaborators.save(new RepositoryCollaborator(project, tutor, RepositoryCollaborator.Permission.READ));
        answer("GetProjectMembers " + path, projectPage(7001L, false, member(STUDENT, "student", 30)));

        var deletion = HeldTransaction.holdIn(
                transactionTemplate,
                jdbc,
                () -> jdbc.update(
                        "DELETE FROM repository_collaborator WHERE repository_id = ? AND user_id = ?",
                        project.getId(),
                        tutor.getId()));
        var sync = CompletableFuture.supplyAsync(
                () -> collaboratorSync.syncCollaboratorsForRepository(workspace.getId(), project));
        deletion.commitAfter(
                sync,
                () -> assertThat(sync).as("the sync waits for the deleted row").isNotDone());

        assertThat(sync.get(30, SECONDS).isCompleted()).isTrue();
        assertThat(collaborators
                        .findByRepositoryIdAndUserId(project.getId(), userId(STUDENT))
                        .map(RepositoryCollaborator::getPermission))
                .contains(RepositoryCollaborator.Permission.WRITE);
        assertThat(collaborators.findByRepositoryIdAndUserId(project.getId(), tutor.getId()))
                .isEmpty();
    }

    /**
     * A stale team membership that another transaction deletes first, as the erasure sweep can, does not roll back the
     * team sync: the sync still stores the members that GitLab lists.
     */
    @Test
    void shouldStoreTheListedTeamMembersWhenAnotherTransactionDeletesAStaleOneFirst() throws Exception {
        User tutor = users.save(TestUserFactory.createUser(TUTOR, "tutor", gitLab));
        Team root = teams.save(team(COURSE_ID, "intro", null));
        Team teamOne = teams.save(team(TEAM_1, "team-1", root.getId()));
        teamMemberships.save(new TeamMembership(teamOne, tutor, TeamMembership.Role.MAINTAINER));
        answerTeamSync(page(false), page(false, member(STUDENT, "student", 30)));

        var deletion = HeldTransaction.holdIn(
                transactionTemplate,
                jdbc,
                () -> jdbc.update(
                        "DELETE FROM team_membership WHERE team_id = ? AND user_id = ?",
                        teamOne.getId(),
                        tutor.getId()));
        var sync = CompletableFuture.supplyAsync(() -> teamSync.syncTeamsForGroup(workspace.getId(), COURSE));
        deletion.commitAfter(
                sync,
                () -> assertThat(sync).as("the sync waits for the deleted row").isNotDone());

        assertThat(sync.get(30, SECONDS).complete()).isTrue();
        assertThat(teamMemberships.existsByTeam_IdAndUser_Id(teamOne.getId(), userId(STUDENT)))
                .isTrue();
        assertThat(teamMemberships.existsByTeam_IdAndUser_Id(teamOne.getId(), tutor.getId()))
                .isFalse();
    }

    @Test
    void shouldKeepAProjectOnlyStudentTheConnectedGroupsOwnTeamLists() {
        User student = users.save(TestUserFactory.createUser(STUDENT, "student", gitLab));
        Team root = teams.save(team(COURSE_ID, "intro", null));
        teamMemberships.save(new TeamMembership(root, student, TeamMembership.Role.MEMBER));
        answer("GetGroupMembers " + COURSE, page(false, member(ASSISTANT, "assistant", 40)));

        memberSync.syncGroupMemberships(workspace.getId(), COURSE, course);

        assertThat(workspaceRoleOf(STUDENT)).contains(WorkspaceRole.MEMBER);

        reportNoAccess(STUDENT, COURSE_ID);
        assertThat(teamMemberships.existsByTeam_IdAndUser_Id(root.getId(), student.getId()))
                .as("no access to the group is no direct grant in it either")
                .isFalse();
        assertThat(workspaceRoleOf(STUDENT)).isEmpty();
    }

    @Test
    void shouldChangeNothingWhenAMemberEventArrivesWithoutAnAdmittedRoute() {
        answer("GetGroupMembers " + COURSE, page(false, member(STUDENT, "student", 30)));
        memberSync.syncGroupMemberships(workspace.getId(), COURSE, course);

        transactionTemplate.executeWithoutResult(status -> handle(
                memberHandler,
                new GitLabMemberEventDTO(
                        GitLabMemberEventDTO.EVENT_USER_REMOVE,
                        "intro",
                        COURSE,
                        COURSE_ID,
                        "student",
                        "student",
                        null,
                        STUDENT,
                        null,
                        null,
                        null,
                        null,
                        null)));

        assertThat(groupRoleOf(STUDENT)).contains(OrganizationMemberRole.MEMBER);
        assertThat(workspaceRoleOf(STUDENT)).contains(WorkspaceRole.MEMBER);
    }

    @Test
    void shouldRevokeAStudentAtOnceWhenGitLabReportsNoAccessToTheGroupAndKeepTheOwner() {
        answer(
                "GetGroupMembers " + COURSE,
                page(false, member(STUDENT, "student", 30), member(ASSISTANT, "assistant", 40)));
        memberSync.syncGroupMemberships(workspace.getId(), COURSE, course);
        Membership hidden = memberships
                .findByWorkspace_IdAndId_AccountId(workspace.getId(), accountId(userId(STUDENT)))
                .orElseThrow();
        hidden.setHidden(true);
        memberships.save(hidden);

        reportNoAccess(STUDENT, COURSE_ID);
        reportNoAccess(OWNER_ID, COURSE_ID);

        assertThat(groupRoleOf(STUDENT)).isEmpty();
        assertThat(workspaceRoleOf(STUDENT)).isEmpty();
        assertThat(memberships
                        .findByWorkspace_IdAndId_AccountId(workspace.getId(), accountId(userId(STUDENT)))
                        .map(member -> member.isHidden() && member.getLeftAt() != null)
                        .orElse(false))
                .isTrue();
        assertThat(workspaceRoleOf(ASSISTANT)).as("nobody else is reconciled").contains(WorkspaceRole.ADMIN);
        assertThat(workspaceRoleOf(owner)).contains(WorkspaceRole.OWNER);

        // What the handler signals after storing a reported grant.
        roster.upsertMembership(course.getId(), userId(STUDENT), OrganizationMemberRole.MEMBER);
        organizationMembershipListener.onMemberAdded(new MembershipChangedEvent(
                currentGrant(), course.getId(), COURSE, userId(STUDENT), "student", "DEVELOPER"));
        assertThat(memberships
                        .findByWorkspace_IdAndId_AccountId(workspace.getId(), accountId(userId(STUDENT)))
                        .map(Membership::isHidden))
                .contains(true);
    }

    @Test
    void shouldEndAnErasedStudentsGrantFromALateTeamEdgeAndStillApplyEveryoneElse() {
        answer(
                "GetGroupMembers " + COURSE,
                page(false, member(STUDENT, "student", 30), member(ASSISTANT, "assistant", 40)));
        memberSync.syncGroupMemberships(workspace.getId(), COURSE, course);
        assertThat(workspaceRoleOf(STUDENT)).contains(WorkspaceRole.MEMBER);
        // A team edge that a sync racing the erasure committed after the erasure froze its rows.
        Team root = teams.save(team(COURSE_ID, "intro", null));
        teamMemberships.save(new TeamMembership(
                teams.save(team(TEAM_1, "team-1", root.getId())),
                users.findById(userId(STUDENT)).orElseThrow(),
                TeamMembership.Role.MEMBER));
        erase(STUDENT);

        answer(
                "GetGroupMembers " + COURSE,
                page(false, member(STUDENT, "student", 30), member(ASSISTANT, "assistant", 40), member(TA, "ta", 30)));
        assertThat(memberSync.syncGroupMemberships(workspace.getId(), COURSE, course))
                .as("the erased student is resolved and excluded, so the listing stays complete")
                .isEqualTo(2);

        assertThat(groupRoleOf(STUDENT)).isEmpty();
        assertThat(workspaceRoleOf(STUDENT)).as("the late edge grants nothing").isEmpty();
        assertThat(workspaceRoleOf(TA)).as("the others still apply").contains(WorkspaceRole.MEMBER);
        assertThat(workspaceRoleOf(ASSISTANT)).contains(WorkspaceRole.ADMIN);
        assertThat(workspaceRoleOf(owner)).contains(WorkspaceRole.OWNER);
    }

    @Test
    void shouldEndAnErasedPersonsGrantAndAddEveryoneElseWhenAnIncompleteTeamSyncOnlyAdds() {
        answer(
                "GetGroupMembers " + COURSE,
                page(false, member(STUDENT, "student", 30), member(ASSISTANT, "assistant", 40)));
        memberSync.syncGroupMemberships(workspace.getId(), COURSE, course);
        long studentAccount = accountId(userId(STUDENT));
        long assistantAccount = accountId(userId(ASSISTANT));
        User tutor = users.save(TestUserFactory.createUser(TUTOR, "tutor", gitLab));
        Team root = teams.save(team(COURSE_ID, "intro", null));
        Team teamOne = teams.save(team(TEAM_1, "team-1", root.getId()));
        User student = users.findById(userId(STUDENT)).orElseThrow();
        User assistant = users.findById(userId(ASSISTANT)).orElseThrow();
        for (User member : List.of(student, assistant, tutor)) {
            teamMemberships.save(new TeamMembership(teamOne, member, TeamMembership.Role.MEMBER));
        }
        erase(STUDENT);
        disable(ASSISTANT);

        // The team listing cannot be read, so the team graph only adds.
        answerTeamSync(page(false), "{\"data\":{\"group\":null}}");
        assertThat(teamSync.syncTeamsForGroup(workspace.getId(), COURSE).complete())
                .isFalse();

        assertThat(memberships.findByWorkspace_IdAndId_AccountId(workspace.getId(), studentAccount))
                .as("the erased person's grant ends")
                .hasValueSatisfying(member -> assertThat(member.getLeftAt()).isNotNull());
        assertThat(workspaceRoleOf(tutor)).as("everyone else is added").contains(WorkspaceRole.MEMBER);
        assertThat(memberships.findByWorkspace_IdAndId_AccountId(workspace.getId(), assistantAccount))
                .as("a disabled identity keeps its grant unchanged")
                .hasValueSatisfying(member -> {
                    assertThat(member.getLeftAt()).isNull();
                    assertThat(member.getRole()).isEqualTo(WorkspaceRole.ADMIN);
                });
    }

    @Test
    void shouldKeepADisabledIdentitysGrantUnchangedWhileTheRosterAppliesEveryoneElse() {
        answer(
                "GetGroupMembers " + COURSE,
                page(false, member(STUDENT, "student", 30), member(ASSISTANT, "assistant", 40)));
        memberSync.syncGroupMemberships(workspace.getId(), COURSE, course);
        long assistantAccount = accountId(userId(ASSISTANT));
        disable(ASSISTANT);

        // GitLab lowers the assistant and lists a new member.
        answer(
                "GetGroupMembers " + COURSE,
                page(false, member(STUDENT, "student", 30), member(ASSISTANT, "assistant", 30), member(TA, "ta", 30)));
        assertThat(memberSync.syncGroupMemberships(workspace.getId(), COURSE, course))
                .isEqualTo(3);

        assertThat(memberships.findByWorkspace_IdAndId_AccountId(workspace.getId(), assistantAccount))
                .hasValueSatisfying(member -> {
                    assertThat(member.getLeftAt()).isNull();
                    assertThat(member.getRole()).as("unchanged").isEqualTo(WorkspaceRole.ADMIN);
                });
        assertThat(workspaceRoleOf(TA)).contains(WorkspaceRole.MEMBER);
        assertThat(workspaceRoleOf(STUDENT)).contains(WorkspaceRole.MEMBER);
    }

    @Test
    void shouldEndAnErasedPersonsGrantForAProviderDepartureWithoutCreatingAnAccount() {
        answer("GetGroupMembers " + COURSE, page(false, member(STUDENT, "student", 30)));
        memberSync.syncGroupMemberships(workspace.getId(), COURSE, course);
        long studentAccount = accountId(userId(STUDENT));
        erase(STUDENT);

        ProviderSyncs.grant(transactionTemplate, providerSyncLocks, providerMembers, workspace, userId(STUDENT), null);

        assertThat(memberships.findByWorkspace_IdAndId_AccountId(workspace.getId(), studentAccount))
                .hasValueSatisfying(member -> assertThat(member.getLeftAt()).isNotNull());
        assertThat(identityRows(STUDENT)).as("no second account").isEqualTo(1L);
    }

    @Test
    void shouldEndTheGrantOfAPersonWithADisconnectedLinkWhenTheProviderRemovesThem() {
        answer("GetGroupMembers " + COURSE, page(false, member(STUDENT, "student", 30)));
        memberSync.syncGroupMemberships(workspace.getId(), COURSE, course);
        long studentAccount = accountId(userId(STUDENT));
        disable(STUDENT);

        reportNoAccess(STUDENT, COURSE_ID);

        assertThat(memberships.findByWorkspace_IdAndId_AccountId(workspace.getId(), studentAccount))
                .hasValueSatisfying(member -> assertThat(member.getLeftAt()).isNotNull());
        assertThat(identityRows(STUDENT)).as("no second account").isEqualTo(1L);

        // A role for the disconnected link changes nothing: the membership stays ended.
        ProviderSyncs.grant(
                transactionTemplate,
                providerSyncLocks,
                providerMembers,
                workspace,
                userId(STUDENT),
                ProviderMembers.Role.MEMBER);

        assertThat(memberships.findByWorkspace_IdAndId_AccountId(workspace.getId(), studentAccount))
                .hasValueSatisfying(member -> assertThat(member.getLeftAt()).isNotNull());
    }

    @ParameterizedTest(name = "second link disconnected: {0}")
    @ValueSource(booleans = {false, true})
    void shouldKeepTheMembershipWhileAnotherLinkOfThePersonIsListedAndEndItWithTheLastOne(boolean secondDisconnected) {
        answer("GetGroupMembers " + COURSE, page(false, member(STUDENT, "student", 30), member(TA, "ta", 30)));
        memberSync.syncGroupMemberships(workspace.getId(), COURSE, course);
        long personAccount = accountId(userId(STUDENT));
        disable(STUDENT);
        // The person signs in with a second GitLab account, which the group also lists.
        assertThat(jdbc.update(
                        "UPDATE identity SET account_id=? WHERE provider_id=? AND provider_user_key=? AND"
                                + " provider_team_id=''",
                        personAccount,
                        gitLab.getId(),
                        Long.toString(TA)))
                .isEqualTo(1);
        if (secondDisconnected) disable(TA);

        reportNoAccess(STUDENT, COURSE_ID);

        assertThat(memberships.findByWorkspace_IdAndId_AccountId(workspace.getId(), personAccount))
                .as("the second link is still listed")
                .hasValueSatisfying(member -> {
                    assertThat(member.getLeftAt()).isNull();
                    assertThat(member.getRole()).isEqualTo(WorkspaceRole.MEMBER);
                });

        reportNoAccess(TA, COURSE_ID);

        assertThat(memberships.findByWorkspace_IdAndId_AccountId(workspace.getId(), personAccount))
                .as("the last grant is gone")
                .hasValueSatisfying(member -> assertThat(member.getLeftAt()).isNotNull());
    }

    @Test
    void shouldEndTheMembershipWhenTheOnlyOtherListedLinkIsNoLongerAPerson() {
        answer("GetGroupMembers " + COURSE, page(false, member(STUDENT, "student", 30), member(TA, "ta", 30)));
        memberSync.syncGroupMemberships(workspace.getId(), COURSE, course);
        long personAccount = accountId(userId(TA));
        // The person's other GitLab account is disconnected, and GitLab now reports it as a bot. It stays listed.
        disable(STUDENT);
        assertThat(jdbc.update(
                        "UPDATE identity SET account_id=? WHERE provider_id=? AND provider_user_key=? AND"
                                + " provider_team_id=''",
                        personAccount,
                        gitLab.getId(),
                        Long.toString(STUDENT)))
                .isEqualTo(1);
        assertThat(jdbc.update("UPDATE \"user\" SET type='BOT' WHERE id=?", userId(STUDENT)))
                .isEqualTo(1);

        reportNoAccess(TA, COURSE_ID);

        assertThat(memberships.findByWorkspace_IdAndId_AccountId(workspace.getId(), personAccount))
                .as("a listed bot holds no grant for the person")
                .hasValueSatisfying(member -> assertThat(member.getLeftAt()).isNotNull());
    }

    @Test
    void shouldCreateNoAccountForAProviderDepartureOfAPersonWithoutOne() {
        User tutor = users.save(TestUserFactory.createUser(TUTOR, "tutor", gitLab));

        ProviderSyncs.grant(
                transactionTemplate,
                providerSyncLocks,
                providerMembers,
                workspace,
                Objects.requireNonNull(tutor.getId()),
                null);

        assertThat(identityRows(TUTOR)).isZero();
        assertThat(accountId(tutor)).isEmpty();
    }

    @Test
    void shouldRemoveAnErasedMemberGitLabStillReportsAndStoreNoGroupOrTeamRow() {
        answer(
                "GetGroupMembers " + COURSE,
                page(false, member(STUDENT, "student", 30), member(ASSISTANT, "assistant", 40)));
        memberSync.syncGroupMemberships(workspace.getId(), COURSE, course);
        long studentId = userId(STUDENT);
        long studentAccount = accountId(studentId);
        Team root = teams.save(team(COURSE_ID, "intro", null));
        Team teamOne = teams.save(team(TEAM_1, "team-1", root.getId()));
        teamMemberships.save(
                new TeamMembership(teamOne, users.findById(studentId).orElseThrow(), TeamMembership.Role.MEMBER));
        erase(STUDENT);

        // GitLab still reports the erased person's access to the group and to a subgroup.
        reportAccess(STUDENT, COURSE_ID, "MAINTAINER", 40);
        reportAccess(STUDENT, TEAM_1, "DEVELOPER", 30);

        assertThat(groupRoleOf(STUDENT))
                .as("the group membership is deleted, not stored")
                .isEmpty();
        assertThat(teamMemberships.existsByTeam_IdAndUser_Id(teamOne.getId(), studentId))
                .as("the team membership is deleted, not stored")
                .isFalse();
        assertThat(memberships.findByWorkspace_IdAndId_AccountId(workspace.getId(), studentAccount))
                .as("the removal listener ended the grant")
                .hasValueSatisfying(member -> assertThat(member.getLeftAt()).isNotNull());
        assertThat(groupRoleOf(ASSISTANT)).contains(OrganizationMemberRole.ADMIN);
        assertThat(workspaceRoleOf(ASSISTANT)).contains(WorkspaceRole.ADMIN);
    }

    @Test
    void shouldStoreNoRowForAnErasedPersonWhomTheMirrorNeverHeldWhenAMemberEventNamesThem() {
        erase(LATE);

        reportAccess(LATE, COURSE_ID, "DEVELOPER", 30);

        assertThat(users.findByNativeIdAndProviderId(LATE, Objects.requireNonNull(gitLab.getId())))
                .isEmpty();
    }

    @Test
    void shouldNeitherCountNorKeepAGroupMembershipTheDatabaseRefusedForAnErasure() {
        answer(
                "GetGroupMembers " + COURSE,
                page(false, member(STUDENT, "student", 30), member(ASSISTANT, "assistant", 40)));
        memberSync.syncGroupMemberships(workspace.getId(), COURSE, course);
        long studentId = userId(STUDENT);
        erase(STUDENT);
        Integer stored = transactionTemplate.execute(
                status -> roster.upsertMembership(course.getId(), studentId, OrganizationMemberRole.ADMIN));
        assertThat(stored)
                .as("the trigger skips the row, and the upsert says so")
                .isZero();

        // A sync whose erasure check ran before the erasure committed reaches the database's refusal.
        answer(
                "GetGroupMembers " + COURSE,
                page(false, member(STUDENT, "student", 30), member(ASSISTANT, "assistant", 40)));
        assertThat(memberSync(mock(ErasedScmPeople.class)).syncGroupMemberships(workspace.getId(), COURSE, course))
                .as("the refused row is not counted")
                .isEqualTo(1);

        assertThat(groupRoleOf(STUDENT))
                .as("nor kept: stale removal deletes the stored row")
                .isEmpty();
        assertThat(groupRoleOf(ASSISTANT)).contains(OrganizationMemberRole.ADMIN);
    }

    @Test
    void shouldStopBeforeChangingWorkspaceMembersWhenTheJobIsLostAfterTheRosterCommits() {
        answer("GetGroupMembers " + COURSE, page(false, member(STUDENT, "student", 30)));
        long id = workspace.getId();
        var connection = connections.findActive(id, IntegrationKind.GITLAB).orElseThrow();
        var request = new SyncJobRequest(
                id,
                connection.getId(),
                IntegrationKind.GITLAB,
                SyncJobType.RECONCILIATION,
                SyncJobTrigger.MANUAL,
                null);
        var handoff = mock(WorkspaceOrganizationMembershipAdapter.class);
        doAnswer(call -> {
                    assertThat(groupRoleOf(STUDENT)).contains(OrganizationMemberRole.MEMBER);
                    assertThat(jdbc.update(
                                    "UPDATE sync_job SET held_by = ? WHERE workspace_id = ? AND connection_id = ? AND"
                                            + " status = 'RUNNING'",
                                    UUID.randomUUID(),
                                    id,
                                    connection.getId()))
                            .isOne();
                    organizationMembershipListener.onOrganizationMembershipsSynced(call.getArgument(0));
                    return null;
                })
                .when(handoff)
                .onOrganizationMembershipsSynced(any());
        var sync = memberSync(erased, handoff);
        var stopped = new AtomicBoolean();
        new StoredSyncJob(
                        beanFactory.getBean(SyncRequests.class),
                        beanFactory.getBean(SyncJobService.class),
                        transactionTemplate)
                .run(request, handle -> {
                    assertThatThrownBy(() -> sync.syncGroupMemberships(id, COURSE, course))
                            .isInstanceOf(SyncRunLostException.class);
                    stopped.set(true);
                });

        assertThat(stopped).isTrue();
        assertThat(groupRoleOf(STUDENT)).contains(OrganizationMemberRole.MEMBER);
        assertThat(workspaceRoleOf(STUDENT)).isEmpty();
    }

    private GitLabGroupMemberSyncService memberSync(ErasedScmPeople erasure) {
        return memberSync(erasure, organizationMembershipListener);
    }

    private GitLabGroupMemberSyncService memberSync(
            ErasedScmPeople erasure, WorkspaceOrganizationMembershipAdapter listener) {
        return new GitLabGroupMemberSyncService(
                clients,
                responseHandler,
                organizations,
                roster,
                users,
                erasure,
                organizationLinkService,
                repositorySources,
                gitLabProperties,
                listener,
                sourceWrites);
    }

    @Test
    void shouldStoreNoGroupMemberOfAReadThatBeganBeforeTheTokenWasReplaced() {
        String request = "GetGroupMembers " + COURSE;
        answer(request, page(false, member(STUDENT, "student", 30)));
        whileAnswering.put(request, this::replaceToken);

        assertThat(memberSync.syncGroupMemberships(workspace.getId(), COURSE, course))
                .isEqualTo(-1);

        assertThat(roster.findByOrganizationId(course.getId())).isEmpty();
    }

    @Test
    void shouldStoreOnlyTheTeamMembersThatTheNewTokenReadsWhenItIsReplacedDuringTheRead() {
        long providerId = Objects.requireNonNull(gitLab.getId());
        answerTeamSync(page(false), page(false, member(STUDENT, "student", 30)));
        answerTeamSync(page(false), page(false, member(ASSISTANT, "assistant", 40)));
        whileAnswering.put("GetGroupMembers " + COURSE + "/team-1", this::replaceToken);

        assertThat(teamSync.syncTeamsForGroup(workspace.getId(), COURSE))
                .isEqualTo(new GitLabTeamSyncService.Result(2, true));

        Team teamOne = teams.findByNativeIdAndProviderId(TEAM_1, providerId).orElseThrow();
        assertThat(teamMemberships.existsByTeam_IdAndUser_Id(teamOne.getId(), userId(ASSISTANT)))
                .isTrue();
        assertThat(users.findByNativeIdAndProviderId(STUDENT, providerId)).isEmpty();
    }

    /** The connection stays active and keeps its row; only its credential is another one. */
    private void replaceToken() {
        Connection connection = connections
                .findActive(workspace.getId(), IntegrationKind.GITLAB)
                .orElseThrow();
        connection.setCredentials(new BearerToken("replaced", null), credentials);
        connections.saveAndFlush(connection);
    }

    /** A provider-verified membership lookup that lists the user with {@code accessLevel} in {@code groupId}. */
    private void reportAccess(long nativeUserId, long groupId, String level, int accessLevel) {
        var route = new GitLabEventPreparation.AdmittedRoute(
                0L,
                workspace.getId(),
                Objects.requireNonNull(gitLab.getId()),
                COURSE_ID,
                COURSE,
                new Event.Connection() {});
        var reported = new GitLabGroupMemberResponse(
                new GitLabGroupMemberResponse.GitLabMemberUser(
                        "gid://gitlab/User/" + nativeUserId,
                        "back-" + nativeUserId,
                        "Erased Person",
                        null,
                        GITLAB_URL + "/back-" + nativeUserId,
                        null),
                new GitLabGroupMemberResponse.GitLabAccessLevel(level, accessLevel),
                null,
                null);
        transactionTemplate.executeWithoutResult(status -> memberHandler.applyReportedMembership(
                currentGrant(),
                nativeUserId,
                route,
                new GitLabEventPreparation.ReportedMembership(groupId, List.of(reported))));
    }

    /** The permanent control an admitted erasure installs, without the erasure's own steps. */
    private void erase(long nativeUserId) {
        databaseTestUtils.erase(Objects.requireNonNull(gitLab.getId()), Long.toString(nativeUserId), null);
    }

    /** The person's identity link is disabled; their account and its grants stay. */
    private void disable(long nativeUserId) {
        assertThat(jdbc.update(
                        "UPDATE identity SET disabled_at=now() WHERE provider_id=? AND provider_user_key=? AND"
                                + " provider_team_id=''",
                        gitLab.getId(),
                        Long.toString(nativeUserId)))
                .isEqualTo(1);
    }

    private long identityRows(long nativeUserId) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT count(*) FROM identity WHERE provider_id=? AND provider_user_key=? AND provider_team_id=''",
                Long.class,
                gitLab.getId(),
                Long.toString(nativeUserId)));
    }

    @Test
    void shouldRevokeATeamOnlyTutorAtOnceWhenGitLabReportsTheirLastTeamGone() {
        User tutor = users.save(TestUserFactory.createUser(TUTOR, "tutor", gitLab));
        Team root = teams.save(team(COURSE_ID, "intro", null));
        for (long teamId : List.of(TEAM_1, TEAM_2)) {
            Team subgroup = teams.save(team(teamId, "team-" + (teamId - COURSE_ID), root.getId()));
            teamMemberships.save(new TeamMembership(subgroup, tutor, TeamMembership.Role.MAINTAINER));
        }
        answer("GetGroupMembers " + COURSE, page(false, member(STUDENT, "student", 30)));
        memberSync.syncGroupMemberships(workspace.getId(), COURSE, course);

        reportNoAccess(TUTOR, TEAM_1);
        assertThat(workspaceRoleOf(TUTOR)).as("team-2 still lists them").contains(WorkspaceRole.MEMBER);

        reportNoAccess(TUTOR, TEAM_2);
        assertThat(workspaceRoleOf(TUTOR)).isEmpty();
        assertThat(workspaceRoleOf(STUDENT)).contains(WorkspaceRole.MEMBER);
        assertThat(workspaceRoleOf(owner)).contains(WorkspaceRole.OWNER);
    }

    @Test
    void shouldNotEnrollParentGroupMembersInASelectedWorkspaceFromRosterSync() {
        selectProjectsOnly();
        answer(
                "GetGroupMembers " + COURSE,
                page(false, member(STUDENT, "student", 30), member(ASSISTANT, "assistant", 40)));

        assertThat(memberSync.syncGroupMemberships(workspace.getId(), COURSE, course))
                .isEqualTo(2);

        assertThat(groupRoleOf(STUDENT))
                .as("the shared roster still records them")
                .contains(OrganizationMemberRole.MEMBER);
        assertThat(groupRoleOf(ASSISTANT)).contains(OrganizationMemberRole.ADMIN);
        assertThat(workspaceRoleOf(STUDENT))
                .as("a group grant alone selects no project")
                .isEmpty();
        assertThat(workspaceRoleOf(ASSISTANT)).isEmpty();
        assertThat(workspaceRoleOf(owner)).contains(WorkspaceRole.OWNER);
    }

    @Test
    void shouldNotEnrollUnselectedTeamMembersInASelectedWorkspace() {
        selectProjectsOnly();
        User tutor = users.save(TestUserFactory.createUser(TUTOR, "tutor", gitLab));
        Team root = teams.save(team(COURSE_ID, "intro", null));
        Team teamOne = teams.save(team(TEAM_1, "team-1", root.getId()));
        teamMemberships.save(new TeamMembership(teamOne, tutor, TeamMembership.Role.MAINTAINER));

        // A whole team graph whose team-1 listing is unreadable: the stored team rows stay.
        answerTeamSync(page(false), "{\"data\":{\"group\":null}}");
        assertThat(teamSync.syncTeamsForGroup(workspace.getId(), COURSE).complete())
                .isFalse();

        assertThat(teamMemberships.existsByTeam_IdAndUser_Id(teamOne.getId(), tutor.getId()))
                .as("the shared team still lists them")
                .isTrue();
        assertThat(workspaceRoleOf(tutor))
                .as("a team of no selected project grants nothing")
                .isEmpty();
        assertThat(workspaceRoleOf(owner)).contains(WorkspaceRole.OWNER);
    }

    @Test
    void shouldNotEnrollParentGroupMembersInASelectedWorkspaceFromMemberEvents() {
        selectProjectsOnly();
        User student = users.save(TestUserFactory.createUser(STUDENT, "student", gitLab));
        roster.upsertMembership(course.getId(), student.getId(), OrganizationMemberRole.MEMBER);

        // What the handler signals after storing a reported grant.
        organizationMembershipListener.onMemberAdded(new MembershipChangedEvent(
                currentGrant(), course.getId(), COURSE, student.getId(), "student", "DEVELOPER"));

        assertThat(groupRoleOf(STUDENT)).contains(OrganizationMemberRole.MEMBER);
        assertThat(workspaceRoleOf(student))
                .as("a group grant alone selects no project")
                .isEmpty();
        assertThat(workspaceRoleOf(owner)).contains(WorkspaceRole.OWNER);
    }

    @Test
    void shouldEnrollSelectedProjectAndSubgroupGranteesAndKeepAdminOnlyFromTheRoster() {
        selectProjectsOnly();
        String project = COURSE + "/team-1/p";
        String nested = COURSE + "/a/b/q";
        select(project, 7101L);
        select(nested, 7102L);
        answer(
                "GetGroupMembers " + COURSE,
                page(false, member(ASSISTANT, "assistant", 40), member(ANCESTOR, "ancestor", 50)));
        memberSync.syncGroupMemberships(workspace.getId(), COURSE, course);
        Workspace other = WorkspaceTestFixtures.persistGitLabWorkspace(
                workspaces, connections, WorkspaceTestFixtures.gitLabPatWorkspace("course/other"), GITLAB_URL);
        WorkspaceTestFixtures.insertSettings(jdbc, other.getId());
        long ancestorAccount = ensureAccount(users.findById(userId(ANCESTOR)).orElseThrow());
        membershipService.createMembership(other, ancestorAccount, WorkspaceRole.MEMBER);

        answer(
                "GetProjectMembers " + project,
                projectPage(7101L, false, member(STUDENT, "student", 30), member(GUEST, "guest", 10)));
        answer("GetProjectMembers " + nested, projectPage(7102L, false));
        answer("GetGroupMembers " + COURSE + "/a", above(7102L, page(false, member(ASSISTANT, "assistant", 30))));
        answer(
                "GetGroupMembers " + COURSE + "/a/b",
                above(7102L, page(false, member(TA, "ta", 30), PENDING_INVITATION)));
        answer("GetGroupMembers " + COURSE + "/team-1", above(7101L, page(false, member(TUTOR, "tutor", 40))));

        assertThat(projection.project(workspace.getId())).isEqualTo(GitLabSelectedMembershipProjection.Outcome.APPLIED);

        for (String selected : List.of(project, nested)) {
            assertThat(relationsAsked.get("GetProjectMembers " + selected))
                    .as("the project's own grants, not what it inherits")
                    .isEqualTo(List.of("DIRECT", "INVITED_GROUPS"));
        }
        for (String subgroup : List.of(COURSE + "/a", COURSE + "/a/b", COURSE + "/team-1")) {
            assertThat(relationsAsked.get("GetGroupMembers " + subgroup))
                    .isEqualTo(GitLabGroupMemberResponse.TEAM_RELATIONS);
        }
        assertThat(relationsAsked.get("GetGroupMembers " + COURSE))
                .as("only the roster sync asks the connected group; the projection never does")
                .isEqualTo(GitLabGroupMemberResponse.EFFECTIVE_RELATIONS);
        assertThat(workspaceRoleOf(STUDENT)).contains(WorkspaceRole.MEMBER);
        assertThat(workspaceRoleOf(TA)).contains(WorkspaceRole.MEMBER);
        assertThat(workspaceRoleOf(TUTOR))
                .as("a subgroup maintainer administers no workspace")
                .contains(WorkspaceRole.MEMBER);
        assertThat(workspaceRoleOf(ASSISTANT))
                .as("a roster admin keeps admin while a subgroup grants them access")
                .contains(WorkspaceRole.ADMIN);
        assertThat(workspaceRoleOf(ANCESTOR))
                .as("a group grant alone selects no project")
                .isEmpty();
        assertThat(users.findByNativeIdAndProviderId(GUEST, Objects.requireNonNull(gitLab.getId())))
                .as("a guest grant reads no code")
                .isEmpty();
        assertThat(workspaceRoleOf(owner)).contains(WorkspaceRole.OWNER);
        assertThat(groupRoleOf(ANCESTOR)).as("the shared roster").contains(OrganizationMemberRole.ADMIN);
        assertThat(memberships
                        .findByWorkspace_IdAndId_AccountId(other.getId(), ancestorAccount)
                        .map(member -> member.getLeftAt() == null))
                .as("another workspace's members")
                .contains(true);
    }

    /** A first-time member erased between the two checks has no row to store; everyone else is still applied. */
    @Test
    void shouldApplyEveryoneElseWhenAFirstTimeMemberIsErasedBetweenTheChecks() {
        selectProjectsOnly();
        String project = COURSE + "/team-1/p";
        select(project, 7101L);
        answer(
                "GetProjectMembers " + project,
                projectPage(7101L, false, member(STUDENT, "student", 30), member(LATE, "late", 30)));
        answer("GetGroupMembers " + COURSE + "/team-1", above(7101L, page(false)));
        erase(LATE);
        GitLabUserService lookups = mock(GitLabUserService.class, AdditionalAnswers.delegatesTo(gitLabUserService));
        // The first check ran before the erasure committed; the lookup and the check after it see the erasure.
        doReturn(false)
                .doAnswer(
                        invocation -> gitLabUserService.isErased(invocation.getArgument(0), invocation.getArgument(1)))
                .when(lookups)
                .isErased(argThat(lookup -> lookup != null && "late".equals(lookup.username())), anyLong());
        var racing = new GitLabSelectedMembershipProjection(
                roster,
                collaboratorSync,
                teamSync,
                lookups,
                sourceLocks,
                providerSyncLocks,
                transactionTemplate,
                snapshots);

        assertThat(racing.project(workspace.getId()))
                .as("the listing stays complete without the erased member")
                .isEqualTo(GitLabSelectedMembershipProjection.Outcome.APPLIED);
        assertThat(workspaceRoleOf(STUDENT)).contains(WorkspaceRole.MEMBER);
        assertThat(users.findByNativeIdAndProviderId(LATE, Objects.requireNonNull(gitLab.getId())))
                .as("no mirror row for the erased member")
                .isEmpty();
    }

    @Test
    void shouldChangeNobodyWhenASelectedListingIsIncomplete() {
        selectProjectsOnly();
        String project = COURSE + "/team-1/p";
        select(project, 7101L);
        answer("GetProjectMembers " + project, projectPage(7101L, false, member(STUDENT, "student", 30)));
        answer("GetGroupMembers " + COURSE + "/team-1", above(7101L, page(false)));
        assertThat(projection.project(workspace.getId())).isEqualTo(GitLabSelectedMembershipProjection.Outcome.APPLIED);

        // A later project page GitLab could not give.
        answer("GetProjectMembers " + project, projectPage(7101L, true), "{\"data\":{\"project\":null}}");
        assertThat(projection.project(workspace.getId())).isEqualTo(GitLabSelectedMembershipProjection.Outcome.UNKNOWN);

        // A subgroup GitLab no longer lists.
        answer("GetProjectMembers " + project, projectPage(7101L, false));
        answer("GetGroupMembers " + COURSE + "/team-1", "{\"data\":{\"group\":null}}");
        assertThat(projection.project(workspace.getId())).isEqualTo(GitLabSelectedMembershipProjection.Outcome.UNKNOWN);

        // Another group has the path of the subgroup now, so GitLab has another or no project below it.
        for (String answer : List.of(above(7999L, page(false)), page(false))) {
            answer("GetProjectMembers " + project, projectPage(7101L, false));
            answer("GetGroupMembers " + COURSE + "/team-1", answer);
            assertThat(projection.project(workspace.getId()))
                    .isEqualTo(GitLabSelectedMembershipProjection.Outcome.UNKNOWN);
        }

        // An entry that does not say who the member is.
        answer(
                "GetProjectMembers " + project,
                projectPage(7101L, false, "{\"user\":{\"id\":\"gid://gitlab/User/9\"},\"accessLevel\":null}"));
        assertThat(projection.project(workspace.getId())).isEqualTo(GitLabSelectedMembershipProjection.Outcome.UNKNOWN);

        assertThat(workspaceRoleOf(STUDENT)).contains(WorkspaceRole.MEMBER);
        assertThat(workspaceRoleOf(owner)).contains(WorkspaceRole.OWNER);
    }

    @Test
    void shouldChangeNobodyWhenGitLabAnswersForAnotherOrNoProject() {
        selectProjectsOnly();
        String project = COURSE + "/p";
        select(project, 7101L);

        answer("GetProjectMembers " + project, projectPage(7999L, false, member(STUDENT, "student", 30)));
        assertThat(projection.project(workspace.getId())).isEqualTo(GitLabSelectedMembershipProjection.Outcome.UNKNOWN);

        answer("GetProjectMembers " + project, """
            {"data":{"project":{"projectMembers":{"pageInfo":{"hasNextPage":false,"endCursor":null},"nodes":[%s]}}}}
            """.formatted(member(STUDENT, "student", 30)));
        assertThat(projection.project(workspace.getId())).isEqualTo(GitLabSelectedMembershipProjection.Outcome.UNKNOWN);

        assertThat(workspaceRoleOf(STUDENT)).isEmpty();
    }

    @Test
    void shouldLeaveOnlyTheOwnerWithoutAskingGitLabWhenNoProjectIsSelected() {
        answer("GetGroupMembers " + COURSE, page(false, member(STUDENT, "student", 30)));
        memberSync.syncGroupMemberships(workspace.getId(), COURSE, course);
        assertThat(workspaceRoleOf(STUDENT)).contains(WorkspaceRole.MEMBER);
        selectProjectsOnly();
        relationsAsked.clear();

        assertThat(projection.project(workspace.getId())).isEqualTo(GitLabSelectedMembershipProjection.Outcome.APPLIED);

        assertThat(relationsAsked)
                .as("nothing is selected, so nothing is asked")
                .isEmpty();
        assertThat(workspaceRoleOf(STUDENT)).isEmpty();
        assertThat(groupRoleOf(STUDENT)).contains(OrganizationMemberRole.MEMBER);
        assertThat(workspaceRoleOf(owner)).contains(WorkspaceRole.OWNER);
    }

    @Test
    void shouldDiscardAReadWhenTheSelectionOrConnectionChangesWhileGitLabIsAsked() {
        selectProjectsOnly();
        String project = COURSE + "/p";
        String key = "GetProjectMembers " + project;
        RepositoryToMonitor stopped = select(project, 7101L);

        whileAnswering.put(key, () -> monitors.delete(stopped));
        answer(key, projectPage(7101L, false, member(STUDENT, "student", 30)));
        assertThat(projection.project(workspace.getId()))
                .as("Stop")
                .isEqualTo(GitLabSelectedMembershipProjection.Outcome.STALE);

        RepositoryToMonitor readded = select(project, 7101L);
        whileAnswering.put(key, () -> {
            monitors.delete(readded);
            select(project, 7101L);
        });
        answer(key, projectPage(7101L, false, member(STUDENT, "student", 30)));
        assertThat(projection.project(workspace.getId()))
                .as("Stop and Add again")
                .isEqualTo(GitLabSelectedMembershipProjection.Outcome.STALE);

        whileAnswering.put(key, () -> {
            Connection connection = connections
                    .findActive(workspace.getId(), IntegrationKind.GITLAB)
                    .orElseThrow();
            connection.setDisplayName("renamed");
            connections.save(connection);
        });
        answer(key, projectPage(7101L, false, member(STUDENT, "student", 30)));
        assertThat(projection.project(workspace.getId()))
                .as("a connection change")
                .isEqualTo(GitLabSelectedMembershipProjection.Outcome.STALE);
        assertThat(workspaceRoleOf(STUDENT)).isEmpty();

        answer(key, projectPage(7101L, false, member(STUDENT, "student", 30)));
        assertThat(projection.project(workspace.getId())).isEqualTo(GitLabSelectedMembershipProjection.Outcome.APPLIED);
        assertThat(workspaceRoleOf(STUDENT)).contains(WorkspaceRole.MEMBER);

        whileAnswering.put(key, () -> {
            WorkspaceTestFixtures.selectRepositories(workspace, RepositorySelection.ALL);
        });
        answer(key, projectPage(7101L, false));
        assertThat(projection.project(workspace.getId()))
                .as("a selection change")
                .isEqualTo(GitLabSelectedMembershipProjection.Outcome.STALE);
        assertThat(workspaceRoleOf(STUDENT))
                .as("a discarded read removes nobody")
                .contains(WorkspaceRole.MEMBER);
    }

    @Test
    void shouldReturnToTheGroupRosterOnceTheWorkspaceFollowsEveryProjectAgain() {
        selectProjectsOnly();
        answer("GetGroupMembers " + COURSE, page(false, member(STUDENT, "student", 30)));
        memberSync.syncGroupMemberships(workspace.getId(), COURSE, course);
        assertThat(workspaceRoleOf(STUDENT)).isEmpty();

        WorkspaceTestFixtures.selectRepositories(workspace, RepositorySelection.ALL);
        assertThat(projection.project(workspace.getId()))
                .isEqualTo(GitLabSelectedMembershipProjection.Outcome.NOT_SELECTED);
        answer("GetGroupMembers " + COURSE, page(false, member(STUDENT, "student", 30)));
        memberSync.syncGroupMemberships(workspace.getId(), COURSE, course);

        assertThat(workspaceRoleOf(STUDENT)).contains(WorkspaceRole.MEMBER);
    }

    @Test
    void shouldNotEnrollFromARosterSyncThatReadTheWorkspaceBeforeItSelectedItsProjects() throws Exception {
        User student = users.save(TestUserFactory.createUser(STUDENT, "student", gitLab));
        roster.upsertMembership(course.getId(), student.getId(), OrganizationMemberRole.MEMBER);
        assertThat(workspaceRoleOf(student)).isEmpty();
        long workspaceId = workspace.getId();

        // The selection change holds the connection's lifecycle lock and the workspace row, uncommitted,
        // while a roster sync that started from the committed ALL state runs into it.
        var release = new CountDownLatch(1);
        var holder = new CompletableFuture<Integer>();
        try (var threads = Executors.newFixedThreadPool(2)) {
            var selecting = threads.submit(() -> {
                try {
                    transactionTemplate.executeWithoutResult(status -> {
                        selectionService.updateGitLabRepositorySelection(
                                WorkspaceContext.fromWorkspace(workspace, Set.of(WorkspaceRole.ADMIN), null),
                                WorkspaceTestFixtures.sourceId(workspaceId),
                                RepositorySelection.SELECTED);
                        holder.complete(
                                Objects.requireNonNull(jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class)));
                        awaitRelease(release);
                    });
                } catch (RuntimeException error) {
                    holder.completeExceptionally(error);
                    throw error;
                }
            });
            try {
                int holderPid = holder.get(20, SECONDS);
                var contender = new CompletableFuture<Integer>();
                var syncing = threads.submit(() -> transactionTemplate.executeWithoutResult(status -> {
                    contender.complete(
                            Objects.requireNonNull(jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class)));
                    organizationMembershipListener.onOrganizationMembershipsSynced(
                            OrganizationSyncedEvent.complete(currentGrant(), course.getId(), COURSE));
                }));
                int contenderPid = contender.get(20, SECONDS);
                await().atMost(Duration.ofSeconds(20))
                        .untilAsserted(
                                () -> assertThat(jdbc.queryForObject("""
                                        WITH RECURSIVE blockers(pid) AS (
                                            SELECT unnest(pg_blocking_pids(?))
                                            UNION
                                            SELECT unnest(pg_blocking_pids(b.pid)) FROM blockers b
                                        )
                                        SELECT EXISTS(SELECT 1 FROM blockers WHERE pid=?)
                                        """, Boolean.class, contenderPid, holderPid))
                                        .isTrue());
                release.countDown();
                selecting.get(20, SECONDS);
                syncing.get(20, SECONDS);
            } finally {
                release.countDown();
            }
        }

        assertThat(WorkspaceTestFixtures.selectionOf(workspaceId)).isEqualTo(RepositorySelection.SELECTED);
        assertThat(workspaceRoleOf(student))
                .as("a roster read before the selection committed grants nothing after it")
                .isEmpty();
        assertThat(groupRoleOf(STUDENT)).as("the shared roster").contains(OrganizationMemberRole.MEMBER);
        assertThat(workspaceRoleOf(owner)).contains(WorkspaceRole.OWNER);
    }

    private enum ProviderWriter {
        ROSTER,
        SELECTED,
        WEBHOOK,
        SELECTION
    }

    @ParameterizedTest
    @EnumSource(ProviderWriter.class)
    void shouldLockTheWorkspaceBeforeWaitingForTheConnectionToChangeProviderAccess(ProviderWriter writer)
            throws Exception {
        User student = users.save(TestUserFactory.createUser(STUDENT, "student", gitLab));
        long accountId = ensureAccount(student);
        membershipService.createMembership(workspace, accountId, WorkspaceRole.MEMBER);
        roster.upsertMembership(course.getId(), student.getId(), OrganizationMemberRole.ADMIN);
        if (writer == ProviderWriter.SELECTED) {
            selectProjectsOnly();
            String project = COURSE + "/p";
            select(project, 7101L);
            answer("GetProjectMembers " + project, projectPage(7101L, false, member(STUDENT, "student", 30)));
        }
        long workspaceId = workspace.getId();
        var connection =
                connections.findActive(workspaceId, IntegrationKind.GITLAB).orElseThrow();
        long connectionId = Objects.requireNonNull(connection.getId());
        var reference = GitLabProofFixture.reference(
                proofs, GITLAB_URL, workspaceId, connectionId, COURSE_ID, connection.getLifecycleGeneration());
        var release = new CountDownLatch(1);
        var holder = new CompletableFuture<Integer>();
        try (var threads = Executors.newFixedThreadPool(3)) {
            var holdingConnection = threads.submit(() -> transactionTemplate.executeWithoutResult(status -> {
                // Hold only the connection to observe which lock a provider writer takes before waiting for it.
                connections.acquireLifecycleLock(connectionId, workspaceId);
                holder.complete(Objects.requireNonNull(jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class)));
                awaitRelease(release);
            }));
            try {
                int holderPid = holder.get(20, SECONDS);
                var syncing = threads.submit(() -> {
                    switch (writer) {
                        case SELECTED ->
                            assertThat(projection.project(workspaceId))
                                    .isEqualTo(GitLabSelectedMembershipProjection.Outcome.APPLIED);
                        case SELECTION ->
                            selectionService.updateGitLabRepositorySelection(
                                    WorkspaceContext.fromWorkspace(workspace, Set.of(WorkspaceRole.ADMIN), null),
                                    connectionId,
                                    RepositorySelection.SELECTED);
                        case WEBHOOK -> {
                            var route = new GitLabEventPreparation.AdmittedRoute(
                                    connectionId,
                                    workspaceId,
                                    Objects.requireNonNull(gitLab.getId()),
                                    COURSE_ID,
                                    COURSE,
                                    reference);
                            var profile = new GitLabUserLookup(
                                    "gid://gitlab/User/" + STUDENT,
                                    "student",
                                    "student",
                                    null,
                                    GITLAB_URL + "/student",
                                    null,
                                    null);
                            var reported = new GitLabEventPreparation.ReportedMembership(
                                    COURSE_ID,
                                    List.of(new GitLabGroupMemberResponse(
                                            new GitLabGroupMemberResponse.GitLabMemberUser(
                                                    "gid://gitlab/User/" + STUDENT,
                                                    "student",
                                                    "student",
                                                    null,
                                                    GITLAB_URL + "/student",
                                                    null),
                                            new GitLabGroupMemberResponse.GitLabAccessLevel("MAINTAINER", 40),
                                            null,
                                            null)));
                            GitLabRouteTestFixtures.handleMembership(
                                    route,
                                    projectAdmission
                                            .captureConnection(workspaceId, route.providerId())
                                            .orElseThrow(),
                                    Map.of(STUDENT, profile),
                                    reported,
                                    () -> transactionTemplate.executeWithoutResult(status -> handle(
                                            memberHandler,
                                            new GitLabMemberEventDTO(
                                                    GitLabMemberEventDTO.EVENT_USER_UPDATE,
                                                    "intro",
                                                    COURSE,
                                                    COURSE_ID,
                                                    "student",
                                                    "student",
                                                    null,
                                                    STUDENT,
                                                    "MAINTAINER",
                                                    null,
                                                    null,
                                                    null,
                                                    null))));
                        }
                        case ROSTER ->
                            organizationMembershipListener.onOrganizationMembershipsSynced(
                                    OrganizationSyncedEvent.complete(currentGrant(), course.getId(), COURSE));
                    }
                });
                var blockedProvider = await().atMost(Duration.ofSeconds(20))
                        .until(
                                () -> jdbc.queryForList(
                                        "SELECT pid FROM pg_stat_activity WHERE ? = ANY(pg_blocking_pids(pid))",
                                        Integer.class,
                                        holderPid),
                                pids -> !pids.isEmpty());
                int providerPid = blockedProvider.getFirst();
                var manualBackend = new CompletableFuture<Integer>();
                long acting = ensureAccount(owner);
                var assigning = threads.submit(() -> WorkspaceRequest.run(
                        acting,
                        workspace,
                        WorkspaceRole.OWNER,
                        () -> transactionTemplate.executeWithoutResult(status -> {
                            manualBackend.complete(Objects.requireNonNull(
                                    jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class)));
                            membershipService.assignRole(workspaceId, accountId, WorkspaceRole.MEMBER);
                        })));
                int manualPid = manualBackend.get(20, SECONDS);
                await().atMost(Duration.ofSeconds(20)).untilAsserted(() -> {
                    assertThat(assigning.isDone())
                            .as("the provider must hold the workspace lock already")
                            .isFalse();
                    assertThat(jdbc.queryForObject(
                                    "SELECT ? = ANY(pg_blocking_pids(?))", Boolean.class, providerPid, manualPid))
                            .isTrue();
                });
                release.countDown();
                holdingConnection.get(20, SECONDS);
                syncing.get(20, SECONDS);
                assigning.get(20, SECONDS);
            } finally {
                release.countDown();
            }
        }
        var member = memberships
                .findByWorkspace_IdAndId_AccountId(workspaceId, accountId)
                .orElseThrow();
        assertThat(member.getRole()).isEqualTo(WorkspaceRole.MEMBER);
        assertThat(member.getRoleSource()).isEqualTo(Membership.RoleSource.PERSON);
        assertThat(jdbc.queryForObject("""
                        SELECT count(*) FROM config_audit_event
                        WHERE workspace_id = ? AND entity_type = 'WORKSPACE_ROLE' AND entity_id = ?
                          AND action = 'UPDATED' AND changed_keys @> ARRAY['role']
                        """, Integer.class, workspaceId, Long.toString(accountId)))
                .isEqualTo(writer == ProviderWriter.SELECTION ? 0 : 2);
    }

    @Test
    void shouldRequireTheReadingGrantAndTheDesignatedSourceBeforeChangingTheRoster() {
        User student = users.save(TestUserFactory.createUser(STUDENT, "student", gitLab));
        roster.upsertMembership(course.getId(), student.getId(), OrganizationMemberRole.MEMBER);
        long id = workspace.getId();
        var original = currentGrant();
        var queued = OrganizationSyncedEvent.complete(original, course.getId(), COURSE);
        jdbc.update(
                "UPDATE connection SET credentials_generation=credentials_generation+1 WHERE workspace_id=? AND id=?",
                id,
                original.connectionId());
        organizationMembershipListener.onOrganizationMembershipsSynced(queued);
        assertThat(workspaceRoleOf(student)).isEmpty();

        var other = WorkspaceTestFixtures.persistGitLabWorkspace(
                workspaces,
                connections,
                WorkspaceTestFixtures.gitLabPatWorkspace("other-course"),
                "https://other.example.test");
        var foreign = sources.findActive(other.getId(), IntegrationKind.GITLAB)
                .orElseThrow()
                .fencingToken();
        organizationMembershipListener.onOrganizationMembershipsSynced(
                OrganizationSyncedEvent.complete(foreign, course.getId(), COURSE));
        assertThat(workspaceRoleOf(student)).isEmpty();

        var current = currentGrant();
        followOnly(foreign, id);
        transactionTemplate.executeWithoutResult(status -> {
            var sync = providerSyncLocks.lockUsers(id, Set.of(student.getId())).orElseThrow();
            var update = new ProviderMembers.One(student.getId(), Optional.of(ProviderMembers.Role.MEMBER));
            sourceLocks.applyRoster(sync, current, update);
            sourceLocks.applyRoster(sync, foreign, update);
        });
        assertThat(workspaceRoleOf(student)).isEmpty();
        followOnly(current, id);
        organizationMembershipListener.onOrganizationMembershipsSynced(
                OrganizationSyncedEvent.complete(current, course.getId(), COURSE));
        assertThat(workspaceRoleOf(student)).contains(WorkspaceRole.MEMBER);
        assertThat(workspaceRoleOf(owner)).contains(WorkspaceRole.OWNER);
    }

    private void followOnly(ConnectionFencingToken source, long workspaceId) {
        jdbc.update(
                "UPDATE workspace SET membership_connection_id=?, member_connection_ids=ARRAY[?::bigint] WHERE id=?",
                source.connectionId(),
                source.connectionId(),
                workspaceId);
    }

    @Test
    void shouldRequireANewConnectionForADifferentGroup() {
        var original = currentGrant();
        assertThatThrownBy(() -> connectionSettings.update(
                        workspace.getId(),
                        IntegrationKind.GITLAB,
                        config -> config instanceof GitLabConfig gitLabConfig
                                ? gitLabConfig.withGitlabGroupId(COURSE_ID + 100)
                                : config))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(currentGrant()).isEqualTo(original);
    }

    @Test
    void shouldNotEnrollFromTheOldGroupsRosterOnceTheWorkspaceIsRelinkedWhileItWaits() throws Exception {
        User student = users.save(TestUserFactory.createUser(STUDENT, "student", gitLab));
        roster.upsertMembership(course.getId(), student.getId(), OrganizationMemberRole.MEMBER);
        assertThat(workspaceRoleOf(student)).isEmpty();
        long replacementNativeId = COURSE_ID + 100;
        Organization replacement = new Organization();
        replacement.setNativeId(replacementNativeId);
        replacement.setLogin(COURSE + "-next");
        replacement.setName("intro");
        replacement.setAvatarUrl("");
        replacement.setHtmlUrl(GITLAB_URL + "/" + COURSE + "-next");
        replacement.setCreatedAt(Instant.now());
        replacement.setUpdatedAt(Instant.now());
        replacement.setProviderId(Objects.requireNonNull(gitLab.getId()));
        long replacementId = organizations.save(replacement).getId();
        long workspaceId = workspace.getId();

        // The relink holds the connection's lifecycle lock, uncommitted: the old group moves aside, the new group
        // takes its path, and the workspace and its connection now name the new group. A roster sync of the old
        // group that started from the committed state runs into it.
        var release = new CountDownLatch(1);
        var holder = new CompletableFuture<Integer>();
        try (var threads = Executors.newFixedThreadPool(2)) {
            var relinking = threads.submit(() -> {
                try {
                    transactionTemplate.executeWithoutResult(status -> {
                        Organization retired =
                                organizations.findById(course.getId()).orElseThrow();
                        retired.setLogin(COURSE + "-retired");
                        organizations.saveAndFlush(retired);
                        Organization next =
                                organizations.findById(replacementId).orElseThrow();
                        next.setLogin(COURSE);
                        organizations.saveAndFlush(next);
                        Workspace relinked = workspaces.findById(workspaceId).orElseThrow();
                        var old = connections
                                .findActive(workspaceId, IntegrationKind.GITLAB)
                                .orElseThrow();
                        connections.acquireLifecycleLock(old.getId(), workspaceId);
                        ConnectionFixtures.reachState(old, ConnectionState.DISCONNECTED);
                        connections.saveAndFlush(old);
                        roots.unlinkOrganization(workspaceId);
                        WorkspaceTestFixtures.connectGitLab(connections, relinked, GITLAB_URL, replacementNativeId);
                        workspaces.saveAndFlush(relinked);
                        organizationLinkService.link(relinked);
                        holder.complete(
                                Objects.requireNonNull(jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class)));
                        awaitRelease(release);
                    });
                } catch (RuntimeException | AssertionError error) {
                    holder.completeExceptionally(error);
                    throw error;
                }
            });
            try {
                int holderPid = holder.get(20, SECONDS);
                var contender = new CompletableFuture<Integer>();
                var syncing = threads.submit(() -> transactionTemplate.executeWithoutResult(status -> {
                    contender.complete(
                            Objects.requireNonNull(jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class)));
                    organizationMembershipListener.onOrganizationMembershipsSynced(
                            OrganizationSyncedEvent.complete(currentGrant(), course.getId(), COURSE));
                }));
                int contenderPid = contender.get(20, SECONDS);
                await().atMost(Duration.ofSeconds(20))
                        .untilAsserted(
                                () -> assertThat(jdbc.queryForObject("""
                                        WITH RECURSIVE blockers(pid) AS (
                                            SELECT unnest(pg_blocking_pids(?))
                                            UNION
                                            SELECT unnest(pg_blocking_pids(b.pid)) FROM blockers b
                                        )
                                        SELECT EXISTS(SELECT 1 FROM blockers WHERE pid=?)
                                        """, Boolean.class, contenderPid, holderPid))
                                        .isTrue());
                release.countDown();
                relinking.get(20, SECONDS);
                syncing.get(20, SECONDS);
            } finally {
                release.countDown();
            }
        }

        assertThat(workspaces.findById(workspaceId).map(WorkspaceTestFixtures::organizationOf))
                .contains(replacementId);
        assertThat(workspaceRoleOf(student))
                .as("the old group's roster grants nothing once the workspace reads another group")
                .isEmpty();
        assertThat(organizations.findById(course.getId()))
                .as("the old group stays")
                .isPresent();
        assertThat(groupRoleOf(STUDENT)).as("the old group's shared roster").contains(OrganizationMemberRole.MEMBER);
        assertThat(workspaceRoleOf(owner)).contains(WorkspaceRole.OWNER);

        roster.upsertMembership(replacementId, student.getId(), OrganizationMemberRole.MEMBER);
        organizationMembershipListener.onOrganizationMembershipsSynced(
                OrganizationSyncedEvent.complete(currentGrant(), replacementId, COURSE));

        assertThat(workspaceRoleOf(student)).contains(WorkspaceRole.MEMBER);
    }

    private static void awaitRelease(CountDownLatch release) {
        try {
            if (!release.await(20, SECONDS)) {
                throw new IllegalStateException("Selection transaction was not released");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Selection transaction interrupted", e);
        }
    }

    /** A monitor that selects the project with this id at this path. */
    private RepositoryToMonitor select(String path, long nativeId) {
        RepositoryToMonitor monitor = new RepositoryToMonitor();
        monitor.setNameWithOwner(path);
        monitor.setNativeId(nativeId);
        monitor.setWorkspaceId(workspace.getId());
        WorkspaceTestFixtures.bindMonitor(monitor, WorkspaceTestFixtures.sourceId(workspace.getId()));
        return monitors.save(monitor);
    }

    private static String projectPage(long projectId, boolean hasNextPage, String... members) {
        return """
            {"data":{"project":{"id":"gid://gitlab/Project/%d","projectMembers":{"pageInfo":{"hasNextPage":%s,
             "endCursor":%s},"nodes":[%s]}}}}
            """.formatted(projectId, hasNextPage, hasNextPage ? "\"next\"" : "null", String.join(",", members));
    }

    /** The workspace follows only the projects it monitors, as an admin stores it. */
    private void selectProjectsOnly() {
        WorkspaceTestFixtures.selectRepositories(workspace, RepositorySelection.SELECTED);
    }

    private static PullRequest mergeRequest(User author, String baseBranch) {
        PullRequest mergeRequest = new PullRequest();
        mergeRequest.setAuthor(author);
        mergeRequest.setBaseRefName(baseBranch);
        mergeRequest.setDraft(false);
        return mergeRequest;
    }

    /** A provider-verified membership lookup that lists no access for the user. */
    private void reportNoAccess(long nativeUserId, long groupId) {
        var route = new GitLabEventPreparation.AdmittedRoute(
                0L,
                workspace.getId(),
                Objects.requireNonNull(gitLab.getId()),
                COURSE_ID,
                COURSE,
                new Event.Connection() {});
        transactionTemplate.executeWithoutResult(status -> memberHandler.applyReportedMembership(
                currentGrant(),
                nativeUserId,
                route,
                new GitLabEventPreparation.ReportedMembership(groupId, List.of())));
    }

    private Optional<OrganizationMemberRole> groupRoleOf(long nativeId) {
        Long userId = userId(nativeId);
        return roster.findByOrganizationId(course.getId()).stream()
                .filter(membership -> membership.getUserId().equals(userId))
                .map(OrganizationMembership::getRole)
                .findFirst();
    }

    private Set<Long> eligibleAccounts() {
        return reviewSelection.eligibleAccountIds(workspace.getId());
    }

    private ConnectionFencingToken currentGrant() {
        return sources.findActive(workspace.getId(), IntegrationKind.GITLAB)
                .orElseThrow()
                .fencingToken();
    }

    private Optional<WorkspaceRole> workspaceRoleOf(long nativeId) {
        return users.findByNativeIdAndProviderId(nativeId, Objects.requireNonNull(gitLab.getId()))
                .flatMap(user -> workspaceRoleOf(user));
    }

    private Optional<WorkspaceRole> workspaceRoleOf(User user) {
        return accountId(user)
                .flatMap(id -> memberships.findByWorkspace_IdAndId_AccountId(workspace.getId(), id))
                .filter(member -> member.getLeftAt() == null)
                .map(Membership::getRole);
    }

    private Long userId(long nativeId) {
        return users.findByNativeIdAndProviderId(nativeId, Objects.requireNonNull(gitLab.getId()))
                .orElseThrow()
                .getId();
    }

    private Team team(long nativeId, String slug, @Nullable Long parentId) {
        Team team = new Team();
        team.setNativeId(nativeId);
        team.setProviderId(Objects.requireNonNull(gitLab.getId()));
        team.setName(slug);
        team.setSlug(slug);
        team.setOrganization(course);
        team.setHtmlUrl(GITLAB_URL + "/" + COURSE + "/" + slug);
        team.setPrivacy(Team.Privacy.VISIBLE);
        team.setLastSyncAt(Instant.now());
        team.setParentId(parentId);
        return team;
    }

    private void answerTeamSync(String courseMembers, String teamOneMembers) {
        answerTeamSync(courseMembers, TEAM_1, teamOneMembers);
    }

    private void answerTeamSync(String courseMembers, long listedGroupId, String teamOneMembers) {
        answer("GetGroup " + COURSE, """
            {"data":{"group":{%s,"parent":null}}}
            """.formatted(group(COURSE_ID, COURSE)));
        answer("GetGroupDescendants " + COURSE, """
            {"data":{"group":{"id":"gid://gitlab/Group/%d",
             "descendantGroups":{"pageInfo":{"hasNextPage":false,"endCursor":null},
             "nodes":[{%s,"parent":{"id":"gid://gitlab/Group/%d","fullPath":"%s"}}]}}}}
            """.formatted(
                        COURSE_ID, group(TEAM_1, COURSE + "/team-1"), COURSE_ID, COURSE));
        answer("GetGroupMembers " + COURSE, courseMembers);
        answer("GetGroupMembers " + COURSE + "/team-1", groupPage(listedGroupId, teamOneMembers));
    }

    private static String groupPage(long nativeId, String page) {
        return page.replace("gid://gitlab/Group/" + COURSE_ID, "gid://gitlab/Group/" + nativeId);
    }

    /** A page of a subgroup's members with the project below it that the request names. */
    private static String above(long projectId, String page) {
        return page.replace(
                "{\"data\":{", "{\"data\":{\"project\":{\"id\":\"gid://gitlab/Project/" + projectId + "\"},");
    }

    private static String group(long id, String fullPath) {
        return """
            "id":"gid://gitlab/Group/%d","fullPath":"%s","name":"%s","avatarUrl":null,"webUrl":"%s/%s",
            "description":null,"visibility":"private"
            """.formatted(id, fullPath, fullPath.substring(fullPath.lastIndexOf('/') + 1), GITLAB_URL, fullPath)
                .strip();
    }

    private static String member(long nativeId, String username, int accessLevel) {
        return """
            {"user":{"id":"gid://gitlab/User/%d","username":"%s","name":"%s","avatarUrl":null,
             "webUrl":"%s/%s","publicEmail":null},
             "accessLevel":{"stringValue":"%s","integerValue":%d}}
            """.formatted(
                        nativeId,
                        username,
                        username,
                        GITLAB_URL,
                        username,
                        accessLevel >= 40 ? "MAINTAINER" : "DEVELOPER",
                        accessLevel);
    }

    /** A page of the course's members. */
    private static String page(boolean hasNextPage, String... members) {
        return """
            {"data":{"group":{"id":"gid://gitlab/Group/%d",
             "groupMembers":{"pageInfo":{"hasNextPage":%s,"endCursor":%s},"nodes":[%s]}}}}
            """.formatted(COURSE_ID, hasNextPage, hasNextPage ? "\"next\"" : "null", String.join(",", members));
    }

    private void answer(String operationAndGroup, String... pages) {
        answers.computeIfAbsent(operationAndGroup, key -> new ArrayDeque<>()).addAll(List.of(pages));
    }

    private HttpGraphQlClient gitLabClient() {
        WebClient.Builder webClient = WebClient.builder().exchangeFunction(request -> {
            Optional.ofNullable(whileAnswering.remove(lastRequest)).ifPresent(Runnable::run);
            String answer = Optional.ofNullable(answers.get(lastRequest))
                    .map(Deque::poll)
                    .orElse(null);
            assertThat(answer)
                    .as("GitLab was asked more than the test answered:" + " %s", lastRequest)
                    .isNotNull();
            return Mono.just(ClientResponse.create(HttpStatus.OK)
                    .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                    .body(Objects.requireNonNull(answer))
                    .build());
        });
        GraphQlClientInterceptor recordRequest = new GraphQlClientInterceptor() {
            @Override
            public Mono<ClientGraphQlResponse> intercept(ClientGraphQlRequest request, Chain chain) {
                var operation = Parser.parse(request.getDocument())
                        .getDefinitionsOfType(OperationDefinition.class)
                        .getFirst();
                lastRequest = operation.getName() + " " + request.getVariables().get("fullPath");
                for (var variable : operation.getVariableDefinitions()) {
                    if (variable.getType() instanceof NonNullType) {
                        assertThat(request.getVariables().get(variable.getName()))
                                .as("%s requires $%s", lastRequest, variable.getName())
                                .isNotNull();
                    }
                }
                Object relations = request.getVariables().get("relations");
                if (lastRequest.startsWith("GetGroupMembers ")
                        && relations instanceof List<?> list
                        && list.size() == 1) {
                    lastRequest += " " + list.getFirst();
                    if (answers.getOrDefault(lastRequest, new ArrayDeque<>()).isEmpty()) {
                        answer(
                                lastRequest,
                                groupPage(
                                        lastRequest.startsWith("GetGroupMembers " + COURSE + "/team-1 ")
                                                ? TEAM_1
                                                : COURSE_ID,
                                        page(false)));
                    }
                }
                if (relations != null) {
                    relationsAsked.put(lastRequest, relations);
                }
                return chain.next(request);
            }
        };
        return HttpGraphQlClient.builder(webClient)
                .url(GITLAB_URL + "/api/graphql")
                .documentSource(new FragmentMergingDocumentSource(
                        List.of(
                                new ClassPathResource("graphql/gitlab/operations/"),
                                new ClassPathResource("graphql/gitlab/fragments/")),
                        List.of(".graphql", ".gql"),
                        List.of(new ClassPathResource("graphql/gitlab/fragments/GitLabUserFields.graphql"))))
                .interceptor(recordRequest)
                .build();
    }

    @Autowired
    private AccountIdentityQuery accountIdentities;

    @Autowired
    private PeopleRegistry people;

    private long ensureAccount(User user) {
        return people.ensureHuman(
                        new PersonIdentity(user.getProviderId(), Long.toString(user.getNativeId()), null),
                        user.getLogin())
                .requireAccountId();
    }

    private long accountId(long mirrorId) {
        var user = users.findById(mirrorId).orElseThrow();
        return accountId(user).orElseThrow();
    }

    private Optional<Long> accountId(User user) {
        return accountIdentities.resolveAccountId(user.getProviderId(), Long.toString(user.getNativeId()), null);
    }
}
