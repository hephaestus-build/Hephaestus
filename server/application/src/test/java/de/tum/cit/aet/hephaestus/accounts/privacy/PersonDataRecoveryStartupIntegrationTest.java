package de.tum.cit.aet.hephaestus.accounts.privacy;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.account.restore.RestoreHolds;
import de.tum.cit.aet.hephaestus.context.actions.outbox.ActionExecutor;
import de.tum.cit.aet.hephaestus.context.actions.outbox.ActionTestSupport;
import de.tum.cit.aet.hephaestus.context.actions.outbox.RestoreBarrier;
import de.tum.cit.aet.hephaestus.context.actions.outbox.RestoreCheckStore;
import de.tum.cit.aet.hephaestus.platform.runtime.RuntimeRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationContext;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer.TestDatabase;
import java.nio.file.Files;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.web.server.context.WebServerInitializedEvent;
import org.springframework.context.ApplicationContext;
import org.springframework.context.ApplicationListener;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.event.ContextRefreshedEvent;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Starts the whole server with the profiles that the restore guide sets. The production profile brings its startup
 * guards, and its required settings carry the names that the chart sets.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Tag("integration")
@ActiveProfiles({"test", "prod", "erasure-recovery"})
@TestPropertySource(
        properties = {
            RuntimeRole.SERVER_PROPERTY + "=true",
            "DATABASE_URL=postgresql://localhost:5432/test",
            "DATABASE_USERNAME=test",
            "DATABASE_PASSWORD=test",
            "APPLICATION_HOST_URL=https://hephaestus.example.org",
            "HEPHAESTUS_AUTH_ISSUER=https://hephaestus.example.org",
            "HEPHAESTUS_AUTH_STATE_COOKIE_KEY=MDEyMzQ1Njc4OTAxMjM0NTY3ODkwMTIzNDU2Nzg5MDE=",
            "HEPHAESTUS_TRUSTED_PROXIES=127\\.0\\.0\\.1",
            // The test container has no TLS, and the restored database already has the production schema.
            "hephaestus.database.allow-insecure-remote=true",
            "spring.liquibase.enabled=true"
        })
@Import(PersonDataRecoveryStartupIntegrationTest.Ordering.class)
class PersonDataRecoveryStartupIntegrationTest {
    private static final UUID FIRST = UUID.randomUUID();
    private static final UUID SECOND = UUID.randomUUID();

    @Autowired
    private PersonDataRecovery recovery;

    @Autowired
    private Observed observed;

    @Autowired
    private Environment environment;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private ActionExecutor executor;

    @Autowired
    private ApplicationContext server;

