package de.tum.cit.aet.hephaestus.work.scm.domain.capture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.startsWith;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyRecorder;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.SourceConnections;
import de.tum.cit.aet.hephaestus.connections.provider.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.ItemFixtures;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.evidence.SourceAbsenceReason;
import de.tum.cit.aet.hephaestus.work.evidence.SourceCaptureState;
import de.tum.cit.aet.hephaestus.work.evidence.SourceCompleteness;
import de.tum.cit.aet.hephaestus.work.fabric.FabricLayout;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.Issue.UnstoredNotes;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequestRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreviewcomment.PullRequestReviewCommentRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.GitRepositoryLockManager;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.GitRepositoryManager;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.GitRepositoryProperties;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.GitTransportFixtures;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.GitTreeSnapshots;
import de.tum.cit.aet.hephaestus.work.scm.spi.ScmTokenSource;
import de.tum.cit.aet.hephaestus.work.spi.DeliveredPullRequestCommentLookup;
import de.tum.cit.aet.hephaestus.workspaces.RepositoryToMonitorRepository;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import mockwebserver3.MockResponse;
import mockwebserver3.MockWebServer;
import org.eclipse.jgit.api.errors.InvalidRemoteException;
import org.eclipse.jgit.errors.NoRemoteRepositoryException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.json.JsonMapper;

class ReviewRepositoryPreparerIntegrationTest extends BaseIntegrationTest {
    @Autowired
    private PullRequestRepository pullRequests;

    @Autowired
    private RepositoryRepository repositories;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private IdentityProviderLookup providerLookup;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private RepositoryToMonitorRepository monitors;

    @Autowired
    private ConnectionRepository connectionRows;

    @Autowired
    private SourceConnections connections;

    @Autowired
    private PullRequestReviewCommentRepository comments;

    @Autowired
    private DeliveredPullRequestCommentLookup delivered;

    @Autowired
    private PersonDataCopyRecorder personCopies;

    private static final String HEAD = "a".repeat(40);
    private PullRequest pullRequest;
    private ScmCaptureContext context;
    private ReviewRepositoryPreparer preparer;
    private ScmTokenSource tokens;
    private MockWebServer upstream;
    private String serverUrl;

    @TempDir
    private Path temporary;

    @BeforeEach
    void setUp() throws Exception {
        upstream = new MockWebServer();
        upstream.start();
        // The stub is the e2e SCM simulator, whose origin is the loopback address and not a host name.
        serverUrl = "http://127.0.0.1:" + upstream.getPort();
        databaseTestUtils.cleanDatabase();
        var provider = providers.save(new IdentityProvider(IdentityProviderType.GITLAB, serverUrl));
        var repository = new Repository();
        repository.setNativeId(200L);
        repository.setProviderId(Objects.requireNonNull(provider.getId()));
        repository.setName("repo");
        repository.setNameWithOwner("owner/repo");
        repository.setHtmlUrl(serverUrl + "/owner/repo");
        repository.setVisibility(Repository.Visibility.PUBLIC);
        repository.setCreatedAt(Instant.now());
        repository.setUpdatedAt(Instant.now());
        repository = repositories.save(repository);
        var pr = new PullRequest();
        pr.setNativeId(300L);
        pr.setProviderId(Objects.requireNonNull(provider.getId()));
        pr.setRepository(repository);
        pr.setNumber(42);
        pr.setTitle("Reviewed change");
        pr.setHtmlUrl(serverUrl + "/owner/repo/-/merge_requests/42");
        pr.setState(PullRequest.State.OPEN);
        pr.setCreatedAt(Instant.now());
        pr.setUpdatedAt(Instant.parse("2026-10-01T12:00:00.123Z"));
        pr.setHeadRefOid(HEAD);
        pullRequest = pullRequests.saveAndFlush(pr);
        var workspace = WorkspaceTestFixtures.persistGitLabWorkspace(
                workspaces, connectionRows, WorkspaceTestFixtures.gitLabPatWorkspace("owner"), serverUrl);
        var monitor = WorkspaceTestFixtures.repositoryMonitor(workspace, "owner/repo", repository.getNativeId());
        monitors.save(monitor);
        long workspaceId = workspace.getId();
        assertThat(pullRequests.recordMergeRequestDiscussion(
                        workspaceId, pullRequest.getId(), true, UnstoredNotes.NONE, null))
                .isOne();
        context = ScmCaptureFixtures.context(
                JsonMapper.builder()
                        .build()
                        .createObjectNode()
                        .put("pull_request_id", pullRequest.getId())
                        .put("repository_id", repository.getId())
                        .put("repository_full_name", "owner/repo")
                        .put("body", "Retained description")
                        .put("commit_sha", HEAD)
                        .put("base_ref_oid", "b".repeat(40)),
                workspaceId,
                false);
        long connectionId = connections
                .findActive(workspaceId, IntegrationKind.GITLAB)
                .orElseThrow()
                .connectionId();
        var previous = context.pinned();
        context = new ScmCaptureContext(
                ItemFixtures.snapshot(previous.item(), previous.state())
                        .version(previous.version())
                        .integration(
                                new WorkspaceConnectionRef(IntegrationKind.GITLAB, workspaceId, null, connectionId))
                        .roles(previous.roles())
                        .label(previous.label())
                        .build(),
                context.request(),
                context.work(),
                context.preparation(),
                context.capturedAt());
        tokens = mock(ScmTokenSource.class);
        when(tokens.kind()).thenReturn(IntegrationKind.GITLAB);
        when(tokens.serverUrl(workspaceId)).thenReturn(Optional.of(serverUrl));
        when(tokens.accessToken(eq(workspaceId), startsWith(serverUrl + "/"))).thenReturn(Optional.of("private-token"));
        var git = mock(GitRepositoryManager.class);
        when(git.isRepositoryCloned(any())).thenReturn(true);
        when(git.commitExists(any(), anyString())).thenReturn(true);
        preparer = new ReviewRepositoryPreparer(
                git, pullRequests, connections, List.of(tokens), repositories, providerLookup);
    }

