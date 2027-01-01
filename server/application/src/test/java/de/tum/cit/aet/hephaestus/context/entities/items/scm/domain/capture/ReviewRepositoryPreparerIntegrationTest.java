package de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.capture;

import static de.tum.cit.aet.hephaestus.context.integrations.git.access.GitCredentialFixtures.signIn;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.startsWith;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored.StoredWorkReader;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.GitOperationException;
import de.tum.cit.aet.hephaestus.context.evidence.fabric.FabricLayout;
import de.tum.cit.aet.hephaestus.context.integrations.git.queries.GitReviewRepository;
import de.tum.cit.aet.hephaestus.context.integrations.git.sync.GitCredentials;
import de.tum.cit.aet.hephaestus.context.integrations.git.sync.GitRepositoryLockManager;
import de.tum.cit.aet.hephaestus.context.integrations.git.sync.GitRepositoryManager;
import de.tum.cit.aet.hephaestus.context.integrations.git.sync.GitRepositoryProperties;
import de.tum.cit.aet.hephaestus.context.integrations.git.sync.GitTransportFixtures;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.ServiceWorkspace;
import de.tum.cit.aet.hephaestus.testconfig.StoredWorkFixtures;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.nio.file.Path;
import java.util.Map;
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
import tools.jackson.databind.json.JsonMapper;

class ReviewRepositoryPreparerIntegrationTest extends BaseIntegrationTest implements ServiceWorkspace {
    @Override
    public long serviceWorkspaceId() {
        return context.pinned().item().workspaceId();
    }

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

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

    private static final String HEAD = "a".repeat(40);
    private ScmCaptureFixtures.Work context;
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
        preparer = new GitReviewRepository(git, stored, connections, credentials, providerLookup);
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
        var realPreparer = new GitReviewRepository(git, stored, connections, credentials, providerLookup);

        var remote = realPreparer.remote(context.pinned(), context.work());

        assertThatThrownBy(() -> realPreparer.fetch(remote))
                .isInstanceOf(GitOperationException.class)
                .hasCauseInstanceOf(InvalidRemoteException.class)
                .hasRootCauseInstanceOf(NoRemoteRepositoryException.class);
    }

    @Test
    void shouldPrepareTheGitLabRangeWhenTheProviderBaseIsTheMergeBase() {
        var prepared = preparer.inMirror(preparer.remote(context.pinned(), context.work()))
                .orElseThrow();
        assertThat(prepared.head()).isEqualTo(HEAD);
        assertThat(prepared.base()).isEqualTo("b".repeat(40));
    }
}
