package de.tum.cit.aet.hephaestus.accounts.privacy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataWriteFence;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.platform.security.ScmOrigin;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.SchemaRowSeeder;
import de.tum.cit.aet.hephaestus.testconfig.TestUserFactory;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.UserRepository;
import de.tum.cit.aet.hephaestus.work.spi.SourceSuppressions;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

class NativePersonDataWriteFenceIntegrationTest extends BaseIntegrationTest {
    @Autowired
    private PersonDataWriteFence fence;

    @Autowired
    private IdentityRestrictionService suppression;

    @Autowired
    private SourceSuppressions sources;

    @Autowired
    private PersonDataRequestRepository requests;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private UserRepository users;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private IdentityRepository identityRows;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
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
        assertThatThrownBy(() -> tx.executeWithoutResult(status -> fence.holdForErasure(identities)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("READ_COMMITTED");
        assertThatThrownBy(() -> tx.executeWithoutResult(
                        status -> assertThat(fence.holdForWrite(identities)).isTrue()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("READ_COMMITTED");
    }

    @Test
    void shouldSuppressAProviderAliasRegisteredAfterErasureWithoutMatchingAnotherInstanceOrPerson() {
        databaseTestUtils.cleanDatabase();
        var original = providers.saveAndFlush(
                new IdentityProvider(IdentityProviderType.GITLAB, "https://late-alias.example.test"));
        databaseTestUtils.erase(Objects.requireNonNull(original.getId()), "42", "");
        // Every provider row is created through the source namespaces, which copy the restrictions of its aliases.
        long aliasId = Objects.requireNonNull(new TransactionTemplate(transactions)
                .execute(status -> namespaces.createIdentityProvider(
                        IdentityProviderType.GITLAB, "HTTPS://LATE-ALIAS.EXAMPLE.TEST:443/")));
        var alias = providers.findById(aliasId).orElseThrow();
        var otherInstance = providers.saveAndFlush(
                new IdentityProvider(IdentityProviderType.GITLAB, "https://late-alias.example.test:8443"));
        var otherType = providers.saveAndFlush(
                new IdentityProvider(IdentityProviderType.GITHUB, "https://late-alias.example.test"));
        var targetActor = TestUserFactory.createUser(42L, "target-login", alias);
        targetActor.setName("Same display");
        var target = users.saveAndFlush(targetActor);
        var otherActor = TestUserFactory.createUser(84L, "other-login", alias);
        otherActor.setName("Same display");
        var other = users.saveAndFlush(otherActor);
        long targetAccountId = accountId(target);
        long otherAccountId = accountId(other);
        assertThat(suppression.isSuppressed(Objects.requireNonNull(alias.getId()), "42", null))
                .isTrue();
        assertThat(suppression.isAccountSuppressed(targetAccountId)).isTrue();
        assertThat(suppression.isAccountSuppressed(otherAccountId)).isFalse();
        assertThat(suppression.isSuppressed(Objects.requireNonNull(otherInstance.getId()), "42", null))
                .isFalse();
        assertThat(suppression.isSuppressed(Objects.requireNonNull(otherType.getId()), "42", null))
                .isFalse();
        var seed = new SchemaRowSeeder(jdbc);
        long workspaceId = Objects.requireNonNull(workspaces
                .saveAndFlush(WorkspaceTestFixtures.activeWorkspace("late-alias-source"))
                .getId());
        seed.insert(
                "repository",
                Map.of(
                        "id",
                        812202L,
                        "provider_id",
                        alias.getId(),
                        "native_id",
                        812202L,
                        "name",
                        "source",
                        "name_with_owner",
                        "team/source"));
        seed.insert(
                "repository_to_monitor",
                Map.of("id", 812203L, "native_id", 812202L, "workspace_id", workspaceId, "generated_paths", "[]"));
        seed.insert(
                "connection",
                Map.of(
                        "id",
                        812204L,
                        "workspace_id",
                        workspaceId,
                        "kind",
                        "GITLAB",
                        "state",
                        "ACTIVE",
                        "gitlab_group_id",
                        42L,
                        "server_url",
                        alias.getServerUrl(),
                        "origin",
                        ScmOrigin.of(alias.getServerUrl()).orElseThrow(),
                        "config",
                        "{\"mode\":\"GITLAB\"}"));
        seed.insert(
                "issue",
                Map.of(
                        "id",
                        812205L,
                        "provider_id",
                        alias.getId(),
                        "native_id",
                        812205L,
                        "repository_id",
                        812202L,
                        "author_id",
                        target.getId(),
                        "issue_type",
                        "ISSUE",
                        "number",
                        12L,
                        "state",
                        "OPEN"));
        assertThat(jdbc.queryForMap("SELECT author_id, authored_text_erased FROM issue WHERE id = 812205"))
                .as("a stored item names no person whom the alias restricts (#6208)")
                .containsEntry("author_id", null)
                .containsEntry("authored_text_erased", true);
        assertThat(sources.isSuppressed(workspaceId, "scm.issue", 812205L)).isTrue();
        assertThat(sources.isSuppressed(-1L, "scm.issue", 812205L)).isFalse();
        new TransactionTemplate(transactions).executeWithoutResult(status -> {
            assertThat(fence.holdForAccountWrite(otherAccountId)).isTrue();
            assertThat(fence.holdForAccountWrite(targetAccountId)).isFalse();
        });
    }

    @Test
    void shouldCopyAnErasureToAnAliasThatExistedWhenTheErasureWasAdmitted() {
        String host = "early-" + UUID.randomUUID() + ".example.test";
        var original = providers.saveAndFlush(new IdentityProvider(IdentityProviderType.GITLAB, "https://" + host));
        var alias = providers.saveAndFlush(new IdentityProvider(
                IdentityProviderType.GITLAB, "HTTPS://" + host.toUpperCase(Locale.ROOT) + ":443/"));
        var otherInstance =
                providers.saveAndFlush(new IdentityProvider(IdentityProviderType.GITLAB, "https://" + host + ":8443"));
        var identity = new PersonIdentity(Objects.requireNonNull(original.getId()), "42", null);
        var request = requests.saveAndFlush(new PersonDataRequest());

        new TransactionTemplate(transactions).executeWithoutResult(status -> {
            fence.holdForErasure(List.of(identity));
            suppression.suppress(new PersonScope(null, List.of(identity), List.of()), request.getId(), false, false);
        });

        assertThat(jdbc.queryForObject(
                        "SELECT active_request_id FROM identity_restriction"
                                + " WHERE provider_id=? AND provider_user_key='42' AND provider_team_id='' AND kind='ERASED'",
                        UUID.class,
                        alias.getId()))
                .as("the alias carries the restriction and the request that owns it")
                .isEqualTo(request.getId());
        assertThat(suppression.isSuppressed(Objects.requireNonNull(alias.getId()), "42", null))
                .isTrue();
        assertThat(suppression.isSuppressed(Objects.requireNonNull(otherInstance.getId()), "42", null))
                .isFalse();
    }

    /** Two different paths on one host are two instances; a bare origin and a path are one (#6185). */
    @Test
    void shouldCopyAnErasureToTheBareOriginButNeverToAnotherPathOnTheSameHost() {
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
            fence.holdForErasure(List.of(identity));
            suppression.suppress(new PersonScope(null, List.of(identity), List.of()), request.getId(), false, false);
        });

        assertThat(suppression.isSuppressed(Objects.requireNonNull(bareOrigin.getId()), "42", null))
                .as("login registration stores the bare origin of the same instance")
                .isTrue();
        assertThat(suppression.isAccountSuppressed(otherAccount)).isFalse();
        assertThat(suppression.isSuppressed(Objects.requireNonNull(instanceB.getId()), "42", null))
                .as("another path on the same host is another instance, whose person 42 is someone else")
                .isFalse();
    }

    @Test
    void shouldCopyAnErasureToAnAliasCreatedAfterIt() {
        String host = "created-" + UUID.randomUUID() + ".example.test";
        var original = providers.saveAndFlush(new IdentityProvider(IdentityProviderType.GITLAB, "https://" + host));
        databaseTestUtils.erase(Objects.requireNonNull(original.getId()), "42", "");

        long alias = Objects.requireNonNull(new TransactionTemplate(transactions)
                .execute(status -> namespaces.createIdentityProvider(
                        IdentityProviderType.GITLAB, "HTTPS://" + host.toUpperCase(Locale.ROOT) + ":443/")));

        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM identity_restriction"
                                + " WHERE provider_id=? AND provider_user_key='42' AND provider_team_id='' AND kind='ERASED'",
                        Long.class,
                        alias))
                .isEqualTo(1L);
        assertThat(suppression.isSuppressed(alias, "42", null)).isTrue();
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
            var writer = executor.submit(() -> new TransactionTemplate(transactions).executeWithoutResult(status -> {
                assertThat(fence.holdForWrite(identities)).isTrue();
                admitted.countDown();
                waitFor(release);
                jdbc.update("UPDATE \"user\" SET name='Admitted" + " profile' WHERE id=?", user.getId());
            }));
            assertThat(admitted.await(10, TimeUnit.SECONDS)).isTrue();
            var eraser = executor.submit(() -> new TransactionTemplate(transactions).execute(status -> {
                eraserPid.set(
                        Objects.requireNonNull(jdbc.queryForObject("SELECT" + " pg_backend_pid()", Integer.class)));
                fence.holdForErasure(identities);
                return jdbc.queryForObject(
                        "SELECT count(*) FROM \"user\"" + " WHERE id=? AND" + " name='Admitted profile'",
                        Long.class,
                        user.getId());
            }));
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
        var alias = providers.saveAndFlush(new IdentityProvider(IdentityProviderType.SLACK, "HTTPS://SLACK.COM:443/"));
        var aliasIdentity = new PersonIdentity(Objects.requireNonNull(alias.getId()), "UFENCE", "T1");
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var eraser = executor.submit(() -> new TransactionTemplate(transactions).executeWithoutResult(status -> {
                fence.holdForErasure(identities);
                locked.countDown();
                waitFor(release);
                suppression.suppress(new PersonScope(null, identities, List.of()), request.getId(), false, false);
            }));
            assertThat(locked.await(10, TimeUnit.SECONDS)).isTrue();
            var writer = executor.submit(() -> new TransactionTemplate(transactions).execute(status -> {
                writerPid.set(
                        Objects.requireNonNull(jdbc.queryForObject("SELECT" + " pg_backend_pid()", Integer.class)));
                return fence.holdForWrite(List.of(aliasIdentity));
            }));
            try {
                await().atMost(Duration.ofSeconds(10)).until(() -> waitingForLock(writerPid.get()));
                assertThat(writer.isDone()).isFalse();
            } finally {
                release.countDown();
            }
            eraser.get(10, TimeUnit.SECONDS);
            assertThat(writer.get(10, TimeUnit.SECONDS)).isFalse();
            new TransactionTemplate(transactions)
                    .executeWithoutResult(status -> assertThat(fence.holdForWrite(
                                    List.of(new PersonIdentity(aliasIdentity.providerId(), identity.subject(), "T2"))))
                            .isTrue());
            assertThat(jdbc.queryForList(
                            "SELECT provider_team_id FROM identity_restriction WHERE provider_id=? AND provider_user_key=?",
                            String.class,
                            aliasIdentity.providerId(),
                            identity.subject()))
                    .as("the alias carries the restriction of the erased Slack team only")
                    .containsExactly("T1");
        } finally {
            release.countDown();
            // The erasure copied its restriction to the alias row; a Slack row other than https://slack.com must not
            // outlive this test, or every later Slack identity resolves to it and is refused.
            jdbc.update("DELETE FROM identity_restriction WHERE provider_id=?", aliasIdentity.providerId());
            providers.deleteById(aliasIdentity.providerId());
        }
        assertThat(providers.findById(aliasIdentity.providerId())).isEmpty();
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

    private long accountId(User user) {
        TestUserFactory.ensureAccountForUser(accounts, identityRows, user);
        return Objects.requireNonNull(identityRows
                .findActiveByProviderSubject(
                        user.getProviderId(), user.getNativeId().toString(), null)
                .orElseThrow()
                .getAccount()
                .getId());
    }
}
