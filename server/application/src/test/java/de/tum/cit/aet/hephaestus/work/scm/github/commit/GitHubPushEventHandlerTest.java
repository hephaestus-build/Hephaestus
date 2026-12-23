package de.tum.cit.aet.hephaestus.work.scm.github.commit;

import static de.tum.cit.aet.hephaestus.connections.connection.SourceConnectionFixtures.gitHubApp;
import static de.tum.cit.aet.hephaestus.connections.connection.SourceConnectionFixtures.token;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonSourceNamespace;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.connections.connection.CredentialUnreadableException;
import de.tum.cit.aet.hephaestus.connections.connection.SourceAccess;
import de.tum.cit.aet.hephaestus.connections.connection.SourceCredentials;
import de.tum.cit.aet.hephaestus.connections.inbox.DeliveryInbox;
import de.tum.cit.aet.hephaestus.connections.inbox.EventPayloadDeserializer;
import de.tum.cit.aet.hephaestus.connections.inbox.RejectedInboxWrite;
import de.tum.cit.aet.hephaestus.connections.provider.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderReply;
import de.tum.cit.aet.hephaestus.connections.provider.github.GitHubInstallationTokens;
import de.tum.cit.aet.hephaestus.connections.provider.github.InstallationSuspendedException;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.PassThroughTransactionTemplate;
import de.tum.cit.aet.hephaestus.testconfig.TestEntities;
import de.tum.cit.aet.hephaestus.work.scm.common.SourceWrites;
import de.tum.cit.aet.hephaestus.work.scm.common.SourceWrites.SourceGrant;
import de.tum.cit.aet.hephaestus.work.scm.domain.commit.CommitAuthorResolver;
import de.tum.cit.aet.hephaestus.work.scm.domain.commit.CommitDetails;
import de.tum.cit.aet.hephaestus.work.scm.domain.commit.CommitDetailsPersister;
import de.tum.cit.aet.hephaestus.work.scm.domain.commit.CommitDetailsPersister.Outcome;
import de.tum.cit.aet.hephaestus.work.scm.domain.commit.CommitRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.common.DataSource;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.GitRepositoryManager;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.GitRepositoryManager.GitOperationException;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.RepositoryKey;
import de.tum.cit.aet.hephaestus.work.scm.events.ScmDomainEvent;
import de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubEventAction;
import de.tum.cit.aet.hephaestus.work.scm.github.repository.dto.GitHubRepositoryRefDTO;
import de.tum.cit.aet.hephaestus.work.scm.github.workspace.GitHubGitAccess;
import de.tum.cit.aet.hephaestus.workspaces.spi.ScopeIdResolver;
import java.io.IOException;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Named;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.springframework.context.ApplicationEventPublisher;

class GitHubPushEventHandlerTest extends BaseUnitTest {

    private static final SourceGrant GRANT =
            new SourceGrant(1L, new ConnectionFencingToken(5L, IntegrationKind.GITHUB, 2L, 3L));

    @Mock
    private GitRepositoryManager gitRepositoryManager;

    @Mock
    private GitHubInstallationTokens installationTokens;

    @Mock
    private SourceCredentials credentials;

    @Mock
    private RepositoryRepository repositoryRepository;

    @Mock
    private IdentityProviderLookup identityProviders;

    @Mock
    private CommitRepository commitRepository;

    @Mock
    private CommitAuthorResolver authorResolver;

    @Mock
    private ApplicationEventPublisher eventPublisher;

    @Mock
    private ScopeIdResolver scopeIdResolver;

    @Mock
    private SourceWrites sourceWrites;

    @Mock
    private EventPayloadDeserializer deserializer;

    @Mock
    private CommitDetailsPersister persister;

    private GitHubPushEventHandler handler;

    @BeforeEach
    void setUp() {
        handler = new GitHubPushEventHandler(
                gitRepositoryManager,
                new GitHubGitAccess(credentials, installationTokens),
                repositoryRepository,
                identityProviders,
                commitRepository,
                persister,
                authorResolver,
                eventPublisher,
                scopeIdResolver,
                sourceWrites,
                deserializer,
                new PassThroughTransactionTemplate());
    }

    private void stubRepositoryLookup(Optional<Repository> repository) {
        when(identityProviders.findId(IdentityProviderType.GITHUB, PersonSourceNamespace.GITHUB_DEFAULT_URL))
                .thenReturn(Optional.of(Objects.requireNonNull(TestEntities.gitProvider(1L, IdentityProviderType.GITHUB)
                        .getId())));
        when(repositoryRepository.findByNativeIdAndProviderId(100L, 1L)).thenReturn(repository);
    }

    /** Feeds the walk the way JGit does: ask which shas are captured, then hand over each commit. */
    private void stubCommitRange(List<CommitDetails> commits) {
        doAnswer(invocation -> {
                    Function<List<String>, Set<String>> captured = invocation.getArgument(3);
                    Set<String> existing = captured.apply(
                            commits.stream().map(CommitDetails::sha).toList());
                    Consumer<CommitDetails> consumer = invocation.getArgument(4);
                    commits.stream()
                            .filter(commit -> !existing.contains(commit.sha()))
                            .forEach(consumer);
                    return null;
                })
                .when(gitRepositoryManager)
                .forEachCommitInRange(any(), any(), any(), any(), any());
    }

