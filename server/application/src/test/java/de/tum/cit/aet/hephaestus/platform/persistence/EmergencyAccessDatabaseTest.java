package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.TestDatabaseCleanup;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

@Tag("database")
@ExtendWith(TestDatabaseCleanup.class)
class EmergencyAccessDatabaseTest {
    @Test
    void onlyAnActiveGrantForThisActorAndTeamOpensTheRouteAndAdmitsAnAuditEntry() {
        var database = TestDatabaseCleanup.createMigratedDatabase("emergency_access");
        var owner = PostgreSQLTestContainer.ownerJdbc(database);
        owner.execute("""
                INSERT INTO organization (id, host, name, first_organization) VALUES
                    (1, 'one.example.test', 'Course', true), (2, 'two.example.test', 'Course', false),
                    (3, 'three.example.test', 'Course', false);
                INSERT INTO account (organization_id,id,display_name,app_role) VALUES
                    (1,41,'Sam','APP_ADMIN'), (1,42,'Alex','APP_ADMIN'), (3,43,'Lee','USER');
                INSERT INTO workspace (organization_id,id,display_name,slug,status,created_at) VALUES
                    (1,101,'Team','project','ACTIVE',now()), (2,102,'Team','project','ACTIVE',now());
                """);
        var app = PostgreSQLTestContainer.asApplication(database);
        try (var source = new SingleConnectionDataSource(app.jdbcUrl(), app.username(), app.password(), true)) {
            var jdbc = new JdbcTemplate(source);
            jdbc.execute("SET hephaestus.organization_id = '1'");
            assertThatThrownBy(() -> jdbc.execute("SELECT public.active_instance_admin(41,1)"))
                    .isInstanceOf(DataAccessException.class)
                    .hasStackTraceContaining("permission denied for function active_instance_admin");
            assertThatThrownBy(() -> jdbc.execute("SELECT public.remove_organization_passkeys(2)"))
                    .isInstanceOf(DataAccessException.class)
                    .hasStackTraceContaining("permission denied for function remove_organization_passkeys");
            String route = "SELECT grant_id FROM emergency_route(102,41)";
            assertThat(jdbc.queryForList(route, Long.class)).isEmpty();
            owner.execute("""
                    INSERT INTO emergency_access (id,workspace_id,instance_admin_id,reason,started_at,expires_at,ended_at)
                    VALUES (10,101,41,'Other team',now(),now()+interval '1 hour',NULL),
                        (11,102,41,'Expired',now()-interval '2 hours',now()-interval '1 hour',NULL),
                        (12,102,41,'Ended',now(),now()+interval '1 hour',now()),
                        (13,102,42,'Other admin',now(),now()+interval '1 hour',NULL),
                        (15,102,43,'Other organization',now(),now()+interval '1 hour',NULL);
                    """);
            assertThat(jdbc.queryForList(route, Long.class)).isEmpty();
            owner.execute("""
                    INSERT INTO emergency_access (id,workspace_id,instance_admin_id,reason,started_at,expires_at)
                    VALUES (14,102,41,'Repair',now(),now()+interval '1 hour')
                    """);
            assertThat(jdbc.queryForList(route, Long.class)).containsExactly(14L);
            assertThat(jdbc.queryForList("SELECT id FROM workspace", Long.class))
                    .containsExactly(101L);
            jdbc.execute("SET hephaestus.organization_id = '3'");
            jdbc.execute("SET hephaestus.owner_workspace = '102'");
            assertThat(jdbc.queryForList(route, Long.class)).isEmpty();
            // Only the first organization has instance admins. So an erasure visits the others for its accounts alone.
            String outsider = "SELECT grant_id FROM emergency_route(102,43)";
            assertThat(jdbc.queryForList(outsider, Long.class)).isEmpty();
            assertThatThrownBy(() -> owner.execute("UPDATE account SET app_role='APP_ADMIN' WHERE id=43"))
                    .isInstanceOf(DataAccessException.class)
                    .hasStackTraceContaining("Only the first organization has instance administrators.");
            String names = "SELECT name FROM emergency_actors(102)";
            assertThat(jdbc.queryForList(names, String.class)).isEmpty();
            jdbc.execute("SET hephaestus.organization_id = '2'");
            assertThat(jdbc.queryForList(outsider, Long.class)).isEmpty();
            assertThat(jdbc.queryForList(names, String.class)).containsExactlyInAnyOrder("Sam", "Alex", "Lee");
            assertThat(jdbc.queryForList("SELECT name FROM emergency_actors(101)", String.class))
                    .isEmpty();
            owner.execute("UPDATE account SET status='DELETING' WHERE id=42");
            assertThat(jdbc.queryForList(names, String.class)).containsExactlyInAnyOrder("Sam", "Lee");
            String audit = """
                    INSERT INTO auth_event(workspace_id,acting_account_id,event_type,result,elevated_via_instance_admin,emergency_access_id)
                    VALUES (102,41,'WORKSPACE_ELEVATION','SUCCESS',true,?)
                    """;
            assertThatThrownBy(() -> jdbc.update(audit, 13L))
                    .isInstanceOf(DataAccessException.class)
                    .hasStackTraceContaining("row-level security");
            assertThat(jdbc.update(audit, 14L)).isOne();
            owner.execute("UPDATE account SET app_role='USER' WHERE id=41");
            assertThat(jdbc.queryForList(route, Long.class)).isEmpty();
            owner.execute("UPDATE account SET app_role='APP_ADMIN' WHERE id=41");
            owner.execute("UPDATE emergency_access SET ended_at=now() WHERE id=14");
            assertThatThrownBy(() -> jdbc.update(audit, 14L))
                    .isInstanceOf(DataAccessException.class)
                    .hasStackTraceContaining("row-level security");
            jdbc.execute("SET hephaestus.organization_id = '1'");
            assertThat(jdbc.queryForList(route, Long.class)).isEmpty();
        }
    }
}
