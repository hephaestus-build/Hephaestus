package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.workspace;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.SoftAssertions.assertSoftly;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.access.scm.ScmItemSourceAccess;
import de.tum.cit.aet.hephaestus.context.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionLifecycle;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionProblemType;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionSettings;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.context.connections.connection.ReplaceToken;
import de.tum.cit.aet.hephaestus.context.connections.connection.encryption.CredentialBundleConverter;
import de.tum.cit.aet.hephaestus.context.connections.contract.Event;
import de.tum.cit.aet.hephaestus.context.connections.contract.EventHandler.Answer;
import de.tum.cit.aet.hephaestus.context.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.context.connections.contract.RepositorySelection;
import de.tum.cit.aet.hephaestus.context.connections.contract.RepositorySources;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionConfig;
import de.tum.cit.aet.hephaestus.context.connections.integrations.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.context.connections.integrations.SyncExecutionHandle;
import de.tum.cit.aet.hephaestus.context.entities.actors.scm.ProviderUser;
import de.tum.cit.aet.hephaestus.context.entities.items.ItemIndexService;
import de.tum.cit.aet.hephaestus.context.entities.items.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.context.entities.items.item.ItemRepository;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.common.FragmentMergingDocumentSource;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmWorkItemIndex;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.workspace.ScmWorkspaceContentEraser;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.workspace.WorkspaceRepositoryMonitorService;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryScopeProvider;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SyncContextProvider;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SyncResult;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.WorkspaceSyncStates;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.GitLabCalls;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.client.GitLabCallsFixture;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.client.GitLabClient;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.connection.GitLabConfig;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.connection.GitLabInstanceProperties;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabGraphQlClientProvider;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.graphql.GitLabProjectResponse;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.issue.GitLabIssue;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.issue.GitLabIssueRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.issue.GitLabIssueSyncService;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.issuedependency.GitLabIssueDependencySyncService;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.label.GitLabLabel;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.label.GitLabLabelRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.label.GitLabLabelSyncService;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.mergerequest.MergeRequestRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.milestone.GitLabMilestone;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.milestone.GitLabMilestoneRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.milestone.GitLabMilestoneSyncService;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.monitoring.GitLabStoppedProjectService;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.ConnectedProject;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.ConnectedProjectFixtures;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.ConnectedProjectRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.Project;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.ProjectRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.repository.GitLabProjectSyncService;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.sync.jobs.GitLabDeletionSweepService;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.sync.jobs.GitLabRepositorySync;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.sync.jobs.GitLabScopeSync;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.sync.jobs.backfill.GitLabHistoricalBackfillService;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.sync.webhooks.ingress.GitLabProofFixture;
import de.tum.cit.aet.hephaestus.context.queries.workspace.SyncTargetProvider;
import de.tum.cit.aet.hephaestus.context.queries.workspace.SyncTargetProvider.SyncType;
import de.tum.cit.aet.hephaestus.context.sync.WorkReadTarget;
import de.tum.cit.aet.hephaestus.context.sync.inbox.ProviderEventProof;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.resource.SyncSchedulerProperties;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceLookup;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.StoredWorkFixtures;
import de.tum.cit.aet.hephaestus.testconfig.WithMentorUser;
import de.tum.cit.aet.hephaestus.testconfig.WorkFixtures;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.ApplicationContext;
import org.springframework.core.io.ClassPathResource;
import org.springframework.graphql.client.ClientGraphQlRequest;
import org.springframework.graphql.client.ClientGraphQlResponse;
import org.springframework.graphql.client.GraphQlClientInterceptor;
import org.springframework.graphql.client.HttpGraphQlClient;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

class GitLabProjectScopeIntegrationTest extends AbstractWorkspaceIntegrationTest {
    private static final String NAME = "shared-org/shared-repo";
    private static final long NATIVE_ID = 7001L;

    @Autowired
    private WorkspaceSyncStates syncStates;

    @Autowired
    private ProjectRepository projects;

    @Autowired
    private ConnectedProjectRepository connected;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private ConnectionLifecycle connectionLifecycle;

    @Autowired
    private ConnectionSettings connectionSettings;

    @Autowired
    private ActiveGitLabStops stops;

    @Autowired
    private SyncTargetProvider syncTargets;

    @Autowired
    @Qualifier("connectedProjectScopes")
    private RepositoryScopeProvider repositoryScopes;

    @Autowired
    private ItemIndexService itemWriter;

    @Autowired
    private ScmWorkItemIndex issueIndex;

    @Autowired
    private ItemRepository itemRows;

    @Autowired
    private GitLabStoppedProjectService stoppedProjects;

    @Autowired
    private ScmItemSourceAccess sourceAccess;

    @Autowired
    private GitLabIssueRepository issues;

    @Autowired
    private ScmWorkspaceContentEraser eraser;

    @Autowired
    private WorkspaceRepositoryMonitorService monitorService;

    @Autowired
    private GitLabRepositoryMonitors gitLabMonitors;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private GitLabIssueSyncService issueSync;

    @Autowired
    private GitLabLabelSyncService labelSync;

    @Autowired
    private GitLabMilestoneSyncService milestoneSync;

    @Autowired
    private GitLabLabelRepository labels;

    @Autowired
    private GitLabMilestoneRepository milestones;

    @Autowired
    private GitLabEventPreparation preparation;

    @Autowired
    private List<ProviderEventProof> proofs;

    @Autowired
    private GitLabProjectAdmission projectAdmission;

    @Autowired
    private ApplicationContext beans;

    @Autowired
    private GitLabProjectSyncService projectSync;

    @Autowired
    private GitLabInstanceProperties gitLabInstance;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private CredentialBundleConverter credentialConverter;

    @Autowired
    private ReplaceToken tokenReplacement;

    /** The server of each workspace's last connection. */
    private final Map<Long, Long> servers = new HashMap<>();

    @MockitoBean
    private GitLabGraphQlClientProvider clients;

    @MockitoBean
    private GitLabClient gitlab;

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldDiscardHeldIssueResponseAfterStopWithoutBlockingAllowedSibling(boolean reinclude) throws Exception {
        ProviderUser owner = persistUser("held-owner");
        Workspace own = workspace("held-project", owner);
        Workspace other = workspace("held-shared", owner);
        IdentityProvider source = provider("https://held.example.test");
        long sourceServerId = Objects.requireNonNull(source.getId());
        Connection connection = connect(own, source);
        WorkspaceTestFixtures.selectRepositories(own, RepositorySelection.ALL);
        connect(other, source);
        Project stopped = repository(source, NATIVE_ID, NAME);
        Project sibling = repository(source, NATIVE_ID + 1, "shared-org/healthy-sibling");
        monitor(other, NATIVE_ID);
        monitorAllowed(own, connection.getId(), List.of(stopped, sibling));
        long oldMonitorId = connected
                .findByWorkspaceIdAndConnectionIdAndPathWithNamespaceIgnoreCase(
                        own.getId(), WorkspaceTestFixtures.sourceId(own.getId()), NAME)
                .orElseThrow()
                .getId();

        CountDownLatch requested = new CountDownLatch(1);
        CompletableFuture<String> held = new CompletableFuture<>();
        when(clients.forScope(eq(own.getId()), any()))
                .thenReturn(heldProjectClient(
                        requested, held, source.getServerUrl(), issueResponse(source.getServerUrl(), sibling, 99002)));
        var scopeSync = scopeSyncWithIssuesOnly(stopped, sibling);
        try (var executor = Executors.newSingleThreadExecutor()) {
            var result = executor.submit(
                    job(own, () -> scopeSync.afterDiscovery(own.getId(), mock(SyncExecutionHandle.class))));
            try {
                assertThat(requested.await(10, TimeUnit.SECONDS))
                        .as("provider read began before Stop")
                        .isTrue();
                fixtureSql
                        .asWorkspaceCaller(monitorService)
                        .removeRepositoryFromMonitor(own.getWorkspaceSlug(), connection.getId(), NAME);
                if (reinclude)
                    fixtureSql
                            .asWorkspaceCaller(monitorService)
                            .addRepositoryToMonitor(own.getWorkspaceSlug(), connection.getId(), NAME);
                held.complete(issueResponse(source.getServerUrl(), stopped, 99001));

                assertThat(result.get(30, TimeUnit.SECONDS))
                        .as("the scope could sync")
                        .isTrue();
                assertSoftly(softly -> {
                    softly.assertThat(issues.findLive(stopped.getId())).isEmpty();
                    softly.assertThat(issues.findLive(sibling.getId()))
                            .extracting(GitLabIssue::getTitle)
                            .containsExactly("Healthy sibling issue");
                    softly.assertThat(userRepository.findByLoginAndServerId("late-excluded-author", sourceServerId))
                            .isEmpty();
                    softly.assertThat(connected.findById(oldMonitorId)).isEmpty();
                    softly.assertThat(connected.findByWorkspaceIdAndConnectionIdAndPathWithNamespaceIgnoreCase(
                                    other.getId(), WorkspaceTestFixtures.sourceId(other.getId()), NAME))
                            .isPresent();
                });
                if (reinclude) {
                    var fresh = connected
                            .findByWorkspaceIdAndConnectionIdAndPathWithNamespaceIgnoreCase(
                                    own.getId(), WorkspaceTestFixtures.sourceId(own.getId()), NAME)
                            .orElseThrow();
                    assertThat(fresh.getId()).isNotEqualTo(oldMonitorId);
                    var target = syncTargets.findSyncTargetById(fresh.getId()).orElseThrow();
                    assertThat(target.lastIssuesSyncedAt()).isNull();
                    assertThat(target.lastFullSyncAt()).isNull();
                }
                var healthy = connected
                        .findByWorkspaceIdAndConnectionIdAndPathWithNamespaceIgnoreCase(
                                own.getId(),
                                WorkspaceTestFixtures.sourceId(own.getId()),
                                sibling.getPathWithNamespace())
                        .orElseThrow();
                assertThat(syncTargets
                                .findSyncTargetById(healthy.getId())
                                .orElseThrow()
                                .lastIssuesSyncedAt())
                        .isNotNull();
            } finally {
                held.complete(issueResponse(source.getServerUrl(), stopped, 99001));
                result.cancel(true);
            }
        }
    }

