package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("database")
class ReviewPeopleMigrationTest {
    @Test
    void shouldEndAnOpenReviewWithoutDiscardingItsSavedResultOrInventingWorkflowFacts() throws Exception {
        String changelog = "20261228112957-feat-review-call-journal.xml";
        var database = PracticeMigrationFixture.historyBefore("prod", changelog);
        NativePracticeFixture.seed(database, "result-parent.sql");
        PracticeMigrationFixture.execute(
                database,
                NativePracticeFixture.insertResult("MET", "'{}'").replace("summary,facts", "summary,coverage"));
        PracticeMigrationFixture.execute(database, """
            UPDATE review_item SET state='JUDGED',result_id='00000000-0000-0000-0000-000000978021',
                detail='{"developerId":978003}' WHERE workspace_id=978001;
            """);
        PracticeMigrationFixture.execute(database, PracticeMigrationFixture.statement(changelog, 3));
        assertThat(PracticeMigrationFixture.column(database, """
            SELECT v.status || '|' || v.stop_reason || '|' || r.outcome || '|' || (r.facts IS NULL)::text
                || '|' || p.role || '|' || p.account_id
            FROM review v JOIN result r ON (v.workspace_id,v.id)=(r.workspace_id,r.review_id)
            JOIN review_person p ON (p.workspace_id,p.review_id)=(r.workspace_id,r.review_id)
            WHERE v.workspace_id=978001
            """))
                .containsExactly("CANCELLED|ENGINE_CHANGED|MET|true|AUTHOR|978003");
    }
}
