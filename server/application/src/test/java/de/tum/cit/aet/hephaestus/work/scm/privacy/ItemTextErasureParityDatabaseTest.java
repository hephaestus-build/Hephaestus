package de.tum.cit.aet.hephaestus.work.scm.privacy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.platform.persistence.PracticeMigrationFixture;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer.TestDatabase;
import de.tum.cit.aet.hephaestus.testconfig.SchemaRowSeeder;
import de.tum.cit.aet.hephaestus.work.scm.domain.commit.CommitEmailErasure;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import tools.jackson.databind.json.JsonMapper;

/**
 * Each item text store and its author trigger leave the same row (#6208). The store runs with the target trigger
 * disabled, and for a review also the guard that needs it. The trigger runs on a marked row. Both run in owner
 * transactions that roll back, so each starts from the same stored row. Every column is compared.
 */
@Tag("database")
class ItemTextErasureParityDatabaseTest {
    private static final long GITHUB = 997_601;
    private static final long GITLAB = 997_602;
    private static final long AUTHOR = 997_611;
    private static final long AUTHOR_ON_GITLAB = 997_612;
    private static final long REPOSITORY = 997_621;

    private @Nullable TestDatabase database;

    @BeforeEach
    void seed() throws Exception {
        database = PracticeMigrationFixture.migratedDatabase("prod");
        try (var connection = connect()) {
            var jdbc = new JdbcTemplate(new SingleConnectionDataSource(connection, true));
            jdbc.execute("SET session_replication_role = 'replica'");
            var rows = new SchemaRowSeeder(jdbc);
            rows.insert(
                    "identity_provider", Map.of("id", GITHUB, "type", "GITHUB", "server_url", "https://github.p6208"));
            rows.insert(
                    "identity_provider", Map.of("id", GITLAB, "type", "GITLAB", "server_url", "https://gitlab.p6208"));
            jdbc.update(
                    "INSERT INTO \"user\"(id,native_id,provider_id,login,type) VALUES (?,?,?,'p6208','USER')",
                    AUTHOR,
                    97_001,
                    GITHUB);
            jdbc.update(
                    "INSERT INTO \"user\"(id,native_id,provider_id,login,type) VALUES (?,?,?,'p6208-gl','USER')",
                    AUTHOR_ON_GITLAB,
                    97_002,
                    GITLAB);
            rows.insert(
                    "issue",
                    Map.of(
                            "id",
                            997_701L,
                            "native_id",
                            997_701L,
                            "provider_id",
                            GITHUB,
                            "repository_id",
                            REPOSITORY,
                            "number",
                            1,
                            "issue_type",
                            "PULL_REQUEST",
                            "state",
                            "OPEN",
                            "title",
                            "The author's title",
                            "body",
                            "The author's body",
                            "html_url",
                            "https://github.p6208/o/r/pull/1"));
            rows.insert(
                    "issue",
                    Map.of(
                            "id",
                            997_702L,
                            "native_id",
                            997_702L,
                            "provider_id",
                            GITHUB,
                            "repository_id",
                            REPOSITORY,
                            "number",
                            2,
                            "issue_type",
                            "PULL_REQUEST",
                            "state",
                            "MERGED",
                            "title",
                            "Merged by the author",
                            "merged_by_id",
                            AUTHOR));
            rows.insert(
                    "issue",
                    Map.of(
                            "id",
                            997_703L,
                            "native_id",
                            997_703L,
                            "provider_id",
                            GITHUB,
                            "repository_id",
                            REPOSITORY,
                            "number",
                            3,
                            "issue_type",
                            "ISSUE",
                            "state",
                            "OPEN",
                            "title",
                            "Another author's title"));
            jdbc.update("UPDATE issue SET author_id = ? WHERE id = 997701", AUTHOR);
            long project = REPOSITORY + 1;
            rows.insert("repository", Map.of("id", project, "native_id", project, "provider_id", GITLAB));
            rows.insert(
                    "issue",
                    Map.of(
                            "id",
                            997_704L,
                            "native_id",
                            997_704L,
                            "provider_id",
                            GITLAB,
                            "repository_id",
                            project,
                            "author_id",
                            AUTHOR_ON_GITLAB,
                            "number",
                            4,
                            "issue_type",
                            "PULL_REQUEST",
                            "state",
                            "OPEN",
                            "title",
                            "Test the new route"));
            jdbc.update("""
                    UPDATE issue SET head_pipeline_details = '{"testReport":{"suites":[{"name":"unit"}]}}'::jsonb
                    WHERE id = 997704
                    """);
            rows.insert(
                    "milestone",
                    Map.of(
                            "id",
                            997_711L,
                            "native_id",
                            997_711L,
                            "provider_id",
                            GITHUB,
                            "repository_id",
                            REPOSITORY,
                            "number",
                            1,
                            "state",
                            "OPEN",
                            "title",
                            "The author's milestone",
                            "description",
                            "The author's plan",
                            "html_url",
                            "https://github.p6208/o/r/milestone/1",
                            "creator_id",
                            AUTHOR));
            rows.insert(
                    "issue_comment",
                    Map.of(
                            "id",
                            997_721L,
                            "native_id",
                            997_721L,
                            "provider_id",
                            GITHUB,
                            "author_id",
                            AUTHOR,
                            "body",
                            "The author's comment",
                            "html_url",
                            "https://github.p6208/o/r/issues/3#c"));
            rows.insert(
                    "pull_request_review",
                    Map.of(
                            "id",
                            997_731L,
                            "native_id",
                            997_731L,
                            "provider_id",
                            GITHUB,
                            "author_id",
                            AUTHOR,
                            "body",
                            "The author's review",
                            "state",
                            "COMMENTED"));
            rows.insert(
                    "pull_request_review",
                    Map.of(
                            "id",
                            997_732L,
                            "native_id",
                            4_200_997L,
                            "provider_id",
                            GITLAB,
                            "author_id",
                            AUTHOR_ON_GITLAB,
                            "body",
                            "The author's GitLab review",
                            "state",
                            "APPROVED"));
            rows.insert(
                    "pull_request_review_comment",
                    Map.of(
                            "id",
                            997_741L,
                            "native_id",
                            997_741L,
                            "provider_id",
                            GITHUB,
                            "author_id",
                            AUTHOR,
                            "body",
                            "The author's reply",
                            "diff_hunk",
                            "@@ -1 +1 @@"));
        }
    }

