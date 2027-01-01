package de.tum.cit.aet.hephaestus.platform.persistence;

import static de.tum.cit.aet.hephaestus.platform.persistence.PracticeDatabase.column;
import static de.tum.cit.aet.hephaestus.platform.persistence.PracticeDatabase.execute;
import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.NativeOrganization;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer.TestDatabase;
import de.tum.cit.aet.hephaestus.testconfig.TestDatabaseCleanup;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

@Tag("database")
@ExtendWith(TestDatabaseCleanup.class)
class PublishedViewsDatabaseTest {
    @Test
    void shouldOnlyReadRowsOfTheCallingOrganization() {
        var database = TestDatabaseCleanup.createMigratedDatabase("published_views");
        NativeOrganization.seedWork(database);
        var first = PostgreSQLTestContainer.asApplication(NativeOrganization.bind(database));
        var second = NativeOrganization.otherApplication(database);
        execute(second, """
                INSERT INTO workspace(id,slug,display_name,status)
                VALUES (978101,'other-results','Other results','ACTIVE')
                """);
        assertThat(column(first, "SELECT id FROM workspace_directory ORDER BY id"))
                .containsExactly("978001", "978002");
        assertThat(column(second, "SELECT id FROM workspace_directory")).containsExactly("978101");
        assertReadOnly(first, "workspace_directory");

        execute(first, """
                INSERT INTO account(id,display_name,status) VALUES (978003,'First','ACTIVE');
                INSERT INTO membership(workspace_id,account_id,review_selected) VALUES (978001,978003,true)
                """);
        execute(second, """
                INSERT INTO account(id,display_name,status) VALUES (978103,'Second','ACTIVE');
                INSERT INTO membership(workspace_id,account_id,review_selected) VALUES (978101,978103,false)
                """);
        String members = "SELECT concat_ws('|',workspace_id,review_selected) FROM member_view";
        assertThat(column(first, members)).containsExactly("978001|t");
        assertThat(column(second, members)).containsExactly("978101|f");
        assertReadOnly(first, "member_view");

        execute(first, """
                INSERT INTO review(id,workspace_id,item_id,item_kind,kind,item_version,origin,ordered_at,version_kind,audience)
                VALUES (gen_random_uuid(),978001,978006,'github.pull_request','TRIAL','native-v1',
                        'TRIAL',now(),'ITEM_REVISION','OPERATIONAL')
                """);
        String subjects = "SELECT item_id FROM review_subject";
        assertThat(column(first, subjects)).containsExactly("978006");
        assertThat(column(second, subjects)).isEmpty();
        assertReadOnly(first, "review_subject");

        String items = "SELECT id FROM current_item";
        assertThat(column(first, items)).containsExactly("978006");
        assertThat(column(second, items)).isEmpty();
        assertReadOnly(first, "current_item");

        execute(first, """
                INSERT INTO item_event(id,workspace_id,item_id,name,item_version,occurred_at,found_by)
                VALUES (gen_random_uuid(),978001,978006,'github.pull_request.opened','v1',now(),'SYNC')
                """);
        String events = "SELECT item_id FROM current_item_event";
        assertThat(column(first, events)).containsExactly("978006");
        assertThat(column(second, events)).isEmpty();
        assertReadOnly(first, "current_item_event");
        execute(first, "UPDATE item SET removed_at=now(), acting_connection_id=NULL WHERE id=978006");
        assertThat(column(first, items)).isEmpty();
        assertThat(column(first, events)).isEmpty();

        execute(first, """
                INSERT INTO llm_usage_event(id,workspace_id,job_type,source_type,source_id,model_kind,
                                            runtime_attempt,occurred_at,started_at)
                VALUES (gen_random_uuid(),978001,'RUNTIME_SESSION','CONVERSATION_TURN',gen_random_uuid(),
                        'CHAT','{"role":"personal","end":"usable"}',now(),now())
                """);
        String usage = "SELECT concat_ws('|',workspace_id,session_role,attempt_end) FROM run_usage";
        assertThat(column(first, usage)).containsExactly("978001|personal|usable");
        assertThat(column(second, usage)).isEmpty();
        assertReadOnly(first, "run_usage");
    }

    private static void assertReadOnly(TestDatabase app, String view) {
        assertThat(column(app, """
                SELECT relname FROM pg_class WHERE relnamespace='public'::regnamespace
                  AND 'security_invoker=true'=ANY(reloptions)
                  AND NOT has_table_privilege(oid, 'INSERT,UPDATE,DELETE')
                  AND relname='%s'
                """.formatted(view))).containsExactly(view);
    }
}
