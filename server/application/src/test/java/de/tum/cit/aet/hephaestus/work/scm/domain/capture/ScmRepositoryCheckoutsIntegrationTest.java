package de.tum.cit.aet.hephaestus.work.scm.domain.capture;

import static de.tum.cit.aet.hephaestus.connections.integrations.GitCredentialFixtures.signIn;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.startsWith;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.integrations.GitCredential;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.GitTestFixtures;
import de.tum.cit.aet.hephaestus.testconfig.TestUserFactory;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.fabric.FabricLayout;
import de.tum.cit.aet.hephaestus.work.scm.context.ConversationContextQueryRepository;
import de.tum.cit.aet.hephaestus.work.scm.context.ScmConversationWorkQuery;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmLabelFixtures;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequestRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.collaborator.RepositoryCollaborator;
import de.tum.cit.aet.hephaestus.work.scm.domain.team.Team;
import de.tum.cit.aet.hephaestus.work.scm.domain.team.TeamRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.UserRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.GitCredentials;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.GitRepositoryLockManager;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.GitRepositoryManager;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.GitRepositoryProperties;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.GitTransportFixtures;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.GitTreeSnapshots;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.RepositoryKey;
import de.tum.cit.aet.hephaestus.work.scm.workspace.settings.WorkspaceTeamRepositorySettings;
import de.tum.cit.aet.hephaestus.work.scm.workspace.settings.WorkspaceTeamRepositorySettingsRepository;
import de.tum.cit.aet.hephaestus.work.spi.ContextLoadException;
import de.tum.cit.aet.hephaestus.work.spi.ContextLoader;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryCheckoutException;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadAccess;
import de.tum.cit.aet.hephaestus.work.workspace.RepositoryToMonitorRepository;
import de.tum.cit.aet.hephaestus.workspaces.MembershipService;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CancellationException;
import org.eclipse.jgit.api.Git;
import org.eclipse.jgit.lib.ObjectId;
import org.eclipse.jgit.lib.Ref;
import org.eclipse.jgit.storage.file.FileRepositoryBuilder;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.AdditionalAnswers;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

class ScmRepositoryCheckoutsIntegrationTest extends BaseIntegrationTest {
    private static final String SERVER_URL = "https://gitlab.checkouts.example";
    private static final GitCredential CREDENTIAL = signIn("private-token");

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
    private ActiveConnections connections;

    @Autowired
    private PullRequestRepository pullRequests;

    @Autowired
    private TeamRepository teams;

    @Autowired
    private ScmConversationWorkQuery work;

    @Autowired
    private ConversationContextQueryRepository authoredWork;

    @Autowired
    private WorkspaceTeamRepositorySettingsRepository teamRepositorySettings;

    @Autowired
    private RepositoryReadAccess access;

    @Autowired
    private UserRepository users;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private IdentityRepository identities;

    @Autowired
    private MembershipService memberships;

    @Autowired
    private JdbcTemplate jdbc;

    @TempDir
    private Path temporary;

    private IdentityProvider provider;
    private Workspace workspace;
    private Repository monitored;
    private Git upstream;
    private Path source;
    private GitRepositoryManager git;
    private GitCredentials credentials;
    private ScmRepositoryCheckouts checkouts;
    private ScmContextLoader loader;
    private User readerUser;
    private long reader;

