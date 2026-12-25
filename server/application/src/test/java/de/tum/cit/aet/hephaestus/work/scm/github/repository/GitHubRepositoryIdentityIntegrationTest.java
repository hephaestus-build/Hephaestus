package de.tum.cit.aet.hephaestus.work.scm.github.repository;

import static de.tum.cit.aet.hephaestus.testconfig.RepositoryObservationTestFixtures.confirm;
import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import de.tum.cit.aet.hephaestus.testconfig.SharedEventRecorder;
import de.tum.cit.aet.hephaestus.testconfig.Unique;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryObservationStore;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.scm.github.repository.dto.GitHubRepositoryEventDTO;
import de.tum.cit.aet.hephaestus.work.scm.github.repository.dto.GitHubRepositoryRefDTO;
import de.tum.cit.aet.hephaestus.work.scm.workspace.UnusedRepositories;
import de.tum.cit.aet.hephaestus.work.workspace.adapter.RepositorySyncTargets;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.RepositoryToMonitorRepository;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.event.AgentContextChangedEvent;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

class GitHubRepositoryIdentityIntegrationTest extends AbstractWorkspaceIntegrationTest {
    private final String name = Unique.name("shared-org") + "/shared-repo";
    private final long oldId = Unique.id();

    @Autowired
    private SharedEventRecorder events;

    @Autowired
    private RepositoryObservationStore observations;

    @Autowired
    private GitHubRepositoryEventHandler handler;

    @Autowired
    private RepositoryRepository repositories;

    @Autowired
    private UnusedRepositories unusedRepositories;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private RepositoryToMonitorRepository monitors;

    @Autowired
    private RepositorySyncTargets syncTargets;

    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void shouldChangeOnlyTheAttestedProvidersRepositoryAcrossArchiveAndVisibilityReverseStates() {
        Repository github = repository(ensureGitHubProvider(), oldId);
        Repository gitlab = repository(ensureGitLabProvider(), oldId);
        deliver(event("archived", oldId));
        deliver(event("privatized", oldId));
        assertThat(repositories.findById(github.getId()).orElseThrow()).satisfies(row -> {
            assertThat(row.isArchived()).isTrue();
            assertThat(row.getVisibility()).isEqualTo(Repository.Visibility.PRIVATE);
        });
        assertThat(repositories.findById(gitlab.getId()).orElseThrow()).satisfies(row -> {
            assertThat(row.isArchived()).isFalse();
            assertThat(row.getVisibility()).isEqualTo(Repository.Visibility.PUBLIC);
        });
        deliver(event("unarchived", oldId));
        deliver(event("publicized", oldId));
        assertThat(repositories.findById(github.getId()).orElseThrow()).satisfies(row -> {
            assertThat(row.isArchived()).isFalse();
            assertThat(row.getVisibility()).isEqualTo(Repository.Visibility.PRIVATE);
            assertThat(row.isPrivate()).isTrue();
        });
    }

    @Test
    void shouldLeaveANameReplacementIntactWhenAnOldRepositoryEventArrives() {
        Repository replacement = repository(ensureGitHubProvider(), Unique.id());
        deliver(event("archived", oldId));
        deliver(event("privatized", oldId));
        deliver(event("deleted", oldId));
        assertThat(repositories.findById(replacement.getId()).orElseThrow()).satisfies(row -> {
            assertThat(row.getNameWithOwner()).isEqualTo(name);
            assertThat(row.isArchived()).isFalse();
            assertThat(row.getVisibility()).isEqualTo(Repository.Visibility.PUBLIC);
        });
        deliver(event("archived", null));
        assertThat(repositories.findById(replacement.getId()).orElseThrow().isArchived())
                .isTrue();
    }

