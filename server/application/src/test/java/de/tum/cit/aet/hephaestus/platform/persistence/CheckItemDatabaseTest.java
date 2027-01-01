package de.tum.cit.aet.hephaestus.platform.persistence;

import static de.tum.cit.aet.hephaestus.platform.persistence.PracticeMigrationFixture.column;
import static de.tum.cit.aet.hephaestus.platform.persistence.PracticeMigrationFixture.execute;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.LinkedHashMap;
import java.util.List;
import liquibase.Liquibase;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

@Tag("database")
class CheckItemDatabaseTest {
    private static final String CHANGELOG = "-refactor-result-item-origins.xml";

    @ParameterizedTest
    @ValueSource(strings = {"prod", "dev"})
    void shouldKeepTheItemOfEachReviewAssignmentAndResult(String context) throws Exception {
        var database = PracticeMigrationFixture.historyBefore(context, CHANGELOG);
        NativePracticeFixture.seedResultParent(database);
        execute(database, """
            BEGIN;
            INSERT INTO item(id,workspace_id,kind,source_id) VALUES(978008,978001,'scm.repository',42);
            INSERT INTO item(id,workspace_id,kind,parent_id,path)
            VALUES(999841,978001,'scm.file',978008,'src/guide.ts');
            INSERT INTO practice_version(id,workspace_id,practice_id,number,definition)
            SELECT 999831,p.workspace_id,p.id,2,jsonb_set(v.definition,'{scan}',
                '{"itemKind":"scm.file","include":["**/*"],"exclude":[],"context":[],"reads":{"contract":"3.0.0","sources":[{"source":"scm.repository.tree","need":"COMPLETE"}]}}')
            FROM practice p JOIN practice_version v ON v.id=p.current_version_id WHERE p.id=978004;
            UPDATE practice SET current_version_id=999831 WHERE id=978004;
            INSERT INTO review(id,workspace_id,item_id,kind,item_version,origin,status,budget_usd,ordered_at,version_kind,audience)
            VALUES('00000000-0000-0000-0000-000000999811',978001,978008,'SCAN','repository-head','REQUEST','QUEUED',
                   0.125,now(),'REPOSITORY_COMMIT','OPERATIONAL');
            INSERT INTO review_practice(review_id,workspace_id,practice_id,practice_version_id,status,items_listed,listing_complete,level)
            VALUES('00000000-0000-0000-0000-000000999811',978001,978004,999831,'READY',1,true,'MEMBER');
            INSERT INTO review_item(review_id,workspace_id,practice_id,item_id,item_version)
            VALUES('00000000-0000-0000-0000-000000999811',978001,978004,999841,'file-head');
            INSERT INTO review_check(id,workspace_id,review_id,practice_id,practice_version_id,item_id,item_version,outcome,coverage,recorded_at)
            VALUES('00000000-0000-0000-0000-000000999851',978001,'00000000-0000-0000-0000-000000999811',
                   978004,999831,999841,'file-head','MET','{}',now());
            UPDATE review_item SET state='JUDGED',check_id='00000000-0000-0000-0000-000000999851'
            WHERE workspace_id=978001 AND item_id=999841;
            UPDATE item SET removed_at=now() WHERE workspace_id=978001 AND id=999841;
            COMMIT;
            """);
        // Model a historical assignment that the current rules would refuse.
        execute(database, """
            BEGIN;
            ALTER TABLE review_item DISABLE TRIGGER review_item_scope;
            ALTER TABLE review_item DISABLE TRIGGER review_item_write_update;
            UPDATE review_item SET item_version='legacy-file-version' WHERE workspace_id=978001 AND item_id=999841;
            ALTER TABLE review_item ENABLE TRIGGER review_item_write_update;
            ALTER TABLE review_item ENABLE TRIGGER review_item_scope;
            COMMIT;
            """);
        assertThatThrownBy(() -> execute(database, """
            SELECT check_review_item_scope('00000000-0000-0000-0000-000000999811',978004,999841)
            """))
                .hasRootCauseInstanceOf(SQLException.class)
                .hasMessageContaining("assignment result differs from frozen work/practice");
        var tables = List.of("review", "review_item", "review_check");
        var expected = new LinkedHashMap<String, List<@Nullable String>>();
        for (String table : tables) {
            var path = table.equals("review") ? "" : " || '|' || coalesce(i.path,'-')";
            var rows = column(
                    database,
                    "SELECT r.item_id || '|' || i.kind" + path + " FROM " + table
                            + " r JOIN item i ON i.workspace_id=r.workspace_id AND i.id=r.item_id ORDER BY 1");
            assertThat(rows).as(table).isNotEmpty();
            expected.put(table, rows);
        }
        try (var connection =
                        DriverManager.getConnection(database.jdbcUrl(), database.username(), database.password());
                var liquibase = new Liquibase(
                        "db/master.xml",
                        new ClassLoaderResourceAccessor(),
                        DatabaseFactory.getInstance()
                                .findCorrectDatabaseImplementation(new JdbcConnection(connection)))) {
            PracticeMigrationFixture.upgradeOnly(liquibase, context, CHANGELOG);
            for (String table : tables) {
                var path = table.equals("review") ? "" : " || '|' || coalesce(item_path,'-')";
                assertThat(column(
                                database,
                                "SELECT item_id || '|' || item_kind" + path + " FROM " + table + " ORDER BY 1"))
                        .as(table)
                        .isEqualTo(expected.get(table));
            }
            assertThat(column(database, """
                SELECT m.item_kind || '|' || m.item_path || '|' || m.item_version || '|' ||
                       r.item_kind || '|' || r.item_path || '|' || r.item_version
                FROM review_item m JOIN review_check r ON (r.review_id,r.practice_id,r.item_id)=(m.review_id,m.practice_id,m.item_id) AND r.workspace_id=m.workspace_id
                JOIN item i ON i.id=m.item_id AND i.workspace_id=m.workspace_id
                WHERE m.workspace_id=978001 AND m.item_id=999841 AND i.removed_at IS NOT NULL
                """))
                    .containsExactly("scm.file|src/guide.ts|legacy-file-version|scm.file|src/guide.ts|file-head");
            assertThat(column(database, """
                SELECT tgname FROM pg_trigger WHERE tgenabled='O'
                AND tgrelid IN ('review_item'::regclass, 'result'::regclass)
                AND tgname IN ('review_item_scope','review_item_write_update','result_children','check_facts')
                ORDER BY tgname
                """))
                    .containsExactly(
                            "result_children", "check_facts", "review_item_scope", "review_item_write_update");
            assertThatThrownBy(() -> execute(database, """
                UPDATE review_check SET item_kind='scm.issue' WHERE id='00000000-0000-0000-0000-000000992141'
                """))
                    .hasRootCauseInstanceOf(SQLException.class)
                    .hasMessageContaining("result facts are immutable");
            PracticeMigrationFixture.rollbackOnly(liquibase, context, CHANGELOG);
            assertThat(column(database, """
                SELECT column_name FROM information_schema.columns WHERE table_schema='public'
                AND table_name IN ('review','review_item','result') AND column_name IN ('item_kind','item_path')
                """)).isEmpty();
            for (var entry : expected.entrySet()) {
                assertThat(column(database, "SELECT item_id FROM " + entry.getKey()))
                        .as(entry.getKey())
                        .hasSize(entry.getValue().size());
            }
        }
    }
}
