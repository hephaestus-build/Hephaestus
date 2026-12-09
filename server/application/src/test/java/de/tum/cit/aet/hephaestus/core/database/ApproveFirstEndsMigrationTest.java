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
import org.springframework.dao.DataAccessException;

/**
 * Approve first ends in one cutover (ADR 0121 and ADR 0137, amendments of 2026-12-06). A former Approve first scope
 * keeps its Results and private destinations and loses only the copy on the work. Each unsent draft closes with its own
 * stop reason. A write that started, a delivered copy and a past decision stay as they were.
 */
@Tag("database")
class ApproveFirstEndsMigrationTest {
    private static final String CHANGELOG = "-feat-approve-first-ends.xml";
    private static final String CONTEXT = "prod";

    private static final String DEFINITION = """
            '{"name":"Cutover practice","criteria":"Explain the purpose.","about":"AUTHOR",
              "reviewOn":{"events":["scm.pull_request.opened"],"state":{}},"appliesWhen":null,
              "reads":{"contract":"3.0.0","sources":[{"source":"scm.pull-request.core","need":"REQUIRED"}]},
              "reviewedBy":{"by":"HEPHAESTUS","humanReason":null,"limits":[]},"script":null,"scan":null,
              "lineNotes":false,"guidance":{"whyItMatters":null,"whatGoodLooksLike":null,"goingWell":null,
              "visual":null,"guide":null}}'""";

