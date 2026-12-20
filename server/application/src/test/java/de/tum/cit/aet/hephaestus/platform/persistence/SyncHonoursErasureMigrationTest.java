package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer.TestDatabase;
import de.tum.cit.aet.hephaestus.testconfig.SchemaRowSeeder;
import java.sql.DriverManager;
import java.util.Map;
import java.util.UUID;
import liquibase.Contexts;
import liquibase.LabelExpression;
import liquibase.Liquibase;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.exception.LiquibaseException;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

/**
 * The two data corrections of #6185. Before it, an erasure wrote its restriction only on the provider row it named,
 * and a provider sync could store an erased person's login, profile and memberships again.
 */
@Tag("database")
class SyncHonoursErasureMigrationTest {
    private static final String CHANGELOG = "20261217133850-fix-sync-honours-erasure-restriction.xml";
    private static final long NAMED = 998_101;
    private static final long ALIAS = 998_102;
    private static final long OTHER_ORIGIN = 998_103;
    private static final long GITHUB = 998_104;
    private static final long ERASED_USER = 998_201;
    private static final long KEPT_USER = 998_202;
    private static final long ORGANIZATION = 998_301;
    private static final long TEAM = 998_302;
    private static final long REPOSITORY = 998_303;

    @Test
    void shouldCopyEachRestrictionWithItsRequestToEveryEquivalentProviderRowOnly() throws Exception {
        var database = database("alias");
        UUID request = UUID.randomUUID();
        seed(database, jdbc -> {
            provider(jdbc, NAMED, "GITLAB", "https://gitlab.alias.example.test");
            provider(jdbc, ALIAS, "GITLAB", "HTTPS://GITLAB.ALIAS.EXAMPLE.TEST:443/");
            provider(jdbc, OTHER_ORIGIN, "GITLAB", "https://gitlab.alias.example.test:8443");
            // The request that owns the restriction exists, so the copy on the alias satisfies the request key.
            jdbc.update(
                    "INSERT INTO person_data_request(id,state,counts_json,completed_json,created_at,expires_at,version)"
                            + " VALUES (?,'ERASING','{}','{}',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP + INTERVAL '2 days',0)",
                    request);
            jdbc.update(
                    "INSERT INTO identity_restriction(id,provider_id,provider_user_key,team_key,kind,active_request_id)"
                            + " VALUES (?,?,'42','','ERASED',?)",
                    UUID.randomUUID(),
                    NAMED,
                    request);
        });

        migrate(database);

        assertThat(PracticeMigrationFixture.column(database, restrictionRequest(ALIAS)))
                .as("the alias carries the restriction and the request that owns it")
                .containsExactly(request.toString());
        assertThat(PracticeMigrationFixture.column(database, restrictionRequest(NAMED)))
                .containsExactly(request.toString());
        assertThat(PracticeMigrationFixture.column(database, restrictionRequest(OTHER_ORIGIN)))
                .as("another origin is another provider")
                .isEmpty();
    }

    @Test
    void shouldCopyNoPublicActivityObjectionToAnEquivalentProviderRow() throws Exception {
        var database = database("objection");
        seed(database, jdbc -> {
            provider(jdbc, NAMED, "GITLAB", "https://gitlab.alias.example.test");
            provider(jdbc, ALIAS, "GITLAB", "HTTPS://GITLAB.ALIAS.EXAMPLE.TEST:443/");
            jdbc.update(
                    "INSERT INTO identity_restriction(id,provider_id,provider_user_key,team_key,kind)"
                            + " VALUES (?,?,'43','','HIDE_PUBLIC')",
                    UUID.randomUUID(),
                    NAMED);
        });

        migrate(database);

        assertThat(PracticeMigrationFixture.column(
                        database, "SELECT count(*) FROM identity_restriction WHERE provider_id=" + ALIAS))
                .as("lifting an objection clears only the named row, so the alias gets no copy")
                .containsExactly("0");
    }

