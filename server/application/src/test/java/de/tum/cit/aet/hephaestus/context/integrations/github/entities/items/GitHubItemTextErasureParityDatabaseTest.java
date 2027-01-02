package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items;

import de.tum.cit.aet.hephaestus.context.entities.actors.scm.ItemTextErasureParity;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.testconfig.SchemaRowSeeder;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import tools.jackson.databind.ObjectMapper;

@Tag("database")
class GitHubItemTextErasureParityDatabaseTest extends ItemTextErasureParity {
    private static final long MERGED = 997_702;

    GitHubItemTextErasureParityDatabaseTest() {
        super("GITHUB");
    }

    @Override
    protected PersonDataCatalog.WorkStores stores(NamedParameterJdbcTemplate jdbc, ObjectMapper mapper) {
        return new GitHubPersonData(jdbc, mapper);
    }

    @Override
    protected void seed(SchemaRowSeeder rows) {
        var words = Map.of(
                "title", "The author's title", "body", "The author's body", "html_url", "https://tool.p6208/o/r/1");
        rows.insert(
                "github.pull_request",
                row(
                        997_701,
                        words,
                        Map.of(
                                "number",
                                1,
                                "author_id",
                                AUTHOR,
                                "rollup_sha",
                                "a".repeat(40),
                                "rollup_complete",
                                true,
                                "rollup_observed_at",
                                Timestamp.from(Instant.EPOCH),
                                "rollup_awaiting_approval",
                                false)));
        rows.insert(
                "github.status_check_rollup_context",
                Map.of(
                        "pull_request_id", 997_701L,
                        "position", 0,
                        "kind", "StatusContext",
                        "node_id", "SC_1",
                        "context", "ci/build",
                        "state", "success"));
        rows.insert(
                "github.pull_request",
                row(MERGED, Map.of("title", "Merged by the person"), Map.of("number", 2, "merged_by_id", AUTHOR)));
        rows.insert("github.issue", row(997_703, words, Map.of("number", 3, "state", "OPEN", "author_id", AUTHOR)));
        rows.insert(
                "github.milestone",
                row(
                        997_711,
                        Map.of("title", "The author's milestone", "description", "The author's plan"),
                        Map.of("number", 1, "state", "OPEN", "creator_id", AUTHOR)));
        rows.insert(
                "github.comment",
                Map.of(
                        "id",
                        997_721L,
                        "native_id",
                        997_721L,
                        "server_id",
                        PROVIDER,
                        "issue_id",
                        997_703L,
                        "author_id",
                        AUTHOR,
                        "body",
                        "The author's comment"));
        rows.insert(
                "github.review",
                Map.of(
                        "id",
                        997_731L,
                        "native_id",
                        997_731L,
                        "server_id",
                        PROVIDER,
                        "author_id",
                        AUTHOR,
                        "state",
                        "COMMENTED",
                        "body",
                        "The author's review"));
        rows.insert(
                "github.review_comment",
                Map.of(
                        "id",
                        997_741L,
                        "native_id",
                        997_741L,
                        "server_id",
                        PROVIDER,
                        "author_id",
                        AUTHOR,
                        "body",
                        "The author's reply",
                        "diff_hunk",
                        "@@ -1 +1 @@"));
    }

    private static Map<String, Object> row(long id, Map<String, ?> words, Map<String, ?> values) {
        var row = new HashMap<String, Object>(
                Map.of("id", id, "native_id", id, "server_id", PROVIDER, "repository_id", REPOSITORY));
        row.putAll(words);
        row.putAll(values);
        return row;
    }

    @ParameterizedTest
    @CsvSource({
        "github.issue, 997703",
        "github.pull_request, 997701",
        "github.milestone, 997711",
        "github.comment, 997721",
        "github.review, 997731",
        "github.review_comment, 997741"
    })
    void shouldLeaveTheSameRowAsTheStore(String table, long id) throws Exception {
        assertTheTriggerLeavesTheRowOfTheStore(table, id);
    }

    @ParameterizedTest
    @CsvSource({"github.issue, github.issue, 997703", "github.pull_request, github.pull_request, 997701"})
    void shouldClearTheWordsAndEachMentionOfAMarkedText(String table, String kind, long id) throws Exception {
        assertAMarkClearsTheIndexOfTheText(table, kind, id);
    }

    @Test
    void shouldKeepThePersonWhoMergedAMarkedPullRequest() throws Exception {
        assertAMarkKeepsTheMerger("github.pull_request", "merged_by_id", MERGED);
    }
}