    @BeforeEach
    void setUp() throws Exception {
        databaseTestUtils.cleanDatabase();
        provider = providers.save(new IdentityProvider(IdentityProviderType.GITLAB, SERVER_URL));
        workspace = WorkspaceTestFixtures.persistGitLabWorkspace(
                workspaces, connectionRows, WorkspaceTestFixtures.gitLabPatWorkspace("owner"), SERVER_URL);
        var other = WorkspaceTestFixtures.persistGitLabWorkspace(
                workspaces, connectionRows, WorkspaceTestFixtures.gitLabPatWorkspace("other"), SERVER_URL);
        readerUser = users.save(TestUserFactory.createUser(501L, "reader", provider));
        TestUserFactory.ensureAccountForUser(accounts, identities, readerUser);
        reader = memberships.accountIdForUser(readerUser.getId());
        monitored = repository(201L, "owner/repo");
        monitor(workspace, monitored);
        repository(202L, "owner/unmonitored");
        var hidden = repository(203L, "owner/hidden");
        monitor(workspace, hidden);
        hide(hidden);
        monitor(other, repository(204L, "other/repo"));

        source = Files.createDirectory(temporary.resolve("source"));
        Files.createDirectory(source.resolve("src"));
        upstream = Git.init()
                .setInitialBranch("main")
                .setDirectory(source.toFile())
                .call();
        GitTestFixtures.disableSigning(upstream.getRepository());

        credentials = mock(GitCredentials.class);
        when(credentials.find(anyLong(), anyLong(), eq(IntegrationKind.GITLAB), startsWith(SERVER_URL + "/")))
                .thenReturn(Optional.of(CREDENTIAL));
        var properties = new GitRepositoryProperties(true, 1, 1024 * 1024, 1L << 40);
        var locks = new GitRepositoryLockManager();
        var layout = new FabricLayout(temporary.resolve("fabric").toString());
        var transports = GitTransportFixtures.guarded();
        var mirrors = new GitRepositoryManager(properties, locks, layout, transports, new SimpleMeterRegistry());
        var snapshots =
                new GitTreeSnapshots(mirrors, properties, locks, layout, transports, GitTransportFixtures.copyFence());
        // The provider URL has no Git server behind it: the mirror fetches from the local upstream instead.
        git = mock(GitRepositoryManager.class, AdditionalAnswers.delegatesTo(mirrors));
        doAnswer(invocation -> {
                    mirrors.ensureRepository(
                            invocation.getArgument(0), source.toUri().toString(), null, invocation.getArgument(3));
                    return null;
                })
                .when(git)
                .ensureRepository(any(), anyString(), any(), any());
        var preparer =
                new ReviewRepositoryPreparer(git, pullRequests, connections, credentials, repositories, providerLookup);
        checkouts = new ScmRepositoryCheckouts(
                git,
                snapshots,
                preparer,
                credentials,
                pullRequests,
                teamRepositorySettings,
                ScmLabelFixtures.manifests());
        loader = new ScmContextLoader(
                checkouts,
                preparer,
                teamRepositorySettings,
                pullRequests,
                work,
                authoredWork,
                access,
                ScmLabelFixtures.manifests());
    }

    @AfterEach
    void closeUpstream() {
        upstream.close();
    }

    @Test
    void shouldGiveOneAnswerWhenRepositoryIsNotVisibleToTheWorkspace() {
        long workspaceId = workspace.getId();
        for (String name : List.of("other/repo", "owner/unmonitored", "owner/hidden", "owner/unknown")) {
            assertThatThrownBy(() -> checkouts.checkout(workspaceId, name, "main", null))
                    .as(name)
                    .isInstanceOfSatisfying(
                            RepositoryCheckoutException.class,
                            refusal -> assertThat(refusal.code())
                                    .isEqualTo(RepositoryCheckoutException.Code.REPOSITORY_NOT_VISIBLE))
                    .hasMessage("Repository is not visible to this workspace");
        }
        verify(git, never()).ensureRepository(any(), anyString(), any(), any());
    }

    @Test
    void shouldFetchNothingWhenTheConnectionGivesNoCredential() {
        when(credentials.find(anyLong(), anyLong(), any(), anyString())).thenReturn(Optional.empty());

        assertThatThrownBy(() -> checkouts.checkout(workspace.getId(), "owner/repo", "main", null))
                .isInstanceOf(RepositoryCheckoutException.class)
                .hasMessage("SCM credentials are unavailable");
        verify(git, never()).ensureRepository(any(), anyString(), any(), any());
    }

