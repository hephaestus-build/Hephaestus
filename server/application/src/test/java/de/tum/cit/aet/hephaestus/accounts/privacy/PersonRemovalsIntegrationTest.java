package de.tum.cit.aet.hephaestus.accounts.privacy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import com.google.errorprone.annotations.Immutable;
import de.tum.cit.aet.hephaestus.accounts.account.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.context.entities.actors.scm.ProviderUser;
import de.tum.cit.aet.hephaestus.context.entities.actors.scm.ProviderUserRepository;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SourceSuppressions;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.platform.privacy.IdentityRestrictionService;
import de.tum.cit.aet.hephaestus.platform.privacy.PersonDataRequest;
import de.tum.cit.aet.hephaestus.platform.privacy.PersonDataRequestRepository;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.platform.security.ScmOrigin;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import de.tum.cit.aet.hephaestus.testconfig.SchemaRowSeeder;
import de.tum.cit.aet.hephaestus.testconfig.TestUserFactory;
import de.tum.cit.aet.hephaestus.testconfig.WorkFixtures;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import java.sql.SQLException;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

class PersonRemovalsIntegrationTest extends BaseIntegrationTest {
    @Autowired
    private PersonRemovals removals;

    @Autowired
    private IdentityRestrictionService suppression;

    @Autowired
    private SourceSuppressions sources;

    @Autowired
    private PersonDataRequestRepository requests;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private ProviderUserRepository users;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private IdentityRepository identityRows;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    private PlatformTransactionManager transactions;

    @Autowired
    private IdentityProviderLookup.Registration namespaces;

