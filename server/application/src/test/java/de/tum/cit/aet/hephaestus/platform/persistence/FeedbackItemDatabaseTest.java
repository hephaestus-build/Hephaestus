package de.tum.cit.aet.hephaestus.platform.persistence;

import static de.tum.cit.aet.hephaestus.platform.persistence.PracticeMigrationFixture.column;
import static de.tum.cit.aet.hephaestus.platform.persistence.PracticeMigrationFixture.execute;
import static de.tum.cit.aet.hephaestus.platform.persistence.PracticeMigrationFixture.migratedDatabase;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.SQLException;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

@Tag("database")
class FeedbackItemDatabaseTest {
    @ParameterizedTest
    @ValueSource(strings = {"prod", "dev"})
    void shouldCopyTheOriginalKindAndToolWhenTheDatabaseUpgrades(String context) throws Exception {
        var database = migratedDatabase(context);
        assertThat(column(database, """
            SELECT item_kind || '|' || item_tool FROM feedback
            WHERE workspace_id=992101 AND id='00000000-0000-0000-0000-000000992314'
            """)).containsExactly("scm.pull_request|GITHUB");
        assertThat(column(database, """
            SELECT id FROM feedback WHERE item_id IS NULL AND (item_kind IS NOT NULL OR item_tool IS NOT NULL)
            """)).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"prod", "dev"})
    void shouldRequireTheKindAndKeepTheItemInItsWorkspace(String context) throws Exception {
        var database = migratedDatabase(context);
        assertThatThrownBy(() -> execute(database, """
            INSERT INTO feedback(id,workspace_id,review_id,item_id,person_account_id,destination,state,body)
            SELECT gen_random_uuid(),workspace_id,review_id,item_id,person_account_id,'ON_WORK','READY','A suggestion.'
            FROM feedback WHERE id='00000000-0000-0000-0000-000000992314'
            """))
                .hasRootCauseInstanceOf(SQLException.class)
                .hasMessageContaining("ck_feedback_item_kind");
        assertThatThrownBy(() -> execute(database, """
            INSERT INTO feedback(id,workspace_id,review_id,item_id,item_kind,person_account_id,destination,state,body)
            SELECT gen_random_uuid(),workspace_id,review_id,2,'scm.repository',person_account_id,'ON_WORK','READY','A suggestion.'
            FROM feedback WHERE id='00000000-0000-0000-0000-000000992314'
            """))
                .hasRootCauseInstanceOf(SQLException.class)
                .hasMessageContaining("sfk_feedback_item");
    }
}
