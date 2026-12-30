package de.tum.cit.aet.hephaestus.work.workspace;

import static java.util.concurrent.TimeUnit.SECONDS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.assertj.core.api.SoftAssertions.assertSoftly;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLifecycle;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionService;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.connection.ReplaceToken;
import de.tum.cit.aet.hephaestus.connections.connection.StoredCredentials;
import de.tum.cit.aet.hephaestus.connections.connection.encryption.CredentialBundleConverter;
import de.tum.cit.aet.hephaestus.connections.contract.RepositorySelection;
import de.tum.cit.aet.hephaestus.connections.integrations.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.connections.integrations.github.connection.GitHubAppConfig;
import de.tum.cit.aet.hephaestus.connections.integrations.github.connection.GitHubPatConfig;
import de.tum.cit.aet.hephaestus.connections.integrations.gitlab.client.GitLabCallsFixture;
import de.tum.cit.aet.hephaestus.connections.integrations.gitlab.client.GitLabClient;
import de.tum.cit.aet.hephaestus.connections.integrations.gitlab.connection.GitLabConfig;
import de.tum.cit.aet.hephaestus.reviews.groupdetail.ProductItemDirectoryQuery;
import de.tum.cit.aet.hephaestus.testconfig.TestUserFactory;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.integrations.github.common.GitHubGraphQlClientProvider;
import de.tum.cit.aet.hephaestus.work.integrations.github.graphql.GitHubGraphQlFragments;
import de.tum.cit.aet.hephaestus.work.item.ItemRepository;
import de.tum.cit.aet.hephaestus.work.scm.common.FragmentMergingDocumentSource;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.Issue;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.IssueRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequestRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.collaborator.RepositoryCollaborator.Permission;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.scm.workspace.RepositoryOriginNotSupportedException;
import de.tum.cit.aet.hephaestus.work.scm.workspace.WorkspaceRepositoryMonitorService;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryMonitoringChangedEvent;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Membership;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.domain.PageRequest;
import org.springframework.graphql.client.HttpGraphQlClient;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.ExchangeFunction;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

/**
 * A manual Add grants a workspace a repository only on its own provider authority. A canonical mirror that another
 * workspace on the same provider origin stored is shared data, not proof that this workspace's credential may read
 * the repository, so its work never reaches this workspace's items or item directory through Add alone.
 */
class ManualRepositoryAuthorityIntegrationTest extends AbstractWorkspaceIntegrationTest {
    /** Distinctive synthetic words; no workspace that lacks the repository may read them anywhere. */
    private static final String MARKER = "SYNTHETIC-PRIVATE-7781";

    private static final String ISSUE_TITLE = MARKER + " issue only the authorized workspace reads";
    private static final String PULL_TITLE = MARKER + " change only the authorized workspace reads";

    @Autowired
    private WorkspaceRepositoryMonitorService monitorService;

    @Autowired
    private RepositoryToMonitorRepository monitors;

    @Autowired
    private RepositoryRepository repositories;

    @Autowired
    private IssueRepository issues;

    @Autowired
    private PullRequestRepository pulls;

    @Autowired
    private ItemRepository items;

    @Autowired
    private ProductItemDirectoryQuery directory;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private ConnectionService connectionService;

    @Autowired
    private ConnectionLifecycle connectionLifecycle;

    @Autowired
    private ReplaceToken tokenReplacement;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private ApplicationEventPublisher publisher;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private IdentityRepository identities;

    @Autowired
    private JdbcTemplate proof;

    private long readerId;

    @Autowired
    private CredentialBundleConverter credentialConverter;

    @MockitoBean
    private GitLabClient gitlab;

    @Autowired
    private StoredCredentials sourceCredentials;

    @MockitoBean
    private GitHubGraphQlClientProvider gitHubClients;

