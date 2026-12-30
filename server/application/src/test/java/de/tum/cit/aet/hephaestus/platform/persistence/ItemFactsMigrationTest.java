package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer.TestDatabase;
import de.tum.cit.aet.hephaestus.testconfig.SchemaRowSeeder;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Consumer;
import liquibase.Liquibase;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

/**
 * An item is listed, with the words, the state and the people of its stored source, or it has none of them. It names
 * nobody that the stored rows do not prove. Each ending unlists it: the end of its import or of the repository above it,
 * and an erasure, a deletion or a confidential source.
 */
@Tag("database")
class ItemFactsMigrationTest {
    private static final String CHANGELOG = "20261230215000-feat-items-hold-what-lists-show.xml";
    private static final Timestamp BEFORE = Timestamp.from(Instant.parse("2026-11-01T10:00:00Z"));
    private static final Timestamp LATER = Timestamp.from(Instant.parse("2026-11-02T10:00:00Z"));
    private static final long GITHUB = 1;
    private static final long GITLAB = 2;
    private static final long ONE = 1;
    private static final long TWO = 2;
    private static final long PERSON = 11;
    private static final long OTHER = 12;

    @Test
    void shouldNameOnlyWhatTheStoredRowsProve() throws Exception {
        var database = upgraded(jdbc -> {
            var rows = new SchemaRowSeeder(jdbc);
            work(rows, 101, GITHUB, "ISSUE", Map.of("comments_count", 0));
            work(rows, 102, GITLAB, "ISSUE", Map.of("comments_count", 0));
            // The author of a GitLab issue without a note count, and of a merge request that was never read whole, may
            // be the person who edited a note.
            work(rows, 103, GITLAB, "ISSUE", Map.of());
            work(rows, 104, GITLAB, "PULL_REQUEST", Map.of("read_whole_at", LATER, "is_draft", true));
            work(rows, 105, GITLAB, "PULL_REQUEST", Map.of());
            work(rows, 106, GITLAB, "ISSUE", Map.of("hidden_as_confidential", true, "deleted_at", LATER));
            work(rows, 107, GITHUB, "PULL_REQUEST", Map.of("state", "MERGED", "merged_at", LATER));
            work(rows, 108, GITHUB, "ISSUE", Map.of("comments_count", 0));
            jdbc.update("UPDATE issue SET state=NULL WHERE id=108");
            item(rows, 108, "scm.issue", 108);
            // GitLab has no comment reviews: the sync made them up from comments on lines.
            review(rows, 201, GITLAB, 104, "COMMENTED");
            review(rows, 202, GITLAB, 105, "APPROVED");
            review(rows, 203, GITHUB, 107, "COMMENTED");
            for (long work = 101; work <= 107; work++)
                item(rows, work, work == 104 || work == 105 || work == 107 ? "scm.pull_request" : "scm.issue", work);
            item(rows, 113, "scm.issue", 103, Map.of("workspace_id", TWO));
            item(rows, 201, "scm.pull_request_review", 201);
        });

        assertThat(rows(database, "SELECT id,title,reference,status FROM item WHERE id > 100 ORDER BY id"))
                .containsExactly(
                        List.of("101", "Title 101", "#101", "no_reply"),
                        List.of("102", "Title 102", "#102", "no_reply"),
                        List.of("103", "Title 103", "#103", "open"),
                        List.of("104", "Title 104", "!104", "draft"),
                        List.of("105", "Title 105", "!105", "open"),
                        row("106", null, null, null),
                        List.of("107", "Title 107", "#107", "merged"),
                        row("108", "Title 108", "#108", null),
                        row("113", null, null, null),
                        row("201", null, null, null));
        assertThat(rows(database, "SELECT item_id,role FROM item_person ORDER BY item_id,role"))
                .containsExactly(
                        List.of("101", "AUTHOR"),
                        List.of("102", "AUTHOR"),
                        List.of("104", "AUTHOR"),
                        List.of("105", "REVIEWED"),
                        List.of("107", "AUTHOR"),
                        List.of("107", "REVIEWED"),
                        List.of("108", "AUTHOR"));
    }

