package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository;

import static de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.ConnectedRepositoryFixtures.connectedRepository;
import static de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.GitHubTestEntities.confirm;
import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProvider;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.entities.items.contract.AgentContextChangedEvent;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.workspace.UnusedRepositories;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.dto.GitHubRepositoryEventDTO;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.dto.GitHubRepositoryRefDTO;
import de.tum.cit.aet.hephaestus.context.queries.workspace.SyncTargetProvider;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import de.tum.cit.aet.hephaestus.testconfig.SharedEventRecorder;
import de.tum.cit.aet.hephaestus.testconfig.TestEventAttempt;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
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
    private static final String NAME = "shared-org/shared-repo";
    private static final long OLD_ID = 771L;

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
    private ConnectedRepositoryRepository monitors;

    @Autowired
    private SyncTargetProvider syncTargets;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate fixtureRows;

    @Test
    void shouldFollowTheArchiveAndKeepAPublicizedRepositoryPrivateUntilTheNextSync() {
        Repository github = repository(ensureGitHubProvider(), OLD_ID);
        deliver(event("archived", OLD_ID));
        deliver(event("privatized", OLD_ID));
        assertThat(repositories.findById(github.getId()).orElseThrow()).satisfies(row -> {
            assertThat(row.isArchived()).isTrue();
            assertThat(row.getVisibility()).isEqualTo(Repository.Visibility.PRIVATE);
        });
        deliver(event("unarchived", OLD_ID));
        deliver(event("publicized", OLD_ID));
        assertThat(repositories.findById(github.getId()).orElseThrow()).satisfies(row -> {
            assertThat(row.isArchived()).isFalse();
            assertThat(row.getVisibility()).isEqualTo(Repository.Visibility.PRIVATE);
            assertThat(row.isPrivate()).isTrue();
        });
    }

    @Test
    void shouldLeaveANameReplacementIntactWhenAnOldRepositoryEventArrives() {
        Repository replacement = repository(ensureGitHubProvider(), OLD_ID + 1);
        deliver(event("archived", OLD_ID));
        deliver(event("privatized", OLD_ID));
        deliver(event("deleted", OLD_ID));
        assertThat(repositories.findById(replacement.getId()).orElseThrow()).satisfies(row -> {
            assertThat(row.getNameWithOwner()).isEqualTo(NAME);
            assertThat(row.isArchived()).isFalse();
            assertThat(row.getVisibility()).isEqualTo(Repository.Visibility.PUBLIC);
        });
        deliver(event("archived", null));
        assertThat(repositories.findById(replacement.getId()).orElseThrow().isArchived())
                .isTrue();
    }

    @Test
    void shouldDeleteTheRepositoryWhenTheInstallationIsNotInThePayload() {
        Repository github = repository(ensureGitHubProvider(), OLD_ID);
        deliver(event("deleted", OLD_ID));
        assertThat(repositories.findById(github.getId())).isEmpty();
    }

    @Test
    void shouldNarrowEveryWorkspacesMonitorWhenTheRepositoryTurnsPrivate() {
        repository(ensureGitHubProvider(), OLD_ID);
        long first = publicMonitor("privatized-first");
        long second = publicMonitor("privatized-second");
        assertThat(List.of(proof(first), proof(second))).containsOnly("WORKSPACE PROVEN PUBLIC_ON_PROVIDER");
        deliver(event("privatized", OLD_ID));

        assertThat(List.of(proof(first), proof(second)))
                .as("GitHub's event narrows every workspace that monitors the repository before its next sync")
                .containsOnly("UNPROVEN PENDING AWAITING_READERS");
        assertThat(List.of(contextChanges(first), contextChanges(second)))
                .as("The running answers of both workspaces end")
                .containsOnly(1);
        deliver(event("privatized", OLD_ID));

        assertThat(List.of(contextChanges(first), contextChanges(second)))
                .as("A repository that was already private ends no more answers")
                .containsOnly(1);
    }

    @Test
    void shouldEndRunningAnswersWhenAPublicCheckNoLongerFindsTheRepository() {
        Repository stored = repository(ensureGitHubProvider(), OLD_ID);
        long monitor = publicMonitor("no-longer-found");
        assertThat(contextChanges(monitor)).isZero();

        transactions.executeWithoutResult(status -> observations.restrictPublicAccess(
                Objects.requireNonNull(ensureGitHubProvider().getId()), stored.getId(), observations.databaseTime()));

        assertThat(contextChanges(monitor)).isEqualTo(1);
    }

    private int contextChanges(long monitorId) {
        return contextChangesIn(monitorScope(monitorId));
    }

    private int contextChangesIn(long workspaceId) {
        return events.of(AgentContextChangedEvent.class, AgentContextChangedEvent::workspaceId, workspaceId)
                .size();
    }

    /**
     * One workspace's sync stores the repository as private. Whether a repository is public is a fact about the
     * repository, so the same write narrows every workspace's monitor, and a monitor that waits for another reason keeps
     * it.
     */
    @Test
    void shouldNarrowEveryWorkspacesMonitorWhenTheStoredRepositoryIsNoLongerPublic() {
        Repository stored = repository(ensureGitHubProvider(), OLD_ID);
        long reader = publicMonitor("stored-private-reader");
        long other = publicMonitor("stored-private-other");
        long unavailable = publicMonitor("stored-private-unavailable");
        var lostMonitor = monitors.findById(unavailable).orElseThrow();
        syncTargets.recordRepositoryLoss(syncTargets.beginReadersProof(
                lostMonitor.getWorkspaceId(),
                unavailable,
                OLD_ID,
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
    void shouldNarrowEveryWorkspacesMonitorWhenTheStoredRepositoryGoes() {
        Repository stored = repository(ensureGitHubProvider(), OLD_ID);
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
        Repository stored = repository(ensureGitHubProvider(), OLD_ID);
        transactions.executeWithoutResult(status -> {
            Repository row = repositories.findById(stored.getId()).orElseThrow();
            row.setPrivate(true);
            repositories.saveAndFlush(row);
        });
        long monitor = publicMonitor("half-public");
        var readOfThePublicRepository = syncTargets.beginReadersProof(
                monitorScope(monitor),
                monitor,
                OLD_ID,
                Objects.requireNonNull(ensureGitHubProvider().getId()));

        deliver(event("privatized", OLD_ID));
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
        repository(ensureGitHubProvider(), OLD_ID);
        long first = publicMonitor("deleted-first");
        long second = publicMonitor("deleted-second");

        deliver(deletedFor(1L));

        assertThat(List.of(proof(first), proof(second))).containsOnly("UNPROVEN PENDING AWAITING_READERS");
    }

    /** Another workspace's removal of the repository holds the removal lock and still has to delete the row. */
    @Test
    void shouldNotHoldTheRepositoryRowWhileADeletedEventWaitsForAnotherRemoval() throws Exception {
        long stored = Objects.requireNonNull(
                repository(ensureGitHubProvider(), OLD_ID).getId());
        long installation = randomInstallation();
        var monitor = monitors.findById(publicMonitor("deleted-waiting", installation, NAME))
                .orElseThrow();

        try (var executor = Executors.newSingleThreadExecutor()) {
            var removal = HeldTransaction.holdIn(
                    transactions, jdbc, () -> unusedRepositories.lockForRemoval(List.of(stored)));
            var delivery = CompletableFuture.runAsync(
                    OrganizationJobs.capture(() -> TestEventAttempt.handleIn(
                            monitor.getWorkspaceId(),
                            monitor.getConnectionId(),
                            handler,
                            deletedFor(installation),
                            new TestEventAttempt(observations.databaseTime(), transactions, false))),
                    executor);
            removal.commitAfter(delivery, () -> {
                assertThat(delivery).isNotDone();
                assertThat(fixtureRows.queryForObject(
                                "SELECT id FROM github.repository WHERE id = ? FOR UPDATE NOWAIT", Long.class, stored))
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
            Repository stored = repository(ensureGitHubProvider(), OLD_ID);
            storeAsPrivate(stored);
        }
        long monitor = publicMonitor("privatized-" + mirror.replace(' ', '-'));
        var earlierRead = syncTargets.beginReadersProof(
                monitorScope(monitor),
                monitor,
                OLD_ID,
                Objects.requireNonNull(ensureGitHubProvider().getId()));

        deliver(event("privatized", OLD_ID));
        confirm(observations, earlierRead, true);

        assertThat(proof(monitor)).isEqualTo("UNPROVEN PENDING AWAITING_READERS");
    }

    /** A sync stores a private repository as private again: that is an answer too, whatever the row held before. */
    @Test
    void shouldRefuseAnEarlierPublicAnswerWhenASyncStoresThePrivateRepositoryAgain() {
        Repository stored = repository(ensureGitHubProvider(), OLD_ID);
        long monitor = publicMonitor("private-again");
        storeAsPrivate(stored);
        var earlierRead = syncTargets.beginReadersProof(
                monitorScope(monitor),
                monitor,
                OLD_ID,
                Objects.requireNonNull(ensureGitHubProvider().getId()));

        var privateRead = syncTargets.beginReadersProof(
                monitorScope(monitor),
                monitor,
                OLD_ID,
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

    /** A monitor of {@link #OLD_ID} in a new GitHub workspace, which GitHub last showed public. */
    private long publicMonitor(String slug) {
        return publicMonitor(slug, randomInstallation(), slug + "/" + NAME);
    }

    private long publicMonitor(String slug, long installation, String nameWithOwner) {
        Workspace workspace = WorkspaceTestFixtures.persistInstallationWorkspace(
                workspaces, connections, WorkspaceTestFixtures.installationWorkspace(installation, slug), installation);
        long id = Objects.requireNonNull(monitors.saveAndFlush(connectedRepository(workspace, nameWithOwner, OLD_ID))
                .getId());
        confirm(
                observations,
                syncTargets.beginReadersProof(
                        workspace.getId(),
                        id,
                        OLD_ID,
                        Objects.requireNonNull(ensureGitHubProvider().getId())),
                true);
        return id;
    }

    private static long randomInstallation() {
        return ThreadLocalRandom.current().nextLong(1_000_000L, Long.MAX_VALUE / 2);
    }

    private long monitorScope(long monitorId) {
        return monitors.findById(monitorId).orElseThrow().getWorkspaceId();
    }

    private String proof(long monitorId) {
        return Objects.requireNonNull(fixtureRows.queryForObject(
                "SELECT visibility_class || ' ' || proof_state || ' ' || proof_reason FROM github.repository_proof"
                        + " WHERE monitor_id = ?",
                String.class,
                monitorId));
    }

    private Repository repository(IdentityProvider provider, long nativeId) {
        Repository repository = new Repository();
        repository.setServerId(Objects.requireNonNull(provider.getId()));
        repository.setNativeId(nativeId);
        repository.setName("shared-repo");
        repository.setNameWithOwner(NAME);
        repository.setHtmlUrl(provider.getServerUrl() + "/" + NAME);
        repository.setVisibility(Repository.Visibility.PUBLIC);
        return repositories.saveAndFlush(repository);
    }

    private static GitHubRepositoryEventDTO event(String action, @Nullable Long nativeId) {
        return new GitHubRepositoryEventDTO(
                action,
                new GitHubRepositoryRefDTO(nativeId, "R_fixture", "shared-repo", NAME, false, null, "main"),
                null,
                null,
                null);
    }

    private static GitHubRepositoryEventDTO deletedFor(long installation) {
        return new GitHubRepositoryEventDTO(
                "deleted",
                new GitHubRepositoryRefDTO(OLD_ID, "R_fixture", "shared-repo", NAME, false, null, "main"),
                null,
                null,
                new GitHubRepositoryEventDTO.InstallationRef(installation, "I_fixture"));
    }

    private void deliver(GitHubRepositoryEventDTO event) {
        handle(handler, event, observations.databaseTime());
    }
}
