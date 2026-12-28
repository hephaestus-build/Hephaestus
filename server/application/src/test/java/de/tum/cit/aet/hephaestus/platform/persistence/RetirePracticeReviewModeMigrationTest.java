package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer.TestDatabase;
import java.nio.charset.StandardCharsets;
import java.sql.DriverManager;
import java.util.Objects;
import java.util.UUID;
import liquibase.Liquibase;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("database")
class RetirePracticeReviewModeMigrationTest {
    private static final String CHANGELOG = "-refactor-practice-questions-leave.xml";
    private static final String VERSIONS = """
            SELECT jsonb_build_array(id, number, definition, review_digest, meaning_key, comparability_class, tried)::text
            FROM practice_version WHERE workspace_id = 978001 ORDER BY practice_id, number
            """;
    private static final String STORED = VERSIONS.replace("ORDER BY", "AND id BETWEEN 978005 AND 978011 ORDER BY");

    @Test
    void shouldStopTheAffectedPracticeAndKeepStoredVersionsAndOtherDigests() throws Exception {
        var database = PostgreSQLTestContainer.createDatabase(
                "retire_review_mode_" + UUID.randomUUID().toString().replace("-", ""));
        PracticeMigrationFixture.upgradeBefore(database, "prod", CHANGELOG);
        try (var input =
                Objects.requireNonNull(getClass().getResourceAsStream("/db/practice-native/result-parent.sql"))) {
            PracticeMigrationFixture.execute(database, new String(input.readAllBytes(), StandardCharsets.UTF_8));
        }
        execute(database, """
            INSERT INTO practice (id, workspace_id, slug, kind, current_version_id, state)
            VALUES (978021, 978001, 'plain-practice', 'scm.pull_request', 978011, 'ACTIVE');

            INSERT INTO practice_version (id, workspace_id, practice_id, number, definition, tried)
            SELECT 978005 + variant.number, v.workspace_id, variant.practice_id, variant.number,
                CASE WHEN variant.uses_questions THEN v.definition || '{"questions":[{"key":"purpose",
                    "text":"Does the description explain why?"}]}'::jsonb ELSE v.definition END,
                variant.proposed
            FROM practice_version v CROSS JOIN (VALUES
                (2, 978004, true, false), (3, 978004, true, true),
                (4, 978004, false, true), (5, 978004, true, false), (6, 978021, false, false)
            ) variant(number, practice_id, uses_questions, proposed)
            WHERE v.id = 978005;

            UPDATE practice SET current_version_id = 978010 WHERE id = 978004;
            """);
        var before = PracticeMigrationFixture.column(database, STORED);
        assertThat(before).hasSize(6);
        assertThat(PracticeMigrationFixture.column(database, """
                SELECT state || ':' || review_digest FROM practice p JOIN practice_version v ON p.current_version_id=v.id
                WHERE p.id IN (978004,978021) ORDER BY p.id
                """))
                .satisfiesExactly(
                        affected -> assertThat(affected).startsWith("ACTIVE:v8:"),
                        plain -> assertThat(plain).startsWith("ACTIVE:v7:"));

        try (var connection =
                        DriverManager.getConnection(database.jdbcUrl(), database.username(), database.password());
                var liquibase = new Liquibase(
                        "db/master.xml",
                        new ClassLoaderResourceAccessor(),
                        DatabaseFactory.getInstance()
                                .findCorrectDatabaseImplementation(new JdbcConnection(connection)))) {
            PracticeMigrationFixture.upgradeOnly(liquibase, "prod", CHANGELOG);
        }
        assertThat(PracticeMigrationFixture.column(database, STORED)).isEqualTo(before);
        assertThat(PracticeMigrationFixture.column(database, """
                SELECT p.slug || ':' || p.state || ':' || (v.definition#>>'{reviewedBy,by}') || ':'
                    || public.practice_definition_complete(v.definition)::text
                FROM practice p JOIN practice_version v ON v.id = p.current_version_id
                WHERE p.id IN (978004,978021) ORDER BY p.id
                """))
                .containsExactly("native-practice:STOPPED:NOBODY:true", "plain-practice:ACTIVE:HEPHAESTUS:true");
        assertThat(PracticeMigrationFixture.column(database, """
                SELECT new_value FROM config_audit_event
                WHERE workspace_id=978001 AND entity_type='PRACTICE_DEFINITION' AND entity_id='978004' AND actor_kind='SYSTEM'
                """)).contains("Practice questions were removed");
        assertThatThrownBy(() -> execute(database, "UPDATE practice SET current_version_id=978008 WHERE id=978004;"))
                .hasMessageContaining("current practice definition is incomplete");

        var after = PracticeMigrationFixture.column(database, VERSIONS);
        execute(database, PracticeMigrationFixture.statement(CHANGELOG, 1));
        assertThat(PracticeMigrationFixture.column(database, VERSIONS)).isEqualTo(after);
    }

    private static void execute(TestDatabase database, String sql) {
        PracticeMigrationFixture.execute(database, "BEGIN;\n" + sql + "\nCOMMIT;");
    }
}