    // Test Data Builders

    private static GitHubRepositoryRefDTO createRepoRef(@Nullable Long id, String fullName) {
        return new GitHubRepositoryRefDTO(
                id, "node_" + id, fullName.split("/", -1)[1], fullName, false, "https://github.com/" + fullName, null);
    }

    private static GitHubPushEventDTO.PushCommit createPushCommit(
            String sha, String message, List<String> added, List<String> modified, List<String> removed) {
        return new GitHubPushEventDTO.PushCommit(
                sha,
                "tree123",
                message,
                Instant.parse("2024-01-15T10:30:00Z"),
                "https://github.com/owner/repo/commit/" + sha,
                new GitHubPushEventDTO.CommitUser("Author", "author@test.com", "authoruser"),
                new GitHubPushEventDTO.CommitUser("Committer", "committer@test.com", "committeruser"),
                added,
                removed,
                modified,
                true);
    }

    private static GitHubPushEventDTO createBasicPushEvent(
            String ref, boolean deleted, List<GitHubPushEventDTO.PushCommit> commits) {
        return new GitHubPushEventDTO(
                ref,
                "abc123",
                "def456",
                false,
                deleted,
                false,
                "https://github.com/owner/repo/compare/abc123...def456",
                commits,
                commits != null && !commits.isEmpty() ? commits.get(commits.size() - 1) : null,
                createRepoRef(100L, "owner/repo"),
                new GitHubPushEventDTO.Pusher("pusher", "pusher@test.com"),
                new GitHubPushEventDTO.Sender(1L, "pusheruser"),
                new GitHubPushEventDTO.InstallationRef(42L, "node123"));
    }

    private static CommitDetails createCommitInfo(String sha) {
        return new CommitDetails(
                sha,
                "msg",
                null,
                "Author",
                "author@test.com",
                Instant.parse("2024-01-15T10:30:00Z"),
                "Committer",
                "committer@test.com",
                Instant.parse("2024-01-15T10:30:00Z"),
                0,
                0,
                0,
                List.of(),
                List.of(),
                "msg");
    }

    private Repository createMockRepository(Long id, String nameWithOwner, String defaultBranch) {
        Repository repo = TestEntities.repository(id, nameWithOwner, defaultBranch);
        repo.setOrganization(null);
        repo.setProviderId(1L);
        return repo;
    }

    private void mockActiveScopeForRepo(String nameWithOwner) {
        when(scopeIdResolver.findScopeIdByRepositoryName(nameWithOwner)).thenReturn(Optional.of(1L));
        when(sourceWrites.find(1L, IntegrationKind.GITHUB)).thenReturn(Optional.of(GRANT));
    }

    private void mockWorkspaceConnection(SourceAccess source) {
        when(credentials.withToken(1L)).thenReturn(Optional.of(source));
    }

    private static SourceAccess appConnection(@Nullable Long installationId) {
        return new SourceAccess(gitHubApp(10L, installationId), null);
    }

    private static SourceAccess tokenConnection(IntegrationKind kind, String serverUrl, @Nullable String token) {
        return new SourceAccess(token(kind, 10L, serverUrl), token == null ? null : new BearerToken(token, null));
    }

    @Nested
    class HandlerKey {

        @Test
        @DisplayName("should bind to repository.push under the unified registry")
        void shouldReturnPushEventType() {
            assertThat(handler.key().eventType()).isEqualTo("repository.push");
            assertThat(handler.key().kind()).isEqualTo(IntegrationKind.GITHUB);
        }
    }

    @Nested
    class SkipConditions {

        @Test
        void shouldSkipBranchDeletionEvents() {
            var event = createBasicPushEvent("refs/heads/feature", true, List.of());

            handler.handleEvent(event);

            verify(repositoryRepository, never()).findByNativeIdAndProviderId(anyLong(), anyLong());
            verify(commitRepository, never()).upsertPushedCommit(any(), anyInt(), any());
        }

        @Test
        void shouldSkipEventsWithNullCommits() {
            var event = new GitHubPushEventDTO(
                    "refs/heads/main",
                    "abc123",
                    "def456",
                    false,
                    false,
                    false,
                    "https://github.com/owner/repo/compare/abc123...def456",
                    null,
                    null,
                    createRepoRef(100L, "owner/repo"),
                    new GitHubPushEventDTO.Pusher("pusher", "pusher@test.com"),
                    null,
                    null);

            handler.handleEvent(event);

            verify(repositoryRepository, never()).findByNativeIdAndProviderId(anyLong(), anyLong());
        }

        @Test
        void shouldSkipEventsWithEmptyCommitsList() {
            var event = createBasicPushEvent("refs/heads/main", false, List.of());

            handler.handleEvent(event);

            verify(repositoryRepository, never()).findByNativeIdAndProviderId(anyLong(), anyLong());
        }