    @DynamicPropertySource
    static void restoredDatabase(DynamicPropertyRegistry registry) throws Exception {
        var source = PostgreSQLTestContainer.createApplicationDatabase("before_erasure");
        var rows = PostgreSQLTestContainer.ownerJdbc(source);
        rows.update("""
                INSERT INTO organization (id, host, name, first_organization) VALUES
                (501, 'hephaestus.example.org', 'First', true), (502, 'second.example.org', 'Second', false)
                """);
        rows.update("""
                INSERT INTO account (organization_id, id, display_name, primary_email, primary_email_verified_at)
                SELECT organization.id, organization.id * 10 + people.number, people.name, people.email, now()
                FROM organization CROSS JOIN (VALUES
                    (1, 'Remove', 'same@example.org'), (2, 'Keep', 'keep@example.org')
                ) AS people(number, name, email) WHERE organization.id IN (501, 502)
                """);
        for (long owner : new long[] {501, 502}) {
            UUID id = owner == 501 ? FIRST : SECOND;
            rows.update("""
                    INSERT INTO agent_action (organization_id, id, kind, lane_key, idempotency_key, delivery_key,
                        state, payload, max_attempts, next_attempt_at, created_at, updated_at, wanted, seen)
                    VALUES (?, ?, 'EMAIL', ?, ?, ?, 'ADMITTED', '{}'::jsonb,
                        3, now(), now(), now(), 'PRESENT', 'NOTHING')
                    """, owner, id, "lane:" + id, "key:" + id, "delivery:" + id);
        }
        var postgres = PostgreSQLTestContainer.getInstance();
        String file = "/tmp/recovery-" + UUID.randomUUID() + ".dump";
        var point = Objects.requireNonNull(rows.queryForObject("SELECT clock_timestamp()", Timestamp.class))
                .toInstant();
        var dump =
                postgres.execInContainer("pg_dump", "-U", postgres.getUsername(), "-Fc", "-f", file, "before_erasure");
        assertThat(dump.getExitCode()).as(dump.getStderr()).isZero();

        // The journal is outside the backup. The second account of each organization stays active.
        String content = Objects.requireNonNull(rows.queryForObject("""
            WITH removed AS (
                UPDATE account SET status='DELETED', deleted_at=now(), primary_email=NULL, primary_email_verified_at=NULL
                WHERE id IN (5011, 5021) RETURNING id, organization_id
            ), recorded AS (
                INSERT INTO privacy_journal(organization_id, entry_id, kind, refs)
                SELECT organization_id, gen_random_uuid(), 'ACCOUNT_ERASED', jsonb_build_object('accountId', id)
                FROM removed RETURNING *
            )
            SELECT jsonb_build_object('version', 1, 'restorePoint', CAST(? AS text), 'noLaterFacts', false,
                'facts', jsonb_agg(jsonb_build_object('organizationId', organization_id, 'entryId', entry_id,
                    'kind', kind, 'refs', refs)))::text FROM recorded
            """, String.class, point.toString()));
        var target = PostgreSQLTestContainer.createDatabase("restored_organizations");
        var restore = postgres.execInContainer(
                "pg_restore",
                "-U",
                postgres.getUsername(),
                "--single-transaction",
                "-d",
                "restored_organizations",
                file);
        assertThat(restore.getExitCode()).as(restore.getStderr()).isZero();
        assertThat(postgres.execInContainer("rm", file).getExitCode()).isZero();
        PostgreSQLTestContainer.applyDatabaseRoles("restored_organizations");
        var restored = PostgreSQLTestContainer.ownerJdbc(target);
        assertThat(restored.queryForObject(
                        "SELECT count(*) FROM account WHERE primary_email='same@example.org'", Long.class))
                .isEqualTo(2L);
        var directory = Files.createTempDirectory("erasure-recovery-startup-");
        directory.toFile().deleteOnExit();
        var manifest = Files.writeString(directory.resolve("manifest.json"), content);
        manifest.toFile().deleteOnExit();
        var application = PostgreSQLTestContainer.asApplication(target);
        var owner = PostgreSQLTestContainer.asOwner(target);
        registry.add("spring.datasource.url", application::jdbcUrl);
        registry.add("spring.datasource.username", application::username);
        registry.add("spring.datasource.password", application::password);
        registry.add("spring.liquibase.user", owner::username);
        registry.add("spring.liquibase.password", owner::password);
        registry.add("hephaestus.privacy.recovery-manifest", manifest::toString);
    }

    @Test
    void shouldRecoverBothErasuresWithoutRemovingOtherAccounts(@Autowired OrganizationJobs jobs) {
        assertThat(jobs.all()).extracting(OrganizationContext::id).containsExactly(501L, 502L);
        for (var organization : jobs.all()) {
            organization
                    .bind()
                    .run(() -> transactions.executeWithoutResult(status -> {
                        assertThat(jdbc.queryForList("""
                    SELECT id FROM account WHERE status='DELETED' AND primary_email IS NULL ORDER BY id
                    """, Long.class)).containsExactly(organization.id() * 10 + 1);
                        assertThat(jdbc.queryForList("""
                    SELECT id FROM account WHERE status='ACTIVE' AND primary_email='keep@example.org' ORDER BY id
                    """, Long.class)).containsExactly(organization.id() * 10 + 2);
                        assertThat(jdbc.queryForList("""
                    SELECT (refs->>'accountId')::bigint FROM privacy_journal WHERE kind='ACCOUNT_ERASED'
                    """, Long.class))
                                .isNotEmpty()
                                .containsOnly(organization.id() * 10 + 1);
                    }));
        }
    }