    @Test
    void shouldDeleteOnlyTheExactProviderRepositoryWhenTheInstallationIsNotInThePayload() {
        Repository github = repository(ensureGitHubProvider(), oldId);
        Repository gitlab = repository(ensureGitLabProvider(), oldId);
        deliver(event("deleted", oldId));
        assertThat(repositories.findById(github.getId())).isEmpty();
        assertThat(repositories.findById(gitlab.getId())).isPresent();
    }

    @Test
    void shouldNarrowEveryWorkspacesMonitorWhenTheRepositoryTurnsPrivate() {
        repository(ensureGitHubProvider(), oldId);
        long first = publicMonitor("privatized-first");
        long second = publicMonitor("privatized-second");
        IdentityProvider gitLab = ensureGitLabProvider();
        repository(gitLab, oldId);
        long foreign = gitLabMonitor("privatized-foreign", gitLab);
        confirm(
                observations,
                syncTargets.beginReadersProof(
                        monitorScope(foreign), foreign, oldId, Objects.requireNonNull(gitLab.getId())),
                true);
        long foreignGeneration = proofGeneration(foreign);
        assertThat(List.of(proof(first), proof(second))).containsOnly("WORKSPACE PROVEN PUBLIC_ON_PROVIDER");
        assertThat(monitors.findById(foreign).orElseThrow().getPublicObservationAt())
                .isNotNull();

        deliver(event("privatized", oldId));

        assertThat(List.of(proof(first), proof(second)))
                .as("GitHub's event narrows every workspace that monitors the repository before its next sync")
                .containsOnly("UNPROVEN PENDING AWAITING_READERS");
        assertThat(proofGeneration(foreign)).isEqualTo(foreignGeneration);
        assertThat(List.of(contextChanges(first), contextChanges(second)))
                .as("The running answers of both workspaces end")
                .containsOnly(1);
        assertThat(monitors.findById(foreign).orElseThrow().getPublicObservationAt())
                .isNotNull();
        assertThat(contextChanges(foreign)).isZero();

        deliver(event("privatized", oldId));

        assertThat(List.of(contextChanges(first), contextChanges(second)))
                .as("A repository that was already private ends no more answers")
                .containsOnly(1);
    }

    @Test
    void shouldEndRunningAnswersWhenAPublicCheckNoLongerFindsTheRepository() {
        Repository stored = repository(ensureGitHubProvider(), oldId);
        long monitor = publicMonitor("no-longer-found");
        assertThat(contextChanges(monitor)).isZero();

        transactions.executeWithoutResult(status -> observations.restrictPublicAccess(
                Objects.requireNonNull(ensureGitHubProvider().getId()), stored.getId(), observations.databaseTime()));

        assertThat(contextChanges(monitor)).isEqualTo(1);
    }

    private int contextChanges(long monitorId) {
        return events.of(AgentContextChangedEvent.class, AgentContextChangedEvent::workspaceId, monitorScope(monitorId))
                .size();
    }

    /**
     * One workspace's sync stores the repository as private. Whether a repository is public is a fact about the
     * repository, so the same write narrows every workspace's monitor, and a monitor that waits for another reason keeps
     * it.
     */
    @Test
    void shouldNarrowEveryWorkspacesMonitorWhenTheStoredRepositoryIsNoLongerPublic() {
        Repository stored = repository(ensureGitHubProvider(), oldId);
        long reader = publicMonitor("stored-private-reader");
        long other = publicMonitor("stored-private-other");
        long unavailable = publicMonitor("stored-private-unavailable");
        var lostMonitor = monitors.findById(unavailable).orElseThrow();
        syncTargets.recordRepositoryLoss(syncTargets.beginReadersProof(
                Objects.requireNonNull(lostMonitor.getWorkspace()).getId(),
                unavailable,
                oldId,
                Objects.requireNonNull(ensureGitHubProvider().getId())));

        transactions.executeWithoutResult(status -> {
            Repository row = repositories.findById(stored.getId()).orElseThrow();
            row.setVisibility(Repository.Visibility.PRIVATE);
            row.setPrivate(true);
            repositories.saveAndFlush(row);
        });

        assertThat(List.of(proof(reader), proof(other))).containsOnly("UNPROVEN PENDING AWAITING_READERS");
        assertThat(proof(unavailable)).isEqualTo("UNPROVEN FAILED RESOURCE_UNAVAILABLE");
    }