    @Test
    void shouldEndApproveFirstAndKeepEverythingElseWhenTheUpgradeRuns() throws Exception {
        var database = PostgreSQLTestContainer.createDatabase(
                "approve_first_ends_" + UUID.randomUUID().toString().replace("-", ""));
        PracticeMigrationFixture.upgradeBefore(database, CONTEXT, CHANGELOG);
        PracticeMigrationFixture.execute(database, seed());

        try (var connection =
                        DriverManager.getConnection(database.jdbcUrl(), database.username(), database.password());
                var liquibase = new Liquibase(
                        "db/master.xml",
                        new ClassLoaderResourceAccessor(),
                        DatabaseFactory.getInstance()
                                .findCorrectDatabaseImplementation(new JdbcConnection(connection)))) {
            // Before the upgrade, workspace 981002 stored no default. The resolver then fell back to Approve first
            // with the source INSTANCE, so that is the case the upgrade has to make explicit.
            assertThat(rows(
                            database,
                            "SELECT coalesce(practice_default_feedback_mode, 'null')"
                                    + " FROM workspace WHERE id = 981002"))
                    .containsExactly("null");

            PracticeMigrationFixture.upgradeOnly(liquibase, CONTEXT, CHANGELOG);

            // Defaults: Approve first and a default that was never stored become Automatic with no copy on the work.
            // The workspaces that chose a mode keep it and keep their copy on the work.
            assertThat(rows(database, """
                    SELECT id || ' ' || practice_default_feedback_mode || ' ' || work_copy_enabled
                        || ' ' || practice_config_version
                    FROM workspace WHERE id BETWEEN 981001 AND 981004 ORDER BY id"""))
                    .containsExactly(
                            "981001 AUTOMATIC false 8",
                            "981002 AUTOMATIC false 8",
                            "981003 AUTOMATIC true 7",
                            "981004 ON_REQUEST true 7");
            // A workspace with no stored default shows its copy as off, so no row may store it on.
            assertThat(rows(
                            database,
                            "SELECT count(*)::text FROM workspace"
                                    + " WHERE practice_default_feedback_mode IS NULL AND work_copy_enabled"))
                    .containsExactly("0");
            // A workspace inserted later stores no default mode, so its switch starts off too.
            assertThat(rows(database, """
                    SELECT table_name || ' ' || column_default FROM information_schema.columns
                    WHERE table_schema = 'public' AND column_name = 'work_copy_enabled' ORDER BY table_name"""))
                    .containsExactly("practice true", "practice_group true", "workspace false");

            // Overrides: only an Approve first override changes.
            assertThat(rows(database, """
                    SELECT id || ' ' || feedback_mode || ' ' || work_copy_enabled
                    FROM practice_group WHERE workspace_id BETWEEN 981001 AND 981004 ORDER BY id""")).containsExactly("981011 AUTOMATIC false", "981012 OFF true");
            assertThat(rows(database, """
                    SELECT id || ' ' || coalesce(feedback_mode, 'inherit') || ' ' || work_copy_enabled
                    FROM practice WHERE workspace_id BETWEEN 981001 AND 981004 ORDER BY id"""))
                    .containsExactly("981021 AUTOMATIC false", "981022 AUTOMATIC true", "981023 inherit true");

            // The unsent draft closes with its own reason, and so does its planned copy. A draft waiting for approval
            // has no send queued (FeedbackDeliveryPolicy.prepared), so no action changes.
            assertThat(rows(database, feedback("981c01"))).containsExactly("WITHHELD APPROVAL_RETIRED");
            assertThat(rows(database, copy("981c01"))).containsExactly("WITHHELD APPROVAL_RETIRED");

            // A write that started keeps its state, its receipt and its readback, and gets no new reason.
            assertThat(rows(database, feedback("981c02"))).containsExactly("AWAITING_APPROVAL null");
            assertThat(rows(
                            database,
                            "SELECT state || ' ' || readback || ' ' || (write_started_at IS NOT NULL)"
                                    + " FROM feedback_copy WHERE id = " + uuid("981d02")))
                    .containsExactly("WRITE_STARTED UNKNOWN true");

            // A delivered copy, its decision and private feedback stay.
            assertThat(rows(database, feedback("981c03"))).containsExactly("DELIVERED null");
            assertThat(rows(database, copy("981c03"))).containsExactly("POSTED null");
            assertThat(rows(database, "SELECT action FROM feedback_decision WHERE feedback_id = " + uuid("981c03")))
                    .containsExactly("APPROVE");
            assertThat(rows(database, feedback("981c04"))).containsExactly("READY null");
            // A piece of an Automatic workspace is not a draft that waited for approval.
            assertThat(rows(database, feedback("981c05"))).containsExactly("READY null");

            // The checks list the new reasons, and the last change set validated them.
            assertThat(rows(database, """
                    SELECT conname || ' ' || convalidated FROM pg_constraint
                    WHERE conname IN ('ck_feedback_stop_reason', 'ck_feedback_copy_stop_reason') ORDER BY conname"""))
                    .containsExactly("ck_feedback_copy_stop_reason true", "ck_feedback_stop_reason true");
            PracticeMigrationFixture.execute(database, """
                    UPDATE feedback SET state = 'WITHHELD', stop_reason = 'WORK_COPY_OFF' WHERE id = %s;
                    UPDATE feedback_copy SET state = 'WITHHELD', stop_reason = 'WORK_COPY_OFF' WHERE id = %s;
                    """.formatted(uuid("981c05"), uuid("981d05")));
            assertThatThrownBy(() -> PracticeMigrationFixture.execute(
                            database, "UPDATE feedback SET stop_reason = 'APPROVAL_GONE' WHERE id = " + uuid("981c04")))
                    .isInstanceOf(DataAccessException.class);

            // The data changes have no safe reverse: the rollback stops and names the backup.
            assertThatThrownBy(() -> PracticeMigrationFixture.rollbackOnly(liquibase, CONTEXT, CHANGELOG))
                    .hasStackTraceContaining("Restore the verified pre-upgrade database backup");
            liquibase.getDatabase().rollback();
            assertThat(rows(database, feedback("981c01"))).containsExactly("WITHHELD APPROVAL_RETIRED");
        }
    }

    private static String feedback(String id) {
        return "SELECT state || ' ' || coalesce(stop_reason, 'null') FROM feedback WHERE id = " + uuid(id);
    }

    private static String copy(String feedbackId) {
        return "SELECT state || ' ' || coalesce(stop_reason, 'null') FROM feedback_copy WHERE feedback_id = "
                + uuid(feedbackId);
    }

    private static String uuid(String suffix) {
        return "'00000000-0000-0000-0000-000000" + suffix + "'::uuid";
    }

