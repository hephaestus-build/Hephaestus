package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer.TestDatabase;
import java.sql.DriverManager;
import java.util.UUID;
import liquibase.Liquibase;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessException;

@Tag("database")
class PracticeMeaningKeyMigrationTest {
    private static final String CHANGELOG = "-feat-practice-meaning-key.xml";

    /** Each stored definition has these keys, and an upgrade refuses one without them. */
    private static final String EVERY_KEY =
            "'{\"script\":null,\"reviewOn\":{},\"reads\":{},\"reviewedBy\":{},\"guidance\":{}}'::jsonb";

    /**
     * Two workspaces with one practice of the same slug and definition. In the first, version 987102 differs from 987101
     * only in its line notes, 987103 has other criteria and 987104 is the first definition again. 987121 has that
     * definition too, in another practice. The versions 987111
     * and 987112 have no digest: the column refuses that today, so the seed stores them past it.
     */
    private static final String SEED = """
            SET session_replication_role = replica;
            INSERT INTO workspace(id, slug, display_name, account_login, account_type, status)
            VALUES (987001, 'meaning-one', 'Meaning', 'meaning-one', 'ORG', 'ACTIVE'),
                   (987002, 'meaning-two', 'Meaning', 'meaning-two', 'ORG', 'ACTIVE');
            INSERT INTO practice(id, workspace_id, slug, kind, current_version_id)
            VALUES (987011, 987001, 'explain-why', 'scm.pull_request', 987104),
                   (987012, 987001, 'no-digest', 'scm.pull_request', 987112),
                   (987013, 987001, 'explain-why-too', 'scm.pull_request', 987121),
                   (987021, 987002, 'explain-why', 'scm.pull_request', 987202);
            INSERT INTO practice_version(id, workspace_id, practice_id, number, definition, identity_key,
                comparability_class)
            SELECT v.id, v.workspace_id, v.practice_id, v.number,
                jsonb_build_object('name', 'Explain why', 'criteria', v.criteria, 'lineNotes', v.line_notes) || %s,
                'local/' || v.workspace_id || '/' || v.practice_id, 'v7:' || repeat(v.number::text, 64)
            FROM (VALUES (987101, 987001, 987011, 1, 'Explain the purpose.', false),
                         (987102, 987001, 987011, 2, 'Explain the purpose.', true),
                         (987103, 987001, 987011, 3, 'Explain the risk.', false),
                         (987104, 987001, 987011, 4, 'Explain the purpose.', false),
                         (987121, 987001, 987013, 1, 'Explain the purpose.', false),
                         (987201, 987002, 987021, 1, 'Explain the risk.', false),
                         (987202, 987002, 987021, 2, 'Explain the purpose.', false))
                AS v(id, workspace_id, practice_id, number, criteria, line_notes);
            ALTER TABLE practice_version ALTER COLUMN review_digest DROP NOT NULL;
            DO $seed$
            DECLARE original text := pg_get_functiondef('public.practice_review_digest(jsonb)'::regprocedure);
            BEGIN
                CREATE OR REPLACE FUNCTION public.practice_review_digest(d jsonb) RETURNS character varying
                    LANGUAGE sql IMMUTABLE STRICT PARALLEL SAFE AS 'SELECT NULL::varchar(96)';
                INSERT INTO practice_version(id, workspace_id, practice_id, number, definition)
                VALUES (987111, 987001, 987012, 1, '{"name":"No digest","criteria":"Explain the purpose."}'::jsonb || %s),
                       (987112, 987001, 987012, 2, '{"name":"No digest","criteria":"Explain the purpose."}'::jsonb || %s);
                EXECUTE original;
            END $seed$;
            INSERT INTO review_check(id, workspace_id, review_id, practice_id, practice_version_id, item_id, item_kind, outcome,
                evidence_version, recorded_at)
            SELECT gen_random_uuid(), workspace_id, gen_random_uuid(), practice_id, id, id + 1000, 'scm.pull_request', 'MET',
                0, now()
            FROM practice_version WHERE workspace_id IN (987001, 987002);
            SET session_replication_role = DEFAULT;
            """.formatted(EVERY_KEY, EVERY_KEY, EVERY_KEY);

    private static final String CURRENTNESS = """
            SELECT r.practice_version_id || CASE WHEN %s THEN ' current' ELSE ' old' END
            FROM review_check r JOIN practice p ON p.workspace_id = r.workspace_id AND p.id = r.practice_id
            JOIN practice_version pinned ON pinned.workspace_id = r.workspace_id AND pinned.id = r.practice_version_id
            JOIN practice_version latest ON latest.workspace_id = p.workspace_id AND latest.id = p.current_version_id
            WHERE r.workspace_id IN (987001, 987002) ORDER BY r.practice_version_id
            """;
    private static final String BY_DIGEST =
            CURRENTNESS.formatted("pinned.id = latest.id OR pinned.review_digest = latest.review_digest");
    private static final String BY_MEANING = CURRENTNESS.formatted("pinned.meaning_key = latest.meaning_key");

