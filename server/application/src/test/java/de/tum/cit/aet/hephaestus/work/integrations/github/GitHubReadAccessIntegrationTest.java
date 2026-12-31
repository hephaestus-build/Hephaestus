package de.tum.cit.aet.hephaestus.work.integrations.github;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.testconfig.TestUserFactory;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.integrations.github.repository.ConnectedRepository;
import de.tum.cit.aet.hephaestus.work.integrations.github.repository.ConnectedRepositoryRepository;
import de.tum.cit.aet.hephaestus.work.integrations.github.repository.Repository;
import de.tum.cit.aet.hephaestus.work.integrations.github.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.integrations.github.repository.collaborator.GitHubReaderRemovals;
import de.tum.cit.aet.hephaestus.work.integrations.github.repository.collaborator.RepositoryCollaborator.Permission;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadAccess;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReaders.ReaderListing;
import de.tum.cit.aet.hephaestus.work.workspace.SyncTargetProvider;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Membership;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.spi.ProofReason;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Collectors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/** Whom Hephaestus lets read the work of a GitHub repository, from the lists that GitHub gave each workspace. */
class GitHubReadAccessIntegrationTest extends AbstractWorkspaceIntegrationTest {

    @Autowired
    private RepositoryReadAccess access;

    @Autowired
    private SyncTargetProvider syncTargets;

    @Autowired
    private GitHubReaderRemovals removals;

    @Autowired
    private RepositoryRepository repositories;

    @Autowired
    private ConnectedRepositoryRepository monitors;

    @Autowired
    private JdbcTemplate jdbc;

    private final AtomicLong nativeIds = new AtomicLong(310_000);

    private IdentityProvider provider = new IdentityProvider();
    private Workspace workspace = new Workspace();
    private User reader = new User();

    @Test
    void shouldFollowTheLastCompleteListingOfAPrivateRepository() {
        Repository repository = repository(Repository.Visibility.PRIVATE);
        monitor(workspace, repository);
        assertThat(confirmed()).as("no listing yet").isEmpty();

        listed(workspace, repository, reader);
        assertThat(confirmed()).as("a listing that names the reader").containsExactly(repository.getId());

        listed(workspace, repository);
        assertThat(confirmed()).as("the next listing, without the reader").isEmpty();
    }

    /** A reader can have no stored role. */
    @Test
    void shouldConfirmAReaderWhomOnlyTheListingOfReadersNames() {
        Repository repository = repository(Repository.Visibility.PRIVATE);
        monitor(workspace, repository);

        WorkspaceTestFixtures.completeListing(jdbc, id(repository), Duration.ZERO, Map.of());
        listed(workspace, repository, reader);

        assertThat(confirmed()).containsExactly(repository.getId());
    }

    /** A grant that the listing does not name yet, such as one that came through a webhook, waits for the next one. */
    @Test
    void shouldNotTakeAStoredCollaboratorForAReaderOfAPrivateRepository() {
        Repository repository = repository(Repository.Visibility.PRIVATE);
        monitor(workspace, repository);

        WorkspaceTestFixtures.completeListing(
                jdbc, id(repository), Duration.ZERO, Map.of(id(reader), Permission.WRITE));
        listed(workspace, repository);

        assertThat(confirmed()).isEmpty();
    }

    @Test
    void shouldForgetAReaderWhomTheProviderRemovedSinceTheListing() {
        Repository left = repository(Repository.Visibility.PRIVATE);
        Repository kept = repository(Repository.Visibility.PRIVATE);
        monitor(workspace, left);
        monitor(workspace, kept);
        listed(workspace, left, reader);
        listed(workspace, kept, reader);

        removals.removedFromRepository(
                Objects.requireNonNull(provider.getId()), reader.getNativeId(), left.getNativeId());

        assertThat(confirmed()).containsExactly(kept.getId());
    }

    @Test
    void shouldConfirmNobodyFromAnOldListingOrOneThatStoppedOrWasRefused() {
        Repository old = repository(Repository.Visibility.PRIVATE);
        Repository stopped = repository(Repository.Visibility.PRIVATE);
        Repository refused = repository(Repository.Visibility.PRIVATE);
        ConnectedRepository monitorOfOld = monitor(workspace, old);
        ConnectedRepository monitorOfStopped = monitor(workspace, stopped);
        ConnectedRepository monitorOfRefused = monitor(workspace, refused);
        listed(workspace, old, reader);
        listed(workspace, stopped, reader);
        listed(workspace, refused, reader);
        assertThat(confirmed()).containsExactlyInAnyOrder(old.getId(), stopped.getId(), refused.getId());

        jdbc.update(
                "UPDATE github.connected_repository SET readers_synced_at = now() - interval '49 hours' WHERE id = ?",
                monitorOfOld.getId());
        record(monitorOfStopped, new ReaderListing.Stopped(ProofReason.LISTING_INCOMPLETE));
        record(monitorOfRefused, new ReaderListing.NotListable());

        assertThat(confirmed()).isEmpty();
    }

