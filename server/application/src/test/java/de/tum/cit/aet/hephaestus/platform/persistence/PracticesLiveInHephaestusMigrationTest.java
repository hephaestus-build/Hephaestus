package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer.TestDatabase;
import java.sql.DriverManager;
import java.util.List;
import java.util.UUID;
import liquibase.Liquibase;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * A practice is edited in Hephaestus only (ADR 0199). The upgrade gives each practice that a repository edited one
 * system entry in the change log. It changes no practice or version: a practice in use stays
 * in use, and one that nobody reviews, a draft, and one with feedback off stay as they are. A later upgrade drops the
 * table of the stored settings, with its rows, and leaves what this one took over.
 */
@Tag("database")
class PracticesLiveInHephaestusMigrationTest {
    private static final String CHANGELOG = "-refactor-practices-live-in-hephaestus.xml";
    private static final String DROP = "-refactor-remove-practice-repo-table.xml";
    private static final String CONTEXT = "prod";

    private static final String PRACTICES = """
            SELECT (to_jsonb(p) - 'edited_in')::text FROM practice p
            WHERE workspace_id IN (986001, 986002) ORDER BY id""";
    private static final String VERSIONS = """
            SELECT to_jsonb(v)::text FROM practice_version v
            WHERE workspace_id IN (986001, 986002) ORDER BY id""";
    private static final String AUDIT = """
            SELECT concat_ws(' ', workspace_id, actor_kind, entity_type, entity_id, action, changed_keys::text,
                             old_value::jsonb ->> 'slug', old_value::jsonb ->> 'editedIn',
                             new_value::jsonb ->> 'slug', new_value::jsonb ->> 'editedIn')
            FROM config_audit_event WHERE workspace_id IN (986001, 986002) ORDER BY entity_id""";
    private static final String COLUMN = """
            SELECT column_name::text FROM information_schema.columns
            WHERE table_schema = 'public' AND table_name = 'practice' AND column_name = 'edited_in'""";

    private static final String TAKEN_OVER = """
            SELECT concat_ws(' ', p.id, p.slug, p.feedback_mode, p.position, v.number, v.source_commit)
            FROM practice p JOIN practice_version v ON v.id = p.current_version_id
            WHERE p.workspace_id IN (986001, 986002) ORDER BY p.id""";
    private static final String TABLE = "SELECT to_regclass('public.workspace_practice_repository')::text";

    private static final String DEFINITION = """
            '{"name":"Practice","criteria":"Explain the purpose.","about":"AUTHOR",
              "reviewOn":{"events":["scm.pull_request.opened"],"state":{}},"appliesWhen":null,
              "reads":{"contract":"3.0.0","sources":[{"source":"scm.pull-request.core","need":"REQUIRED"}]},
              "reviewedBy":{"by":"%s","humanReason":null,"limits":[]},"script":null,"scan":null,
              "lineNotes":false,"guidance":{"whyItMatters":null,"whatGoodLooksLike":null,"goingWell":null,
              "visual":null,"guide":null}}'::jsonb""";

