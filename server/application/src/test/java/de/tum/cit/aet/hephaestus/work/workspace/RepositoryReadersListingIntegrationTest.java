package de.tum.cit.aet.hephaestus.work.workspace;

import static de.tum.cit.aet.hephaestus.testconfig.RepositoryObservationTestFixtures.confirm;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.PersonDataBundles;
import de.tum.cit.aet.hephaestus.accounts.privacy.PersonRemovals;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLifecycle;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLifecycle.Cause;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProblemRecorder;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProblemType;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionStrategies;
import de.tum.cit.aet.hephaestus.testconfig.HeapOrder;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import de.tum.cit.aet.hephaestus.testconfig.MeetingTransactions;
import de.tum.cit.aet.hephaestus.testconfig.MeetingTransactions.Tx;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryObservationStore;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryObservationStore.Observation;
import de.tum.cit.aet.hephaestus.work.scm.privacy.ScmPersonDataCatalog;
import de.tum.cit.aet.hephaestus.work.spi.PublicRepositoryVisibility;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryMonitorCommands;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadersProvider.ReaderListing;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadersProvider.ReadersRead;
import de.tum.cit.aet.hephaestus.work.spi.RepositorySyncScope;
import de.tum.cit.aet.hephaestus.work.workspace.adapter.RepositorySyncTargets;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.spi.ProofReason;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * A complete listing proves a private repository's readers for one monitor. A listing that overlapped another answer
 * does not apply, and GitHub's removal of a person, recorded through any write of the membership mirror, removes the
 * person's rows in the same transaction and ends every listing that began before it.
 */
class RepositoryReadersListingIntegrationTest extends AbstractWorkspaceIntegrationTest {

    @Autowired
    private RepositoryToMonitorRepository monitors;

    @Autowired
    private RepositoryMonitorCommands commands;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private ConnectionProblemRecorder recorder;

    @Autowired
    private ConnectionLifecycle lifecycle;

    @Autowired
    private ConnectionStrategies strategies;

    @Autowired
    private ResourceReaderRepository resourceReaders;

    @Autowired
    private RepositorySyncTargets provider;

    @Autowired
    private RepositorySyncScope syncScope;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private ScmPersonDataCatalog catalog;

    @Autowired
    private PersonRemovals removals;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private RepositoryObservationStore observations;

    @Autowired
    private MeetingTransactions meetings;

    /** Each test reads its own repository, so a narrowing trigger in one test never touches another's monitors. */
    private long repositoryNativeId;

    private long repositoryId;

    private long gitHub;

    @BeforeEach
    void ownRepository() {
        gitHub = Objects.requireNonNull(ensureGitHubProvider().getId());
        repositoryNativeId = ThreadLocalRandom.current().nextLong(100_000_000L, 1_000_000_000L);
        repositoryId = Objects.requireNonNull(
                jdbc.queryForObject("""
                INSERT INTO repository(native_id,provider_id,name,name_with_owner,is_private,is_archived,is_disabled,
                    html_url,pushed_at,visibility)
                VALUES (?,?,'repo',?,true,false,false,'https://example.com/repo',now(),'PRIVATE') RETURNING id
                """, Long.class, repositoryNativeId, gitHub, "course/" + repositoryNativeId));
    }

    private RepositoryToMonitor monitor(String slug) {
        long installation = ThreadLocalRandom.current().nextLong(1_000_000L, Long.MAX_VALUE / 2);
        Workspace workspace = WorkspaceTestFixtures.persistInstallationWorkspace(
                workspaces,
                connections,
                WorkspaceTestFixtures.installationWorkspace(installation, slug + "-" + repositoryNativeId),
                installation);
        return monitors.saveAndFlush(
                WorkspaceTestFixtures.repositoryMonitor(workspace, "course/" + repositoryNativeId, repositoryNativeId));
    }

    private static long scope(RepositoryToMonitor monitor) {
        return monitor.getWorkspaceId();
    }

    /** A read begun now with the workspace's credential, as the GitHub sync begins one before it lists the readers. */
    private ReadersRead read(RepositoryToMonitor monitor) {
        return provider.beginReadersProof(scope(monitor), monitor.getId(), monitor.getNativeId(), gitHub);
    }