    @Test
    void shouldRefuseAGitLabAddWhoseTokenCannotReadTheSharedMirrorAndKeepTheAuthorizedWorkspace() {
        String origin = "https://manual-authority.gitlab.example.test";
        String path = "shared-org/private-project";
        long nativeId = 7101L;
        IdentityProvider source =
                gitProviderRepository.saveAndFlush(new IdentityProvider(IdentityProviderType.GITLAB, origin));
        Workspace authorized = gitLabWorkspace("manual-gitlab-a", persistUser("manual-gitlab-a-owner"), source);
        Workspace refused = gitLabWorkspace("manual-gitlab-b", persistUser("manual-gitlab-b-owner"), source);
        Repository shared = repository(source, nativeId, path);
        Issue issue = issue(shared);
        PullRequest pull = pullRequest(shared);
        // Each workspace's own credential: GitLab confirms the project to A and names no project to B.
        answerGitLab(authorized, origin, request -> Mono.just(ok(project(origin, nativeId, path))));
        answerGitLab(refused, origin, request -> Mono.just(ok("{\"data\":{\"project\":null}}")));

        // The inverse: A's own authority reuses the shared mirror at its native identity and lists its work.
        monitorService.addRepositoryToMonitor(
                authorized.getWorkspaceSlug(), WorkspaceTestFixtures.sourceId(authorized.getId()), path);
        assertThat(monitors.findByWorkspaceIdAndConnectionIdAndNameWithOwnerIgnoreCase(
                        authorized.getId(), WorkspaceTestFixtures.sourceId(authorized.getId()), path))
                .hasValueSatisfying(monitor -> assertThat(monitor.getNativeId()).isEqualTo(nativeId));
        assertThat(repositories.findAllByWorkspaceMonitors(authorized.getId()))
                .extracting(Repository::getId)
                .containsExactly(shared.getId());
        allowReader(authorized, shared);
        assertThat(directoryText(authorized)).contains(ISSUE_TITLE, PULL_TITLE);

        Throwable refusal = catchThrowable(() -> monitorService.addRepositoryToMonitor(
                refused.getWorkspaceSlug(), WorkspaceTestFixtures.sourceId(refused.getId()), path));

        assertNothingLent(refusal, refused, authorized, shared, issue, pull);
        assertThat(WorkspaceTestFixtures.selectionOf(refused.getId()))
                .as("a refused Add keeps the workspace following every project of its group")
                .isEqualTo(RepositorySelection.ALL);
    }

    @Test
    void shouldRefuseAGitHubTokenAddWhoseTokenCannotReadTheSharedMirrorAndKeepTheAuthorizedWorkspace() {
        String path = "shared-org/private-repository";
        IdentityProvider source = ensureGitHubProvider();
        Workspace authorized = gitHubTokenWorkspace("manual-github-a");
        Workspace refused = gitHubTokenWorkspace("manual-github-b");
        Repository shared = repository(source, 9101L, path);
        Issue issue = issue(shared);
        PullRequest pull = pullRequest(shared);
        // A holds the repository on its own authority: the monitor and the event every admitted Add publishes.
        RepositoryToMonitor held = new RepositoryToMonitor();
        held.setWorkspaceId(authorized.getId());
        WorkspaceTestFixtures.bindMonitor(held, WorkspaceTestFixtures.sourceId(authorized.getId()));
        held.setNameWithOwner(path);
        held.setNativeId(shared.getNativeId());
        monitors.saveAndFlush(held);
        transactions.executeWithoutResult(status -> publisher.publishEvent(new RepositoryMonitoringChangedEvent(
                authorized.getId(), held.getConnectionId(), List.of(shared.getId()))));
        allowReader(authorized, shared);
        assertThat(directoryText(authorized)).contains(ISSUE_TITLE, PULL_TITLE);
        // B's own token: GitHub resolves no such repository for it, whatever it is asked about this path.
        when(gitHubClients.forConnection(eq(refused.getId()), eq(stored(refused, IntegrationKind.GITHUB)), any()))
                .thenReturn(answering("""
                {"data":null,"errors":[{"type":"NOT_FOUND","path":["repository"],
                  "message":"Could not resolve to a Repository with the name '%s'."}]}
                """.formatted(path)));

        Throwable refusal = catchThrowable(() -> monitorService.addRepositoryToMonitor(
                refused.getWorkspaceSlug(), WorkspaceTestFixtures.sourceId(refused.getId()), path));

        assertNothingLent(refusal, refused, authorized, shared, issue, pull);
    }