        @Test
        void shouldSkipWhenTheGitHubProviderIsUnavailable() {
            var commit = createPushCommit("sha1", "message", List.of("file.txt"), List.of(), List.of());
            var event = createBasicPushEvent("refs/heads/main", false, List.of(commit));
            when(identityProviders.findId(IdentityProviderType.GITHUB, PersonSourceNamespace.GITHUB_DEFAULT_URL))
                    .thenReturn(Optional.empty());

            handler.handleEvent(event);

            verifyNoInteractions(
                    repositoryRepository, commitRepository, gitRepositoryManager, installationTokens, credentials);
        }

        @Test
        void shouldSkipWhenRepositoryNotFoundInDatabase() {
            var commit = createPushCommit("sha1", "message", List.of("file.txt"), List.of(), List.of());
            var event = createBasicPushEvent("refs/heads/main", false, List.of(commit));

            stubRepositoryLookup(Optional.empty());

            handler.handleEvent(event);

            verify(commitRepository, never()).upsertPushedCommit(any(), anyInt(), any());
        }

        @Test
        void shouldSkipWhenRepositoryRefHasNullId() {
            var commit = createPushCommit("sha1", "message", List.of("file.txt"), List.of(), List.of());
            var event = new GitHubPushEventDTO(
                    "refs/heads/main",
                    "abc123",
                    "def456",
                    false,
                    false,
                    false,
                    null,
                    List.of(commit),
                    commit,
                    createRepoRef(null, "owner/repo"),
                    new GitHubPushEventDTO.Pusher("pusher", "pusher@test.com"),
                    null,
                    null);

            handler.handleEvent(event);

            verify(repositoryRepository, never()).findByNativeIdAndProviderId(anyLong(), anyLong());
        }

        @Test
        void shouldSkipWhenPushIsNotToDefaultBranch() {
            var commit = createPushCommit("sha1", "message", List.of("file.txt"), List.of(), List.of());
            var event = createBasicPushEvent("refs/heads/feature-branch", false, List.of(commit));

            Repository repo = createMockRepository(100L, "owner/repo", "main");
            stubRepositoryLookup(Optional.of(repo));

            handler.handleEvent(event);

            verify(commitRepository, never()).upsertPushedCommit(any(), anyInt(), any());
        }
    }

    @Nested
    class WebhookProcessing {

        @Test
        void shouldProcessCommitsViaWebhookWhenGitIsDisabled() {
            var commit = createPushCommit(
                    "abc123def456789012345678901234567890abcd",
                    "feat: add feature",
                    List.of("newfile.txt"),
                    List.of("existing.txt"),
                    List.of());
            var event = createBasicPushEvent("refs/heads/main", false, List.of(commit));

            Repository repo = createMockRepository(100L, "owner/repo", "main");
            stubRepositoryLookup(Optional.of(repo));
            when(gitRepositoryManager.isEnabled()).thenReturn(false);

            handler.handleEvent(event);

            verify(commitRepository)
                    .upsertPushedCommit(
                            argThat(pushed -> Objects.equals(pushed.sha(), "abc123def456789012345678901234567890abcd")
                                    && Objects.equals(pushed.message(), "feat: add feature")
                                    && Objects.equals(
                                            pushed.htmlUrl(),
                                            "https://github.com/owner/repo/commit/abc123def456789012345678901234567890abcd")
                                    && Objects.equals(pushed.repositoryId(), 100L)),
                            eq(2),
                            any());
        }

        @Test
        void shouldProcessMultipleCommits() {
            var commit1 = createPushCommit(
                    "sha1aabbccdd112233445566778899aabbccddeeff", "first", List.of("f1.txt"), List.of(), List.of());
            var commit2 = createPushCommit(
                    "sha2aabbccdd112233445566778899aabbccddeeff", "second", List.of(), List.of("f1.txt"), List.of());
            var event = createBasicPushEvent("refs/heads/main", false, List.of(commit1, commit2));

            Repository repo = createMockRepository(100L, "owner/repo", "main");
            stubRepositoryLookup(Optional.of(repo));
            when(gitRepositoryManager.isEnabled()).thenReturn(false);

            handler.handleEvent(event);

            verify(commitRepository, times(2))
                    .upsertPushedCommit(
                            argThat(pushed -> Objects.equals(pushed.repositoryId(), 100L)), anyInt(), any());
        }

        @Test
        void shouldResolveAuthorByUsername() {
            var commit = createPushCommit(
                    "sha1aabbccdd112233445566778899aabbccddeeff", "msg", List.of(), List.of(), List.of());
            var event = createBasicPushEvent("refs/heads/main", false, List.of(commit));

            Repository repo = createMockRepository(100L, "owner/repo", "main");
            stubRepositoryLookup(Optional.of(repo));
            when(gitRepositoryManager.isEnabled()).thenReturn(false);

            when(authorResolver.resolveByLogin(eq("authoruser"), any())).thenReturn(42L);
            when(authorResolver.resolveByLogin(eq("committeruser"), any())).thenReturn(43L);

            handler.handleEvent(event);

            verify(commitRepository)
                    .upsertPushedCommit(
                            argThat(pushed -> Objects.equals(pushed.repositoryId(), 100L)
                                    && Objects.equals(pushed.author().userId(), 42L)
                                    && Objects.equals(pushed.committer().userId(), 43L)),
                            eq(0),
                            any());
        }