    @Test
    void shouldGiveOneAnswerWhenALoadNamesARepositoryTheWorkspaceCannotSee() {
        long workspaceId = workspace.getId();
        for (String path : List.of(
                "repos/gitlab.checkouts.example/other/repo",
                "repos/gitlab.checkouts.example/owner/unmonitored",
                "repos/gitlab.checkouts.example/owner/hidden@main",
                "repos/gitlab.checkouts.example/owner/unknown",
                "repos/github.com/owner/repo",
                "repos/owner/repo")) {
            assertThatThrownBy(() -> loader.load(workspaceId, reader, path, () -> false))
                    .as(path)
                    .isInstanceOfSatisfying(
                            ContextLoadException.class,
                            refusal -> assertThat(refusal.code()).isEqualTo(ContextLoadException.Code.NOT_VISIBLE))
                    .hasMessage("No repository at " + path
                            + " that you can load here. INDEX.md lists the repositories you can load.");
        }
        verify(git, never()).ensureRepository(any(), anyString(), any(), any());
    }

    @Test
    void shouldLoadTheDefaultBranchWithItsHistoryAndListOnlyVisibleRepositoriesWhenTheModelLoadsARepository()
            throws Exception {
        commit("README.md", "Repository\n");
        String head = commit("src/Main.java", "class Main {}\n");
        monitored.setDefaultBranch("main");
        repositories.save(monitored);
        pullRequest(7, head);

        String index = loader.index(workspace.getId(), reader);
        assertThat(index)
                .contains("`repos/gitlab.checkouts.example/owner/repo`, default branch `main`, open: !7")
                .contains("@merge-request/<number>")
                .doesNotContain("owner/hidden", "other/repo", "owner/unmonitored");

        Path directory;
        try (var loaded =
                loader.load(workspace.getId(), reader, "repos/gitlab.checkouts.example/owner/repo", () -> false)) {
            directory = loaded.directory();
            assertThat(loaded.path()).isEqualTo("repos/gitlab.checkouts.example/owner/repo");
            assertThat(loaded.version()).isEqualTo(new ContextLoader.Version("main", head, "@" + head.substring(0, 7)));
            assertThat(directory.resolve(".git")).isDirectory();
            assertThat(directory.resolve("src/Main.java")).hasContent("class Main {}");
            assertThat(loaded.note()).contains("@" + head.substring(0, 7));
        }
        assertThat(directory).doesNotExist();
    }

    @Test
    void shouldListAndLoadNoRepositoryWhenTheReadersRoleDoesNotReadCode() {
        monitored.setDefaultBranch("main");
        repositories.save(monitored);
        listed(monitored, RepositoryCollaborator.Permission.READ);

        assertThat(loader.index(workspace.getId(), reader))
                .contains(ScmContextLoader.NONE_CONFIRMED)
                .doesNotContain("owner/repo");
        assertThat(loader.situation(workspace.getId(), reader)).isEmpty();
        assertThatThrownBy(() -> loader.load(
                        workspace.getId(), reader, "repos/gitlab.checkouts.example/owner/repo", () -> false))
                .isInstanceOfSatisfying(
                        ContextLoadException.class,
                        refusal -> assertThat(refusal.code()).isEqualTo(ContextLoadException.Code.NOT_VISIBLE));
        verify(git, never()).ensureRepository(any(), anyString(), any(), any());
    }