    private static final String STORED = """
            SELECT jsonb_build_array(id, definition, review_digest, identity_key, comparability_class)::text
            FROM practice_version WHERE workspace_id IN (987001, 987002) ORDER BY id
            """;
    private static final String KEYS = """
            SELECT id || ' ' || meaning_key FROM practice_version
            WHERE workspace_id IN (987001, 987002) ORDER BY id
            """;

    @Test
    void shouldKeepEachResultAsCurrentAsBefore() throws Exception {
        var database = PostgreSQLTestContainer.createDatabase(
                "meaning_key_" + UUID.randomUUID().toString().replace("-", ""));
        PracticeMigrationFixture.upgradeBefore(database, "prod", CHANGELOG);
        PracticeMigrationFixture.execute(database, SEED);
        var stored = PracticeMigrationFixture.column(database, STORED);
        var currentness = PracticeMigrationFixture.column(database, BY_DIGEST);
        assertThat(currentness)
                .containsExactly(
                        "987101 current",
                        "987102 current",
                        "987103 old",
                        "987104 current",
                        "987111 old",
                        "987112 current",
                        "987121 current",
                        "987201 old",
                        "987202 current");

        // A stopped process can commit a change set before Liquibase records it, so a second run must also pass.
        try (var liquibase = liquibase(database)) {
            PracticeMigrationFixture.upgradeOnly(liquibase, "prod", CHANGELOG);
        }
        PracticeMigrationFixture.execute(
                database, "DELETE FROM databasechangelog WHERE filename LIKE '%" + CHANGELOG + "'");

        try (var liquibase = liquibase(database)) {
            PracticeMigrationFixture.upgradeOnly(liquibase, "prod", CHANGELOG);

            assertThat(PracticeMigrationFixture.column(database, BY_MEANING)).isEqualTo(currentness);
            assertThat(PracticeMigrationFixture.column(database, STORED)).isEqualTo(stored);
            assertThat(PracticeMigrationFixture.column(database, KEYS))
                    .containsExactly(
                            "987101 987101",
                            "987102 987101",
                            "987103 987103",
                            "987104 987101",
                            "987111 987111",
                            "987112 987112",
                            "987121 987121",
                            "987201 987201",
                            "987202 987202");
            assertThatThrownBy(() -> PracticeMigrationFixture.execute(
                            database, "UPDATE practice_version SET meaning_key = 987101 WHERE id = 987103"))
                    .isInstanceOf(DataAccessException.class)
                    .hasStackTraceContaining("practice versions are immutable");

            // The first version goes, and its key stays. A new version finds the key of its practice, not a given one.
            PracticeMigrationFixture.execute(database, """
                    DELETE FROM review_check WHERE practice_version_id = 987101;
                    DELETE FROM practice_version WHERE id = 987101;
                    INSERT INTO practice_version(id, workspace_id, practice_id, number, definition, meaning_key)
                    SELECT v.id, v.workspace_id, v.practice_id, 5,
                        jsonb_build_object('name', 'Explain why', 'criteria', v.criteria) || %s, 987103
                    FROM (VALUES (987105, 987001, 987011, 'Explain the purpose, again.'),
                                 (987125, 987001, 987013, 'Explain the purpose.'),
                                 (987205, 987002, 987021, 'Explain the purpose.'))
                        AS v(id, workspace_id, practice_id, criteria);
                    INSERT INTO practice_version(id, workspace_id, practice_id, number, definition)
                    SELECT 987106, workspace_id, practice_id, 6, definition || '{"lineNotes":true}'
                    FROM practice_version WHERE id = 987104;
                    """.formatted(EVERY_KEY));
            assertThat(PracticeMigrationFixture.column(database, KEYS))
                    .contains(
                            "987102 987101",
                            "987104 987101",
                            "987105 987105",
                            "987106 987101",
                            "987125 987121",
                            "987205 987202");

            PracticeMigrationFixture.rollbackOnly(liquibase, "prod", CHANGELOG);
            assertThat(PracticeMigrationFixture.column(
                            database,
                            "SELECT column_name FROM information_schema.columns"
                                    + " WHERE table_name = 'practice_version' AND column_name = 'meaning_key'"))
                    .isEmpty();
            assertThat(PracticeMigrationFixture.column(database, BY_DIGEST))
                    .containsAll(currentness.subList(1, currentness.size()));
        }
    }

    private static Liquibase liquibase(TestDatabase database) throws Exception {
        var connection = DriverManager.getConnection(database.jdbcUrl(), database.username(), database.password());
        return new Liquibase(
                "db/master.xml",
                new ClassLoaderResourceAccessor(),
                DatabaseFactory.getInstance().findCorrectDatabaseImplementation(new JdbcConnection(connection)));
    }
}