    @Test
    void shouldLetTheFactsOfAnItemChangeAndNeverItsIdentity() throws Exception {
        var database = upgraded(jdbc -> {
            var rows = new SchemaRowSeeder(jdbc);
            work(rows, 101, GITHUB, "ISSUE", Map.of());
            item(rows, 101, "scm.issue", 101);
        });

        live(database, jdbc -> assertThat(jdbc.update("""
                UPDATE item SET title='New',reference='#1',url='https://new',status='closed',checks='FAILURE',
                    opened_at=now(),ended_at=now(),last_event_at=now() WHERE id=101
                """)).isOne());
        for (String change : List.of(
                "parent_id=2",
                "source_id=102",
                "kind='scm.pull_request'",
                "connection_id=NULL,source_tool=NULL",
                "created_at=now()"))
            assertThatThrownBy(() -> live(
                            database, jdbc -> jdbc.update("UPDATE item SET title='Moved'," + change + " WHERE id=101")))
                    .as(change)
                    .hasMessageContaining("item identity is immutable");
        assertThat(rows(database, "SELECT title FROM item WHERE id=101")).containsExactly(List.of("New"));
    }

    @Test
    void shouldRefuseWordsAndPeopleOfWorkThatIsNotListed() throws Exception {
        var database = upgraded(jdbc -> {
            var rows = new SchemaRowSeeder(jdbc);
            work(rows, 101, GITHUB, "ISSUE", Map.of());
            work(rows, 102, GITHUB, "ISSUE", Map.of());
            item(rows, 101, "scm.issue", 101);
            item(rows, 102, "scm.issue", 102, Map.of("removed_at", LATER));
            item(rows, 3, "scm.repository", 1, Map.of("workspace_id", 3L, "removed_at", LATER));
            item(rows, 131, "scm.issue", 101, Map.of("workspace_id", 3L));
        });

        for (String write : List.of(
                "UPDATE item SET removed_at=now() WHERE id=101",
                "UPDATE item SET title='Words' WHERE id=102",
                "UPDATE item SET listed=true,title='Words' WHERE id=102",
                "UPDATE item SET listed=true,title='Under an ended repository' WHERE id=131",
                "INSERT INTO item_person(item_id,workspace_id,user_id,role) VALUES (102,1,11,'ASSIGNEE')",
                "INSERT INTO item_person(item_id,workspace_id,user_id,role) VALUES (131,3,11,'ASSIGNEE')"))
            assertThatThrownBy(() -> live(database, jdbc -> jdbc.update(write)))
                    .as(write)
                    .isInstanceOf(DataIntegrityViolationException.class);
    }

    /** So no statement of the server can list work whose source may not be shown, also not at the same time. */
    @Test
    void shouldLetTheServerWriteWhatAListShowsOnlyThroughTheFunctions() throws Exception {
        var database = upgraded(jdbc -> {
            var rows = new SchemaRowSeeder(jdbc);
            work(rows, 101, GITHUB, "ISSUE", Map.of());
            work(rows, 102, GITHUB, "ISSUE", Map.of("hidden_as_confidential", true));
            item(rows, 101, "scm.issue", 101);
        });

        for (String write : List.of(
                "UPDATE item SET title='Words' WHERE id=101",
                "INSERT INTO item(workspace_id,kind,source_id,parent_id,connection_id,source_tool,listed,title)"
                        + " VALUES (1,'scm.issue',102,1,8,'GITHUB',true,'Hidden')",
                "INSERT INTO item_person(item_id,workspace_id,user_id,role) VALUES (101,1,11,'ASSIGNEE')"))
            assertThatThrownBy(() -> asServer(database, ONE, jdbc -> jdbc.update(write)))
                    .as(write)
                    .hasMessageContaining("permission denied for table item");
    }

    @ParameterizedTest
    @ValueSource(strings = {"authored_text_erased=true", "hidden_as_confidential=true", "deleted_at=now()"})
    void shouldUnlistTheWorkInEveryWorkspaceWhenItsSourceMayNotBeShown(String change) throws Exception {
        var database = upgraded(jdbc -> {
            var rows = new SchemaRowSeeder(jdbc);
            work(rows, 101, GITHUB, "ISSUE", Map.of("number", 7));
            work(rows, 102, GITLAB, "PULL_REQUEST", Map.of("read_whole_at", LATER, "number", 7));
            item(rows, 101, "scm.issue", 101);
            item(rows, 111, "scm.issue", 101, Map.of("workspace_id", TWO));
            item(rows, 121, "scm.issue", 101, Map.of("workspace_id", TWO, "removed_at", LATER, "orphan", true));
            item(rows, 102, "scm.pull_request", 102);
        });

        // The erasure of a restored backup runs the same step as the first one. A sync can also refresh late.
        for (int run = 0; run < 2; run++) {
            asServer(database, ONE, jdbc -> jdbc.update("UPDATE issue SET " + change + " WHERE id=101"));
            asServer(database, null, jdbc -> jdbc.queryForList("SELECT item_refresh(ARRAY[101,111,121])"));
            assertThat(rows(database, WORK))
                    .containsExactly(
                            gone(101), row("102", "Title 102", "!7", "https://102", "1"), gone(111), gone(121));
        }
    }