    @Test
    void shouldExportThePipelineAndKeepItErasedWhenAnOlderReadArrives() throws Exception {
        rolledBack(jdbc -> {
            var scope = new PersonScope(null, List.of(), List.of(AUTHOR_ON_GITLAB));
            var store = (PersonDataCatalog.Store) itemStore(jdbc, "issue");
            var selection = store.select(scope);
            assertThat(store.export(selection, scope))
                    .anySatisfy(row -> assertThat(row.at("/head_pipeline_details/testReport/suites/0/name")
                                    .asString())
                            .isEqualTo("unit"));
            assertThat(store.erase(selection, scope)).isPositive();
            jdbc.update("UPDATE issue SET head_pipeline_details = '{}'::jsonb WHERE id = 997704");
            assertThat(jdbc.queryForObject(
                            "SELECT head_pipeline_details IS NULL FROM issue WHERE id = 997704", Boolean.class))
                    .isTrue();
            return storedText(jdbc, "issue", 997704);
        });
    }

    @ParameterizedTest(name = "{0} {2}")
    @CsvSource({
        "issue, issue, 997701, trg_issue_keeps_authored_text_erased",
        "issue, issue, 997704, trg_issue_keeps_authored_text_erased",
        "milestone, milestone, 997711, trg_milestone_keeps_authored_text_erased",
        "issue_comment, issue_comment, 997721, trg_issue_comment_keeps_authored_text_erased",
        "pull_request_review, pull_request_review, 997731, trg_pull_request_review_keeps_authored_text_erased",
        "pull_request_review, pull_request_review, 997732, trg_pull_request_review_keeps_authored_text_erased",
        "pull_request_review_comment, pull_request_review_comment, 997741,"
                + " trg_pull_request_review_comment_keeps_authored_text_erased"
    })
    void shouldLeaveTheSameRowAsTheStore(String store, String table, long id, String trigger) throws Exception {
        String byStore = rolledBack(jdbc -> {
            jdbc.execute("ALTER TABLE public." + table + " DISABLE TRIGGER " + trigger);
            // Only the author trigger gives a GitLab review the ID that this guard requires (the test below).
            if (table.equals("pull_request_review")) {
                jdbc.execute("ALTER TABLE public.pull_request_review DISABLE TRIGGER require_gitlab_review_author");
            }
            var contributor = itemStore(jdbc, store);
            var scope = new PersonScope(null, List.of(), List.of(AUTHOR, AUTHOR_ON_GITLAB));
            var selection = contributor.select(scope);
            assertThat(contributor.erase(selection, scope)).isPositive();
            return storedText(jdbc, table, id);
        });
        String byTrigger = rolledBack(jdbc -> {
            jdbc.update("UPDATE public." + table + " SET authored_text_erased = true WHERE id = ?", id);
            return storedText(jdbc, table, id);
        });

        assertThat(byTrigger).as("every column").isEqualTo(byStore);
        assertThat(rolledBack(jdbc -> storedText(jdbc, table, id)))
                .as("both ran on the stored row and rolled back")
                .isNotEqualTo(byStore);
    }

