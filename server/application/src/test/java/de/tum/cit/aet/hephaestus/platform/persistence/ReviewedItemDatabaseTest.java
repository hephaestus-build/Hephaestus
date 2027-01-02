package de.tum.cit.aet.hephaestus.platform.persistence;

import static de.tum.cit.aet.hephaestus.platform.persistence.PracticeDatabase.execute;
import static de.tum.cit.aet.hephaestus.platform.persistence.PracticeDatabase.withHistory;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.SQLException;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

@Tag("database")
class ReviewedItemDatabaseTest {
    @ParameterizedTest
    @ValueSource(strings = {"prod", "dev"})
    void shouldKeepTheFactsOfACheckImmutable(String context) throws Exception {
        var database = withHistory(context);

        assertThat(PracticeDatabase.column(database, """
                SELECT tgname FROM pg_trigger WHERE tgenabled='O'
                AND tgrelid IN ('review_item'::regclass, 'review_check'::regclass)
                AND tgname IN ('review_item_scope','review_item_write_update','check_whole','check_facts')
                ORDER BY tgname
                """))
                .containsExactly("check_facts", "check_whole", "review_item_scope", "review_item_write_update");
        assertThatThrownBy(() -> execute(database, """
                UPDATE review_check SET item_kind='github.issue' WHERE id='00000000-0000-0000-0000-000000992141'
                """))
                .hasRootCauseInstanceOf(SQLException.class)
                .hasMessageContaining("result facts are immutable");
    }
}
