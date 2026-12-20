package de.tum.cit.aet.hephaestus.work.integration.submission;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer.TestDatabase;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/**
 * The statement behind {@code SubmittedVersions.titles}, against the migrated schema and as the application role: the
 * title of a version only while it is available and only in its own workspace. A version without a title, or with an
 * empty one, is absent.
 */
@Tag("database")
class SubmittedVersionTitlesDatabaseTest {
    private static final UUID TITLED = UUID.fromString("00000000-0000-0000-0000-00000000c001");
    private static final UUID UNTITLED = UUID.fromString("00000000-0000-0000-0000-00000000c002");
    private static final UUID EMPTY = UUID.fromString("00000000-0000-0000-0000-00000000c003");
    private static final UUID PAST_EXPIRY = UUID.fromString("00000000-0000-0000-0000-00000000c004");
    private static final UUID WITHDRAWN = UUID.fromString("00000000-0000-0000-0000-00000000c005");
    private static final UUID ON_REMOVED_ITEM = UUID.fromString("00000000-0000-0000-0000-00000000c006");
    private static final UUID ELSEWHERE = UUID.fromString("00000000-0000-0000-0000-00000000c007");
    private static final List<UUID> ALL =
            List.of(TITLED, UNTITLED, EMPTY, PAST_EXPIRY, WITHDRAWN, ON_REMOVED_ITEM, ELSEWHERE, UUID.randomUUID());

    /**
     * Two workspaces, each with a team and one member who submits. The first team has a standing board and a board
     * that is removed after its version was submitted; the second has one board. Every version is submitted available,
     * as the writer requires, with the title "Cup return" unless its name says otherwise, and then ended as its name
     * says.
     */
    private static final String SEED = """
            INSERT INTO workspace(id, slug, display_name, account_login, account_type, status)
            VALUES (979600, 'version-titles', 'Version titles', 'version-titles', 'ORG', 'ACTIVE'),
                   (979601, 'version-titles-other', 'Other', 'version-titles-other', 'ORG', 'ACTIVE');
            INSERT INTO account(id, display_name, status) VALUES (979600, 'Ada', 'ACTIVE'), (979601, 'Bo', 'ACTIVE');
            INSERT INTO membership(workspace_id, account_id, role) VALUES (979600, 979600, 'MEMBER'),
                   (979601, 979601, 'MEMBER');
            INSERT INTO project_team(id, workspace_id, name, created_at)
            VALUES ('00000000-0000-0000-0000-00000000c101', 979600, 'Cups', now()),
                   ('00000000-0000-0000-0000-00000000c102', 979601, 'Cups', now());
            INSERT INTO project_team_member(id, workspace_id, team_id, account_id, joined_at)
            VALUES (gen_random_uuid(), 979600, '00000000-0000-0000-0000-00000000c101', 979600, now()),
                   (gen_random_uuid(), 979601, '00000000-0000-0000-0000-00000000c102', 979601, now());
            INSERT INTO team_item(id, workspace_id, team_id, kind, created_at)
            VALUES (979600, 979600, '00000000-0000-0000-0000-00000000c101', 'team.board', now()),
                   (979601, 979600, '00000000-0000-0000-0000-00000000c101', 'team.board', now()),
                   (979602, 979601, '00000000-0000-0000-0000-00000000c102', 'team.board', now());
            INSERT INTO team_item_version(id, workspace_id, item_id, sequence_number, submitted_by, submitted_at,
                request_key, state, expires_at, title)
            SELECT CAST(v.id AS uuid), v.workspace_id, v.item_id, v.number, v.workspace_id, now(), gen_random_uuid(),
                'AVAILABLE', now() + interval '30 days', v.title
            FROM (VALUES ('00000000-0000-0000-0000-00000000c001', 979600, 979600, 1, 'Cup return'),
                         ('00000000-0000-0000-0000-00000000c002', 979600, 979600, 2, NULL),
                         ('00000000-0000-0000-0000-00000000c003', 979600, 979600, 3, ''),
                         ('00000000-0000-0000-0000-00000000c004', 979600, 979600, 4, 'Cup return'),
                         ('00000000-0000-0000-0000-00000000c005', 979600, 979600, 5, 'Cup return'),
                         ('00000000-0000-0000-0000-00000000c006', 979600, 979601, 1, 'Cup return'),
                         ('00000000-0000-0000-0000-00000000c007', 979601, 979602, 1, 'Cup return'))
                AS v(id, workspace_id, item_id, number, title);
            UPDATE team_item_version SET expires_at = now() - interval '1 minute'
                WHERE id = '00000000-0000-0000-0000-00000000c004';
            UPDATE team_item_version SET state = 'WITHDRAWN', title = NULL
                WHERE id = '00000000-0000-0000-0000-00000000c005';
            UPDATE team_item SET removed_at = now() WHERE id = 979601;
            """;

    private static final TestDatabase DATABASE = seed();

    @Test
    void shouldReadTheTitleOnlyOfAnAvailableTitledVersionOfTheWorkspace() {
        assertThat(titles(979600, ALL)).containsExactly(Map.entry(TITLED, "Cup return"));
        assertThat(titles(979601, ALL)).containsExactly(Map.entry(ELSEWHERE, "Cup return"));
        assertThat(titles(979602, ALL)).as("a workspace with no versions").isEmpty();
    }

    @Test
    void shouldReadNoTitleOnceTheVersionEnds() {
        var owner = new JdbcTemplate(source(PostgreSQLTestContainer.asOwner(DATABASE)));
        UUID ending = UUID.randomUUID();
        owner.update("""
                INSERT INTO team_item_version(id, workspace_id, item_id, sequence_number, submitted_by, submitted_at,
                    request_key, state, expires_at, title)
                VALUES (?, 979600, 979600, 6, 979600, now(), gen_random_uuid(), 'AVAILABLE',
                    now() + interval '30 days', 'Mugs')
                """, ending);
        assertThat(titles(979600, List.of(ending))).containsExactly(Map.entry(ending, "Mugs"));

        owner.update("UPDATE team_item_version SET state = 'WITHDRAWN', title = NULL WHERE id = ?", ending);
        assertThat(titles(979600, List.of(ending))).isEmpty();
    }

    /** The repository's own statement, as the application role runs it. */
    private static Map<UUID, String> titles(long workspaceId, List<UUID> versionIds) {
        var rows = new NamedParameterJdbcTemplate(source(DATABASE))
                .queryForList(
                        TeamItemVersionRepository.AVAILABLE_TITLES,
                        new MapSqlParameterSource()
                                .addValue("workspaceId", workspaceId)
                                .addValue("versionIds", versionIds));
        return rows.stream().collect(Collectors.toMap(row -> (UUID) Objects.requireNonNull(row.get("versionId")), row ->
                (String) Objects.requireNonNull(row.get("title"))));
    }

    private static TestDatabase seed() {
        var database = PostgreSQLTestContainer.createApplicationDatabase("hephaestus_version_titles");
        new JdbcTemplate(source(PostgreSQLTestContainer.asOwner(database))).execute(SEED);
        return database;
    }

    private static DriverManagerDataSource source(TestDatabase database) {
        return new DriverManagerDataSource(database.jdbcUrl(), database.username(), database.password());
    }
}
