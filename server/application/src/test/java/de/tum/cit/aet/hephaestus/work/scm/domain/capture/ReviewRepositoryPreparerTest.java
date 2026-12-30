package de.tum.cit.aet.hephaestus.work.scm.domain.capture;

import static de.tum.cit.aet.hephaestus.connections.connection.ActiveConnectionFixtures.gitHubApp;
import static de.tum.cit.aet.hephaestus.connections.connection.ActiveConnectionFixtures.gitHubToken;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.assertj.core.api.SoftAssertions.assertSoftly;
import static org.mockito.Answers.CALLS_REAL_METHODS;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProblemType;
import de.tum.cit.aet.hephaestus.connections.integrations.GitCredential;
import de.tum.cit.aet.hephaestus.connections.integrations.GitCredentialFixtures;
import de.tum.cit.aet.hephaestus.connections.integrations.GitRefusal;
import de.tum.cit.aet.hephaestus.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.reviews.scm.domain.item.ScmCitationVerifier;
import de.tum.cit.aet.hephaestus.reviews.spi.BasisToCheck;
import de.tum.cit.aet.hephaestus.reviews.spi.CitationCheck;
import de.tum.cit.aet.hephaestus.reviews.spi.CitationToCheck;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.GitTestFixtures;
import de.tum.cit.aet.hephaestus.work.evidence.CitationSide;
import de.tum.cit.aet.hephaestus.work.evidence.SourceAbsenceReason;
import de.tum.cit.aet.hephaestus.work.evidence.SourceCaptureState;
import de.tum.cit.aet.hephaestus.work.evidence.SourceContentState;
import de.tum.cit.aet.hephaestus.work.evidence.SourceFingerprint;
import de.tum.cit.aet.hephaestus.work.evidence.capture.EvidenceDirectory;
import de.tum.cit.aet.hephaestus.work.fabric.FabricLayout;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemService;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemTransactions;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmSourceFingerprints;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmVersion;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmWorkCapture;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequestRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreviewcomment.PullRequestReviewCommentRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.GitCredentials;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.GitFetchFailures;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.GitRepositoryLockManager;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.GitRepositoryManager;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.GitRepositoryProperties;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.GitTransportFixtures;
import de.tum.cit.aet.hephaestus.work.spi.DeliveredPullRequestCommentLookup;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.work.spi.ItemSnapshot;
import de.tum.cit.aet.hephaestus.work.spi.ItemVersion;
import de.tum.cit.aet.hephaestus.work.spi.MonitoredRepository;
import de.tum.cit.aet.hephaestus.work.spi.MonitoredRepository.FeatureLevels;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryMonitors;
import de.tum.cit.aet.hephaestus.work.spi.ToolRepositories;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.assertj.core.api.InstanceOfAssertFactories;
import org.eclipse.jgit.api.Git;
import org.eclipse.jgit.api.MergeCommand.FastForwardMode;
import org.eclipse.jgit.revwalk.RevCommit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.Mock;
import tools.jackson.databind.ObjectMapper;

class ReviewRepositoryPreparerTest extends BaseUnitTest {
    private static final String CLONE_URL = "https://scm.example/owner/repo.git";
    private static final GitCredential CREDENTIAL = GitCredentialFixtures.NOTHING;

    private final GitRepositoryManager git = mock(GitRepositoryManager.class);
    private final PullRequestRepository pullRequests = mock(PullRequestRepository.class);
    private final RepositoryRepository repositories = mock(RepositoryRepository.class);
    private final ActiveConnections connections = mock(ActiveConnections.class, CALLS_REAL_METHODS);
    private final IdentityProviderLookup providers = mock(IdentityProviderLookup.class);
    private final GitCredentials credentials = mock(GitCredentials.class);
    private ScmCaptureContext context;
    private ReviewRepositoryPreparer preparer;

    @Mock
    private ToolRepositories tool;

