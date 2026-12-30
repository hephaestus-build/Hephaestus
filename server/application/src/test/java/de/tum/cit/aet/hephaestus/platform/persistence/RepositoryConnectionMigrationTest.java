package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import java.sql.DriverManager;
import java.util.List;
import java.util.UUID;
import liquibase.Liquibase;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;

@Tag("database")
class RepositoryConnectionMigrationTest {
    private static final String CHANGELOG = "-refactor-repositories-belong-to-their-connection.xml";

    @Test
    void shouldKeepOnlyProvenOwnersAndRequireFreshReadersWhenServersReuseNamesAndNumbers() throws Exception {
        String name = "monitor_owner_" + UUID.randomUUID().toString().replace("-", "");
        var db = PostgreSQLTestContainer.createDatabase(name);
        PostgreSQLTestContainer.applyDatabaseRoles(name);
        var owner = PostgreSQLTestContainer.asOwner(db);
        PracticeMigrationFixture.upgradeBefore(owner, "prod", CHANGELOG);
        PracticeMigrationFixture.execute(owner, """
            INSERT INTO workspace(id,slug,display_name,account_login,account_type,status)
            SELECT n,'monitor-'||n,'Monitors','lab',CASE WHEN n=981008 THEN 'USER' ELSE 'ORG' END,'ACTIVE'
            FROM generate_series(981001,981015) n;
            INSERT INTO identity_provider(id,type,server_url)
            VALUES (981001,'GITLAB','https://a.example.test'),(981002,'GITLAB','https://b.example.test'),
                   (981003,'GITHUB','https://hub.example.test');
            INSERT INTO organization(id,provider_id,native_id,login)
            VALUES (981001,981001,77,'lab'),(981002,981002,77,'lab'),(981003,981003,77,'lab'),
                   (981007,981001,87,'restored');
            UPDATE workspace SET organization_id=id WHERE id IN (981001,981002,981003,981007);
            INSERT INTO "user"(provider_id,native_id,login,type) VALUES (981003,78,'lab','USER');
            INSERT INTO github_installation(installation_id,workspace_id,account_id,account_type,received_at,status)
            VALUES (981003,981003,77,'ORGANIZATION',now(),'ADOPTED'),(981008,981008,78,'USER',now(),'ADOPTED');
            INSERT INTO connection(id,workspace_id,kind,credentials_associated_data,state,config,server_url,origin,github_installation_id)
            SELECT n,n,'GITHUB',n::text,'ACTIVE','{"mode":"GITHUB_APP"}','https://hub.example.test','https://hub.example.test',n
            FROM unnest(ARRAY[981003,981008,981009]) n;
            INSERT INTO connection(id,workspace_id,kind,credentials_associated_data,state,config,server_url,origin,gitlab_group_id)
            SELECT n,n,'GITLAB',n::text,CASE WHEN n=981007 THEN 'DISCONNECTED' ELSE 'ACTIVE' END,
                   '{"mode":"GITLAB"}',url,url,CASE WHEN n=981007 THEN 87 ELSE 77 END
            FROM (SELECT n,CASE n WHEN 981002 THEN 'https://b.example.test' WHEN 981010 THEN 'https://missing.example.test'
                       ELSE 'https://a.example.test' END AS url
                  FROM unnest(ARRAY[981001,981002,981004,981005,981006,981007,981010,981011]) n) sources;
            INSERT INTO connection(id,workspace_id,kind,credentials_associated_data,state,config,server_url,origin,gitlab_group_id)
            VALUES (981020,981001,'GITLAB','981020','DISCONNECTED','{"mode":"GITLAB"}','https://b.example.test','https://b.example.test',88);
            INSERT INTO repository(id,provider_id,native_id,name_with_owner,is_private,is_archived,is_disabled)
            SELECT id,id,42,'lab/api',true,false,false FROM identity_provider WHERE id BETWEEN 981001 AND 981003;
            INSERT INTO issue(id,issue_type,native_id,provider_id,repository_id,number,comments_count,is_locked,discussion_read_whole)
            OVERRIDING SYSTEM VALUE SELECT n,'PULL_REQUEST',n,p,p,n,1,false,complete
            FROM (VALUES (982001,981003,true),(982002,981003,NULL),(982003,981003,true),
                         (982004,981001,true),(982005,981003,false),(982006,981003,true),(982007,981003,true)) seed(n,p,complete);
            INSERT INTO pull_request_review(id,native_id,provider_id,pull_request_id,state,is_dismissed,submitted_at)
            OVERRIDING SYSTEM VALUE VALUES (982006,982006,981003,982006,'COMMENTED',false,now());
            INSERT INTO pull_request_review_thread(id,native_id,provider_id,pull_request_id,state)
            OVERRIDING SYSTEM VALUE SELECT id,id,provider_id,id,'UNRESOLVED' FROM issue WHERE id BETWEEN 982001 AND 982006;
            INSERT INTO pull_request_review_comment(id,native_id,provider_id,pull_request_id,thread_id,line,original_line,authored_text_erased,review_id)
            OVERRIDING SYSTEM VALUE SELECT id,id,provider_id,id,id,1,1,id=982003,CASE WHEN id=982006 THEN id END
            FROM issue WHERE id BETWEEN 982001 AND 982006;
            INSERT INTO repository_to_monitor(id,workspace_id,name_with_owner,native_id,generated_paths)
            SELECT n,n,CASE WHEN n=981002 THEN 'lab/before-rename' ELSE 'lab/api' END,
                CASE WHEN n=981006 THEN 43 ELSE 42 END,'[]' FROM generate_series(981001,981012) n;
            UPDATE repository_to_monitor SET proof_connection_id=id, proof_access_generation=1,
                visibility_class='RESTRICTED', proof_state='PROVEN', proof_reason='READERS_LISTED', readers_synced_at=now()
            WHERE id IN (981001,981002,981003,981006,981007,981008,981009,981010);
            INSERT INTO repository(id,provider_id,native_id,name_with_owner,is_private,is_archived,is_disabled)
            VALUES (981101,981003,43,'lab/other',true,false,false);
            UPDATE connection SET credentials_generation=credentials_generation+1 WHERE id=981003;
            UPDATE repository_to_monitor SET proof_access_generation=2 WHERE id=981003;
            INSERT INTO repository_to_monitor(id,workspace_id,name_with_owner,native_id,generated_paths,
                proof_connection_id,proof_access_generation,visibility_class,proof_state,proof_reason,readers_synced_at)
            VALUES (981101,981003,'lab/other',43,'[]',981003,1,'RESTRICTED','PROVEN','READERS_LISTED',now());
            INSERT INTO review_scope_repository(workspace_id,repository_monitor_id,base_branches)
            VALUES (981001,981001,'["main"]'),(981004,981004,'["release"]'),(981007,981007,'["stable"]');
            UPDATE connection SET problems='{"PROVIDER_SUSPENDED":{"revision":1}}' WHERE id=981009;
            UPDATE repository_to_monitor SET unavailable_since=now(), proof_state='FAILED', proof_reason='RESOURCE_UNAVAILABLE'
            WHERE id=981011;
            INSERT INTO resource_reader(workspace_id,repository_to_monitor_id,provider_id,reader_native_id)
            SELECT id,id,CASE WHEN id IN (981003,981008,981009) THEN 981003 WHEN id=981002 THEN 981002 ELSE 981001 END,99
            FROM repository_to_monitor WHERE id BETWEEN 981001 AND 981012 AND proof_connection_id IS NOT NULL;
            INSERT INTO workspace_sync_state(workspace_id,repository_selection) VALUES (981005,'SELECTED'),(981012,'SELECTED');
            INSERT INTO connection(id,workspace_id,kind,credentials_associated_data,state,config,server_url,origin,gitlab_group_id)
            VALUES (981021,981001,'GITLAB','981021','DISCONNECTED','{"mode":"GITLAB"}','https://b.example.test','https://b.example.test',89);
            INSERT INTO repository(id,provider_id,native_id,organization_id,name_with_owner,is_private,is_archived,is_disabled)
            VALUES (981200,981001,91,981001,'lab/stopped',true,false,false);
            INSERT INTO stopped_repository(workspace_id,provider_id,native_id,receipt)
            VALUES (981001,981001,91,'00000000-0000-0000-0000-000000000091'),
                   (981001,981002,91,gen_random_uuid()),(981005,981001,91,gen_random_uuid()),(981012,981001,92,gen_random_uuid());
            INSERT INTO connection(id,workspace_id,kind,credentials_associated_data,state,config,server_url,origin,gitlab_group_id)
            SELECT n,w,'GITLAB',n::text,state,'{"mode":"GITLAB"}',url,url,n
            FROM (VALUES
                (981030,981013,'DISCONNECTED','https://b.example.test'),(981031,981013,'ACTIVE','https://a.example.test'),
                (981032,981014,'DISCONNECTED','https://b.example.test'),(981033,981014,'ACTIVE','https://a.example.test'),
                (981034,981015,'DISCONNECTED','https://b.example.test'),(981035,981015,'DISCONNECTED','https://a.example.test')
            ) AS sources(n,w,state,url);
            INSERT INTO repository_to_monitor(id,workspace_id,name_with_owner,native_id,generated_paths)
            SELECT n,n,'lab/api',42,'[]' FROM generate_series(981013,981015) n;
            UPDATE repository_to_monitor SET proof_connection_id=981030,proof_access_generation=1 WHERE id=981013;
            INSERT INTO item(id,workspace_id,kind,source_id) VALUES
                (981001,981001,'scm.repository',981001),(981002,981002,'scm.repository',981002),
                (981012,981012,'scm.repository',981001),(981004,981004,'scm.repository',981002),(981005,981005,'scm.repository',981001);
            UPDATE item SET removed_at='2024-01-01' WHERE id=981012;
            INSERT INTO issue(issue_type,id,native_id,provider_id,repository_id,number,comments_count,is_locked)
            OVERRIDING SYSTEM VALUE SELECT 'ISSUE',n,n,981002,981002,n,0,false FROM generate_series(981041,981044) n;
            INSERT INTO item(id,workspace_id,kind,parent_id,source_id,source_provider_id,source_native_id) VALUES
                (981041,981002,'scm.issue',981002,981041,981002,981041),
                (981042,981002,'scm.issue',981002,981042,NULL,NULL),
                (981043,981002,'scm.issue',981002,981043,981001,981043),
                (981044,981002,'scm.issue',981002,981044,NULL,981044);
            INSERT INTO item(id,workspace_id,kind,parent_id,path) VALUES
                (981014,981004,'scm.file',981004,'src/app'),(981015,981005,'scm.file',981005,'src/app');
            INSERT INTO workspace_sync_state(workspace_id,repository_selection,teams_synced_at)
            VALUES (981013,'SELECTED',now()),(981014,'SELECTED',now()),(981003,'SELECTED',now()),
                (981007,'SELECTED',now()),(981015,'SELECTED',now());
            INSERT INTO item(id,workspace_id,kind,source_id) VALUES
                (981021,981014,'scm.repository',981002),(981022,981006,'scm.repository',981101),
                (981023,981011,'scm.repository',999111),(981024,981010,'scm.repository',981001);
            UPDATE item SET source_provider_id=981002,source_native_id=42 WHERE id=981024;
            INSERT INTO item(id,workspace_id,kind,parent_id,path) VALUES (981025,981011,'scm.file',981023,'missing');
            INSERT INTO item_event(id,workspace_id,item_id,name,occurred_at,found_by,item_version,evidence)
            VALUES (gen_random_uuid(),981011,981025,'scm.issue.updated',now(),'SYNC','synthetic','{}');
            INSERT INTO activity_event(id,workspace_id,repository_id,event_key,event_type,occurred_at)
            SELECT gen_random_uuid(),w,981002,'synthetic','ISSUE_CREATED',now() FROM unnest(ARRAY[981004,981014]) w;
            INSERT INTO activity_event(id,workspace_id,event_key,event_type,occurred_at)
            VALUES(gen_random_uuid(),981004,'missing','ISSUE_CREATED',now());
            UPDATE workspace SET account_login='old-login' WHERE id=981001;
            UPDATE organization SET login=repeat('g',255) WHERE id=981001;
            INSERT INTO connection(id,workspace_id,kind,credentials_associated_data,state,config,server_url,origin,gitlab_group_id)
            VALUES (981050,981002,'GITLAB','981050','DISCONNECTED','{"mode":"GITLAB"}','https://b.example.test','https://b.example.test',77);
            INSERT INTO account(id,display_name) VALUES (981001,'Maintainer'),(981002,'Contributor');
            INSERT INTO membership(workspace_id,account_id,role,role_source)
            VALUES (981001,981001,'OWNER','PERSON'),(981001,981002,'MEMBER','PROVIDER'),
                   (981004,981001,'OWNER','PERSON'),(981007,981002,'MEMBER','PROVIDER');
            INSERT INTO workspace(id,slug,display_name,account_login,account_type,status)
            VALUES (981016,'monitor-981016','Monitors','lab','ORG','PURGED');
            INSERT INTO workspace_join_link(workspace_id,created_at,expires_at,token)
            VALUES (981001,now(),now()+interval '1 day',repeat('y',43)),
                   (981007,now(),now()+interval '1 day',repeat('z',43));
            INSERT INTO workspace_join_link(workspace_id,created_at,expires_at,token)
            VALUES (981004,now(),now()+interval '1 day',repeat('x',43));
            INSERT INTO provider_event(workspace_id,provider,subject,scope_key,delivery_key,payload,state,attempt,failures,
                  lease_epoch,received_at,available_at,sender)
            SELECT 981001,'gitlab','gitlab.?connection.7.note','scope',k,'{}'::bytea,'QUEUED',0,0,0,now(),now(),s::jsonb
            FROM (VALUES ('verified','{"type":"WEBHOOK","workspaceId":981001,"connectionId":981001}'),
                         ('foreign','{"type":"WEBHOOK","workspaceId":981001,"connectionId":981002}'),
                         ('unproven',NULL)) AS receipt(k,s);
            INSERT INTO connection(id,workspace_id,kind,credentials_associated_data,state,config,provider_team_id,origin)
            SELECT n,w,'SLACK',n::text,state,'{"mode":"SLACK"}',team,'https://slack.com'
            FROM (VALUES (981041,981004,'ACTIVE','TA'),(981042,981004,'DISCONNECTED','TB'),
                         (981043,981005,'DISCONNECTED',repeat('C',128))) teams(n,w,state,team);
            INSERT INTO identity_restriction(id,provider_id,provider_team_id,provider_user_key,kind)
            SELECT gen_random_uuid(),id,'TA','U3','ERASED' FROM identity_provider
            WHERE type='SLACK' AND server_url='https://slack.com';
            INSERT INTO slack_participant_consent(workspace_id,slack_user_id,ingestion_opted_out,decided_at)
            SELECT w,u,v,'2026-01-02T00:00:00Z' FROM (VALUES
                (981004,'U1',true),(981004,'U2',false),(981004,'U3',true),(981005,'U1',true)) choices(w,u,v);
            UPDATE repository_to_monitor SET generated_paths='["build/**"]' WHERE id=981014;
            INSERT INTO review_scope_repository(workspace_id,repository_monitor_id,base_branches)
            VALUES (981014,981014,'[]'),(981013,981013,'["release"]'),(981006,981006,'[]');
            UPDATE repository_to_monitor SET readers_synced_at=now()-interval '10 days' WHERE id=981001;
            UPDATE repository_to_monitor SET readers_synced_at=now()+interval '1 day' WHERE id=981002;
            INSERT INTO repository_to_monitor(id,workspace_id,name_with_owner,native_id,generated_paths,
                proof_connection_id,proof_access_generation)
            VALUES (981025,981015,'LAB/API',43,'[]',981034,1);
            UPDATE repository_to_monitor SET proof_connection_id=981034,proof_access_generation=1 WHERE id=981015;
            INSERT INTO gitlab_item_retry(workspace_id,monitor_id,kind,iid,last_attempt_at)
            VALUES (981015,981015,'ISSUE',2,now()),(981014,981014,'ISSUE',2,now());
            INSERT INTO team(id,provider_id,native_id,name,organization_id) VALUES (981001,981001,501,'Team',981001);
            INSERT INTO label(id,provider_id,native_id,repository_id,name) VALUES (981001,981001,601,981001,'bug');
            INSERT INTO workspace_team_settings(workspace_id,team_id,hidden) VALUES (981001,981001,true);
            INSERT INTO workspace_team_repository_settings(workspace_id,team_id,repository_id,hidden_from_contributions)
            VALUES (981001,981001,981001,true);
            INSERT INTO workspace_team_label_filter(workspace_id,team_id,label_id) VALUES (981001,981001,981001);
            INSERT INTO organization(id,provider_id,native_id,login)
            VALUES (981301,981003,79,'jo'),(981302,981003,80,'ann'),(981303,981001,94,'lab');
            INSERT INTO "user"(provider_id,native_id,login,type) VALUES (981003,80,'ann','USER');
            INSERT INTO repository(id,provider_id,native_id,name_with_owner,organization_id,is_private,is_archived,is_disabled)
            VALUES (981301,981001,95,'lab/taken~95',981303,true,false,false),
                   (981302,981001,96,'Lab/Taken',981303,true,false,false),
                   (981303,981002,97,'lab/taken',981002,true,false,false),
                   (981304,981001,98,rpad('lab/p',129,'p')||'~98',981303,true,false,false),
                   (981305,981001,99,rpad('Lab/P',129,'P')||'/api',981303,true,false,false),
                   (981306,981001,100,'lab/left~100',981303,true,false,false),
                   (981307,981003,101,'lab/tool',981003,true,false,false),
                   (981308,981003,102,'jo/moved',981003,true,false,false),
                   (981309,981003,103,'jo/left~103',981003,true,false,false),
                   (981310,981003,104,'jo/own',981301,true,false,false),
                   (981311,981003,105,'ann/own',981302,true,false,false),
                   (981312,981001,106,'jo/none',NULL,true,false,false);
            INSERT INTO team(id,provider_id,native_id,organization_id,name,privacy) OVERRIDING SYSTEM VALUE
            VALUES (981301,981001,95,981001,'group','VISIBLE'),(981302,981003,96,981003,'team','VISIBLE'),
                   (981303,981003,97,981302,'team','VISIBLE');
            """);
        seedResults(owner);
        try (var connection = DriverManager.getConnection(owner.jdbcUrl(), owner.username(), owner.password());
                var liquibase = new Liquibase(
                        "db/master.xml",
                        new ClassLoaderResourceAccessor(),
                        DatabaseFactory.getInstance()
                                .findCorrectDatabaseImplementation(new JdbcConnection(connection)))) {
            PracticeMigrationFixture.execute(owner, """
                INSERT INTO slack_participant_consent(workspace_id,slack_user_id,ingestion_opted_out)
                VALUES (981006,'U4',true);
                INSERT INTO membership(workspace_id,account_id,role,role_source)
                VALUES (981004,981002,'MEMBER','PROVIDER');
                """);
            assertThatThrownBy(() -> PracticeMigrationFixture.upgradeOnly(liquibase, "prod", CHANGELOG))
                    .hasStackTraceContaining("SQL Precondition failed.  Expected '0' got '1'");
            PracticeMigrationFixture.execute(owner, """
                INSERT INTO connection(id,workspace_id,kind,credentials_associated_data,state,config,provider_team_id,origin)
                VALUES (981045,981006,'SLACK','981045','ACTIVE','{"mode":"SLACK"}','TD','https://slack.com');
                """);
            assertThatThrownBy(() -> PracticeMigrationFixture.upgradeOnly(liquibase, "prod", CHANGELOG))
                    .hasStackTraceContaining("Cannot confirm the roster for 1 workspaces with 1 provider memberships");
            PracticeMigrationFixture.execute(owner, """
                UPDATE membership SET left_at=now(),last_left_at=now() WHERE workspace_id=981004 AND account_id=981002;
                """);
            PracticeMigrationFixture.upgradeOnly(liquibase, "prod", CHANGELOG);
        }
        assertThat(
                        PracticeMigrationFixture.column(
                                owner,
                                "SELECT hidden::text FROM workspace_team_settings WHERE (workspace_id,team_id)=(981001,981001)"))
                .as("the choice to hide a team stays")
                .containsExactly("true");
        assertThat(PracticeMigrationFixture.column(
                        owner,
                        "SELECT relname FROM pg_class WHERE relname IN"
                                + " ('workspace_team_label_filter','workspace_team_repository_settings')"))
                .isEmpty();
        assertThat(PracticeMigrationFixture.column(owner, """
                SELECT repository_id || ':' || ambiguous FROM repository_path
                WHERE repository_id BETWEEN 981301 AND 981312 ORDER BY repository_id
                """))
                .as(
                        "a taken path is ambiguous for both, and only a proven organization or group keeps the path that it owns")
                .containsExactly(
                        "981301:true", "981302:true", "981303:false", "981305:true", "981306:true", "981307:false");
        assertThat(PracticeMigrationFixture.column(owner, """
                SELECT discussion_read_whole::text FROM issue WHERE id BETWEEN 982001 AND 982007 ORDER BY id
                """))
                .containsExactly("false", "false", "true", "true", "false", "true", "true");
        assertThat(PracticeMigrationFixture.column(owner, """
                SELECT r.item_id || ':' || r.evidence_version || ':' || r.summary || ':' || p.summary || ':' || m.reason
                FROM result r JOIN problem p ON (r.workspace_id,r.id)=(p.workspace_id,p.result_id)
                JOIN result_mark m ON (r.workspace_id,r.id)=(m.workspace_id,m.result_id)
                WHERE r.workspace_id=981002 AND r.person_account_id=981002 AND r.practice_id=981060 AND m.removed_at IS NULL
                    AND r.recorded_at='2026-01-02T00:00:00Z' AND r.outcome='NOT_MET'
                    AND ((r.item_id=981060 AND r.evidence->'citations'->0->>'quote'='quoted' AND p.basis IS NOT NULL)
                        OR (r.item_id IN (981061,981062) AND r.explanation IS NULL AND r.facts IS NULL AND r.example IS NULL
                            AND ((r.item_id=981061 AND r.evidence='{"citations":[{}]}')
                                OR (r.item_id=981062 AND r.evidence IS NULL))
                            AND p.explanation='' AND p.basis IS NULL AND p.next_step IS NULL
                            AND p.citations='[{"sourceKind":"scm.pull-request.core"}]'))
                ORDER BY r.item_id
                """))
                .containsExactly(
                        "981060:1:Quoted text:Quoted text:Current decision",
                        "981061:0:Erased text:Erased text:Current decision",
                        "981062:0:Erased text:Erased text:Current decision");
        assertThat(PracticeMigrationFixture.column(owner, """
                SELECT m.reason || ':' || m.removal_reason FROM result_mark m JOIN result r
                ON (r.workspace_id,r.id)=(m.workspace_id,m.result_id) WHERE r.item_id=981061 AND m.removed_at IS NOT NULL
                """)).containsExactly("Initial decision:Reconsidered");
        assertThat(PracticeMigrationFixture.column(owner, """
                SELECT r.item_id || ':' || j.processing_status FROM review_job j JOIN review r
                ON (r.workspace_id,r.id)=(j.workspace_id,j.review_id)
                WHERE j.outcome='PROVIDER_UNAVAILABLE' AND j.status='COMPLETED'
                  AND ((r.item_id=981060 AND j.output IS NOT NULL AND jsonb_exists(j.capture,'unreadIssues'))
                    OR (r.item_id IN (981061,981062) AND j.output IS NULL AND j.capture='{"kept":true}'))
                ORDER BY r.item_id
                """))
                .containsExactly("981060:DONE", "981061:PENDING", "981062:DONE");
        assertThat(PracticeMigrationFixture.column(owner, """
                SELECT slack_team_id FROM slack_participant_consent WHERE workspace_id=981006 AND ingestion_opted_out
                """)).containsExactly("TD");
        assertThat(PracticeMigrationFixture.column(owner, """
                SELECT id || ':' || account_login || ':' || membership_connection_id FROM workspace
                WHERE id IN (981001,981002,981007) ORDER BY id
                """))
                .containsExactly(
                        "981001:" + "g".repeat(255) + ":981001", "981002:lab:981002", "981007:restored:981007");
        assertThat(PracticeMigrationFixture.column(owner, """
                SELECT id::text FROM workspace WHERE id=981015 AND membership_connection_id IS NULL
                """)).containsExactly("981015");
        assertThat(PracticeMigrationFixture.column(owner, """
                SELECT workspace_id::text FROM workspace_join_link WHERE workspace_id=981004
                """)).isEmpty();
        assertThat(PracticeMigrationFixture.column(owner, """
                SELECT workspace_id || ':' || role FROM membership WHERE workspace_id IN (981001,981004)
                AND left_at IS NULL ORDER BY workspace_id,account_id
                """))
                .containsExactly("981001:OWNER", "981001:MEMBER", "981004:OWNER");
        assertThat(PracticeMigrationFixture.column(owner, """
                SELECT id || ':' || array_to_string(member_connection_ids,',') FROM workspace
                WHERE id IN (981001,981004,981007,981008,981016) ORDER BY id
                """))
                .as("only the connection that supplied the members of an organization lets people join")
                .containsExactly("981001:981001", "981004:", "981007:981007", "981008:", "981016:");
        assertThat(PracticeMigrationFixture.column(owner, """
                SELECT workspace_id || ':' || account_id || ':' || array_to_string(listed_by_connection_ids,',') || ':'
                    || joined_directly FROM membership WHERE workspace_id IN (981001,981004,981007)
                ORDER BY workspace_id,account_id
                """))
                .as("what holds each membership; the one that ended is held by nothing")
                .containsExactly(
                        "981001:981001:981001:false",
                        "981001:981002:981001:false",
                        "981004:981001::true",
                        "981004:981002::false",
                        "981007:981002:981007:false");
        assertThat(PracticeMigrationFixture.column(owner, """
                SELECT workspace_id::text FROM workspace_join_link WHERE workspace_id IN (981001,981007)
                """))
                .as("a link that worked before still works, and one that was blocked is gone")
                .containsExactly("981007");
        PracticeMigrationFixture.execute(owner, """
            INSERT INTO repository_to_monitor(workspace_id,connection_id,provider_id,native_id,name_with_owner,generated_paths,chosen_to_act)
            VALUES (981001,981020,981002,42,'lab/api','[]',true);
            UPDATE repository_to_monitor SET chosen_to_act=true WHERE id=981001;
            """);
        assertThatThrownBy(() -> PracticeMigrationFixture.execute(owner, """
            INSERT INTO repository_to_monitor(workspace_id,connection_id,provider_id,native_id,name_with_owner,generated_paths,chosen_to_act)
            VALUES (981001,981021,981002,42,'lab/api','[]',true);
            """))
                .as("one project number on two servers takes two choices, and one project takes one")
                .hasStackTraceContaining("uk_repository_to_monitor_chosen");
        PracticeMigrationFixture.execute(
                owner, "DELETE FROM repository_to_monitor WHERE workspace_id=981001 AND connection_id=981020");
        assertThat(PracticeMigrationFixture.column(owner, """
                SELECT delivery_key || ':' || coalesce(connection_id::text,'unbound')
                FROM provider_event WHERE workspace_id=981001 ORDER BY delivery_key
                """))
                .containsExactly("foreign:unbound", "unproven:unbound", "verified:981001");
        assertThat(PracticeMigrationFixture.column(owner, """
                SELECT id::text FROM item WHERE id=981012 AND connection_id IS NULL AND removed_at='2024-01-01'
                """)).containsExactly("981012");
        assertThat(PracticeMigrationFixture.column(owner, """
                SELECT connection_id::text FROM repository_to_monitor WHERE id BETWEEN 981013 AND 981015
                    AND proof_connection_id IS NULL ORDER BY id
                """))
                .as("the proof and the item each identify an ended owner")
                .containsExactly("981030", "981032");
        assertThat(PracticeMigrationFixture.column(owner, """
                SELECT workspace_id::text FROM workspace_sync_state
                WHERE workspace_id IN (981003,981013,981014,981015) AND repository_selection='SELECTED'
                    AND connection_id IS NULL AND teams_synced_at IS NULL ORDER BY workspace_id
                """)).containsExactly("981003", "981013", "981014", "981015");
        assertThat(PracticeMigrationFixture.column(owner, """
                SELECT connection_id::text FROM workspace_sync_state WHERE workspace_id=981007
                    AND repository_selection='SELECTED' AND teams_synced_at IS NULL
                """)).containsExactly("981007");
        assertThat(PracticeMigrationFixture.column(owner, """
                SELECT m.id::text FROM repository_to_monitor m JOIN review_scope_repository q
                    ON (m.workspace_id,m.id)=(q.workspace_id,q.repository_monitor_id)
                WHERE (m.id=981014 AND q.base_branches='[]' AND m.generated_paths='["build/**"]')
                   OR (m.id=981013 AND q.base_branches='["release"]') ORDER BY m.id
                """)).containsExactly("981013", "981014");
        assertThat(PracticeMigrationFixture.column(owner, """
                SELECT workspace_id || ':' || event_key || ':' || coalesce(connection_id::text,'unbound')
                FROM activity_event WHERE workspace_id IN (981004,981014) ORDER BY workspace_id,event_key
                """))
                .containsExactly("981004:missing:unbound", "981004:synthetic:unbound", "981014:synthetic:981032");
        assertThat(PracticeMigrationFixture.column(owner, """
                SELECT slack_team_id || ':' || slack_user_id || ':' || ingestion_opted_out
                FROM slack_participant_consent WHERE workspace_id IN (981004,981005)
                AND decided_at='2026-01-02T00:00:00Z' ORDER BY slack_team_id,slack_user_id
                """))
                .containsExactly(
                        "C".repeat(128) + ":U1:true",
                        "TA:U1:true",
                        "TA:U2:false",
                        "TB:U1:true",
                        "TB:U2:false",
                        "TB:U3:true");
        assertThat(PracticeMigrationFixture.column(owner, """
                SELECT monitor_id::text FROM gitlab_item_retry WHERE monitor_id IN (981014,981015)
                """)).containsExactly("981014");
        assertThat(PracticeMigrationFixture.column(owner, """
                SELECT id::text FROM item WHERE id BETWEEN 981021 AND 981025
                    AND removed_at IS NOT NULL AND connection_id IS NULL ORDER BY id
                """)).containsExactly("981022", "981023", "981024", "981025");
        assertThat(PracticeMigrationFixture.column(owner, """
                SELECT item_id::text FROM item_event WHERE workspace_id=981011 AND item_id=981025 AND evidence IS NULL
                """)).containsExactly("981025");
        assertThat(PracticeMigrationFixture.column(owner, """
                SELECT id::text FROM item WHERE id BETWEEN 981041 AND 981044
                    AND connection_id=981002 AND removed_at IS NULL ORDER BY id
                """)).containsExactly("981041", "981042");
        assertThat(PracticeMigrationFixture.column(owner, """
                SELECT id::text FROM item WHERE id BETWEEN 981041 AND 981044
                    AND connection_id IS NULL AND removed_at IS NOT NULL ORDER BY id
                """)).containsExactly("981043", "981044");
        var app = PostgreSQLTestContainer.asApplication(db);
        assertThat(PracticeMigrationFixture.column(app, """
                SELECT workspace_id::text FROM workspace_sync_state WHERE workspace_id IN (981001,981002)
                """)).isEmpty();
        assertThat(PracticeMigrationFixture.column(app, """
                SELECT workspace_id::text FROM workspace_organization
                WHERE (workspace_id,connection_id) IN ((981001,981001),(981002,981001))
                """)).containsExactly("981001");
        assertThat(PracticeMigrationFixture.column(
                        app, "SELECT workspace_id::text FROM workspace_organization WHERE organization_id=981002"))
                .containsExactly("981002");
        assertThat(PracticeMigrationFixture.column(owner, """
                SELECT base_branches->>0 FROM review_scope_repository WHERE workspace_id BETWEEN 981001 AND 981012 ORDER BY workspace_id
                """)).containsExactly("main", "stable");
        assertThat(PracticeMigrationFixture.column(owner, """
                SELECT proof_reason FROM repository_proof WHERE monitor_id=981101 AND NOT is_current
                """)).containsExactly("AWAITING_READERS");
        assertThat(PracticeMigrationFixture.column(owner, """
                SELECT repository_selection FROM workspace_sync_state WHERE workspace_id=981012 AND connection_id IS NULL
                """)).containsExactly("SELECTED");
        assertThat(PracticeMigrationFixture.column(owner, """
                SELECT connection_id::text FROM repository_to_monitor WHERE id BETWEEN 981001 AND 981012 ORDER BY id
                """))
                .containsExactly("981001", "981002", "981003", "981005", "981007", "981008", "981009");
        assertThat(PracticeMigrationFixture.column(owner, """
                SELECT monitor_id::text FROM repository_proof WHERE monitor_id BETWEEN 981001 AND 981012
                AND is_current AND proof_state='PROVEN' ORDER BY monitor_id
                """)).isEmpty();
        assertThat(PracticeMigrationFixture.column(owner, """
                SELECT repository_to_monitor_id::text FROM resource_reader
                WHERE workspace_id BETWEEN 981001 AND 981012 ORDER BY repository_to_monitor_id
                """)).isEmpty();
        assertThat(PracticeMigrationFixture.column(owner, """
                SELECT proof_reason FROM repository_proof WHERE monitor_id=981009 ORDER BY monitor_id
                """)).containsExactly("PROVIDER_SUSPENDED");
        assertThat(PracticeMigrationFixture.column(owner, """
                SELECT id::text FROM item WHERE id BETWEEN 981001 AND 981015 AND removed_at > '2024-01-01' ORDER BY id
                """)).containsExactly("981004", "981014");
        assertThat(PracticeMigrationFixture.column(owner, """
                SELECT id::text FROM item WHERE connection_id IN (981001,981005) ORDER BY id
                """)).containsExactly("981001", "981005", "981015");
        assertThat(PracticeMigrationFixture.column(owner, """
                SELECT repository_selection FROM workspace_sync_state WHERE workspace_id=981005 AND connection_id=981005
                """)).containsExactly("SELECTED");
        assertThat(PracticeMigrationFixture.column(owner, """
                SELECT connection_id::text FROM stopped_repository WHERE workspace_id=981001 AND provider_id=981001
                    AND native_id=91 AND receipt='00000000-0000-0000-0000-000000000091'
                """)).containsExactly("981001");
        assertThat(PracticeMigrationFixture.column(owner, """
                SELECT connection_id::text || '/' || source_tool FROM item WHERE id IN (981015,981021) ORDER BY id
                """)).containsExactly("981005/GITLAB", "981032/GITLAB");
        assertThat(PracticeMigrationFixture.column(owner, """
                SELECT coalesce(connection_id::text,'unassigned') FROM stopped_repository
                WHERE workspace_id IN (981001,981005,981012) AND native_id IN (91,92) AND receipt IS NULL ORDER BY workspace_id
                """))
                .containsExactly("unassigned", "unassigned", "unassigned");
        PracticeMigrationFixture.execute(owner, """
                INSERT INTO repository_to_monitor(id,workspace_id,connection_id,provider_id,name_with_owner,native_id,generated_paths)
                VALUES (981020,981001,981020,981002,'lab/api',42,'[]');
                INSERT INTO item(workspace_id,connection_id,source_tool,kind,source_id) VALUES (981001,981020,'GITLAB','scm.repository',981001);
                """);
        assertThat(PracticeMigrationFixture.column(owner, """
                SELECT connection_id::text || '/' || source_tool FROM item
                    WHERE workspace_id=981001 AND kind='scm.repository' AND source_id=981001 ORDER BY connection_id
                """)).containsExactly("981001/GITLAB", "981020/GITLAB");
        assertThat(PracticeMigrationFixture.column(owner, """
                SELECT id::text FROM repository_to_monitor WHERE workspace_id=981001 AND connection_id=981001 AND provider_id=981001
                """)).containsExactly("981001");
        for (var role : List.of(owner, app)) {
            assertThat(PracticeMigrationFixture.column(role, """
                SELECT id::text FROM repository_to_monitor WHERE provider_id=981002 AND native_id=42 ORDER BY id
                """))
                    .containsExactly("981002", "981013", "981014", "981020");
        }
        assertThat(PracticeMigrationFixture.column(app, """
            DELETE FROM workspace_organization WHERE workspace_id=981001 RETURNING organization_id::text
            """)).isEmpty();
        assertThat(PracticeMigrationFixture.column(owner, """
                SELECT organization_id::text FROM workspace_organization WHERE workspace_id=981001
                """)).containsExactly("981001");
        assertThatThrownBy(() -> PracticeMigrationFixture.execute(owner, """
                INSERT INTO item(workspace_id,connection_id,source_tool,kind,source_id)
                VALUES (981001,981020,'GITHUB','scm.repository',981002)
                """))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("sfk_item_connection");
        assertThatThrownBy(() -> PracticeMigrationFixture.execute(owner, """
                INSERT INTO item(workspace_id,connection_id,source_tool,kind,parent_id,path) VALUES (981001,981020,'GITLAB','scm.file',981001,'other')
                """))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("item parent");
        assertThatThrownBy(() -> PracticeMigrationFixture.execute(owner, """
                INSERT INTO repository_to_monitor(workspace_id,connection_id,provider_id,name_with_owner,native_id,generated_paths)
                VALUES (981002,981001,981001,'lab/other',99,'[]')
                """))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("sfk_monitor_connection");
        assertThatThrownBy(() -> PracticeMigrationFixture.execute(owner, """
                INSERT INTO repository_to_monitor(workspace_id,connection_id,provider_id,name_with_owner,native_id,generated_paths)
                VALUES (981001,981001,981001,'LAB/API',99,'[]')
                """))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("uk_monitor_path");
    }

