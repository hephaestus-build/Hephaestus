package de.tum.cit.aet.hephaestus.work.scm.domain.capture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.scm.context.OwnWork;
import de.tum.cit.aet.hephaestus.work.scm.context.ScmConversationWorkQuery;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.Issue;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmLabelFixtures;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequestRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.spi.ContextLoadException;
import de.tum.cit.aet.hephaestus.work.spi.ContextLoader;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadAccess;
import de.tum.cit.aet.hephaestus.work.spi.ToolOwnWork;
import de.tum.cit.aet.hephaestus.work.spi.ToolOwnWork.Reader;
import de.tum.cit.aet.hephaestus.work.spi.ToolOwnWork.RecentWork;
import de.tum.cit.aet.hephaestus.work.spi.ToolOwnWork.Work;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import org.eclipse.jgit.api.Git;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class ScmContextLoaderTest extends BaseUnitTest {

    private static final long WS = 3;
    private static final long ACCOUNT = 4;

    @TempDir
    Path temp;

    private final ReviewRepositoryPreparer preparer = mock(ReviewRepositoryPreparer.class);
    private final ScmConversationWorkQuery work = mock(ScmConversationWorkQuery.class);
    private final ToolOwnWork authored = mock(ToolOwnWork.class);
    private final ScmRepositoryCheckouts checkouts = mock(ScmRepositoryCheckouts.class);
    private final RepositoryReadAccess access = mock(RepositoryReadAccess.class);
    private final PullRequestRepository pullRequests = mock(PullRequestRepository.class);
    private ScmContextLoader loader;

    @BeforeEach
    void createLoader() {
        when(authored.tools()).thenReturn(Set.of(IntegrationKind.GITHUB));
        loader = new ScmContextLoader(
                checkouts,
                preparer,
                pullRequests,
                work,
                new OwnWork(List.of(authored)),
                access,
                ScmLabelFixtures.manifests());
    }

    private Repository repository(long id, String name, String defaultBranch) {
        var repository = new Repository();
        repository.setId(id);
        repository.setNameWithOwner(name);
        repository.setDefaultBranch(defaultBranch);
        return repository;
    }

    private void workspace(List<Repository> repositories) {
        workspace(IntegrationKind.GITHUB, "https://github.com", repositories);
    }

    private void workspace(IntegrationKind kind, String serverUrl, List<Repository> repositories) {
        var projects = repositories.stream()
                .map(repository -> new ReviewRepositoryPreparer.CheckoutRepository(
                        repository.getId(),
                        repository.getNameWithOwner(),
                        repository.getDefaultBranch(),
                        7L,
                        kind,
                        serverUrl))
                .toList();
        when(preparer.permittedRepositories(WS)).thenReturn(projects);
        when(checkouts.enabled()).thenReturn(true);
        confirmed(repositories);
    }

    private void confirmed(List<Repository> repositories) {
        when(access.features(WS, ACCOUNT))
                .thenReturn(repositories.stream()
                        .collect(Collectors.toMap(
                                repository -> new RepositoryReadAccess.Source(7L, repository.getId()),
                                ignored -> RepositoryReadAccess.Feature.ALL)));
    }

    private static RecentWork pullRequest(Repository repository, int number, Issue.State state) {
        var work = new Work(
                number,
                true,
                number,
                "Change " + number,
                null,
                repository.getId(),
                repository.getNameWithOwner(),
                state.name(),
                false,
                false,
                null,
                null,
                null,
                null,
                null,
                true);
        return new RecentWork(work, List.of(), null, null, null);
    }

    @Test
    void shouldNameTheRepositoriesOfTheDevelopersRecentWorkFirstWithTheirOpenReviewsWhenTheTurnStarts() {
        Repository api = repository(1, "acme/api", "main");
        Repository web = repository(2, "acme/web", "master");
        Repository zeta = repository(3, "acme/zeta", "main");
        workspace(List.of(zeta, api, web));
        when(work.actors(WS, ACCOUNT))
                .thenReturn(List.of(new Reader(9, IntegrationKind.GITHUB, List.of(7L), Map.of())));
        when(authored.recentChanges(eq(WS), any(Reader.class), anyInt()))
                .thenReturn(List.of(
                        pullRequest(web, 12, Issue.State.OPEN),
                        pullRequest(api, 3, Issue.State.CLOSED),
                        pullRequest(web, 10, Issue.State.OPEN)));

        assertThat(loader.situation(WS, ACCOUNT))
                .isEqualTo("Repositories you can load now, their recent work first (INDEX.md lists all):"
                        + " repos/github.com/acme/web (default master; your open @pull/12 @pull/10);"
                        + " repos/github.com/acme/api (default main); repos/github.com/acme/zeta (default main).");
    }

    @Test
    void shouldNameAndLoadOnlyTheRepositoriesThatTheDeveloperIsConfirmedToRead() {
        Repository api = repository(1, "acme/api", "main");
        Repository web = repository(2, "acme/web", "main");
        workspace(List.of(api, web));
        confirmed(List.of(web));
        when(work.actors(WS, ACCOUNT)).thenReturn(List.of());

        assertThat(loader.index(WS, ACCOUNT))
                .contains("repos/github.com/acme/web", ScmContextLoader.CONFIRMED_ONLY)
                .doesNotContain("acme/api");
        assertThat(loader.situation(WS, ACCOUNT)).contains("acme/web").doesNotContain("acme/api");
        assertThatThrownBy(() -> loader.load(WS, ACCOUNT, "repos/github.com/acme/api", () -> false))
                .isInstanceOfSatisfying(
                        ContextLoadException.class,
                        refusal -> assertThat(refusal.code()).isEqualTo(ContextLoadException.Code.NOT_VISIBLE));
        verify(checkouts, never()).checkoutProject(anyLong(), any(), any(), any(), any());
    }

    @ParameterizedTest
    @CsvSource({"GITHUB, https://github.com, '#12, #10'", "GITLAB, https://gitlab.example.test, '!12, !10'"})
    void shouldWriteTheOpenNumbersAsTheProviderDoesWhenTheIndexListsThem(
            IntegrationKind kind, String serverUrl, String open) {
        workspace(kind, serverUrl, List.of(repository(1, "acme/api", "main")));
        when(pullRequests.findNumbersByRepositoryIdAndState(eq(1L), eq(Issue.State.OPEN), any()))
                .thenReturn(List.of(12, 10));

        assertThat(loader.index(WS, ACCOUNT)).contains("acme/api`, default branch `main`, open: " + open + "\n");
    }

    @Test
    void shouldSeparateRepositoriesWithoutListingChangesWhenOnlyFilesAreReadable() {
        workspace(
                IntegrationKind.GITLAB,
                "https://code.example",
                List.of(repository(1, "lab/api", "main"), repository(2, "lab/web", "main")));
        var files = Set.of(RepositoryReadAccess.Feature.FILES);
        when(access.features(WS, ACCOUNT))
                .thenReturn(Map.of(
                        new RepositoryReadAccess.Source(7L, 1L),
                        files,
                        new RepositoryReadAccess.Source(7L, 2L),
                        files));
        assertThat(loader.index(WS, ACCOUNT))
                .contains("lab/api`, default branch `main`\n- `repos/code.example/lab/web");
        verify(pullRequests, never()).findNumbersByRepositoryIdAndState(anyLong(), any(), any());
    }

    @Test
    void shouldRefuseAPathThatTwoAccountsImportEvenIfOnlyOneGrantsAccess() {
        workspace(List.of(repository(1, "group/api", "main")));
        when(preparer.permittedRepositories(WS))
                .thenReturn(List.of(
                        new ReviewRepositoryPreparer.CheckoutRepository(
                                1L, "group/api", "main", 7L, IntegrationKind.GITLAB, "https://code.example"),
                        new ReviewRepositoryPreparer.CheckoutRepository(
                                1L, "group/api", "main", 8L, IntegrationKind.GITLAB, "https://code.example")));
        assertThat(loader.index(WS, ACCOUNT)).doesNotContain("group/api");
        assertThatThrownBy(() -> loader.load(WS, ACCOUNT, "repos/code.example/group/api", () -> false))
                .isInstanceOfSatisfying(
                        ContextLoadException.class,
                        failure -> assertThat(failure.code()).isEqualTo(ContextLoadException.Code.NOT_VISIBLE));
        verify(checkouts, never()).checkoutProject(anyLong(), any(), any(), any(), any());
    }

    @Test
    void shouldSayThatAccessIsNotConfirmedWhenTheDeveloperCanLoadNoRepository() {
        workspace(List.of(repository(1, "acme/api", "main")));
        confirmed(List.of());

        assertThat(loader.index(WS, ACCOUNT))
                .contains(ScmContextLoader.NONE_CONFIRMED)
                .doesNotContain("acme/api");
        assertThat(loader.situation(WS, ACCOUNT)).isEmpty();
    }

    @Test
    void shouldStayWithinItsBoundWhenTheWorkspaceHasManyRepositories() {
        List<Repository> many = new ArrayList<>();
        for (int index = 0; index < 40; index++) {
            many.add(repository(index, "acme-with-a-long-organisation-name/repository-number-" + index, "main"));
        }
        workspace(many);
        when(work.actors(anyLong(), anyLong())).thenReturn(List.of());

        String line = loader.situation(WS, ACCOUNT);

        assertThat(line).hasSizeLessThanOrEqualTo(ContextLoader.SITUATION_CHARS);
        assertThat(line.split("repos/", -1)).hasSizeBetween(2, ScmContextLoader.SITUATION_REPOSITORIES + 1);
    }

    @Test
    void shouldStillNameTheRepositoryWhenTheDeveloperHasManyOpenReviewsInIt() {
        String path =
                "an-organisation-with-a-very-long-name-for-one-course/a-group-with-a-long-name/the-only-repository";
        Repository only = repository(1, path, "main");
        workspace(List.of(only));
        when(work.actors(WS, ACCOUNT))
                .thenReturn(List.of(new Reader(9, IntegrationKind.GITHUB, List.of(7L), Map.of())));
        List<RecentWork> open = new ArrayList<>();
        for (int number = 100_000; number < 100_020; number++) open.add(pullRequest(only, number, Issue.State.OPEN));
        when(authored.recentChanges(eq(WS), any(Reader.class), anyInt())).thenReturn(open);

        assertThat(loader.situation(WS, ACCOUNT))
                .contains(path, "@pull/100000", "@pull/100004 and 15 more")
                .doesNotContain("@pull/100005")
                .hasSizeLessThanOrEqualTo(ContextLoader.SITUATION_CHARS);
    }

    @Test
    void shouldSummariseAReviewAgainstItsMergeBaseWhenALoadedReviewIsStaged() throws Exception {
        Path directory = Files.createDirectories(temp.resolve("repo"));
        try (Git git = Git.init()
                .setDirectory(directory.toFile())
                .setInitialBranch("main")
                .call()) {
            git.getRepository().getConfig().setBoolean("commit", null, "gpgsign", false);
            commit(git, directory, "README.md", "Base");
            git.checkout().setCreateBranch(true).setName("feature").call();
            for (int file = 1; file <= 45; file++) {
                commit(git, directory, "src/File" + file + ".java", "class File" + file + " {}");
            }
            git.checkout().setName("main").call();
            commit(git, directory, "NOTES.md", "Later on main");
            git.checkout().setName("feature").call();
        }

        Process summary = new ProcessBuilder("sh", "-c", ScmContextLoader.REVIEW_SUMMARY, "summary", "main")
                .directory(directory.toFile())
                .redirectErrorStream(true)
                .start();
        assertThat(summary.waitFor(30, TimeUnit.SECONDS)).isTrue();
        String output = new String(summary.getInputStream().readAllBytes(), StandardCharsets.UTF_8);

        assertThat(output)
                .startsWith("Merge base with main: ")
                .contains("Last commits of the head:\n")
                .contains(" Change src/File45.java\n")
                .contains("… 5 more files\n")
                .contains("45 files changed")
                .doesNotContain("NOTES.md");
        assertThat(output.lines().filter(line -> line.contains("Change ")).count())
                .isEqualTo(5);
    }

    private static void commit(Git git, Path directory, String path, String content) throws Exception {
        Path file = directory.resolve(path);
        Files.createDirectories(file.getParent());
        Files.writeString(file, content);
        git.add().addFilepattern(".").call();
        git.commit()
                .setSign(false)
                .setMessage("Change " + path)
                .setAuthor("Test", "test@example.com")
                .setCommitter("Test", "test@example.com")
                .call();
    }
}