    @Test
    void shouldListAnIssueAgainThatIsNoLongerConfidential() throws Exception {
        var database = upgraded(jdbc -> {
            var rows = new SchemaRowSeeder(jdbc);
            work(rows, 101, GITLAB, "ISSUE", Map.of("comments_count", 0, "hidden_as_confidential", true));
            item(rows, 101, "scm.issue", 101);
        });

        asServer(
                database,
                ONE,
                jdbc -> jdbc.update("UPDATE issue SET hidden_as_confidential=false,title='Public' WHERE id=101"));
        assertThat(rows(database, WORK)).containsExactly(row("101", "Public", "#101", "https://101", "1"));
    }

    @Test
    void shouldListWorkOnlyUnderTheRepositoryThatOwnsIt() throws Exception {
        var database = upgraded(jdbc -> {
            var rows = new SchemaRowSeeder(jdbc);
            rows.insert(
                    "repository",
                    Map.of("id", 3, "native_id", 3, "provider_id", GITHUB, "name_with_owner", "team/renamed"));
            work(rows, 101, GITHUB, "ISSUE", Map.of("repository_id", 3));
            item(rows, 3, "scm.repository", 3, Map.of("workspace_id", TWO));
            item(rows, 101, "scm.issue", 101);
            item(rows, 111, "scm.issue", 101, Map.of("workspace_id", TWO, "parent_id", 3));
        });
        assertThat(rows(database, WORK)).containsExactly(gone(101), shown(111, 101));

        asServer(database, null, jdbc -> jdbc.update("UPDATE issue SET repository_id=1 WHERE id=101"));
        assertThat(rows(database, WORK)).containsExactly(shown(101), gone(111));
    }

    @Test
    void shouldUnlistTheWorkWhenItsSourceRowIsGone() throws Exception {
        var database = upgraded(jdbc -> {
            var rows = new SchemaRowSeeder(jdbc);
            work(rows, 101, GITHUB, "ISSUE", Map.of());
            work(rows, 102, GITHUB, "ISSUE", Map.of());
            item(rows, 101, "scm.issue", 101);
            item(rows, 102, "scm.issue", 102);
        });

        live(database, jdbc -> {
            jdbc.execute("SET session_replication_role = 'replica'");
            jdbc.update("DELETE FROM issue WHERE id=101");
        });
        assertThat(rows(database, WORK)).containsExactly(gone(101), shown(102));
        live(database, jdbc -> {
            jdbc.execute("SET session_replication_role = 'replica'");
            jdbc.update("DELETE FROM repository WHERE id=1");
        });
        assertThat(rows(database, WORK)).containsExactly(gone(101), gone(102));
    }

    @Test
    void shouldNeverStoreAnErasedPersonAndShowAWorkspaceOnlyItsOwnPeople() throws Exception {
        var database = upgraded(jdbc -> {
            var rows = new SchemaRowSeeder(jdbc);
            work(rows, 101, GITHUB, "ISSUE", Map.of());
            rows.insert("issue_assignee", Map.of("issue_id", 101L, "user_id", OTHER));
            item(rows, 101, "scm.issue", 101);
            item(rows, 111, "scm.issue", 101, Map.of("workspace_id", TWO));
            rows.insert(
                    "identity_restriction",
                    Map.of("provider_id", GITHUB, "provider_user_key", "" + OTHER, "kind", "ERASED"));
        });

        String people = "SELECT item_id FROM item_person";
        asServer(database, ONE, jdbc -> {
            jdbc.queryForList("SELECT item_refresh(ARRAY[101])");
            assertThat(jdbc.queryForList(people, Long.class))
                    .as("the author, and not the erased assignee")
                    .containsExactly(101L);
        });
        asServer(
                database,
                null,
                jdbc -> assertThat(jdbc.queryForList(people, Long.class))
                        .as("a sync and an erasure reach every workspace")
                        .containsExactlyInAnyOrder(101L, 111L));
    }

