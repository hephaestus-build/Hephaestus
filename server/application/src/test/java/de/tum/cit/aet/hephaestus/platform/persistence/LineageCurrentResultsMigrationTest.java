package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.UUID;
import liquibase.Liquibase;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * The upgrade gives each review and result its setup lineage and changes no other value of a row. Afterwards each
 * lineage holds its own current result, a lineage never changes, and deleting a setup ends its open results.
 */
@Tag("database")
class LineageCurrentResultsMigrationTest {

    private static final String CHANGELOG = "-feat-lineage-current-results.xml";
    private static final String SETUP = "00000000-0000-0000-0000-000000978031";
    private static final String REVIEW = "00000000-0000-0000-0000-000000978011";
    private static final String RESULT = "00000000-0000-0000-0000-000000978021";
    private static final String SETUP_REVIEW = "00000000-0000-0000-0000-000000978012";
    private static final String SETUP_RESULT = "00000000-0000-0000-0000-000000978022";
    private static final String LATER_REVIEW = "00000000-0000-0000-0000-000000978013";
    private static final String LATER_RESULT = "00000000-0000-0000-0000-000000978023";
    private static final String ROWS =
            "SELECT count(*) || '|' || md5(string_agg((to_jsonb(t) - 'lineage_setup_id')::text,"
                    + " ',' ORDER BY t.id)) FROM %s t";
    private static final String LINEAGE =
            "SELECT right(id::text,6) || '|' || coalesce(right(lineage_setup_id::text,6),'none') FROM %s"
                    + " WHERE workspace_id=978001 ORDER BY id";
    private static final String STATE = "SELECT right(id::text,6) || '|' || coalesce(end_reason,'OPEN') FROM result"
            + " WHERE workspace_id=978001 ORDER BY id";