    @Test
    void shouldRejectAnOldSnapshotForAdmissionAndFinalErasureValidation() {
        var tx = new TransactionTemplate(transactions);
        tx.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        var identities = List.of(new PersonIdentity(1L, "native-subject", null));
        assertThatThrownBy(() -> tx.executeWithoutResult(status -> removals.holdForErasure(identities)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("READ_COMMITTED");
        assertThatThrownBy(() -> tx.executeWithoutResult(
                        status -> assertThat(removals.holdForWrite(identities)).isTrue()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("READ_COMMITTED");
    }

    /** A send checks while it holds a connection, so a second one for each send could use up the pool. */
    @Test
    void shouldAnswerWhatARemovalHoldsOnTheConnectionOfAReadCommittedCaller() {
        var result = UUID.randomUUID();
        new TransactionTemplate(transactions).executeWithoutResult(status -> {
            status.setRollbackOnly();
            assertThat(removals.held(Removals.Held.CHECK, Set.of(result))).isEmpty();
            holdResult(UUID.randomUUID(), result);
            // Only the caller's own connection sees a row before its commit.
            assertThat(removals.held(Removals.Held.CHECK, Set.of(result))).containsExactly(result);
        });
    }

    @Test
    void shouldAnswerWhatARemovalHoldsNowWhenTheCallerReadsAnOlderSnapshot() {
        var result = UUID.randomUUID();
        var request = UUID.randomUUID();
        var snapshot = new TransactionTemplate(transactions);
        snapshot.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        var other = new TransactionTemplate(transactions);
        other.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        try {
            snapshot.executeWithoutResult(status -> {
                assertThat(removals.heldInSnapshot(Removals.Held.CHECK, Set.of(result)))
                        .isEmpty();
                other.executeWithoutResult(started -> holdResult(request, result));
                assertThat(removals.heldInSnapshot(Removals.Held.CHECK, Set.of(result)))
                        .isEmpty();
                assertThat(removals.held(Removals.Held.CHECK, Set.of(result))).containsExactly(result);
            });
        } finally {
            jdbc.update("DELETE FROM person_data_request WHERE id = ?", request);
        }
    }

    private void holdResult(UUID request, UUID result) {
        jdbc.update("""
                INSERT INTO person_data_request(id, state, created_at, expires_at, version, counts_json, completed_json,
                    selections_json)
                VALUES (?, 'ERASING', now(), now() + interval '1 day', 0, '{}', '{}',
                    jsonb_build_object('review_check', jsonb_build_object('rows', jsonb_build_array(
                        jsonb_build_object('columns', jsonb_build_object('id', CAST(? AS text))))))::text)
                """, request, result);
    }

    @Test
    void shouldSuppressAProviderAliasRegisteredAfterErasureWithoutMatchingAnotherInstanceOrPerson() {
        databaseTestUtils.cleanDatabase();
        var original = providers.saveAndFlush(
                new IdentityProvider(IdentityProviderType.GITHUB, "https://late-alias.example.test"));
        databaseTestUtils.erase(Objects.requireNonNull(original.getId()), "42", "");
        long aliasId = Objects.requireNonNull(new TransactionTemplate(transactions)
                .execute(status -> namespaces.registerIdentityProvider(
                        IdentityProviderType.GITHUB, "HTTPS://LATE-ALIAS.EXAMPLE.TEST:443/")));
        assertThat(aliasId).isEqualTo(original.getId());
        var alias = providers.findById(aliasId).orElseThrow();
        var otherInstance = providers.saveAndFlush(
                new IdentityProvider(IdentityProviderType.GITHUB, "https://late-alias.example.test:8443"));
        var otherType = providers.saveAndFlush(
                new IdentityProvider(IdentityProviderType.GITLAB, "https://late-alias.example.test"));
        var targetActor = TestUserFactory.createUser(42L, "target-login", alias);
        targetActor.setName("Same display");
        var target = users.saveAndFlush(targetActor);
        var otherActor = TestUserFactory.createUser(84L, "other-login", alias);
        otherActor.setName("Same display");
        var other = users.saveAndFlush(otherActor);
        long targetAccountId = accountId(target);
        long otherAccountId = accountId(other);
        assertThat(removals.isRemoved(Objects.requireNonNull(alias.getId()), "42", null))
                .isTrue();
        assertThat(removals.removedAccounts(Set.of(targetAccountId))).containsExactly(targetAccountId);
        assertThat(removals.removedAccounts(Set.of(otherAccountId))).isEmpty();
        assertThat(removals.isRemoved(Objects.requireNonNull(otherInstance.getId()), "42", null))
                .isFalse();
        assertThat(removals.isRemoved(Objects.requireNonNull(otherType.getId()), "42", null))
                .isFalse();
        var seed = new SchemaRowSeeder(jdbc);
        long workspaceId = Objects.requireNonNull(workspaces
                .saveAndFlush(WorkspaceTestFixtures.activeWorkspace("late-alias-source"))
                .getId());
        seed.insert(
                "github.repository",
                Map.of(
                        "id",
                        812202L,
                        "server_id",
                        alias.getId(),
                        "native_id",
                        812202L,
                        "name",
                        "source",
                        "name_with_owner",
                        "team/source"));
        seed.insert(
                "connection",
                Map.of(
                        "id",
                        812204L,
                        "workspace_id",
                        workspaceId,
                        "kind",
                        "GITHUB",
                        "state",
                        "ACTIVE",
                        "github_installation_id",
                        42L,
                        "server_url",
                        alias.getServerUrl(),
                        "origin",
                        ScmOrigin.of(alias.getServerUrl()).orElseThrow(),
                        "config",
                        "{\"mode\":\"GITHUB_APP\",\"enabledStreams\":[]}"));
        seed.insert(
                "github.connected_repository",
                Map.of(
                        "id",
                        812203L,
                        "native_id",
                        812202L,
                        "workspace_id",
                        workspaceId,
                        "generated_paths",
                        "[]",
                        "connection_id",
                        812204L,
                        "server_id",
                        aliasId,
                        "name_with_owner",
                        "team/source"));
        seed.insert(
                "github.issue",
                Map.of(
                        "id",
                        812205L,
                        "server_id",
                        alias.getId(),
                        "native_id",
                        812205L,
                        "repository_id",
                        812202L,
                        "author_id",
                        target.getId(),
                        "number",
                        12L,
                        "state",
                        "OPEN"));
        assertThat(jdbc.queryForMap("SELECT author_id, authored_text_erased FROM github.issue WHERE id = 812205"))
                .as("a stored item names no person whom the alias restricts (#6208)")
                .containsEntry("author_id", null)
                .containsEntry("authored_text_erased", true);
        var repository =
                WorkFixtures.supply(workspaceId, 812204L, new ItemKind(ItemKind.GITHUB_REPOSITORY), "812202", null);
        var issue = WorkFixtures.supply(
                workspaceId, 812204L, new ItemKind(ItemKind.GITHUB_ISSUE), "812205", repository.itemId());
        long elsewhere = Objects.requireNonNull(workspaces
                .saveAndFlush(WorkspaceTestFixtures.activeWorkspace("other-source"))
                .getId());
        OrganizationJobs.workspace(workspaceId)
                .run(() -> new TransactionTemplate(transactions)
                        .executeWithoutResult(status -> assertThat(sources.isSuppressed(
                                        workspaceId, issue.kind().value(), 812205L))
                                .isTrue()));
        OrganizationJobs.workspace(elsewhere)
                .run(() -> new TransactionTemplate(transactions)
                        .executeWithoutResult(status -> assertThat(sources.isSuppressed(
                                        elsewhere, issue.kind().value(), 812205L))
                                .isFalse()));
        new TransactionTemplate(transactions).executeWithoutResult(status -> {
            assertThat(removals.holdForAccount(otherAccountId, Removals.AccountWrite.CONTENT))
                    .isTrue();
            assertThat(removals.holdForAccount(targetAccountId, Removals.AccountWrite.CONTENT))
                    .isFalse();
        });
    }

    @Test
    void shouldKeepTheErasureRequestForEverySpellingRegisteredBeforeAdmission() {
        String host = "early-" + UUID.randomUUID() + ".example.test";
        var original = providers.saveAndFlush(new IdentityProvider(IdentityProviderType.GITLAB, "https://" + host));
        var alias = providers
                .findByTypeAndServerUrl(
                        IdentityProviderType.GITLAB, "HTTPS://" + host.toUpperCase(Locale.ROOT) + ":443/")
                .orElseThrow();
        assertThat(alias.getId()).isEqualTo(original.getId());
        var otherInstance =
                providers.saveAndFlush(new IdentityProvider(IdentityProviderType.GITLAB, "https://" + host + ":8443"));
        var identity = new PersonIdentity(Objects.requireNonNull(original.getId()), "42", null);
        var request = requests.saveAndFlush(new PersonDataRequest());

        new TransactionTemplate(transactions).executeWithoutResult(status -> {
            removals.holdForErasure(List.of(identity));
            suppression.suppress(
                    new PersonScope(null, List.of(identity), List.of()), request.getId(), false, false, List.of());
        });

        assertThat(jdbc.queryForObject(
                        "SELECT active_request_id FROM identity_restriction"
                                + " WHERE server_id=? AND provider_user_key='42' AND provider_team_id='' AND kind='ERASED'",
                        UUID.class,
                        alias.getId()))
                .as("the alias carries the restriction and the request that owns it")
                .isEqualTo(request.getId());
        assertThat(removals.isRemoved(Objects.requireNonNull(alias.getId()), "42", null))
                .isTrue();
        assertThat(removals.isRemoved(Objects.requireNonNull(otherInstance.getId()), "42", null))
                .isFalse();
    }

    @Test
    void shouldEraseOnlyTheExactInstallationOnAHost() {
        String host = "paths-" + UUID.randomUUID() + ".example.test";
        var instanceA = providers.saveAndFlush(
                new IdentityProvider(IdentityProviderType.GITLAB, "https://" + host + "/gitlab-a"));
        var instanceB = providers.saveAndFlush(
                new IdentityProvider(IdentityProviderType.GITLAB, "https://" + host + "/gitlab-b/"));
        var bareOrigin = providers.saveAndFlush(new IdentityProvider(IdentityProviderType.GITLAB, "https://" + host));
        long otherAccount = accountId(users.saveAndFlush(TestUserFactory.createUser(42L, "other-path", instanceB)));
        var identity = new PersonIdentity(Objects.requireNonNull(instanceA.getId()), "42", null);
        var request = requests.saveAndFlush(new PersonDataRequest());

        new TransactionTemplate(transactions).executeWithoutResult(status -> {
            removals.holdForErasure(List.of(identity));
            suppression.suppress(
                    new PersonScope(null, List.of(identity), List.of()), request.getId(), false, false, List.of());
        });

        var same = providers
                .findByTypeAndServerUrl(
                        IdentityProviderType.GITLAB, "HTTPS://" + host.toUpperCase(Locale.ROOT) + ":443/gitlab-a/")
                .orElseThrow();
        assertThat(removals.isRemoved(Objects.requireNonNull(same.getId()), "42", null))
                .isTrue();
        assertThat(removals.isRemoved(Objects.requireNonNull(bareOrigin.getId()), "42", null))
                .isFalse();
        assertThatThrownBy(() -> new TransactionTemplate(transactions)
                        .execute(status ->
                                namespaces.registerIdentityProvider(IdentityProviderType.GITLAB, "https://" + host)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("stored provider address");
        assertThat(removals.removedAccounts(Set.of(otherAccount))).isEmpty();
        assertThat(removals.isRemoved(Objects.requireNonNull(instanceB.getId()), "42", null))
                .as("another path on the same host is another instance, whose person 42 is someone else")
                .isFalse();
    }

    @Test
    void shouldKeepAnErasureWhenTheServerIsRegisteredAgainAfterIt() {
        String host = "created-" + UUID.randomUUID() + ".example.test";
        var original = providers.saveAndFlush(new IdentityProvider(IdentityProviderType.GITLAB, "https://" + host));
        databaseTestUtils.erase(Objects.requireNonNull(original.getId()), "42", "");

        long alias = Objects.requireNonNull(new TransactionTemplate(transactions)
                .execute(status -> namespaces.registerIdentityProvider(
                        IdentityProviderType.GITLAB, "HTTPS://" + host.toUpperCase(Locale.ROOT) + ":443/")));

        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM identity_restriction"
                                + " WHERE server_id=? AND provider_user_key='42' AND provider_team_id='' AND kind='ERASED'",
                        Long.class,
                        alias))
                .isEqualTo(1L);
        assertThat(removals.isRemoved(alias, "42", null)).isTrue();
    }

    @Test
    void shouldFinishAnAdmittedWriteBeforeErasureChecksItsRows() throws Exception {
        databaseTestUtils.cleanDatabase();
        var provider =
                providers.saveAndFlush(new IdentityProvider(IdentityProviderType.GITLAB, "https://fence.example.test"));
        var user = users.saveAndFlush(TestUserFactory.createUser(42L, "target", provider));
        var identities = List.of(new PersonIdentity(Objects.requireNonNull(provider.getId()), "42", null));
        var admitted = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var eraserPid = new AtomicInteger();
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var writer = executor.submit(OrganizationJobs.capture(() -> new TransactionTemplate(transactions)
                    .executeWithoutResult(status -> {
                        assertThat(removals.holdForWrite(identities)).isTrue();
                        admitted.countDown();
                        waitFor(release);
                        jdbc.update("UPDATE provider_user SET name='Admitted" + " profile' WHERE id=?", user.getId());
                    })));
            assertThat(admitted.await(10, TimeUnit.SECONDS)).isTrue();
            var eraser = executor.submit(OrganizationJobs.captureCall(() -> new TransactionTemplate(transactions)
                    .execute(status -> {
                        eraserPid.set(Objects.requireNonNull(
                                jdbc.queryForObject("SELECT" + " pg_backend_pid()", Integer.class)));
                        removals.holdForErasure(identities);
                        return Objects.requireNonNull(jdbc.queryForObject(
                                "SELECT count(*) FROM provider_user" + " WHERE id=? AND" + " name='Admitted profile'",
                                Long.class,
                                user.getId()));
                    })));
            try {
                await().atMost(Duration.ofSeconds(10)).until(() -> waitingForLock(eraserPid.get()));
                assertThat(eraser.isDone()).isFalse();
            } finally {
                release.countDown();
            }
            writer.get(10, TimeUnit.SECONDS);
            assertThat(eraser.get(10, TimeUnit.SECONDS)).isEqualTo(1L);
        } finally {
            release.countDown();
        }
    }

    @Test
    void shouldRefuseAWaitingWriterAfterTheErasureControlCommitsWithoutMatchingAnotherSlackTeam() throws Exception {
        databaseTestUtils.cleanDatabase();
        var provider = providers.saveAndFlush(new IdentityProvider(IdentityProviderType.SLACK, "https://slack.com"));
        var identity = new PersonIdentity(Objects.requireNonNull(provider.getId()), "UFENCE", "T1");
        var identities = List.of(identity);
        var request = requests.saveAndFlush(new PersonDataRequest());
        var locked = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var writerPid = new AtomicInteger();
        var alias = providers
                .findByTypeAndServerUrl(IdentityProviderType.SLACK, "HTTPS://SLACK.COM:443/")
                .orElseThrow();
        var aliasIdentity = new PersonIdentity(Objects.requireNonNull(alias.getId()), "UFENCE", "T1");
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var eraser = executor.submit(OrganizationJobs.capture(() -> new TransactionTemplate(transactions)
                    .executeWithoutResult(status -> {
                        removals.holdForErasure(identities);
                        locked.countDown();
                        waitFor(release);
                        suppression.suppress(
                                new PersonScope(null, identities, List.of()), request.getId(), false, false, List.of());
                    })));
            assertThat(locked.await(10, TimeUnit.SECONDS)).isTrue();
            var writer = executor.submit(OrganizationJobs.captureCall(() -> new TransactionTemplate(transactions)
                    .execute(status -> {
                        writerPid.set(Objects.requireNonNull(
                                jdbc.queryForObject("SELECT" + " pg_backend_pid()", Integer.class)));
                        return removals.holdForWrite(List.of(aliasIdentity));
                    })));
            try {
                await().atMost(Duration.ofSeconds(10)).until(() -> waitingForLock(writerPid.get()));
                assertThat(writer.isDone()).isFalse();
            } finally {
                release.countDown();
            }
            eraser.get(10, TimeUnit.SECONDS);
            assertThat(writer.get(10, TimeUnit.SECONDS)).isFalse();
            new TransactionTemplate(transactions)
                    .executeWithoutResult(status -> assertThat(removals.holdForWrite(
                                    List.of(new PersonIdentity(aliasIdentity.serverId(), identity.subject(), "T2"))))
                            .isTrue());
            assertThat(jdbc.queryForList(
                            "SELECT provider_team_id FROM identity_restriction WHERE server_id=? AND provider_user_key=?",
                            String.class,
                            aliasIdentity.serverId(),
                            identity.subject()))
                    .as("the alias carries the restriction of the erased Slack team only")
                    .containsExactly("T1");
        } finally {
            release.countDown();
            jdbc.update("DELETE FROM identity_restriction WHERE server_id=?", aliasIdentity.serverId());
            providers.deleteById(aliasIdentity.serverId());
        }
        assertThat(providers.findById(aliasIdentity.serverId())).isEmpty();
    }

    /** What a writer holds after each hold: the person's lock, and how it locks the account row. */
    enum WriterHold {
        HOLD_FOR_WRITE(RowLock.NONE, (removals, person, account) -> removals.holdForWrite(List.of(person))),
        HOLD_FOR_CONTENT(
                RowLock.SHARED,
                (removals, person, account) -> removals.holdForAccount(account, Removals.AccountWrite.CONTENT)),
        HOLD_FOR_RECORD(
                RowLock.SHARED,
                (removals, person, account) -> removals.holdForAccount(account, Removals.AccountWrite.RECORD)),
        HOLD_FOR_RECORD_UPDATE(
                RowLock.EXCLUSIVE,
                (removals, person, account) -> removals.holdForAccount(account, Removals.AccountWrite.RECORD_UPDATE)),
        HOLD_BEFORE_ADMISSION(RowLock.NONE, (removals, person, account) -> {
            removals.holdBeforeAdmission(List.of(person));
            return true;
        }),
        HOLD_ACCOUNTS_BEFORE_ADMISSION(RowLock.NONE, (removals, person, account) -> {
            removals.holdAccountsBeforeAdmission(List.of(account));
            return true;
        });

        private final RowLock row;
        private final Take take;

        WriterHold(RowLock row, Take take) {
            this.row = row;
            this.take = take;
        }

        @Immutable
        private interface Take {
            boolean admits(Removals removals, PersonIdentity person, long account);
        }

        private enum RowLock {
            NONE,
            SHARED,
            EXCLUSIVE
        }
    }

    /** The second connection asks while the first one holds, and never waits longer than its short lock timeout. */
    @ParameterizedTest
    @EnumSource(WriterHold.class)
    void shouldKeepARemovalOutUntilTheWriterEnds(WriterHold hold) {
        var account = linkedAccount();
        new TransactionTemplate(transactions).executeWithoutResult(writer -> {
            assertThat(hold.take.admits(removals, account.person(), account.id()))
                    .isTrue();

            assertThat(locksInASecondConnection(() -> removals.holdForErasure(List.of(account.person()))))
                    .as("a removal starts while the writer's transaction runs")
                    .isFalse();
            assertThat(locksInASecondConnection(() -> assertThat(removals.holdForWrite(List.of(account.person())))
                            .isTrue()))
                    .as("writers about one person do not wait for each other")
                    .isTrue();
            assertThat(locksInASecondConnection(() -> lockRow(account.id(), "FOR SHARE")))
                    .as("another writer shares the account row")
                    .isEqualTo(hold.row != WriterHold.RowLock.EXCLUSIVE);
            assertThat(locksInASecondConnection(() -> lockRow(account.id(), "FOR NO KEY UPDATE")))
                    .as("another writer changes the account row")
                    .isEqualTo(hold.row == WriterHold.RowLock.NONE);
        });
        assertThat(locksInASecondConnection(() -> removals.holdForErasure(List.of(account.person()))))
                .as("the writer's locks end with its transaction")
                .isTrue();
    }

    /** The removal takes the account row while the writer waits, so the writer cannot hold that row already. */
    @ParameterizedTest
    @EnumSource(WriterHold.class)
    void shouldWaitForARemovalBeforeItLocksTheAccountRow(WriterHold hold) throws Exception {
        var account = linkedAccount();
        var tx = new TransactionTemplate(transactions);
        var removal = HeldTransaction.holdIn(
                tx,
                jdbc,
                () -> removals.holdForErasure(List.of(account.person())),
                () -> lockRow(account.id(), "FOR UPDATE NOWAIT"));
        var writer = CompletableFuture.supplyAsync(
                OrganizationJobs.captureSupplier(
                        () -> tx.execute(status -> hold.take.admits(removals, account.person(), account.id()))),
                Thread::startVirtualThread);

        removal.commitAfter(
                writer,
                () -> assertThat(writer).as("the writer waits for the removal").isNotDone());

        assertThat(writer.get(10, TimeUnit.SECONDS))
                .as("this removal wrote no restriction")
                .isTrue();
    }

    /** Each kind of write admits its own accounts, so a writer that names the wrong kind is refused or let through. */
    @Test
    void shouldAdmitTheAccountsThatTheKindOfWriteIsFor() {
        long active = linkedAccount().id();
        long unclaimed = linkedAccount().id();
        jdbc.update("UPDATE account SET status = 'UNCLAIMED' WHERE id = ?", unclaimed);
        long unlinked = linkedAccount().id();
        jdbc.update("DELETE FROM identity WHERE account_id = ?", unlinked);

        assertThat(admitted(active)).containsExactlyInAnyOrder(Removals.AccountWrite.values());
        assertThat(admitted(unclaimed)).containsExactly(Removals.AccountWrite.CONTENT);
        assertThat(admitted(unlinked))
                .containsExactly(Removals.AccountWrite.RECORD, Removals.AccountWrite.RECORD_UPDATE);
    }

    private List<Removals.AccountWrite> admitted(long account) {
        return Arrays.stream(Removals.AccountWrite.values())
                .filter(kind -> Boolean.TRUE.equals(new TransactionTemplate(transactions)
                        .execute(status -> removals.holdForAccount(account, kind))))
                .toList();
    }

    private record LinkedAccount(long id, PersonIdentity person) {}

    private LinkedAccount linkedAccount() {
        var provider = providers.saveAndFlush(new IdentityProvider(
                IdentityProviderType.GITLAB, "https://holds-" + UUID.randomUUID() + ".example.test"));
        long id = accountId(users.saveAndFlush(TestUserFactory.createUser(42L, "holds", provider)));
        return new LinkedAccount(id, new PersonIdentity(Objects.requireNonNull(provider.getId()), "42", null));
    }

    private void lockRow(long account, String mode) {
        jdbc.queryForObject("SELECT id FROM account WHERE id = ? " + mode, Long.class, account);
    }

    private boolean locksInASecondConnection(Runnable lock) {
        var second = new TransactionTemplate(transactions);
        second.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        try {
            second.executeWithoutResult(status -> {
                jdbc.execute("SET LOCAL lock_timeout = '200ms'");
                lock.run();
            });
            return true;
        } catch (DataAccessException failure) {
            if (failure.getMostSpecificCause() instanceof SQLException sql && "55P03".equals(sql.getSQLState()))
                return false;
            throw failure;
        }
    }

    private boolean waitingForLock(int pid) {
        return pid != 0
                && Boolean.TRUE.equals(jdbc.queryForObject(
                        "SELECT EXISTS(SELECT 1 FROM pg_stat_activity WHERE pid=? AND" + " wait_event='advisory')",
                        Boolean.class,
                        pid));
    }

    private static void waitFor(CountDownLatch latch) {
        try {
            if (!latch.await(15, TimeUnit.SECONDS)) throw new IllegalStateException("Test release timed out");
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(exception);
        }
    }

    private long accountId(ProviderUser user) {
        TestUserFactory.ensureAccountForUser(fixtureSql, accounts, identityRows, user);
        return Objects.requireNonNull(identityRows
                .findActiveByProviderSubject(
                        user.getServerId(), user.getNativeId().toString(), null)
                .orElseThrow()
                .getAccount()
                .getId());
    }
}