    @Test
    void shouldKeepAnUnassignedSelectionRestrictiveForEachSourceWithoutItsOwnChoice() {
        var own = workspace("pending-selection", persistUser("selection-owner"));
        connect(own, provider("https://pending.example.test"));
        long id = own.getId();
        PostgreSQLTestContainer.ownerJdbc()
                .update(
                        "INSERT INTO workspace_sync_state(workspace_id,repository_selection) VALUES (?,'SELECTED')",
                        id);
        long connection = WorkspaceTestFixtures.sourceId(id);
        assertThat(syncStates.followsSelectedOnly(id, connection)).isTrue();
        WorkspaceTestFixtures.selectRepositories(own, RepositorySelection.ALL);
        assertThat(syncStates.followsSelectedOnly(id, connection)).isFalse();
        assertThat(syncStates.followsSelectedOnly(id, connection + 1)).isTrue();
    }

    @Test
    void shouldDiscardHeldBackfillResponseAfterReincludeWithoutAdvancingReplacement() throws Exception {
        ProviderUser owner = persistUser("held-backfill-owner");
        Workspace own = workspace("held-backfill", owner);
        Workspace other = workspace("held-backfill-shared", owner);
        IdentityProvider source = provider("https://backfill-held.example.test");
        Connection connection = connect(own, source);
        WorkspaceTestFixtures.selectRepositories(own, RepositorySelection.ALL);
        connect(other, source);
        Project stopped = repository(source, NATIVE_ID, NAME);
        Project sibling = repository(source, NATIVE_ID + 1, "shared-org/healthy-sibling");
        monitor(other, NATIVE_ID);
        monitorAllowed(own, connection.getId(), List.of(stopped, sibling));
        var original = connected.findAllByWorkspaceId(own.getId());
        for (var target : original) syncTargets.updateSyncTimestamp(target.getId(), SyncType.ISSUES, Instant.EPOCH);
        long oldMonitorId = connected
                .findByWorkspaceIdAndConnectionIdAndPathWithNamespaceIgnoreCase(
                        own.getId(), WorkspaceTestFixtures.sourceId(own.getId()), NAME)
                .orElseThrow()
                .getId();

        CountDownLatch requested = new CountDownLatch(1);
        CompletableFuture<String> held = new CompletableFuture<>();
        when(clients.forScope(eq(own.getId()), any()))
                .thenReturn(heldProjectClient(
                        requested, held, source.getServerUrl(), issueResponse(source.getServerUrl(), sibling, 99002)));
        var backfill = backfillWithIssuesOnly();
        try (var executor = Executors.newSingleThreadExecutor()) {
            var result = executor.submit(job(own, () -> backfill.runBackfillPass(own.getId(), null)));
            try {
                assertThat(requested.await(10, TimeUnit.SECONDS)).isTrue();
                fixtureSql
                        .asWorkspaceCaller(monitorService)
                        .removeRepositoryFromMonitor(own.getWorkspaceSlug(), connection.getId(), NAME);
                fixtureSql
                        .asWorkspaceCaller(monitorService)
                        .addRepositoryToMonitor(own.getWorkspaceSlug(), connection.getId(), NAME);
                held.complete(issueResponse(source.getServerUrl(), stopped, 99001));

                assertThat(result.get(30, TimeUnit.SECONDS)).isEqualTo(1);
                assertThat(issues.findLive(stopped.getId())).isEmpty();
                assertThat(issues.findLive(sibling.getId())).hasSize(1);
                assertThat(connected.findById(oldMonitorId)).isEmpty();
                var replacement = connected
                        .findByWorkspaceIdAndConnectionIdAndPathWithNamespaceIgnoreCase(
                                own.getId(), WorkspaceTestFixtures.sourceId(own.getId()), NAME)
                        .orElseThrow();
                var fresh = syncTargets.findSyncTargetById(replacement.getId()).orElseThrow();
                assertThat(fresh.issueSyncCursor()).isNull();
                assertThat(fresh.issueBackfillCheckpoint()).isNull();
                assertThat(fresh.lastIssuesSyncedAt()).isNull();
                assertThat(fresh.lastFullSyncAt()).isNull();
                assertThat(replacement.getHistoricalBackfillSyncError()).isNull();
            } finally {
                held.complete(issueResponse(source.getServerUrl(), stopped, 99001));
                result.cancel(true);
            }
        }
    }

    @Test
    void shouldKeepTheNativeStopBeforeProjectPersistenceAndPermitUnrelatedPathReuse() {
        Workspace own = workspace("unresolved-stop", persistUser("unresolved-owner"));
        String origin = gitLabInstance.defaultServerUrl();
        IdentityProvider source = gitProviderRepository
                .findByTypeAndServerUrl(IdentityProviderType.GITLAB, origin)
                .orElseGet(() -> provider(origin));
        long sourceServerId = Objects.requireNonNull(source.getId());
        Connection connection = connect(own, source);
        WorkspaceTestFixtures.selectRepositories(own, RepositorySelection.ALL);
        monitor(own, NATIVE_ID);
        fixtureSql
                .asWorkspaceCaller(monitorService)
                .removeRepositoryFromMonitor(own.getWorkspaceSlug(), connection.getId(), NAME);
        assertThat(projects.findByServerIdAndPathWithNamespace(sourceServerId, NAME))
                .isEmpty();
        var answers =
                new ArrayDeque<>(List.of(projectResponse(origin, NATIVE_ID), projectResponse(origin, NATIVE_ID + 1)));
        when(clients.forScope(eq(own.getId()), any())).thenReturn(projectClient(origin, answers));

        assertThat(fixtureSql.asWorkspaceCaller(projectSync).syncProject(own.getId(), origin, NAME))
                .isEmpty();
        assertThat(projects.findByServerIdAndPathWithNamespace(sourceServerId, NAME))
                .isEmpty();
        assertThat(stoppedIds(own)).containsExactly(NATIVE_ID);

        var reused = fixtureSql
                .asWorkspaceCaller(projectSync)
                .syncProject(own.getId(), origin, NAME)
                .orElseThrow();
        assertThat(reused.getNativeId()).isEqualTo(NATIVE_ID + 1);
        assertThat(projects.findByServerIdAndNativeId(sourceServerId, NATIVE_ID))
                .isEmpty();
        assertThat(monitorAllowed(workspaces.findById(own.getId()).orElseThrow(), connection.getId(), List.of(reused)))
                .isEqualTo(1);
        assertThat(connected
                        .findByWorkspaceIdAndConnectionIdAndPathWithNamespaceIgnoreCase(
                                own.getId(), WorkspaceTestFixtures.sourceId(own.getId()), NAME)
                        .orElseThrow()
                        .getNativeId())
                .isEqualTo(NATIVE_ID + 1);
    }

    /** Two GitLab servers can give two projects the same id and path. */
    @Test
    void shouldStoreTheProjectOfEachServerWhenTheIdsAreTheSame() {
        Workspace own = workspace("two-servers", persistUser("two-servers-owner"));
        var stored = new ArrayList<Project>();
        for (String origin : List.of(gitLabInstance.defaultServerUrl(), "https://gitlab.example.org")) {
            IdentityProvider source = gitProviderRepository
                    .findByTypeAndServerUrl(IdentityProviderType.GITLAB, origin)
                    .orElseGet(() -> provider(origin));
            long connectionId = Objects.requireNonNull(connect(own, source).getId());
            WorkspaceTestFixtures.selectRepositories(own, RepositorySelection.ALL);
            var access = mock(GitLabCalls.Access.class);
            when(gitlab.ofWorkspace(own.getId(), connectionId)).thenReturn(access);
            when(access.graphQl(any()))
                    .thenReturn(projectClient(origin, new ArrayDeque<>(List.of(projectResponse(origin, NATIVE_ID)))));
        }
        // The real choice of the connection, over a GitLab that answers for each server.
        when(clients.forScope(eq(own.getId()), any()))
                .thenAnswer(call -> new GitLabGraphQlClientProvider(gitlab)
                        .forScope(call.getArgument(0), call.<Duration>getArgument(1)));

        for (var connection : connections.findByWorkspaceIdAndStateAndKindIn(
                own.getId(), ConnectionState.ACTIVE, List.of(IntegrationKind.GITLAB))) {
            String origin = ((GitLabConfig) connection.getConfig()).serverUrl();
            stored.add(WorkReadTarget.withConnection(
                    own.getId(),
                    Objects.requireNonNull(connection.getId()),
                    () -> fixtureSql
                            .asWorkspaceCaller(projectSync)
                            .syncProject(own.getId(), origin, NAME)
                            .orElseThrow()));
            assertThat(stored.getLast().getWebUrl()).startsWith(origin + "/");
        }

        assertThat(stored).extracting(Project::getNativeId).containsExactly(NATIVE_ID, NATIVE_ID);
        assertThat(stored).extracting(Project::getId).doesNotHaveDuplicates();
        assertThat(stored).extracting(Project::getServerId).doesNotHaveDuplicates();
    }

    @Test
    void shouldAddAnUnmirroredProjectWithoutClearingAnotherProjectsStop() {
        Workspace own = workspace("unrelated-pending-add", persistUser("unrelated-add-owner"));
        String origin = gitLabInstance.defaultServerUrl();
        IdentityProvider source = gitProviderRepository
                .findByTypeAndServerUrl(IdentityProviderType.GITLAB, origin)
                .orElseGet(() -> provider(origin));
        long serverId = Objects.requireNonNull(source.getId());
        Connection connection = connect(own, source);
        monitor(own, NATIVE_ID);
        fixtureSql
                .asWorkspaceCaller(monitorService)
                .removeRepositoryFromMonitor(own.getWorkspaceSlug(), connection.getId(), NAME);
        String addedPath = "shared-org/new-project";
        // GitLab confirms the added project to this workspace's credential once, then cannot be asked again.
        var answers = new ArrayDeque<>(List.of("""
                {"data":{"project":{"id":"gid://gitlab/Project/%s","fullPath":"%s","name":"new-project",
                  "webUrl":"%s/%s","visibility":"private","group":null}}}
                """.formatted(NATIVE_ID + 5, addedPath, origin, addedPath)));
        when(clients.forScope(eq(own.getId()), any()))
                .thenReturn(projectClient(origin, answers))
                .thenThrow(new IllegalStateException("Canonical lookup unavailable"));

        fixtureSql
                .asWorkspaceCaller(monitorService)
                .addRepositoryToMonitor(own.getWorkspaceSlug(), connection.getId(), addedPath);

        assertThat(connected.findByWorkspaceIdAndConnectionIdAndPathWithNamespaceIgnoreCase(
                        own.getId(), WorkspaceTestFixtures.sourceId(own.getId()), addedPath))
                .hasValueSatisfying(added -> assertThat(added.getNativeId()).isEqualTo(NATIVE_ID + 5));
        assertThat(projects.findByServerIdAndPathWithNamespace(serverId, addedPath))
                .isEmpty();
        assertThatThrownBy(() -> fixtureSql
                        .asWorkspaceCaller(monitorService)
                        .addRepositoryToMonitor(own.getWorkspaceSlug(), connection.getId(), NAME))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("Canonical lookup unavailable");
        assertThat(stoppedIds(own)).containsExactly(NATIVE_ID);
        assertThat(connected.findByWorkspaceIdAndConnectionIdAndPathWithNamespaceIgnoreCase(
                        own.getId(), WorkspaceTestFixtures.sourceId(own.getId()), NAME))
                .isEmpty();
    }

