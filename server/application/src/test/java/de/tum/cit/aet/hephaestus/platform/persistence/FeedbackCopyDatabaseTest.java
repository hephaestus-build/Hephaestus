package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer.TestDatabase;
import java.sql.SQLException;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

@Tag("database")
class FeedbackCopyDatabaseTest {
    @ParameterizedTest
    @ValueSource(strings = {"prod", "dev"})
    void shouldKeepOnWorkWordsAndAnchorsImmutableAfterTheFence(String context) throws Exception {
        var database = NativePracticeFixture.feedbackParent(context);
        PracticeDatabase.execute(database, """
            INSERT INTO feedback_copy(id,workspace_id,feedback_id,kind,position,body,path,start_line,end_line,side)
            VALUES('00000000-0000-0000-0000-000000998173',978001,'00000000-0000-0000-0000-000000978041','LINE_NOTE',1,'Explain the retry.','retry.ts',10,12,'NEW');
            INSERT INTO comment_placement(copy_id,workspace_id,owner_id,wanted,seen,state,write_key,write_marker)
            VALUES('00000000-0000-0000-0000-000000998173',978001,'00000000-0000-0000-0000-000000978041','PRESENT','NOTHING','PLANNED','fixed-note-key','fixed-note-marker');
            UPDATE comment_placement SET state='WRITE_STARTED',write_started_at='2026-02-01T00:00:00Z'
            WHERE copy_id='00000000-0000-0000-0000-000000998173';
            """);
        for (String change : new String[] {
            "body='Other words.'",
            "path='other.ts'",
            "start_line=11",
            "end_line=13",
            "side='OLD'",
            "write_key='other-key'",
            "write_marker='other-marker'"
        }) {
            reject(
                    database,
                    (change.startsWith("write_")
                                    ? "UPDATE comment_placement SET " + change + " WHERE copy_id="
                                    : "UPDATE feedback_copy SET " + change + " WHERE id=")
                            + "'00000000-0000-0000-0000-000000998173'",
                    "55000");
        }
        PracticeDatabase.execute(
                database,
                "UPDATE feedback_copy SET kind='FILE_NOTE' WHERE id='00000000-0000-0000-0000-000000998173';"
                        + "UPDATE comment_placement SET state='POSTED',posted_at='2026-02-01T00:01:00Z',external_ref='confirmed-note'"
                        + " WHERE copy_id='00000000-0000-0000-0000-000000998173'");
    }

    private static void reject(TestDatabase database, String sql, String sqlState) {
        assertThatThrownBy(() -> PracticeDatabase.execute(database, sql))
                .rootCause()
                .isInstanceOfSatisfying(
                        SQLException.class,
                        exception -> assertThat(exception.getSQLState()).isEqualTo(sqlState));
    }
}
