package de.tum.cit.aet.hephaestus.core.database;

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
 * Each review from before the audience columns gets the audience and the kind of version that a review without a setup
 * is created with, never a team's, and from then on every review names both and keeps them (ADR 0167 decisions 2 and
 * 3).
 */
@Tag("database")
class ReviewAudienceNotNullMigrationTest {
    private static final String CHANGELOG = "-fix-review-audience-not-null.xml";
    private static final String SCAN = "00000000-0000-0000-0000-000000978101";
    private static final String TRIAL = "00000000-0000-0000-0000-000000978102";
    private static final String EVENT = "00000000-0000-0000-0000-000000978103";
    private static final String TEAM_REVIEW = "00000000-0000-0000-0000-000000978104";
    private static final String TEAM = "00000000-0000-0000-0000-000000978105";

    @Test
    void shouldGiveEachOlderReviewItsAudienceRequireBothColumnsAndKeepThem() throws Exception {
        var database = PostgreSQLTestContainer.createDatabase(
                "review_audience_not_null_" + UUID.randomUUID().toString().replace("-", ""));
        PracticeMigrationFixture.upgradeBefore(database, "prod", CHANGELOG);
        NativePracticeFixture.seedResultParent(database);
        PracticeMigrationFixture.execute(database, """
                INSERT INTO item(id, workspace_id, kind, source_id) VALUES (978100, 978001, 'scm.repository', 4200);
                INSERT INTO project_team(id, workspace_id, name, created_at) VALUES ('%5$s', 978001, 'Cups', now());
                INSERT INTO review(id, workspace_id, item_id, kind, item_version, origin, status, ordered_at, budget_usd)
                VALUES ('%1$s', 978001, 978100, 'SCAN', 'head', 'REQUEST', 'QUEUED', now(), 1),
                       ('%2$s', 978001, 978006, 'ITEM', 'native-v2', 'TRIAL', 'QUEUED', now(), NULL),
                       ('%3$s', 978001, 978006, 'ITEM', 'native-v3', 'EVENT', 'QUEUED', now(), NULL);
                INSERT INTO review(id, workspace_id, item_id, kind, item_version, origin, status, ordered_at,
                                   version_kind, audience, audience_team_id)
                VALUES ('%4$s', 978001, 978006, 'ITEM', 'native-v4', 'REQUEST', 'QUEUED', now(),
                        'ITEM_REVISION', 'TEAM', '%5$s');
                """.formatted(SCAN, TRIAL, EVENT, TEAM_REVIEW, TEAM));

        liquibase(database, liquibase -> PracticeMigrationFixture.upgradeOnly(liquibase, "prod", CHANGELOG));
        assertAudiences(database);
        assertThat(nullable(database)).containsExactly("NO", "NO");
        assertThat(pairingCheck(database)).containsExactly("0");
        for (String change : List.of(
                "audience = 'TEAM', audience_team_id = '" + TEAM + "' WHERE id = '" + EVENT + "'",
                "version_kind = 'SUBMITTED_VERSION' WHERE id = '" + EVENT + "'")) {
            assertThatThrownBy(() -> PracticeMigrationFixture.execute(database, "UPDATE review SET " + change))
                    .as(change)
                    .hasMessageContaining("a review keeps the audience");
        }

        // As after a run that stopped before Liquibase recorded the backfill: it runs again and changes nothing.
        PracticeMigrationFixture.execute(
                database, "DELETE FROM databasechangelog WHERE filename LIKE '%" + CHANGELOG + "' AND id LIKE '%-1'");
        liquibase(database, liquibase -> PracticeMigrationFixture.upgradeOnly(liquibase, "prod", CHANGELOG));
        assertAudiences(database);

        liquibase(database, liquibase -> PracticeMigrationFixture.rollbackOnly(liquibase, "prod", CHANGELOG));
        assertThat(nullable(database)).containsExactly("YES", "YES");
        assertThat(pairingCheck(database)).containsExactly("1");
        assertAudiences(database);
    }

    private static void assertAudiences(TestDatabase database) {
        assertThat(audience(database, SCAN)).as("a scan").containsExactly("REPOSITORY_COMMIT OPERATIONAL");
        assertThat(audience(database, TRIAL)).as("a trial").containsExactly("ITEM_REVISION OPERATIONAL");
        assertThat(audience(database, EVENT)).as("a person's review").containsExactly("ITEM_REVISION PERSONAL");
        assertThat(audience(database, TEAM_REVIEW)).as("a team's review").containsExactly("ITEM_REVISION TEAM");
    }

    private static List<@Nullable String> audience(TestDatabase database, String review) {
        return PracticeMigrationFixture.column(
                database, "SELECT version_kind || ' ' || audience FROM review WHERE id = '" + review + "'");
    }

    private static List<@Nullable String> nullable(TestDatabase database) {
        return PracticeMigrationFixture.column(
                database,
                "SELECT is_nullable FROM information_schema.columns WHERE table_schema = 'public'"
                        + " AND table_name = 'review' AND column_name IN ('version_kind', 'audience')");
    }

    private static List<@Nullable String> pairingCheck(TestDatabase database) {
        return PracticeMigrationFixture.column(
                database,
                "SELECT count(*) FROM pg_constraint WHERE conname = 'ck_review_audience_version_kind'"
                        + " AND conrelid = 'public.review'::regclass");
    }

    private interface Migration {
        void run(Liquibase liquibase) throws Exception;
    }

    private static void liquibase(TestDatabase database, Migration migration) throws Exception {
        try (var connection =
                        DriverManager.getConnection(database.jdbcUrl(), database.username(), database.password());
                var liquibase = new Liquibase(
                        "db/master.xml",
                        new ClassLoaderResourceAccessor(),
                        DatabaseFactory.getInstance()
                                .findCorrectDatabaseImplementation(new JdbcConnection(connection)))) {
            migration.run(liquibase);
        }
    }
}
