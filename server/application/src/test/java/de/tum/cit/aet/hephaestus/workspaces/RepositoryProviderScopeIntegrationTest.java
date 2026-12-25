package de.tum.cit.aet.hephaestus.workspaces;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.SoftAssertions.assertSoftly;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderFixtures;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLifecycle;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProblemRecorder;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProblemType;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionSettings;
import de.tum.cit.aet.hephaestus.connections.connection.ReplaceToken;
import de.tum.cit.aet.hephaestus.connections.connection.encryption.CredentialBundleConverter;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEvent;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.provider.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.connections.provider.github.connection.GitHubAppConfig;
import de.tum.cit.aet.hephaestus.connections.provider.github.connection.GitHubPatConfig;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.GitLabCalls;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.GitLabInstance;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.GitLabWebhookRoute;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.client.GitLabCallsFixture;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.client.GitLabClient;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.connection.GitLabConfig;
import de.tum.cit.aet.hephaestus.testconfig.OwnMock;
import de.tum.cit.aet.hephaestus.testconfig.ProviderEvents;
import de.tum.cit.aet.hephaestus.testconfig.TestEventAttempt;
import de.tum.cit.aet.hephaestus.testconfig.Unique;
import de.tum.cit.aet.hephaestus.testconfig.WithMentorUser;
import de.tum.cit.aet.hephaestus.work.activity.spi.ActivityLedgerRepair;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.evidence.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.work.item.ItemRepository;
import de.tum.cit.aet.hephaestus.work.scm.common.FragmentMergingDocumentSource;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.Issue;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.IssueRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemSourceAccess;
import de.tum.cit.aet.hephaestus.work.scm.domain.label.Label;
import de.tum.cit.aet.hephaestus.work.scm.domain.label.LabelRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.milestone.Milestone;
import de.tum.cit.aet.hephaestus.work.scm.domain.milestone.MilestoneRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequestRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.common.GitLabGraphQlClientProvider;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.common.graphql.GitLabProjectResponse;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.issue.GitLabIssueSyncService;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.issuedependency.GitLabIssueDependencySyncService;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.label.GitLabLabelSyncService;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.milestone.GitLabMilestoneSyncService;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.repository.GitLabProjectSyncService;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.sync.GitLabDeletionSweepService;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.sync.GitLabRepositorySync;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.sync.GitLabScopeSync;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.sync.backfill.GitLabHistoricalBackfillService;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.workspace.ActiveGitLabStops;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.workspace.GitLabEventInterceptor;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.workspace.GitLabOrganizationLinkService;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.workspace.GitLabProjectAdmission;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.workspace.GitLabRepositoryMonitors;
import de.tum.cit.aet.hephaestus.work.scm.workspace.ScmWorkspaceContentEraser;
import de.tum.cit.aet.hephaestus.work.scm.workspace.WorkspaceRepositoryMonitorService;
import de.tum.cit.aet.hephaestus.work.scm.workspace.WorkspaceRepositoryMonitorService.RepositoryRemoval;
import de.tum.cit.aet.hephaestus.work.scm.workspace.gitlab.GitLabRepositorySelectionService;
import de.tum.cit.aet.hephaestus.work.scm.workspace.gitlab.GitLabStoppedProjectService;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.ItemRegistration;
import de.tum.cit.aet.hephaestus.work.spi.SyncResult;
import de.tum.cit.aet.hephaestus.work.spi.SyncTargetProvider.SyncType;
import de.tum.cit.aet.hephaestus.work.sync.SyncJobType;
import de.tum.cit.aet.hephaestus.work.workspace.adapter.RepositorySyncTargets;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspaces.resource.SyncSchedulerProperties;
import de.tum.cit.aet.hephaestus.workspaces.spi.RepositoryScopeProvider;
import de.tum.cit.aet.hephaestus.workspaces.spi.StoppedRepositories;
import de.tum.cit.aet.hephaestus.workspaces.spi.SyncContextProvider;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceLookup;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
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
import org.springframework.context.ApplicationContext;
import org.springframework.core.io.ClassPathResource;
import org.springframework.graphql.client.ClientGraphQlRequest;
import org.springframework.graphql.client.ClientGraphQlResponse;
import org.springframework.graphql.client.GraphQlClientInterceptor;
import org.springframework.graphql.client.HttpGraphQlClient;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

class RepositoryProviderScopeIntegrationTest extends AbstractWorkspaceIntegrationTest {
    /** Tests of other classes have repositories at the same providers, so the names and ids belong to one test. */
    private final String name = Unique.name("shared-org/shared-repo");

    private final long nativeId = Unique.id();
    private final long secondId = Unique.id();
    private final long thirdId = Unique.id();
    private final long fourthId = Unique.id();

    @Autowired
    private RepositoryRepository repositories;

    @Autowired
    private RepositoryToMonitorRepository monitors;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private ConnectionLifecycle connectionLifecycle;

    @Autowired
    private ConnectionProblemRecorder problems;

    @Autowired
    private ConnectionSettings connectionSettings;

    @Autowired
    private ActiveGitLabStops stops;

    @Autowired
    private RepositorySyncTargets syncTargets;

    @Autowired
    private RepositoryScopeProvider repositoryScopes;

    @Autowired
    private ItemIndexService itemWriter;

    @Autowired
    private ItemRepository itemRows;

    @Autowired
    private GitLabStoppedProjectService stoppedProjects;

    @Autowired
    private ScmItemSourceAccess sourceAccess;

    @Autowired
    private IssueRepository issues;

    @Autowired
    private ScmWorkspaceContentEraser eraser;

    @Autowired
    private WorkspaceRepositoryMonitorService monitorService;

    @Autowired
    private GitLabRepositorySelectionService selectionService;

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
    private LabelRepository labels;

    @Autowired
    private MilestoneRepository milestones;

    @Autowired
    private GitLabEventInterceptor eventInterceptor;

    @Autowired
    private GitLabProjectAdmission projectAdmission;

    @Autowired
    private ApplicationContext beans;

    @Autowired
    private GitLabProjectSyncService projects;

    @Autowired
    private GitLabInstance gitLabInstance;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private CredentialBundleConverter credentialConverter;

    @Autowired
    private ReplaceToken tokenReplacement;

    @OwnMock
    private GitLabGraphQlClientProvider clients;

