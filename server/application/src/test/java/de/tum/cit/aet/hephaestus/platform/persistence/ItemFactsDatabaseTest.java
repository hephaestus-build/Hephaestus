package de.tum.cit.aet.hephaestus.platform.persistence;

import static de.tum.cit.aet.hephaestus.platform.persistence.PracticeDatabase.column;
import static de.tum.cit.aet.hephaestus.platform.persistence.PracticeDatabase.execute;
import static de.tum.cit.aet.hephaestus.platform.persistence.PracticeDatabase.withHistory;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.postgresql.util.PSQLException;

@Tag("database")
class ItemFactsDatabaseTest {
    @Test
    void shouldPermitOnlyTheOwnerToChangeFactsAndNeverChangeIdentity() throws Exception {
        var database = withHistory("prod");
        for (String change : List.of(
                "parent_id=NULL", "source_id=102", "kind='scm.issue'", "source_tool='GITLAB'", "created_at=now()")) {
            assertThatThrownBy(() -> execute(database, "UPDATE item SET " + change + " WHERE id=4"))
                    .hasMessageContaining("item identity is immutable");
        }
        var application = PostgreSQLTestContainer.asApplication(database);
        for (String write : List.of(
                "UPDATE item SET title='Words' WHERE id=4",
                "INSERT INTO item(workspace_id,kind,source_id,source_tool,listed,title) VALUES (992101,'scm.issue',102,'GITHUB',true,'Hidden')",
                "INSERT INTO item_person(item_id,workspace_id,user_id,role) VALUES (4,992101,992103,'ASSIGNEE')")) {
            assertThatThrownBy(() -> execute(application, write))
                    .rootCause()
                    .isInstanceOfSatisfying(
                            PSQLException.class,
                            error -> assertThat(error.getSQLState()).isEqualTo("42501"));
        }
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "UPDATE github.pull_request SET deleted_at=now()",
                "UPDATE github.pull_request SET authored_text_erased=true, title=NULL",
                "DELETE FROM github.pull_request"
            })
    void shouldRemoveWordsAndPeopleWhenTheSourceCanNoLongerBeShown(String change) throws Exception {
        var database = withHistory("prod");
        String shown = "SELECT title || ':' || user_id FROM item i JOIN item_person p ON p.item_id=i.id WHERE i.id=4";
        assertThat(column(database, shown)).containsExactly("Add retry:992103");
        execute(database, change + " WHERE id=992109");
        assertThat(column(database, "SELECT (NOT listed AND title IS NULL AND url IS NULL)::text FROM item WHERE id=4"))
                .containsExactly("true");
        assertThat(column(database, "SELECT user_id::text FROM item_person WHERE item_id=4"))
                .isEmpty();
        assertThatThrownBy(() -> execute(database, "UPDATE item SET title='Hidden' WHERE id=4"))
                .hasMessageContaining("ck_item_listed");
    }

    @Test
    void shouldRefreshOnlyChangedItemsAtCommit() throws Exception {
        var database = withHistory("prod");
        var root = column(database, "SELECT xmin::text FROM item WHERE id=1");
        execute(database, "UPDATE github.pull_request SET title='Revised' WHERE id=992109");
        assertThat(column(database, "SELECT title FROM item WHERE id=4")).containsExactly("Revised");
        var changed = column(database, "SELECT xmin::text FROM item WHERE id=4");
        execute(database, "UPDATE github.pull_request SET title=title WHERE id=992109");
        assertThat(column(database, "SELECT xmin::text FROM item WHERE id=4")).isEqualTo(changed);
        assertThat(column(database, "SELECT xmin::text FROM item WHERE id=1")).isEqualTo(root);
    }

    @Test
    void shouldWatchEachColumnReadByTheProviderViews() throws Exception {
        var database = withHistory("prod");
        String unwatched = """
                SELECT DISTINCT d.refobjid::regclass || '.' || a.attname
                FROM pg_rewrite v JOIN pg_depend d ON d.classid = 'pg_rewrite'::regclass AND d.objid = v.oid
                    AND d.refclassid='pg_class'::regclass AND d.refobjsubid > 0
                    JOIN pg_attribute a ON a.attrelid = d.refobjid AND a.attnum = d.refobjsubid
                WHERE v.ev_class IN ('github.item_roots'::regclass, 'github.item_facts'::regclass, 'github.item_people'::regclass,
                                    'gitlab.item_roots'::regclass, 'gitlab.item_facts'::regclass, 'gitlab.item_people'::regclass)
                  AND (SELECT relkind FROM pg_class WHERE oid = d.refobjid) = 'r'
                  AND (NOT EXISTS (SELECT FROM pg_trigger t WHERE t.tgrelid=d.refobjid AND t.tgname='item_watch_row' AND t.tgenabled='A')
                      OR NOT EXISTS (SELECT FROM pg_trigger t WHERE t.tgrelid=d.refobjid AND t.tgname='item_watch_change'
                          AND t.tgenabled='A' AND d.refobjsubid=ANY(t.tgattr::int2[])))
                """;
        assertThat(column(database, unwatched)).isEmpty();
        execute(database, "ALTER TABLE github.pull_request DISABLE TRIGGER item_watch_change");
        assertThat(column(database, unwatched)).contains("github.pull_request.title");
        execute(database, "SELECT item_watch()");
        assertThat(column(database, unwatched)).isEmpty();
    }
}
