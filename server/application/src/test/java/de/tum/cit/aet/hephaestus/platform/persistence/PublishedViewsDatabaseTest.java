package de.tum.cit.aet.hephaestus.platform.persistence;

import static de.tum.cit.aet.hephaestus.platform.persistence.PracticeDatabase.column;
import static de.tum.cit.aet.hephaestus.platform.persistence.PracticeDatabase.execute;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.testconfig.NativeOrganization;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer.TestDatabase;
import de.tum.cit.aet.hephaestus.testconfig.TestDatabaseCleanup;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.dao.PermissionDeniedDataAccessException;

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
        assertReadOnly(first, "organization_authority");
        assertThat(column(first, """
                SELECT column_name FROM information_schema.columns
                WHERE table_schema='public' AND table_name='organization_authority' ORDER BY ordinal_position
                """)).containsExactly("id", "first_organization");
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

        var workspace = NativeOrganization.inWorkspace(first, 978001);
        var otherWorkspace = NativeOrganization.inWorkspace(first, 978002);
        var otherOrganization = NativeOrganization.inWorkspace(second, 978101);
        String items = "SELECT id FROM current_item";
        assertThat(column(workspace, items)).containsExactly("978006");
        assertThatThrownBy(() -> column(first, items))
                .isInstanceOf(PermissionDeniedDataAccessException.class)
                .hasStackTraceContaining("no workspace is bound");
        assertThat(column(otherWorkspace, items)).isEmpty();
        assertThat(column(otherOrganization, items)).isEmpty();
        assertReadOnly(first, "current_item");

        execute(first, """
                INSERT INTO item_event(id,workspace_id,item_id,name,item_version,occurred_at,found_by)
                VALUES (gen_random_uuid(),978001,978006,'github.pull_request.opened','v1',now(),'SYNC')
                """);
        String events = "SELECT item_id FROM current_item_event";
        assertThat(column(workspace, events)).containsExactly("978006");
        assertThatThrownBy(() -> column(first, events))
                .isInstanceOf(PermissionDeniedDataAccessException.class)
                .hasStackTraceContaining("no workspace is bound");
        assertThat(column(otherWorkspace, events)).isEmpty();
        assertThat(column(otherOrganization, events)).isEmpty();
        assertReadOnly(first, "current_item_event");
        execute(first, "UPDATE item SET removed_at=now() WHERE id=978006");
        assertThat(column(workspace, items)).isEmpty();
        assertThat(column(workspace, events)).isEmpty();

        execute(first, """
                INSERT INTO llm_usage_event(id,workspace_id,job_type,source_type,source_id,model_kind,
                                            runtime_attempt,occurred_at,started_at,runtime_call)
                VALUES (gen_random_uuid(),978001,'RUNTIME_SESSION','CONVERSATION_TURN',gen_random_uuid(),
                        'CHAT','{"role":"personal","end":"usable"}',now(),now(),'session-call');
                INSERT INTO llm_usage_event(id,workspace_id,job_type,source_type,source_id,model_kind,
                                            runtime_attempt,occurred_at,started_at,runtime_call,review_id)
                SELECT gen_random_uuid(),workspace_id,'RUNTIME_REVIEW','REVIEW_JOB',gen_random_uuid(),
                       'CHAT','{"end":"usable"}',now(),now(),'review-call',id
                FROM review WHERE workspace_id=978001 AND item_id=978006
                """);
        String usage = "SELECT concat_ws('|',workspace_id,runtime_call,attempt_end) FROM run_usage";
        assertThat(column(first, usage)).containsExactly("978001|review-call|usable");
        assertThat(column(second, usage)).isEmpty();
        assertThat(column(first, """
                SELECT column_name FROM information_schema.columns
                WHERE table_schema='public' AND table_name='run_usage'
                """)).doesNotContain("session_role");
        assertReadOnly(first, "run_usage");
    }

    @Test
    void shouldKeepMatchingNativeIdsInDifferentOrganizationsSeparate() {
        var database = TestDatabaseCleanup.createMigratedDatabase("scm_views");
        NativeOrganization.seedWork(database);
        var first = PostgreSQLTestContainer.asApplication(NativeOrganization.bind(database));
        var second = NativeOrganization.otherApplication(database);
        execute(second, """
                INSERT INTO integration_server(id,type,server_url)
                VALUES (978107,'GITHUB','https://github.com')
                """);
        storeWork(first, 978007);
        storeWork(second, 978107);

        for (String view : new String[] {"scm_place_row", "scm_item_row", "scm_work_row"}) {
            String query = "SELECT DISTINCT server_id FROM " + view;
            assertThat(column(first, query)).as(view).containsExactlyInAnyOrder("978007", "978017");
            assertThat(column(second, query)).as(view).containsExactlyInAnyOrder("978107", "978117");
        }
        String participants = "SELECT work_id FROM scm_work_participant";
        assertThat(column(first, participants)).containsExactlyInAnyOrder("978008", "978018");
        assertThat(column(second, participants)).containsExactlyInAnyOrder("978108", "978118");
        String parents = """
                SELECT p.id FROM scm_item_row r JOIN scm_review_parent p ON p.id=r.parent_row_id
                WHERE r.kind='github.pull_request_review'
                """;
        assertThat(column(first, parents)).containsExactly("978008");
        assertThat(column(second, parents)).containsExactly("978108");

        for (String view : new String[] {
            "github.place_row",
            "github.item_row",
            "github.review_parent",
            "github.work_row",
            "github.work_participant",
            "gitlab.place_row",
            "gitlab.item_row",
            "gitlab.work_row",
            "gitlab.work_participant",
            "public.scm_place_row",
            "public.scm_item_row",
            "public.scm_review_parent",
            "public.scm_work_row",
            "public.scm_work_participant"
        }) {
            assertReadOnly(first, view);
        }
    }

    private static void storeWork(TestDatabase app, long server) {
        execute(app, """
                INSERT INTO github.repository(id,server_id,native_id,name_with_owner,is_archived,is_disabled,is_private,visibility)
                VALUES (%1$d,%1$d,11,'project/example',false,false,false,'PUBLIC');
                INSERT INTO github.pull_request(id,server_id,native_id,repository_id,number,title,state)
                VALUES (%1$d+1,%1$d,42,%1$d,1,'Example','OPEN');
                INSERT INTO provider_user(id,server_id,provider_user_key,login)
                VALUES (%1$d,%1$d,'99','reviewer');
                INSERT INTO github.review(server_id,native_id,pull_request_id,is_dismissed,state,author_id)
                VALUES (%1$d,77,%1$d+1,false,'APPROVED',%1$d);

                INSERT INTO integration_server(id,type,server_url)
                VALUES (%1$d+10,'GITLAB','https://gitlab.example.test');
                INSERT INTO gitlab.project(id,server_id,native_id,path_with_namespace,archived,visibility)
                VALUES (%1$d+10,%1$d+10,11,'project/example',false,'PUBLIC');
                INSERT INTO gitlab.issue(id,server_id,native_id,project_id,iid,title,state)
                VALUES (%1$d+11,%1$d+10,42,%1$d+10,1,'Example','opened');
                INSERT INTO provider_user(id,server_id,provider_user_key,login)
                VALUES (%1$d+10,%1$d+10,'99','assignee');
                INSERT INTO gitlab.issue_assignee(issue_id,user_id) VALUES (%1$d+11,%1$d+10);
                """.formatted(server));
    }

    private static void assertReadOnly(TestDatabase app, String view) {
        assertThat(column(app, """
                SELECT '%1$s' FROM pg_class WHERE oid='%1$s'::regclass
                  AND 'security_invoker=true'=ANY(reloptions)
                  AND NOT has_table_privilege(oid, 'INSERT,UPDATE,DELETE')
                  AND has_table_privilege(oid, 'SELECT')
                """.formatted(view))).containsExactly(view);
    }
}