        @Test
        void shouldHandleCommitsWithNullAuthorUsername() {
            var commit = new GitHubPushEventDTO.PushCommit(
                    "sha1aabbccdd112233445566778899aabbccddeeff",
                    "tree123",
                    "message",
                    Instant.parse("2024-01-15T10:30:00Z"),
                    "https://github.com/owner/repo/commit/sha1",
                    new GitHubPushEventDTO.CommitUser("Author", "author@test.com", null),
                    null, // null committer
                    List.of("file.txt"),
                    List.of(),
                    List.of(),
                    true);
            var event = createBasicPushEvent("refs/heads/main", false, List.of(commit));

            Repository repo = createMockRepository(100L, "owner/repo", "main");
            stubRepositoryLookup(Optional.of(repo));
            when(gitRepositoryManager.isEnabled()).thenReturn(false);
            when(authorResolver.resolveByLogin(eq(null), any())).thenReturn(null);

            handler.handleEvent(event);

            verify(commitRepository)
                    .upsertPushedCommit(
                            argThat(pushed -> Objects.equals(pushed.repositoryId(), 100L)
                                    && pushed.author().userId() == null
                                    && pushed.committer().userId() == null),
                            anyInt(),
                            any());
        }

        @Test
        void shouldCountChangedFilesCorrectly() {
            var commit = createPushCommit(
                    "sha1aabbccdd112233445566778899aabbccddeeff",
                    "changes",
                    List.of("new1.txt", "new2.txt"), // 2 added
                    List.of("mod1.txt"), // 1 modified
                    List.of("del1.txt", "del2.txt", "del3.txt") // 3 removed
                    );
            var event = createBasicPushEvent("refs/heads/main", false, List.of(commit));

            Repository repo = createMockRepository(100L, "owner/repo", "main");
            stubRepositoryLookup(Optional.of(repo));
            when(gitRepositoryManager.isEnabled()).thenReturn(false);

            handler.handleEvent(event);

            verify(commitRepository)
                    .upsertPushedCommit(argThat(pushed -> Objects.equals(pushed.repositoryId(), 100L)), eq(6), any());
        }

        @Test
        void shouldExtractMessageHeadlineAndBodyCorrectly() {
            var commit = createPushCommit(
                    "sha1aabbccdd112233445566778899aabbccddeeff",
                    "feat: add feature\n\nThis is the body.\nWith multiple lines.",
                    List.of("file.txt"),
                    List.of(),
                    List.of());
            var event = createBasicPushEvent("refs/heads/main", false, List.of(commit));

            Repository repo = createMockRepository(100L, "owner/repo", "main");
            stubRepositoryLookup(Optional.of(repo));
            when(gitRepositoryManager.isEnabled()).thenReturn(false);

            handler.handleEvent(event);

            verify(commitRepository)
                    .upsertPushedCommit(
                            argThat(pushed -> Objects.equals(pushed.message(), "feat: add feature")
                                    && Objects.equals(pushed.messageBody(), "This is the body.\nWith multiple lines.")
                                    && Objects.equals(pushed.repositoryId(), 100L)),
                            anyInt(),
                            any());
        }
    }

    @Nested
    class LocalGitProcessing {

        @Test
        void shouldFetchWithTheInstallationOfTheWorkspaceWhenThePayloadNamesAnotherOne() {
            var commit = createPushCommit(
                    "sha1aabbccdd112233445566778899aabbccddeeff", "msg", List.of(), List.of(), List.of());
            var event = createBasicPushEvent("refs/heads/main", false, List.of(commit));

            Repository repo = createMockRepository(100L, "owner/repo", "main");
            stubRepositoryLookup(Optional.of(repo));
            mockActiveScopeForRepo("owner/repo");
            when(gitRepositoryManager.isEnabled()).thenReturn(true);
            mockWorkspaceConnection(appConnection(77L));
            when(installationTokens.isAppConfigured()).thenReturn(true);
            when(installationTokens.installationToken(77L)).thenReturn("test-token");

            handler.handleEvent(event);

            var key = new RepositoryKey(1, 100);
            verify(gitRepositoryManager).ensureRepository(key, "https://github.com/owner/repo.git", "test-token");
            verify(gitRepositoryManager).forEachCommitInRange(eq(key), eq("abc123"), eq("def456"), any(), any());
        }

        @Test
        void shouldFetchWithThePersonalTokenOfTheWorkspaceWhenThePayloadNamesAnInstallation() {
            mockWorkspaceConnection(tokenConnection(IntegrationKind.GITHUB, "https://github.com", "personal"));

            handlePushOfActiveScope();

            verify(gitRepositoryManager)
                    .ensureRepository(new RepositoryKey(1, 100), "https://github.com/owner/repo.git", "personal");
            verifyNoInteractions(installationTokens);
        }