    @Test
    void shouldUnlistEverythingUnderAnEndedImportAndKeepWhatAnotherConnectionReads() throws Exception {
        var database = upgraded(jdbc -> {
            var rows = new SchemaRowSeeder(jdbc);
            work(rows, 101, GITHUB, "ISSUE", Map.of());
            work(rows, 102, GITHUB, "PULL_REQUEST", Map.of());
            // Workspace three stopped the repository before this change. Its work stays live, as after each stop.
            item(rows, 3, "scm.repository", 1, Map.of("workspace_id", 3L, "removed_at", LATER));
            for (long workspace = ONE; workspace <= 3; workspace++) {
                item(rows, 10 * workspace + 101, "scm.issue", 101, Map.of("workspace_id", workspace));
                item(rows, 10 * workspace + 102, "scm.pull_request", 102, Map.of("workspace_id", workspace));
            }
        });
        var listed = List.of(shown(111, 101), shown(112, 102), shown(121, 101), shown(122, 102), gone(131), gone(132));
        assertThat(rows(database, WORK))
                .as("the upgrade lists nothing under an import that ended before")
                .containsExactlyElementsOf(listed);

        asServer(database, null, jdbc -> {
            assertThat(jdbc.queryForObject("SELECT item_end(1,1,now())", Boolean.class))
                    .isTrue();
            // The connection of workspace two still reads the repository, and its sync refreshes each item of the
            // source.
            jdbc.queryForList("SELECT item_refresh(ARRAY[111,112,121,122])");
        });
        assertThat(rows(database, WORK))
                .containsExactly(gone(111), gone(112), shown(121, 101), shown(122, 102), gone(131), gone(132));

        asServer(
                database,
                null,
                jdbc -> assertThat(jdbc.queryForObject("SELECT item_restore(1,1)", Boolean.class))
                        .isTrue());
        assertThat(rows(database, WORK)).containsExactlyElementsOf(listed);
    }

    private static final String WORK = "SELECT i.id,i.title,i.reference,i.url,count(p.id) FROM item i"
            + " LEFT JOIN item_person p ON p.item_id=i.id WHERE i.id > 100 GROUP BY i.id ORDER BY i.id";

    private static List<@Nullable String> shown(long id) {
        return shown(id, id);
    }

    private static List<@Nullable String> shown(long id, long source) {
        return row("" + id, "Title " + source, "#" + source, "https://" + source, "1");
    }

    private static List<@Nullable String> gone(long id) {
        return row("" + id, null, null, null, "0");
    }

    private static void work(SchemaRowSeeder rows, long id, long provider, String type, Map<String, ?> facts) {
        var row = new HashMap<String, Object>(Map.of(
                "id",
                id,
                "native_id",
                id,
                "provider_id",
                provider,
                "repository_id",
                provider,
                "issue_type",
                type,
                "number",
                (int) id,
                "state",
                "OPEN",
                "title",
                "Title " + id,
                "html_url",
                "https://" + id,
                "author_id",
                provider == GITHUB ? PERSON : PERSON + 10));
        row.put("created_at", BEFORE);
        row.put("updated_at", BEFORE);
        row.putAll(facts);
        rows.insert("issue", row);
    }

    private static void connection(SchemaRowSeeder rows, long id, long workspace, String state) {
        String server = "https://github.com";
        rows.insert(
                "connection",
                Map.of(
                        "id",
                        id,
                        "workspace_id",
                        workspace,
                        "kind",
                        "GITHUB",
                        "state",
                        state,
                        "server_url",
                        server,
                        "origin",
                        server,
                        "config",
                        "{\"mode\":\"GITHUB_APP\"}"));
    }

    private static void repository(SchemaRowSeeder rows, long id) {
        rows.insert(
                "repository",
                Map.of("id", id, "native_id", id, "provider_id", id, "name_with_owner", "team/repository-" + id));
    }

    private static void review(SchemaRowSeeder rows, long id, long provider, long work, String state) {
        rows.insert(
                "pull_request_review",
                Map.of(
                        "id",
                        id,
                        "native_id",
                        id,
                        "provider_id",
                        provider,
                        "pull_request_id",
                        work,
                        "state",
                        state,
                        "author_id",
                        provider == GITHUB ? PERSON : PERSON + 10,
                        "html_url",
                        "https://review/" + id,
                        "submitted_at",
                        BEFORE));
    }