    @BeforeEach
    void setupPinnedWork() {
        context = ScmCaptureFixtures.context(
                new ObjectMapper()
                        .createObjectNode()
                        .put("pull_request_id", 3)
                        .put("repository_id", 2)
                        .put("repository_full_name", "owner/repo")
                        .put("commit_sha", "a".repeat(40))
                        .put("base_ref_oid", "b".repeat(40)),
                1L,
                false);
        when(pullRequests.findReviewRepository(3L))
                .thenReturn(Optional.of(new PullRequestRepository.ReviewRepository(2L, 4L, "owner/repo")));
        when(repositories.monitors(1L, ScmCaptureFixtures.CONNECTION_ID, 2L)).thenReturn(true);
        when(connections.findActive(1L, ScmCaptureFixtures.CONNECTION_ID))
                .thenReturn(Optional.of(gitHubToken(ScmCaptureFixtures.CONNECTION_ID, "https://scm.example")));
        when(credentials.find(1L, ScmCaptureFixtures.CONNECTION_ID, IntegrationKind.GITHUB, CLONE_URL))
                .thenReturn(Optional.of(CREDENTIAL));
        when(providers.findById(4L))
                .thenReturn(Optional.of(
                        new IdentityProviderLookup.Provider(4L, IdentityProviderType.GITHUB, "https://scm.example")));
        preparer = new ReviewRepositoryPreparer(
                git,
                pullRequests,
                connections,
                credentials,
                repositories,
                new RepositoryMonitors(List.of(tool)),
                providers);
    }

    @TempDir
    Path root;

    @Test
    void shouldCaptureOnlyThePullRequestChangeWhenTheTargetAdvanced() throws Exception {
        try (Git mirror = mirror()) {
            var base = commit(mirror, "reviewed.txt", "before");
            var head = commit(mirror, "reviewed.txt", "after");
            mirror.checkout().setName(base.name()).call();
            var target = commit(mirror, "target-only.txt", "other work");
            var mapper = new ObjectMapper();
            var content = contentSource(mapper);
            var diff = PullRequestContentSource.DIFF;
            var version = ScmVersion.pullRequest(target.name(), head.name(), "Work", null);
            var context = ScmCaptureFixtures.withVersion(context(target, head), version);
            var capture = content.capture(context, Set.of(PullRequestContentSource.CORE, diff));

            var change = mapper.readTree(capture.files().get(PullRequestContentSource.CHANGE_FILE));
            assertThat(change.path("base_sha").asString()).isEqualTo(base.name());
            assertThat(change.path("changed_paths")).isEqualTo(mapper.valueToTree(List.of("reviewed.txt")));
            assertThat(change.path("diff").asString())
                    .contains("-before", "+after")
                    .doesNotContain("target-only.txt");
            var commits = mapper.readTree(capture.files().get(PullRequestContentSource.COMMITS_FILE))
                    .path("commits");
            assertThat(commits).hasSize(1);
            assertThat(commits.get(0).path("sha").asString()).isEqualTo(head.name());
            assertThat(commits.get(0).path("files").get(0).path("path").asString())
                    .isEqualTo("reviewed.txt");
            assertThat(capture.files().get("context/citable/old/reviewed.txt"))
                    .isEqualTo("before\n".getBytes(StandardCharsets.UTF_8));
            assertThat(capture.citableTexts()).anySatisfy(text -> {
                assertThat(text.side()).isEqualTo(CitationSide.OLD);
                assertThat(text.commit()).isEqualTo(base.name());
                assertThat(text.path()).isEqualTo("reviewed.txt");
            });
            Path inputs = root.resolve("inputs");
            for (var entry : capture.files().entrySet()) {
                Path file = inputs.resolve(entry.getKey());
                Files.createDirectories(file.getParent());
                Files.write(file, entry.getValue());
            }
            var verdict = new ScmCitationVerifier(mapper)
                    .prepare(context.pinned().item(), version)
                    .apply(new CitationCheck(
                            1,
                            context.pinned().item(),
                            version,
                            new ItemVersion(target.name(), null),
                            new EvidenceDirectory("inputs/", inputs),
                            List.of(
                                    new CitationToCheck(
                                            0,
                                            diff.value(),
                                            "reviewed.txt",
                                            CitationSide.OLD,
                                            base.name(),
                                            1,
                                            1,
                                            "before"),
                                    new CitationToCheck(
                                            1,
                                            diff.value(),
                                            "reviewed.txt",
                                            CitationSide.NEW,
                                            head.name(),
                                            1,
                                            1,
                                            "after")),
                            List.of(new BasisToCheck(0, "worsened", 1, 0))));
            var source = mock(ScmItemService.class);
            when(source.pin(context.pinned().item(), null)).thenReturn(context.pinned());
            var current = new ScmSourceFingerprints(source, mock(ScmWorkCapture.class), new ScmItemTransactions())
                    .fingerprints(context.pinned().item(), Set.of(diff), null, mapper);
            assertSoftly(softly -> {
                softly.assertThat(verdict.refusals()).isEmpty();
                softly.assertThat(SourceFingerprint.of(
                                mapper, diff, capture.stateFor(diff, Instant.EPOCH), capture.files()))
                        .isEqualTo(current.get(diff));
            });
        }
    }