    private static List<@Nullable String> rows(TestDatabase database, String sql) {
        return PracticeMigrationFixture.column(database, sql);
    }

    /**
     * The state of the previous release: an Approve first default, a default that was never stored, an Automatic
     * workspace and an On request workspace, with the overrides and the pieces of feedback that each holds.
     */
    private static String seed() {
        return """
                SET session_replication_role = replica;
                INSERT INTO workspace(id,slug,display_name,account_login,account_type,status,
                                      practice_default_feedback_mode,practice_config_version)
                VALUES (981001,'af-approve','Approve','af-approve','ORG','ACTIVE','APPROVE_FIRST',7),
                       (981002,'af-unset','Unset','af-unset','ORG','ACTIVE',NULL,7),
                       (981003,'af-auto','Automatic','af-auto','ORG','ACTIVE','AUTOMATIC',7),
                       (981004,'af-request','Request','af-request','ORG','ACTIVE','ON_REQUEST',7);
                INSERT INTO practice_group(id,workspace_id,slug,name,feedback_mode)
                VALUES (981011,981001,'approve-group','Approve group','APPROVE_FIRST'),
                       (981012,981003,'off-group','Off group','OFF');
                INSERT INTO practice(id,workspace_id,slug,kind,current_version_id,feedback_mode)
                VALUES (981021,981001,'approve-practice','scm.pull_request',981031,'APPROVE_FIRST'),
                       (981022,981003,'auto-practice','scm.pull_request',981032,'AUTOMATIC'),
                       (981023,981001,'inheriting-practice','scm.pull_request',981033,NULL);
                INSERT INTO practice_version(id,workspace_id,practice_id,number,definition)
                VALUES (981031,981001,981021,1,%1$s::jsonb),
                       (981032,981003,981022,1,%1$s::jsonb),
                       (981033,981001,981023,1,%1$s::jsonb);
                INSERT INTO feedback(id,workspace_id,review_id,item_id,person_account_id,destination,state,delivered_at)
                VALUES (%2$s,981001,%7$s,981041,981051,'ON_WORK','AWAITING_APPROVAL',NULL),
                       (%3$s,981001,%7$s,981042,981051,'ON_WORK','AWAITING_APPROVAL',NULL),
                       (%4$s,981001,%7$s,981043,981051,'ON_WORK','DELIVERED','2026-12-01T00:00:00Z'),
                       (%5$s,981001,%7$s,NULL,981051,'PRACTICE_PAGE','READY',NULL),
                       (%6$s,981003,%7$s,981044,981051,'ON_WORK','READY',NULL);
                INSERT INTO feedback_copy(id,workspace_id,feedback_id,kind,position,state,write_key,write_marker,
                                          write_started_at,readback,posted_at)
                VALUES (%8$s,981001,%2$s,'SUMMARY',0,'PLANNED','key-1','marker-1',NULL,NULL,NULL),
                       (%9$s,981001,%3$s,'SUMMARY',0,'WRITE_STARTED','key-2','marker-2','2026-12-02T00:00:00Z','UNKNOWN',NULL),
                       (%10$s,981001,%4$s,'SUMMARY',0,'POSTED','key-3','marker-3','2026-12-01T00:00:00Z',NULL,'2026-12-01T00:00:00Z'),
                       (%11$s,981003,%6$s,'SUMMARY',0,'PLANNED','key-5','marker-5',NULL,NULL,NULL);
                INSERT INTO feedback_decision(id,workspace_id,feedback_id,action,content_digest)
                VALUES (%12$s,981001,%4$s,'APPROVE','%13$s');
                SET session_replication_role = DEFAULT;
                """.formatted(
                        DEFINITION,
                        uuid("981c01"),
                        uuid("981c02"),
                        uuid("981c03"),
                        uuid("981c04"),
                        uuid("981c05"),
                        uuid("981b01"),
                        uuid("981d01"),
                        uuid("981d02"),
                        uuid("981d03"),
                        uuid("981d05"),
                        uuid("981e03"),
                        "a".repeat(64));
    }
}