        @Test
        void shouldFetchWithoutATokenWhenTheServerHasNoAppConfigured() {
            mockWorkspaceConnection(appConnection(77L));

            handlePushOfActiveScope();

            verify(gitRepositoryManager)
                    .ensureRepository(new RepositoryKey(1, 100), "https://github.com/owner/repo.git", null);
            verify(installationTokens, never()).installationToken(anyLong());
        }

        static Stream<Named<Optional<SourceAccess>>> sourcesWithoutAccess() {
            return Stream.of(
                    Named.of("no active connection", Optional.empty()),
                    Named.of(
                            "no stored token",
                            Optional.of(tokenConnection(IntegrationKind.GITHUB, "https://github.com", null))),
                    Named.of(
                            "blank token",
                            Optional.of(tokenConnection(IntegrationKind.GITHUB, "https://github.com", " "))),
                    Named.of(
                            "another GitHub server",
                            Optional.of(tokenConnection(
                                    IntegrationKind.GITHUB, "https://github.example.test", "personal"))),
                    Named.of(
                            "another provider",
                            Optional.of(tokenConnection(IntegrationKind.GITLAB, "https://github.com", "personal"))));
        }

        @ParameterizedTest
        @MethodSource("sourcesWithoutAccess")
        void shouldStoreThePayloadCommitsWithoutAFetchWhenTheWorkspaceHasNoAccess(Optional<SourceAccess> source) {
            when(credentials.withToken(1L)).thenReturn(source);

            handlePushOfActiveScope();

            assertPayloadStoredWithoutAFetch();
            verifyNoInteractions(installationTokens);
        }

        @Test
        void shouldStoreThePayloadCommitsWithoutAFetchWhenTheStoredTokenIsUnreadable() {
            when(credentials.withToken(1L))
                    .thenThrow(new CredentialUnreadableException(
                            10L, IntegrationKind.GITHUB, new IllegalStateException("another key")));

            handlePushOfActiveScope();

            assertPayloadStoredWithoutAFetch();
        }

        @Test
        void shouldStoreThePayloadCommitsWithoutAFetchWhenTheConnectionHasNoInstallation() {
            mockWorkspaceConnection(appConnection(null));
            when(installationTokens.isAppConfigured()).thenReturn(true);

            handlePushOfActiveScope();

            assertPayloadStoredWithoutAFetch();
            verify(installationTokens, never()).installationToken(anyLong());
        }

        @Test
        void shouldStoreThePayloadCommitsWithoutAFetchWhenGitHubGivesNoInstallationToken() {
            mockWorkspaceConnection(appConnection(77L));
            when(installationTokens.isAppConfigured()).thenReturn(true);
            when(installationTokens.installationToken(77L)).thenThrow(new InstallationSuspendedException(77L));

            handlePushOfActiveScope();

            assertPayloadStoredWithoutAFetch();
        }

        @Test
        void shouldStoreThePayloadCommitsWithoutAFetchWhenGitHubLimitsTheToken() {
            mockWorkspaceConnection(appConnection(77L));
            when(installationTokens.isAppConfigured()).thenReturn(true);
            when(installationTokens.installationToken(77L))
                    .thenThrow(new ProviderReply.ThrottleException(Instant.now().plusSeconds(60)));

            handlePushOfActiveScope();

            assertPayloadStoredWithoutAFetch();
        }

        /** A push of one commit to the default branch, in a delivery that names installation 42. */
        private void handlePushOfActiveScope() {
            var commit = createPushCommit(
                    "sha1aabbccdd112233445566778899aabbccddeeff", "msg", List.of("file.txt"), List.of(), List.of());
            stubRepositoryLookup(Optional.of(createMockRepository(100L, "owner/repo", "main")));
            mockActiveScopeForRepo("owner/repo");
            when(gitRepositoryManager.isEnabled()).thenReturn(true);

            handler.handleEvent(createBasicPushEvent("refs/heads/main", false, List.of(commit)));
        }

        private void assertPayloadStoredWithoutAFetch() {
            verify(gitRepositoryManager, never()).ensureRepository(any(), any(), any());
            verify(gitRepositoryManager, never()).forEachCommitInRange(any(), any(), any(), any(), any());
            verify(commitRepository)
                    .upsertPushedCommit(
                            argThat(pushed ->
                                    Objects.equals(pushed.sha(), "sha1aabbccdd112233445566778899aabbccddeeff")),
                            eq(0),
                            any());
        }

