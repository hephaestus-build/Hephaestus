package de.tum.cit.aet.hephaestus.platform.persistence;

import static de.tum.cit.aet.hephaestus.platform.persistence.PracticeDatabase.execute;
import static de.tum.cit.aet.hephaestus.platform.persistence.PracticeDatabase.withHistory;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.SQLException;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

@Tag("database")
class FeedbackItemDatabaseTest {
    @ParameterizedTest
    @ValueSource(strings = {"prod", "dev"})
    void shouldRequireTheKindAndKeepTheItemInItsWorkspace(String context) throws Exception {
        var database = withHistory(context);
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