    @Test
    void shouldBackfillTheLineageKeepEveryOtherValueAndEndADeletedSetupsResults() throws Exception {
        String name = "lineage_" + UUID.randomUUID().toString().replace("-", "");
        var database = PostgreSQLTestContainer.createDatabase(name);
        PostgreSQLTestContainer.applyDatabaseRoles(name);
        var owner = PostgreSQLTestContainer.asOwner(database);
        PracticeMigrationFixture.upgradeBefore(owner, "prod", CHANGELOG);
        NativePracticeFixture.seedResultParent(owner);
        PracticeMigrationFixture.execute(owner, NativePracticeFixture.insertResult("MET", "'{}'"));
        PracticeMigrationFixture.execute(
                owner, "UPDATE result SET ended_at=now(),end_reason='REPLACED' WHERE id='" + RESULT + "'");
        PracticeMigrationFixture.execute(owner, """
            INSERT INTO review_setup(id,workspace_id,name,item_kind,audience,evidence_slots,enabled,created_at)
            VALUES('00000000-0000-0000-0000-000000978031',978001,'Weekly review','scm.pull_request','OPERATIONAL',
                '[]'::jsonb,true,now());
            """);
        review(owner, SETUP_REVIEW, "'" + SETUP + "'");
        PracticeMigrationFixture.execute(owner, result(SETUP_REVIEW, SETUP_RESULT));
        var results = PracticeMigrationFixture.column(owner, ROWS.formatted("result"));
        var reviews = PracticeMigrationFixture.column(owner, ROWS.formatted("review"));

        try (var connection = DriverManager.getConnection(owner.jdbcUrl(), owner.username(), owner.password());
                var liquibase = new Liquibase(
                        "db/master.xml",
                        new ClassLoaderResourceAccessor(),
                        DatabaseFactory.getInstance()
                                .findCorrectDatabaseImplementation(new JdbcConnection(connection)))) {
            PracticeMigrationFixture.upgradeOnly(liquibase, "prod", CHANGELOG);
        }

        assertThat(PracticeMigrationFixture.column(owner, ROWS.formatted("result")))
                .as("the same results, and no value but the lineage changed")
                .isEqualTo(results);
        assertThat(PracticeMigrationFixture.column(owner, ROWS.formatted("review")))
                .isEqualTo(reviews);
        assertThat(PracticeMigrationFixture.column(owner, LINEAGE.formatted("review")))
                .containsExactly("978011|none", "978012|978031");
        assertThat(PracticeMigrationFixture.column(owner, LINEAGE.formatted("result")))
                .containsExactly("978021|none", "978022|978031");

        review(owner, LATER_REVIEW, "NULL");
        PracticeMigrationFixture.execute(owner, result(LATER_REVIEW, LATER_RESULT));
        assertThat(PracticeMigrationFixture.column(owner, STATE))
                .as("a review without a setup leaves the setup lineage's current result open")
                .containsExactly("978021|REPLACED", "978022|OPEN", "978023|OPEN");

        assertThatThrownBy(() -> PracticeMigrationFixture.execute(
                        owner, "UPDATE review SET lineage_setup_id=NULL WHERE id='" + SETUP_REVIEW + "'"))
                .hasRootCauseInstanceOf(SQLException.class)
                .hasMessageContaining("its lineage");
        assertThatThrownBy(() -> PracticeMigrationFixture.execute(
                        owner, "UPDATE result SET lineage_setup_id=gen_random_uuid() WHERE id='" + SETUP_RESULT + "'"))
                .hasRootCauseInstanceOf(SQLException.class)
                .hasMessageContaining("result facts are immutable");
        assertThatThrownBy(() -> PracticeMigrationFixture.execute(
                        owner,
                        result(LATER_REVIEW, "00000000-0000-0000-0000-000000978024")
                                .replace("978003,", "978003,'" + SETUP + "',")
                                .replace("person_account_id,", "person_account_id,lineage_setup_id,")))
                .hasRootCauseInstanceOf(SQLException.class)
                .hasMessageContaining("a result takes the lineage of its review");

        PracticeMigrationFixture.execute(owner, "DELETE FROM review_setup WHERE id='" + SETUP + "'");
        assertThat(PracticeMigrationFixture.column(owner, STATE))
                .as("deleting the setup ends its lineage's open result, and only that one")
                .containsExactly("978021|REPLACED", "978022|SETUP_REMOVED", "978023|OPEN");
        assertThat(PracticeMigrationFixture.column(
                        owner,
                        "SELECT coalesce(setup_id::text,'none') || '|' || right(lineage_setup_id::text,6) FROM review"
                                + " WHERE id='" + SETUP_REVIEW + "'"))
                .as("the review loses its setup and keeps its lineage")
                .containsExactly("none|978031");
    }

    /** A review of the fixture's work and practice, started by {@code setup}, or by none for NULL. It sets no lineage. */
    private static void review(PostgreSQLTestContainer.TestDatabase database, String id, String setup) {
        PracticeMigrationFixture.execute(database, """
            INSERT INTO review(id,workspace_id,item_id,kind,item_version,origin,status,ordered_at,setup_id)
            SELECT '%1$s',workspace_id,item_id,kind,item_version,origin,status,ordered_at,%2$s
            FROM review WHERE id='%3$s';
            INSERT INTO review_practice(review_id,workspace_id,practice_id,practice_version_id,status)
            VALUES('%1$s',978001,978004,978005,'READY');
            INSERT INTO review_item(review_id,workspace_id,practice_id,item_id,item_version)
            SELECT id,workspace_id,978004,item_id,item_version FROM review WHERE id='%1$s';
            """.formatted(id, setup, REVIEW));
    }

    /** The fixture's result, recorded by {@code review} under {@code id}, with no lineage. */
    private static String result(String review, String id) {
        return NativePracticeFixture.insertResult("MET", "'{}'")
                .replace(REVIEW, review)
                .replace(RESULT, id);
    }
}