    @Test
    void shouldKeepBothOrganizationsOnHoldUntilTheLastCheckEvenAfterARestart(
            @Autowired OrganizationJobs jobs,
            @Autowired RestoreCheckStore checks,
            @Autowired RestoreBarrier barrier,
            @Autowired RestoreHolds holds) {
        var hosts = jobs.all();
        var first = hosts.getFirst().bind();
        var second = hosts.getLast().bind();
        var raised = barrier.lastHeldSince().orElseThrow();
        first.run(() -> finishCheck(FIRST));
        assertThat(first.call(() -> checks.confirm(raised, () -> {}))).isFalse();

        holds.stop();
        recovery.stop();
        recovery.start();
        holds.start();

        assertThat(barrier.lastHeldSince()).contains(raised);
        // Only the owner reads an event without an organization.
        var owner = PostgreSQLTestContainer.ownerJdbc(
                new TestDatabase(environment.getRequiredProperty("spring.datasource.url"), "", ""));
        assertThat(owner.queryForList("""
                SELECT event.details::jsonb ->> 'heldSince' FROM auth_event event JOIN restore_barrier hold
                    ON hold.held_since = event.occurred_at
                WHERE event.organization_id IS NULL AND event.event_type = 'RESTORE_HOLD_RAISED'
                    AND event.acting_account_id IS NULL AND event.result = 'SUCCESS'
                """, String.class))
                .singleElement()
                .satisfies(time -> assertThat(Instant.parse(time)).isEqualTo(raised));
        assertThat(first.call(() -> checks.confirm(raised, () -> {}))).isFalse();
        first.run(() ->
                assertThat(ActionTestSupport.claim(server, executor, FIRST)).isEmpty());
        second.run(() -> {
            assertThat(ActionTestSupport.claim(server, executor, SECOND)).isEmpty();
            finishCheck(SECOND);
            assertThat(checks.confirm(raised, () -> {})).isTrue();
        });
        first.run(() ->
                assertThat(ActionTestSupport.claim(server, executor, FIRST)).isPresent());
        second.run(() ->
                assertThat(ActionTestSupport.claim(server, executor, SECOND)).isPresent());
    }

    private void finishCheck(UUID action) {
        OrganizationJobs.noWorkspace()
                .run(() -> transactions.executeWithoutResult(
                        status -> assertThat(jdbc.update("""
                UPDATE agent_action SET restore_outcome = 'ABSENT', check_after = NULL
                WHERE workspace_id IS NULL AND id = ? AND restore_outcome = 'PENDING' AND attempts = 0
                """, action)).isOne()));
    }

    @Test
    void shouldBindTheRecoveryProfileAndCompleteBeforeSchedulersAndConsumersStart() {
        assertThat(environment.matchesProfiles("prod & erasure-recovery")).isTrue();
        assertThat(recovery.isRunning()).isTrue();
        assertThat(observed.beforeRequests()).isTrue();
        assertThat(observed.beforeSchedulers()).isTrue();
        assertThat(observed.beforeConsumers()).isTrue();
    }

    private record Observed(
            AtomicBoolean beforeRequests, AtomicBoolean beforeSchedulers, AtomicBoolean beforeConsumers) {}

    @TestConfiguration(proxyBeanMethods = false)
    static class Ordering {
        @Bean
        Observed observed() {
            return new Observed(new AtomicBoolean(), new AtomicBoolean(), new AtomicBoolean());
        }

        @Bean
        ApplicationListener<WebServerInitializedEvent> beforeRequests(
                PersonDataRecovery recovery, RestoreHolds holds, Observed observed) {
            return event -> observed.beforeRequests().set(recovery.isRunning() && holds.isRunning());
        }

        @Bean
        ApplicationListener<ContextRefreshedEvent> beforeSchedulers(
                PersonDataRecovery recovery, RestoreHolds holds, Observed observed) {
            return event -> observed.beforeSchedulers().set(recovery.isRunning() && holds.isRunning());
        }

        @Bean
        ApplicationListener<ApplicationReadyEvent> beforeConsumers(
                PersonDataRecovery recovery, RestoreHolds holds, Observed observed) {
            return event -> observed.beforeConsumers().set(recovery.isRunning() && holds.isRunning());
        }
    }
}
