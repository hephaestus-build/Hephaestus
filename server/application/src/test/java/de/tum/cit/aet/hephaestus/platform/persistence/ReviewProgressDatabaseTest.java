package de.tum.cit.aet.hephaestus.platform.persistence;

import static de.tum.cit.aet.hephaestus.platform.persistence.PracticeMigrationFixture.column;
import static org.assertj.core.api.Assertions.assertThat;

import java.sql.DriverManager;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import liquibase.Liquibase;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** The revision of a review rises for each stored change that a page of the running review can show. */
@Tag("database")
class ReviewProgressDatabaseTest {
    private static final String CHANGELOG = "-feat-reviews-follow-progress.xml";

    /**
     * The columns of the three tables whose change can change {@code ReviewLiveDTO}. The trigger function of each table
     * compares exactly these.
     */
    private static final Map<String, Set<String>> RAISES = Map.of(
            "review", Set.of("status", "stop_reason", "cancel_requested"),
            "review_practice", Set.of("status", "reason"),
            "review_item", Set.of("state", "reason"));

    /**
     * The columns that do not raise it. Some never change after the insert, and a page of a running review shows
     * none of the others. {@code detail} names the person: a stream finds a new assignment at its next heartbeat.
     */
    private static final Map<String, Set<String>> QUIET = Map.of(
            "review",
            Set.of(
                    "id",
                    "workspace_id",
                    "item_id",
                    "item_kind",
                    "kind",
                    "item_version",
                    "base_version",
                    "origin",
                    "event_id",
                    "batch_id",
                    "requested_by_id",
                    "budget_usd",
                    "rollout_revision",
                    "ordered_at",
                    "created_at",
                    "admitted_at",
                    "completed_at",
                    "report",
                    "inventory_receipt",
                    "request_key",
                    "request_digest",
                    "checks",
                    "setup_id",
                    "lineage_setup_id",
                    "version_kind",
                    "audience",
                    "audience_team_id",
                    "feedback_producer",
                    "sealed_at"),
            "review_practice",
            Set.of(
                    "review_id",
                    "practice_id",
                    "workspace_id",
                    "practice_version_id",
                    "items_listed",
                    "listing_complete",
                    "capture_decision",
                    "method",
                    "sealed_feedback_mode",
                    "level"),
            "review_item",
            Set.of(
                    "workspace_id",
                    "review_id",
                    "practice_id",
                    "item_id",
                    "item_kind",
                    "item_path",
                    "item_version",
                    "result_id",
                    "job_id",
                    "attempted_at",
                    "detail",
                    "staged_attempt",
                    "staged_payload",
                    "evidence_copy_id"));

    private static final Map<String, String> FUNCTIONS = Map.of(
            "review", "review_progress_of_review",
            "review_practice", "review_progress_of_practice",
            "review_item", "review_progress_of_item");

    private static final Pattern COMPARED = Pattern.compile("\\(([no]\\.[^)]+)\\)");

    @Test
    void shouldDecideForEachColumnWhetherItsChangeRaisesTheRevision() throws Exception {
        var database = PracticeMigrationFixture.migratedDatabase("prod");

        for (String table : RAISES.keySet()) {
            var decided = new TreeSet<>(RAISES.get(table));
            decided.addAll(QUIET.get(table));
            assertThat(column(database, """
                            SELECT attname FROM pg_attribute
                            WHERE attrelid = 'public.%s'::regclass AND attnum > 0 AND NOT attisdropped
                            """.formatted(table)))
                    .as(
                            "Can a page of a running review show the new column of %s? If it can, compare it in %s",
                            table, FUNCTIONS.get(table))
                    .containsExactlyInAnyOrderElementsOf(decided);
            String function = column(
                            database, "SELECT prosrc FROM pg_proc WHERE proname = '" + FUNCTIONS.get(table) + "'")
                    .getFirst();
            assertThat(COMPARED.matcher(function)
                            .results()
                            .map(match -> Pattern.compile(",\\s*")
                                    .splitAsStream(match.group(1))
                                    .map(name -> name.substring(2))
                                    .collect(Collectors.toSet())))
                    .as("the old and the new row in %s", FUNCTIONS.get(table))
                    .containsExactly(RAISES.get(table), RAISES.get(table));
        }
    }

    @Test
    void shouldGiveEachEarlierReviewARevisionAndTakeTheChangeBack() throws Exception {
        var database = PracticeMigrationFixture.historyBefore("prod", CHANGELOG);
        var reviews = column(database, "SELECT id || '|' || workspace_id FROM review ORDER BY 1");
        assertThat(reviews).isNotEmpty();

        try (var connection =
                        DriverManager.getConnection(database.jdbcUrl(), database.username(), database.password());
                var liquibase = new Liquibase(
                        "db/master.xml",
                        new ClassLoaderResourceAccessor(),
                        DatabaseFactory.getInstance()
                                .findCorrectDatabaseImplementation(new JdbcConnection(connection)))) {
            PracticeMigrationFixture.upgradeOnly(liquibase, "prod", CHANGELOG);
            assertThat(column(database, "SELECT review_id || '|' || workspace_id FROM review_progress ORDER BY 1"))
                    .isEqualTo(reviews);

            PracticeMigrationFixture.rollbackOnly(liquibase, "prod", CHANGELOG);
        }
        assertThat(column(database, """
                        SELECT proname FROM pg_proc WHERE proname LIKE 'review\\_progress%'
                        UNION ALL SELECT tgname FROM pg_trigger WHERE tgname LIKE 'review\\_progress%'
                        UNION ALL SELECT relname FROM pg_class WHERE relname LIKE 'review\\_progress%'
                        """)).isEmpty();
    }
}