        @Test
        void shouldFallBackToWebhookOnGitFailure() {
            var commit = createPushCommit(
                    "sha1aabbccdd112233445566778899aabbccddeeff", "msg", List.of("file.txt"), List.of(), List.of());
            var event = createBasicPushEvent("refs/heads/main", false, List.of(commit));

            Repository repo = createMockRepository(100L, "owner/repo", "main");
            stubRepositoryLookup(Optional.of(repo));
            mockActiveScopeForRepo("owner/repo");
            when(gitRepositoryManager.isEnabled()).thenReturn(true);
            mockWorkspaceConnection(appConnection(77L));
            doThrow(new GitOperationException("Git clone failed", new IOException()))
                    .when(gitRepositoryManager)
                    .ensureRepository(any(RepositoryKey.class), any(), any());

            handler.handleEvent(event);

            // Should fall back to webhook processing without a file count (keeps the stored one)
            verify(commitRepository)
                    .upsertPushedCommit(argThat(pushed -> Objects.equals(pushed.repositoryId(), 100L)), eq(0), any());
        }

        @Test
        void shouldFallBackToWebhookWhenTheWalkCannotReadACommit() {
            var commit = createPushCommit("corrupt", "msg", List.of("file.txt"), List.of(), List.of());
            stubLocalGitPush();
            when(persister.persist(any(), any(), any())).thenReturn(Outcome.CAPTURED);
            doAnswer(invocation -> {
                        invocation.<Consumer<CommitDetails>>getArgument(4).accept(createCommitInfo("fine"));
                        throw new GitOperationException("Cannot read commit corrupt", new IOException());
                    })
                    .when(gitRepositoryManager)
                    .forEachCommitInRange(any(), any(), any(), any(), any());

            handler.handleEvent(createBasicPushEvent("refs/heads/main", false, List.of(commit)));

            verify(persister).persist(eq(createCommitInfo("fine")), any(), any());
            verify(commitRepository)
                    .upsertPushedCommit(argThat(pushed -> Objects.equals(pushed.sha(), "corrupt")), eq(0), any());
        }

        @ParameterizedTest
        @MethodSource(RejectedInboxWrite.REFUSALS)
        void shouldStopTheWalkWithoutAFallbackWhenTheInboxRefusesAWrite(RuntimeException refused) {
            var commit = createPushCommit("second", "msg", List.of("file.txt"), List.of(), List.of());
            var event = createBasicPushEvent("refs/heads/main", false, List.of(commit));
            stubLocalGitPush();
            stubCommitRange(List.of(createCommitInfo("first"), createCommitInfo("second")));
            when(persister.persist(any(), any(), any())).thenAnswer(call -> {
                DeliveryInbox.current().claim("capture");
                return Outcome.CAPTURED;
            });

            assertThatThrownBy(() -> RejectedInboxWrite.during(refused, () -> handler.handleEvent(event)))
                    .isSameAs(refused);

            verify(persister).persist(any(), any(), any());
            verify(commitRepository, never()).upsertPushedCommit(any(), anyInt(), any());
        }

        private void stubLocalGitPush() {
            stubRepositoryLookup(Optional.of(createMockRepository(100L, "owner/repo", "main")));
            mockActiveScopeForRepo("owner/repo");
            when(gitRepositoryManager.isEnabled()).thenReturn(true);
            mockWorkspaceConnection(appConnection(77L));
        }

        @Test
        void shouldHandEachCapturedCommitToThePersisterWithoutTouchingTheWebhookPath() {
            var commit = createPushCommit(
                    "sha1aabbccdd112233445566778899aabbccddeeff", "msg", List.of(), List.of(), List.of());
            var event = createBasicPushEvent("refs/heads/main", false, List.of(commit));

            Repository repo = createMockRepository(100L, "owner/repo", "main");
            stubRepositoryLookup(Optional.of(repo));
            mockActiveScopeForRepo("owner/repo");
            when(gitRepositoryManager.isEnabled()).thenReturn(true);
            mockWorkspaceConnection(appConnection(77L));
            when(persister.persist(any(), any(), any())).thenReturn(Outcome.CAPTURED);
            CommitDetails commitInfo = createCommitInfo("sha1aabbccdd112233445566778899aabbccddeeff");
            stubCommitRange(List.of(commitInfo));

            handler.handleEvent(event);

            verify(persister).persist(eq(commitInfo), eq(repo), any());
            verify(commitRepository, never()).upsertPushedCommit(any(), anyInt(), any());
            verify(eventPublisher, never()).publishEvent(any(Object.class));
        }

        @Test
        void shouldAskTheRepositoryWhichShasAreCapturedWhenWalking() {
            var commit = createPushCommit(
                    "sha1aabbccdd112233445566778899aabbccddeeff", "msg", List.of(), List.of(), List.of());
            var event = createBasicPushEvent("refs/heads/main", false, List.of(commit));

            Repository repo = createMockRepository(100L, "owner/repo", "main");
            stubRepositoryLookup(Optional.of(repo));
            mockActiveScopeForRepo("owner/repo");
            when(gitRepositoryManager.isEnabled()).thenReturn(true);
            mockWorkspaceConnection(appConnection(77L));
            when(persister.persist(any(), any(), any())).thenReturn(Outcome.CAPTURED);
            stubCommitRange(List.of(createCommitInfo("first"), createCommitInfo("second")));

            handler.handleEvent(event);

            verify(commitRepository).findGitDetailsCapturedShas(100L, List.of("first", "second"));
        }