    @Test
    void shouldAddAGitHubRepositoryItsOwnTokenConfirmsOnTheSharedMirror() {
        String path = "shared-org/confirmed-repository";
        IdentityProvider source = ensureGitHubProvider();
        Workspace holder = gitHubTokenWorkspace("manual-github-holder");
        Workspace confirmed = gitHubTokenWorkspace("manual-github-confirmed");
        Repository shared = repository(source, 9201L, path);
        issue(shared);
        pullRequest(shared);
        RepositoryToMonitor held = new RepositoryToMonitor();
        held.setWorkspaceId(holder.getId());
        WorkspaceTestFixtures.bindMonitor(held, WorkspaceTestFixtures.sourceId(holder.getId()));
        held.setNameWithOwner(path);
        held.setNativeId(shared.getNativeId());
        monitors.saveAndFlush(held);
        // GitHub names the repository, at the mirror's id, to this workspace's own token.
        when(gitHubClients.forConnection(eq(confirmed.getId()), eq(stored(confirmed, IntegrationKind.GITHUB)), any()))
                .thenReturn(answering(gitHubRepository(9201L, path)));

        monitorService.addRepositoryToMonitor(
                confirmed.getWorkspaceSlug(), WorkspaceTestFixtures.sourceId(confirmed.getId()), path);

        assertThat(monitors.findByWorkspaceIdAndConnectionIdAndNameWithOwnerIgnoreCase(
                        confirmed.getId(), WorkspaceTestFixtures.sourceId(confirmed.getId()), path))
                .hasValueSatisfying(monitor -> assertThat(monitor.getNativeId()).isEqualTo(9201L));
        assertThat(repositories.findAllByWorkspaceMonitors(confirmed.getId()))
                .as("the shared mirror is reused, not copied")
                .extracting(Repository::getId)
                .containsExactly(shared.getId());
        allowReader(confirmed, shared);
        assertThat(directoryText(confirmed)).contains(ISSUE_TITLE, PULL_TITLE);
        assertThat(monitors.findByWorkspaceIdAndConnectionIdAndNameWithOwnerIgnoreCase(
                        holder.getId(), WorkspaceTestFixtures.sourceId(holder.getId()), path))
                .isPresent();
    }

    @Test
    void shouldRefuseAGitHubTokenOfAnotherServerWithoutAskingGitHubDotCom() {
        String server = "https://github.enterprise.example.test";
        String path = "shared-org/enterprise-repository";
        IdentityProvider source =
                gitProviderRepository.saveAndFlush(new IdentityProvider(IdentityProviderType.GITHUB, server));
        Workspace onServer = gitHubTokenWorkspace("manual-github-enterprise", server);
        Repository mirrored = repository(source, 9401L, path);
        issue(mirrored);

        Throwable refusal = catchThrowable(() -> monitorService.addRepositoryToMonitor(
                onServer.getWorkspaceSlug(), WorkspaceTestFixtures.sourceId(onServer.getId()), path));

        assertThat(refusal).isInstanceOf(RepositoryOriginNotSupportedException.class);
        // Nothing reached GitHub's client: neither for the scope nor for its connection.
        verify(gitHubClients, never()).forScope(anyLong(), any());
        verify(gitHubClients, never()).forConnection(anyLong(), any(), any());
        assertThat(monitors.findByWorkspaceIdAndConnectionIdAndNameWithOwnerIgnoreCase(
                        onServer.getId(), WorkspaceTestFixtures.sourceId(onServer.getId()), path))
                .isEmpty();
        assertThat(items.findSource(onServer.getId(), "scm.repository", mirrored.getId()))
                .isEmpty();
        assertThat(directoryText(onServer)).doesNotContain(MARKER);
    }

