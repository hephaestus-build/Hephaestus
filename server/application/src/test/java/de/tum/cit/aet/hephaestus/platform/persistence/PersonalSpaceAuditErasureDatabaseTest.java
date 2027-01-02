package de.tum.cit.aet.hephaestus.platform.persistence;

import static de.tum.cit.aet.hephaestus.platform.persistence.PracticeDatabase.column;
import static de.tum.cit.aet.hephaestus.platform.persistence.PracticeDatabase.execute;
import static de.tum.cit.aet.hephaestus.platform.persistence.PracticeDatabase.withHistory;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.testconfig.NativeOrganization;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer.TestDatabase;
import java.sql.SQLException;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * Under the prod context's append-only trigger, the trail of a suspended personal space goes with the space when its
 * owner's erasure ends it (KR-06, #5094). A team's trail, and an active personal space's, stay inside the retention
 * window.
 */
@Tag("database")
class PersonalSpaceAuditErasureDatabaseTest {

    @Test
    void shouldDeleteOnlyTheTrailOfASuspendedPersonalSpace() throws Exception {
        var database = withHistory("prod");
        execute(database, """
                INSERT INTO account(id,display_name) VALUES(995941,'Owner');
                INSERT INTO workspace(id,slug,display_name,account_login,account_type,status)
                VALUES(995942,'w995942','W995942','w995942','ORG','ACTIVE');
                INSERT INTO workspace(id,slug,display_name,account_login,account_type,status,kind,personal_account_id)
                VALUES(995943,'me--aaaaaaaaaaaaaaab','Personal space','me--aaaaaaaaaaaaaaab','USER','ACTIVE','PERSONAL',995941);
                INSERT INTO config_audit_event(id,workspace_id,actor_kind,entity_type,entity_id,action,changed_keys)
                VALUES(995944,995942,'SYSTEM','WORKSPACE_ROLE','member','CREATED',ARRAY['role']),
                      (995945,995943,'SYSTEM','WORKSPACE_ROLE','member','CREATED',ARRAY['role']);
                """);

        var app = PostgreSQLTestContainer.asApplication(database);
        refused(app, 995943, "an active personal space keeps its trail");
        execute(database, "UPDATE workspace SET status = 'SUSPENDED' WHERE id IN (995942, 995943)");
        refused(app, 995942, "a team keeps its trail, also when suspended");
        refused(NativeOrganization.otherApplication(database), 995943, "another organization");
        assertThatThrownBy(() -> execute(database, """
                        CREATE TEMP TABLE workspace (id bigint, organization_id bigint, kind text, status text);
                        INSERT INTO workspace VALUES (995942, 978000, 'PERSONAL', 'SUSPENDED');
                        SELECT public.erase_personal_space_audit(995942);
                        """))
                .as("a session's temporary table cannot pass a team off as a suspended personal space")
                .rootCause()
                .isInstanceOf(SQLException.class)
                .hasMessageContaining("Only a suspended personal space");
        assertThatThrownBy(() -> execute(database, "DELETE FROM config_audit_event WHERE id = 995945"))
                .as("only the function ends a trail, also for the owner of the table")
                .rootCause()
                .isInstanceOf(SQLException.class)
                .hasMessageContaining("config_audit_event is append-only");
        assertThatThrownBy(() -> execute(app, """
                        SET hephaestus.owner_workspace = 995942;
                        SET hephaestus.erased_audit = 'workspace:995942';
                        DELETE FROM config_audit_event WHERE id = 995944;
                        """))
                .as("the application, which names a workspace itself")
                .rootCause()
                .isInstanceOf(SQLException.class)
                .hasMessageContaining("config_audit_event is append-only");

        execute(app, "SELECT erase_personal_space_audit(995943)");

        assertThat(column(database, "SELECT id::text FROM config_audit_event WHERE id IN (995944, 995945)"))
                .containsExactly("995944");
    }

    private static void refused(TestDatabase caller, long workspace, String reason) {
        assertThatThrownBy(() -> execute(caller, "SELECT erase_personal_space_audit(" + workspace + ")"))
                .as(reason)
                .rootCause()
                .isInstanceOf(SQLException.class)
                .hasMessageContaining("Only a suspended personal space");
    }
}