    /**
     * The GitLab review gets the ID -id from the trigger, also when the store marks it, and the GitHub review keeps
     * GitHub's ID. Only the trigger states the rule, because it reads identity_provider, which the integration core owns.
     */
    @ParameterizedTest(name = "review {0}")
    @CsvSource({"997731, 997731", "997732, -997732"})
    void shouldGiveOnlyAGitLabReviewTheIdMinusId(long id, long nativeId) throws Exception {
        String byTrigger = rolledBack(jdbc -> {
            jdbc.update("UPDATE public.pull_request_review SET authored_text_erased = true WHERE id = ?", id);
            return reviewId(jdbc, id);
        });
        String byStore = rolledBack(jdbc -> {
            var contributor = itemStore(jdbc, "pull_request_review");
            var scope = new PersonScope(null, List.of(), List.of(AUTHOR, AUTHOR_ON_GITLAB));
            assertThat(contributor.erase(contributor.select(scope), scope)).isPositive();
            return reviewId(jdbc, id);
        });

        assertThat(byTrigger).isEqualTo(Long.toString(nativeId));
        assertThat(byStore).isEqualTo(Long.toString(nativeId));
    }

    private static String reviewId(JdbcTemplate jdbc, long id) {
        return Objects.requireNonNull(
                        jdbc.queryForObject("SELECT native_id FROM pull_request_review WHERE id = ?", Long.class, id))
                .toString();
    }

    /** The author trigger leaves the merger alone: the merger store and trigger own it. */
    @ParameterizedTest(name = "issue {0}")
    @CsvSource({"997702", "997703"})
    void shouldLeaveTheMergerOfAMarkedItem(long id) throws Exception {
        String merger = rolledBack(jdbc -> {
            jdbc.update("UPDATE public.issue SET authored_text_erased = true WHERE id = ?", id);
            return String.valueOf(jdbc.queryForObject("SELECT merged_by_id FROM issue WHERE id = ?", Long.class, id));
        });

        assertThat(merger).isEqualTo(id == 997_702 ? Long.toString(AUTHOR) : "null");
    }

    private interface Step {
        String on(JdbcTemplate jdbc) throws Exception;
    }

    /** Runs one step in an owner transaction that rolls back, so each step starts from the stored rows. */
    private String rolledBack(Step step) throws Exception {
        try (var connection = connect()) {
            connection.setAutoCommit(false);
            try {
                return step.on(new JdbcTemplate(new SingleConnectionDataSource(connection, true)));
            } finally {
                connection.rollback();
            }
        }
    }

    private static PersonDataContributor itemStore(JdbcTemplate jdbc, String store) {
        var catalog = new ScmPersonDataCatalog(
                new NamedParameterJdbcTemplate(jdbc), JsonMapper.builder().build(), mock(CommitEmailErasure.class));
        return catalog.contributors().stream()
                .filter(contributor -> contributor.store().equals(store))
                .findFirst()
                .orElseThrow();
    }

    /** Every column but a review's native_id, which only the review trigger rewrites (the test above). */
    private static String storedText(JdbcTemplate jdbc, String table, long id) {
        String row = table.equals("pull_request_review") ? "to_jsonb(t) - 'native_id'" : "to_jsonb(t)";
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT (" + row + ")::text FROM public." + table + " t WHERE t.id = ?", String.class, id));
    }

    private Connection connect() throws SQLException {
        var migrated = Objects.requireNonNull(database);
        return DriverManager.getConnection(migrated.jdbcUrl(), migrated.username(), migrated.password());
    }
}
