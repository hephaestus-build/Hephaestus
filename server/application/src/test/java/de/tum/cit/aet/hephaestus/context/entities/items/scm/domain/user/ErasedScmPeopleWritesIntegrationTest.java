package de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.user;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProviderFixtures;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.actors.GitHubUserProcessor;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.actors.dto.GitHubUserDTO;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.model.GHRepositoryPermission;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.collaborator.RepositoryCollaborator;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.collaborator.RepositoryCollaboratorRepository;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import java.sql.SQLException;
import java.time.Duration;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The database refuses an erased person's SCM profile and memberships on every write path (#6185): the {@code provider_user}
 * row keeps its tombstone, and a membership row is skipped. The writers check first, so these are the backstops.
 */
class ErasedScmPeopleWritesIntegrationTest extends BaseIntegrationTest {
    @Autowired
    private ProviderUserRepository users;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private RepositoryRepository repositories;

    @Autowired
    private RepositoryCollaboratorRepository collaborators;

    @Autowired
    private GitHubUserProcessor userProcessor;

    @Autowired
    private PlatformTransactionManager transactions;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    private long provider;

    @BeforeEach
    void gitHub() {
        provider = Objects.requireNonNull(
                IdentityProviderFixtures.gitHub(providers).getId());
    }

    @Test
    void shouldWriteNoNewProfileWhenASyncInsertsOrUpdatesAnErasedPersonsRow() {
        long existingNativeId = nativeId();
        String existingLogin = "existing-" + UUID.randomUUID();
        long existingId = insertUser(existingNativeId, existingLogin);
        long tombstonedNativeId = nativeId();
        long tombstonedId = insertUser(tombstonedNativeId, "tombstoned-" + UUID.randomUUID());
        long newNativeId = nativeId();
        erase(existingNativeId);
        erase(tombstonedNativeId);
        erase(newNativeId);
        // The erasure's own profile step, as the SCM catalog writes it.
        jdbc.update(
                "UPDATE provider_user SET login='erased:'||id, name=NULL, email=NULL, avatar_url='', html_url='' WHERE id=?",
                tombstonedId);

        new TransactionTemplate(transactions).executeWithoutResult(status -> {
            upsert(existingNativeId, "existing-again-" + UUID.randomUUID());
            upsert(tombstonedNativeId, "tombstoned-again-" + UUID.randomUUID());
            upsert(newNativeId, "new-" + UUID.randomUUID());
        });

        assertThat(jdbc.queryForObject(
                        "SELECT concat_ws('|',login,coalesce(name,'<null>'),coalesce(avatar_url,'<null>'),"
                                + "coalesce(html_url,'<null>')) FROM provider_user WHERE id=?",
                        String.class,
                        existingId))
                .as("an update before the erasure's profile step writes no new value")
                .isEqualTo(existingLogin + "|<null>|<null>|<null>");
        assertThat(tombstoned(tombstonedId)).as("an update keeps the tombstone").isTrue();
        long newId = users.findByNativeIdAndServerId(newNativeId, provider)
                .map(ProviderUser::getId)
                .orElseThrow();
        assertThat(tombstoned(newId))
                .as("an insert gets the tombstone of its own id")
                .isTrue();
    }

    @Test
    void shouldStoreNoSkippedMembershipAndCommitTheRestOfThatTransaction() {
        long repositoryId = insertRepository();
        long erasedNativeId = nativeId();
        long erasedUserId = insertUser(erasedNativeId, "erased-member-" + UUID.randomUUID());
        long otherUserId = insertUser(nativeId(), "other-member-" + UUID.randomUUID());
        erase(erasedNativeId);

        // A writer whose check ran before the erasure committed: both saves reach the database in one transaction.
        new TransactionTemplate(transactions).executeWithoutResult(status -> {
            saveCollaborator(repositoryId, erasedUserId);
            saveCollaborator(repositoryId, otherUserId);
            // Hibernate drops the 0 row count of a batched insert, so the skipped row stays managed in this session.
            assertThat(collaborators.findById(new RepositoryCollaborator.Id(repositoryId, erasedUserId)))
                    .as("the session still holds the entity")
                    .isPresent();
            assertThat(collaboratorRows(repositoryId, erasedUserId))
                    .as("the database stored no row")
                    .isZero();
        });

        assertThat(collaboratorRows(repositoryId, erasedUserId)).isZero();
        assertThat(collaboratorRows(repositoryId, otherUserId))
                .as("the rest of the transaction commits")
                .isEqualTo(1L);
    }

