package de.tum.cit.aet.hephaestus.accounts.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountFeature;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountFeatureRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.jwt.IssuedJwt;
import de.tum.cit.aet.hephaestus.accounts.auth.jwt.IssuedJwtRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.platform.logging.ShippedLogEncoder;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.TestUserFactory;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.UserRepository;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.ObjectMapper;

class AccountHardDeleteSweeperIntegrationTest extends BaseIntegrationTest {

    private static final String TOMBSTONE_DISPLAY_NAME = "deleted-account";

    @Autowired
    private AccountHardDeleteSweeper sweeper;

    @Autowired
    private AccountRepository accountRepository;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private AccountFeatureRepository accountFeatureRepository;

    @Autowired
    private IdentityRepository identityRepository;

    @Autowired
    private IssuedJwtRepository issuedJwtRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private UserRepository users;

    /** The same clock the sweeper reads — fixtures are positioned relative to it. */
    @Autowired
    private Clock clock;

    @Autowired
    private AccountService accountService;

    @BeforeEach
    void cleanState() {
        databaseTestUtils.cleanDatabase();
    }

    @Test
    void sweepNow_deletingAccount_purgesChildrenClearsPiiAndFlipsToDeleted() {
        Account account = newAccount("Ada Lovelace", "ada@example.com");
        account.setTimeZone("Europe/Berlin");
        Long id = persistedId(accountRepository.save(account).getId());
        seedChildRows(id);
        markDeleting(id, clock.instant());

        assertThat(childRowCounts(id))
                .as("precondition: all four child tables seeded")
                .containsExactly(1, 1, 1, 1);

        // Act
        int purged = sweeper.sweepNow();

        // Assert: return count + every observable side effect.
        assertThat(purged).as("exactly one deleting account was purged").isEqualTo(1);

        Account tombstone = accountRepository.findById(id).orElseThrow();
        assertThat(tombstone.getStatus())
                .as("status flipped to terminal DELETED")
                .isEqualTo(Account.Status.DELETED);
        assertThat(tombstone.getDisplayName()).as("display_name tombstoned").isEqualTo(TOMBSTONE_DISPLAY_NAME);
        assertThat(tombstone.getPrimaryEmail()).as("primary_email PII cleared").isNull();
        assertThat(tombstone.getPrimaryEmailVerifiedAt())
                .as("email-verified PII cleared")
                .isNull();
        assertThat(tombstone.getTimeZone()).as("time zone cleared").isNull();

        assertThat(childRowCounts(id))
                .as("all personal/auth child rows are gone (account_feature, identity,"
                        + " issued_jwt, account_export)")
                .containsExactly(0, 0, 0, 0);
    }

    @Test
    void shouldPurgeAnAccountAsSoonAsItsOwnerDeletesIt() {
        Account account = newAccount("Grace Hopper", "grace@example.com");
        Long id = persistedId(account.getId());
        seedChildRows(id);

        accountService.softDelete(id);

        // No sweep runs here: the purge follows the committed deletion on its own.
        await().atMost(Duration.ofSeconds(30))
                .untilAsserted(() -> assertThat(
                                accountRepository.findById(id).orElseThrow().getStatus())
                        .isEqualTo(Account.Status.DELETED));
        assertThat(accountRepository.findById(id).orElseThrow().getPrimaryEmail())
                .isNull();
        assertThat(childRowCounts(id)).containsExactly(0, 0, 0, 0);
    }

    @Test
    void shouldRecordTheDeletionOutsideTheDatabaseWhenItsOwnerDeletesIt() {
        Long id = persistedId(
                newAccount("Katherine Johnson", "katherine@example.com").getId());
        Logger logger = (Logger) LoggerFactory.getLogger(AccountDeletionRecord.class);
        ListAppender<ILoggingEvent> records = new ListAppender<>();
        records.start();
        logger.addAppender(records);
        try {
            accountService.softDelete(id);

            // The operator keeps and queries the record as shipped, so assert its JSON, not the Logback event.
            await().atMost(Duration.ofSeconds(30))
                    .untilAsserted(() -> assertThat(records.list.stream()
                                    .map(record -> new ObjectMapper()
                                            .readTree(ShippedLogEncoder.encode(record))
                                            .get("context"))
                                    .filter(context -> context.at("/event/name")
                                            .asString("")
                                            .equals("account.deleted"))
                                    .filter(context -> context.at("/account/id").asLong() == id)
                                    .toList())
                            .singleElement()
                            .satisfies(context -> assertThat(
                                            context.at("/account/id").isNumber())
                                    .isTrue()));
        } finally {
            logger.detachAppender(records);
            records.stop();
        }
    }

