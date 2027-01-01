package de.tum.cit.aet.hephaestus.platform.persistence;

import static de.tum.cit.aet.hephaestus.platform.persistence.PracticeDatabase.column;
import static de.tum.cit.aet.hephaestus.platform.persistence.PracticeDatabase.execute;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.SQLException;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

@Tag("database")
class ResultItemDatabaseTest {
    @ParameterizedTest
    @ValueSource(strings = {"prod", "dev"})
    void shouldKeepTheFactsOfAResultImmutable(String context) throws Exception {
        var database = PracticeDatabase.withHistory(context);

        assertThat(column(database, """
                SELECT tgname FROM pg_trigger WHERE tgenabled='O'
                AND tgrelid IN ('review_item'::regclass, 'result'::regclass)
                AND tgname IN ('review_item_scope','review_item_write_update','result_whole','result_facts')
                ORDER BY tgname
                """))
                .containsExactly("result_facts", "result_whole", "review_item_scope", "review_item_write_update");
        assertThatThrownBy(() -> execute(database, """
                UPDATE result SET item_kind='scm.issue' WHERE id='00000000-0000-0000-0000-000000992141'
                """))
                .hasRootCauseInstanceOf(SQLException.class)
                .hasMessageContaining("result facts are immutable");
    }
}
