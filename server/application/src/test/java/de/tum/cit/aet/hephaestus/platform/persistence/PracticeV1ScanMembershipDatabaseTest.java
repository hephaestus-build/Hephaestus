package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.SQLException;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

@Tag("database")
class PracticeV1ScanMembershipDatabaseTest {
    @Test
    void shouldKeepTheWriterInChargeOfScanFilesAfterAllMigrations() throws Exception {
        // The trial migration also replaces this function. If it runs last it restores both reads.
        var database = PracticeMigrationFixture.migratedDatabase("prod");
        assertThat(PracticeMigrationFixture.column(database, """
                SELECT pg_get_functiondef(tgfoid) FROM pg_trigger
                WHERE tgrelid = 'public.result'::regclass AND tgname = 'result_insert'
                """))
                .singleElement()
                .asString()
                .doesNotContainPattern("(?i)\\b(?:FROM|JOIN)\\s+(?:public\\.)?(?:item|practice_version)\\b");
    }

    @ParameterizedTest
    @ValueSource(strings = {"prod", "dev"})
    void shouldKeepScanMembershipAndReuseIndependentOfJobRetention(String context) throws Exception {
        var database = NativePracticeFixture.resultParent(context);
        PracticeMigrationFixture.execute(database, """
            BEGIN;
            INSERT INTO item(id,workspace_id,kind,source_id) VALUES(978008,978001,'scm.repository',42);
            INSERT INTO practice_version(id,workspace_id,practice_id,number,definition)
            SELECT 999831,p.workspace_id,p.id,2,jsonb_set(v.definition,'{scan}',
                '{"itemKind":"scm.file","include":["**/*"],"exclude":[],"context":[],"reads":{"contract":"3.0.0","sources":[{"source":"scm.repository.tree","need":"COMPLETE"}]}}')
            FROM practice p JOIN practice_version v ON v.id=p.current_version_id WHERE p.id=978004;
            UPDATE practice SET current_version_id=999831 WHERE id=978004;
            INSERT INTO item(id,workspace_id,kind,parent_id,path)
            SELECT files.n,978001,'scm.file',id,files.path FROM item CROSS JOIN (VALUES(999841,'a.ts'),(999842,'b.ts')) files(n,path)
            WHERE workspace_id=978001 AND kind='scm.repository' AND source_id=42;
            INSERT INTO review(id,workspace_id,item_id,item_kind,kind,item_version,origin,status,budget_usd,ordered_at,version_kind,audience)
            SELECT '00000000-0000-0000-0000-000000999811',978001,id,kind,'SCAN','repository-head','REQUEST','QUEUED',0.125,now(),
              'REPOSITORY_COMMIT','OPERATIONAL'
            FROM item WHERE workspace_id=978001 AND kind='scm.repository' AND source_id=42;
            INSERT INTO review_practice(review_id,workspace_id,practice_id,practice_version_id,status,items_listed,listing_complete,level)
            VALUES('00000000-0000-0000-0000-000000999811',978001,978004,999831,'READY',2,true,'MEMBER');
            INSERT INTO review_item(review_id,workspace_id,practice_id,item_id,item_kind,item_path,item_version)
            VALUES('00000000-0000-0000-0000-000000999811',978001,978004,999841,'scm.file','a.ts','file-a-head'),
                ('00000000-0000-0000-0000-000000999811',978001,978004,999842,'scm.file','b.ts','file-b-head');
            INSERT INTO agent_run(id,workspace_id,kind,band,concurrency_key,state,stop_reason,ended_at)
            VALUES('00000000-0000-0000-0000-000000999831',978001,'REVIEW','BATCH','review:a','ENDED','COMPLETED',now()),
                ('00000000-0000-0000-0000-000000999832',978001,'REVIEW','BATCH','review:b','ENDED','COMPLETED',now()),
                ('00000000-0000-0000-0000-000000999833',978001,'REVIEW','BATCH','review:c','QUEUED',NULL,NULL),
                ('00000000-0000-0000-0000-000000999834',978001,'REVIEW','BATCH','review:d','QUEUED',NULL,NULL);
            INSERT INTO review_job(id,review_id,workspace_id,status,processing_status,input,config_snapshot,trace_id,submitted_at,run_id,completed_at)
            VALUES('00000000-0000-0000-0000-000000999821','00000000-0000-0000-0000-000000999811',978001,'COMPLETED','DONE','{}','{}',repeat('f',32),'2026-01-01T00:00:00Z','00000000-0000-0000-0000-000000999831','2026-01-01T00:00:00Z'),
                ('00000000-0000-0000-0000-000000999822','00000000-0000-0000-0000-000000999811',978001,'COMPLETED','DONE','{}','{}',repeat('f',32),'2026-01-01T00:00:00Z','00000000-0000-0000-0000-000000999832','2026-01-01T00:00:00Z'),
                ('00000000-0000-0000-0000-000000999823','00000000-0000-0000-0000-000000999811',978001,'QUEUED','NONE','{}','{}',repeat('f',32),'2026-01-01T00:00:00Z','00000000-0000-0000-0000-000000999833',NULL);
            INSERT INTO result(id,workspace_id,review_id,practice_id,practice_version_id,item_id,item_kind,item_path,item_version,outcome,coverage,recorded_at)
            VALUES('00000000-0000-0000-0000-000000999851',978001,'00000000-0000-0000-0000-000000999811',978004,999831,999841,'scm.file','a.ts','file-a-head','MET','{}',now());
            UPDATE review_item SET state='JUDGED',result_id='00000000-0000-0000-0000-000000999851',job_id='00000000-0000-0000-0000-000000999821'
            WHERE review_id='00000000-0000-0000-0000-000000999811' AND item_id=999841;
            COMMIT;
            """);
        assertThatThrownBy(() -> PracticeMigrationFixture.execute(database, """
            INSERT INTO review_job(id,review_id,workspace_id,status,input,config_snapshot,trace_id,submitted_at,run_id)
            VALUES(gen_random_uuid(),'00000000-0000-0000-0000-000000999811',978001,'QUEUED','{}','{}',repeat('f',32),'2026-01-01T00:00:00Z','00000000-0000-0000-0000-000000999834')
            """))
                .hasRootCauseInstanceOf(SQLException.class)
                .hasMessageContaining("uk_review_job_active_review");
        assertThatThrownBy(() -> PracticeMigrationFixture.execute(database, """
            INSERT INTO review_item(review_id,workspace_id,practice_id,item_id,item_kind,item_path,item_version)
            VALUES('00000000-0000-0000-0000-000000978011',978001,978004,999841,'scm.file','a.ts','file-a-head')
            """))
                .hasRootCauseInstanceOf(SQLException.class)
                .hasMessageContaining("outside review scope");
        PracticeMigrationFixture.execute(database, """
            DELETE FROM review_job WHERE id='00000000-0000-0000-0000-000000999821';
            UPDATE review_job SET status='CANCELLED',processing_status='DONE',cancellation_reason='CANCELLED_BY_ADMIN',completed_at=now() WHERE id='00000000-0000-0000-0000-000000999823';
            UPDATE agent_run SET state='ENDED',leased_until=NULL,stop_reason='CANCELLED',ended_at=now() WHERE id=(SELECT run_id FROM review_job WHERE id='00000000-0000-0000-0000-000000999823');
            UPDATE review SET status='PARTIAL',stop_reason='DEADLINE',completed_at=now() WHERE id='00000000-0000-0000-0000-000000999811';
            INSERT INTO review(id,workspace_id,item_id,item_kind,kind,item_version,origin,status,budget_usd,ordered_at,version_kind,audience)
            SELECT '00000000-0000-0000-0000-000000999812',workspace_id,item_id,item_kind,kind,item_version,origin,'QUEUED',budget_usd,now(),
              version_kind,audience
            FROM review WHERE id='00000000-0000-0000-0000-000000999811';
            INSERT INTO review_practice(review_id,workspace_id,practice_id,practice_version_id,status,level)
            VALUES('00000000-0000-0000-0000-000000999812',978001,978004,999831,'READY','MEMBER');
            INSERT INTO review_item(review_id,workspace_id,practice_id,item_id,item_kind,item_path,item_version,state,result_id)
            VALUES('00000000-0000-0000-0000-000000999812',978001,978004,999841,'scm.file','a.ts','file-a-head','REUSED','00000000-0000-0000-0000-000000999851');
            """);
        PracticeMigrationFixture.execute(database, """
            UPDATE review SET status='PARTIAL',stop_reason='DEADLINE',completed_at=now()
            WHERE id='00000000-0000-0000-0000-000000999812';
            INSERT INTO review(id,workspace_id,item_id,item_kind,kind,item_version,origin,status,budget_usd,ordered_at,version_kind,audience)
            SELECT '00000000-0000-0000-0000-000000999813',workspace_id,item_id,item_kind,'SCAN','repository-head-v2',
              origin,'QUEUED',budget_usd,now(),version_kind,audience FROM review
            WHERE id='00000000-0000-0000-0000-000000999811';
            INSERT INTO review_practice(review_id,workspace_id,practice_id,practice_version_id,status,level)
            VALUES('00000000-0000-0000-0000-000000999813',978001,978004,999831,'READY','MEMBER');
            """);
        assertThatThrownBy(() -> PracticeMigrationFixture.execute(database, """
            INSERT INTO review_item(review_id,workspace_id,practice_id,item_id,item_kind,item_path,item_version,state,result_id)
            VALUES('00000000-0000-0000-0000-000000999813',978001,978004,999841,'scm.file','a.ts','file-a-head-v2','REUSED',
              '00000000-0000-0000-0000-000000999851')
            """))
                .hasRootCauseInstanceOf(SQLException.class)
                .hasMessageContaining("assignment result differs from frozen work/practice");
        assertThat(PracticeMigrationFixture.column(
                        database,
                        "SELECT (job_id IS NULL)::text || '|' || state FROM review_item WHERE"
                                + " review_id='00000000-0000-0000-0000-000000999811' AND item_id=999841"))
                .containsExactly("true|JUDGED");
        assertThat(PracticeMigrationFixture.column(
                        database,
                        "SELECT a.state || '|' || r.status FROM review_item a JOIN review r ON"
                                + " r.id=a.review_id WHERE a.review_id='00000000-0000-0000-0000-000000999811' AND"
                                + " a.item_id=999842"))
                .containsExactly("LISTED|PARTIAL");
        assertThat(PracticeMigrationFixture.column(
                        database,
                        "SELECT state || '|' || r.review_id FROM review_item a JOIN result r ON"
                                + " r.id=a.result_id WHERE a.review_id='00000000-0000-0000-0000-000000999812'"))
                .containsExactly("REUSED|00000000-0000-0000-0000-000000999811");
    }
}