    @Test
    void shouldRefreshPrivateMirrorsConcurrentlyWhenProvidersShareANativeId() throws Exception {
        var github = repository(ensureGitHubProvider(), oldId);
        var gitLabProvider = ensureGitLabProvider();
        var gitlab = repository(gitLabProvider, oldId);
        long githubMonitor = publicMonitor("concurrent-private-github");
        long gitlabMonitor = gitLabMonitor("concurrent-private-gitlab", gitLabProvider);
        long githubGeneration = proofGeneration(githubMonitor);
        long gitlabGeneration = proofGeneration(gitlabMonitor);
        var monitorsLocked = new CountDownLatch(2);

        var first = CompletableFuture.runAsync(
                () -> refreshPrivate(github, githubMonitor, monitorsLocked), Thread::startVirtualThread);
        var second = CompletableFuture.runAsync(
                () -> refreshPrivate(gitlab, gitlabMonitor, monitorsLocked), Thread::startVirtualThread);
        CompletableFuture.allOf(first, second).get(30, TimeUnit.SECONDS);

        for (Repository mirror : List.of(github, gitlab)) {
            assertThat(repositories.findById(mirror.getId()).orElseThrow().getVisibility())
                    .isEqualTo(Repository.Visibility.PRIVATE);
        }
        assertThat(proof(githubMonitor)).isEqualTo("UNPROVEN PENDING AWAITING_READERS");
        assertThat(proofGeneration(githubMonitor)).isEqualTo(githubGeneration + 1);
        assertThat(proofGeneration(gitlabMonitor)).isEqualTo(gitlabGeneration + 1);
    }

    private void refreshPrivate(Repository mirror, long monitor, CountDownLatch monitorsLocked) {
        transactions.executeWithoutResult(status -> {
            // Metadata persistence holds its own monitor before the mirror write fires the trigger.
            jdbc.queryForObject("SELECT id FROM repository_to_monitor WHERE id = ? FOR UPDATE", Long.class, monitor);
            monitorsLocked.countDown();
            try {
                assertThat(monitorsLocked.await(15, TimeUnit.SECONDS)).isTrue();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new AssertionError(e);
            }
            jdbc.update("UPDATE repository SET visibility = 'PRIVATE', is_private = true WHERE id = ?", mirror.getId());
        });
    }

    private long gitLabMonitor(String slug, IdentityProvider provider) {
        var workspace = createWorkspace(slug, slug, slug, AccountType.ORG, persistUser(slug + "-owner"));
        connectActivitySource(workspace, provider);
        return monitors.saveAndFlush(WorkspaceTestFixtures.repositoryMonitor(workspace, name, oldId))
                .getId();
    }

    @Test
    void shouldNarrowEveryWorkspacesMonitorWhenTheStoredRepositoryGoes() {
        Repository stored = repository(ensureGitHubProvider(), oldId);
        long first = publicMonitor("stored-gone-first");
        long second = publicMonitor("stored-gone-second");

        transactions.executeWithoutResult(status -> repositories.deleteById(stored.getId()));

        assertThat(List.of(proof(first), proof(second))).containsOnly("UNPROVEN PENDING AWAITING_READERS");
    }

