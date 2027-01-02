package de.tum.cit.aet.hephaestus.context.actions.outbox;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.platform.persistence.TimeOrderedIds;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.platform.tenancy.TenancyBypass;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import jakarta.persistence.EntityManagerFactory;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Duration;
import java.util.UUID;
import java.util.function.Consumer;
import org.hibernate.SessionFactory;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.jpa.repository.support.JpaRepositoryFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

class ActionUnknownKindIntegrationTest extends BaseIntegrationTest {
    private static final String FUTURE_KIND = "FUTURE_KIND";
    private static final long WORKSPACE_ID = 997_950L;
    private static final Duration LEASE = Duration.ofMinutes(2);

    @Autowired
    private EntityManagerFactory entityManagerFactory;

    @Autowired
    private ActionKinds kinds;

    /** The outbox on the owner's connection. */
    private record Outbox(JdbcTemplate sql, AgentActionRepository actions, RestoreBarrierRepository barrier) {

        UUID admitted(String kind, String payload, String lane, String due, String expires) {
            return admitted(kind, payload, lane, "key:" + lane + ":" + TimeOrderedIds.next(), due, expires);
        }

        UUID admitted(String kind, String payload, String lane, String key, String due, String expires) {
            UUID id = TimeOrderedIds.next();
            sql.update(
                    """
                    INSERT INTO agent_action (id, workspace_id, kind, operation, lane_key, idempotency_key, delivery_key, state, payload,
                      attempts, max_attempts, next_attempt_at, expires_at, created_at, updated_at, wanted, seen)
                    VALUES (?, ?, ?, ?, ?, ?, 'v0:' || gen_random_uuid(), 'ADMITTED', CAST(? AS jsonb), 0, 3, now() + CAST(? AS interval),
                      now() + CAST(? AS interval), now(), now(), 'PRESENT', 'NOTHING')
                    """,
                    id,
                    WORKSPACE_ID,
                    kind,
                    kind.equals("WORK_COMMENT") ? "POST" : null,
                    lane,
                    key,
                    payload,
                    due,
                    expires);
            return id;
        }
    }

    @Test
    void shouldClaimAndCountAKnownActionBesideAnUnknownOne() throws SQLException {
        inRolledBackTransaction(outbox -> {
            String lane = "lane:" + UUID.randomUUID();
            UUID unknown = outbox.admitted(FUTURE_KIND, "{}", lane, "-2 minutes", "1 day");
            UUID sameLane = outbox.admitted("EMAIL", "{}", lane, "-1 minute", "1 day");
            UUID separate = outbox.admitted("EMAIL", "{}", lane + ":separate", "-1 minute", "1 day");
            assertThat(outbox.actions().backlog(kinds.names().toArray(String[]::new)))
                    .anySatisfy(row -> assertThat(row.getKind()).isEqualTo("EMAIL"))
                    .noneSatisfy(row -> assertThat(row.getKind()).isEqualTo(FUTURE_KIND));

            assertThat(outbox.actions()
                            .claim(
                                    1000,
                                    LEASE.toSeconds(),
                                    kinds.atMostOnce().toArray(String[]::new),
                                    kinds.names().toArray(String[]::new)))
                    .extracting(AgentActionRepository.LeaseRow::getId)
                    .contains(separate)
                    .doesNotContain(unknown, sameLane);
            assertThat(outbox.actions().claimById(unknown, LEASE.toSeconds(), kinds.names()))
                    .isEmpty();
            assertThat(outbox.sql().queryForMap("SELECT state, attempts FROM agent_action WHERE id=?", unknown))
                    .containsEntry("state", "ADMITTED")
                    .containsEntry("attempts", 0);
        });
    }