        @Test
        void shouldHandAWebhookOriginToThePersisterWhenWalking() {
            when(persister.persist(any(), any(), any())).thenReturn(Outcome.CAPTURED);
            var commit = createPushCommit(
                    "sha1aabbccdd112233445566778899aabbccddeeff", "msg", List.of(), List.of(), List.of());
            var event = createBasicPushEvent("refs/heads/main", false, List.of(commit));

            Repository repo = createMockRepository(100L, "owner/repo", "main");
            stubRepositoryLookup(Optional.of(repo));
            mockActiveScopeForRepo("owner/repo");
            when(gitRepositoryManager.isEnabled()).thenReturn(true);
            mockWorkspaceConnection(appConnection(77L));
            when(authorResolver.resolveByEmail("author@test.com", 1L, IdentityProviderType.GITHUB))
                    .thenReturn(42L);
            CommitDetails commitInfo = createCommitInfo("sha1aabbccdd112233445566778899aabbccddeeff");
            stubCommitRange(List.of(commitInfo));

            handler.handleEvent(event);

            ArgumentCaptor<CommitDetailsPersister.Origin> origin =
                    ArgumentCaptor.forClass(CommitDetailsPersister.Origin.class);
            verify(persister).persist(eq(commitInfo), eq(repo), origin.capture());
            assertThat(origin.getValue().scopeId()).isEqualTo(1L);
            assertThat(origin.getValue().grant()).isEqualTo(GRANT);
            assertThat(origin.getValue().dataSource()).isEqualTo(DataSource.WEBHOOK);
            assertThat(origin.getValue().provider()).isEqualTo(IdentityProviderType.GITHUB);
            assertThat(origin.getValue().commitUrl().apply("abc"))
                    .isEqualTo("https://github.com/owner/repo/commit/abc");
            assertThat(origin.getValue().userIdByEmail().apply("author@test.com"))
                    .isEqualTo(42L);
        }

        @Test
        void shouldFallBackToWebhookWithNullStatsWhenOneCommitCaptureFails() {
            when(persister.persist(any(), any(), any()))
                    .thenAnswer(invocation -> "broken"
                                    .equals(invocation
                                            .<CommitDetails>getArgument(0)
                                            .sha())
                            ? Outcome.FAILED
                            : Outcome.CAPTURED);
            var commit = createPushCommit("broken", "msg", List.of("file.txt"), List.of(), List.of());
            var event = createBasicPushEvent("refs/heads/main", false, List.of(commit));

            Repository repo = createMockRepository(100L, "owner/repo", "main");
            stubRepositoryLookup(Optional.of(repo));
            mockActiveScopeForRepo("owner/repo");
            when(gitRepositoryManager.isEnabled()).thenReturn(true);
            mockWorkspaceConnection(appConnection(77L));
            stubCommitRange(List.of(createCommitInfo("fine"), createCommitInfo("broken")));

            handler.handleEvent(event);

            verify(commitRepository)
                    .upsertPushedCommit(
                            argThat(pushed -> Objects.equals(pushed.sha(), "broken")
                                    && Objects.equals(pushed.repositoryId(), 100L)),
                            eq(0),
                            any());
        }

        @Test
        void shouldStoreNothingMoreWhenTheConnectionEndsDuringTheWalk() {
            var commit = createPushCommit("second", "msg", List.of("file.txt"), List.of(), List.of());
            var event = createBasicPushEvent("refs/heads/main", false, List.of(commit));
            Repository repo = createMockRepository(100L, "owner/repo", "main");
            stubRepositoryLookup(Optional.of(repo));
            mockActiveScopeForRepo("owner/repo");
            when(gitRepositoryManager.isEnabled()).thenReturn(true);
            mockWorkspaceConnection(appConnection(77L));
            when(persister.persist(any(), any(), any())).thenThrow(new ConnectionEndedException(1L));
            stubCommitRange(List.of(createCommitInfo("first"), createCommitInfo("second")));

            handler.handleEvent(event);

            verify(persister).persist(any(), any(), any());
            verify(commitRepository, never()).upsertPushedCommit(any(), anyInt(), any());
        }

        @Test
        void shouldFallBackToWebhookWhenScopeNotActive() {
            var commit = createPushCommit(
                    "sha1aabbccdd112233445566778899aabbccddeeff", "msg", List.of("file.txt"), List.of(), List.of());
            var event = createBasicPushEvent("refs/heads/main", false, List.of(commit));

            Repository repo = createMockRepository(100L, "owner/repo", "main");
            stubRepositoryLookup(Optional.of(repo));
            when(gitRepositoryManager.isEnabled()).thenReturn(true);
            // The workspace exists, but it is not active or has no GitHub connection.
            when(scopeIdResolver.findScopeIdByRepositoryName("owner/repo")).thenReturn(Optional.of(99L));
            when(sourceWrites.find(99L, IntegrationKind.GITHUB)).thenReturn(Optional.empty());

            handler.handleEvent(event);

            // Should NOT use local git
            verify(gitRepositoryManager, never()).ensureRepository(any(RepositoryKey.class), anyString(), any());
            verify(gitRepositoryManager, never())
                    .forEachCommitInRange(any(RepositoryKey.class), any(), any(), any(), any());

            // Should process via webhook instead (no fallback: with the file count)
            verify(commitRepository)
                    .upsertPushedCommit(argThat(pushed -> Objects.equals(pushed.repositoryId(), 100L)), eq(1), any());
        }
    }