    @Test
    void sweepNow_alreadyDeleted_isNeverReselected_andSweepIsIdempotent() {
        Account account = newAccount("Alan Turing", "alan@example.com");
        Long id = persistedId(account.getId());
        seedChildRows(id);
        markDeleting(id, clock.instant());

        // First sweep purges it.
        assertThat(sweeper.sweepNow()).isEqualTo(1);
        assertThat(accountRepository.findById(id).orElseThrow().getStatus()).isEqualTo(Account.Status.DELETED);

        // Second sweep: the DELETED tombstone is no longer DELETING, so it is not re-selected.
        int second = sweeper.sweepNow();

        assertThat(second)
                .as("re-running the sweep over a DELETED tombstone is a no-op")
                .isZero();
        // The tombstone is unchanged and its children stay gone.
        Account tombstone = accountRepository.findById(id).orElseThrow();
        assertThat(tombstone.getStatus()).isEqualTo(Account.Status.DELETED);
        assertThat(tombstone.getDisplayName()).isEqualTo(TOMBSTONE_DISPLAY_NAME);
        assertThat(childRowCounts(id)).containsExactly(0, 0, 0, 0);
    }

    @Test
    void sweepNow_anonymizesSubjectAndImpersonatorAuditRows() {
        Account account = newAccount("Erased User", "erased@example.com");
        Long erasedId = persistedId(account.getId());
        // Row A: the erased user is the event SUBJECT. Row B: the erased user is the IMPERSONATOR
        // (acting_account_id) of an event about a different account → both must be redacted.
        seedAuthEvent(9001L, erasedId, null, "LOGIN", "203.0.113.7", "UA-A", "{\"x\":1}");
        seedAuthEvent(
                9002L,
                persistedId(newAccount("Operator", "operator@example.com").getId()),
                erasedId,
                "IMPERSONATION_BEGIN",
                "198.51.100.9",
                "UA-B",
                "{\"reason\":\"abuse\"}");
        markDeleting(erasedId, clock.instant());

        sweeper.sweepNow();

        var rows = jdbcTemplate.queryForList("SELECT event_type, result, ip_inet, user_agent, details FROM auth_event "
                + "WHERE id IN (9001,9002) ORDER BY id");
        assertThat(rows).hasSize(2);
        assertThat(rows).allSatisfy(r -> {
            assertThat(r.get("ip_inet")).as("IP redacted").isNull();
            assertThat(r.get("user_agent")).as("UA redacted").isNull();
            assertThat(r.get("details")).as("details redacted").isNull();
            assertThat(r.get("event_type")).as("skeleton kept").isNotNull();
            assertThat(r.get("result")).as("skeleton kept").isNotNull();
        });
    }

