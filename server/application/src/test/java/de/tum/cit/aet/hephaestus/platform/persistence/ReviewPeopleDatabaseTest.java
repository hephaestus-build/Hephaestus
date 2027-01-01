package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.TestDatabaseCleanup;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("database")
class ReviewPeopleDatabaseTest {
    @Test
    void shouldOnlyNamePeopleInTheRequestersOwnTrialsWhenNoWorkspaceIsBound() {
        var name = "review_access_" + UUID.randomUUID().toString().replace("-", "");
        var database = TestDatabaseCleanup.createDatabase(name);
        PostgreSQLTestContainer.applyDatabaseRoles(name);
        PostgreSQLTestContainer.migrateDatabase(PostgreSQLTestContainer.asOwner(database), "prod");
        NativePracticeFixture.seedParent(database);
        PracticeDatabase.execute(database, """
                INSERT INTO account(id,display_name,status) VALUES(978007,'Requester','ACTIVE');
                UPDATE review SET requested_by_id=978007 WHERE workspace_id=978001;
                INSERT INTO review(id,workspace_id,item_id,item_kind,kind,item_version,origin,requested_by_id,
                                   ordered_at,version_kind,audience)
                SELECT ('00000000-0000-0000-0000-0000009780' || n)::uuid,978001,978006,'scm.pull_request',
                       'TRIAL','native-v1','TRIAL',requester,now(),'ITEM_REVISION','OPERATIONAL'
                FROM (VALUES (12,978003),(13,978007)) trials(n,requester)
                """);
        var app = PostgreSQLTestContainer.asApplication(database);
        var insert = """
                BEGIN;
                SET LOCAL hephaestus.owner_account = '978007';
                INSERT INTO review_person(workspace_id,review_id,account_id,role)
                VALUES(978001,'00000000-0000-0000-0000-0000009780%d',978003,'AUTHOR');
                COMMIT;
                """;
        for (int refused : List.of(11, 12)) {
            assertThatThrownBy(() -> PracticeDatabase.execute(app, insert.formatted(refused)))
                    .as("own item review or another account's trial: %s", refused)
                    .rootCause()
                    .hasMessageContaining("row-level security policy for table \"review_person\"");
        }
        PracticeDatabase.execute(app, insert.formatted(13));
        assertThat(PracticeDatabase.column(database, """
                SELECT right(review_id::text,2) FROM review_person WHERE workspace_id=978001 AND account_id=978003
                """)).containsExactly("13");
    }
}
