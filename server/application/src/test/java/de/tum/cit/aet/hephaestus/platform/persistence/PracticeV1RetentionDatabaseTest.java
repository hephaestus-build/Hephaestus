package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.SQLException;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

@Tag("database")
class PracticeV1RetentionDatabaseTest {

    @ParameterizedTest
    @ValueSource(strings = {"prod", "dev"})
    void shouldRequireProductCleanupBeforeMembershipAndKeepTheSharedProviderRows(String context) throws Exception {
        var database = PracticeMigrationFixture.migratedDatabase(context);
        assertThatThrownBy(() -> PracticeMigrationFixture.execute(
                        database, "DELETE FROM membership WHERE workspace_id=992101 AND account_id=992106"))
                .rootCause()
                .isInstanceOfSatisfying(
                        SQLException.class,
                        error -> assertThat(error.getSQLState()).isEqualTo("23001"));
        PracticeMigrationFixture.execute(database, """
            DELETE FROM feedback WHERE workspace_id=992101 AND person_account_id=992106;
            DELETE FROM review_item WHERE workspace_id=992101 AND (review_id,practice_id,item_id) IN
                (SELECT review_id,practice_id,item_id FROM review_check WHERE workspace_id=992101 AND about_account_id=992106);
            DELETE FROM review_check WHERE workspace_id=992101 AND about_account_id=992106;
            DELETE FROM problem WHERE workspace_id=992101 AND about_account_id=992106;
            DELETE FROM membership WHERE workspace_id=992101 AND account_id=992106;
            """);
        assertThat(PracticeMigrationFixture.column(
                        database,
                        "SELECT (SELECT count(*) FROM problem WHERE workspace_id=992101)::text || '|' ||"
                                + " (SELECT count(*) FROM check_mark WHERE workspace_id=992101) || '|' || (SELECT"
                                + " count(*) FROM feedback_copy WHERE workspace_id=992101)"))
                .containsExactly("0|0|0");
        assertThat(PracticeMigrationFixture.column(
                        database,
                        "SELECT (SELECT count(*) FROM github.pull_request WHERE id=992109)::text || '|' || (SELECT count(*)"
                                + " FROM github.repository WHERE id=992108) || '|' || (SELECT count(*) FROM membership"
                                + " WHERE workspace_id=992201)"))
                .containsExactly("1|1|1");
    }
}