    /**
     * The provider is asked outside any transaction, with the token and server read together from one stored
     * connection. While the answer is on the way, that connection can be reconnected on its row, get another token, or
     * end for a connection to another server. The answer then speaks for the earlier connection, so the Add writes
     * nothing; otherwise it adds. Either way the token only ever travelled with the server it was stored with.
     */
    @ParameterizedTest(name = "{0}, while asked: {1}")
    @CsvSource({
        "GITLAB, NONE",
        "GITLAB, RECONNECT",
        "GITLAB, REPLACE_TOKEN",
        "GITHUB, NONE",
        "GITHUB, RECONNECT",
        "GITHUB, REPLACE_TOKEN",
        "GITHUB, MOVE_SERVER"
    })
    void shouldAddOnlyOnAProviderAnswerForTheConnectionStillActive(IntegrationKind kind, String change)
            throws Exception {
        boolean changed = !change.equals("NONE");
        boolean gitLab = IntegrationKind.GITLAB.equals(kind);
        String path = "shared-org/held-repository";
        long nativeId = gitLab ? 7301L : 9301L;
        IdentityProvider source = gitLab
                ? gitProviderRepository.saveAndFlush(
                        new IdentityProvider(IdentityProviderType.GITLAB, "https://held-authority.gitlab.example.test"))
                : ensureGitHubProvider();
        Workspace own = gitLab
                ? gitLabWorkspace("manual-held-gitlab", persistUser("manual-held-owner"), source)
                : gitHubTokenWorkspace("manual-held-github");
        Repository shared = repository(source, nativeId, path);
        issue(shared);
        pullRequest(shared);
        Connection before = connections.findActive(own.getId(), kind).orElseThrow();
        long connectionId = Objects.requireNonNull(before.getId());
        String confirmation =
                gitLab ? project(source.getServerUrl(), nativeId, path) : gitHubRepository(nativeId, path);
        var asked = new CountDownLatch(1);
        var answer = new CompletableFuture<String>();
        var requests = new AtomicInteger();
        ExchangeFunction held = request -> {
            requests.incrementAndGet();
            asked.countDown();
            return Mono.fromFuture(answer).map(ManualRepositoryAuthorityIntegrationTest::ok);
        };
        // Only a request with this connection's stored token, to its stored server, is answered.
        if (gitLab) answerGitLab(own, source.getServerUrl(), held);
        else
            when(gitHubClients.forConnection(eq(own.getId()), eq(stored(own, IntegrationKind.GITHUB)), any()))
                    .thenReturn(gitHubClient(held));

        try (var threads = Executors.newSingleThreadExecutor()) {
            Future<?> add = threads.submit(
                    () -> monitorService.addRepositoryToMonitor(own.getWorkspaceSlug(), connectionId, path));
            try {
                assertThat(asked.await(20, SECONDS))
                        .as("the Add's lookup reached the provider transport")
                        .isTrue();
                if (change.equals("RECONNECT")) reconnect(connectionId, own, kind);
                if (change.equals("MOVE_SERVER")) moveGitHubServer(connectionId, own);
                if (change.equals("REPLACE_TOKEN")) {
                    var replacement = new BearerToken(tokenOf(own) + "-replaced", null);
                    ConnectionFixtures.storeToken(
                            tokenReplacement, connections, own.getId(), kind, replacement.token());
                    assertThat(connectionService.findActiveBearerToken(own.getId(), kind))
                            .contains(replacement);
                }
                answer.complete(confirmation);
                Throwable outcome = catchThrowable(() -> add.get(20, SECONDS));
                Connection after = connections.findById(connectionId).orElseThrow();
                if (!changed) allowReader(own, shared);
                String listed = directoryText(own);
                if (changed) {
                    assertSoftly(softly -> {
                        softly.assertThat(outcome).isInstanceOf(ExecutionException.class);
                        if (change.equals("RECONNECT"))
                            softly.assertThat(outcome).hasMessageContaining("changed while we checked");
                        softly.assertThat(after.getVersion()).isNotEqualTo(before.getVersion());
                        softly.assertThat(connections.findActive(own.getId(), kind))
                                .hasValueSatisfying(active -> {
                                    if (change.equals("MOVE_SERVER"))
                                        assertThat(active.getId()).isNotEqualTo(connectionId);
                                    else assertThat(active.getId()).isEqualTo(connectionId);
                                });
                        softly.assertThat(monitors.findByWorkspaceIdAndConnectionIdAndNameWithOwnerIgnoreCase(
                                        own.getId(), WorkspaceTestFixtures.sourceId(own.getId()), path))
                                .isEmpty();
                        softly.assertThat(items.findSource(own.getId(), "scm.repository", shared.getId()))
                                .isEmpty();
                        softly.assertThat(listed).doesNotContain(MARKER);
                    });
                    // The provider was asked once, for the connection as it was before the change.
                    assertThat(requests).hasValue(1);
                    if (!gitLab) {
                        verify(gitHubClients, times(1)).forConnection(anyLong(), any(), any());
                        verify(gitHubClients, never()).forScope(anyLong(), any());
                    }
                } else {
                    assertSoftly(softly -> {
                        softly.assertThat(outcome).isNull();
                        softly.assertThat(monitors.findByWorkspaceIdAndConnectionIdAndNameWithOwnerIgnoreCase(
                                        own.getId(), WorkspaceTestFixtures.sourceId(own.getId()), path))
                                .hasValueSatisfying(monitor ->
                                        assertThat(monitor.getNativeId()).isEqualTo(nativeId));
                        softly.assertThat(repositories.findAllByWorkspaceMonitors(own.getId()))
                                .extracting(Repository::getId)
                                .containsExactly(shared.getId());
                        softly.assertThat(listed).contains(ISSUE_TITLE, PULL_TITLE);
                    });
                }
            } finally {
                answer.complete(confirmation);
                add.cancel(true);
            }
        }
    }