    /** Each workspace reads with its own credential, so another workspace's listing proves nothing here. */
    @Test
    void shouldNotUseTheListingOfAnotherWorkspace() {
        Repository repository = repository(Repository.Visibility.PRIVATE);
        monitor(workspace, repository);
        Workspace other = createWorkspace("other-readers", "Other readers", "other-readers", AccountType.ORG, reader);
        connectActivitySource(other, provider);
        monitor(other, repository);

        listed(other, repository, reader);

        assertThat(confirmed()).as("the workspace without a listing").isEmpty();
        assertThat(access.confirmedFor(id(other), accountId(reader))).containsExactly(repository.getId());
    }

    /** Shared activity shows a repository only when every member reads it. */
    @Test
    void shouldConfirmForSeveralAccountsOnlyWhereTheListingNamesThemAll() {
        User second = user("second-reader");
        ensureMembership(workspace, second, Membership.WorkspaceRole.MEMBER);
        Repository both = repository(Repository.Visibility.PRIVATE);
        Repository one = repository(Repository.Visibility.PRIVATE);
        monitor(workspace, both);
        monitor(workspace, one);
        listed(workspace, both, reader, second);
        listed(workspace, one, reader);
        List<Long> accounts = List.of(accountId(reader), accountId(second));

        assertThat(access.confirmedForAll(id(workspace), List.of(id(both), id(one)), () -> accounts))
                .containsExactly(both.getId());
    }

    /** No listing names every reader of an internal repository, but each collaborator listed with a known role is one. */
    @Test
    void shouldKeepTheCollaboratorListForAnInternalRepository() {
        Repository named = repository(Repository.Visibility.INTERNAL);
        Repository other = repository(Repository.Visibility.INTERNAL);
        Repository unread = repository(Repository.Visibility.INTERNAL);
        record(monitor(workspace, named), new ReaderListing.NotListable());
        record(monitor(workspace, other), new ReaderListing.NotListable());
        record(monitor(workspace, unread), new ReaderListing.NotListable());
        WorkspaceTestFixtures.completeListing(jdbc, id(named), Duration.ZERO, Map.of(id(reader), Permission.WRITE));
        WorkspaceTestFixtures.completeListing(jdbc, id(other), Duration.ZERO, Map.of());
        WorkspaceTestFixtures.completeListing(jdbc, id(unread), Duration.ZERO, Map.of(id(reader), Permission.UNKNOWN));

        assertThat(confirmed()).containsExactly(named.getId());

        long source = WorkspaceTestFixtures.sourceId(id(workspace));
        assertThat(repositories.isConnected(id(workspace), source, id(named), true))
                .isTrue();
        jdbc.update(
                "UPDATE github.connected_repository SET proof_access_generation=proof_access_generation+1"
                        + " WHERE workspace_id=? AND native_id=?",
                id(workspace),
                named.getNativeId());
        assertThat(confirmed())
                .as("a recent collaborator list cannot restore a quarantined monitor")
                .isEmpty();
        assertThat(repositories.isConnected(id(workspace), source, id(named), true))
                .isFalse();
    }

    @BeforeEach
    void connectGitHub() {
        provider = ensureGitHubProvider();
        reader = user("reader");
        workspace = createWorkspace("readers", "Readers", "readers", AccountType.ORG, reader);
        connectActivitySource(workspace, provider);
    }

    private User user(String login) {
        return userRepository.save(TestUserFactory.createUser(nativeIds.incrementAndGet(), login, provider));
    }

    private Set<Long> confirmed() {
        return access.confirmedFor(id(workspace), accountId(reader));
    }

    private Repository repository(Repository.Visibility visibility) {
        long nativeId = nativeIds.incrementAndGet();
        Repository repository = new Repository();
        repository.setNativeId(nativeId);
        repository.setProviderId(Objects.requireNonNull(provider.getId()));
        repository.setName("repository-" + nativeId);
        repository.setNameWithOwner("readers/repository-" + nativeId);
        repository.setHtmlUrl(provider.getServerUrl() + "/readers/repository-" + nativeId);
        repository.setVisibility(visibility);
        repository.setPrivate(visibility != Repository.Visibility.PUBLIC);
        repository.setDefaultBranch("main");
        return repositories.saveAndFlush(repository);
    }

    private ConnectedRepository monitor(Workspace target, Repository repository) {
        return monitors.saveAndFlush(ConnectedRepositoryFixtures.connectedRepository(
                target, repository.getNameWithOwner(), repository.getNativeId()));
    }

    /** One sync of {@code target} listed exactly {@code readers}. */
    private void listed(Workspace target, Repository repository, User... readers) {
        record(
                monitors.findOneByWorkspaceIdAndConnectionIdAndNativeId(
                                id(target), WorkspaceTestFixtures.sourceId(id(target)), repository.getNativeId())
                        .orElseThrow(),
                new ReaderListing.Listed(
                        Arrays.stream(readers).map(User::getNativeId).collect(Collectors.toSet())));
    }

    private void record(ConnectedRepository monitor, ReaderListing listing) {
        syncTargets.recordRepositoryReaders(
                syncTargets.beginReadersProof(
                        monitor.getWorkspaceId(),
                        monitor.getId(),
                        monitor.getNativeId(),
                        Objects.requireNonNull(provider.getId())),
                listing);
    }

    private static long id(Workspace workspace) {
        return Objects.requireNonNull(workspace.getId());
    }

    private static long id(Repository repository) {
        return Objects.requireNonNull(repository.getId());
    }

    private static long id(User user) {
        return Objects.requireNonNull(user.getId());
    }
}
