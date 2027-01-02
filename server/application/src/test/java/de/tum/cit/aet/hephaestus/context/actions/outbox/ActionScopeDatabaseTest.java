package de.tum.cit.aet.hephaestus.context.actions.outbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.TestDatabaseCleanup;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

@Tag("database")
@ExtendWith(TestDatabaseCleanup.class)
class ActionScopeDatabaseTest {
    @Test
    void leasesAndCountsStayInTheOrganizationAndOnlyTheBoundOwnerOpensTheAction() {
        var database = TestDatabaseCleanup.createMigratedDatabase("action_scope");
        var owner = PostgreSQLTestContainer.ownerJdbc(database);
        owner.execute("""
                INSERT INTO organization (id, host, name) VALUES (1, 'one.example.test', 'One'), (2, 'two.example.test', 'Two');
                INSERT INTO workspace (id, organization_id, display_name, slug, status, created_at) VALUES
                    (90, 1, 'First', 'first', 'ACTIVE', now()), (91, 1, 'Second', 'second', 'ACTIVE', now()),
                    (92, 2, 'Third', 'third', 'ACTIVE', now());
                INSERT INTO agent_action (organization_id, id, workspace_id, kind, lane_key, idempotency_key, delivery_key,
                    state, payload, max_attempts, next_attempt_at, created_at, updated_at, wanted, seen,
                    expires_at, restore_barrier_at, restore_outcome, check_after)
                SELECT org, gen_random_uuid(), ws, 'EMAIL',
                    CASE WHEN label IN ('first','second','instance') THEN 'same-key' ELSE label END,
                    label, 'v0:' || label, 'ADMITTED', '{}'::jsonb,
                    3, now(), now() - interval '1 day', now(), 'PRESENT', 'NOTHING',
                    CASE WHEN label LIKE 'expired%' THEN now() - interval '1 minute' END,
                    CASE WHEN label = 'check2' THEN now() - interval '1 day' WHEN label = 'check1' THEN now() END,
                    CASE WHEN label LIKE 'check%' THEN 'PENDING' END,
                    CASE WHEN label LIKE 'check%' THEN now() END
                FROM (VALUES (1,90,'first'), (1,91,'second'), (1,NULL,'instance'), (2,92,'another'),
                             (1,90,'expired1'), (2,92,'expired2'), (1,91,'check1'), (2,92,'check2')) rows(org,ws,label)
                """);
        var app = PostgreSQLTestContainer.asApplication(database);
        try (var source = new SingleConnectionDataSource(app.jdbcUrl(), app.username(), app.password(), true)) {
            var jdbc = new JdbcTemplate(source);
            jdbc.execute("SET hephaestus.organization_id = '1'");
            assertThatThrownBy(() -> jdbc.queryForList("SELECT payload FROM agent_action"))
                    .isInstanceOf(DataAccessException.class)
                    .rootCause()
                    .hasMessageContaining("no workspace is bound");
            assertThat(jdbc.queryForObject("SELECT actions FROM public.action_backlog(ARRAY['EMAIL'])", Long.class))
                    .isEqualTo(5L);
            assertThat(jdbc.queryForList(
                            "SELECT * FROM public.stale_agent_actions('{}', ARRAY['EMAIL'], 10)", UUID.class))
                    .containsExactly(id(owner, "expired1"));
            assertThat(jdbc.queryForList("SELECT * FROM public.suppressible_actions(ARRAY['EMAIL'], 10)", UUID.class))
                    .containsExactly(id(owner, "check1"));
            assertThat(jdbc.queryForObject("SELECT public.oldest_pending_action_check()", Long.class))
                    .isBetween(0L, 3600L);
            assertThat(jdbc.queryForList("SELECT * FROM public.claim_action_checks(10, 60, ARRAY['EMAIL'])"))
                    .singleElement()
                    .satisfies(row -> assertThat(row)
                            .containsOnlyKeys("id", "workspace_id", "token")
                            .containsEntry("id", id(owner, "check1"))
                            .containsEntry("workspace_id", 91L));
            var leases = jdbc.queryForList("SELECT * FROM public.claim_agent_actions(10, 60, '{}', ARRAY['EMAIL'])");
            assertThat(leases)
                    .hasSize(3)
                    .allSatisfy(row -> assertThat(row).containsOnlyKeys("id", "workspace_id", "epoch"));
            assertThat(leases)
                    .extracting(row -> row.get("id"))
                    .containsExactlyInAnyOrder(id(owner, "first"), id(owner, "second"), id(owner, "instance"));
            assertThat(jdbc.queryForList("SELECT * FROM public.action_place(?)", id(owner, "another")))
                    .isEmpty();
            jdbc.execute("SET hephaestus.owner_workspace = '90'");
            assertThat(jdbc.queryForObject(
                            "SELECT public.action_lane_available(a) FROM agent_action a WHERE a.idempotency_key='first'",
                            Boolean.class))
                    .isTrue();
            assertThat(jdbc.queryForList("SELECT id FROM agent_action WHERE state='EXECUTING'", UUID.class))
                    .containsExactly(id(owner, "first"));
            jdbc.execute("SET hephaestus.owner_workspace = '0'");
            assertThat(jdbc.queryForList("SELECT id FROM agent_action", UUID.class))
                    .containsExactly(id(owner, "instance"));
            assertThat(owner.queryForList(
                            "SELECT id FROM agent_action WHERE organization_id=2 AND (attempts<>0 OR checks<>0)"))
                    .isEmpty();
            insertBlockedLane(owner);
            assertThat(jdbc.queryForObject("SELECT lanes FROM public.blocked_action_lanes()", Long.class))
                    .isZero();
            assertThat(jdbc.queryForList("SELECT * FROM public.last_action_attempt('WORK_COMMENT')"))
                    .isEmpty();
            jdbc.execute("SET hephaestus.organization_id = '2'");
            assertThat(jdbc.queryForObject("SELECT lanes FROM public.blocked_action_lanes()", Long.class))
                    .isOne();
            assertThat(jdbc.queryForList("SELECT state FROM public.last_action_attempt('WORK_COMMENT')", String.class))
                    .containsExactly("UNCERTAIN");
        }
    }

