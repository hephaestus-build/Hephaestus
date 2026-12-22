package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import java.sql.DriverManager;
import liquibase.Contexts;
import liquibase.LabelExpression;
import liquibase.Liquibase;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("database")
class OAuthStateKindMigrationTest {
    private static final String CHANGELOG = "db/changelog/next/20261222070428-check-oauth-state-kinds.xml";
    private static final String GITLAB_REQUEST = "INSERT INTO oauth_state_nonce VALUES ('later', 'GITLAB')";

    @Test
    void shouldKeepRequestsWithACallbackAndRefuseOthersUntilTheRollback() throws Exception {
        var database = PostgreSQLTestContainer.createDatabase("oauth_state_kind");
        PracticeMigrationFixture.execute(database, """
                CREATE TABLE oauth_state_nonce (nonce text PRIMARY KEY, kind varchar(48) NOT NULL);
                INSERT INTO oauth_state_nonce VALUES ('a', 'GITHUB'), ('b', 'SLACK'), ('c', 'GITLAB'), ('d', 'OUTLINE');
                """);
        try (var connection =
                        DriverManager.getConnection(database.jdbcUrl(), database.username(), database.password());
                var liquibase = new Liquibase(
                        CHANGELOG,
                        new ClassLoaderResourceAccessor(),
                        DatabaseFactory.getInstance()
                                .findCorrectDatabaseImplementation(new JdbcConnection(connection)))) {
            var contexts = new Contexts("prod");
            var labels = new LabelExpression();
            liquibase.update(contexts, labels);

            assertThat(PracticeMigrationFixture.column(database, "SELECT kind FROM oauth_state_nonce ORDER BY nonce"))
                    .containsExactly("GITHUB", "SLACK");
            assertThatThrownBy(() -> PracticeMigrationFixture.execute(database, GITLAB_REQUEST))
                    .hasMessageContaining("ck_oauth_state_nonce_kind");

            liquibase.rollback(1, contexts, labels);

            PracticeMigrationFixture.execute(database, GITLAB_REQUEST);
            assertThat(PracticeMigrationFixture.column(database, "SELECT kind FROM oauth_state_nonce ORDER BY nonce"))
                    .containsExactly("GITHUB", "SLACK", "GITLAB");
        }
    }
}