    private String proof(RepositoryToMonitor monitor) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT visibility_class || ' ' || proof_state || ' ' || proof_reason FROM repository_proof"
                        + " WHERE monitor_id = ?",
                String.class,
                monitor.getId()));
    }

    private List<Long> readers(RepositoryToMonitor monitor) {
        return PostgreSQLTestContainer.ownerJdbc()
                .queryForList(
                        "SELECT reader_native_id FROM resource_reader WHERE repository_to_monitor_id = ? ORDER BY 1",
                        Long.class,
                        monitor.getId())
                .stream()
                .map(Objects::requireNonNull)
                .toList();
    }

    private ReadersRead listed(RepositoryToMonitor monitor, Long... readers) {
        ReadersRead read = read(monitor);
        provider.recordRepositoryReaders(read, new ReaderListing.Listed(Set.of(readers)));
        return read;
    }

    /** A GitHub user in the mirror, with GitHub's native id {@code nativeId}; returns the mirror row's id. */
    private long user(long nativeId) {
        return Objects.requireNonNull(
                jdbc.queryForObject("""
                INSERT INTO "user"(id,provider_id,native_id,login,type,avatar_url,html_url)
                VALUES (?,?,?,?,'USER','','') RETURNING id
                """, Long.class, mirrorId(), gitHub, nativeId, "reader-" + nativeId));
    }

    /** Far above any id a sequence hands out in a test run, so a mirror row never takes another test's next id. */
    private static long mirrorId() {
        return ThreadLocalRandom.current().nextLong(1_000_000_000_000L, 9_000_000_000_000L);
    }

    private long readerNativeId() {
        return ThreadLocalRandom.current().nextLong(1_000_000L, 2_000_000_000L);
    }

    @Test
    void shouldRestoreTheCallersWorkspaceAfterEachReaderWrite() {
        var caller = monitor("bound-workspace");
        var target = monitor("reader-workspace");
        long workspace = scope(caller);
        long reader = readerNativeId();
        transactions.executeWithoutResult(status -> {
            new OwnerScope(jdbc).ofWorkspaceJob(workspace);
            listed(target, reader);
            assertThat(jdbc.queryForObject("SELECT public.current_owner_workspace()", Long.class))
                    .isEqualTo(workspace);
            syncScope.recordReaderRemoved(gitHub, reader, List.of(repositoryNativeId));
            assertThat(jdbc.queryForObject("SELECT public.current_owner_workspace()", Long.class))
                    .isEqualTo(workspace);
            provider.recordRepositoryLoss(read(target));
            assertThat(jdbc.queryForObject("SELECT public.current_owner_workspace()", Long.class))
                    .isEqualTo(workspace);
        });
    }

    @Test
    void shouldProveThePrivateRepositorysReadersFromACompleteListing() {
        var monitor = monitor("listed");

        ReadersRead read = listed(monitor, 11L, 12L);

        assertThat(proof(monitor)).isEqualTo("RESTRICTED PROVEN READERS_LISTED");
        assertThat(readers(monitor)).containsExactly(11L, 12L);
        assertThat(monitors.findById(monitor.getId()).orElseThrow().getReaders().getReadersSyncedAt())
                .as("the listing counts from the time it began, not from the time it ended")
                .isEqualTo(read.requestedAt());
    }

    @Test
    void shouldReplaceTheReadersWithTheNextCompleteListing() {
        var monitor = monitor("relisted");
        listed(monitor, 11L, 12L);

        listed(monitor, 12L, 13L);

        assertThat(readers(monitor)).containsExactly(12L, 13L);
    }

    /** Two listings overlap; the one that began first answers last and names a reader the later one did not. */
    @Test
    void shouldDiscardAListingThatOverlappedAnAppliedAnswer() {
        var monitor = monitor("overlap");
        ReadersRead slow = read(monitor);
        listed(monitor, 11L);

        provider.recordRepositoryReaders(slow, new ReaderListing.Listed(Set.of(11L, 12L)));

        assertThat(readers(monitor)).containsExactly(11L);
    }

    @Test
    void shouldStopTrustingTheReadersWhenAListingStopsButShowWhichProofWaits() {
        var monitor = monitor("stopped");
        listed(monitor, 11L);

        provider.recordRepositoryReaders(read(monitor), new ReaderListing.Stopped(ProofReason.RATE_LIMITED));

        assertThat(proof(monitor)).isEqualTo("RESTRICTED PENDING RATE_LIMITED");
        assertThat(readers(monitor))
                .as("no reader is kept that no current listing names")
                .isEmpty();
        assertThat(provider.readersListingDue(scope(monitor), monitor.getId(), Instant.now(), Duration.ofHours(1)))
                .as("a pending proof asks for a listing at once")
                .isTrue();
    }

    @Test
    void shouldDropTheReadersOfARepositoryWhoseReadersCannotBeListed() {
        var monitor = monitor("internal");
        listed(monitor, 11L);

        provider.recordRepositoryReaders(read(monitor), new ReaderListing.NotListable());

        assertThat(proof(monitor)).isEqualTo("UNPROVEN FAILED READERS_NOT_LISTABLE");
        assertThat(readers(monitor)).isEmpty();
    }

    /** A monitor holds readers only while a listing proves them: a public proof or a loss of access drops them. */
    @Test
    void shouldDropTheReadersWhenAnotherAnswerEndsTheListingsProof() {
        var turnedPublic = monitor("turned-public");
        var lostAccess = monitor("lost-access");
        listed(turnedPublic, 11L);
        listed(lostAccess, 11L);

        confirm(observations, read(turnedPublic), true);
        provider.recordRepositoryLoss(read(lostAccess));

        assertThat(proof(turnedPublic)).isEqualTo("WORKSPACE PROVEN PUBLIC_ON_PROVIDER");
        assertThat(readers(turnedPublic)).isEmpty();
        assertThat(proof(lostAccess)).isEqualTo("UNPROVEN FAILED RESOURCE_UNAVAILABLE");
        assertThat(readers(lostAccess)).isEmpty();
    }

    @Test
    void shouldKeepTheListingWhenTheMetadataReadShowsTheRepositoryPrivateAgain() {
        var monitor = monitor("metadata-again");
        Instant listedAt = listed(monitor, 11L).requestedAt();

        confirm(observations, read(monitor), false);

        assertThat(proof(monitor)).isEqualTo("RESTRICTED PROVEN READERS_LISTED");
        assertThat(readers(monitor)).containsExactly(11L);
        assertThat(provider.readersListingDue(scope(monitor), monitor.getId(), listedAt, Duration.ofHours(1)))
                .as("a fresh listing is not due again")
                .isFalse();
        assertThat(provider.readersListingDue(
                        scope(monitor), monitor.getId(), listedAt.plus(Duration.ofHours(2)), Duration.ofHours(1)))
                .as("an old listing is renewed")
                .isTrue();
    }

    /**
     * A listing of workspace A reads a page that names X, then X loses access, and workspace B's complete listing
     * removes X from the shared mirror. A's listing must not restore X, and B's proof must not keep X.
     */
    @Test
    void shouldNotLetAListingThatBeganBeforeARemovalRestoreTheRemovedReader() {
        var first = monitor("before-removal");
        var second = monitor("other-workspace");
        long removed = readerNativeId();
        long stays = readerNativeId();
        long removedUser = user(removed);
        listed(second, removed, stays);
        jdbc.update(
                "INSERT INTO repository_collaborator(repository_id,user_id,permission) VALUES (?,?,'READ')",
                repositoryId,
                removedUser);
        ReadersRead slow = read(first);

        jdbc.update(
                "DELETE FROM repository_collaborator WHERE repository_id = ? AND user_id = ?",
                repositoryId,
                removedUser);
        provider.recordRepositoryReaders(slow, new ReaderListing.Listed(Set.of(removed, stays)));

        assertThat(readers(first)).as("the slow listing does not apply").isEmpty();
        assertThat(proof(first)).isEqualTo("UNPROVEN PENDING AWAITING_READERS");
        assertThat(readers(second)).containsExactly(stays);
        assertThat(proof(second))
                .as("a removal narrows the reader set and keeps the proof of the others")
                .isEqualTo("RESTRICTED PROVEN READERS_LISTED");
    }

    @Test
    void shouldForgetTheTeamsMembersWhenTheTeamLosesTheRepository() {
        var monitor = monitor("team-access");
        long member = readerNativeId();
        long collaborator = readerNativeId();
        long memberUser = user(member);
        long team = team();
        jdbc.update("INSERT INTO team_membership(team_id,user_id) VALUES (?,?)", team, memberUser);
        jdbc.update(
                "INSERT INTO team_repository_permission(team_id,repository_id,permission) VALUES (?,?,'READ')",
                team,
                repositoryId);
        listed(monitor, member, collaborator);

        jdbc.update("DELETE FROM team_repository_permission WHERE team_id = ?", team);

        assertThat(readers(monitor)).containsExactly(collaborator);
    }

    @Test
    void shouldForgetAPersonWhoLeftATeamThatReadsTheRepository() {
        var monitor = monitor("team-member");
        long member = readerNativeId();
        long memberUser = user(member);
        long team = team();
        jdbc.update("INSERT INTO team_membership(team_id,user_id) VALUES (?,?)", team, memberUser);
        jdbc.update(
                "INSERT INTO team_repository_permission(team_id,repository_id,permission) VALUES (?,?,'READ')",
                team,
                repositoryId);
        listed(monitor, member);

        jdbc.update("DELETE FROM team_membership WHERE team_id = ? AND user_id = ?", team, memberUser);

        assertThat(readers(monitor)).isEmpty();
    }

    @Test
    void shouldForgetAPersonWhoLeftTheOrganizationThatOwnsTheRepository() {
        var monitor = monitor("org-member");
        long member = readerNativeId();
        long memberUser = user(member);
        long organization = organizationOwningTheRepository();
        jdbc.update(
                "INSERT INTO organization_membership(organization_id,user_id,role) VALUES (?,?,'MEMBER')",
                organization,
                memberUser);
        listed(monitor, member);

        jdbc.update(
                "DELETE FROM organization_membership WHERE organization_id = ? AND user_id = ?",
                organization,
                memberUser);

        assertThat(readers(monitor)).isEmpty();
    }

    @Test
    void shouldDropEveryMonitorsReadersWhenTheRepositoryIsDeleted() {
        var monitor = monitor("deleted");
        listed(monitor, 11L);

        jdbc.update("DELETE FROM repository WHERE id = ?", repositoryId);

        assertThat(proof(monitor)).isEqualTo("UNPROVEN PENDING AWAITING_READERS");
        assertThat(readers(monitor)).isEmpty();
    }

    @Test
    void shouldDeleteTheReadersWithTheirMonitor() {
        var monitor = monitor("unmonitored");
        listed(monitor, 11L);

        monitors.deleteById(monitor.getId());

        assertThat(readers(monitor)).isEmpty();
    }

    /**
     * Two real transactions: another replica holds the monitor's row lock while it applies a narrowing answer. The
     * listing waits for that lock, then sees the committed generation and does not apply.
     */
    @Test
    void shouldWaitForAnotherReplicasAnswerBeforeApplyingAListing() throws Exception {
        var monitor = monitor("contended");
        ReadersRead listingRead = read(monitor);
        var holderPid = new CompletableFuture<Integer>();
        var release = new CountDownLatch(1);
        var otherReplica = CompletableFuture.runAsync(() -> transactions.executeWithoutResult(status -> {
            jdbc.queryForObject(
                    "SELECT id FROM repository_to_monitor WHERE id = ? FOR UPDATE", Long.class, monitor.getId());
            jdbc.update(
                    "UPDATE repository_to_monitor SET proof_generation = proof_generation + 1 WHERE id = ?",
                    monitor.getId());
            holderPid.complete(jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class));
            awaitLatch(release);
        }));
        CompletableFuture<Void> listing;
        try {
            int holder = holderPid.get(30, TimeUnit.SECONDS);
            listing = CompletableFuture.runAsync(
                    () -> provider.recordRepositoryReaders(listingRead, new ReaderListing.Listed(Set.of(11L))));
            await().atMost(Duration.ofSeconds(30))
                    .untilAsserted(() -> assertThat(jdbc.queryForObject(
                                    "SELECT count(*) FROM pg_stat_activity WHERE ? = ANY(pg_blocking_pids(pid))",
                                    Long.class,
                                    holder))
                            .as("the listing waits for the other replica's row lock")
                            .isEqualTo(1L));
        } finally {
            release.countDown();
        }
        otherReplica.get(30, TimeUnit.SECONDS);
        listing.get(30, TimeUnit.SECONDS);

        assertThat(proof(monitor)).isEqualTo("UNPROVEN PENDING AWAITING_READERS");
        assertThat(readers(monitor)).isEmpty();
    }

    // --- The person-data fence and erasure ---

    private PersonDataContributor readerStore() {
        return catalog.contributors().stream()
                .filter(contributor -> contributor.store().equals("resource_reader"))
                .findFirst()
                .orElseThrow();
    }

    private static PersonScope person(long providerId, long nativeId) {
        return new PersonScope(null, List.of(new PersonIdentity(providerId, Long.toString(nativeId), null)), List.of());
    }

    /** The same number on another provider names someone else: it neither exports nor erases this reader. */
    @Test
    void shouldSelectAReaderOnlyForTheProviderThatListedIt() {
        var monitor = monitor("provider-bound");
        long reader = readerNativeId();
        listed(monitor, reader);
        long gitLab = gitLab();

        var otherProvider = readerStore().select(person(gitLab, reader));
        long erasedElsewhere = readerStore().erase(otherProvider, person(gitLab, reader));
        var sameProvider = readerStore().select(person(gitHub, reader));

        assertThat(otherProvider.rows()).isEmpty();
        assertThat(erasedElsewhere).isZero();
        assertThat(readers(monitor)).containsExactly(reader);
        assertThat(sameProvider.rows()).hasSize(1);
        assertThat(PersonDataBundles.records(readerStore(), sameProvider, person(gitHub, reader)))
                .hasSize(1);
        assertThat(PersonDataBundles.records(readerStore(), sameProvider, person(gitLab, reader)))
                .isEmpty();
        assertThat(jdbc.queryForList("SELECT id FROM resource_reader WHERE reader_native_id = ?", Long.class, reader))
                .isEmpty();
    }

    @Test
    void shouldExportOnlyFrozenKeysButEraseCurrentMatchesAcrossWorkspaces() {
        var first = monitor("first-reader");
        var second = monitor("second-reader");
        long reader = readerNativeId();
        var scope = person(gitHub, reader);
        listed(first, reader);
        var selection = readerStore().select(scope);
        listed(second, reader);

        var exported = PersonDataBundles.records(readerStore(), selection, scope);
        assertThat(exported).hasSize(1);
        assertThat(exported.getFirst().path("workspace_id").asLong()).isEqualTo(scope(first));
        assertThat(readerStore().erase(selection, scope)).isEqualTo(2);
        assertThat(readers(first)).isEmpty();
        assertThat(readers(second)).isEmpty();
    }

    /** An erased person is never stored again, also when a later complete listing names them. */
    @Test
    void shouldNotStoreAReaderWhomErasureRemoved() {
        var monitor = monitor("erased-reader");
        long erased = readerNativeId();
        long stays = readerNativeId();
        jdbc.update(
                "INSERT INTO identity_restriction(id,provider_id,provider_user_key,provider_team_id,kind)"
                        + " VALUES (?,?,?,'','ERASED')",
                UUID.randomUUID(),
                gitHub,
                Long.toString(erased));

        listed(monitor, erased, stays);

        assertThat(readers(monitor)).containsExactly(stays);
    }

    /**
     * Erasure froze the person's rows; a listing that names the person again before erasure deletes them keeps the
     * rows' natural key, so erasure still deletes them.
     */
    @Test
    void shouldEraseAReaderThatAListingNamedAgainAfterTheSelection() {
        var monitor = monitor("erasure-relisted");
        long reader = readerNativeId();
        listed(monitor, reader);
        var selection = readerStore().select(person(gitHub, reader));

        listed(monitor, reader);
        readerStore().erase(selection, person(gitHub, reader));

        assertThat(readers(monitor)).isEmpty();
    }

    /** A listing waits for an erasure that holds the person's fence, and then honours what erasure decided. */
    @Test
    void shouldWaitForAnErasureThatHoldsTheReadersFence() throws Exception {
        var monitor = monitor("erasure-fence");
        long reader = readerNativeId();
        ReadersRead listingRead = read(monitor);
        var holderPid = new CompletableFuture<Integer>();
        var release = new CountDownLatch(1);
        var erasure = CompletableFuture.runAsync(() -> transactions.executeWithoutResult(status -> {
            removals.holdForErasure(List.of(new PersonIdentity(gitHub, Long.toString(reader), null)));
            jdbc.update(
                    "INSERT INTO identity_restriction(id,provider_id,provider_user_key,provider_team_id,kind)"
                            + " VALUES (?,?,?,'','ERASED')",
                    UUID.randomUUID(),
                    gitHub,
                    Long.toString(reader));
            holderPid.complete(jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class));
            awaitLatch(release);
        }));
        CompletableFuture<Void> listing;
        try {
            int holder = holderPid.get(30, TimeUnit.SECONDS);
            listing = CompletableFuture.runAsync(
                    () -> provider.recordRepositoryReaders(listingRead, new ReaderListing.Listed(Set.of(reader))));
            awaitBlockedBy(holder, "the listing waits for the erasure's fence");
        } finally {
            release.countDown();
        }
        erasure.get(30, TimeUnit.SECONDS);
        listing.get(30, TimeUnit.SECONDS);

        assertThat(readers(monitor)).as("the erased person is not stored").isEmpty();
        assertThat(proof(monitor)).isEqualTo("RESTRICTED PROVEN READERS_LISTED");
    }

    // --- Removals that the mirror holds no row for ---

    /** A removal webhook for a person whom the mirror does not know yet still ends a listing that began earlier. */
    @Test
    void shouldNotLetAListingRestoreAReaderRemovedWithoutAMirrorRow() {
        var monitor = monitor("removed-unmirrored");
        long removed = readerNativeId();
        long stays = readerNativeId();
        ReadersRead slow = read(monitor);

        syncScope.recordReaderRemoved(gitHub, removed, List.of(repositoryNativeId));
        provider.recordRepositoryReaders(slow, new ReaderListing.Listed(Set.of(removed, stays)));

        assertThat(readers(monitor)).isEmpty();
        assertThat(proof(monitor)).isEqualTo("UNPROVEN PENDING AWAITING_READERS");
    }

    /** The listing holds the monitor with its readers not committed; the removal waits and then deletes the person. */
    @Test
    void shouldRemoveAReaderWhoseRemovalArrivedWhileTheListingHeldTheMonitor() throws Exception {
        var monitor = monitor("removed-during-listing");
        long removed = readerNativeId();
        long stays = readerNativeId();
        ReadersRead listingRead = read(monitor);
        var holderPid = new CompletableFuture<Integer>();
        var release = new CountDownLatch(1);
        var listing = CompletableFuture.runAsync(() -> transactions.executeWithoutResult(status -> {
            provider.recordRepositoryReaders(listingRead, new ReaderListing.Listed(Set.of(removed, stays)));
            holderPid.complete(jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class));
            awaitLatch(release);
        }));
        CompletableFuture<Void> removal;
        try {
            int holder = holderPid.get(30, TimeUnit.SECONDS);
            removal = CompletableFuture.runAsync(
                    () -> syncScope.recordReaderRemoved(gitHub, removed, List.of(repositoryNativeId)));
            awaitBlockedBy(holder, "the removal waits for the listing's monitor lock");
        } finally {
            release.countDown();
        }
        listing.get(30, TimeUnit.SECONDS);
        removal.get(30, TimeUnit.SECONDS);

        assertThat(readers(monitor)).containsExactly(stays);
    }

    /**
     * The first listing holds the monitor with its readers not committed while the repository is deleted. The deletion
     * waits for the monitor, then deletes the readers that the listing committed.
     */
    @Test
    void shouldDropTheReadersOfAListingThatHeldTheMonitorWhileTheRepositoryWasDeleted() throws Exception {
        var monitor = monitor("deleted-during-listing");
        long reader = readerNativeId();
        ReadersRead listingRead = read(monitor);
        var holderPid = new CompletableFuture<Integer>();
        var release = new CountDownLatch(1);
        var listing = CompletableFuture.runAsync(() -> transactions.executeWithoutResult(status -> {
            provider.recordRepositoryReaders(listingRead, new ReaderListing.Listed(Set.of(reader)));
            holderPid.complete(jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class));
            awaitLatch(release);
        }));
        CompletableFuture<Void> deletion;
        try {
            int holder = holderPid.get(30, TimeUnit.SECONDS);
            deletion =
                    CompletableFuture.runAsync(() -> jdbc.update("DELETE FROM repository WHERE id = ?", repositoryId));
            awaitBlockedBy(holder, "the deletion waits for the listing's monitor lock");
        } finally {
            release.countDown();
        }
        listing.get(30, TimeUnit.SECONDS);
        deletion.get(30, TimeUnit.SECONDS);

        assertThat(readers(monitor)).isEmpty();
        assertThat(proof(monitor)).isEqualTo("UNPROVEN PENDING AWAITING_READERS");
    }

    /** A GitLab project with GitHub's repository number is another repository: its changes leave this proof alone. */
    @Test
    void shouldLeaveAGitHubMonitorAloneWhenAGitLabProjectWithItsNumberChanges() {
        var monitor = monitor("gitlab-namesake");
        long reader = readerNativeId();
        listed(monitor, reader);
        long generation = generation(monitor);
        long gitLab = gitLab();
        long project = Objects.requireNonNull(
                jdbc.queryForObject("""
                INSERT INTO repository(native_id,provider_id,name,name_with_owner,is_private,is_archived,is_disabled,
                    html_url,pushed_at,visibility)
                VALUES (?,?,'project',?,true,false,false,'https://example.com/project',now(),'PRIVATE') RETURNING id
                """, Long.class, repositoryNativeId, gitLab, "lab/" + repositoryNativeId));
        long namesake = Objects.requireNonNull(
                jdbc.queryForObject("""
                INSERT INTO "user"(id,provider_id,native_id,login,type,avatar_url,html_url)
                VALUES (?,?,?,?,'USER','','') RETURNING id
                """, Long.class, mirrorId(), gitLab, reader, "lab-reader-" + reader));
        jdbc.update(
                "INSERT INTO repository_collaborator(repository_id,user_id,permission) VALUES (?,?,'READ')",
                project,
                namesake);

        jdbc.update("UPDATE repository SET name = 'project-renamed' WHERE id = ?", project);
        // What a GitLab answer that shows the project private writes for every monitor of the project.
        jdbc.queryForObject(
                "SELECT public.narrow_repository_monitors(?, ?)", Integer.class, gitLab, repositoryNativeId);
        jdbc.update("DELETE FROM repository_collaborator WHERE repository_id = ?", project);
        jdbc.update("DELETE FROM repository WHERE id = ?", project);

        assertThat(readers(monitor)).containsExactly(reader);
        assertThat(proof(monitor)).isEqualTo("RESTRICTED PROVEN READERS_LISTED");
        assertThat(generation(monitor))
                .as("no write of the GitLab project ends a listing of the GitHub repository")
                .isEqualTo(generation);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void onlyTheMatchingConnectionWaitsForTheAnswer(boolean listing) {
        var monitor = monitor("locked-source");
        var other = monitor("unrelated-source");
        var read = read(monitor);
        var met = meetings.meet(
                Tx.stopping(
                        () -> {
                            if (listing) {
                                provider.recordRepositoryReaders(read, new ReaderListing.Listed(Set.of(11L)));
                            } else {
                                confirm(observations, read, true);
                            }
                            return true;
                        },
                        listing ? "store_repository_readers" : "store_repository_observation"),
                Tx.running(() -> transactions.execute(status -> {
                    assertThat(jdbc.queryForList("""
                            SELECT id FROM connection WHERE id IN (?, ?) FOR UPDATE SKIP LOCKED
                            """, Long.class, monitor.getConnectionId(), other.getConnectionId()))
                            .containsExactly(other.getConnectionId());
                    assertThat(jdbc.queryForList(
                                    "SELECT id FROM identity_provider WHERE id = ? FOR NO KEY UPDATE NOWAIT",
                                    Long.class,
                                    gitHub))
                            .containsExactly(gitHub);
                    return jdbc.update(
                            "UPDATE connection SET state='DISCONNECTED' WHERE id=?", monitor.getConnectionId());
                })));
        assertThat(met.secondWaited()).isTrue();
    }

    @Test
    void onlyARegisteredProviderCanStartTheClockForAnUnconnectedWorkspace() {
        var monitor = monitor("no-active-source");
        long workspace = scope(monitor);
        jdbc.update("UPDATE connection SET state = 'DISCONNECTED' WHERE workspace_id = ?", workspace);

        var inactive = observations.capture(workspace, gitHub, monitor.getConnectionId(), null);
        assertThat(inactive.credential()).isNull();
        assertThat(inactive.requestedAt()).isAfter(Instant.EPOCH);
        var unknown = observations.capture(workspace, -1L, monitor.getConnectionId(), null);
        assertThat(unknown.credential()).isNull();
        assertThat(unknown.requestedAt()).isEqualTo(Instant.EPOCH);
    }

    /** Each change of the access that a proof was made with, and the change that gives the same access again. */
    enum AccessChange {
        CREDENTIAL("credentials_generation = credentials_generation + 1", "display_name = 'Same credential'"),
        END(
                "state = 'DISCONNECTED', lifecycle_generation = lifecycle_generation + 1",
                "state = 'ACTIVE', lifecycle_generation = lifecycle_generation + 1"),
        SERVER(
                "server_url = 'https://github.example.test', origin = 'https://github.example.test'",
                "server_url = 'https://github.com', origin = 'https://github.com'"),
        REFUSED_CREDENTIAL("problems = '{\"CREDENTIAL_REFUSED\":{\"revision\":1}}'", "problems = '{}'"),
        SUSPENSION("problems = '{\"PROVIDER_SUSPENDED\":{\"revision\":1}}'", "problems = '{}'");

        private final String change;
        private final String undo;

        AccessChange(String change, String undo) {
            this.change = change;
            this.undo = undo;
        }
    }

    @ParameterizedTest
    @EnumSource
    void shouldCheckTheConnectionAgainAfterWaitingForAChange(AccessChange access) {
        for (boolean listing : List.of(false, true)) {
            var monitor = monitor("waiting-" + (listing ? "listing" : "observation"));
            var read = read(monitor);
            String change = "UPDATE connection SET " + access.change + " WHERE workspace_id = ?";
            var met = meetings.meet(
                    Tx.stopping(() -> transactions.execute(status -> jdbc.update(change, scope(monitor))), change),
                    Tx.running(() -> {
                        if (listing) {
                            provider.recordRepositoryReaders(read, new ReaderListing.Listed(Set.of(11L)));
                        } else {
                            confirm(observations, read, true);
                        }
                        return true;
                    }));
            assertThat(met.secondWaited()).isTrue();
            assertThat(generation(monitor)).isEqualTo(read.generation());
            assertThat(readers(monitor)).isEmpty();
            assertThat(countsAsPublic(monitor)).isFalse();
        }
    }

    /**
     * The writes publish no event, so only the comparison with the current access protects here: the old proof and a read
     * that began before the change count neither after it nor after the access is back.
     */
    @ParameterizedTest
    @EnumSource
    void shouldNeverCountAProofOfAnEarlierAccessAgain(AccessChange access) {
        var open = monitor("earlier-public");
        confirm(observations, read(open), true);
        assertThat(countsAsPublic(open)).isTrue();
        var monitor = monitor("earlier-access");
        confirm(observations, read(monitor), true);
        listed(monitor, 11L);
        assertThat(monitorsListing(monitor, 11L)).containsExactly(monitor.getId());
        // No answer comes after this read, so only its access can refuse it.
        var earlier = read(monitor);

        for (String write : List.of(access.change, access.undo)) {
            jdbc.update(
                    "UPDATE connection SET " + write + " WHERE workspace_id IN (?, ?)", scope(monitor), scope(open));

            assertThat(countsAsPublic(open)).isFalse();
            assertThat(monitors.findWorkspaceIdsWithPublicProof(gitHub, repositoryNativeId))
                    .isEmpty();

            assertThat(proof(monitor)).startsWith("UNPROVEN ");
            assertThat(monitorsListing(monitor, 11L)).isEmpty();
            assertThat(provider.readersListingDue(scope(monitor), monitor.getId(), Instant.now(), Duration.ofHours(1)))
                    .isTrue();
            provider.recordRepositoryReaders(earlier, new ReaderListing.Listed(Set.of(11L)));
            confirm(observations, earlier, true);
            assertThat(proof(monitor)).startsWith("UNPROVEN ");
        }
        assertThat(proof(monitor)).isEqualTo("UNPROVEN PENDING AWAITING_READERS");

        listed(monitor, 12L);
        assertThat(proof(monitor)).isEqualTo("RESTRICTED PROVEN READERS_LISTED");
        assertThat(readers(monitor)).containsExactly(12L);
        assertThat(monitors.findWorkspaceIdsWithPublicProof(gitHub, repositoryNativeId))
                .as("the listing gives no new life to the public answer of the earlier access")
                .isEmpty();
    }

    /** The number of a new connection starts again, so the proof also names its connection. */
    @Test
    void shouldNotCountTheProofOfAConnectionThatAnotherOneToTheSameServerReplaced() {
        var monitor = monitor("replaced-connection");
        long workspace = scope(monitor);
        long first = Objects.requireNonNull(read(monitor).credential()).connectionId();
        listed(monitor, 11L);
        String another = """
                INSERT INTO connection (workspace_id, kind, credentials_associated_data, state, server_url, origin, config)
                SELECT workspace_id, kind, 'another-' || id, ?, server_url, origin, '{"mode":"GITHUB_PAT"}'
                FROM connection WHERE id = ? RETURNING id
                """;

        Long inactive = jdbc.queryForObject(another, Long.class, "DISCONNECTED", first);
        assertThat(monitorsListing(monitor, 11L)).containsExactly(monitor.getId());
        jdbc.update("DELETE FROM connection WHERE id = ?", inactive);
        assertThat(monitorsListing(monitor, 11L))
                .as("a connection that is not in use changes nothing")
                .containsExactly(monitor.getId());

        jdbc.update("UPDATE connection SET state = 'DISCONNECTED' WHERE id = ?", first);
        Long second = jdbc.queryForObject(another, Long.class, "ACTIVE", first);
        assertThat(jdbc.queryForList(
                        "SELECT repository_access_generation FROM connection WHERE workspace_id = ? ORDER BY id",
                        Long.class,
                        workspace))
                .containsExactly(1L, 1L);
        assertThat(read(monitor).credential()).isNull();
        var replacement = monitors.saveAndFlush(WorkspaceTestFixtures.repositoryMonitor(
                workspaces.findById(workspace).orElseThrow(), Objects.requireNonNull(second),
                monitor.getNameWithOwner(), monitor.getNativeId()));
        assertThat(Objects.requireNonNull(read(replacement).credential()).connectionId())
                .isEqualTo(second);
        assertThat(monitorsListing(replacement, 11L)).isEmpty();
        assertThat(proof(monitor)).isEqualTo("UNPROVEN PENDING AWAITING_READERS");
        assertThat(monitorsListing(monitor, 11L)).isEmpty();
    }

    @Test
    void shouldKeepTheReadersOfANewerListingWhenAnEarlierChangeIsSettledLate() {
        var monitor = monitor("late-settle");
        jdbc.update(
                "UPDATE connection SET credentials_generation = credentials_generation + 1 WHERE workspace_id = ?",
                scope(monitor));
        listed(monitor, 11L);

        transactions.executeWithoutResult(
                status -> assertThat(monitors.settleProofs(scope(monitor), monitor.getConnectionId()))
                        .isZero());

        assertThat(proof(monitor)).isEqualTo("RESTRICTED PROVEN READERS_LISTED");
        assertThat(readers(monitor)).containsExactly(11L);
    }

    /** Whether the workspace keeps the data of the tool or not, nobody needs the readers after the end. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldDeleteTheReadersWithTheEndOfTheConnection(boolean keepsData) {
        var monitor = monitor("ended");
        listed(monitor, 11L);
        var connection = connections.findByWorkspaceId(scope(monitor)).getFirst();

        if (keepsData) ConnectionFixtures.end(lifecycle, connection);
        else
            lifecycle.disconnect(
                    connection,
                    new Cause("DISCONNECT", "SYSTEM", null, null, null),
                    strategies.require(IntegrationKind.GITHUB));

        assertThat(readers(monitor)).isEmpty();
    }

    /** Both take the monitor and the conversation sandboxes of the workspace. */
    @Test
    void shouldEndTheConnectionWhileAnEventMakesThePublicRepositoryPrivate() {
        var monitor = monitor("ended-privatized");
        confirm(observations, read(monitor), true);
        assertThat(monitors.findWorkspaceIdsWithPublicProof(gitHub, repositoryNativeId))
                .containsExactly(scope(monitor));
        jdbc.update(
                "INSERT INTO agent_sandbox(id,workspace_id,subject_key,kind,claim_name,shutdown_at)"
                        + " VALUES (?,?,?,'CONVERSATION',?,now()+interval '1 hour')",
                UUID.randomUUID(),
                scope(monitor),
                "conversation-" + repositoryNativeId,
                "claim-" + repositoryNativeId);
        var event = RepositoryObservationStore.providerEvent(gitHub, repositoryNativeId, observations.databaseTime());
        var connection = connections.findByWorkspaceId(scope(monitor)).getFirst();

        var met = meetings.meet(
                Tx.stopping(
                        () -> observations.observe(event, Observation.privateRepository()),
                        "store_repository_observation"),
                Tx.running(() -> {
                    ConnectionFixtures.end(lifecycle, connection);
                    return true;
                }));

        assertThat(met.secondWaited()).isTrue();
        assertThat(monitors.findWorkspaceIdsWithPublicProof(gitHub, repositoryNativeId))
                .isEmpty();
        assertThat(jdbc.queryForObject(
                        "SELECT state FROM agent_sandbox WHERE claim_name = ?",
                        String.class,
                        "claim-" + repositoryNativeId))
                .isEqualTo("DELETING");
    }

    /** The age tells the operator how long a repository waits, so a repair of the connection does not hide it. */
    @Test
    void shouldKeepWhyAndSinceWhenARepositoryWaitsWhenTheCredentialChanges() {
        var monitor = monitor("waiting");
        provider.recordRepositoryReaders(read(monitor), new ReaderListing.Stopped(ProofReason.RATE_LIMITED));
        assertThat(proof(monitor)).isEqualTo("UNPROVEN PENDING RATE_LIMITED");
        Instant since = waitingSince(monitor);

        jdbc.update(
                "UPDATE connection SET credentials_generation = credentials_generation + 1 WHERE workspace_id = ?",
                scope(monitor));
        assertThat(waitingSince(monitor)).isEqualTo(since);
        transactions.executeWithoutResult(status -> monitors.settleProofs(scope(monitor), monitor.getConnectionId()));

        assertThat(proof(monitor)).isEqualTo("UNPROVEN PENDING RATE_LIMITED");
        assertThat(waitingSince(monitor)).isEqualTo(since);
    }

    private Instant waitingSince(RepositoryToMonitor monitor) {
        return Objects.requireNonNull(jdbc.queryForObject(
                        "SELECT proof_changed_at FROM repository_proof WHERE monitor_id = ?",
                        Timestamp.class,
                        monitor.getId()))
                .toInstant();
    }

    private boolean countsAsPublic(RepositoryToMonitor monitor) {
        return Boolean.TRUE.equals(new NamedParameterJdbcTemplate(jdbc)
                .queryForObject(
                        "SELECT EXISTS (SELECT 1 FROM repository_to_monitor m WHERE m.id = :id AND "
                                + PublicRepositoryVisibility.MONITOR + ")",
                        Map.of("id", monitor.getId(), "visibilityMaxAgeSeconds", 3600.0),
                        Boolean.class));
    }

    private List<Long> monitorsListing(RepositoryToMonitor monitor, Long reader) {
        return Objects.requireNonNull(transactions.execute(status -> {
            new OwnerScope(jdbc).ofWorkspaceJob(scope(monitor));
            return resourceReaders.findListingEveryReader(
                    scope(monitor), gitHub, List.of(monitor.getId()), List.of(reader), 1, 3600);
        }));
    }

    @ParameterizedTest
    @ValueSource(strings = {"CREDENTIAL_REVOKED", "PROVIDER_SUSPENDED"})
    void shouldRequireANewListingAfterTheConnectionRecovers(String problem) {
        var monitor = monitor("blocked");
        var other = monitor("unaffected");
        listed(monitor, 11L);
        listed(other, 12L);
        var before = read(monitor);
        long unaffected = generation(other);
        long connection = Objects.requireNonNull(before.credential()).connectionId();
        var type = problem.equals("CREDENTIAL_REVOKED")
                ? ConnectionProblemType.CREDENTIAL_REFUSED
                : ConnectionProblemType.PROVIDER_SUSPENDED;

        // A warning that permits the sync does not hide the problem that stops it.
        recorder.report(connection, scope(monitor), ConnectionProblemType.WEBHOOK_UNAVAILABLE, false);
        assertThat(readers(monitor)).containsExactly(11L);
        recorder.report(connection, scope(monitor), type, false);
        var during = read(monitor);
        assertThat(proof(monitor)).isEqualTo("UNPROVEN FAILED " + problem);
        assertThat(readers(monitor)).isEmpty();
        assertThat(generation(other)).isEqualTo(unaffected);
        assertThat(readers(other)).containsExactly(12L);

        provider.recordRepositoryReaders(before, new ReaderListing.Listed(Set.of(11L)));
        provider.recordRepositoryReaders(during, new ReaderListing.Listed(Set.of(11L)));
        provider.recordRepositoryReaders(before, new ReaderListing.Stopped(ProofReason.RATE_LIMITED));
        provider.recordRepositoryLoss(before);
        assertThat(proof(monitor)).isEqualTo("UNPROVEN FAILED " + problem);
        assertThat(readers(monitor)).isEmpty();
        assertThat(provider.isRepositoryUnavailable(scope(monitor), monitor.getId()))
                .isTrue();

        var inFlight = read(monitor);
        recorder.report(connection, scope(monitor), type, true);
        provider.recordRepositoryReaders(inFlight, new ReaderListing.Listed(Set.of(11L)));
        assertThat(proof(monitor)).isEqualTo("UNPROVEN FAILED RESOURCE_UNAVAILABLE");
        long repaired = generation(monitor);
        provider.recordRepositoryReaders(inFlight, new ReaderListing.Stopped(ProofReason.RATE_LIMITED));
        assertThat(generation(monitor)).isGreaterThan(repaired);
        assertThat(proof(monitor)).isEqualTo("UNPROVEN FAILED RESOURCE_UNAVAILABLE");
        listed(monitor, 11L);
        assertThat(proof(monitor)).isEqualTo("UNPROVEN FAILED RESOURCE_UNAVAILABLE");
        assertThat(readers(monitor)).isEmpty();

        confirm(observations, read(monitor), false);
        assertThat(proof(monitor)).isEqualTo("UNPROVEN PENDING AWAITING_READERS");
        listed(monitor, 13L);
        assertThat(proof(monitor)).isEqualTo("RESTRICTED PROVEN READERS_LISTED");
        assertThat(readers(monitor)).containsExactly(13L);
    }

    @Test
    void shouldStopTheSyncUntilTheLastBlockingProblemEnds() {
        var monitor = monitor("two-problems");
        long connection = Objects.requireNonNull(read(monitor).credential()).connectionId();
        recorder.report(connection, scope(monitor), ConnectionProblemType.CREDENTIAL_REFUSED, false);
        recorder.report(connection, scope(monitor), ConnectionProblemType.PROVIDER_SUSPENDED, false);
        assertThat(proof(monitor)).isEqualTo("UNPROVEN FAILED PROVIDER_SUSPENDED");
        confirm(observations, read(monitor), true);
        assertThat(countsAsPublic(monitor)).isFalse();
        assertThat(proof(monitor)).isEqualTo("UNPROVEN FAILED PROVIDER_SUSPENDED");

        recorder.report(connection, scope(monitor), ConnectionProblemType.PROVIDER_SUSPENDED, true);
        assertThat(proof(monitor)).isEqualTo("UNPROVEN FAILED CREDENTIAL_REVOKED");
        listed(monitor, 11L);
        assertThat(readers(monitor)).isEmpty();

        recorder.report(connection, scope(monitor), ConnectionProblemType.CREDENTIAL_REFUSED, true);
        assertThat(proof(monitor)).isEqualTo("UNPROVEN PENDING AWAITING_READERS");
    }

    @Test
    void shouldLockMonitorsInRemovalOrderWhenGitHubSuspendsTheInstallation() throws Exception {
        var higher = monitor("removal-order");
        long workspace = scope(higher);
        long connection = Objects.requireNonNull(read(higher).credential()).connectionId();
        long lowerNative = repositoryNativeId - 1;
        var lower = monitors.saveAndFlush(WorkspaceTestFixtures.repositoryMonitor(
                workspaces.findById(higher.getWorkspaceId()).orElseThrow(), "course/" + lowerNative, lowerNative));
        assertThat(lower.getId()).isGreaterThan(higher.getId());
        long reader = readerNativeId();
        listed(higher, reader);
        listed(lower, reader);
        assertThat(readers(higher)).containsExactly(reader);
        assertThat(readers(lower)).containsExactly(reader);
        long higherGeneration = generation(higher);
        long lowerGeneration = generation(lower);
        HeapOrder.store("repository_to_monitor", List.of(higher.getId(), lower.getId()));

        // Pause the removal at its first lock. A suspension that takes the smaller monitor id first
        // now holds the second row that the removal needs, and neither transaction can commit.
        var holderPid = new CompletableFuture<Integer>();
        var release = new CountDownLatch(1);
        var removal = CompletableFuture.runAsync(() -> transactions.executeWithoutResult(status -> {
            jdbc.queryForObject(
                    "SELECT id FROM repository_to_monitor WHERE workspace_id = ? AND id = ? FOR UPDATE",
                    Long.class,
                    workspace,
                    lower.getId());
            holderPid.complete(jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class));
            awaitLatch(release);
            syncScope.recordReaderRemoved(gitHub, reader, List.of(repositoryNativeId, lowerNative));
        }));
        CompletableFuture<Void> suspension;
        try {
            int holder = holderPid.get(30, TimeUnit.SECONDS);
            suspension = CompletableFuture.runAsync(() -> transactions.executeWithoutResult(status -> {
                jdbc.execute("SET LOCAL enable_indexscan = off");
                jdbc.execute("SET LOCAL enable_bitmapscan = off");
                recorder.report(connection, workspace, ConnectionProblemType.PROVIDER_SUSPENDED, false);
            }));
            awaitBlockedBy(holder, "the suspension waits for the removal's first monitor");
        } finally {
            release.countDown();
        }
        removal.get(30, TimeUnit.SECONDS);
        suspension.get(30, TimeUnit.SECONDS);
        assertThat(generation(lower)).isEqualTo(lowerGeneration + 1);
        assertThat(generation(higher)).isEqualTo(higherGeneration + 1);
        for (var monitor : List.of(lower, higher)) {
            assertThat(proof(monitor)).isEqualTo("UNPROVEN FAILED PROVIDER_SUSPENDED");
            assertThat(readers(monitor)).isEmpty();
        }
    }

    @Test
    void shouldCommitAManualRecheckWhenGitHubSuspendsTheInstallation() throws Exception {
        var higher = monitor("recheck-order");
        long workspace = scope(higher);
        long connection = Objects.requireNonNull(read(higher).credential()).connectionId();
        long lowerNative = repositoryNativeId - 1;
        var lower = monitors.saveAndFlush(WorkspaceTestFixtures.repositoryMonitor(
                workspaces.findById(higher.getWorkspaceId()).orElseThrow(), "course/" + lowerNative, lowerNative));
        assertThat(lower.getId()).isGreaterThan(higher.getId());
        for (var monitor : List.of(higher, lower)) {
            provider.recordRepositoryLoss(read(monitor));
            provider.recordRepositoryLoss(read(monitor));
            assertThat(provider.deferUnavailableRepository(workspace, monitor.getId()))
                    .isTrue();
        }
        HeapOrder.store("repository_to_monitor", List.of(higher.getId(), lower.getId()));

        // Pause suspension at its first monitor. A heap scan would hold the higher native id while waiting here.
        var suspension = HeldTransaction.holdIn(
                transactions,
                jdbc,
                () -> {
                    connections.acquireLifecycleLock(connection, workspace);
                    jdbc.queryForObject(
                            "SELECT id FROM repository_to_monitor WHERE workspace_id = ? AND id = ? FOR UPDATE",
                            Long.class,
                            workspace,
                            lower.getId());
                },
                () -> recorder.report(connection, workspace, ConnectionProblemType.PROVIDER_SUSPENDED, false));
        var recheck = CompletableFuture.runAsync(() -> transactions.executeWithoutResult(status -> {
            jdbc.execute("SET LOCAL enable_indexscan = off");
            jdbc.execute("SET LOCAL enable_bitmapscan = off");
            provider.recheckUnavailableRepositories(workspace);
        }));
        suspension.commitAfter(recheck, () -> assertThat(recheck).isNotDone());
        recheck.get(30, TimeUnit.SECONDS);

        for (var monitor : List.of(higher, lower)) {
            assertThat(proof(monitor)).isEqualTo("UNPROVEN FAILED PROVIDER_SUSPENDED");
            var stored = monitors.findById(monitor.getId()).orElseThrow();
            assertThat(stored.getUnavailableSince()).isNotNull();
            assertThat(stored.getUnavailableRetryAt()).isNull();
        }
    }

    @Test
    void shouldFinishAManualRecheckWhileAReviewScopeInsertIsUncommitted() throws Exception {
        var monitor = monitor("recheck-review-scope");
        long workspace = scope(monitor);
        provider.recordRepositoryLoss(read(monitor));
        provider.recordRepositoryLoss(read(monitor));
        var before = monitors.findById(monitor.getId()).orElseThrow();
        assertThat(before.getUnavailableSince()).isNotNull();
        assertThat(before.getUnavailableRetryAt()).isNotNull();

        var insert = holdScopeInsert(monitor);
        var recheck = CompletableFuture.runAsync(() -> provider.recheckUnavailableRepositories(workspace));
        insert.commitAfter(recheck, () -> assertThat(recheck).isCompleted());

        var stored = monitors.findById(monitor.getId()).orElseThrow();
        assertThat(stored.getUnavailableRetryAt()).isNull();
        assertThat(stored.getUnavailableSince()).isEqualTo(before.getUnavailableSince());
        assertThat(proof(monitor)).isEqualTo("UNPROVEN FAILED RESOURCE_UNAVAILABLE");
        assertScopeSaved(monitor);
    }

    @Test
    void shouldInvalidateProofWhileAReviewScopeInsertIsUncommitted() throws Exception {
        var monitor = monitor("revoked-during-scope");
        listed(monitor, 11L);
        long workspace = scope(monitor);
        long connection = Objects.requireNonNull(read(monitor).credential()).connectionId();
        var insert = holdScopeInsert(monitor);
        var revocation = CompletableFuture.runAsync(
                () -> recorder.report(connection, workspace, ConnectionProblemType.CREDENTIAL_REFUSED, false));
        insert.commitAfter(revocation, () -> assertThat(revocation).isCompleted());
        assertThat(proof(monitor)).isEqualTo("UNPROVEN FAILED CREDENTIAL_REVOKED");
        assertThat(readers(monitor)).isEmpty();
        assertScopeSaved(monitor);
    }

    @Test
    void shouldSaveGeneratedPathsWhileAReviewScopeInsertIsUncommitted() throws Exception {
        var monitor = monitor("paths-during-scope");
        long workspace = scope(monitor);
        var paths = List.of("build/**");
        var insert = holdScopeInsert(monitor);
        // The insert holds a key share lock on the workspace and on the monitor. Only the monitor lock is under test.
        var edit = CompletableFuture.runAsync(() -> transactions.executeWithoutResult(
                status -> commands.patchGeneratedPaths(workspace, Map.of(monitor.getId(), paths))));
        insert.commitAfter(edit, () -> assertThat(edit).isCompleted());

        assertThat(monitors.findById(monitor.getId()).orElseThrow().getGeneratedPaths())
                .isEqualTo(paths);
        assertScopeSaved(monitor);
    }

    private HeldTransaction holdScopeInsert(RepositoryToMonitor monitor) throws InterruptedException {
        long workspace = scope(monitor);
        return HeldTransaction.holdIn(
                transactions,
                jdbc,
                () -> jdbc.update(
                        "INSERT INTO review_scope_repository (workspace_id, repository_monitor_id) VALUES (?, ?)",
                        workspace,
                        monitor.getId()));
    }

    private void assertScopeSaved(RepositoryToMonitor monitor) {
        long workspace = scope(monitor);
        assertThat(jdbc.queryForObject(
                        "SELECT repository_monitor_id FROM review_scope_repository"
                                + " WHERE workspace_id = ? AND repository_monitor_id = ?",
                        Long.class,
                        workspace,
                        monitor.getId()))
                .isEqualTo(monitor.getId());
    }

    @Test
    void shouldLockGeneratedPathEditsInTheOrderOfCredentialChanges() throws Exception {
        var higher = monitor("generated-path-order");
        long workspace = scope(higher);
        long lowerNative = repositoryNativeId - 1;
        var lower = monitors.saveAndFlush(WorkspaceTestFixtures.repositoryMonitor(
                workspaces.findById(higher.getWorkspaceId()).orElseThrow(), "course/" + lowerNative, lowerNative));
        assertThat(lower.getId()).isGreaterThan(higher.getId());
        var other = monitor("generated-path-other");
        var paths = Map.of(
                higher.getId(),
                List.of("build/**"),
                lower.getId(),
                List.of("out/**"),
                other.getId(),
                List.of("ignored/**"));

        // Pause the connection writer after its first monitor. If the editor already owns the higher
        // native id, NOWAIT detects the inverted order without waiting for a deadlock victim.
        long connection = Objects.requireNonNull(read(higher).credential()).connectionId();
        var writer = HeldTransaction.holdIn(
                transactions,
                jdbc,
                () -> {
                    connections.acquireLifecycleLock(connection, workspace);
                    jdbc.queryForObject(
                            "SELECT id FROM repository_to_monitor WHERE workspace_id = ? AND id = ? FOR NO KEY UPDATE",
                            Long.class,
                            workspace,
                            lower.getId());
                },
                () -> {
                    jdbc.queryForObject(
                            "SELECT id FROM repository_to_monitor WHERE workspace_id = ? AND id = ? FOR NO KEY UPDATE NOWAIT",
                            Long.class,
                            workspace,
                            higher.getId());
                    jdbc.update(
                            "UPDATE connection SET problems = '{\"CREDENTIAL_REFUSED\":{\"revision\":1}}' WHERE"
                                    + " workspace_id = ?",
                            workspace);
                });
        var edit = CompletableFuture.runAsync(() -> transactions.executeWithoutResult(status -> {
            assertThat(workspaces.findByIdForUpdate(workspace)).isPresent();
            commands.patchGeneratedPaths(workspace, paths);
        }));
        writer.commitAfter(edit, () -> assertThat(edit).isNotDone());
        edit.get(30, TimeUnit.SECONDS);

        for (var monitor : List.of(lower, higher)) {
            var stored = monitors.findById(monitor.getId()).orElseThrow();
            assertThat(stored.getGeneratedPaths()).isEqualTo(paths.get(monitor.getId()));
            assertThat(proof(monitor)).isEqualTo("UNPROVEN FAILED CREDENTIAL_REVOKED");
        }
        assertThat(monitors.findById(other.getId()).orElseThrow().getGeneratedPaths())
                .isEmpty();
    }

    @Test
    void shouldFailAMonitorInsertedWhileRevocationHoldsTheConnection() throws Exception {
        var existing = monitor("insert-during-revocation");
        long workspace = scope(existing);
        var added = WorkspaceTestFixtures.repositoryMonitor(
                workspaces.findById(existing.getWorkspaceId()).orElseThrow(), "course/new", repositoryNativeId + 1);
        var holderPid = new CompletableFuture<Integer>();
        var release = new CountDownLatch(1);
        var revocation = CompletableFuture.runAsync(() -> transactions.executeWithoutResult(status -> {
            jdbc.update(
                    "UPDATE connection SET problems = '{\"CREDENTIAL_REFUSED\":{\"revision\":1}}' WHERE workspace_id ="
                            + " ?",
                    workspace);
            holderPid.complete(jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class));
            awaitLatch(release);
        }));
        CompletableFuture<RepositoryToMonitor> insertion;
        try {
            holderPid.get(30, TimeUnit.SECONDS);
            insertion = CompletableFuture.supplyAsync(() -> monitors.saveAndFlush(added));
            await().atMost(Duration.ofSeconds(30)).until(insertion::isDone);
        } finally {
            release.countDown();
        }
        revocation.get(30, TimeUnit.SECONDS);
        var inserted = insertion.get(30, TimeUnit.SECONDS);
        assertThat(proof(inserted)).isEqualTo("UNPROVEN FAILED CREDENTIAL_REVOKED");
    }

    @Test
    void shouldEndAListingThatHoldsTheConnectionWhenTheCredentialIsRevoked() throws Exception {
        var monitor = monitor("listing-then-revocation");
        long workspace = scope(monitor);
        long connection = Objects.requireNonNull(read(monitor).credential()).connectionId();
        var holderPid = new CompletableFuture<Integer>();
        var release = new CountDownLatch(1);
        var listing = CompletableFuture.runAsync(() -> transactions.executeWithoutResult(status -> {
            listed(monitor, 11L);
            holderPid.complete(jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class));
            awaitLatch(release);
        }));
        CompletableFuture<Void> revocation;
        try {
            int holder = holderPid.get(30, TimeUnit.SECONDS);
            revocation = CompletableFuture.runAsync(
                    () -> recorder.report(connection, workspace, ConnectionProblemType.CREDENTIAL_REFUSED, false));
            awaitBlockedBy(holder, "the revocation waits for the listing's connection lock");
        } finally {
            release.countDown();
        }
        listing.get(30, TimeUnit.SECONDS);
        revocation.get(30, TimeUnit.SECONDS);
        assertThat(proof(monitor)).isEqualTo("UNPROVEN FAILED CREDENTIAL_REVOKED");
        assertThat(readers(monitor)).isEmpty();
    }

    /** A listing of one workspace never writes another workspace's monitor, also when the read names it. */
    @Test
    void shouldNotApplyAListingToAnotherWorkspacesMonitor() {
        var own = monitor("own-workspace");
        var other = monitor("other-workspace-monitor");
        ReadersRead read = read(own);
        ReadersRead forged = new ReadersRead(
                read.scopeId(),
                other.getId(),
                read.repositoryNativeId(),
                read.providerId(),
                generation(other),
                read.requestedAt(),
                read.credential());

        provider.recordRepositoryReaders(forged, new ReaderListing.Listed(Set.of(11L)));

        assertThat(proof(other)).isEqualTo("UNPROVEN PENDING AWAITING_READERS");
        assertThat(readers(other)).isEmpty();
    }

    /**
     * GitHub confirms that a team lost the repository while a listing that names the team's members holds the monitor
     * with its rows not committed. The removal waits for the monitor, then ends the proof and drops the rows.
     */
    @Test
    void shouldEndTheProofWhenATeamLosesTheRepositoryWhileAListingHoldsTheMonitor() throws Exception {
        var monitor = monitor("team-removed-during-listing");
        long member = readerNativeId();
        ReadersRead listingRead = read(monitor);
        var holderPid = new CompletableFuture<Integer>();
        var release = new CountDownLatch(1);
        var listing = CompletableFuture.runAsync(() -> transactions.executeWithoutResult(status -> {
            provider.recordRepositoryReaders(listingRead, new ReaderListing.Listed(Set.of(member)));
            holderPid.complete(jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class));
            awaitLatch(release);
        }));
        CompletableFuture<Void> removal;
        try {
            int holder = holderPid.get(30, TimeUnit.SECONDS);
            removal = CompletableFuture.runAsync(
                    () -> syncScope.recordRepositoryReadersStale(gitHub, repositoryNativeId));
            awaitBlockedBy(holder, "the team removal waits for the listing's monitor lock");
        } finally {
            release.countDown();
        }
        listing.get(30, TimeUnit.SECONDS);
        removal.get(30, TimeUnit.SECONDS);

        assertThat(proof(monitor)).isEqualTo("UNPROVEN PENDING AWAITING_READERS");
        assertThat(readers(monitor)).isEmpty();
    }

    private long generation(RepositoryToMonitor monitor) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT proof_generation FROM repository_to_monitor WHERE id = ?", Long.class, monitor.getId()));
    }

    /** A GitLab instance of this test's own, so its native ids meet GitHub's only by number. */
    private long gitLab() {
        return Objects.requireNonNull(providers
                .saveAndFlush(new IdentityProvider(
                        IdentityProviderType.GITLAB, "https://gitlab-" + repositoryNativeId + ".example.test"))
                .getId());
    }

    private void awaitBlockedBy(int holder, String description) {
        await().atMost(Duration.ofSeconds(30))
                .untilAsserted(
                        () -> assertThat(blockedWriters(holder)).as(description).isEqualTo(1L));
    }

    private long blockedWriters(int holder) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT count(*) FROM pg_stat_activity WHERE ? = ANY(pg_blocking_pids(pid))", Long.class, holder));
    }

    private long organizationOwningTheRepository() {
        long organization = Objects.requireNonNull(jdbc.queryForObject(
                """
                INSERT INTO organization(id,native_id,login,provider_id)
                VALUES (?,?,?,?) RETURNING id
                """, Long.class, mirrorId(), readerNativeId(), "org-" + repositoryNativeId, gitHub));
        jdbc.update("UPDATE repository SET organization_id = ? WHERE id = ?", organization, repositoryId);
        return organization;
    }

    private long team() {
        return Objects.requireNonNull(jdbc.queryForObject(
                """
                INSERT INTO team(id,native_id,provider_id,name,slug,organization_missing_since)
                VALUES (?,?,?,'Readers',?,now()) RETURNING id
                """, Long.class, mirrorId(), readerNativeId(), gitHub, "readers-" + repositoryNativeId));
    }

    private static void awaitLatch(CountDownLatch latch) {
        try {
            assertThat(latch.await(30, TimeUnit.SECONDS)).isTrue();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }
}
