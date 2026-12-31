package de.tum.cit.aet.hephaestus.work.scm.domain.capture;

import static de.tum.cit.aet.hephaestus.connections.integrations.GitCredentialFixtures.signIn;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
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
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.StoredWorkFixtures;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.evidence.SourceAbsenceReason;
import de.tum.cit.aet.hephaestus.work.evidence.SourceCaptureState;
import de.tum.cit.aet.hephaestus.work.evidence.SourceCompleteness;
import de.tum.cit.aet.hephaestus.work.fabric.FabricLayout;
import de.tum.cit.aet.hephaestus.work.scm.domain.stored.StoredWorkReader;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.GitCredentials;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.GitRepositoryLockManager;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.GitRepositoryManager;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.GitRepositoryProperties;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.GitTransportFixtures;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.GitTreeSnapshots;
import de.tum.cit.aet.hephaestus.work.spi.DeliveredPullRequestCommentLookup;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryMonitors;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import mockwebserver3.MockResponse;
import mockwebserver3.MockWebServer;
import org.eclipse.jgit.api.errors.InvalidRemoteException;
import org.eclipse.jgit.errors.NoRemoteRepositoryException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

class ReviewRepositoryPreparerIntegrationTest extends BaseIntegrationTest {
    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private RepositoryMonitors workspaceMonitors;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private IdentityProviderLookup providerLookup;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private ConnectionRepository connectionRows;

    @Autowired
    private ActiveConnections connections;

    @Autowired
    private StoredWorkReader stored;

    @Autowired
    private DeliveredPullRequestCommentLookup delivered;

    @Autowired
    private PersonDataCopyRecorder personCopies;

    private static final String HEAD = "a".repeat(40);
    private ScmCaptureContext context;
    private ReviewRepositoryPreparer preparer;
    private GitCredentials credentials;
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
        var place = StoredWorkFixtures.place(jdbc, provider, "owner/repo", 200L, "PUBLIC");
        var change = StoredWorkFixtures.work(jdbc, place, true, 42, "Reviewed change", null);
        StoredWorkFixtures.change(
                jdbc,
                change,
                Map.of("head_sha", HEAD, "discussions_read_whole", true, "discussions_unstored_notes", "NONE"));
        var workspace = WorkspaceTestFixtures.persistGitLabWorkspace(
                workspaces, connectionRows, WorkspaceTestFixtures.gitLabPatWorkspace("owner"), serverUrl);
        long workspaceId = workspace.getId();
        long connectionId = connections
                .findActive(workspaceId, IntegrationKind.GITLAB)
                .orElseThrow()
                .connectionId();
        StoredWorkFixtures.connect(jdbc, workspaceId, connectionId, place);
        context = ScmCaptureFixtures.context(
                JsonMapper.builder()
                        .build()
                        .createObjectNode()
                        .put("pull_request_id", change.id())
                        .put("repository_id", place.id())
                        .put("repository_full_name", "owner/repo")
                        .put("body", "Retained description")
                        .put("commit_sha", HEAD)
                        .put("base_ref_oid", "b".repeat(40)),
                false,
                new WorkspaceConnectionRef(IntegrationKind.GITLAB, workspaceId, null, connectionId));
        credentials = mock(GitCredentials.class);
        when(credentials.find(eq(workspaceId), anyLong(), eq(IntegrationKind.GITLAB), startsWith(serverUrl + "/")))
                .thenReturn(Optional.of(signIn("private-token")));
        var git = mock(GitRepositoryManager.class);
        when(git.isRepositoryCloned(any())).thenReturn(true);
        when(git.commitExists(any(), anyString())).thenReturn(true);
        when(git.reviewBase(any(), eq("b".repeat(40)), eq(HEAD))).thenReturn("b".repeat(40));
        preparer =
                new ReviewRepositoryPreparer(git, stored, connections, credentials, workspaceMonitors, providerLookup);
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
        var realPreparer =
                new ReviewRepositoryPreparer(git, stored, connections, credentials, workspaceMonitors, providerLookup);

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
        var realPreparer =
                new ReviewRepositoryPreparer(git, stored, connections, credentials, workspaceMonitors, providerLookup);
        var content = new PullRequestContentSource(new JsonMapper(), git, stored, realPreparer, delivered);
        var tree = new RepositoryTreeContentSource(git, snapshots, realPreparer, personCopies);
        var capture = new ScmCaptureContext(
                context.pinned(), context.request(), context.work(), new ScmCapturePreparation(), context.capturedAt());
        var remote = realPreparer.remote(capture.pinned(), capture.work());
        capture.preparation().fetch(() -> realPreparer.fetch(remote));
        // The product captures an item in one transaction, which loads what the record needs.
        var captured =
                Objects.requireNonNull(transactions.execute(status -> content.capture(capture, content.sourceKinds())));
        var repository = tree.prepare(capture);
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
    void shouldPrepareTheGitLabRangeWhenTheProviderBaseIsTheMergeBase() {
        var prepared = preparer.prepare(context);
        assertThat(prepared.head()).isEqualTo(HEAD);
        assertThat(prepared.base()).isEqualTo("b".repeat(40));
    }
}