    @AfterEach
    void stopUpstream() throws Exception {
        upstream.close();
    }

    @Test
    void shouldExposeTheRealTransportCauseWhenGitLabHasNoGitEndpoint() {
        upstream.enqueue(new MockResponse.Builder().code(404).build());
        var git = new GitRepositoryManager(
                new GitRepositoryProperties(true, 1, 1024 * 1024, 1L << 40),
                new GitRepositoryLockManager(),
                new FabricLayout(temporary.resolve("fabric").toString()),
                GitTransportFixtures.simulator(upstream.getPort()),
                new SimpleMeterRegistry());
        var realPreparer = new ReviewRepositoryPreparer(
                git, pullRequests, connections, List.of(tokens), repositories, providerLookup);

        var remote = realPreparer.remote(context.pinned(), context.work());

        assertThatThrownBy(() -> realPreparer.fetch(remote))
                .isInstanceOf(GitRepositoryManager.GitOperationException.class)
                .hasCauseInstanceOf(InvalidRemoteException.class)
                .hasRootCauseInstanceOf(NoRemoteRepositoryException.class);
    }

    @Test
    void shouldKeepDescriptionAndDiscussionWhenGitLabCannotSupplyGitObjects() throws Exception {
        upstream.enqueue(new MockResponse.Builder().code(404).build());
        var properties = new GitRepositoryProperties(true, 1, 1024 * 1024, 1L << 40);
        var locks = new GitRepositoryLockManager();
        var layout = new FabricLayout(temporary.resolve("fabric").toString());
        var transports = GitTransportFixtures.simulator(upstream.getPort());
        var git = new GitRepositoryManager(properties, locks, layout, transports, new SimpleMeterRegistry());
        var snapshots =
                new GitTreeSnapshots(git, properties, locks, layout, transports, GitTransportFixtures.copyFence());
        var realPreparer = new ReviewRepositoryPreparer(
                git, pullRequests, connections, List.of(tokens), repositories, providerLookup);
        var content =
                new PullRequestContentSource(new JsonMapper(), git, pullRequests, comments, realPreparer, delivered);
        var tree = new RepositoryTreeContentSource(git, snapshots, realPreparer, personCopies);
        var capture = new ScmCaptureContext(
                context.pinned(), context.request(), context.work(), new ScmCapturePreparation(), context.capturedAt());
        var remote = realPreparer.remote(capture.pinned(), capture.work());
        capture.preparation().fetch(() -> realPreparer.fetch(remote));
        var captured = content.capture(capture, content.sourceKinds());
        var repository = tree.capture(capture, Set.of(RepositoryTreeContentSource.KIND));
        try {
            assertThat(new String(
                            Objects.requireNonNull(captured.files().get(PullRequestContentSource.DESCRIPTION_FILE)),
                            StandardCharsets.UTF_8))
                    .isEqualTo("Retained description");
            assertThat(captured.files())
                    .containsKey("context/comments.json")
                    .doesNotContainKeys(PullRequestContentSource.CHANGE_FILE, PullRequestContentSource.COMMITS_FILE);
            assertThat(captured.completeness())
                    .containsEntry(PullRequestContentSource.CORE, SourceCompleteness.COMPLETE)
                    .containsEntry(PullRequestContentSource.COMMENTS, SourceCompleteness.COMPLETE)
                    .doesNotContainKey(PullRequestContentSource.DIFF);
            assertThat(captured.stateOverrides())
                    .containsEntry(
                            PullRequestContentSource.DIFF,
                            new SourceCaptureState.Unavailable(SourceAbsenceReason.REPOSITORY_FETCH_FAILED));
            assertThat(repository.stateOverrides())
                    .containsEntry(
                            RepositoryTreeContentSource.KIND,
                            new SourceCaptureState.Unavailable(SourceAbsenceReason.REPOSITORY_FETCH_FAILED));
            assertThat(repository.files()).isEmpty();
            assertThat(repository.filesOnDisk()).isEmpty();
            assertThat(repository.directories()).isEmpty();
            assertThat(upstream.getRequestCount()).isEqualTo(1);
        } finally {
            if (captured.cleanup() != null) captured.cleanup().close();
            if (repository.cleanup() != null) repository.cleanup().close();
        }
    }

    @Test
    void shouldPrepareTheExactPinnedRangeFromTheRealMirror() {
        var prepared = preparer.prepare(context);
        assertThat(prepared.head()).isEqualTo(HEAD);
        assertThat(prepared.target()).isEqualTo("b".repeat(40));
    }
}
