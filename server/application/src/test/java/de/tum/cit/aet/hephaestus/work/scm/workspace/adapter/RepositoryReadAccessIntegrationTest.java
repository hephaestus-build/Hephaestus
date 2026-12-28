package de.tum.cit.aet.hephaestus.work.scm.workspace.adapter;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.testconfig.TestUserFactory;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.collaborator.RepositoryCollaborator.Permission;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.spi.ItemRegistration;
import de.tum.cit.aet.hephaestus.work.spi.RecipientWork;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadAccess;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadersProvider.ReaderListing;
import de.tum.cit.aet.hephaestus.work.spi.RepositorySyncScope;
import de.tum.cit.aet.hephaestus.work.workspace.RepositoryToMonitor;
import de.tum.cit.aet.hephaestus.work.workspace.RepositoryToMonitorRepository;
import de.tum.cit.aet.hephaestus.work.workspace.adapter.RepositorySyncTargets;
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
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/** Who reads a monitored repository, from the listings that a sync records, on GitHub and on GitLab. */
class RepositoryReadAccessIntegrationTest extends AbstractWorkspaceIntegrationTest {

    @Autowired
    private RepositoryReadAccess access;

    @Autowired
    private RecipientWork recipientWork;

    @Autowired
    private ItemIndexService index;

    @Autowired
    private RepositorySyncTargets syncTargets;

    @Autowired
    private RepositorySyncScope syncScope;

    @Autowired
    private RepositoryRepository repositories;

    @Autowired
    private RepositoryToMonitorRepository monitors;

    @Autowired
    private JdbcTemplate jdbc;

    private final AtomicLong nativeIds = new AtomicLong(310_000);

    private IdentityProvider provider = new IdentityProvider();
    private Workspace workspace = new Workspace();
    private User reader = new User();

    @ParameterizedTest
    @EnumSource(
            value = IdentityProviderType.class,
            names = {"GITHUB", "GITLAB"})
    void shouldFollowTheLastCompleteListingOfAPrivateRepository(IdentityProviderType type) {
        connect(type);
        Repository repository = repository(Repository.Visibility.PRIVATE);
        monitor(workspace, repository);
        var item =
                index.upsert(new ItemRegistration(id(workspace), ScmItemEvents.REPOSITORY, id(repository), null, null));
        assertThat(confirmed()).as("no listing yet").isEmpty();
        assertThat(recipientWork
                        .read(id(workspace), accountId(reader), List.of(item.itemId()))
                        .readable())
                .isEmpty();

        listed(workspace, repository, reader);
        assertThat(confirmed()).as("a listing that names the reader").containsExactly(repository.getId());
        assertThat(recipientWork
                        .read(id(workspace), accountId(reader), List.of(item.itemId()))
                        .readable())
                .containsExactly(item.itemId());

        listed(workspace, repository);
        assertThat(confirmed()).as("the next listing, without the reader").isEmpty();
        assertThat(recipientWork
                        .read(id(workspace), accountId(reader), List.of(item.itemId()))
                        .readable())
                .isEmpty();
    }

    /** An invited group's member is no collaborator and has no mirrored role, but GitLab lets them read the work. */
    @ParameterizedTest
    @EnumSource(
            value = IdentityProviderType.class,
            names = {"GITHUB", "GITLAB"})
    void shouldConfirmAReaderWhomOnlyTheListingOfReadersNames(IdentityProviderType type) {
        connect(type);
        Repository repository = repository(Repository.Visibility.PRIVATE);
        monitor(workspace, repository);

        WorkspaceTestFixtures.completeListing(jdbc, id(repository), Duration.ZERO, Map.of());
        listed(workspace, repository, reader);

        assertThat(confirmed()).containsExactly(repository.getId());
    }

    /** A grant that the listing does not name yet, such as one that came through a webhook, waits for the next one. */
    @ParameterizedTest
    @EnumSource(
            value = IdentityProviderType.class,
            names = {"GITHUB", "GITLAB"})
    void shouldNotTakeAStoredCollaboratorForAReaderOfAPrivateRepository(IdentityProviderType type) {
        connect(type);
        Repository repository = repository(Repository.Visibility.PRIVATE);
        monitor(workspace, repository);

        WorkspaceTestFixtures.completeListing(
                jdbc, id(repository), Duration.ZERO, Map.of(id(reader), Permission.WRITE));
        listed(workspace, repository);

        assertThat(confirmed()).isEmpty();
    }