    /** Two paths on one host are two instances: the erasure of A's person 42 never reaches B's person 42. */
    @Test
    void shouldCopyAnErasureToTheBareOriginButNeverToAnotherPathOnTheSameHost() throws Exception {
        var database = database("paths");
        seed(database, jdbc -> {
            provider(jdbc, NAMED, "GITLAB", "https://gitlab.paths.example.test/gitlab-a");
            provider(jdbc, ALIAS, "GITLAB", "https://gitlab.paths.example.test");
            provider(jdbc, OTHER_ORIGIN, "GITLAB", "https://gitlab.paths.example.test/gitlab-b/");
            jdbc.update(
                    "INSERT INTO identity_restriction(id,provider_id,provider_user_key,team_key,kind)"
                            + " VALUES (?,?,'42','','ERASED')",
                    UUID.randomUUID(),
                    NAMED);
            // The bare origin already holds an erasure, so the upgrade copies from it and to it in one run.
            jdbc.update(
                    "INSERT INTO identity_restriction(id,provider_id,provider_user_key,team_key,kind)"
                            + " VALUES (?,?,'17','','ERASED')",
                    UUID.randomUUID(),
                    ALIAS);
            jdbc.update(
                    "INSERT INTO \"user\"(id,native_id,provider_id,login,name,email,avatar_url,html_url,type)"
                            + " VALUES (?,42,?,'someone-else','Someone Else','else@example.com','a','h','USER')",
                    KEPT_USER,
                    OTHER_ORIGIN);
        });

        migrate(database);

        assertThat(PracticeMigrationFixture.column(
                        database,
                        "SELECT count(*) FROM identity_restriction WHERE provider_id=" + ALIAS
                                + " AND provider_user_key='42'"))
                .as("the bare origin is the same instance")
                .containsExactly("1");
        assertThat(PracticeMigrationFixture.column(
                        database,
                        "SELECT count(*) FROM identity_restriction WHERE provider_id=" + OTHER_ORIGIN
                                + " AND provider_user_key='42'"))
                .as(
                        "another path is another instance, also when the bare origin relays nothing it received in this run")
                .containsExactly("0");
        assertThat(PracticeMigrationFixture.column(database, profile(KEPT_USER)))
                .as("that instance's person 42 keeps their profile")
                .containsExactly("someone-else|Someone Else|else@example.com|a|h");
    }

    @Test
    void shouldTombstoneARestoredErasedPersonDeleteTheirMembershipsAndLeaveARealLoginAlone() throws Exception {
        var database = database("tombstone");
        seed(database, jdbc -> {
            provider(jdbc, GITHUB, "GITHUB", "https://github.tombstone.example.test");
            user(jdbc, ERASED_USER, 4242, "restored-login", "Restored Name", "restored@example.com");
            // A real login that looks like the old tombstone form.
            user(jdbc, KEPT_USER, 4343, "erased-42", "Real Person", "real@example.com");
            restrict(jdbc, 4242);
            var seeder = new SchemaRowSeeder(jdbc);
            seeder.insert(
                    "organization",
                    Map.of("id", ORGANIZATION, "provider_id", GITHUB, "native_id", 77_001L, "login", "tombstone-org"));
            seeder.insert(
                    "team",
                    Map.of(
                            "id",
                            TEAM,
                            "provider_id",
                            GITHUB,
                            "native_id",
                            77_002L,
                            "name",
                            "team",
                            "slug",
                            "team",
                            "privacy",
                            "VISIBLE"));
            seeder.insert(
                    "repository",
                    Map.of(
                            "id",
                            REPOSITORY,
                            "provider_id",
                            GITHUB,
                            "native_id",
                            77_003L,
                            "name",
                            "repo",
                            "name_with_owner",
                            "tombstone-org/repo",
                            "visibility",
                            "PUBLIC"));
            for (long user : new long[] {ERASED_USER, KEPT_USER}) {
                jdbc.update(
                        "INSERT INTO organization_membership(organization_id,user_id,role) VALUES (?,?,'MEMBER')",
                        ORGANIZATION,
                        user);
                jdbc.update("INSERT INTO team_membership(team_id,user_id,role) VALUES (?,?,'MEMBER')", TEAM, user);
                jdbc.update(
                        "INSERT INTO repository_collaborator(repository_id,user_id,permission) VALUES (?,?,'WRITE')",
                        REPOSITORY,
                        user);
            }
        });

        migrate(database);

        assertThat(PracticeMigrationFixture.column(database, profile(ERASED_USER)))
                .as("the tombstone, and an empty profile")
                .containsExactly("erased:" + ERASED_USER + "||||");
        assertThat(PracticeMigrationFixture.column(database, memberships(ERASED_USER)))
                .as("the three roster rows are deleted")
                .containsExactly("0");
        assertThat(PracticeMigrationFixture.column(database, profile(KEPT_USER)))
                .as("a person who is not erased keeps a real login of the old tombstone form")
                .containsExactly("erased-42|Real Person|real@example.com|https://avatars.example.com/4343"
                        + "|https://github.com/erased-42");
        assertThat(PracticeMigrationFixture.column(database, memberships(KEPT_USER)))
                .containsExactly("3");
    }