    @Test
    void shouldLiftTheBarrierWithAnUnknownActionStillInItsLane() throws SQLException {
        inRolledBackTransaction(outbox -> {
            UUID unknown = outbox.admitted(FUTURE_KIND, "{}", "lane:" + UUID.randomUUID(), "-1 minute", "1 day");
            var heldSince = outbox.barrier().raise(null);
            outbox.barrier().mark(heldSince, kinds.names().toArray(String[]::new));
            outbox.sql().update("""
                    UPDATE agent_action SET restore_outcome='REPEATS', check_after=NULL
                    WHERE restore_outcome='PENDING' AND workspace_id IS DISTINCT FROM ?
                    """, WORKSPACE_ID);
            // A lift also waits for each live lease, and the classes before this one leave theirs in the shared
            // database.
            outbox.sql().update("""
                    UPDATE agent_action SET leased_until=clock_timestamp()
                    WHERE state='EXECUTING' AND workspace_id IS DISTINCT FROM ?
                    """, WORKSPACE_ID);
            assertThat(outbox.barrier().lift()).isOne();
            assertThat(outbox.sql().queryForMap("SELECT state, restore_outcome FROM agent_action WHERE id=?", unknown))
                    .containsEntry("state", "ADMITTED")
                    .containsEntry("restore_outcome", "NOT_DECODED");
        });
    }

    @Test
    void shouldDeleteAnEndedEmailPastRetention() throws SQLException {
        inRolledBackTransaction(outbox -> {
            UUID email = TimeOrderedIds.next();
            String lane = "retention:" + email;
            outbox.sql().update("""
                    INSERT INTO agent_action (id,workspace_id,kind,lane_key,idempotency_key,delivery_key,state,
                        stop_reason,attempts,max_attempts,next_attempt_at,ended_at,created_at,updated_at,wanted,seen)
                    VALUES (?, ?, 'EMAIL', ?, ?, ?, 'DONE', 'COMPLETED', 1, 3,
                        now(), now()-interval '400 days', now()-interval '401 days', now()-interval '400 days',
                        'PRESENT', 'PRESENT')
                    """, email, WORKSPACE_ID, lane, lane, "v0:" + email);

            outbox.actions().deleteEndedBefore(WORKSPACE_ID, 30);

            assertThat(outbox.sql().queryForList("SELECT id FROM agent_action WHERE id=?", UUID.class, email))
                    .isEmpty();
        });
    }

    // Closing the bypass scope is the operation; its binding is intentionally unread.
    @SuppressWarnings("try")
    private void inRolledBackTransaction(Consumer<Outbox> body) throws SQLException {
        var owner = PostgreSQLTestContainer.owner();
        try (Connection connection = DriverManager.getConnection(owner.jdbcUrl(), owner.username(), owner.password())) {
            connection.setAutoCommit(false);
            try (var session = entityManagerFactory
                    .unwrap(SessionFactory.class)
                    .withOptions()
                    .connection(connection)
                    .openSession()) {
                var transaction = session.beginTransaction();
                try {
                    var sql = new JdbcTemplate(new SingleConnectionDataSource(connection, true));
                    // A held lock must fail this test; it must not wait for the task's timeout.
                    sql.execute("SET LOCAL lock_timeout = '30s'");
                    sql.queryForObject(
                            "SELECT set_config('hephaestus.organization_id', ?, true)",
                            String.class,
                            Long.toString(OrganizationJobs.requireCurrent().id()));
                    sql.execute("ALTER TABLE agent_action DROP CONSTRAINT ck_agent_action_kind");
                    sql.update(
                            """
                            INSERT INTO workspace (id, slug, display_name, account_login, account_type, status)
                            VALUES (?, ?, 'Unknown kind', ?, 'ORG', 'ACTIVE')
                            """,
                            WORKSPACE_ID,
                            "unknown-kind-" + UUID.randomUUID(),
                            "unknown-kind-" + UUID.randomUUID());
                    var repositories = new JpaRepositoryFactory(session);
                    var repository = repositories.getRepository(AgentActionRepository.class);
                    // The repository has no Spring proxy here, so nothing opens the scope that each of its
                    // WorkspaceAgnostic methods opens in production.
                    try (var ignored = TenancyBypass.open("outbox statements of an unknown kind")) {
                        body.accept(new Outbox(
                                sql, repository, repositories.getRepository(RestoreBarrierRepository.class)));
                    }
                } finally {
                    transaction.rollback();
                }
            }
        }
    }
}