    /** The synthetic token stored with the workspace's connection; no real credential is read anywhere here. */
    private static String tokenOf(Workspace workspace) {
        return "synthetic-token-" + workspace.getWorkspaceSlug();
    }

    /** The connection as it is now, which a later change of it no longer matches. */
    private ConnectionFencingToken stored(Workspace workspace, IntegrationKind kind) {
        return connections.findActive(workspace.getId(), kind).orElseThrow().fencingToken();
    }

    /** Disconnects the connection and connects it again on its own row, with the same token. */
    private void reconnect(long connectionId, Workspace workspace, IntegrationKind kind) {
        ConnectionFixtures.end(
                connectionLifecycle, connections.findById(connectionId).orElseThrow());
        ConnectionFixtures.connect(
                connectionLifecycle, connections.findById(connectionId).orElseThrow());
        ConnectionFixtures.storeToken(tokenReplacement, connections, workspace.getId(), kind, tokenOf(workspace));
    }

    /**
     * A connection keeps its server, and a workspace has one connection by GitHub token. So another server needs a
     * connection by GitHub App after the old one ended.
     */
    private void moveGitHubServer(long connectionId, Workspace workspace) {
        ConnectionFixtures.end(
                connectionLifecycle, connections.findById(connectionId).orElseThrow());
        Connection moved = new Connection(
                workspace.getId(),
                IntegrationKind.GITHUB,
                new GitHubAppConfig(9301L, "https://github.enterprise.example.test"));
        ConnectionFixtures.reachState(moved, ConnectionState.ACTIVE);
        connections.saveAndFlush(moved);
    }

    private static String gitHubRepository(long nativeId, String path) {
        return """
                {"data":{"repository":{"id":"R_synthetic","databaseId":%s,"name":"%s","nameWithOwner":"%s",
                  "isPrivate":true}}}
                """.formatted(nativeId, path.substring(path.lastIndexOf('/') + 1), path);
    }

    /**
     * The refused workspace gained nothing from the shared mirror: no monitor, no repository item, no work item, and
     * no title, label or URL of that work in its item directory. The authorized workspace and the mirror keep theirs.
     */
    private void assertNothingLent(
            @Nullable Throwable refusal,
            Workspace refused,
            Workspace authorized,
            Repository shared,
            Issue issue,
            PullRequest pull) {
        String path = shared.getNameWithOwner();
        String disclosed = directoryText(refused);
        String retained = directoryText(authorized);
        assertSoftly(softly -> {
            softly.assertThat(refusal)
                    .as("the provider read nothing for this workspace's credential, so its Add is refused")
                    .isNotNull();
            softly.assertThat(monitors.findByWorkspaceIdAndConnectionIdAndNameWithOwnerIgnoreCase(
                            refused.getId(), WorkspaceTestFixtures.sourceId(refused.getId()), path))
                    .as("no monitor of the refused workspace")
                    .isEmpty();
            softly.assertThat(repositories.findAllByWorkspaceMonitors(refused.getId()))
                    .as("no source of the refused workspace")
                    .isEmpty();
            softly.assertThat(items.findSource(refused.getId(), "scm.repository", shared.getId()))
                    .as("no repository item of the refused workspace")
                    .isEmpty();
            softly.assertThat(items.findSource(refused.getId(), "scm.issue", issue.getId()))
                    .as("no issue item of the refused workspace")
                    .isEmpty();
            softly.assertThat(items.findSource(refused.getId(), "scm.pull_request", pull.getId()))
                    .as("no change item of the refused workspace")
                    .isEmpty();
            softly.assertThat(disclosed)
                    .as("the refused workspace's item directory names none of the shared work")
                    .doesNotContain(MARKER, Objects.requireNonNull(shared.getHtmlUrl()));
            softly.assertThat(monitors.findByWorkspaceIdAndConnectionIdAndNameWithOwnerIgnoreCase(
                            authorized.getId(), WorkspaceTestFixtures.sourceId(authorized.getId()), path))
                    .as("the authorized workspace keeps its monitor")
                    .isPresent();
            softly.assertThat(repositories.findById(shared.getId()))
                    .as("the shared mirror stays")
                    .isPresent();
            softly.assertThat(issues.findById(issue.getId())).isPresent();
            softly.assertThat(pulls.findById(pull.getId())).isPresent();
            softly.assertThat(retained)
                    .as("the authorized workspace still lists its work")
                    .contains(ISSUE_TITLE, PULL_TITLE);
        });
    }