    /** A request that was already running when the erasure ended can still store its audit row. */
    @Test
    void shouldClearAnAuditRowThatARequestStoredAfterTheErasure() {
        // One erased account for each column that can name it.
        long signedIn =
                persistedId(newAccount("Erased 1", "erased-1@example.com").getId());
        long impersonator =
                persistedId(newAccount("Erased 2", "erased-2@example.com").getId());
        long settingsAdmin =
                persistedId(newAccount("Erased 3", "erased-3@example.com").getId());
        long settingsImpersonator =
                persistedId(newAccount("Erased 4", "erased-4@example.com").getId());
        long retained =
                persistedId(newAccount("Retained", "retained@example.com").getId());
        long member = persistedId(newAccount("Erased 5", "erased-5@example.com").getId());
        List.of(signedIn, impersonator, settingsAdmin, settingsImpersonator, member)
                .forEach(id -> markDeleting(id, clock.instant()));
        assertThat(sweeper.sweepNow()).isEqualTo(5);
        seedAuthEvent(9021L, signedIn, null, "LOGIN", "203.0.113.7", "UA-A", "{\"x\":1}");
        seedAuthEvent(9022L, retained, impersonator, "IMPERSONATION_BEGIN", "203.0.113.7", "UA-A", "{\"x\":1}");
        seedAuthEvent(9023L, retained, null, "LOGIN", "198.51.100.9", "UA-B", "{\"x\":1}");
        long byErased = seedConfigAuditEvent(settingsAdmin, null);
        long throughErased = seedConfigAuditEvent(retained, settingsImpersonator);
        long byRetained = seedConfigAuditEvent(retained, null);
        Long workspaceId = workspaces
                .saveAndFlush(WorkspaceTestFixtures.activeWorkspace("late-role-record"))
                .getId();
        jdbcTemplate.update("""
                INSERT INTO config_audit_event(occurred_at, workspace_id, actor_kind, actor_account_id, entity_type,
                    entity_id, action, changed_keys, new_value)
                VALUES (now(), ?, 'USER', ?, 'WORKSPACE_ROLE', ?, 'UPDATED', ARRAY['hidden'], '{"hidden":true}')
                """, workspaceId, retained, Long.toString(member));

        sweeper.sweepNow();

        assertThat(jdbcTemplate.queryForList("""
                SELECT id FROM auth_event WHERE id IN (9021, 9022, 9023)
                   AND (account_id = ? OR acting_account_id = ? OR ip_inet IS NOT NULL OR user_agent IS NOT NULL
                     OR details IS NOT NULL)
                """, Long.class, signedIn, impersonator))
                .containsExactly(9023L);
        assertThat(jdbcTemplate.queryForList(
                        """
                SELECT id FROM config_audit_event WHERE id IN (?, ?, ?)
                   AND (actor_account_id = ? OR acting_account_id = ? OR old_value IS NOT NULL OR new_value IS NOT NULL)
                """, Long.class, byErased, throughErased, byRetained, settingsAdmin, settingsImpersonator))
                .containsExactly(byRetained);
        // The role record keeps who made the change and what changed.
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT entity_id FROM config_audit_event WHERE workspace_id = ? AND actor_account_id = ?"
                                + " AND new_value IS NOT NULL",
                        String.class,
                        workspaceId,
                        retained))
                .isEqualTo("ERASED");
    }

    private long seedConfigAuditEvent(long actorAccountId, @Nullable Long actingAccountId) {
        return Objects.requireNonNull(jdbcTemplate.queryForObject(
                """
                INSERT INTO config_audit_event(occurred_at, actor_kind, actor_account_id, acting_account_id, entity_type,
                    entity_id, action, changed_keys, old_value, new_value)
                VALUES (now(), ?, ?, ?, 'CATALOG_PRACTICE', '1', 'UPDATED', ARRAY['name'], '{"name":"Test"}'::jsonb,
                    '{"name":"Tests"}'::jsonb)
                RETURNING id
                """, Long.class, actingAccountId == null ? "USER" : "IMPERSONATED", actorAccountId, actingAccountId));
    }

    @Test
    void shouldRedactAViewOfTheErasedUserWhenTheViewPredatesTheirSignIn() {
        Long erasedId = persistedId(
                newAccount("Viewed user", "viewed-erased@example.com").getId());
        var provider = provider();
        var viewed = users.saveAndFlush(TestUserFactory.createUser(77_777L, "viewed-erased", provider));
        var retained = users.saveAndFlush(TestUserFactory.createUser(66_666L, "viewed-retained", provider));
        long operator = persistedId(newAccount("Viewer", "viewer@example.com").getId());
        seedUserView(9012L, operator, persistedId(viewed.getId()), "{\"reason\":\"Before sign-in\"}");
        seedUserView(9011L, operator, persistedId(retained.getId()), "{\"reason\":\"Another user\"}");
        Identity linkedLater = new Identity();
        linkedLater.setAccount(accountRepository.findById(erasedId).orElseThrow());
        linkedLater.setProviderId(persistedId(provider.getId()));
        linkedLater.setProviderUserKey("77777");
        identityRepository.save(linkedLater);
        markDeleting(erasedId, clock.instant());

        sweeper.sweepNow();

        assertThat(jdbcTemplate.queryForObject("SELECT details::text FROM auth_event WHERE id = 9012", String.class))
                .isNull();
        assertThat(jdbcTemplate.queryForObject("SELECT details::text FROM auth_event WHERE id = 9011", String.class))
                .contains("Another user");
    }

    @Test
    void shouldEraseProductSubmissionsWhenAccountIsPurged() {
        Long erasedId = persistedId(
                newAccount("Erased", "erased-submissions@example.com").getId());
        Long retainedId = persistedId(
                newAccount("Retained", "retained-submissions@example.com").getId());
        UUID erasedFeedback = seedProductFeedback(erasedId);
        UUID retainedFeedback = seedProductFeedback(retainedId);
        markDeleting(erasedId, clock.instant());

        sweeper.sweepNow();

        assertThat(jdbcTemplate.queryForList(
                        "SELECT id FROM product_feedback WHERE id IN (?, ?)",
                        UUID.class,
                        erasedFeedback,
                        retainedFeedback))
                .as("the erased account's feedback is gone and another account's is untouched")
                .containsExactly(retainedFeedback);
        assertThat(accountRepository.findById(erasedId).orElseThrow().getStatus())
                .isEqualTo(Account.Status.DELETED);
    }

    private UUID seedProductFeedback(Long accountId) {
        UUID id = UUID.randomUUID();
        jdbcTemplate.update(
                "INSERT INTO product_feedback (id, account_id, kind, message, app_version,"
                        + " created_at, submission_minute) VALUES (?, ?, 'FEEDBACK', 'Personal"
                        + " submission', 'test', now(), now())",
                id,
                accountId);
        return id;
    }

    private void seedUserView(long id, long actingAccountId, long viewedActorId, String details) {
        jdbcTemplate.update(
                "INSERT INTO auth_event (id, occurred_at, acting_account_id, viewed_actor_id,"
                        + " event_type, result, details) VALUES (?, now(), ?, ?, 'USER_VIEW',"
                        + " 'SUCCESS', CAST(? AS jsonb))",
                id,
                actingAccountId,
                viewedActorId,
                details);
    }

    private void seedAuthEvent(
            long id,
            @Nullable Long accountId,
            @Nullable Long actingAccountId,
            String eventType,
            String ip,
            String userAgent,
            String details) {
        jdbcTemplate.update(
                "INSERT INTO auth_event (id, occurred_at, account_id, acting_account_id,"
                        + " event_type, result, ip_inet, user_agent, details) VALUES (?, now(), ?, ?,"
                        + " ?, 'SUCCESS', CAST(? AS inet), ?, CAST(? AS jsonb))",
                id,
                accountId,
                actingAccountId,
                eventType,
                ip,
                userAgent,
                details);
    }

    private IdentityProvider provider() {
        return providers
                .findByTypeAndServerUrl(IdentityProviderType.GITHUB, "https://github.com")
                .orElseGet(() -> providers.saveAndFlush(
                        new IdentityProvider(IdentityProviderType.GITHUB, "https://github.com")));
    }

    /** Persists a real ACTIVE account via the production repository. */
    private Account newAccount(String displayName, String email) {
        Account account = new Account(displayName);
        account.setPrimaryEmail(email);
        account.setPrimaryEmailVerifiedAt(clock.instant());
        return accountRepository.save(account);
    }

    /** Persists one row in each child table that the sweeper purges, using real owned entities. */
    private void seedChildRows(Long accountId) {
        accountFeatureRepository.save(new AccountFeature(accountId, "notification_access"));

        Identity link = new Identity();
        link.setAccount(accountRepository.findById(accountId).orElseThrow());
        link.setProviderId(persistedId(provider().getId()));
        link.setProviderUserKey(Long.toString(100_000L + accountId));
        identityRepository.save(link);

        IssuedJwt jwt = new IssuedJwt(
                UUID.randomUUID(), accountId, clock.instant(), clock.instant().plus(Duration.ofHours(1)));
        issuedJwtRepository.save(jwt);

        PostgreSQLTestContainer.ownerJdbc().update("INSERT INTO account_export(account_id) VALUES (?)", accountId);
    }

    /**
     * Drives the account into the DELETING state with a chosen {@code deleted_at}. Mirrors what
     * {@code AccountService.softDelete} writes (status + deleted_at), but with explicit timing so
     * the fixture can sit either side of the cooldown cutoff deterministically.
     */
    private void markDeleting(Long accountId, Instant deletedAt) {
        Account account = accountRepository.findById(accountId).orElseThrow();
        account.startDeletion(deletedAt);
        accountRepository.save(account);
    }

    // Read JDBC deletion results from the database rather than the persistence context.
    private List<Integer> childRowCounts(Long accountId) {
        return List.of(
                count("account_feature", accountId),
                count("identity", accountId),
                count("issued_jwt", accountId),
                Objects.requireNonNull(PostgreSQLTestContainer.ownerJdbc()
                        .queryForObject(
                                "SELECT count(*) FROM account_export WHERE account_id = ?", Integer.class, accountId)));
    }

    private int count(String table, Long accountId) {
        Integer n = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM " + table + " WHERE account_id = ?", Integer.class, accountId);
        return n == null ? 0 : n;
    }

    private static long persistedId(@Nullable Long id) {
        assertNotNull(id);
        return id;
    }
}