    @OwnMock
    private GitLabClient gitlab;

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldDiscardHeldIssueResponseAfterStopWithoutBlockingAllowedSibling(boolean reinclude) throws Exception {
        User owner = persistUser("held-owner");
        Workspace own = workspace("held-project", owner);
        own.setRepositorySelection(RepositorySelection.ALL);
        workspaces.saveAndFlush(own);
        Workspace other = workspace("held-shared", owner);
        IdentityProvider source = provider("https://held.example.test");
        long sourceProviderId = Objects.requireNonNull(source.getId());
        connect(own, source);
        connect(other, source);
        Repository stopped = repository(source, nativeId, name);
        Repository sibling = repository(source, secondId, "shared-org/healthy-sibling");
        monitor(other, nativeId);
        gitLabMonitors.monitorAllowed(own, List.of(stopped, sibling));
        long oldMonitorId = monitors.findByWorkspaceIdAndNameWithOwner(own.getId(), name)
                .orElseThrow()
                .getId();

        CountDownLatch requested = new CountDownLatch(1);
        CompletableFuture<String> held = new CompletableFuture<>();
        when(clients.forScope(eq(own.getId()), any()))
                .thenReturn(heldProjectClient(
                        requested,
                        held,
                        source.getServerUrl(),
                        issueResponse(source.getServerUrl(), "shared-org/healthy-sibling", 99002)));
        var scopeSync = scopeSyncWithIssuesOnly(stopped, sibling);
        try (var executor = Executors.newSingleThreadExecutor()) {
            var result = executor.submit(() -> scopeSync.syncIfActive(own.getId(), null, SyncJobType.INITIAL));
            try {
                assertThat(requested.await(10, TimeUnit.SECONDS))
                        .as("provider read began before Stop")
                        .isTrue();
                monitorService.removeRepositoryFromMonitor(own.getWorkspaceSlug(), name);
                if (reinclude) monitorService.addRepositoryToMonitor(own.getWorkspaceSlug(), name);
                held.complete(issueResponse(source.getServerUrl(), name, 99001));

                assertThat(result.get(30, TimeUnit.SECONDS))
                        .as("the scope could sync")
                        .isTrue();
                assertSoftly(softly -> {
                    softly.assertThat(issues.findAllIssuesByRepositoryId(stopped.getId()))
                            .isEmpty();
                    softly.assertThat(issues.findAllIssuesByRepositoryId(sibling.getId()))
                            .extracting(Issue::getTitle)
                            .containsExactly("Healthy sibling issue");
                    softly.assertThat(userRepository.findByLoginAndProviderId("late-excluded-author", sourceProviderId))
                            .isEmpty();
                    softly.assertThat(monitors.findById(oldMonitorId)).isEmpty();
                    softly.assertThat(monitors.findByWorkspaceIdAndNameWithOwner(other.getId(), name))
                            .isPresent();
                });
                if (reinclude) {
                    var fresh = monitors.findByWorkspaceIdAndNameWithOwner(own.getId(), name)
                            .orElseThrow();
                    assertThat(fresh.getId()).isNotEqualTo(oldMonitorId);
                    var target = syncTargets.findSyncTargetById(fresh.getId()).orElseThrow();
                    assertThat(target.lastIssuesSyncedAt()).isNull();
                    assertThat(target.lastFullSyncAt()).isNull();
                }
                var healthy = monitors.findByWorkspaceIdAndNameWithOwner(own.getId(), sibling.getNameWithOwner())
                        .orElseThrow();
                assertThat(syncTargets
                                .findSyncTargetById(healthy.getId())
                                .orElseThrow()
                                .lastIssuesSyncedAt())
                        .isNotNull();
            } finally {
                held.complete(issueResponse(source.getServerUrl(), name, 99001));
                result.cancel(true);
            }
        }
    }

    @Test
    void shouldDiscardHeldBackfillResponseAfterReincludeWithoutAdvancingReplacement() throws Exception {
        User owner = persistUser("held-backfill-owner");
        Workspace own = workspace("held-backfill", owner);
        own.setRepositorySelection(RepositorySelection.ALL);
        workspaces.saveAndFlush(own);
        Workspace other = workspace("held-backfill-shared", owner);
        IdentityProvider source = provider("https://backfill-held.example.test");
        connect(own, source);
        connect(other, source);
        Repository stopped = repository(source, nativeId, name);
        Repository sibling = repository(source, secondId, "shared-org/healthy-sibling");
        monitor(other, nativeId);
        gitLabMonitors.monitorAllowed(own, List.of(stopped, sibling));
        var original = monitors.findByWorkspaceId(own.getId());
        for (var target : original) syncTargets.updateSyncTimestamp(target.getId(), SyncType.ISSUES, Instant.EPOCH);
        long oldMonitorId = monitors.findByWorkspaceIdAndNameWithOwner(own.getId(), name)
                .orElseThrow()
                .getId();

        CountDownLatch requested = new CountDownLatch(1);
        CompletableFuture<String> held = new CompletableFuture<>();
        when(clients.forScope(eq(own.getId()), any()))
                .thenReturn(heldProjectClient(
                        requested,
                        held,
                        source.getServerUrl(),
                        issueResponse(source.getServerUrl(), "shared-org/healthy-sibling", 99002)));
        var backfill = backfillWithIssuesOnly();
        try (var executor = Executors.newSingleThreadExecutor()) {
            var result = executor.submit(() -> backfill.runBackfillPass(own.getId(), null));
            try {
                assertThat(requested.await(10, TimeUnit.SECONDS)).isTrue();
                monitorService.removeRepositoryFromMonitor(own.getWorkspaceSlug(), name);
                monitorService.addRepositoryToMonitor(own.getWorkspaceSlug(), name);
                held.complete(issueResponse(source.getServerUrl(), name, 99001));

                assertThat(result.get(30, TimeUnit.SECONDS)).isEqualTo(1);
                assertThat(issues.findAllIssuesByRepositoryId(stopped.getId())).isEmpty();
                assertThat(issues.findAllIssuesByRepositoryId(sibling.getId())).hasSize(1);
                assertThat(monitors.findById(oldMonitorId)).isEmpty();
                var replacement = monitors.findByWorkspaceIdAndNameWithOwner(own.getId(), name)
                        .orElseThrow();
                var fresh = syncTargets.findSyncTargetById(replacement.getId()).orElseThrow();
                assertThat(fresh.issueSyncCursor()).isNull();
                assertThat(fresh.issueBackfillCheckpoint()).isNull();
                assertThat(fresh.lastIssuesSyncedAt()).isNull();
                assertThat(fresh.lastFullSyncAt()).isNull();
                assertThat(replacement.getHistoricalBackfillSyncError()).isNull();
            } finally {
                held.complete(issueResponse(source.getServerUrl(), name, 99001));
                result.cancel(true);
            }
        }
    }

    @Test
    void shouldKeepTheNativeStopBeforeProjectPersistenceAndPermitUnrelatedPathReuse() {
        Workspace own = workspace("unresolved-stop", persistUser("unresolved-owner"));
        own.setRepositorySelection(RepositorySelection.ALL);
        workspaces.saveAndFlush(own);
        String origin = gitLabInstance.defaultServerUrl();
        IdentityProvider source = gitProviderRepository
                .findByTypeAndServerUrl(IdentityProviderType.GITLAB, origin)
                .orElseGet(() -> provider(origin));
        long sourceProviderId = Objects.requireNonNull(source.getId());
        connect(own, source);
        monitor(own, nativeId);
        monitorService.removeRepositoryFromMonitor(own.getWorkspaceSlug(), name);
        assertThat(repositories.findByNameWithOwnerAndProviderId(name, sourceProviderId))
                .isEmpty();
        var answers = new ArrayDeque<>(List.of(projectResponse(origin, nativeId), projectResponse(origin, secondId)));
        when(clients.forScope(eq(own.getId()), any())).thenReturn(projectClient(origin, answers));

        assertThat(projects.syncProject(own.getId(), name)).isEmpty();
        assertThat(repositories.findByNameWithOwnerAndProviderId(name, sourceProviderId))
                .isEmpty();
        assertThat(stoppedIds(own)).containsExactly(nativeId);

        var reused = projects.syncProject(own.getId(), name).orElseThrow();
        assertThat(reused.getNativeId()).isEqualTo(secondId);
        assertThat(repositories.findByNativeIdAndProviderId(nativeId, sourceProviderId))
                .isEmpty();
        assertThat(gitLabMonitors.monitorAllowed(
                        workspaces.findById(own.getId()).orElseThrow(), List.of(reused)))
                .isEqualTo(1);
        assertThat(monitors.findByWorkspaceIdAndNameWithOwner(own.getId(), name)
                        .orElseThrow()
                        .getNativeId())
                .isEqualTo(secondId);
    }

    @Test
    void shouldAddAnUnmirroredProjectWithoutClearingAnotherProjectsStop() {
        Workspace own = workspace("unrelated-pending-add", persistUser("unrelated-add-owner"));
        String origin = gitLabInstance.defaultServerUrl();
        IdentityProvider source = gitProviderRepository
                .findByTypeAndServerUrl(IdentityProviderType.GITLAB, origin)
                .orElseGet(() -> provider(origin));
        long providerId = Objects.requireNonNull(source.getId());
        connect(own, source);
        monitor(own, nativeId);
        monitorService.removeRepositoryFromMonitor(own.getWorkspaceSlug(), name);
        String addedPath = Unique.name("shared-org/new-project");
        // GitLab confirms the added project to this workspace's credential once, then cannot be asked again.
        var answers = new ArrayDeque<>(List.of("""
                {"data":{"project":{"id":"gid://gitlab/Project/%s","fullPath":"%s","name":"new-project",
                  "webUrl":"%s/%s","visibility":"private","group":null}}}
                """.formatted(secondId, addedPath, origin, addedPath)));
        when(clients.forScope(eq(own.getId()), any()))
                .thenReturn(projectClient(origin, answers))
                .thenThrow(new IllegalStateException("Canonical lookup unavailable"));

        monitorService.addRepositoryToMonitor(own.getWorkspaceSlug(), addedPath);

        assertThat(monitors.findByWorkspaceIdAndNameWithOwner(own.getId(), addedPath))
                .hasValueSatisfying(added -> assertThat(added.getNativeId()).isEqualTo(secondId));
        assertThat(repositories.findByNameWithOwnerAndProviderId(addedPath, providerId))
                .isEmpty();
        assertThatThrownBy(() -> monitorService.addRepositoryToMonitor(own.getWorkspaceSlug(), name))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("Canonical lookup unavailable");
        assertThat(stoppedIds(own)).containsExactly(nativeId);
        assertThat(monitors.findByWorkspaceIdAndNameWithOwner(own.getId(), name))
                .isEmpty();
    }