    @Test
    void shouldExcludeTargetChangesWhenAMergeCommitIntegratedTheHead() throws Exception {
        try (Git mirror = mirror()) {
            var fork = commit(mirror, "reviewed.txt", "before");
            var head = commit(mirror, "reviewed.txt", "after");
            mirror.checkout()
                    .setName("target")
                    .setCreateBranch(true)
                    .setStartPoint(fork)
                    .call();
            commit(mirror, "target-only.txt", "other work");
            var merge = mirror.merge()
                    .include(head)
                    .setFastForward(FastForwardMode.NO_FF)
                    .setMessage("Merge pull request")
                    .call();
            var mapper = new ObjectMapper();
            var target = mirror.log()
                    .add(merge.getNewHead())
                    .setMaxCount(1)
                    .call()
                    .iterator()
                    .next();
            var captured = contentSource(mapper).capture(context(target, head), Set.of(PullRequestContentSource.DIFF));
            var change = mapper.readTree(captured.files().get(PullRequestContentSource.CHANGE_FILE));
            assertThat(change.path("base_sha").asString()).isEqualTo(fork.name());
            assertThat(change.path("changed_paths")).isEqualTo(mapper.valueToTree(List.of("reviewed.txt")));
        }
    }

    @Test
    void shouldExcludeChangesFromTheTargetThatTheHeadMerged() throws Exception {
        try (Git mirror = mirror()) {
            var fork = commit(mirror, "reviewed.txt", "before");
            var branch = mirror.getRepository().getBranch();
            commit(mirror, "reviewed.txt", "after");
            mirror.checkout()
                    .setName("target")
                    .setCreateBranch(true)
                    .setStartPoint(fork)
                    .call();
            var target = commit(mirror, "target-only.txt", "other work");
            mirror.checkout().setName(branch).call();
            var merged =
                    mirror.merge().include(target).setMessage("Merge target").call();
            var head = mirror.log()
                    .add(merged.getNewHead())
                    .setMaxCount(1)
                    .call()
                    .iterator()
                    .next();
            var mapper = new ObjectMapper();
            var captured = contentSource(mapper).capture(context(target, head), Set.of(PullRequestContentSource.DIFF));
            var change = mapper.readTree(captured.files().get(PullRequestContentSource.CHANGE_FILE));
            assertThat(change.path("base_sha").asString()).isEqualTo(target.name());
            assertThat(change.path("changed_paths")).isEqualTo(mapper.valueToTree(List.of("reviewed.txt")));
        }
    }

