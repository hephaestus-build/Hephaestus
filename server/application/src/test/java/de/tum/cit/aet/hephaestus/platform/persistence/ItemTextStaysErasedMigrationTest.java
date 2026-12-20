package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer.TestDatabase;
import de.tum.cit.aet.hephaestus.testconfig.SchemaRowSeeder;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import liquibase.Contexts;
import liquibase.LabelExpression;
import liquibase.Liquibase;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

/**
 * An item whose authored text an erasure removed keeps it removed (#6208). The upgrade marks the rows that hold an
 * erasure's output and redacts the rows that still name an erased person; after it, the author triggers keep each
 * marked row redacted on every write.
 */
@Tag("database")
class ItemTextStaysErasedMigrationTest {
    private static final String CHANGELOG = "20261219155936-fix-item-text-stays-erased.xml";
    private static final long GITHUB = 998_601;
    private static final long GITLAB = 998_602;
    private static final long ERASED = 998_611;
    private static final long LIVE = 998_612;
    private static final long ERASED_ON_GITLAB = 998_613;
    private static final long FROZEN = 998_614;
    private static final long LIVE_ON_GITLAB = 998_615;
    private static final long REPOSITORY = 998_621;
    private static final String ERASED_WORK = "Erased work";

    /** The rows that an erasure before this release redacted, each with its store's exact output, get the mark. */
    @Test
    void shouldMarkTheRowsThatHoldAnErasuresOutput() throws Exception {
        var database = database("output");
        seed(database, jdbc -> {
            people(jdbc);
            var rows = new SchemaRowSeeder(jdbc);
            rows.insert("issue", issue(998_701, 1, null, ERASED_WORK, null, null));
            rows.insert("milestone", milestone(998_711, 1, null, ERASED_WORK, null, null));
            rows.insert("issue_comment", comment(998_721, GITHUB, null, null));
            rows.insert("pull_request_review", review(998_731, -998_731, GITLAB, null, null, "APPROVED"));
            rows.insert("pull_request_review", review(998_732, 998_732, GITHUB, null, null, "COMMENTED"));
            rows.insert("pull_request_review_comment", reviewComment(998_741, null, null));
        });

        migrate(database);

        assertThat(marked(database, "issue", 998_701)).isTrue();
        assertThat(marked(database, "milestone", 998_711)).isTrue();
        assertThat(marked(database, "issue_comment", 998_721)).isTrue();
        assertThat(marked(database, "pull_request_review", 998_731))
                .as("a GitLab review with the ID -id")
                .isTrue();
        assertThat(marked(database, "pull_request_review", 998_732))
                .as("a GitHub review with no author and no body")
                .isTrue();
        assertThat(marked(database, "pull_request_review_comment", 998_741)).isTrue();
    }

    /**
     * Decision M: a live row with no author always keeps a body, and a live row with no body has an author. None of
     * them is the erasure's output, so none is marked.
     */
    @Test
    void shouldMarkNoLiveRowThatLacksOnlyAnAuthorOrOnlyABody() throws Exception {
        var database = database("live_rows");
        seed(database, jdbc -> {
            people(jdbc);
            var rows = new SchemaRowSeeder(jdbc);
            // GraphQL returns a null actor for a deleted account: the review keeps its body, which is "" when empty.
            rows.insert("pull_request_review", review(998_751, 998_751, GITHUB, null, "", "APPROVED"));
            // A webhook approval without a comment has no body, but always names its user.
            rows.insert("pull_request_review", review(998_752, 998_752, GITHUB, LIVE, null, "APPROVED"));
            rows.insert("issue_comment", comment(998_753, GITHUB, null, "A comment of a deleted account"));
            // A live GitLab note always has a body.
            rows.insert("issue_comment", comment(998_754, GITLAB, LIVE_ON_GITLAB, "A GitLab note"));
            rows.insert("pull_request_review_comment", reviewComment(998_755, null, "A reply of a deleted account"));
            // An issue of a deleted account keeps its title, and one titled like the output keeps its URL.
            rows.insert("issue", issue(998_756, 2, null, "A live title", null, null));
            rows.insert("issue", issue(998_757, 3, null, ERASED_WORK, null, "https://github.com/o/r/issues/3"));
            rows.insert("milestone", milestone(998_758, 2, null, "A live milestone", null, null));
        });

        migrate(database);

        for (var row : Map.of(
                        998_751L, "pull_request_review",
                        998_752L, "pull_request_review",
                        998_753L, "issue_comment",
                        998_754L, "issue_comment",
                        998_755L, "pull_request_review_comment",
                        998_756L, "issue",
                        998_757L, "issue",
                        998_758L, "milestone")
                .entrySet())
            assertThat(marked(database, row.getValue(), row.getKey()))
                    .as("live %s %s", row.getValue(), row.getKey())
                    .isFalse();
        assertThat(text(database, "SELECT body FROM pull_request_review WHERE id = 998751"))
                .isEmpty();
        assertThat(text(database, "SELECT body FROM issue_comment WHERE id = 998754"))
                .isEqualTo("A GitLab note");
    }