    @Test
    void shouldResolveExplicitReincludeAfterStopDeletesTheLastMirror() {
        Workspace own = workspace("orphan-reinclude", persistUser("orphan-include-owner"));
        String origin = gitLabInstance.defaultServerUrl();
        IdentityProvider source = gitProviderRepository
                .findByTypeAndServerUrl(IdentityProviderType.GITLAB, origin)
                .orElseGet(() -> provider(origin));
        Connection connection = connect(own, source);
        Project stopped = repository(source, NATIVE_ID, NAME);
        monitor(own, NATIVE_ID);
        fixtureSql
                .asWorkspaceCaller(monitorService)
                .removeRepositoryFromMonitor(own.getWorkspaceSlug(), connection.getId(), NAME);
        assertThat(projects.findById(stopped.getId())).isEmpty();
        var answers = new ArrayDeque<>(List.of(projectResponse(origin, NATIVE_ID), projectResponse(origin, NATIVE_ID)));
        when(clients.forScope(eq(own.getId()), any())).thenReturn(projectClient(origin, answers));

        fixtureSql
                .asWorkspaceCaller(monitorService)
                .addRepositoryToMonitor(own.getWorkspaceSlug(), connection.getId(), NAME);

        var current = connected
                .findByWorkspaceIdAndConnectionIdAndPathWithNamespaceIgnoreCase(
                        own.getId(), WorkspaceTestFixtures.sourceId(own.getId()), NAME)
                .orElseThrow();
        assertThat(current.getNativeId()).isEqualTo(NATIVE_ID);
        assertThat(stoppedIds(own)).isEmpty();
        Project recreated = fixtureSql
                .asWorkspaceCaller(projectSync)
                .syncProject(own.getId(), origin, NAME)
                .orElseThrow();
        assertThat(recreated.getId()).isNotEqualTo(stopped.getId());
        assertThat(recreated.getNativeId()).isEqualTo(NATIVE_ID);
        assertThat(followed(own)).extracting(Project::getId).containsExactly(recreated.getId());
    }

    @Test
    void shouldResolveExplicitReincludeAfterRemoveDeletesTheLastKeptMirror() {
        Workspace own = workspace("kept-reinclude", persistUser("kept-include-owner"));
        String origin = gitLabInstance.defaultServerUrl();
        IdentityProvider source = gitProviderRepository
                .findByTypeAndServerUrl(IdentityProviderType.GITLAB, origin)
                .orElseGet(() -> provider(origin));
        Connection connection = connect(own, source);
        Project stopped = repository(source, NATIVE_ID, NAME);
        syncTargets.reconcileSyncTargetIdentity(monitor(own, NATIVE_ID).getId(), NATIVE_ID, NAME);
        long root = itemWriter
                .findNative(
                        own.getId(),
                        Objects.requireNonNull(source.getId()),
                        new ItemKind(ItemKind.GITLAB_PROJECT),
                        Long.toString(NATIVE_ID))
                .orElseThrow();
        fixtureSql
                .asWorkspaceCaller(monitorService)
                .removeRepositoryFromMonitor(own.getWorkspaceSlug(), connection.getId(), NAME);
        assertThat(projects.findById(stopped.getId())).isPresent();
        var kept = fixtureSql.asWorkspaceCaller(stoppedProjects).getStoppedProjects(own.getId(), connection.getId());
        assertThat(kept)
                .singleElement()
                .satisfies(project -> assertThat(project.itemId()).isEqualTo(root));

        fixtureSql
                .asWorkspaceCaller(stoppedProjects)
                .removeStoppedProject(
                        own.getId(),
                        connection.getId(),
                        NATIVE_ID,
                        kept.getFirst().receipt());
        assertThat(projects.findById(stopped.getId())).isEmpty();
        var answers = new ArrayDeque<>(List.of(projectResponse(origin, NATIVE_ID), projectResponse(origin, NATIVE_ID)));
        when(clients.forScope(eq(own.getId()), any())).thenReturn(projectClient(origin, answers));

        fixtureSql
                .asWorkspaceCaller(monitorService)
                .addRepositoryToMonitor(own.getWorkspaceSlug(), connection.getId(), NAME);

        assertThat(connected
                        .findByWorkspaceIdAndConnectionIdAndPathWithNamespaceIgnoreCase(
                                own.getId(), WorkspaceTestFixtures.sourceId(own.getId()), NAME)
                        .orElseThrow()
                        .getNativeId())
                .isEqualTo(NATIVE_ID);
        assertThat(stoppedIds(own)).isEmpty();
        Project recreated = fixtureSql
                .asWorkspaceCaller(projectSync)
                .syncProject(own.getId(), origin, NAME)
                .orElseThrow();
        assertThat(recreated.getId()).isNotEqualTo(stopped.getId());
        assertThat(recreated.getNativeId()).isEqualTo(NATIVE_ID);
        // The removed item names the deleted source row, so the new row never reactivates it.
        assertThat(WorkFixtures.item(itemRows, own.getId(), root).orElseThrow().getRemovedAt())
                .isNotNull();
        assertThat(fixtureSql.asWorkspaceCaller(stoppedProjects).getStoppedProjects(own.getId(), connection.getId()))
                .isEmpty();
    }

    @Test
    void shouldPreserveStopWhenAConfigWriterLoadedTheConnectionBeforeStop() throws Exception {
        ProviderUser owner = persistUser("stale-config-owner");
        Workspace own = workspace("stale-config-stop", owner);
        Workspace other = workspace("stale-config-shared", owner);
        IdentityProvider source = provider("https://stale-config.example.test");
        Connection connection = connect(own, source);
        connect(other, source);
        repository(source, NATIVE_ID, NAME);
        monitor(own, NATIVE_ID);
        monitor(other, NATIVE_ID);
        CountDownLatch loaded = new CountDownLatch(1);
        CompletableFuture<Boolean> resume = new CompletableFuture<>();
        try (var executor = Executors.newSingleThreadExecutor()) {
            var writer = executor.submit(job(
                    own,
                    () -> transactions.execute(status -> {
                        var cached = connections
                                .findByIdAndWorkspaceId(connection.getId(), own.getId())
                                .orElseThrow();
                        assertThat(((GitLabConfig) cached.getConfig()).tokenMetadata())
                                .isNull();
                        assertThat(stoppedIds(own)).isEmpty();
                        loaded.countDown();
                        resume.join();
                        return connectionSettings.update(
                                own.getId(),
                                IntegrationKind.GITLAB,
                                config -> ((GitLabConfig) config)
                                        .withTokenMetadata(
                                                new ConnectionConfig.TokenMetadata(null, Instant.EPOCH, null)));
                    })));
            try {
                assertThat(loaded.await(10, TimeUnit.SECONDS)).isTrue();
                fixtureSql
                        .asWorkspaceCaller(monitorService)
                        .removeRepositoryFromMonitor(own.getWorkspaceSlug(), connection.getId(), NAME);
                resume.complete(true);
                assertThat(writer.get(20, TimeUnit.SECONDS)).isPresent();
                var saved = (GitLabConfig)
                        connections.findById(connection.getId()).orElseThrow().getConfig();
                assertThat(saved.tokenMetadata())
                        .isEqualTo(new ConnectionConfig.TokenMetadata(null, Instant.EPOCH, null));
                assertThat(stoppedIds(own)).containsExactly(NATIVE_ID);
                assertThat(connected.findByWorkspaceIdAndConnectionIdAndPathWithNamespaceIgnoreCase(
                                own.getId(), WorkspaceTestFixtures.sourceId(own.getId()), NAME))
                        .isEmpty();
            } finally {
                resume.complete(true);
                writer.cancel(true);
            }
        }
    }

    @Test
    void shouldStoreTheTimeOfEachPartOnItsOwnAndGoOnToFollowEveryProject() {
        Workspace own = workspace("sync-times", persistUser("sync-times-owner"));
        var provider = provider("https://sync-times.example.test");
        var source = connect(own, provider).fencingToken();
        long id = own.getId();
        Instant teams = Instant.parse("2026-10-22T08:00:00Z");
        Instant issueTypes = teams.plusSeconds(1);
        Instant issueDependencies = teams.plusSeconds(2);
        Instant subIssues = teams.plusSeconds(3);
        syncStates.recordSynced(id, source, WorkspaceSyncStates.Part.TEAMS, teams);
        syncStates.recordSynced(id, source, WorkspaceSyncStates.Part.ISSUE_TYPES, issueTypes);
        syncStates.recordSynced(id, source, WorkspaceSyncStates.Part.ISSUE_DEPENDENCIES, issueDependencies);
        syncStates.recordSynced(id, source, WorkspaceSyncStates.Part.SUB_ISSUES, subIssues);
        syncStates.recordSynced(id, source, WorkspaceSyncStates.Part.TEAMS, teams.minusSeconds(1));

        assertThat(syncStates.times(id, source))
                .isEqualTo(new WorkspaceSyncStates.Times(issueTypes, issueDependencies, subIssues));
        assertThat(syncStates.followsSelectedOnly(id, WorkspaceTestFixtures.sourceId(id)))
                .as("a workspace that stored times and no choice")
                .isFalse();

        WorkspaceTestFixtures.selectRepositories(own, RepositorySelection.SELECTED);
        syncStates.recordSynced(id, source, WorkspaceSyncStates.Part.SUB_ISSUES, subIssues.plusSeconds(1));
        assertThat(syncStates.followsSelectedOnly(id, WorkspaceTestFixtures.sourceId(id)))
                .as("a later time keeps the choice")
                .isTrue();
    }

