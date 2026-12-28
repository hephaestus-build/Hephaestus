package de.tum.cit.aet.hephaestus.delivery.action;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.platform.persistence.TimeOrderedIds;
import de.tum.cit.aet.hephaestus.platform.tenancy.TenancyBypass;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import jakarta.persistence.EntityManagerFactory;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;
import org.hibernate.SessionFactory;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.jpa.repository.support.JpaRepositoryFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import tools.jackson.databind.ObjectMapper;

class ActionUnknownKindIntegrationTest extends BaseIntegrationTest {
    private static final String FUTURE_KIND = "FUTURE_KIND";
    private static final long WORKSPACE_ID = 997_950L;
    private static final Duration LEASE = Duration.ofMinutes(2);

    @Autowired
    private EntityManagerFactory entityManagerFactory;

    @Autowired
    private ObjectMapper mapper;

    @Autowired
    private List<ActionAdapter> adapters;

    /** The outbox on the owner's connection. */
    private record Outbox(JdbcTemplate sql, ActionStore store, ActionAdmission admission) {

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
    void shouldRejectAnUnknownActionKindBeforeAnAdapterRuns() throws SQLException {
        inRolledBackTransaction(outbox -> {
            UUID id = outbox.admitted(FUTURE_KIND, "{}", "lane:" + UUID.randomUUID(), "-1 minute", "1 day");
            assertThatThrownBy(() -> outbox.store().claim(id, LEASE, outbox.admission()))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining(FUTURE_KIND);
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
                                sql,
                                new ActionStore(repository, mapper, new SimpleMeterRegistry()),
                                ActionAdmission.of(adapters)));
                    }
                } finally {
                    transaction.rollback();
                }
            }
        }
    }
}