    private void allowReader(Workspace workspace, Repository repository) {
        var provider =
                gitProviderRepository.findById(repository.getProviderId()).orElseThrow();
        var user = userRepository.saveAndFlush(TestUserFactory.createUser(89107L, "directory-reader", provider));
        TestUserFactory.ensureAccountForUser(accountRepository, identities, user);
        ensureMembership(workspace, user, Membership.WorkspaceRole.ADMIN);
        readerId = accountId(user);
        var permission = provider.getType() == IdentityProviderType.GITLAB ? Permission.TRIAGE : Permission.READ;
        transactions.executeWithoutResult(status -> WorkspaceTestFixtures.completeListing(
                proof, repository.getId(), Duration.ZERO, Map.of(user.getId(), permission)));
    }

    private String directoryText(Workspace workspace) {
        var previous = SecurityContextHolder.getContext();
        var context = SecurityContextHolder.createEmptyContext();
        if (readerId > 0)
            context.setAuthentication(new JwtAuthenticationToken(Jwt.withTokenValue("member")
                    .header("alg", "none")
                    .subject(Long.toString(readerId))
                    .build()));
        SecurityContextHolder.setContext(context);
        try {
            return directory.list(workspace.getId(), null, PageRequest.of(0, 100)).getContent().stream()
                    .map(item -> item.reference().toString())
                    .collect(Collectors.joining("\n"));
        } finally {
            SecurityContextHolder.setContext(previous);
        }
    }

    private Workspace gitLabWorkspace(String slug, User owner, IdentityProvider source) {
        Workspace workspace = createWorkspace(slug, slug, "shared-org", AccountType.ORG, owner);
        Connection unsaved = new Connection(
                workspace.getId(), IntegrationKind.GITLAB, new GitLabConfig(source.getServerUrl(), 42L, null));
        ConnectionFixtures.confirmRoot(unsaved, new Connection.Root(42L, AccountType.ORG, "shared-org", null));
        unsaved.setCredentials(new BearerToken(tokenOf(workspace), null), credentialConverter);
        Connection connection = connections.saveAndFlush(unsaved);
        ConnectionFixtures.connect(connectionLifecycle, connection);
        WorkspaceTestFixtures.selectRepositories(workspace, RepositorySelection.ALL);
        return workspace;
    }

    private Workspace gitHubTokenWorkspace(String slug) {
        return gitHubTokenWorkspace(slug, null);
    }

    /** A workspace whose token reads {@code serverUrl}, or github.com when it names none. */
    private Workspace gitHubTokenWorkspace(String slug, @Nullable String serverUrl) {
        Workspace workspace = workspaces.save(WorkspaceTestFixtures.activeWorkspace(slug));
        Connection connection =
                new Connection(workspace.getId(), IntegrationKind.GITHUB, new GitHubPatConfig(serverUrl));
        connection.setCredentials(new BearerToken(tokenOf(workspace), null), credentialConverter);
        connection.setDisplayName(workspace.getAccountLogin());
        ReflectionTestUtils.setField(connection, "state", ConnectionState.ACTIVE);
        connections.saveAndFlush(connection);
        return workspace;
    }