    @Test
    void shouldResolveExplicitReincludeAfterStopDeletesTheLastMirror() {
        Workspace own = workspace("orphan-reinclude", persistUser("orphan-include-owner"));
        String origin = gitLabInstance.defaultServerUrl();
        IdentityProvider source = gitProviderRepository
                .findByTypeAndServerUrl(IdentityProviderType.GITLAB, origin)
                .orElseGet(() -> provider(origin));
        connect(own, source);
        Repository stopped = repository(source, nativeId, name);
        monitor(own, nativeId);
        monitorService.removeRepositoryFromMonitor(own.getWorkspaceSlug(), name);
        assertThat(repositories.findById(stopped.getId())).isEmpty();
        var answers = new ArrayDeque<>(List.of(projectResponse(origin, nativeId), projectResponse(origin, nativeId)));
        when(clients.forScope(eq(own.getId()), any())).thenReturn(projectClient(origin, answers));

        monitorService.addRepositoryToMonitor(own.getWorkspaceSlug(), name);

        var current =
                monitors.findByWorkspaceIdAndNameWithOwner(own.getId(), name).orElseThrow();
        assertThat(current.getNativeId()).isEqualTo(nativeId);
        assertThat(stoppedIds(own)).isEmpty();
        Repository recreated = projects.syncProject(own.getId(), name).orElseThrow();
        assertThat(recreated.getId()).isNotEqualTo(stopped.getId());
        assertThat(recreated.getNativeId()).isEqualTo(nativeId);
        assertThat(repositories.findAllByWorkspaceMonitors(own.getId()))
                .extracting(Repository::getId)
                .containsExactly(recreated.getId());
    }

    @Test
    void shouldResolveExplicitReincludeAfterRemoveDeletesTheLastKeptMirror() {
        Workspace own = workspace("kept-reinclude", persistUser("kept-include-owner"));
        String origin = gitLabInstance.defaultServerUrl();
        IdentityProvider source = gitProviderRepository
                .findByTypeAndServerUrl(IdentityProviderType.GITLAB, origin)
                .orElseGet(() -> provider(origin));
        connect(own, source);
        Repository stopped = repository(source, nativeId, name);
        syncTargets.reconcileSyncTargetIdentity(monitor(own, nativeId).getId(), nativeId, name);
        long root = itemWriter
                .findSource(own.getId(), "scm.repository", stopped.getId())
                .orElseThrow()
                .itemId();
        monitorService.removeRepositoryFromMonitor(own.getWorkspaceSlug(), name);
        assertThat(repositories.findById(stopped.getId())).isPresent();
        var kept = stoppedProjects.getStoppedProjects(own.getId());
        assertThat(kept)
                .singleElement()
                .satisfies(project -> assertThat(project.repositoryItemId()).isEqualTo(String.valueOf(root)));

        stoppedProjects.removeStoppedProject(own.getId(), root, kept.getFirst().stopReceipt());
        assertThat(repositories.findById(stopped.getId())).isEmpty();
        var answers = new ArrayDeque<>(List.of(projectResponse(origin, nativeId), projectResponse(origin, nativeId)));
        when(clients.forScope(eq(own.getId()), any())).thenReturn(projectClient(origin, answers));

        monitorService.addRepositoryToMonitor(own.getWorkspaceSlug(), name);

        assertThat(monitors.findByWorkspaceIdAndNameWithOwner(own.getId(), name)
                        .orElseThrow()
                        .getNativeId())
                .isEqualTo(nativeId);
        assertThat(stoppedIds(own)).isEmpty();
        Repository recreated = projects.syncProject(own.getId(), name).orElseThrow();
        assertThat(recreated.getId()).isNotEqualTo(stopped.getId());
        assertThat(recreated.getNativeId()).isEqualTo(nativeId);
        // The removed item names the deleted source row, so the new row never reactivates it.
        assertThat(itemRows.findByIdAndWorkspaceId(root, own.getId())
                        .orElseThrow()
                        .getRemovedAt())
                .isNotNull();
        assertThat(stoppedProjects.getStoppedProjects(own.getId())).isEmpty();
    }

    @Test
    void shouldPreserveStopWhenAConfigWriterLoadedTheConnectionBeforeStop() throws Exception {
        User owner = persistUser("stale-config-owner");
        Workspace own = workspace("stale-config-stop", owner);
        Workspace other = workspace("stale-config-shared", owner);
        IdentityProvider source = provider("https://stale-config.example.test");
        Connection connection = connect(own, source);
        connect(other, source);
        repository(source, nativeId, name);
        monitor(own, nativeId);
        monitor(other, nativeId);
        CountDownLatch loaded = new CountDownLatch(1);
        CompletableFuture<Boolean> resume = new CompletableFuture<>();
        try (var executor = Executors.newSingleThreadExecutor()) {
            var writer = executor.submit(() -> transactions.execute(status -> {
                var cached = connections
                        .findByIdAndWorkspaceId(connection.getId(), own.getId())
                        .orElseThrow();
                assertThat(((GitLabConfig) cached.getConfig()).tokenMetadata()).isNull();
                assertThat(stoppedIds(own)).isEmpty();
                loaded.countDown();
                resume.join();
                return connectionSettings.update(
                        own.getId(),
                        IntegrationKind.GITLAB,
                        config -> ((GitLabConfig) config)
                                .withTokenMetadata(new ConnectionConfig.TokenMetadata(null, Instant.EPOCH, null)));
            }));
            try {
                assertThat(loaded.await(10, TimeUnit.SECONDS)).isTrue();
                monitorService.removeRepositoryFromMonitor(own.getWorkspaceSlug(), name);
                resume.complete(true);
                assertThat(writer.get(20, TimeUnit.SECONDS)).isPresent();
                var saved = (GitLabConfig)
                        connections.findById(connection.getId()).orElseThrow().getConfig();
                assertThat(saved.tokenMetadata())
                        .isEqualTo(new ConnectionConfig.TokenMetadata(null, Instant.EPOCH, null));
                assertThat(stoppedIds(own)).containsExactly(nativeId);
                assertThat(monitors.findByWorkspaceIdAndNameWithOwner(own.getId(), name))
                        .isEmpty();
            } finally {
                resume.complete(true);
                writer.cancel(true);
            }
        }
    }

