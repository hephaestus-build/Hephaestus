package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.group;

import static de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.group.GitLabGroupAnswers.NO_GROUP;
import static de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.group.GitLabGroupAnswers.PENDING_INVITATION;
import static de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.group.GitLabGroupAnswers.above;
import static de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.group.GitLabGroupAnswers.groupPage;
import static de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.group.GitLabGroupAnswers.member;
import static de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.group.GitLabGroupAnswers.ownMembers;
import static de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.group.GitLabGroupAnswers.projectPage;
import static java.util.concurrent.TimeUnit.SECONDS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.AccountIdentityQuery;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.PeopleRegistry;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections;
import de.tum.cit.aet.hephaestus.context.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionLocks;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionLocks.RepositorySourceLocks;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionSettings;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.context.connections.connection.encryption.CredentialBundleConverter;
import de.tum.cit.aet.hephaestus.context.connections.contract.Event;
import de.tum.cit.aet.hephaestus.context.connections.contract.RepositorySelection;
import de.tum.cit.aet.hephaestus.context.connections.contract.RepositorySources;
import de.tum.cit.aet.hephaestus.context.connections.integrations.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.context.entities.actors.scm.ProviderUser;
import de.tum.cit.aet.hephaestus.context.entities.actors.scm.ProviderUserRepository;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.workspace.ToolOrganizationRoster;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryMonitor;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.WorkspaceSyncStates;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.connection.GitLabConfig;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.actors.GitLabUserService;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.GitLabSyncProperties;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabGraphQlClientProvider;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabGraphQlResponseHandler;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabListReader;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabUserLookup;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.graphql.GitLabGroupMemberResponse;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.group.GitLabSelectedMembershipProjection.Outcome;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.group.GroupReads.ReportedGrant;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.group.dto.GitLabMemberEventDTO;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.monitoring.GitLabRepositorySelectionService;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.ConnectedProjectRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.ConnectedProjects;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.GitLabProjectUsersClient;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.Project;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.ProjectMemberRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.ProjectMemberSync;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.ProjectObservationStore;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.ProjectRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.workspace.GitLabEventPreparation;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.workspace.GitLabOrganizationLinkService;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.workspace.GitLabProjectAdmission;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.workspace.GitLabProjectWriteAccess;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.workspace.GitLabRouteTestFixtures;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.sync.webhooks.ingress.GitLabProofFixture;
import de.tum.cit.aet.hephaestus.context.sync.StoredSyncJob;
import de.tum.cit.aet.hephaestus.context.sync.SyncJobRequest;
import de.tum.cit.aet.hephaestus.context.sync.SyncJobService;
import de.tum.cit.aet.hephaestus.context.sync.SyncJobTrigger;
import de.tum.cit.aet.hephaestus.context.sync.SyncJobType;
import de.tum.cit.aet.hephaestus.context.sync.SyncRequests;
import de.tum.cit.aet.hephaestus.context.sync.SyncRunFence;
import de.tum.cit.aet.hephaestus.context.sync.SyncRunLostException;
import de.tum.cit.aet.hephaestus.context.sync.inbox.ProviderEventProof;
import de.tum.cit.aet.hephaestus.context.sync.scm.SourceWrites;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Membership;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.organizations.workspaces.MembershipRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.MembershipService;
import de.tum.cit.aet.hephaestus.organizations.workspaces.ProviderMembers;
import de.tum.cit.aet.hephaestus.organizations.workspaces.ProviderSyncLocks;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.MemberConnections;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.MembershipReviewSelection;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceLookup;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceProviderAccounts;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceRoots;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.reviews.requests.ReviewRepositoryTarget;
import de.tum.cit.aet.hephaestus.reviews.requests.ReviewScopeMode;
import de.tum.cit.aet.hephaestus.reviews.requests.WorkspaceReviewScope;
import de.tum.cit.aet.hephaestus.reviews.runs.PracticeReviewCoverageService;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewSettingsFixtures;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewSettingsService;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import de.tum.cit.aet.hephaestus.testconfig.ProviderSyncs;
import de.tum.cit.aet.hephaestus.testconfig.ServiceWorkspace;
import de.tum.cit.aet.hephaestus.testconfig.StoredWorkFixtures;
import de.tum.cit.aet.hephaestus.testconfig.TestUserFactory;
import de.tum.cit.aet.hephaestus.testconfig.WorkspacePortFixtures;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceRequest;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import java.time.Duration;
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
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;
import java.util.stream.Collectors;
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
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/** Who is in the connected group, in the groups below it and in the workspace, after a sync or an event of GitLab. */
class GitLabMembershipReconciliationIntegrationTest extends BaseIntegrationTest implements ServiceWorkspace {
    private static final String GITLAB_URL = GitLabGroupAnswers.URL;
    private static final String COURSE = "course/intro";
    private static final String TEAM_1_PATH = COURSE + "/team-1";
    private static final String TEAM_2_PATH = COURSE + "/team-2";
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

    @Autowired
    private WorkspaceSyncStates syncStates;

    @Autowired
    private ProviderSyncLocks providerSyncLocks;

    @Autowired
    private ProviderMembers providerMembers;

    @Autowired
    private GitLabProjectAdmission projectAdmission;

    @Autowired
    private GitLabProjectWriteAccess writeAccess;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private Groups groups;

    @Autowired
    private GroupRepository groupRows;

    @Autowired
    private GroupMemberRepository groupMembers;

    @Autowired
    private List<ToolOrganizationRoster> rosters;

    @Autowired
    private GroupWorkspaceMembers workspaceMembers;

    @Autowired
    private ProjectRepository projects;

    @Autowired
    private ProjectMemberRepository projectMembers;

    @Autowired
    private ProjectObservationStore observations;

    @Autowired
    private ConnectedProjects connectedProjects;

    @Autowired
    private ConnectedProjectRepository connected;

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
    private ProviderUserRepository users;

    @Autowired
    private GitLabGraphQlResponseHandler responseHandler;

    @Autowired
    private GitLabSyncProperties gitLabProperties;

    @Autowired
    private GitLabUserService gitLabUserService;

    @Autowired
    private GitLabOrganizationLinkService groupLinks;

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
    private ReviewSettingsService reviewSettings;

    @Autowired
    private WorkspaceLookup workspaceLookup;

    @Autowired
    private WorkspaceProviderAccounts providerAccounts;

    @Autowired
    private RepositorySources repositorySources;

    @Autowired
    private GitLabRepositorySelectionService selectionService;

    @Autowired
    private AutowireCapableBeanFactory beanFactory;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    private ConnectionSettings connectionSettings;

    @Autowired
    private AccountIdentityQuery accountIdentities;

    @Autowired
    private PeopleRegistry people;

    private GitLabGroupAnswers gitLab;
    private GitLabGraphQlClientProvider clients;
    private GroupSync groupSync;
    private GroupReads groupReads;
    private ProjectMemberSync projectMemberSync;
    private GitLabSelectedMembershipProjection projection;
    private GitLabSelectionSnapshots snapshots;

    private Workspace workspace;
    private Group course;
    private long serverId;
    private ProviderUser owner;

    @Override
    public long serviceWorkspaceId() {
        return workspace.getId();
    }

    /** Work for another workspace has a caller of its own, outside the workspace of this test. */
    private void asAnotherCaller(Runnable work) {
        fixtureSql.anotherCaller(() -> {
            work.run();
            return true;
        });
    }

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        gitLab = new GitLabGroupAnswers(COURSE_ID, COURSE);
        serverId = provider(GITLAB_URL);

        workspace = WorkspaceTestFixtures.persistGitLabWorkspace(
                workspaces, connections, WorkspaceTestFixtures.gitLabPatWorkspace(COURSE), GITLAB_URL, COURSE_ID);
        bindServer(workspace, serverId);
        course = OrganizationJobs.workspace(workspace.getId()).call(() -> storeGroup(COURSE_ID, COURSE, null));
        WorkspaceTestFixtures.linkGroup(workspace, course.getId());
        workspace = WorkspaceTestFixtures.saveWithSettings(workspaces, fixtureSql, workspace);
        owner = storeUser(OWNER_ID, "owner");
        membershipService.createMembership(workspace, ensureAccount(owner), WorkspaceRole.OWNER);

