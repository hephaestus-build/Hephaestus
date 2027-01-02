package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("database")
class ReviewPeopleDatabaseTest {
    @Test
    void shouldNamePeopleInAReviewOnlyInItsWorkspace() {
        var database = NativePracticeFixture.checkParent("prod");
        PracticeDatabase.execute(database, """
                INSERT INTO account(id,display_name,status) VALUES(978007,'Requester','ACTIVE');
                INSERT INTO review(id,workspace_id,item_id,item_kind,kind,item_version,origin,requested_by_id,
                                   ordered_at,version_kind,audience)
                VALUES ('00000000-0000-0000-0000-000000978013',978001,978006,'github.pull_request',
                       'TRIAL','native-v1','TRIAL',978007,now(),'ITEM_REVISION','OPERATIONAL')
                """);
        var app = PostgreSQLTestContainer.asApplication(database);
        var insert = """
                BEGIN;
                SET LOCAL hephaestus.owner_account = '978007';
                %s
                INSERT INTO review_person(workspace_id,review_id,account_id,role)
                VALUES(978001,'00000000-0000-0000-0000-000000978013',978003,'AUTHOR');
                COMMIT;
                """;
        // The requester's own trial, so only the missing workspace is left to refuse it.
        assertThatThrownBy(() -> PracticeDatabase.execute(app, insert.formatted("")))
                .rootCause()
                .hasMessageContaining("no workspace is bound");
        PracticeDatabase.execute(app, insert.formatted("SET LOCAL hephaestus.owner_workspace = '978001';"));
        assertThat(PracticeDatabase.column(database, """
                SELECT role FROM review_person WHERE review_id='00000000-0000-0000-0000-000000978013'
                """)).containsExactly("AUTHOR");
    }
}