    @Test
    void shouldLeaveEachPracticeAsItWasAndRecordOnlyTheOnesThatARepositoryEdited() throws Exception {
        var database = PostgreSQLTestContainer.createDatabase(
                "practices_in_hephaestus_" + UUID.randomUUID().toString().replace("-", ""));
        PracticeMigrationFixture.upgradeBefore(database, CONTEXT, CHANGELOG);
        PracticeMigrationFixture.execute(database, seed());
        var practices = rows(database, PRACTICES);
        var versions = rows(database, VERSIONS);
        assertThat(practices).hasSize(6);
        assertThat(versions).hasSize(7);

        var owner = PostgreSQLTestContainer.asOwner(database);
        try (var connection = DriverManager.getConnection(owner.jdbcUrl(), owner.username(), owner.password());
                var liquibase = new Liquibase(
                        "db/master.xml",
                        new ClassLoaderResourceAccessor(),
                        DatabaseFactory.getInstance()
                                .findCorrectDatabaseImplementation(new JdbcConnection(connection)))) {
            PracticeMigrationFixture.upgradeOnly(liquibase, CONTEXT, CHANGELOG);

            assertThat(rows(database, COLUMN)).isEmpty();
            assertThat(rows(database, PRACTICES)).isEqualTo(practices);
            assertThat(rows(database, VERSIONS)).isEqualTo(versions);
            assertThat(rows(database, AUDIT))
                    .containsExactly(
                            entry(986001, 986021, "in-use"),
                            entry(986001, 986022, "reviewed-by-nobody"),
                            entry(986001, 986023, "a-draft"),
                            entry(986002, 986026, "without-a-setting"));

            assertThatThrownBy(() -> PracticeMigrationFixture.rollbackOnly(liquibase, CONTEXT, CHANGELOG))
                    .hasStackTraceContaining("restore the database backup from before the upgrade");

            var takenOver = rows(database, TAKEN_OVER);
            var audit = rows(database, AUDIT);
            PracticeMigrationFixture.upgradeBefore(owner, CONTEXT, DROP);
            assertThat(rows(database, TABLE)).containsExactly("workspace_practice_repository");
            PracticeMigrationFixture.upgradeOnly(liquibase, CONTEXT, DROP);

            assertThat(rows(database, TABLE)).containsOnlyNulls();
            assertThat(rows(database, TAKEN_OVER)).isEqualTo(takenOver);
            assertThat(rows(database, AUDIT)).isEqualTo(audit);
        }
    }

    private static String entry(long workspace, long practice, String slug) {
        return workspace + " SYSTEM PRACTICE_DEFINITION " + practice + " UPDATED {editedIn} " + slug + " REPOSITORY "
                + slug + " HEPHAESTUS";
    }

    private static List<@Nullable String> rows(TestDatabase database, String sql) {
        return PracticeMigrationFixture.column(database, sql);
    }

    private static String seed() {
        return """
                SET session_replication_role = replica;
                INSERT INTO workspace(id,slug,display_name,account_login,account_type,status)
                VALUES (986001,'with-repository','One','with-repository','ORG','ACTIVE'),
                       (986002,'repository-unset','Two','repository-unset','ORG','ACTIVE');
                INSERT INTO practice(id,workspace_id,slug,kind,current_version_id,state,position,feedback_mode,
                                     edited_in,updated_at)
                VALUES (986021,986001,'in-use','scm.pull_request',986032,'ACTIVE',2,'AUTOMATIC','REPOSITORY',
                        '2026-11-30T08:00:00Z'),
                       (986022,986001,'reviewed-by-nobody','scm.pull_request',986033,'ACTIVE',1,NULL,'REPOSITORY',NULL),
                       (986023,986001,'a-draft','scm.pull_request',986034,'DRAFT',0,NULL,'REPOSITORY',NULL),
                       (986024,986001,'made-here','scm.pull_request',986035,'ACTIVE',3,NULL,'HEPHAESTUS',NULL),
                       (986025,986002,'draft-made-here','scm.pull_request',986036,'DRAFT',0,NULL,'HEPHAESTUS',NULL),
                       (986026,986002,'without-a-setting','scm.pull_request',986037,'ACTIVE',1,'OFF','REPOSITORY',NULL);
                INSERT INTO practice_version(id,workspace_id,practice_id,number,definition,source_commit)
                VALUES (986031,986001,986021,1,%1$s,NULL),
                       (986032,986001,986021,2,%1$s,'4f2a9c1e8b7d6a5f4e3d2c1b0a9f8e7d6c5b4a39'),
                       (986033,986001,986022,1,%2$s,'4f2a9c1e8b7d6a5f4e3d2c1b0a9f8e7d6c5b4a39'),
                       (986034,986001,986023,1,%1$s,'4f2a9c1e8b7d6a5f4e3d2c1b0a9f8e7d6c5b4a39'),
                       (986035,986001,986024,1,%1$s,NULL),
                       (986036,986002,986025,1,%1$s,NULL),
                       (986037,986002,986026,1,%1$s,'0b1c2d3e4f5a6b7c8d9e0f1a2b3c4d5e6f7a8b9c');
                INSERT INTO workspace_practice_repository(workspace_id,repository_item_id,updated_at)
                VALUES (986001,986041,'2026-11-30T08:00:00Z');
                SET session_replication_role = DEFAULT;
                """.formatted(DEFINITION.formatted("HEPHAESTUS"), DEFINITION.formatted("NOBODY"));
    }
}