    @Test
    void shouldKeepTheProjectSelectionWhenASyncTimestampWriterLoadedTheWorkspaceBeforeTheChange() throws Exception {
        User owner = persistUser("stale-selection-owner");
        Workspace own = workspace("stale-selection", owner);
        own.setRepositorySelection(RepositorySelection.ALL);
        workspaces.saveAndFlush(own);
        connect(own, provider("https://stale-selection.example.test"));
        monitor(own, nativeId);
        Instant syncedAt = Instant.parse("2026-10-22T08:00:00Z");
        CountDownLatch loaded = new CountDownLatch(1);
        CompletableFuture<Boolean> resume = new CompletableFuture<>();
        try (var executor = Executors.newSingleThreadExecutor()) {
            var sync = executor.submit(() -> transactions.executeWithoutResult(status -> {
                // The sync's transaction manages the workspace as it stood before the admin's change.
                Workspace cached = workspaces.findById(own.getId()).orElseThrow();
                assertThat(cached.getRepositorySelection()).isEqualTo(RepositorySelection.ALL);
                loaded.countDown();
                resume.join();
                syncTargets.updateUsersSyncTimestamp(own.getId(), syncedAt);
            }));
            try {
                assertThat(loaded.await(10, TimeUnit.SECONDS)).isTrue();
                assertThat(selectionService.updateGitLabRepositorySelection(
                                WorkspaceContext.fromWorkspace(own, null, null), RepositorySelection.SELECTED))
                        .isEqualTo(RepositorySelection.SELECTED);
                assertThat(workspaces
                                .findMonitorPolicy(own.getId())
                                .orElseThrow()
                                .getRepositorySelection())
                        .isEqualTo(RepositorySelection.SELECTED);
                resume.complete(true);
                sync.get(20, TimeUnit.SECONDS);

                assertThat(workspaces.findById(own.getId()).orElseThrow().getUsersSyncedAt())
                        .isEqualTo(syncedAt);
                assertThat(workspaces
                                .findMonitorPolicy(own.getId())
                                .orElseThrow()
                                .getRepositorySelection())
                        .isEqualTo(RepositorySelection.SELECTED);
            } finally {
                resume.complete(true);
                sync.cancel(true);
            }
        }
    }