    /**
     * A row that still names an erased person, which a refresh before #6188 could link again, gets the projection and
     * the mark. A GitLab review ends with the ID -id, so the guard of #6372 passes. A live person's rows keep their text.
     */
    @Test
    void shouldRedactTheRowsStillLinkedToAnErasedPersonAndLeaveALivePersonsRows() throws Exception {
        var database = database("linked");
        seed(database, jdbc -> {
            people(jdbc);
            var rows = new SchemaRowSeeder(jdbc);
            rows.insert("issue", issue(998_801, 11, ERASED, "Their title", "Their body", "https://github.com/i/11"));
            rows.insert("issue", issue(998_802, 12, LIVE, "Live title", "Live body", "https://github.com/i/12"));
            rows.insert("milestone", milestone(998_811, 11, ERASED, "Their milestone", "Their plan", "https://m/11"));
            rows.insert("issue_comment", comment(998_821, GITHUB, ERASED, "Their comment"));
            rows.insert(
                    "pull_request_review", review(998_831, 4_200_001, GITLAB, ERASED_ON_GITLAB, "Theirs", "APPROVED"));
            rows.insert("pull_request_review", review(998_832, 998_832, GITHUB, ERASED, "Their review", "COMMENTED"));
            rows.insert("pull_request_review_comment", reviewComment(998_841, ERASED, "Their reply"));
            rows.insert("pull_request_review_comment", reviewComment(998_842, LIVE, "Live reply"));
        });

        migrate(database);

        assertThat(row(
                        database,
                        "SELECT author_id, title, body, html_url, authored_text_erased FROM issue WHERE id = "
                                + 998_801))
                .containsExactly(null, ERASED_WORK, null, null, "t");
        assertThat(row(
                        database,
                        "SELECT author_id, title, body, html_url, authored_text_erased FROM issue WHERE id = "
                                + 998_802))
                .as("a live person's item keeps its text")
                .containsExactly(Long.toString(LIVE), "Live title", "Live body", "https://github.com/i/12", "f");
        assertThat(row(
                        database,
                        "SELECT creator_id, title, description, html_url, authored_text_erased FROM milestone WHERE id = "
                                + 998_811))
                .containsExactly(null, ERASED_WORK, null, null, "t");
        assertThat(row(
                        database,
                        "SELECT author_id, body, authored_text_erased FROM issue_comment WHERE id = " + 998_821))
                .containsExactly(null, null, "t");
        assertThat(row(
                        database,
                        "SELECT author_id, body, native_id, authored_text_erased FROM pull_request_review WHERE id = "
                                + 998_831))
                .as("a GitLab review gets the ID -id, so the review guard accepts the empty author")
                .containsExactly(null, null, Long.toString(-998_831), "t");
        assertThat(row(
                        database,
                        "SELECT author_id, body, native_id, authored_text_erased FROM pull_request_review WHERE id = "
                                + 998_832))
                .as("a GitHub review keeps the ID that GitHub issued")
                .containsExactly(null, null, Long.toString(998_832), "t");
        assertThat(row(
                        database,
                        "SELECT author_id, body, authored_text_erased FROM pull_request_review_comment WHERE id = "
                                + 998_841))
                .containsExactly(null, null, "t");
        assertThat(row(
                        database,
                        "SELECT author_id, body, authored_text_erased FROM pull_request_review_comment WHERE id = "
                                + 998_842))
                .containsExactly(Long.toString(LIVE), "Live reply", "f");
    }