    @ParameterizedTest
    @EnumSource(
            value = IdentityProviderType.class,
            names = {"GITHUB", "GITLAB"})
    void shouldForgetAReaderWhomTheProviderRemovedSinceTheListing(IdentityProviderType type) {
        connect(type);
        Repository left = repository(Repository.Visibility.PRIVATE);
        Repository kept = repository(Repository.Visibility.PRIVATE);
        monitor(workspace, left);
        monitor(workspace, kept);
        listed(workspace, left, reader);
        listed(workspace, kept, reader);

        syncScope.recordReaderRemoved(
                Objects.requireNonNull(provider.getId()), reader.getNativeId(), List.of(left.getNativeId()));

        assertThat(confirmed()).containsExactly(kept.getId());
    }

    @ParameterizedTest
    @EnumSource(
            value = IdentityProviderType.class,
            names = {"GITHUB", "GITLAB"})
    void shouldConfirmNobodyFromAnOldListingOrOneThatStoppedOrWasRefused(IdentityProviderType type) {
        connect(type);
        Repository old = repository(Repository.Visibility.PRIVATE);
        Repository stopped = repository(Repository.Visibility.PRIVATE);
        Repository refused = repository(Repository.Visibility.PRIVATE);
        RepositoryToMonitor monitorOfOld = monitor(workspace, old);
        RepositoryToMonitor monitorOfStopped = monitor(workspace, stopped);
        RepositoryToMonitor monitorOfRefused = monitor(workspace, refused);
        listed(workspace, old, reader);
        listed(workspace, stopped, reader);
        listed(workspace, refused, reader);
        assertThat(confirmed()).containsExactlyInAnyOrder(old.getId(), stopped.getId(), refused.getId());

        jdbc.update(
                "UPDATE repository_to_monitor SET readers_synced_at = now() - interval '49 hours' WHERE id = ?",
                monitorOfOld.getId());
        record(monitorOfStopped, new ReaderListing.Stopped(ProofReason.LISTING_INCOMPLETE));
        record(monitorOfRefused, new ReaderListing.NotListable());

        assertThat(confirmed()).isEmpty();
    }

    /** Each workspace reads with its own credential, so another workspace's listing proves nothing here. */
    @ParameterizedTest
    @EnumSource(
            value = IdentityProviderType.class,
            names = {"GITHUB", "GITLAB"})
    void shouldNotUseTheListingOfAnotherWorkspace(IdentityProviderType type) {
        connect(type);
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
    @ParameterizedTest
    @EnumSource(
            value = IdentityProviderType.class,
            names = {"GITHUB", "GITLAB"})
    void shouldConfirmForSeveralAccountsOnlyWhereTheListingNamesThemAll(IdentityProviderType type) {
        connect(type);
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

    /** No listing names every reader of an internal repository, but each listed collaborator is one of them. */
    @ParameterizedTest
    @EnumSource(
            value = IdentityProviderType.class,
            names = {"GITHUB", "GITLAB"})
    void shouldKeepTheCollaboratorListForAnInternalRepository(IdentityProviderType type) {
        connect(type);
        Repository named = repository(Repository.Visibility.INTERNAL);
        Repository other = repository(Repository.Visibility.INTERNAL);
        record(monitor(workspace, named), new ReaderListing.NotListable());
        record(monitor(workspace, other), new ReaderListing.NotListable());
        WorkspaceTestFixtures.completeListing(jdbc, id(named), Duration.ZERO, Map.of(id(reader), Permission.WRITE));
        WorkspaceTestFixtures.completeListing(jdbc, id(other), Duration.ZERO, Map.of());

        assertThat(confirmed()).containsExactly(named.getId());
    }

    private void connect(IdentityProviderType type) {
        provider = type == IdentityProviderType.GITLAB ? ensureGitLabProvider() : ensureGitHubProvider();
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
        return repositories.save(repository);
    }

    private RepositoryToMonitor monitor(Workspace target, Repository repository) {
        return monitors.saveAndFlush(WorkspaceTestFixtures.repositoryMonitor(
                target, repository.getNameWithOwner(), repository.getNativeId()));
    }

    /** One sync of {@code target} listed exactly {@code readers}. */
    private void listed(Workspace target, Repository repository, User... readers) {
        record(
                monitors.findOneByWorkspaceIdAndNativeId(id(target), repository.getNativeId())
                        .orElseThrow(),
                new ReaderListing.Listed(
                        Arrays.stream(readers).map(User::getNativeId).collect(Collectors.toSet())));
    }

    private void record(RepositoryToMonitor monitor, ReaderListing listing) {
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