    @Nested
    class BranchHandling {

        @Test
        void shouldProcessPushesToDefaultBranch() {
            var commit = createPushCommit(
                    "sha1aabbccdd112233445566778899aabbccddeeff", "msg", List.of("f.txt"), List.of(), List.of());
            var event = createBasicPushEvent("refs/heads/develop", false, List.of(commit));

            Repository repo = createMockRepository(100L, "owner/repo", "develop");
            stubRepositoryLookup(Optional.of(repo));
            when(gitRepositoryManager.isEnabled()).thenReturn(false);

            handler.handleEvent(event);

            verify(commitRepository)
                    .upsertPushedCommit(
                            argThat(pushed -> Objects.equals(pushed.repositoryId(), 100L)), anyInt(), any());
        }

        @Test
        void shouldHandleRefsWithoutPrefix() {
            // Edge case: ref doesn't start with "refs/heads/"
            var commit = createPushCommit(
                    "sha1aabbccdd112233445566778899aabbccddeeff", "msg", List.of("f.txt"), List.of(), List.of());
            var event = createBasicPushEvent("main", false, List.of(commit));

            Repository repo = createMockRepository(100L, "owner/repo", "main");
            stubRepositoryLookup(Optional.of(repo));
            when(gitRepositoryManager.isEnabled()).thenReturn(false);

            handler.handleEvent(event);

            verify(commitRepository)
                    .upsertPushedCommit(
                            argThat(pushed -> Objects.equals(pushed.repositoryId(), 100L)), anyInt(), any());
        }
    }

    @Nested
    class DtoContract {

        @Test
        void actionShouldReturnPushed() {
            var event = createBasicPushEvent("refs/heads/main", false, List.of());
            assertThat(event.action()).isEqualTo("pushed");
        }

        @Test
        void actionTypeShouldReturnPushed() {
            var event = createBasicPushEvent("refs/heads/main", false, List.of());
            assertThat(event.actionType()).isEqualTo(GitHubEventAction.Push.PUSHED);
        }
    }

    @Nested
    class EventPublishing {

        @Test
        void shouldPublishCommitCreatedEventAfterWebhookProcessing() {
            var commit = createPushCommit(
                    "abc123def456789012345678901234567890abcd",
                    "feat: publish test",
                    List.of("file.txt"),
                    List.of(),
                    List.of());
            var event = createBasicPushEvent("refs/heads/main", false, List.of(commit));

            Repository repo = createMockRepository(100L, "owner/repo", "main");
            stubRepositoryLookup(Optional.of(repo));
            when(gitRepositoryManager.isEnabled()).thenReturn(false);

            // Mock the persisted commit lookup for publishCommitCreated
            var persistedCommit = TestEntities.commit(1L, "abc123def456789012345678901234567890abcd");
            persistedCommit.setMessage("feat: publish test");
            persistedCommit.setAuthoredAt(Instant.parse("2024-01-15T10:30:00Z"));
            persistedCommit.setRepository(repo);
            when(commitRepository.findByShaAndRepositoryId("abc123def456789012345678901234567890abcd", 100L))
                    .thenReturn(Optional.of(persistedCommit));

            handler.handleEvent(event);

            // Verify event was published
            ArgumentCaptor<ScmDomainEvent.CommitCreated> captor =
                    ArgumentCaptor.forClass(ScmDomainEvent.CommitCreated.class);
            verify(eventPublisher).publishEvent(captor.capture());

            ScmDomainEvent.CommitCreated published = captor.getValue();
            assertThat(published.commit().sha()).isEqualTo("abc123def456789012345678901234567890abcd");
            assertThat(published.commit().message()).isEqualTo("feat: publish test");
            assertThat(published.commit().repositoryId()).isEqualTo(100L);
        }

        @Test
        void shouldNotPublishEventWhenCommitNotFoundAfterUpsert() {
            var commit = createPushCommit(
                    "abc123def456789012345678901234567890abcd", "msg", List.of("file.txt"), List.of(), List.of());
            var event = createBasicPushEvent("refs/heads/main", false, List.of(commit));

            Repository repo = createMockRepository(100L, "owner/repo", "main");
            stubRepositoryLookup(Optional.of(repo));
            when(gitRepositoryManager.isEnabled()).thenReturn(false);

            // findByShaAndRepositoryId returns empty — commit not found after upsert
            when(commitRepository.findByShaAndRepositoryId("abc123def456789012345678901234567890abcd", 100L))
                    .thenReturn(Optional.empty());

            handler.handleEvent(event);

            // Verify event was NOT published
            verify(eventPublisher, never()).publishEvent(any(ScmDomainEvent.CommitCreated.class));
        }
    }
}
