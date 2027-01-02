package de.tum.cit.aet.hephaestus.platform.persistence;

import static de.tum.cit.aet.hephaestus.platform.persistence.PracticeDatabase.column;
import static de.tum.cit.aet.hephaestus.platform.persistence.PracticeDatabase.execute;
import static de.tum.cit.aet.hephaestus.platform.persistence.PracticeDatabase.withHistory;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer.TestDatabase;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** Pull request 22 closes issue 21. Comment c1 of issue 21 has two links, and the item of one is not imported yet. */
@Tag("database")
class ItemRelationDatabaseTest {
    private static final String ROWS = """
            INSERT INTO item(id,workspace_id,kind,source_tool,server_id,native_id) VALUES
                (21,992101,'github.issue','GITHUB',992102,'2100'),
                (22,992101,'github.pull_request','GITHUB',992102,'2200');
            INSERT INTO item_connection(workspace_id,connection_id,item_id,source_tool,server_id)
            SELECT 992101,992700,id,'GITHUB',992102 FROM item WHERE id IN (21,22);
            INSERT INTO item_relation(id,workspace_id,connection_id,from_item_id,from_part_type,from_part_key,
                from_version,type,native_type,to_item_id,to_link,origin) VALUES
                (901,992101,992700,22,NULL,NULL,'v1','closes','closingIssuesReferences',21,NULL,'PROVIDER'),
                (902,992101,992700,21,'comment','c1','v1','mentions',NULL,22,NULL,'TEXT'),
                (903,992101,992700,21,'comment','c1','v1','mentions',NULL,NULL,repeat('a',64),'TEXT');
            """;

    private static TestDatabase database() throws Exception {
        var database = withHistory("prod");
        execute(database, ROWS);
        return database;
    }

    @Test
    void shouldShowEachRelationWithATargetAndNoneThatWaitsForOne() throws Exception {
        assertThat(column(database(), """
                SELECT concat_ws(' ', key, from_item_id, from_part_type, from_part_key, type, native_type, to_item_id, origin)
                FROM relation_edge WHERE from_item_id IN (21,22) ORDER BY key
                """))
                .containsExactly(
                        "901 22 closes closingIssuesReferences 21 PROVIDER", "902 21 comment c1 mentions 22 TEXT");
    }

    @Test
    void shouldShowTheHomeOfAnItemAsARelationWithoutACopy() throws Exception {
        var database = database();
        execute(database, "UPDATE item_connection SET parent_item_id=21 WHERE workspace_id=992101 AND item_id=22");
        assertThat(column(database, """
                SELECT concat_ws(' ', key, from_item_id, connection_id, type, to_item_id, origin)
                FROM relation_edge WHERE type='contained_in' AND from_item_id=22
                """)).containsExactly("in:22 22 992700 contained_in 21 PROVIDER");
        assertThat(column(database, "SELECT count(*) FROM item_relation WHERE type='contained_in'"))
                .containsExactly("0");
    }

    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            value = {
                "UPDATE item_relation SET from_part_key=NULL WHERE id=902 | ck_item_relation_from_part",
                "UPDATE item_relation SET to_part_key='c1' WHERE id=902 | ck_item_relation_to_part",
                "UPDATE item_relation SET origin='MODEL' WHERE id=902 | ck_item_relation_origin",
                "UPDATE item_relation SET since='2027-01-02',until='2027-01-01' WHERE id=901 | ck_item_relation_period",
                "UPDATE item_relation SET to_item_id=NULL WHERE id=902 | ck_item_relation_target",
                "UPDATE item_relation SET to_link=repeat('b',64) WHERE id=902 | ck_item_relation_target",
                "UPDATE item_relation SET origin='PROVIDER' WHERE id=903 | ck_item_relation_target",
                "UPDATE item_relation SET to_item_id=22 WHERE id=901 | ck_item_relation_self",
                "UPDATE item_relation SET to_item_id=21 WHERE id=902 | ck_item_relation_self",
                "UPDATE item_relation SET to_item_id=21,to_part_type='comment',to_part_key='c1' WHERE id=902 | ck_item_relation_self",
            })
    void shouldRefuseARelationThatCannotBe(String write, String rule) throws Exception {
        var database = database();
        assertThatThrownBy(() -> execute(database, write)).hasStackTraceContaining(rule);
    }

    @Test
    void shouldAcceptARelationBetweenTwoPartsOfOneItem() throws Exception {
        var database = database();
        execute(
                database,
                "UPDATE item_relation SET to_item_id=21,to_part_type='comment',to_part_key='c2' WHERE id=902");
        assertThat(column(database, "SELECT to_part_key FROM relation_edge WHERE key='902'"))
                .containsExactly("c2");
    }

    @Test
    void shouldKeepARelationOfTheProviderOnceForEachStart() throws Exception {
        var database = database();
        String again = """
                INSERT INTO item_relation(workspace_id,connection_id,from_item_id,from_version,type,to_item_id,since,origin)
                SELECT workspace_id,connection_id,from_item_id,'v2',type,to_item_id,%s,origin FROM item_relation WHERE id=901
                """;
        assertThatThrownBy(() -> execute(database, again.formatted("NULL")))
                .hasStackTraceContaining("uq_item_relation_native");
        execute(database, again.formatted("timestamptz '2027-01-01'"));
        assertThat(column(database, "SELECT count(*) FROM relation_edge WHERE type='closes' AND from_item_id=22"))
                .containsExactly("2");
    }
}