    private static void item(SchemaRowSeeder rows, long id, String kind, long source) {
        item(rows, id, kind, source, Map.of());
    }

    /** The parent is the repository item of the workspace. */
    private static void item(SchemaRowSeeder rows, long id, String kind, long source, Map<String, ?> facts) {
        var row = new HashMap<String, Object>(
                Map.of("id", id, "workspace_id", ONE, "kind", kind, "source_id", source, "source_tool", "GITHUB"));
        row.putAll(facts);
        long workspace = (long) Objects.requireNonNull(row.get("workspace_id"));
        // Workspace one has connection 8, workspace two 9 and workspace three 10.
        row.put("connection_id", 7 + workspace);
        if (!kind.equals("scm.repository")) row.putIfAbsent("parent_id", workspace);
        // An import from before the connections has none.
        if (row.remove("orphan") != null) row.keySet().removeAll(List.of("connection_id", "source_tool", "parent_id"));
        rows.insert("item", row);
    }

    private static TestDatabase upgraded(Consumer<JdbcTemplate> seed) throws Exception {
        var database = PostgreSQLTestContainer.createDatabase(
                "item_facts_" + UUID.randomUUID().toString().replace("-", ""));
        PracticeMigrationFixture.upgradeBefore(database, "prod", CHANGELOG);
        live(database, jdbc -> {
            jdbc.execute("SET session_replication_role = 'replica'");
            var rows = new SchemaRowSeeder(jdbc);
            rows.insert("identity_provider", Map.of("id", GITHUB, "type", "GITHUB"));
            rows.insert("identity_provider", Map.of("id", GITLAB, "type", "GITLAB"));
            for (long person : List.of(PERSON, OTHER, PERSON + 10))
                jdbc.update(
                        "INSERT INTO \"user\"(id,native_id,provider_id,login,type) VALUES (?,?,?,?,'USER')",
                        person,
                        person,
                        person > OTHER ? GITLAB : GITHUB,
                        "person-" + person);
            repository(rows, GITHUB);
            repository(rows, GITLAB);
            connection(rows, 8, ONE, "ACTIVE");
            connection(rows, 9, TWO, "DISCONNECTED");
            connection(rows, 10, 3, "ACTIVE");
            item(rows, 1, "scm.repository", 1);
            item(rows, 2, "scm.repository", 1, Map.of("workspace_id", TWO));
            seed.accept(jdbc);
        });
        try (var connection =
                        DriverManager.getConnection(database.jdbcUrl(), database.username(), database.password());
                var liquibase = new Liquibase(
                        "db/master.xml",
                        new ClassLoaderResourceAccessor(),
                        DatabaseFactory.getInstance()
                                .findCorrectDatabaseImplementation(new JdbcConnection(connection)))) {
            PracticeMigrationFixture.upgradeOnly(liquibase, "prod", CHANGELOG);
        }
        return database;
    }

    private static void live(TestDatabase database, Consumer<JdbcTemplate> writes) throws SQLException {
        try (var connection =
                DriverManager.getConnection(database.jdbcUrl(), database.username(), database.password())) {
            writes.accept(new JdbcTemplate(new SingleConnectionDataSource(connection, true)));
        }
    }

    /** One transaction of the server's role, bound to a workspace or to none. */
    private static void asServer(TestDatabase database, @Nullable Long workspace, Consumer<JdbcTemplate> writes)
            throws SQLException {
        live(database, jdbc -> {
            jdbc.execute("BEGIN");
            jdbc.execute("SET LOCAL ROLE hephaestus_app");
            if (workspace != null) jdbc.execute("SET LOCAL hephaestus.owner_workspace = '" + workspace + "'");
            writes.accept(jdbc);
            jdbc.execute("COMMIT");
        });
    }

    private static List<List<@Nullable String>> rows(TestDatabase database, String sql) {
        return new JdbcTemplate(PracticeMigrationFixture.dataSource(database)).query(sql, (rows, index) -> {
            var values = new ArrayList<@Nullable String>();
            for (int column = 1; column <= rows.getMetaData().getColumnCount(); column++)
                values.add(rows.getString(column));
            return values;
        });
    }

    private static List<@Nullable String> row(@Nullable String... values) {
        return Arrays.asList(values);
    }
}