    @Test
    void shouldLeaveTheDiffUnavailableWhenTheTargetFastForwardedPastTheHead() throws Exception {
        try (Git mirror = mirror()) {
            commit(mirror, "reviewed.txt", "before");
            var head = commit(mirror, "reviewed.txt", "after");
            var target = commit(mirror, "target-only.txt", "target advanced");
            var diff = PullRequestContentSource.DIFF;

            var captured = contentSource(new ObjectMapper()).capture(context(target, head), Set.of(diff));

            assertThat(captured.stateOverrides())
                    .containsEntry(
                            diff, new SourceCaptureState.Unavailable(SourceAbsenceReason.REVIEW_VERSION_UNAVAILABLE));
            assertThat(captured.files()).doesNotContainKey(PullRequestContentSource.CHANGE_FILE);
        }
    }

    @Test
    void shouldCaptureAnEmptyChangeWhenTheHeadIsTheTarget() throws Exception {
        try (Git mirror = mirror()) {
            var head = commit(mirror, "reviewed.txt", "before");
            var diff = PullRequestContentSource.DIFF;

            var captured = contentSource(new ObjectMapper()).capture(context(head, head), Set.of(diff));

            assertThat(captured.contentStates()).containsEntry(diff, SourceContentState.EMPTY);
            assertThat(captured.files()).containsKey(PullRequestContentSource.CHANGE_FILE);
        }
    }

    private Git mirror() throws Exception {
        var mirror = Git.init()
                .setDirectory(root.resolve("checkout").toFile())
                .setGitDir(root.resolve("mirrors/1/2.git").toFile())
                .call();
        GitTestFixtures.disableSigning(mirror.getRepository());
        var config = mirror.getRepository().getConfig();
        config.setString("user", null, "name", "Test");
        config.setString("user", null, "email", "test@example.test");
        config.save();
        return mirror;
    }

    private RevCommit commit(Git mirror, String path, String content) throws Exception {
        Files.writeString(mirror.getRepository().getWorkTree().toPath().resolve(path), content + "\n");
        mirror.add().addFilepattern(path).call();
        return mirror.commit()
                .setSign(false)
                .setMessage(content)
                .setAuthor("Test", "test@example.test")
                .call();
    }

    private PullRequestContentSource contentSource(ObjectMapper mapper) {
        var manager = new GitRepositoryManager(
                new GitRepositoryProperties(true, 1, 1024 * 1024, 1L << 40),
                new GitRepositoryLockManager(),
                new FabricLayout(root.toString()),
                GitTransportFixtures.guarded(),
                new SimpleMeterRegistry());
        var realPreparer = new ReviewRepositoryPreparer(
                manager,
                pullRequests,
                connections,
                credentials,
                repositories,
                new RepositoryMonitors(List.of(tool)),
                providers);
        when(pullRequests.findById(3L)).thenReturn(Optional.of(new PullRequest()));
        return new PullRequestContentSource(
                mapper,
                manager,
                pullRequests,
                mock(PullRequestReviewCommentRepository.class),
                realPreparer,
                mock(DeliveredPullRequestCommentLookup.class));
    }

    private ScmCaptureContext context(RevCommit target, RevCommit head) {
        return ScmCaptureFixtures.context(
                new ObjectMapper()
                        .createObjectNode()
                        .put("pull_request_id", 3)
                        .put("repository_id", 2)
                        .put("repository_full_name", "owner/repo")
                        .put("commit_sha", head.name())
                        .put("base_ref_oid", target.name()),
                1L,
                false);
    }

    @Test
    void shouldFetchTheReviewRefOfAHeadThatNoBranchReaches() {
        var remote = preparer.remote(context.pinned(), context.work());
        when(credentials.reviewHead(IntegrationKind.GITHUB, 1)).thenReturn(Optional.of("refs/pull/1/head"));

        preparer.fetch(remote);

        verify(git).ensureRepository(remote.key(), CLONE_URL, CREDENTIAL);
        verify(git).fetchRemoteCommit(remote.key(), CLONE_URL, "refs/pull/1/head", "a".repeat(40), CREDENTIAL);
    }

