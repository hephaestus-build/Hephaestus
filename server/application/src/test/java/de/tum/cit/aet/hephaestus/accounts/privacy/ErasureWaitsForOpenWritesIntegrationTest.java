package de.tum.cit.aet.hephaestus.accounts.privacy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import de.tum.cit.aet.hephaestus.accounts.account.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.account.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProviderFixtures;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.auth.PeopleRegistryService;
import de.tum.cit.aet.hephaestus.context.entities.actors.scm.ErasedScmPeople;
import de.tum.cit.aet.hephaestus.context.entities.actors.scm.ProviderUser;
import de.tum.cit.aet.hephaestus.context.entities.actors.scm.ProviderUserRepository;
import de.tum.cit.aet.hephaestus.context.entities.actors.scm.ScmRestrictedIdentitySweep;
import de.tum.cit.aet.hephaestus.context.integrations.git.entities.GitActorRows;
import de.tum.cit.aet.hephaestus.context.integrations.git.entities.GitActors;
import de.tum.cit.aet.hephaestus.platform.privacy.AccountDeletion;
import de.tum.cit.aet.hephaestus.platform.privacy.OpenWritesWait;
import de.tum.cit.aet.hephaestus.platform.privacy.PersonDataOpenWrites;
import de.tum.cit.aet.hephaestus.platform.privacy.PersonDataReplyDeletions;
import de.tum.cit.aet.hephaestus.platform.privacy.PersonDataRequest;
import de.tum.cit.aet.hephaestus.platform.privacy.PersonDataRequestRepository;
import de.tum.cit.aet.hephaestus.platform.privacy.PersonDataService;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.telemetry.metrics.CoreMetrics;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.ErasureFixtures;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.SchemaRowSeeder;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * An erasure waits for the transactions that were open at its admission, and then selects the person's data again
 * (#6793). A row that such a writer commits late is erased and counted by the request itself, also when the
 * restricted-identity sweep runs between the commit and the next pass.
 */
class ErasureWaitsForOpenWritesIntegrationTest extends BaseIntegrationTest {
    @Autowired
    private PersonDataService personData;

    @Autowired
    private PersonDataRequestRepository requests;

    @Autowired
    private AccountDeletion deletion;

    @Autowired
    private PeopleRegistryService people;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private ProviderUserRepository users;

    @Autowired
    private ErasedScmPeople erasedPeople;

    @Autowired
    private GitActors contributors;

    @Autowired
    private ScmRestrictedIdentitySweep sweep;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private MeterRegistry meters;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    /** The client of the server, for the wait itself. */
    @Autowired
    private JdbcTemplate applicationJdbc;

    private final long nativeId = nativeId();
    private TransactionTemplate transactions;
    private long provider;
    private long account;

    @BeforeEach
    void accountWithNoMirrorRow() {
        transactions = new TransactionTemplate(transactionManager);
        provider = Objects.requireNonNull(
                IdentityProviderFixtures.gitHub(providers).getId());
        account = people.ensureHuman(new PersonIdentity(provider, Long.toString(nativeId), null), "Late writer")
                .requireAccountId();
        assertThat(profiles()).isZero();
    }

    @Test
    void shouldEraseAndCountAFirstProfileWhoseWriterWasOpenAtTheAdmission() throws Exception {
        var writer = HeldTransaction.holdIn(transactions, jdbc, this::writeProfile);
        UUID request = admit();
        commit(writer);
        assertThat(profiles()).as("the late row is committed").isEqualTo(1);

        personData.run(request);

        assertComplete(request, "provider_user", 1);
        assertThat(profiles()).as("the profile no longer names the person").isZero();
    }

    @Test
    void shouldEraseAndCountAnItemWhoseWriterWasOpenAtTheAdmission() throws Exception {
        transactions.executeWithoutResult(status -> writeProfile());
        long repository = repository();
        long milestone = nativeId();
        var writer = HeldTransaction.holdIn(transactions, jdbc, () -> writeMilestone(milestone, repository));
        UUID request = admit();
        commit(writer);

        personData.run(request);

        assertComplete(request, "github.milestone", 1);
        assertThat(erasedMilestone(milestone)).isTrue();
    }

    /** The sweep does not repair commits, so only this wait finds the link that such a sync stores. */
    @Test
    void shouldEraseTheCommitWhoseCoAuthorAnOpenSyncLinks() throws Exception {
        transactions.executeWithoutResult(status -> writeProfile());
        long commit = nativeId();
        new SchemaRowSeeder(jdbc)
                .insert(
                        "git.commit",
                        Map.of("id", commit, "repository_id", repository(), "message", "Words of the person"));
        var sync = HeldTransaction.holdIn(
                transactions,
                jdbc,
                () -> contributors.upsertContributorByNativeUserId(
                        commit, nativeId, "CO_AUTHOR", "Late Writer", "late@example.com", 1));
        UUID request = admit();
        personData.run(request);
        commit(sync);

        personData.run(request);

        assertComplete(request, "git.actor", 1);
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM git.commit_actor ca JOIN git.actor a ON a.id=ca.actor_id WHERE ca.commit_id=? AND NOT a.erased",
                        Long.class,
                        commit))
                .isZero();
        assertThat(jdbc.queryForObject(
                        "SELECT text_erased AND message='' FROM git.commit WHERE id=?", Boolean.class, commit))
                .isTrue();
    }

    /** No selection names a commit that holds only the address, also not one whose writer was open at the admission. */
    @Test
    void shouldRemoveTheAddressOfThePersonFromCommitsThatLinkNobody() throws Exception {
        transactions.executeWithoutResult(status -> writeProfile());
        long repository = repository();
        long stored = commitBy("late@example.com", repository);
        long another = commitBy("somebody@example.com", repository);
        var written = new AtomicReference<Long>();
        var sync =
                HeldTransaction.holdIn(transactions, jdbc, () -> written.set(commitBy("late@example.com", repository)));
        UUID request = admit();
        personData.run(request);
        commit(sync);
        sweep.repairAll();
        assertThat(profiles())
                .as("the sweep empties the only place that named the address")
                .isZero();

        personData.run(request);

        assertThat(request(request).getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
        assertThat(authorOf(stored)).as("stored before the erasure").isEqualTo("none, ");
        assertThat(authorOf(Objects.requireNonNull(written.get())))
                .as("written while the erasure started")
                .isEqualTo("none, ");
        assertThat(authorOf(another)).isEqualTo("somebody@example.com, Headline");
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM identity_restriction WHERE active_request_id=?", Long.class, request))
                .as("nothing leads from a hash to the person after the end")
                .isZero();
    }

    private long commitBy(String email, long repository) {
        long commit = nativeId();
        new SchemaRowSeeder(jdbc)
                .insert(
                        "git.commit",
                        Map.of(
                                "id",
                                commit,
                                "sha",
                                "%040x".formatted(commit),
                                "repository_id",
                                repository,
                                "message",
                                "Headline"));
        new GitActorRows(jdbc).add(commit, "AUTHOR", null, "Writer " + commit, email);
        return commit;
    }

    private String authorOf(long commit) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT coalesce(a.email, 'none') || ', ' || c.message FROM git.commit c JOIN git.commit_actor ca ON ca.commit_id=c.id JOIN git.actor a ON a.id=ca.actor_id WHERE c.id=? AND ca.role='AUTHOR'",
                String.class,
                commit));
    }

    /** A sync asks {@link ErasedScmPeople} before it writes, so its commit wakes the sweep, as in production. */
    @Test
    void shouldCountTheRowsOfAnOpenSyncThatTheSweepSeesBeforeTheNextPass() throws Exception {
        transactions.executeWithoutResult(status -> writeProfile());
        long repository = repository();
        long milestone = nativeId();
        var sync = HeldTransaction.holdIn(transactions, jdbc, () -> sync(milestone, repository));
        UUID request = admit();
        personData.run(request);
        assertThat(request(request).getWaitingFor()).isEqualTo(PersonDataRequest.WaitingFor.OPEN_WRITES);
        commit(sync);

        // A left row fails no pass: a failed one would throw here and keep the age that the stale alert reads.
        sweep.repairAll();
        assertThat(profiles()).as("the sweep removes the profile at once").isZero();
        assertThat(erasedMilestone(milestone)).isFalse();
        assertThat(collaborations(repository)).isEqualTo(1);

        personData.run(request);

        assertComplete(request, "github.milestone", 1);
        assertThat(count(request, "github.repository_collaborator")).isEqualTo("1");
        assertThat(count(request, "provider_user")).isEqualTo("1");
        assertThat(erasedMilestone(milestone)).isTrue();
        assertThat(collaborations(repository)).isZero();
    }

    @Test
    void shouldCountTheRowsOfAnOpenSyncThatTheSweepSeesAfterTheRequestStoppedAtTheLimit() throws Exception {
        transactions.executeWithoutResult(status -> writeProfile());
        long repository = repository();
        long milestone = nativeId();
        var sync = HeldTransaction.holdIn(transactions, jdbc, () -> sync(milestone, repository));
        UUID request = admit();
        personData.run(request);
        passTheLimit(request);
        personData.run(request);
        assertThat(request(request).getFailureCode()).isEqualTo(PersonDataOpenWrites.NOT_ENDED);
        commit(sync);

        sweep.repairAll();
        assertThat(profiles()).as("the sweep removes the profile at once").isZero();
        assertThat(erasedMilestone(milestone)).isFalse();
        assertThat(collaborations(repository)).isEqualTo(1);

        personData.requestErasure(request, administrator(), false, false);
        personData.run(request);

        assertComplete(request, "github.milestone", 1);
        assertThat(count(request, "github.repository_collaborator")).isEqualTo("1");
        assertThat(erasedMilestone(milestone)).isTrue();
        assertThat(collaborations(repository)).isZero();
    }

    /** The request stops in its admission, so no pass selects again before a Resume. The late row stays for it. */
    @Test
    void shouldCountTheRowOfAnOpenSyncWhenTheRequestWasAdmittedAsStopped() throws Exception {
        transactions.executeWithoutResult(status -> writeProfile());
        long repository = repository();
        long milestone = nativeId();
        seedCommentThatIsStillBeingSent();
        long administrator = administrator();
        UUID request =
                personData.preview(administrator, account, List.of()).request().getId();
        var sync = HeldTransaction.holdIn(transactions, jdbc, () -> sync(milestone, repository));
        personData.requestErasure(request, administrator, false, false);
        assertThat(request(request).getFailureCode()).isEqualTo(PersonDataService.WAITING_FOR_ADMINISTRATOR);
        commit(sync);

        sweep.repairAll();
        assertThat(collaborations(repository)).isEqualTo(1);

        // The delivery check proved that the comment never arrived.
        assertThat(PostgreSQLTestContainer.ownerJdbc()
                        .update(
                                "UPDATE send_intent SET state='FAILED' WHERE intent_key=? AND state='ATTEMPTING'",
                                Long.toString(account)))
                .isOne();
        personData.requestErasure(request, administrator, false, false);
        personData.run(request);

        assertComplete(request, "github.repository_collaborator", 1);
        assertThat(erasedMilestone(milestone)).isTrue();
        assertThat(collaborations(repository)).isZero();
    }

    /** As after a logical restore into a new cluster, whose transaction ids are far below the recorded one. */
    @Test
    void shouldRecordANewBoundWhenTheRecordedOneIsOfAnotherCluster() {
        UUID request = admit();
        jdbc.update("""
                UPDATE person_data_request SET open_writes_bound='9000000000000000000'::xid8,waiting_for='OPEN_WRITES',
                  waiting_since=clock_timestamp()-interval '2 days',next_check_at=clock_timestamp() WHERE id=?
                """, request);

        personData.run(request);

        assertThat(request(request).getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
    }

    @Test
    void shouldReturnFromAnAccountDeletionThatWaitsForAWriter() throws Exception {
        var writer = HeldTransaction.holdIn(transactions, jdbc, this::writeProfile);
        UUID request = admit();

        personData.eraseForAccount(account);

        assertThat(request(request).getWaitingFor()).isEqualTo(PersonDataRequest.WaitingFor.OPEN_WRITES);
        commit(writer);
        personData.run(request);
        assertComplete(request, "provider_user", 1);
    }

    /** The other pass selects the data again while the account deletion still looks for the end of the open writer. */
    @Test
    void shouldReturnFromAnAccountDeletionWhoseRequestAnotherPassMovedOn() throws Exception {
        var writer = HeldTransaction.holdIn(
                transactions, jdbc, () -> jdbc.queryForObject("SELECT pg_current_xact_id()::text", String.class));
        try {
            UUID request = admit();
            var deleting =
                    CompletableFuture.runAsync(OrganizationJobs.capture(() -> personData.eraseForAccount(account)));
            await().atMost(Duration.ofSeconds(10))
                    .pollInterval(Duration.ofMillis(20))
                    .pollInSameThread()
                    .until(() -> request(request).getOpenWritesBound() != null);
            ErasureFixtures.pastTheOpenWrites(jdbc, request);

            deleting.get(30, TimeUnit.SECONDS);

            assertThat(request(request).getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
        } finally {
            commit(writer);
        }
    }

    /** The second pass reads the recorded bound, as a pass of another server or after a restart does. */
    @Test
    void shouldStartNoStepWhileAWriterIsOpenAndIgnoreAWriterThatBeganLater() throws Exception {
        var writer = HeldTransaction.holdIn(transactions, jdbc, this::writeProfile);
        UUID request = admit();

        personData.run(request);

        var waiting = request(request);
        assertThat(waiting.getState()).isEqualTo(PersonDataRequest.State.ERASING);
        assertThat(waiting.getWaitingFor()).isEqualTo(PersonDataRequest.WaitingFor.OPEN_WRITES);
        assertThat(waiting.getNextCheckAt()).isAfter(waiting.getWaitingSince());
        assertThat(waiting.getCompletedJson()).as("no store has a receipt").isEqualTo("{}");
        assertThat(waiting.getSelectedAgainAt()).isNull();

        var later = HeldTransaction.holdIn(
                transactions, jdbc, () -> jdbc.queryForObject("SELECT pg_current_xact_id()::text", String.class));
        try {
            personData.run(request);
            assertThat(request(request).getOpenWritesBound())
                    .as("a later pass keeps the bound")
                    .isEqualTo(waiting.getOpenWritesBound());
            assertThat(request(request).getWaitingSince())
                    .as("a later pass keeps the start of the wait")
                    .isEqualTo(waiting.getWaitingSince());
            commit(writer);
            personData.run(request);
            assertComplete(request, "provider_user", 1);
        } finally {
            commit(later);
        }
    }

    /**
     * The writer gets its transaction id after the admission got its own, and is still open when the admission commits.
     * Its id is then above every transaction that ended, so the snapshot's upper limit would not cover it.
     */
    @Test
    void shouldWaitForAWriterThatBeganWhileTheAdmissionWasOpen() throws Exception {
        var request = new AtomicReference<UUID>();
        var admission = HeldTransaction.holdIn(transactions, jdbc, () -> request.set(admitInTransaction()));
        var writer = HeldTransaction.holdIn(transactions, jdbc, this::writeProfile);
        commit(admission);
        UUID admitted = Objects.requireNonNull(request.get());

        personData.run(admitted);
        assertThat(request(admitted).getWaitingFor()).isEqualTo(PersonDataRequest.WaitingFor.OPEN_WRITES);

        commit(writer);
        personData.run(admitted);
        assertComplete(admitted, "provider_user", 1);
    }

    /**
     * The other order of the race: the transaction only read the person before the admission, and it writes after it.
     * It has no transaction id at the admission, and it never sees the restriction, because it keeps its old snapshot.
     */
    @Test
    void shouldEraseTheCommitThatATransactionLinksAfterItOnlyReadThePersonAtTheAdmission() throws Exception {
        transactions.executeWithoutResult(status -> writeProfile());
        long commit = nativeId();
        new SchemaRowSeeder(jdbc)
                .insert(
                        "git.commit",
                        Map.of("id", commit, "repository_id", repository(), "message", "Words of the person"));
        var oldSnapshot = new TransactionTemplate(transactionManager);
        oldSnapshot.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        var reader = HeldTransaction.holdIn(
                oldSnapshot,
                jdbc,
                () -> assertThat(erasedPeople.erased(provider, nativeId)).isFalse(),
                () -> contributors.upsertContributorByNativeUserId(
                        commit, nativeId, "CO_AUTHOR", "Late Writer", "late@example.com", 1));
        UUID request = admit();

        personData.run(request);
        assertThat(request(request).getWaitingFor()).isEqualTo(PersonDataRequest.WaitingFor.OPEN_WRITES);
        assertThat(request(request).getCompletedJson())
                .as("no store has a receipt")
                .isEqualTo("{}");
        commit(reader);
        personData.run(request);

        assertComplete(request, "git.actor", 1);
        assertThat(jdbc.queryForObject(
                        "SELECT text_erased AND message='' FROM git.commit WHERE id=?", Boolean.class, commit))
                .isTrue();
    }

    /** As a dump, which logs in with its own role and keeps one transaction open for hours. */
    @Test
    void shouldNotWaitForAReaderOfAnotherRole() throws Exception {
        var owner = PostgreSQLTestContainer.ownerJdbc();
        var reads = new TransactionTemplate(
                new DataSourceTransactionManager(Objects.requireNonNull(owner.getDataSource())));
        reads.setReadOnly(true);
        reads.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        var dump = HeldTransaction.holdIn(
                reads, owner, () -> owner.queryForObject("SELECT count(*) FROM person_data_request", Long.class));
        try {
            UUID request = admit();
            personData.run(request);
            assertThat(request(request).getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
        } finally {
            commit(dump);
        }
    }

    @Test
    void shouldStopAtTheLimitWithNothingErasedAndFinishAfterAResume() throws Exception {
        var writer = HeldTransaction.holdIn(transactions, jdbc, this::writeProfile);
        UUID request = admit();
        personData.run(request);
        passTheLimit(request);
        double failures =
                meters.counter(CoreMetrics.PERSON_DATA_ERASURE_FAILURES).count();

        personData.run(request);

        var stopped = request(request);
        assertThat(stopped.getState()).isEqualTo(PersonDataRequest.State.FAILED);
        assertThat(stopped.getFailureCode()).isEqualTo(PersonDataOpenWrites.NOT_ENDED);
        assertThat(stopped.getCompletedJson()).as("no store has a receipt").isEqualTo("{}");
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM identity_restriction WHERE active_request_id=? AND kind='ERASED'",
                        Long.class,
                        request))
                .as("the restriction stays")
                .isPositive();
        assertThat(meters.counter(CoreMetrics.PERSON_DATA_ERASURE_FAILURES).count())
                .isGreaterThan(failures);

        commit(writer);
        personData.requestErasure(request, administrator(), false, false);
        assertThat(request(request).getOpenWritesBound())
                .as("a resume starts a new wait")
                .isNull();
        personData.run(request);
        assertComplete(request, "provider_user", 1);
    }

    @Test
    void shouldStopAtTheLimitOfATransactionThatHasOnlyReadAndFinishAfterAResume() throws Exception {
        var oldSnapshot = new TransactionTemplate(transactionManager);
        oldSnapshot.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        var reader = HeldTransaction.holdIn(
                oldSnapshot,
                jdbc,
                () -> assertThat(erasedPeople.erased(provider, nativeId)).isFalse(),
                this::writeProfile);
        UUID request = admit();
        personData.run(request);
        assertThat(request(request).getWaitingFor()).isEqualTo(PersonDataRequest.WaitingFor.OPEN_WRITES);

        assertThat(OpenWritesWait.holdUp(
                        request,
                        requests,
                        transactions,
                        applicationJdbc,
                        Duration.ZERO,
                        meters.counter(CoreMetrics.PERSON_DATA_ERASURE_FAILURES)))
                .as("the pass ends")
                .isTrue();

        var stopped = request(request);
        assertThat(stopped.getState()).isEqualTo(PersonDataRequest.State.FAILED);
        assertThat(stopped.getFailureCode()).isEqualTo(PersonDataOpenWrites.NOT_ENDED);
        assertThat(stopped.getCompletedJson()).as("no store has a receipt").isEqualTo("{}");

        commit(reader);
        personData.requestErasure(request, administrator(), false, false);
        personData.run(request);
        assertComplete(request, "provider_user", 1);
    }

    /**
     * The pass reads the stopped request, so it begins no wait, and then queues for the copy fence behind a Resume. The
     * Resume starts a new wait. The pass must not select again without it, also when another pass has begun it.
     */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldNotSelectAgainBeforeTheWaitOfAResumeThatCameWhileThePassQueuedForTheFence(boolean begun)
            throws Exception {
        UUID request = admit();
        jdbc.update(
                "UPDATE person_data_request SET state='FAILED',failure_code=? WHERE id=?",
                PersonDataOpenWrites.NOT_ENDED,
                request);
        long administrator = administrator();
        Runnable capture = () -> jdbc.execute("SELECT pg_advisory_xact_lock_shared(2165,1)");
        var writer = HeldTransaction.holdIn(
                transactions, jdbc, () -> jdbc.queryForObject("SELECT pg_current_xact_id()::text", String.class));
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var first = HeldTransaction.holdIn(transactions, jdbc, capture);
            var resume = executor.submit(
                    OrganizationJobs.capture(() -> personData.requestErasure(request, administrator, false, false)));
            awaitFenceWaiters(1);
            var second = executor.submit(
                    OrganizationJobs.captureCall(() -> HeldTransaction.holdIn(transactions, jdbc, capture)));
            awaitFenceWaiters(2);
            var pass = executor.submit(OrganizationJobs.capture(() -> personData.run(request)));
            awaitFenceWaiters(3);
            commit(first);
            resume.get(30, TimeUnit.SECONDS);
            // The second capture keeps the pass from the fence.
            var capturing = second.get(30, TimeUnit.SECONDS);
            if (begun) personData.run(request);
            assertThat(request(request).getOpenWritesBound() != null).isEqualTo(begun);
            commit(capturing);
            pass.get(30, TimeUnit.SECONDS);

            assertThat(request(request).getState()).isEqualTo(PersonDataRequest.State.ERASING);
            assertThat(request(request).getSelectedAgainAt()).isNull();
        } finally {
            commit(writer);
        }

        personData.run(request);
        assertThat(request(request).getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
    }

    /** Until that many sessions wait for the copy fence. PostgreSQL grants it in the order of the requests. */
    private void awaitFenceWaiters(int sessions) {
        await().atMost(Duration.ofSeconds(10))
                .pollInterval(Duration.ofMillis(20))
                .until(() -> Objects.equals(
                        sessions,
                        jdbc.queryForObject(
                                "SELECT count(*) FROM pg_locks WHERE NOT granted AND locktype='advisory'"
                                        + " AND classid=2165 AND objid=1 AND database=(SELECT oid FROM pg_database"
                                        + " WHERE datname=current_database())",
                                Integer.class)));
    }

    @Test
    void shouldSelectAgainWithoutAWaitInARecovery() throws Exception {
        UUID request = admit();
        transactions.executeWithoutResult(status -> {
            // As a restore brings it: the row is there, and its writer read no restriction.
            jdbc.execute("SET LOCAL session_replication_role = 'replica'");
            writeProfile();
        });
        var open = HeldTransaction.holdIn(
                transactions, jdbc, () -> jdbc.queryForObject("SELECT pg_current_xact_id()::text", String.class));
        try {
            personData.runRecovery(request, new PersonDataReplyDeletions.Evidence(Set.of(), Set.of()));
            assertComplete(request, "provider_user", 1);
        } finally {
            commit(open);
        }
    }

    private UUID admit() {
        return Objects.requireNonNull(transactions.execute(status -> admitInTransaction()));
    }

    /** As an account deletion admits it: with the account in {@code DELETING}. */
    private UUID admitInTransaction() {
        UUID request =
                Objects.requireNonNull(personData.admitAccountErasure(account)).getId();
        deletion.startErasureOnce(account);
        return request;
    }

    /** The writes of a provider sync that read no restriction. */
    private void sync(long milestone, long repository) {
        assertThat(erasedPeople.erased(provider, nativeId)).isFalse();
        writeMilestone(milestone, repository);
        jdbc.update(
                "INSERT INTO github.repository_collaborator(repository_id,user_id,permission) VALUES (?,?,'WRITE')",
                repository,
                userId());
    }

    private boolean erasedMilestone(long milestone) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT creator_id IS NULL AND title='Erased work' FROM github.milestone WHERE id=?",
                Boolean.class,
                milestone));
    }

    private long collaborations(long repository) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT count(*) FROM github.repository_collaborator WHERE repository_id=?", Long.class, repository));
    }

    private void passTheLimit(UUID request) {
        jdbc.update(
                "UPDATE person_data_request SET waiting_since=waiting_since-make_interval(secs=>?) WHERE id=?",
                PersonDataOpenWrites.LIMIT.toSeconds(),
                request);
    }

    private static void commit(HeldTransaction held) throws Exception {
        held.commitAfter(CompletableFuture.completedFuture(null));
    }

    private long administrator() {
        var administrator = new Account("Administrator");
        administrator.setOrganizationAdmin(true);
        return Objects.requireNonNull(accounts.saveAndFlush(administrator).getId());
    }

    private PersonDataRequest request(UUID id) {
        return requests.findById(id).orElseThrow();
    }

    private void assertComplete(UUID request, String store, int count) {
        assertThat(request(request).getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
        assertThat(count(request, store))
                .as("the request's own receipt counts the late row")
                .isEqualTo(Integer.toString(count));
    }

    private @Nullable String count(UUID request, String store) {
        return jdbc.queryForObject(
                "SELECT (completed_json::jsonb)->?->>'count' FROM person_data_request WHERE id=?",
                String.class,
                store,
                request);
    }

    private void writeProfile() {
        users.upsertUser(
                nativeId,
                provider,
                login(),
                "Late Writer",
                "",
                "",
                ProviderUser.Type.USER.name(),
                "late@example.com",
                null,
                null);
    }

    private void writeMilestone(long id, long repository) {
        new SchemaRowSeeder(jdbc)
                .insert(
                        "github.milestone",
                        Map.of(
                                "id",
                                id,
                                "native_id",
                                id,
                                "server_id",
                                provider,
                                "repository_id",
                                repository,
                                "title",
                                "Words of the person",
                                "creator_id",
                                userId()));
    }

    private long userId() {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT id FROM provider_user WHERE server_id=? AND native_number=?", Long.class, provider, nativeId));
    }

    private long profiles() {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT count(*) FROM provider_user WHERE server_id=? AND native_number=? AND login=?",
                Long.class,
                provider,
                nativeId,
                login()));
    }

    private String login() {
        return "late-writer-" + nativeId;
    }

    private void seedCommentThatIsStillBeingSent() {
        var owner = PostgreSQLTestContainer.ownerJdbc();
        long workspace =
                Objects.requireNonNull(owner.queryForObject("""
                INSERT INTO workspace(organization_id,display_name,slug,status,created_at)
                SELECT organization_id,'Team',?,'ACTIVE',now() FROM account WHERE id=? RETURNING id
                """, Long.class, "open-writes-" + nativeId, account));
        long item = Objects.requireNonNull(
                owner.queryForObject("""
                INSERT INTO item(workspace_id,kind,server_id,source_tool,native_id)
                VALUES (?,'github.repository',?,'GITHUB',?) RETURNING id
                """, Long.class, workspace, provider, Long.toString(nativeId())));
        new PersonErasureAllStoresFixture(jdbc, 970600L).seedFeedbackDelivery(workspace, item, account);
        assertThat(owner.update(
                        "UPDATE send_intent SET state='ATTEMPTING' WHERE workspace_id=? AND intent_key=?",
                        workspace,
                        Long.toString(account)))
                .isOne();
    }

    private long repository() {
        long id = nativeId();
        return Objects.requireNonNull(jdbc.queryForObject("""
                INSERT INTO github.repository(native_id,server_id,name,name_with_owner,is_private,is_archived,is_disabled,
                  html_url,visibility)
                VALUES (?,?,'repo',?,false,false,false,'https://example.com/repo','PUBLIC') RETURNING id
                """, Long.class, id, provider, "team/open-writes-" + id));
    }

    private static long nativeId() {
        return ThreadLocalRandom.current().nextLong(1_000_000_000L, 9_000_000_000L);
    }
}
