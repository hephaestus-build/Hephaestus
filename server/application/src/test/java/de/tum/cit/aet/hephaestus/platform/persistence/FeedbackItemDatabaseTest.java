package de.tum.cit.aet.hephaestus.platform.persistence;

import static de.tum.cit.aet.hephaestus.platform.persistence.PracticeMigrationFixture.column;
import static de.tum.cit.aet.hephaestus.platform.persistence.PracticeMigrationFixture.execute;
import static de.tum.cit.aet.hephaestus.platform.persistence.PracticeMigrationFixture.migratedDatabase;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.DriverManager;
import java.sql.SQLException;
import liquibase.Liquibase;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

@Tag("database")
class FeedbackItemDatabaseTest {
    private static final String CHANGELOG = "-refactor-feedback-item-origins.xml";

    @ParameterizedTest
    @ValueSource(strings = {"prod", "dev"})
    void shouldCopyTheOriginalKindAndToolWhenTheDatabaseUpgrades(String context) throws Exception {
        var database = PracticeMigrationFixture.historyBefore(context, CHANGELOG);
        execute(database, """
            INSERT INTO pull_request_review(id,native_id,provider_id,pull_request_id,is_dismissed)
            VALUES (992119,119,992102,992109,false);
            INSERT INTO item(id,workspace_id,kind,parent_id,source_id,path,created_at,removed_at)
            VALUES (992801,992101,'scm.file',1,NULL,'src/main.c',now(),now()), (992802,992101,'scm.issue',1,992803,NULL,now(),now());
            INSERT INTO feedback(id,workspace_id,review_id,item_id,person_account_id,destination,state,body)
            SELECT gen_random_uuid(),workspace_id,review_id,i.id,person_account_id,
                   CASE WHEN i.id IS NULL THEN 'PRACTICE_PAGE' ELSE 'ON_WORK' END,'READY','Migration sample'
              FROM feedback CROSS JOIN (VALUES (1),(3),(4),(5),(992801),(992802),(NULL)) i(id)
             WHERE feedback.id='00000000-0000-0000-0000-000000992314'
            """);
        try (var connection =
                        DriverManager.getConnection(database.jdbcUrl(), database.username(), database.password());
                var liquibase = new Liquibase(
                        "db/master.xml",
                        new ClassLoaderResourceAccessor(),
                        DatabaseFactory.getInstance()
                                .findCorrectDatabaseImplementation(new JdbcConnection(connection)))) {
            PracticeMigrationFixture.upgradeOnly(liquibase, context, CHANGELOG);
            assertThat(column(database, """
                SELECT coalesce(item_kind,'-') || '|' || coalesce(item_tool,'-')
                FROM feedback WHERE workspace_id=992101 AND body='Migration sample' ORDER BY item_id
                """))
                    .containsExactly(
                            "scm.repository|GITHUB",
                            "scm.issue|GITHUB",
                            "scm.pull_request|GITHUB",
                            "scm.pull_request_review|GITHUB",
                            "scm.file|GITHUB",
                            "scm.issue|-",
                            "-|-");
            PracticeMigrationFixture.rollbackOnly(liquibase, context, CHANGELOG);
            assertThat(column(database, """
                SELECT column_name FROM information_schema.columns
                WHERE table_schema='public' AND table_name='feedback' AND column_name IN ('item_kind','item_tool')
                """)).isEmpty();
            assertThat(column(database, """
                SELECT coalesce(item_id::text,'-') FROM feedback
                WHERE workspace_id=992101 AND body='Migration sample' ORDER BY item_id
                """)).containsExactly("1", "3", "4", "5", "992801", "992802", "-");
        }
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
