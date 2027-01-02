package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("database")
class CapturedWorkDatabaseTest {
    /** Both members sent board 1. Board 2 has a version of the other member only. */
    @Test
    void shouldShowASenderOnlyTheBoardsAndVersionsThatTheySentWhenNoWorkspaceIsBound() {
        var database = NativePracticeFixture.checkParent("prod");
        PracticeDatabase.execute(database, """
                INSERT INTO account(id,display_name,status) VALUES (978007,'Sender','ACTIVE'),(978008,'Other','ACTIVE');
                INSERT INTO captured_work(id,workspace_id,kind,source_key,created_at)
                SELECT 978100 + n,978001,'figma.board',gen_random_uuid(),now() FROM generate_series(1,2) n;
                INSERT INTO captured_version(id,workspace_id,account_id,work_id,sequence_number,request_key,title,content,
                    content_sha256,normalizer_id,normalizer_version,extent,captured_at,expires_at)
                SELECT gen_random_uuid(),978001,sender,work,number,gen_random_uuid(),title,'board'::bytea,
                    encode(sha256('board'::bytea),'hex'),'test',1,'WHOLE_PAGE',now(),now() + interval '30 days'
                FROM (VALUES (978007,978101,1,'mine'),(978008,978101,2,'theirs'),(978008,978102,1,'theirs too'))
                    versions(sender,work,number,title)
                """);
        var app = PostgreSQLTestContainer.asApplication(database);
        var sender = new PostgreSQLTestContainer.TestDatabase(
                app.jdbcUrl() + "%20-c%20hephaestus.owner_account=978007", app.username(), app.password());

        assertThat(PracticeDatabase.column(sender, "SELECT id FROM captured_work"))
                .containsExactly("978101");
        assertThat(PracticeDatabase.column(sender, "SELECT title FROM captured_version"))
                .containsExactly("mine");
        // A new column of the shared row is visible to each sender, so it must say nothing about another one.
        assertThat(PracticeDatabase.column(database, """
                SELECT attname FROM pg_attribute WHERE attrelid = 'captured_work'::regclass
                  AND attnum > 0 AND NOT attisdropped ORDER BY attname
                """))
                .containsExactly("created_at", "id", "kind", "source_key", "workspace_id");
    }
}