    private static void seedResults(PostgreSQLTestContainer.TestDatabase owner) {
        NativePracticeFixture.seed(owner, "result-parent.sql");
        PracticeMigrationFixture.execute(owner, """
            BEGIN;
            INSERT INTO membership(workspace_id,account_id,role,role_source) VALUES (981002,981002,'MEMBER','PERSON');
            INSERT INTO issue(issue_type,id,native_id,provider_id,repository_id,number,comments_count,is_locked)
            OVERRIDING SYSTEM VALUE SELECT 'PULL_REQUEST',n,n,981002,981002,n,0,false FROM generate_series(981060,981062) n;
            INSERT INTO item(id,workspace_id,kind,parent_id,source_id,source_provider_id,source_native_id) VALUES
                (981060,981002,'scm.pull_request',981002,981060,981002,981060),
                (981061,981002,'scm.pull_request',981002,981061,981001,981061),
                (981062,981002,'scm.pull_request',981002,981062,981001,981062);
            INSERT INTO practice(id,workspace_id,slug,kind,current_version_id,feedback_mode)
            VALUES(981060,981002,'description','scm.pull_request',981060,'AUTOMATIC');
            INSERT INTO practice_version(id,workspace_id,practice_id,number,definition)
            SELECT 981060,981002,981060,1,definition FROM practice_version WHERE id=978005;
            INSERT INTO review(id,workspace_id,item_id,item_kind,kind,item_version,origin,status,ordered_at,version_kind,audience)
            SELECT gen_random_uuid(),workspace_id,id,kind,'ITEM','v1','REQUEST','QUEUED',now(),'ITEM_REVISION','PERSONAL'
            FROM item WHERE id IN (981060,981061,981062);
            INSERT INTO review_practice(review_id,workspace_id,practice_id,practice_version_id,status,level)
            SELECT id,workspace_id,981060,981060,'READY','ITEM' FROM review WHERE item_id IN (981060,981061,981062);
            INSERT INTO agent_run(id,workspace_id,kind,band,concurrency_key,state,stop_reason,ended_at)
            SELECT id,workspace_id,'REVIEW','BATCH','review:'||id,'ENDED','COMPLETED',now()
            FROM review WHERE item_id IN (981060,981061,981062);
            INSERT INTO review_job(id,review_id,workspace_id,status,processing_status,input,config_snapshot,
                trace_id,submitted_at,run_id,completed_at,capture,output,outcome)
            SELECT id,id,workspace_id,'COMPLETED',CASE WHEN item_id=981061 THEN 'PENDING' ELSE 'DONE' END,
                '{}','{}',repeat('f',32),now(),id,now(),'{"unreadIssues":["quoted"],"kept":true}',
                '{"text":"quoted"}','PROVIDER_UNAVAILABLE'
            FROM review WHERE item_id IN (981060,981061,981062);
            INSERT INTO review_item(review_id,workspace_id,practice_id,item_id,item_kind,item_version,job_id)
            SELECT id,workspace_id,981060,item_id,item_kind,item_version,id FROM review WHERE item_id IN (981060,981061,981062);
            INSERT INTO result(id,workspace_id,review_id,practice_id,practice_version_id,item_id,item_kind,item_version,
                person_account_id,outcome,summary,explanation,evidence,facts,recorded_at,source_kinds)
            SELECT gen_random_uuid(),workspace_id,id,981060,981060,item_id,item_kind,item_version,
                981002,'NOT_MET','Quoted text','Explain it','{"citations":[{"quote":"quoted"}]}','{}','2026-01-02T00:00:00Z',
                CASE WHEN item_id=981062 THEN ARRAY['scm.pull-request.core'] END
            FROM review WHERE item_id IN (981060,981061,981062);
            INSERT INTO problem(id,workspace_id,result_id,position,severity,summary,explanation,citations,basis,next_step)
            SELECT gen_random_uuid(),workspace_id,id,1,'MINOR','Quoted text','Explain it',
                '[{"sourceKind":"scm.pull-request.core","quote":"quoted"}]','{}','Write a description'
            FROM result WHERE item_id IN (981060,981061,981062);
            INSERT INTO result_mark(id,workspace_id,result_id,reason,removed_at,removal_reason)
            SELECT gen_random_uuid(),workspace_id,id,'Initial decision',now(),'Reconsidered'
            FROM result WHERE item_id=981061;
            INSERT INTO result_mark(id,workspace_id,result_id,reason)
            SELECT gen_random_uuid(),workspace_id,id,'Current decision' FROM result WHERE item_id IN (981060,981061,981062);
            COMMIT;
            """);
    }
}