    @Test
    void shouldRefuseAWithdrawnLabelWriteInItsOwnTransactionAndKeepTheSiblingAllowed() throws Exception {
        User owner = persistUser("held-label-owner");
        Workspace own = workspace("held-label", owner);
        Workspace other = workspace("held-label-shared", owner);
        IdentityProvider source = provider("https://label-held.example.test");
        connect(own, source);
        connect(other, source);
        Repository stopped = repository(source, nativeId, name);
        Repository sibling = repository(source, secondId, "shared-org/healthy-sibling");
        monitor(own, nativeId);
        monitor(other, nativeId);
        var allowed = new RepositoryToMonitor();
        allowed.setWorkspace(own);
        allowed.setNameWithOwner(sibling.getNameWithOwner());
        allowed.setNativeId(sibling.getNativeId());
        monitors.saveAndFlush(allowed);
        var requested = new CountDownLatch(1);
        var held = new CompletableFuture<String>();
        when(clients.forScope(eq(own.getId()), any()))
                .thenReturn(heldProjectClient(
                        requested,
                        held,
                        source.getServerUrl(),
                        inventoryResponse(secondId, SyncType.LABELS, 2, "Allowed label", false)));
        try (var executor = Executors.newSingleThreadExecutor()) {
            var result = executor.submit(() -> labelSync.syncLabelsForRepository(own.getId(), stopped));
            try {
                assertThat(requested.await(10, TimeUnit.SECONDS)).isTrue();
                monitorService.removeRepositoryFromMonitor(own.getWorkspaceSlug(), name);
                monitorService.addRepositoryToMonitor(own.getWorkspaceSlug(), name);
                held.complete(inventoryResponse(nativeId, SyncType.LABELS, 1, "Late label", false));
                assertThat(result.get(30, TimeUnit.SECONDS)).isEqualTo(SyncResult.completed(0));
                assertThat(labels.findAllByRepository_Id(stopped.getId())).isEmpty();
                assertThat(labelSync.syncLabelsForRepository(own.getId(), sibling))
                        .isEqualTo(SyncResult.completed(1));
                assertThat(labels.findAllByRepository_Id(sibling.getId()))
                        .extracting(Label::getName)
                        .containsExactly("Allowed label");
            } finally {
                held.complete(inventoryResponse(nativeId, SyncType.LABELS, 1, "Late label", false));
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
        Repository repository = repository(source, nativeId, name);
        monitor(own, nativeId);
        for (int iid : List.of(1, 3)) {
            String title = iid == 1 ? "Provider present" : "Actually stale";
            if (phase == SyncType.LABELS) {
                var label = new Label();
                label.setNativeId(1000L + iid);
                label.setProviderId(Objects.requireNonNull(source.getId()));
                label.setRepository(repository);
                label.setName(title);
                label.setColor("000000");
                labels.saveAndFlush(label);
            } else {
                var milestone = new Milestone();
                milestone.setNativeId(1000L + iid);
                milestone.setProviderId(Objects.requireNonNull(source.getId()));
                milestone.setRepository(repository);
                milestone.setNumber(iid);
                milestone.setTitle(title);
                milestone.setHtmlUrl(source.getServerUrl() + "/" + name + "/-/milestones/" + iid);
                milestone.setState(Milestone.State.OPEN);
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
                                    nativeId,
                                    phase,
                                    first ? 1 : 2,
                                    first ? "Provider present" : "New provider item",
                                    first))
                            .build());
                }))
                .build();
        when(clients.forScope(eq(own.getId()), any())).thenReturn(transport);
        SyncResult result = phase == SyncType.LABELS
                ? labelSync.syncLabelsForRepository(own.getId(), repository)
                : milestoneSync.syncMilestonesForRepository(own.getId(), repository);
        // The sync of the repository drops a result whose connection ended, so its status says nothing.
        if (renewed) assertThat(result).isEqualTo(SyncResult.completed(1));
        else assertThat(result.count()).isZero();
        List<String> titles = phase == SyncType.LABELS
                ? labels.findAllByRepository_Id(repository.getId()).stream()
                        .map(Label::getName)
                        .toList()
                : milestones.findAllByRepository_Id(repository.getId()).stream()
                        .map(Milestone::getTitle)
                        .toList();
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
        User owner = persistUser("held-project-event-owner");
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
        repository(source, nativeId, name);
        monitor(own, nativeId);
        monitor(other, nativeId);
        var requested = new CountDownLatch(1);
        var held = new CompletableFuture<ClientResponse>();
        String moved = "{\"data\":{\"projects\":{\"nodes\":[{\"id\":\"gid://gitlab/Project/" + nativeId + "\","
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
                                        .body(projectResponse(origin, nativeId))
                                        .build());
                            }
                            requested.countDown();
                            return Mono.fromFuture(held);
                        }))
                        .build());
        var headers = new LinkedHashMap<>(new GitLabWebhookRoute(
                        Objects.requireNonNull(connection.getId()),
                        own.getId(),
                        origin,
                        42L,
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        null)
                .headers());
        headers.put(ProviderEvent.ROUTE_LIFECYCLE, Long.toString(connection.getLifecycleGeneration()));
        ProviderEvent event = ProviderEvents.event(
                "gitlab.?connection." + connection.getId() + ".project",
                ("{\"event_name\":\"project_transfer\",\"project_id\":" + nativeId + "}")
                        .getBytes(StandardCharsets.UTF_8),
                headers);
        try (var executor = Executors.newSingleThreadExecutor()) {
            var handled = new AtomicBoolean();
            var attempt = new TestEventAttempt(event, TransactionOperations.withoutTransaction(), false);
            var result = executor.submit(() -> eventInterceptor.admit(own.getId(), attempt, () -> handled.set(true)));
            try {
                assertThat(requested.await(10, TimeUnit.SECONDS)).isTrue();
                monitorService.removeRepositoryFromMonitor(own.getWorkspaceSlug(), name);
                monitorService.addRepositoryToMonitor(own.getWorkspaceSlug(), name);
                long replacement = monitors.findByWorkspaceIdAndNameWithOwner(own.getId(), name)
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
                assertThat(monitors.findById(replacement)).isPresent();
                assertThat(syncTargets.isRepositoryUnavailable(own.getId(), replacement))
                        .isFalse();
                assertThat(monitors.findByWorkspaceIdAndNameWithOwner(other.getId(), name))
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

    private String projectResponse(String origin, long nativeId) {
        return """
                {"data":{"project":{"id":"gid://gitlab/Project/%s","fullPath":"%s","name":"shared-repo",
                  "webUrl":"%s/%s","visibility":"private","group":null}}}
                """.formatted(nativeId, name, origin, name);
    }

    private HttpGraphQlClient heldProjectClient(
            CountDownLatch requested, CompletableFuture<String> held, String origin, String siblingResponse) {
        var web = WebClient.builder()
                .exchangeFunction(request -> Mono.deferContextual(context -> {
                    String path = context.get("projectPath");
                    Mono<String> body;
                    if (Boolean.TRUE.equals(context.<Boolean>getOrDefault("projectLookup", false))) {
                        // An explicit Add confirms the project with this workspace's credential; only the sync is held.
                        body = Mono.just(projectResponse(origin, nativeId));
                    } else if (name.equals(path)) {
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
        GraphQlClientInterceptor projects = new GraphQlClientInterceptor() {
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
                .interceptor(projects)
                .build();
    }

    private String issueResponse(String origin, String path, long nativeId) {
        boolean excluded = name.equals(path);
        String author = excluded ? """
                {"id":"gid://gitlab/User/88001","username":"late-excluded-author","name":"Late author",
                 "avatarUrl":"https://example.test/avatar.png","webUrl":"https://example.test/late-author","bot":false}
                """ : "null";
        return """
                {"data":{"project":{"issues":{"count":1,"nodes":[
                  {"id":"gid://gitlab/Issue/%s","iid":"1","title":"%s","state":"opened","confidential":false,
                   "webUrl":"%s/%s/-/issues/1","createdAt":"2026-10-14T10:00:00Z","updatedAt":"2026-10-14T10:00:00Z",
                   "author":%s,"userNotesCount":0,"labels":{"nodes":[],"count":0},"assignees":{"nodes":[],"count":0}}
                ],"pageInfo":{"hasNextPage":false,"endCursor":null}}}}}
                """.formatted(nativeId, excluded ? "Withdrawn issue" : "Healthy sibling issue", origin, path, author);
    }

    @Test
    void shouldKeepAnExplicitlyStoppedGitLabProjectExcludedWhenAllDiscoveryReconcilesAgain() {
        User owner = persistUser("exclusion-owner");
        Workspace own = workspace("excluded-project", owner);
        own.setRepositorySelection(RepositorySelection.ALL);
        workspaces.saveAndFlush(own);
        Workspace shared = workspace("shared-project", owner);
        IdentityProvider source = provider("https://exclusion.example.test");
        connect(own, source);
        connect(shared, source);
        Repository excluded = repository(source, nativeId, name);
        Repository sibling = repository(source, secondId, "shared-org/allowed-sibling");
        monitor(shared, nativeId);
        assertThat(workspaces.findById(own.getId()).orElseThrow().getRepositorySelection())
                .isEqualTo(RepositorySelection.ALL);
        assertThat(gitLabMonitors.monitorAllowed(own, List.of(excluded, sibling)))
                .isEqualTo(2);

        monitorService.removeRepositoryFromMonitor(own.getWorkspaceSlug(), name);

        assertThat(monitors.findByWorkspaceIdAndNameWithOwner(own.getId(), name))
                .isEmpty();
        assertThat(repositories.findById(excluded.getId())).isPresent();
        assertThat(repositories.findAllByWorkspaceMonitors(own.getId()))
                .extracting(Repository::getId)
                .containsExactly(sibling.getId());

        Repository newlyDiscovered = repository(source, thirdId, "shared-org/new-sibling");
        Workspace current = workspaces.findById(own.getId()).orElseThrow();
        var reported = repositories.findAllById(List.of(excluded.getId(), sibling.getId(), newlyDiscovered.getId()));

        int created = gitLabMonitors.monitorAllowed(current, reported);

        assertSoftly(softly -> {
            softly.assertThat(monitors.findByWorkspaceIdAndNameWithOwner(own.getId(), name))
                    .as("Stop monitoring must survive an independent later ALL discovery")
                    .isEmpty();
            softly.assertThat(created)
                    .as("only the newly discovered allowed sibling is added")
                    .isEqualTo(1);
            softly.assertThat(repositories.findAllByWorkspaceMonitors(own.getId()))
                    .extracting(Repository::getId)
                    .as("this workspace keeps its allowed sources without regaining the excluded source")
                    .containsExactlyInAnyOrder(sibling.getId(), newlyDiscovered.getId());
            softly.assertThat(monitors.findByWorkspaceIdAndNameWithOwner(shared.getId(), name))
                    .as("another workspace keeps its legitimate shared-source monitor")
                    .isPresent();
            softly.assertThat(repositories.findById(excluded.getId())).isPresent();
            softly.assertThat(workspaces.findById(own.getId()).orElseThrow().getRepositorySelection())
                    .as("Stop monitoring must preserve ALL mode for siblings and future projects")
                    .isEqualTo(RepositorySelection.ALL);
        });
    }

    @Test
    void shouldRestoreAStoppedGitLabProjectWhenItIsExplicitlyAddedAgain() {
        User owner = persistUser("include-owner");
        Workspace own = workspace("included-project", owner);
        own.setRepositorySelection(RepositorySelection.ALL);
        workspaces.saveAndFlush(own);
        Workspace shared = workspace("retained-project", owner);
        IdentityProvider source = provider("https://include.example.test");
        connect(own, source);
        connect(shared, source);
        Repository included = repository(source, nativeId, name);
        Repository sibling = repository(source, secondId, "shared-org/allowed-sibling");
        monitor(shared, nativeId);
        assertThat(gitLabMonitors.monitorAllowed(own, List.of(included, sibling)))
                .isEqualTo(2);
        long siblingMonitorId = monitors.findByWorkspaceIdAndNameWithOwner(own.getId(), sibling.getNameWithOwner())
                .orElseThrow()
                .getId();

        monitorService.removeRepositoryFromMonitor(own.getWorkspaceSlug(), name);
        assertThat(monitors.findByWorkspaceIdAndNameWithOwner(own.getId(), name))
                .isEmpty();
        when(clients.forScope(eq(own.getId()), any()))
                .thenReturn(projectClient(
                        source.getServerUrl(),
                        new ArrayDeque<>(List.of(projectResponse(source.getServerUrl(), nativeId)))));

        monitorService.addRepositoryToMonitor(own.getWorkspaceSlug(), name);

        assertThat(monitors.findByWorkspaceIdAndNameWithOwner(own.getId(), name))
                .hasValueSatisfying(
                        restored -> assertThat(restored.getNativeId()).isEqualTo(nativeId));
        assertThat(monitors.findById(siblingMonitorId)).isPresent();
        assertThat(monitors.findByWorkspaceIdAndNameWithOwner(shared.getId(), name))
                .isPresent();
        assertThat(repositories.findAllByWorkspaceMonitors(own.getId()))
                .extracting(Repository::getId)
                .containsExactlyInAnyOrder(included.getId(), sibling.getId());
        assertThat(workspaces.findById(own.getId()).orElseThrow().getRepositorySelection())
                .isEqualTo(RepositorySelection.ALL);
    }

    @Test
    @WithMentorUser
    void shouldExposeOnlyTheConnectedInstanceWhenNamesAndNativeIdsCollide() {
        User caller = persistUser("mentor");
        Workspace own = workspace("source-a", caller);
        Workspace other = workspace("source-b", caller);
        IdentityProvider first = provider("HTTPS://A.example.test:443/");
        IdentityProvider second = provider("https://b.example.test");
        connect(own, first);
        connect(other, second);
        Repository mine = repository(first, nativeId, name);
        Repository theirs = repository(second, nativeId, name);
        monitor(own, nativeId);
        monitor(other, nativeId);

        assertThat(repositories.findAllByWorkspaceMonitors(own.getId()))
                .extracting(Repository::getId)
                .containsExactly(mine.getId());
        assertThat(repositories.findAllByWorkspaceMonitors(other.getId()))
                .extracting(Repository::getId)
                .containsExactly(theirs.getId());
        Issue ownWork = issue(mine);
        Issue foreignWork = issue(theirs);
        assertWorkFacts(own, ownWork);
        assertWorkFacts(other, foreignWork);
        assertNoWorkFacts(own, foreignWork);
        assertNoWorkFacts(other, ownWork);
    }

    @Test
    @WithMentorUser
    void shouldExposeNoRepositoryWhenTheWorkspaceHasNoSourceConnection() {
        Workspace workspace = workspace("unconnected", persistUser("mentor"));
        Repository repository = repository(provider("https://unconnected.example.test"), nativeId, name);
        monitor(workspace, nativeId);
        assertThat(repositories.findAllByWorkspaceMonitors(workspace.getId())).isEmpty();
        assertNoWorkFacts(workspace, issue(repository));
    }

    @Test
    @WithMentorUser
    void shouldHideMonitoredWorkWhileDisconnectedAndShowItAgainAfterAReconnect() {
        Workspace workspace = workspace("default-source", persistUser("mentor"));
        Repository mine = repository(ensureGitHubProvider(), nativeId, name);
        IdentityProvider enterprise = IdentityProviderFixtures.provider(
                gitProviderRepository, IdentityProviderType.GITHUB, "https://enterprise.example.test");
        repository(enterprise, nativeId, name);
        Connection pending = connections.saveAndFlush(
                new Connection(workspace.getId(), IntegrationKind.GITHUB, new GitHubPatConfig(null)));
        Connection active = ConnectionFixtures.connect(connectionLifecycle, pending);
        monitor(workspace, nativeId);
        Issue work = issue(mine);
        assertWorkFacts(workspace, work);

        ConnectionFixtures.end(connectionLifecycle, active);
        assertThat(repositories.findAllByWorkspaceMonitors(workspace.getId())).isEmpty();
        assertNoWorkFacts(workspace, work);
        ConnectionFixtures.connect(
                connectionLifecycle, connections.findById(active.getId()).orElseThrow());
        assertWorkFacts(workspace, work);
    }

    @Test
    void shouldNameTheUsableWorkspacesOfSeveralRepositoriesOfOneProvider() {
        User owner = persistUser("scopes-owner");
        IdentityProvider source = provider("https://scopes.example.test");
        IdentityProvider foreign = provider("https://foreign-scopes.example.test");
        Workspace first = workspace("scopes-first", owner);
        Workspace second = workspace("scopes-second", owner);
        Workspace refused = workspace("scopes-refused", owner);
        Workspace elsewhere = workspace("scopes-elsewhere", owner);
        connect(first, source);
        connect(second, source);
        Connection refusedByProvider = connect(refused, source);
        // The checks of an activated connection can write its row too, so the report goes to the row of then.
        problems.report(
                Objects.requireNonNull(refusedByProvider.getId()),
                refused.getId(),
                ConnectionProblemType.CREDENTIAL_REFUSED,
                false);
        connect(elsewhere, foreign);
        monitor(first, nativeId);
        monitor(elsewhere, nativeId);
        monitor(second, secondId);
        monitor(refused, thirdId);

        assertThat(repositoryScopes.getActiveScopesForRepositories(
                        Objects.requireNonNull(source.getId()), List.of(nativeId, secondId, thirdId, fourthId)))
                .containsOnly(
                        Map.entry(nativeId, List.of(Objects.requireNonNull(first.getId()))),
                        Map.entry(secondId, List.of(Objects.requireNonNull(second.getId()))));
    }

    @Test
    void shouldHealOnlyMonitorsOnTheRenamedRepositoriesProvider() {
        User owner = persistUser("scope-owner");
        Workspace own = workspace("rename-a", owner);
        Workspace sameSource = workspace("rename-shared", owner);
        Workspace other = workspace("rename-b", owner);
        IdentityProvider first = provider("https://rename-a.example.test");
        IdentityProvider second = provider("https://rename-b.example.test");
        connect(own, first);
        connect(sameSource, first);
        connect(other, second);
        repository(first, nativeId, name);
        repository(second, nativeId, name);
        RepositoryToMonitor mine = monitor(own, nativeId);
        RepositoryToMonitor shared = monitor(sameSource, nativeId);
        RepositoryToMonitor theirs = monitor(other, nativeId);

        syncTargets.reconcileSyncTargetsForRepository(
                Objects.requireNonNull(first.getId()), nativeId, "shared-org/renamed");

        assertThat(monitors.findById(mine.getId()).orElseThrow().getNameWithOwner())
                .isEqualTo("shared-org/renamed");
        assertThat(monitors.findById(shared.getId()).orElseThrow().getNameWithOwner())
                .isEqualTo("shared-org/renamed");
        assertThat(monitors.findById(theirs.getId()).orElseThrow().getNameWithOwner())
                .isEqualTo(name);
    }

    @Test
    void shouldRepairAProvenForeignInstanceIdButPreserveAnOwnInstanceIdUnderAnotherName() {
        Workspace workspace = workspace("repair", persistUser("repair-owner"));
        IdentityProvider own = provider("https://repair-a.example.test");
        IdentityProvider foreign = provider("https://repair-b.example.test");
        connect(workspace, own);
        repository(own, 9001L, name);
        Repository foreignOld = repository(foreign, 701L, name);
        RepositoryToMonitor monitor = monitor(workspace, 701L);
        syncTargets.reconcileSyncTargetIdentity(monitor.getId(), 9001L, name);
        assertThat(monitors.findById(monitor.getId()).orElseThrow().getNativeId())
                .isEqualTo(9001L);

        repository(own, 702L, "shared-org/reassigned");
        foreignOld.setNameWithOwner(Unique.name("shared-org/previous"));
        repositories.saveAndFlush(foreignOld);
        repository(foreign, 702L, name);
        monitor.setNativeId(702L);
        monitors.saveAndFlush(monitor);
        syncTargets.reconcileSyncTargetIdentity(monitor.getId(), 9001L, name);
        assertThat(monitors.findById(monitor.getId()).orElseThrow().getNativeId())
                .isEqualTo(702L);
    }

    @Test
    void shouldNotInferAReplacementFromForeignRowsWithoutAConnectedSource() {
        Workspace workspace = workspace("unknown-repair", persistUser("unknown-owner"));
        repository(provider("https://unknown.example.test"), 701L, name);
        RepositoryToMonitor monitor = monitor(workspace, 701L);
        syncTargets.reconcileSyncTargetIdentity(monitor.getId(), 9001L, name);
        assertThat(monitors.findById(monitor.getId()).orElseThrow().getNativeId())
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
        monitor(sharedOld, nativeId);
        Repository oldRepository = repository(old, nativeId, name);
        Repository currentRepository = repository(current, nativeId, name);
        Connection pending = connections.saveAndFlush(new Connection(
                workspace.getId(), IntegrationKind.GITLAB, new GitLabConfig(old.getServerUrl(), 42L, null)));
        monitor(workspace, nativeId);
        assertThat(repositories.findAllByWorkspaceMonitors(workspace.getId())).isEmpty();
        assertNoWorkFacts(workspace, issue(oldRepository));

        Connection active = ConnectionFixtures.connect(connectionLifecycle, pending);
        eraser.eraseWorkspaceScmMirror(workspace.getId());
        ConnectionFixtures.end(connectionLifecycle, active);
        connect(workspace, current);
        monitor(workspace, nativeId);
        assertThat(repositories.findAllByWorkspaceMonitors(workspace.getId()))
                .extracting(Repository::getId)
                .containsExactly(currentRepository.getId());
        assertWorkFacts(workspace, issue(currentRepository));
    }

    @Test
    void shouldRetainAReplacementMonitorWhenAnInstallationRemovalNamesTheOldNativeId() {
        Workspace workspace = workspace("installation-identity", persistUser("installation-owner"));
        Repository replacement = repository(ensureGitHubProvider(), secondId, name);
        long installationId = Unique.id();
        Connection pending = connections.saveAndFlush(
                new Connection(workspace.getId(), IntegrationKind.GITHUB, new GitHubAppConfig(installationId, null)));
        ConnectionFixtures.connect(connectionLifecycle, pending);
        RepositoryToMonitor monitor = monitor(workspace, secondId);
        monitorService.removeRepositoryMonitorsForInstallation(
                installationId, List.of(new RepositoryRemoval(nativeId, name)));
        assertThat(monitors.findById(monitor.getId())).isPresent();
        assertThat(repositories.findById(replacement.getId())).isPresent();
        monitorService.removeRepositoryMonitorsForInstallation(
                installationId, List.of(new RepositoryRemoval(nativeId, name)));
        assertThat(monitors.findById(monitor.getId())).isPresent();
        monitorService.removeRepositoryMonitorsForInstallation(
                installationId, List.of(new RepositoryRemoval(secondId, name)));
        assertThat(monitors.findById(monitor.getId())).isEmpty();
        assertThat(repositories.findById(replacement.getId())).isEmpty();
    }

    @Test
    void shouldEraseOnlyTheExactOrphanAndKeepSharedAndForeignRepositories() {
        User owner = persistUser("erase-owner");
        Workspace first = workspace("erase-a", owner);
        Workspace shared = workspace("erase-shared", owner);
        Workspace foreign = workspace("erase-b", owner);
        IdentityProvider source = provider("https://erase-a.example.test");
        IdentityProvider other = provider("https://erase-b.example.test");
        connect(first, source);
        connect(shared, source);
        connect(foreign, other);
        Repository ownRepository = repository(source, nativeId, name);
        Repository foreignRepository = repository(other, nativeId, name);
        monitor(first, nativeId);
        monitor(shared, nativeId);
        RepositoryToMonitor foreignMonitor = monitor(foreign, nativeId);

        eraser.eraseWorkspaceScmMirror(first.getId());
        assertThat(repositories.findById(ownRepository.getId())).isPresent();
        assertThat(repositories.findById(foreignRepository.getId())).isPresent();

        eraser.eraseWorkspaceScmMirror(shared.getId());
        assertThat(repositories.findById(ownRepository.getId())).isEmpty();
        assertThat(repositories.findById(foreignRepository.getId())).isPresent();
        assertThat(monitors.findById(foreignMonitor.getId()).orElseThrow().getNameWithOwner())
                .isEqualTo(name);
    }

    @Test
    void shouldNotDeleteAnySameNamedMirrorWhenTheErasedMonitorHasNoSourceAuthority() {
        Workspace unknown = workspace("unknown-erase", persistUser("unknown-erase-owner"));
        Repository first = repository(provider("https://unknown-erase-a.example.test"), nativeId, name);
        Repository second = repository(provider("https://unknown-erase-b.example.test"), nativeId, name);
        RepositoryToMonitor monitor = monitor(unknown, nativeId);
        eraser.eraseWorkspaceScmMirror(unknown.getId());
        assertThat(monitors.findById(monitor.getId())).isEmpty();
        assertThat(repositories.findById(first.getId())).isPresent();
        assertThat(repositories.findById(second.getId())).isPresent();
    }

    @ParameterizedTest
    @CsvSource({"SELECTED,false", "SELECTED,true", "ALL,false"})
    void shouldRelateOnlyTheLinkedProjectsIssueAndOnlyWhenTheWorkspaceMayReferToIt(
            RepositorySelection selection, boolean monitorsLinkedProject) {
        User owner = persistUser("links-owner");
        Workspace own = workspace("links-own", owner);
        own.setRepositorySelection(selection);
        workspaces.saveAndFlush(own);
        Workspace holder = workspace("links-holder", owner);
        IdentityProvider source = provider("https://links.example.test");
        connect(own, source);
        connect(holder, source);
        Repository ownRepository = repository(source, 8101L, "shared-org/links-own");
        Repository linkedRepository = repository(source, 8102L, "shared-org/links-linked");
        monitorOf(own, ownRepository);
        monitorOf(holder, linkedRepository);
        if (monitorsLinkedProject) monitorOf(own, linkedRepository);
        // Both projects number their issues from 1, so #5 and #6 exist in each.
        Issue linking = numberedIssue(ownRepository, 1, 810_101L);
        Issue ownFive = numberedIssue(ownRepository, 5, 810_105L);
        Issue ownSix = numberedIssue(ownRepository, 6, 810_106L);
        Issue linkedFive = numberedIssue(linkedRepository, 5, 810_205L);
        Issue linkedSix = numberedIssue(linkedRepository, 6, 810_206L);
        linkedSix.getBlockedBy().add(linkedFive);
        issues.saveAndFlush(linkedSix);
        GitLabProjectAdmission.ProjectRead read =
                projectAdmission.capture(own.getId(), ownRepository).orElseThrow();
        String links = """
                [{"iid":5,"project_id":8102,"link_type":"is_blocked_by"},
                 {"iid":6,"project_id":8102,"link_type":"blocks"}]
                """;
        // GitLab answers only for #1; the other issues fail their read and stay as they are.
        var dependencies = new GitLabIssueDependencySyncService(
                issues,
                repositories,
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
                projectAdmission);

        dependencies.syncDependenciesForRepository(own.getId(), ownRepository, read);

        boolean related = selection == RepositorySelection.ALL || monitorsLinkedProject;
        assertSoftly(softly -> {
            softly.assertThat(blockerIds(linking))
                    .containsExactlyInAnyOrderElementsOf(related ? List.of(linkedFive.getId()) : List.of());
            softly.assertThat(blockerIds(linkedSix))
                    .containsExactlyInAnyOrderElementsOf(
                            related ? List.of(linkedFive.getId(), linking.getId()) : List.of(linkedFive.getId()));
            softly.assertThat(blockerIds(ownFive)).isEmpty();
            softly.assertThat(blockerIds(ownSix)).isEmpty();
            softly.assertThat(issues.findAllIssuesByRepositoryId(linkedRepository.getId()))
                    .extracting(Issue::getId)
                    .containsExactlyInAnyOrder(linkedFive.getId(), linkedSix.getId());
            softly.assertThat(monitors.findByWorkspaceIdAndNameWithOwner(
                            holder.getId(), linkedRepository.getNameWithOwner()))
                    .isPresent();
        });
    }

    @ParameterizedTest
    @CsvSource({"SELECTED,REPORTED", "SELECTED,EMPTY", "SELECTED,NO_BODY", "ALL,REPORTED", "ALL,EMPTY", "ALL,NO_BODY"})
    void shouldKeepAnOutOfScopeEdgeAnotherWorkspaceStoredWhileClearingStaleInScopeEdges(
            RepositorySelection selection, String answer) {
        User owner = persistUser("edges-owner");
        Workspace own = workspace("edges-own", owner);
        own.setRepositorySelection(selection);
        workspaces.saveAndFlush(own);
        Workspace holder = workspace("edges-holder", owner);
        holder.setRepositorySelection(RepositorySelection.ALL);
        workspaces.saveAndFlush(holder);
        IdentityProvider source = provider("https://edges.example.test");
        connect(own, source);
        connect(holder, source);
        Repository sourceA = repository(source, 8201L, "shared-org/edges-a");
        Repository sourceB = repository(source, 8202L, "shared-org/edges-b");
        monitorOf(own, sourceA);
        monitorOf(holder, sourceA);
        monitorOf(holder, sourceB);
        Issue blocked = numberedIssue(sourceA, 1, 820_101L);
        Issue ownBlocker = numberedIssue(sourceA, 5, 820_105L);
        Issue sharedBlocker = numberedIssue(sourceB, 5, 820_205L);
        Issue sharedBlocked = numberedIssue(sourceB, 6, 820_206L);

        // The workspace that follows both projects stores the edges GitLab reports for A#1.
        dependencyLinks(holder, source, 8201L, """
                        [{"iid":5,"project_id":8202,"link_type":"is_blocked_by"},
                         {"iid":5,"project_id":8201,"link_type":"is_blocked_by"},
                         {"iid":6,"project_id":8202,"link_type":"blocks"}]
                        """)
                .syncDependenciesForRepository(
                        holder.getId(),
                        sourceA,
                        projectAdmission.capture(holder.getId(), sourceA).orElseThrow());
        assertThat(blockerIds(blocked)).containsExactlyInAnyOrder(sharedBlocker.getId(), ownBlocker.getId());
        assertThat(blockerIds(sharedBlocked)).containsExactly(blocked.getId());

        // GitLab later drops A#1's link to A#5 and still reports B#5, or reports no links, or answers without a body.
        String links = switch (answer) {
            case "REPORTED" -> "[{\"iid\":5,\"project_id\":8202,\"link_type\":\"is_blocked_by\"}]";
            case "EMPTY" -> "[]";
            case "NO_BODY" -> null;
            default -> throw new IllegalArgumentException(answer);
        };
        dependencyLinks(own, source, 8201L, links)
                .syncDependenciesForRepository(
                        own.getId(),
                        sourceA,
                        projectAdmission.capture(own.getId(), sourceA).orElseThrow());

        // No body says nothing, so both edges stay. A workspace that may not refer to B cannot tell whether B's edge
        // is gone, so it stays; one that may, and every stale in-scope edge, follow GitLab.
        List<Long> expected = switch (answer) {
            case "NO_BODY" -> List.of(sharedBlocker.getId(), ownBlocker.getId());
            case "EMPTY" -> selection == RepositorySelection.SELECTED ? List.of(sharedBlocker.getId()) : List.of();
            default -> List.of(sharedBlocker.getId());
        };
        assertSoftly(softly -> {
            softly.assertThat(blockerIds(blocked)).containsExactlyInAnyOrderElementsOf(expected);
            softly.assertThat(blockerIds(sharedBlocked)).containsExactly(blocked.getId());
            softly.assertThat(issues.findAllIssuesByRepositoryId(sourceB.getId()))
                    .extracting(Issue::getId)
                    .containsExactlyInAnyOrder(sharedBlocker.getId(), sharedBlocked.getId());
            softly.assertThat(monitors.findByWorkspaceIdAndNameWithOwner(holder.getId(), sourceA.getNameWithOwner()))
                    .isPresent();
            softly.assertThat(monitors.findByWorkspaceIdAndNameWithOwner(holder.getId(), sourceB.getNameWithOwner()))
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
                repositories,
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
                projectAdmission);
    }

    private List<Long> blockerIds(Issue issue) {
        return issues.findByIdWithBlockedBy(issue.getId()).orElseThrow().getBlockedBy().stream()
                .map(Issue::getId)
                .toList();
    }

    private RepositoryToMonitor monitorOf(Workspace workspace, Repository repository) {
        RepositoryToMonitor monitor = new RepositoryToMonitor();
        monitor.setWorkspace(workspace);
        monitor.setNameWithOwner(repository.getNameWithOwner());
        monitor.setNativeId(repository.getNativeId());
        return monitors.saveAndFlush(monitor);
    }

    private Issue numberedIssue(Repository repository, int number, long nativeId) {
        Issue issue = new Issue();
        issue.setProviderId(repository.getProviderId());
        issue.setRepository(repository);
        issue.setNativeId(nativeId);
        issue.setNumber(number);
        issue.setTitle("Issue " + number);
        issue.setState(Issue.State.OPEN);
        issue.setHtmlUrl(repository.getHtmlUrl() + "/issues/" + number);
        return issues.saveAndFlush(issue);
    }

    private Workspace workspace(String slug, User owner) {
        return createWorkspace(slug, slug, "shared-org", AccountType.ORG, owner);
    }

    private List<Long> stoppedIds(Workspace workspace) {
        return stops.find(workspace.getId()).orElseThrow().stops().stream()
                .map(StoppedRepositories.Stop::nativeId)
                .toList();
    }

    /** The provider at this address. A host of a test gets the ending of that test, so no other test has rows there. */
    private IdentityProvider provider(String url) {
        String own = url.replace(".example.test", "-" + Long.toString(nativeId, 36) + ".example.test");
        return IdentityProviderFixtures.provider(gitProviderRepository, IdentityProviderType.GITLAB, own);
    }

    private Connection connect(Workspace workspace, IdentityProvider provider) {
        Connection unsaved = new Connection(
                workspace.getId(), IntegrationKind.GITLAB, new GitLabConfig(provider.getServerUrl(), 42L, null));
        // A synthetic token, so an explicit Add can ask GitLab.
        String token = "synthetic-token-" + workspace.getWorkspaceSlug();
        unsaved.setCredentials(new BearerToken(token, null), credentialConverter);
        Connection connection = connections.saveAndFlush(unsaved);
        // The Add takes the access first. Its client answers as each test arranged this workspace's client.
        long workspaceId = workspace.getId();
        var access = mock(GitLabCalls.Access.class);
        when(gitlab.ofWorkspace(workspaceId)).thenReturn(access);
        when(access.graphQl(any())).thenAnswer(invocation -> clients.forScope(workspaceId, invocation.getArgument(0)));
        return ConnectionFixtures.connect(connectionLifecycle, connection);
    }

    private Repository repository(IdentityProvider provider, long nativeId, String name) {
        Repository repository = new Repository();
        repository.setProviderId(Objects.requireNonNull(provider.getId()));
        repository.setNativeId(nativeId);
        repository.setNameWithOwner(name);
        repository.setName(name.substring(name.lastIndexOf('/') + 1));
        repository.setHtmlUrl(provider.getServerUrl() + "/" + name);
        repository.setDefaultBranch("main");
        return repositories.saveAndFlush(repository);
    }

    private RepositoryToMonitor monitor(Workspace workspace, Long nativeId) {
        RepositoryToMonitor monitor = new RepositoryToMonitor();
        monitor.setWorkspace(workspace);
        monitor.setNameWithOwner(name);
        monitor.setNativeId(nativeId);
        return monitors.saveAndFlush(monitor);
    }

    private Issue issue(Repository repository) {
        Issue issue = new Issue();
        issue.setProviderId(repository.getProviderId());
        issue.setRepository(repository);
        issue.setNativeId(Unique.id());
        issue.setNumber(7);
        issue.setTitle("Captured work");
        issue.setState(Issue.State.OPEN);
        issue.setHtmlUrl(repository.getHtmlUrl() + "/issues/7");
        return issues.saveAndFlush(issue);
    }

    private void assertWorkFacts(Workspace workspace, Issue issue) {
        assertThat(sourceAccess.permits(item(workspace, issue), SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY))
                .isTrue();
    }

    private void assertNoWorkFacts(Workspace workspace, Issue issue) {
        assertThat(sourceAccess.permits(item(workspace, issue), SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY))
                .isFalse();
    }

    private ItemRef item(Workspace workspace, Issue issue) {
        var sourceRepository = Objects.requireNonNull(issue.getRepository());
        var repository = itemWriter.upsert(new ItemRegistration(
                workspace.getId(), new ItemKind("scm.repository"), sourceRepository.getId(), null, null));
        return itemWriter.upsert(new ItemRegistration(
                workspace.getId(), new ItemKind("scm.issue"), issue.getId(), repository.itemId(), null));
    }

    /**
     * The scope sync with the issue sync and no other GitLab sync service. Each project's metadata answers from its
     * stored row, so the provider reads that the test holds are the issue reads.
     */
    private GitLabScopeSync scopeSyncWithIssuesOnly(Repository... stored) {
        var projectSync = mock(GitLabProjectSyncService.class);
        for (Repository repository : stored) {
            var metadata = new GitLabProjectResponse(
                    "gid://gitlab/Project/" + repository.getNativeId(),
                    repository.getNameWithOwner(),
                    repository.getName(),
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null);
            when(projectSync.fetchProjectById(anyLong(), eq(repository.getNativeId())))
                    .thenReturn(Optional.of(metadata));
            when(projectSync.persistProject(eq(metadata), anyLong(), any())).thenReturn(Optional.of(repository));
        }
        var repositorySync = new GitLabRepositorySync(
                syncTargets,
                repositories,
                mock(GitLabGraphQlClientProvider.class),
                beans.getBean(WorkspaceActorSelector.class),
                projectSync,
                beans.getBean(ActivityLedgerRepair.class),
                projectAdmission,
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
                null,
                null);
    }

    /** The historical backfill with the issue sync and no merge request sync. */
    private GitLabHistoricalBackfillService backfillWithIssuesOnly() {
        return new GitLabHistoricalBackfillService(
                syncTargets,
                repositories,
                beans.getBean(WorkspaceActorSelector.class),
                issueSync,
                null,
                beans.getBean(SyncSchedulerProperties.class),
                beans.getBean(ActivityLedgerRepair.class),
                beans.getBean(PullRequestRepository.class),
                issues,
                projectAdmission);
    }
}