    @Test
    void shouldRollBackATransactionThatChangesASkippedMembershipAgain() {
        long repositoryId = insertRepository();
        long erasedNativeId = nativeId();
        long erasedUserId = insertUser(erasedNativeId, "erased-member-" + UUID.randomUUID());
        erase(erasedNativeId);

        assertThatThrownBy(() -> new TransactionTemplate(transactions).executeWithoutResult(status -> {
                    saveCollaborator(repositoryId, erasedUserId);
                    RepositoryCollaborator held = collaborators
                            .findById(new RepositoryCollaborator.Id(repositoryId, erasedUserId))
                            .orElseThrow();
                    held.updatePermission(GHRepositoryPermission.ADMIN.name());
                    collaborators.saveAndFlush(held);
                }))
                .as("an update of the row that was never stored finds no row")
                .isInstanceOf(OptimisticLockingFailureException.class);

        assertThat(collaboratorRows(repositoryId, erasedUserId)).isZero();
    }

    @Test
    void shouldSeeARestrictionThatCommitsWhileTheWritingStatementRuns() throws Exception {
        long firstNativeId = nativeId();
        long secondNativeId = nativeId();
        String prefix = "statement-" + UUID.randomUUID() + "-";
        var writerPid = new AtomicInteger();
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            // One statement writes two rows; it sleeps before the second, while the erasure commits.
            var writer = executor.submit(OrganizationJobs.capture(() -> new TransactionTemplate(transactions)
                    .executeWithoutResult(status -> {
                        writerPid.set(
                                Objects.requireNonNull(jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class)));
                        jdbc.update("""
                        INSERT INTO provider_user(provider_user_key,server_id,login,type)
                        SELECT v.native_id, ?, CAST(? AS text) || v.native_id, 'USER'
                        FROM (VALUES (1, CAST(? AS bigint)), (2, CAST(? AS bigint))) AS v(ord, native_id)
                        CROSS JOIN LATERAL pg_sleep(CASE WHEN v.ord = 2 THEN 3 ELSE 0 END)
                        """, provider, prefix, firstNativeId, secondNativeId);
                    })));
            await().atMost(Duration.ofSeconds(10)).until(() -> sleeping(writerPid.get()));
            erase(secondNativeId);
            writer.get(20, TimeUnit.SECONDS);
        }

        long firstId = users.findByNativeIdAndServerId(firstNativeId, provider)
                .map(ProviderUser::getId)
                .orElseThrow();
        long secondId = users.findByNativeIdAndServerId(secondNativeId, provider)
                .map(ProviderUser::getId)
                .orElseThrow();
        assertThat(jdbc.queryForObject("SELECT login FROM provider_user WHERE id=?", String.class, firstId))
                .isEqualTo(prefix + firstNativeId);
        assertThat(tombstoned(secondId))
                .as("the check reads the restriction that committed after the statement began")
                .isTrue();
    }

    @Test
    void shouldNeverRenameAnotherPersonForAnErasedPersonsStaleLogin() {
        String login = "held-" + UUID.randomUUID();
        long holderId = insertUser(nativeId(), login);
        long erasedNativeId = nativeId();
        erase(erasedNativeId);

        // A stale payload names the erased person with the login another person holds now.
        var stored = userProcessor.findOrCreate(
                new GitHubUserDTO(erasedNativeId, null, login, null, null, "Erased Person", null), provider);

        assertThat(stored).isNull();
        assertThat(jdbc.queryForObject("SELECT login FROM provider_user WHERE id=?", String.class, holderId))
                .isEqualTo(login);
        assertThat(users.findByNativeIdAndServerId(erasedNativeId, provider)).isEmpty();
    }

    private void upsert(long nativeId, String login) {
        users.upsertUser(
                nativeId,
                provider,
                login,
                "Erased Person",
                "https://avatars.example.com/erased",
                "https://github.com/" + login,
                ProviderUser.Type.USER.name(),
                "erased@example.com",
                null,
                null);
    }

    private void saveCollaborator(long repositoryId, long userId) {
        collaborators.saveAndFlush(new RepositoryCollaborator(
                repositories.findById(repositoryId).orElseThrow(),
                users.findById(userId).orElseThrow(),
                GHRepositoryPermission.WRITE.name()));
    }

    private boolean tombstoned(long userId) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT login='erased:'||id::text AND name IS NULL AND email IS NULL AND avatar_url='' AND html_url=''
                FROM provider_user WHERE id=?
                """, Boolean.class, userId));
    }

    private long collaboratorRows(long repositoryId, long userId) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT count(*) FROM github.repository_collaborator WHERE repository_id=? AND user_id=?",
                Long.class,
                repositoryId,
                userId));
    }

    private boolean sleeping(int pid) {
        return pid != 0
                && Boolean.TRUE.equals(jdbc.queryForObject(
                        "SELECT EXISTS(SELECT 1 FROM pg_stat_activity WHERE pid=? AND wait_event='PgSleep')",
                        Boolean.class,
                        pid));
    }

    /**
     * A sync that updates a managed mirror row holds its row lock until commit. The erasure trigger runs BEFORE UPDATE,
     * so an UPDATE that named the key columns would lock the row FOR UPDATE and block every foreign-key check on it.
     */
    @Test
    void shouldNotBlockAForeignKeyCheckWhileASyncUpdatesAManagedUser() throws Exception {
        long userId = insertUser(nativeId(), "managed-" + UUID.randomUUID());
        var updated = new CountDownLatch(1);
        var checked = new CountDownLatch(1);
        try (var executor = Executors.newSingleThreadExecutor()) {
            var sync = executor.submit(OrganizationJobs.capture(() -> new TransactionTemplate(transactions)
                    .executeWithoutResult(status -> {
                        ProviderUser user = users.findById(userId).orElseThrow();
                        user.setName("Renamed " + userId);
                        // The UPDATE runs now and keeps its row lock until this transaction commits.
                        users.flush();
                        updated.countDown();
                        try {
                            if (!checked.await(30, TimeUnit.SECONDS))
                                throw new IllegalStateException("The foreign-key check did not finish");
                        } catch (InterruptedException interrupted) {
                            Thread.currentThread().interrupt();
                        }
                    })));
            assertThat(updated.await(30, TimeUnit.SECONDS)).isTrue();
            boolean passed = foreignKeyCheckPasses(userId);
            checked.countDown();
            sync.get(30, TimeUnit.SECONDS);

            assertThat(passed)
                    .as("a referencing write passes its foreign-key check while the sync holds the row")
                    .isTrue();
        }
    }

    /** A foreign-key check takes FOR KEY SHARE on the referenced row; NOWAIT reports a conflicting lock at once. */
    private boolean foreignKeyCheckPasses(long userId) {
        try {
            jdbc.queryForObject("SELECT 1 FROM provider_user WHERE id=? FOR KEY SHARE NOWAIT", Integer.class, userId);
            return true;
        } catch (DataAccessException failure) {
            // 55P03: lock_not_available, which NOWAIT reports for a conflicting row lock.
            if (failure.getMostSpecificCause() instanceof SQLException sql && "55P03".equals(sql.getSQLState()))
                return false;
            throw failure;
        }
    }

    /** An erasure that commits after the linker's check leaves the row empty, and the result does not count it. */
    @Test
    void shouldReportNoEmailStoredOnAnErasedPersonsRow() {
        long nativeId = nativeId();
        insertUser(nativeId, "no-email-" + UUID.randomUUID());
        erase(nativeId);

        var stored = new TransactionTemplate(transactions)
                .execute(status -> users.backfillEmailIfNull(nativeId, provider, "erased@example.com"));

        assertThat(stored).as("the trigger kept the email empty").contains(false);
    }

    /** A claimant erased after the caller's check is no evidence that another person's login moved. */
    @Test
    void shouldRenameNobodyForAClaimantErasedAfterTheCallersCheck() {
        String login = "claimed-" + UUID.randomUUID();
        long holderId = insertUser(nativeId(), login);
        long claimant = nativeId();
        erase(claimant);

        new TransactionTemplate(transactions)
                .executeWithoutResult(status -> users.freeLoginConflicts(login, claimant, provider));

        assertThat(jdbc.queryForObject("SELECT login FROM provider_user WHERE id=?", String.class, holderId))
                .as("the holder keeps the login")
                .isEqualTo(login);
    }

    private long insertUser(long nativeId, String login) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "INSERT INTO provider_user(provider_user_key,server_id,login,type) VALUES (?,?,?,'USER') RETURNING id",
                Long.class,
                nativeId,
                provider,
                login));
    }

    private long insertRepository() {
        String name = "erased-writes-" + UUID.randomUUID();
        return Objects.requireNonNull(jdbc.queryForObject("""
                INSERT INTO github.repository(native_id,server_id,name,name_with_owner,is_private,is_archived,is_disabled,
                  html_url,visibility)
                VALUES (?,?,'repo',?,false,false,false,'https://example.com/repo','PUBLIC') RETURNING id
                """, Long.class, nativeId(), provider, "erased/" + name));
    }

    /** The permanent control an admitted erasure installs, without the erasure's own steps. */
    private void erase(long nativeId) {
        jdbc.update(
                "INSERT INTO identity_restriction(id,server_id,provider_user_key,provider_team_id,kind)"
                        + " VALUES (?,?,?,'','ERASED')",
                UUID.randomUUID(),
                provider,
                Long.toString(nativeId));
    }

    private static long nativeId() {
        return ThreadLocalRandom.current().nextLong(1_000_000, Long.MAX_VALUE);
    }
}