    /** "Not ready" runs the review again. A failed fetch would end it without the repository. */
    @Test
    void shouldCallTheSourceNotReadyWhenTheProviderGivesNoTokenNow() {
        var remote = preparer.remote(context.pinned(), context.work());
        var outage = GitFetchFailures.outage();
        when(credentials.find(1L, ScmCaptureFixtures.CONNECTION_ID, IntegrationKind.GITHUB, CLONE_URL))
                .thenThrow(outage);

        assertThatThrownBy(() -> preparer.fetch(remote))
                .isInstanceOfSatisfying(
                        ItemCaptureException.class,
                        failure -> assertThat(failure.code()).isEqualTo(ItemCaptureCode.SOURCE_NOT_READY))
                .hasCause(outage);
    }

    /** The mirror and the review ref are two fetches, and the provider can refuse either. */
    @ParameterizedTest
    @CsvSource({"false, true", "false, false", "true, true", "true, false"})
    void shouldCallTheSourceNotReadyOnlyDuringASuspensionWhenAFetchFails(boolean reviewRef, boolean suspended) {
        var remote = preparer.remote(context.pinned(), context.work());
        if (suspended)
            when(connections.findActive(1L, ScmCaptureFixtures.CONNECTION_ID))
                    .thenReturn(Optional.of(gitHubApp(
                            ScmCaptureFixtures.CONNECTION_ID, 22L, ConnectionProblemType.PROVIDER_SUSPENDED)));
        var refused = GitFetchFailures.refused(GitRefusal.Reason.UNKNOWN);
        if (reviewRef) {
            when(credentials.reviewHead(IntegrationKind.GITHUB, 1)).thenReturn(Optional.of("refs/pull/1/head"));
            doThrow(refused)
                    .when(git)
                    .fetchRemoteCommit(remote.key(), CLONE_URL, "refs/pull/1/head", "a".repeat(40), CREDENTIAL);
        } else doThrow(refused).when(git).ensureRepository(remote.key(), CLONE_URL, CREDENTIAL);

        var failure = catchThrowable(() -> preparer.fetch(remote));

        if (suspended)
            assertThat(failure)
                    .hasCause(refused)
                    .asInstanceOf(InstanceOfAssertFactories.type(ItemCaptureException.class))
                    .extracting(ItemCaptureException::code)
                    .isEqualTo(ItemCaptureCode.SOURCE_NOT_READY);
        else assertThat(failure).isSameAs(refused);
    }

    @Test
    void shouldPermitOnlyTheMonitoredRepositoriesOfTheConnectedServer() {
        when(connections.activeSources(1L))
                .thenReturn(List.of(gitHubToken(7L, "https://scm.example"), gitHubToken(8L, "https://scm.example")));
        when(tool.repositories(1L))
                .thenReturn(List.of(repository(1L, 8L, 4L, "owner/repo"), repository(2L, 7L, 5L, "foreign/repo")));
        when(providers.requireByIds(Set.of(4L, 5L)))
                .thenReturn(Map.of(
                        4L,
                        new IdentityProviderLookup.Provider(4L, IdentityProviderType.GITHUB, "https://scm.example"),
                        5L,
                        new IdentityProviderLookup.Provider(5L, IdentityProviderType.GITHUB, "https://other.example")));

        assertThat(preparer.permittedRepositories(1L))
                .extracting(ReviewRepositoryPreparer.CheckoutRepository::path)
                .containsExactly("owner/repo");
    }

