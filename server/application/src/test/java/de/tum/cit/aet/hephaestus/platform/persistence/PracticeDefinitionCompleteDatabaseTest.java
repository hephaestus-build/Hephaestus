package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.capture.ScmCaptureFixtures;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer.TestDatabase;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.Objects;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * The database decides whether a practice's current definition is complete ({@code practice_definition_complete}). A
 * bundled definition that it refuses surfaces only when a workspace installs the catalog, so every one is held to it here.
 */
@Tag("database")
class PracticeDefinitionCompleteDatabaseTest {
    private static final String MERGE_GATED = "merged-past-unresolved-review-threads";
    private static final JsonMapper MAPPER = JsonMapper.builder().build();

    private static TestDatabase database;

    @BeforeAll
    static void migrate() {
        database = PostgreSQLTestContainer.createMigratedDatabase("practice_definition_complete");
    }

    @Test
    void shouldCompleteEveryBundledDefinition() {
        assertThat(ScmCaptureFixtures.bundledPractices().keySet())
                .isNotEmpty()
                .allSatisfy(slug -> assertThat(complete(definition(slug))).isTrue());
    }

    @Test
    void shouldCompleteOnlyAConditionThatTheWorkWasMerged() {
        assertThat(complete(withClause("{\"merged\":true}"))).isTrue();
        assertThat(complete(withClause("{\"merged\":false}"))).isFalse();
        assertThat(complete(withClause("{\"merged\":\"true\"}"))).isFalse();
        assertThat(complete(withClause("{\"merged\":true,\"hasItems\":\"scm.review-threads\"}")))
                .isFalse();
    }

    @Test
    void shouldRefuseARepositoryScanDeclarationEvenWhenEmpty() {
        var definition = definition(MERGE_GATED);
        definition.putNull("scan");
        assertThat(complete(definition)).isFalse();
    }

    @Test
    void shouldCompleteOnlyFileExtensionsThatADefinitionCanDeclare() {
        assertThat(complete(withExtensions("[\".ts\",\".tsx\"]"))).isTrue();
        assertThat(complete(withExtensions("[]"))).isFalse();
        assertThat(complete(withExtensions("null"))).isFalse();
        assertThat(complete(withExtensions("[\".ts\",\".ts\"]"))).isFalse();
        assertThat(complete(withExtensions("[\"ts\"]"))).isFalse();
    }

    private static ObjectNode definition(String slug) {
        return MAPPER.valueToTree(
                Objects.requireNonNull(ScmCaptureFixtures.bundledPractices().get(slug), slug)
                        .definition());
    }

    private static ObjectNode withClause(String clause) {
        var definition = definition(MERGE_GATED);
        ((ObjectNode) definition.path("appliesWhen")).putArray("anyOf").add(MAPPER.readTree(clause));
        return definition;
    }

    private static ObjectNode withExtensions(String extensions) {
        var definition = definition(MERGE_GATED);
        ((ObjectNode) definition.path("reads")).set("extensions", MAPPER.readTree(extensions));
        return definition;
    }

    private static boolean complete(ObjectNode definition) {
        try (var connection =
                        DriverManager.getConnection(database.jdbcUrl(), database.username(), database.password());
                var statement = connection.prepareStatement("SELECT practice_definition_complete(?::jsonb)")) {
            statement.setString(1, definition.toString());
            try (var result = statement.executeQuery()) {
                return result.next() && result.getBoolean(1);
            }
        } catch (SQLException failure) {
            throw new IllegalStateException(failure);
        }
    }
}
