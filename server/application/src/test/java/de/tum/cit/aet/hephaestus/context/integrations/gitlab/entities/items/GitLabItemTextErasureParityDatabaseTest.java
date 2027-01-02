package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.context.entities.actors.scm.ItemTextErasureParity;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.testconfig.SchemaRowSeeder;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import tools.jackson.databind.ObjectMapper;

@Tag("database")
class GitLabItemTextErasureParityDatabaseTest extends ItemTextErasureParity {
    private static final long WRITTEN = 997_701;
    private static final long MERGED = 997_702;

    GitLabItemTextErasureParityDatabaseTest() {
        super("GITLAB");
    }

    @Override
    protected PersonDataCatalog.WorkStores stores(NamedParameterJdbcTemplate jdbc, ObjectMapper mapper) {
        return new GitLabPersonData(jdbc, mapper);
    }

    private static final String PIPELINE = "/o/r/-/pipelines/31";

    @Override
    protected void seed(SchemaRowSeeder rows) {
        var words = Map.of(
                "title",
                "The author's title",
                "description",
                "The author's words",
                "web_url",
                "https://tool.p6208/o/r/1");
        rows.insert(
                "gitlab.project",
                Map.of("id", REPOSITORY, "native_id", REPOSITORY, "server_id", PROVIDER, "name", "r"));
        rows.insert(
                "gitlab.merge_request",
                row(
                        WRITTEN,
                        words,
                        Map.ofEntries(
                                Map.entry("iid", 1),
                                Map.entry("author_id", AUTHOR),
                                Map.entry("head_pipeline_sha", "a".repeat(40)),
                                Map.entry("head_pipeline_status", "failed"),
                                Map.entry("head_pipeline_path", PIPELINE),
                                Map.entry("head_pipeline_complete", true),
                                Map.entry("tests_total", 1),
                                Map.entry("tests_passed", 0),
                                Map.entry("tests_failed", 1),
                                Map.entry("tests_skipped", 0),
                                Map.entry("tests_errors", 0),
                                Map.entry("tests_partial", false))));
        rows.insert(
                "gitlab.pipeline_test_suite",
                Map.of(
                        "merge_request_id",
                        WRITTEN,
                        "position",
                        0,
                        "name",
                        "unit",
                        "total",
                        1,
                        "passed",
                        0,
                        "failed",
                        1,
                        "skipped",
                        0,
                        "errors",
                        0));
        rows.insert(
                "gitlab.merge_request",
                row(MERGED, Map.of("title", "Merged by the person"), Map.of("iid", 2, "merge_user_id", AUTHOR)));
        rows.insert("gitlab.issue", row(997_703, words, Map.of("iid", 3, "state", "opened", "author_id", AUTHOR)));
        rows.insert("gitlab.milestone", row(997_711, words, Map.of("iid", 1, "creator_id", AUTHOR)));
        rows.insert(
                "gitlab.note",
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
                        "The author's note"));
    }

    private static Map<String, Object> row(long id, Map<String, ?> words, Map<String, ?> values) {
        var row = new HashMap<String, Object>(
                Map.of("id", id, "native_id", id, "server_id", PROVIDER, "project_id", REPOSITORY));
        row.putAll(words);
        row.putAll(values);
        return row;
    }

    @ParameterizedTest
    @CsvSource({
        "gitlab.issue, 997703",
        "gitlab.merge_request, 997701",
        "gitlab.milestone, 997711",
        "gitlab.note, 997721"
    })
    void shouldLeaveTheSameRowAsTheStore(String table, long id) throws Exception {
        assertTheTriggerLeavesTheRowOfTheStore(table, id);
    }

    @ParameterizedTest
    @CsvSource({"gitlab.issue, gitlab.work_item, 997703", "gitlab.merge_request, gitlab.merge_request, 997701"})
    void shouldClearTheWordsAndEachMentionOfAMarkedText(String table, String kind, long id) throws Exception {
        assertAMarkClearsTheIndexOfTheText(table, kind, id);
    }

    @Test
    void shouldKeepThePersonWhoMergedAMarkedMergeRequest() throws Exception {
        assertAMarkKeepsTheMerger("gitlab.merge_request", "merge_user_id", MERGED);
    }

    @Test
    void shouldExportThePipelineAndKeepItErasedWhenAnOlderReadArrives() throws Exception {
        rolledBack(jdbc -> {
            var store = store(jdbc, "gitlab.merge_request");
            var selection = store.select(scope());
            assertThat(store.export(selection, scope()))
                    .anySatisfy(row -> assertThat(row.path("head_pipeline_path").asString())
                            .isEqualTo(PIPELINE));
            var suites = store(jdbc, "gitlab.pipeline_test_suite");
            assertThat(suites.export(suites.select(scope()), scope()))
                    .singleElement()
                    .satisfies(row -> assertThat(row.path("name").asString()).isEqualTo("unit"));
            assertThat(store.erase(selection, scope())).isPositive();
            jdbc.update(
                    "UPDATE gitlab.merge_request SET head_pipeline_path = ?, head_pipeline_complete = TRUE WHERE id = ?",
                    PIPELINE,
                    WRITTEN);
            assertThat(jdbc.queryForObject("""
                            SELECT head_pipeline_path IS NULL AND NOT EXISTS (
                                SELECT FROM gitlab.pipeline_test_suite s WHERE s.merge_request_id = m.id)
                            FROM gitlab.merge_request m WHERE id = ?
                            """, Boolean.class, WRITTEN)).isTrue();
            return row(jdbc, "gitlab.merge_request", WRITTEN);
        });
    }
}
