package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import java.sql.DriverManager;
import java.util.Objects;
import liquibase.Contexts;
import liquibase.LabelExpression;
import liquibase.Liquibase;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;

@Tag("database")
class ConversationSearchTextMigrationTest {

    @Test
    void shouldRemoveOnlyLinkQuotesWhenRebuildingAnswers() throws Exception {
        var database = PostgreSQLTestContainer.createDatabase("conversation_search_text");
        PracticeMigrationFixture.execute(database, """
                CREATE TABLE conversation_entry (
                    id int PRIMARY KEY, kind text NOT NULL, text text NOT NULL, search_text text NOT NULL
                );
                INSERT INTO conversation_entry VALUES
                    (1, 'ANSWER', 'My answer', E'My answer\\n\\nQuoted source'),
                    (2, 'ANSWER', '', 'Only a quote'),
                    (3, 'SUMMARY', 'Private summary', ''),
                    (4, 'USER', 'My question', 'My question');
                """);
        var files = new PathMatchingResourcePatternResolver()
                .getResources("classpath*:db/changelog/next/*-fix-withdrawn-source-words-leave-search-and-slack.xml");
        assertThat(files).hasSize(1);
        String changelog = "db/changelog/next/" + Objects.requireNonNull(files[0].getFilename());
        try (var connection =
                        DriverManager.getConnection(database.jdbcUrl(), database.username(), database.password());
                var liquibase = new Liquibase(
                        changelog,
                        new ClassLoaderResourceAccessor(),
                        DatabaseFactory.getInstance()
                                .findCorrectDatabaseImplementation(new JdbcConnection(connection)))) {
            var contexts = new Contexts("prod");
            var labels = new LabelExpression();
            liquibase.update(contexts, labels);
            assertThat(PracticeMigrationFixture.column(
                            database, "SELECT search_text FROM conversation_entry ORDER BY id"))
                    .containsExactly("My answer", "", "", "My question");
            assertThatThrownBy(() -> liquibase.rollback(1, contexts, labels))
                    .hasStackTraceContaining("Restore the verified pre-upgrade backup");
        }
    }
}