    /** A request that is still running or stopped deletes its own frozen memberships, so its receipt stays true. */
    @Test
    void shouldLeaveTheMembershipsOfAnUnfinishedRequestToThatRequest() throws Exception {
        var database = database("unfinished");
        UUID request = UUID.randomUUID();
        seed(database, jdbc -> {
            provider(jdbc, GITHUB, "GITHUB", "https://github.unfinished.example.test");
            user(jdbc, ERASED_USER, 4242, "restored-login", "Restored Name", "restored@example.com");
            jdbc.update(
                    "INSERT INTO person_data_request(id,state,counts_json,completed_json,created_at,expires_at,version)"
                            + " VALUES (?,'FAILED','{}','{}',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP + INTERVAL '2 days',0)",
                    request);
            jdbc.update(
                    "INSERT INTO identity_restriction(id,provider_id,provider_user_key,team_key,kind,active_request_id)"
                            + " VALUES (?,?,'4242','','ERASED',?)",
                    UUID.randomUUID(),
                    GITHUB,
                    request);
            new SchemaRowSeeder(jdbc)
                    .insert(
                            "organization",
                            Map.of(
                                    "id",
                                    ORGANIZATION,
                                    "provider_id",
                                    GITHUB,
                                    "native_id",
                                    77_001L,
                                    "login",
                                    "unfinished-org"));
            jdbc.update(
                    "INSERT INTO organization_membership(organization_id,user_id,role) VALUES (?,?,'MEMBER')",
                    ORGANIZATION,
                    ERASED_USER);
        });

        migrate(database);

        assertThat(PracticeMigrationFixture.column(database, profile(ERASED_USER)))
                .as("the profile still gets the tombstone, which the request's receipt counts by key")
                .containsExactly("erased:" + ERASED_USER + "||||");
        assertThat(PracticeMigrationFixture.column(database, memberships(ERASED_USER)))
                .as("the membership stays for the request to delete")
                .containsExactly("1");
    }

    @Test
    void shouldHaltBeforeTheTombstoneCorrectionWhenAnotherRowHoldsTheTombstoneLogin() throws Exception {
        var database = database("collision");
        seed(database, jdbc -> {
            provider(jdbc, GITHUB, "GITHUB", "https://github.collision.example.test");
            user(jdbc, ERASED_USER, 4242, "restored-login", "Restored Name", "restored@example.com");
            user(jdbc, KEPT_USER, 4343, "erased:" + ERASED_USER, null, null);
            restrict(jdbc, 4242);
        });

        assertThatThrownBy(() -> migrate(database)).isInstanceOf(LiquibaseException.class);

        assertThat(PracticeMigrationFixture.column(database, profile(ERASED_USER)))
                .as("nothing is rewritten")
                .containsExactly("restored-login|Restored Name|restored@example.com|https://avatars.example.com/4242"
                        + "|https://github.com/restored-login");
        assertThat(PracticeMigrationFixture.column(
                        database,
                        "SELECT count(*) FROM databasechangelog WHERE filename LIKE '%" + CHANGELOG
                                + "' AND id='1796485088260-5'"))
                .containsExactly("0");
    }

    /** After the upgrade, a restricted person's profile only moves toward erased: new values keep the old ones. */
    @Test
    void shouldKeepARestrictedPersonsProfileWhenAnUpdateWritesNewValues() throws Exception {
        var database = upgraded("one_way_keeps");
        live(database, jdbc -> {
            user(jdbc, ERASED_USER, 4242, "real-login", "Real Name", "real@example.com");
            restrict(jdbc, 4242);
            jdbc.update(
                    "UPDATE \"user\" SET login='new-login', name='New Name', email='new@example.com',"
                            + " avatar_url='https://avatars.example.com/new', html_url='https://github.com/new-login',"
                            + " updated_at=now() WHERE id=?",
                    ERASED_USER);
        });

        assertThat(PracticeMigrationFixture.column(database, exactProfile(ERASED_USER)))
                .as("every profile column keeps its old value")
                .containsExactly("real-login|Real Name|real@example.com|https://avatars.example.com/4242"
                        + "|https://github.com/real-login");
    }