    private static void insertBlockedLane(JdbcTemplate owner) {
        owner.execute("""
                INSERT INTO agent_action (organization_id, id, workspace_id, kind, operation, lane_key, idempotency_key,
                    delivery_key, state, payload, attempts, max_attempts, next_attempt_at, created_at, updated_at, wanted,
                    seen, ended_at, write_started_at, stop_reason)
                SELECT 2, id, 92, 'WORK_COMMENT', 'POST', 'work-target:92:issue', label, 'v0:' || label,
                    CASE WHEN blocked THEN 'ADMITTED' ELSE 'UNCERTAIN' END,
                    CASE WHEN blocked THEN '{"copyLane":true}'::jsonb END, CASE WHEN blocked THEN 0 ELSE 1 END,
                    3, now(), now(), now(), 'PRESENT', CASE WHEN blocked THEN 'NOTHING' ELSE 'UNKNOWN' END,
                    CASE WHEN NOT blocked THEN now() END, CASE WHEN NOT blocked THEN now() END,
                    CASE WHEN NOT blocked THEN 'WRITE_UNCONFIRMED' END
                FROM (VALUES ('00000000-0000-0000-0000-000000000001'::uuid, 'uncertain', false),
                             ('00000000-0000-0000-0000-000000000002'::uuid, 'blocked', true)) pair(id,label,blocked)
                """);
    }

    private static UUID id(JdbcTemplate owner, String key) {
        return owner.queryForList("SELECT id FROM agent_action WHERE idempotency_key=?", UUID.class, key)
                .getFirst();
    }
}