    @Test
    void shouldStageOnlyTheLoadedRefAndTheDefaultBranchWithTheirHistoryAsLocalBranchesWhenALoadNamesABranch()
            throws Exception {
        String main = commit("README.md", "Repository\n");
        upstream.tag().setName("v1").setSigned(false).call();
        upstream.checkout().setCreateBranch(true).setName("unrelated").call();
        String unrelated = commit("secret.txt", "not on main or feature\n");
        upstream.checkout().setName("main").call();
        upstream.checkout().setCreateBranch(true).setName("feature").call();
        String feature = commit("src/Main.java", "class Main {}\n");
        upstream.checkout().setName("main").call();
        monitored.setDefaultBranch("main");
        repositories.save(monitored);

        try (var loaded = loader.load(
                        workspace.getId(), reader, "repos/gitlab.checkouts.example/owner/repo@feature", () -> false);
                var staged = new FileRepositoryBuilder()
                        .setGitDir(loaded.directory().resolve(".git").toFile())
                        .setMustExist(true)
                        .build()) {
            assertThat(staged.getRefDatabase().getRefs())
                    .extracting(Ref::getName)
                    .containsExactlyInAnyOrder("HEAD", "refs/heads/feature", "refs/heads/main");
            assertThat(Objects.requireNonNull(staged.resolve("main")).getName()).isEqualTo(main);
            assertThat(Objects.requireNonNull(staged.resolve("feature")).getName())
                    .isEqualTo(feature);
            assertThat(staged.getObjectDatabase().has(ObjectId.fromString(unrelated)))
                    .as("a commit only another branch reaches is not staged")
                    .isFalse();
            assertThat(loaded.note())
                    .contains("`feature` at " + feature.substring(0, 12), "`main` at " + main.substring(0, 12));
        }
    }

    @Test
    void shouldFetchNothingWhenTheReaderStoppedWaitingBeforeItGotTheMirrorLock() throws Exception {
        commit("README.md", "Repository\n");

        assertThatThrownBy(() -> checkouts.checkout(workspace.getId(), "owner/repo", "main", null, () -> true))
                .isInstanceOf(CancellationException.class);

        assertThat(git.isRepositoryCloned(new RepositoryKey(workspace.getId(), monitored.getId())))
                .as("the abandoned reader took the lock and fetched nothing")
                .isFalse();
    }

    @Test
    void shouldRefuseWhenBranchDoesNotExist() throws Exception {
        commit("README.md", "Repository\n");

        assertThatThrownBy(() -> checkouts.checkout(workspace.getId(), "owner/repo", "missing", null))
                .isInstanceOfSatisfying(
                        RepositoryCheckoutException.class,
                        refusal ->
                                assertThat(refusal.code()).isEqualTo(RepositoryCheckoutException.Code.REF_NOT_FOUND));
    }

    @Test
    void shouldCheckOutBranchWithItsOwnGitDirectoryWhenRepositoryIsMonitored() throws Exception {
        String base = commit("README.md", "Repository\n");
        upstream.tag().setName("v1").setSigned(false).call();
        String head = commit("src/Main.java", "class Main {}\n");

        Path directory;
        try (var checkout = checkouts.checkout(workspace.getId(), "owner/repo", "main", "v1")) {
            directory = checkout.directory();
            assertThat(checkout.repository()).isEqualTo("owner/repo");
            assertThat(checkout.head()).isEqualTo(head);
            assertThat(checkout.base()).isEqualTo(base);
            assertThat(directory.resolve(".git")).isDirectory();
            assertThat(directory.resolve("src/Main.java")).hasContent("class Main {}");
            assertThat(Files.readString(directory.resolve(".git/HEAD")).strip()).isEqualTo(head);
            // The names the program asked for resolve in the checkout, as in the developer's clone.
            try (var named = new FileRepositoryBuilder()
                    .setGitDir(directory.resolve(".git").toFile())
                    .setMustExist(true)
                    .build()) {
                assertThat(Objects.requireNonNull(named.resolve("main")).getName())
                        .isEqualTo(head);
                assertThat(Objects.requireNonNull(named.resolve("v1^{commit}")).getName())
                        .isEqualTo(base);
            }
        }
        assertThat(directory).doesNotExist();
        verify(git)
                .ensureRepository(
                        eq(new RepositoryKey(workspace.getId(), monitored.getId())),
                        eq(SERVER_URL + "/owner/repo.git"),
                        eq(CREDENTIAL),
                        any());
    }