    /**
     * A mirror from before checked visibility writes can hold public visibility with the private flag set.
     */
    @Test
    void shouldRefuseAPublicAnswerWhoseReadBeganBeforeAPrivatizedEventOnAHalfPublicRow() {
        Repository stored = repository(ensureGitHubProvider(), oldId);
        transactions.executeWithoutResult(status -> {
            Repository row = repositories.findById(stored.getId()).orElseThrow();
            row.setPrivate(true);
            repositories.saveAndFlush(row);
        });
        long monitor = publicMonitor("half-public");
        var readOfThePublicRepository = syncTargets.beginReadersProof(
                monitorScope(monitor),
                monitor,
                oldId,
                Objects.requireNonNull(ensureGitHubProvider().getId()));

        deliver(event("privatized", oldId));
        transactions.executeWithoutResult(status -> {
            Repository row = repositories.findById(stored.getId()).orElseThrow();
            row.setVisibility(Repository.Visibility.PUBLIC);
            row.setPrivate(false);
            repositories.saveAndFlush(row);
        });
        confirm(observations, readOfThePublicRepository, true);

        assertThat(proof(monitor)).isEqualTo("UNPROVEN PENDING AWAITING_READERS");
    }

    /**
     * GitHub reports the repository deleted for an installation. The mirror row stays while other workspaces monitor
     * the repository, and none of their monitors may keep a public proof of a repository that no one can see.
     */
    @Test
    void shouldNarrowEveryWorkspacesMonitorWhenGitHubReportsTheRepositoryDeletedForOneInstallation() {
        repository(ensureGitHubProvider(), oldId);
        long first = publicMonitor("deleted-first");
        long second = publicMonitor("deleted-second");

        deliver(deletedFor(Unique.id()));

        assertThat(List.of(proof(first), proof(second))).containsOnly("UNPROVEN PENDING AWAITING_READERS");
    }

    /** Another workspace's removal of the repository holds the removal lock and still has to delete the row. */
    @Test
    void shouldNotHoldTheRepositoryRowWhileADeletedEventWaitsForAnotherRemoval() throws Exception {
        long stored =
                Objects.requireNonNull(repository(ensureGitHubProvider(), oldId).getId());
        long installation = randomInstallation();
        publicMonitor("deleted-waiting", installation, name);

        try (var executor = Executors.newSingleThreadExecutor()) {
            var removal = HeldTransaction.holdIn(
                    transactions, jdbc, () -> unusedRepositories.lockForRemoval(List.of(stored)));
            var delivery = CompletableFuture.runAsync(() -> deliver(deletedFor(installation)), executor);
            removal.commitAfter(delivery, () -> {
                assertThat(delivery).isNotDone();
                assertThat(jdbc.queryForObject(
                                "SELECT id FROM repository WHERE id = ? FOR UPDATE NOWAIT", Long.class, stored))
                        .isEqualTo(stored);
            });
            delivery.get(20, TimeUnit.SECONDS);
        }

        assertThat(repositories.findById(stored)).isEmpty();
    }

    /**
     * GitHub reports the repository private while the mirror row already holds it private, so the row's write changes
     * nothing, or while no row is stored. A public answer from a read that began before the event still does not apply.
     */
    @ParameterizedTest(name = "mirror row {0}")
    @ValueSource(strings = {"already private", "not stored"})
    void shouldRefuseAnEarlierPublicAnswerWhenGitHubReportsTheRepositoryPrivate(String mirror) {
        if (mirror.equals("already private")) {
            Repository stored = repository(ensureGitHubProvider(), oldId);
            storeAsPrivate(stored);
        }
        long monitor = publicMonitor("privatized-" + mirror.replace(' ', '-'));
        var earlierRead = syncTargets.beginReadersProof(
                monitorScope(monitor),
                monitor,
                oldId,
                Objects.requireNonNull(ensureGitHubProvider().getId()));

        deliver(event("privatized", oldId));
        confirm(observations, earlierRead, true);

        assertThat(proof(monitor)).isEqualTo("UNPROVEN PENDING AWAITING_READERS");
    }