    @Test
    void shouldRefuseAWithdrawnLabelWriteInItsOwnTransactionAndKeepTheSiblingAllowed() throws Exception {
        ProviderUser owner = persistUser("held-label-owner");
        Workspace own = workspace("held-label", owner);
        Workspace other = workspace("held-label-shared", owner);
        IdentityProvider source = provider("https://label-held.example.test");
        Connection connection = connect(own, source);
        connect(other, source);
        Project stopped = repository(source, NATIVE_ID, NAME);
        Project sibling = repository(source, NATIVE_ID + 1, "shared-org/healthy-sibling");
        monitor(own, NATIVE_ID);
        monitor(other, NATIVE_ID);
        monitorOf(own, sibling);
        var requested = new CountDownLatch(1);
        var held = new CompletableFuture<String>();
        when(clients.forScope(eq(own.getId()), any()))
                .thenReturn(heldProjectClient(
                        requested,
                        held,
                        source.getServerUrl(),
                        inventoryResponse(NATIVE_ID + 1, SyncType.LABELS, 2, "Allowed label", false)));
        try (var executor = Executors.newSingleThreadExecutor()) {
            var result = executor.submit(
                    job(own, () -> fixtureSql.asWorkspaceCaller(labelSync).syncLabels(own.getId(), stopped)));
            try {
                assertThat(requested.await(10, TimeUnit.SECONDS)).isTrue();
                fixtureSql
                        .asWorkspaceCaller(monitorService)
                        .removeRepositoryFromMonitor(own.getWorkspaceSlug(), connection.getId(), NAME);
                fixtureSql
                        .asWorkspaceCaller(monitorService)
                        .addRepositoryToMonitor(own.getWorkspaceSlug(), connection.getId(), NAME);
                held.complete(inventoryResponse(NATIVE_ID, SyncType.LABELS, 1, "Late label", false));
                assertThat(result.get(30, TimeUnit.SECONDS)).isEqualTo(SyncResult.completed(0));
                assertThat(labelNames(stopped)).isEmpty();
                assertThat(fixtureSql.asWorkspaceCaller(labelSync).syncLabels(own.getId(), sibling))
                        .isEqualTo(SyncResult.completed(1));
                assertThat(labelNames(sibling)).containsExactly("Allowed label");
            } finally {
                held.complete(inventoryResponse(NATIVE_ID, SyncType.LABELS, 1, "Late label", false));
                result.cancel(true);
            }
        }
    }

