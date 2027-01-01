package de.tum.cit.aet.hephaestus.platform.persistence;

import static de.tum.cit.aet.hephaestus.platform.persistence.PracticeDatabase.column;
import static de.tum.cit.aet.hephaestus.platform.persistence.PracticeDatabase.execute;
import static de.tum.cit.aet.hephaestus.platform.persistence.PracticeDatabase.withHistory;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ReadableItems;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.postgresql.util.PSQLException;

@Tag("database")
class ItemFactsDatabaseTest {
    private static final String SHOWN = "SELECT w.title || ':' || p.user_id"
            + ReadableItems.NATIVE_WORK
            + " JOIN item_connection c ON c.workspace_id=i.workspace_id AND c.item_id=i.id CROSS JOIN "
            + ReadableItems.PARTICIPANTS
            + " p WHERE i.id=4 AND p.role='AUTHOR'";

    @Test
    void shouldProtectTheNativeIdentityFromBothRoles() throws Exception {
        var database = withHistory("prod");
        var application = PostgreSQLTestContainer.asApplication(database);
        for (String change :
                List.of("native_id='99'", "kind='github.discussion'", "created_at=created_at+interval '1 second'")) {
            String write = "UPDATE item SET " + change + " WHERE id=4";
            assertThatThrownBy(() -> execute(database, write)).hasMessageContaining("Item identity is immutable");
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
        assertThat(column(database, SHOWN)).containsExactly("Add retry:992103");
        execute(database, change + " WHERE id=992109");
        assertThat(column(database, SHOWN)).isEmpty();
    }

    @Test
    void shouldReadTheCurrentTitleWithoutWritingTheItem() throws Exception {
        var database = withHistory("prod");
        var before = column(database, "SELECT xmin::text FROM item WHERE id IN (1,4) ORDER BY id");
        execute(database, "UPDATE github.pull_request SET title='Revised' WHERE id=992109");
        assertThat(column(database, SHOWN)).containsExactly("Revised:992103");
        assertThat(column(database, "SELECT xmin::text FROM item WHERE id IN (1,4) ORDER BY id"))
                .isEqualTo(before);
    }
}