    /** A request that is still running or stopped redacts its own frozen rows, so the upgrade leaves them. */
    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"ERASING", "FAILED"})
    void shouldLeaveTheRowsOfAnUnfinishedRequestToThatRequest(String state) throws Exception {
        var database = database("unfinished_" + state.toLowerCase(Locale.ROOT));
        seed(database, jdbc -> {
            people(jdbc);
            jdbc.update("UPDATE person_data_request SET state = ?", state);
            new SchemaRowSeeder(jdbc)
                    .insert("issue", issue(998_851, 21, FROZEN, "Frozen title", "Frozen body", "https://i/21"));
        });

        migrate(database);

        assertThat(row(database, "SELECT author_id, title, authored_text_erased FROM issue WHERE id = " + 998_851))
                .containsExactly(Long.toString(FROZEN), "Frozen title", "f");
    }

    /**
     * After the upgrade, a write that names no author, or a live one, on a marked row keeps each table's text
     * redacted, and no write clears the mark.
     */
    @Test
    void shouldKeepEachMarkedRowRedactedWhateverAWriteSays() throws Exception {
        var database = upgraded("marked_writes");
        live(database, jdbc -> {
            jdbc.update(
                    "UPDATE issue SET title = 'Restored', body = 'Restored', html_url = 'https://restored',"
                            + " author_id = ?, authored_text_erased = false WHERE id = 998901",
                    LIVE);
            jdbc.update(
                    "UPDATE milestone SET title = 'Restored', description = 'Restored', html_url = 'https://restored',"
                            + " creator_id = ?, authored_text_erased = false WHERE id = 998911",
                    LIVE);
            jdbc.update(
                    "UPDATE issue_comment SET body = 'Restored', author_id = ?, authored_text_erased = false"
                            + " WHERE id = 998921",
                    LIVE);
            jdbc.update("UPDATE pull_request_review SET body = 'Restored', authored_text_erased = false"
                    + " WHERE id = 998931");
            jdbc.update("UPDATE pull_request_review SET native_id = 4200002 WHERE id = 998931");
            jdbc.update("UPDATE pull_request_review_comment SET body = 'Restored', authored_text_erased = false"
                    + " WHERE id = 998941");
        });

        assertThat(row(
                        database,
                        "SELECT author_id, title, body, html_url, authored_text_erased FROM issue WHERE id = "
                                + 998_901))
                .as("an issue keeps its redaction and its mark, also when the write names a live author")
                .containsExactly(null, ERASED_WORK, null, null, "t");
        assertThat(row(
                        database,
                        "SELECT creator_id, title, description, html_url, authored_text_erased FROM milestone WHERE id = "
                                + 998_911))
                .containsExactly(null, ERASED_WORK, null, null, "t");
        assertThat(row(
                        database,
                        "SELECT author_id, body, authored_text_erased FROM issue_comment WHERE id = " + 998_921))
                .containsExactly(null, null, "t");
        assertThat(row(
                        database,
                        "SELECT author_id, body, native_id, authored_text_erased FROM pull_request_review WHERE id = "
                                + 998_931))
                .as("a GitLab review keeps its ID -id")
                .containsExactly(null, null, Long.toString(-998_931), "t");
        assertThat(row(
                        database,
                        "SELECT author_id, body, authored_text_erased FROM pull_request_review_comment WHERE id = "
                                + 998_941))
                .containsExactly(null, null, "t");
    }

    /**
     * In each table, a row inserted for an erased author, or updated to name one and nothing else, is redacted and
     * marked at write time. A GitHub review keeps the ID that GitHub issued.
     */
    @Test
    void shouldRedactARowThatAWriteLinksToAnErasedAuthor() throws Exception {
        var database = upgraded("erased_writes");
        live(database, jdbc -> {
            var rows = new SchemaRowSeeder(jdbc);
            rows.insert("issue", issue(998_951, 51, ERASED, "Their title", "Their body", "https://i/51"));
            rows.insert("milestone", milestone(998_953, 53, ERASED, "Their title", "Their text", "https://m/53"));
            rows.insert("issue_comment", comment(998_955, GITHUB, ERASED, "Their comment"));
            rows.insert("pull_request_review", review(998_957, 4_200_057, GITHUB, ERASED, "Their review", "COMMENTED"));
            rows.insert("pull_request_review_comment", reviewComment(998_959, ERASED, "Their review comment"));

            rows.insert("issue", issue(998_952, 52, LIVE, "Live title", "Live body", "https://i/52"));
            rows.insert("milestone", milestone(998_954, 54, LIVE, "Live title", "Live text", "https://m/54"));
            rows.insert("issue_comment", comment(998_956, GITHUB, LIVE, "Live comment"));
            rows.insert("pull_request_review", review(998_958, 4_200_058, GITHUB, LIVE, "Live review", "COMMENTED"));
            rows.insert("pull_request_review_comment", reviewComment(998_960, LIVE, "Live review comment"));
            jdbc.update("UPDATE issue SET author_id = ? WHERE id = 998952", ERASED);
            jdbc.update("UPDATE milestone SET creator_id = ? WHERE id = 998954", ERASED);
            jdbc.update("UPDATE issue_comment SET author_id = ? WHERE id = 998956", ERASED);
            jdbc.update("UPDATE pull_request_review SET author_id = ? WHERE id = 998958", ERASED);
            jdbc.update("UPDATE pull_request_review_comment SET author_id = ? WHERE id = 998960", ERASED);
        });

        for (long id : List.of(998_951L, 998_952L))
            assertThat(row(
                            database,
                            "SELECT author_id, title, body, html_url, authored_text_erased FROM issue WHERE id = "
                                    + id))
                    .as("issue %s", id)
                    .containsExactly(null, ERASED_WORK, null, null, "t");
        for (long id : List.of(998_953L, 998_954L))
            assertThat(row(
                            database,
                            "SELECT creator_id, title, description, html_url, authored_text_erased FROM milestone"
                                    + " WHERE id = " + id))
                    .as("milestone %s", id)
                    .containsExactly(null, ERASED_WORK, null, null, "t");
        for (long id : List.of(998_955L, 998_956L))
            assertThat(row(
                            database,
                            "SELECT author_id, body, authored_text_erased FROM issue_comment WHERE id = " + id))
                    .as("comment %s", id)
                    .containsExactly(null, null, "t");
        assertThat(row(
                        database,
                        "SELECT author_id, body, native_id, authored_text_erased FROM pull_request_review WHERE id = "
                                + 998_957))
                .as("a GitHub review keeps its ID")
                .containsExactly(null, null, "4200057", "t");
        assertThat(row(
                        database,
                        "SELECT author_id, body, native_id, authored_text_erased FROM pull_request_review WHERE id = "
                                + 998_958))
                .containsExactly(null, null, "4200058", "t");
        for (long id : List.of(998_959L, 998_960L))
            assertThat(row(
                            database,
                            "SELECT author_id, body, authored_text_erased FROM pull_request_review_comment WHERE id = "
                                    + id))
                    .as("review comment %s", id)
                    .containsExactly(null, null, "t");
    }

    /** A write of one listed column alone, the URL or the title, fires the trigger on a marked row. */
    @Test
    void shouldKeepAMarkedRowRedactedWhenAWriteNamesOnlyItsUrlOrTitle() throws Exception {
        var database = upgraded("one_column");
        live(database, jdbc -> {
            jdbc.update("UPDATE issue SET html_url = 'https://restored' WHERE id = 998901");
            jdbc.update("UPDATE milestone SET html_url = 'https://restored' WHERE id = 998911");
        });
        assertThat(text(database, "SELECT html_url FROM issue WHERE id = 998901"))
                .isNull();
        assertThat(text(database, "SELECT html_url FROM milestone WHERE id = 998911"))
                .isNull();

        live(database, jdbc -> {
            jdbc.update("UPDATE issue SET title = 'Restored' WHERE id = 998901");
            jdbc.update("UPDATE milestone SET title = 'Restored' WHERE id = 998911");
        });
        assertThat(text(database, "SELECT title FROM issue WHERE id = 998901")).isEqualTo(ERASED_WORK);
        assertThat(text(database, "SELECT title FROM milestone WHERE id = 998911"))
                .isEqualTo(ERASED_WORK);
    }

    /**
     * A write of the text column alone, or of the mark alone, fires the trigger on a marked row of each table: the text
     * stays redacted and the mark stays set.
     */
    @ParameterizedTest(name = "{0}")
    @CsvSource({
        "issue, 998901, body",
        "milestone, 998911, description",
        "issue_comment, 998921, body",
        "pull_request_review, 998931, body",
        "pull_request_review_comment, 998941, body"
    })
    void shouldKeepAMarkedRowRedactedWhenAWriteNamesOnlyItsTextOrItsMark(String table, long id, String text)
            throws Exception {
        var database = upgraded("text_" + id);

        live(database, jdbc -> jdbc.update("UPDATE " + table + " SET " + text + " = 'Restored' WHERE id = " + id));

        assertThat(text(database, "SELECT " + text + " FROM " + table + " WHERE id = " + id))
                .as("the text after a write of the text alone")
                .isNull();
        assertThat(text(database, "SELECT authored_text_erased FROM " + table + " WHERE id = " + id))
                .isEqualTo("t");

        live(database, jdbc -> jdbc.update("UPDATE " + table + " SET authored_text_erased = false WHERE id = " + id));

        assertThat(text(database, "SELECT authored_text_erased FROM " + table + " WHERE id = " + id))
                .as("the mark after a write of the mark alone")
                .isEqualTo("t");
        assertThat(text(database, "SELECT " + text + " FROM " + table + " WHERE id = " + id))
                .isNull();
    }

    /**
     * A GitLab review that a write inserts for an erased reviewer is emptied, and the review guard then refuses it: the
     * writers check the author first, so only a write that raced the erasure reaches this, and its retry skips it.
     */
    @Test
    void shouldRefuseAGitLabReviewInsertedForAnErasedReviewer() throws Exception {
        var database = upgraded("gitlab_insert");

        assertThatThrownBy(() -> checked(
                        database,
                        jdbc -> new SchemaRowSeeder(jdbc)
                                .insert(
                                        "pull_request_review",
                                        review(998_961, 4_200_003, GITLAB, ERASED_ON_GITLAB, "Theirs", "APPROVED"))))
                .isInstanceOfSatisfying(
                        DataAccessException.class,
                        failure -> assertThat(failure.getMostSpecificCause())
                                .isInstanceOfSatisfying(
                                        SQLException.class,
                                        cause -> assertThat(cause.getSQLState()).isEqualTo("23514")));
        assertThat(text(database, "SELECT count(*) FROM pull_request_review WHERE id = 998961"))
                .isEqualTo("0");
    }

    /** A live person's rows keep the text that each write gives them. */
    @Test
    void shouldKeepTheTextThatAWriteGivesALivePersonsRows() throws Exception {
        var database = upgraded("live_writes");
        live(database, jdbc -> {
            var rows = new SchemaRowSeeder(jdbc);
            rows.insert("issue", issue(998_971, 71, LIVE, "Live title", "Live body", "https://i/71"));
            rows.insert("pull_request_review", review(998_972, 4_200_004, GITLAB, LIVE_ON_GITLAB, "Live", "APPROVED"));
            jdbc.update("UPDATE issue SET title = 'New title', body = NULL, author_id = NULL WHERE id = 998971");
            jdbc.update("UPDATE pull_request_review SET body = 'New body' WHERE id = 998972");
        });

        assertThat(row(
                        database,
                        "SELECT author_id, title, body, html_url, authored_text_erased FROM issue WHERE id = "
                                + 998_971))
                .as("an authorless write on an unmarked item keeps its text")
                .containsExactly(null, "New title", null, "https://i/71", "f");
        assertThat(row(
                        database,
                        "SELECT author_id, body, native_id, authored_text_erased FROM pull_request_review WHERE id = "
                                + 998_972))
                .containsExactly(Long.toString(LIVE_ON_GITLAB), "New body", "4200004", "f");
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

    /**
     * Writes as the application does, after the upgrade, with every trigger in force. Foreign keys stay unchecked, so
     * no parent rows are needed; the author triggers are ENABLE ALWAYS and fire anyway.
     */
    private static void live(TestDatabase database, Seed writes) throws Exception {
        try (var connection =
                DriverManager.getConnection(database.jdbcUrl(), database.username(), database.password())) {
            var jdbc = new JdbcTemplate(new SingleConnectionDataSource(connection, true));
            jdbc.execute("SET session_replication_role = 'replica'");
            writes.into(jdbc);
        }
    }

    /** Writes with every trigger and foreign key in force, as the application role does. */
    private static void checked(TestDatabase database, Seed writes) throws Exception {
        try (var connection =
                DriverManager.getConnection(database.jdbcUrl(), database.username(), database.password())) {
            writes.into(new JdbcTemplate(new SingleConnectionDataSource(connection, true)));
        }
    }

    /**
     * The providers and people: an erased GitHub and GitLab person, a live GitHub and GitLab person, and a GitHub
     * person whose erasure request stopped.
     */
    private static void people(JdbcTemplate jdbc) {
        var rows = new SchemaRowSeeder(jdbc);
        rows.insert("identity_provider", Map.of("id", GITHUB, "type", "GITHUB", "server_url", "https://github.m6208"));
        rows.insert("identity_provider", Map.of("id", GITLAB, "type", "GITLAB", "server_url", "https://gitlab.m6208"));
        user(jdbc, ERASED, GITHUB, 62_001);
        user(jdbc, LIVE, GITHUB, 62_002);
        user(jdbc, ERASED_ON_GITLAB, GITLAB, 62_003);
        user(jdbc, FROZEN, GITHUB, 62_004);
        user(jdbc, LIVE_ON_GITLAB, GITLAB, 62_005);
        restrict(jdbc, GITHUB, 62_001, null);
        restrict(jdbc, GITLAB, 62_003, null);
        UUID request = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO person_data_request(id,state,counts_json,completed_json,created_at,expires_at,version)"
                        + " VALUES (?,'FAILED','{}','{}',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP + INTERVAL '2 days',0)",
                request);
        restrict(jdbc, GITHUB, 62_004, request);
    }

    private static void user(JdbcTemplate jdbc, long id, long provider, long nativeId) {
        jdbc.update(
                "INSERT INTO \"user\"(id,native_id,provider_id,login,type) VALUES (?,?,?,?,'USER')",
                id,
                nativeId,
                provider,
                "m6208-" + nativeId);
    }

    private static void restrict(JdbcTemplate jdbc, long provider, long nativeId, @Nullable UUID request) {
        jdbc.update(
                "INSERT INTO identity_restriction(id,provider_id,provider_user_key,team_key,kind,active_request_id)"
                        + " VALUES (?,?,?,'','ERASED',?)",
                UUID.randomUUID(),
                provider,
                Long.toString(nativeId),
                request);
    }

    private static Map<String, Object> issue(
            long id, int number, @Nullable Long author, String title, @Nullable String body, @Nullable String htmlUrl) {
        var row = new HashMap<String, Object>();
        row.put("id", id);
        row.put("native_id", id);
        row.put("provider_id", GITHUB);
        row.put("repository_id", REPOSITORY);
        row.put("number", number);
        row.put("issue_type", "ISSUE");
        row.put("state", "OPEN");
        row.put("title", title);
        if (author != null) row.put("author_id", author);
        if (body != null) row.put("body", body);
        if (htmlUrl != null) row.put("html_url", htmlUrl);
        return row;
    }

    private static Map<String, Object> milestone(
            long id,
            int number,
            @Nullable Long creator,
            String title,
            @Nullable String description,
            @Nullable String htmlUrl) {
        var row = new HashMap<String, Object>();
        row.put("id", id);
        row.put("native_id", id);
        row.put("provider_id", GITHUB);
        row.put("repository_id", REPOSITORY);
        row.put("number", number);
        row.put("state", "OPEN");
        row.put("title", title);
        if (creator != null) row.put("creator_id", creator);
        if (description != null) row.put("description", description);
        if (htmlUrl != null) row.put("html_url", htmlUrl);
        return row;
    }

    private static Map<String, Object> comment(long id, long provider, @Nullable Long author, @Nullable String body) {
        var row = new HashMap<String, Object>();
        row.put("id", id);
        row.put("native_id", id);
        row.put("provider_id", provider);
        if (author != null) row.put("author_id", author);
        if (body != null) row.put("body", body);
        return row;
    }

    private static Map<String, Object> review(
            long id, long nativeId, long provider, @Nullable Long author, @Nullable String body, String state) {
        var row = new HashMap<String, Object>();
        row.put("id", id);
        row.put("native_id", nativeId);
        row.put("provider_id", provider);
        row.put("state", state);
        if (author != null) row.put("author_id", author);
        if (body != null) row.put("body", body);
        return row;
    }

    private static Map<String, Object> reviewComment(long id, @Nullable Long author, @Nullable String body) {
        var row = new HashMap<String, Object>();
        row.put("id", id);
        row.put("native_id", id);
        row.put("provider_id", GITHUB);
        if (author != null) row.put("author_id", author);
        if (body != null) row.put("body", body);
        return row;
    }

    /** A database after this change log, with one marked row of each table for the trigger tests. */
    private static TestDatabase upgraded(String name) throws Exception {
        var database = database(name);
        seed(database, jdbc -> {
            people(jdbc);
            var rows = new SchemaRowSeeder(jdbc);
            rows.insert("issue", issue(998_901, 31, null, ERASED_WORK, null, null));
            rows.insert("milestone", milestone(998_911, 31, null, ERASED_WORK, null, null));
            rows.insert("issue_comment", comment(998_921, GITHUB, null, null));
            rows.insert("pull_request_review", review(998_931, -998_931, GITLAB, null, null, "APPROVED"));
            rows.insert("pull_request_review_comment", reviewComment(998_941, null, null));
        });
        migrate(database);
        return database;
    }

    private static boolean marked(TestDatabase database, String table, long id) {
        return "t".equals(text(database, "SELECT authored_text_erased FROM " + table + " WHERE id = " + id));
    }

    private static @Nullable String text(TestDatabase database, String sql) {
        return PracticeMigrationFixture.column(database, sql).getFirst();
    }

    /** One row's columns as text, NULL kept as null. */
    private static List<@Nullable String> row(TestDatabase database, String sql) throws SQLException {
        try (var connection =
                        DriverManager.getConnection(database.jdbcUrl(), database.username(), database.password());
                var statement = connection.createStatement();
                var result = statement.executeQuery(sql)) {
            assertThat(result.next()).as("the row exists: %s", sql).isTrue();
            var values = new ArrayList<@Nullable String>();
            for (int column = 1; column <= result.getMetaData().getColumnCount(); column++)
                values.add(result.getString(column));
            return values;
        }
    }

    private static TestDatabase database(String name) throws Exception {
        var database = PostgreSQLTestContainer.createDatabase(
                "item_text_" + name + "_" + UUID.randomUUID().toString().replace("-", ""));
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
