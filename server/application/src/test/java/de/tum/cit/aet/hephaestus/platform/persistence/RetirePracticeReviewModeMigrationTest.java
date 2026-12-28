package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.practices.version.CatalogPracticeDocument;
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
import tools.jackson.databind.json.JsonMapper;

@Tag("database")
class RetirePracticeReviewModeMigrationTest {
    private static final String CHANGELOG = "-refactor-practice-questions-leave.xml";
    private static final String VERSIONS = """
            SELECT jsonb_build_array(id, number, definition, review_digest, meaning_key, comparability_class, tried, dismissed_at)::text
            FROM practice_version WHERE workspace_id = 978001 ORDER BY practice_id, number
            """;
    private static final String CATALOG_BASE = "SELECT base::text FROM catalog_entry WHERE slug='catalog-with-history'";
    private static final String PRACTICE_BASE = "SELECT catalog_base::text FROM practice WHERE id=978004";

    @Test
    void shouldRefuseDefinitionsWithQuestionsWhenTheyAreCurrentOrInAWaitingProposal() throws Exception {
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

            INSERT INTO practice_version (id, workspace_id, practice_id, number, definition, tried, created_by_account_id)
            SELECT 978005 + variant.number, v.workspace_id, variant.practice_id, variant.number,
                CASE WHEN variant.uses_questions THEN v.definition || '{"questions":[{"key":"purpose",
                    "text":"Does the description explain why?"}]}'::jsonb ELSE v.definition END,
                variant.proposed, CASE WHEN variant.number = 2 THEN 978003 END
            FROM practice_version v CROSS JOIN (VALUES
                (2, 978004, true, false), (3, 978004, true, true),
                (4, 978004, false, true), (5, 978004, true, true), (6, 978021, false, false)
            ) variant(number, practice_id, uses_questions, proposed)
            WHERE v.id = 978005;

            UPDATE practice SET current_version_id = 978010 WHERE id = 978004;

            INSERT INTO catalog_entry (entry_type, slug, kind, definition, base)
            SELECT 'PRACTICE', 'catalog-with-history', 'scm.pull_request',
                jsonb_build_object('groupSlug', NULL, 'definition', definition),
                jsonb_build_object('kind', 'scm.pull_request', 'groupSlug', NULL, 'definition', definition)
            FROM practice_version WHERE id = 978010;

            UPDATE practice
            SET catalog_slug = 'catalog-with-history',
                catalog_base = (SELECT base FROM catalog_entry WHERE slug = 'catalog-with-history')
            WHERE id = 978004;
            """);
        var before = PracticeMigrationFixture.column(database, VERSIONS);
        assertThat(before).hasSize(6);
        String migration = PracticeMigrationFixture.statement(CHANGELOG, 1);
        assertThatThrownBy(() -> execute(database, migration))
                .hasMessageContaining("catalog practice catalog-with-history has questions")
                .hasMessageContaining("remove the questions. If you need them in order, use a workflow.");
        execute(database, """
            UPDATE catalog_entry SET definition = definition #- '{definition,questions}'
            WHERE slug = 'catalog-with-history';
            """);
        assertThatThrownBy(() -> execute(database, migration))
                .hasMessageContaining("practice native-practice in workspace native-results has questions")
                .hasMessageContaining("remove the questions. If you need them in order, use a workflow.");
        assertThat(PracticeMigrationFixture.column(database, VERSIONS)).isEqualTo(before);

        execute(database, "UPDATE practice SET current_version_id=978005 WHERE id=978004;");
        assertThatThrownBy(() -> execute(database, migration))
                .hasMessageContaining(
                        "A proposal for practice native-practice in workspace native-results has questions")
                .hasMessageContaining("dismiss the proposal. You can first save a new one without questions.");
        execute(database, "UPDATE practice_version SET dismissed_at=now() WHERE workspace_id=978001 AND id=978008;");
        var versionsAfterDismissal = PracticeMigrationFixture.column(database, VERSIONS);
        assertThatThrownBy(() -> readBase(database, CATALOG_BASE)).hasMessageContaining("Unknown field: questions");
        assertThatThrownBy(() -> readBase(database, PRACTICE_BASE)).hasMessageContaining("Unknown field: questions");

        try (var connection =
                        DriverManager.getConnection(database.jdbcUrl(), database.username(), database.password());
                var liquibase = new Liquibase(
                        "db/master.xml",
                        new ClassLoaderResourceAccessor(),
                        DatabaseFactory.getInstance()
                                .findCorrectDatabaseImplementation(new JdbcConnection(connection)))) {
            PracticeMigrationFixture.upgradeOnly(liquibase, "prod", CHANGELOG);
        }
        assertThat(PracticeMigrationFixture.column(database, VERSIONS)).isEqualTo(versionsAfterDismissal);
        assertThat(PracticeMigrationFixture.column(database, """
                SELECT p.slug || ':' || p.state || ':' || v.review_digest
                FROM practice p JOIN practice_version v ON v.id = p.current_version_id
                WHERE p.id IN (978004,978021) AND public.practice_review_digest(v.definition) = v.review_digest
                ORDER BY p.id
                """))
                .satisfiesExactly(
                        original -> assertThat(original).startsWith("native-practice:ACTIVE:v7:"),
                        plain -> assertThat(plain).startsWith("plain-practice:ACTIVE:v7:"));
        assertThat(readBase(database, CATALOG_BASE).definition().criteria()).isEqualTo("Explain the purpose.");
        assertThat(readBase(database, PRACTICE_BASE).definition().criteria()).isEqualTo("Explain the purpose.");
        assertThatThrownBy(() -> execute(database, "UPDATE practice SET current_version_id=978008 WHERE id=978004;"))
                .hasMessageContaining("current practice definition is incomplete");

        execute(database, migration);
        assertThat(PracticeMigrationFixture.column(database, VERSIONS)).isEqualTo(versionsAfterDismissal);

        String historicalDefinition = """
                SELECT jsonb_build_array(definition, meaning_key)::text
                FROM practice_version WHERE workspace_id=978001 AND id=978007
                """;
        String historicalDigest = """
                SELECT review_digest FROM practice_version WHERE workspace_id=978001 AND id=978007
                """;
        var savedDefinition = PracticeMigrationFixture.column(database, historicalDefinition);
        var savedDigest = PracticeMigrationFixture.column(database, historicalDigest);
        assertThat(savedDigest).singleElement().asString().matches("v8:[0-9a-f]{64}");
        execute(database, """
                UPDATE practice_version SET created_by_account_id=NULL
                WHERE workspace_id=978001 AND id=978007 AND created_by_account_id=978003;
                """);
        assertThat(PracticeMigrationFixture.column(database, """
                SELECT (created_by_account_id IS NULL)::text
                FROM practice_version WHERE workspace_id=978001 AND id=978007
                """)).containsExactly("true");
        assertThat(PracticeMigrationFixture.column(database, historicalDefinition))
                .isEqualTo(savedDefinition);
        assertThat(PracticeMigrationFixture.column(database, historicalDigest)).isEqualTo(savedDigest);

        // The stored digest also stays the same when PostgreSQL recalculates it from the definition.
        execute(database, "UPDATE practice_version SET definition=definition WHERE workspace_id=978001 AND id=978007;");
        assertThat(PracticeMigrationFixture.column(database, historicalDefinition))
                .isEqualTo(savedDefinition);
        assertThat(PracticeMigrationFixture.column(database, historicalDigest)).isEqualTo(savedDigest);
    }

    private static CatalogPracticeDocument readBase(TestDatabase database, String sql) {
        String stored = Objects.requireNonNull(
                PracticeMigrationFixture.column(database, sql).getFirst());
        return new JsonMapper().readValue(stored, CatalogPracticeDocument.class);
    }

    private static void execute(TestDatabase database, String sql) {
        PracticeMigrationFixture.execute(database, "BEGIN;\n" + sql + "\nCOMMIT;");
    }
}