    /** A sync stores a private repository as private again: that is an answer too, whatever the row held before. */
    @Test
    void shouldRefuseAnEarlierPublicAnswerWhenASyncStoresThePrivateRepositoryAgain() {
        Repository stored = repository(ensureGitHubProvider(), oldId);
        long monitor = publicMonitor("private-again");
        storeAsPrivate(stored);
        var earlierRead = syncTargets.beginReadersProof(
                monitorScope(monitor),
                monitor,
                oldId,
                Objects.requireNonNull(ensureGitHubProvider().getId()));

        var privateRead = syncTargets.beginReadersProof(
                monitorScope(monitor),
                monitor,
                oldId,
                Objects.requireNonNull(ensureGitHubProvider().getId()));
        confirm(observations, privateRead, false);
        confirm(observations, earlierRead, true);

        assertThat(proof(monitor)).isEqualTo("UNPROVEN PENDING AWAITING_READERS");
    }

    private void storeAsPrivate(Repository stored) {
        transactions.executeWithoutResult(status -> {
            Repository row = repositories.findById(stored.getId()).orElseThrow();
            row.setVisibility(Repository.Visibility.PRIVATE);
            row.setPrivate(true);
            repositories.saveAndFlush(row);
        });
    }

    /** A monitor of {@link #oldId} in a new GitHub workspace, which GitHub last showed public. */
    private long publicMonitor(String slug) {
        return publicMonitor(slug, randomInstallation(), slug + "/" + name);
    }

    private long publicMonitor(String slug, long installation, String nameWithOwner) {
        Workspace workspace = WorkspaceTestFixtures.persistInstallationWorkspace(
                workspaces,
                connections,
                WorkspaceTestFixtures.installationWorkspace(installation, Unique.name(slug)),
                installation);
        long id = Objects.requireNonNull(
                monitors.saveAndFlush(WorkspaceTestFixtures.repositoryMonitor(workspace, nameWithOwner, oldId))
                        .getId());
        confirm(
                observations,
                syncTargets.beginReadersProof(
                        workspace.getId(),
                        id,
                        oldId,
                        Objects.requireNonNull(ensureGitHubProvider().getId())),
                true);
        return id;
    }

    private static long randomInstallation() {
        return ThreadLocalRandom.current().nextLong(1_000_000L, Long.MAX_VALUE / 2);
    }

    private long monitorScope(long monitorId) {
        return Objects.requireNonNull(monitors.findById(monitorId).orElseThrow().getWorkspace())
                .getId();
    }

    private String proof(long monitorId) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT visibility_class || ' ' || proof_state || ' ' || proof_reason FROM repository_to_monitor"
                        + " WHERE id = ?",
                String.class,
                monitorId));
    }

    private long proofGeneration(long monitorId) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT proof_generation FROM repository_to_monitor WHERE id = ?", Long.class, monitorId));
    }

    private Repository repository(IdentityProvider provider, long nativeId) {
        Repository repository = new Repository();
        repository.setProviderId(Objects.requireNonNull(provider.getId()));
        repository.setNativeId(nativeId);
        repository.setName("shared-repo");
        repository.setNameWithOwner(name);
        repository.setHtmlUrl(provider.getServerUrl() + "/" + name);
        repository.setVisibility(Repository.Visibility.PUBLIC);
        return repositories.saveAndFlush(repository);
    }

    private GitHubRepositoryEventDTO event(String action, @Nullable Long nativeId) {
        return new GitHubRepositoryEventDTO(
                action,
                new GitHubRepositoryRefDTO(nativeId, "R_fixture", "shared-repo", name, false, null, "main"),
                null,
                null,
                null);
    }

    private GitHubRepositoryEventDTO deletedFor(long installation) {
        return new GitHubRepositoryEventDTO(
                "deleted",
                new GitHubRepositoryRefDTO(oldId, "R_fixture", "shared-repo", name, false, null, "main"),
                null,
                null,
                new GitHubRepositoryEventDTO.InstallationRef(installation, "I_fixture"));
    }

    private void deliver(GitHubRepositoryEventDTO event) {
        handle(handler, event, observations.databaseTime());
    }
}