        clients = mock(GitLabGraphQlClientProvider.class);
        when(clients.forScope(anyLong(), any())).thenReturn(gitLab.client());
        groupSync = groupSync(gitLabUserService, workspaceMembers);
        groupReads = new GroupReads(clients, responseHandler, groupLinks, gitLabProperties);
        projectMemberSync = new ProjectMemberSync(
                projectMembers,
                observations,
                clients,
                responseHandler,
                gitLabUserService,
                gitLabProperties,
                transactionTemplate,
                writeAccess,
                projectAdmission,
                mock(GitLabProjectUsersClient.class));
        snapshots = new GitLabSelectionSnapshots(
                workspaceLookup,
                providerAccounts,
                syncStates,
                connected,
                connectionLocks,
                beanFactory.getBean(SyncRunFence.class),
                sources,
                repositorySources,
                beanFactory.getBean(MemberConnections.class));
        // Its persistence context, as the container injects it.
        beanFactory.autowireBean(snapshots);
        projection = projection(gitLabUserService);
    }

    @Test
    void shouldKeepGroupsSeparateWhenTwoServersUseTheSamePathsAndIds() {
        long otherId = provider("https://gitlab.groups.example.test");
        storeGroup(TEAM_1, TEAM_1_PATH, COURSE_ID);

        asAnotherCaller(() -> {
            var other = WorkspaceTestFixtures.persistGitLabWorkspace(
                    workspaces,
                    connections,
                    WorkspaceTestFixtures.gitLabPatWorkspace(COURSE).withSlug("other-course"),
                    "https://gitlab.groups.example.test",
                    COURSE_ID);
            bindServer(other, otherId);
            long otherConnection = WorkspaceTestFixtures.sourceId(other.getId());
            var others = OrganizationJobs.workspace(other.getId());
            var otherCourse = others.call(
                    () -> groups.store(otherConnection, otherId, seen(COURSE_ID, COURSE, null, "Second root")));
            var otherTeam = others.call(
                    () -> groups.store(otherConnection, otherId, seen(TEAM_1, TEAM_1_PATH, COURSE_ID, "Second child")));

            assertThat(otherCourse.getId()).isNotEqualTo(course.getId());
            assertThat(others.call(() -> groups.store(
                                    otherConnection, otherId, seen(TEAM_1, TEAM_1_PATH, COURSE_ID, "Second child")))
                            .getId())
                    .isEqualTo(otherTeam.getId());
            assertThat(others.call(() -> groups.find(otherConnection, otherId, TEAM_1))
                            .orElseThrow()
                            .getName())
                    .isEqualTo("Second child");
        });
        assertThat(groups.find(WorkspaceTestFixtures.sourceId(workspace.getId()), serverId, COURSE_ID)
                        .orElseThrow()
                        .getName())
                .isEqualTo(COURSE);
        assertThat(groups.find(WorkspaceTestFixtures.sourceId(workspace.getId()), serverId, TEAM_1)
                        .orElseThrow()
                        .getName())
                .isEqualTo(TEAM_1_PATH);
    }

    @Test
    void shouldKeepMembersWithTheOriginalGroupWhenAnotherGroupTakesItsPath() {
        var original = storeGroup(TEAM_1, TEAM_1_PATH, COURSE_ID);
        storeMember(original, owner, MemberOrigin.DIRECT, "MAINTAINER");

        var replacement = storeGroup(TEAM_2, TEAM_1_PATH, COURSE_ID);
        var moved = storeGroup(TEAM_1, COURSE + "/moved", COURSE_ID);

        assertThat(moved.getId()).isEqualTo(original.getId());
        assertThat(replacement.getId()).isNotEqualTo(original.getId());
        assertThat(ways(moved, OWNER_ID)).containsExactly("DIRECT MAINTAINER");
        assertThat(ways(replacement, OWNER_ID)).isEmpty();
    }

    @Test
    void shouldChangeNoGroupAndNoMemberWhenAnotherGroupAnswersOnTheCoursePath() {
        gitLab.list(TEAM_1, TEAM_1_PATH, COURSE_ID);
        gitLab.members(TEAM_1_PATH, member(TUTOR, "tutor", 30));
        gitLab.members(COURSE, member(STUDENT, "student", 30));
        assertThat(sync().complete()).isTrue();

        gitLab.anotherRoot(COURSE_ID + 100);
        gitLab.unlist(TEAM_1_PATH);
        gitLab.members(COURSE, member(ASSISTANT, "assistant", 40));

        assertThat(sync()).isEqualTo(GroupSync.Result.NOTHING);
        assertThat(ways(course, STUDENT)).containsExactly("DIRECT DEVELOPER");
        assertThat(ways(group(TEAM_1), TUTOR)).containsExactly("DIRECT DEVELOPER");
        assertThat(workspaceRoleOf(STUDENT)).contains(WorkspaceRole.MEMBER);
        assertThat(workspaceRoleOf(TUTOR)).contains(WorkspaceRole.MEMBER);
        assertThat(workspaceRoleOf(owner)).contains(WorkspaceRole.OWNER);
        assertThat(user(ASSISTANT)).isEmpty();
        assertThat(groups.find(WorkspaceTestFixtures.sourceId(workspace.getId()), serverId, COURSE_ID + 100))
                .isEmpty();
    }

    /** The course also lies in the group of another workspace. That workspace loses its people only by a proven move. */
    @ParameterizedTest
    @CsvSource({"inside,true", "hidden,true", "notStored,true", "moved,false"})
    void shouldKeepTheCourseInTheOuterGroupUntilGitLabShowsAnotherParent(String parent, boolean stays) {
        var outer = storeGroup(OUTER_ID, "course", null);
        storeGroup(COURSE_ID, COURSE, OUTER_ID);
        if ("moved".equals(parent)) storeGroup(ANOTHER_OUTER_ID, "another", null);
        gitLab.rootParent(
                switch (parent) {
                    case "inside" -> OUTER_ID;
                    case "hidden" -> null;
                    default -> ANOTHER_OUTER_ID;
                });
        gitLab.members(COURSE, member(STUDENT, "student", 30));

        assertThat(sync().complete()).isTrue();

        assertThat(listed(serverId, outer).contains(userId(STUDENT))).isEqualTo(stays);
        assertThat(listed(serverId + 1, outer)).isEmpty();
        assertThat(workspaceRoleOf(STUDENT)).contains(WorkspaceRole.MEMBER);
    }

    @Test
    void shouldRemoveOnlyTheUnlistedGroupsBelowTheConnectedOneThatNoWorkspaceHolds() {
        var outer = storeGroup(OUTER_ID, "course", null);
        var elsewhere = storeGroup(TEAM_2 + 100, "course/elsewhere", OUTER_ID);
        var gone = storeGroup(TEAM_2, TEAM_2_PATH, COURSE_ID);
        var removed = storeGroup(TEAM_2 + 200, COURSE + "/held", COURSE_ID);
        var held = fixtureSql.anotherCaller(() -> {
            var other = WorkspaceTestFixtures.persistGitLabWorkspace(
                    workspaces,
                    connections,
                    WorkspaceTestFixtures.gitLabPatWorkspace(COURSE + "/held"),
                    GITLAB_URL,
                    TEAM_2 + 200);
            bindServer(other, serverId);
            var stored = OrganizationJobs.workspace(other.getId())
                    .call(() -> groups.store(
                            WorkspaceTestFixtures.connectionOf(other),
                            serverId,
                            seen(TEAM_2 + 200, COURSE + "/held", null, "Held")));
            WorkspaceTestFixtures.linkGroup(other, stored.getId());
            return stored;
        });
        gitLab.list(TEAM_1, TEAM_1_PATH, COURSE_ID);

        assertThat(sync().complete()).isTrue();

        assertThat(groupRows.findById(gone.getId())).isEmpty();
        assertThat(groupRows.findAllById(List.of(outer.getId(), elsewhere.getId())))
                .hasSize(2);
        assertThat(parentOf(elsewhere)).isEqualTo(outer.getId());
        assertThat(groupRows.findById(removed.getId())).isEmpty();
        // The query fails without a row, so this also proves that the other workspace keeps its group.
        assertThat(fixtureSql.anotherCaller(
                        () -> OrganizationJobs.workspace(held.getWorkspaceId()).call(() -> parentOf(held) == null)))
                .isTrue();
        assertThat(parentOf(group(TEAM_1))).isEqualTo(course.getId());
    }

    /** Each connection reads the whole group with its own token, so its list decides about its own workspace. */
    @ParameterizedTest(name = "still in the group as a developer: {0}")
    @ValueSource(booleans = {false, true})
    void shouldLowerAMaintainerInEachWorkspaceThatConnectsTheSameGroup(boolean stillDeveloper) {
        asAnotherCaller(() -> lowerInEachWorkspace(stillDeveloper));
    }

    private void lowerInEachWorkspace(boolean stillDeveloper) {
        var created = WorkspaceTestFixtures.persistGitLabWorkspace(
                workspaces,
                connections,
                WorkspaceTestFixtures.gitLabPatWorkspace(COURSE).withSlug("second-of-the-course"),
                GITLAB_URL,
                COURSE_ID);
        bindServer(created, serverId);
        var second = WorkspaceTestFixtures.saveWithSettings(workspaces, fixtureSql, created);
        var both = List.of(workspace, second);
        gitLab.members(COURSE, member(ASSISTANT, "assistant", 40), member(STUDENT, "student", 30));
        for (var syncing : both)
            assertThat(OrganizationJobs.workspace(syncing.getId())
                            .call(() -> groupSync.sync(syncing.getId()))
                            .complete())
                    .isTrue();
        var secondRoot = OrganizationJobs.workspace(second.getId())
                .call(() -> groups.find(WorkspaceTestFixtures.connectionOf(second), serverId, COURSE_ID)
                        .orElseThrow());
        assertThat(secondRoot.getId()).isNotEqualTo(course.getId());
        WorkspaceTestFixtures.linkGroup(second, secondRoot.getId());
        // A member event of GitLab gives the role too, in each workspace that gets the event.
        OrganizationJobs.workspace(second.getId())
                .run(() -> ProviderSyncs.grant(
                        transactionTemplate,
                        providerSyncLocks,
                        providerMembers,
                        second,
                        userId(ASSISTANT),
                        ProviderMembers.Role.ADMIN));
        for (var synced : both) {
            assertThat(workspaceRoleOf(synced, ASSISTANT)).contains(WorkspaceRole.ADMIN);
        }

        if (stillDeveloper) {
            gitLab.members(COURSE, member(ASSISTANT, "assistant", 30), member(STUDENT, "student", 30));
        } else {
            gitLab.members(COURSE, member(STUDENT, "student", 30));
        }
        OrganizationJobs.workspace(workspace.getId()).run(() -> groupSync.sync(workspace.getId()));
        assertThat(workspaceRoleOf(second, ASSISTANT)).contains(WorkspaceRole.ADMIN);
        assertThat(OrganizationJobs.workspace(second.getId()).call(() -> ways(secondRoot, ASSISTANT)))
                .containsExactly("DIRECT MAINTAINER");
        OrganizationJobs.workspace(second.getId()).run(() -> groupSync.sync(second.getId()));

        var expected = stillDeveloper ? Optional.of(WorkspaceRole.MEMBER) : Optional.<WorkspaceRole>empty();
        assertThat(both).allSatisfy(synced -> {
            assertThat(workspaceRoleOf(synced, ASSISTANT)).isEqualTo(expected);
            assertThat(workspaceRoleOf(synced, STUDENT)).contains(WorkspaceRole.MEMBER);
        });
    }

    @Test
    void shouldGiveAGroupWithoutAParentToTheGroupThatListsIt() {
        var former = storeGroup(TEAM_1, "former/path", null);
        gitLab.list(TEAM_1, TEAM_1_PATH, COURSE_ID);

        sync();

        assertThat(parentOf(former)).isEqualTo(course.getId());
        assertThat(group(TEAM_1).getFullPath()).isEqualTo(TEAM_1_PATH);
    }

    @Test
    void shouldNotEnrollAnUnlistedGroupsMemberWhenAnotherGroupIsUnreadable() {
        var former = storeUser(STUDENT, "former");
        var current = storeUser(TUTOR, "current");
        var unlisted = storeGroup(TEAM_2, TEAM_2_PATH, COURSE_ID);
        storeMember(unlisted, former, MemberOrigin.DIRECT, "DEVELOPER");
        storeMember(storeGroup(TEAM_1, TEAM_1_PATH, COURSE_ID), current, MemberOrigin.DIRECT, "DEVELOPER");
        gitLab.list(TEAM_1, TEAM_1_PATH, COURSE_ID);
        gitLab.once(ownMembers(TEAM_1_PATH), NO_GROUP);

        assertThat(sync().complete()).isFalse();

        assertThat(groupRows.findById(unlisted.getId())).isEmpty();
        assertThat(workspaceRoleOf(former)).isEmpty();
        assertThat(workspaceRoleOf(current)).contains(WorkspaceRole.MEMBER);
    }

    @Test
    void shouldGiveNoMemberToTheOldGroupWhenItsPathChangesHandsDuringTheRead() {
        gitLab.list(TEAM_1, TEAM_1_PATH, COURSE_ID);
        gitLab.members(TEAM_1_PATH, member(STUDENT, "former", 30));
        sync();
        gitLab.whileAnswering(ownMembers(TEAM_1_PATH), () -> {
            gitLab.list(TEAM_2, TEAM_1_PATH, COURSE_ID);
            gitLab.members(TEAM_1_PATH, member(TUTOR, "tutor", 30));
        });

        assertThat(sync().complete()).isFalse();
        assertThat(ways(group(TEAM_1), STUDENT)).containsExactly("DIRECT DEVELOPER");
        assertThat(user(TUTOR)).isEmpty();
        assertThat(workspaceRoleOf(STUDENT)).contains(WorkspaceRole.MEMBER);

        assertThat(sync().complete()).isTrue();
        assertThat(groups.find(WorkspaceTestFixtures.sourceId(workspace.getId()), serverId, TEAM_1))
                .isEmpty();
        assertThat(ways(group(TEAM_2), TUTOR)).containsExactly("DIRECT DEVELOPER");
        assertThat(workspaceRoleOf(STUDENT)).isEmpty();
        assertThat(workspaceRoleOf(TUTOR)).contains(WorkspaceRole.MEMBER);
    }

    /** A row from before the origin was read counts for the workspace as it did then. */
    @ParameterizedTest
    @CsvSource({"true,DIRECT", "true,UNKNOWN", "false,DIRECT"})
    void shouldCountAProjectMemberOnlyWhenTheProjectLiesInTheConnectedGroup(boolean inside, MemberOrigin origin) {
        var holder =
                inside ? storeGroup(TEAM_1, TEAM_1_PATH, COURSE_ID) : storeGroup(ANOTHER_OUTER_ID, "another", null);
        gitLab.list(TEAM_1, TEAM_1_PATH, COURSE_ID);
        var project = storeProject(7001L, holder.getFullPath() + "/demo", holder);
        storeMember(project, storeUser(STUDENT, "student"), origin, "DEVELOPER");

        assertThat(sync().complete()).isTrue();

        assertThat(workspaceRoleOf(STUDENT).isPresent()).isEqualTo(inside);
    }

    /** Such a row can stand for the group that the person left. A row that the project gives itself stays. */
    @ParameterizedTest
    @EnumSource(
            value = MemberOrigin.class,
            names = {"DIRECT", "UNKNOWN"})
    void shouldEndAProjectRowOfUnknownOriginWhenThePersonLeavesTheConnectedGroup(MemberOrigin origin) {
        var student = storeUser(STUDENT, "student");
        storeMember(storeProject(7001L, COURSE + "/demo", course), student, origin, "DEVELOPER");
        gitLab.members(COURSE, member(STUDENT, "student", 30));
        sync();

        reportNoAccess(STUDENT, COURSE_ID);

        assertThat(workspaceRoleOf(student).isPresent()).isEqualTo(origin == MemberOrigin.DIRECT);
    }

    @Test
    void shouldAdmitAnInheritedStudentAndHoldEachWayOfAMember() {
        gitLab.members(COURSE, member(ASSISTANT, "assistant", 30));
        gitLab.membersBy("INHERITED", COURSE, member(STUDENT, "student", 30));
        gitLab.membersBy("SHARED_FROM_GROUPS", COURSE, member(ASSISTANT, "assistant", 40));

        assertThat(sync().rootWhole()).isTrue();

        assertThat(ways(course, STUDENT)).containsExactly("INHERITED DEVELOPER");
        assertThat(ways(course, ASSISTANT)).containsExactly("DIRECT DEVELOPER", "INVITED MAINTAINER");
        assertThat(workspaceRoleOf(STUDENT)).contains(WorkspaceRole.MEMBER);
        assertThat(workspaceRoleOf(ASSISTANT)).as("the highest level").contains(WorkspaceRole.ADMIN);
        assertThat(eligibleAccounts()).contains(accountId(userId(STUDENT)), accountId(userId(ASSISTANT)));
    }

    @Test
    void shouldShowInheritedSubgroupMembersWithoutGrantingWorkspaceAccess() {
        gitLab.list(TEAM_1, TEAM_1_PATH, COURSE_ID);
        gitLab.members(TEAM_1_PATH, member(ASSISTANT, "assistant", 40));
        gitLab.membersBy("INHERITED", TEAM_1_PATH, member(STUDENT, "student", 30));
        assertThat(sync().complete()).isTrue();
        assertThat(ways(group(TEAM_1), ASSISTANT)).containsExactly("DIRECT MAINTAINER");
        assertThat(ways(group(TEAM_1), STUDENT)).containsExactly("INHERITED DEVELOPER");
        assertThat(workspaceRoleOf(STUDENT)).isEmpty();

        gitLab.once(
                "GetGroupMembers " + TEAM_1_PATH + " INHERITED",
                groupPage(TEAM_1, true, member(STUDENT, "student", 40)),
                NO_GROUP);
        assertThat(sync().complete()).isFalse();
        assertThat(ways(group(TEAM_1), STUDENT)).containsExactly("INHERITED DEVELOPER");

        gitLab.membersBy("INHERITED", TEAM_1_PATH);
        assertThat(sync().complete()).isTrue();
        assertThat(ways(group(TEAM_1), STUDENT)).isEmpty();
    }

    @Test
    void shouldKeepEveryRoleWhenALaterMemberPageCannotBeReadUntilAWholeListLowersIt() {
        gitLab.members(COURSE, member(STUDENT, "student", 30), member(ASSISTANT, "assistant", 40));
        sync();

        gitLab.members(COURSE, member(ASSISTANT, "assistant", 30));
        gitLab.once(ownMembers(COURSE), groupPage(COURSE_ID, true, member(ASSISTANT, "assistant", 30)), NO_GROUP);
        assertThat(sync().rootWhole()).isFalse();
        assertThat(ways(course, ASSISTANT)).containsExactly("DIRECT MAINTAINER");
        assertThat(workspaceRoleOf(ASSISTANT)).contains(WorkspaceRole.ADMIN);
        assertThat(workspaceRoleOf(STUDENT)).contains(WorkspaceRole.MEMBER);

        assertThat(sync().rootWhole()).isTrue();
        assertThat(workspaceRoleOf(ASSISTANT)).contains(WorkspaceRole.MEMBER);
        assertThat(workspaceRoleOf(STUDENT)).isEmpty();
    }

    @Test
    void shouldKeepASubgroupOnlyTutorThroughAnUnreadableGroupAndRevokeThemWhenTheirLastGroupDropsThem() {
        gitLab.list(TEAM_1, TEAM_1_PATH, COURSE_ID);
        gitLab.members(TEAM_1_PATH, member(TUTOR, "tutor", 40));
        gitLab.members(COURSE, member(STUDENT, "student", 30));
        sync();
        assertThat(workspaceRoleOf(TUTOR))
                .as("a subgroup maintainer administers no workspace")
                .contains(WorkspaceRole.MEMBER);

        gitLab.members(TEAM_1_PATH);
        gitLab.once(ownMembers(TEAM_1_PATH), NO_GROUP);
        assertThat(sync().complete()).isFalse();
        assertThat(workspaceRoleOf(TUTOR)).contains(WorkspaceRole.MEMBER);
        assertThat(eligibleAccounts()).contains(accountId(userId(TUTOR)));

        assertThat(sync().complete()).isTrue();
        assertThat(workspaceRoleOf(TUTOR)).isEmpty();
        assertThat(eligibleAccounts()).doesNotContain(accountId(userId(TUTOR)));
        assertThat(workspaceRoleOf(STUDENT)).contains(WorkspaceRole.MEMBER);
    }

    @Test
    void shouldEndMembershipWhenAStudentLeavesTheReconnectedGroup() {
        gitLab.members(COURSE, member(STUDENT, "student", 30));
        sync();
        assertThat(workspaceRoleOf(STUDENT)).contains(WorkspaceRole.MEMBER);

        var source = activeConnection();
        ConnectionFixtures.reachState(source, ConnectionState.DISCONNECTED);
        connections.saveAndFlush(source);
        var saved = connections
                .findByIdAndWorkspaceId(source.getId(), workspace.getId())
                .orElseThrow();
        ConnectionFixtures.reachState(saved, ConnectionState.ACTIVE);
        connections.saveAndFlush(saved);

        gitLab.members(COURSE);
        sync();
        assertThat(workspaceRoleOf(STUDENT)).isEmpty();
        assertThat(workspaceRoleOf(owner)).contains(WorkspaceRole.OWNER);
    }

    @Test
    void shouldRemoveAHiddenStudentGitLabNoLongerListsAndHideThemAgainWhenTheyReturn() {
        gitLab.members(COURSE, member(STUDENT, "student", 30));
        sync();
        hide(STUDENT);

        gitLab.members(COURSE);
        sync();
        assertThat(workspaceRoleOf(STUDENT)).isEmpty();
        assertThat(eligibleAccounts()).doesNotContain(accountId(userId(STUDENT)));
        assertThat(membership(STUDENT).isHidden()).isTrue();
        assertThat(membership(STUDENT).getLeftAt()).isNotNull();

        gitLab.members(COURSE, member(STUDENT, "student", 30));
        sync();
        assertThat(membership(STUDENT).isHidden()).isTrue();
        assertThat(membership(STUDENT).getLeftAt()).isNull();
    }

    @Test
    void shouldKeepTheOwnerAndCountNeitherTheirOtherProviderProfileNorASameNamedAccount() {
        IdentityProvider gitHub = providers
                .findByTypeAndServerUrl(IdentityProviderType.GITHUB, "https://github.com")
                .orElseGet(
                        () -> providers.save(new IdentityProvider(IdentityProviderType.GITHUB, "https://github.com")));
        ProviderUser ownerOnGitHub = users.save(TestUserFactory.createUser(OWNER_ID, "owner", gitHub));
        membershipService.createMembership(workspace, ensureAccount(ownerOnGitHub), WorkspaceRole.OWNER);
        ProviderUser studentOnGitHub = users.save(TestUserFactory.createUser(STUDENT, "student", gitHub));
        // An earlier GitLab account under the same username; GitLab identifies people by id, not by name.
        ProviderUser formerStudentName = storeUser(2001L, "student");
        gitLab.members(COURSE, member(STUDENT, "student", 30));

        sync();

        assertThat(workspaceRoleOf(owner))
                .as("an owner stays, whatever the group says")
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
    void shouldAdmitAnInheritedAuthorOnASelectedProjectAndBaseBranch() {
        String path = TEAM_1_PATH + "/project";
        var project = storeProject(7002L, path, null);
        long projectItemId = StoredWorkFixtures.selectPlace(
                        workspace.getId(), connect(path, 7002L).connectionId(), project.getId())
                .itemId();
        var reviewWorkspace = ReviewSettingsFixtures.replace(
                reviewSettings,
                WorkspacePortFixtures.reviewWorkspace(workspace),
                new WorkspaceReviewScope(
                        ReviewScopeMode.SELECTED,
                        ReviewScopeMode.ALL,
                        List.of(new ReviewRepositoryTarget(projectItemId, List.of("main"))),
                        List.of()));
        long student = ensureAccount(storeUser(STUDENT, "student"));

        assertThat(coverage.admission(reviewWorkspace).admits(projectItemId, "main", student, true))
                .isFalse();

        gitLab.membersBy("INHERITED", COURSE, member(STUDENT, "student", 30));
        sync();

        var admission = coverage.admission(reviewWorkspace);
        assertThat(admission.admits(projectItemId, "main", student, true)).isTrue();
        assertThat(admission.admits(projectItemId, "develop", student, true))
                .as("the base branch still has to be selected")
                .isFalse();
        assertThat(admission.admits(projectItemId, "main", Long.MAX_VALUE, true))
                .isFalse();
    }

    @Test
    void shouldRemoveAStudentWhoLostAccessDespiteAPendingInvitation() {
        gitLab.members(COURSE, member(STUDENT, "student", 30), member(ASSISTANT, "assistant", 40));
        sync();
        assertThat(workspaceRoleOf(STUDENT)).contains(WorkspaceRole.MEMBER);

        gitLab.members(COURSE, member(ASSISTANT, "assistant", 40), PENDING_INVITATION);
        assertThat(sync().rootWhole()).isTrue();

        assertThat(ways(course, STUDENT)).isEmpty();
        assertThat(workspaceRoleOf(STUDENT)).isEmpty();
        assertThat(eligibleAccounts()).doesNotContain(accountId(userId(STUDENT)));
        assertThat(workspaceRoleOf(ASSISTANT)).contains(WorkspaceRole.ADMIN);
        assertThat(workspaceRoleOf(owner)).contains(WorkspaceRole.OWNER);
    }

    @Test
    void shouldStoreAProjectOnlyStudentDespiteAPendingInvitationToTheProject() {
        String path = TEAM_1_PATH + "/demo";
        var project = storeProject(7001L, path, null);
        connect(path, 7001L);
        gitLab.once(
                "GetProjectMembers " + path,
                projectPage(7001L, false, PENDING_INVITATION, member(STUDENT, "student", 30)));

        assertThat(projectMemberSync.sync(workspace.getId(), project).isCompleted())
                .isTrue();

        assertThat(ways(project, STUDENT)).containsExactly("DIRECT DEVELOPER");
    }

    /**
     * A stale member that another transaction deletes first, as the erasure can, does not roll back the sync of the
     * project: it still stores the people that GitLab lists.
     */
    @Test
    void shouldStoreTheListedProjectMembersWhenAnotherTransactionDeletesAStaleOneFirst() throws Exception {
        String path = TEAM_1_PATH + "/demo";
        var project = storeProject(7001L, path, null);
        connect(path, 7001L);
        storeMember(project, storeUser(TUTOR, "tutor"), MemberOrigin.DIRECT, "REPORTER");
        gitLab.once("GetProjectMembers " + path, projectPage(7001L, false, member(STUDENT, "student", 30)));

        var sync = whileDeletingHeld(
                "DELETE FROM gitlab.project_member WHERE project_id = ? AND user_id = ?",
                project.getId(),
                () -> projectMemberSync.sync(workspace.getId(), project));

        assertThat(sync.isCompleted()).isTrue();
        assertThat(ways(project, STUDENT)).containsExactly("DIRECT DEVELOPER");
        assertThat(ways(project, TUTOR)).isEmpty();
    }

    /** As for a project, for the members of a group. */
    @Test
    void shouldStoreTheListedGroupMembersWhenAnotherTransactionDeletesAStaleOneFirst() throws Exception {
        var team = storeGroup(TEAM_1, TEAM_1_PATH, COURSE_ID);
        storeMember(team, storeUser(TUTOR, "tutor"), MemberOrigin.DIRECT, "MAINTAINER");
        gitLab.list(TEAM_1, TEAM_1_PATH, COURSE_ID);
        gitLab.members(TEAM_1_PATH, member(STUDENT, "student", 30));

        var sync = whileDeletingHeld(
                "DELETE FROM gitlab.group_member WHERE group_id = ? AND user_id = ?", team.getId(), this::sync);

        assertThat(sync.complete()).isTrue();
        assertThat(ways(team, STUDENT)).containsExactly("DIRECT DEVELOPER");
        assertThat(ways(team, TUTOR)).isEmpty();
    }

    private <T> T whileDeletingHeld(String delete, long holderId, Supplier<T> sync) throws Exception {
        long tutor = userId(TUTOR);
        var deletion = HeldTransaction.holdIn(transactionTemplate, jdbc, () -> jdbc.update(delete, holderId, tutor));
        var running = CompletableFuture.supplyAsync(OrganizationJobs.captureSupplier(sync));
        deletion.commitAfter(
                running,
                () -> assertThat(running)
                        .as("the sync waits for the deleted row")
                        .isNotDone());
        return running.get(30, SECONDS);
    }

    @Test
    void shouldChangeNothingWhenAMemberEventArrivesWithoutAnAdmittedRoute() {
        gitLab.members(COURSE, member(STUDENT, "student", 30));
        sync();

        transactionTemplate.executeWithoutResult(
                status -> handle(memberHandler, memberEvent(GitLabMemberEventDTO.EVENT_USER_REMOVE, null)));

        assertThat(ways(course, STUDENT)).containsExactly("DIRECT DEVELOPER");
        assertThat(workspaceRoleOf(STUDENT)).contains(WorkspaceRole.MEMBER);
    }

    @Test
    void shouldRevokeAStudentAtOnceWhenGitLabReportsNoAccessToTheGroupAndKeepTheOwner() {
        gitLab.members(COURSE, member(STUDENT, "student", 30), member(ASSISTANT, "assistant", 40));
        sync();
        hide(STUDENT);

        reportNoAccess(STUDENT, COURSE_ID);
        reportNoAccess(OWNER_ID, COURSE_ID);

        assertThat(ways(course, STUDENT)).isEmpty();
        assertThat(workspaceRoleOf(STUDENT)).isEmpty();
        assertThat(membership(STUDENT).isHidden()).isTrue();
        assertThat(workspaceRoleOf(ASSISTANT)).as("nobody else is reconciled").contains(WorkspaceRole.ADMIN);
        assertThat(workspaceRoleOf(owner)).contains(WorkspaceRole.OWNER);

        report(STUDENT, COURSE_ID, new ReportedGrant(MemberOrigin.DIRECT, "DEVELOPER", null, null));
        assertThat(workspaceRoleOf(STUDENT)).contains(WorkspaceRole.MEMBER);
        assertThat(membership(STUDENT).isHidden()).isTrue();
    }

    @Test
    void shouldStoreEachWayThatAnEventReportsInPlaceOfTheEarlierOnes() {
        gitLab.membersBy("INHERITED", COURSE, member(STUDENT, "student", 30));
        sync();

        report(
                STUDENT,
                COURSE_ID,
                new ReportedGrant(MemberOrigin.DIRECT, "DEVELOPER", null, null),
                new ReportedGrant(MemberOrigin.INVITED, "MAINTAINER", ANOTHER_OUTER_ID, null));

        assertThat(ways(course, STUDENT)).containsExactly("DIRECT DEVELOPER", "INVITED MAINTAINER");
        assertThat(workspaceRoleOf(STUDENT)).contains(WorkspaceRole.ADMIN);
    }

    @Test
    void shouldEndAnErasedStudentsMembershipThatGitLabStillListsAndApplyEveryoneElse() {
        gitLab.list(TEAM_1, TEAM_1_PATH, COURSE_ID);
        gitLab.members(TEAM_1_PATH, member(STUDENT, "student", 30));
        gitLab.members(COURSE, member(STUDENT, "student", 30), member(ASSISTANT, "assistant", 40));
        sync();
        assertThat(workspaceRoleOf(STUDENT)).contains(WorkspaceRole.MEMBER);
        erase(STUDENT);

        gitLab.members(
                COURSE, member(STUDENT, "student", 30), member(ASSISTANT, "assistant", 40), member(TA, "ta", 30));
        assertThat(sync().complete())
                .as("the erased student is resolved and excluded, so the list stays complete")
                .isTrue();

        assertThat(ways(course, STUDENT)).isEmpty();
        assertThat(ways(group(TEAM_1), STUDENT)).isEmpty();
        assertThat(workspaceRoleOf(STUDENT)).isEmpty();
        assertThat(workspaceRoleOf(TA)).as("the others still apply").contains(WorkspaceRole.MEMBER);
        assertThat(workspaceRoleOf(ASSISTANT)).contains(WorkspaceRole.ADMIN);
        assertThat(workspaceRoleOf(owner)).contains(WorkspaceRole.OWNER);
    }

    @Test
    void shouldEndAnErasedPersonsMembershipAndAddEveryoneElseWhenAnIncompleteSyncOnlyAdds() {
        gitLab.members(COURSE, member(STUDENT, "student", 30), member(ASSISTANT, "assistant", 40));
        sync();
        long studentAccount = accountId(userId(STUDENT));
        long assistantAccount = accountId(userId(ASSISTANT));
        erase(STUDENT);
        disable(ASSISTANT);

        // The members of the connected group cannot be read, so the groups below it only add.
        gitLab.once(ownMembers(COURSE), NO_GROUP);
        gitLab.list(TEAM_1, TEAM_1_PATH, COURSE_ID);
        gitLab.members(
                TEAM_1_PATH,
                member(STUDENT, "student", 30),
                member(ASSISTANT, "assistant", 30),
                member(TUTOR, "tutor", 30));
        assertThat(sync().complete()).isFalse();

        assertThat(memberships.findByWorkspace_IdAndId_AccountId(workspace.getId(), studentAccount))
                .as("the erased person's membership ends")
                .hasValueSatisfying(member -> assertThat(member.getLeftAt()).isNotNull());
        assertThat(workspaceRoleOf(TUTOR)).as("everyone else is added").contains(WorkspaceRole.MEMBER);
        assertUnchangedAdmin(assistantAccount);
    }

    @Test
    void shouldKeepADisabledIdentitysMembershipUnchangedWhileTheGroupAppliesEveryoneElse() {
        gitLab.members(COURSE, member(STUDENT, "student", 30), member(ASSISTANT, "assistant", 40));
        sync();
        long assistantAccount = accountId(userId(ASSISTANT));
        disable(ASSISTANT);

        // GitLab lowers the assistant and lists a new member.
        gitLab.members(
                COURSE, member(STUDENT, "student", 30), member(ASSISTANT, "assistant", 30), member(TA, "ta", 30));
        assertThat(sync().rootWhole()).isTrue();

        assertUnchangedAdmin(assistantAccount);
        assertThat(workspaceRoleOf(TA)).contains(WorkspaceRole.MEMBER);
        assertThat(workspaceRoleOf(STUDENT)).contains(WorkspaceRole.MEMBER);
    }

    private void assertUnchangedAdmin(long account) {
        assertThat(memberships.findByWorkspace_IdAndId_AccountId(workspace.getId(), account))
                .as("a disabled identity keeps its membership unchanged")
                .hasValueSatisfying(member -> {
                    assertThat(member.getLeftAt()).isNull();
                    assertThat(member.getRole()).isEqualTo(WorkspaceRole.ADMIN);
                });
    }

    @Test
    void shouldEndAnErasedPersonsMembershipForAProviderDepartureWithoutCreatingAnAccount() {
        gitLab.members(COURSE, member(STUDENT, "student", 30));
        sync();
        long studentAccount = accountId(userId(STUDENT));
        erase(STUDENT);

        ProviderSyncs.grant(transactionTemplate, providerSyncLocks, providerMembers, workspace, userId(STUDENT), null);

        assertEnded(studentAccount);
        assertThat(identityRows(STUDENT)).as("no second account").isEqualTo(1L);
    }

    @Test
    void shouldEndTheMembershipOfAPersonWithADisconnectedLinkWhenTheProviderRemovesThem() {
        gitLab.members(COURSE, member(STUDENT, "student", 30));
        sync();
        long studentAccount = accountId(userId(STUDENT));
        disable(STUDENT);

        reportNoAccess(STUDENT, COURSE_ID);

        assertEnded(studentAccount);
        assertThat(identityRows(STUDENT)).as("no second account").isEqualTo(1L);

        // A role for the disconnected link changes nothing: the membership stays ended.
        ProviderSyncs.grant(
                transactionTemplate,
                providerSyncLocks,
                providerMembers,
                workspace,
                userId(STUDENT),
                ProviderMembers.Role.MEMBER);

        assertEnded(studentAccount);
    }

    @ParameterizedTest(name = "second link disconnected: {0}")
    @ValueSource(booleans = {false, true})
    void shouldKeepTheMembershipWhileAnotherLinkOfThePersonIsListedAndEndItWithTheLastOne(boolean secondDisconnected) {
        gitLab.members(COURSE, member(STUDENT, "student", 30), member(TA, "ta", 30));
        sync();
        long personAccount = accountId(userId(STUDENT));
        disable(STUDENT);
        // The person signs in with a second GitLab account, which the group also lists.
        giveLink(TA, personAccount);
        if (secondDisconnected) disable(TA);

        reportNoAccess(STUDENT, COURSE_ID);

        assertThat(memberships.findByWorkspace_IdAndId_AccountId(workspace.getId(), personAccount))
                .as("the second link is still listed")
                .hasValueSatisfying(member -> {
                    assertThat(member.getLeftAt()).isNull();
                    assertThat(member.getRole()).isEqualTo(WorkspaceRole.MEMBER);
                });

        reportNoAccess(TA, COURSE_ID);

        assertEnded(personAccount);
    }

    @Test
    void shouldEndTheMembershipWhenTheOnlyOtherListedLinkIsNoLongerAPerson() {
        gitLab.members(COURSE, member(STUDENT, "student", 30), member(TA, "ta", 30));
        sync();
        long personAccount = accountId(userId(TA));
        // The person's other GitLab account is disconnected, and GitLab now reports it as a bot. It stays listed.
        disable(STUDENT);
        giveLink(STUDENT, personAccount);
        assertThat(jdbc.update("UPDATE provider_user SET type='BOT' WHERE id=?", userId(STUDENT)))
                .isEqualTo(1);

        reportNoAccess(TA, COURSE_ID);

        assertEnded(personAccount);
    }

    private void giveLink(long nativeUserId, long account) {
        assertThat(jdbc.update(
                        "UPDATE identity SET account_id=? WHERE server_id=? AND provider_user_key=? AND"
                                + " provider_team_id=''",
                        account,
                        serverId,
                        Long.toString(nativeUserId)))
                .isEqualTo(1);
    }

    private void assertEnded(long account) {
        assertThat(memberships.findByWorkspace_IdAndId_AccountId(workspace.getId(), account))
                .hasValueSatisfying(member -> assertThat(member.getLeftAt()).isNotNull());
    }

    @Test
    void shouldCreateNoAccountForAProviderDepartureOfAPersonWithoutOne() {
        ProviderUser tutor = storeUser(TUTOR, "tutor");

        ProviderSyncs.grant(transactionTemplate, providerSyncLocks, providerMembers, workspace, tutor.getId(), null);

        assertThat(identityRows(TUTOR)).isZero();
        assertThat(accountId(tutor)).isEmpty();
    }

    @Test
    void shouldRemoveAnErasedMemberGitLabStillReportsAndStoreNoRow() {
        gitLab.list(TEAM_1, TEAM_1_PATH, COURSE_ID);
        gitLab.members(TEAM_1_PATH, member(STUDENT, "student", 30));
        gitLab.members(COURSE, member(STUDENT, "student", 30), member(ASSISTANT, "assistant", 40));
        sync();
        long studentAccount = accountId(userId(STUDENT));
        erase(STUDENT);

        // GitLab still reports the erased person's access to the group and to a subgroup.
        report(STUDENT, COURSE_ID, new ReportedGrant(MemberOrigin.DIRECT, "MAINTAINER", null, null));
        report(STUDENT, TEAM_1, new ReportedGrant(MemberOrigin.DIRECT, "DEVELOPER", null, null));

        assertThat(ways(course, STUDENT)).as("deleted, not stored").isEmpty();
        assertThat(ways(group(TEAM_1), STUDENT)).as("deleted, not stored").isEmpty();
        assertEnded(studentAccount);
        assertThat(ways(course, ASSISTANT)).containsExactly("DIRECT MAINTAINER");
        assertThat(workspaceRoleOf(ASSISTANT)).contains(WorkspaceRole.ADMIN);
    }

    @Test
    void shouldStoreNoRowForAnErasedPersonWhomNoTableEverHeldWhenAMemberEventNamesThem() {
        erase(LATE);

        report(LATE, COURSE_ID, new ReportedGrant(MemberOrigin.DIRECT, "DEVELOPER", null, null));

        assertThat(user(LATE)).isEmpty();
    }

    @Test
    void shouldKeepNoMemberThatTheDatabaseRefusedForAnErasure() {
        gitLab.members(COURSE, member(STUDENT, "student", 30), member(ASSISTANT, "assistant", 40));
        sync();
        var student = users.findById(userId(STUDENT)).orElseThrow();
        erase(STUDENT);
        jdbc.update("DELETE FROM gitlab.group_member WHERE user_id = ?", student.getId());
        storeMember(course, student, MemberOrigin.DIRECT, "MAINTAINER");
        assertThat(ways(course, STUDENT)).as("the database leaves the row out").isEmpty();

        // A sync whose check ran before the erasure committed reaches the refusal of the database.
        groupSync(checkingBeforeTheErasure("student"), workspaceMembers).sync(workspace.getId());

        assertThat(ways(course, STUDENT)).isEmpty();
        assertThat(ways(course, ASSISTANT)).containsExactly("DIRECT MAINTAINER");
    }

    /** The first check of this person ran before the erasure committed. Everything after it sees the erasure. */
    private GitLabUserService checkingBeforeTheErasure(String username) {
        GitLabUserService lookups = mock(GitLabUserService.class, AdditionalAnswers.delegatesTo(gitLabUserService));
        doReturn(false)
                .doAnswer(
                        invocation -> gitLabUserService.isErased(invocation.getArgument(0), invocation.getArgument(1)))
                .when(lookups)
                .isErased(argThat(lookup -> lookup != null && username.equals(lookup.username())), anyLong());
        return lookups;
    }

    @Test
    void shouldStopBeforeChangingWorkspaceMembersWhenTheJobIsLostAfterTheGroupCommits() {
        gitLab.members(COURSE, member(STUDENT, "student", 30));
        long id = workspace.getId();
        var connection = activeConnection();
        var request = new SyncJobRequest(
                id,
                connection.getId(),
                IntegrationKind.GITLAB,
                SyncJobType.RECONCILIATION,
                SyncJobTrigger.MANUAL,
                null);
        var handoff = mock(GroupWorkspaceMembers.class);
        doAnswer(call -> {
                    assertThat(ways(course, STUDENT)).containsExactly("DIRECT DEVELOPER");
                    assertThat(jdbc.update(
                                    "UPDATE sync_job SET held_by = ? WHERE workspace_id = ? AND connection_id = ? AND"
                                            + " status = 'RUNNING'",
                                    UUID.randomUUID(),
                                    id,
                                    connection.getId()))
                            .isOne();
                    workspaceMembers.synced(call.getArgument(0), call.getArgument(1), call.getArgument(2));
                    return null;
                })
                .when(handoff)
                .synced(any(), any(), anyBoolean());
        var sync = groupSync(gitLabUserService, handoff);
        var stopped = new AtomicBoolean();
        new StoredSyncJob(
                        beanFactory.getBean(SyncRequests.class),
                        beanFactory.getBean(SyncJobService.class),
                        transactionTemplate)
                .run(request, handle -> {
                    assertThatThrownBy(() -> sync.sync(id)).isInstanceOf(SyncRunLostException.class);
                    stopped.set(true);
                });

        assertThat(stopped).isTrue();
        assertThat(ways(course, STUDENT)).containsExactly("DIRECT DEVELOPER");
        assertThat(workspaceRoleOf(STUDENT)).isEmpty();
    }

    @Test
    void shouldStoreOnlyTheMembersThatTheNewTokenReadsWhenItIsReplacedDuringTheRead() {
        gitLab.list(TEAM_1, TEAM_1_PATH, COURSE_ID);
        gitLab.members(TEAM_1_PATH, member(ASSISTANT, "assistant", 40));
        gitLab.once(ownMembers(TEAM_1_PATH), groupPage(TEAM_1, false, member(STUDENT, "student", 30)));
        gitLab.whileAnswering(ownMembers(TEAM_1_PATH), this::replaceToken);

        var result = sync();

        assertThat(result.groups()).isEqualTo(2);
        assertThat(result.complete()).isTrue();
        assertThat(ways(group(TEAM_1), ASSISTANT)).containsExactly("DIRECT MAINTAINER");
        assertThat(user(STUDENT)).isEmpty();
    }

    /** The connection stays active and keeps its row; only its credential is another one. */
    private void replaceToken() {
        Connection connection = activeConnection();
        connection.setCredentials(new BearerToken("replaced", null), credentials);
        connections.saveAndFlush(connection);
    }

    @Test
    void shouldRevokeASubgroupOnlyTutorAtOnceWhenGitLabReportsTheirLastGroupGone() {
        gitLab.list(TEAM_1, TEAM_1_PATH, COURSE_ID);
        gitLab.list(TEAM_2, TEAM_2_PATH, COURSE_ID);
        gitLab.members(TEAM_1_PATH, member(TUTOR, "tutor", 40));
        gitLab.members(TEAM_2_PATH, member(TUTOR, "tutor", 40));
        gitLab.members(COURSE, member(STUDENT, "student", 30));
        sync();

        reportNoAccess(TUTOR, TEAM_1);
        assertThat(workspaceRoleOf(TUTOR)).as("team-2 still lists them").contains(WorkspaceRole.MEMBER);

        reportNoAccess(TUTOR, TEAM_2);
        assertThat(workspaceRoleOf(TUTOR)).isEmpty();
        assertThat(workspaceRoleOf(STUDENT)).contains(WorkspaceRole.MEMBER);
        assertThat(workspaceRoleOf(owner)).contains(WorkspaceRole.OWNER);
    }

    @Test
    void shouldEnrollNobodyFromAGroupInAWorkspaceThatFollowsOnlySelectedProjects() {
        selectProjectsOnly();
        gitLab.list(TEAM_1, TEAM_1_PATH, COURSE_ID);
        gitLab.members(TEAM_1_PATH, member(TUTOR, "tutor", 40));
        gitLab.members(COURSE, member(ASSISTANT, "assistant", 40));

        assertThat(sync().complete()).isTrue();
        report(STUDENT, COURSE_ID, new ReportedGrant(MemberOrigin.DIRECT, "DEVELOPER", null, null));

        assertThat(ways(course, ASSISTANT)).as("the group is still stored").containsExactly("DIRECT MAINTAINER");
        assertThat(ways(course, STUDENT)).containsExactly("DIRECT DEVELOPER");
        assertThat(ways(group(TEAM_1), TUTOR)).containsExactly("DIRECT MAINTAINER");
        for (long person : List.of(ASSISTANT, STUDENT, TUTOR)) {
            assertThat(workspaceRoleOf(person))
                    .as("a group alone selects no project")
                    .isEmpty();
        }
        assertThat(workspaceRoleOf(owner)).contains(WorkspaceRole.OWNER);
    }

    @Test
    void shouldEnrollSelectedProjectAndSubgroupGranteesAndKeepAdminOnlyFromTheConnectedGroup() {
        selectProjectsOnly();
        String project = TEAM_1_PATH + "/p";
        String nested = COURSE + "/a/b/q";
        connect(project, 7101L);
        connect(nested, 7102L);
        gitLab.members(COURSE, member(ASSISTANT, "assistant", 40), member(ANCESTOR, "ancestor", 50));
        sync();
        long ancestorAccount = ensureAccount(users.findById(userId(ANCESTOR)).orElseThrow());
        var otherId = new AtomicLong();
        asAnotherCaller(() -> {
            Workspace other = WorkspaceTestFixtures.persistGitLabWorkspace(
                    workspaces, connections, WorkspaceTestFixtures.gitLabPatWorkspace("course/other"), GITLAB_URL);
            WorkspaceTestFixtures.insertSettings(jdbc, other.getId());
            membershipService.createMembership(other, ancestorAccount, WorkspaceRole.MEMBER);
            otherId.set(other.getId());
        });

        gitLab.once(
                "GetProjectMembers " + project,
                projectPage(7101L, false, member(STUDENT, "student", 30), member(GUEST, "guest", 10)));
        gitLab.once("GetProjectMembers " + nested, projectPage(7102L, false));
        gitLab.once(
                "GetGroupMembers " + COURSE + "/a",
                above(7102L, groupPage(601L, false, member(ASSISTANT, "assistant", 30))));
        gitLab.once(
                "GetGroupMembers " + COURSE + "/a/b",
                above(7102L, groupPage(602L, false, member(TA, "ta", 30), PENDING_INVITATION)));
        gitLab.once(
                "GetGroupMembers " + TEAM_1_PATH, above(7101L, groupPage(TEAM_1, false, member(TUTOR, "tutor", 40))));

        assertThat(projection.project(workspace.getId())).isEqualTo(Outcome.APPLIED);

        for (String selected : List.of(project, nested)) {
            assertThat(gitLab.relationsAsked.get("GetProjectMembers " + selected))
                    .as("the project's own grants, not what it inherits")
                    .isEqualTo(List.of("DIRECT", "INVITED_GROUPS"));
        }
        for (String subgroup : List.of(COURSE + "/a", COURSE + "/a/b", TEAM_1_PATH)) {
            assertThat(gitLab.relationsAsked.get("GetGroupMembers " + subgroup))
                    .isEqualTo(GitLabGroupMemberResponse.OWN_RELATIONS);
        }
        assertThat(gitLab.relationsAsked)
                .as("the projection never asks for the connected group")
                .doesNotContainKey("GetGroupMembers " + COURSE);
        assertThat(workspaceRoleOf(STUDENT)).contains(WorkspaceRole.MEMBER);
        assertThat(workspaceRoleOf(TA)).contains(WorkspaceRole.MEMBER);
        assertThat(workspaceRoleOf(TUTOR))
                .as("a subgroup maintainer administers no workspace")
                .contains(WorkspaceRole.MEMBER);
        assertThat(workspaceRoleOf(ASSISTANT))
                .as("an admin of the connected group keeps admin while a subgroup grants them access")
                .contains(WorkspaceRole.ADMIN);
        assertThat(workspaceRoleOf(ANCESTOR))
                .as("a group alone selects no project")
                .isEmpty();
        assertThat(user(GUEST)).as("a guest reads no code").isEmpty();
        assertThat(workspaceRoleOf(owner)).contains(WorkspaceRole.OWNER);
        assertThat(memberships
                        .findByWorkspace_IdAndId_AccountId(otherId.get(), ancestorAccount)
                        .map(member -> member.getLeftAt() == null))
                .as("another workspace's members")
                .contains(true);
    }

    /** A first-time member erased between the two checks has no row to store; everyone else is still applied. */
    @Test
    void shouldApplyEveryoneElseWhenAFirstTimeMemberIsErasedBetweenTheChecks() {
        selectProjectsOnly();
        String project = COURSE + "/p";
        connect(project, 7101L);
        gitLab.once(
                "GetProjectMembers " + project,
                projectPage(7101L, false, member(STUDENT, "student", 30), member(LATE, "late", 30)));
        erase(LATE);

        assertThat(projection(checkingBeforeTheErasure("late")).project(workspace.getId()))
                .as("the list stays complete without the erased member")
                .isEqualTo(Outcome.APPLIED);
        assertThat(workspaceRoleOf(STUDENT)).contains(WorkspaceRole.MEMBER);
        assertThat(user(LATE)).isEmpty();
    }

    @Test
    void shouldChangeNobodyWhenASelectedListIsIncomplete() {
        selectProjectsOnly();
        String project = TEAM_1_PATH + "/p";
        String ofProject = "GetProjectMembers " + project;
        String ofGroup = "GetGroupMembers " + TEAM_1_PATH;
        connect(project, 7101L);
        gitLab.once(ofProject, projectPage(7101L, false, member(STUDENT, "student", 30)));
        gitLab.once(ofGroup, above(7101L, groupPage(TEAM_1, false)));
        assertThat(projection.project(workspace.getId())).isEqualTo(Outcome.APPLIED);

        // A later project page GitLab could not give.
        gitLab.once(ofProject, projectPage(7101L, true), "{\"data\":{\"project\":null}}");
        assertThat(projection.project(workspace.getId())).isEqualTo(Outcome.UNKNOWN);

        // A subgroup GitLab no longer lists. Another group has its path now, so GitLab has another or no project there.
        for (String answer : List.of(NO_GROUP, above(7999L, groupPage(TEAM_1, false)), groupPage(TEAM_1, false))) {
            gitLab.once(ofProject, projectPage(7101L, false));
            gitLab.once(ofGroup, answer);
            assertThat(projection.project(workspace.getId())).isEqualTo(Outcome.UNKNOWN);
        }

        // An entry that does not say who the member is.
        gitLab.once(
                ofProject,
                projectPage(7101L, false, "{\"user\":{\"id\":\"gid://gitlab/User/9\"},\"accessLevel\":null}"));
        assertThat(projection.project(workspace.getId())).isEqualTo(Outcome.UNKNOWN);

        assertThat(workspaceRoleOf(STUDENT)).contains(WorkspaceRole.MEMBER);
        assertThat(workspaceRoleOf(owner)).contains(WorkspaceRole.OWNER);
    }

    @Test
    void shouldChangeNobodyWhenGitLabAnswersForAnotherOrNoProject() {
        selectProjectsOnly();
        String project = COURSE + "/p";
        connect(project, 7101L);
        String another = projectPage(7999L, false, member(STUDENT, "student", 30));

        for (String answer : List.of(another, another.replace("\"id\":\"gid://gitlab/Project/7999\",", ""))) {
            gitLab.once("GetProjectMembers " + project, answer);
            assertThat(projection.project(workspace.getId())).isEqualTo(Outcome.UNKNOWN);
        }

        assertThat(workspaceRoleOf(STUDENT)).isEmpty();
    }

    @Test
    void shouldLeaveOnlyTheOwnerWithoutAskingGitLabWhenNoProjectIsSelected() {
        gitLab.members(COURSE, member(STUDENT, "student", 30));
        sync();
        assertThat(workspaceRoleOf(STUDENT)).contains(WorkspaceRole.MEMBER);
        selectProjectsOnly();
        gitLab.relationsAsked.clear();

        assertThat(projection.project(workspace.getId())).isEqualTo(Outcome.APPLIED);

        assertThat(gitLab.relationsAsked)
                .as("nothing is selected, so nothing is asked")
                .isEmpty();
        assertThat(workspaceRoleOf(STUDENT)).isEmpty();
        assertThat(ways(course, STUDENT)).containsExactly("DIRECT DEVELOPER");
        assertThat(workspaceRoleOf(owner)).contains(WorkspaceRole.OWNER);
    }

    @Test
    void shouldDiscardAReadWhenTheSelectionOrConnectionChangesWhileGitLabIsAsked() {
        selectProjectsOnly();
        String project = COURSE + "/p";
        String key = "GetProjectMembers " + project;
        String listed = projectPage(7101L, false, member(STUDENT, "student", 30));
        var stopped = connect(project, 7101L);

        gitLab.whileAnswering(key, () -> disconnect(stopped));
        gitLab.once(key, listed);
        assertThat(projection.project(workspace.getId())).as("Stop").isEqualTo(Outcome.STALE);

        var readded = connect(project, 7101L);
        gitLab.whileAnswering(key, () -> {
            disconnect(readded);
            connect(project, 7101L);
        });
        gitLab.once(key, listed);
        assertThat(projection.project(workspace.getId()))
                .as("Stop and Add again")
                .isEqualTo(Outcome.STALE);

        gitLab.whileAnswering(key, () -> {
            Connection connection = activeConnection();
            connection.setDisplayName("renamed");
            connections.save(connection);
        });
        gitLab.once(key, listed);
        assertThat(projection.project(workspace.getId()))
                .as("a connection change")
                .isEqualTo(Outcome.STALE);
        assertThat(workspaceRoleOf(STUDENT)).isEmpty();

        gitLab.once(key, listed);
        assertThat(projection.project(workspace.getId())).isEqualTo(Outcome.APPLIED);
        assertThat(workspaceRoleOf(STUDENT)).contains(WorkspaceRole.MEMBER);

        gitLab.whileAnswering(key, () -> WorkspaceTestFixtures.selectRepositories(workspace, RepositorySelection.ALL));
        gitLab.once(key, projectPage(7101L, false));
        assertThat(projection.project(workspace.getId()))
                .as("a selection change")
                .isEqualTo(Outcome.STALE);
        assertThat(workspaceRoleOf(STUDENT))
                .as("a discarded read removes nobody")
                .contains(WorkspaceRole.MEMBER);
    }

    @Test
    void shouldReturnToTheGroupOnceTheWorkspaceFollowsEveryProjectAgain() {
        selectProjectsOnly();
        gitLab.members(COURSE, member(STUDENT, "student", 30));
        sync();
        assertThat(workspaceRoleOf(STUDENT)).isEmpty();

        WorkspaceTestFixtures.selectRepositories(workspace, RepositorySelection.ALL);
        assertThat(projection.project(workspace.getId())).isEqualTo(Outcome.NOT_SELECTED);
        sync();

        assertThat(workspaceRoleOf(STUDENT)).contains(WorkspaceRole.MEMBER);
    }

    @Test
    void shouldNotEnrollFromASyncThatReadTheWorkspaceBeforeItSelectedItsProjects() throws Exception {
        ProviderUser student = storeUser(STUDENT, "student");
        storeMember(course, student, MemberOrigin.DIRECT, "DEVELOPER");
        long workspaceId = workspace.getId();

        // The selection change holds the connection's lifecycle lock and the workspace row, uncommitted, while a sync
        // that started from the committed ALL state runs into it.
        syncWhileHeld(() -> selectionService.updateGitLabRepositorySelection(
                WorkspaceContext.fromWorkspace(workspace, Set.of(WorkspaceRole.ADMIN), null),
                WorkspaceTestFixtures.sourceId(workspaceId),
                RepositorySelection.SELECTED));

        assertThat(WorkspaceTestFixtures.selectionOf(workspaceId)).isEqualTo(RepositorySelection.SELECTED);
        assertThat(workspaceRoleOf(student))
                .as("a read before the selection committed grants nothing after it")
                .isEmpty();
        assertThat(workspaceRoleOf(owner)).contains(WorkspaceRole.OWNER);
    }

    /** Applies the stored members of the course while another transaction holds {@code change} uncommitted. */
    private void syncWhileHeld(Runnable change) throws Exception {
        var release = new CountDownLatch(1);
        var holder = new CompletableFuture<Integer>();
        try (var threads = Executors.newFixedThreadPool(2)) {
            var changing = threads.submit(OrganizationJobs.capture(() -> {
                try {
                    transactionTemplate.executeWithoutResult(status -> {
                        change.run();
                        holder.complete(backend());
                        awaitRelease(release);
                    });
                } catch (RuntimeException | AssertionError error) {
                    holder.completeExceptionally(error);
                    throw error;
                }
            }));
            try {
                int holderPid = holder.get(20, SECONDS);
                var contender = new CompletableFuture<Integer>();
                var syncing = threads.submit(
                        OrganizationJobs.capture(() -> transactionTemplate.executeWithoutResult(status -> {
                            contender.complete(backend());
                            workspaceMembers.synced(currentGrant(), course, true);
                        })));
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
                changing.get(20, SECONDS);
                syncing.get(20, SECONDS);
            } finally {
                release.countDown();
            }
        }
    }

    private int backend() {
        return Objects.requireNonNull(jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class));
    }

    private enum ProviderWriter {
        GROUP,
        SELECTED,
        WEBHOOK,
        SELECTION
    }

    @ParameterizedTest
    @EnumSource(ProviderWriter.class)
    void shouldLockTheWorkspaceBeforeWaitingForTheConnectionToChangeProviderAccess(ProviderWriter writer)
            throws Exception {
        ProviderUser student = storeUser(STUDENT, "student");
        long accountId = ensureAccount(student);
        membershipService.createMembership(workspace, accountId, WorkspaceRole.MEMBER);
        storeMember(course, student, MemberOrigin.DIRECT, "MAINTAINER");
        if (writer == ProviderWriter.SELECTED) {
            selectProjectsOnly();
            String project = COURSE + "/p";
            connect(project, 7101L);
            gitLab.once("GetProjectMembers " + project, projectPage(7101L, false, member(STUDENT, "student", 30)));
        }
        long workspaceId = workspace.getId();
        var connection = activeConnection();
        long connectionId = Objects.requireNonNull(connection.getId());
        var reference = GitLabProofFixture.reference(
                proofs, GITLAB_URL, workspaceId, connectionId, COURSE_ID, connection.getLifecycleGeneration());
        var release = new CountDownLatch(1);
        var holder = new CompletableFuture<Integer>();
        try (var threads = Executors.newFixedThreadPool(3)) {
            var holdingConnection =
                    threads.submit(OrganizationJobs.capture(() -> transactionTemplate.executeWithoutResult(status -> {
                        // Hold only the connection to observe which lock a provider writer takes before waiting for it.
                        connections.acquireLifecycleLock(connectionId, workspaceId);
                        holder.complete(backend());
                        awaitRelease(release);
                    })));
            try {
                int holderPid = holder.get(20, SECONDS);
                var syncing = threads.submit(OrganizationJobs.capture(() -> {
                    switch (writer) {
                        case SELECTED ->
                            assertThat(projection.project(workspaceId)).isEqualTo(Outcome.APPLIED);
                        case SELECTION ->
                            selectionService.updateGitLabRepositorySelection(
                                    WorkspaceContext.fromWorkspace(workspace, Set.of(WorkspaceRole.ADMIN), null),
                                    connectionId,
                                    RepositorySelection.SELECTED);
                        case WEBHOOK ->
                            deliver(
                                    new GitLabEventPreparation.AdmittedRoute(
                                            connectionId, workspaceId, serverId, COURSE_ID, COURSE, reference),
                                    STUDENT,
                                    new GitLabEventPreparation.ReportedMembership(
                                            COURSE_ID,
                                            List.of(new ReportedGrant(MemberOrigin.DIRECT, "MAINTAINER", null, null))),
                                    () -> handle(
                                            memberHandler,
                                            memberEvent(GitLabMemberEventDTO.EVENT_USER_UPDATE, "MAINTAINER")));
                        case GROUP -> workspaceMembers.synced(currentGrant(), course, true);
                    }
                }));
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
                var assigning = threads.submit(OrganizationJobs.capture(() -> WorkspaceRequest.run(
                        acting,
                        workspace,
                        WorkspaceRole.OWNER,
                        () -> transactionTemplate.executeWithoutResult(status -> {
                            manualBackend.complete(backend());
                            membershipService.assignRole(workspaceId, accountId, WorkspaceRole.MEMBER);
                        }))));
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
        var roleChanges = WorkspaceTestFixtures.readInWorkspace(
                jdbc,
                workspaceId,
                bound -> bound.queryForObject("""
                        SELECT count(*) FROM config_audit_event
                        WHERE workspace_id = ? AND entity_type = 'WORKSPACE_ROLE' AND entity_id = ?
                          AND action = 'UPDATED' AND changed_keys @> ARRAY['role']
                        """, Integer.class, workspaceId, Long.toString(accountId)));
        assertThat(roleChanges).isEqualTo(writer == ProviderWriter.SELECTION ? 0 : 2);
    }

    @Test
    void shouldRequireTheReadingGrantAndTheDesignatedSourceBeforeChangingTheMembers() {
        ProviderUser student = storeUser(STUDENT, "student");
        storeMember(course, student, MemberOrigin.DIRECT, "DEVELOPER");
        long id = workspace.getId();
        var original = currentGrant();
        jdbc.update(
                "UPDATE connection SET credentials_generation=credentials_generation+1 WHERE workspace_id=? AND id=?",
                id,
                original.connectionId());
        workspaceMembers.synced(original, course, true);
        assertThat(workspaceRoleOf(student)).isEmpty();

        var foreign = fixtureSql.anotherCaller(() -> {
            var other = WorkspaceTestFixtures.persistGitLabWorkspace(
                    workspaces,
                    connections,
                    WorkspaceTestFixtures.gitLabPatWorkspace("other-course"),
                    "https://other.example.test");
            return OrganizationJobs.workspace(other.getId())
                    .call(() -> sources.findActive(other.getId(), IntegrationKind.GITLAB)
                            .orElseThrow()
                            .fencingToken());
        });
        workspaceMembers.synced(foreign, course, true);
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
        workspaceMembers.synced(current, course, true);
        assertThat(workspaceRoleOf(student)).contains(WorkspaceRole.MEMBER);
        assertThat(workspaceRoleOf(owner)).contains(WorkspaceRole.OWNER);
    }

    private void followOnly(ConnectionFencingToken source, long workspaceId) {
        WorkspaceTestFixtures.designate(workspaceId, source.connectionId());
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
    void shouldNotEnrollFromTheOldGroupOnceTheWorkspaceIsRelinkedWhileItWaits() throws Exception {
        ProviderUser student = storeUser(STUDENT, "student");
        storeMember(course, student, MemberOrigin.DIRECT, "DEVELOPER");
        long replacementNativeId = COURSE_ID + 100;
        storeGroup(replacementNativeId, COURSE + "-next", null);
        long workspaceId = workspace.getId();

        // The relink holds the connection's lifecycle lock, uncommitted: the old group moves aside, the new group
        // takes its path, and the workspace and its connection now name the new group. A sync of the old group that
        // started from the committed state runs into it.
        syncWhileHeld(() -> {
            storeGroup(COURSE_ID, COURSE + "-retired", null);
            storeGroup(replacementNativeId, COURSE, null);
            Workspace relinked = workspaces.findById(workspaceId).orElseThrow();
            var old = activeConnection();
            connections.acquireLifecycleLock(old.getId(), workspaceId);
            ConnectionFixtures.reachState(old, ConnectionState.DISCONNECTED);
            connections.saveAndFlush(old);
            roots.unlinkOrganization(workspaceId);
            WorkspaceTestFixtures.connectGitLab(connections, relinked, GITLAB_URL, replacementNativeId);
            workspaces.saveAndFlush(relinked);
            // Each connection has its own rows, so the new one stores the group that it reads.
            bindServer(relinked, serverId);
            storeGroup(replacementNativeId, COURSE, null);
            groupLinks.link(workspaceId);
        });
        var replacement = group(replacementNativeId);

        assertThat(workspaces.findById(workspaceId).map(WorkspaceTestFixtures::groupOf))
                .contains(replacement.getId());
        assertThat(workspaceRoleOf(student))
                .as("the old group grants nothing once the workspace reads another group")
                .isEmpty();
        assertThat(ways(course, STUDENT)).as("the old group stays").containsExactly("DIRECT DEVELOPER");
        assertThat(workspaceRoleOf(owner)).contains(WorkspaceRole.OWNER);

        storeMember(replacement, student, MemberOrigin.DIRECT, "DEVELOPER");
        workspaceMembers.synced(currentGrant(), group(replacementNativeId), true);

        assertThat(workspaceRoleOf(student)).contains(WorkspaceRole.MEMBER);
    }

    private static void awaitRelease(CountDownLatch release) {
        try {
            if (!release.await(20, SECONDS)) {
                throw new IllegalStateException("The transaction was not released");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("The transaction was interrupted", e);
        }
    }

    private GroupSync.Result sync() {
        return groupSync.sync(workspace.getId());
    }

    private GroupSync groupSync(GitLabUserService userService, GroupWorkspaceMembers members) {
        return new GroupSync(
                new GitLabListReader(clients, responseHandler, gitLabProperties),
                clients,
                responseHandler,
                gitLabProperties,
                userService,
                groups,
                members,
                sources,
                repositorySources,
                sourceWrites);
    }

    private GitLabSelectedMembershipProjection projection(GitLabUserService userService) {
        return new GitLabSelectedMembershipProjection(
                groupMembers,
                projectMemberSync,
                groupReads,
                userService,
                sourceLocks,
                providerSyncLocks,
                transactionTemplate,
                snapshots);
    }

    private static GitLabMemberEventDTO memberEvent(String name, @Nullable String access) {
        return new GitLabMemberEventDTO(
                name, "intro", COURSE, COURSE_ID, "student", "student", null, STUDENT, access, null, null, null, null);
    }

    /** What GitLab reports for one person in one group, on a delivery that was admitted. */
    private void report(long nativeUserId, long groupId, ReportedGrant... grants) {
        var route = new GitLabEventPreparation.AdmittedRoute(
                0L, workspace.getId(), serverId, COURSE_ID, COURSE, new Event.Connection() {});
        var reported = new GitLabEventPreparation.ReportedMembership(groupId, List.of(grants));
        deliver(
                route,
                nativeUserId,
                reported,
                () -> memberHandler.applyReportedMembership(currentGrant(), nativeUserId, route, reported));
    }

    private void reportNoAccess(long nativeUserId, long groupId) {
        report(nativeUserId, groupId);
    }

    private void deliver(
            GitLabEventPreparation.AdmittedRoute route,
            long nativeUserId,
            GitLabEventPreparation.ReportedMembership reported,
            Runnable handling) {
        String username = user(nativeUserId).map(ProviderUser::getLogin).orElse("person-" + nativeUserId);
        var profile = new GitLabUserLookup(
                "gid://gitlab/User/" + nativeUserId, username, username, null, GITLAB_URL + "/" + username, null, null);
        GitLabRouteTestFixtures.handleMembership(
                route,
                projectAdmission.captureConnection(workspace.getId(), serverId).orElseThrow(),
                Map.of(nativeUserId, profile),
                reported,
                () -> transactionTemplate.executeWithoutResult(status -> handling.run()));
    }

    /** The permanent control an admitted erasure installs, without the erasure's own steps. */
    private void erase(long nativeUserId) {
        databaseTestUtils.erase(serverId, Long.toString(nativeUserId), null);
    }

    /** The person's identity link is disabled; their account and its memberships stay. */
    private void disable(long nativeUserId) {
        assertThat(jdbc.update(
                        "UPDATE identity SET disabled_at=now() WHERE server_id=? AND provider_user_key=? AND"
                                + " provider_team_id=''",
                        serverId,
                        Long.toString(nativeUserId)))
                .isEqualTo(1);
    }

    private long identityRows(long nativeUserId) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT count(*) FROM identity WHERE server_id=? AND provider_user_key=? AND provider_team_id=''",
                Long.class,
                serverId,
                Long.toString(nativeUserId)));
    }

    private RepositoryMonitor connect(String path, long nativeId) {
        return Objects.requireNonNull(transactionTemplate.execute(status -> connectedProjects
                .add(workspace.getId(), WorkspaceTestFixtures.sourceId(workspace.getId()), path, nativeId)
                .orElseThrow()));
    }

    private void disconnect(RepositoryMonitor monitor) {
        transactionTemplate.executeWithoutResult(status -> connectedProjects.remove(workspace.getId(), monitor.id()));
    }

    /** The workspace follows only the projects it connects, as an admin stores it. */
    private void selectProjectsOnly() {
        WorkspaceTestFixtures.selectRepositories(workspace, RepositorySelection.SELECTED);
    }

    private void bindServer(Workspace target, long id) {
        var connection = connections
                .findByIdAndWorkspaceId(WorkspaceTestFixtures.connectionOf(target), target.getId())
                .orElseThrow();
        ConnectionFixtures.bindServer(connection, id);
        connections.saveAndFlush(connection);
    }

    private long provider(String serverUrl) {
        return Objects.requireNonNull(providers
                .findByTypeAndServerUrl(IdentityProviderType.GITLAB, serverUrl)
                .orElseGet(() -> providers.saveAndFlush(new IdentityProvider(IdentityProviderType.GITLAB, serverUrl)))
                .getId());
    }

    private static Groups.Seen seen(long nativeId, String path, @Nullable Long parentNativeId, String name) {
        return new Groups.Seen(
                nativeId, parentNativeId, path, name, null, GITLAB_URL + "/" + path, null, "private", null);
    }

    private Group storeGroup(long nativeId, String path, @Nullable Long parentNativeId) {
        return groups.store(
                WorkspaceTestFixtures.sourceId(workspace.getId()),
                serverId,
                seen(nativeId, path, parentNativeId, path));
    }

    private Group group(long nativeId) {
        return groups.find(WorkspaceTestFixtures.sourceId(workspace.getId()), serverId, nativeId)
                .orElseThrow();
    }

    private @Nullable Long parentOf(Group group) {
        return jdbc.queryForObject(
                "SELECT parent_group_id FROM gitlab.\"group\" WHERE id = ?", Long.class, group.getId());
    }

    private Project storeProject(long nativeId, String path, @Nullable Group holder) {
        var project = new Project();
        project.setNativeId(nativeId);
        project.setServerId(serverId);
        project.setGroup(holder);
        project.setName(path.substring(path.lastIndexOf('/') + 1));
        project.setPathWithNamespace(path);
        project.setWebUrl(GITLAB_URL + "/" + path);
        project.setDefaultBranch("main");
        return projects.saveAndFlush(project);
    }

    private ProviderUser storeUser(long nativeId, String login) {
        return users.save(TestUserFactory.createUser(
                nativeId, login, providers.findById(serverId).orElseThrow()));
    }

    private void storeMember(Group group, ProviderUser user, MemberOrigin origin, String level) {
        transactionTemplate.executeWithoutResult(
                status -> groupMembers.store(group.getId(), user.getId(), origin.name(), level, null, null));
    }

    private void storeMember(Project project, ProviderUser user, MemberOrigin origin, String level) {
        transactionTemplate.executeWithoutResult(
                status -> projectMembers.store(project.getId(), user.getId(), origin.name(), level, null, null));
    }

    /** Each stored way of the person into the group, with GitLab's word for the level. */
    private List<String> ways(Group group, long nativeUserId) {
        return ways("gitlab.group_member WHERE group_id", group.getId(), nativeUserId);
    }

    private List<String> ways(Project project, long nativeUserId) {
        return ways("gitlab.project_member WHERE project_id", project.getId(), nativeUserId);
    }

    private List<String> ways(String holder, long holderId, long nativeUserId) {
        return jdbc.query(
                "SELECT origin || ' ' || access_level FROM " + holder + " = ? AND user_id ="
                        + " (SELECT id FROM provider_user WHERE server_id = ? AND native_number = ?) ORDER BY 1",
                (row, number) -> row.getString(1),
                holderId,
                serverId,
                nativeUserId);
    }

    private Set<Long> eligibleAccounts() {
        return reviewSelection.eligibleAccountIds(workspace.getId());
    }

    private Connection activeConnection() {
        return connections.findActive(workspace.getId(), IntegrationKind.GITLAB).orElseThrow();
    }

    private ConnectionFencingToken currentGrant() {
        return sources.findActive(workspace.getId(), IntegrationKind.GITLAB)
                .orElseThrow()
                .fencingToken();
    }

    private void hide(long nativeUserId) {
        Membership member = membership(nativeUserId);
        member.setHidden(true);
        memberships.save(member);
    }

    private Membership membership(long nativeUserId) {
        return memberships
                .findByWorkspace_IdAndId_AccountId(workspace.getId(), accountId(userId(nativeUserId)))
                .orElseThrow();
    }

    private Optional<WorkspaceRole> workspaceRoleOf(Workspace target, long nativeId) {
        return user(nativeId)
                .flatMap(this::accountId)
                .flatMap(id -> memberships.findByWorkspace_IdAndId_AccountId(target.getId(), id))
                .filter(member -> member.getLeftAt() == null)
                .map(Membership::getRole);
    }

    private Optional<WorkspaceRole> workspaceRoleOf(long nativeId) {
        return user(nativeId).flatMap(user -> workspaceRoleOf(user));
    }

    private Optional<WorkspaceRole> workspaceRoleOf(ProviderUser user) {
        return accountId(user)
                .flatMap(id -> memberships.findByWorkspace_IdAndId_AccountId(workspace.getId(), id))
                .filter(member -> member.getLeftAt() == null)
                .map(Membership::getRole);
    }

    private Optional<ProviderUser> user(long nativeId) {
        return users.findByNativeIdAndServerId(nativeId, serverId);
    }

    private Long userId(long nativeId) {
        return user(nativeId).orElseThrow().getId();
    }

    private long ensureAccount(ProviderUser user) {
        return people.ensureHuman(
                        new PersonIdentity(user.getServerId(), Long.toString(user.getNativeId()), null),
                        user.getLogin())
                .requireAccountId();
    }

    private long accountId(long storedUserId) {
        return accountId(users.findById(storedUserId).orElseThrow()).orElseThrow();
    }

    private Optional<Long> accountId(ProviderUser user) {
        return accountIdentities.resolveAccountId(user.getServerId(), Long.toString(user.getNativeId()), null);
    }

    /** The people whom the preview of a connection to the group names. */
    private Set<Long> listed(long provider, Group group) {
        return rosters.stream()
                .flatMap(tool -> tool.people(group.getConnectionId(), provider, group.getNativeId()).stream())
                .collect(Collectors.toSet());
    }
}