    private Repository repository(IdentityProvider provider, long nativeId, String path) {
        Repository repository = new Repository();
        repository.setProviderId(Objects.requireNonNull(provider.getId()));
        repository.setNativeId(nativeId);
        repository.setNameWithOwner(path);
        repository.setName(path.substring(path.lastIndexOf('/') + 1));
        repository.setHtmlUrl(provider.getServerUrl() + "/" + path);
        repository.setPrivate(true);
        repository.setVisibility(Repository.Visibility.PRIVATE);
        repository.setDefaultBranch("main");
        repository.setCreatedAt(Instant.now());
        repository.setUpdatedAt(Instant.now());
        repository.setPushedAt(Instant.now());
        var saved = repositories.saveAndFlush(repository);
        if (provider.getType() == IdentityProviderType.GITLAB)
            WorkspaceTestFixtures.enabledGitLabFeatures(proof, saved.getId());
        return saved;
    }

    private Issue issue(Repository repository) {
        Issue issue = new Issue();
        issue.setProviderId(repository.getProviderId());
        issue.setRepository(repository);
        issue.setNativeId(repository.getNativeId() + 1);
        issue.setNumber(1);
        issue.setTitle(ISSUE_TITLE);
        issue.setState(Issue.State.OPEN);
        issue.setHtmlUrl(repository.getHtmlUrl() + "/issues/1");
        return issues.saveAndFlush(issue);
    }

    private PullRequest pullRequest(Repository repository) {
        PullRequest pull = new PullRequest();
        pull.setProviderId(repository.getProviderId());
        pull.setRepository(repository);
        pull.setNativeId(repository.getNativeId() + 2);
        pull.setNumber(2);
        pull.setTitle(PULL_TITLE);
        pull.setBody(MARKER + " description");
        pull.setState(Issue.State.OPEN);
        pull.setHtmlUrl(repository.getHtmlUrl() + "/pull/2");
        pull.setCreatedAt(Instant.now());
        pull.setUpdatedAt(Instant.now());
        pull.setBaseRefName("main");
        pull.setHeadRefName("topic");
        pull.setBaseRefOid("a".repeat(40));
        pull.setHeadRefOid("b".repeat(40));
        return pulls.saveAndFlush(pull);
    }

    private static String project(String origin, long nativeId, String path) {
        return """
                {"data":{"project":{"id":"gid://gitlab/Project/%s","fullPath":"%s","name":"%s",
                  "webUrl":"%s/%s","visibility":"private","group":null}}}
                """.formatted(nativeId, path, path.substring(path.lastIndexOf('/') + 1), origin, path);
    }

    /** A provider client bound to one workspace's credential that answers every request with {@code body}. */
    private static HttpGraphQlClient answering(String body) {
        return gitHubClient(request -> Mono.just(ok(body)));
    }

    /** GitLab answers this workspace, if the request carries its stored token to its stored server. */
    private void answerGitLab(Workspace workspace, String origin, ExchangeFunction answers) {
        long workspaceId = workspace.getId();
        var grant = stored(workspace, IntegrationKind.GITLAB);
        var client = GitLabCallsFixture.answeredBy(sourceCredentials, request -> {
            assertThat(request.url()).hasToString(origin + "/api/graphql");
            assertThat(request.headers().getFirst(HttpHeaders.AUTHORIZATION)).isEqualTo("Bearer " + tokenOf(workspace));
            return answers.exchange(request);
        });
        when(gitlab.ofWorkspace(workspaceId, grant)).thenAnswer(call -> client.ofWorkspace(workspaceId, grant));
    }

    private static ClientResponse ok(String body) {
        return ClientResponse.create(HttpStatus.OK)
                .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                .body(body)
                .build();
    }

    /** A provider client bound to one workspace's credential whose requests {@code exchange} answers. */
    private static HttpGraphQlClient gitHubClient(ExchangeFunction exchange) {
        return HttpGraphQlClient.builder(WebClient.builder().exchangeFunction(exchange))
                .url("https://api.github.com/graphql")
                .documentSource(new FragmentMergingDocumentSource(
                        List.of(
                                new ClassPathResource("graphql/github/operations/"),
                                new ClassPathResource("graphql/github/fragments/")),
                        List.of(".graphql", ".gql"),
                        List.of(
                                new ClassPathResource(GitHubGraphQlFragments.ACTOR_FRAGMENTS_RESOURCE),
                                new ClassPathResource(GitHubGraphQlFragments.COMMIT_ENRICHMENT_FIELDS_RESOURCE))))
                .build();
    }
}
