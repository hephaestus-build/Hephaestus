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
    void shouldShowTheKeyOfADraftAndOnlyPublishedWordsOfThisWorkspace() {
        var database = TestDatabaseCleanup.createMigratedDatabase("learning_views");
        NativeOrganization.seed(database);
        NativeOrganization.workspaces(database, 978001, 978002);
        var owner = NativeOrganization.bind(database);
        execute(owner, """
                INSERT INTO learning_entry(id,workspace_id,key,type,position)
                VALUES (1,978001,'testing','COMPETENCY',0),(2,978001,'naming','PRACTICE',NULL),
                       (3,978002,'testing','COMPETENCY',0);
                INSERT INTO learning_entry_version(id,workspace_id,learning_entry_id,type,source,number,name,summary,
                                                   published_at)
                VALUES (11,978001,1,'COMPETENCY',NULL,1,'Original','First',now()),
                       (12,978001,1,'COMPETENCY',NULL,2,'Current','Second',now()),
                       (13,978001,1,'COMPETENCY',NULL,3,'Draft','Hidden',NULL),
                       (21,978001,2,'PRACTICE','PAGE',1,'New','Hidden',NULL),
                       (31,978002,3,'COMPETENCY',NULL,1,'Other','Separate',now());
                UPDATE learning_entry SET state='ACTIVE',current_version_id=12 WHERE id=1;
                UPDATE learning_entry SET state='ACTIVE',current_version_id=31 WHERE id=3;
                """);

        var first = inWorkspace(owner, 978001);
        var second = inWorkspace(owner, 978002);
        String entries = "SELECT concat_ws('|',key,type,state,current_version_id) FROM learning_entry_view ORDER BY id";
        assertThat(column(first, entries)).containsExactly("testing|COMPETENCY|ACTIVE|12", "naming|PRACTICE|DRAFT");
        assertThat(column(second, entries)).containsExactly("testing|COMPETENCY|ACTIVE|31");
        String versions = """
                SELECT concat_ws('|',learning_entry_id,number,name,summary) FROM learning_entry_version_view ORDER BY id
                """;
        assertThat(column(first, versions)).containsExactly("1|1|Original|First", "1|2|Current|Second");
        assertThat(column(second, versions)).containsExactly("3|1|Other|Separate");
        assertReadOnly(first, "learning_entry_view");
        assertReadOnly(first, "learning_entry_version_view");
    }

    private static TestDatabase inWorkspace(TestDatabase owner, long workspace) {
        var app = PostgreSQLTestContainer.asApplication(owner);
        return new TestDatabase(
                app.jdbcUrl() + "%20-c%20hephaestus.owner_workspace=" + workspace, app.username(), app.password());
    }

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
        execute(first, """
                INSERT INTO identity(id,account_id,server_id,provider_user_key,linked_via,disabled_at)
                VALUES (978012,978003,978007,'42','SIGN_IN',NULL),(978013,978003,978007,'43','SIGN_IN',now())
                """);
        String links = """
                SELECT concat_ws('|',account_id,server_id,provider_user_key,provider_team_id,status,display_name)
                FROM standing_link_view JOIN account_view USING (account_id)
                """;
        assertThat(column(first, links)).containsExactly("978003|978007|42||ACTIVE|First");
        assertThat(column(second, links)).isEmpty();
        assertThat(column(second, "SELECT display_name FROM account_view")).containsExactly("Second");
        assertReadOnly(first, "standing_link_view");
        assertReadOnly(first, "account_view");

        String members = "SELECT concat_ws('|',workspace_id,review_selected) FROM member_view";
        assertThat(column(first, members)).containsExactly("978001|t");
        assertThat(column(second, members)).containsExactly("978101|f");
        assertReadOnly(first, "member_view");

        var workspace = NativeOrganization.inWorkspace(first, 978001);
        var otherWorkspace = NativeOrganization.inWorkspace(first, 978002);
        var otherOrganization = NativeOrganization.inWorkspace(second, 978101);
        execute(workspace, """
                INSERT INTO review(id,workspace_id,item_id,item_kind,kind,item_version,origin,ordered_at,version_kind,audience)
                VALUES (gen_random_uuid(),978001,978006,'github.pull_request','TRIAL','native-v1',
                        'TRIAL',now(),'ITEM_REVISION','OPERATIONAL')
                """);
        String subjects = "SELECT concat_ws('|',item_id,item_kind,kind,audience) FROM review_subject";
        assertThat(column(workspace, subjects)).containsExactly("978006|github.pull_request|TRIAL|OPERATIONAL");
        assertThat(column(otherOrganization, subjects)).isEmpty();
        assertReadOnly(first, "review_subject");

        execute(workspace, """
                INSERT INTO reviews.finding(id,workspace_id,item_id,kind)
                VALUES ('00000000-0000-0000-0000-000000000001',978001,978006,'POSITIVE');
                INSERT INTO reviews.finding_version(id,workspace_id,finding_id,kind,number,review_id,item_version,state,statement)
                SELECT gen_random_uuid(),978001,'00000000-0000-0000-0000-000000000001','POSITIVE',n,
                       CASE n WHEN 2 THEN r.id END,'native-v1','WITHDRAWN','It is clear.'
                FROM review r CROSS JOIN generate_series(1,3) n
                """);
        // What a person decides after the review still belongs to it. What was there before the review does not.
        String findings = """
                SELECT concat_ws('|',v.item_id,v.review_id IS NULL,r.kind,v.leaving) FROM finding_version_view v
                LEFT JOIN review_subject r ON r.id=v.said_review_id
                JOIN reviews.finding_version n ON n.id=v.id ORDER BY n.number
                """;
        assertThat(column(workspace, findings)).containsExactly("978006|t|f", "978006|f|TRIAL|f", "978006|t|TRIAL|f");
        assertThat(column(otherWorkspace, findings)).isEmpty();
        assertThat(column(otherOrganization, findings)).isEmpty();
        assertReadOnly(first, "finding_version_view");
        assertReadOnly(first, "finding_entry_view");

        execute(first, """
                INSERT INTO provider_user(id,server_id,provider_user_key,name,login,avatar_url,html_url)
                VALUES (978011,978007,'42','First','first','https://example.test/a','https://example.test/first')
                """);
        String people = """
                SELECT concat_ws('|',id,server_id,provider_user_key,provider_team_id,name,login,avatar_url,html_url)
                FROM provider_user_view
                """;
        assertThat(column(first, people))
                .containsExactly("978011|978007|42||First|first|https://example.test/a|https://example.test/first");
        assertThat(column(second, people)).isEmpty();
        assertReadOnly(first, "provider_user_view");

        String imports =
                "SELECT concat_ws('|',workspace_id,item_id,connection_id,parent_item_id) FROM item_connection_view";
        assertThat(column(workspace, imports)).containsExactly("978001|978006|978008");
        assertThat(column(otherOrganization, imports)).isEmpty();
        assertReadOnly(first, "item_connection_view");

        String items = "SELECT id FROM current_item";
        assertThat(column(workspace, items)).containsExactly("978006");
        assertThatThrownBy(() -> column(first, items))
                .isInstanceOf(PermissionDeniedDataAccessException.class)
                .hasStackTraceContaining("no workspace is bound");
        assertThat(column(otherWorkspace, items)).isEmpty();
        assertThat(column(otherOrganization, items)).isEmpty();
        assertReadOnly(first, "current_item");

        execute(workspace, """
                INSERT INTO item_event(id,workspace_id,item_id,name,item_version,occurred_at,found_by)
                VALUES (gen_random_uuid(),978001,978006,'opened','v1',now(),'SYNC')
                """);
        String events = "SELECT item_id FROM current_item_event";
        assertThat(column(workspace, events)).containsExactly("978006");
        assertThatThrownBy(() -> column(first, events))
                .isInstanceOf(PermissionDeniedDataAccessException.class)
                .hasStackTraceContaining("no workspace is bound");
        assertThat(column(otherWorkspace, events)).isEmpty();
        assertThat(column(otherOrganization, events)).isEmpty();
        assertReadOnly(first, "current_item_event");
        execute(workspace, "UPDATE item SET removed_at=now() WHERE id=978006");
        assertThat(column(workspace, items)).isEmpty();
        assertThat(column(workspace, events)).isEmpty();
        // Retention keeps the history of an item while something happened to it lately, also after its removal.
        String times = "SELECT item_id FROM item_event_view WHERE recorded_at > now() - interval '1 day'";
        assertThat(column(workspace, times)).containsExactly("978006");
        assertThat(column(otherOrganization, times)).isEmpty();
        assertReadOnly(first, "item_event_view");

        execute(workspace, """
                INSERT INTO llm_usage_event(id,workspace_id,job_type,source_type,source_id,model_kind,
                                            runtime_attempt,occurred_at,started_at,runtime_call)
                VALUES (gen_random_uuid(),978001,'RUNTIME_SESSION','CONVERSATION_TURN',gen_random_uuid(),
                        'CHAT','{"role":"personal","end":"usable"}',now(),now(),'session-call');
                INSERT INTO llm_usage_event(id,workspace_id,job_type,source_type,source_id,model_kind,
                                            runtime_attempt,occurred_at,started_at,runtime_call,review_id,
                                            model,source_attempt)
                SELECT gen_random_uuid(),workspace_id,'RUNTIME_REVIEW','REVIEW_JOB',gen_random_uuid(),
                       'CHAT','{"end":"usable"}',now(),now(),'review-call',id,
                       'model-a',2
                FROM review WHERE workspace_id=978001 AND item_id=978006
                """);
        String usage = "SELECT concat_ws('|',workspace_id,runtime_call,attempt_end) FROM run_usage";
        assertThat(column(workspace, usage)).containsExactly("978001|review-call|usable");
        assertThat(column(otherOrganization, usage)).isEmpty();
        assertThat(column(first, """
                SELECT column_name FROM information_schema.columns
                WHERE table_schema='public' AND table_name='run_usage'
                """)).doesNotContain("session_role");
        String call = """
                SELECT concat_ws('|',model,source_attempt) FROM run_usage
                WHERE workspace_id=978001 AND runtime_call='review-call' AND id IS NOT NULL AND source_id IS NOT NULL
                ORDER BY source_attempt DESC LIMIT 1
                """;
        assertThat(column(workspace, call)).containsExactly("model-a|2");
        assertThat(column(otherOrganization, call)).isEmpty();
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
        for (String view : new String[] {
            "github.place_row",
            "github.item_row",
            "github.work_row",
            "github.work_participant",
            "gitlab.place_row",
            "gitlab.item_row",
            "gitlab.work_row",
            "gitlab.work_participant",
            "public.scm_place_row",
            "public.scm_item_row",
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
