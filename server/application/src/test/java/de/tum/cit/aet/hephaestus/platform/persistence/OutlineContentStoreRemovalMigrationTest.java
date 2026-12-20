package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import java.sql.DriverManager;
import java.util.UUID;
import liquibase.Liquibase;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * The stopped upgrade that removes the Outline content store: an open erasure loses that store's selection, count and
 * receipt and keeps every other store, so the new server, which no longer registers the store, can continue it.
 */
@Tag("database")
class OutlineContentStoreRemovalMigrationTest {
    private static final String CHANGELOG = "-fix-outline-erasure-keeps-team-documents.xml";

    @ParameterizedTest
    @ValueSource(strings = {"prod", "dev"})
    void shouldRemoveOnlyTheOutlineContentStoreFromAnOpenErasure(String context) throws Exception {
        var database = PostgreSQLTestContainer.createDatabase("outline_content_store_" + context);
        PracticeMigrationFixture.upgradeBefore(database, context, CHANGELOG);
        String open = UUID.randomUUID().toString();
        String other = UUID.randomUUID().toString();
        PracticeMigrationFixture.execute(database, """
                INSERT INTO person_data_request(id,state,created_at,expires_at,version,selections_json,counts_json,
                    completed_json)
                VALUES('%1$s','ERASING',now(),now() + interval '1 day',0,
                    '{"outline_document":{"rows":[]},"outline_document_content":{"rows":[]}}',
                    '{"outline_document":1,"outline_document_content":2}',
                    '{"outline_document_content":{"count":2},"outline_document":{"count":1}}'),
                      ('%2$s','PREVIEW',now(),now() + interval '1 day',0,NULL,'{"outline_document":3}','{}');
                """.formatted(open, other));

        try (var connection =
                        DriverManager.getConnection(database.jdbcUrl(), database.username(), database.password());
                var liquibase = new Liquibase(
                        "db/master.xml",
                        new ClassLoaderResourceAccessor(),
                        DatabaseFactory.getInstance()
                                .findCorrectDatabaseImplementation(new JdbcConnection(connection)))) {
            PracticeMigrationFixture.upgradeOnly(liquibase, context, CHANGELOG);
        }

        assertThat(PracticeMigrationFixture.column(database, """
                SELECT selections_json::jsonb = '{"outline_document":{"rows":[]}}'::jsonb
                    AND counts_json::jsonb = '{"outline_document":1}'::jsonb
                    AND completed_json::jsonb = '{"outline_document":{"count":1}}'::jsonb
                FROM person_data_request WHERE id='%s'
                """.formatted(open)))
                .as("the open erasure names only the stores that the server registers")
                .containsExactly("t");
        assertThat(PracticeMigrationFixture.column(database, """
                SELECT selections_json IS NULL AND counts_json='{"outline_document":3}' AND completed_json='{}'
                FROM person_data_request WHERE id='%s'
                """.formatted(other)))
                .as("a request without the store is not rewritten")
                .containsExactly("t");
    }
}
