package de.tum.cit.aet.hephaestus.work.scm.domain.capture;

import static de.tum.cit.aet.hephaestus.connections.connection.ActiveConnectionFixtures.gitHubToken;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;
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
import de.tum.cit.aet.hephaestus.connections.provider.GitCredential;
import de.tum.cit.aet.hephaestus.connections.provider.GitCredentialFixtures;
import de.tum.cit.aet.hephaestus.connections.provider.GitRefusal;
import de.tum.cit.aet.hephaestus.connections.provider.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequestRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.GitCredentials;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.GitFetchFailures;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.GitRepositoryManager;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.work.spi.ItemSnapshot;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.assertj.core.api.InstanceOfAssertFactories;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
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
        when(repositories.isMonitored(1L, 2L)).thenReturn(true);
        when(connections.findActive(1L))
                .thenReturn(Optional.of(gitHubToken(ScmCaptureFixtures.CONNECTION_ID, "https://scm.example")));
        when(credentials.find(1L, IntegrationKind.GITHUB, CLONE_URL)).thenReturn(Optional.of(CREDENTIAL));
        when(providers.findById(4L))
                .thenReturn(Optional.of(
                        new IdentityProviderLookup.Provider(4L, IdentityProviderType.GITHUB, "https://scm.example")));
        preparer = new ReviewRepositoryPreparer(git, pullRequests, connections, credentials, repositories, providers);
    }

    @Test
    void shouldKeepThePinnedBaseAndHead() {
        when(git.isRepositoryCloned(any())).thenReturn(true);
        when(git.commitExists(any(), anyString())).thenReturn(true);
        var prepared = preparer.prepare(context);
        assertThat(prepared.head()).isEqualTo("a".repeat(40));
        assertThat(prepared.target()).isEqualTo("b".repeat(40));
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
        when(credentials.find(1L, IntegrationKind.GITHUB, CLONE_URL)).thenThrow(outage);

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
        when(connections.providerSuspended(1L)).thenReturn(suspended);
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
        var own = mock(RepositoryRepository.MonitoredRepositoryRow.class);
        when(own.getProviderId()).thenReturn(4L);
        when(own.getNameWithOwner()).thenReturn("owner/repo");
        var foreign = mock(RepositoryRepository.MonitoredRepositoryRow.class);
        when(foreign.getProviderId()).thenReturn(5L);
        when(repositories.findMonitoredRepositories(1L)).thenReturn(List.of(own, foreign));
        when(providers.requireByIds(Set.of(4L, 5L)))
                .thenReturn(Map.of(
                        4L,
                        new IdentityProviderLookup.Provider(4L, IdentityProviderType.GITHUB, "https://scm.example"),
                        5L,
                        new IdentityProviderLookup.Provider(5L, IdentityProviderType.GITHUB, "https://other.example")));

        assertThat(preparer.permittedRepositories(1L).orElseThrow().repositories())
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
        when(repositories.isMonitored(1L, 2L)).thenReturn(false);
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
        when(connections.findActive(1L))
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
}