    /** An erasure step's own values pass: a column cleared to NULL stays NULL, and the tombstone values are set. */
    @Test
    void shouldLetAnErasureStepClearAProfileAndSetTheTombstone() throws Exception {
        var database = upgraded("one_way_erases");
        live(database, jdbc -> {
            user(jdbc, ERASED_USER, 4242, "real-login", "Real Name", "real@example.com");
            restrict(jdbc, 4242);
            jdbc.update("UPDATE \"user\" SET name=NULL, avatar_url=NULL WHERE id=?", ERASED_USER);
        });
        assertThat(PracticeMigrationFixture.column(database, exactProfile(ERASED_USER)))
                .as("one step clears two columns, and the others keep their values until their step")
                .containsExactly("real-login|<null>|real@example.com|<null>|https://github.com/real-login");

        live(
                database,
                jdbc -> jdbc.update(
                        "UPDATE \"user\" SET login='erased:'||id, email=NULL, html_url='' WHERE id=?", ERASED_USER));

        assertThat(PracticeMigrationFixture.column(database, exactProfile(ERASED_USER)))
                .containsExactly("erased:" + ERASED_USER + "|<null>|<null>|<null>|");
    }

    /** A login conflict renames a restricted holder to its placeholder, which frees the login for its new holder. */
    @Test
    void shouldLetALoginConflictRenameARestrictedHolder() throws Exception {
        var database = upgraded("one_way_rename");
        live(database, jdbc -> {
            user(jdbc, ERASED_USER, 4242, "taken-login", "Real Name", "real@example.com");
            restrict(jdbc, 4242);
            jdbc.update("UPDATE \"user\" SET login='RENAMED_'||id WHERE id=?", ERASED_USER);
            user(jdbc, KEPT_USER, 4343, "taken-login", "New Holder", "new@example.com");
        });

        assertThat(PracticeMigrationFixture.column(database, exactProfile(ERASED_USER)))
                .containsExactly(
                        "RENAMED_" + ERASED_USER + "|Real Name|real@example.com|https://avatars.example.com/4242"
                                + "|https://github.com/taken-login");
        assertThat(PracticeMigrationFixture.column(database, exactProfile(KEPT_USER)))
                .containsExactly("taken-login|New Holder|new@example.com|https://avatars.example.com/4343"
                        + "|https://github.com/taken-login");
    }

    /** Only the row's own placeholder frees a login, and never once the login holds its tombstone. */
    @Test
    void shouldKeepTheLoginWhenARenameIsNotTheRowsOwnPlaceholderOrTheTombstoneIsSet() throws Exception {
        var database = upgraded("one_way_rename_exact");
        live(database, jdbc -> {
            user(jdbc, ERASED_USER, 4242, "real-login", "Real Name", "real@example.com");
            restrict(jdbc, 4242);
            jdbc.update("UPDATE \"user\" SET login='RENAMED_1' WHERE id=?", ERASED_USER);
        });
        assertThat(PracticeMigrationFixture.column(database, "SELECT login FROM \"user\" WHERE id=" + ERASED_USER))
                .as("another placeholder")
                .containsExactly("real-login");

        live(database, jdbc -> {
            jdbc.update("UPDATE \"user\" SET login='erased:'||id WHERE id=?", ERASED_USER);
            jdbc.update("UPDATE \"user\" SET login='RENAMED_'||id WHERE id=?", ERASED_USER);
        });
        assertThat(PracticeMigrationFixture.column(database, "SELECT login FROM \"user\" WHERE id=" + ERASED_USER))
                .as("the tombstone stays")
                .containsExactly("erased:" + ERASED_USER);
    }

    /** A row inserted for a restricted identity gets the full tombstone. */
    @Test
    void shouldTombstoneARowInsertedForARestrictedIdentity() throws Exception {
        var database = upgraded("one_way_insert");
        live(database, jdbc -> {
            restrict(jdbc, 4242);
            user(jdbc, ERASED_USER, 4242, "real-login", "Real Name", "real@example.com");
        });

        assertThat(PracticeMigrationFixture.column(database, exactProfile(ERASED_USER)))
                .containsExactly("erased:" + ERASED_USER + "|<null>|<null>||");
    }

    /** A person who is not restricted is untouched. */
    @Test
    void shouldLeaveAnUnrestrictedProfileUntouched() throws Exception {
        var database = upgraded("one_way_free");
        live(database, jdbc -> {
            user(jdbc, KEPT_USER, 4343, "real-login", "Real Name", "real@example.com");
            jdbc.update(
                    "UPDATE \"user\" SET login='new-login', name='New Name', avatar_url=NULL WHERE id=?", KEPT_USER);
        });

        assertThat(PracticeMigrationFixture.column(database, exactProfile(KEPT_USER)))
                .containsExactly("new-login|New Name|real@example.com|<null>|https://github.com/real-login");
    }