    /**
     * The first request changes the connection. A connection that ended and returned is a new grant, so the listing asks
     * nothing more and stores nothing. A renewed token goes on with the next page, but the listing as a whole proves no
     * deletion.
     */
    @ParameterizedTest
    @CsvSource({"LABELS, false", "MILESTONES, false", "LABELS, true", "MILESTONES, true"})
    void shouldRemoveNothingFromTheInventoryWhenTheConnectionChangesDuringAListing(SyncType phase, boolean renewed) {
        Workspace own = workspace("inventory-" + phase.name().toLowerCase(Locale.ROOT), persistUser("inventory-owner"));
        IdentityProvider source = provider("https://inventory.example.test");
        Connection connection = connect(own, source);
        Project repository = repository(source, NATIVE_ID, NAME);
        monitor(own, NATIVE_ID);
        for (int iid : List.of(1, 3)) {
            String title = iid == 1 ? "Provider present" : "Actually stale";
            if (phase == SyncType.LABELS) {
                var label = new GitLabLabel();
                label.setNativeId(1000L + iid);
                label.setServerId(Objects.requireNonNull(source.getId()));
                label.setProject(repository);
                label.setName(title);
                label.setColor("000000");
                labels.saveAndFlush(label);
            } else {
                var milestone = new GitLabMilestone();
                milestone.setNativeId(1000L + iid);
                milestone.setServerId(Objects.requireNonNull(source.getId()));
                milestone.setProject(repository);
                milestone.setIid(iid);
                milestone.setTitle(title);
                milestone.setWebUrl(source.getServerUrl() + "/" + NAME + "/-/milestones/" + iid);
                milestone.setState(GitLabMilestone.State.ACTIVE);
                milestones.saveAndFlush(milestone);
            }
        }
        var page = new AtomicInteger();
        var transport = projectClient(source.getServerUrl(), new ArrayDeque<>())
                .mutate()
                .webClient(builder -> builder.exchangeFunction(request -> {
                    boolean first = page.getAndIncrement() == 0;
                    var current = connections.findById(connection.getId()).orElseThrow();
                    if (first && renewed) {
                        ConnectionFixtures.storeToken(
                                tokenReplacement, connections, own.getId(), IntegrationKind.GITLAB, "renewed-token");
                    } else if (first) {
                        ConnectionFixtures.end(connectionLifecycle, current);
                        ConnectionFixtures.connect(
                                connectionLifecycle,
                                connections.findById(connection.getId()).orElseThrow());
                    }
                    return Mono.just(ClientResponse.create(HttpStatus.OK)
                            .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                            .body(inventoryResponse(
                                    NATIVE_ID,
                                    phase,
                                    first ? 1 : 2,
                                    first ? "Provider present" : "New provider item",
                                    first))
                            .build());
                }))
                .build();
        when(clients.forScope(eq(own.getId()), any())).thenReturn(transport);
        SyncResult result = phase == SyncType.LABELS
                ? fixtureSql.asWorkspaceCaller(labelSync).syncLabels(own.getId(), repository)
                : fixtureSql.asWorkspaceCaller(milestoneSync).syncMilestones(own.getId(), repository);
        // The sync of the repository drops a result whose connection ended, so its status says nothing.
        if (renewed) assertThat(result).isEqualTo(SyncResult.completed(1));
        else assertThat(result.count()).isZero();
        List<@Nullable String> titles = phase == SyncType.LABELS ? labelNames(repository) : milestoneTitles(repository);
        assertThat(titles)
                .containsExactlyInAnyOrderElementsOf(
                        renewed
                                ? List.of("Provider present", "Actually stale", "New provider item")
                                : List.of("Provider present", "Actually stale"));
        assertThat(page).hasValue(renewed ? 2 : 1);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldNotApplyAnOldNegativeProjectEventToAReplacementMonitor(boolean unavailable) throws Exception {
        ProviderUser owner = persistUser("held-project-event-owner");
        Workspace own = workspace("held-project-event", owner);
        Workspace other = workspace("held-project-event-shared", owner);
        String origin = gitLabInstance.defaultServerUrl();
        IdentityProvider source = gitProviderRepository
                .findByTypeAndServerUrl(IdentityProviderType.GITLAB, origin)
                .orElseGet(() -> provider(origin));
        Connection connection = connect(own, source);
        connect(other, source);
        connectionSettings.update(
                own.getId(), IntegrationKind.GITLAB, config -> ((GitLabConfig) config).withGitlabGroupId(42L));
        repository(source, NATIVE_ID, NAME);
        monitor(own, NATIVE_ID);
        monitor(other, NATIVE_ID);
        var requested = new CountDownLatch(1);
        var held = new CompletableFuture<ClientResponse>();
        String moved = "{\"data\":{\"projects\":{\"nodes\":[{\"id\":\"gid://gitlab/Project/7001\","
                + "\"fullPath\":\"elsewhere/moved\",\"name\":\"moved\",\"visibility\":\"private\"}]}}}";
        var proof = new ArrayDeque<>(List.of(
                "{\"data\":{\"groups\":{\"nodes\":[{\"id\":\"gid://gitlab/Group/42\",\"fullPath\":\""
                        + own.getAccountLogin() + "\",\"name\":\"group\"}]}}}",
                moved));
        when(clients.forScope(eq(own.getId()), any()))
                .thenReturn(projectClient(origin, new ArrayDeque<>())
                        .mutate()
                        .webClient(builder -> builder.exchangeFunction(request -> {
                            if (held.isDone()) {
                                // The delivery asks for the group and then for the project once more.
                                return Mono.just(ClientResponse.create(HttpStatus.OK)
                                        .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                                        .body(proof.removeFirst())
                                        .build());
                            }
                            if (requested.getCount() == 0) {
                                // The Add after the Stop confirms the project with this workspace's credential.
                                return Mono.just(ClientResponse.create(HttpStatus.OK)
                                        .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                                        .body(projectResponse(origin, NATIVE_ID))
                                        .build());
                            }
                            requested.countDown();
                            return Mono.fromFuture(held);
                        }))
                        .build());
        String content = "{\"event_name\":\"project_transfer\",\"project_id\":" + NATIVE_ID + "}";
        var reference = GitLabProofFixture.reference(
                proofs, origin, own.getId(), connection.getId(), 42L, connection.getLifecycleGeneration(), content);
        var event = new Event("gitlab", "project", own.getId(), Instant.now(), content, reference, connection.getId());
        try (var executor = Executors.newSingleThreadExecutor()) {
            var handled = new AtomicBoolean();
            var result = executor.submit(job(
                    own,
                    () -> preparation.prepare(event, EventSteps.untracked(), () -> {
                        handled.set(true);
                        return new Answer.Done();
                    })));
            try {
                assertThat(requested.await(10, TimeUnit.SECONDS)).isTrue();
                fixtureSql
                        .asWorkspaceCaller(monitorService)
                        .removeRepositoryFromMonitor(own.getWorkspaceSlug(), connection.getId(), NAME);
                fixtureSql
                        .asWorkspaceCaller(monitorService)
                        .addRepositoryToMonitor(own.getWorkspaceSlug(), connection.getId(), NAME);
                long replacement = connected
                        .findByWorkspaceIdAndConnectionIdAndPathWithNamespaceIgnoreCase(
                                own.getId(), WorkspaceTestFixtures.sourceId(own.getId()), NAME)
                        .orElseThrow()
                        .getId();
                // GitLab lists no project that the token cannot read. An HTTP error would say nothing about it.
                var response = ClientResponse.create(HttpStatus.OK)
                        .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                        .body(unavailable ? "{\"data\":{\"projects\":{\"nodes\":[]}}}" : moved)
                        .build();
                held.complete(response);
                result.get(30, TimeUnit.SECONDS);
                assertThat(handled).isFalse();
                assertThat(connected.findById(replacement)).isPresent();
                assertThat(syncTargets.isRepositoryUnavailable(own.getId(), replacement))
                        .isFalse();
                assertThat(connected.findByWorkspaceIdAndConnectionIdAndPathWithNamespaceIgnoreCase(
                                other.getId(), WorkspaceTestFixtures.sourceId(other.getId()), NAME))
                        .isPresent();
            } finally {
                held.complete(ClientResponse.create(HttpStatus.NOT_FOUND).build());
                result.cancel(true);
            }
        }
    }

    private static String inventoryResponse(long nativeId, SyncType phase, int iid, String title, boolean hasNext) {
        String nodes = phase == SyncType.LABELS
                ? "{\"id\":\"gid://gitlab/ProjectLabel/" + (1000 + iid) + "\",\"title\":\"" + title
                        + "\",\"color\":\"#123456\"}"
                : "{\"id\":\"gid://gitlab/Milestone/" + (1000 + iid) + "\",\"iid\":\"" + iid + "\",\"title\":\"" + title
                        + "\",\"state\":\"active\"}";
        return "{\"data\":{\"project\":{\"id\":\"gid://gitlab/Project/" + nativeId + "\",\""
                + (phase == SyncType.LABELS ? "labels" : "milestones")
                + "\":{\"nodes\":[" + nodes + "],\"pageInfo\":{\"hasNextPage\":" + hasNext
                + ",\"endCursor\":" + (hasNext ? "\"next\"" : "null") + "}}}}}";
    }

    private HttpGraphQlClient projectClient(String origin, Deque<String> answers) {
        return HttpGraphQlClient.builder(WebClient.builder()
                        .exchangeFunction(request -> Mono.just(ClientResponse.create(HttpStatus.OK)
                                .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                                .body(answers.removeFirst())
                                .build())))
                .url(origin + "/api/graphql")
                .documentSource(new FragmentMergingDocumentSource(
                        List.of(
                                new ClassPathResource("graphql/gitlab/operations/"),
                                new ClassPathResource("graphql/gitlab/fragments/")),
                        List.of(".graphql", ".gql"),
                        List.of(new ClassPathResource("graphql/gitlab/fragments/GitLabUserFields.graphql"))))
                .build();
    }

    private static String projectResponse(String origin, long nativeId) {
        return """
                {"data":{"project":{"id":"gid://gitlab/Project/%s","fullPath":"%s","name":"shared-repo",
                  "webUrl":"%s/%s","visibility":"private","group":null}}}
                """.formatted(nativeId, NAME, origin, NAME);
    }

    private HttpGraphQlClient heldProjectClient(
            CountDownLatch requested, CompletableFuture<String> held, String origin, String siblingResponse) {
        var web = WebClient.builder()
                .exchangeFunction(request -> Mono.deferContextual(context -> {
                    String path = context.get("projectPath");
                    Mono<String> body;
                    if (Boolean.TRUE.equals(context.<Boolean>getOrDefault("projectLookup", false))) {
                        // An explicit Add confirms the project with this workspace's credential; only the sync is held.
                        body = Mono.just(projectResponse(origin, NATIVE_ID));
                    } else if (NAME.equals(path)) {
                        requested.countDown();
                        body = Mono.fromFuture(held);
                    } else {
                        body = Mono.just(siblingResponse);
                    }
                    return body.map(json -> ClientResponse.create(HttpStatus.OK)
                            .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                            .body(json)
                            .build());
                }));
        GraphQlClientInterceptor paths = new GraphQlClientInterceptor() {
            @Override
            public Mono<ClientGraphQlResponse> intercept(ClientGraphQlRequest request, Chain chain) {
                Object path = Objects.requireNonNull(request.getVariables().get("fullPath"));
                boolean lookup = request.getDocument().contains("query GetProject(");
                return chain.next(request)
                        .contextWrite(
                                context -> context.put("projectPath", path).put("projectLookup", lookup));
            }
        };
        return HttpGraphQlClient.builder(web)
                .url(origin + "/api/graphql")
                .documentSource(new FragmentMergingDocumentSource(
                        List.of(
                                new ClassPathResource("graphql/gitlab/operations/"),
                                new ClassPathResource("graphql/gitlab/fragments/")),
                        List.of(".graphql", ".gql"),
                        List.of(new ClassPathResource("graphql/gitlab/fragments/GitLabUserFields.graphql"))))
                .interceptor(paths)
                .build();
    }

    private static String issueResponse(String origin, Project project, long nativeId) {
        String path = project.getPathWithNamespace();
        boolean excluded = NAME.equals(path);
        String author = excluded ? """
                {"id":"gid://gitlab/User/88001","username":"late-excluded-author","name":"Late author",
                 "avatarUrl":"https://example.test/avatar.png","webUrl":"https://example.test/late-author","bot":false}
                """ : "null";
        return """
                {"data":{"project":{"id":"gid://gitlab/Project/%s","issues":{"count":1,"nodes":[
                  {"id":"gid://gitlab/Issue/%s","iid":"1","title":"%s","state":"opened","confidential":false,
                   "webUrl":"%s/%s/-/issues/1","createdAt":"2026-10-14T10:00:00Z","updatedAt":"2026-10-14T10:00:00Z",
                   "author":%s,"userNotesCount":0,"labels":{"nodes":[],"count":0},"assignees":{"nodes":[],"count":0}}
                ],"pageInfo":{"hasNextPage":false,"endCursor":null}}}}}
                """.formatted(
                        project.getNativeId(),
                        nativeId,
                        excluded ? "Withdrawn issue" : "Healthy sibling issue",
                        origin,
                        path,
                        author);
    }

    @Test
    void shouldKeepAnExplicitlyStoppedGitLabProjectExcludedWhenAllDiscoveryReconcilesAgain() {
        ProviderUser owner = persistUser("exclusion-owner");
        Workspace own = workspace("excluded-project", owner);
        Workspace shared = workspace("shared-project", owner);
        IdentityProvider source = provider("https://exclusion.example.test");
        Connection connection = connect(own, source);
        WorkspaceTestFixtures.selectRepositories(own, RepositorySelection.ALL);
        connect(shared, source);
        Project excluded = repository(source, NATIVE_ID, NAME);
        Project sibling = repository(source, NATIVE_ID + 1, "shared-org/allowed-sibling");
        monitor(shared, NATIVE_ID);
        assertThat(WorkspaceTestFixtures.selectionOf(own.getId())).isEqualTo(RepositorySelection.ALL);
        assertThat(monitorAllowed(own, connection.getId(), List.of(excluded, sibling)))
                .isEqualTo(2);

        fixtureSql
                .asWorkspaceCaller(monitorService)
                .removeRepositoryFromMonitor(own.getWorkspaceSlug(), connection.getId(), NAME);

        assertThat(connected.findByWorkspaceIdAndConnectionIdAndPathWithNamespaceIgnoreCase(
                        own.getId(), WorkspaceTestFixtures.sourceId(own.getId()), NAME))
                .isEmpty();
        assertThat(projects.findById(excluded.getId())).isPresent();
        assertThat(followed(own)).extracting(Project::getId).containsExactly(sibling.getId());

        Project newlyDiscovered = repository(source, NATIVE_ID + 2, "shared-org/new-sibling");
        Workspace current = workspaces.findById(own.getId()).orElseThrow();
        var reported = projects.findAllById(List.of(excluded.getId(), sibling.getId(), newlyDiscovered.getId()));

        int created = monitorAllowed(current, connection.getId(), reported);

        assertSoftly(softly -> {
            softly.assertThat(connected.findByWorkspaceIdAndConnectionIdAndPathWithNamespaceIgnoreCase(
                            own.getId(), WorkspaceTestFixtures.sourceId(own.getId()), NAME))
                    .as("Stop monitoring must survive an independent later ALL discovery")
                    .isEmpty();
            softly.assertThat(created)
                    .as("only the newly discovered allowed sibling is added")
                    .isEqualTo(1);
            softly.assertThat(followed(own))
                    .extracting(Project::getId)
                    .as("this workspace keeps its allowed sources without regaining the excluded source")
                    .containsExactlyInAnyOrder(sibling.getId(), newlyDiscovered.getId());
            softly.assertThat(connected.findByWorkspaceIdAndConnectionIdAndPathWithNamespaceIgnoreCase(
                            shared.getId(), WorkspaceTestFixtures.sourceId(shared.getId()), NAME))
                    .as("another workspace keeps its legitimate shared-source monitor")
                    .isPresent();
            softly.assertThat(projects.findById(excluded.getId())).isPresent();
            softly.assertThat(WorkspaceTestFixtures.selectionOf(own.getId()))
                    .as("Stop monitoring must preserve ALL mode for siblings and future projects")
                    .isEqualTo(RepositorySelection.ALL);
        });
    }

    @Test
    void shouldRestoreAStoppedGitLabProjectWhenItIsExplicitlyAddedAgain() {
        ProviderUser owner = persistUser("include-owner");
        Workspace own = workspace("included-project", owner);
        Workspace shared = workspace("retained-project", owner);
        IdentityProvider source = provider("https://include.example.test");
        Connection connection = connect(own, source);
        WorkspaceTestFixtures.selectRepositories(own, RepositorySelection.ALL);
        connect(shared, source);
        Project included = repository(source, NATIVE_ID, NAME);
        Project sibling = repository(source, NATIVE_ID + 1, "shared-org/allowed-sibling");
        monitor(shared, NATIVE_ID);
        assertThat(monitorAllowed(own, connection.getId(), List.of(included, sibling)))
                .isEqualTo(2);
        long siblingMonitorId = connected
                .findByWorkspaceIdAndConnectionIdAndPathWithNamespaceIgnoreCase(
                        own.getId(), WorkspaceTestFixtures.sourceId(own.getId()), sibling.getPathWithNamespace())
                .orElseThrow()
                .getId();

        fixtureSql
                .asWorkspaceCaller(monitorService)
                .removeRepositoryFromMonitor(own.getWorkspaceSlug(), connection.getId(), NAME);
        assertThat(connected.findByWorkspaceIdAndConnectionIdAndPathWithNamespaceIgnoreCase(
                        own.getId(), WorkspaceTestFixtures.sourceId(own.getId()), NAME))
                .isEmpty();
        when(clients.forScope(eq(own.getId()), any()))
                .thenReturn(projectClient(
                        source.getServerUrl(),
                        new ArrayDeque<>(List.of(projectResponse(source.getServerUrl(), NATIVE_ID)))));

        fixtureSql
                .asWorkspaceCaller(monitorService)
                .addRepositoryToMonitor(own.getWorkspaceSlug(), connection.getId(), NAME);

        assertThat(connected.findByWorkspaceIdAndConnectionIdAndPathWithNamespaceIgnoreCase(
                        own.getId(), WorkspaceTestFixtures.sourceId(own.getId()), NAME))
                .hasValueSatisfying(
                        restored -> assertThat(restored.getNativeId()).isEqualTo(NATIVE_ID));
        assertThat(connected.findById(siblingMonitorId)).isPresent();
        assertThat(connected.findByWorkspaceIdAndConnectionIdAndPathWithNamespaceIgnoreCase(
                        shared.getId(), WorkspaceTestFixtures.sourceId(shared.getId()), NAME))
                .isPresent();
        assertThat(followed(own))
                .extracting(Project::getId)
                .containsExactlyInAnyOrder(included.getId(), sibling.getId());
        assertThat(WorkspaceTestFixtures.selectionOf(own.getId())).isEqualTo(RepositorySelection.ALL);
    }

    @Test
    @WithMentorUser
    void shouldExposeOnlyTheConnectedInstanceWhenNamesAndNativeIdsCollide() {
        ProviderUser caller = persistUser("mentor");
        Workspace own = workspace("source-a", caller);
        Workspace other = workspace("source-b", caller);
        IdentityProvider first = provider("HTTPS://A.example.test:443/");
        IdentityProvider second = provider("https://b.example.test");
        connect(own, first);
        connect(other, second);
        Project mine = repository(first, NATIVE_ID, NAME);
        Project theirs = repository(second, NATIVE_ID, NAME);
        var ownMonitor = monitor(own, NATIVE_ID);
        var otherMonitor = monitor(other, NATIVE_ID);

        assertThat(followed(own)).extracting(Project::getId).containsExactly(mine.getId());
        assertThat(followed(other)).extracting(Project::getId).containsExactly(theirs.getId());
        GitLabIssue ownWork = issue(mine);
        GitLabIssue foreignWork = issue(theirs);
        ItemRef ownItem = item(own, ownWork, ownMonitor.getConnectionId());
        ItemRef foreignItem = item(other, foreignWork, otherMonitor.getConnectionId());
        assertWorkFacts(ownItem);
        assertWorkFacts(foreignItem);
        assertNoWorkFacts(
                new ItemRef(own.getId(), foreignItem.itemId(), foreignItem.kind(), ownMonitor.getConnectionId()));
        assertNoWorkFacts(new ItemRef(other.getId(), ownItem.itemId(), ownItem.kind(), otherMonitor.getConnectionId()));
    }

    @Test
    @WithMentorUser
    void shouldExposeNoRepositoryWhenTheWorkspaceHasNoSourceConnection() {
        Workspace workspace = workspace("unconnected", persistUser("mentor"));
        IdentityProvider source = provider("https://unconnected.example.test");
        Project repository = repository(source, NATIVE_ID, NAME);
        var ended = connect(workspace, source);
        var grant = monitor(workspace, NATIVE_ID);
        var work = item(workspace, issue(repository), grant.getConnectionId());
        ConnectionFixtures.end(connectionLifecycle, ended);
        assertThat(followed(workspace)).isEmpty();
        assertNoWorkFacts(work);
    }

    @Test
    @WithMentorUser
    void shouldHideMonitoredWorkWhileDisconnectedAndShowItAgainAfterAReconnect() {
        Workspace workspace = workspace("default-source", persistUser("mentor"));
        IdentityProvider source = provider("https://default.example.test");
        Project mine = repository(source, NATIVE_ID, NAME);
        repository(provider("https://enterprise.example.test"), NATIVE_ID, NAME);
        Connection active = connect(workspace, source);
        var grant = monitor(workspace, NATIVE_ID);
        var work = item(workspace, issue(mine), grant.getConnectionId());
        assertWorkFacts(work);

        ConnectionFixtures.end(connectionLifecycle, active);
        assertThat(followed(workspace)).isEmpty();
        assertNoWorkFacts(work);
        ConnectionFixtures.connect(
                connectionLifecycle, connections.findById(active.getId()).orElseThrow());
        assertWorkFacts(work);
    }

    @Test
    void shouldNameTheUsableWorkspacesOfSeveralRepositoriesOfOneProvider() {
        ProviderUser owner = persistUser("scopes-owner");
        IdentityProvider source = provider("https://scopes.example.test");
        IdentityProvider foreign = provider("https://foreign-scopes.example.test");
        Workspace first = workspace("scopes-first", owner);
        Workspace second = workspace("scopes-second", owner);
        Workspace refused = workspace("scopes-refused", owner);
        Workspace elsewhere = workspace("scopes-elsewhere", owner);
        var firstSource = connect(first, source);
        var secondSource = connect(second, source);
        Connection refusedByProvider = connect(refused, source);
        ConnectionFixtures.report(refusedByProvider, ConnectionProblemType.CREDENTIAL_REFUSED, Instant.now());
        connections.saveAndFlush(refusedByProvider);
        connect(elsewhere, foreign);
        monitor(first, NATIVE_ID);
        monitor(elsewhere, NATIVE_ID);
        monitor(second, NATIVE_ID + 1);
        monitor(refused, NATIVE_ID + 2);

        assertThat(repositoryScopes.getActiveScopesForRepositories(
                        Objects.requireNonNull(source.getId()),
                        List.of(NATIVE_ID, NATIVE_ID + 1, NATIVE_ID + 2, NATIVE_ID + 3)))
                .containsOnly(
                        Map.entry(
                                NATIVE_ID,
                                List.of(new RepositoryScopeProvider.Scope(first.getId(), firstSource.getId()))),
                        Map.entry(
                                NATIVE_ID + 1,
                                List.of(new RepositoryScopeProvider.Scope(second.getId(), secondSource.getId()))));
    }

    @Test
    void shouldHealOnlyMonitorsOnTheRenamedRepositoriesProvider() {
        ProviderUser owner = persistUser("scope-owner");
        Workspace own = workspace("rename-a", owner);
        Workspace sameSource = workspace("rename-shared", owner);
        Workspace other = workspace("rename-b", owner);
        IdentityProvider first = provider("https://rename-a.example.test");
        IdentityProvider second = provider("https://rename-b.example.test");
        connect(own, first);
        connect(sameSource, first);
        connect(other, second);
        repository(first, NATIVE_ID, NAME);
        repository(second, NATIVE_ID, NAME);
        ConnectedProject mine = monitor(own, NATIVE_ID);
        ConnectedProject shared = monitor(sameSource, NATIVE_ID);
        ConnectedProject theirs = monitor(other, NATIVE_ID);

        syncTargets.reconcileSyncTargetsForRepository(
                Objects.requireNonNull(first.getId()), NATIVE_ID, "shared-org/renamed");

        assertThat(connected.findById(mine.getId()).orElseThrow().getPathWithNamespace())
                .isEqualTo("shared-org/renamed");
        assertThat(connected.findById(shared.getId()).orElseThrow().getPathWithNamespace())
                .isEqualTo("shared-org/renamed");
        assertThat(connected.findById(theirs.getId()).orElseThrow().getPathWithNamespace())
                .isEqualTo(NAME);
    }

    @Test
    void shouldNotReassignAMonitorByNameEvenWhenAnotherInstanceHasItsNumber() {
        Workspace workspace = workspace("repair", persistUser("repair-owner"));
        IdentityProvider own = provider("https://repair-a.example.test");
        IdentityProvider foreign = provider("https://repair-b.example.test");
        connect(workspace, own);
        repository(own, 9001L, NAME);
        Project foreignOld = repository(foreign, 701L, NAME);
        ConnectedProject monitor = monitor(workspace, 701L);
        syncTargets.reconcileSyncTargetIdentity(monitor.getId(), 9001L, NAME);
        assertThat(connected.findById(monitor.getId()).orElseThrow().getNativeId())
                .isEqualTo(701L);

        repository(own, 702L, "shared-org/reassigned");
        foreignOld.setPathWithNamespace("shared-org/previous");
        projects.saveAndFlush(foreignOld);
        repository(foreign, 702L, NAME);
        monitor.setNativeId(702L);
        connected.saveAndFlush(monitor);
        syncTargets.reconcileSyncTargetIdentity(monitor.getId(), 9001L, NAME);
        assertThat(connected.findById(monitor.getId()).orElseThrow().getNativeId())
                .isEqualTo(702L);
    }

    @Test
    void shouldNotInferAReplacementFromForeignRowsWithoutAConnectedSource() {
        Workspace workspace = workspace("unknown-repair", persistUser("unknown-owner"));
        var source = provider("https://unknown.example.test");
        repository(source, 701L, NAME);
        var ended = connect(workspace, source);
        ConnectedProject monitor = monitor(workspace, 701L);
        ConnectionFixtures.end(connectionLifecycle, ended);
        syncTargets.reconcileSyncTargetIdentity(monitor.getId(), 9001L, NAME);
        assertThat(connected.findById(monitor.getId()).orElseThrow().getNativeId())
                .isEqualTo(701L);
    }

    @Test
    @WithMentorUser
    void shouldDenyPendingAndRetiredSourcesAfterAWorkspaceReconnects() {
        Workspace workspace = workspace("reconnected", persistUser("mentor"));
        IdentityProvider old = provider("https://retired.example.test");
        IdentityProvider current = provider("https://current.example.test");
        Workspace sharedOld = workspace("retained-old-source", persistUser("retained-owner"));
        connect(sharedOld, old);
        monitor(sharedOld, NATIVE_ID);
        Project oldRepository = repository(old, NATIVE_ID, NAME);
        Project currentRepository = repository(current, NATIVE_ID, NAME);
        Connection pending = connections.saveAndFlush(new Connection(
                workspace.getId(), IntegrationKind.GITLAB, new GitLabConfig(old.getServerUrl(), 42L, null)));
        var previousMonitor =
                connected.saveAndFlush(ConnectedProjectFixtures.connected(workspace.getId(), oldRepository));
        assertThat(followed(workspace)).isEmpty();
        GitLabIssue oldWork = issue(oldRepository);
        assertThatThrownBy(() -> item(workspace, oldWork, previousMonitor.getConnectionId()))
                .as("a pending connection selects no work")
                .hasMessage("Connection changed");

        Connection active = ConnectionFixtures.connect(connectionLifecycle, pending);
        ItemRef retired = item(workspace, oldWork, active.getId());
        assertWorkFacts(retired);
        fixtureSql.asWorkspaceCaller(eraser).eraseWorkspaceScmMirror(workspace.getId());
        ConnectionFixtures.end(connectionLifecycle, active);
        connect(workspace, current);
        var currentMonitor = monitor(workspace, NATIVE_ID);
        assertThat(followed(workspace)).extracting(Project::getId).containsExactly(currentRepository.getId());
        assertWorkFacts(item(workspace, issue(currentRepository), currentMonitor.getConnectionId()));
        assertNoWorkFacts(retired);
    }

    @Test
    void shouldEraseOnlyTheExactOrphanAndKeepSharedAndForeignRepositories() {
        ProviderUser owner = persistUser("erase-owner");
        Workspace first = workspace("erase-a", owner);
        Workspace shared = workspace("erase-shared", owner);
        Workspace foreign = workspace("erase-b", owner);
        IdentityProvider source = provider("https://erase-a.example.test");
        IdentityProvider other = provider("https://erase-b.example.test");
        connect(first, source);
        connect(shared, source);
        connect(foreign, other);
        Project ownRepository = repository(source, NATIVE_ID, NAME);
        Project foreignRepository = repository(other, NATIVE_ID, NAME);
        monitor(first, NATIVE_ID);
        monitor(shared, NATIVE_ID);
        ConnectedProject foreignMonitor = monitor(foreign, NATIVE_ID);

        fixtureSql.asWorkspaceCaller(eraser).eraseWorkspaceScmMirror(first.getId());
        assertThat(projects.findById(ownRepository.getId())).isPresent();
        assertThat(projects.findById(foreignRepository.getId())).isPresent();

        fixtureSql.asWorkspaceCaller(eraser).eraseWorkspaceScmMirror(shared.getId());
        assertThat(projects.findById(ownRepository.getId())).isEmpty();
        assertThat(projects.findById(foreignRepository.getId())).isPresent();
        assertThat(connected.findById(foreignMonitor.getId()).orElseThrow().getPathWithNamespace())
                .isEqualTo(NAME);
    }

    @Test
    void shouldNotDeleteAnySameNamedMirrorWhenTheErasedMonitorHasNoSourceAuthority() {
        Workspace unknown = workspace("unknown-erase", persistUser("unknown-erase-owner"));
        Project first = repository(provider("https://unknown-erase-a.example.test"), NATIVE_ID, NAME);
        Project second = repository(provider("https://unknown-erase-b.example.test"), NATIVE_ID, NAME);
        var ended = connect(unknown, provider("https://unknown-erase-c.example.test"));
        ConnectedProject monitor = monitor(unknown, NATIVE_ID);
        ConnectionFixtures.end(connectionLifecycle, ended);
        fixtureSql.asWorkspaceCaller(eraser).eraseWorkspaceScmMirror(unknown.getId());
        assertThat(connected.findById(monitor.getId())).isEmpty();
        assertThat(projects.findById(first.getId())).isPresent();
        assertThat(projects.findById(second.getId())).isPresent();
    }

    @ParameterizedTest
    @CsvSource({"SELECTED,false", "SELECTED,true", "ALL,false"})
    void shouldRelateOnlyTheLinkedProjectsIssueAndOnlyWhenTheWorkspaceMayReferToIt(
            RepositorySelection selection, boolean monitorsLinkedProject) {
        ProviderUser owner = persistUser("links-owner");
        Workspace own = workspace("links-own", owner);
        Workspace holder = workspace("links-holder", owner);
        IdentityProvider source = provider("https://links.example.test");
        connect(own, source);
        WorkspaceTestFixtures.selectRepositories(own, selection);
        connect(holder, source);
        Project ownRepository = repository(source, 8101L, "shared-org/links-own");
        Project linkedRepository = repository(source, 8102L, "shared-org/links-linked");
        monitorOf(own, ownRepository);
        monitorOf(holder, linkedRepository);
        if (monitorsLinkedProject) monitorOf(own, linkedRepository);
        // Both projects number their issues from 1, so #5 and #6 exist in each.
        GitLabIssue linking = numberedIssue(ownRepository, 1, 810_101L);
        GitLabIssue ownFive = numberedIssue(ownRepository, 5, 810_105L);
        GitLabIssue ownSix = numberedIssue(ownRepository, 6, 810_106L);
        GitLabIssue linkedFive = numberedIssue(linkedRepository, 5, 810_205L);
        GitLabIssue linkedSix = numberedIssue(linkedRepository, 6, 810_206L);
        StoredWorkFixtures.blocks(holder.getId(), linkedFive.getId(), linkedSix.getId());
        GitLabProjectAdmission.ProjectRead read = OrganizationJobs.workspace(own.getId())
                .call(() -> projectAdmission.capture(own.getId(), ownRepository).orElseThrow());
        String links = """
                [{"iid":5,"project_id":8102,"link_type":"is_blocked_by"},
                 {"iid":6,"project_id":8102,"link_type":"blocks"}]
                """;
        // GitLab answers only for #1; the other issues fail their read and stay as they are.
        var dependencies = new GitLabIssueDependencySyncService(
                issues,
                projects,
                GitLabCallsFixture.answeredBy(
                        own.getId(),
                        source.getServerUrl(),
                        "glpat-test",
                        request -> Mono.just(
                                request.url().getPath().endsWith("/projects/8101/issues/1/links")
                                        ? ClientResponse.create(HttpStatus.OK)
                                                .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                                                .body(links)
                                                .build()
                                        : ClientResponse.create(HttpStatus.NOT_FOUND)
                                                .build())),
                issueIndex,
                projectAdmission);

        OrganizationJobs.workspace(own.getId())
                .run(() -> dependencies.syncDependenciesForRepository(own.getId(), ownRepository, read));

        assertSoftly(softly -> {
            softly.assertThat(blockerIds(own, linking))
                    .containsExactlyInAnyOrderElementsOf(
                            monitorsLinkedProject ? List.of(linkedFive.getId()) : List.of());
            softly.assertThat(blockerIds(holder, linkedSix)).containsExactly(linkedFive.getId());
            if (monitorsLinkedProject)
                softly.assertThat(blockerIds(own, linkedSix)).containsExactly(linking.getId());
            softly.assertThat(blockerIds(own, ownFive)).isEmpty();
            softly.assertThat(blockerIds(own, ownSix)).isEmpty();
            softly.assertThat(issues.findLive(linkedRepository.getId()))
                    .extracting(GitLabIssue::getId)
                    .containsExactlyInAnyOrder(linkedFive.getId(), linkedSix.getId());
            softly.assertThat(connected.findByWorkspaceIdAndConnectionIdAndPathWithNamespaceIgnoreCase(
                            holder.getId(),
                            WorkspaceTestFixtures.sourceId(holder.getId()),
                            linkedRepository.getPathWithNamespace()))
                    .isPresent();
        });
    }

    @ParameterizedTest
    @CsvSource({"SELECTED,REPORTED", "SELECTED,EMPTY", "SELECTED,NO_BODY", "ALL,REPORTED", "ALL,EMPTY", "ALL,NO_BODY"})
    void shouldKeepAnOutOfScopeEdgeAnotherWorkspaceStoredWhileClearingStaleInScopeEdges(
            RepositorySelection selection, String answer) {
        ProviderUser owner = persistUser("edges-owner");
        Workspace own = workspace("edges-own", owner);
        Workspace holder = workspace("edges-holder", owner);
        IdentityProvider source = provider("https://edges.example.test");
        connect(own, source);
        WorkspaceTestFixtures.selectRepositories(own, selection);
        connect(holder, source);
        WorkspaceTestFixtures.selectRepositories(holder, RepositorySelection.ALL);
        Project sourceA = repository(source, 8201L, "shared-org/edges-a");
        Project sourceB = repository(source, 8202L, "shared-org/edges-b");
        monitorOf(own, sourceA);
        monitorOf(holder, sourceA);
        monitorOf(holder, sourceB);
        GitLabIssue blocked = numberedIssue(sourceA, 1, 820_101L);
        GitLabIssue ownBlocker = numberedIssue(sourceA, 5, 820_105L);
        GitLabIssue sharedBlocker = numberedIssue(sourceB, 5, 820_205L);
        GitLabIssue sharedBlocked = numberedIssue(sourceB, 6, 820_206L);

        // The workspace that follows both projects stores the edges GitLab reports for A#1.
        OrganizationJobs.workspace(holder.getId())
                .run(() -> dependencyLinks(holder, source, 8201L, """
                        [{"iid":5,"project_id":8202,"link_type":"is_blocked_by"},
                         {"iid":5,"project_id":8201,"link_type":"is_blocked_by"},
                         {"iid":6,"project_id":8202,"link_type":"blocks"}]
                        """)
                        .syncDependenciesForRepository(
                                holder.getId(),
                                sourceA,
                                projectAdmission
                                        .capture(holder.getId(), sourceA)
                                        .orElseThrow()));
        assertThat(blockerIds(holder, blocked)).containsExactlyInAnyOrder(sharedBlocker.getId(), ownBlocker.getId());
        assertThat(blockerIds(holder, sharedBlocked)).containsExactly(blocked.getId());
        StoredWorkFixtures.blocks(own.getId(), ownBlocker.getId(), blocked.getId());

        // GitLab later drops A#1's link to A#5 and still reports B#5, or reports no links, or answers without a body.
        String links = switch (answer) {
            case "REPORTED" -> "[{\"iid\":5,\"project_id\":8202,\"link_type\":\"is_blocked_by\"}]";
            case "EMPTY" -> "[]";
            case "NO_BODY" -> null;
            default -> throw new IllegalArgumentException(answer);
        };
        OrganizationJobs.workspace(own.getId())
                .run(() -> dependencyLinks(own, source, 8201L, links)
                        .syncDependenciesForRepository(
                                own.getId(),
                                sourceA,
                                projectAdmission.capture(own.getId(), sourceA).orElseThrow()));

        // A missing response cannot withdraw the local edge. The other workspace has its own observations.
        assertSoftly(softly -> {
            softly.assertThat(blockerIds(own, blocked))
                    .containsExactlyInAnyOrderElementsOf(
                            answer.equals("NO_BODY") ? List.of(ownBlocker.getId()) : List.of());
            softly.assertThat(blockerIds(holder, blocked))
                    .containsExactlyInAnyOrder(sharedBlocker.getId(), ownBlocker.getId());
            softly.assertThat(blockerIds(holder, sharedBlocked)).containsExactly(blocked.getId());
            softly.assertThat(issues.findLive(sourceB.getId()))
                    .extracting(GitLabIssue::getId)
                    .containsExactlyInAnyOrder(sharedBlocker.getId(), sharedBlocked.getId());
            softly.assertThat(connected.findByWorkspaceIdAndConnectionIdAndPathWithNamespaceIgnoreCase(
                            holder.getId(),
                            WorkspaceTestFixtures.sourceId(holder.getId()),
                            sourceA.getPathWithNamespace()))
                    .isPresent();
            softly.assertThat(connected.findByWorkspaceIdAndConnectionIdAndPathWithNamespaceIgnoreCase(
                            holder.getId(),
                            WorkspaceTestFixtures.sourceId(holder.getId()),
                            sourceB.getPathWithNamespace()))
                    .isPresent();
        });
    }

    /**
     * The dependency sync over a GitLab that answers only for issue #1 of {@code projectId}: with {@code links}, or
     * with 204 and no body when {@code links} is null.
     */
    private GitLabIssueDependencySyncService dependencyLinks(
            Workspace reader, IdentityProvider source, long projectId, @Nullable String links) {
        return new GitLabIssueDependencySyncService(
                issues,
                projects,
                GitLabCallsFixture.answeredBy(
                        reader.getId(),
                        source.getServerUrl(),
                        "glpat-test",
                        request -> Mono.just(
                                !request.url().getPath().endsWith("/projects/" + projectId + "/issues/1/links")
                                        ? ClientResponse.create(HttpStatus.NOT_FOUND)
                                                .build()
                                        : links == null
                                                ? ClientResponse.create(HttpStatus.NO_CONTENT)
                                                        .build()
                                                : ClientResponse.create(HttpStatus.OK)
                                                        .header(
                                                                HttpHeaders.CONTENT_TYPE,
                                                                MediaType.APPLICATION_JSON_VALUE)
                                                        .body(links)
                                                        .build())),
                issueIndex,
                projectAdmission);
    }

    private List<Long> blockerIds(Workspace workspace, GitLabIssue issue) {
        return StoredWorkFixtures.blockers(workspace.getId(), issue.getId());
    }

    private ConnectedProject monitorOf(Workspace workspace, Project project) {
        return connected.saveAndFlush(ConnectedProjectFixtures.connected(workspace.getId(), project));
    }

    /** The stored projects that the workspace follows through its present connection. */
    private List<Project> followed(Workspace workspace) {
        long workspaceId = workspace.getId();
        long connectionId = WorkspaceTestFixtures.sourceId(workspaceId);
        var active = connected.findActive(workspaceId, connectionId).stream()
                .map(ConnectedProject::getNativeId)
                .toList();
        return connected.findProjects(workspaceId, connectionId).stream()
                .filter(project -> active.contains(project.getNativeId()))
                .toList();
    }

    private List<@Nullable String> labelNames(Project project) {
        return PostgreSQLTestContainer.ownerJdbc()
                .query(
                        "SELECT name FROM gitlab.label WHERE project_id = ?",
                        (row, number) -> row.getString(1),
                        project.getId());
    }

    private List<@Nullable String> milestoneTitles(Project project) {
        return PostgreSQLTestContainer.ownerJdbc()
                .query(
                        "SELECT title FROM gitlab.milestone WHERE project_id = ?",
                        (row, number) -> row.getString(1),
                        project.getId());
    }

    private GitLabIssue numberedIssue(Project repository, int number, long nativeId) {
        GitLabIssue issue = new GitLabIssue();
        issue.setServerId(repository.getServerId());
        issue.setProject(repository);
        issue.setNativeId(nativeId);
        issue.setIid(number);
        issue.setTitle("Issue " + number);
        issue.setUpdatedAt(Instant.now());
        issue.setState(GitLabIssue.State.OPENED);
        issue.setWebUrl(repository.getWebUrl() + "/issues/" + number);
        return issues.saveAndFlush(issue);
    }

    private Workspace workspace(String slug, ProviderUser owner) {
        return createWorkspace(slug, slug, "shared-org", AccountType.ORG, owner);
    }

    private int monitorAllowed(Workspace workspace, long connectionId, List<Project> reported) {
        return OrganizationJobs.workspace(workspace.getId())
                .call(() -> gitLabMonitors.monitorAllowed(workspace.getId(), connectionId, reported));
    }

    /** A job of this workspace on another thread. */
    private static <T> Callable<T> job(Workspace workspace, Callable<T> task) {
        return OrganizationJobs.captureCall(
                () -> OrganizationJobs.workspace(workspace.getId()).call(task::call));
    }

    private List<Long> stoppedIds(Workspace workspace) {
        return fixtureSql.asWorkspaceCaller(stops).find(workspace.getId()).orElseThrow().stops().stream()
                .map(ActiveGitLabStops.Stop::nativeId)
                .toList();
    }

    private IdentityProvider provider(String url) {
        return gitProviderRepository.saveAndFlush(new IdentityProvider(IdentityProviderType.GITLAB, url));
    }

    private Connection connect(Workspace workspace, IdentityProvider provider) {
        servers.put(workspace.getId(), Objects.requireNonNull(provider.getId()));
        Connection unsaved = new Connection(
                workspace.getId(), IntegrationKind.GITLAB, new GitLabConfig(provider.getServerUrl(), 42L, null));
        ConnectionFixtures.confirmRoot(
                unsaved,
                new Connection.Root(42L, AccountType.ORG, Objects.requireNonNull(workspace.getAccountLogin()), null));
        // A synthetic token, so an explicit Add can ask GitLab.
        String token = "synthetic-token-" + workspace.getWorkspaceSlug();
        unsaved.setCredentials(new BearerToken(token, null), credentialConverter);
        Connection connection = connections.saveAndFlush(unsaved);
        // The Add takes the access first. Its client answers as each test arranged this workspace's client.
        long workspaceId = workspace.getId();
        var access = mock(GitLabCalls.Access.class);
        when(gitlab.ofWorkspace(eq(workspaceId), any(ConnectionFencingToken.class)))
                .thenReturn(access);
        when(access.graphQl(any())).thenAnswer(invocation -> clients.forScope(workspaceId, invocation.getArgument(0)));
        return ConnectionFixtures.connect(connectionLifecycle, connection);
    }

    private Project repository(IdentityProvider provider, long nativeId, String name) {
        Project repository = new Project();
        repository.setServerId(Objects.requireNonNull(provider.getId()));
        repository.setNativeId(nativeId);
        repository.setPathWithNamespace(name);
        repository.setName(name.substring(name.lastIndexOf('/') + 1));
        repository.setWebUrl(provider.getServerUrl() + "/" + name);
        repository.setDefaultBranch("main");
        return projects.saveAndFlush(repository);
    }

    /** The workspace follows the id at {@link #NAME}, also when no project with that id is stored. */
    private ConnectedProject monitor(Workspace workspace, long nativeId) {
        var project = new Project();
        project.setServerId(Objects.requireNonNull(servers.get(workspace.getId())));
        project.setNativeId(nativeId);
        project.setPathWithNamespace(NAME);
        return monitorOf(workspace, project);
    }

    private GitLabIssue issue(Project repository) {
        GitLabIssue issue = new GitLabIssue();
        issue.setServerId(repository.getServerId());
        issue.setProject(repository);
        issue.setNativeId(7L);
        issue.setIid(7);
        issue.setTitle("Captured work");
        issue.setState(GitLabIssue.State.OPENED);
        issue.setWebUrl(repository.getWebUrl() + "/issues/7");
        return issues.saveAndFlush(issue);
    }

    private void assertWorkFacts(ItemRef work) {
        assertThat(OrganizationJobs.workspace(work.workspaceId())
                        .call(() -> sourceAccess.permits(work, SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY)))
                .isTrue();
    }

    private void assertNoWorkFacts(ItemRef work) {
        assertThat(OrganizationJobs.workspace(work.workspaceId())
                        .call(() -> sourceAccess.permits(work, SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY)))
                .isFalse();
    }

    private ItemRef item(Workspace workspace, GitLabIssue issue, long connectionId) {
        var sourceRepository = Objects.requireNonNull(issue.getProject());
        var repository = StoredWorkFixtures.selectPlace(workspace.getId(), connectionId, sourceRepository.getId());
        return StoredWorkFixtures.selectWork(workspace.getId(), repository.itemId(), issue.getId());
    }

    /**
     * The scope sync with the issue sync and no other GitLab sync service. Each project's metadata answers from its
     * stored row, so the provider reads that the test holds are the issue reads.
     */
    private GitLabScopeSync scopeSyncWithIssuesOnly(Project... stored) {
        var metadataSync = mock(GitLabProjectSyncService.class);
        for (Project repository : stored) {
            var metadata = new GitLabProjectResponse(
                    "gid://gitlab/Project/" + repository.getNativeId(),
                    repository.getPathWithNamespace(),
                    Objects.requireNonNull(repository.getName()),
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null);
            when(metadataSync.fetchProjectById(anyLong(), eq(repository.getNativeId())))
                    .thenReturn(Optional.of(metadata));
            when(metadataSync.persistProject(eq(metadata), anyLong(), any())).thenReturn(Optional.of(repository));
        }
        var repositorySync = new GitLabRepositorySync(
                syncTargets,
                projects,
                beans.getBean(ConnectedProjectRepository.class),
                mock(GitLabGraphQlClientProvider.class),
                beans.getBean(RepositorySources.class),
                metadataSync,
                projectAdmission,
                beans.getBean(GitLabReadProgress.class),
                null,
                null,
                issueSync,
                null,
                null,
                null,
                null,
                null,
                null,
                null);
        return new GitLabScopeSync(
                syncTargets,
                beans.getBean(SyncContextProvider.class),
                mock(GitLabDeletionSweepService.class),
                mock(GitLabOrganizationLinkService.class),
                gitLabMonitors,
                beans.getBean(WorkspaceLookup.class),
                repositorySync,
                null,
                null,
                null,
                null);
    }

    /** The historical backfill with the issue sync and no merge request sync. */
    private GitLabHistoricalBackfillService backfillWithIssuesOnly() {
        return new GitLabHistoricalBackfillService(
                syncTargets,
                projects,
                beans.getBean(RepositorySources.class),
                issueSync,
                null,
                beans.getBean(SyncSchedulerProperties.class),
                beans.getBean(MergeRequestRepository.class),
                issues,
                projectAdmission);
    }
}