    @Test
    void shouldRefuseAMissingProviderBeforeFetchingTheMirror() {
        when(providers.findById(4L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> preparer.authorize(context))
                .isInstanceOfSatisfying(
                        ItemCaptureException.class,
                        refused -> assertThat(refused.code()).isEqualTo(ItemCaptureCode.STORED_RECORD_INVALID));
    }

    @Test
    void shouldRefuseWorkOutsideWorkspaceMonitors() {
        when(repositories.monitors(1L, ScmCaptureFixtures.CONNECTION_ID, 2L)).thenReturn(false);
        assertThatThrownBy(() -> preparer.authorize(context))
                .isInstanceOf(ItemCaptureException.class)
                .hasMessageContaining("does not monitor");
    }

    @Test
    void shouldRefuseAPinFromAnotherConnection() {
        assertRefused(
                new WorkspaceConnectionRef(IntegrationKind.GITHUB, 1L, null, ScmCaptureFixtures.CONNECTION_ID + 1));
    }

    @Test
    void shouldRefuseAPinFromAnotherWorkspace() {
        assertRefused(new WorkspaceConnectionRef(IntegrationKind.GITHUB, 2L, null, ScmCaptureFixtures.CONNECTION_ID));
    }

    private void assertRefused(WorkspaceConnectionRef integration) {
        var pin = context.pinned();
        var other = new ItemSnapshot(pin.item(), pin.version(), integration, pin.state(), pin.roles(), pin.label());
        assertThatThrownBy(() -> preparer.remote(other, context.work()))
                .isInstanceOf(ItemCaptureException.class)
                .hasMessage("SCM connection changed");
    }

    @Test
    void shouldRefuseCredentialsForAnotherOrigin() {
        when(connections.findActive(1L, ScmCaptureFixtures.CONNECTION_ID))
                .thenReturn(Optional.of(gitHubToken(ScmCaptureFixtures.CONNECTION_ID, "https://other.example")));
        assertThatThrownBy(() -> preparer.authorize(context))
                .isInstanceOf(ItemCaptureException.class)
                .hasMessageContaining("another provider instance");
    }

    /** A repository that Hephaestus stored with a path that is no provider path is invalid: no retry repairs it. */
    @Test
    void shouldRefuseARepositoryWithAnInvalidProviderPathAsAnInvalidStoredRecord() {
        when(pullRequests.findReviewRepository(3L))
                .thenReturn(Optional.of(new PullRequestRepository.ReviewRepository(2L, 4L, "owner/../repo")));
        var invalid = ScmCaptureFixtures.context(
                new ObjectMapper()
                        .createObjectNode()
                        .put("pull_request_id", 3)
                        .put("repository_id", 2)
                        .put("repository_full_name", "owner/../repo")
                        .put("commit_sha", "a".repeat(40))
                        .put("base_ref_oid", "b".repeat(40)),
                1L,
                false);

        assertThatThrownBy(() -> preparer.authorize(invalid))
                .isInstanceOfSatisfying(
                        ItemCaptureException.class,
                        refused -> assertThat(refused.code()).isEqualTo(ItemCaptureCode.STORED_RECORD_INVALID));
    }

    @Test
    void shouldRefuseUnavailablePinnedBaseWithoutMovingIt() {
        when(git.isRepositoryCloned(any())).thenReturn(true);
        when(git.commitExists(any(), anyString())).thenReturn(true);
        when(git.commitExists(any(), eq("b".repeat(40)))).thenReturn(false);
        assertThatThrownBy(() -> preparer.prepare(context))
                .isInstanceOf(ItemCaptureException.class)
                .hasMessageContaining("Pinned review diff range");
    }

    @Test
    void shouldRefuseThePinnedRangeWhenTheMirrorIsNotOnThisServer() {
        when(git.isRepositoryCloned(any())).thenReturn(false);

        assertThatThrownBy(() -> preparer.prepare(context))
                .isInstanceOf(ItemCaptureException.class)
                .hasMessageContaining("Pinned review diff range");
        verify(git, never()).commitExists(any(), anyString());
    }

    private static MonitoredRepository repository(long id, long connectionId, long providerId, String path) {
        return new MonitoredRepository(
                id * 10,
                connectionId,
                id,
                id * 100,
                providerId,
                path,
                null,
                true,
                false,
                null,
                new FeatureLevels(Set.of(), Set.of(), null));
    }
}