    @Test
    void shouldCheckOutStoredHeadWhenRefNamesAMergeRequest() throws Exception {
        String head = commit("README.md", "Reviewed\n");
        commit("README.md", "Later\n");
        pullRequest(7, head);

        try (var checkout = checkouts.checkout(workspace.getId(), "owner/repo", "merge-request/7", null)) {
            assertThat(checkout.head()).isEqualTo(head);
            assertThat(checkout.base()).isNull();
            assertThat(checkout.directory().resolve("README.md")).hasContent("Reviewed");
        }
    }

    private String commit(String path, String content) throws Exception {
        Files.writeString(source.resolve(path), content);
        upstream.add().addFilepattern(".").call();
        return upstream.commit()
                .setSign(false)
                .setMessage("Change " + path)
                .setAuthor("Test", "test@example.com")
                .setCommitter("Test", "test@example.com")
                .call()
                .name();
    }

    private Repository repository(long nativeId, String nameWithOwner) {
        var repository = new Repository();
        repository.setNativeId(nativeId);
        repository.setProviderId(Objects.requireNonNull(provider.getId()));
        repository.setName(nameWithOwner.substring(nameWithOwner.indexOf('/') + 1));
        repository.setNameWithOwner(nameWithOwner);
        repository.setHtmlUrl(SERVER_URL + "/" + nameWithOwner);
        repository.setVisibility(Repository.Visibility.PUBLIC);
        repository.setCreatedAt(Instant.now());
        repository.setUpdatedAt(Instant.now());
        var saved = repositories.saveAndFlush(repository);
        WorkspaceTestFixtures.enabledGitLabFeatures(jdbc, saved.getId());
        // The reader may read every repository here, so only the workspace decides what a load can name.
        listed(saved, RepositoryCollaborator.Permission.WRITE);
        return saved;
    }

    private void listed(Repository repository, RepositoryCollaborator.Permission role) {
        WorkspaceTestFixtures.completeListing(
                jdbc, repository.getId(), Duration.ZERO, Map.of(readerUser.getId(), role));
    }

    private void monitor(Workspace owner, Repository repository) {
        var monitor =
                WorkspaceTestFixtures.repositoryMonitor(owner, repository.getNameWithOwner(), repository.getNativeId());
        monitors.saveAndFlush(monitor);
        jdbc.update(
                "UPDATE repository_to_monitor SET " + WorkspaceTestFixtures.WITH_CURRENT_ACCESS
                        + " WHERE workspace_id=? AND id=?",
                owner.getId(),
                monitor.getId());
    }

    /** A team setting that hides the repository from contributions. */
    private void hide(Repository repository) {
        var team = new Team();
        team.setNativeId(301L);
        team.setProviderId(Objects.requireNonNull(provider.getId()));
        team.setOrganizationMissingSince(Instant.now());
        team.setName("Hidden work");
        team.setSlug("hidden-work");
        team.setHtmlUrl(SERVER_URL + "/groups/owner/hidden-work");
        team.setPrivacy(Team.Privacy.VISIBLE);
        var settings = new WorkspaceTeamRepositorySettings(workspace.getId(), teams.save(team), repository);
        settings.setHiddenFromContributions(true);
        teamRepositorySettings.save(settings);
    }

    private void pullRequest(int number, String head) {
        var pr = new PullRequest();
        pr.setNativeId(400L + number);
        pr.setProviderId(Objects.requireNonNull(provider.getId()));
        pr.setRepository(monitored);
        pr.setNumber(number);
        pr.setTitle("Reviewed change");
        pr.setHtmlUrl(SERVER_URL + "/owner/repo/-/merge_requests/" + number);
        pr.setState(PullRequest.State.OPEN);
        pr.setCreatedAt(Instant.now());
        pr.setUpdatedAt(Instant.now());
        pr.setHeadRefOid(head);
        pullRequests.save(pr);
    }
}