    private interface Seed {
        void into(JdbcTemplate jdbc);
    }

    /** Seeds rows as an older release left them: before the triggers exist and with foreign keys unchecked. */
    private static void seed(TestDatabase database, Seed seed) throws Exception {
        try (var connection =
                DriverManager.getConnection(database.jdbcUrl(), database.username(), database.password())) {
            var jdbc = new JdbcTemplate(new SingleConnectionDataSource(connection, true));
            jdbc.execute("SET session_replication_role = 'replica'");
            seed.into(jdbc);
        }
    }

    private static void provider(JdbcTemplate jdbc, long id, String type, String serverUrl) {
        new SchemaRowSeeder(jdbc).insert("identity_provider", Map.of("id", id, "type", type, "server_url", serverUrl));
    }

    private static void user(
            JdbcTemplate jdbc, long id, long nativeId, String login, @Nullable String name, @Nullable String email) {
        jdbc.update(
                "INSERT INTO \"user\"(id,native_id,provider_id,login,name,email,avatar_url,html_url,type)"
                        + " VALUES (?,?,?,?,?,?,?,?,'USER')",
                id,
                nativeId,
                GITHUB,
                login,
                name,
                email,
                "https://avatars.example.com/" + nativeId,
                "https://github.com/" + login);
    }

    private static void restrict(JdbcTemplate jdbc, long nativeId) {
        jdbc.update(
                "INSERT INTO identity_restriction(id,provider_id,provider_user_key,team_key,kind)"
                        + " VALUES (?,?,?,'','ERASED')",
                UUID.randomUUID(),
                GITHUB,
                Long.toString(nativeId));
    }

    private static String restrictionRequest(long provider) {
        return "SELECT active_request_id::text FROM identity_restriction WHERE provider_id=" + provider
                + " AND provider_user_key='42' AND team_key='' AND kind='ERASED'";
    }

    private static String profile(long user) {
        return "SELECT concat_ws('|',login,coalesce(name,''),coalesce(email,''),avatar_url,html_url)"
                + " FROM \"user\" WHERE id=" + user;
    }

    private static String memberships(long user) {
        return "SELECT (SELECT count(*) FROM organization_membership WHERE user_id=" + user
                + ") + (SELECT count(*) FROM team_membership WHERE user_id=" + user
                + ") + (SELECT count(*) FROM repository_collaborator WHERE user_id=" + user + ")";
    }

    /** A database after this change log, with a GitHub provider row for the trigger tests. */
    private static TestDatabase upgraded(String name) throws Exception {
        var database = database(name);
        seed(
                database,
                jdbc -> provider(jdbc, GITHUB, "GITHUB", "https://github." + name.replace('_', '-') + ".example.test"));
        migrate(database);
        return database;
    }

    /** Writes as the application does, after the upgrade, with every trigger in force. */
    private static void live(TestDatabase database, Seed writes) throws Exception {
        try (var connection =
                DriverManager.getConnection(database.jdbcUrl(), database.username(), database.password())) {
            writes.into(new JdbcTemplate(new SingleConnectionDataSource(connection, true)));
        }
    }

    /** The profile columns, with NULL and an empty value told apart. */
    private static String exactProfile(long user) {
        return "SELECT concat_ws('|',coalesce(login,'<null>'),coalesce(name,'<null>'),coalesce(email,'<null>'),"
                + "coalesce(avatar_url,'<null>'),coalesce(html_url,'<null>')) FROM \"user\" WHERE id=" + user;
    }

    private static TestDatabase database(String name) throws Exception {
        var database = PostgreSQLTestContainer.createDatabase(
                "sync_erasure_" + name + "_" + UUID.randomUUID().toString().replace("-", ""));
        PracticeMigrationFixture.upgradeBefore(database, "prod", CHANGELOG);
        return database;
    }

    private static void migrate(TestDatabase database) throws Exception {
        try (var connection =
                        DriverManager.getConnection(database.jdbcUrl(), database.username(), database.password());
                var liquibase = new Liquibase(
                        "db/changelog/next/" + CHANGELOG,
                        new ClassLoaderResourceAccessor(),
                        DatabaseFactory.getInstance()
                                .findCorrectDatabaseImplementation(new JdbcConnection(connection)))) {
            liquibase.update(new Contexts("prod"), new LabelExpression());
        }
    }
}
